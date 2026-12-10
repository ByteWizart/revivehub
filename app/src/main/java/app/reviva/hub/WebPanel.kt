package app.reviva.hub

import android.content.Context
import android.os.Build
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** Painel web na rede local. Tudo (menos a página) exige o token obtido com o PIN. */
class WebPanel(private val ctx: Context, private val cfg: HubConfig) : NanoHTTPD(cfg.port) {
    private val tokens = HashSet<String>()
    private val fs = FileStore(ctx)
    private var fails = 0
    private var lockUntil = 0L

    override fun serve(s: IHTTPSession): Response {
        return try {
            route(s)
        } catch (e: Exception) {
            json(500, JSONObject().put("erro", "falha interna"))
        }
    }

    private fun route(s: IHTTPSession): Response {
        val uri = s.uri
        if (s.method == Method.GET && (uri == "/" || uri == "/index.html")) {
            val html = ctx.assets.open("panel/index.html").bufferedReader().use { it.readText() }
            return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
        }
        if (s.method == Method.GET && uri == "/logo.png") {
            val bytes = ctx.assets.open("panel/logo.png").use { it.readBytes() }
            val r = newFixedLengthResponse(Response.Status.OK, "image/png", java.io.ByteArrayInputStream(bytes), bytes.size.toLong())
            r.addHeader("Cache-Control", "public, max-age=3600")
            return r
        }
        if (uri == "/v1" || uri.startsWith("/v1/")) return proxyV1(s, uri)
        if (uri == "/api/login" && s.method == Method.POST) return login(s)
        if (!authorized(s)) return json(401, JSONObject().put("erro", "não autorizado"))
        return when {
            uri == "/api/status" && s.method == Method.GET -> json(200, status())
            uri == "/api/config" && s.method == Method.POST -> { saveConfig(body(s)); json(200, status()) }
            uri.startsWith("/api/files") -> files(s, uri)
            uri == "/api/mc/plugins/upload" && s.method == Method.POST -> uploadPlugin(s)
            uri == "/api/mc/backups/download" && s.method == Method.GET -> downloadBackup(s.parameters["name"]?.firstOrNull() ?: "")
            uri.startsWith("/api/mc") -> { val r = McApi.handle(s.method.name, uri, s.parameters) { body(s) }; json(r.first, r.second) }
            uri == "/api/ai/chat" && s.method == Method.POST -> proxyAi(s, "/v1/chat/completions")
            uri.startsWith("/api/ai") -> { val r = AiApi.handle(s.method.name, uri, s.parameters, cfg) { body(s) }; json(r.first, r.second) }
            else -> json(404, JSONObject().put("erro", "não encontrado"))
        }
    }

    private fun body(s: IHTTPSession): JSONObject {
        val m = HashMap<String, String>()
        s.parseBody(m)
        return JSONObject(m["postData"] ?: "{}")
    }

    private fun login(s: IHTTPSession): Response {
        val now = System.currentTimeMillis()
        if (now < lockUntil) return json(403, JSONObject().put("erro", "muitas tentativas, aguarde 1 minuto"))
        val pin = body(s).optString("pin")
        if (MessageDigest.isEqual(pin.toByteArray(), cfg.pin.toByteArray())) {
            fails = 0
            val t = UUID.randomUUID().toString()
            synchronized(tokens) { tokens.add(t) }
            return json(200, JSONObject().put("token", t))
        }
        fails++
        if (fails >= 5) { lockUntil = now + 60000; fails = 0 }
        return json(401, JSONObject().put("erro", "PIN incorreto"))
    }

    private fun authorized(s: IHTTPSession): Boolean {
        var t: String? = null
        val h = s.headers["authorization"]
        if (h != null && h.startsWith("Bearer ")) t = h.substring(7)
        else if (s.uri == "/api/files/download" || s.uri == "/api/files/preview" || s.uri == "/api/mc/backups/download") {
            t = s.parameters["t"]?.firstOrNull()
        }
        val tok = t ?: return false
        return synchronized(tokens) { tokens.contains(tok) }
    }

    private fun status(): JSONObject {
        val b = SystemStats.battery(ctx)
        val mods = JSONArray()
        Modules.all.forEach {
            mods.put(JSONObject().put("id", it.id).put("name", it.name).put("stage", it.stage).put("available", it.available))
        }
        return JSONObject()
            .put("device", Build.MODEL)
            .put("android", Build.VERSION.RELEASE)
            .put("ip", SystemStats.localIp())
            .put("ramTotalMb", SystemStats.totalRamMb(ctx))
            .put("ramFreeMb", SystemStats.availRamMb(ctx))
            .put("cores", Runtime.getRuntime().availableProcessors())
            .put("cpuHub", SystemStats.hubCpuPercent())
            .put("paused", HubState.paused)
            .put("filesEnabled", cfg.filesEnabled)
            .put("filesRoot", fs.root.path)
            .put("battery", JSONObject().put("level", b.level).put("tempC", b.tempC).put("charging", b.charging))
            .put("config", JSONObject()
                .put("ramMb", cfg.ramMb)
                .put("cores", cfg.cores)
                .put("mode", cfg.mode)
                .put("tempLimitC", cfg.tempLimitC)
                .put("minBatteryPct", cfg.minBatteryPct)
                .put("keepAwake", cfg.keepAwake)
                .put("autoStartHub", cfg.autoStartHub)
                .put("mcAutoStart", cfg.mcAutoStart)
                .put("aiAutoStart", cfg.aiAutoStart)
                .put("aiApi", cfg.aiApi)
                .put("remoteEnabled", cfg.remoteEnabled)
                .put("remoteMode", cfg.remoteMode)
                .put("remoteMcTunnel", cfg.remoteMcTunnel))
            .put("remote", RemoteAccess.statusJson())
            .put("modules", mods)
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
        if (o.has("filesEnabled")) cfg.filesEnabled = o.getBoolean("filesEnabled")
        if (o.has("autoStartHub")) cfg.autoStartHub = o.getBoolean("autoStartHub")
        if (o.has("mcAutoStart")) cfg.mcAutoStart = o.getBoolean("mcAutoStart")
        if (o.has("aiAutoStart")) cfg.aiAutoStart = o.getBoolean("aiAutoStart")
        if (o.has("aiApi")) cfg.aiApi = o.getBoolean("aiApi")
        var remoteChanged = false
        if (o.has("remoteEnabled")) { cfg.remoteEnabled = o.getBoolean("remoteEnabled"); remoteChanged = true }
        if (o.has("remoteMode")) { cfg.remoteMode = o.getString("remoteMode"); remoteChanged = true }
        if (o.has("remoteMcTunnel")) { cfg.remoteMcTunnel = o.getBoolean("remoteMcTunnel"); remoteChanged = true }
        if (o.has("remoteToken")) { cfg.remoteToken = o.optString("remoteToken", ""); remoteChanged = true }
        if (remoteChanged) RemoteAccess.sync(ctx)
    }

    private fun err(m: String) = JSONObject().put("erro", m)

    private fun files(s: IHTTPSession, uri: String): Response {
        if (!cfg.filesEnabled) return json(403, err("servidor de arquivos desligado"))
        val q = { k: String -> s.parameters[k]?.firstOrNull() ?: "" }
        return when {
            uri == "/api/files" && s.method == Method.GET ->
                fs.list(q("path"))?.let { json(200, it) } ?: json(404, err("pasta inválida"))
            uri == "/api/files/download" && s.method == Method.GET -> download(q("path"), true)
            uri == "/api/files/preview" && s.method == Method.GET -> download(q("path"), false)
            uri == "/api/files/text" && s.method == Method.GET -> {
                val txt = fs.readTextPreview(q("path")) ?: return json(404, err("arquivo não encontrado"))
                json(200, JSONObject().put("text", txt))
            }
            uri == "/api/files/upload" && s.method == Method.POST -> upload(s)
            s.method == Method.POST -> {
                val b = body(s)
                val ok = when (uri) {
                    "/api/files/mkdir" -> fs.mkdir(b.optString("path"), b.optString("name"))
                    "/api/files/delete" -> fs.delete(b.optString("path"))
                    "/api/files/rename" -> fs.rename(b.optString("path"), b.optString("name"))
                    else -> false
                }
                if (ok) json(200, JSONObject().put("ok", true)) else json(400, err("não foi possível"))
            }
            else -> json(404, err("não encontrado"))
        }
    }

    private fun upload(s: IHTTPSession): Response {
        val m = HashMap<String, String>()
        s.parseBody(m)
        val tmp = m["file"] ?: return json(400, err("sem arquivo"))
        val name = s.parameters["file"]?.firstOrNull() ?: "arquivo"
        val ok = fs.saveUpload(s.parameters["path"]?.firstOrNull() ?: "", name, tmp)
        return if (ok) json(200, JSONObject().put("ok", true)) else json(400, err("falha ao salvar"))
    }

    private fun uploadPlugin(s: IHTTPSession): Response {
        val m = HashMap<String, String>()
        s.parseBody(m)
        val tmp = m["file"] ?: return json(400, err("sem arquivo .jar"))
        val name = s.parameters["file"]?.firstOrNull() ?: ""
        val ok = Mc.uploadPlugin(name, tmp)
        return if (ok) json(200, JSONObject().put("ok", true)) else json(400, err("envie um arquivo .jar válido"))
    }

    private fun downloadBackup(name: String): Response {
        val f = Mc.backupFile(name) ?: return json(404, err("backup não encontrado"))
        val r = newFixedLengthResponse(Response.Status.OK, "application/zip", java.io.FileInputStream(f), f.length())
        val enc = java.net.URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
        r.addHeader("Content-Disposition", "attachment; filename*=UTF-8''" + enc)
        return r
    }

    private fun download(rel: String, attach: Boolean): Response {
        val f = fs.resolve(rel)
        if (f == null || !f.isFile) return json(404, err("arquivo não encontrado"))
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
            ?: "application/octet-stream"
        val r = newFixedLengthResponse(Response.Status.OK, mime, java.io.FileInputStream(f), f.length())
        if (attach) {
            val enc = java.net.URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
            r.addHeader("Content-Disposition", "attachment; filename*=UTF-8''" + enc)
        }
        return r
    }

    private fun proxyV1(s: IHTTPSession, uri: String): Response {
        if (!cfg.aiApi) return json(403, JSONObject().put("error", JSONObject().put("message", "API local desativada nas configurações")))
        val h = s.headers["authorization"] ?: ""
        if (!h.startsWith("Bearer ") || !MessageDigest.isEqual(h.substring(7).toByteArray(), cfg.aiKey.toByteArray())) {
            return json(401, JSONObject().put("error", JSONObject().put("message", "chave da API inválida")))
        }
        return proxyAi(s, uri)
    }

    private fun proxyAi(s: IHTTPSession, path: String): Response {
        if (Ai.state != McState.RUNNING) return json(503, err("a IA local não está no ar"))
        val q = s.queryParameterString?.let { "?$it" } ?: ""
        val c = java.net.URL("http://127.0.0.1:" + Ai.PORT + path + q).openConnection() as java.net.HttpURLConnection
        c.requestMethod = s.method.name
        c.connectTimeout = 5000
        c.readTimeout = 0
        if (s.method == Method.POST || s.method == Method.PUT) {
            val m = HashMap<String, String>()
            s.parseBody(m)
            val raw = (m["postData"] ?: "{}").toByteArray(Charsets.UTF_8)
            c.doOutput = true
            c.setRequestProperty("Content-Type", s.headers["content-type"] ?: "application/json")
            c.outputStream.use { it.write(raw) }
        }
        val code = c.responseCode
        val st = Response.Status.values().firstOrNull { it.requestStatus == code } ?: Response.Status.INTERNAL_ERROR
        val mime = c.contentType ?: "application/json; charset=utf-8"
        val ins = if (code < 400) c.inputStream else (c.errorStream ?: c.inputStream)
        val r = newChunkedResponse(st, mime, ins)
        r.addHeader("Cache-Control", "no-store")
        return r
    }

    private fun json(code: Int, o: JSONObject): Response {
        val st = Response.Status.values().firstOrNull { it.requestStatus == code } ?: Response.Status.INTERNAL_ERROR
        val r = newFixedLengthResponse(st, "application/json; charset=utf-8", o.toString())
        r.addHeader("Cache-Control", "no-store")
        return r
    }
}
