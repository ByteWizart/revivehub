package app.reviva.hub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.ArrayDeque

/** Velocity: o proxy que recebe os jogadores e os encaminha para os celulares da rede. */
object Proxy {
    const val PORT = 25565
    @Volatile var state = McState.NOT_INSTALLED
    @Volatile var message = ""
    @Volatile private var proc: Process? = null
    @Volatile private var wantRun = false
    private lateinit var ctx: Context
    private val log = ArrayDeque<Pair<Long, String>>()
    private var seq = 0L
    private val lock = Any()
    private val ansiRe = Regex("\u001B\\[[0-9;?]*[A-Za-z]|\u001B\\][^\u0007]*\u0007")

    private val dir get() = File(FileStore(ctx).root, "Rede-Velocity")

    fun setup(c: Context) {
        ctx = c.applicationContext
        if (installed() && state == McState.NOT_INSTALLED) state = McState.STOPPED
    }

    fun installed() = ::ctx.isInitialized && File(dir, "velocity.jar").isFile
    val active: Boolean get() = state == McState.STARTING || state == McState.RUNNING || state == McState.STOPPING

    fun label(): String = when (state) {
        McState.NOT_INSTALLED -> "não instalado"
        McState.INSTALLING -> "instalando"
        McState.STOPPED -> "parado"
        McState.STARTING -> "iniciando"
        McState.RUNNING -> "no ar"
        McState.STOPPING -> "parando"
        McState.ERROR -> "erro"
    }

    fun addLog(l: String) {
        synchronized(lock) { seq++; log.addLast(Pair(seq, l)); while (log.size > 300) log.removeFirst() }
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

    private fun versionKey(v: String) = v.split('.', '-').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }

    private fun latest(): Pair<String, String?> {
        val g = JSONObject(Net.getJson("https://fill.papermc.io/v3/projects/velocity")).getJSONObject("versions")
        val all = ArrayList<String>()
        val ks = g.keys()
        while (ks.hasNext()) { val a = g.getJSONArray(ks.next()); for (i in 0 until a.length()) all.add(a.getString(i)) }
        val cmp = Comparator<String> { a, b ->
            val x = versionKey(a); val y = versionKey(b)
            for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 }); if (d != 0) return@Comparator d }
            0
        }
        val stable = all.filter { !it.contains('-') }
        val v = (if (stable.isNotEmpty()) stable else all).maxWithOrNull(cmp) ?: throw Exception("nenhuma versão do Velocity encontrada")
        val builds = JSONArray(Net.getJson("https://fill.papermc.io/v3/projects/velocity/versions/$v/builds"))
        var fallback: Pair<String, String?>? = null
        for (i in 0 until builds.length()) {
            val b = builds.getJSONObject(i)
            val d = b.optJSONObject("downloads")?.optJSONObject("server:default") ?: continue
            val u = d.optString("url").takeIf { it.isNotEmpty() } ?: continue
            val sh = d.optJSONObject("checksums")?.optString("sha256")?.takeIf { it.isNotEmpty() }
            if (b.optString("channel") == "STABLE") return Pair(u, sh)
            if (fallback == null) fallback = Pair(u, sh)
        }
        return fallback ?: throw Exception("o Velocity $v não tem build disponível")
    }

    private fun javaMajor(): Int = when {
        JavaRuntime.isInstalled(ctx, 21) -> 21
        JavaRuntime.isInstalled(ctx, 17) -> 17
        else -> 21
    }

    @Synchronized
    fun install() {
        if (state == McState.INSTALLING || active) return
        state = McState.INSTALLING
        message = "Preparando..."
        Thread {
            try {
                val major = javaMajor()
                JavaRuntime.install(ctx, major, false) { message = it }
                message = "Procurando o Velocity..."
                val b = latest()
                dir.mkdirs()
                Net.download(b.first, File(dir, "velocity.jar"), b.second) { d, t -> message = "Baixando o Velocity: " + Net.pct(d, t) }
                message = ""
                state = McState.STOPPED
            } catch (e: Exception) {
                message = "Falha na instalação: " + (e.message ?: e.javaClass.simpleName)
                addLog("[CellHost] $message")
                state = if (installed()) McState.STOPPED else McState.NOT_INSTALLED
            }
        }.start()
    }

    private fun launch(): Process {
        val major = javaMajor()
        val home = JavaRuntime.home(ctx, major)
        val java = File(home, "bin/java")
        if (!JavaRuntime.isInstalled(ctx, major)) throw Exception("o Java está ausente. Reinstale o servidor Minecraft ou o Velocity")
        java.setExecutable(true, false)
        val tmp = File(ctx.cacheDir, "proxy-tmp").also { it.mkdirs() }
        val ram = minOf(HubConfig(ctx).ramMb / 4, 384).coerceAtLeast(160)
        val cmd = listOf(java.path, "-Xmx" + ram + "M", "-Xms64M", "-XX:+IgnoreUnrecognizedVMOptions", "-XX:+UseSerialGC", "-Xss512k",
            "-XX:ActiveProcessorCount=1", "-Djava.io.tmpdir=" + tmp.path, "-Dfile.encoding=UTF-8", "-jar", "velocity.jar")
        val pb = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true)
        val env = pb.environment()
        val libs = ArrayList<String>()
        libs.add(ctx.applicationInfo.nativeLibraryDir)
        libs.addAll(JavaRuntime.libDirs(home))
        env["LD_LIBRARY_PATH"] = libs.distinct().joinToString(":")
        env["JAVA_HOME"] = home.path
        env["HOME"] = dir.path
        env["TMPDIR"] = tmp.path
        return pb.start()
    }

    /** Edita o velocity.toml: porta, encaminhamento moderno e a lista de servidores. */
    private fun patchToml(f: File, servers: List<Pair<String, String>>) {
        val lines = f.readLines()
        val out = ArrayList<String>()
        var section = ""
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val t = l.trim()
            if (t.startsWith("[") && !t.startsWith("[[")) section = t
            if (section.isEmpty() && t.startsWith("bind") && t.contains("=")) out.add("bind = \"0.0.0.0:$PORT\"")
            else if (section.isEmpty() && t.startsWith("player-info-forwarding-mode") && t.contains("=")) out.add("player-info-forwarding-mode = \"modern\"")
            else if (t == "[servers]") {
                out.add("[servers]")
                servers.forEach { out.add(it.first + " = \"" + it.second + "\"") }
                out.add("try = [" + servers.joinToString(", ") { "\"" + it.first + "\"" } + "]")
                out.add("")
                i++
                while (i < lines.size && !lines[i].trim().startsWith("[")) i++
                section = if (i < lines.size) lines[i].trim() else ""
                continue
            } else out.add(l)
            i++
        }
        f.writeText(out.joinToString("\n") + "\n")
    }

    fun start(secret: String, servers: List<Pair<String, String>>) {
        synchronized(this) {
            if (state != McState.STOPPED && state != McState.ERROR) return
            if (!installed()) { message = "Instale o Velocity primeiro"; return }
            if (servers.isEmpty()) { message = "Adicione ao menos um servidor à rede"; return }
            wantRun = true
            state = McState.STARTING
            message = ""
        }
        Thread {
            try {
                File(dir, "forwarding.secret").writeText(secret)
                val toml = File(dir, "velocity.toml")
                if (!toml.isFile) {
                    addLog("[CellHost] Primeira vez: gerando a configuração do Velocity...")
                    val p = launch()
                    proc = p
                    val drain = Thread { try { p.inputStream.bufferedReader().forEachLine { addLog(it.replace(ansiRe, "")) } } catch (_: Exception) {} }.apply { isDaemon = true; start() }
                    var waited = 0
                    while (waited < 120 && !toml.isFile && wantRun) { Thread.sleep(1000); waited++ }
                    Thread.sleep(3000)
                    p.destroy()
                    try { p.waitFor() } catch (_: Exception) {}
                    drain.interrupt()
                    proc = null
                    if (!toml.isFile) throw Exception("o Velocity não gerou a configuração")
                }
                patchToml(toml, servers)
                if (!wantRun) { state = McState.STOPPED; return@Thread }
                val p = launch()
                proc = p
                addLog("[CellHost] Iniciando o Velocity na porta $PORT com ${servers.size} servidor(es)")
                p.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = (r.readLine() ?: break).replace(ansiRe, "")
                        addLog(line)
                        if (state == McState.STARTING && line.contains("Done (")) state = McState.RUNNING
                    }
                }
                val code = p.waitFor()
                proc = null
                if (wantRun && code != 0) { message = "O Velocity parou (código $code)"; state = McState.ERROR } else state = McState.STOPPED
            } catch (e: Exception) {
                proc = null
                message = "Falha ao iniciar o Velocity: " + (e.message ?: e.javaClass.simpleName)
                addLog("[CellHost] $message")
                state = McState.ERROR
            }
            wantRun = false
        }.start()
    }

    fun stop() {
        wantRun = false
        val p = proc ?: run { if (state == McState.STARTING) state = McState.STOPPED; return }
        state = McState.STOPPING
        Thread {
            try { p.outputStream.write("shutdown\n".toByteArray()); p.outputStream.flush() } catch (_: Exception) {}
            for (i in 0 until 20) { if (!isAlive(p)) break; try { Thread.sleep(500) } catch (_: InterruptedException) {} }
            if (isAlive(p)) p.destroy()
        }.start()
    }

    private fun isAlive(p: Process) = try { p.exitValue(); false } catch (_: IllegalThreadStateException) { true }
}
