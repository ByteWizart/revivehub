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
 * - O servidor Minecraft sai por bore.pub (porta TCP pública, sem conta; tenta manter a mesma porta).
 *   Se o bore.pub estiver fora do ar, cai para o túnel TCP da Pinggy.
 * Os endereços do plano gratuito mudam a cada reconexão (cerca de uma vez por hora).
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
        try { bore?.close() } catch (_: Exception) {}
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

    @Volatile private var bore: Bore? = null
    private val borePrefs get() = appCtx.getSharedPreferences("remote", Context.MODE_PRIVATE)

    private fun runMcLoop() {
        while (alive() && !Thread.currentThread().isInterrupted) {
            if (!Mc.active) {
                publicMcAddr = null
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                continue
            }
            // 1) bore.pub: gratuito, sem conta, e tenta manter a mesma porta de antes.
            var viaBore = false
            try {
                val b = Bore("bore.pub", Mc.port())
                bore = b
                val last = borePrefs.getInt("borePort", 0)
                val port = try { b.connect(last) } catch (e: Exception) {
                    if (last == 0) throw e
                    b.close()
                    val b2 = Bore("bore.pub", Mc.port()); bore = b2
                    b2.connect(0).also { borePrefs.edit().putInt("borePort", it).apply() }
                }
                borePrefs.edit().putInt("borePort", port).apply()
                publicMcAddr = "bore.pub:$port"
                viaBore = true
                bore?.run()
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
            } finally {
                try { bore?.close() } catch (_: Exception) {}
                bore = null
                if (viaBore) publicMcAddr = null
            }
            if (viaBore) {
                if (alive()) try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                continue
            }
            // 2) Se o bore.pub estiver fora do ar, usa o túnel TCP da Pinggy (também sem conta).
            try {
                val session = open("tcp")
                mcSession = session
                session.setPortForwardingR(0, "127.0.0.1", Mc.port())
                val ch = session.openChannel("shell") as ChannelShell
                ch.setPty(false)
                val ins = ch.inputStream
                ch.connect(10_000)
                val addr = waitForRegex(ins, hostPortRe, 12_000)
                if (addr != null) publicMcAddr = addr
                while (alive() && session.isConnected && Mc.active) Thread.sleep(1500)
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
            } finally {
                try { mcSession?.disconnect() } catch (_: Exception) {}
                mcSession = null
                publicMcAddr = null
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
