package com.windroid.app

import org.json.JSONObject

data class RuntimeConfig(
    val exePath: String,
    val prefixPath: String,
    val box64Path: String,
    val runtimeDir: String
) {
    fun toJson(): String = JSONObject()
        .put("exe_path", exePath)
        .put("prefix_path", prefixPath)
        .put("box64_path", box64Path)
        .put("runtime_dir", runtimeDir)
        .toString()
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
