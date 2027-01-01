package com.windroid

import android.app.*
import android.content.Intent
import java.io.File
import java.io.RandomAccessFile

class VmService : Service() {
    private var vm: Process? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("vm", "Mesin virtual", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "vm")
            .setContentTitle("WinDroid berjalan")
            .setSmallIcon(android.R.drawable.ic_media_play).build())
        if (vm?.isAlive != true) boot()
        return START_NOT_STICKY
    }

    private fun boot() {
        val disk = File(filesDir, "disk.img")
        if (!disk.exists()) RandomAccessFile(disk, "rw").use { it.setLength(40L shl 30) }
        File(filesDir, "keymaps").mkdirs()
        File(filesDir, "en-us").takeIf { it.exists() }?.copyTo(File(filesDir, "keymaps/en-us"), true)
        val lib = applicationInfo.nativeLibraryDir
        fun path(name: String) = File(filesDir, name).absolutePath
        val cmd = listOf(
            "$lib/libqemu-system-aarch64.so",
            "-L", filesDir.absolutePath,
            "-M", "virt", "-cpu", "max,pauth-impdef=on",
            "-accel", "tcg,thread=multi,tb-size=512",
            "-smp", "4", "-m", "3072",
            "-bios", path("QEMU_EFI.fd"),
            "-device", "ramfb",
            "-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet",
            "-drive", "if=none,id=cd,media=cdrom,readonly=on,file=" + path("windows.iso"),
            "-device", "usb-storage,drive=cd,bootindex=0",
            "-drive", "if=none,id=hd,format=raw,file=" + disk.absolutePath,
            "-device", "nvme,drive=hd,serial=windroid,bootindex=1",
            "-nic", "none",
            "-vnc", "127.0.0.1:0")
        try {
            vm = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .redirectOutput(File(filesDir, "qemu.log"))
                .apply { environment()["LD_LIBRARY_PATH"] = lib }
                .start()
        } catch (e: Exception) {
            File(filesDir, "qemu.log").writeText(e.toString())
            stopSelf()
        }
    }

    override fun onDestroy() { vm?.destroy() }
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
