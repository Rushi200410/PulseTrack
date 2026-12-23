package com.pulsetrack.app.tracking

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.pulsetrack.app.data.BtEntity
import com.pulsetrack.app.pulse
import com.pulsetrack.app.util.Permissions
import kotlinx.coroutines.launch

val BT_TYPES = listOf("Headphones/Earbuds", "Speaker", "Smartwatch", "Laptop/PC", "Car Audio", "Other")

@SuppressLint("MissingPermission")
object Bluetooth {
    fun typeOf(device: BluetoothDevice): String {
        val cls = device.bluetoothClass ?: return "Other"
        return when (cls.majorDeviceClass) {
            BluetoothClass.Device.Major.WEARABLE -> "Smartwatch"
            BluetoothClass.Device.Major.COMPUTER -> "Laptop/PC"
            BluetoothClass.Device.Major.AUDIO_VIDEO -> when (cls.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
                BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> "Speaker"
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
                BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> "Car Audio"
                else -> "Headphones/Earbuds"
            }
            else -> "Other"
        }
    }

    suspend fun opened(context: Context, device: BluetoothDevice) {
        val app = context.pulse
        if (app.repo.dao.openBtCount(device.address) > 0) return
        app.repo.dao.insertBt(
            BtEntity(
                address = device.address, name = device.name ?: "Unknown device",
                type = app.prefs.btType(device.address) ?: typeOf(device),
                startTime = System.currentTimeMillis(),
            )
        )
    }

    /** Picks up audio devices that were already connected before permission was granted. */
    fun syncConnected(context: Context) {
        if (!Permissions.bluetooth(context)) return
        val app = context.pulse
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter ?: return
        for (profile in listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)) {
            adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(id: Int, proxy: BluetoothProfile) {
                    val devices = proxy.connectedDevices
                    app.scope.launch { devices.forEach { opened(app, it) } }
                    adapter.closeProfileProxy(id, proxy)
                }

                override fun onServiceDisconnected(id: Int) = Unit
            }, profile)
        }
    }
}

/** Declared in the manifest: the system wakes the app only when something connects. */
class BluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        val result = goAsync()
        context.pulse.scope.launch {
            try {
                val dao = context.pulse.repo.dao
                val now = System.currentTimeMillis()
                when (action) {
                    Intent.ACTION_BOOT_COMPLETED -> dao.closeAllBt(now - SystemClock.elapsedRealtime())
                    BluetoothAdapter.ACTION_STATE_CHANGED ->
                        if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_OFF) dao.closeAllBt(now)
                    BluetoothDevice.ACTION_ACL_CONNECTED ->
                        if (device != null && Permissions.bluetooth(context)) Bluetooth.opened(context, device)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (device != null) dao.closeBt(device.address, now)
                }
            } finally {
                result.finish()
            }
        }
    }
}
