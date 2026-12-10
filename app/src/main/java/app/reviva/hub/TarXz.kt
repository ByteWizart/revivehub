package app.reviva.hub

import android.system.Os
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/** Extrator mínimo de .tar.xz / .tar.gz com suporte a symlinks, hardlinks e cabeçalhos longos. */
object TarXz {
    private fun readFully(i: InputStream, b: ByteArray, len: Int): Boolean {
        var o = 0
        while (o < len) {
            val n = i.read(b, o, len - o)
            if (n < 0) return false
            o += n
        }
        return true
    }

    private fun skipFully(i: InputStream, n: Long) {
        var left = n
        val b = ByteArray(8192)
        while (left > 0) {
            val r = i.read(b, 0, minOf(b.size.toLong(), left).toInt())
            if (r < 0) throw EOFException()
            left -= r
        }
    }

    private fun str(b: ByteArray, off: Int, len: Int): String {
        var e = off
        while (e < off + len && b[e].toInt() != 0) e++
        return String(b, off, e - off, Charsets.UTF_8)
    }

    private fun oct(b: ByteArray, off: Int, len: Int): Long {
        val s = str(b, off, len).trim()
        return if (s.isEmpty()) 0L else s.toLong(8)
    }

    fun extract(src: File, dest: File, gzip: Boolean = false, filter: (String) -> Boolean = { true }) {
        dest.mkdirs()
        val base = dest.canonicalPath
        val raw = BufferedInputStream(FileInputStream(src), 65536)
        (if (gzip) java.util.zip.GZIPInputStream(raw) else XZInputStream(raw)).use { ins ->
            val h = ByteArray(512)
            var pendingPath: String? = null
            var pendingLink: String? = null
            val deferredHardlinks = ArrayList<Pair<File, File>>()
            while (readFully(ins, h, 512)) {
                if (h.all { it.toInt() == 0 }) break
                val size = oct(h, 124, 12)
                val padded = (size + 511) / 512 * 512
                val type = h[156].toInt().toChar()
                if (type == 'L' || type == 'K' || type == 'x' || type == 'g') {
                    val data = ByteArray(size.toInt())
                    if (!readFully(ins, data, data.size)) throw EOFException()
                    skipFully(ins, padded - size)
                    val text = String(data, Charsets.UTF_8)
                    when (type) {
                        'L' -> pendingPath = text.trimEnd('\u0000', '\n')
                        'K' -> pendingLink = text.trimEnd('\u0000', '\n')
                        'x' -> {
                            for (rec in text.split('\n')) {
                                val kp = rec.indexOf(" path=")
                                if (kp >= 0) pendingPath = rec.substring(kp + 6)
                                val kl = rec.indexOf(" linkpath=")
                                if (kl >= 0) pendingLink = rec.substring(kl + 10)
                            }
                        }
                    }
                    continue
                }
                var name = str(h, 0, 100)
                if (str(h, 257, 6) == "ustar") {
                    val pre = str(h, 345, 155)
                    if (pre.isNotEmpty()) name = pre + "/" + name
                }
                if (pendingPath != null) name = pendingPath
                var linkTarget = pendingLink ?: str(h, 157, 100)
                pendingPath = null
                pendingLink = null

                name = name.removePrefix("./").trimStart('/')
                if (name.isEmpty() || name == ".") { skipFully(ins, padded); continue }
                val out = File(dest, name)
                if (!out.canonicalPath.startsWith(base)) throw IOException("caminho inválido no pacote")
                if (!filter(name)) {
                    if (type == '0' || type == '\u0000') skipFully(ins, padded)
                    continue
                }
                val mode = oct(h, 100, 8).toInt()
                when (type) {
                    '5' -> out.mkdirs()
                    '2' -> {
                        out.parentFile?.mkdirs()
                        out.delete()
                        runCatching { Os.symlink(linkTarget, out.path) }
                    }
                    '1' -> {
                        linkTarget = linkTarget.removePrefix("./").trimStart('/')
                        val target = File(dest, linkTarget)
                        if (target.canonicalPath.startsWith(base)) {
                            out.parentFile?.mkdirs()
                            out.delete()
                            if (target.exists()) {
                                val linked = runCatching { Os.link(target.path, out.path); true }.getOrDefault(false)
                                if (!linked) target.copyTo(out, overwrite = true)
                                if (target.canExecute()) out.setExecutable(true, false)
                            } else {
                                deferredHardlinks.add(target to out)
                            }
                        }
                    }
                    '0', '\u0000' -> {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { o ->
                            var left = size
                            val buf = ByteArray(65536)
                            while (left > 0) {
                                val n = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                if (n < 0) throw EOFException()
                                o.write(buf, 0, n)
                                left -= n
                            }
                        }
                        skipFully(ins, padded - size)
                        out.setReadable(true, false)
                        if ((mode and 73) != 0 || name.contains("/bin/") || name.endsWith(".so") || name.contains(".so.")) {
                            out.setExecutable(true, false)
                        }
                    }
                    else -> skipFully(ins, padded)
                }
            }
            for ((target, out) in deferredHardlinks) {
                if (target.exists() && !out.exists()) {
                    val linked = runCatching { Os.link(target.path, out.path); true }.getOrDefault(false)
                    if (!linked) target.copyTo(out, overwrite = true)
                    if (target.canExecute()) out.setExecutable(true, false)
                }
            }
        }
    }
}
