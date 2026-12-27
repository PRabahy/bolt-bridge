package dev.boltbridge.obd

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue

/** What the pretend car is doing. Values are raw, as the car would send them. */
class SimCar {
    @Volatile var awake = true
    @Volatile var speedKmh = 0
    @Volatile var amps = -5.0
    @Volatile var volts = 350.0
    @Volatile var level = 0.48
    @Volatile var acVolts = 0
    @Volatile var acAmps = 0.0
    @Volatile var chargerAmps = 0.0
    @Volatile var aux = 12.9
    @Volatile var linkBroken = false

    private fun h16(v: Int) = "%04X".format(v and 0xFFFF)
    private fun h8(v: Int) = "%02X".format(v and 0xFF)

    fun answer(ecu: String, pid: String): String {
        if (!awake) return "NO DATA"
        val data = when (ecu to pid) {
            "7E0" to "22000D" -> h8(speedKmh)
            "7E7" to "2240D4" -> h16((amps * 20).toInt())
            "7E4" to "22436B" -> h16((volts * 2).toInt())
            "7E4" to "228334" -> h8((level * 255).toInt())
            "7E4" to "2243AF" -> h16((level * 65535).toInt())
            "7E4" to "224531" -> h8(if (chargerAmps > 0) 2 else 0)
            "7E4" to "224368" -> h8(acVolts / 2)
            "7E4" to "224369" -> h8((acAmps * 5).toInt())
            "7E4" to "22436C" -> h16((chargerAmps * 20).toInt())
            "7E4" to "224424" -> h16(32768)
            "7E4" to "2241B4" -> h16(1300)
            "7E4" to "2241B2" -> h16(800)
            "7E4" to "2241B6" -> h16(0)
            "7E0" to "220042" -> h16((aux * 1000).toInt())
            "7E1" to "222889" -> h8(1)
            "7E4" to "22434F" -> h8(50)
            "7E4" to "224349" -> h8(51)
            "7E4" to "22434A" -> h8(49)
            "7E4" to "22432B" -> h16((3.64 * 1666.666).toInt())
            "7E4" to "224329" -> h16((3.62 * 1666.666).toInt())
            "7E4" to "2245F9" -> h16(17500)
            "7E4" to "22437F" -> h16(2150)
            "7E4" to "2243A5" -> h16(400)
            "7E0" to "220046" -> h8(51)
            else -> return "7F2231"
        }
        return "62" + pid.substring(2) + data
    }

    /** A 15 minute drive, a short stop, then 20 minutes of charging, over and over. */
    fun play(seconds: Long) {
        val s = seconds % CYCLE
        val driving = s < DRIVE
        val chargingFor = (s - DRIVE - STOP).coerceAtLeast(0)
        // Speeds up, slows down and brakes, so power goes both ways.
        val wave = kotlin.math.sin(s / 40.0)
        speedKmh = if (driving) (60 + 25 * wave).toInt() else 0
        amps = when { driving && s % 90 >= 75 -> 60.0; driving -> -45.0 - 20 * wave; chargingFor > 0 -> 19.0; else -> -2.0 }
        acVolts = if (chargingFor > 0) 240 else 0
        acAmps = if (chargingFor > 0) 30.0 else 0.0
        chargerAmps = if (chargingFor > 0) 19.5 else 0.0
        level = 0.62 - 0.035 * minOf(s, DRIVE) / DRIVE + 0.035 * chargingFor / CHARGE
    }

    companion object {
        const val DRIVE = 900L
        const val STOP = 120L
        const val CHARGE = 1200L
        const val CYCLE = DRIVE + STOP + CHARGE

        /** Drives for a minute, parks and charges. Used by test builds to try the whole app without a car. */
        val shared by lazy { SimCar().also { car ->
            Thread({
                val t0 = System.nanoTime()
                while (true) {
                    val s = (System.nanoTime() - t0) / 1_000_000_000
                    when {
                        s < 60 -> { car.speedKmh = 72; car.amps = if (s % 20 < 15) -60.0 else 40.0 }
                        s < 90 -> { car.speedKmh = 0; car.amps = -3.0 }
                        else -> { car.speedKmh = 0; car.amps = 18.0; car.acVolts = 240; car.acAmps = 30.0; car.chargerAmps = 19.0 }
                    }
                    Thread.sleep(500)
                }
            }, "sim-car").apply { isDaemon = true }.start()
        } }
    }
}

/** A pretend ELM327 v1.5 clone, echo and all. */
class SimTransport(private val car: SimCar, private val latencyMs: Long = 0) : Transport {
    private val queue = LinkedBlockingQueue<Int>()
    private val line = StringBuilder()
    private var echo = true
    private var spaces = true
    private var ecu = "7DF"
    val received = mutableListOf<String>()

    override val input = object : InputStream() {
        override fun available(): Int { check(); return queue.size }
        override fun read(): Int { check(); return queue.take() }
    }
    override val output = object : OutputStream() {
        override fun write(b: Int) {
            check()
            if (b == '\r'.code) { handle(line.toString()); line.clear() } else line.append(b.toChar())
        }
    }

    private fun check() { if (car.linkBroken) throw IOException("socket closed") }

    private fun handle(cmd: String) {
        received += cmd
        if (latencyMs > 0) Thread.sleep(latencyMs)
        val reply = when {
            cmd == "ATZ" -> { echo = true; spaces = true; "\rELM327 v1.5" }
            cmd == "ATI" -> "ELM327 v1.5"
            cmd == "ATE0" -> { val r = if (echo) "ATE0\rOK" else "OK"; echo = false; say("$r\r\r>"); return }
            cmd == "ATS0" -> { spaces = false; "OK" }
            cmd.startsWith("ATSH") -> { ecu = cmd.substring(4); "OK" }
            cmd.startsWith("AT") -> "OK"
            else -> car.answer(ecu, cmd).let { if (spaces && !it.startsWith("NO")) it.chunked(2).joinToString(" ") else it }
        }
        say((if (echo) "$cmd\r" else "") + reply + "\r\r>")
    }

    private fun say(s: String) = s.forEach { queue.put(it.code) }
    override fun close() {}
}
