package app.reviva.hub

/** Estado compartilhado entre o serviço, o painel web e a tela do app. */
object HubState {
    @Volatile var running = false
    @Volatile var paused = false
    @Volatile var error: String? = null
}
