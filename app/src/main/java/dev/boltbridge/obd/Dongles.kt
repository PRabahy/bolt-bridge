package dev.boltbridge.obd

import android.content.Context
import dev.boltbridge.BuildConfig

object Dongles {
    const val SIMULATED = "SIMULATED"
    /** Test builds can send a pretend car's readings to Home Assistant. Released builds only offer the demo, which sends nothing. */
    val simulatorAvailable = BuildConfig.DEBUG
    fun open(context: Context, address: String): Transport =
        if (simulatorAvailable && address == SIMULATED) SimTransport(SimCar.shared, 40) else SppTransport.open(context, address)
}
