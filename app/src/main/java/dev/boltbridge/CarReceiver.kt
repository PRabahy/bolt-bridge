package dev.boltbridge

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts a session when the phone connects to the car's own Bluetooth. */
class CarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val up = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
        val store = Store(context)
        if (device.address != store.car?.first) return
        CarLink.lastHeard = up
        if (up && store.registration != null && store.dongle != null) {
            Log.add("car Bluetooth connected")
            BridgeService.start(context)
        } else if (!up) {
            Log.add("car Bluetooth disconnected")
            BridgeService.poke()
        }
    }
}
