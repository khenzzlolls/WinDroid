package com.windroid.app

import com.winroid.app.R

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.text.TextWatcher
import android.text.Editable

class VmActivity : Activity() {
    private lateinit var screen: VncView
    private lateinit var controls: LinearLayout
    private lateinit var keyboard: EditText

    private fun startVm() {
        if (QemuProcess.isRunning()) {
            screen.connect()
            return
        }
        Thread {
            val result = VmLauncher.start(applicationContext)
            runOnUiThread {
                if (result.startsWith("Profil")) {
                    android.os.Handler(mainLooper).postDelayed({ screen.connect() }, 1800)
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("VM belum dapat dimulai")
                        .setMessage(result)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }.start()
    }

    // systemUiVisibility tetap dipakai agar layar penuh juga jalan di Android lama.
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        // Layar sampai ke area notch/punch-hole, jadi tidak ada garis hitam di samping.
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        setContentView(R.layout.activity_vm)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            window.setSustainedPerformanceMode(true)
        }

        screen = findViewById(R.id.vncScreen)
        controls = findViewById(R.id.vmControlsPanel)
        keyboard = findViewById(R.id.vmKeyboardInput)
        screen.onStatus = { /* Status text intentionally hidden. */ }

        findViewById<Button>(R.id.vmControlsToggle).setOnClickListener {
            controls.visibility = if (controls.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        findViewById<Button>(R.id.vmDisconnectButton).setOnClickListener {
            screen.disconnect()
            QemuProcess.stop()
            finish()
        }

        findViewById<Button>(R.id.vmModeButton).setOnClickListener { button ->
            screen.touchpadMode = !screen.touchpadMode
            (button as Button).text = if (screen.touchpadMode) "Trackpad" else "Sentuh langsung"
        }
        findViewById<Button>(R.id.vmMouseToggle).setOnClickListener {
            val buttons = findViewById<View>(R.id.vmMouseButtons)
            buttons.visibility = if (buttons.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        bindMouseButton(R.id.mouseLeftButton, true)
        bindMouseButton(R.id.mouseRightButton, false)

        findViewById<Button>(R.id.vmKeyboardButton).setOnClickListener {
            keyboard.requestFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(keyboard, InputMethodManager.SHOW_IMPLICIT)
        }

        keyboard.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (count > 0) s?.subSequence(start, start + count)?.forEach { ch ->
                    val sym = if (ch.code > 0xff) 0x01000000 or ch.code else ch.code
                    screen.key(sym, true)
                    screen.key(sym, false)
                }
            }
            override fun afterTextChanged(s: Editable?) {
                if (!s.isNullOrEmpty()) s.clear()
            }
        })
        keyboard.setOnEditorActionListener { _, _, _ ->
            screen.key(0xff0d, true)
            screen.key(0xff0d, false)
            true
        }

        // VM biasanya sudah dimulai oleh WindowsActivity sebelum layar ini dibuka;
        // di sini cukup sambung lagi, atau mulai otomatis kalau belum jalan (mis.
        // kembali ke layar ini setelah proses QEMU sempat berhenti).
        startVm()
    }

    private fun bindMouseButton(id: Int, left: Boolean) {
        findViewById<Button>(id).setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (left) screen.clickLeft(true) else screen.clickRight(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (left) screen.clickLeft(false) else screen.clickRight(false)
            }
            true
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val sym = when (event.keyCode) {
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xffe1
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> 0xffe3
            KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> 0xffe9
            KeyEvent.KEYCODE_ENTER -> 0xff0d
            KeyEvent.KEYCODE_BACK -> 0xff1b
            KeyEvent.KEYCODE_TAB -> 0xff09
            KeyEvent.KEYCODE_DEL -> 0xff08
            KeyEvent.KEYCODE_FORWARD_DEL -> 0xffff
            KeyEvent.KEYCODE_ESCAPE -> 0xff1b
            KeyEvent.KEYCODE_DPAD_LEFT -> 0xff51
            KeyEvent.KEYCODE_DPAD_UP -> 0xff52
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0xff53
            KeyEvent.KEYCODE_DPAD_DOWN -> 0xff54
            KeyEvent.KEYCODE_HOME -> 0xff50
            KeyEvent.KEYCODE_MOVE_END -> 0xff57
            KeyEvent.KEYCODE_PAGE_UP -> 0xff55
            KeyEvent.KEYCODE_PAGE_DOWN -> 0xff56
            KeyEvent.KEYCODE_F1 -> 0xffbe
            KeyEvent.KEYCODE_F2 -> 0xffbf
            KeyEvent.KEYCODE_F3 -> 0xffc0
            KeyEvent.KEYCODE_F4 -> 0xffc1
            KeyEvent.KEYCODE_F5 -> 0xffc2
            KeyEvent.KEYCODE_F6 -> 0xffc3
            KeyEvent.KEYCODE_F7 -> 0xffc4
            KeyEvent.KEYCODE_F8 -> 0xffc5
            KeyEvent.KEYCODE_F9 -> 0xffc6
            KeyEvent.KEYCODE_F10 -> 0xffc7
            KeyEvent.KEYCODE_F11 -> 0xffc8
            KeyEvent.KEYCODE_F12 -> 0xffc9
            else -> event.unicodeChar
        }
        if (sym != 0 && event.keyCode != KeyEvent.KEYCODE_BACK) {
            screen.key(sym, event.action == KeyEvent.ACTION_DOWN)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        if (::screen.isInitialized) screen.disconnect()
        super.onDestroy()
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
