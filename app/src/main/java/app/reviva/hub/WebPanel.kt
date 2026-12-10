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
        if (uri.startsWith("/v1/")) return openai(s, uri)
        if (uri == "/api/login" && s.method == Method.POST) return login(s)
        if (!authorized(s)) return json(401, JSONObject().put("erro", "não autorizado"))
        return when {
            uri == "/api/status" && s.method == Method.GET -> json(200, status())
            uri == "/api/config" && s.method == Method.POST -> { saveConfig(body(s)); json(200, status()) }
            uri.startsWith("/api/files") -> files(s, uri)
            uri == "/api/ai/chat" && s.method == Method.POST -> aiChat(s)
            uri.startsWith("/api/ai") -> { val r = AiApi.handle(s.method.name, uri, s.parameters, cfg) { body(s) }; json(r.first, r.second) }
            uri.startsWith("/api/mc") -> { val r = McApi.handle(s.method.name, uri, s.parameters) { body(s) }; json(r.first, r.second) }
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
        else if (s.uri == "/api/files/download") t = s.parameters["t"]?.firstOrNull()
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
            .put("config", JSONObject().put("ramMb", cfg.ramMb).put("cores", cfg.cores).put("mode", cfg.mode).put("tempLimitC", cfg.tempLimitC).put("autoStartHub", cfg.autoStartHub).put("mcAutoStart", cfg.mcAutoStart))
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
        if (o.has("filesEnabled")) cfg.filesEnabled = o.getBoolean("filesEnabled")
        if (o.has("autoStartHub")) cfg.autoStartHub = o.getBoolean("autoStartHub")
        if (o.has("mcAutoStart")) cfg.mcAutoStart = o.getBoolean("mcAutoStart")
        if (o.has("aiApi")) cfg.aiApi = o.getBoolean("aiApi")
    }

    private fun err(m: String) = JSONObject().put("erro", m)

    private fun rawBody(s: IHTTPSession): String {
        val m = HashMap<String, String>()
        s.parseBody(m)
        return m["postData"] ?: "{}"
    }

    /** Chat do painel (precisa do token do PIN). Só repassa os campos seguros para o llama-server. */
    private fun aiChat(s: IHTTPSession): Response {
        val b = body(s)
        val o = JSONObject().put("messages", b.optJSONArray("messages") ?: JSONArray()).put("stream", true)
        if (b.has("temperature")) o.put("temperature", b.getDouble("temperature"))
        o.put("max_tokens", minOf(b.optInt("max_tokens", 1024), 4096))
        return aiProxy("/v1/chat/completions", o.toString())
    }

    private fun aiProxy(path: String, payload: String): Response {
        if (Ai.state != McState.RUNNING) return json(503, err("a IA não está rodando"))
        val c = java.net.URL("http://127.0.0.1:" + Ai.PORT + path).openConnection() as java.net.HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 5000
        c.readTimeout = 600000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val ins = if (code in 200..299) c.inputStream else (c.errorStream ?: java.io.ByteArrayInputStream("{}".toByteArray()))
        val st = Response.Status.values().firstOrNull { it.requestStatus == code } ?: Response.Status.INTERNAL_ERROR
        val r = newChunkedResponse(st, c.contentType ?: "application/json", ins)
        r.addHeader("Cache-Control", "no-store")
        return r
    }

    /** API compatível com OpenAI para outros apps da rede, protegida por chave. */
    private fun openai(s: IHTTPSession, uri: String): Response {
        fun cors(r: Response): Response {
            r.addHeader("Access-Control-Allow-Origin", "*")
            r.addHeader("Access-Control-Allow-Headers", "Authorization, Content-Type")
            r.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            return r
        }
        if (s.method == Method.OPTIONS) return cors(newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", ""))
        if (!cfg.aiApi) return cors(json(403, err("a API da IA está desligada")))
        val h = s.headers["authorization"] ?: ""
        if (!MessageDigest.isEqual(h.toByteArray(), ("Bearer " + cfg.aiKey).toByteArray())) return cors(json(401, err("chave inválida")))
        return cors(when {
            uri == "/v1/models" && s.method == Method.GET -> json(200, JSONObject().put("object", "list").put("data",
                JSONArray().put(JSONObject().put("id", if (Ai.activeModel.isEmpty()) "local" else Ai.activeModel).put("object", "model"))))
            uri == "/v1/chat/completions" && s.method == Method.POST -> aiProxy("/v1/chat/completions", rawBody(s))
            else -> json(404, err("não encontrado"))
        })
    }

    private fun files(s: IHTTPSession, uri: String): Response {
        if (!cfg.filesEnabled) return json(403, err("servidor de arquivos desligado"))
        val q = { k: String -> s.parameters[k]?.firstOrNull() ?: "" }
        return when {
            uri == "/api/files" && s.method == Method.GET ->
                fs.list(q("path"))?.let { json(200, it) } ?: json(404, err("pasta inválida"))
            uri == "/api/files/download" && s.method == Method.GET -> download(q("path"))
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

    private fun download(rel: String): Response {
        val f = fs.resolve(rel)
        if (f == null || !f.isFile) return json(404, err("arquivo não encontrado"))
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
            ?: "application/octet-stream"
        val r = newFixedLengthResponse(Response.Status.OK, mime, java.io.FileInputStream(f), f.length())
        val enc = java.net.URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
        r.addHeader("Content-Disposition", "attachment; filename*=UTF-8''" + enc)
        return r
    }

    private fun json(code: Int, o: JSONObject): Response {
        val st = Response.Status.values().firstOrNull { it.requestStatus == code } ?: Response.Status.INTERNAL_ERROR
        val r = newFixedLengthResponse(st, "application/json; charset=utf-8", o.toString())
        r.addHeader("Cache-Control", "no-store")
        return r
    }
}
