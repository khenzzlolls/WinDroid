package com.windroid.app

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Win helper binaries are shipped for arm64-v8a. The .so files are PIE
 * executables invoked as processes; they must not be passed to System.loadLibrary().
 */
object WinRuntime {
    data class ProbeResult(
        val staged: Boolean,
        val probePassed: Boolean,
        val message: String,
        val output: String = ""
    )

    private val androidFiles = listOf(
        "libpntgpu.so",
        "libpntsetup.so",
        "libpntsound.so",
        "libpntvk.so"
    )

    data class RuntimePaths(
        val androidDir: File,
        val windowsDir: File,
        val gpuProbePassed: Boolean
    )

    @Synchronized
    @Throws(IOException::class)
    fun stageAndroid(context: Context): File {
        val root = File(context.applicationInfo.nativeLibraryDir)
        if (!root.isDirectory) throw IOException("Direktori nativeLibraryDir tidak tersedia.")
        for (name in androidFiles) {
            val binary = File(root, name)
            if (!binary.isFile || binary.length() == 0L) {
                throw IOException("$name belum ikut terpasang di APK arm64-v8a.")
            }
            validateArm64Elf(binary)
            if (!binary.canRead()) throw IOException("$name tidak dapat dibaca oleh aplikasi.")
        }
        return root
    }

    @Synchronized
    @Throws(IOException::class)
    fun stageRootComponents(context: Context): File {
        val targetDir = WinDroidStorage.componentsDir(context)
        val required = listOf("AAVMF_CODE.fd", "AAVMF_VARS.fd")
        for (name in required) {
            val temp = File(targetDir, "$name.tmp")
            val target = File(targetDir, name)
            // Do not recopy large firmware images on every app launch.
            if (target.isFile && target.length() > 0L) continue
            try {
                context.assets.open("components/$name").use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output) }
                }
            } catch (e: Exception) {
                temp.delete()
                throw IOException("Komponen root $name tidak ikut terpaket di APK: ${e.message}")
            }
            if (!temp.isFile || temp.length() == 0L) {
                temp.delete()
                throw IOException("Firmware $name kosong.")
            }
            if (target.exists() && !target.delete()) {
                temp.delete()
                throw IOException("Tidak dapat mengganti $name.")
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("Tidak dapat memasang $name.")
            }
        }

        val virtioName = "virtio_win.iso"
        try {
            val target = File(targetDir, virtioName)
            val temp = File(targetDir, "$virtioName.tmp")
            if (target.isFile && target.length() > 0L) {
                // Already staged; avoid copying the multi-hundred-MB ISO again.
            } else {
            context.assets.open("components/$virtioName").use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            if (temp.length() <= 0L) throw IOException("Image VirtIO kosong.")
            if (target.exists() && !target.delete()) throw IOException("Tidak dapat mengganti image VirtIO.")
            if (!temp.renameTo(target)) throw IOException("Tidak dapat memasang image VirtIO.")
            }
        } catch (e: java.io.FileNotFoundException) {
            // VirtIO media is optional for boot; firmware is mandatory.
        }

        val turnipName = "vulkan.turnip.so"
        try {
            val driverDir = File(context.filesDir, "vulkan_drivers/turnip").apply { mkdirs() }
            val library = File(driverDir, "libvulkan_turnip.so")
            val temp = File(driverDir, "libvulkan_turnip.so.tmp")
            if (library.isFile && library.length() > 0L) {
                // Already staged.
            } else {
            context.assets.open("components/$turnipName").use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            validateArm64SharedObject(temp)
            if (library.exists() && !library.delete()) throw IOException("Tidak dapat mengganti driver Turnip.")
            if (!temp.renameTo(library)) throw IOException("Tidak dapat memasang driver Turnip.")
            File(driverDir, "driver.json").writeText(
                """{"library":"libvulkan_turnip.so","name":"Mesa Turnip","version":"bundled","author":"Mesa"}"""
            )
            }
        } catch (e: java.io.FileNotFoundException) {
            // System Vulkan remains the fallback when no Turnip library is bundled.
        }
        // wimlib-imagex and xorriso are packaged in jniLibs so Android extracts
        // them into the read-only nativeLibraryDir; writable app/external storage
        // cannot be used for executable binaries on modern Android.

        return targetDir
    }

    private fun validateArm64SharedObject(file: File) {
        val header = ByteArray(20)
        file.inputStream().use { input ->
            if (input.read(header) != header.size) throw IOException("Header Vulkan tidak lengkap.")
        }
        val valid = header[0] == 0x7f.toByte() && header[1] == 'E'.code.toByte() &&
            header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[4].toInt() == 2 && header[5].toInt() == 1 &&
            (header[16].toInt() and 0xff) == 3 &&
            (header[18].toInt() and 0xff) == 183 && header[19].toInt() == 0
        if (!valid) throw IOException("vulkan.turnip.so bukan shared library ARM64.")
    }

    @Synchronized
    @Throws(IOException::class)
    fun stageWindows(context: Context): File {
        val root = File(WinDroidStorage.filesDir(context), "WinRuntime/windows")
        if (!root.exists() && !root.mkdirs()) {
            throw IOException("Tidak dapat membuat folder Windows runtime.")
        }
        val names = context.assets.list("win/windows")
            ?: throw IOException("Daftar komponen Windows tidak dapat dibaca.")
        if (names.isEmpty()) throw IOException("Komponen Windows tidak ditemukan di assets.")
        for (name in names) {
            if (name.contains("/") || name == "." || name == "..") continue
            val target = File(root, name)
            val temp = File(root, "$name.tmp")
            // Keep existing extracted files; re-copying the whole Windows runtime
            // on every launch causes long startup stalls and unnecessary I/O.
            if (target.isFile && target.length() > 0L) continue
            context.assets.open("win/windows/$name").use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            if (target.exists() && !target.delete()) {
                temp.delete()
                throw IOException("Tidak dapat mengganti komponen $name.")
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("Tidak dapat memasang komponen $name.")
            }
        }
        return root
    }

    fun prepare(context: Context, gpuProbePassed: Boolean = false): RuntimePaths {
        stageRootComponents(context.applicationContext)
        val android = stageAndroid(context.applicationContext)
        val windows = stageWindows(context.applicationContext)
        return RuntimePaths(android, windows, gpuProbePassed)
    }

    fun prepareAndProbe(context: Context): ProbeResult {
        return try {
            stageRootComponents(context.applicationContext)
            val root = stageAndroid(context.applicationContext)
            val windowsRoot = stageWindows(context.applicationContext)
            val probe = File(root, "libpntgpu.so")
            val child = ProcessBuilder(probe.absolutePath, "--probe")
                .redirectErrorStream(true)
                .apply {
                    environment()["POCKETNT_VULKAN_DRIVER"] = VulkanDrivers.environmentValue(context) ?: "system"
                }
                .start()
            val output = StringBuilder()
            val reader = Thread {
                try {
                    child.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            synchronized(output) {
                                if (output.length < 4000) output.append(line).append('\n')
                            }
                        }
                    }
                } catch (_: Exception) { }
            }
            reader.name = "Win-GPU-probe"
            reader.start()
            val finished = child.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                child.destroyForcibly()
                reader.join(1000)
                return ProbeResult(true, false, "Probe GPU melewati batas 10 detik.")
            }
            reader.join(1000)
            val result = synchronized(output) { output.toString().trim() }
            val passed = child.exitValue() == 0 && result.endsWith("\nok")
            context.getSharedPreferences("windroid_runtime", Context.MODE_PRIVATE).edit()
                .putBoolean("gpu_probe_passed", passed)
                .putString("gpu_probe_output", result)
                .apply()
            ProbeResult(
                true,
                passed,
                if (passed) "Komponen Android dan ${windowsRoot.listFiles()?.size ?: 0} file Windows disiapkan. Probe GPU berhasil; renderer VM tetap perlu mengaktifkan backend ini."
                else "Komponen Android dan ${windowsRoot.listFiles()?.size ?: 0} file Windows disiapkan, tetapi probe GPU gagal. Vulkan VM belum aktif.",
                result
            )
        } catch (e: Exception) {
            ProbeResult(false, false, "Persiapan runtime Win gagal: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun validateArm64Elf(file: File) {
        val header = ByteArray(20)
        file.inputStream().use { input ->
            if (input.read(header) != header.size) throw IOException("Header ELF tidak lengkap: ${file.name}")
        }
        val validMagic = header[0] == 0x7f.toByte() &&
            header[1] == 'E'.code.toByte() &&
            header[2] == 'L'.code.toByte() &&
            header[3] == 'F'.code.toByte()
        val is64Bit = header[4].toInt() == 2
        val littleEndian = header[5].toInt() == 1
        val machine = (header[18].toInt() and 0xff) or
            ((header[19].toInt() and 0xff) shl 8)
        if (!validMagic || !is64Bit || !littleEndian || machine != 183) {
            throw IOException("Arsitektur ELF bukan Android ARM64: ${file.name}")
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
