package app.reviva.hub

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object Net {
    const val UA = "RevivaHub/0.3.0 (https://github.com/ByteWizart/revivehub)"

    private fun open(url: String): HttpURLConnection {
        var u = url
        for (i in 0 until 6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", UA)
            c.connectTimeout = 20000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("redirecionamento inválido")
                u = URL(URL(u), loc).toString()
                c.disconnect()
                continue
            }
            if (code != 200) {
                c.disconnect()
                throw IOException("HTTP " + code + " ao acessar " + URL(url).host)
            }
            return c
        }
        throw IOException("redirecionamentos demais")
    }

    fun getJson(url: String): String = open(url).inputStream.bufferedReader().use { it.readText() }

    fun pct(done: Long, total: Long): String =
        if (total > 0) (done * 100 / total).toString() + "%" else (done / 1048576).toString() + " MB"

    fun download(url: String, dest: File, sha256: String?, onProgress: (Long, Long) -> Unit) {
        val c = open(url)
        val total = c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
        val md = MessageDigest.getInstance("SHA-256")
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".part")
        c.inputStream.use { ins ->
            FileOutputStream(tmp).use { out ->
                val buf = ByteArray(65536)
                var done = 0L
                var last = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    md.update(buf, 0, n)
                    done += n
                    val now = System.currentTimeMillis()
                    if (now - last > 500) { onProgress(done, total); last = now }
                }
            }
        }
        val hex = md.digest().joinToString("") { String.format("%02x", it) }
        if (sha256 != null && !hex.equals(sha256, ignoreCase = true)) {
            tmp.delete()
            throw IOException("o arquivo baixado não confere com o checksum")
        }
        dest.delete()
        if (!tmp.renameTo(dest)) throw IOException("falha ao salvar o arquivo")
    }
}
