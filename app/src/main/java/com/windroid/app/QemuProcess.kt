package com.windroid.app

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** Starts and owns the QEMU process directly; VM startup no longer depends on libcore.so. */
object QemuProcess {
    @Volatile private var child: Process? = null
    @Volatile private var nativePid: Int = 0
    @Volatile private var rustManaged: Boolean = false

    @Synchronized
    fun isRunning(): Boolean {
        if (rustManaged) {
            val running = try { NativeBridge.available && NativeBridge.isRunning() } catch (_: Throwable) { false }
            if (!running) rustManaged = false
            return running
        }
        if (child?.isAlive == true) return true
        val pid = nativePid
        if (pid > 0 && CppBridge.available) {
            val running = try { CppBridge.nativeIsQemuRunning(pid) } catch (_: Throwable) { false }
            if (!running) nativePid = 0
            return running
        }
        return false
    }

    @Synchronized
    fun stop(): Boolean {
        if (rustManaged) {
            val stopped = try { NativeBridge.available && NativeBridge.kill() } catch (_: Throwable) { false }
            rustManaged = false
            return stopped
        }
        val pid = nativePid
        if (pid > 0 && CppBridge.available) {
            val stopped = try { CppBridge.nativeStopQemu(pid) } catch (_: Throwable) { false }
            nativePid = 0
            return stopped
        }
        val process = child ?: return false
        process.destroy()
        try {
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroyForcibly()
        }
        child = null
        return true
    }

    @Synchronized
    fun launch(config: JSONObject): Boolean {
        if (isRunning()) return true
        val qemu = File(config.optString("vm_path"))
        if (!isCompatibleExecutable(qemu)) return false

        val work = File(config.optString("work_dir"))
        if (!work.exists() && !work.mkdirs()) return false
        val disk = File(work, "disk.img")
        if (!disk.exists()) {
            val sizeGb = config.optLong("disk_size_gb", 10L).coerceIn(10L, 64L)
            try {
                RandomAccessFile(disk, "rw").use { it.setLength(sizeGb shl 30) }
            } catch (_: Exception) {
                return false
            }
        }

        val iso = File(config.optString("iso_path"))
        if (!iso.isFile || iso.length() == 0L) return false
        // Once Windows Setup has created a GPT disk, treat it as an existing
        // installation target. Never attach the destructive first-install answer
        // file to an already partitioned disk.
        val hasExistingGpt = hasGptPartitionTable(disk)
        val hasWindowsBootloader = hasWindowsEfiBootloader(disk)
        val code = File(config.optString("firmware_code_path"))
        val vars = File(config.optString("firmware_vars_path"))
        val firmware = File(config.optString("firmware_path"))
        val splitFirmware = code.isFile && code.length() > 0L && vars.isFile && vars.length() > 0L
        if (!splitFirmware && (!firmware.isFile || firmware.length() == 0L)) return false

        val varsCopy = File(work, "uefi_vars.fd")
        val varsResetMarker = File(work, "uefi_vars_reset_after_gpt")
        // A stale NVRAM Boot#### entry can point to a device path that no longer
        // exists. Reset the writable variables once after a GPT disk appears;
        // UEFI can then discover the standard ARM64 fallback bootloader path.
        if (splitFirmware && (!varsCopy.exists() ||
                (hasExistingGpt && !varsResetMarker.exists()))) {
            try {
                vars.copyTo(varsCopy, overwrite = true)
                if (hasExistingGpt) varsResetMarker.createNewFile()
            } catch (_: Exception) { return false }
        }

        // Accept the Rust/Kotlin budget up to 2 GiB, while retaining a safe floor.
        val memory = config.optInt("memory_mb", 1024).coerceIn(1024, 2048)
        val cpus = config.optInt("cpus", 2).coerceIn(1, 4)
        // KVM (host aarch64-on-aarch64) jauh lebih cepat dari TCG, tapi hanya
        // sedikit ROM/kernel Android yang membuka /dev/kvm ke app biasa tanpa
        // root. Coba pakai kalau ada & bisa dibaca-tulis; selalu sedia fallback
        // TCG supaya VM tetap bisa jalan di HP yang tidak mengekspornya.
        // KVM tanpa root hanya dapat dipakai bila kernel/ROM mengekspos /dev/kvm
        // dan SELinux mengizinkan aplikasi membukanya. Probe ioctl API, bukan sekadar
        // cek file/open; tidak meminta root dan tidak mengubah permission sistem.
        val useKvm = try {
            NativeBridge.available && NativeBridge.kvmAvailable()
        } catch (_: Throwable) { false }
        val args = arrayListOf(
            "/system/bin/linker64",
            qemu.absolutePath,
            "-L", File(config.optString("qemu_dir"), "share").absolutePath,
            "-name", "WinDroid",
            "-M", "virt" + (if (useKvm) ",gic-version=host" else ""),
            "-cpu", if (useKvm) "host" else "max,pauth=off",
            "-accel", if (useKvm) "kvm" else
                // Cache translasi TCG diperbesar agar kode tamu tidak sering
                // diterjemahkan ulang; tetap mengikuti jatah RAM guest.
                // Keep the translation cache bounded on phones with limited host RAM.
                // Multi-thread TCG still uses one vCPU thread per guest CPU.
                "tcg,thread=multi,tb-size=64",
            "-smp", cpus.toString(),
            "-m", memory.toString()
        )
        if (splitFirmware) {
            args.addAll(listOf(
                "-drive", "if=pflash,format=raw,unit=0,readonly=on,file=${code.absolutePath}",
                "-drive", "if=pflash,format=raw,unit=1,file=${varsCopy.absolutePath}"
            ))
        } else {
            args.addAll(listOf("-bios", firmware.absolutePath))
        }

        // Detect real host + QEMU graphics support before enabling 3D. A .so
        // helper or bundled Vulkan ICD alone does not make QEMU's GL path usable.
        val deviceHelp = queryQemu(qemu, "-device", "help")
        val displayHelp = queryQemu(qemu, "-display", "help")
        val audioHelp = queryQemu(qemu, "-audiodev", "help")
        val renderNode = listOf(
            File("/dev/dri/renderD128"),
            File("/dev/dri/renderD129")
        ).firstOrNull { it.exists() && it.canRead() && it.canWrite() }
        val eglHeadless = displayHelp.contains("egl-headless")
        val virglDevice = when {
            deviceHelp.contains("virtio-vga-gl") -> "virtio-vga-gl"
            deviceHelp.contains("virtio-gpu-gl-pci") -> "virtio-gpu-gl-pci"
            else -> null
        }
        // Enable VirGL only when QEMU has a GL device + EGL and Android exposes
        // an accessible DRM render node. Otherwise keep the reliable ramfb path.
        val virglEnabled = virglDevice != null && eglHeadless && renderNode != null
        val graphicsStatus = if (virglEnabled) {
            "VirGL/EGL enabled (${virglDevice}, ${renderNode!!.name}); Windows guest driver compatibility still needs testing."
        } else {
            "ramfb fallback: QEMU GL device=${virglDevice != null}, EGL=${eglHeadless}, accessible render node=${renderNode?.name ?: "none"}. 3D acceleration is not active."
        }
        try { File(work, "graphics_backend.txt").writeText(graphicsStatus) } catch (_: Exception) { }
        if (virglEnabled) {
            args.addAll(listOf("-device", virglDevice!!, "-display", "egl-headless,gl=on"))
        } else if (deviceHelp.contains("ramfb")) {
            args.addAll(listOf("-device", "ramfb"))
        } else if (deviceHelp.contains("virtio-gpu-pci")) {
            args.addAll(listOf("-device", "virtio-gpu-pci"))
        } else if (deviceHelp.contains("virtio-gpu-device")) {
            args.addAll(listOf("-device", "virtio-gpu-device"))
        }
        // VNC remains the guest display transport for the Android viewer.
        args.addAll(listOf("-vnc", "127.0.0.1:0"))

        // Android/Termux does not provide a reliable ALSA "default" PCM.
        // Never select ALSA or OSS merely because the QEMU binary was compiled
        // with those backends: doing so makes QEMU abort when the host device is
        // unavailable. SDL is the only backend we may try on Android; otherwise
        // omit the host audio devices so the VM can still boot without audio.
        val audioBackend = if (audioHelp.contains("sdl")) "sdl" else null
        if (audioBackend != null && deviceHelp.contains("intel-hda") &&
            deviceHelp.contains("hda-output")) {
            args.addAll(listOf(
                "-audiodev", "$audioBackend,id=windroid-audio",
                "-device", "intel-hda",
                "-device", "hda-output,audiodev=windroid-audio"
            ))
        }

        args.addAll(listOf(
            "-device", "qemu-xhci",
            "-device", "usb-kbd",
            "-device", "usb-tablet",
            "-drive", "if=none,id=cdrom,media=cdrom,readonly=on,file=${iso.absolutePath}",
            // Jika Windows Boot Manager belum ada, prioritaskan ISO agar Setup bisa
            // melanjutkan instalasi walaupun GPT sudah terbuat pada percobaan sebelumnya.
            "-device", "usb-storage,drive=cdrom,bootindex=${if (hasWindowsBootloader) 1 else 0}",
            // writeback keeps the virtual disk persistent across normal VM shutdown.
            // cache=unsafe can acknowledge writes before they are safely committed,
            // risking loss of Windows setup progress after an app/process stop.
            "-drive", "if=none,id=hd,format=raw,cache=writeback,aio=threads,file=${disk.absolutePath}",
            // NVMe dikenali Windows tanpa driver tambahan.
            "-device", if (deviceHelp.contains("nvme")) "nvme,drive=hd,serial=windroid,bootindex=${if (hasWindowsBootloader) 0 else 1}" else "virtio-blk-device,drive=hd,bootindex=${if (hasWindowsBootloader) 0 else 1}",
            "-netdev", "user,id=net0",
            "-device", "e1000,netdev=net0"
        ))
        val virtioIso = File(config.optString("virtio_iso_path"))
        if (virtioIso.isFile && virtioIso.length() > 0L) {
            args.addAll(listOf(
                "-drive", "if=none,id=virtio_cd,media=cdrom,readonly=on,file=${virtioIso.absolutePath}",
                "-device", "usb-storage,drive=virtio_cd"
            ))
        }

        // The answer file wipes Disk 0 during a fresh install. Only expose it
        // while the virtual disk is still unpartitioned; never on an existing GPT disk.
        if (!hasExistingGpt) {
        // Installer Windows 11 menolak RAM < 4 GB dan mesin tanpa TPM. autounattend.xml
        // dari drive USB kecil (folder dibaca QEMU sebagai disk FAT) melewati cek itu.
        val unattendDir = File(work, "unattend")
        try {
            unattendDir.mkdirs()
            val commands = listOf("BypassRAMCheck", "BypassTPMCheck", "BypassSecureBootCheck",
                "BypassStorageCheck")
                .mapIndexed { i, key ->
                    "<RunSynchronousCommand wcm:action=\"add\"><Order>${i + 1}</Order>" +
                        "<Path>reg add HKLM\\SYSTEM\\Setup\\LabConfig /v $key /t REG_DWORD /d 1 /f</Path>" +
                        "</RunSynchronousCommand>"
                }.joinToString("")
            File(unattendDir, "autounattend.xml").writeText(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                    "<unattend xmlns=\"urn:schemas-microsoft-com:unattend\" " +
                    "xmlns:wcm=\"http://schemas.microsoft.com/WMIConfig/2002/State\">" +
                    "<settings pass=\"windowsPE\"><component name=\"Microsoft-Windows-Setup\" " +
                    "processorArchitecture=\"arm64\" publicKeyToken=\"31bf3856ad364e35\" " +
                    "language=\"neutral\" versionScope=\"nonSxS\">" +
                    "<RunSynchronous>$commands</RunSynchronous>" +
                    // Disk 0 = disk virtual VM: dihapus lalu dipartisi UEFI.
                    "<DiskConfiguration><Disk wcm:action=\"add\"><DiskID>0</DiskID><WillWipeDisk>true</WillWipeDisk>" +
                    "<CreatePartitions>" +
                    "<CreatePartition wcm:action=\"add\"><Order>1</Order><Type>EFI</Type><Size>100</Size></CreatePartition>" +
                    "<CreatePartition wcm:action=\"add\"><Order>2</Order><Type>MSR</Type><Size>16</Size></CreatePartition>" +
                    "<CreatePartition wcm:action=\"add\"><Order>3</Order><Type>Primary</Type><Extend>true</Extend></CreatePartition>" +
                    "</CreatePartitions><ModifyPartitions>" +
                    "<ModifyPartition wcm:action=\"add\"><Order>1</Order><PartitionID>1</PartitionID><Format>FAT32</Format></ModifyPartition>" +
                    "<ModifyPartition wcm:action=\"add\"><Order>2</Order><PartitionID>3</PartitionID><Format>NTFS</Format><Letter>C</Letter></ModifyPartition>" +
                    "</ModifyPartitions></Disk></DiskConfiguration>" +
                    "<ImageInstall><OSImage><InstallTo><DiskID>0</DiskID><PartitionID>3</PartitionID></InstallTo></OSImage></ImageInstall>" +
                    "<UserData><ProductKey><Key></Key><WillShowUI>OnError</WillShowUI></ProductKey><AcceptEula>true</AcceptEula></UserData>" +
                    "</component>" +
                    "<component name=\"Microsoft-Windows-International-Core-WinPE\" " +
                    "processorArchitecture=\"arm64\" publicKeyToken=\"31bf3856ad364e35\" language=\"neutral\" versionScope=\"nonSxS\">" +
                    "<SetupUILanguage><UILanguage>en-US</UILanguage></SetupUILanguage><InputLocale>en-US</InputLocale>" +
                    "<SystemLocale>en-US</SystemLocale><UILanguage>en-US</UILanguage><UserLocale>en-US</UserLocale>" +
                    "</component></settings>" +
                    // Lewati layar OOBE: akun lokal "WinDroid" tanpa password, login otomatis.
                    "<settings pass=\"oobeSystem\"><component name=\"Microsoft-Windows-Shell-Setup\" " +
                    "processorArchitecture=\"arm64\" publicKeyToken=\"31bf3856ad364e35\" language=\"neutral\" versionScope=\"nonSxS\">" +
                    "<OOBE><HideEULAPage>true</HideEULAPage><HideOnlineAccountScreens>true</HideOnlineAccountScreens>" +
                    "<HideWirelessSetupInOOBE>true</HideWirelessSetupInOOBE><ProtectYourPC>3</ProtectYourPC></OOBE>" +
                    "<UserAccounts><LocalAccounts><LocalAccount wcm:action=\"add\"><Name>WinDroid</Name><Group>Administrators</Group>" +
                    "<Password><Value></Value><PlainText>true</PlainText></Password></LocalAccount></LocalAccounts></UserAccounts>" +
                    "<AutoLogon><Enabled>true</Enabled><Username>WinDroid</Username>" +
                    "<Password><Value></Value><PlainText>true</PlainText></Password></AutoLogon>" +
                    "</component></settings></unattend>"
            )
            args.addAll(listOf(
                "-drive", "if=none,id=unattend,format=raw,readonly=on,file=fat:${unattendDir.absolutePath}",
                "-device", "usb-storage,drive=unattend,removable=on"
            ))
        } catch (_: Exception) {
            return false
        }
        }

        val log = File(work, "last_run.log")
        return try {
            val nativeDir = qemu.parentFile
            val libraryPaths = linkedSetOf<String>()
            if (nativeDir != null) libraryPaths.add(nativeDir.absolutePath)
            val packagedLibraryDir = config.optString("native_lib_dir")
            if (packagedLibraryDir.isNotBlank()) libraryPaths.add(packagedLibraryDir)
            val vulkanDriver = config.optString("vulkan_host_driver")
            if (vulkanDriver.isNotBlank()) {
                File(vulkanDriver).parentFile?.let { libraryPaths.add(it.absolutePath) }
            }
            val libraryPath = libraryPaths.joinToString(":")
            fun helperPath(key: String): String =
                config.optString(key).takeIf { it.isNotBlank() }.orEmpty()
            val nativeEnvironment = arrayOf(
                "POCKETNT_GPU_HELPER=${helperPath("pnt_gpu")}",
                "POCKETNT_SETUP_HELPER=${helperPath("pnt_setup")}",
                "POCKETNT_SOUND_HELPER=${helperPath("pnt_sound")}",
                "POCKETNT_VULKAN_HELPER=${helperPath("pnt_vulkan")}",
                "POCKETNT_VULKAN_DRIVER=${helperPath("vulkan_host_driver")}",
                "POCKETNT_D3D_DIR=${helperPath("pnt_d3d_dir")}",
                "POCKETNT_OPENGL_DIR=${helperPath("pnt_opengl_dir")}",
                "POCKETNT_VULKAN_DLL=${helperPath("pnt_vulkan_dll")}",
                "POCKETNT_VULKAN_ICD=${helperPath("pnt_vulkan_icd")}"
            )
            if (NativeBridge.available) {
                val started = NativeBridge.launchCommand(
                    args[0],
                    args.drop(1).toTypedArray(),
                    work.absolutePath,
                    log.absolutePath,
                    libraryPath,
                    nativeEnvironment
                )
                rustManaged = started
                if (started) {
                    Thread.sleep(250)
                    if (NativeBridge.isRunning()) true
                    else {
                        rustManaged = false
                        false
                    }
                } else false
            } else if (CppBridge.available) {
                val pid = CppBridge.nativeLaunchQemu(
                    args[0],
                    args.drop(1).toTypedArray(),
                    work.absolutePath,
                    log.absolutePath,
                    libraryPath
                )
                if (pid <= 0) {
                    nativePid = 0
                    false
                } else {
                    nativePid = pid
                    Thread.sleep(250)
                    if (CppBridge.nativeIsQemuRunning(pid)) true
                    else {
                        nativePid = 0
                        false
                    }
                }
            } else {
                val builder = ProcessBuilder(args)
                    .directory(work)
                    .redirectErrorStream(true)
                    .redirectOutput(log)
                val environment = builder.environment()
                if (libraryPath.isNotBlank()) {
                    val previous = environment["LD_LIBRARY_PATH"].orEmpty()
                    environment["LD_LIBRARY_PATH"] =
                        if (previous.isBlank()) libraryPath else "$libraryPath:$previous"
                }

                // Expose the staged WinDroid helpers to a QEMU build that implements
                // the PocketNT helper interface. These variables do not pretend that
                // stock QEMU can load arbitrary .so executables as plugins.
                fun helperPath(key: String): String = config.optString(key).takeIf { it.isNotBlank() }.orEmpty()
                environment["POCKETNT_GPU_HELPER"] = helperPath("pnt_gpu")
                environment["POCKETNT_SETUP_HELPER"] = helperPath("pnt_setup")
                environment["POCKETNT_SOUND_HELPER"] = helperPath("pnt_sound")
                environment["POCKETNT_VULKAN_HELPER"] = helperPath("pnt_vulkan")
                environment["POCKETNT_VULKAN_DRIVER"] = helperPath("vulkan_host_driver")
                environment["POCKETNT_D3D_DIR"] = helperPath("pnt_d3d_dir")
                environment["POCKETNT_OPENGL_DIR"] = helperPath("pnt_opengl_dir")
                environment["POCKETNT_VULKAN_DLL"] = helperPath("pnt_vulkan_dll")
                environment["POCKETNT_VULKAN_ICD"] = helperPath("pnt_vulkan_icd")

                val process = builder.start()
                Thread.sleep(250)
                if (!process.isAlive) {
                    child = null
                    false
                } else {
                    child = process
                    true
                }
            }
        } catch (_: Exception) {
            child = null
            false
        }
    }

    /**
     * Checks the GPT EFI System Partition for the ARM64 Windows boot manager
     * (the FAT short-name directory entry BOOTAA64.EFI). A GPT table alone does
     * not prove that Windows Setup has finished copying its boot files.
     */
    private fun hasWindowsEfiBootloader(disk: File): Boolean {
        if (!disk.isFile || disk.length() < 1024L) return false
        // Once detected, the Windows ARM64 boot manager remains on this persistent
        // disk. Avoid rescanning the EFI partition on every later VM launch.
        val bootMarker = File(disk.parentFile, ".windows_bootaa64_detected")
        if (bootMarker.isFile) return true
        val efiType = byteArrayOf(
            0x28, 0x73, 0x2a, 0xc1.toByte(), 0x1f, 0xf8.toByte(),
            0xd2.toByte(), 0x11, 0xba.toByte(), 0x4b, 0x00, 0xa0.toByte(),
            0xc9.toByte(), 0x3e, 0xc9.toByte(), 0x3b
        )
        val bootName = "BOOTAA64EFI".toByteArray(Charsets.US_ASCII)
        return try {
            RandomAccessFile(disk, "r").use { file ->
                val header = ByteArray(512)
                file.seek(512L)
                file.readFully(header)
                if (String(header.copyOfRange(0, 8), Charsets.US_ASCII) != "EFI PART") return false
                fun u32(offset: Int): Long =
                    (header[offset].toLong() and 0xff) or
                        ((header[offset + 1].toLong() and 0xff) shl 8) or
                        ((header[offset + 2].toLong() and 0xff) shl 16) or
                        ((header[offset + 3].toLong() and 0xff) shl 24)
                fun u64(bytes: ByteArray, offset: Int): Long {
                    var value = 0L
                    for (i in 0 until 8) {
                        value = value or ((bytes[offset + i].toLong() and 0xff) shl (8 * i))
                    }
                    return value
                }
                val entriesLba = u64(header, 72)
                val entryCount = u32(80).coerceIn(1L, 256L).toInt()
                val entrySize = u32(84).coerceIn(128L, 1024L).toInt()
                if (entriesLba <= 0L) return false
                val entry = ByteArray(entrySize)
                for (index in 0 until entryCount) {
                    file.seek(entriesLba * 512L + index.toLong() * entrySize)
                    file.readFully(entry)
                    var guidMatches = true
                    for (i in efiType.indices) {
                        if (entry[i] != efiType[i]) {
                            guidMatches = false
                            break
                        }
                    }
                    if (!guidMatches) continue
                    val firstLba = u64(entry, 32)
                    val lastLba = u64(entry, 40)
                    if (firstLba <= 0L || lastLba < firstLba) return false
                    val partitionStart = firstLba * 512L
                    val partitionLength = ((lastLba - firstLba + 1L) * 512L)
                        .coerceAtMost(512L * 1024L * 1024L)
                        .coerceAtMost((disk.length() - partitionStart).coerceAtLeast(0L))
                    if (partitionLength <= 0L) return false
                    val chunk = ByteArray(1024 * 1024)
                    var scanned = 0L
                    while (scanned < partitionLength) {
                        val count = minOf(chunk.size.toLong(), partitionLength - scanned).toInt()
                        file.seek(partitionStart + scanned)
                        file.readFully(chunk, 0, count)
                        var offset = 0
                        while (offset + 32 <= count) {
                            var matches = true
                            for (i in bootName.indices) {
                                if (chunk[offset + i] != bootName[i]) {
                                    matches = false
                                    break
                                }
                            }
                            if (matches) {
                                val attributes = chunk[offset + 11].toInt() and 0xff
                                if (attributes != 0x0f && attributes != 0x08 && attributes != 0x10 &&
                                    chunk[offset] != 0xe5.toByte()) {
                                    try { bootMarker.writeText("BOOTAA64.EFI") } catch (_: Exception) { }
                                    return true
                                }
                            }
                            offset += 32
                        }
                        scanned += count
                    }
                    return false
                }
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Returns true when the disk contains a GPT header at LBA 1. */
    private fun hasGptPartitionTable(disk: File): Boolean {
        if (!disk.isFile || disk.length() < 1024L) return false
        return try {
            RandomAccessFile(disk, "r").use { file ->
                val signature = ByteArray(8)
                file.seek(512L)
                file.readFully(signature)
                String(signature, Charsets.US_ASCII) == "EFI PART"
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun queryQemu(qemu: File, vararg options: String): String {
        // Folder APK hanya bisa dibaca, jadi log sementara ditaruh di cache.
        val capture = File.createTempFile("windroid-qemu-probe-", ".log")
        return try {
            val process = ProcessBuilder(listOf("/system/bin/linker64", qemu.absolutePath) + options)
                .redirectErrorStream(true)
                .redirectOutput(capture)
                .apply { qemu.parent?.let { environment()["LD_LIBRARY_PATH"] = it } }
                .start()
            if (!process.waitFor(4, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor(1, TimeUnit.SECONDS)
                ""
            } else {
                capture.inputStream().bufferedReader().use { it.readText().take(64 * 1024).lowercase() }
            }
        } catch (_: Exception) {
            ""
        } finally {
            capture.delete()
        }
    }

    fun isCompatibleExecutable(file: File): Boolean {
        if (!file.isFile || file.length() < 64L) return false
        return try {
            val header = ByteArray(20)
            file.inputStream().use { if (it.read(header) != header.size) return false }
            val littleEndian = header[5].toInt() == 1
            val elf = header[0] == 0x7f.toByte() && header[1] == 'E'.code.toByte() &&
                header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte()
            val elf64 = header[4].toInt() == 2
            val machine = if (littleEndian) {
                (header[18].toInt() and 0xff) or ((header[19].toInt() and 0xff) shl 8)
            } else {
                ((header[18].toInt() and 0xff) shl 8) or (header[19].toInt() and 0xff)
            }
            val type = if (littleEndian) {
                (header[16].toInt() and 0xff) or ((header[17].toInt() and 0xff) shl 8)
            } else {
                ((header[16].toInt() and 0xff) shl 8) or (header[17].toInt() and 0xff)
            }
            elf && elf64 && machine == 183 && (type == 2 || type == 3)
        } catch (_: Exception) {
            false
        }
    }
}
