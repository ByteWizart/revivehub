package app.reviva.hub

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Pasta compartilhada pelo servidor de arquivos. Nada fora dela é acessível (bloqueia "../"). */
class FileStore(private val ctx: Context) {
    val root: File = pickRoot()
    private val base: String = root.canonicalPath

    private fun pickRoot(): File {
        val shared = File(Environment.getExternalStorageDirectory(), "RevivaHub")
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
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("name", it.name).put("dir", it.isDirectory)
                .put("size", if (it.isDirectory) 0L else it.length()).put("modified", it.lastModified()))
        }
        return JSONObject().put("path", relOf(d)).put("items", arr)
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

    fun saveUpload(rel: String, filename: String, tmp: String): Boolean {
        val dir = resolve(rel) ?: return false
        if (!dir.isDirectory) return false
        val n = cleanName(File(filename).name) ?: return false
        File(tmp).copyTo(File(dir, n), overwrite = true)
        return true
    }
}
