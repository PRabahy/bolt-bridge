package dev.boltbridge.core

data class TripSummary(
    val startMs: Long, val endMs: Long, val km: Double,
    val usedKwh: Double, val recoveredKwh: Double,
    val levelStart: Double?, val levelEnd: Double?,
) {
    val netKwh get() = usedKwh - recoveredKwh
    val minutes get() = (endMs - startMs) / 60_000.0
    val kmPerKwh get() = if (netKwh > 0.05 && km > 0.5) km / netKwh else null
}

/** Adds up distance and energy from speed and power samples. */
class Trip(private val startMs: Long) {
    private var km = 0.0
    private var used = 0.0
    private var recovered = 0.0
    private var levelStart: Double? = null
    private var levelEnd: Double? = null
    private var lastSpeed: Pair<Long, Double>? = null
    private var lastPower: Pair<Long, Double>? = null

    fun sample(now: Long, speedKmh: Double?, powerKw: Double?, level: Double?) {
        if (speedKmh != null) {
            km += area(lastSpeed, now, speedKmh)
            lastSpeed = now to speedKmh
        }
        if (powerKw != null) {
            val e = area(lastPower, now, powerKw)
            if (e >= 0) used += e else recovered -= e
            lastPower = now to powerKw
        }
        if (level != null) {
            if (levelStart == null) levelStart = level
            levelEnd = level
        }
    }

    /** Per-hour value times hours, averaged between two samples. Long gaps aren't guessed at. */
    private fun area(last: Pair<Long, Double>?, now: Long, value: Double): Double {
        val gap = now - (last ?: return 0.0).first
        return if (gap in 1..MAX_GAP_MS) (last.second + value) / 2 * gap / 3_600_000.0 else 0.0
    }

    fun summary(endMs: Long) = TripSummary(startMs, endMs, km, used, recovered, levelStart, levelEnd)

    companion object { const val MAX_GAP_MS = 15_000L }
}
