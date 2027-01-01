package com.windroid.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * WinDroid GPU capability inspection.
 * This reports Android device Vulkan capability only; it does not claim
 * that the Windows guest/QEMU renderer is using Vulkan.
 */
object Gpu {
    data class Status(
        val supported: Boolean,
        val level: String,
        val version: String,
        val renderer: String,
        val detail: String
    )

    fun inspect(context: Context): Status {
        val pm = context.packageManager
        val hasVulkan = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val level = if (Build.VERSION.SDK_INT >= 24) {
            pm.systemAvailableFeatures.firstOrNull {
                it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
            }?.version?.toString() ?: "Tidak diketahui"
        } else "Tidak tersedia"
        val version = if (Build.VERSION.SDK_INT >= 24) {
            pm.systemAvailableFeatures.firstOrNull {
                it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
            }?.version?.let { v ->
                val major = (v shr 22) and 0x3ff
                val minor = (v shr 12) and 0x3ff
                val patch = v and 0xfff
                "$major.$minor.$patch"
            } ?: "Tidak diketahui"
        } else "Tidak tersedia"
        return Status(
            supported = hasVulkan,
            level = level,
            version = version,
            renderer = if (hasVulkan) "Vulkan sistem terdeteksi" else "Renderer sistem",
            detail = if (hasVulkan)
                "Perangkat menyediakan fitur Vulkan. Backend VM tetap harus mendukung Vulkan agar akselerasi guest aktif."
            else
                "Fitur Vulkan hardware tidak terdeteksi. WinDroid akan memakai jalur renderer kompatibel jika tersedia."
        )
    }
}