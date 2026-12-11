package app.reviva.hub

import android.content.Context
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import org.json.JSONObject
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * Acesso de fora da rede com uma alavanca só, sem conta e sem abrir porta no roteador:
 * túneis SSH reversos gratuitos (Pinggy, porta 443). Funciona atrás de CGNAT, 4G e Wi-Fi de operadora.
 * - O painel sai por um link https.
 * - O Minecraft que estiver ligado sai por um endereço público (Java: TCP, Bedrock: UDP).
 * Os endereços do plano gratuito mudam a cada reconexão (cerca de uma vez por hora).
 */
object RemoteAccess {
    @Volatile var active = false
    @Volatile var connecting = false
    @Volatile var publicUrl: String? = null
    @Volatile var publicMcAddr: String? = null
    @Volatile var publicMcEdition: Edition? = null
    @Volatile var statusText = "Desativado"

    private val wantRun = AtomicBoolean(false)
    private var worker: Thread? = null
    private var mcWorker: Thread? = null
    @Volatile private var webSession: Session? = null
    @Volatile private var mcSession: Session? = null
    private lateinit var appCtx: Context

    private val ansiRe = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val httpsRe = Pattern.compile("(https://[a-zA-Z0-9.-]+\\.(?:pinggy\\.(?:link|online|io)|trycloudflare\\.com|lhr\\.life))")
    private val hostPortRe = Pattern.compile("(?:tcp|udp)://([a-zA-Z0-9.-]+:[0-9]+)")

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
        worker = Thread({ runWebLoop() }, "CellHost-Remote").apply { isDaemon = true; start() }
        mcWorker = Thread({ runMcLoop() }, "CellHost-RemoteMC").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        wantRun.set(false)
        try { webSession?.disconnect() } catch (_: Exception) {}
        try { mcSession?.disconnect() } catch (_: Exception) {}
        webSession = null
        mcSession = null
        worker?.interrupt()
        mcWorker?.interrupt()
        worker = null
        mcWorker = null
        active = false
        connecting = false
        publicUrl = null
        publicMcAddr = null
        publicMcEdition = null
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

    private fun open(user: String): Session {
        val session = JSch().getSession(user, "free.pinggy.io", 443)
        session.setPassword("")
        session.setConfig(Properties().apply {
            put("StrictHostKeyChecking", "no")
            put("PreferredAuthentications", "password,keyboard-interactive,none")
        })
        session.serverAliveInterval = 25_000
        session.serverAliveCountMax = 3
        session.connect(15_000)
        return session
    }

    private fun alive() = wantRun.get() && HubState.running && HubConfig(appCtx).remoteEnabled

    private fun runWebLoop() {
        while (alive() && !Thread.currentThread().isInterrupted) {
            try {
                connecting = true
                active = false
                statusText = "Conectando..."
                val session = open("free")
                webSession = session
                session.setPortForwardingR(0, "127.0.0.1", HubConfig(appCtx).port)
                val ch = session.openChannel("shell") as ChannelShell
                ch.setPty(false)
                val ins = ch.inputStream
                ch.connect(10_000)
                val url = waitForRegex(ins, httpsRe, 12_000) ?: throw IllegalStateException("sem link do túnel")
                publicUrl = url
                active = true
                connecting = false
                statusText = "Ligado: acessível de fora da rede"
                while (alive() && session.isConnected) Thread.sleep(1500)
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                active = false
                publicUrl = null
                statusText = "Reconectando: " + (e.message?.take(48) ?: "sem conexão")
            } finally {
                try { webSession?.disconnect() } catch (_: Exception) {}
                webSession = null
            }
            if (alive()) try { Thread.sleep(4000) } catch (_: InterruptedException) { break }
        }
    }

    /** Servidor de Minecraft que está ligado agora (só um roda por vez). */
    private fun activeServer(): GameServer? = when {
        Mc.active -> Mc
        Bedrock.active -> Bedrock
        else -> null
    }

    private fun runMcLoop() {
        while (alive() && !Thread.currentThread().isInterrupted) {
            val srv = activeServer()
            if (srv == null) {
                publicMcAddr = null
                publicMcEdition = null
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                continue
            }
            try {
                val bedrock = srv.edition == Edition.BEDROCK
                val session = open(if (bedrock) "udp" else "tcp")
                mcSession = session
                session.setPortForwardingR(0, "127.0.0.1", srv.port())
                val ch = session.openChannel("shell") as ChannelShell
                ch.setPty(false)
                val ins = ch.inputStream
                ch.connect(10_000)
                val addr = waitForRegex(ins, hostPortRe, 12_000)
                if (addr != null) {
                    publicMcAddr = addr
                    publicMcEdition = srv.edition
                }
                // Reconecta se o servidor ligado mudou (Java <-> Bedrock) ou parou.
                while (alive() && session.isConnected && activeServer() === srv) Thread.sleep(1500)
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                publicMcAddr = null
                publicMcEdition = null
            } finally {
                try { mcSession?.disconnect() } catch (_: Exception) {}
                mcSession = null
                publicMcAddr = null
                publicMcEdition = null
            }
            if (alive()) try { Thread.sleep(4000) } catch (_: InterruptedException) { break }
        }
    }

    private fun waitForRegex(ins: java.io.InputStream, pattern: Pattern, timeoutMs: Long): String? {
        val buf = ByteArray(1024)
        val acc = StringBuilder()
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end && wantRun.get()) {
            while (ins.available() > 0) {
                val n = ins.read(buf)
                if (n <= 0) break
                acc.append(String(buf, 0, n, Charsets.UTF_8).replace(ansiRe, ""))
                val m = pattern.matcher(acc.toString())
                if (m.find()) return m.group(1)
            }
            Thread.sleep(120)
        }
        val m = pattern.matcher(acc.toString())
        return if (m.find()) m.group(1) else null
    }
}
