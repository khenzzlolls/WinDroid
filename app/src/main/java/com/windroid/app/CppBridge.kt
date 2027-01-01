package com.windroid.app

/**
 * Optional JNI bridge for the C++ library built from src/main/cpp.
 * Kotlin ProcessBuilder remains the fallback when the native library is absent.
 */
object CppBridge {
    val available: Boolean = try {
        System.loadLibrary("win_cpp")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    @JvmStatic
    external fun nativeVersion(): String

    @JvmStatic
    external fun nativeAdd(a: Int, b: Int): Int

    @JvmStatic
    external fun nativeLaunchQemu(
        executable: String,
        arguments: Array<String>,
        workingDirectory: String,
        logPath: String,
        libraryPath: String
    ): Int

    @JvmStatic
    external fun nativeIsQemuRunning(pid: Int): Boolean

    @JvmStatic
    external fun nativeStopQemu(pid: Int): Boolean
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
