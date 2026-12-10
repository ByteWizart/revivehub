package app.reviva.hub

import org.json.JSONArray
import org.json.JSONObject

// Rotas /api/mc/* do painel web.
object McApi {
    private fun err(m: String) = JSONObject().put("erro", m)
    private fun ok() = JSONObject().put("ok", true)

    fun handle(method: String, uri: String, params: Map<String, List<String>>, body: () -> JSONObject): Pair<Int, JSONObject> {
        return try {
            route(method, uri, params, body)
        } catch (e: Exception) {
            Pair(500, err(e.message ?: "erro"))
        }
    }

    private fun route(method: String, uri: String, params: Map<String, List<String>>, body: () -> JSONObject): Pair<Int, JSONObject> {
        if (method == "GET") {
            return when (uri) {
                "/api/mc/status" -> Pair(200, Mc.status())
                "/api/mc/versions" -> Pair(200, JSONObject().put("versions", JSONArray(Mc.versions())))
                "/api/mc/log" -> Pair(200, Mc.logAfter((params["after"]?.firstOrNull() ?: "0").toLongOrNull() ?: 0L))
                "/api/mc/props" -> Pair(200, Mc.props())
                "/api/mc/plugins" -> Pair(200, JSONObject().put("plugins", Mc.plugins()))
                "/api/mc/backups" -> Pair(200, JSONObject().put("backups", Mc.backups()))
                else -> Pair(404, err("não encontrado"))
            }
        }
        if (method != "POST") return Pair(404, err("não encontrado"))
        val b = body()
        return when (uri) {
            "/api/mc/install" -> {
                val v = b.optString("version")
                if (!Regex("[0-9]+(\\.[0-9]+)*").matches(v)) Pair(400, err("versão inválida"))
                else { Mc.install(v, b.optBoolean("bedrock")); Pair(200, ok()) }
            }
            "/api/mc/eula" -> { if (b.optBoolean("accept")) Mc.acceptEula(); Pair(200, ok()) }
            "/api/mc/start" -> { Mc.start(); Pair(200, ok()) }
            "/api/mc/stop" -> { Mc.stop(); Pair(200, ok()) }
            "/api/mc/restart" -> { Mc.restart(); Pair(200, ok()) }
            "/api/mc/repair" -> { Mc.repair(); Pair(200, ok()) }
            "/api/mc/backup" -> { Mc.backupAsync(); Pair(200, ok()) }
            "/api/mc/backups/delete" -> if (Mc.deleteBackup(b.optString("name"))) Pair(200, ok()) else Pair(400, err("não foi possível excluir o backup"))
            "/api/mc/bedrock" -> { Mc.enableBedrock(); Pair(200, ok()) }
            "/api/mc/plugins/delete" -> if (Mc.deletePlugin(b.optString("name"))) Pair(200, ok()) else Pair(400, err("não foi possível excluir o plugin"))
            "/api/mc/command" -> {
                val c = b.optString("cmd").trim()
                if (c.isEmpty() || c.length > 200) Pair(400, err("comando inválido"))
                else {
                    val sent = Mc.send(c)
                    Pair(if (sent) 200 else 409, if (sent) ok() else err("o servidor não está rodando"))
                }
            }
            "/api/mc/props" -> { Mc.setProps(b); Pair(200, Mc.props()) }
            else -> Pair(404, err("não encontrado"))
        }
    }
}
