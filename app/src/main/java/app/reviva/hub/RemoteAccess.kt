package app.reviva.hub

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Acesso de fora da rede com uma alavanca só, sem conta e sem login em nenhum serviço:
 * túneis TCP pelo bore.pub (protocolo implementado em Bore.kt). Funciona atrás de CGNAT, 4G e Wi-Fi de operadora.
 * - O painel sai por http://bore.pub:PORTA (sem criptografia; protegido pelo PIN do painel).
 * - O servidor Minecraft usa o playit.gg (Playit.kt).
 * O app pede de volta a mesma porta ao reconectar, então o endereço costuma se manter.
 */
object RemoteAccess {
    @Volatile var active = false
    @Volatile var connecting = false
    @Volatile var publicUrl: String? = null
    @Volatile var statusText = "Desativado"

    private val wantRun = AtomicBoolean(false)
    private var worker: Thread? = null
    @Volatile private var lastError = "tentando conectar ao bore.pub"
    @Volatile private var webBore: Bore? = null
    private lateinit var appCtx: Context
    private val prefs get() = appCtx.getSharedPreferences("remote", Context.MODE_PRIVATE)

    /** Liga ou desliga conforme a alavanca (HubConfig.remoteEnabled) e o estado do hub. */
    @Synchronized
    fun sync(ctx: Context) {
        appCtx = ctx.applicationContext
        val cfg = HubConfig(appCtx)
        if (!HubState.running || !cfg.remoteEnabled) {
            stop()
            return
        }
        if (wantRun.get()) return
        wantRun.set(true)
        connecting = true
        statusText = "Abrindo túnel..."
        worker = Thread({ loop({ HubConfig(appCtx).port }) { addr, up -> publicUrl = if (up) "http://$addr" else null; active = up; connecting = !up
            statusText = if (up) "Ligado: acessível de fora da rede" else "Reconectando: " + lastError } }, "CellHost-Remote").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        wantRun.set(false)
        try { webBore?.close() } catch (_: Exception) {}
        webBore = null
        worker?.interrupt()
        worker = null
        active = false
        connecting = false
        publicUrl = null
        statusText = "Desativado"
    }

    fun statusJson(): JSONObject {
        val cfg = if (::appCtx.isInitialized) HubConfig(appCtx) else null
        return JSONObject()
            .put("enabled", cfg?.remoteEnabled ?: false)
            .put("active", active)
            .put("connecting", connecting)
            .put("publicUrl", publicUrl ?: "")
            .put("statusText", statusText)
    }

    private fun alive() = wantRun.get() && HubState.running && HubConfig(appCtx).remoteEnabled

    /** Mantém um túnel bore aberto enquanto [needed] for verdadeiro, tentando a mesma porta pública de antes. */
    private fun loop(localPort: () -> Int, report: (String, Boolean) -> Unit) {
        while (alive() && !Thread.currentThread().isInterrupted) {
            var up = false
            try {
                val b = Bore("bore.pub", localPort())
                webBore = b
                val key = "port_web"
                val last = prefs.getInt(key, 0)
                var cur = b
                val port = try { cur.connect(last) } catch (e: Exception) {
                    if (last == 0) throw e
                    cur.close()
                    cur = Bore("bore.pub", localPort())
                    webBore = cur
                    cur.connect(0)
                }
                prefs.edit().putInt(key, port).apply()
                report("bore.pub:$port", true)
                up = true
                var stopWatch = true
                val watcher = Thread {
                    while (stopWatch && alive()) try { Thread.sleep(1500) } catch (_: InterruptedException) { return@Thread }
                    cur.close()
                }.apply { isDaemon = true; start() }
                try { cur.run() } finally { stopWatch = false; watcher.interrupt() }
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                lastError = "bore.pub (" + e.javaClass.simpleName + (e.message?.let { ": " + it.take(60) } ?: "") + ")"
            } finally {
                try { webBore?.close() } catch (_: Exception) {}
                webBore = null
                report("", false)
            }
            if (alive()) try { Thread.sleep(if (up) 2000 else 5000) } catch (_: InterruptedException) { break }
        }
    }
}
