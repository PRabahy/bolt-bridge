package dev.boltbridge.obd

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A byte pipe to the dongle. */
interface Transport : Closeable {
    val input: InputStream
    val output: OutputStream
}

sealed interface Reply {
    class Data(val bytes: IntArray) : Reply
    /** The dongle answered but the car didn't, e.g. NO DATA while the car is asleep. */
    data class NoAnswer(val text: String) : Reply
    /** The car answered that it won't give this value. */
    data class Refused(val code: String) : Reply
    /** The dongle itself didn't answer in time. */
    data object Timeout : Reply
}

/** Talks to an ELM327-style dongle. Only ever sends read requests (service 22). */
class Elm327(private val link: Transport, private val trace: (String) -> Unit = {}) {
    private var header = ""
    private var late = false
    var adapterId = ""
        private set

    fun init() {
        val banner = command("ATZ", 4000) ?: throw IOException("the dongle isn't answering")
        trace("dongle reset: " + banner.split('\r', '\n').filter { it.isNotBlank() }.joinToString(" "))
        // echo off, linefeeds off, spaces off, headers off, CAN 11-bit 500k, adaptive timing, 200 ms wait
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP6", "ATAT1", "ATST32")) {
            val r = command(c, 1500)
            if (r == null || !r.contains("OK")) trace("$c -> ${r ?: "no reply"}")
        }
        adapterId = command("ATI", 1500).orEmpty()
        header = ""
    }

    fun query(ecu: String, pid: String): Reply {
        require(pid.length == 6 && pid.startsWith("22")) { "only read requests are allowed" }
        if (ecu != header) selectEcu(ecu)
        val text = command(pid, 1500) ?: return Reply.Timeout
        return parse(pid, text)
    }

    private fun selectEcu(ecu: String) {
        command("ATSH$ecu", 1000)
        // Replies come from the ECU's address + 8. Some clones refuse this filter; the reply check covers that.
        command("ATCRA" + (ecu.toInt(16) + 8).toString(16).uppercase(), 1000)
        header = ecu
    }

    /** Sends one line and returns the text up to the prompt, or null on timeout. */
    private fun command(cmd: String, timeoutMs: Long): String? {
        if (late) { Thread.sleep(150); late = false }
        while (link.input.available() > 0) if (link.input.read() < 0) throw EOFException("dongle disconnected")
        link.output.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        link.output.flush()
        val text = StringBuilder()
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < end) {
            var n = link.input.available()
            if (n == 0) { Thread.sleep(4); continue }
            while (n-- > 0) {
                val b = link.input.read()
                if (b < 0) throw EOFException("dongle disconnected")
                if (b == '>'.code) return text.trim('\r', '\n', ' ').toString()
                if (b != 0) text.append(b.toChar())
            }
        }
        late = true
        header = ""
        return null
    }

    companion object {
        fun parse(pid: String, text: String): Reply {
            val lines = text.uppercase().split('\r', '\n')
                .map { l -> l.filterNot { it.isWhitespace() } }.filter { it.isNotEmpty() }
            val want = "62" + pid.substring(2).uppercase()
            for (l in lines) {
                if (l.startsWith(want) && l.length > want.length && l.length % 2 == 0 && l.all { it in "0123456789ABCDEF" }) {
                    return Reply.Data(l.substring(want.length).chunked(2).map { it.toInt(16) }.toIntArray())
                }
            }
            // 7F 22 78 only means "still working on it"
            lines.firstOrNull { it.startsWith("7F22") && !it.startsWith("7F2278") }
                ?.let { return Reply.Refused(it.substring(4)) }
            return Reply.NoAnswer(lines.joinToString(" "))
        }
    }
}
