package com.windroid

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.*
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val files = listOf("windows.iso", "QEMU_EFI.fd", "en-us")
    private lateinit var status: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        fun button(label: String, action: () -> Unit) =
            box.addView(Button(this).apply { text = label; setOnClickListener { action() } })
        files.forEachIndexed { i, name -> button("Impor $name") { pick(i) } }
        button("Jalankan VM") { start() }
        button("Buka layar (VNC)") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("vnc://127.0.0.1:5900")))
            } catch (e: Exception) {
                status.text = "Pasang aplikasi VNC (mis. AVNC), lalu sambungkan ke 127.0.0.1:5900"
            }
        }
        button("Matikan paksa") { stopService(Intent(this, VmService::class.java)) }
        button("Lihat log") {
            status.text = File(filesDir, "qemu.log").takeIf { it.exists() }
                ?.readText()?.takeLast(3000) ?: "Belum ada log"
        }
        status = TextView(this)
        box.addView(status)
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun pick(i: Int) = startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), i)

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        val name = files[request]
        status.text = "Menyalin $name..."
        thread {
            val message = try {
                val temp = File(filesDir, "$name.tmp")
                contentResolver.openInputStream(uri)!!.use { input ->
                    temp.outputStream().use { input.copyTo(it, 1 shl 20) }
                }
                check(temp.renameTo(File(filesDir, name)))
                "$name siap"
            } catch (e: Exception) { "Gagal: ${e.message}" }
            runOnUiThread { status.text = message }
        }
    }

    private fun start() {
        val qemu = File(applicationInfo.nativeLibraryDir, "libqemu-system-aarch64.so")
        val missing = files.take(2).filter { !File(filesDir, it).exists() }
        when {
            !qemu.exists() -> status.text = "Binary QEMU belum disertakan di APK (lihat README)"
            missing.isNotEmpty() -> status.text = "Impor dulu: " + missing.joinToString()
            else -> {
                startForegroundService(Intent(this, VmService::class.java))
                status.text = "VM dijalankan"
            }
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
