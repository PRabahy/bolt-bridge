package dev.boltbridge

import dev.boltbridge.core.*
import dev.boltbridge.obd.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SessionTest {
    private class Recorder : Sink {
        val states = HashMap<String, Any>(); val events = ArrayList<Triple<String, Map<String, Any?>, Long>>()
        override fun state(id: String, value: Any) { states[id] = value }
        override fun event(name: String, data: Map<String, Any?>, atMs: Long) { events += Triple(name, data, atMs) }
        fun names() = events.map { it.first }
    }
    private inner class World(var carBt: Boolean? = true) {
        val car = SimCar(); val out = Recorder(); var now = 1_000_000L; var last: Decision? = null; val log = ArrayList<String>()
        val engine = Engine({ if (car.linkBroken) throw IOException("no dongle"); SimTransport(car) }, out, Units(true, true), { now }, { carBt }, { log += it })
        /** Runs as the service would, but on pretend time. Returns the reason if the session ended. */
        fun run(seconds: Int): String? {
            val end = now + seconds * 1000L
            while (now < end) { val d = engine.step(); last = d; now += d.waitMs; d.stop?.let { return it } }
            return null
        }
    }

    @Test fun aDriveIsMeasuredAndReported() {
        val w = World(); w.car.speedKmh = 60; w.car.amps = -40.0; w.car.volts = 350.0
        assertNull(w.run(1800))
        assertEquals("driving", w.out.states["status"]); assertEquals(14.0, w.out.states["power"])
        assertEquals(37L, w.out.states["speed"]); assertEquals(52L, w.out.states["outside"])
        w.car.speedKmh = 0; w.car.awake = false; w.carBt = false
        w.run(120)
        assertEquals(listOf("trip_started", "trip_ended"), w.out.names())
        val e = w.out.events[1].second
        assertEquals(18.6, e["distance"] as Double, .15); assertEquals(7.0, e["energy_kwh"] as Double, .05)
        assertEquals(2.7, e["efficiency"] as Double, .11); assertEquals(30, e["minutes"])
        assertEquals("parked", w.out.states["status"])
        for (id in listOf("speed", "power", "heater", "charging")) assertEquals(id, "unavailable", w.out.states[id])
        assertEquals(48L, w.out.states["level"])
    }
    @Test fun brakingCountsAsRecovered() {
        val w = World(); w.car.speedKmh = 60; w.car.amps = 40.0; w.run(900)
        assertEquals(-14.0, w.out.states["power"]); assertEquals(3.5, w.out.states["trip_recovered"] as Double, .05)
    }
    @Test fun leavesASleepingCarAlone() {
        val w = World(); w.car.speedKmh = 50; w.run(60)
        w.car.speedKmh = 0; w.car.awake = false; w.carBt = false
        val from = w.now
        assertEquals("nothing happening", w.run(3600)); assertTrue((w.now - from) / 60_000 in 9..12)
    }
    @Test fun aStopAtLightsOrADroppedLinkDoesNotSplitTheTrip() {
        val w = World(); w.car.speedKmh = 50; w.run(120); w.car.speedKmh = 0; w.run(120); w.car.speedKmh = 50; w.run(60)
        w.car.linkBroken = true; w.run(90); w.car.linkBroken = false; w.run(120)
        assertEquals(listOf("trip_started"), w.out.names()); assertEquals(true, w.out.states["connected"])
    }
    @Test fun chargingIsReportedOnceAndFollowed() {
        val w = World(); w.car.speedKmh = 50; w.run(60); w.car.speedKmh = 0; w.carBt = false; w.run(60)
        w.car.amps = 18.0; w.car.acVolts = 240; w.car.acAmps = 30.0; w.car.chargerAmps = 19.0
        assertNull(w.run(3 * 3600)); assertEquals("charging", w.out.states["status"]); assertEquals(true, w.out.states["charging"])
        assertEquals(6.7, w.out.states["charge_power"] as Double, .1); assertEquals(60_000L, w.last!!.waitMs)
        w.car.chargerAmps = 0.0; w.car.amps = -1.0
        assertEquals("nothing happening", w.run(3600))
        assertEquals(listOf("trip_started", "trip_ended", "charging_started", "charging_stopped"), w.out.names())
    }
    @Test fun aNewTripDoesNotShowTheLastOnesEfficiency() {
        val w = World(null); w.car.speedKmh = 60; w.car.amps = -40.0; w.run(600); assertEquals(2.7, w.out.states["trip_efficiency"] as Double, .11)
        w.car.speedKmh = 0; w.run(660); assertEquals("trip_ended", w.out.names().last())
        w.car.speedKmh = 60; w.run(5); assertEquals("unavailable", w.out.states["trip_efficiency"]); assertNull(w.engine.values["trip_efficiency"])
    }
    @Test fun lowTwelveVoltBatteryEndsIt() {
        val w = World(); w.car.aux = 11.7; assertEquals("12V battery is low", w.run(600))
    }
    @Test fun givesUpWithoutADongle() {
        val w = World(); w.car.linkBroken = true; assertEquals("dongle not reachable", w.run(3600))
        assertEquals(1, w.log.count { it == "no dongle" })
    }
    @Test fun stoppingMidTripStillReportsIt() {
        val w = World(); w.car.speedKmh = 50; w.run(300); w.engine.close()
        assertEquals("trip_ended", w.out.names().last()); assertEquals(false, w.out.states["connected"]); assertEquals("unavailable", w.out.states["speed"])
    }
    @Test fun longGapsAreNotGuessed() {
        val t = Trip(0); t.sample(0, 100.0, 10.0, 50.0); t.sample(120_000, 100.0, 10.0, 49.0)
        assertEquals(0.0, t.summary(120_000).km, 0.0)
    }
}
