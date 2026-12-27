package dev.boltbridge.ha

import dev.boltbridge.core.Entities
import dev.boltbridge.core.Entity
import dev.boltbridge.core.Sink
import dev.boltbridge.core.Units
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

/** Small bits of text that survive the app being closed. */
interface Keep {
    var registered: Set<String>
    var pendingEvents: String
}

/**
 * Holds what Home Assistant hasn't been told yet. Only the newest value of each sensor is kept, so a
 * dead spot doesn't cause a flood afterwards. Events are kept in order until they get through.
 */
class Outbox(
    private val units: Units,
    private val keep: Keep,
    private val post: (JSONObject) -> HttpReply,
    private val log: (String) -> Unit,
) : Sink {
    private val waiting = LinkedHashMap<String, Any>()
    private val sent = HashMap<String, Any>()
    private var lastFullMs = 0L
    private val events = ArrayDeque<JSONObject>()
    private var lastError = ""

    @Volatile var lastOkMs = 0L; private set
    /** Set when Home Assistant no longer knows this app and the user has to sign in again. */
    @Volatile var rejected = false; private set

    init {
        runCatching { JSONArray(keep.pendingEvents).let { a -> for (i in 0 until a.length()) events += a.getJSONObject(i) } }
    }

    @Synchronized override fun state(id: String, value: Any) {
        if (sent[id] == value) waiting.remove(id) else waiting[id] = value
    }

    @Synchronized override fun event(name: String, data: Map<String, Any?>, atMs: Long) {
        val d = JSONObject()
        for ((k, v) in data) if (v != null) d.put(k, v)
        d.put("occurred_at", Instant.ofEpochMilli(atMs).toString())
        events += JSONObject().put("event_type", "bolt_bridge_$name").put("event_data", d)
        while (events.size > 50) events.removeFirst()
        saveEvents()
    }

    @Synchronized fun isEmpty() = waiting.isEmpty() && events.isEmpty()

    @Synchronized private fun saveEvents() { keep.pendingEvents = JSONArray(events.toList()).toString() }
    @Synchronized private fun snapshot() = LinkedHashMap(waiting)
    @Synchronized private fun firstEvent() = events.firstOrNull()
    @Synchronized private fun dropEvent(e: JSONObject) { events.remove(e); saveEvents() }
    @Synchronized private fun markSent(id: String, value: Any) {
        sent[id] = value
        if (waiting[id] == value) waiting.remove(id)
    }

    /** Sends everything waiting. Returns false if some of it has to be tried again. */
    fun flush(nowMs: Long): Boolean {
        if (rejected) return false
        try {
            resendIfDue(nowMs)
            val batch = snapshot()
            for ((id, value) in batch.filterKeys { it !in keep.registered }) register(Entities.byId.getValue(id), value)
            val updates = batch.filterKeys { it in keep.registered && sent[it] != batch[it] }
            if (updates.isNotEmpty()) update(updates)
            while (true) {
                val e = firstEvent() ?: break
                call("fire_event", e)
                dropEvent(e)
            }
            if (batch.isNotEmpty()) lastOkMs = nowMs
            if (lastError.isNotEmpty()) log("Home Assistant is reachable again")
            lastError = ""
            return true
        } catch (e: IOException) {
            val m = "Home Assistant: ${e.message}"
            if (m != lastError) log(m)
            lastError = m
            return false
        }
    }

    /** Repeats everything now and then, in case Home Assistant restarted and lost something. */
    @Synchronized private fun resendIfDue(nowMs: Long) {
        if (lastFullMs == 0L) lastFullMs = nowMs
        if (nowMs - lastFullMs < 300_000) return
        for ((id, value) in sent) waiting.putIfAbsent(id, value)
        sent.clear()
        lastFullMs = nowMs
    }

    private fun register(e: Entity, value: Any) {
        val data = JSONObject().put("unique_id", e.id).put("name", e.name).put("icon", e.icon)
            .put("type", if (e.binary) "binary_sensor" else "sensor").put("state", value)
        e.unit(units)?.let { data.put("unit_of_measurement", it) }
        e.deviceClass?.let { data.put("device_class", it) }
        e.stateClass?.let { data.put("state_class", it) }
        if (e.diagnostic) data.put("entity_category", "diagnostic")
        val r = parseObject(call("register_sensor", data).body)
        if (r?.optBoolean("success") != true) return unknownToHa()
        keep.registered = keep.registered + e.id
        markSent(e.id, value)
    }

    private fun update(values: Map<String, Any>) {
        val list = JSONArray()
        for ((id, value) in values) {
            val e = Entities.byId.getValue(id)
            list.put(JSONObject().put("unique_id", id).put("type", if (e.binary) "binary_sensor" else "sensor")
                .put("state", value).put("icon", e.icon))
        }
        val r = parseObject(call("update_sensor_states", list).body) ?: return unknownToHa()
        for ((id, value) in values) {
            val one = r.optJSONObject(id) ?: continue
            when {
                one.optBoolean("success") -> markSent(id, value)
                // Deleted in Home Assistant: add it back on the next pass.
                one.optJSONObject("error")?.optString("code") == "not_registered" -> keep.registered = keep.registered - id
                else -> { log("$id wasn't accepted: ${one.optJSONObject("error")?.optString("message")}"); markSent(id, value) }
            }
        }
    }

    /** Home Assistant answers unknown upload addresses with an empty OK. */
    private fun unknownToHa() {
        rejected = true
        throw IOException("it no longer recognises this app; sign in again")
    }

    private fun call(type: String, data: Any): HttpReply {
        val r = post(JSONObject().put("type", type).put("data", data))
        if (r.code == 410) unknownToHa()
        if (r.code !in 200..299) throw IOException("answered ${r.code}")
        return r
    }
}
