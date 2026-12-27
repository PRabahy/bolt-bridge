package dev.boltbridge.obd

/** How often a value is read while the car is on. */
enum class Rate(val everyMs: Long) { FAST(0), MEDIUM(20_000), SLOW(90_000) }

class Pid(
    val key: String,
    val pid: String,
    val ecu: String,
    val rate: Rate,
    private val bytes: Int,
    private val range: ClosedFloatingPointRange<Double>,
    private val formula: (IntArray) -> Double,
) {
    /** Null when the reply is too short or the value is impossible. */
    fun decode(data: IntArray): Double? =
        if (data.size < bytes) null else formula(data).takeIf { it in range }
}

/**
 * Bolt EV readings, in metric units.
 * Formulas come from the Bolt EV PID list by Sean Graham, https://allev.info/boltpids/
 * (copyright 2020). This file is under the same license, CC BY-NC-SA 2.5 CA, not MIT: see NOTICE.md.
 * The list's 2241C4 "high voltage" is left out: it reads about 150 V on a 2019 car whose pack is at 345 V.
 */
object BoltPids {
    private fun u16(d: IntArray) = (d[0] * 256 + d[1]).toDouble()
    private fun s16(d: IntArray) = (d[0] * 256 + d[1]).toShort().toDouble()
    private fun temp(d: IntArray) = d[0] - 40.0
    /** Starts above -40: a car that's shutting down sends an empty 0, which would read as -40 degrees. */
    private const val COLDEST = -39.0

    val all = listOf(
        Pid("speed", "22000D", "7E0", Rate.FAST, 1, 0.0..200.0) { it[0].toDouble() },
        Pid("current", "2240D4", "7E7", Rate.FAST, 2, -600.0..600.0) { s16(it) / 20 },
        // Below 270 V is the wiring losing its charge as the car switches off, not the 96-cell pack.
        Pid("voltage", "22436B", "7E4", Rate.FAST, 2, 270.0..450.0) { u16(it) / 2 },

        Pid("level", "228334", "7E4", Rate.MEDIUM, 1, 0.0..100.0) { it[0] * 100.0 / 255 },
        Pid("level_raw", "2243AF", "7E4", Rate.MEDIUM, 2, 0.0..100.0) { u16(it) * 100 / 65535 },
        Pid("charging_code", "224531", "7E4", Rate.MEDIUM, 1, 0.0..255.0) { it[0].toDouble() },
        Pid("ac_voltage", "224368", "7E4", Rate.MEDIUM, 1, 0.0..510.0) { it[0] * 2.0 },
        Pid("ac_current", "224369", "7E4", Rate.MEDIUM, 1, 0.0..51.0) { it[0] * 0.2 },
        Pid("charger_current", "22436C", "7E4", Rate.MEDIUM, 2, -200.0..200.0) { s16(it) / 20 },
        Pid("dcfc_current", "224424", "7E4", Rate.MEDIUM, 2, -256.0..256.0) { (u16(it) - 32768) / 128 },
        Pid("heater", "2241B4", "7E4", Rate.MEDIUM, 2, -500.0..10000.0) { s16(it) },
        Pid("aircon", "2241B2", "7E4", Rate.MEDIUM, 2, 0.0..10000.0) { u16(it) },
        Pid("battery_heater", "2241B6", "7E4", Rate.MEDIUM, 2, 0.0..5000.0) { u16(it) },
        Pid("aux_voltage", "220042", "7E0", Rate.MEDIUM, 2, 5.0..17.0) { u16(it) / 1000 },
        Pid("gear_code", "222889", "7E1", Rate.MEDIUM, 1, 0.0..255.0) { it[0].toDouble() },

        Pid("temp", "22434F", "7E4", Rate.SLOW, 1, COLDEST..90.0, ::temp),
        Pid("temp_max", "224349", "7E4", Rate.SLOW, 1, COLDEST..90.0, ::temp),
        Pid("temp_min", "22434A", "7E4", Rate.SLOW, 1, COLDEST..90.0, ::temp),
        Pid("cell_max", "22432B", "7E4", Rate.SLOW, 2, 2.0..4.5) { u16(it) / 1666.666 },
        Pid("cell_min", "224329", "7E4", Rate.SLOW, 2, 2.0..4.5) { u16(it) / 1666.666 },
        Pid("capacity", "2245F9", "7E4", Rate.SLOW, 2, 50.0..300.0) { u16(it) / 100 },
        Pid("last_charge", "22437F", "7E4", Rate.SLOW, 2, 0.0..655.35) { u16(it) / 100 },
        Pid("charges", "2243A5", "7E4", Rate.SLOW, 2, 0.0..65535.0) { u16(it) },
        Pid("outside", "220046", "7E0", Rate.SLOW, 1, COLDEST..80.0, ::temp),
    )
}
