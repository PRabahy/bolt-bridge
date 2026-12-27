package dev.boltbridge

import dev.boltbridge.core.*
import dev.boltbridge.ha.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

private fun items(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }

class HaTest {
    private class Mem : Keep { override var registered = setOf<String>(); override var pendingEvents = "[]" }
    private class FakeHa { val calls = ArrayList<JSONObject>(); var mode = "ok"; val known = HashSet<String>()
        fun post(o: JSONObject): HttpReply { if (mode == "down") throw IOException("no network"); if (mode == "gone") return HttpReply(200, ""); if (mode == "500") return HttpReply(500, "")
            calls += o
            return when (o.getString("type")) {
                "register_sensor" -> { known += o.getJSONObject("data").getString("unique_id"); HttpReply(201, """{"success":true}""") }
                "update_sensor_states" -> { val r = JSONObject(); for (x in items(o.getJSONArray("data"))) { val id = x.getString("unique_id")
                    r.put(id, if (id in known) JSONObject("""{"success":true}""") else JSONObject("""{"success":false,"error":{"code":"not_registered","message":"x"}}""")) }; HttpReply(200, r.toString()) }
                else -> HttpReply(200, "{}") } }
        fun types() = calls.map { it.getString("type") } }
    private val ha = FakeHa(); private val mem = Mem()
    private fun box() = Outbox(Units(true, true), mem, ha::post) {}

    @Test fun registersOnceThenOnlySendsChanges() {
        val b = box(); b.state("temp", 50L); assertTrue(b.flush(1))
        val d = ha.calls[0].getJSONObject("data"); assertEquals("°F", d.getString("unit_of_measurement")); assertEquals(50, d.getInt("state"))
        b.state("temp", 50L); assertTrue(b.isEmpty()); b.flush(2); assertEquals(1, ha.calls.size)
        b.state("temp", 51L); b.state("temp", 52L); b.flush(3); assertEquals(listOf("register_sensor", "update_sensor_states"), ha.types())
        assertEquals(52, ha.calls[1].getJSONArray("data").getJSONObject(0).getInt("state")); assertTrue(b.isEmpty())
    }
    @Test fun deadSpotKeepsNewestValueAndEveryEvent() {
        val b = box(); ha.mode = "down"; b.state("speed", 30L); b.event("trip_started", mapOf("battery_level" to 48, "x" to null), 0); assertFalse(b.flush(1))
        b.state("speed", 40L); b.event("trip_ended", mapOf("distance" to 3.2), 60_000)
        ha.mode = "ok"; val again = box(); again.state("speed", 41L); assertTrue(again.flush(2)) // even after the app was closed
        assertEquals(listOf("register_sensor", "fire_event", "fire_event"), ha.types()); assertTrue(again.isEmpty()); assertEquals("[]", mem.pendingEvents)
        val e = ha.calls[1].getJSONObject("data"); assertEquals("bolt_bridge_trip_started", e.getString("event_type")); assertEquals("1970-01-01T00:00:00Z", e.getJSONObject("event_data").getString("occurred_at"))
    }
    @Test fun sensorDeletedInHomeAssistantComesBack() {
        val b = box(); b.state("speed", 30L); b.flush(1); ha.known.clear(); b.state("speed", 31L); b.flush(2); assertFalse(b.isEmpty()); b.flush(3); assertTrue(b.isEmpty())
        assertEquals("register_sensor", ha.types().last())
    }
    @Test fun removedAppIsNoticedButServerErrorsAreRetried() {
        val b = box(); ha.mode = "500"; b.state("speed", 1L); assertFalse(b.flush(1)); assertFalse(b.rejected); ha.mode = "gone"; b.flush(2); assertTrue(b.rejected)
    }
    @Test fun everythingIsRepeatedEveryFiveMinutes() {
        val b = box(); b.state("speed", 30L); b.state("level", 48L); b.flush(1000); b.flush(200_000); assertEquals(2, ha.calls.size)
        b.state("speed", 31L); b.flush(302_000); val d = ha.calls.last().getJSONArray("data"); assertEquals(2, d.length())
        assertEquals(setOf("31", "48"), items(d).map { it.get("state").toString() }.toSet()); assertTrue(b.isEmpty()); b.flush(303_000); assertEquals(3, ha.calls.size)
    }
    @Test fun signInAddresses() {
        assertEquals("https://ha.example:8123", SignIn(" ha.example:8123/lovelace ", false).baseUrl)
        assertThrows(IllegalArgumentException::class.java) { SignIn("http://ha.example", false) }
        assertThrows(IllegalArgumentException::class.java) { SignIn("", false) }
        val s = SignIn("https://ha.example", false)
        assertEquals("a/b", s.codeFrom("https://ha.example/?bolt_bridge=1&code=a%2Fb&state=${s.state}"))
        assertNull(s.codeFrom("https://ha.example/?bolt_bridge=1&code=x&state=wrong")); assertNull(s.codeFrom("https://evil.example/?bolt_bridge=1&code=x&state=${s.state}"))
    }
    @Test fun sharedLogHidesWhereHomeAssistantIs() {
        val text = "failed to connect to ha.example/203.0.113.9 (port 8123) from /10.0.0.5 (port 40112) after 10000ms\n" +
            "failed to connect to HA.example/2001:db8::7 (port 8123)\nUnable to resolve host \"ha.example\"\nvoltage 7E4 22436B: 02B8 = 348.0"
        val out = hideAddresses(text, "https://ha.example:8123")
        for (secret in listOf("ha.example", "203.0", "10.0.0.5", "2001:", "db8")) assertFalse(secret, out.contains(secret, true))
        assertTrue(out, out.endsWith("voltage 7E4 22436B: 02B8 = 348.0")); assertTrue(out, out.contains("(port 8123)"))
        assertEquals("trip ended: 9.8 mi", hideAddresses("trip ended: 9.8 mi", null))
    }
}
