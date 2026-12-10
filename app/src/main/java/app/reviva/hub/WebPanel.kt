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
        if (uri == "/api/login" && s.method == Method.POST) return login(s)
        if (!authorized(s)) return json(401, JSONObject().put("erro", "não autorizado"))
        return when {
            uri == "/api/status" && s.method == Method.GET -> json(200, status())
            uri == "/api/config" && s.method == Method.POST -> { saveConfig(body(s)); json(200, status()) }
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
        val h = s.headers["authorization"] ?: return false
        if (!h.startsWith("Bearer ")) return false
        return synchronized(tokens) { tokens.contains(h.substring(7)) }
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
            .put("battery", JSONObject().put("level", b.level).put("tempC", b.tempC).put("charging", b.charging))
            .put("config", JSONObject().put("ramMb", cfg.ramMb).put("cores", cfg.cores).put("mode", cfg.mode).put("tempLimitC", cfg.tempLimitC))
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
    }

    private fun json(code: Int, o: JSONObject): Response {
        val st = Response.Status.values().firstOrNull { it.requestStatus == code } ?: Response.Status.INTERNAL_ERROR
        val r = newFixedLengthResponse(st, "application/json; charset=utf-8", o.toString())
        r.addHeader("Cache-Control", "no-store")
        return r
    }
}
