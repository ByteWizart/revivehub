package app.reviva.hub

data class HubModule(val id: String, val name: String, val stage: Int, val available: Boolean)

/** Servidores disponíveis no hub: arquivos, Minecraft e IA local. */
object Modules {
    val all = listOf(
        HubModule("files", "Arquivos", 2, true),
        HubModule("minecraft", "Minecraft", 3, true),
        HubModule("ai", "IA local", 4, true)
    )
}
