package com.windroid.app

/** Core native ada di libcore.so (Rust, folder rust/ di root project). */
object NativeBridge {
    // false kalau libcore.so belum ada di jniLibs
    val available: Boolean = try {
        System.loadLibrary("core")
        true
    } catch (e: UnsatisfiedLinkError) {
        false
    } catch (e: SecurityException) {
        false
    }

    external fun launch(configJson: String): Boolean

    /** Runs the exact QEMU command assembled by QemuProcess under the Rust process supervisor. */
    external fun launchCommand(
        executable: String,
        arguments: Array<String>,
        workingDirectory: String,
        logPath: String,
        libraryPath: String,
        environment: Array<String>
    ): Boolean

    external fun extract(archive: String, dest: String): Boolean
    /** True only when /dev/kvm opens and KVM_GET_API_VERSION returns 12; no root escalation. */
    external fun kvmAvailable(): Boolean

    /** Rust-owned conservative RAM budget for the Android host and QEMU guest. */
    external fun recommendedGuestRamMb(totalMb: Int, availableMb: Int): Int

    external fun kill(): Boolean
    external fun isRunning(): Boolean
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
