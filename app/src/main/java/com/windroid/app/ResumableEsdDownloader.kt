package com.windroid.app

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Win ESD transfer: Range resume, strict lengths, retries and SHA-256 validation. */
object ResumableEsdDownloader {
    enum class State { IDLE, RUNNING, PAUSED, COMPLETE, FAILED, CANCELLED }
    @Volatile var state = State.IDLE; private set
    @Volatile var downloaded = 0L; private set
    @Volatile var total = MicrosoftIsoBot.expectedSize; private set
    @Volatile var speedBytesPerSecond = 0L; private set
    @Volatile var error = ""; private set
    @Volatile var phase = "Siap"; private set

    private var worker: Thread? = null
    @Volatile private var activeConnection: HttpURLConnection? = null
    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private lateinit var partial: File
    private lateinit var target: File

    @Synchronized fun start(context: Context) {
        if (state == State.RUNNING) return
        val dir = WinDroidStorage.isoDir(context.applicationContext)
        if (!dir.exists() && !dir.mkdirs()) { state = State.FAILED; error = "Folder penyimpanan tidak dapat dibuat."; return }
        partial = File(dir, "windows11-arm64.esd.part")
        target = File(dir, "windows11-arm64.esd")
        total = MicrosoftIsoBot.expectedSize
        if (target.isFile && target.length() == total) {
            state = State.COMPLETE; downloaded = total; phase = "ESD sudah tersedia."; error = ""; return
        }
        pauseRequested.set(false); cancelRequested.set(false); error = ""
        downloaded = if (partial.isFile) partial.length().coerceAtMost(total) else 0L
        state = State.RUNNING; phase = "Menyiapkan koneksi Microsoft..."; speedBytesPerSecond = 0L
        worker = Thread({ transfer() }, "WinDroid-ESD-Download").also { it.start() }
    }

    fun pause() {
        if (state == State.RUNNING) { pauseRequested.set(true); activeConnection?.disconnect() }
    }

    @Synchronized fun resume(context: Context) { if (state != State.RUNNING) start(context) }

    /** Restores the completed state when the verified ESD already exists after an app restart. */
    @Synchronized fun restoreCompletedIfPresent(context: Context) {
        if (state != State.IDLE) return
        val file = File(WinDroidStorage.isoDir(context.applicationContext), "windows11-arm64.esd")
        if (file.isFile && file.length() == MicrosoftIsoBot.expectedSize) {
            total = MicrosoftIsoBot.expectedSize
            downloaded = file.length()
            speedBytesPerSecond = 0L
            error = ""
            phase = "ESD selesai dan tersimpan."
            state = State.COMPLETE
        }
    }

    @Synchronized fun cancel() {
        cancelRequested.set(true); pauseRequested.set(false); activeConnection?.disconnect(); worker?.interrupt()
        if (::partial.isInitialized) partial.delete()
        downloaded = 0L; state = State.CANCELLED; phase = "Download dibatalkan."; error = ""
    }

    private fun transfer() {
        try {
            var offset = if (partial.isFile) partial.length() else 0L
            if (offset > total) { if (!partial.delete()) throw IllegalStateException("File parsial tidak valid."); offset = 0L }
            downloaded = offset
            var attempts = 0
            var lastTime = System.currentTimeMillis()
            var lastBytes = offset
            while (offset < total) {
                checkStop()
                var conn: HttpURLConnection? = null
                try {
                    phase = if (offset > 0L) "Melanjutkan download: " + (offset * 100L / total) + "%" else "Menghubungi server Microsoft..."
                    conn = (URL(MicrosoftIsoBot.sourceUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20000; readTimeout = 30000; instanceFollowRedirects = true
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "Win")
                        setRequestProperty("Accept-Encoding", "identity")
                        if (offset > 0L) setRequestProperty("Range", "bytes=" + offset + "-")
                    }
                    activeConnection = conn
                    val response = conn.responseCode
                    if (response == 403 || response == 404 || response == 410) throw IllegalStateException("URL Microsoft tidak tersedia lagi (HTTP " + response + ").")
                    if (offset == 0L && response != HttpURLConnection.HTTP_OK) throw java.io.IOException("Respons server: HTTP " + response)
                    if (offset > 0L && response == HttpURLConnection.HTTP_OK) {
                        offset = 0L; downloaded = 0L
                        RandomAccessFile(partial, "rw").use { it.setLength(0L) }
                    } else if (offset > 0L && response != HttpURLConnection.HTTP_PARTIAL) {
                        throw java.io.IOException("Server menolak resume: HTTP " + response)
                    }
                    val expected = total - offset
                    val receivedLength = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                    if (receivedLength != expected) throw java.io.IOException("Content-Length tidak cocok: " + receivedLength + ", diharapkan " + expected)
                    phase = "Mendownload"
                    conn.inputStream.use { input ->
                        RandomAccessFile(partial, "rw").use { output ->
                            output.setLength(offset); output.seek(offset)
                            val buffer = ByteArray(256 * 1024)
                            while (offset < total) {
                                checkStop()
                                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), total - offset).toInt())
                                if (count < 0) break
                                if (count == 0) continue
                                output.write(buffer, 0, count); offset += count; downloaded = offset
                                val now = System.currentTimeMillis()
                                if (now - lastTime >= 1000L) {
                                    speedBytesPerSecond = ((offset - lastBytes) * 1000L / (now - lastTime)).coerceAtLeast(0L)
                                    lastTime = now; lastBytes = offset
                                }
                            }
                            output.fd.sync()
                        }
                    }
                    if (offset != total) throw java.io.IOException("Koneksi terputus pada " + offset + " dari " + total + " byte.")
                    break
                } catch (e: InterruptedException) { throw e }
                catch (e: Exception) {
                    if (pauseRequested.get() || cancelRequested.get()) throw InterruptedException()
                    attempts++
                    if (attempts >= 10 || (offset == 0L && attempts >= 3)) throw e
                    phase = "Koneksi terputus, mencoba ulang (" + attempts + ")..."
                    Thread.sleep((attempts * 700L).coerceAtMost(5000L))
                } finally {
                    conn?.disconnect()
                    if (activeConnection === conn) activeConnection = null
                }
            }
            phase = "Memeriksa SHA-256..."
            val hash = sha256(partial)
            if (!hash.equals(MicrosoftIsoBot.expectedSha256, true)) {
                partial.delete()
                throw IllegalStateException("SHA-256 tidak cocok. File dihapus karena integritasnya tidak valid.")
            }
            if (target.exists() && !target.delete()) throw IllegalStateException("File ESD lama tidak dapat diganti.")
            if (!partial.renameTo(target)) { partial.copyTo(target, overwrite = true); partial.delete() }
            downloaded = target.length(); total = MicrosoftIsoBot.expectedSize
            state = State.COMPLETE; phase = "Download selesai dan SHA-256 terverifikasi."; error = ""
        } catch (e: InterruptedException) {
            if (cancelRequested.get()) { state = State.CANCELLED; phase = "Download dibatalkan." }
            else { state = State.PAUSED; phase = "Download dijeda. File sementara disimpan." }
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName; state = State.FAILED; phase = "Download gagal."
        } finally { activeConnection?.disconnect(); activeConnection = null }
    }

    private fun checkStop() {
        if (cancelRequested.get() || pauseRequested.get() || Thread.currentThread().isInterrupted) throw InterruptedException()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1024 * 1024).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; if (n > 0) digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}