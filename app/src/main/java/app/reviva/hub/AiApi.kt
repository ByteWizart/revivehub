package app.reviva.hub

import org.json.JSONObject

/** Rotas /api/ai/* do painel web (o chat em streaming fica no WebPanel). */
object AiApi {
    private fun err(m: String) = JSONObject().put("erro", m)
    private fun ok() = JSONObject().put("ok", true)

    fun handle(method: String, uri: String, params: Map<String, List<String>>, cfg: HubConfig, body: () -> JSONObject): Pair<Int, JSONObject> {
        return try {
            route(method, uri, params, cfg, body)
        } catch (e: Exception) {
            Pair(500, err(e.message ?: "erro"))
        }
    }

    private fun status(cfg: HubConfig): JSONObject = Ai.status().put(
        "api", JSONObject().put("enabled", cfg.aiApi).put("key", cfg.aiKey)
            .put("url", "http://" + SystemStats.localIp() + ":" + cfg.port + "/v1")
    )

    private fun route(method: String, uri: String, params: Map<String, List<String>>, cfg: HubConfig, body: () -> JSONObject): Pair<Int, JSONObject> {
        if (method == "GET") {
            return when (uri) {
                "/api/ai/status" -> Pair(200, status(cfg))
                "/api/ai/models" -> Pair(200, Ai.models())
                "/api/ai/log" -> Pair(200, Ai.logAfter((params["after"]?.firstOrNull() ?: "0").toLongOrNull() ?: 0L))
                else -> Pair(404, err("não encontrado"))
            }
        }
        if (method != "POST") return Pair(404, err("não encontrado"))
        val b = body()
        return when (uri) {
            "/api/ai/install" -> { Ai.installRuntime(); Pair(200, ok()) }
            "/api/ai/download" -> { Ai.downloadModel(b.optString("id"), b.optString("url")); Pair(200, ok()) }
            "/api/ai/delete" -> if (Ai.deleteModel(b.optString("file"))) Pair(200, ok()) else Pair(400, err("não foi possível excluir"))
            "/api/ai/start" -> { Ai.start(b.optString("file"), b.optInt("ctx", 2048).coerceIn(512, 8192)); Pair(200, ok()) }
            "/api/ai/stop" -> { Ai.stop(); Pair(200, ok()) }
            "/api/ai/key" -> { cfg.newAiKey(); Pair(200, status(cfg)) }
            else -> Pair(404, err("não encontrado"))
        }
    }
}
