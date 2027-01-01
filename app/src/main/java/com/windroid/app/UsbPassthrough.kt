package com.windroid.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Host-side physical USB device passthrough.
 *
 * Lets the user grant Android's UsbManager permission for a device that is
 * physically plugged into the phone, then resolves it to the bus/address
 * pair QEMU's own "usb-host" device needs so QemuProcess can forward it into
 * the Windows guest as a real USB device (flash drive, controller, etc.),
 * separate from the synthetic usb-kbd/usb-tablet/usb-storage devices QEMU
 * already creates for on-screen input and the install media.
 *
 * Caveat this cannot hide: once permission is granted, QEMU still has to
 * open /dev/bus/usb/<bus>/<addr> itself. The kernel's usbfs layer grants that
 * node to WinDroid's own UID when UsbManager.requestPermission() succeeds,
 * and the forked QEMU process inherits that UID -- but a handful of OEM
 * SELinux policies still block non-system apps from opening the node
 * directly. When that happens QEMU simply fails to attach that one device;
 * it does not crash the VM.
 */
object UsbPassthrough {

    data class HostDevice(
        val device: UsbDevice,
        val bus: Int,
        val address: Int
    ) {
        val label: String
            get() = device.productName?.takeIf { it.isNotBlank() }
                ?: "USB %04x:%04x".format(device.vendorId, device.productId)
    }

    private const val ACTION_USB_PERMISSION = "com.windroid.app.USB_PERMISSION"
    private const val PREFS = "windroid_runtime"
    private const val KEY_SELECTED = "usb_host_devices"

    fun isSupported(context: Context): Boolean =
        context.packageManager.hasSystemFeature("android.hardware.usb.host")

    private fun manager(context: Context): UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    /** Every USB device Android currently sees attached to the phone. */
    fun attachedDevices(context: Context): List<UsbDevice> =
        manager(context)?.deviceList?.values?.toList().orEmpty()

    fun hasPermission(context: Context, device: UsbDevice): Boolean =
        manager(context)?.hasPermission(device) == true

    /**
     * Shows Android's permission dialog for [device] if needed. [onResult] runs
     * on the main thread with true/false once the user answers, or at once
     * with true if permission was already granted.
     */
    fun requestPermission(context: Context, device: UsbDevice, onResult: (Boolean) -> Unit) {
        val usbManager = manager(context) ?: return onResult(false)
        if (usbManager.hasPermission(device)) return onResult(true)

        val appContext = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_USB_PERMISSION) return
                try { appContext.unregisterReceiver(this) } catch (_: Exception) { }
                onResult(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val permissionIntent = PendingIntent.getBroadcast(
            appContext, device.deviceId, Intent(ACTION_USB_PERMISSION), flags
        )
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.registerReceiver(receiver, IntentFilter(ACTION_USB_PERMISSION), Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(receiver, IntentFilter(ACTION_USB_PERMISSION))
        }
        usbManager.requestPermission(device, permissionIntent)
    }

    /**
     * Resolves a permitted [device] to the bus/address pair QEMU needs.
     * UsbDevice.getDeviceName() has returned a "/dev/bus/usb/BBB/DDD" style
     * path on every Android version that has UsbManager, so this does not
     * depend on the bus/address accessors Android only added in API 33.
     */
    fun resolve(context: Context, device: UsbDevice): HostDevice? {
        if (!hasPermission(context, device)) return null
        val segments = device.deviceName.trim('/').split('/')
        val bus = segments.getOrNull(segments.size - 2)?.toIntOrNull() ?: return null
        val address = segments.getOrNull(segments.size - 1)?.toIntOrNull() ?: return null
        return HostDevice(device, bus, address)
    }

    /** Remembers which devices the user picked, by vendor/product id, across screens. */
    fun persistSelection(context: Context, devices: List<HostDevice>) {
        val array = JSONArray()
        devices.forEach { d ->
            array.put(
                JSONObject()
                    .put("vendor", d.device.vendorId)
                    .put("product", d.device.productId)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED, array.toString())
            .apply()
    }

    fun savedSelectionCount(context: Context): Int =
        runCatching {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SELECTED, null))
        }.getOrNull()?.length() ?: 0

    /**
     * Re-validates the saved selection against devices Android currently sees
     * attached, with permission still granted. Bus/address numbers get reused
     * by the kernel as soon as a device is unplugged, so a stale saved entry
     * is matched back to a live device by vendor/product id rather than
     * trusted as-is, and dropped if that device is gone or access was revoked.
     * Returns a JSON array of {"bus":.,"addr":.} ready for QemuProcess.
     */
    fun currentSelectionForLaunch(context: Context): JSONArray {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SELECTED, null)
        val saved = raw?.let { runCatching { JSONArray(it) }.getOrNull() } ?: JSONArray()
        val attached = attachedDevices(context)
        val result = JSONArray()
        for (i in 0 until saved.length()) {
            val entry = saved.optJSONObject(i) ?: continue
            val vendor = entry.optInt("vendor", -1)
            val product = entry.optInt("product", -1)
            val match = attached.firstOrNull { it.vendorId == vendor && it.productId == product } ?: continue
            val resolved = resolve(context, match) ?: continue
            if (!File(match.deviceName).let { it.canRead() && it.canWrite() }) continue
            result.put(JSONObject().put("bus", resolved.bus).put("addr", resolved.address))
        }
        return result
    }
<<<<<<< HEAD
<<<<<<< HEAD
<<<<<<< HEAD
}
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
