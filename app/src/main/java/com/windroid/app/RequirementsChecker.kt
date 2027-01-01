package com.windroid.app

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs

data class Requirements(
    val freeStorageBytes: Long,
    val totalRamBytes: Long
)

object RequirementsChecker {
    // Low-space threshold requested by user. This is only a minimum gate;
    // Windows installation and updates may require substantially more free space.
    const val MIN_FREE_BYTES = 30L * 1024 * 1024 * 1024

    fun check(context: Context, path: String): Requirements {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        return Requirements(StatFs(path).availableBytes, memInfo.totalMem)
    }

    fun formatGb(bytes: Long): String =
        String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))

    fun storageOk(req: Requirements): Boolean = req.freeStorageBytes >= MIN_FREE_BYTES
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
