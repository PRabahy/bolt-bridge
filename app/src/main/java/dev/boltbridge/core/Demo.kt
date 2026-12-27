package dev.boltbridge.core

import dev.boltbridge.obd.SimCar
import dev.boltbridge.obd.SimTransport

/**
 * A pretend car driving, parking and charging, so the app can be tried without a car, a dongle or
 * Home Assistant. It runs the same code as a real session, but nothing leaves the phone.
 */
class Demo(val units: Units, private val startMs: Long) {
    private val car = SimCar()
    private var simMs = startMs
    private val lines = ArrayDeque<String>()

    private val sink = object : Sink {
        override fun state(id: String, value: Any) {}
        override fun event(name: String, data: Map<String, Any?>, atMs: Long) =
            add("event: bolt_bridge_$name")
    }
    private val engine = Engine({ SimTransport(car) }, sink, units, { simMs }, { car.speedKmh > 0 }, { if (!it.contains(':') || it.startsWith("trip")) add(it) })

    val values get() = engine.values
    val mode get() = engine.mode
    @Synchronized fun log() = lines.toList()
    @Synchronized private fun add(s: String) { lines += s; while (lines.size > 8) lines.removeFirst() }

    /** Moves the pretend car on by [STEP_MS] and reads it. */
    fun step() {
        simMs += STEP_MS
        car.play((simMs - startMs) / 1000)
        engine.step()
    }

    fun close() = engine.close()

    companion object {
        const val SPEEDUP = 20
        /** Real time between steps. */
        const val TICK_MS = 500L
        const val STEP_MS = TICK_MS * SPEEDUP
    }
}
