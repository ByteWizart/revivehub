package app.reviva.hub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Painel web na rede local. Tudo (menos a página) exige o token obtido com o PIN. */
class WebPanel(private val ctx: Context, private val cfg: HubConfig) : NanoHTTPD(cfg.port) {
    private val tokens = HashSet<String>()
    private val fs = FileStore(ctx)
    private var fails = 0
    private var lockUntil = 0L
    private val assets = HashMap<String, ByteArray>()
    private val thumbs = object : LruCache<String, ByteArray>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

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
                "/app.js", "/files.js", "/servers.js", "/ai.js", "/apps.js" -> return asset(uri.substring(1), "text/javascript; charset=utf-8")
                "/logo.png" -> return asset("logo.png", "image/png")
            }
        }
        if (uri.startsWith("/s/") && s.method == Method.GET && Modules.enabled(ctx, "share")) {
            val f = Share.file(ctx, uri.removePrefix("/s/"))
                ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "Link inválido ou expirado")
            return serveFile(s, f, "application/octet-stream", true)
        }
        if (uri == "/v1" || uri.startsWith("/v1/")) return proxyV1(s, uri)
        if (uri == "/api/login" && s.method == Method.POST) return login(s)
        if (!authorized(s)) return json(401, err("não autorizado"))
        return when {
            uri == "/api/status" && s.method == Method.GET -> json(200, status())
            uri == "/api/config" && s.method == Method.POST -> { saveConfig(body(s)); json(200, status()) }
            uri == "/api/files" || uri.startsWith("/api/files/") -> files(s, uri)
            uri == "/api/app/cam/snapshot" && s.method == Method.GET -> {
                val jpg = Cam.latest
                if (jpg == null) json(404, err("sem imagem"))
                else newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(jpg), jpg.size.toLong()).also { it.addHeader("Cache-Control", "no-store") }
            }
            uri == "/api/app/speed/down" && s.method == Method.GET -> {
                val mb = (param(s, "mb").toLongOrNull() ?: 10L).coerceIn(1, 100)
                newFixedLengthResponse(Response.Status.OK, "application/octet-stream", ZeroStream(mb * 1048576L), mb * 1048576L).also { it.addHeader("Cache-Control", "no-store") }
            }
            uri == "/api/app/speed/up" && s.method == Method.POST -> {
                var left = minOf(length(s), 100L * 1048576L)
                val buf = ByteArray(65536)
                while (left > 0) { val n = s.inputStream.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (n < 0) break; left -= n }
                json(200, JSONObject().put("ok", true))
            }
            uri == "/api/app/cam/stream" && s.method == Method.GET ->
                newChunkedResponse(Response.Status.OK, "multipart/x-mixed-replace; boundary=frame", MjpegStream()).also { it.addHeader("Cache-Control", "no-store") }
            uri.startsWith("/api/app/") -> { val r = AppsApi.handle(ctx, s.method.name, uri.removePrefix("/api/app/"), { body(s) }); json(r.first, r.second) }
            uri.startsWith("/api/mc/") -> minecraft(s, Mc, uri.removePrefix("/api/mc/"))
            uri == "/api/ai/chat" && s.method == Method.POST -> proxyAi(s, "/v1/chat/completions")
            uri.startsWith("/api/ai/") -> { val r = AiApi.handle(s.method.name, uri, s.parameters, cfg) { body(s) }; json(r.first, r.second) }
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
        "/api/files/download", "/api/files/preview", "/api/files/thumb", "/api/files/zip",
        "/api/mc/backups/download", "/api/app/cam/snapshot", "/api/app/cam/stream"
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
            .put("filesEnabled", cfg.filesEnabled)
            .put("filesRoot", fs.root.path)
            .put("battery", JSONObject().put("level", b.level).put("tempC", b.tempC).put("charging", b.charging))
            .put("services", JSONObject()
                .put("mc", service(Mc.state, Mc.label()))
                .put("ai", service(Ai.state, Ai.label())))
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
                .put("aiApi", cfg.aiApi))
            .put("remote", RemoteAccess.statusJson())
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
        if (remoteChanged) RemoteAccess.sync(ctx)
    }

    private fun err(m: String) = JSONObject().put("erro", m)

    private fun files(s: IHTTPSession, uri: String): Response {
        if (!cfg.filesEnabled) return json(403, err("servidor de arquivos desligado"))
        return when {
            uri == "/api/files" && s.method == Method.GET ->
                fs.list(param(s, "path"))?.let { json(200, it) } ?: json(404, err("pasta inválida"))
            uri == "/api/files/download" && s.method == Method.GET -> download(s, true)
            uri == "/api/files/preview" && s.method == Method.GET -> download(s, false)
            uri == "/api/files/thumb" && s.method == Method.GET -> thumb(param(s, "path"))
            uri == "/api/files/zip" && s.method == Method.GET -> zip(param(s, "path"))
            uri == "/api/files/text" && s.method == Method.GET -> {
                val txt = fs.readTextPreview(param(s, "path")) ?: return json(404, err("arquivo não encontrado"))
                json(200, JSONObject().put("text", txt))
            }
            uri == "/api/files/upload" && s.method == Method.PUT ->
                if (fs.saveStream(param(s, "path"), param(s, "name"), s.inputStream, length(s))) json(200, JSONObject().put("ok", true))
                else json(400, err("falha ao salvar (verifique o nome e o espaço livre)"))
            s.method == Method.POST -> {
                val b = body(s)
                val ok = when (uri) {
                    "/api/files/mkdir" -> fs.mkdir(b.optString("path"), b.optString("name"))
                    "/api/files/delete" -> fs.delete(b.optString("path"))
                    "/api/files/rename" -> fs.rename(b.optString("path"), b.optString("name"))
                    "/api/files/copy" -> fs.transfer(b.optString("path"), b.optString("to"), false)
                    "/api/files/move" -> fs.transfer(b.optString("path"), b.optString("to"), true)
                    else -> false
                }
                if (ok) json(200, JSONObject().put("ok", true)) else json(400, err("não foi possível concluir a operação"))
            }
            else -> json(404, err("não encontrado"))
        }
    }

    private fun attachment(r: Response, name: String) {
        val enc = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        r.addHeader("Content-Disposition", "attachment; filename*=UTF-8''$enc")
    }

    private fun download(s: IHTTPSession, attach: Boolean): Response {
        val f = fs.resolve(param(s, "path"))
        if (f == null || !f.isFile) return json(404, err("arquivo não encontrado"))
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
            ?: "application/octet-stream"
        return serveFile(s, f, mime, attach)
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

    private fun thumb(rel: String): Response {
        val f = fs.resolve(rel)
        if (f == null || !f.isFile) return json(404, err("arquivo não encontrado"))
        val key = f.path + ":" + f.lastModified()
        val bytes = thumbs.get(key) ?: synchronized(thumbs) {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return json(415, err("imagem inválida"))
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 160) sample *= 2
            o.inJustDecodeBounds = false
            o.inSampleSize = sample
            val bmp = BitmapFactory.decodeFile(f.path, o) ?: return json(415, err("imagem inválida"))
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            bmp.recycle()
            out.toByteArray().also { thumbs.put(key, it) }
        }
        val r = newFixedLengthResponse(Response.Status.OK, "image/png", ByteArrayInputStream(bytes), bytes.size.toLong())
        r.addHeader("Cache-Control", "private, max-age=3600")
        return r
    }

    /** Baixa uma pasta como .zip, gerado enquanto é enviado. */
    private fun zip(rel: String): Response {
        val d = fs.resolve(rel)
        if (d == null || !d.isDirectory) return json(404, err("pasta não encontrada"))
        val input = PipedInputStream(65536)
        val output = PipedOutputStream(input)
        Thread {
            try {
                ZipOutputStream(output).use { z ->
                    z.setLevel(1)
                    for (file in d.walkTopDown()) {
                        if (!file.isFile) continue
                        // Atalhos que apontam para fora da pasta compartilhada ficam de fora.
                        if (fs.resolve(file.absolutePath.removePrefix(fs.root.absolutePath)) == null) continue
                        z.putNextEntry(ZipEntry(file.relativeTo(d).path))
                        FileInputStream(file).use { it.copyTo(z) }
                        z.closeEntry()
                    }
                }
            } catch (_: Exception) {
                // download cancelado pelo navegador
            }
        }.start()
        val r = newChunkedResponse(Response.Status.OK, "application/zip", input)
        attachment(r, d.name + ".zip")
        return r
    }

    private fun minecraft(s: IHTTPSession, server: GameServer, action: String): Response = when {
        action == "plugins/upload" && s.method == Method.PUT ->
            if (server.uploadPlugin(param(s, "name"), s.inputStream, length(s))) json(200, JSONObject().put("ok", true))
            else json(400, err("envie um arquivo .jar válido"))
        action == "backups/download" && s.method == Method.GET -> {
            val f = server.backupFile(param(s, "name"))
            if (f == null) json(404, err("backup não encontrado")) else serveFile(s, f, "application/zip", true)
        }
        else -> { val r = McApi.handle(server, s.method.name, action, s.parameters) { body(s) }; json(r.first, r.second) }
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
        val c = URL("http://127.0.0.1:" + Ai.PORT + path + q).openConnection() as HttpURLConnection
        c.requestMethod = s.method.name
        c.connectTimeout = 5000
        c.readTimeout = 0
        if (s.method == Method.POST || s.method == Method.PUT) {
            val raw = rawBody(s)
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(raw) }
        }
        val code = c.responseCode
        val st = Response.Status.values().firstOrNull { it.requestStatus == code } ?: Response.Status.INTERNAL_ERROR
        val mime = c.contentType ?: "application/json; charset=utf-8"
        val source: InputStream = (if (code < 400) c.inputStream else c.errorStream) ?: ByteArrayInputStream(ByteArray(0))
        // Se o navegador desistir ("Parar"), fechar a conexão faz o llama-server parar de gerar.
        val closing = object : FilterInputStream(source) {
            override fun close() { super.close(); c.disconnect() }
        }
        val r = newChunkedResponse(st, mime, closing)
        r.addHeader("Cache-Control", "no-store")
        return r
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

/** Vídeo ao vivo (MJPEG) numa única conexão: cada quadro novo da câmera vira uma parte da resposta. */
class MjpegStream : InputStream() {
    private var buf = ByteArray(0)
    private var pos = 0
    private var lastAt = 0L

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= buf.size && !next()) return -1
        val n = minOf(len, buf.size - pos)
        System.arraycopy(buf, pos, b, off, n)
        pos += n
        return n
    }

    private fun next(): Boolean {
        val end = System.currentTimeMillis() + 10_000
        while (Cam.running && Cam.lastAt == lastAt && System.currentTimeMillis() < end) Thread.sleep(25)
        val jpg = Cam.latest
        if (!Cam.running || jpg == null || Cam.lastAt == lastAt) return false
        lastAt = Cam.lastAt
        val head = ("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: " + jpg.size + "\r\n\r\n").toByteArray()
        buf = head + jpg + "\r\n".toByteArray()
        pos = 0
        return true
    }
}
