package dev.boltbridge

import dev.boltbridge.obd.*
import org.junit.Assert.*
import org.junit.Test

class ObdTest {
    private fun decode(key: String, vararg b: Int) = BoltPids.all.first { it.key == key }.decode(b)
    private fun data(pid: String, text: String) = (Elm327.parse(pid, text) as Reply.Data).bytes.toList()

    @Test fun parsesCleanSpacedAndEchoedReplies() {
        assertEquals(listOf(0x7B), data("228334", "6283347B"))
        assertEquals(listOf(0x7B), data("228334", "62 83 34 7B \r"))
        assertEquals(listOf(0xFF, 0x53), data("2240D4", "2240D4\r6240D4FF53\r"))
        assertEquals(listOf(0x7B), data("228334", "SEARCHING...\r6283347B"))
        assertEquals(listOf(0x7B), data("228334", "7F2278\r6283347B"))
    }
    @Test fun rejectsWrongOrMissingReplies() {
        // A late reply to an earlier request must not be taken for this one.
        assertTrue(Elm327.parse("228334", "62436B02B8") is Reply.NoAnswer)
        assertEquals(Reply.NoAnswer("NODATA"), Elm327.parse("228334", "NO DATA"))
        assertTrue(Elm327.parse("228334", "CAN ERROR") is Reply.NoAnswer)
        assertTrue(Elm327.parse("228334", "628334") is Reply.NoAnswer)
        assertTrue(Elm327.parse("228334", "6283347") is Reply.NoAnswer)
        assertEquals(Reply.Refused("31"), Elm327.parse("228334", "7F2231"))
    }
    /** Values Torque showed on a real 2019 car. */
    @Test fun matchesTorqueOnTheRealCar() {
        assertEquals(48.235, decode("level", 0x7B)!!, .001)
        assertEquals(-8.65, decode("current", 0xFF, 0x53)!!, .001)
        assertEquals(103.6, decode("current", 0x08, 0x18)!!, .001)
        assertEquals(348.0, decode("voltage", 0x02, 0xB8)!!, .001)
        assertEquals(178.57, decode("capacity", 0x45, 0xC1)!!, .001)
        assertEquals(3.6402, decode("cell_max", 0x17, 0xB3)!!, .001)
        assertEquals(12.898, decode("aux_voltage", 0x32, 0x62)!!, .001)
        assertEquals(42.46, decode("last_charge", 0x10, 0x96)!!, .001)
        assertEquals(400.0, decode("charges", 0x01, 0x90)!!, .001)
        assertEquals(11.0, decode("outside", 51)!!, .001)
        assertEquals(0.0, decode("dcfc_current", 0x80, 0x00)!!, .001)
    }
    @Test fun impossibleOrShortValuesAreDropped() {
        assertNull(decode("voltage", 0, 0)); assertNull(decode("voltage", 2))
        assertNull(decode("cell_max", 0xFF, 0xFF))
    }
    /** Seen on a real car just after parking. */
    @Test fun anEmptyTemperatureIsNotMinusForty() {
        for (k in listOf("outside", "temp", "temp_max", "temp_min")) {
            assertNull(k, decode(k, 0)); assertEquals(-39.0, decode(k, 1)!!, .001); assertEquals(0.0, decode(k, 40)!!, .001)
        }
    }
    /** Seen on a real car as it switched off; about 290 V is still a real, nearly empty pack. */
    @Test fun voltageWhileSwitchingOffIsIgnored() {
        assertNull(decode("voltage", 0x01, 0x9E)); assertEquals(290.0, decode("voltage", 0x02, 0x44)!!, .001)
    }
    @Test fun neverSendsAnythingButReads() {
        assertTrue(BoltPids.all.all { it.pid.length == 6 && it.pid.startsWith("22") })
        assertEquals(BoltPids.all.size, BoltPids.all.map { it.key }.toSet().size)
        val sim = SimTransport(SimCar()); val e = Elm327(sim); e.init()
        for (p in BoltPids.all) assertTrue(p.key, e.query(p.ecu, p.pid) is Reply.Data)
        assertTrue(sim.received.all { it.startsWith("AT") || it.startsWith("22") })
        assertThrows(IllegalArgumentException::class.java) { e.query("7E4", "2F1234") }
    }
}
