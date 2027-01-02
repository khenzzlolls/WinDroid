package com.windroid.app

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Resumable Microsoft ESD transfer with HTTP validation, retries and SHA-256 verification. */
object ResumableEsdDownloader {
    enum class State { IDLE, RUNNING, PAUSED, COMPLETE, FAILED, CANCELLED }

    @Volatile var state = State.IDLE; private set
    @Volatile var downloaded = 0L; private set
    @Volatile var total = MicrosoftIsoBot.expectedSize; private set
    @Volatile var speedBytesPerSecond = 0L; private set
    @Volatile var error = ""; private set
    @Volatile var phase = "Siap"; private set

    @Volatile private var activeConnection: HttpURLConnection? = null
    private var worker: Thread? = null
    private val pauseRequested = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    private lateinit var partial: File
    private lateinit var target: File

    @Synchronized fun start(context: Context) {
        if (state == State.RUNNING) return
        val dir = WinDroidStorage.isoDir(context.applicationContext)
        if (!dir.exists() && !dir.mkdirs()) {
            state = State.FAILED
            error = "Folder penyimpanan tidak dapat dibuat: ${dir.absolutePath}"
            phase = "Download gagal."
            return
        }

        partial = File(dir, "windows11-arm64.esd.part")
        target = File(dir, "windows11-arm64.esd")
        total = MicrosoftIsoBot.expectedSize

        // Recover an interrupted/undersized final-name ESD as a resumable .part file.
        if (target.isFile && target.length() in 1 until total) {
            if (!partial.isFile || target.length() > partial.length()) {
                if (partial.exists() && !partial.delete()) {
                    state = State.FAILED
                    error = "File parsial lama tidak dapat diganti."
                    phase = "Pemulihan download gagal."
                    return
                }
                if (!target.renameTo(partial)) {
                    target.copyTo(partial, overwrite = true)
                    if (!target.delete()) {
                        state = State.FAILED
                        error = "ESD tidak lengkap tidak dapat dipindahkan ke file resume."
                        phase = "Pemulihan download gagal."
                        return
                    }
                }
            } else if (!target.delete()) {
                state = State.FAILED
                error = "ESD tidak lengkap tidak dapat dibersihkan."
                phase = "Pemulihan download gagal."
                return
            }
        }

        if (target.isFile && target.length() == total) {
            phase = "Memverifikasi ESD yang sudah ada..."
            if (sha256(target).equals(MicrosoftIsoBot.expectedSha256, ignoreCase = true)) {
                state = State.COMPLETE
                downloaded = total
                phase = "ESD sudah tersedia dan SHA-256 terverifikasi."
                error = ""
                return
            }
            if (!target.delete()) {
                state = State.FAILED
                error = "ESD lama memiliki checksum salah dan tidak dapat dihapus."
                phase = "Pemulihan download gagal."
                return
            }
        }

        pauseRequested.set(false)
        cancelRequested.set(false)
        error = ""
        downloaded = if (partial.isFile) partial.length().coerceAtMost(total) else 0L
        state = State.RUNNING
        phase = "Menyiapkan koneksi Microsoft..."
        speedBytesPerSecond = 0L
        worker = Thread({ transfer() }, "WinDroid-ESD-Download").also { it.start() }
    }

    fun pause() {
        if (state == State.RUNNING) {
            pauseRequested.set(true)
            activeConnection?.disconnect()
        }
    }

    @Synchronized fun resume(context: Context) {
        if (state != State.RUNNING) start(context)
    }

    /** Restores completed state when the verified-size ESD is present after app restart. */
    @Synchronized fun restoreCompletedIfPresent(context: Context) {
        if (state != State.IDLE) return
        val dir = WinDroidStorage.isoDir(context.applicationContext)
        val file = File(dir, "windows11-arm64.esd")
        val part = File(dir, "windows11-arm64.esd.part")
        total = MicrosoftIsoBot.expectedSize

        if (file.isFile && file.length() in 1 until total) {
            // Preserve the larger partial copy so the next Start action resumes it.
            if (!part.isFile || file.length() > part.length()) {
                if (part.exists()) part.delete()
                if (!file.renameTo(part)) {
                    runCatching { file.copyTo(part, overwrite = true); file.delete() }
                }
            } else {
                file.delete()
            }
        }

        if (file.isFile && file.length() == total &&
            runCatching { sha256(file).equals(MicrosoftIsoBot.expectedSha256, ignoreCase = true) }.getOrDefault(false)) {
            downloaded = file.length()
            speedBytesPerSecond = 0L
            error = ""
            phase = "ESD selesai dan SHA-256 terverifikasi."
            state = State.COMPLETE
        } else if (file.exists() && file.length() == total) {
            file.delete()
        }
    }

    @Synchronized fun cancel() {
        cancelRequested.set(true)
        pauseRequested.set(false)
        activeConnection?.disconnect()
        worker?.interrupt()
        if (::partial.isInitialized) partial.delete()
        downloaded = 0L
        state = State.CANCELLED
        phase = "Download dibatalkan."
        error = ""
    }

    private fun transfer() {
        try {
            var offset = if (partial.isFile) partial.length() else 0L
            if (offset > total) {
                if (!partial.delete()) throw IOException("File parsial melebihi ukuran ESD dan tidak dapat dihapus.")
                offset = 0L
            }
            downloaded = offset
            var attempts = 0
            var lastTime = System.currentTimeMillis()
            var lastBytes = offset

            while (offset < total) {
                checkStop()
                var conn: HttpURLConnection? = null
                try {
                    phase = if (offset > 0L) {
                        "Melanjutkan download: ${offset * 100L / total}%"
                    } else {
                        "Menghubungi server Microsoft..."
                    }

                    conn = (URL(MicrosoftIsoBot.sourceUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 25_000
                        readTimeout = 45_000
                        instanceFollowRedirects = true
                        useCaches = false
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "WinDroid/1.0 (Android)")
                        setRequestProperty("Accept", "application/octet-stream,*/*")
                        setRequestProperty("Accept-Encoding", "identity")
                        if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
                    }
                    activeConnection = conn
                    val response = conn.responseCode

                    if (response !in 200..299) {
                        val detail = try {
                            (conn.errorStream ?: conn.inputStream).bufferedReader().use { it.readText().take(300) }
                        } catch (_: Exception) { "" }
                        throw IOException(
                            "Server Microsoft membalas HTTP $response" +
                                if (detail.isNotBlank()) ": $detail" else "."
                        )
                    }

                    if (offset > 0L && response == HttpURLConnection.HTTP_OK) {
                        // Server ignored Range. Restart cleanly instead of appending a full response.
                        offset = 0L
                        downloaded = 0L
                        RandomAccessFile(partial, "rw").use { it.setLength(0L) }
                    } else if (offset > 0L && response != HttpURLConnection.HTTP_PARTIAL) {
                        throw IOException("Server tidak mengirim HTTP 206 untuk resume (HTTP $response).")
                    } else if (offset == 0L && response != HttpURLConnection.HTTP_OK) {
                        throw IOException("Respons awal server tidak valid: HTTP $response.")
                    }

                    if (response == HttpURLConnection.HTTP_PARTIAL) {
                        val range = conn.getHeaderField("Content-Range")
                            ?: throw IOException("Server mengirim HTTP 206 tanpa header Content-Range.")
                        val match = Regex("^bytes (\\d+)-(\\d+)/(\\d+)$").matchEntire(range.trim())
                            ?: throw IOException("Header Content-Range tidak valid: $range")
                        val rangeStart = match.groupValues[1].toLong()
                        val rangeEnd = match.groupValues[2].toLong()
                        val rangeTotal = match.groupValues[3].toLong()
                        if (rangeStart != offset || rangeEnd < rangeStart || rangeTotal != total) {
                            throw IOException(
                                "Rentang data server tidak cocok (mulai $rangeStart, total $rangeTotal; " +
                                    "diharapkan mulai $offset, total $total)."
                            )
                        }
                    }

                    val expectedRemaining = total - offset
                    val contentLength = conn.getHeaderField("Content-Length")?.toLongOrNull()
                    if (contentLength != null && contentLength != expectedRemaining) {
                        throw IOException(
                            "Ukuran respons server tidak cocok: $contentLength byte, " +
                                "diharapkan $expectedRemaining byte."
                        )
                    }

                    phase = "Mendownload"
                    conn.inputStream.use { input ->
                        RandomAccessFile(partial, "rw").use { output ->
                            output.setLength(offset)
                            output.seek(offset)
                            val buffer = ByteArray(256 * 1024)
                            while (offset < total) {
                                checkStop()
                                val count = input.read(
                                    buffer, 0, minOf(buffer.size.toLong(), total - offset).toInt()
                                )
                                if (count < 0) break
                                if (count == 0) continue
                                output.write(buffer, 0, count)
                                offset += count
                                downloaded = offset

                                val now = System.currentTimeMillis()
                                if (now - lastTime >= 1000L) {
                                    speedBytesPerSecond =
                                        ((offset - lastBytes) * 1000L / (now - lastTime)).coerceAtLeast(0L)
                                    lastTime = now
                                    lastBytes = offset
                                }
                            }
                            output.fd.sync()
                        }
                    }

                    if (offset != total) {
                        throw IOException("Koneksi terputus pada $offset dari $total byte.")
                    }
                    break
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    if (pauseRequested.get() || cancelRequested.get()) throw InterruptedException()
                    attempts++
                    val statusIsPermanent = e.message?.contains("HTTP 403") == true ||
                        e.message?.contains("HTTP 404") == true ||
                        e.message?.contains("HTTP 410") == true
                    if (statusIsPermanent || attempts >= 8) throw e
                    phase = "Koneksi gagal (${e.message ?: e.javaClass.simpleName}); mencoba ulang $attempts/8..."
                    Thread.sleep((attempts * 1_000L).coerceAtMost(8_000L))
                } finally {
                    conn?.disconnect()
                    if (activeConnection === conn) activeConnection = null
                }
            }

            phase = "Memeriksa SHA-256..."
            if (!partial.isFile || partial.length() != total) {
                throw IOException("Ukuran file ESD akhir tidak cocok: ${if (partial.isFile) partial.length() else 0L} dari $total byte.")
            }
            val hash = sha256(partial)
            if (!hash.equals(MicrosoftIsoBot.expectedSha256, ignoreCase = true)) {
                partial.delete()
                throw IllegalStateException("SHA-256 tidak cocok. File parsial dihapus karena integritasnya tidak valid.")
            }

            if (target.exists() && !target.delete()) {
                throw IOException("File ESD lama tidak dapat diganti.")
            }
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                if (!partial.delete()) partial.deleteOnExit()
            }
            if (!target.isFile || target.length() != total) {
                throw IOException("File ESD final tidak lengkap setelah dipindahkan.")
            }
            downloaded = target.length()
            total = MicrosoftIsoBot.expectedSize
            state = State.COMPLETE
            phase = "Download selesai dan SHA-256 terverifikasi."
            error = ""
        } catch (e: InterruptedException) {
            if (cancelRequested.get()) {
                state = State.CANCELLED
                phase = "Download dibatalkan."
            } else {
                state = State.PAUSED
                phase = "Download dijeda. File sementara disimpan."
            }
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
            state = State.FAILED
            phase = "Download gagal."
        } finally {
            activeConnection?.disconnect()
            activeConnection = null
        }
    }

    private fun checkStop() {
        if (cancelRequested.get() || pauseRequested.get() || Thread.currentThread().isInterrupted) {
            throw InterruptedException()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1024 * 1024).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
