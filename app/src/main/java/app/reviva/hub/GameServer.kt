package app.reviva.hub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class McState { NOT_INSTALLED, INSTALLING, STOPPED, STARTING, RUNNING, STOPPING, ERROR }

enum class Edition(val folder: String, val title: String, val defaultPort: Int) {
    JAVA("minecraft", "Paper", 25565),
    BEDROCK("bedrock", "Nukkit (Bedrock)", 19132)
}

/** Edição Java: PaperMC. */
val Mc = GameServer(Edition.JAVA)
/** Edição Bedrock nativa: Nukkit PM1E (protocolo Bedrock próprio, sem servidor Java nem Geyser). */
val Bedrock = GameServer(Edition.BEDROCK)

/** Garante que só uma das edições rode por vez, mesmo com dois pedidos ao mesmo tempo. */
private val startLock = Any()

/** Um servidor de Minecraft como processo filho, usando os limites de recursos do hub. */
class GameServer(val edition: Edition) {
    private val isBedrock = edition == Edition.BEDROCK
    private lateinit var ctx: Context
    @Volatile var state = McState.NOT_INSTALLED
    @Volatile var message = ""
    @Volatile var restartNeeded = false
    @Volatile var startedAt = 0L
    @Volatile private var proc: Process? = null
    @Volatile private var wantRun = false
    @Volatile private var heatPaused = false
    private val players = LinkedHashSet<String>()
    private val log = ArrayDeque<Pair<Long, String>>()
    private var seq = 0L
    private val lock = Any()
    private val joinRe =
        if (isBedrock) Regex("([^\\]\\[:]+?)\\s*\\[/[^\\]]*] logged in") else Regex("(\\S+) joined the game")
    private val leftRe =
        if (isBedrock) Regex("([^\\]\\[:]+?)\\s*\\[/[^\\]]*] logged out") else Regex("(\\S+) left the game")
    private val ansiRe = Regex("\u001B\\[[0-9;?]*[A-Za-z]|\u001B\\][^\u0007]*\u0007|§.")

    private val dir get() = File(ctx.filesDir, edition.folder)
    private val prefs get() = ctx.getSharedPreferences(if (isBedrock) "bedrock" else "mc", Context.MODE_PRIVATE)

    fun setup(c: Context) {
        ctx = c.applicationContext
        if (state == McState.NOT_INSTALLED && installedVersion() != null) state = McState.STOPPED
    }

    fun installedVersion(): String? =
        if (File(dir, "server.jar").exists()) prefs.getString("version", null) else null

    fun eulaAccepted(): Boolean {
        if (isBedrock) return true
        val f = File(dir, "eula.txt")
        return f.exists() && f.readText().contains("eula=true")
    }

    fun acceptEula() {
        if (isBedrock) return
        dir.mkdirs()
        File(dir, "eula.txt").writeText("eula=true\n")
    }

    fun label(): String = when (state) {
        McState.NOT_INSTALLED -> "não instalado"
        McState.INSTALLING -> "instalando"
        McState.STOPPED -> "parado"
        McState.STARTING -> "iniciando"
        McState.RUNNING -> "no ar (" + synchronized(players) { players.size } + " jogador(es))"
        McState.STOPPING -> "parando"
        McState.ERROR -> "erro"
    }

    // ---------- log ----------
    fun addLog(line: String) {
        synchronized(lock) {
            seq++
            log.addLast(Pair(seq, line))
            while (log.size > 500) log.removeFirst()
        }
    }

    fun logAfter(after: Long): JSONObject {
        val arr = JSONArray()
        var last = after
        synchronized(lock) {
            val a = if (after > seq) 0L else after
            for (e in log) {
                if (e.first > a) {
                    arr.put(JSONObject().put("n", e.first).put("t", e.second))
                    last = e.first
                }
            }
            if (after > seq) last = seq
        }
        return JSONObject().put("lines", arr).put("seq", last)
    }

    private fun seqNow(): Long = synchronized(lock) { seq }

    private fun waitLog(text: String, after: Long, timeoutMs: Long) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            synchronized(lock) { for (e in log) if (e.first > after && e.second.contains(text)) return }
            Thread.sleep(500)
        }
    }

    // ---------- status ----------
    fun status(): JSONObject {
        val pl = synchronized(players) { ArrayList(players) }
        val cfg = HubConfig(ctx)
        return JSONObject()
            .put("state", state.name)
            .put("message", message)
            .put("version", installedVersion() ?: "")
            .put("players", JSONArray(pl))
            .put("eula", eulaAccepted())
            .put("edition", edition.name)
            .put("port", port())
            .put("restartNeeded", restartNeeded)
            .put("startedAt", startedAt)
            .put("ramMb", cfg.ramMb)
            .put("cores", cfg.cores)
            .put("ip", SystemStats.localIp())
            .put("remoteAddr", if (isBedrock) "" else RemoteAccess.publicMcAddr ?: "")
    }

    fun port(): Int = loadProps().getProperty("server-port")?.toIntOrNull() ?: edition.defaultPort

    // ---------- instalação ----------
    private fun supported(v: String): Boolean {
        val p = v.split('.').mapNotNull { s -> s.takeWhile { c -> c.isDigit() }.toIntOrNull() }
        if (p.isEmpty()) return false
        return p[0] >= 26 || (p[0] == 1 && p.getOrElse(1) { 0 } >= 17)
    }

    fun versions(): List<String> {
        if (isBedrock) return listOf(bedrockRelease().first)
        val g = JSONObject(Net.getJson("https://fill.papermc.io/v3/projects/paper")).getJSONObject("versions")
        val out = ArrayList<String>()
        val ks = g.keys()
        while (ks.hasNext()) {
            val arr = g.getJSONArray(ks.next())
            for (i in 0 until arr.length()) out.add(arr.getString(i))
        }
        val sup = out.filter { supported(it) }
        val stable = sup.filter { !it.contains('-') }
        return if (stable.isNotEmpty()) stable else sup
    }

    /** (nome da versão, link do .jar) do release mais recente do servidor Bedrock. */
    private fun bedrockRelease(): Pair<String, String> {
        val r = JSONObject(Net.getJson("https://api.github.com/repos/PetteriM1/NukkitPetteriM1Edition/releases/latest"))
        val assets = r.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".jar", ignoreCase = true)) {
                val title = r.optString("name").ifEmpty { r.getString("tag_name") }
                return Pair(title.removePrefix("Nukkit PM1E ").take(40), a.getString("browser_download_url"))
            }
        }
        throw Exception("o release mais recente do servidor Bedrock não tem um .jar")
    }

    private fun javaMajor(version: String) = if (isBedrock) 21 else JavaRuntime.majorFor(version)

    fun install(version: String, forceJava: Boolean = false) {
        synchronized(this) {
            if (state != McState.NOT_INSTALLED && state != McState.STOPPED && state != McState.ERROR) return
            if (proc != null) return
            state = McState.INSTALLING
            message = "Preparando..."
        }
        Thread {
            try {
                if (ctx.filesDir.usableSpace < 450L * 1024 * 1024) throw Exception("pouco espaço livre: são necessários uns 450 MB")
                JavaRuntime.install(ctx, javaMajor(version), forceJava) { message = it }
                val label: String
                val url: String
                var sha: String? = null
                if (isBedrock) {
                    message = "Procurando o servidor Bedrock..."
                    val rel = bedrockRelease()
                    label = rel.first
                    url = rel.second
                } else {
                    message = "Procurando o Paper " + version + "..."
                    val build = paperBuild(version)
                    label = version
                    url = build.first
                    sha = build.second
                }
                dir.mkdirs()
                Net.download(url, File(dir, "server.jar"), sha) { d, t -> message = "Baixando o servidor: " + Net.pct(d, t) }
                prefs.edit().putString("version", label).apply()
                writeDefaultProps()
                message = ""
                state = McState.STOPPED
            } catch (e: Exception) {
                message = "Falha na instalação: " + (e.message ?: e.javaClass.simpleName)
                addLog("[CellHost] " + message)
                state = if (installedVersion() != null) McState.STOPPED else McState.NOT_INSTALLED
            }
        }.start()
    }

    private fun paperBuild(version: String): Pair<String, String?> {
        val builds = JSONArray(Net.getJson("https://fill.papermc.io/v3/projects/paper/versions/" + version + "/builds"))
        var fallback: Pair<String, String?>? = null
        for (i in 0 until builds.length()) {
            val b = builds.getJSONObject(i)
            val d = b.optJSONObject("downloads")?.optJSONObject("server:default") ?: continue
            val u = d.optString("url").takeIf { it.isNotEmpty() } ?: continue
            val sh = d.optJSONObject("checksums")?.optString("sha256")?.takeIf { it.isNotEmpty() }
            val ch = b.optString("channel")
            if (ch == "STABLE" || ch == "RECOMMENDED") return Pair(u, sh)
            if (fallback == null) fallback = Pair(u, sh)
        }
        return fallback ?: throw Exception("o Paper " + version + " ainda não tem build disponível")
    }

    fun repair() {
        val ver = installedVersion() ?: return
        install(ver, forceJava = true)
    }

    // ---------- plugins ----------
    private fun safeJarName(n: String): String? {
        val s = File(n).name.trim()
        return if (s.isEmpty() || s.contains('/') || s.contains('\\') || s.contains("..") || !s.endsWith(".jar", ignoreCase = true)) null else s
    }

    fun plugins(): JSONArray {
        val arr = JSONArray()
        val pl = File(dir, "plugins")
        (pl.listFiles() ?: emptyArray<File>())
            .filter { it.isFile && it.name.endsWith(".jar", ignoreCase = true) }
            .sortedBy { it.name.lowercase() }
            .forEach {
                arr.put(JSONObject().put("name", it.name).put("size", it.length()).put("modified", it.lastModified()))
            }
        return arr
    }

    fun uploadPlugin(filename: String, input: java.io.InputStream, length: Long): Boolean {
        val n = safeJarName(filename) ?: return false
        if (length <= 0 || length > 200L * 1024 * 1024) return false
        val pl = File(dir, "plugins")
        pl.mkdirs()
        val part = File(pl, "$n.part")
        FileOutputStream(part).use { out ->
            val buf = ByteArray(65536)
            var left = length
            while (left > 0) {
                val r = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (r < 0) break
                out.write(buf, 0, r)
                left -= r
            }
        }
        val ok = part.length() == length && part.renameTo(File(pl, n))
        if (!ok) part.delete()
        if (ok && state == McState.RUNNING) restartNeeded = true
        return ok
    }

    fun deletePlugin(name: String): Boolean {
        val n = safeJarName(name) ?: return false
        val f = File(File(dir, "plugins"), n)
        val ok = f.isFile && f.delete()
        if (ok && state == McState.RUNNING) restartNeeded = true
        return ok
    }

    // ---------- configurações (server.properties) ----------
    private val defaults: LinkedHashMap<String, String> = if (isBedrock) linkedMapOf(
        "motd" to "CellHost Bedrock", "max-players" to "10", "view-distance" to "6",
        "server-port" to "19132", "difficulty" to "1", "gamemode" to "0", "pvp" to "true",
        "hardcore" to "false", "allow-flight" to "false", "spawn-protection" to "16",
        "xbox-auth" to "true", "white-list" to "false"
    ) else linkedMapOf(
        "motd" to "CellHost Server", "max-players" to "10", "view-distance" to "6",
        "simulation-distance" to "4", "server-port" to "25565", "difficulty" to "easy",
        "gamemode" to "survival", "pvp" to "true", "hardcore" to "false",
        "allow-flight" to "false", "spawn-protection" to "16",
        "enable-command-block" to "false", "online-mode" to "true", "white-list" to "false"
    )

    private fun loadProps(): Properties {
        val p = Properties()
        val f = File(dir, "server.properties")
        if (f.exists()) FileInputStream(f).use { p.load(it) }
        return p
    }

    private fun saveProps(p: Properties) {
        dir.mkdirs()
        FileOutputStream(File(dir, "server.properties")).use { p.store(it, "CellHost") }
    }

    private fun writeDefaultProps() {
        if (File(dir, "server.properties").exists()) return
        val p = Properties()
        for ((k, v) in defaults) p.setProperty(k, v)
        saveProps(p)
    }

    fun props(): JSONObject {
        val p = loadProps()
        val o = JSONObject()
        for ((k, v) in defaults) o.put(k, p.getProperty(k, v))
        return o
    }

    private fun valid(k: String, v: String): Boolean = when (k) {
        "max-players" -> (v.toIntOrNull() ?: -1) in 1..200
        "view-distance" -> (v.toIntOrNull() ?: -1) in 2..32
        "simulation-distance" -> (v.toIntOrNull() ?: -1) in 2..32
        "server-port" -> (v.toIntOrNull() ?: -1) in 1024..65535
        "spawn-protection" -> (v.toIntOrNull() ?: -1) in 0..64
        "difficulty" -> v in if (isBedrock) listOf("0", "1", "2", "3") else listOf("peaceful", "easy", "normal", "hard")
        "gamemode" -> v in if (isBedrock) listOf("0", "1", "2", "3") else listOf("survival", "creative", "adventure", "spectator")
        "online-mode", "xbox-auth", "white-list", "pvp", "hardcore", "allow-flight", "enable-command-block" -> v == "true" || v == "false"
        else -> v.length <= 100
    }

    fun setProps(o: JSONObject) {
        val p = loadProps()
        for (k in defaults.keys) {
            if (!o.has(k)) continue
            val v = o.get(k).toString().replace("\n", " ").replace("\r", " ").trim()
            if (valid(k, v)) p.setProperty(k, v)
        }
        saveProps(p)
        if (state == McState.RUNNING) restartNeeded = true
    }

    // ---------- execução ----------
    val active: Boolean
        get() = state == McState.STARTING || state == McState.RUNNING || state == McState.STOPPING

    fun start() {
        synchronized(startLock) {
            if (state != McState.STOPPED && state != McState.ERROR) return
            val other = if (isBedrock) Mc else Bedrock
            if (other.active) {
                message = "Pare o servidor " + (if (isBedrock) "Java" else "Bedrock") + " antes: só um roda por vez."
                return
            }
            if (installedVersion() == null) { message = "Instale o servidor primeiro"; return }
            if (!eulaAccepted()) { message = "Aceite o EULA da Mojang para iniciar"; return }
            wantRun = true
            state = McState.STARTING
            message = ""
            restartNeeded = false
        }
        Thread { runLoop() }.start()
    }

    private fun alive(p: Process): Boolean = try { p.exitValue(); false } catch (e: IllegalThreadStateException) { true }

    @Volatile private var lastErrLine = ""

    private fun runLoop() {
        val crashes = ArrayList<Long>()
        while (wantRun) {
            lastErrLine = ""
            val code = runOnce()
            synchronized(players) { players.clear() }
            if (!wantRun) break
            if (code == -1) return
            if (code == 0) { wantRun = false; break }
            val now = System.currentTimeMillis()
            crashes.add(now)
            crashes.removeAll { now - it > 600000L }
            if (crashes.size > 3) {
                val detail = if (lastErrLine.isNotEmpty()) ": $lastErrLine" else " (código $code)"
                message = "O servidor caiu várias vezes$detail"
                state = McState.ERROR
                wantRun = false
                return
            }
            addLog("[CellHost] O servidor caiu (código " + code + "). Reiniciando em 5 s...")
            state = McState.STARTING
            try { Thread.sleep(5000) } catch (_: InterruptedException) {}
        }
        startedAt = 0L
        if (state != McState.ERROR) state = McState.STOPPED
    }

    private fun fail(msg: String): Int {
        message = msg
        addLog("[CellHost] $msg")
        state = McState.ERROR
        wantRun = false
        return -1
    }

    private fun runOnce(): Int {
        val ver = installedVersion() ?: return fail("Servidor não instalado")
        val major = javaMajor(ver)
        val home = JavaRuntime.home(ctx, major)
        val java = File(home, "bin/java")
        if (!JavaRuntime.isInstalled(ctx, major)) return fail("O Java $major está ausente ou corrompido. Use Reparar na aba Versão.")
        java.setExecutable(true, false)
        val cfg = HubConfig(ctx)
        val cores = if (cfg.mode == "eco") maxOf(1, cfg.cores / 2) else cfg.cores
        val arch = JavaRuntime.arch()
        val ramMb = if (arch == "arm" || arch == "x86") minOf(cfg.ramMb, 1024) else cfg.ramMb
        val tmp = File(ctx.cacheDir, "mc-tmp")
        tmp.mkdirs()
        val cmd = ArrayList<String>()
        cmd.add(java.path)
        cmd.add("-Xmx" + ramMb + "M")
        cmd.add("-Xms" + minOf(ramMb, 256) + "M")
        cmd.add("-XX:+IgnoreUnrecognizedVMOptions")
        cmd.add("-XX:+UseSerialGC")
        // Menos memória por thread e inicialização mais rápida a partir da segunda vez.
        cmd.add("-Xss512k")
        cmd.add("-XX:+UseStringDeduplication")
        if (isBedrock) {
            // Sem a biblioteca nativa o NetherNet derruba o servidor ao iniciar: fica só o RakNet.
            val netherNet = File(ctx.applicationInfo.nativeLibraryDir, "libdatachannel-java.so").exists()
            val p = loadProps()
            p.setProperty("raknet", "on")
            p.setProperty("nethernet", if (netherNet) "on" else "off")
            saveProps(p)
            if (netherNet) cmd.add("-Djava.library.path=" + ctx.applicationInfo.nativeLibraryDir)
            else addLog("[CellHost] Aviso: NetherNet indisponível no Android. Versões 26.60 ou mais novas do jogo não conseguem entrar.")
        }
        cmd.add("-XX:ActiveProcessorCount=" + cores)
        cmd.add("-Djava.io.tmpdir=" + tmp.path)
        cmd.add("-Dfile.encoding=UTF-8")
        cmd.add("-jar")
        cmd.add("server.jar")
        if (!isBedrock) cmd.add("--nogui")
        val pb = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true)
        val env = pb.environment()
        val libs = ArrayList<String>()
        libs.add(ctx.applicationInfo.nativeLibraryDir)
        libs.addAll(JavaRuntime.libDirs(home))
        env["LD_LIBRARY_PATH"] = libs.distinct().joinToString(":")
        env["JAVA_HOME"] = home.path
        env["HOME"] = dir.path
        env["TMPDIR"] = tmp.path
        return try {
            val p = pb.start()
            proc = p
            state = McState.STARTING
            // No primeiro início o Nukkit pergunta o idioma no console.
            if (isBedrock && !File(dir, "nukkit.yml").exists()) send("eng")
            addLog("[CellHost] Iniciando " + edition.title + " " + ver + " com Java " + major + " (RAM " + ramMb + " MB, " + cores + " núcleo(s), modo " + cfg.mode + ")")
            p.inputStream.bufferedReader().use { r ->
                while (true) {
                    val line = (r.readLine() ?: break).replace(ansiRe, "")
                    addLog(line)
                    parse(line)
                    if (line.contains("ERROR", true) || line.contains("CANNOT LINK", true) ||
                        line.contains("dlopen", true) || line.contains("Exception", true) ||
                        line.contains("Unsupported", true) || line.contains("Could not", true)
                    ) {
                        lastErrLine = line.take(120)
                    }
                }
            }
            val code = p.waitFor()
            proc = null
            startedAt = 0L
            code
        } catch (e: Exception) {
            proc = null
            startedAt = 0L
            fail("Não foi possível iniciar o Java: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun parse(l: String) {
        if (state == McState.STARTING && l.contains("Done (") && l.contains("help", true)) {
            state = McState.RUNNING
            startedAt = System.currentTimeMillis()
        }
        joinRe.find(l)?.let { synchronized(players) { players.add(it.groupValues[1]) } }
        leftRe.find(l)?.let { synchronized(players) { players.remove(it.groupValues[1]) } }
        if (l.contains("agree to the EULA")) message = "É preciso aceitar o EULA"
        if (l.contains("FAILED TO BIND") || l.contains("Failed to bind")) message = "A porta já está em uso. Troque a porta nas configurações."
    }

    fun send(cmd: String): Boolean {
        val p = proc ?: return false
        return try {
            synchronized(p) {
                p.outputStream.write((cmd + "\n").toByteArray())
                p.outputStream.flush()
            }
            true
        } catch (e: Exception) {
            false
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
        send("stop")
        Thread {
            for (i in 0 until 60) {
                if (!alive(p)) break
                try { Thread.sleep(1000) } catch (_: InterruptedException) {}
            }
            if (alive(p)) { addLog("[CellHost] Forçando o encerramento"); p.destroy() }
        }.start()
    }

    fun restart() {
        Thread {
            stop()
            for (i in 0 until 90) {
                if (state == McState.STOPPED || state == McState.ERROR) break
                Thread.sleep(1000)
            }
            start()
        }.start()
    }

    fun pauseForHeat() {
        if (state == McState.RUNNING) {
            heatPaused = true
            addLog("[CellHost] Aparelho quente: o servidor será salvo e parado até esfriar.")
            stop()
        }
    }

    fun resumeAfterHeat() {
        if (heatPaused) {
            heatPaused = false
            addLog("[CellHost] Aparelho esfriou: iniciando o servidor de novo.")
            Thread { for (i in 0 until 90) { if (state == McState.STOPPED) break; Thread.sleep(1000) }; start() }.start()
        }
    }

    // ---------- backup ----------
    private fun safeZipName(n: String): String? {
        val s = File(n).name.trim()
        return if (s.isEmpty() || s.contains('/') || s.contains('\\') || s.contains("..") || !s.endsWith(".zip", ignoreCase = true)) null else s
    }

    private val backupPrefix = if (isBedrock) "bedrock-" else "mundo-"

    fun backups(): JSONArray {
        val arr = JSONArray()
        val out = File(FileStore(ctx).root, "backups")
        (out.listFiles() ?: emptyArray<File>())
            .filter { it.isFile && it.name.startsWith(backupPrefix) && it.name.endsWith(".zip", ignoreCase = true) }
            .sortedByDescending { it.lastModified() }
            .forEach {
                arr.put(JSONObject().put("name", it.name).put("size", it.length()).put("modified", it.lastModified()))
            }
        return arr
    }

    fun backupFile(name: String): File? {
        val n = safeZipName(name) ?: return null
        val f = File(File(FileStore(ctx).root, "backups"), n)
        return if (f.isFile) f else null
    }

    fun deleteBackup(name: String): Boolean {
        val n = safeZipName(name) ?: return false
        val f = File(File(FileStore(ctx).root, "backups"), n)
        return f.isFile && f.delete()
    }

    fun backupAsync() {
        Thread {
            try {
                val names = if (isBedrock) listOf("worlds") else listOf("world", "world_nether", "world_the_end")
                val worlds = names.map { File(dir, it) }.filter { it.isDirectory }
                if (worlds.isEmpty()) { message = "Ainda não há mundo para copiar. Inicie o servidor uma vez."; return@Thread }
                message = "Fazendo backup..."
                val running = state == McState.RUNNING
                if (running) {
                    val s = seqNow()
                    send("save-off")
                    send(if (isBedrock) "save-all" else "save-all flush")
                    waitLog(if (isBedrock) "ave" else "Saved the game", s, 25000)
                }
                try {
                    val out = File(FileStore(ctx).root, "backups")
                    out.mkdirs()
                    val f = File(out, backupPrefix + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip")
                    ZipOutputStream(FileOutputStream(f).buffered()).use { z ->
                        for (w in worlds) {
                            for (file in w.walkTopDown()) {
                                if (!file.isFile || file.name == "session.lock") continue
                                z.putNextEntry(ZipEntry(file.relativeTo(dir).path.replace('\\', '/')))
                                FileInputStream(file).use { it.copyTo(z) }
                                z.closeEntry()
                            }
                        }
                    }
                    message = "Backup salvo em backups/" + f.name
                } finally {
                    if (running) send("save-on")
                }
            } catch (e: Exception) {
                message = "Falha no backup: " + (e.message ?: "erro")
            }
        }.start()
    }
}
