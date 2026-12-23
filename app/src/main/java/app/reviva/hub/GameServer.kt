package app.reviva.hub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class McState { NOT_INSTALLED, INSTALLING, STOPPED, STARTING, RUNNING, STOPPING, ERROR }

/** Servidor de Minecraft Java (PaperMC). */
val Mc = GameServer()

/** Um servidor de Minecraft como processo filho, usando os limites de recursos do hub. */
class GameServer {
    private lateinit var ctx: Context
    @Volatile var state = McState.NOT_INSTALLED
    @Volatile var message = ""
    @Volatile var restartNeeded = false
    @Volatile var startedAt = 0L
    @Volatile private var proc: Process? = null
    @Volatile private var wantRun = false
    @Volatile private var heatPaused = false
    @Volatile private var lastBackupAt = 0L
    private val startLock = Any()
    private val players = LinkedHashSet<String>()
    private val log = ArrayDeque<Pair<Long, String>>()
    private var seq = 0L
    private val lock = Any()
    private val joinRe = Regex("(\\S+) joined the game")
    private val leftRe = Regex("(\\S+) left the game")
    private val ansiRe = Regex("\u001B\\[[0-9;?]*[A-Za-z]|\u001B\\][^\u0007]*\u0007|§.")

    /** Todo o servidor (jar, mundo, plugins, configs) fica na pasta de arquivos, dentro de "Minecraft". */
    private val dir get() = File(FileStore(ctx).root, "Minecraft")
    @Volatile var migrating = false
    private val prefs get() = ctx.getSharedPreferences("mc", Context.MODE_PRIVATE)

    fun setup(c: Context) {
        ctx = c.applicationContext
        CloudSync.setup(ctx)
        Playit.setup(ctx)
        migrateOldDir()
        if (state == McState.NOT_INSTALLED && installedVersion() != null) state = McState.STOPPED
        Thread({ scheduler() }, "CellHost-McScheduler").apply { isDaemon = true; start() }
    }

    /** Versões antigas guardavam o servidor dentro do app: move para a pasta de arquivos. */
    private fun migrateOldDir() {
        val old = File(ctx.filesDir, "minecraft")
        if (!old.isDirectory || old.canonicalPath == dir.canonicalPath) return
        if (dir.exists() && !dir.listFiles().isNullOrEmpty()) return
        migrating = true
        state = McState.INSTALLING
        message = "Movendo o servidor para a pasta de arquivos..."
        Thread {
            try {
                dir.parentFile?.mkdirs()
                if (!old.renameTo(dir)) {
                    old.copyRecursively(dir, overwrite = true)
                    old.deleteRecursively()
                }
                message = ""
            } catch (e: Exception) {
                message = "Não foi possível mover o servidor: " + (e.message ?: "erro")
            }
            migrating = false
            state = if (installedVersion() != null) McState.STOPPED else McState.NOT_INSTALLED
        }.start()
    }

    fun installedVersion(): String? =
        if (File(dir, "server.jar").exists()) prefs.getString("version", null) else null

    fun eulaAccepted(): Boolean {
        val f = File(dir, "eula.txt")
        return f.exists() && f.readText().contains("eula=true")
    }

    fun acceptEula() {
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
            .put("port", port())
            .put("restartNeeded", restartNeeded)
            .put("startedAt", startedAt)
            .put("ramMb", cfg.ramMb)
            .put("cores", cfg.cores)
            .put("ip", SystemStats.localIp())
            .put("remoteAddr", Playit.address)
            .put("worldMb", worldMb())
            .put("lastBackup", (backupDir.listFiles() ?: emptyArray<File>())
                .filter { it.isFile && it.name.startsWith(backupPrefix) && it.name.endsWith(".zip", ignoreCase = true) }
                .maxOfOrNull { it.lastModified() } ?: 0L)
    }

    private var mbAt = 0L
    private var mbVal = 0L
    /** Tamanho do mundo em MB (guardado por 60 s para não varrer a pasta a cada consulta). */
    private fun worldMb(): Long {
        val now = System.currentTimeMillis()
        if (now - mbAt > 60000) {
            mbAt = now
            mbVal = try { worldDirs().sumOf { w -> w.walkTopDown().filter { it.isFile }.sumOf { it.length() } } / (1024 * 1024) } catch (_: Exception) { 0L }
        }
        return mbVal
    }

    fun port(): Int = loadProps().getProperty("server-port")?.toIntOrNull() ?: 25565

    // ---------- instalação ----------
    private fun supported(v: String): Boolean {
        val p = v.split('.').mapNotNull { s -> s.takeWhile { c -> c.isDigit() }.toIntOrNull() }
        if (p.isEmpty()) return false
        return p[0] >= 26 || (p[0] == 1 && p.getOrElse(1) { 0 } >= 17)
    }

    fun versions(): List<String> {
        val bundled = Bundle.list(ctx, "paper-", ".jar").map { it.removePrefix("paper-").removeSuffix(".jar") }
        val g = try {
            JSONObject(Net.getJson("https://fill.papermc.io/v3/projects/paper")).getJSONObject("versions")
        } catch (e: Exception) {
            if (bundled.isNotEmpty()) return bundled
            throw e
        }
        val out = ArrayList<String>()
        val ks = g.keys()
        while (ks.hasNext()) {
            val arr = g.getJSONArray(ks.next())
            for (i in 0 until arr.length()) out.add(arr.getString(i))
        }
        val sup = out.filter { supported(it) }
        val stable = sup.filter { !it.contains('-') }
        return (bundled + (if (stable.isNotEmpty()) stable else sup)).distinct()
    }

    fun install(version: String, forceJava: Boolean = false) {
        synchronized(this) {
            if (state != McState.NOT_INSTALLED && state != McState.STOPPED && state != McState.ERROR) return
            if (proc != null) return
            state = McState.INSTALLING
            message = "Preparando..."
        }
        Thread {
            try {
                fetchServer(version, forceJava)
                writeDefaultProps()
                message = ""
                state = McState.STOPPED
            } catch (e: Exception) {
                message = "Falha na instalação: " + (e.message ?: e.javaClass.simpleName)
                addLog("[CellHost] $message")
                state = if (installedVersion() != null) McState.STOPPED else McState.NOT_INSTALLED
            }
        }.start()
    }

    private fun fetchServer(version: String, forceJava: Boolean) {
        if (ctx.filesDir.usableSpace < 450L * 1024 * 1024) throw Exception("pouco espaço livre: são necessários uns 450 MB")
        JavaRuntime.install(ctx, JavaRuntime.majorFor(version), forceJava) { message = it }
        dir.mkdirs()
        if (!Bundle.copy(ctx, "paper-$version.jar", File(dir, "server.jar"))) {
            message = "Procurando o Paper $version..."
            val build = paperBuild(version)
            Net.download(build.first, File(dir, "server.jar"), build.second) { d, t -> message = "Baixando o servidor: " + Net.pct(d, t) }
        }
        prefs.edit().putString("version", version).apply()
    }

    // ---------- nuvem ----------
    /** Traz do Drive a cópia mais nova e deixa o Java e o Paper da versão dela prontos. */
    private fun pullFromCloud(): Boolean {
        Playit.sync()
        val (version, downloaded) = CloudSync.pull(dir, backupDir) ?: return false
        if (version != installedVersion() || !JavaRuntime.isInstalled(ctx, JavaRuntime.majorFor(version))) fetchServer(version, false)
        message = ""
        return downloaded
    }

    /** "Sincronizar agora": com o servidor parado, baixa o que há no Drive (ou envia o deste celular). */
    fun syncNow() {
        synchronized(startLock) {
            if (state != McState.NOT_INSTALLED && state != McState.STOPPED && state != McState.ERROR) throw Exception("pare o servidor antes")
            if (!CloudSync.connected) throw Exception("conecte o Google Drive")
            state = McState.INSTALLING
            message = "Sincronizando..."
        }
        Thread {
            var locked = false
            try {
                CloudSync.acquire {}
                locked = true
                val downloaded = pullFromCloud()
                val v = installedVersion()
                if (v != null && !downloaded) {
                    CloudSync.push(dir, v)
                    CloudSync.dirty = false
                }
                message = CloudSync.status
            } catch (e: Exception) {
                message = "Falha ao sincronizar: " + (e.message ?: "erro")
                addLog("[CellHost] $message")
            } finally {
                if (locked) CloudSync.release()
                state = if (installedVersion() != null) McState.STOPPED else McState.NOT_INSTALLED
            }
        }.start()
    }

    @Volatile private var lockLost = false
    @Volatile private var inSession = false

    /** Envolve a execução: trava, baixa, roda, envia e libera. */
    private fun session() {
        val cloud = CloudSync.connected
        var ready = false
        var locked = false
        lockLost = false
        inSession = true
        try {
            if (cloud) {
                message = "Sincronizando com o Drive..."
                CloudSync.acquire {
                    lockLost = true
                    addLog("[CellHost] Outro celular assumiu o servidor. Desligando sem enviar.")
                    stop()
                }
                locked = true
                pullFromCloud()
            }
            ready = true
            if (!wantRun) { state = McState.STOPPED; return }
            CloudSync.dirty = true
            Playit.start()
            runLoop()
        } catch (e: Exception) {
            if (!ready) fail("Não foi possível sincronizar: " + (e.message ?: "erro"))
        } finally {
            Playit.stop()
            val v = installedVersion()
            if (locked) {
                if (ready && !lockLost && v != null) {
                    val end = state
                    state = McState.STOPPING
                    try {
                        CloudSync.push(dir, v)
                        CloudSync.dirty = false
                    } catch (e: Exception) {
                        message = "Não foi possível salvar no Drive: " + (e.message ?: "erro") + ". Use Sincronizar agora."
                        addLog("[CellHost] $message")
                    }
                    state = end
                }
                CloudSync.release()
            }
            if (state != McState.ERROR) state = McState.STOPPED
            inSession = false
        }
    }

    private fun paperBuild(version: String): Pair<String, String?> {
        val builds = JSONArray(Net.getJson("https://fill.papermc.io/v3/projects/paper/versions/$version/builds"))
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
        return fallback ?: throw Exception("o Paper $version ainda não tem build disponível")
    }

    fun repair() {
        val ver = installedVersion() ?: return
        install(ver, forceJava = true)
    }

    // ---------- plugins ----------
    private val pluginsDir get() = File(dir, "plugins")

    private fun safeName(n: String, vararg exts: String): String? {
        val s = File(n).name.trim()
        if (s.isEmpty() || s.contains('/') || s.contains('\\') || s.contains("..")) return null
        return if (exts.any { s.endsWith(it, ignoreCase = true) }) s else null
    }

    /** Plugins instalados. Um plugin desativado fica como "nome.jar.off". */
    fun plugins(): JSONArray {
        val arr = JSONArray()
        (pluginsDir.listFiles() ?: emptyArray<File>())
            .filter { it.isFile && (it.name.endsWith(".jar", true) || it.name.endsWith(".jar.off", true)) }
            .sortedBy { it.name.lowercase() }
            .forEach {
                val off = it.name.endsWith(".off", true)
                arr.put(JSONObject().put("name", it.name.removeSuffix(".off")).put("enabled", !off)
                    .put("size", it.length()).put("modified", it.lastModified()))
            }
        return arr
    }

    private fun pluginFile(name: String): File? {
        val n = safeName(name, ".jar") ?: return null
        val on = File(pluginsDir, n)
        val off = File(pluginsDir, "$n.off")
        return if (on.isFile) on else if (off.isFile) off else null
    }

    fun setPluginEnabled(name: String, enabled: Boolean): Boolean {
        val f = pluginFile(name) ?: return false
        val target = File(pluginsDir, f.name.removeSuffix(".off") + if (enabled) "" else ".off")
        if (target == f) return true
        val ok = f.renameTo(target)
        if (ok && state == McState.RUNNING) restartNeeded = true
        return ok
    }

    fun uploadPlugin(filename: String, input: java.io.InputStream, length: Long): Boolean {
        val n = safeName(filename, ".jar") ?: return false
        if (length <= 0 || length > 200L * 1024 * 1024) return false
        pluginsDir.mkdirs()
        val part = File(pluginsDir, "$n.part")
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
        val ok = part.length() == length && part.renameTo(File(pluginsDir, n))
        if (!ok) part.delete()
        if (ok && state == McState.RUNNING) restartNeeded = true
        return ok
    }

    fun deletePlugin(name: String): Boolean {
        val f = pluginFile(name) ?: return false
        val ok = f.delete()
        if (ok && state == McState.RUNNING) restartNeeded = true
        return ok
    }

    private fun gameVersionForPlugins(): String? = installedVersion()

    /** Busca plugins no Modrinth compatíveis com o servidor. */
    fun searchPlugins(query: String): JSONArray {
        val facets = JSONArray()
            .put(JSONArray().put("project_type:plugin").put("project_type:mod"))
            .put(JSONArray().put("categories:paper").put("categories:spigot").put("categories:bukkit"))
        gameVersionForPlugins()?.let { facets.put(JSONArray().put("versions:$it")) }
        val url = "https://api.modrinth.com/v2/search?limit=20&index=" + (if (query.isBlank()) "downloads" else "relevance") +
            "&query=" + URLEncoder.encode(query.take(80), "UTF-8") + "&facets=" + URLEncoder.encode(facets.toString(), "UTF-8")
        val hits = JSONObject(Net.getJson(url)).getJSONArray("hits")
        val out = JSONArray()
        for (i in 0 until hits.length()) {
            val h = hits.getJSONObject(i)
            out.put(JSONObject().put("id", h.getString("project_id")).put("title", h.getString("title"))
                .put("description", h.optString("description")).put("author", h.optString("author"))
                .put("downloads", h.optLong("downloads")).put("icon", h.optString("icon_url")))
        }
        return out
    }

    /** Baixa a versão compatível mais nova de um projeto do Modrinth para a pasta de plugins. */
    fun installPlugin(projectId: String): String {
        if (!Regex("[A-Za-z0-9_-]{3,40}").matches(projectId)) throw Exception("projeto inválido")
        val gv = gameVersionForPlugins() ?: throw Exception("instale o servidor antes")
        val loaders = URLEncoder.encode("[\"paper\",\"spigot\",\"bukkit\"]", "UTF-8")
        val versions = JSONArray(Net.getJson("https://api.modrinth.com/v2/project/$projectId/version?loaders=$loaders&game_versions=" +
            URLEncoder.encode("[\"$gv\"]", "UTF-8")))
        if (versions.length() == 0) throw Exception("não há versão deste plugin para o Minecraft $gv")
        val files = versions.getJSONObject(0).getJSONArray("files")
        var pick: JSONObject? = null
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            if (f.optBoolean("primary") || pick == null) pick = f
        }
        val f = pick ?: throw Exception("a versão não tem arquivo")
        val url = f.getString("url")
        if (!url.startsWith("https://cdn.modrinth.com/")) throw Exception("origem do arquivo não permitida")
        val name = safeName(f.getString("filename"), ".jar") ?: throw Exception("o arquivo não é um .jar")
        pluginsDir.mkdirs()
        Net.download(url, File(pluginsDir, name), null) { _, _ -> }
        if (state == McState.RUNNING) restartNeeded = true
        return name
    }

    // ---------- arquivos de configuração ----------
    private val textExts = listOf(".yml", ".yaml", ".json", ".properties", ".txt", ".toml", ".conf", ".cfg", ".ini")

    private fun configTarget(rel: String): File? {
        val clean = rel.replace('\\', '/').trim('/')
        if (clean.isEmpty() || clean.split('/').any { it == ".." || it.isEmpty() }) return null
        if (textExts.none { clean.endsWith(it, true) }) return null
        val f = File(dir, clean)
        val base = dir.canonicalPath
        val canon = f.canonicalPath
        return if (canon.startsWith(base + File.separator)) f else null
    }

    /** Arquivos de texto editáveis do servidor: configs principais e dos plugins. */
    fun configFiles(): JSONArray {
        val out = ArrayList<String>()
        val base = dir.canonicalFile
        base.walkTopDown().maxDepth(4)
            .onEnter { d -> val n = d.name; !(d != base && (n == "world" || n.startsWith("world_") || n == "libraries" || n == "versions" ||
                n == "cache" || n == "logs" || n == "crash-reports" || n == "backups" || n == ".paper-remapped")) }
            .filter { it.isFile && textExts.any { e -> it.name.endsWith(e, true) } && it.length() <= 1024 * 1024 }
            .forEach { out.add(it.relativeTo(base).path.replace('\\', '/')) }
        out.sortWith(compareBy({ it.contains('/') }, { it.lowercase() }))
        return JSONArray(out.take(400))
    }

    fun readConfig(rel: String): String {
        val f = configTarget(rel) ?: throw Exception("arquivo não permitido")
        if (!f.isFile) throw Exception("arquivo não encontrado")
        if (f.length() > 1024 * 1024) throw Exception("arquivo grande demais para editar")
        return f.readText(Charsets.UTF_8)
    }

    fun writeConfig(rel: String, text: String) {
        val f = configTarget(rel) ?: throw Exception("arquivo não permitido")
        if (text.length > 1024 * 1024) throw Exception("arquivo grande demais")
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".part")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(f)) { f.writeText(text, Charsets.UTF_8); tmp.delete() }
        if (state == McState.RUNNING) restartNeeded = true
    }

    // ---------- configurações (server.properties) ----------
    private val defaults: LinkedHashMap<String, String> = linkedMapOf(
        "motd" to "CellHost Server", "max-players" to "10", "view-distance" to "6",
        "simulation-distance" to "4", "server-port" to "25565", "difficulty" to "easy",
        "gamemode" to "survival", "pvp" to "true", "hardcore" to "false",
        "allow-flight" to "false", "spawn-protection" to "16",
        "enable-command-block" to "false", "online-mode" to "true", "white-list" to "false"
    )

    private val keyRe = Regex("^[a-z0-9.-]{1,60}$")
    private val boolKeys = setOf(
        "online-mode", "white-list", "pvp", "hardcore", "allow-flight", "enable-command-block",
        "enforce-secure-profile", "accepts-transfers", "enable-status", "hide-online-players", "log-ips",
        "prevent-proxy-connections", "generate-structures", "allow-nether", "force-gamemode", "spawn-monsters",
        "sync-chunk-writes", "use-native-transport", "enforce-whitelist", "require-resource-pack",
        "enable-query", "enable-rcon", "broadcast-console-to-ops", "broadcast-rcon-to-ops", "enable-jmx-monitoring"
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
        for (k in p.stringPropertyNames()) if (!o.has(k)) o.put(k, p.getProperty(k))
        return o
    }

    private fun valid(k: String, v: String): Boolean = when (k) {
        "max-players" -> (v.toIntOrNull() ?: -1) in 1..1000
        "view-distance", "simulation-distance" -> (v.toIntOrNull() ?: -1) in 2..32
        "server-port" -> (v.toIntOrNull() ?: -1) in 1024..65535
        "query.port", "rcon.port" -> (v.toIntOrNull() ?: -1) in 1..65535
        "spawn-protection", "player-idle-timeout", "rate-limit", "pause-when-empty-seconds" -> (v.toIntOrNull() ?: -1) >= 0
        "op-permission-level", "function-permission-level" -> (v.toIntOrNull() ?: 0) in 1..4
        "difficulty" -> v in listOf("peaceful", "easy", "normal", "hard")
        "gamemode" -> v in listOf("survival", "creative", "adventure", "spectator")
        in boolKeys -> v == "true" || v == "false"
        else -> v.length <= 2000
    }

    fun setProps(o: JSONObject) {
        val p = loadProps()
        val ks = o.keys()
        while (ks.hasNext()) {
            val k = ks.next()
            if (!defaults.containsKey(k) && !keyRe.matches(k)) continue
            val v = o.get(k).toString().replace("\n", " ").replace("\r", " ").trim()
            // Chave que ainda não existe e veio vazia: deixa como está (o padrão do servidor vale).
            if (!defaults.containsKey(k) && v.isEmpty() && p.getProperty(k) == null) continue
            if (valid(k, v)) p.setProperty(k, v)
        }
        saveProps(p)
        if (state == McState.RUNNING) restartNeeded = true
    }

    // ---------- otimização (deixar o Paper mais leve) ----------
    /** Troca o valor de uma chave de um YAML pelo caminho, mantendo comentários e o resto do arquivo. */
    private fun yamlSet(f: File, path: List<String>, value: String): Boolean {
        if (!f.isFile) return false
        val lines = f.readLines().toMutableList()
        val stack = ArrayList<Pair<Int, String>>()
        val keyRe = Regex("^([^:#\\s][^:]*?):(\\s|$)(.*)$")
        for (i in lines.indices) {
            val l = lines[i]
            val t = l.trimStart()
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("- ")) continue
            val indent = l.length - t.length
            val m = keyRe.find(t) ?: continue
            while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeAt(stack.size - 1)
            stack.add(Pair(indent, m.groupValues[1].trim('"', '\'')))
            if (stack.map { it.second } == path) {
                val rest = m.groupValues[3]
                if (rest.isBlank()) return false // é um bloco, não um valor simples
                val comment = Regex("\\s+#.*$").find(rest)?.value ?: ""
                lines[i] = l.substring(0, indent) + m.groupValues[1] + ": " + value + comment
                f.writeText(lines.joinToString("\n") + "\n")
                return true
            }
        }
        return false
    }

    private fun preset(level: String): List<Triple<String, String, String>> {
        val u = level == "ultra"
        fun v(a: String, b: String) = if (u) b else a
        val out = ArrayList<Triple<String, String, String>>()
        fun add(file: String, path: String, value: String) { out.add(Triple(file, path, value)) }
        // bukkit.yml
        add("bukkit.yml", "spawn-limits.monsters", v("30", "15")); add("bukkit.yml", "spawn-limits.animals", v("8", "5"))
        add("bukkit.yml", "spawn-limits.water-animals", v("3", "2")); add("bukkit.yml", "spawn-limits.water-ambient", v("4", "2"))
        add("bukkit.yml", "spawn-limits.ambient", "1")
        add("bukkit.yml", "ticks-per.monster-spawns", v("2", "4")); add("bukkit.yml", "ticks-per.animal-spawns", v("400", "600"))
        add("bukkit.yml", "chunk-gc.period-in-ticks", v("400", "300"))
        // spigot.yml
        val sp = "world-settings.default."
        for ((k, a, b) in listOf(Triple("animals", "16", "12"), Triple("monsters", "24", "16"), Triple("raiders", "32", "24"), Triple("misc", "8", "6"),
            Triple("water", "8", "6"), Triple("villagers", "16", "12"), Triple("flying-monsters", "24", "16"))) add("spigot.yml", sp + "entity-activation-range." + k, v(a, b))
        add("spigot.yml", sp + "tick-inactive-villagers", "false")
        for ((k, a, b) in listOf(Triple("players", "48", "32"), Triple("animals", "32", "24"), Triple("monsters", "32", "24"), Triple("misc", "16", "12"), Triple("other", "32", "24")))
            add("spigot.yml", sp + "entity-tracking-range." + k, v(a, b))
        add("spigot.yml", sp + "mob-spawn-range", v("4", "3"))
        add("spigot.yml", sp + "merge-radius.item", "4.0"); add("spigot.yml", sp + "merge-radius.exp", "6.0")
        add("spigot.yml", sp + "ticks-per.hopper-transfer", v("8", "16")); add("spigot.yml", sp + "ticks-per.hopper-check", v("8", "12"))
        // Paper
        val pw = "config/paper-world-defaults.yml"
        add(pw, "chunks.max-auto-save-chunks-per-tick", v("6", "4")); add(pw, "collisions.max-entity-collisions", v("2", "1"))
        add(pw, "environment.optimize-explosions", "true"); add(pw, "misc.redstone-implementation", "ALTERNATE_CURRENT")
        add(pw, "hopper.disable-move-event", "true"); add(pw, "hopper.cooldown-when-full", "true")
        add(pw, "entities.spawning.per-player-mob-spawns", "true"); add(pw, "entities.spawning.alt-item-despawn-rate.enabled", "true")
        if (u) add(pw, "entities.armor-stands.tick", "false")
        val pg = "config/paper-global.yml"
        add(pg, "chunk-loading-basic.player-max-chunk-load-rate", v("40.0", "20.0")); add(pg, "chunk-loading-basic.player-max-chunk-send-rate", v("40.0", "25.0"))
        return out
    }

    /** Aplica um conjunto de ajustes de desempenho. Retorna o que foi aplicado e o que ficou de fora. */
    fun optimize(level: String): JSONObject {
        if (level != "leve" && level != "ultra") throw Exception("nível inválido")
        val u = level == "ultra"
        val p = loadProps()
        p.setProperty("view-distance", if (u) "3" else "4")
        p.setProperty("simulation-distance", if (u) "2" else "3")
        p.setProperty("sync-chunk-writes", "false")
        p.setProperty("max-tick-time", "-1")
        p.setProperty("entity-broadcast-range-percentage", if (u) "50" else "75")
        saveProps(p)
        var applied = 5
        val missingFiles = LinkedHashSet<String>()
        var skipped = 0
        for ((file, path, value) in preset(level)) {
            val f = File(dir, file)
            if (!f.isFile) { missingFiles.add(file); skipped++; continue }
            if (yamlSet(f, path.split('.'), value)) applied++ else skipped++
        }
        if (state == McState.RUNNING) restartNeeded = true
        return JSONObject().put("applied", applied).put("skipped", skipped).put("missing", JSONArray(missingFiles.toList()))
    }

    // ---------- opções avançadas do CellHost (não são do server.properties) ----------
    fun settings(): JSONObject = JSONObject()
        .put("jvmArgs", prefs.getString("jvmArgs", "") ?: "")
        .put("autoBackupHours", prefs.getInt("autoBackupHours", 0))
        .put("maxBackups", prefs.getInt("maxBackups", 5))
        .put("autoRestartHours", prefs.getInt("autoRestartHours", 0))

    fun setSettings(o: JSONObject) {
        val e = prefs.edit()
        if (o.has("jvmArgs")) {
            val v = o.optString("jvmArgs").replace('\n', ' ').trim()
            // Só opções da JVM (-X, -XX:, -D): nada de comandos soltos.
            val ok = v.isEmpty() || v.split(Regex("\\s+")).all { it.startsWith("-") && !it.contains('"') && !it.contains('\'') && it.length < 200 }
            if (!ok) throw Exception("use apenas opções da JVM que comecem com - (ex.: -XX:+UseG1GC)")
            e.putString("jvmArgs", v)
        }
        if (o.has("autoBackupHours")) e.putInt("autoBackupHours", o.optInt("autoBackupHours").coerceIn(0, 168))
        if (o.has("maxBackups")) e.putInt("maxBackups", o.optInt("maxBackups").coerceIn(0, 100))
        if (o.has("autoRestartHours")) e.putInt("autoRestartHours", o.optInt("autoRestartHours").coerceIn(0, 168))
        e.apply()
        if (state == McState.RUNNING) restartNeeded = true
    }

    /** Backup e reinício automáticos. */
    private fun scheduler() {
        while (true) {
            try { Thread.sleep(60_000) } catch (_: InterruptedException) { return }
            try {
                if (state != McState.RUNNING) continue
                val now = System.currentTimeMillis()
                val bh = prefs.getInt("autoBackupHours", 0)
                if (bh > 0) {
                    if (lastBackupAt == 0L) lastBackupAt = startedAt.takeIf { it > 0 } ?: now
                    if (now - lastBackupAt >= bh * 3_600_000L) { lastBackupAt = now; backupAsync() }
                }
                val rh = prefs.getInt("autoRestartHours", 0)
                if (rh > 0 && startedAt > 0 && now - startedAt >= rh * 3_600_000L) {
                    addLog("[CellHost] Reinício automático programado.")
                    restart()
                }
            } catch (_: Exception) {}
        }
    }

    // ---------- execução ----------
    val active: Boolean
        get() = state == McState.STARTING || state == McState.RUNNING || state == McState.STOPPING

    fun start() {
        synchronized(startLock) {
            if (state != McState.STOPPED && state != McState.ERROR) return
            if (migrating) return
            if (installedVersion() == null) { message = "Instale o servidor primeiro"; return }
            if (!eulaAccepted()) { message = "Aceite o EULA da Mojang para iniciar"; return }
            wantRun = true
            state = McState.STARTING
            message = ""
            restartNeeded = false
        }
        Thread { session() }.start()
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
            addLog("[CellHost] O servidor caiu (código $code). Reiniciando em 5 s...")
            state = McState.STARTING
            try { Thread.sleep(5000) } catch (_: InterruptedException) {}
        }
        startedAt = 0L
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
        val major = JavaRuntime.majorFor(ver)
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
        cmd.add("-XX:ActiveProcessorCount=$cores")
        cmd.add("-Djava.io.tmpdir=" + tmp.path)
        cmd.add("-Dfile.encoding=UTF-8")
        // O Java do celular é uma build não oficial ("internal"); sem isso o Paper se recusa a iniciar.
        cmd.add("-DPaper.IgnoreJavaVersion=true")
        (prefs.getString("jvmArgs", "") ?: "").split(Regex("\\s+")).filter { it.startsWith("-") }.forEach { cmd.add(it) }
        cmd.add("-jar")
        cmd.add("server.jar")
        cmd.add("--nogui")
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
            addLog("[CellHost] Iniciando Paper $ver com Java $major (RAM $ramMb MB, $cores núcleo(s), modo ${cfg.mode})")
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
            if (state == McState.STARTING && !inSession) state = McState.STOPPED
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

    /** Desliga ou reinicia avisando os jogadores 10 segundos antes. Volta na hora, o aviso roda em segundo plano. */
    fun softStop(again: Boolean) {
        if (state == McState.RUNNING && synchronized(players) { players.isNotEmpty() }) {
            Thread {
                send("say O servidor vai " + (if (again) "reiniciar" else "desligar") + " em 10 segundos. Fique perto de um lugar seguro.")
                try { Thread.sleep(10000) } catch (_: InterruptedException) {}
                if (again) restart() else stop()
            }.start()
        } else if (again) restart() else stop()
    }

    /** Fluxo com o mundo compactado, pronto para baixar. Salva antes e trava a gravação durante a cópia. */
    fun worldZip(): java.io.InputStream? {
        val worlds = worldDirs()
        if (worlds.isEmpty()) return null
        val input = java.io.PipedInputStream(65536)
        val output = java.io.PipedOutputStream(input)
        Thread {
            val running = state == McState.RUNNING
            try {
                if (running) {
                    val s = seqNow()
                    send("save-off")
                    send("save-all flush")
                    waitLog("Saved the game", s, 25000)
                }
                ZipOutputStream(output).use { z ->
                    z.setLevel(1)
                    for (w in worlds) for (file in w.walkTopDown()) {
                        if (!file.isFile || file.name == "session.lock") continue
                        z.putNextEntry(ZipEntry(file.relativeTo(dir).path.replace('\\', '/')))
                        FileInputStream(file).use { it.copyTo(z) }
                        z.closeEntry()
                    }
                }
            } catch (_: Exception) {
                // download cancelado
            } finally {
                if (running) send("save-on")
            }
        }.start()
        return input
    }

    fun restart() {
        Thread {
            stop()
            for (i in 0 until 1800) {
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

    // ---------- listas de jogadores, restauração e mundo ----------
    private fun namesIn(file: String): JSONArray {
        val out = JSONArray()
        try {
            val f = File(dir, file)
            if (f.isFile) {
                val a = JSONArray(f.readText())
                for (i in 0 until a.length()) a.optJSONObject(i)?.optString("name")?.takeIf { it.isNotEmpty() }?.let { out.put(it) }
            }
        } catch (_: Exception) {}
        return out
    }

    fun lists(): JSONObject = JSONObject()
        .put("ops", namesIn("ops.json"))
        .put("whitelist", namesIn("whitelist.json"))
        .put("banned", namesIn("banned-players.json"))

    private fun worldDirs(): List<File> {
        val n = loadProps().getProperty("level-name", "world")
        return listOf(n, n + "_nether", n + "_the_end").map { File(dir, it) }.filter { it.isDirectory }
    }

    /** Só com o servidor parado: apaga o mundo atual (o Paper gera um novo na próxima partida). */
    fun resetWorld(): String {
        if (state != McState.STOPPED && state != McState.ERROR) throw Exception("pare o servidor antes")
        val w = worldDirs()
        if (w.isEmpty()) throw Exception("ainda não há mundo")
        w.forEach { it.deleteRecursively() }
        return "Mundo apagado. Um novo será criado ao iniciar."
    }

    /** Só com o servidor parado: troca o mundo pelo conteúdo do backup. */
    fun restoreBackup(name: String): String {
        if (state != McState.STOPPED && state != McState.ERROR) throw Exception("pare o servidor antes")
        val f = backupFile(name) ?: throw Exception("backup não encontrado")
        val base = dir.canonicalPath
        worldDirs().forEach { it.deleteRecursively() }
        java.util.zip.ZipInputStream(FileInputStream(f).buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val out = File(dir, e.name)
                if (!out.canonicalPath.startsWith(base + File.separator)) throw Exception("backup inválido")
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { z.copyTo(it) }
            }
        }
        return "Backup restaurado."
    }

    // ---------- backup ----------
    private fun safeZipName(n: String): String? {
        val s = File(n).name.trim()
        return if (s.isEmpty() || s.contains('/') || s.contains('\\') || s.contains("..") || !s.endsWith(".zip", ignoreCase = true)) null else s
    }

    private val backupPrefix = "mundo-"
    private val backupDir get() = File(FileStore(ctx).root, "backups")

    fun backups(): JSONArray {
        val arr = JSONArray()
        (backupDir.listFiles() ?: emptyArray<File>())
            .filter { it.isFile && it.name.startsWith(backupPrefix) && it.name.endsWith(".zip", ignoreCase = true) }
            .sortedByDescending { it.lastModified() }
            .forEach {
                arr.put(JSONObject().put("name", it.name).put("size", it.length()).put("modified", it.lastModified()))
            }
        return arr
    }

    fun backupFile(name: String): File? {
        val n = safeZipName(name) ?: return null
        val f = File(backupDir, n)
        return if (f.isFile) f else null
    }

    fun deleteBackup(name: String): Boolean {
        val n = safeZipName(name) ?: return false
        val f = File(backupDir, n)
        return f.isFile && f.delete()
    }

    private fun pruneBackups() {
        val keep = prefs.getInt("maxBackups", 5)
        if (keep <= 0) return
        (backupDir.listFiles() ?: emptyArray<File>())
            .filter { it.isFile && it.name.startsWith(backupPrefix) && it.name.endsWith(".zip", ignoreCase = true) }
            .sortedByDescending { it.lastModified() }
            .drop(keep).forEach { it.delete() }
    }

    fun backupAsync() {
        Thread {
            try {
                val levelName = loadProps().getProperty("level-name", "world")
                val worlds = listOf(levelName, levelName + "_nether", levelName + "_the_end").map { File(dir, it) }.filter { it.isDirectory }
                if (worlds.isEmpty()) { message = "Ainda não há mundo para copiar. Inicie o servidor uma vez."; return@Thread }
                message = "Fazendo backup..."
                val running = state == McState.RUNNING
                if (running) {
                    val s = seqNow()
                    send("save-off")
                    send("save-all flush")
                    waitLog("Saved the game", s, 25000)
                }
                try {
                    backupDir.mkdirs()
                    val f = File(backupDir, backupPrefix + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip")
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
                    pruneBackups()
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
