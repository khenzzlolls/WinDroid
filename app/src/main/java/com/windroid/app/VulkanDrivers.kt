package com.windroid.app

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Manages Android-host Vulkan ICD libraries for WinDroid.
 * These are host drivers, not Windows guest Direct3D/Vulkan drivers.
 */
object VulkanDrivers {
    private const val DIR_NAME = "vulkan_drivers"
    private const val PREFS = "windroid_runtime"
    private const val PREF_ACTIVE = "vulkan_driver_id"
    private const val SYSTEM_ID = "system"

    data class Entry(
        val id: String,
        val name: String,
        val version: String,
        val author: String,
        val library: File
    )

    private fun root(context: Context) =
        File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    fun list(context: Context): List<Entry> =
        root(context).listFiles()?.mapNotNull(::readEntry)?.sortedBy { it.name.lowercase() } ?: emptyList()

    fun activeId(context: Context): String {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(PREF_ACTIVE, SYSTEM_ID) ?: SYSTEM_ID
        return if (id == SYSTEM_ID || list(context).any { it.id == id }) id else SYSTEM_ID
    }

    fun activeEntry(context: Context): Entry? =
        list(context).firstOrNull { it.id == activeId(context) }

    /** Value for POCKETNT_VULKAN_DRIVER; null means use Android's system loader. */
    fun environmentValue(context: Context): String? =
        activeEntry(context)?.library?.absolutePath

    fun select(context: Context, id: String) {
        require(id == SYSTEM_ID || list(context).any { it.id == id }) { "Driver Vulkan tidak valid." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PREF_ACTIVE, id).apply()
    }

    private fun readEntry(dir: File): Entry? {
        if (!dir.isDirectory || dir.name.startsWith(".") || dir.name.contains("/") || dir.name.contains("..")) return null
        val manifest = File(dir, "driver.json")
        if (!manifest.isFile || manifest.length() > 256 * 1024) return null
        return try {
            val json = org.json.JSONObject(manifest.readText())
            val libraryName = json.optString("library", "")
            if (libraryName.isBlank() || libraryName.contains("/") ||
                libraryName.contains("\\\\") || libraryName.contains("..")) return null
            val library = File(dir, libraryName)
            if (!library.isFile || !isArm64SharedObject(library)) return null
            Entry(
                dir.name,
                json.optString("name", libraryName).take(80),
                json.optString("version", "").take(80),
                json.optString("author", "").take(80),
                library
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun isArm64SharedObject(file: File): Boolean {
        return try {
            val h = ByteArray(20)
            file.inputStream().use { if (it.read(h) != h.size) return false }
            h[0] == 0x7f.toByte() && h[1] == 69.toByte() &&
                h[2] == 76.toByte() && h[3] == 70.toByte() &&
                h[4].toInt() == 2 && h[5].toInt() == 1 &&
                (h[16].toInt() and 0xff) == 3 &&
                (h[17].toInt() and 0xff) == 0 &&
                (h[18].toInt() and 0xff) == 183 &&
                (h[19].toInt() and 0xff) == 0
        } catch (_: IOException) {
            false
        }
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
