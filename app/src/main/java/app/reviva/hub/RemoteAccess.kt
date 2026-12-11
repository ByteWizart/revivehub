package app.reviva.hub

import android.content.Context
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * Acesso remoto fora da rede local:
 * - Modo "tunnel": túnel SSH reverso via Pinggy (porta 443), funciona atrás de CGNAT / 4G / Wi-Fi sem abrir portas.
 * - Modo "upnp": mapeamento automático de portas no roteador via UPnP IGD + detecção de IP público / CGNAT.
 */
object RemoteAccess {
    @Volatile var active = false
    @Volatile var connecting = false
    @Volatile var mode = "tunnel"
    @Volatile var publicUrl: String? = null
    @Volatile var publicMcAddr: String? = null
    @Volatile var externalIp: String? = null
    @Volatile var cgnatWarning = false
    @Volatile var statusText = "Desativado"

    private val wantRun = AtomicBoolean(false)
    private var worker: Thread? = null
    private var mcWorker: Thread? = null

    @Volatile private var webSession: Session? = null
    @Volatile private var mcSession: Session? = null

    private var upnpControlUrl: String? = null
    private var upnpServiceType: String? = null
    private val mappedPorts = ArrayList<Pair<Int, String>>()
    private lateinit var appCtx: Context

    private val ansiRe = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val httpsRe = Pattern.compile("(https://[a-zA-Z0-9.-]+\\.(?:pinggy\\.(?:link|online|io)|trycloudflare\\.com|lhr\\.life))")
    private val tcpRe = Pattern.compile("tcp://([a-zA-Z0-9.-]+:[0-9]+)")

    @Synchronized
    fun sync(ctx: Context) {
        appCtx = ctx.applicationContext
        val cfg = HubConfig(appCtx)
        if (!HubState.running || !cfg.remoteEnabled) {
            stop()
            return
        }
        if (wantRun.get() && mode == cfg.remoteMode) {
            syncMcTunnel(cfg)
            return
        }
        stopInternal()
        mode = cfg.remoteMode
        wantRun.set(true)
        connecting = true
        cgnatWarning = false
        statusText = if (mode == "upnp") "Procurando roteador UPnP..." else "Abrindo túnel seguro..."
        worker = Thread({
            if (mode == "upnp") runUpnpLoop() else runTunnelLoop()
        }, "CellHost-Remote").apply {
            isDaemon = true
            start()
        }
        syncMcTunnel(cfg)
    }

    @Synchronized
    fun stop() {
        stopInternal()
        active = false
        connecting = false
        publicUrl = null
        publicMcAddr = null
        externalIp = null
        cgnatWarning = false
        statusText = "Desativado"
    }

    private fun stopInternal() {
        wantRun.set(false)
        try { webSession?.disconnect() } catch (_: Exception) {}
        webSession = null
        try { mcSession?.disconnect() } catch (_: Exception) {}
        mcSession = null
        worker?.interrupt()
        worker = null
        mcWorker?.interrupt()
        mcWorker = null
        cleanupUpnpMappings()
    }

    fun statusJson(): JSONObject {
        val cfg = if (::appCtx.isInitialized) HubConfig(appCtx) else null
        return JSONObject()
            .put("enabled", cfg?.remoteEnabled ?: false)
            .put("mode", cfg?.remoteMode ?: mode)
            .put("mcTunnel", cfg?.remoteMcTunnel ?: false)
            .put("hasToken", !(cfg?.remoteToken.isNullOrBlank()))
            .put("active", active)
            .put("connecting", connecting)
            .put("publicUrl", publicUrl ?: "")
            .put("publicMcAddr", publicMcAddr ?: "")
            .put("externalIp", externalIp ?: "")
            .put("cgnat", cgnatWarning)
            .put("statusText", statusText)
    }

    private fun runTunnelLoop() {
        val hosts = listOf("free.pinggy.io", "a.pinggy.io")
        var hostIdx = 0
        while (wantRun.get() && !Thread.currentThread().isInterrupted) {
            val cfg = HubConfig(appCtx)
            if (!cfg.remoteEnabled || cfg.remoteMode != "tunnel" || !HubState.running) break
            val host = hosts[hostIdx % hosts.size]
            hostIdx++
            try {
                connecting = true
                active = false
                statusText = "Conectando túnel público..."
                val jsch = JSch()
                val user = if (cfg.remoteToken.isNotBlank()) cfg.remoteToken else "free"
                val session = jsch.getSession(user, host, 443)
                session.setPassword("")
                session.setConfig(Properties().apply {
                    put("StrictHostKeyChecking", "no")
                    put("PreferredAuthentications", "password,keyboard-interactive,none")
                })
                session.serverAliveInterval = 25_000
                session.serverAliveCountMax = 3
                session.connect(15_000)
                webSession = session

                session.setPortForwardingR(0, "127.0.0.1", cfg.port)
                val ch = session.openChannel("shell") as ChannelShell
                ch.setPty(false)
                val ins = ch.inputStream
                ch.connect(10_000)

                val url = waitForRegex(ins, httpsRe, 10_000)
                if (url != null) {
                    publicUrl = url
                    active = true
                    connecting = false
                    statusText = "Online fora da rede local"
                } else {
                    throw IllegalStateException("Não foi possível obter o link do túnel")
                }

                while (wantRun.get() && session.isConnected && HubState.running) {
                    val fresh = HubConfig(appCtx)
                    if (!fresh.remoteEnabled || fresh.remoteMode != "tunnel") break
                    Thread.sleep(1500)
                }
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                active = false
                publicUrl = null
                statusText = "Reconectando túnel: " + (e.message?.take(48) ?: "sem conexão")
            } finally {
                try { webSession?.disconnect() } catch (_: Exception) {}
                webSession = null
            }
            if (wantRun.get()) {
                try { Thread.sleep(4000) } catch (_: InterruptedException) { break }
            }
        }
    }

    private fun syncMcTunnel(cfg: HubConfig) {
        if (!wantRun.get() || cfg.remoteMode != "tunnel" || !cfg.remoteMcTunnel) {
            try { mcSession?.disconnect() } catch (_: Exception) {}
            mcSession = null
            mcWorker?.interrupt()
            mcWorker = null
            if (cfg.remoteMode == "tunnel") publicMcAddr = null
            return
        }
        if (mcWorker?.isAlive == true) return
        mcWorker = Thread({
            while (wantRun.get() && !Thread.currentThread().isInterrupted) {
                val c = HubConfig(appCtx)
                if (!c.remoteEnabled || c.remoteMode != "tunnel" || !c.remoteMcTunnel || !HubState.running) break
                val mcPort = Mc.props().optString("server-port", "25565").toIntOrNull() ?: 25565
                try {
                    val jsch = JSch()
                    val user = if (c.remoteToken.isNotBlank()) "${c.remoteToken}+tcp" else "tcp"
                    val session = jsch.getSession(user, "free.pinggy.io", 443)
                    session.setPassword("")
                    session.setConfig(Properties().apply {
                        put("StrictHostKeyChecking", "no")
                        put("PreferredAuthentications", "password,keyboard-interactive,none")
                    })
                    session.serverAliveInterval = 25_000
                    session.serverAliveCountMax = 3
                    session.connect(15_000)
                    mcSession = session
                    session.setPortForwardingR(0, "127.0.0.1", mcPort)

                    val ch = session.openChannel("shell") as ChannelShell
                    ch.setPty(false)
                    val ins = ch.inputStream
                    ch.connect(10_000)

                    val addr = waitForRegex(ins, tcpRe, 10_000)
                    if (addr != null) publicMcAddr = addr

                    while (wantRun.get() && session.isConnected && HubState.running) {
                        val fresh = HubConfig(appCtx)
                        if (!fresh.remoteEnabled || !fresh.remoteMcTunnel || fresh.remoteMode != "tunnel") break
                        Thread.sleep(1500)
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    publicMcAddr = null
                } finally {
                    try { mcSession?.disconnect() } catch (_: Exception) {}
                    mcSession = null
                }
                if (wantRun.get()) {
                    try { Thread.sleep(5000) } catch (_: InterruptedException) { break }
                }
            }
            publicMcAddr = null
        }, "CellHost-RemoteMC").apply {
            isDaemon = true
            start()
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
                val clean = String(buf, 0, n, Charsets.UTF_8).replace(ansiRe, "")
                acc.append(clean)
                val m = pattern.matcher(acc.toString())
                if (m.find()) return m.group(1)
            }
            Thread.sleep(120)
        }
        val m = pattern.matcher(acc.toString())
        return if (m.find()) m.group(1) else null
    }

    // ---------- UPnP IGD (Roteador Wi-Fi) ----------
    private fun runUpnpLoop() {
        while (wantRun.get() && !Thread.currentThread().isInterrupted) {
            val cfg = HubConfig(appCtx)
            if (!cfg.remoteEnabled || cfg.remoteMode != "upnp" || !HubState.running) break
            try {
                connecting = true
                statusText = "Configurando porta no roteador (UPnP)..."
                val loc = discoverIgdLocation() ?: throw IllegalStateException("Roteador sem UPnP ativo")
                val (ctrl, svc) = fetchControlUrl(loc) ?: throw IllegalStateException("Serviço WAN UPnP não encontrado")
                upnpControlUrl = ctrl
                upnpServiceType = svc

                val localIp = SystemStats.localIp()
                addUpnpMapping(ctrl, svc, cfg.port, "TCP", localIp, "CellHost Web")
                synchronized(mappedPorts) {
                    mappedPorts.clear()
                    mappedPorts.add(cfg.port to "TCP")
                }

                val mcPort = Mc.props().optString("server-port", "25565").toIntOrNull() ?: 25565
                if (cfg.remoteMcTunnel || Mc.installedVersion() != null) {
                    runCatching {
                        addUpnpMapping(ctrl, svc, mcPort, "TCP", localIp, "CellHost MC Java")
                        synchronized(mappedPorts) { mappedPorts.add(mcPort to "TCP") }
                    }
                    publicMcAddr = null
                }
                if (Bedrock.installedVersion() != null) {
                    val bedrockPort = Bedrock.port()
                    runCatching {
                        // RakNet (UDP), sinalização NetherNet (TCP) e dados do NetherNet (UDP).
                        for ((port, proto) in listOf(bedrockPort to "UDP", bedrockPort to "TCP", (bedrockPort + 1000) to "UDP")) {
                            addUpnpMapping(ctrl, svc, port, proto, localIp, "CellHost MC Bedrock")
                            synchronized(mappedPorts) { mappedPorts.add(port to proto) }
                        }
                    }
                }

                val routerWanIp = getUpnpExternalIp(ctrl, svc)
                val internetIp = fetchPublicIp() ?: routerWanIp
                externalIp = internetIp
                val isPrivateWan = routerWanIp == null || isPrivateOrCgnat(routerWanIp) || (internetIp != null && routerWanIp != internetIp)
                cgnatWarning = isPrivateWan

                if (internetIp != null) {
                    publicUrl = "http://$internetIp:${cfg.port}"
                    if (cfg.remoteMcTunnel || Mc.installedVersion() != null) {
                        publicMcAddr = "$internetIp:$mcPort"
                    }
                    active = true
                    connecting = false
                    statusText = if (cgnatWarning) {
                        "Porta aberta no roteador, mas operadora parece usar CGNAT — use o modo Túnel Público"
                    } else {
                        "Porta aberta via UPnP no roteador"
                    }
                } else {
                    throw IllegalStateException("Sem IP público detectado")
                }

                // Renova lease UPnP a cada 10 minutos
                for (i in 0 until 300) {
                    if (!wantRun.get() || !HubState.running) break
                    val fresh = HubConfig(appCtx)
                    if (!fresh.remoteEnabled || fresh.remoteMode != "upnp") break
                    Thread.sleep(2000)
                }
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                active = false
                connecting = false
                publicUrl = null
                publicMcAddr = null
                statusText = (e.message ?: "UPnP indisponível") + " (tente o modo Túnel Público)"
                try { Thread.sleep(8000) } catch (_: InterruptedException) { break }
            }
        }
    }

    private fun discoverIgdLocation(): String? {
        val query = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\n" +
                "ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        val sock = DatagramSocket()
        sock.soTimeout = 2500
        return try {
            val addr = InetAddress.getByName("239.255.255.250")
            sock.send(DatagramPacket(query, query.size, addr, 1900))
            val buf = ByteArray(2048)
            val pkt = DatagramPacket(buf, buf.size)
            sock.receive(pkt)
            val resp = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
            val m = Regex("(?im)^LOCATION:\\s*(\\S+)").find(resp)
            m?.groupValues?.get(1)
        } catch (_: Exception) {
            null
        } finally {
            sock.close()
        }
    }

    private fun fetchControlUrl(location: String): Pair<String, String>? {
        val c = (URL(location).openConnection() as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 3000
        }
        val xml = c.inputStream.bufferedReader().use { it.readText() }
        val svcMatch = Regex(
            "<serviceType>\\s*(urn:schemas-upnp-org:service:WAN(?:IP|PPP)Connection:[0-9]+)\\s*</serviceType>.*?<controlURL>\\s*([^<]+)\\s*</controlURL>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(xml) ?: return null
        val svcType = svcMatch.groupValues[1].trim()
        val relCtrl = svcMatch.groupValues[2].trim()
        val fullCtrl = URL(URL(location), relCtrl).toString()
        return fullCtrl to svcType
    }

    private fun soapCall(ctrl: String, svc: String, action: String, innerXml: String): String {
        val body = """<?xml version="1.0"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$action xmlns:u="$svc">$innerXml</u:$action>
  </s:Body>
</s:Envelope>"""
        val c = (URL(ctrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = 4000
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", "\"$svc#$action\"")
        }
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val stream = if (c.responseCode < 400) c.inputStream else (c.errorStream ?: c.inputStream)
        val out = ByteArrayOutputStream()
        stream.use { it.copyTo(out) }
        val resp = out.toString("UTF-8")
        if (c.responseCode >= 400) throw IllegalStateException("UPnP HTTP ${c.responseCode}")
        return resp
    }

    private fun addUpnpMapping(ctrl: String, svc: String, port: Int, proto: String, internalIp: String, desc: String) {
        soapCall(
            ctrl, svc, "AddPortMapping",
            "<NewRemoteHost></NewRemoteHost>" +
                "<NewExternalPort>$port</NewExternalPort>" +
                "<NewProtocol>$proto</NewProtocol>" +
                "<NewInternalPort>$port</NewInternalPort>" +
                "<NewInternalClient>$internalIp</NewInternalClient>" +
                "<NewEnabled>1</NewEnabled>" +
                "<NewPortMappingDescription>$desc</NewPortMappingDescription>" +
                "<NewLeaseDuration>3600</NewLeaseDuration>"
        )
    }

    private fun getUpnpExternalIp(ctrl: String, svc: String): String? = runCatching {
        val xml = soapCall(ctrl, svc, "GetExternalIPAddress", "")
        Regex("<NewExternalIPAddress>\\s*([^<]+)\\s*</NewExternalIPAddress>").find(xml)?.groupValues?.get(1)?.trim()
    }.getOrNull()

    private fun cleanupUpnpMappings() {
        val ctrl = upnpControlUrl ?: return
        val svc = upnpServiceType ?: return
        val copy = synchronized(mappedPorts) {
            val l = ArrayList(mappedPorts)
            mappedPorts.clear()
            l
        }
        if (copy.isEmpty()) return
        Thread {
            copy.forEach { (port, proto) ->
                runCatching {
                    soapCall(
                        ctrl, svc, "DeletePortMapping",
                        "<NewRemoteHost></NewRemoteHost><NewExternalPort>$port</NewExternalPort><NewProtocol>$proto</NewProtocol>"
                    )
                }
            }
        }.start()
        upnpControlUrl = null
        upnpServiceType = null
    }

    private fun fetchPublicIp(): String? = runCatching {
        val c = (URL("https://api.ipify.org").openConnection() as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 3000
        }
        c.inputStream.bufferedReader().use { it.readText().trim() }.takeIf { it.isNotEmpty() && it.length <= 45 }
    }.getOrNull()

    private fun isPrivateOrCgnat(ip: String): Boolean {
        val parts = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        val (a, b) = parts[0] to parts[1]
        return a == 10 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 100 && b in 64..127)
    }
}
