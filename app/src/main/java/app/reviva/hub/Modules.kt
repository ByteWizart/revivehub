package app.reviva.hub

data class HubModule(val id: String, val name: String, val stage: Int, val available: Boolean)

/** Os servidores entram aqui nas próximas etapas (arquivos, Minecraft, IA local). */
object Modules {
    val all = listOf(
        HubModule("files", "Arquivos", 2, false),
        HubModule("minecraft", "Minecraft", 3, false),
        HubModule("ai", "IA local", 4, false)
    )
}
