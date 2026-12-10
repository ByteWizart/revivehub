package app.reviva.hub

import android.content.Context
import android.os.Build
import java.io.File

/** Baixa e instala o Java (versão para Android) dentro do app. */
object JavaRuntime {
    fun arch(): String {
        for (a in Build.SUPPORTED_ABIS) {
            when (a) {
                "arm64-v8a" -> return "aarch64"
                "armeabi-v7a" -> return "arm"
                "x86_64" -> return "x86_64"
                "x86" -> return "x86"
            }
        }
        return "aarch64"
    }

    /** Qual Java a versão do Minecraft precisa. */
    fun majorFor(mc: String): Int {
        val p = mc.split('.').mapNotNull { s -> s.takeWhile { c -> c.isDigit() }.toIntOrNull() }
        if (p.isEmpty()) return 21
        if (p[0] >= 26) return 25
        val minor = p.getOrElse(1) { 0 }
        val patch = p.getOrElse(2) { 0 }
        return if (minor < 20 || (minor == 20 && patch < 5)) 17 else 21
    }

    fun home(ctx: Context, major: Int) = File(ctx.filesDir, "runtime/java-" + major + "-openjdk")

    fun isInstalled(ctx: Context, major: Int) = File(home(ctx, major), "bin/java").exists()

    fun install(ctx: Context, major: Int, status: (String) -> Unit) {
        if (isInstalled(ctx, major)) return
        val a = arch()
        val want = JavaShas.map[major.toString() + "-" + a]
            ?: throw Exception("Não há pacote de Java " + major + " para este aparelho (" + a + ")")
        val rt = File(ctx.filesDir, "runtime")
        rt.mkdirs()
        val tar = File(ctx.cacheDir, "jre-" + major + ".tar.xz")
        val url = "https://github.com/Project-crafting/openjdk-android-hostcraft/releases/download/" +
            JavaShas.TAG + "/jre-" + major + "-" + a + ".tar.xz"
        status("Baixando o Java " + major + "...")
        Net.download(url, tar, want) { d, t -> status("Baixando o Java " + major + ": " + Net.pct(d, t)) }
        status("Extraindo o Java " + major + " (pode levar alguns minutos)...")
        home(ctx, major).deleteRecursively()
        TarXz.extract(tar, rt)
        tar.delete()
        val java = File(home(ctx, major), "bin/java")
        if (!java.exists()) throw Exception("pacote de Java inválido")
        java.setExecutable(true, false)
    }
}
