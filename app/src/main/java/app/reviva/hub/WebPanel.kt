package app.reviva.hub

import android.content.Context
import android.os.Build
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/** Painel web na rede local. Tudo (menos a página) exige o token obtido com o PIN. */
class WebPanel(private val ctx: Context, private val cfg: HubConfig) : NanoHTTPD(cfg.port) {
    private val tokens = HashSet<String>()
    private val fs = FileStore(ctx)
    private var fails = 0
    private var lockUntil = 0L
    private val assets = HashMap<String, ByteArray>()
    /** Comprime só texto curto. Comprimir o streaming da IA segurava a resposta até o fim. */
    override fun useGzipWhenAccepted(r: Response): Boolean {
        val m = r.mimeType?.lowercase() ?: return false
        return m.startsWith("application/json") || m == "text/html; charset=utf-8" ||
            m == "text/css; charset=utf-8" || m == "text/javascript; charset=utf-8"
    }

    /** Sem o algoritmo de Nagle: cada pedaço de vídeo sai na hora, em vez de esperar até 40 ms por confirmação. */
    override fun createClientHandler(finalAccept: java.net.Socket, inputStream: InputStream): ClientHandler {
        try { finalAccept.tcpNoDelay = true } catch (_: Exception) {}
        return super.createClientHandler(finalAccept, inputStream)
    }

    override fun serve(s: IHTTPSession): Response {
        return try {
            route(s)
        } catch (e: Exception) {
            json(500, err("falha interna: " + (e.message ?: e.javaClass.simpleName)))
        }
    }

    private fun route(s: IHTTPSession): Response {
        val uri = s.uri
        if (s.method == Method.GET) {
            when (uri) {
                "/", "/index.html" -> return asset("index.html", "text/html; charset=utf-8")
                "/app.css" -> return asset("app.css", "text/css; charset=utf-8")
                "/app.js", "/servers.js" -> return asset(uri.substring(1), "text/javascript; charset=utf-8")
                "/logo.png" -> return asset("logo.png", "image/png")
                "/simples", "/simples/" -> return asset("simple.html", "text/html; charset=utf-8")
            }
        }
        if (uri == "/api/login" && s.method == Method.POST) return login(s)
        if (!authorized(s)) return json(401, err("não autorizado"))
        return when {
            uri == "/api/status" && s.method == Method.GET -> json(200, status())
            uri == "/api/config" && s.method == Method.POST -> { saveConfig(body(s)); json(200, status()) }
            uri.startsWith("/api/cloud/") -> cloud(s, uri)
            uri.startsWith("/api/mc/") -> minecraft(s, Mc, uri.removePrefix("/api/mc/"))
            else -> json(404, err("não encontrado"))
        }
    }

    private fun asset(name: String, mime: String): Response {
        val bytes = synchronized(assets) { assets.getOrPut(name) { ctx.assets.open("panel/$name").use { it.readBytes() } } }
        val r = newFixedLengthResponse(Response.Status.OK, mime, ByteArrayInputStream(bytes), bytes.size.toLong())
        r.addHeader("Cache-Control", if (name == "logo.png") "public, max-age=86400" else "no-cache")
        return r
    }

    private fun length(s: IHTTPSession): Long = s.headers["content-length"]?.toLongOrNull() ?: -1L

    // O parseBody do NanoHTTPD lê JSON como ASCII e estraga os acentos: lemos os bytes e usamos UTF-8.
    private fun rawBody(s: IHTTPSession): ByteArray {
        val len = length(s)
        if (len <= 0) return ByteArray(0)
        require(len <= 4L * 1024 * 1024) { "corpo grande demais" }
        val buf = ByteArray(len.toInt())
        var off = 0
        while (off < buf.size) {
            val n = s.inputStream.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return buf.copyOf(off)
    }

    private fun body(s: IHTTPSession): JSONObject =
        JSONObject(String(rawBody(s), Charsets.UTF_8).ifBlank { "{}" })

    private fun param(s: IHTTPSession, k: String) = s.parameters[k]?.firstOrNull() ?: ""

    private fun login(s: IHTTPSession): Response {
        val pin = body(s).optString("pin")
        val now = System.currentTimeMillis()
        if (now < lockUntil) return json(403, err("muitas tentativas, aguarde 1 minuto"))
        if (MessageDigest.isEqual(pin.toByteArray(), cfg.pin.toByteArray())) {
            fails = 0
            val t = UUID.randomUUID().toString()
            synchronized(tokens) { tokens.add(t) }
            return json(200, JSONObject().put("token", t))
        }
        fails++
        if (fails >= 5) { lockUntil = now + 60000; fails = 0 }
        return json(401, err("PIN incorreto"))
    }

    private val tokenInQuery = setOf(
        "/api/mc/backups/download", "/api/mc/world/download"
    )

    private fun authorized(s: IHTTPSession): Boolean {
        var t: String? = null
        val h = s.headers["authorization"]
        if (h != null && h.startsWith("Bearer ")) t = h.substring(7)
        else if (s.method == Method.GET && s.uri in tokenInQuery) t = param(s, "t")
        val tok = t ?: return false
        return synchronized(tokens) { tokens.contains(tok) }
    }

    private fun status(): JSONObject {
        val b = SystemStats.battery(ctx)
        fun service(state: McState, label: String) = JSONObject().put("state", state.name).put("label", label)
        return JSONObject()
            .put("device", Build.MODEL)
            .put("android", Build.VERSION.RELEASE)
            .put("ip", SystemStats.localIp())
            .put("ramTotalMb", SystemStats.totalRamMb(ctx))
            .put("ramFreeMb", SystemStats.availRamMb(ctx))
            .put("diskTotalMb", fs.root.totalSpace / 1048576L)
            .put("diskFreeMb", fs.root.usableSpace / 1048576L)
            .put("cores", Runtime.getRuntime().availableProcessors())
            .put("paused", HubState.paused)
            .put("battery", JSONObject().put("level", b.level).put("tempC", b.tempC).put("charging", b.charging))
            .put("services", JSONObject()
                .put("mc", service(Mc.state, Mc.label()))
)
            .put("config", JSONObject()
                .put("ramMb", cfg.ramMb)
                .put("cores", cfg.cores)
                .put("mode", cfg.mode)
                .put("tempLimitC", cfg.tempLimitC)
                .put("minBatteryPct", cfg.minBatteryPct)
                .put("keepAwake", cfg.keepAwake)
                .put("autoStartHub", cfg.autoStartHub)
                .put("mcAutoStart", cfg.mcAutoStart)
)
            .put("remote", RemoteAccess.statusJson())
            .put("cloud", CloudSync.statusJson())
            .put("playit", Playit.statusJson())
    }

    private fun saveConfig(o: JSONObject) {
        val total = SystemStats.totalRamMb(ctx)
        val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        if (o.has("ramMb")) cfg.ramMb = o.getInt("ramMb").coerceIn(256, total)
        if (o.has("cores")) cfg.cores = o.getInt("cores").coerceIn(1, maxCores)
        if (o.has("mode")) {
            val m = o.getString("mode")
            if (m == "eco" || m == "balanced" || m == "max") cfg.mode = m
        }
        if (o.has("tempLimitC")) cfg.tempLimitC = o.getInt("tempLimitC").coerceIn(35, 60)
        if (o.has("minBatteryPct")) cfg.minBatteryPct = o.getInt("minBatteryPct").coerceIn(0, 50)
        if (o.has("keepAwake")) cfg.keepAwake = o.getBoolean("keepAwake")
        if (o.has("autoStartHub")) cfg.autoStartHub = o.getBoolean("autoStartHub")
        if (o.has("mcAutoStart")) cfg.mcAutoStart = o.getBoolean("mcAutoStart")
        var remoteChanged = false
        if (o.has("remoteEnabled")) { cfg.remoteEnabled = o.getBoolean("remoteEnabled"); remoteChanged = true }
        if (remoteChanged) RemoteAccess.sync(ctx)
    }

    private fun err(m: String) = JSONObject().put("erro", m)

    private fun cloud(s: IHTTPSession, uri: String): Response {
        if (s.method != Method.POST) return json(404, err("não encontrado"))
        return try {
            val b = body(s)
            when (uri) {
                "/api/cloud/connect" -> CloudSync.connect(b.optString("clientId"), b.optString("clientSecret"))
                "/api/cloud/disconnect" -> CloudSync.disconnect()
                "/api/cloud/sync" -> Mc.syncNow()
                "/api/cloud/playit" -> Playit.claim()
                "/api/cloud/playit/forget" -> Playit.forget()
                else -> return json(404, err("não encontrado"))
            }
            json(200, status())
        } catch (e: Exception) {
            json(400, err(e.message ?: "erro"))
        }
    }

    private fun attachment(r: Response, name: String) {
        val enc = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        r.addHeader("Content-Disposition", "attachment; filename*=UTF-8''$enc")
    }

    /** Envia um arquivo com suporte a Range (permite avançar vídeos e músicas). */
    private fun serveFile(s: IHTTPSession, f: File, mime: String, attach: Boolean): Response {
        val len = f.length()
        val range = Regex("bytes=(\\d*)-(\\d*)").matchEntire(s.headers["range"] ?: "")
        var start = 0L
        var end = len - 1
        var partial = false
        if (range != null && len > 0) {
            val a = range.groupValues[1].toLongOrNull()
            val b = range.groupValues[2].toLongOrNull()
            if (a != null) { start = a; if (b != null) end = minOf(b, len - 1); partial = true }
            else if (b != null) { start = maxOf(0L, len - b); partial = true }
            if (partial && start > end) {
                val bad = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                bad.addHeader("Content-Range", "bytes */$len")
                return bad
            }
        }
        val ins = FileInputStream(f)
        ins.channel.position(start)
        val status = if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val r = newFixedLengthResponse(status, mime, ins, end - start + 1)
        r.addHeader("Accept-Ranges", "bytes")
        if (partial) r.addHeader("Content-Range", "bytes $start-$end/$len")
        // Um HTML enviado por alguém não pode executar scripts com a sessão do painel.
        r.addHeader("X-Content-Type-Options", "nosniff")
        if (mime != "application/pdf") r.addHeader("Content-Security-Policy", "sandbox")
        if (attach) attachment(r, f.name)
        return r
    }

    private fun minecraft(s: IHTTPSession, server: GameServer, action: String): Response = when {
        action == "plugins/upload" && s.method == Method.PUT ->
            if (server.uploadPlugin(param(s, "name"), s.inputStream, length(s))) json(200, JSONObject().put("ok", true))
            else json(400, err("envie um arquivo .jar válido"))
        action == "world/download" && s.method == Method.GET -> {
            val z = server.worldZip()
            if (z == null) json(404, err("ainda não há mundo")) else {
                val r = newChunkedResponse(Response.Status.OK, "application/zip", z)
                attachment(r, "mundo-" + java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date()) + ".zip")
                r
            }
        }
        action == "backups/download" && s.method == Method.GET -> {
            val f = server.backupFile(param(s, "name"))
            if (f == null) json(404, err("backup não encontrado")) else serveFile(s, f, "application/zip", true)
        }
        else -> { val r = McApi.handle(server, s.method.name, action, s.parameters) { body(s) }; json(r.first, r.second) }
    }

    private fun json(code: Int, o: JSONObject): Response {
        val st = Response.Status.values().firstOrNull { it.requestStatus == code } ?: Response.Status.INTERNAL_ERROR
        val r = newFixedLengthResponse(st, "application/json; charset=utf-8", o.toString())
        r.addHeader("Cache-Control", "no-store")
        // Um erro pode deixar o corpo sem ler; fechar evita embaralhar a próxima requisição.
        if (code >= 400) r.addHeader("Connection", "close")
        return r
    }
}
