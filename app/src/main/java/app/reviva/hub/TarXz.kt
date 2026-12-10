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

/** Extrator mínimo de .tar.xz (sem depender de java.nio.file, que não existe no Android antigo). */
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
            var pending: String? = null
            while (readFully(ins, h, 512)) {
                if (h.all { it.toInt() == 0 }) break
                val size = oct(h, 124, 12)
                val padded = (size + 511) / 512 * 512
                val type = h[156].toInt().toChar()
                if (type == 'L' || type == 'x' || type == 'g') {
                    val data = ByteArray(size.toInt())
                    if (!readFully(ins, data, data.size)) throw EOFException()
                    skipFully(ins, padded - size)
                    val text = String(data, Charsets.UTF_8)
                    if (type == 'L') pending = text.trimEnd('\u0000', '\n')
                    else if (type == 'x') {
                        for (rec in text.split('\n')) {
                            val k = rec.indexOf(" path=")
                            if (k >= 0) pending = rec.substring(k + 6)
                        }
                    }
                    continue
                }
                var name = str(h, 0, 100)
                if (str(h, 257, 6) == "ustar") {
                    val pre = str(h, 345, 155)
                    if (pre.isNotEmpty()) name = pre + "/" + name
                }
                if (pending != null) name = pending!!
                pending = null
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
                        Os.symlink(str(h, 157, 100), out.path)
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
                        if ((mode and 73) != 0) out.setExecutable(true, false)
                    }
                    else -> skipFully(ins, padded)
                }
            }
        }
    }
}
