package app.reviva.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.util.UUID

/** Loja de módulos: o que está ligado aparece no painel. */
object Modules {
    class Def(val id: String, val name: String, val desc: String, val icon: String, val on: Boolean)

    val defs = listOf(
        Def("mc", "Minecraft", "Servidor Java (Paper) com plugins, backups e todas as configurações.", "cube", true),
        Def("ai", "IA local", "Modelos GGUF no próprio celular, com API compatível com a da OpenAI.", "spark", true),
        Def("site", "Hospedar site", "Publica um site estático da pasta site, numa porta própria da sua rede.", "globe", false),
        Def("cam", "Câmera IP", "Usa a câmera do celular como câmera de vigilância, com imagem ao vivo no painel.", "cam", false),
        Def("net", "Monitor de rede", "Verifica aparelhos e sites, avisa quando caem e liga PCs por Wake-on-LAN.", "pulse", false),
        Def("dl", "Baixador remoto", "Cole um link no painel e o celular baixa direto para a pasta Downloads.", "download", false),
        Def("share", "Compartilhar arquivos", "Gera links temporários para baixar um arquivo sem PIN, na sua rede.", "link", false),
        Def("media", "Mídia", "Toca músicas, vídeos e fotos das suas pastas direto no navegador.", "play", false),
        Def("todo", "Tarefas", "Lista de tarefas compartilhada entre seus aparelhos.", "check", false),
        Def("stats", "Estatísticas", "Gráficos de memória, temperatura, bateria e CPU das últimas 24 horas.", "chart", false),
        Def("speed", "Teste de velocidade", "Mede a velocidade do Wi-Fi entre o seu aparelho e o celular.", "bolt", false),
        Def("find", "Achar meu celular", "Toca o alarme no volume máximo para você encontrar o aparelho.", "bell", false),
        Def("notes", "Notas", "Um bloco de texto compartilhado entre todos os seus aparelhos.", "note", false)
    )

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("modules", Context.MODE_PRIVATE)
    fun enabled(ctx: Context, id: String) = prefs(ctx).getBoolean("m_$id", defs.firstOrNull { it.id == id }?.on ?: false)

    fun set(ctx: Context, id: String, on: Boolean) {
        if (defs.none { it.id == id }) throw Exception("módulo desconhecido")
        prefs(ctx).edit().putBoolean("m_$id", on).apply()
        when (id) {
            "site" -> if (on) SiteHost.start(ctx) else SiteHost.stop()
            "cam" -> if (!on) Cam.stop()
            "net" -> if (on) NetMon.start(ctx) else NetMon.stop()
            "stats" -> if (on) Stats.start(ctx) else Stats.stop()
            "find" -> if (!on) FindPhone.stop(ctx)
        }
    }

    fun list(ctx: Context): JSONArray {
        val a = JSONArray()
        defs.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("desc", it.desc).put("icon", it.icon).put("enabled", enabled(ctx, it.id))) }
        return a
    }

    /** Chamado quando o hub liga. */
    fun boot(ctx: Context) {
        if (enabled(ctx, "site")) SiteHost.start(ctx)
        if (enabled(ctx, "net")) NetMon.start(ctx)
        if (enabled(ctx, "stats")) Stats.start(ctx)
    }

    fun shutdown() {
        SiteHost.stop(); NetMon.stop(); Cam.stop(); Stats.stop()
    }
}

/** Servidor de site estático: serve a pasta "site" dos arquivos compartilhados. */
object SiteHost {
    private var srv: Server? = null
    @Volatile var error = ""

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("modules", Context.MODE_PRIVATE)
    fun port(ctx: Context) = prefs(ctx).getInt("sitePort", 8081)
    fun setPort(ctx: Context, p: Int) {
        if (p !in 1024..65535 || p == HubConfig(ctx).port) throw Exception("porta inválida ou igual à do painel")
        prefs(ctx).edit().putInt("sitePort", p).apply()
        if (running()) start(ctx)
    }
    fun dir(ctx: Context): File = File(FileStore(ctx).root, "site").also { it.mkdirs() }
    fun running() = srv?.isAlive == true

    @Synchronized
    fun start(ctx: Context) {
        stop()
        val d = dir(ctx)
        if (d.listFiles().isNullOrEmpty()) {
            File(d, "index.html").writeText("<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\"><title>Meu site</title>" +
                "<body style=\"font-family:system-ui;max-width:40rem;margin:3rem auto;padding:0 1rem\"><h1>Meu site no CellHost</h1><p>Troque este arquivo (index.html) na pasta <b>site</b> pelo seu.</p></body>")
        }
        try {
            val s = Server(d, port(ctx))
            s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            srv = s
            error = ""
        } catch (e: Exception) {
            error = "não foi possível abrir a porta: " + (e.message ?: "erro")
        }
    }

    @Synchronized
    fun stop() {
        try { srv?.stop() } catch (_: Exception) {}
        srv = null
    }

    private class Server(val root: File, port: Int) : NanoHTTPD(port) {
        private val base = root.canonicalPath
        override fun serve(s: IHTTPSession): Response {
            if (s.method != Method.GET && s.method != Method.HEAD) return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "método não permitido")
            return try {
                val path = URLDecoder.decode(s.uri, "UTF-8")
                var f = File(root, path).canonicalFile
                if (f.path != base && !f.path.startsWith(base + File.separator)) return notFound()
                if (f.isDirectory) f = File(f, "index.html")
                if (!f.isFile) return notFound()
                val r = newFixedLengthResponse(Response.Status.OK, getMimeTypeForFile(f.name), FileInputStream(f), f.length())
                r.addHeader("Cache-Control", "no-cache")
                r
            } catch (e: Exception) {
                notFound()
            }
        }
        private fun notFound() = newFixedLengthResponse(Response.Status.NOT_FOUND, "text/html; charset=utf-8", "<h1>404</h1><p>Página não encontrada.</p>")
    }
}

/** Monitor de rede: verifica alvos a cada 30 s, avisa quando mudam de estado e envia Wake-on-LAN. */
object NetMon {
    private class Res { @Volatile var up: Boolean? = null; @Volatile var ms = -1L; @Volatile var since = 0L; val hist = ArrayDeque<Boolean>() }
    private val results = HashMap<String, Res>()
    private var thread: Thread? = null
    @Volatile private var running = false
    private lateinit var appCtx: Context

    private fun prefs() = appCtx.getSharedPreferences("modules", Context.MODE_PRIVATE)
    private fun targets(): JSONArray = try { JSONArray(prefs().getString("netTargets", "[]")) } catch (_: Exception) { JSONArray() }
    private fun wols(): JSONArray = try { JSONArray(prefs().getString("netWol", "[]")) } catch (_: Exception) { JSONArray() }

    @Synchronized
    fun start(ctx: Context) {
        appCtx = ctx.applicationContext
        if (running) return
        running = true
        thread = Thread({
            while (running) {
                try { checkAll() } catch (_: Exception) {}
                try { Thread.sleep(30_000) } catch (_: InterruptedException) { if (!running) break }
            }
        }, "CellHost-NetMon").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    fun checkNow() { if (::appCtx.isInitialized) Thread { try { checkAll() } catch (_: Exception) {} }.start() }

    private fun checkAll() {
        val ts = targets()
        for (i in 0 until ts.length()) {
            val t = ts.getJSONObject(i)
            val id = t.getString("id")
            val t0 = System.currentTimeMillis()
            val ok = try { probe(t) } catch (_: Exception) { false }
            val ms = System.currentTimeMillis() - t0
            val r = synchronized(results) { results.getOrPut(id) { Res() } }
            val before = r.up
            r.up = ok
            r.ms = if (ok) ms else -1
            if (before != ok) {
                r.since = System.currentTimeMillis()
                if (before != null) alert(t.optString("name"), ok)
            }
            synchronized(r.hist) { r.hist.addLast(ok); while (r.hist.size > 60) r.hist.removeFirst() }
        }
    }

    private fun probe(t: JSONObject): Boolean {
        val host = t.getString("host")
        return when (t.optString("type")) {
            "http" -> {
                val c = URL(host).openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000; c.requestMethod = "GET"
                c.setRequestProperty("User-Agent", Net.UA)
                try { c.responseCode < 500 } finally { c.disconnect() }
            }
            "tcp" -> Socket().use { it.connect(InetSocketAddress(host, t.optInt("port", 80)), 3000); true }
            else -> InetAddress.getByName(host).isReachable(3000)
        }
    }

    private fun alert(name: String, up: Boolean) {
        try {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (android.os.Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("net", "Monitor de rede", NotificationManager.IMPORTANCE_DEFAULT))
            val b = if (android.os.Build.VERSION.SDK_INT >= 26) Notification.Builder(appCtx, "net") else Notification.Builder(appCtx)
            nm.notify(name.hashCode(), b.setContentTitle("Monitor de rede")
                .setContentText(name + if (up) " voltou" else " está fora do ar")
                .setSmallIcon(android.R.drawable.stat_notify_sync).build())
        } catch (_: Exception) {}
    }

    fun status(): JSONObject {
        val arr = JSONArray()
        val ts = if (::appCtx.isInitialized) targets() else JSONArray()
        for (i in 0 until ts.length()) {
            val t = ts.getJSONObject(i)
            val r = synchronized(results) { results[t.getString("id")] }
            val o = JSONObject().put("id", t.getString("id")).put("name", t.optString("name")).put("type", t.optString("type"))
                .put("host", t.optString("host")).put("port", t.optInt("port", 0))
            if (r != null) {
                val h = synchronized(r.hist) { ArrayList(r.hist) }
                o.put("up", r.up ?: JSONObject.NULL).put("ms", r.ms).put("since", r.since)
                    .put("uptime", if (h.isEmpty()) -1 else h.count { it } * 100 / h.size)
                    .put("hist", JSONArray(h))
            }
            arr.put(o)
        }
        return JSONObject().put("targets", arr).put("wol", if (::appCtx.isInitialized) wols() else JSONArray())
    }

    fun add(ctx: Context, name: String, type: String, host: String, port: Int) {
        appCtx = ctx.applicationContext
        val n = name.trim().take(40); val h = host.trim().take(200)
        if (n.isEmpty() || h.isEmpty()) throw Exception("preencha o nome e o endereço")
        if (type !in listOf("ping", "tcp", "http")) throw Exception("tipo inválido")
        if (type == "http" && !(h.startsWith("http://") || h.startsWith("https://"))) throw Exception("o endereço precisa começar com http:// ou https://")
        if (type == "tcp" && port !in 1..65535) throw Exception("porta inválida")
        val ts = targets()
        if (ts.length() >= 50) throw Exception("limite de 50 alvos")
        ts.put(JSONObject().put("id", UUID.randomUUID().toString().take(8)).put("name", n).put("type", type).put("host", h).put("port", port))
        prefs().edit().putString("netTargets", ts.toString()).apply()
        start(ctx)
        checkNow()
    }

    fun remove(id: String) {
        val ts = targets(); val out = JSONArray()
        for (i in 0 until ts.length()) if (ts.getJSONObject(i).getString("id") != id) out.put(ts.getJSONObject(i))
        prefs().edit().putString("netTargets", out.toString()).apply()
        synchronized(results) { results.remove(id) }
    }

    private val macRe = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")

    fun wake(mac: String) {
        if (!macRe.matches(mac)) throw Exception("MAC inválido (use AA:BB:CC:DD:EE:FF)")
        val m = mac.split(':', '-').map { it.toInt(16).toByte() }.toByteArray()
        val pkt = ByteArray(6) { 0xFF.toByte() } + ByteArray(96) { m[it % 6] }
        DatagramSocket().use { s ->
            s.broadcast = true
            for (port in intArrayOf(9, 7)) s.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName("255.255.255.255"), port))
        }
    }

    fun addWol(ctx: Context, name: String, mac: String) {
        appCtx = ctx.applicationContext
        if (!macRe.matches(mac)) throw Exception("MAC inválido (use AA:BB:CC:DD:EE:FF)")
        val w = wols()
        if (w.length() >= 30) throw Exception("limite de 30 aparelhos")
        w.put(JSONObject().put("name", name.trim().take(40).ifEmpty { mac }).put("mac", mac.uppercase().replace('-', ':')))
        prefs().edit().putString("netWol", w.toString()).apply()
    }

    fun removeWol(mac: String) {
        val w = wols(); val out = JSONArray()
        for (i in 0 until w.length()) if (w.getJSONObject(i).getString("mac") != mac) out.put(w.getJSONObject(i))
        prefs().edit().putString("netWol", out.toString()).apply()
    }
}

/** Baixador remoto: o celular baixa links para a pasta Downloads dos arquivos compartilhados. */
object Dl {
    class Item(val id: String, val url: String, var name: String) {
        @Volatile var state = "fila"; @Volatile var done = 0L; @Volatile var total = 0L; @Volatile var error = ""
    }
    private val items = ArrayList<Item>()
    private val slots = java.util.concurrent.Semaphore(2)

    fun list(): JSONArray {
        val a = JSONArray()
        synchronized(items) {
            items.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("state", it.state).put("done", it.done).put("total", it.total).put("error", it.error)) }
        }
        return a
    }

    fun clearFinished() { synchronized(items) { items.removeAll { it.state == "pronto" || it.state == "erro" } } }

    fun add(ctx: Context, url: String) {
        val u = url.trim()
        if (!(u.startsWith("http://") || u.startsWith("https://"))) throw Exception("use um link http:// ou https://")
        val host = URL(u).host ?: throw Exception("link inválido")
        var name = URLDecoder.decode(URL(u).path.substringAfterLast('/'), "UTF-8").replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim()
        if (name.isEmpty() || name == "." || name == "..") name = host.replace('.', '_') + ".bin"
        val it = Item(UUID.randomUUID().toString().take(8), u, name.take(100))
        synchronized(items) {
            if (items.count { x -> x.state == "fila" || x.state == "baixando" } >= 20) throw Exception("fila cheia")
            items.add(it)
        }
        Thread {
            try {
                slots.acquire()
                try {
                    it.state = "baixando"
                    val dir = File(FileStore(ctx).root, "Downloads").also { d -> d.mkdirs() }
                    var dest = File(dir, it.name)
                    var n = 1
                    while (dest.exists()) { dest = File(dir, it.name.substringBeforeLast('.', it.name) + " ($n)" + (if (it.name.contains('.')) "." + it.name.substringAfterLast('.') else "")); n++ }
                    Net.download(u, dest, null) { d, t -> it.done = d; it.total = t }
                    it.done = dest.length(); it.total = it.done; it.name = dest.name
                    it.state = "pronto"
                } finally { slots.release() }
            } catch (e: Exception) {
                it.state = "erro"; it.error = e.message ?: "falha"
            }
        }.start()
    }
}

/** Rotas da API de apps (loja, site, câmera, monitor, baixador e notas). */
object AppsApi {
    private fun err(m: String) = JSONObject().put("erro", m)
    private fun ok() = JSONObject().put("ok", true)

    fun handle(ctx: Context, method: String, action: String, body: () -> JSONObject): Pair<Int, JSONObject> = try {
        route(ctx, method, action, body)
    } catch (e: Exception) {
        Pair(400, err(e.message ?: "erro"))
    }

    private fun route(ctx: Context, method: String, action: String, body: () -> JSONObject): Pair<Int, JSONObject> {
        if (method == "GET") return when (action) {
            "store" -> Pair(200, JSONObject().put("modules", Modules.list(ctx)))
            "site/status" -> Pair(200, JSONObject().put("running", SiteHost.running()).put("port", SiteHost.port(ctx))
                .put("url", "http://" + SystemStats.localIp() + ":" + SiteHost.port(ctx)).put("error", SiteHost.error))
            "cam/status" -> Pair(200, JSONObject().put("running", Cam.running).put("error", Cam.error).put("granted", Cam.granted(ctx))
                .put("rotation", Cam.rotation).put("front", Cam.front).put("fps", Cam.fps).put("size", Cam.sizeText).put("fresh", System.currentTimeMillis() - Cam.lastAt < 3000))
            "net/status" -> Pair(200, NetMon.status())
            "dl/list" -> Pair(200, JSONObject().put("items", Dl.list()))
            "share/list" -> Pair(200, JSONObject().put("links", Share.list(ctx)))
            "stats" -> Pair(200, Stats.data())
            "find/status" -> Pair(200, JSONObject().put("ringing", FindPhone.ringing))
            "todo" -> Pair(200, JSONObject().put("items", try { JSONArray(File(ctx.filesDir, "todo.json").takeIf { it.isFile }?.readText() ?: "[]") } catch (_: Exception) { JSONArray() }))
            "notes" -> Pair(200, JSONObject().put("text", File(ctx.filesDir, "notes.txt").takeIf { it.isFile }?.readText() ?: ""))
            else -> Pair(404, err("não encontrado"))
        }
        if (method != "POST") return Pair(404, err("não encontrado"))
        val b = body()
        return when (action) {
            "store/toggle" -> { Modules.set(ctx, b.optString("id"), b.optBoolean("enabled")); Pair(200, JSONObject().put("modules", Modules.list(ctx))) }
            "site/start" -> { SiteHost.start(ctx); if (SiteHost.error.isNotEmpty()) throw Exception(SiteHost.error); Pair(200, ok()) }
            "site/stop" -> { SiteHost.stop(); Pair(200, ok()) }
            "site/port" -> { SiteHost.setPort(ctx, b.optInt("port")); Pair(200, ok()) }
            "cam/start" -> { Cam.start(ctx, b.optBoolean("front"), when (b.optString("q")) { "high" -> 1280; "mid" -> 960; else -> 640 }); Pair(200, ok()) }
            "cam/stop" -> { Cam.stop(); Pair(200, ok()) }
            "net/add" -> { NetMon.add(ctx, b.optString("name"), b.optString("type"), b.optString("host"), b.optInt("port", 0)); Pair(200, ok()) }
            "net/remove" -> { NetMon.remove(b.optString("id")); Pair(200, ok()) }
            "net/check" -> { NetMon.checkNow(); Pair(200, ok()) }
            "net/wol" -> { NetMon.wake(b.optString("mac")); Pair(200, ok()) }
            "net/wol/add" -> { NetMon.addWol(ctx, b.optString("name"), b.optString("mac")); Pair(200, ok()) }
            "net/wol/remove" -> { NetMon.removeWol(b.optString("mac")); Pair(200, ok()) }
            "dl/add" -> { Dl.add(ctx, b.optString("url")); Pair(200, ok()) }
            "dl/clear" -> { Dl.clearFinished(); Pair(200, ok()) }
            "share/create" -> Pair(200, Share.create(ctx, b.optString("path"), b.optInt("hours", 24)))
            "share/delete" -> { Share.delete(ctx, b.optString("token")); Pair(200, ok()) }
            "find/ring" -> { FindPhone.start(ctx, b.optInt("seconds", 30)); Pair(200, ok()) }
            "find/stop" -> { FindPhone.stop(ctx); Pair(200, ok()) }
            "todo" -> {
                val items = b.optJSONArray("items") ?: JSONArray()
                if (items.length() > 500) throw Exception("limite de 500 tarefas")
                File(ctx.filesDir, "todo.json").writeText(items.toString())
                Pair(200, ok())
            }
            "notes" -> {
                val t = b.optString("text")
                if (t.length > 200_000) throw Exception("texto grande demais")
                File(ctx.filesDir, "notes.txt").writeText(t)
                Pair(200, ok())
            }
            else -> Pair(404, err("não encontrado"))
        }
    }
}
