package app.reviva.hub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Rede de celulares. Um celular é o "principal" (roda o proxy Velocity e recebe os jogadores);
 * os outros são "ajudantes" (cada um roda o seu Paper). Os jogadores entram pelo principal e passam
 * de um servidor para outro com /server nome. A carga é dividida por servidor, não dentro de um mesmo mundo.
 */
object Cluster {
    const val LOCAL_PORT = 25566
    private lateinit var ctx: Context
    private fun prefs() = ctx.getSharedPreferences("cluster", Context.MODE_PRIVATE)
    private var lastProbe = 0L

    fun init(c: Context) { ctx = c.applicationContext }

    val role: String get() = if (::ctx.isInitialized) prefs().getString("role", "none") ?: "none" else "none"
    private fun secret() = prefs().getString("secret", "") ?: ""
    private fun workers(): JSONArray = try { JSONArray(prefs().getString("workers", "[]")) } catch (_: Exception) { JSONArray() }
    private fun saveWorkers(a: JSONArray) = prefs().edit().putString("workers", a.toString()).apply()

    private fun newSecret(): String {
        val b = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { String.format("%02x", it) }
    }

    /** Servidores que o proxy conhece: este celular (se tiver Paper instalado) e os ajudantes. */
    fun backends(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        if (Mc.installedVersion() != null) out.add(Pair("principal", "127.0.0.1:$LOCAL_PORT"))
        val w = workers()
        for (i in 0 until w.length()) { val o = w.getJSONObject(i); out.add(Pair(o.getString("name"), o.getString("ip") + ":" + o.getInt("port"))) }
        return out
    }

    fun boot() {
        if (role == "proxy" && Proxy.installed()) startProxy()
    }

    fun enableProxy() {
        if (role == "worker") throw Exception("saia da rede de outro celular antes")
        var s = secret()
        if (s.isEmpty()) s = newSecret()
        prefs().edit().putString("role", "proxy").putString("secret", s).apply()
        if (Mc.installedVersion() != null) { Mc.setVelocity(true, s); Mc.setPort(LOCAL_PORT) }
        if (!Proxy.installed()) Proxy.install()
    }

    fun disable() {
        val was = role
        Proxy.stop()
        prefs().edit().putString("role", "none").remove("proxyAddr").apply()
        if (Mc.installedVersion() != null) {
            Mc.setVelocity(false, "")
            if (was == "proxy") Mc.setPort(25565)
        }
    }

    fun startProxy() {
        if (role != "proxy") throw Exception("este celular não é o principal")
        if (Proxy.state == McState.NOT_INSTALLED) { Proxy.install(); return }
        if (Mc.installedVersion() != null && !Mc.active) { Mc.setVelocity(true, secret()); Mc.setPort(LOCAL_PORT) }
        Proxy.start(secret(), backends())
    }

    fun restartProxy() {
        Thread {
            Proxy.stop()
            for (i in 0 until 30) { if (Proxy.state == McState.STOPPED || Proxy.state == McState.ERROR) break; Thread.sleep(1000) }
            startProxy()
        }.start()
    }

    /** No celular principal: um ajudante pediu para entrar. O código é o segredo de encaminhamento. */
    fun acceptJoin(code: String, name: String, ip: String, port: Int): JSONObject {
        if (role != "proxy") throw Exception("este celular não é o principal")
        if (!MessageDigest.isEqual(code.toByteArray(), secret().toByteArray())) throw Exception("código errado")
        val n = name.trim().replace(Regex("[^A-Za-z0-9_-]"), "").take(20)
        if (n.isEmpty() || n == "principal") throw Exception("nome inválido (use letras e números)")
        if (port !in 1024..65535) throw Exception("porta inválida")
        val w = workers(); val out = JSONArray()
        for (i in 0 until w.length()) if (w.getJSONObject(i).getString("name") != n) out.put(w.getJSONObject(i))
        if (out.length() >= 10) throw Exception("limite de 10 ajudantes")
        out.put(JSONObject().put("name", n).put("ip", ip).put("port", port))
        saveWorkers(out)
        if (Proxy.active) restartProxy()
        return JSONObject().put("ok", true).put("name", n)
    }

    fun removeWorker(name: String) {
        val w = workers(); val out = JSONArray()
        for (i in 0 until w.length()) if (w.getJSONObject(i).getString("name") != name) out.put(w.getJSONObject(i))
        saveWorkers(out)
        if (Proxy.active) restartProxy()
    }

    /** No celular ajudante: entra na rede de um celular principal. */
    fun joinAsWorker(addr: String, code: String, name: String) {
        if (role == "proxy") throw Exception("este celular já é o principal")
        if (!Regex("[0-9A-Za-z.-]+(:[0-9]{1,5})?").matches(addr)) throw Exception("endereço inválido (exemplo: 192.168.0.10:8080)")
        if (Mc.installedVersion() == null) throw Exception("instale o servidor Minecraft neste celular primeiro")
        val body = JSONObject().put("code", code.trim()).put("name", name).put("port", Mc.port())
        val c = URL("http://$addr/api/cluster/join").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 6000; c.readTimeout = 8000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val ok = c.responseCode == 200
        val txt = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        c.disconnect()
        if (!ok) throw Exception(try { JSONObject(txt).optString("erro", "falha ao entrar") } catch (_: Exception) { "falha ao entrar" })
        Mc.setVelocity(true, code.trim())
        prefs().edit().putString("role", "worker").putString("secret", code.trim()).putString("proxyAddr", addr).putString("myName", name).apply()
    }

    private fun probe(ip: String, port: Int): Boolean = try { Socket().use { it.connect(InetSocketAddress(ip, port), 700); true } } catch (_: Exception) { false }

    private val up = HashMap<String, Boolean>()

    fun status(): JSONObject {
        val o = JSONObject().put("role", role).put("lanIp", SystemStats.localIp()).put("localPort", LOCAL_PORT)
            .put("mcInstalled", Mc.installedVersion() != null).put("remoteAddr", RemoteAccess.publicMcAddr ?: "")
        if (role == "proxy") {
            o.put("code", secret()).put("proxyPort", Proxy.PORT)
            o.put("proxy", JSONObject().put("state", Proxy.state.name).put("label", Proxy.label()).put("message", Proxy.message).put("installed", Proxy.installed()))
            val now = System.currentTimeMillis()
            val w = workers()
            if (now - lastProbe > 8000) {
                lastProbe = now
                for (i in 0 until w.length()) { val x = w.getJSONObject(i); up[x.getString("name")] = probe(x.getString("ip"), x.getInt("port")) }
            }
            val arr = JSONArray()
            for (i in 0 until w.length()) { val x = w.getJSONObject(i); arr.put(JSONObject().put("name", x.getString("name")).put("ip", x.getString("ip")).put("port", x.getInt("port")).put("up", up[x.getString("name")] ?: false)) }
            o.put("workers", arr)
            o.put("local", JSONObject().put("installed", Mc.installedVersion() != null).put("state", Mc.state.name).put("label", Mc.label()))
        }
        if (role == "worker") o.put("proxyAddr", prefs().getString("proxyAddr", "")).put("myName", prefs().getString("myName", ""))
        return o
    }

    fun handle(method: String, action: String, params: Map<String, List<String>>, body: () -> JSONObject): Pair<Int, JSONObject> = try {
        if (method == "GET") when (action) {
            "status" -> Pair(200, status())
            "log" -> Pair(200, Proxy.logAfter((params["after"]?.firstOrNull() ?: "0").toLongOrNull() ?: 0L))
            else -> Pair(404, JSONObject().put("erro", "não encontrado"))
        } else {
            val b = body()
            when (action) {
                "proxy/enable" -> { enableProxy(); Pair(200, status()) }
                "proxy/start" -> { startProxy(); Pair(200, status()) }
                "proxy/stop" -> { Proxy.stop(); Pair(200, status()) }
                "worker/remove" -> { removeWorker(b.optString("name")); Pair(200, status()) }
                "join" -> { joinAsWorker(b.optString("addr"), b.optString("code"), b.optString("name")); Pair(200, status()) }
                "leave" -> { disable(); Pair(200, status()) }
                else -> Pair(404, JSONObject().put("erro", "não encontrado"))
            }
        }
    } catch (e: Exception) {
        Pair(400, JSONObject().put("erro", e.message ?: "erro"))
    }
}
