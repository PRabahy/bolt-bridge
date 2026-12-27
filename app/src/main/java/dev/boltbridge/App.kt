package dev.boltbridge

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import dev.boltbridge.core.Units
import dev.boltbridge.ha.Keep
import dev.boltbridge.ha.Registration
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.file = File(filesDir, "log.txt")
    }
}

/** Everything the app remembers. */
class Store(context: Context) : Keep {
    private val p = context.applicationContext.getSharedPreferences("bolt", Context.MODE_PRIVATE)
    private fun put(k: String, v: String?) = p.edit().putString(k, v).apply()

    val deviceId: String get() = p.getString("device_id", null) ?: UUID.randomUUID().toString().also { put("device_id", it) }

    var registration: Registration?
        get() {
            val base = p.getString("base", null) ?: return null
            return Registration(base, p.getString("webhook", null) ?: return null, Units(p.getBoolean("fahrenheit", false), p.getBoolean("miles", false)))
        }
        set(r) {
            p.edit().putString("base", r?.baseUrl).putString("webhook", r?.webhookId)
                .putBoolean("fahrenheit", r?.units?.fahrenheit ?: false).putBoolean("miles", r?.units?.miles ?: false)
                .remove("registered").apply()
        }

    /** Address and name of a paired Bluetooth device. */
    var dongle: Pair<String, String>? get() = pair("dongle"); set(v) = setPair("dongle", v)
    var car: Pair<String, String>? get() = pair("car"); set(v) = setPair("car", v)
    private fun pair(k: String) = p.getString(k, null)?.let { it to (p.getString("${k}_name", null) ?: it) }
    private fun setPair(k: String, v: Pair<String, String>?) = p.edit().putString(k, v?.first).putString("${k}_name", v?.second).apply()

    override var registered: Set<String>
        get() = p.getStringSet("registered", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("registered", v).apply()
    override var pendingEvents: String
        get() = p.getString("events", "[]")!!
        set(v) = put("events", v)
}

/** A short log the user can read and share. It never holds the upload address. */
object Log {
    var file: File? = null
    private val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    @Synchronized fun add(text: String) {
        val f = file ?: return
        runCatching {
            if (f.length() > 400_000) f.writeText(f.readText().takeLast(200_000))
            f.appendText("${time.format(Date())}  $text\n")
        }
    }
    @Synchronized fun tail(chars: Int) = runCatching { file!!.readText().takeLast(chars) }.getOrDefault("")
}

/** Whether the car's own Bluetooth is connected to this phone. */
object CarLink {
    @Volatile var lastHeard: Boolean? = null

    @SuppressLint("MissingPermission")
    fun now(context: Context, address: String?): Boolean? {
        if (address == null) return null
        // There's no public call for this, so fall back to the last broadcast if it ever goes away.
        val asked = runCatching {
            val d = context.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(address)
            BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean
        }.getOrNull()
        return asked ?: lastHeard ?: false
    }
}
