package com.windroid.app

import com.winroid.app.R

import android.app.Activity
import android.widget.TextView
import java.io.File
import java.util.Locale

object Launcher {
    private const val ISO_FILE_NAME = "windows11-arm64.iso"

    fun savedIsoFile(activity: Activity): File =
        File(WinDroidStorage.isoDir(activity), ISO_FILE_NAME)

    fun hasSavedIso(activity: Activity): Boolean {
        val f = savedIsoFile(activity)
        return f.isFile && f.length() > 0L
    }

    fun hasSavedEsd(activity: Activity): Boolean {
        val f = File(WinDroidStorage.isoDir(activity), "windows11-arm64.esd")
        return f.isFile && f.length() > 0L
    }

    fun savedIsoLabel(activity: Activity): String {
        val iso = savedIsoFile(activity)
        if (iso.isFile && iso.length() > 0L) {
            return "ISO tersimpan · ${formatBytes(iso.length())}"
        }
        val esd = File(WinDroidStorage.isoDir(activity), "windows11-arm64.esd")
        if (esd.isFile && esd.length() > 0L) {
            return "ESD Windows tersimpan · ${formatBytes(esd.length())}"
        }
        return "Belum ada image Windows tersimpan."
    }

    fun bind(activity: Activity) {
        WinDroidStorage.prepare(activity)
        activity.findViewById<TextView>(R.id.isoStatusText)?.text = savedIsoLabel(activity)
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
        else String.format(Locale.US, "%.1f MB", mb)
    }
}