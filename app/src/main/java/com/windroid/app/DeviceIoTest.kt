package com.windroid.app

import android.content.Context
import android.hardware.input.InputManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.InputDevice

/**
 * Host-side pre-flight checks for the four inputs WinDroid forwards into the
 * Windows guest (keyboard, mouse/tablet, network, audio).
 *
 * This only verifies the Android side of each path that QemuProcess wires up:
 *   - keyboard/mouse -> "-device usb-kbd" / "-device usb-tablet" (MousePadView/VncView input)
 *   - network        -> "-netdev user,id=net0" (usermode NAT; needs an active Android network)
 *   - audio          -> the optional "-audiodev ...,-device intel-hda" path QemuProcess only
 *                       adds when the running qemu binary actually advertises it
 *
 * It cannot confirm a device works *inside* the Windows guest (that needs a
 * booted VM with drivers installed); it only tells you whether the host side
 * of each path is present before you spend time booting.
 */
object DeviceIoTest {

    enum class Status { OK, WARNING, MISSING }

    data class Check(val label: String, val status: Status, val detail: String)

    data class Report(val checks: List<Check>) {
        val allOk: Boolean get() = checks.all { it.status == Status.OK }
    }

    fun run(context: Context): Report = Report(
        listOf(
            keyboard(),
            pointer(),
            network(context),
            audio(context)
        )
    )

    private fun keyboard(): Check {
        val ids = InputDevice.getDeviceIds()
        val hasKeyboard = ids.any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            device.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
                device.keyboardType != InputDevice.KEYBOARD_TYPE_NONE
        }
        // MousePadView/VncView also synthesize key events from the on-screen
        // keyboard even with no hardware keyboard attached, so this is a
        // hardware-presence hint, not a hard requirement.
        return if (hasKeyboard) {
            Check("Keyboard", Status.OK, "Keyboard fisik/Bluetooth terdeteksi oleh Android.")
        } else {
            Check("Keyboard", Status.WARNING, "Tidak ada keyboard fisik; WinDroid akan memakai keyboard layar.")
        }
    }

    private fun pointer(): Check {
        val ids = InputDevice.getDeviceIds()
        val hasPointer = ids.any { id ->
            val device = InputDevice.getDevice(id) ?: return@any false
            device.supportsSource(InputDevice.SOURCE_MOUSE) ||
                device.supportsSource(InputDevice.SOURCE_TOUCHPAD) ||
                device.supportsSource(InputDevice.SOURCE_STYLUS)
        }
        return if (hasPointer) {
            Check("Mouse/Trackpad", Status.OK, "Perangkat penunjuk eksternal terdeteksi.")
        } else {
            Check("Mouse/Trackpad", Status.WARNING, "Tidak ada mouse eksternal; WinDroid memetakan sentuhan layar ke usb-tablet.")
        }
    }

    private fun network(context: Context): Check {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Check("Jaringan", Status.MISSING, "ConnectivityManager tidak tersedia.")
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return if (connected) {
            Check("Jaringan", Status.OK, "Android memiliki koneksi terverifikasi; usermode NAT (-netdev user) dapat diteruskan ke guest.")
        } else {
            Check("Jaringan", Status.WARNING, "Tidak ada koneksi Android aktif. Guest Windows tidak akan punya akses jaringan sampai ini tersambung.")
        }
    }

    private fun audio(context: Context): Check {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return Check("Audio", Status.MISSING, "AudioManager tidak tersedia.")
        val outputs = if (android.os.Build.VERSION.SDK_INT >= 23) {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } else emptyArray()
        val hasOutput = outputs.isNotEmpty()
        return if (hasOutput) {
            val names = outputs.joinToString { describe(it) }
            Check("Audio", Status.OK, "Keluaran audio Android tersedia: $names. Backend QEMU (intel-hda) hanya aktif jika binary QEMU mendukungnya.")
        } else {
            Check("Audio", Status.WARNING, "Tidak ada keluaran audio terdeteksi di Android.")
        }
    }

    private fun describe(info: AudioDeviceInfo): String = when (info.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker internal"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset kabel"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
        else -> "Perangkat audio"
    }

    /** Legacy InputManager is kept available for callers that want raw device metadata. */
    fun inputManager(context: Context): InputManager? =
        context.getSystemService(Context.INPUT_SERVICE) as? InputManager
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
