package app.reviva.hub

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/** Túnel do playit.gg: roda o agente oficial (libplayit.so, compilado no GitHub Actions) junto com o servidor. */
object Playit {
    private const val API = "https://api.playit.gg"
    private lateinit var ctx: Context
    private val prefs get() = ctx.getSharedPreferences("playit", Context.MODE_PRIVATE)
    @Volatile var address = ""
    @Volatile var status = ""
    @Volatile var claimUrl = ""
    @Volatile private var proc: Process? = null
    @Volatile private var running = false
    private var worker: Thread? = null

    fun setup(c: Context) { ctx = c.applicationContext }

    private var secret: String
        get() = prefs.getString("secret", "") ?: ""
        set(v) = prefs.edit().putString("secret", v).apply()

    fun statusJson(): JSONObject = JSONObject()
        .put("configured", secret.isNotEmpty())
        .put("address", address)
        .put("status", status)
        .put("claimUrl", claimUrl)

    private fun post(path: String, body: JSONObject, auth: String? = null): JSONObject {
        val c = URL(API + path).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 30000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("User-Agent", Net.UA)
        if (auth != null) c.setRequestProperty("Authorization", "Agent-Key $auth")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val s = if (c.responseCode < 400) c.inputStream else c.errorStream
        return JSONObject(s?.bufferedReader()?.use { it.readText() }?.ifBlank { "{}" } ?: "{}")
    }

    /** Vincula este app a uma conta playit.gg: a pessoa abre o link e aprova. */
    fun claim() {
        val code = ByteArray(5).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val url = "https://playit.gg/claim/$code"
        claimUrl = url
        status = "Abra o link e aprove o agente"
        Thread {
            val end = System.currentTimeMillis() + 15 * 60_000
            while (claimUrl == url && System.currentTimeMillis() < end) {
                try {
                    val r = post("/claim/setup", JSONObject().put("code", code).put("agent_type", "assignable").put("version", "playit 2.1.1"))
                    val d = r.optString("data")
                    if (d == "UserRejected") { status = "Vínculo recusado"; break }
                    if (d == "UserAccepted") {
                        val x = post("/claim/exchange", JSONObject().put("code", code))
                        if (x.optString("status") == "success") {
                            secret = x.getJSONObject("data").getString("secret_key")
                            status = "playit.gg vinculado. Crie um túnel Minecraft Java no site."
                            share()
                            if (running || Mc.active) { stop(); start() }
                            break
                        }
                    }
                } catch (_: Exception) {}
                Thread.sleep(2000)
            }
            if (claimUrl == url) claimUrl = ""
        }.start()
    }

    fun forget() {
        stop()
        secret = ""; claimUrl = ""; status = ""
    }

    /** A chave vai junto no Drive: todos os celulares usam o mesmo agente, então o endereço não muda. */
    private fun share() {
        if (CloudSync.connected && secret.isNotEmpty()) try {
            CloudSync.writeJson("playit.json", JSONObject().put("secret", secret))
        } catch (e: Exception) { status = "Não foi possível salvar o playit no Drive: " + e.message }
    }

    fun sync() {
        if (!CloudSync.connected) return
        val remote = CloudSync.readJson("playit.json")?.optString("secret").orEmpty()
        if (remote.isNotEmpty()) secret = remote else share()
    }

    @Synchronized
    fun start() {
        if (running || secret.isEmpty()) return
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libplayit.so")
        if (!bin.exists()) { status = "Este APK veio sem o agente do playit para este processador"; return }
        running = true
        worker = Thread {
            val key = secret
            while (running) {
                try {
                    var p = proc
                    if (p == null || exited(p)) {
                        val toml = File(ctx.filesDir, "playit.toml")
                        toml.writeText("secret_key = \"$key\"\n")
                        val pb = ProcessBuilder(bin.path, "--secret-path", toml.path, "--ipc", "stdio",
                            "--log-path", File(ctx.cacheDir, "playit.log").path).redirectErrorStream(true)
                        pb.environment()["HOME"] = ctx.filesDir.path
                        pb.environment()["TMPDIR"] = ctx.cacheDir.path
                        p = pb.start()
                        proc = p
                        val out = p.inputStream
                        Thread { try { val b = ByteArray(4096); while (out.read(b) >= 0) {} } catch (_: Exception) {} }
                            .apply { isDaemon = true; start() }
                        status = "Conectando ao playit.gg..."
                    }
                    val tunnels = post("/v1/agents/rundata", JSONObject(), key).getJSONObject("data").getJSONArray("tunnels")
                    var found = ""
                    for (i in 0 until tunnels.length()) {
                        val t = tunnels.getJSONObject(i)
                        if (found.isEmpty() || t.optString("tunnel_type") == "minecraft-java") found = t.optString("display_address")
                    }
                    address = found
                    status = if (found.isEmpty()) "Crie um túnel Minecraft Java no site do playit.gg" else "Ligado"
                } catch (e: Exception) {
                    status = "playit: " + (e.message ?: "sem conexão").take(80)
                }
                try { Thread.sleep(10000) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun exited(p: Process) = try { p.exitValue(); true } catch (_: IllegalThreadStateException) { false }

    @Synchronized
    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
        try { proc?.outputStream?.close() } catch (_: Exception) {}
        proc?.destroy()
        proc = null
        address = ""
    }
}
