package app.reviva.hub

import org.json.JSONArray
import org.json.JSONObject

// Rotas /api/mc/* do painel web (servidor Minecraft Java).
object McApi {
    private fun err(m: String) = JSONObject().put("erro", m)
    private fun ok() = JSONObject().put("ok", true)

    fun handle(server: GameServer, method: String, action: String, params: Map<String, List<String>>, body: () -> JSONObject): Pair<Int, JSONObject> {
        return try {
            route(server, method, action, params, body)
        } catch (e: Exception) {
            Pair(500, err(e.message ?: "erro"))
        }
    }

    private fun route(s: GameServer, method: String, action: String, params: Map<String, List<String>>, body: () -> JSONObject): Pair<Int, JSONObject> {
        if (method == "GET") {
            return when (action) {
                "status" -> Pair(200, s.status())
                "versions" -> Pair(200, JSONObject().put("versions", JSONArray(s.versions())))
                "log" -> Pair(200, s.logAfter((params["after"]?.firstOrNull() ?: "0").toLongOrNull() ?: 0L))
                "props" -> Pair(200, s.props())
                "plugins" -> Pair(200, JSONObject().put("plugins", s.plugins()))
                "plugins/search" -> Pair(200, JSONObject().put("results", s.searchPlugins(params["q"]?.firstOrNull() ?: "")))
                "settings" -> Pair(200, s.settings())
                "lists" -> Pair(200, s.lists())
                "config/files" -> Pair(200, JSONObject().put("files", s.configFiles()))
                "config/read" -> Pair(200, JSONObject().put("text", s.readConfig(params["path"]?.firstOrNull() ?: "")))
                "backups" -> Pair(200, JSONObject().put("backups", s.backups()))
                else -> Pair(404, err("não encontrado"))
            }
        }
        if (method != "POST") return Pair(404, err("não encontrado"))
        val b = body()
        return when (action) {
            "install" -> {
                val v = b.optString("version")
                if (!Regex("[0-9]+(\\.[0-9]+)*").matches(v)) Pair(400, err("versão inválida"))
                else { s.install(v); Pair(200, ok()) }
            }
            "eula" -> { if (b.optBoolean("accept")) s.acceptEula(); Pair(200, ok()) }
            "start" -> { s.start(); Pair(200, ok()) }
            "stop" -> { s.softStop(false); Pair(200, ok()) }
            "restart" -> { s.softStop(true); Pair(200, ok()) }
            "repair" -> { s.repair(); Pair(200, ok()) }
            "backup" -> { s.backupAsync(); Pair(200, ok()) }
            "backups/delete" -> if (s.deleteBackup(b.optString("name"))) Pair(200, ok()) else Pair(400, err("não foi possível excluir o backup"))
            "backups/restore" -> Pair(200, ok().put("msg", s.restoreBackup(b.optString("name"))))
            "world/reset" -> Pair(200, ok().put("msg", s.resetWorld()))
            "optimize" -> Pair(200, s.optimize(b.optString("level")).put("ok", true))
            "plugins/install" -> Pair(200, ok().put("name", s.installPlugin(b.optString("id"))))
            "plugins/toggle" -> if (s.setPluginEnabled(b.optString("name"), b.optBoolean("enabled"))) Pair(200, ok()) else Pair(400, err("não foi possível alterar o plugin"))
            "config/write" -> { s.writeConfig(b.optString("path"), b.optString("text")); Pair(200, ok()) }
            "settings" -> { s.setSettings(b); Pair(200, s.settings()) }
            "plugins/delete" -> if (s.deletePlugin(b.optString("name"))) Pair(200, ok()) else Pair(400, err("não foi possível excluir o plugin"))
            "command" -> {
                val c = b.optString("cmd").trim()
                if (c.isEmpty() || c.length > 200) Pair(400, err("comando inválido"))
                else {
                    val sent = s.send(c)
                    Pair(if (sent) 200 else 409, if (sent) ok() else err("o servidor não está rodando"))
                }
            }
            "props" -> { s.setProps(b); Pair(200, s.props()) }
            else -> Pair(404, err("não encontrado"))
        }
    }
}
