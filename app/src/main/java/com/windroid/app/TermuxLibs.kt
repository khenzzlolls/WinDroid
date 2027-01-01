package com.windroid.app

import android.content.Context
import org.tukaani.xz.XZInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Mengunduh library pendamping xorriso dari repo resmi Termux (sekali saja).
 * Library disimpan dengan nama aslinya (mis. libreadline.so.8) dan dimuat
 * lewat LD_LIBRARY_PATH.
 */
object TermuxLibs {
    private const val REPO = "https://packages.termux.dev/apt/termux-main"

    private class Pkg(val file: String, val sha256: String, val depends: List<String>)

    @Synchronized
    fun ensure(context: Context, onProgress: (String) -> Unit = {}): File =
        install(context, "termux-libs", listOf("xorriso", "libandroid-support"), onProgress)

    /** QEMU Termux (punya VNC) beserta library dan berkas share/qemu. */
    @Synchronized
    fun ensureQemu(context: Context, onProgress: (String) -> Unit = {}): File =
        install(context, "termux-qemu", listOf("qemu-system-aarch64-headless", "qemu-common", "libandroid-support"), onProgress)

    private fun install(context: Context, folder: String, roots: List<String>, onProgress: (String) -> Unit): File {
        val dir = File(context.filesDir, folder)
        // Penanda versi 2: instalasi lama (tanpa libpulsecommon) diunduh ulang.
        val done = File(dir, ".ok2")
        if (done.isFile) return dir
        dir.deleteRecursively()
        dir.mkdirs()

        onProgress("Mengunduh daftar paket Termux...")
        val index = loadIndex()
        val queue = ArrayList(roots)
        val links = HashMap<String, String>()
        var i = 0
        while (i < queue.size) {
            val name = queue[i++]
            val pkg = index[name] ?: throw IOException("Paket $name tidak ada di repo Termux.")
            onProgress("Mengunduh $name...")
            val deb = File(context.cacheDir, "$name.deb")
            // Paket yang sudah terunduh utuh dipakai lagi.
            if (!deb.isFile || !sha256(deb).equals(pkg.sha256, ignoreCase = true)) {
                download(pkg, deb)
            }
            extract(deb, dir, links)
            for (dep in pkg.depends) if (dep !in queue) queue.add(dep)
        }

        // Symlink di dalam paket (libfoo.so.8 -> libfoo.so.8.2) dijadikan salinan.
        for (link in links.keys) {
            // File aslinya sudah ada (symlink bernama sama dari subfolder pulseaudio):
            // menyalin ke diri sendiri justru menghapusnya.
            if (File(dir, link).isFile) continue
            var target = links[link]
            var hops = 0
            while (target != null && !File(dir, target).isFile && hops++ < 8) target = links[target]
            if (target != null && File(dir, target).isFile) {
                File(dir, target).copyTo(File(dir, link), overwrite = true)
            }
        }
        done.writeText("ok")
        // Paket .deb baru dibuang setelah instalasi lengkap.
        for (name in queue) File(context.cacheDir, "$name.deb").delete()
        return dir
    }

    private fun open(url: String): InputStream {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 30000
        connection.readTimeout = 60000
        if (connection.responseCode != 200) throw IOException("Unduhan gagal (${connection.responseCode}): $url")
        return connection.inputStream
    }

    private fun loadIndex(): Map<String, Pkg> {
        val result = HashMap<String, Pkg>()
        val fields = HashMap<String, String>()
        fun flush() {
            val name = fields["Package"]
            val file = fields["Filename"]
            val sha = fields["SHA256"]
            if (name != null && file != null && sha != null) {
                val depends = fields["Depends"].orEmpty().split(",")
                    .map { it.substringBefore("|").substringBefore("(").trim() }
                    .filter { it.isNotEmpty() }
                result[name] = Pkg(file, sha, depends)
            }
            fields.clear()
        }
        open("$REPO/dists/stable/main/binary-aarch64/Packages").bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isBlank()) flush()
                else if (!line.startsWith(" ") && line.contains(": ")) {
                    fields[line.substringBefore(": ")] = line.substringAfter(": ")
                }
            }
        }
        flush()
        return result
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun download(pkg: Pkg, target: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        open("$REPO/${pkg.file}").use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (!actual.equals(pkg.sha256, ignoreCase = true)) throw IOException("Checksum ${pkg.file} tidak cocok.")
    }

    /** .deb adalah arsip ar; isinya ada di data.tar.xz. */
    private fun extract(deb: File, dir: File, links: MutableMap<String, String>) {
        DataInputStream(deb.inputStream().buffered()).use { input ->
            input.readFully(ByteArray(8))
            val header = ByteArray(60)
            while (true) {
                input.readFully(header)
                val name = String(header, 0, 16).trim().removeSuffix("/")
                val size = String(header, 48, 10).trim().toLong()
                if (name == "data.tar.xz") {
                    untar(DataInputStream(XZInputStream(input)), dir, links)
                    return
                }
                var left = size + (size and 1L)
                while (left > 0) {
                    val skipped = input.skip(left)
                    if (skipped <= 0) throw IOException("Arsip .deb rusak.")
                    left -= skipped
                }
            }
        }
    }

    private fun untar(tar: DataInputStream, dir: File, links: MutableMap<String, String>) {
        val header = ByteArray(512)
        val buffer = ByteArray(65536)
        fun text(from: Int, length: Int) = String(header, from, length).substringBefore('\u0000')
        while (true) {
            tar.readFully(header)
            if (header[0] == 0.toByte()) return
            val path = text(0, 100)
            val size = text(124, 12).trim().ifEmpty { "0" }.toLong(8)
            val type = header[156].toInt().toChar()
            val name = path.substringAfterLast('/')
            // libpulsecommon-*.so milik PulseAudio berada di subfolder usr/lib/pulseaudio.
            val parent = path.substringBeforeLast('/')
            val isLib = (parent.endsWith("usr/lib") || parent.endsWith("usr/lib/pulseaudio")) &&
                name.contains(".so")
            if (isLib && type == '2') links[name] = text(157, 100).substringAfterLast('/')
            val target = when {
                type != '0' && type != '\u0000' -> null
                isLib || path.endsWith("usr/bin/qemu-system-aarch64") -> File(dir, name)
                path.contains("usr/share/qemu/") && !name.startsWith("edk2-") &&
                    !path.contains("..") -> File(dir, "share/" + path.substringAfter("usr/share/qemu/"))
                else -> null
            }
            target?.parentFile?.mkdirs()
            val output = target?.outputStream()
            output.use {
                var left = size
                while (left > 0) {
                    val n = minOf(left, buffer.size.toLong()).toInt()
                    tar.readFully(buffer, 0, n)
                    it?.write(buffer, 0, n)
                    left -= n
                }
            }
            val padding = ((512 - size % 512) % 512).toInt()
            tar.readFully(buffer, 0, padding)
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
