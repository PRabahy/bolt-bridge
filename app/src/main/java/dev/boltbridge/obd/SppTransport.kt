package dev.boltbridge.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.IOException
import java.util.UUID

/** Classic Bluetooth serial connection to a paired dongle. */
@SuppressLint("MissingPermission")
class SppTransport private constructor(private val socket: BluetoothSocket) : Transport {
    override val input = socket.inputStream!!
    override val output = socket.outputStream!!
    override fun close() = socket.close()

    companion object {
        private val SERIAL: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        fun open(context: Context, address: String): Transport {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw IOException("this phone has no Bluetooth")
            if (!adapter.isEnabled) throw IOException("Bluetooth is off")
            val device = adapter.getRemoteDevice(address)
            // Clones differ in which of these they accept.
            val ways = listOf<(BluetoothDevice) -> BluetoothSocket>(
                { it.createRfcommSocketToServiceRecord(SERIAL) },
                { it.createInsecureRfcommSocketToServiceRecord(SERIAL) },
            )
            var last: Exception? = null
            for (way in ways) {
                val s = way(device)
                try {
                    s.connect()
                    return SppTransport(s)
                } catch (e: IOException) {
                    last = e
                    runCatching { s.close() }
                }
            }
            throw IOException("couldn't connect to the dongle (${last?.message})", last)
        }
    }
}
