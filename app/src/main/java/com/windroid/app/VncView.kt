package com.windroid.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.max

/** RFB/VNC raw-framebuffer viewer for QEMU's local VNC server. */
class VncView @JvmOverloads constructor(context: Context, attrs: android.util.AttributeSet? = null) :
    View(context, attrs) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val alive = AtomicBoolean(false)
    @Volatile private var socket: Socket? = null
    @Volatile private var output: DataOutputStream? = null
    @Volatile private var frame: Bitmap? = null
    // Reuse one conversion buffer instead of allocating an IntArray for every
    // VNC rectangle; repeated allocations cause GC pauses during screen updates.
    private var pixelBuffer: IntArray? = null
    private var rawBuffer: ByteArray? = null
    @Volatile private var remoteWidth = 0
    @Volatile private var remoteHeight = 0
    private var pixelBits = 32
    private var bigEndian = false
    private var redMax = 255
    private var greenMax = 255
    private var blueMax = 255
    private var redShift = 16
    private var greenShift = 8
    private var blueShift = 0
    private var lastX = 0
    private var lastY = 0
    private var buttons = 0
    private var downX = 0f
    private var downY = 0f
    // false = posisi kursor langsung ikut jari persis seperti layar sentuh /
    // mouse PC asli (absolute). Kursor yang tampil adalah kursor Windows asli
    // yang sudah ikut tergambar di framebuffer VNC, bukan gambar buatan sendiri.
    var touchpadMode = true
    @Volatile private var statusText = "Belum terhubung"
    var onStatus: ((String) -> Unit)? = null

    init {
        // Host GPU helps scale/composite the framebuffer; it is not guest 3D acceleration.
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    fun connect(host: String = "127.0.0.1", port: Int = 5900, connectTimeoutMs: Int = 60_000) {
        disconnect()
        alive.set(true)
        setStatus("Menghubungkan ke layar VM…")
        thread(name = "WinDroid-VNC") {
            try {
                val s = connectWithRetry(host, port, connectTimeoutMs)
                socket = s
                val input = DataInputStream(BufferedInputStream(s.getInputStream()))
                val out = DataOutputStream(java.io.BufferedOutputStream(s.getOutputStream()))
                output = out
                val banner = ByteArray(12); input.readFully(banner)
                out.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII)); out.flush()
                val count = input.readUnsignedByte()
                if (count <= 0) throw IllegalStateException("Server VNC menolak koneksi")
                val types = ByteArray(count); input.readFully(types)
                if (!types.contains(1.toByte())) throw IllegalStateException("Autentikasi VNC belum didukung")
                out.writeByte(1); out.flush()
                if (input.readInt() != 0) throw IllegalStateException("Autentikasi VNC gagal")
                out.writeByte(1); out.flush()
                remoteWidth = input.readUnsignedShort()
                remoteHeight = input.readUnsignedShort()
                pixelBits = input.readUnsignedByte()
                input.readUnsignedByte()
                bigEndian = input.readUnsignedByte() != 0
                input.readUnsignedByte()
                redMax = input.readUnsignedShort(); greenMax = input.readUnsignedShort(); blueMax = input.readUnsignedShort()
                redShift = input.readUnsignedByte(); greenShift = input.readUnsignedByte(); blueShift = input.readUnsignedByte()
                input.readFully(ByteArray(3))
                val nameLength = input.readInt().coerceIn(0, 1 shl 20)
                input.readFully(ByteArray(nameLength))
                if (remoteWidth <= 0 || remoteHeight <= 0 || remoteWidth.toLong() * remoteHeight > 20_000_000L)
                    throw IllegalStateException("Resolusi VM tidak valid atau terlalu besar")
                frame = Bitmap.createBitmap(remoteWidth, remoteHeight, Bitmap.Config.RGB_565)
                pixelBuffer = IntArray(remoteWidth * remoteHeight)
                rawBuffer = ByteArray(remoteWidth * remoteHeight * 2)
                lastX = remoteWidth / 2
                lastY = remoteHeight / 2
                // Request RGB565 to halve framebuffer traffic and conversion work.
                out.writeByte(0); out.write(ByteArray(3))
                out.writeByte(16); out.writeByte(16); out.writeByte(0); out.writeByte(1)
                out.writeShort(31); out.writeShort(63); out.writeShort(31)
                out.writeByte(11); out.writeByte(5); out.writeByte(0); out.write(ByteArray(3))
                pixelBits = 16; bigEndian = false
                redMax = 31; greenMax = 63; blueMax = 31
                redShift = 11; greenShift = 5; blueShift = 0
                // SetEncodings: request raw rectangles, then request the first full frame.
                // -223 = DesktopSize, supaya server memberi tahu kalau resolusi VM berubah.
                out.writeByte(2); out.writeByte(0); out.writeShort(2); out.writeInt(0); out.writeInt(-223)
                out.writeByte(3); out.writeByte(0); out.writeShort(0); out.writeShort(0)
                out.writeShort(remoteWidth); out.writeShort(remoteHeight); out.flush()
                setStatus("Terhubung · " + remoteWidth + "×" + remoteHeight)
                while (alive.get()) {
                    when (input.readUnsignedByte()) {
                        0 -> readFramebuffer(input, out)
                        1 -> {
                            input.readUnsignedByte()
                            input.readUnsignedShort()
                            val n = input.readUnsignedShort()
                            repeat(n * 6) { input.readUnsignedByte() }
                        }
                        2 -> Unit
                        3 -> {
                            input.readUnsignedByte(); input.readUnsignedByte(); input.readUnsignedByte()
                            val len = input.readInt().coerceIn(0, 1 shl 20)
                            input.readFully(ByteArray(len))
                        }
                        else -> throw IllegalStateException("Pesan VNC tidak dikenal")
                    }
                }
            } catch (e: Exception) {
                if (alive.get()) {
                    frame = null // supaya pesan error tergambar, bukan layar terakhir
                    setStatus("VNC: " + (e.message ?: "koneksi terputus"))
                }
            } finally {
                alive.set(false)
                try { socket?.close() } catch (_: Exception) {}
                socket = null; output = null
            }
        }
    }

    /**
     * Retries the raw TCP connect until it succeeds or [totalTimeoutMs] elapses.
     * QEMU under TCG emulation can take well over a second to actually bind its
     * -vnc listener after the process itself becomes "alive", so a single
     * attempt (what this used to do) fails with ECONNREFUSED on a cold boot.
     */
    private fun connectWithRetry(host: String, port: Int, totalTimeoutMs: Int): Socket {
        val deadline = System.currentTimeMillis() + totalTimeoutMs
        var attempt = 0
        var lastError: Exception? = null
        while (alive.get() && System.currentTimeMillis() < deadline) {
            attempt++
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), 1500)
                return s
            } catch (e: Exception) {
                lastError = e
                setStatus("Menunggu QEMU membuka layar VNC… (percobaan $attempt)")
                Thread.sleep(1000)
            }
        }
        throw lastError ?: IllegalStateException("Waktu tunggu VNC habis")
    }

    private fun readFramebuffer(input: DataInputStream, out: DataOutputStream) {
        input.readUnsignedByte()
        val rectangles = input.readUnsignedShort()
        var resized = false
        repeat(rectangles) {
            val x = input.readUnsignedShort(); val y = input.readUnsignedShort()
            val w = input.readUnsignedShort(); val h = input.readUnsignedShort()
            val encoding = input.readInt()
            if (encoding == -223) {
                if (w <= 0 || h <= 0 || w.toLong() * h > 20_000_000L)
                    throw IllegalStateException("Resolusi VM tidak valid atau terlalu besar")
                remoteWidth = w
                remoteHeight = h
                frame = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
                pixelBuffer = IntArray(w * h)
                rawBuffer = ByteArray(w * h * 2)
                resized = true
                return@repeat
            }
            if (encoding != 0) throw IllegalStateException("Encoding VNC " + encoding + " belum didukung")
            val bytesPerPixel = pixelBits / 8
            if (bytesPerPixel !in 1..4 || w.toLong() * h > 20_000_000L)
                throw IllegalStateException("Format framebuffer tidak didukung")
            val byteCount = w * h * bytesPerPixel
            var raw = rawBuffer
            if (raw == null || raw.size < byteCount) {
                raw = ByteArray(byteCount)
                rawBuffer = raw
            }
            input.readFully(raw, 0, byteCount)
            var pixels = pixelBuffer
            if (pixels == null || pixels.size < w * h) {
                pixels = IntArray(w * h)
                pixelBuffer = pixels
            }
            for (i in 0 until w * h) {
                var value = 0L
                for (b in 0 until bytesPerPixel) {
                    val shift = if (bigEndian) (bytesPerPixel - 1 - b) * 8 else b * 8
                    value = value or ((raw[i * bytesPerPixel + b].toLong() and 255L) shl shift)
                }
                val r = (((value shr redShift).toInt() and redMax) * 255 / max(1, redMax))
                val g = (((value shr greenShift).toInt() and greenMax) * 255 / max(1, greenMax))
                val bl = (((value shr blueShift).toInt() and blueMax) * 255 / max(1, blueMax))
                pixels[i] = (0xff shl 24) or (r shl 16) or (g shl 8) or bl
            }
            frame?.setPixels(pixels, 0, w, x, y, w, h)
        }
        postInvalidateOnAnimation()
        synchronized(out) {
            // Setelah resolusi berubah, minta gambar penuh (bukan incremental).
            out.writeByte(3); out.writeByte(if (resized) 0 else 1); out.writeShort(0); out.writeShort(0)
            out.writeShort(remoteWidth); out.writeShort(remoteHeight); out.flush()
        }
    }

    private fun setStatus(value: String) {
        statusText = value
        post { onStatus?.invoke(value); invalidate() }
    }

    fun disconnect() {
        alive.set(false)
        try { socket?.close() } catch (_: Exception) {}
        socket = null; output = null
        frame = null
        pixelBuffer = null
        rawBuffer = null
        setStatus("Terputus")
    }

    fun moveRelative(dx: Int, dy: Int) {
        if (remoteWidth <= 0 || remoteHeight <= 0) return
        pointer(lastX + dx, lastY + dy, buttons)
    }
    fun pointer(x: Int, y: Int, mask: Int) {
        if (remoteWidth <= 0 || remoteHeight <= 0) return
        lastX = x.coerceIn(0, remoteWidth - 1)
        lastY = y.coerceIn(0, remoteHeight - 1)
        buttons = mask
        postInvalidate()
        val px = lastX
        val py = lastY
        send { writeByte(5); writeByte(mask); writeShort(px); writeShort(py); flush() }
    }
    fun key(keySym: Int, down: Boolean) {
        send { writeByte(4); writeByte(if (down) 1 else 0); writeShort(0); writeInt(keySym); flush() }
    }
    // Android melarang tulis socket di UI thread, jadi input dikirim lewat thread sendiri (berurutan).
    private val sender = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun send(block: DataOutputStream.() -> Unit) {
        sender.execute {
            try { output?.let { synchronized(it) { it.block() } } } catch (_: Exception) {}
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xff090e16.toInt())
        val bitmap = frame
        if (bitmap != null) {
            // Rasio asli dipertahankan (ada pinggiran kosong). Kursor yang
            // terlihat adalah kursor Windows asli dari framebuffer VNC.
            canvas.drawBitmap(bitmap, null, screenRect(), paint)
        } else {
            val density = resources.displayMetrics.density
            paint.color = 0xffe8eef8.toInt()
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 16f * density
            canvas.drawText(statusText, width / 2f, height / 2f, paint)
            paint.color = 0xff8a96a8.toInt()
            paint.textSize = 12f * density
            canvas.drawText("Boot pertama bisa lama, jangan ditutup", width / 2f, height / 2f + 26f * density, paint)
        }
    }

    // Gestur: tap = klik kiri, tahan = klik kanan, tap lalu geser = drag,
    // geser dua jari = scroll.
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var moved = false
    private var multiTouch = false
    private var longPressed = false
    private var dragging = false
    private var lastTapAt = 0L
    private var scrollY = 0f
    private var restX = 0f
    private var restY = 0f

    private val longPress = Runnable {
        if (!moved && !multiTouch && !dragging) {
            longPressed = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            click(4)
        }
    }

    private fun click(button: Int) {
        pointer(lastX, lastY, buttons or button)
        pointer(lastX, lastY, buttons and button.inv())
    }

    /** Area gambar VM: sebesar mungkin, di tengah, tanpa mengubah rasio. */
    private fun screenRect(): Rect {
        if (remoteWidth <= 0 || remoteHeight <= 0) return Rect(0, 0, width, height)
        val scale = kotlin.math.min(width.toFloat() / remoteWidth, height.toFloat() / remoteHeight)
        val w = (remoteWidth * scale).toInt()
        val h = (remoteHeight * scale).toInt()
        val left = (width - w) / 2
        val top = (height - h) / 2
        return Rect(left, top, left + w, top + h)
    }

    private fun jumpTo(x: Float, y: Float) {
        val r = screenRect()
        pointer(
            ((x - r.left) / max(1, r.width()) * remoteWidth).toInt(),
            ((y - r.top) / max(1, r.height()) * remoteHeight).toInt(),
            buttons
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (remoteWidth <= 0 || remoteHeight <= 0) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x; startY = event.y
                downX = event.x; downY = event.y
                moved = false; multiTouch = false; longPressed = false
                restX = 0f; restY = 0f
                if (!touchpadMode) jumpTo(event.x, event.y)
                if (event.eventTime - lastTapAt < 250) {
                    dragging = true
                    pointer(lastX, lastY, buttons or 1)
                } else postDelayed(longPress, 500)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                removeCallbacks(longPress)
                scrollY = event.getY(0)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && (kotlin.math.abs(event.x - startX) > touchSlop ||
                        kotlin.math.abs(event.y - startY) > touchSlop)) {
                    moved = true
                    removeCallbacks(longPress)
                }
                if (multiTouch) {
                    if (event.pointerCount >= 2) {
                        val delta = event.getY(0) - scrollY
                        if (kotlin.math.abs(delta) > touchSlop * 2) {
                            click(if (delta > 0) 8 else 16)
                            scrollY = event.getY(0)
                        }
                    }
                } else if (touchpadMode) {
                    if (moved) {
                        // Sisa pecahan disimpan supaya gerakan pelan tidak hilang.
                        restX += (event.x - downX) / max(1, screenRect().width()) * remoteWidth * 1.5f
                        restY += (event.y - downY) / max(1, screenRect().height()) * remoteHeight * 1.5f
                        val dx = restX.toInt()
                        val dy = restY.toInt()
                        restX -= dx; restY -= dy
                        pointer(lastX + dx, lastY + dy, buttons)
                    }
                    downX = event.x; downY = event.y
                } else jumpTo(event.x, event.y)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (dragging) {
                    pointer(lastX, lastY, buttons and 1.inv())
                    dragging = false
                    lastTapAt = 0L
                } else if (!moved && !longPressed) {
                    if (multiTouch) click(4) else {
                        click(1)
                        lastTapAt = event.eventTime
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) pointer(lastX, lastY, buttons and 1.inv())
                dragging = false
            }
        }
        return true
    }

    fun clickLeft(pressed: Boolean) = pointer(lastX, lastY, if (pressed) buttons or 1 else buttons and 1.inv())
    fun clickRight(pressed: Boolean) = pointer(lastX, lastY, if (pressed) buttons or 4 else buttons and 4.inv())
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
