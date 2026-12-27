package dev.boltbridge.core

import dev.boltbridge.obd.BoltPids
import dev.boltbridge.obd.Elm327
import dev.boltbridge.obd.Pid
import dev.boltbridge.obd.Reply
import dev.boltbridge.obd.Transport
import java.io.IOException

interface Sink {
    fun state(id: String, value: Any)
    fun event(name: String, data: Map<String, Any?>, atMs: Long)
}

/** One session with the car: reads it, works out trips and charging, and reports to Home Assistant. */
class Engine(
    private val open: () -> Transport,
    private val sink: Sink,
    private val units: Units,
    private val clock: () -> Long,
    private val carLink: () -> Boolean?,
    private val log: (String) -> Unit,
) {
    private val policy = SessionPolicy(clock())
    private var link: Transport? = null
    private var elm: Elm327? = null
    private var trip: Trip? = null
    private var timeouts = 0
    private val due = HashMap<String, Long>()
    private val firstReply = HashSet<String>()
    private var wentQuiet = true
    private var lastConnectError = ""

    /** Latest readings in metric units, for the screen and calculations. */
    @Volatile var values: Map<String, Double> = emptyMap(); private set
    @Volatile var mode = Mode.NOT_CONNECTED; private set

    fun step(): Decision {
        val answers = LinkedHashMap<String, Double>()
        var answering = false
        try {
            val e = elm ?: connect()
            for (pid in BoltPids.all) {
                if (clock() < (due[pid.key] ?: 0)) continue
                val reply = e.query(pid.ecu, pid.pid)
                note(pid, reply)
                when (reply) {
                    is Reply.Data -> {
                        answering = true; timeouts = 0
                        pid.decode(reply.bytes)?.let { answers[pid.key] = it }
                        due[pid.key] = clock() + pid.rate.everyMs
                    }
                    // Not supported on this car: ask again only rarely.
                    is Reply.Refused -> { answering = true; timeouts = 0; due[pid.key] = clock() + 600_000 }
                    is Reply.NoAnswer -> {
                        timeouts = 0
                        due[pid.key] = clock() + pid.rate.everyMs
                        // The whole car is asleep, so don't bother it with the rest of the list.
                        if (!answering && pid === BoltPids.all[2]) break
                    }
                    Reply.Timeout -> if (++timeouts >= 3) throw IOException("the dongle stopped answering")
                }
            }
        } catch (ex: IOException) {
            val m = ex.message ?: "connection lost"
            if (elm != null || m != lastConnectError) log(m)
            lastConnectError = m
            disconnect()
        }
        return report(answers, answering)
    }

    private fun connect(): Elm327 {
        val t = open()
        link = t
        val e = Elm327(t, log)
        e.init()
        log("connected to dongle ${e.adapterId}")
        lastConnectError = ""
        timeouts = 0
        due.clear()
        firstReply.clear()
        elm = e
        return e
    }

    /** Logs the first reply to each request after connecting, which is enough to diagnose a dongle. */
    private fun note(pid: Pid, reply: Reply) {
        if (!firstReply.add(pid.key)) return
        log("${pid.key} ${pid.ecu} ${pid.pid}: " + when (reply) {
            is Reply.Data -> reply.bytes.joinToString("") { "%02X".format(it) } + " = " + (pid.decode(reply.bytes)?.let { round(it, 3) } ?: "ignored")
            is Reply.Refused -> "refused ${reply.code}"
            is Reply.NoAnswer -> reply.text.ifEmpty { "empty" }
            Reply.Timeout -> "timeout"
        })
    }

    private fun report(fresh: MutableMap<String, Double>, answering: Boolean): Decision {
        val now = clock()
        val v = LinkedHashMap(values).apply { putAll(fresh) }
        val volts = fresh["voltage"]
        val amps = fresh["current"]
        // Current is negative while the battery is being used; people expect use to be positive.
        if (volts != null && amps != null) fresh["power"] = -volts * amps / 1000
        if (fresh.containsKey("charger_current") || fresh.containsKey("dcfc_current")) {
            fresh["charge_power"] = maxOf(0.0, (v["voltage"] ?: 0.0) * maxOf(v["charger_current"] ?: 0.0, v["dcfc_current"] ?: 0.0) / 1000)
        }
        v.putAll(fresh)
        val isCharging = (v["charge_power"] ?: 0.0) > 0.2

        val d = policy.next(Seen(now, elm != null, answering, fresh["speed"], answering && isCharging, carLink(), fresh["aux_voltage"]))

        if (d.tripStarted) {
            trip = Trip(now)
            log("trip started")
            v.remove("trip_efficiency")
            sink.state("trip_efficiency", Entities.UNAVAILABLE) // until there's enough distance to tell
            sink.event("trip_started", mapOf("battery_level" to v["level"]?.let { round(it, 0).toInt() }), now)
        }
        trip?.sample(now, fresh["speed"], fresh["power"], fresh["level"] ?: v["level"].takeIf { d.tripStarted })
        trip?.let { t ->
            val s = t.summary(d.tripEndedAt ?: now)
            fresh["trip_distance"] = s.km
            fresh["trip_energy"] = s.netKwh
            fresh["trip_recovered"] = s.recoveredKwh
            fresh["trip_minutes"] = s.minutes
            s.kmPerKwh?.let { fresh["trip_efficiency"] = it }
        }
        v.putAll(fresh)
        values = v
        for ((id, x) in fresh) Entities.byId[id]?.let { sink.state(id, it.state(x, units)) }
        d.tripEndedAt?.let { endTrip(it) }

        val level = v["level"]?.let { round(it, 0).toInt() }
        if (d.chargingStarted) { log("charging started"); sink.event("charging_started", mapOf("battery_level" to level), now) }
        if (d.chargingStopped) { log("charging stopped"); sink.event("charging_stopped", mapOf("battery_level" to level), now) }

        if (d.mode != mode) log("car is ${d.mode.text}")
        mode = d.mode
        sink.state("status", d.mode.text)
        sink.state("connected", elm != null)
        if (answering) {
            wentQuiet = false
            sink.state("charging", d.mode == Mode.CHARGING)
        } else if (!wentQuiet && d.mode != Mode.DRIVING) goQuiet()
        return d
    }

    /** Live values stop being true once the car stops answering, so say so. */
    private fun goQuiet() {
        wentQuiet = true
        values = values.filterKeys { Entities.byId[it]?.keep == true }
        for (e in Entities.all) if (!e.keep) sink.state(e.id, Entities.UNAVAILABLE)
    }

    private fun endTrip(at: Long) {
        val s = (trip ?: return).summary(at)
        trip = null
        log("trip ended: ${round(units.toDistance(s.km), 1)} ${units.distance}, ${round(s.netKwh, 2)} kWh")
        sink.event("trip_ended", mapOf(
            "distance" to round(units.toDistance(s.km), 1),
            "distance_unit" to units.distance,
            "energy_kwh" to round(s.netKwh, 2),
            "recovered_kwh" to round(s.recoveredKwh, 2),
            "efficiency" to s.kmPerKwh?.let { round(units.toDistance(it), 1) },
            "minutes" to round(s.minutes, 0).toInt(),
            "battery_start" to s.levelStart?.let { round(it, 0).toInt() },
            "battery_end" to s.levelEnd?.let { round(it, 0).toInt() },
        ), at)
    }

    private fun disconnect() {
        runCatching { link?.close() }
        link = null
        elm = null
    }

    fun close() {
        disconnect()
        policy.close()?.let { endTrip(it) }
        mode = Mode.NOT_CONNECTED
        goQuiet()
        sink.state("status", mode.text)
        sink.state("connected", false)
    }
}
