package app.reviva.hub

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Acesso de fora da rede com uma alavanca só, sem conta e sem login em nenhum serviço:
 * túneis TCP pelo bore.pub (protocolo implementado em Bore.kt). Funciona atrás de CGNAT, 4G e Wi-Fi de operadora.
 * - O painel sai por http://bore.pub:PORTA (sem criptografia; protegido pelo PIN do painel).
 * - O servidor Minecraft sai por outra porta do bore.pub.
 * O app pede de volta a mesma porta ao reconectar, então o endereço costuma se manter.
 */
object RemoteAccess {
    @Volatile var active = false
    @Volatile var connecting = false
    @Volatile var publicUrl: String? = null
    @Volatile var publicMcAddr: String? = null
    @Volatile var statusText = "Desativado"

    private val wantRun = AtomicBoolean(false)
    private var worker: Thread? = null
    private var mcWorker: Thread? = null
    @Volatile private var lastError = "tentando conectar ao bore.pub"
    @Volatile private var webBore: Bore? = null
    @Volatile private var mcBore: Bore? = null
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
        worker = Thread({ loop("web", { HubConfig(appCtx).port }, { true }) { addr, up -> publicUrl = if (up) "http://$addr" else null; active = up; connecting = !up
            statusText = if (up) "Ligado: acessível de fora da rede" else "Reconectando: " + lastError } }, "CellHost-Remote").apply { isDaemon = true; start() }
        mcWorker = Thread({ loop("mc", { if (Cluster.role == "proxy") Proxy.PORT else Mc.port() }, { when (Cluster.role) { "proxy" -> Proxy.active; "worker" -> false; else -> Mc.active } }) { addr, up -> publicMcAddr = if (up) addr else null } }, "CellHost-RemoteMC").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        wantRun.set(false)
        try { webBore?.close() } catch (_: Exception) {}
        try { mcBore?.close() } catch (_: Exception) {}
        webBore = null
        mcBore = null
        worker?.interrupt()
        mcWorker?.interrupt()
        worker = null
        mcWorker = null
        active = false
        connecting = false
        publicUrl = null
        publicMcAddr = null
        statusText = "Desativado"
    }

    fun statusJson(): JSONObject {
        val cfg = if (::appCtx.isInitialized) HubConfig(appCtx) else null
        return JSONObject()
            .put("enabled", cfg?.remoteEnabled ?: false)
            .put("active", active)
            .put("connecting", connecting)
            .put("publicUrl", publicUrl ?: "")
            .put("publicMcAddr", publicMcAddr ?: "")
            .put("statusText", statusText)
    }

    private fun alive() = wantRun.get() && HubState.running && HubConfig(appCtx).remoteEnabled

    /** Mantém um túnel bore aberto enquanto [needed] for verdadeiro, tentando a mesma porta pública de antes. */
    private fun loop(kind: String, localPort: () -> Int, needed: () -> Boolean, report: (String, Boolean) -> Unit) {
        while (alive() && !Thread.currentThread().isInterrupted) {
            if (!needed()) {
                report("", false)
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                continue
            }
            var up = false
            try {
                val b = Bore("bore.pub", localPort())
                if (kind == "web") webBore = b else mcBore = b
                val key = "port_$kind"
                val last = prefs.getInt(key, 0)
                var cur = b
                val port = try { cur.connect(last) } catch (e: Exception) {
                    if (last == 0) throw e
                    cur.close()
                    cur = Bore("bore.pub", localPort())
                    if (kind == "web") webBore = cur else mcBore = cur
                    cur.connect(0)
                }
                prefs.edit().putInt(key, port).apply()
                report("bore.pub:$port", true)
                up = true
                var stopWatch = true
                val watcher = Thread {
                    while (stopWatch && alive() && needed()) try { Thread.sleep(1500) } catch (_: InterruptedException) { return@Thread }
                    cur.close()
                }.apply { isDaemon = true; start() }
                try { cur.run() } finally { stopWatch = false; watcher.interrupt() }
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                lastError = "bore.pub (" + e.javaClass.simpleName + (e.message?.let { ": " + it.take(60) } ?: "") + ")"
            } finally {
                try { (if (kind == "web") webBore else mcBore)?.close() } catch (_: Exception) {}
                if (kind == "web") webBore = null else mcBore = null
                report("", false)
            }
            if (alive()) try { Thread.sleep(if (up) 2000 else 5000) } catch (_: InterruptedException) { break }
        }
    }
}
