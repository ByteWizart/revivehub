package app.reviva.hub

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

/** Pasta compartilhada pelo servidor de arquivos. Nada fora dela é acessível (bloqueia "../"). */
class FileStore(private val ctx: Context) {
    val root: File = pickRoot()
    private val base: String = root.canonicalPath

    private fun pickRoot(): File {
        val ext = Environment.getExternalStorageDirectory()
        val legacy = File(ext, "RevivaHub")
        val shared = if (legacy.isDirectory && !File(ext, "CellHost").exists()) legacy else File(ext, "CellHost")
        if ((shared.isDirectory || shared.mkdirs()) && shared.canWrite()) return shared
        val app = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        app.mkdirs()
        return app
    }

    fun resolve(rel: String): File? {
        val f = File(root, rel).canonicalFile
        return if (f.path == base || f.path.startsWith(base + File.separator)) f else null
    }

    private fun relOf(f: File): String = f.path.removePrefix(base).trimStart(File.separatorChar)

    private fun cleanName(n: String): String? {
        val s = n.trim()
        return if (s.isEmpty() || s == "." || s == ".." || s.contains('/') || s.contains('\\')) null else s
    }

    fun list(rel: String): JSONObject? {
        val d = resolve(rel) ?: return null
        if (!d.isDirectory) return null
        val items = (d.listFiles() ?: emptyArray<File>())
            .filter { !it.name.endsWith(".part") }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("name", it.name).put("dir", it.isDirectory)
                .put("size", if (it.isDirectory) 0L else it.length()).put("modified", it.lastModified()))
        }
        return JSONObject()
            .put("path", relOf(d))
            .put("freeMb", root.usableSpace / 1048576L)
            .put("totalMb", root.totalSpace / 1048576L)
            .put("items", arr)
    }

    fun readTextPreview(rel: String, maxBytes: Int = 65536): String? {
        val f = resolve(rel) ?: return null
        if (!f.isFile) return null
        val len = minOf(f.length(), maxBytes.toLong()).toInt()
        val buf = ByteArray(len)
        f.inputStream().use { ins ->
            var off = 0
            while (off < len) {
                val n = ins.read(buf, off, len - off)
                if (n <= 0) break
                off += n
            }
            return String(buf, 0, off, Charsets.UTF_8)
        }
    }

    fun mkdir(rel: String, name: String): Boolean {
        val n = cleanName(name) ?: return false
        val parent = resolve(rel) ?: return false
        return File(parent, n).mkdir()
    }

    fun delete(rel: String): Boolean {
        val f = resolve(rel) ?: return false
        if (f.path == base) return false
        return f.deleteRecursively()
    }

    fun rename(rel: String, name: String): Boolean {
        val n = cleanName(name) ?: return false
        val f = resolve(rel) ?: return false
        if (f.path == base) return false
        val dst = File(f.parentFile, n)
        return !dst.exists() && f.renameTo(dst)
    }

    /** Grava o corpo de um envio direto no destino, sem cópias intermediárias. */
    fun saveStream(rel: String, filename: String, input: InputStream, length: Long): Boolean {
        val dir = resolve(rel) ?: return false
        if (!dir.isDirectory || length < 0 || length > dir.usableSpace) return false
        val n = cleanName(filename) ?: return false
        val part = File(dir, ".$n.part")
        try {
            part.outputStream().use { out ->
                val buf = ByteArray(65536)
                var left = length
                while (left > 0) {
                    val r = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (r < 0) return false
                    out.write(buf, 0, r)
                    left -= r
                }
            }
            val dst = File(dir, n)
            if (dst.isDirectory) return false
            dst.delete()
            return part.renameTo(dst)
        } finally {
            part.delete()
        }
    }

    /** Copia ou move um item para outra pasta, sem sobrescrever (ganha " (2)" no nome). */
    fun transfer(rel: String, toDir: String, move: Boolean): Boolean {
        val src = resolve(rel) ?: return false
        val dir = resolve(toDir) ?: return false
        if (src.path == base || !src.exists() || !dir.isDirectory) return false
        // Uma pasta não pode ir para dentro dela mesma.
        if (src.isDirectory && (dir.path == src.path || dir.path.startsWith(src.path + File.separator))) return false
        if (move && src.parentFile?.path == dir.path) return true
        var dst = File(dir, src.name)
        val ext = if (src.isFile && src.extension.isNotEmpty()) "." + src.extension else ""
        var i = 2
        while (dst.exists()) dst = File(dir, src.name.removeSuffix(ext) + " (" + i++ + ")" + ext)
        if (move && src.renameTo(dst)) return true
        if (!src.copyRecursively(dst)) return false
        return !move || src.deleteRecursively()
    }
}
