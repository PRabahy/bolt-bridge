package dev.boltbridge

import dev.boltbridge.core.*
import org.junit.Assert.*
import org.junit.Test

class DemoTest {
    @Test fun drivesParksChargesAndGoesRoundAgain() {
        val d = Demo(Units(true, true), 1_000_000L)
        val modes = LinkedHashSet<Mode>(); val log = ArrayList<String>()
        var trip = 0.0; var charge = 0.0
        repeat(2 * 224 + 20) {
            d.step(); modes += d.mode; for (l in d.log()) if (log.lastOrNull() != l && l.startsWith("event")) log += l
            if (d.mode == Mode.DRIVING) trip = maxOf(trip, d.values["trip_distance"] ?: 0.0)
            charge = maxOf(charge, d.values["charge_power"] ?: 0.0)
            assertTrue(d.values["level"].toString(), (d.values["level"] ?: 60.0) in 57.0..63.0)
        }
        assertTrue(modes.toString(), modes.containsAll(listOf(Mode.DRIVING, Mode.CHARGING)))
        assertTrue("trip $trip km", trip in 12.0..18.0); assertTrue("charge $charge kW", charge in 6.0..7.5)
        for (e in listOf("trip_started", "trip_ended", "charging_started", "charging_stopped")) assertTrue(e, log.contains("event: bolt_bridge_$e"))
        d.close(); assertNull(d.values["speed"])
    }
}
