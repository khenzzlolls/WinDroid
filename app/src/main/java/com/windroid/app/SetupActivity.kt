package com.windroid.app

import com.winroid.app.R

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.widget.Button
import android.widget.TextView

class SetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        setContentView(R.layout.activity_setup)
        Launcher.bind(this)

        val path = getExternalFilesDir(null) ?: filesDir
        val req = RequirementsChecker.check(this, path.absolutePath)
        findViewById<TextView>(R.id.reqStorageText).text =
            RequirementsChecker.formatGb(req.freeStorageBytes)
        findViewById<TextView>(R.id.reqRamText).text =
            "RAM total: ${RequirementsChecker.formatGb(req.totalRamBytes)}"

        // Kalau ESD/ISO/disk sudah ada, batas ruang untuk unduhan pertama tidak berlaku lagi.
        val prepared = java.io.File(WinDroidStorage.pcDir(this), "disk.img").exists() ||
            java.io.File(WinDroidStorage.isoDir(this), "windows11-arm64.iso").isFile ||
            java.io.File(WinDroidStorage.isoDir(this), "windows11-arm64.esd").isFile
        val verdict = findViewById<TextView>(R.id.reqVerdictText)
        verdict.text = if (prepared) {
            "File Windows sudah ada di HP.\nLanjutkan untuk membuka VM."
        } else if (RequirementsChecker.storageOk(req)) {
            "Penyimpanan memenuhi batas minimum 30 GB.\nRuntime Windows disiapkan saat diperlukan."
        } else {
            "Ruang kosong belum cukup. Sediakan minimal 30 GB.\nPersiapan runtime ditunda."
        }

        findViewById<Button>(R.id.refreshReqButton).setOnClickListener { recreate() }
        findViewById<Button>(R.id.continueButton).setOnClickListener {
            startActivity(Intent(this, DownloadActivity::class.java))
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
