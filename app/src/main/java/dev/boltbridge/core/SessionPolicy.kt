package dev.boltbridge.core

enum class Mode(val text: String) {
    DRIVING("driving"), ON("on"), CHARGING("charging"), PARKED("parked"), NOT_CONNECTED("not connected")
}

/** What was seen in one round of readings. */
data class Seen(
    val now: Long,
    /** The dongle is connected. */
    val connected: Boolean,
    /** The car answered at least one request. */
    val answering: Boolean,
    val speedKmh: Double? = null,
    val charging: Boolean = false,
    /** Whether the car's own Bluetooth is connected to the phone; null if no car was chosen. */
    val carLink: Boolean? = null,
    val auxVolts: Double? = null,
)

data class Decision(
    val mode: Mode,
    val waitMs: Long,
    val tripStarted: Boolean = false,
    /** Time the car last moved, when a trip has just ended. */
    val tripEndedAt: Long? = null,
    val chargingStarted: Boolean = false,
    val chargingStopped: Boolean = false,
    /** Why the session should end, or null to carry on. */
    val stop: String? = null,
)

/**
 * Decides how often to read the car and when to leave it alone. Reading can keep the car's
 * computers awake and drain its 12V battery, so everything here ends in stopping.
 */
class SessionPolicy(private val startMs: Long) {
    private var inTrip = false
    private var charging = false
    private var notChargingCount = 0
    private var lastMoving = startMs
    private var lastAnswer = startMs
    private var lastConnected = startMs
    /** Last time there was a reason to be here: moving, charging, or the car's Bluetooth connected. */
    private var lastReason = startMs

    fun next(s: Seen): Decision {
        val now = s.now
        val moving = s.answering && (s.speedKmh ?: 0.0) > 0.5
        if (s.connected) lastConnected = now
        if (s.answering) lastAnswer = now
        if (moving) lastMoving = now

        val tripStarted = moving && !inTrip
        if (tripStarted) inTrip = true

        var chargingStarted = false
        var chargingStopped = false
        if (s.answering) {
            if (s.charging && !moving) {
                notChargingCount = 0
                if (!charging) { charging = true; chargingStarted = true }
            } else if (charging && (++notChargingCount >= 2 || moving)) {
                // Two in a row, so one odd reading doesn't report a stop.
                charging = false; chargingStopped = true; notChargingCount = 0
            }
        }

        var tripEndedAt: Long? = null
        if (inTrip && !moving) {
            val still = now - lastMoving
            val over = chargingStarted ||
                still >= 10 * MIN ||
                now - lastAnswer >= 3 * MIN ||
                (s.carLink == false && still >= 20 * SEC)
            if (over) { inTrip = false; tripEndedAt = lastMoving }
        }

        if (moving || (s.answering && s.charging) || (s.carLink == true && s.answering)) lastReason = now

        val mode = when {
            !s.connected -> Mode.NOT_CONNECTED
            inTrip -> Mode.DRIVING
            s.answering && charging -> Mode.CHARGING
            s.answering && s.carLink != false -> Mode.ON
            else -> Mode.PARKED
        }

        val idle = now - lastReason
        val stop = when {
            inTrip -> null
            s.answering && !charging && !moving && (s.auxVolts ?: 99.0) < 12.0 -> "12V battery is low"
            !s.connected && now - lastConnected >= 10 * MIN -> "dongle not reachable"
            idle >= (if (s.carLink == null) 20 else 10) * MIN -> "nothing happening"
            else -> null
        }

        val wait = when {
            !s.connected -> if (now - lastConnected < 2 * MIN) 8 * SEC else 45 * SEC
            mode == Mode.DRIVING -> SEC
            mode == Mode.CHARGING -> 60 * SEC
            mode == Mode.ON && (s.carLink == true || idle < 5 * MIN) -> 2 * SEC
            else -> 60 * SEC
        }
        return Decision(mode, wait, tripStarted, tripEndedAt, chargingStarted, chargingStopped, stop)
    }

    /** Call when the session is closed from outside, so an open trip is still reported. */
    fun close(): Long? = if (inTrip) { inTrip = false; lastMoving } else null

    private companion object { const val SEC = 1000L; const val MIN = 60_000L }
}
