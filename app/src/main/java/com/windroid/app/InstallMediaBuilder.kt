package com.windroid.app

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Converts a downloaded Windows ARM64 .esd image into bootable UEFI install
 * media (an .iso) that QemuProcess can hand to the guest as a CD-ROM.
 *
 * Relies on two prebuilt arm64 ELF tools staged by the app the same way
 * QemuProcess stages a prebuilt qemu binary: neither is compiled from source
 * on-device.
 *   - wimlib-imagex (https://wimlib.net)                 -> export/apply WIM/ESD images
 *   - xorriso       (https://www.gnu.org/software/xorriso) -> assemble the ISO
 */
object InstallMediaBuilder {

    data class Edition(val index: Int, val name: String, val sizeBytes: Long)

    class ConversionException(message: String) : Exception(message)

    /** Executables are packaged in jniLibs and extracted by Android to nativeLibraryDir. */
    private fun tool(context: Context, name: String): File =
        File(context.applicationInfo.nativeLibraryDir, "lib$name.so")

    /** Folder library hasil unduhan TermuxLibs. */
    @Volatile private var termuxLibDir = ""

    /** Lists the Windows editions inside the .esd so the user can pick one before conversion. */
    fun listEditions(context: Context, esd: File): List<Edition> =
        listEditions(tool(context, "wimlib-imagex"), esd)

    fun listEditions(wimlibImagex: File, esd: File): List<Edition> {
        requireTool(wimlibImagex, "wimlib-imagex")
        requireSource(esd)
        val out = run(listOf(wimlibImagex.absolutePath, "info", esd.absolutePath), esd.parentFile!!)
        val editions = mutableListOf<Edition>()
        var index = -1
        var name = ""
        var size = 0L
        for (line in out.lines()) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("Index:") -> {
                    if (index >= 0) editions += Edition(index, name, size)
                    index = trimmed.removePrefix("Index:").trim().toIntOrNull() ?: -1
                    name = ""
                    size = 0L
                }
                trimmed.startsWith("Name:") -> name = trimmed.removePrefix("Name:").trim()
                trimmed.startsWith("Total Bytes:") ->
                    size = trimmed.removePrefix("Total Bytes:").trim().filter { it.isDigit() }.toLongOrNull() ?: 0L
            }
        }
        if (index >= 0) editions += Edition(index, name, size)
        if (editions.isEmpty()) throw ConversionException("Tidak ada edisi Windows ditemukan di dalam ESD.")
        return editions
    }

    /** Context-aware convenience wrapper: tools, driver pack and scratch dirs come from WinDroidStorage. */
    fun build(
        context: Context,
        esd: File,
        editionIndex: Int,
        outputName: String = "windows11-arm64-install.iso",
        injectArm64Drivers: Boolean = true,
        onProgress: (String) -> Unit = {}
    ): File {
        val components = WinDroidStorage.componentsDir(context)
        termuxLibDir = TermuxLibs.ensure(context, onProgress).absolutePath
        return build(
            wimlibImagex = tool(context, "wimlib-imagex"),
            xorriso = tool(context, "xorriso"),
            esd = esd,
            editionIndex = editionIndex,
            driverPack = File(components, "arm64-drivers").takeIf { injectArm64Drivers && it.isDirectory },
            workDir = File(WinDroidStorage.filesDir(context), "media-build"),
            outputIso = File(WinDroidStorage.isoDir(context), outputName),
            onProgress = onProgress
        )
    }

    /**
     * Builds a UEFI ARM64-bootable ISO at [outputIso] from [esd], selecting
     * [editionIndex]. [workDir] is scratch space, wiped before the run and
     * removed on success; left in place on failure for inspection.
     *
     * [driverPack], if given, is a directory of Windows ARM64 driver packages
     * (.inf/.cat/.sys/.dll trees) staged under sources\$OEM$\$1\Drivers so
     * Windows Setup picks them up during install (e.g. virtio-win ARM64 NIC,
     * block and balloon drivers for the virtio-blk / e1000 devices QemuProcess
     * attaches).
     */
    fun build(
        wimlibImagex: File,
        xorriso: File,
        esd: File,
        editionIndex: Int,
        workDir: File,
        outputIso: File,
        driverPack: File? = null,
        onProgress: (String) -> Unit = {}
    ): File {
        requireTool(wimlibImagex, "wimlib-imagex")
        requireTool(xorriso, "xorriso")
        requireSource(esd)

        // A completed ISO is reusable. A truncated/invalid ISO is removed and
        // regenerated from the ESD; the intermediate install.wim remains resumable.
        if (isBootableIso(outputIso)) {
            onProgress("ISO sudah lengkap dan terdeteksi valid: ${outputIso.name}")
            return outputIso
        }
        if (outputIso.exists() && !outputIso.delete()) {
            throw ConversionException("ISO tidak lengkap tidak dapat dihapus sebelum dilanjutkan ulang.")
        }

        // Lanjutkan hasil konversi sebelumnya jika install.wim sudah utuh.
        val previous = File(workDir, "media/sources/install.wim")
        val resume = previous.isFile && runCatching {
            run(listOf(wimlibImagex.absolutePath, "info", previous.absolutePath), workDir)
        }.isSuccess
        if (!resume && workDir.exists()) workDir.deleteRecursively()
        val media = File(workDir, "media").apply { mkdirs() }
        val sources = File(media, "sources").apply { mkdirs() }

        if (!resume) {
        // Susunan ESD retail: 1 = berkas media (boot, efi), 2 = WinPE,
        // 3 = Windows Setup, 4 ke atas = edisi Windows.
        onProgress("Menyalin berkas media boot UEFI ARM64...")
        extractSetupMedia(wimlibImagex, esd, media, workDir)

        onProgress("Menyusun boot.wim...")
        val bootWim = File(sources, "boot.wim").absolutePath
        run(
            listOf(wimlibImagex.absolutePath, "export", esd.absolutePath, "2", bootWim, "--compress=XPRESS"),
            workDir
        )
        run(
            listOf(wimlibImagex.absolutePath, "export", esd.absolutePath, "3", bootWim, "--boot"),
            workDir
        )

        onProgress("Mengonversi edisi terpilih (index $editionIndex) menjadi install.wim...")
        // XPRESS jauh lebih cepat dikompres di HP daripada LZX (berkasnya lebih besar).
        run(
            listOf(
                wimlibImagex.absolutePath, "export", esd.absolutePath, editionIndex.toString(),
                File(sources, "install.wim").absolutePath, "--compress=XPRESS"
            ),
            workDir
        )

        }

        if (driverPack != null) {
            onProgress("Menyuntikkan driver ARM64 (${driverPack.name})...")
            val dest = File(media, "sources/\$OEM\$/\$1/Drivers").apply { mkdirs() }
            driverPack.copyRecursively(dest, overwrite = true)
        }

        onProgress("Menyusun ISO UEFI ARM64...")
        outputIso.parentFile?.mkdirs()
        if (outputIso.exists()) outputIso.delete()
        // efisys_noprompt melewati "Press any key to boot from CD".
        val efiImage = if (File(media, "efi/microsoft/boot/efisys_noprompt.bin").isFile) {
            "efi/microsoft/boot/efisys_noprompt.bin"
        } else {
            "efi/microsoft/boot/efisys.bin"
        }
        run(
            listOf(
                xorriso.absolutePath, "-as", "mkisofs",
                // xorriso tidak mendukung UDF; level 3 sudah menampung berkas > 4 GB.
                "-iso-level", "3", "-J", "-joliet-long",
                "-V", "WINDROID_ESD",
                "-eltorito-alt-boot",
                "-e", efiImage,
                "-no-emul-boot",
                "-o", outputIso.absolutePath,
                media.absolutePath
            ),
            workDir
        )
        if (!outputIso.isFile || outputIso.length() == 0L) {
            throw ConversionException("xorriso tidak menghasilkan berkas ISO yang valid.")
        }
        workDir.deleteRecursively()
        onProgress("Media instalasi siap: ${outputIso.name}")
        return outputIso
    }

    /** Basic ISO9660 primary-volume-descriptor signature check. */
    private fun isBootableIso(file: File): Boolean {
        if (!file.isFile || file.length() < 32_774L) return false
        return try {
            file.inputStream().use { input ->
                var skipped = 0L
                while (skipped < 32_769L) {
                    val n = input.skip(32_769L - skipped)
                    if (n <= 0L) return false
                    skipped += n
                }
                val signature = ByteArray(5)
                var read = 0
                while (read < signature.size) {
                    val n = input.read(signature, read, signature.size - read)
                    if (n < 0) return false
                    read += n
                }
                String(signature, Charsets.US_ASCII) == "CD001"
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun extractSetupMedia(wimlibImagex: File, esd: File, media: File, workDir: File) {
        run(listOf(wimlibImagex.absolutePath, "apply", esd.absolutePath, "1", media.absolutePath), workDir)
        val required = listOf("efi/microsoft/boot/efisys.bin", "efi/boot/bootaa64.efi")
        for (rel in required) {
            if (!File(media, rel).isFile) throw ConversionException("Berkas boot '$rel' tidak ditemukan di ESD.")
        }
    }

    private fun requireTool(file: File, label: String) {
        if (!file.isFile || file.length() == 0L) {
            throw ConversionException("Alat $label tidak ditemukan di ${file.absolutePath}. Pasang komponen terlebih dahulu.")
        }
    }

    private fun requireSource(esd: File) {
        if (!esd.isFile || esd.length() == 0L) throw ConversionException("Berkas ESD sumber tidak ditemukan atau kosong.")
    }

    private fun run(command: List<String>, dir: File, timeoutSeconds: Long = 3600): String {
        dir.mkdirs()
        val log = File.createTempFile("windroid-media-", ".log", dir)
        return try {
            val builder = ProcessBuilder(command)
                .directory(dir)
                .redirectErrorStream(true)
                .redirectOutput(log)
            // Library pendamping alat ikut diekstrak ke folder yang sama.
            File(command.first()).parent?.let { builder.environment()["LD_LIBRARY_PATH"] = "$termuxLibDir:$it" }
            val process = builder.start()
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw ConversionException("Perintah '${command.first()}' melebihi batas waktu (${timeoutSeconds}s).")
            }
            val output = log.readText()
            if (process.exitValue() != 0) {
                throw ConversionException("'${File(command.first()).name}' gagal (exit ${process.exitValue()}): ${output.takeLast(2000)}")
            }
            output
        } finally {
            log.delete()
        }
    }
}
