package com.windroid.app

import com.winroid.app.R

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

class WindowsActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("windroid_vms", MODE_PRIVATE) }
    private lateinit var list: LinearLayout
    private lateinit var empty: TextView
    @Volatile private var launchInProgress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_windows)
        list = findViewById(R.id.vmListContainer)
        empty = findViewById(R.id.vmEmptyText)
        findViewById<Button>(R.id.createVmButton).setOnClickListener { showCreateDialog() }
        findViewById<Button>(R.id.windowsLicenseButton).setOnClickListener { showLicenseHelp() }
        renderList()
    }

    private fun showLicenseHelp() {
        AlertDialog.Builder(this)
            .setTitle("Lisensi Windows & akun Microsoft")
            .setMessage(
                "Untuk menghubungkan lisensi digital ke akun Microsoft, lakukan dari dalam desktop Windows VM:\n\n" +
                "1. Pastikan Windows VM tersambung ke internet.\n" +
                "2. Buka Settings > System > Activation.\n" +
                "3. Periksa status Activation. Jika tersedia, pilih Add an account lalu masuk dengan akun Microsoft yang memiliki lisensi digital.\n" +
                "4. Jika lisensi sudah tertaut, jalankan Activation troubleshooter dan pilih perubahan perangkat keras hanya jika memang relevan.\n\n" +
                "Masuk dengan akun Microsoft saja tidak memberi lisensi Windows. Edisi Windows harus cocok dengan lisensi yang dimiliki. WinDroid tidak mengaktifkan Windows secara otomatis dan tidak meminta kata sandi akun."
            )
            .setPositiveButton("Mengerti", null)
            .setNeutralButton("Buka akun Microsoft") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://account.microsoft.com/devices")))
                } catch (_: Exception) {
                    AlertDialog.Builder(this).setMessage("Browser tidak tersedia. Buka https://account.microsoft.com/devices secara manual.")
                        .setPositiveButton("OK", null).show()
                }
            }
            .show()
    }

    private fun showCreateDialog() {
        val input = EditText(this).apply { hint = "Contoh: Windows 11"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Nama mesin virtual").setView(input)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Buat") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    AlertDialog.Builder(this).setMessage("Nama VM tidak boleh kosong.").setPositiveButton("OK", null).show()
                } else {
                    val arr = readVms()
                    arr.put(JSONObject().put("id", System.currentTimeMillis().toString()).put("name", name))
                    prefs.edit().putString("items", arr.toString()).apply()
                    renderList()
                }
            }.show()
    }

    private fun readVms(): JSONArray = try { JSONArray(prefs.getString("items", "[]")) } catch (_: Exception) { JSONArray() }

    private fun launchVm(openButton: Button) {
        if (launchInProgress) return
        launchInProgress = true
        openButton.isEnabled = false
        openButton.text = "Menyiapkan..."
        val spinner = android.widget.ProgressBar(this).apply { setPadding(0, 16, 0, 16) }
        val progress = AlertDialog.Builder(this)
            .setTitle("Menyiapkan desktop Windows")
            .setMessage("Memeriksa runtime, firmware, ISO, dan QEMU. Proses berjalan di latar belakang.")
            .setView(spinner)
            .setCancelable(false)
            .show()
        Thread({
            val result = try {
                VmLauncher.start(applicationContext)
            } catch (e: Throwable) {
                "VM gagal dimulai: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                progress.dismiss()
                launchInProgress = false
                openButton.isEnabled = true
                openButton.text = "Jalankan"
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.startsWith("Profil")) {
                    startActivity(Intent(this, VmActivity::class.java))
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Desktop belum dapat dibuka")
                        .setMessage(result)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }, "WinDroid-VM-launch").start()
    }

    private fun renderList() {
        list.removeAllViews()
        val arr = readVms()
        empty.visibility = if (arr.length() == 0) TextView.VISIBLE else TextView.GONE
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val name = item.optString("name", "Windows VM")
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(28, 24, 28, 24)
                setBackgroundResource(R.drawable.bg_card)
            }
            val title = TextView(this).apply {
                text = name
                textSize = 24f
                setTextColor(getColor(R.color.text_primary))
            }
            val subtitle = TextView(this).apply {
                text = "Windows 11 ARM64 · Optimasi otomatis saat mulai"
                textSize = 16f
                setTextColor(getColor(R.color.text_muted))
                setPadding(0, 10, 0, 18)
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val open = Button(this).apply {
                text = "Jalankan"
                textSize = 16f
                isAllCaps = false
                setBackgroundResource(R.drawable.bg_button_primary)
                setTextColor(0xFF07111F.toInt())
                setOnClickListener { launchVm(this) }
            }
            val delete = Button(this).apply {
                text = "Hapus"
                textSize = 16f
                isAllCaps = false
                setBackgroundResource(R.drawable.bg_button_secondary)
                setTextColor(getColor(R.color.text_primary))
                setOnClickListener {
                    AlertDialog.Builder(this@WindowsActivity).setTitle("Hapus profil?")
                        .setMessage("Profil '$name' akan dihapus. File disk virtual tidak otomatis dihapus.")
                        .setNegativeButton("Batal", null)
                        .setPositiveButton("Hapus") { _, _ -> removeVm(item.optString("id")); renderList() }.show()
                }
            }
            val lp = LinearLayout.LayoutParams(0, 60, 1f)
            lp.marginEnd = 12
            actions.addView(open, lp)
            actions.addView(delete, LinearLayout.LayoutParams(0, 60, 1f))
            card.addView(title)
            card.addView(subtitle)
            card.addView(actions)
            val cardLp = LinearLayout.LayoutParams(-1, -2)
            cardLp.bottomMargin = 18
            list.addView(card, cardLp)
        }
    }

    private fun removeVm(id: String) {
        val old = readVms()
        val next = JSONArray()
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("id") != id) next.put(item)
        }
        prefs.edit().putString("items", next.toString()).apply()
    }
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
}
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
