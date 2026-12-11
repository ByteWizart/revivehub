package app.reviva.hub

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.ArrayDeque

data class AiModel(val id: String, val name: String, val repo: String, val file: String, val sizeMb: Int)

/** Motor llama.cpp para Android (build oficial), fixado por versão e checksum SHA-256. */
object LlamaRuntime {
    const val TAG = "b13141"
    const val SHA = "c33ed6ba3f83ca5179b7be6d2a855e047cd94c4ed1052abedd654319cfec8655"

    /** O pacote oficial do llama.cpp é compilado para Android 9 (API 28) ou mais novo. */
    fun unsupportedReason(): String? = when {
        !Build.SUPPORTED_ABIS.contains("arm64-v8a") -> "a IA local só funciona em celulares de 64 bits (arm64)"
        Build.VERSION.SDK_INT < 28 -> "a IA local precisa do Android 9 ou mais novo"
        else -> null
    }

    fun supported(): Boolean = unsupportedReason() == null
    fun home(ctx: Context) = File(ctx.filesDir, "llama/llama-" + TAG)
    fun installed(ctx: Context) = File(home(ctx), "llama-server").exists() && File(home(ctx), "libllama.so").exists()

    private fun wanted(n: String): Boolean {
        val b = n.substringAfterLast('/')
        return b == "llama-server" || b == "libllama.so" || b == "libllama-common.so" ||
            b == "libllama-server-impl.so" || b == "libmtmd.so" || b.startsWith("libggml")
    }

    fun install(ctx: Context, status: (String) -> Unit) {
        val tar = File(ctx.cacheDir, "llama-" + TAG + ".tar.gz")
        val url = "https://github.com/ggml-org/llama.cpp/releases/download/" + TAG + "/llama-" + TAG + "-bin-android-arm64.tar.gz"
        if (!Bundle.copy(ctx, "llama.tar.gz", tar)) {
            status("Baixando o motor de IA...")
            Net.download(url, tar, SHA) { d, t -> status("Baixando o motor de IA: " + Net.pct(d, t)) }
        }
        status("Extraindo o motor de IA (pode levar alguns minutos)...")
        File(ctx.filesDir, "llama").deleteRecursively()
        TarXz.extract(tar, File(ctx.filesDir, "llama"), true) { wanted(it) }
        tar.delete()
        val s = File(home(ctx), "llama-server")
        if (!s.exists()) throw Exception("pacote do motor de IA inválido")
        s.setExecutable(true, false)
    }
}

/** IA local: llama-server como processo filho (só em 127.0.0.1), acessado pelo painel e pela API do hub. */
object Ai {
    const val PORT = 8081
    val catalog = listOf(
        AiModel("qwen3-0.6b", "Qwen3 0.6B (rápido, básico)", "Qwen/Qwen3-0.6B-GGUF", "Qwen3-0.6B-Q8_0.gguf", 650),
        AiModel("gemma3-1b", "Gemma 3 1B (leve)", "ggml-org/gemma-3-1b-it-GGUF", "gemma-3-1b-it-Q4_K_M.gguf", 800),
        AiModel("qwen3-1.7b", "Qwen3 1.7B (equilibrado)", "Qwen/Qwen3-1.7B-GGUF", "Qwen3-1.7B-Q8_0.gguf", 1830),
        AiModel("qwen3-4b", "Qwen3 4B (para 6 GB de RAM ou mais)", "Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf", 2500)
    )

    private lateinit var ctx: Context
    @Volatile var state = McState.NOT_INSTALLED
    @Volatile var message = ""
    @Volatile var busy = false
    @Volatile var activeModel = ""
    @Volatile private var proc: Process? = null
    @Volatile private var wantRun = false
    @Volatile private var heatPaused = false
    private val log = ArrayDeque<Pair<Long, String>>()
    private var seq = 0L
    private val lock = Any()

    private val modelsDir get() = File(ctx.filesDir, "ai/models")
    private val prefs get() = ctx.getSharedPreferences("ai", Context.MODE_PRIVATE)

    fun setup(c: Context) {
        ctx = c.applicationContext
        if (state == McState.NOT_INSTALLED && LlamaRuntime.installed(ctx)) state = McState.STOPPED
    }

    fun label(): String = when (state) {
        McState.NOT_INSTALLED -> "não instalada"
        McState.INSTALLING -> "instalando"
        McState.STOPPED -> "parada"
        McState.STARTING -> "carregando o modelo"
        McState.RUNNING -> "no ar (" + activeModel + ")"
        McState.STOPPING -> "parando"
        McState.ERROR -> "erro"
    }

    fun addLog(line: String) {
        synchronized(lock) {
            seq++
            log.addLast(Pair(seq, line))
            while (log.size > 300) log.removeFirst()
        }
    }

    fun logAfter(after: Long): JSONObject {
        val arr = JSONArray()
        var last = after
        synchronized(lock) {
            val a = if (after > seq) 0L else after
            for (e in log) if (e.first > a) { arr.put(JSONObject().put("n", e.first).put("t", e.second)); last = e.first }
            if (after > seq) last = seq
        }
        return JSONObject().put("lines", arr).put("seq", last)
    }

    fun status(): JSONObject = JSONObject()
        .put("state", state.name)
        .put("message", message)
        .put("busy", busy)
        .put("runtime", LlamaRuntime.installed(ctx))
        .put("supported", LlamaRuntime.supported())
        .put("reason", LlamaRuntime.unsupportedReason() ?: "")
        .put("model", activeModel)
        .put("ctx", prefs.getInt("ctx", 2048))

    fun models(): JSONObject {
        val inst = JSONArray()
        (modelsDir.listFiles() ?: emptyArray<File>()).filter { it.name.endsWith(".gguf") }.sortedBy { it.name }
            .forEach { inst.put(JSONObject().put("file", it.name).put("mb", it.length() / 1048576)) }
        val cat = JSONArray()
        catalog.forEach { cat.put(JSONObject().put("id", it.id).put("name", it.name).put("mb", it.sizeMb).put("file", it.file)) }
        return JSONObject().put("catalog", cat).put("installed", inst)
    }

    // ---------- instalação ----------
    fun installRuntime() {
        synchronized(this) {
            if (busy || state == McState.STARTING || state == McState.RUNNING) return
            busy = true
            state = McState.INSTALLING
            message = "Preparando..."
        }
        Thread {
            try {
                LlamaRuntime.unsupportedReason()?.let { throw Exception(it) }
                if (ctx.filesDir.usableSpace < 500L * 1024 * 1024) throw Exception("pouco espaço livre: são necessários uns 500 MB")
                LlamaRuntime.install(ctx) { message = it }
                message = ""
                state = McState.STOPPED
            } catch (e: Exception) {
                message = "Falha na instalação: " + (e.message ?: e.javaClass.simpleName)
                state = if (LlamaRuntime.installed(ctx)) McState.STOPPED else McState.NOT_INSTALLED
            } finally {
                busy = false
            }
        }.start()
    }

    fun downloadModel(id: String, url: String) {
        synchronized(this) { if (busy) return; busy = true }
        Thread {
            val dest: File
            try {
                val m = catalog.firstOrNull { it.id == id }
                val link: String
                val name: String
                if (m != null) {
                    link = "https://huggingface.co/" + m.repo + "/resolve/main/" + m.file
                    name = m.file
                } else {
                    val clean = url.substringBefore('?')
                    if (!url.startsWith("https://") || !clean.endsWith(".gguf")) throw Exception("use um link https que termine em .gguf")
                    link = url
                    name = clean.substringAfterLast('/')
                }
                if (!Regex("[A-Za-z0-9._-]+\\.gguf").matches(name)) throw Exception("nome de arquivo inválido")
                val needMb = (m?.sizeMb ?: 2000) + 200
                if (ctx.filesDir.usableSpace < needMb.toLong() * 1024 * 1024) throw Exception("pouco espaço livre: precisa de uns " + needMb + " MB")
                modelsDir.mkdirs()
                dest = File(modelsDir, name)
                Net.download(link, dest, null) { d, t -> message = "Baixando " + name + ": " + Net.pct(d, t) }
                val magic = ByteArray(4)
                FileInputStream(dest).use { it.read(magic) }
                if (String(magic) != "GGUF") { dest.delete(); throw Exception("o arquivo baixado não é um modelo GGUF") }
                message = "Modelo baixado: " + name
            } catch (e: Exception) {
                message = "Falha no download: " + (e.message ?: e.javaClass.simpleName)
            } finally {
                busy = false
            }
        }.start()
    }

    fun deleteModel(file: String): Boolean {
        if (!Regex("[A-Za-z0-9._-]+\\.gguf").matches(file)) return false
        if (file == activeModel && state != McState.STOPPED && state != McState.ERROR) return false
        return File(modelsDir, file).delete()
    }

    // ---------- execução ----------
    fun start(file: String, ctxSize: Int) {
        synchronized(this) {
            if (state != McState.STOPPED && state != McState.ERROR) return
            val f = File(modelsDir, file)
            if (!Regex("[A-Za-z0-9._-]+\\.gguf").matches(file) || !f.exists()) { message = "Modelo não encontrado"; return }
            val cfg = HubConfig(ctx)
            // O modelo é lido direto do arquivo (mmap): só recusamos o que não cabe no aparelho.
            val needMb = (f.length() / 1048576 * 1.05 + 150 + ctxSize * 0.1).toInt()
            val total = SystemStats.totalRamMb(ctx)
            if (needMb > total * 0.8) { message = "Esse modelo precisa de uns " + needMb + " MB e o aparelho tem " + total + " MB de RAM. Escolha um modelo menor ou reduza o contexto."; return }
            val free = SystemStats.availRamMb(ctx)
            val warn = if (needMb > free + 200) "Pouca memória livre (" + free + " MB): a IA pode ficar lenta. Parar o Minecraft ajuda." else ""
            activeModel = file
            prefs.edit().putString("model", file).putInt("ctx", ctxSize).apply()
            wantRun = true
            state = McState.STARTING
            message = warn
        }
        Thread { run(file, ctxSize) }.start()
    }

    private fun healthy(): Boolean = try {
        val c = URL("http://127.0.0.1:" + PORT + "/health").openConnection() as HttpURLConnection
        c.connectTimeout = 1000
        c.readTimeout = 1500
        val ok = c.responseCode == 200
        c.disconnect()
        ok
    } catch (e: Exception) {
        false
    }

    private fun run(file: String, ctxSize: Int) {
        val cfg = HubConfig(ctx)
        val home = LlamaRuntime.home(ctx)
        val server = File(home, "llama-server")
        server.setExecutable(true, false)
        val threads = if (cfg.mode == "eco") maxOf(1, cfg.cores / 2) else cfg.cores
        val nice = when (cfg.mode) { "eco" -> 10; "balanced" -> 5; else -> 0 }
        val tmp = File(ctx.cacheDir, "ai-tmp")
        tmp.mkdirs()
        val cmd = ArrayList<String>()
        if (nice > 0 && File("/system/bin/nice").exists()) { cmd.add("/system/bin/nice"); cmd.add("-n"); cmd.add(nice.toString()) }
        cmd.addAll(listOf(server.path, "-m", File(modelsDir, file).path, "-c", ctxSize.toString(), "-t", threads.toString(),
            "--host", "127.0.0.1", "--port", PORT.toString(), "-np", "1"))
        val pb = ProcessBuilder(cmd).directory(home).redirectErrorStream(true)
        val env = pb.environment()
        env["LD_LIBRARY_PATH"] = listOf(ctx.applicationInfo.nativeLibraryDir, home.path).joinToString(":")
        env["HOME"] = tmp.path
        env["TMPDIR"] = tmp.path
        try {
            val p = pb.start()
            proc = p
            addLog("[CellHost] Iniciando a IA com " + file + " (contexto " + ctxSize + ", " + threads + " thread(s), modo " + cfg.mode + ")")
            Thread {
                for (i in 0 until 900) {
                    if (!wantRun || proc !== p) break
                    if (healthy()) { state = McState.RUNNING; break }
                    try { Thread.sleep(1000) } catch (_: InterruptedException) {}
                }
            }.start()
            p.inputStream.bufferedReader().use { r ->
                while (true) {
                    val l = r.readLine() ?: break
                    addLog(l)
                }
            }
            val code = p.waitFor()
            proc = null
            if (wantRun) {
                message = "A IA parou (código " + code + "). Provavelmente faltou memória: tente um modelo menor ou menos contexto."
                state = McState.ERROR
                wantRun = false
            } else {
                state = McState.STOPPED
            }
        } catch (e: Exception) {
            proc = null
            message = "Não foi possível iniciar a IA: " + (e.message ?: e.javaClass.simpleName)
            state = McState.ERROR
            wantRun = false
        }
    }

    fun stop() {
        wantRun = false
        val p = proc
        if (p == null) {
            if (state == McState.STARTING) state = McState.STOPPED
            return
        }
        state = McState.STOPPING
        p.destroy()
    }

    fun pauseForHeat() {
        if (state == McState.RUNNING || state == McState.STARTING) {
            heatPaused = true
            addLog("[CellHost] Aparelho quente: a IA foi parada até esfriar.")
            stop()
        }
    }

    fun savedModel(): String = prefs.getString("model", "") ?: ""

    fun autoStart() {
        val f = savedModel()
        if (f.isNotEmpty() && LlamaRuntime.installed(ctx)) start(f, prefs.getInt("ctx", 2048))
    }

    fun resumeAfterHeat() {
        if (!heatPaused) return
        heatPaused = false
        val f = savedModel()
        val c = prefs.getInt("ctx", 2048)
        Thread {
            for (i in 0 until 30) { if (state == McState.STOPPED) break; Thread.sleep(1000) }
            if (f.isNotEmpty()) start(f, c)
        }.start()
    }
}
