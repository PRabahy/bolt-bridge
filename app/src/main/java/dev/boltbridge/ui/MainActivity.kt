package dev.boltbridge.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.boltbridge.BridgeService
import dev.boltbridge.BuildConfig
import dev.boltbridge.Live
import dev.boltbridge.Log
import dev.boltbridge.R
import dev.boltbridge.Store
import dev.boltbridge.core.Demo
import dev.boltbridge.core.Entities
import dev.boltbridge.core.Mode
import dev.boltbridge.core.Units
import dev.boltbridge.ha.hideAddresses
import dev.boltbridge.obd.Dongles
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var headline: TextView
    private lateinit var detail: TextView
    private lateinit var go: Button
    private lateinit var tryDemo: Button
    private lateinit var setup: LinearLayout
    private lateinit var setupCard: View
    private lateinit var readings: LinearLayout
    private lateinit var readingsCard: View
    private lateinit var logText: TextView
    private val tick = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable { override fun run() { showLive(); tick.postDelayed(this, 1000) } }
    private val rows = HashMap<String, TextView>()
    private var demo: Demo? = null
    private var demoThread: Thread? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        val page = column().apply { setPadding(dp(14), dp(10), dp(14), dp(24)) }

        headline = text(22f, R.color.text, bold = true)
        detail = text(14f, R.color.soft)
        go = Button(this).apply { setOnClickListener { startOrStop() } }
        tryDemo = Button(this).apply { setOnClickListener { if (demo == null) startDemo() else stopDemo() } }
        page.addView(card(headline, detail, go, tryDemo))

        setup = column()
        setupCard = card(title("Setup"), setup)
        page.addView(setupCard)

        readings = column()
        readingsCard = card(title("Readings"), readings)
        page.addView(readingsCard)

        logText = text(12f, R.color.soft).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        page.addView(card(title("Log"), logText, Button(this).apply { text = "Share log"; setOnClickListener { shareLog() } }))

        page.addView(card(title("About"), text(13f, R.color.soft).apply {
            text = "Bolt Bridge ${BuildConfig.VERSION_NAME}. Unofficial: not connected with Chevrolet, General Motors or Home Assistant.\n\n" +
                "Car formulas: Bolt EV PIDs by Sean Graham, allev.info/boltpids (CC BY-NC-SA 2.5 CA)."
        }, link("Privacy policy", "$PROJECT/blob/main/PRIVACY.md"), link("Source code and help", PROJECT)))

        setContentView(ScrollView(this).apply { setBackgroundColor(getColor(R.color.page)); clipToPadding = false; addView(page); keepClearOfSystemBars() })
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)
    }

    override fun onResume() { super.onResume(); showSetup(); refresh.run() }
    override fun onPause() { tick.removeCallbacks(refresh); super.onPause() }
    override fun onStop() { stopDemo(); super.onStop() }

    // ---- demo

    private fun startDemo() {
        val country = Locale.getDefault().country
        val d = Demo(Units(fahrenheit = country == "US", miles = country == "US" || country == "GB"), System.currentTimeMillis())
        demo = d
        demoThread = Thread({
            try {
                while (true) { d.step(); Thread.sleep(Demo.TICK_MS) }
            } catch (_: InterruptedException) {
            } finally { d.close() }
        }, "bolt-demo").apply { start() }
        showLive()
    }

    private fun stopDemo() {
        demoThread?.interrupt()
        demoThread = null
        demo = null
        showLive()
    }

    // ---- what's happening now

    private fun showLive() {
        if (Live.running && demo != null) return stopDemo() // the real car comes first
        val ready = store.registration != null && store.dongle != null
        val d = demo
        tryDemo.visibility = if (d != null || !ready) View.VISIBLE else View.GONE
        tryDemo.text = if (d != null) "Stop demo" else "Try the demo"
        go.visibility = if (d != null) View.GONE else View.VISIBLE
        setupCard.visibility = go.visibility
        if (d != null) {
            headline.text = "Demo: " + d.mode.text
            detail.text = "A pretend car, running ${Demo.SPEEDUP} times faster than real life. Nothing is sent to Home Assistant."
            showReadings(d.values, d.units)
            logText.text = d.log().joinToString("\n")
            return
        }
        headline.text = when {
            !ready -> "Finish setup"
            !Live.running -> "Not running"
            else -> when (Live.mode) {
                Mode.DRIVING -> "Driving"; Mode.ON -> "Car is on"; Mode.CHARGING -> "Charging"
                Mode.PARKED -> "Parked"; Mode.NOT_CONNECTED -> "Looking for the dongle…"
            }
        }
        val ago = (System.currentTimeMillis() - Live.lastSentMs) / 1000
        detail.text = when {
            Live.rejected -> "Home Assistant no longer recognises this app. Connect it again below."
            !ready -> "Connect Home Assistant and choose your dongle, or try the demo without either."
            !Live.running && store.car != null -> "Starts by itself when this phone connects to ${store.car!!.second}."
            !Live.running -> "Press Start when you're in the car, or choose the car's Bluetooth below to start by itself."
            Live.lastSentMs == 0L -> "Nothing sent to Home Assistant yet."
            else -> "Last sent to Home Assistant ${if (ago < 60) "$ago seconds" else "${ago / 60} minutes"} ago."
        }
        go.isEnabled = ready
        go.text = if (Live.running) "Stop" else "Start"

        showReadings(Live.values, store.registration?.units)
        logText.text = Log.tail(4000).trim().lines().takeLast(8).joinToString("\n")
    }

    private fun showReadings(values: Map<String, Double>, units: Units?) {
        readingsCard.visibility = if (values.isEmpty() || units == null) View.GONE else View.VISIBLE
        if (units != null) for (e in Entities.numbers) {
            val v = values[e.id]
            val row = rows[e.id] ?: if (v == null) continue else addRow(e.id, e.name)
            row.text = if (v == null) "—" else listOfNotNull(e.state(v, units).toString(), e.unit(units)).joinToString(" ")
        }
    }

    private fun addRow(id: String, name: String): TextView {
        val value = text(15f, R.color.text, bold = true)
        readings.addView(LinearLayout(this).apply {
            setPadding(0, dp(5), 0, dp(5))
            addView(text(15f, R.color.soft).apply { text = name }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(value)
        })
        rows[id] = value
        return value
    }

    private fun startOrStop() {
        if (Live.running) return BridgeService.stop(this)
        needBluetooth { BridgeService.start(this) }
    }

    // ---- setup

    private fun showSetup() {
        setup.removeAllViews()
        val reg = store.registration
        step("Home Assistant", reg?.baseUrl ?: "Not connected", reg != null) { askAddress() }
        step("OBD dongle", store.dongle?.second ?: "Not chosen. Pair it in the phone's Bluetooth settings first.", store.dongle != null) {
            needBluetooth { choose("Choose your dongle", dongle = true) { store.dongle = it } }
        }
        step("Car's Bluetooth", store.car?.let { "Starts when ${it.second} connects" } ?: "Optional. Choose it to start by itself.", store.car != null) {
            needBluetooth { choose("Choose the car", dongle = false) { store.car = it } }
        }
        val free = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        step("Run in the background", if (free) "Unrestricted" else "Recommended, so Android doesn't stop it during a drive", free) {
            if (!free) askBattery()
        }
    }

    /** Sends people to the phone's own setting, because Google Play limits which apps may ask directly. */
    private fun askBattery() {
        AlertDialog.Builder(this).setTitle("Run in the background")
            .setMessage("On the next screen, open Battery (or App battery usage) and choose Unrestricted. Then come back here.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open settings") { _, _ -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .show()
    }

    private fun step(name: String, info: String, ok: Boolean, click: () -> Unit) {
        setup.addView(LinearLayout(this).apply {
            setPadding(0, dp(9), 0, dp(9))
            isClickable = true
            setOnClickListener { click() }
            contentDescription = "$name. $info"
            addView(column().apply {
                addView(text(16f, R.color.text).apply { text = name })
                addView(text(13f, R.color.soft).apply { text = info })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(text(15f, if (ok) R.color.good else R.color.accent, bold = true).apply { text = if (ok) "✓" else "Set up" })
        })
    }

    private fun askAddress() {
        val address = EditText(this).apply {
            hint = "https://your-home-assistant:8123"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(store.registration?.baseUrl.orEmpty())
        }
        val name = EditText(this).apply { setText("Bolt"); hint = "Car name"; isSingleLine = true }
        AlertDialog.Builder(this).setTitle("Connect Home Assistant")
            .setView(column().apply {
                setPadding(dp(22), dp(8), dp(22), 0)
                addView(text(13f, R.color.soft).apply { text = "Address that works away from home" }); addView(address)
                addView(text(13f, R.color.soft).apply { text = "Car name in Home Assistant" }); addView(name)
            })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Sign in") { _, _ ->
                startActivity(Intent(this, SignInActivity::class.java)
                    .putExtra("address", address.text.toString()).putExtra("name", name.text.toString()))
            }.show()
    }

    @SuppressLint("MissingPermission")
    private fun choose(title: String, dongle: Boolean, picked: (Pair<String, String>?) -> Unit) {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val paired = if (adapter?.isEnabled == true) adapter.bondedDevices.sortedBy { it.name ?: it.address } else emptyList()
        val names = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        for (d in paired) {
            val le = d.type == BluetoothDevice.DEVICE_TYPE_LE
            names += (d.name ?: d.address) + if (dongle) (if (le) "\nBluetooth LE: not supported yet" else "\nClassic Bluetooth") else ""
            actions += {
                if (dongle && le) toast("This version only works with classic Bluetooth dongles")
                else picked(d.address to (d.name ?: d.address))
            }
        }
        if (dongle && Dongles.simulatorAvailable) { names += "Simulated car (test)"; actions += { picked(Dongles.SIMULATED to "Simulated car") } }
        if (!dongle && store.car != null) { names += "None"; actions += { picked(null) } }
        if (names.isEmpty()) return toast(if (adapter?.isEnabled == true) "Nothing is paired with this phone yet" else "Turn on Bluetooth first")
        AlertDialog.Builder(this).setTitle(title)
            .setItems(names.toTypedArray()) { _, i -> actions[i](); showSetup(); showLive() }
            .setNegativeButton("Cancel", null).show()
    }

    // ---- permissions

    private var afterPermission: (() -> Unit)? = null
    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun needBluetooth(then: () -> Unit) {
        if (Build.VERSION.SDK_INT < 31 || has(Manifest.permission.BLUETOOTH_CONNECT)) return then()
        afterPermission = then
        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        if (code != 1) return
        val then = afterPermission
        afterPermission = null
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) then?.invoke()
        else toast("Allow Nearby devices in the app's settings to use Bluetooth")
    }

    // ---- bits

    private fun shareLog() = startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, hideAddresses(Log.tail(60_000), store.registration?.baseUrl)), "Share log"))

    private fun open(i: Intent) { try { startActivity(i) } catch (_: ActivityNotFoundException) { toast("Nothing on this phone can open that") } }

    private fun link(name: String, url: String) = text(15f, R.color.accent, bold = true).apply {
        text = name
        minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { open(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size; setTextColor(getColor(color)); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun title(s: String) = text(17f, R.color.text, bold = true).apply { text = s; setPadding(0, 0, 0, dp(4)) }
    private fun card(vararg views: View) = column().apply {
        background = GradientDrawable().apply { setColor(getColor(R.color.card)); cornerRadius = dp(14).toFloat() }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        for (v in views) addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) }
    }

    private companion object { const val PROJECT = "https://github.com/PRabahy/bolt-bridge" }
}

/** Android 15 and later draw apps behind the status bar, navigation bar and keyboard. */
internal fun View.keepClearOfSystemBars() = setOnApplyWindowInsetsListener { v, insets ->
    if (Build.VERSION.SDK_INT >= 30) {
        val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        v.setPadding(b.left, b.top, b.right, b.bottom)
        WindowInsets.CONSUMED
    } else insets
}
