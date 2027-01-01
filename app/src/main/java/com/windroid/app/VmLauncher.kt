package com.windroid.app

import android.content.Context
import android.app.ActivityManager
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import kotlin.math.min

object VmLauncher {
    private fun fallbackGuestRamMb(totalMb: Long, availableMb: Long): Long {
        if (totalMb < 3000L || availableMb < 1152L) return 0L
        val reserve = if (totalMb <= 4608L) 896L else 1024L
        val byAvailable = availableMb - reserve
        // Apply the percentage to the whole product. Keep parentheses here:
        // without them, Kotlin would divide only the 35% branch and the 28%
        // branch could massively over-allocate guest RAM.
        val percent = if (totalMb <= 4608L) 28L else 35L
        val byTotal = (totalMb * percent) / 100L
        val budget = min(byAvailable, byTotal)
        return if (budget < 768L) 0L else min(budget, 2048L)
    }

    fun start(context: Context): String {
        val runtime = try {
            val probePassed = context.getSharedPreferences("windroid_runtime", Context.MODE_PRIVATE)
                .getBoolean("gpu_probe_passed", false)
            WinRuntime.prepare(context, probePassed)
        } catch (e: Exception) {
            return "Komponen Win gagal disiapkan: ${e.message ?: e.javaClass.simpleName}"
        }
        val components = WinDroidStorage.componentsDir(context)
        // Android extracts lib*.so from jniLibs/arm64-v8a into nativeLibraryDir.
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val firmware = File(WinDroidStorage.filesDir(context), "QEMU_EFI.fd")
        val firmwareCode = File(components, "AAVMF_CODE.fd")
        val firmwareVars = File(components, "AAVMF_VARS.fd")
        val hasSplitFirmware = firmwareCode.isFile && firmwareVars.isFile &&
            firmwareCode.length() > 0L && firmwareVars.length() > 0L
        val iso = File(WinDroidStorage.isoDir(context), "windows11-arm64.iso")
        if (!hasSplitFirmware && (!firmware.isFile || firmware.length() == 0L)) {
            return "Firmware UEFI belum tersedia. Tambahkan QEMU_EFI.fd atau pasangan AAVMF_CODE.fd dan AAVMF_VARS.fd."
        }
        if (!iso.isFile || iso.length() == 0L) {
            val esd = File(WinDroidStorage.isoDir(context), "windows11-arm64.esd")
            if (!esd.isFile || esd.length() == 0L) {
                return "Windows 11 ARM64 ISO belum tersedia. Unduh ESD terlebih dahulu dari layar Download."
            }
            if (esd.length() != MicrosoftIsoBot.expectedSize ||
                ResumableEsdDownloader.state != ResumableEsdDownloader.State.COMPLETE) {
                return "Unduhan ESD Windows belum selesai (" +
                    "${ResumableEsdDownloader.downloaded}/${ResumableEsdDownloader.total} byte). " +
                    "Lanjutkan unduhan dari layar Download, lalu coba lagi."
            }
            // ESD is present and verified; convert it to bootable UEFI install media
            // once, then fall through on the next call instead of re-downloading.
            return try {
                val editions = InstallMediaBuilder.listEditions(context, esd)
                val chosen = editions.firstOrNull { it.name.contains(MicrosoftIsoBot.edition, ignoreCase = true) }
                    ?: editions.firstOrNull { it.index >= 4 }
                    ?: return "Tidak ada edisi Windows yang dapat dipilih dari berkas ESD."
                InstallMediaBuilder.build(context, esd, chosen.index, outputName = iso.name)
                // Hemat beberapa GB: ESD tidak dipakai lagi setelah ISO jadi.
                if (iso.isFile && iso.length() > 0L) esd.delete()
                start(context)
            } catch (e: InstallMediaBuilder.ConversionException) {
                "Konversi ESD ke media instalasi gagal: ${e.message}"
            } catch (e: Exception) {
                "Konversi ESD ke media instalasi gagal: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        val qemuDir = try {
            TermuxLibs.ensureQemu(context)
        } catch (e: Exception) {
            return "Unduhan QEMU gagal: ${e.message ?: e.javaClass.simpleName}"
        }
        val qemu = File(qemuDir, "qemu-system-aarch64")
        try {
            // Lewat linker64 karena Android melarang exec langsung dari data aplikasi.
            val probe = ProcessBuilder("/system/bin/linker64", qemu.absolutePath, "-version")
                .redirectErrorStream(true)
                .apply { environment()["LD_LIBRARY_PATH"] = qemuDir.absolutePath }
                .start()
            val finished = probe.waitFor(8, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                probe.destroyForcibly()
                return "QEMU ARM64 tidak merespons pemeriksaan versi."
            }
            if (probe.exitValue() != 0) {
                val detail = probe.inputStream.bufferedReader().readText().takeLast(600)
                return "Binary QEMU ARM64 gagal dijalankan (exit ${probe.exitValue()}): $detail"
            }
        } catch (e: Exception) {
            return "QEMU ARM64 tidak kompatibel atau gagal dijalankan: ${e.message ?: e.javaClass.simpleName}"
        }

        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val availableMb = memory.availMem / (1024L * 1024L)
        // Rust owns the memory budget so the policy is shared with the native core.
        // If libcore.so is not packaged yet, use the same conservative fallback.
        val totalMb = memory.totalMem / (1024L * 1024L)
        val guestRam = try {
            if (NativeBridge.available) {
                NativeBridge.recommendedGuestRamMb(totalMb.toInt(), availableMb.toInt()).toLong()
            } else {
                fallbackGuestRamMb(totalMb, availableMb)
            }
        } catch (_: Throwable) {
            fallbackGuestRamMb(totalMb, availableMb)
        }
        if (guestRam < 768L) {
            return "RAM bebas terlalu sedikit untuk menjalankan VM. Tutup aplikasi berat lalu coba lagi."
        }
        // Keep at least one host core free and scale guest vCPUs with its RAM.
        // More vCPUs than the guest's memory budget can use often increases host
        // contention on phones instead of improving TCG throughput.
        val ramCpuLimit = when {
            guestRam < 1024L -> 1
            guestRam < 1536L -> 2
            guestRam < 2048L -> 3
            else -> 4
        }
        val cpus = min(
            (Runtime.getRuntime().availableProcessors() - 1).coerceAtLeast(1),
            ramCpuLimit
        )
        val profileName = "Otomatis"
        val pcDir = WinDroidStorage.pcDir(context)
        val freeBytes = StatFs(pcDir.absolutePath).availableBytes
        val reserveBytes = 5L * 1024 * 1024 * 1024
        val maxDiskGb = ((freeBytes - reserveBytes).coerceAtLeast(0L) / (1024L * 1024 * 1024))
            .coerceAtMost(64L)
        // Batas ruang hanya saat disk.img belum dibuat; VM yang sudah terpasang tetap bisa dibuka.
        if (!File(pcDir, "disk.img").exists() && maxDiskGb < 20L) {
            return "Ruang kosong HP tidak cukup. Sediakan minimal 25 GB kosong untuk membuat disk Windows."
        }
        val config = JSONObject()
            .put("mode", "vm")
            .put("vm_path", qemu.absolutePath)
            .put("qemu_dir", qemuDir.absolutePath)
            .put("firmware_path", firmware.absolutePath)
            .put("firmware_code_path", firmwareCode.absolutePath)
            .put("firmware_vars_path", firmwareVars.absolutePath)
            .put("iso_path", iso.absolutePath)
            .put("virtio_iso_path", File(components, "virtio_win.iso").takeIf { it.isFile && it.length() > 0L }?.absolutePath ?: "")
            .put("vulkan_host_driver", VulkanDrivers.environmentValue(context) ?: "")
            .put("work_dir", pcDir.absolutePath)
            .put("shared_dir", WinDroidStorage.sharedDir(context).absolutePath)
            .put("android_runtime_dir", runtime.androidDir.absolutePath)
            .put("windows_runtime_dir", runtime.windowsDir.absolutePath)
            .put("pnt_gpu", File(runtime.androidDir, "libpntgpu.so").absolutePath)
            .put("pnt_setup", File(runtime.androidDir, "libpntsetup.so").absolutePath)
            .put("pnt_sound", File(runtime.androidDir, "libpntsound.so").absolutePath)
            .put("pnt_vulkan", File(runtime.androidDir, "libpntvk.so").absolutePath)
            .put("pnt_d3d_dir", runtime.windowsDir.absolutePath)
            .put("pnt_opengl_dir", runtime.windowsDir.absolutePath)
            .put("pnt_vulkan_dll", File(runtime.windowsDir, "pntvk.dll").absolutePath)
            .put("pnt_vulkan_icd", File(runtime.windowsDir, "pntvk.json").absolutePath)
            .put("gpu_probe_passed", runtime.gpuProbePassed)
            .put("disk_size_gb", maxDiskGb)
            .put("memory_mb", guestRam)
            .put("cpus", cpus)
            .put("native_lib_dir", nativeDir.absolutePath)
        // Match the launcher's real KVM ioctl probe; file permissions alone
        // do not prove that Android/SELinux allows KVM use.
        val kvmAvailable = try {
            NativeBridge.available && NativeBridge.kvmAvailable()
        } catch (_: Throwable) {
            false
        }
        val accelerator = if (kvmAvailable) "KVM (non-root)" else "TCG multi-thread (non-root)"
        return if (QemuProcess.launch(config)) {
            "Profil $profileName · RAM guest $guestRam MB · vCPU $cpus · $accelerator"
        } else {
            "QEMU gagal dimulai. Periksa binary ARM64, firmware, dan Logs/PC/last_run.log."
        }
    }
}
