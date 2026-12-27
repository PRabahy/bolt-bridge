package dev.boltbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.os.SystemClock
import dev.boltbridge.core.Engine
import dev.boltbridge.core.Mode
import dev.boltbridge.core.round
import dev.boltbridge.ha.Http
import dev.boltbridge.ha.Outbox
import dev.boltbridge.obd.Dongles
import dev.boltbridge.ui.MainActivity

/** What the screen shows while the service runs. */
object Live {
    @Volatile var running = false
    @Volatile var mode = Mode.NOT_CONNECTED
    @Volatile var values: Map<String, Double> = emptyMap()
    @Volatile var lastSentMs = 0L
    @Volatile var rejected = false
}

/** Keeps the phone reading the car while the screen is off. */
class BridgeService : Service() {
    private val lock = Object()
    private var worker: Thread? = null
    private var poked = false
    private var stopping = false
    private var again = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            synchronized(lock) {
                if (worker == null) stopSelf()
                stopping = true; again = false; lock.notifyAll()
            }
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTE, note("Starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            Log.add("Android didn't allow a start: ${e.message}")
            if (worker == null) stopSelf()
            return START_NOT_STICKY
        }
        synchronized(lock) {
            instance = this
            if (worker == null) {
                stopping = false
                worker = Thread(::work, "bolt-session").apply { start() }
            } else { again = true; poked = true; lock.notifyAll() }
        }
        return START_STICKY
    }

    private fun work() {
        val store = Store(this)
        val reg = store.registration
        val dongle = store.dongle
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "boltbridge:session")
        awake.setReferenceCounted(false)
        try {
            if (reg == null || dongle == null) { Log.add("setup isn't finished"); return }
            val outbox = Outbox(reg.units, store, { Http.request("POST", reg.webhookUrl, it.toString()) }, Log::add)
            Live.running = true
            val sender = Thread({
                try {
                    while (true) {
                        outbox.flush(System.currentTimeMillis())
                        Live.lastSentMs = outbox.lastOkMs
                        Live.rejected = outbox.rejected
                        Thread.sleep(10_000)
                    }
                } catch (_: InterruptedException) { }
            }, "bolt-sender").apply { start() }
            try {
                do {
                    synchronized(lock) { again = false }
                    session(store, reg.units, dongle.first, outbox, awake)
                    // Give the last readings and any trip report a chance to get through.
                    val giveUp = SystemClock.elapsedRealtime() + if (stopping) 25_000 else 300_000
                    synchronized(lock) {
                        while (!again && !outbox.isEmpty() && !outbox.rejected && SystemClock.elapsedRealtime() < giveUp) lock.wait(1000)
                    }
                } while (synchronized(lock) { again && !stopping })
            } finally {
                sender.interrupt()
            }
        } catch (e: Exception) {
            Log.add("stopped by an error: $e")
        } finally {
            if (awake.isHeld) awake.release()
            Live.running = false
            Live.mode = Mode.NOT_CONNECTED
            synchronized(lock) { worker = null; instance = null; stopping = false }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun session(store: Store, units: dev.boltbridge.core.Units, dongle: String, outbox: Outbox, awake: PowerManager.WakeLock) {
        Log.add("session started (version ${BuildConfig.VERSION_NAME})")
        // Wall-clock time that can't jump mid-trip.
        val offset = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val engine = Engine(
            open = { Dongles.open(this, dongle) }, sink = outbox, units = units,
            clock = { SystemClock.elapsedRealtime() + offset },
            carLink = { CarLink.now(this, store.car?.first) }, log = Log::add,
        )
        var shown = ""
        try {
            while (true) {
                awake.acquire(5 * 60_000L)
                val d = engine.step()
                Live.mode = d.mode
                Live.values = engine.values
                val text = describe(engine)
                if (text != shown) { getSystemService(NotificationManager::class.java).notify(NOTE, note(text)); shown = text }
                if (d.stop != null) { Log.add("session over: ${d.stop}"); break }
                synchronized(lock) {
                    if (!stopping && !poked) lock.wait(d.waitMs)
                    poked = false
                    if (stopping) Log.add("session stopped by you")
                }
                if (stopping) break
            }
        } finally {
            engine.close()
            Live.mode = Mode.NOT_CONNECTED
            Live.values = engine.values
        }
    }

    private fun describe(e: Engine): String {
        val level = e.values["level"]?.let { " · ${round(it, 0).toInt()}%" }.orEmpty()
        return when (e.mode) {
            Mode.DRIVING -> "Driving$level"
            Mode.ON -> "Car is on$level"
            Mode.CHARGING -> "Charging$level"
            Mode.PARKED -> "Parked$level"
            Mode.NOT_CONNECTED -> "Looking for the dongle"
        }
    }

    private fun note(text: String): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Car connection", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, BridgeService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_car).setContentTitle("Bolt Bridge")
            .setContentText(text).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior31()
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }

    private fun Notification.Builder.setForegroundServiceBehavior31() = apply {
        if (android.os.Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    }

    companion object {
        private const val NOTE = 1
        private const val CHANNEL = "session"
        private const val STOP = "stop"
        @Volatile private var instance: BridgeService? = null

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, BridgeService::class.java))
            } catch (e: Exception) {
                Log.add("Android didn't allow a start: ${e.message}")
            }
        }

        fun stop(context: Context) { if (instance != null) context.startService(Intent(context, BridgeService::class.java).setAction(STOP)) }

        /** Look at the car again now instead of at the next scheduled time. */
        fun poke() { instance?.run { synchronized(lock) { poked = true; lock.notifyAll() } } }
    }
}
