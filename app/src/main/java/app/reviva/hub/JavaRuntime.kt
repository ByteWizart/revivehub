package app.reviva.hub

import android.content.Context
import android.os.Build
import org.json.JSONArray
import java.io.File

/** Baixa e instala o Java (versão para Android) dentro do app, com fallback automático. */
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

    private fun pojavArch(a: String): String = when (a) {
        "aarch64" -> "arm64"
        "arm" -> "arm"
        "x86_64" -> "x86_64"
        "x86" -> "x86"
        else -> "arm64"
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

    fun isInstalled(ctx: Context, major: Int): Boolean {
        val h = home(ctx, major)
        val java = File(h, "bin/java")
        if (!java.isFile) return false
        val libDir = File(h, "lib")
        if (!libDir.isDirectory) return false
        return libDir.walkTopDown().any { it.isFile && it.name == "libjvm.so" }
    }

    fun libDirs(home: File): List<String> {
        val out = LinkedHashSet<String>()
        val lib = File(home, "lib")
        if (lib.isDirectory) {
            lib.walkTopDown().maxDepth(3).filter { it.isDirectory }.forEach { out.add(it.path) }
        }
        return out.toList()
    }

    private fun markExecutables(home: File) {
        File(home, "bin").listFiles()?.forEach { it.setExecutable(true, false) }
        File(home, "lib").walkTopDown().forEach { f ->
            if (f.isFile && (f.name.endsWith(".so") || f.name.contains(".so.") || f.name == "jspawnhelper")) {
                f.setExecutable(true, false)
            }
        }
    }

    private fun normalizeExtractedLayout(rt: File, targetHome: File) {
        if (File(targetHome, "bin/java").isFile) return
        val found = rt.walkTopDown().maxDepth(4)
            .firstOrNull { it.isFile && it.name == "java" && it.parentFile?.name == "bin" }
            ?.parentFile?.parentFile
            ?: throw Exception("pacote de Java inválido (bin/java não encontrado)")
        if (found.canonicalPath != targetHome.canonicalPath) {
            targetHome.deleteRecursively()
            if (!found.renameTo(targetHome)) {
                found.copyRecursively(targetHome, overwrite = true)
                found.deleteRecursively()
            }
        }
    }

    private fun findPojavAssetUrl(major: Int, arch: String): String? {
        val pa = pojavArch(arch)
        val prefixes = listOf("jre$major-$pa-", "jre$major-$arch-")
        val releases = JSONArray(Net.getJson("https://api.github.com/repos/PojavLauncherTeam/android-openjdk-build-multiarch/releases?per_page=25"))
        for (i in 0 until releases.length()) {
            val assets = releases.getJSONObject(i).optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                val name = a.optString("name")
                if (prefixes.any { name.startsWith(it) } && name.endsWith(".tar.xz")) {
                    return a.optString("browser_download_url").takeIf { it.isNotEmpty() }
                }
            }
        }
        return null
    }

    fun install(ctx: Context, major: Int, force: Boolean = false, status: (String) -> Unit) {
        val targetHome = home(ctx, major)
        if (!force && isInstalled(ctx, major)) {
            markExecutables(targetHome)
            return
        }
        val a = arch()
        val rt = File(ctx.filesDir, "runtime")
        rt.mkdirs()
        val tar = File(ctx.cacheDir, "jre-" + major + ".tar.xz")

        val primarySha = JavaShas.map["$major-$a"]
        val primaryUrl = if (primarySha != null) {
            "https://github.com/Project-crafting/openjdk-android-hostcraft/releases/download/" +
                JavaShas.TAG + "/jre-" + major + "-" + a + ".tar.xz"
        } else null

        var lastErr: Exception? = null
        // O APK já traz o Java: só copia (sem internet).
        var downloaded = Bundle.copy(ctx, "jre-" + major + "-" + a + ".tar.xz", tar)

        if (!downloaded && primaryUrl != null) {
            try {
                status("Baixando o Java $major...")
                Net.download(primaryUrl, tar, primarySha) { d, t ->
                    status("Baixando o Java $major: " + Net.pct(d, t))
                }
                downloaded = true
            } catch (e: Exception) {
                lastErr = e
                tar.delete()
            }
        }

        if (!downloaded) {
            try {
                status("Buscando fonte alternativa do Java $major...")
                val fallbackUrl = findPojavAssetUrl(major, a)
                    ?: (if (major == 25) findPojavAssetUrl(21, a) else null)
                    ?: throw (lastErr ?: Exception("Não há pacote de Java $major disponível para $a"))
                Net.download(fallbackUrl, tar, null) { d, t ->
                    status("Baixando o Java $major: " + Net.pct(d, t))
                }
                downloaded = true
            } catch (e: Exception) {
                tar.delete()
                throw (lastErr ?: e)
            }
        }

        try {
            status("Extraindo o Java $major (pode levar alguns minutos)...")
            targetHome.deleteRecursively()
            TarXz.extract(tar, rt)
            normalizeExtractedLayout(rt, targetHome)
            if (!isInstalled(ctx, major)) throw Exception("pacote de Java incompleto após extração")
            markExecutables(targetHome)
        } finally {
            tar.delete()
        }
    }
}
