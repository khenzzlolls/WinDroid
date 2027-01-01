package com.windroid.app

import android.content.Context
import java.io.File

/** Centralized private storage used by WinDroid downloads and runtime files. */
object WinDroidStorage {
    private fun base(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "WinDroid")

    fun root(context: Context): File = base(context).apply { mkdirs() }
    fun isoDir(context: Context): File = File(root(context), "ISO").apply { mkdirs() }
    fun componentsDir(context: Context): File = File(root(context), "Components").apply { mkdirs() }
    fun filesDir(context: Context): File = File(root(context), "Files").apply { mkdirs() }
    fun logsDir(context: Context): File = File(root(context), "Logs").apply { mkdirs() }
    fun pcDir(context: Context): File = File(root(context), "PC").apply { mkdirs() }
    fun sharedDir(context: Context): File = File(root(context), "Shared").apply { mkdirs() }

    fun prepare(context: Context) {
        root(context)
        isoDir(context)
        componentsDir(context)
        filesDir(context)
        logsDir(context)
        pcDir(context)
        sharedDir(context)
    }

    fun summary(context: Context): String =
        root(context).absolutePath + "\nISO  ·  Components  ·  Files  ·  Logs  ·  PC  ·  Shared"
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
