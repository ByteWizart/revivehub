package app.reviva.hub

import android.content.Context
import java.io.File

/** Arquivos que o CI embute dentro do APK (pasta assets/bundle): o app funciona sem baixar nada extra. */
object Bundle {
    private const val DIR = "bundle"

    fun has(ctx: Context, name: String): Boolean =
        runCatching { ctx.assets.list(DIR)?.contains(name) == true }.getOrDefault(false)

    fun list(ctx: Context, prefix: String, suffix: String): List<String> =
        runCatching { ctx.assets.list(DIR)?.filter { it.startsWith(prefix) && it.endsWith(suffix) } ?: emptyList() }
            .getOrDefault(emptyList())

    /** Copia o arquivo embutido para [dest]. Devolve false se este APK não o traz. */
    fun copy(ctx: Context, name: String, dest: File): Boolean {
        if (!has(ctx, name)) return false
        dest.parentFile?.mkdirs()
        ctx.assets.open("$DIR/$name").use { i -> dest.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
        return true
    }
}
