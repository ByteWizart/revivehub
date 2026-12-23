package app.reviva.hub

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Guarda o servidor Minecraft no Google Drive (escopo drive.file: o app só enxerga o que ele mesmo criou).
 * Na pasta "CellHost-Servidor": estado.json (qual é a cópia atual), trava.json (quem está hospedando),
 * playit.json (chave do agente) e servidor-N.zip (as cópias).
 */
object CloudSync {
    private const val FOLDER = "CellHost-Servidor"
    private const val API = "https://www.googleapis.com/drive/v3/files"
    private const val LOCK_TTL = 10 * 60_000L
    private val skip = setOf("server.jar", "libraries", "versions", "cache", "logs", "crash-reports", ".paper-remapped")

    private lateinit var ctx: Context
    private val prefs get() = ctx.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    @Volatile var status = ""
    @Volatile var userCode = ""
    @Volatile var verifyUrl = ""
    @Volatile private var access = ""
    @Volatile private var accessUntil = 0L
    @Volatile private var folderId = ""
    @Volatile private var beat: Thread? = null

    fun setup(c: Context) { ctx = c.applicationContext }

    private val clientId get() = prefs.getString("clientId", null) ?: BuildConfig.GOOGLE_CLIENT_ID
    private val clientSecret get() = prefs.getString("clientSecret", null) ?: BuildConfig.GOOGLE_CLIENT_SECRET
    val connected get() = ::ctx.isInitialized && prefs.getString("refresh", null) != null

    private val deviceId: String
        get() = prefs.getString("device", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }

    /** Há mudanças neste celular que ainda não subiram. */
    var dirty: Boolean
        get() = prefs.getBoolean("dirty", false)
        set(v) { prefs.edit().putBoolean("dirty", v).commit() }

    fun statusJson(): JSONObject = JSONObject()
        .put("connected", connected)
        .put("configured", clientId.isNotEmpty() && clientSecret.isNotEmpty())
        .put("status", status)
        .put("userCode", userCode)
        .put("verifyUrl", verifyUrl)
        .put("pending", dirty)

    // ---------- login (fluxo de dispositivo) ----------
    fun connect(id: String, secret: String) {
        if (id.isNotBlank()) prefs.edit().putString("clientId", id.trim()).apply()
        if (secret.isNotBlank()) prefs.edit().putString("clientSecret", secret.trim()).apply()
        if (clientId.isEmpty() || clientSecret.isEmpty()) throw Exception("informe o ID e a chave do cliente OAuth")
        val r = form("https://oauth2.googleapis.com/device/code",
            "client_id" to clientId, "scope" to "https://www.googleapis.com/auth/drive.file")
        val device = r.optString("device_code")
        if (device.isEmpty()) throw Exception("o Google recusou: " + r.optString("error", "confira o ID do cliente"))
        val code = r.getString("user_code")
        userCode = code
        verifyUrl = r.getString("verification_url")
        status = "Abra o link e digite o código"
        val end = System.currentTimeMillis() + r.optLong("expires_in", 1800) * 1000
        var wait = r.optLong("interval", 5) * 1000
        Thread {
            while (System.currentTimeMillis() < end && userCode == code) {
                try {
                    Thread.sleep(wait)
                    val t = form("https://oauth2.googleapis.com/token", "client_id" to clientId,
                        "client_secret" to clientSecret, "device_code" to device,
                        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
                    if (t.has("refresh_token")) {
                        prefs.edit().putString("refresh", t.getString("refresh_token")).apply()
                        userCode = ""; status = "Google Drive conectado"
                        return@Thread
                    }
                    val e = t.optString("error")
                    if (e == "slow_down") wait += 5000
                    else if (e != "authorization_pending") { userCode = ""; status = "Login não concluído: $e"; return@Thread }
                } catch (_: IOException) {
                } catch (e: Exception) { userCode = ""; status = "Falha no login: " + e.message; return@Thread }
            }
            if (userCode == code) { userCode = ""; status = "O código expirou. Tente de novo." }
        }.start()
    }

    fun disconnect() {
        prefs.edit().remove("refresh").remove("rev").apply()
        access = ""; folderId = ""; userCode = ""; status = ""
    }

    @Synchronized
    private fun token(): String {
        if (access.isNotEmpty() && System.currentTimeMillis() < accessUntil) return access
        val refresh = prefs.getString("refresh", null) ?: throw Exception("conecte o Google Drive")
        val r = form("https://oauth2.googleapis.com/token", "client_id" to clientId,
            "client_secret" to clientSecret, "refresh_token" to refresh, "grant_type" to "refresh_token")
        if (!r.has("access_token")) throw Exception("o acesso ao Drive expirou, conecte de novo")
        access = r.getString("access_token")
        accessUntil = System.currentTimeMillis() + (r.optLong("expires_in", 3600) - 120) * 1000
        return access
    }

    // ---------- HTTP ----------
    private fun read(c: HttpURLConnection): String =
        (if (c.responseCode < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""

    private fun form(url: String, vararg fields: Pair<String, String>): JSONObject {
        val body = fields.joinToString("&") { it.first + "=" + URLEncoder.encode(it.second, "UTF-8") }.toByteArray()
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 30000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(body) }
        return JSONObject(read(c).ifBlank { "{}" })
    }

    private fun open(url: String, method: String = "GET"): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 120000
        c.setRequestProperty("Authorization", "Bearer " + token())
        // HttpURLConnection não aceita PATCH; o Google aceita este cabeçalho.
        if (method == "PATCH") { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
        else c.requestMethod = method
        return c
    }

    private fun check(c: HttpURLConnection): String {
        val code = c.responseCode
        val text = read(c)
        if (code >= 400) throw IOException("Drive respondeu HTTP $code")
        return text
    }

    private fun sendJson(url: String, method: String, o: JSONObject): JSONObject {
        val c = open(url, method)
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.outputStream.use { it.write(o.toString().toByteArray()) }
        return JSONObject(check(c).ifBlank { "{}" })
    }

    private fun find(q: String): String? {
        val url = "$API?pageSize=1&orderBy=createdTime&fields=files(id)&q=" + URLEncoder.encode("$q and trashed=false", "UTF-8")
        val a = JSONObject(check(open(url))).getJSONArray("files")
        return if (a.length() > 0) a.getJSONObject(0).getString("id") else null
    }

    private fun folder(): String {
        if (folderId.isEmpty()) folderId = find("name='$FOLDER' and mimeType='application/vnd.google-apps.folder'")
            ?: sendJson("$API?fields=id", "POST", JSONObject().put("name", FOLDER)
                .put("mimeType", "application/vnd.google-apps.folder")).getString("id")
        return folderId
    }

    private fun child(name: String) = find("name='$name' and '" + folder() + "' in parents")

    fun readJson(name: String): JSONObject? {
        val id = child(name) ?: return null
        return JSONObject(check(open("$API/$id?alt=media")).ifBlank { "{}" })
    }

    fun writeJson(name: String, o: JSONObject) {
        val id = child(name) ?: sendJson("$API?fields=id", "POST",
            JSONObject().put("name", name).put("parents", org.json.JSONArray().put(folder()))).getString("id")
        sendJson("https://www.googleapis.com/upload/drive/v3/files/$id?uploadType=media", "PATCH", o)
    }

    private fun upload(f: File, name: String): String {
        val start = open("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id", "POST")
        start.doOutput = true
        start.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        start.outputStream.use {
            it.write(JSONObject().put("name", name).put("parents", org.json.JSONArray().put(folder())).toString().toByteArray())
        }
        check(start)
        val session = start.getHeaderField("Location") ?: throw IOException("o Drive não abriu o envio")
        val c = URL(session).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 120000
        c.requestMethod = "PUT"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/zip")
        c.setFixedLengthStreamingMode(f.length())
        FileInputStream(f).use { input -> c.outputStream.use { out ->
            val buf = ByteArray(65536)
            var done = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                status = "Enviando para o Drive: " + Net.pct(done, f.length())
            }
        } }
        return JSONObject(check(c)).getString("id")
    }

    // ---------- trava: só um celular hospeda por vez ----------
    private fun lockJson(owner: String) = JSONObject().put("owner", owner).put("name", Build.MODEL).put("at", System.currentTimeMillis())

    private fun heldByOther(l: JSONObject?): Boolean =
        l != null && l.optString("owner").let { it.isNotEmpty() && it != deviceId } && System.currentTimeMillis() - l.optLong("at") < LOCK_TTL

    /** Pega a trava e a renova a cada 2 minutos. [onLost] é chamado se outro celular assumir. */
    fun acquire(onLost: () -> Unit) {
        val cur = readJson("trava.json")
        if (heldByOther(cur)) throw Exception("o servidor já está ligado no celular " + cur!!.optString("name"))
        writeJson("trava.json", lockJson(deviceId))
        Thread.sleep(5000)
        if (readJson("trava.json")?.optString("owner") != deviceId) throw Exception("outro celular ligou o servidor agora")
        beat?.interrupt()
        beat = Thread {
            while (true) {
                try { Thread.sleep(120_000) } catch (_: InterruptedException) { return@Thread }
                try {
                    if (heldByOther(readJson("trava.json"))) { onLost(); return@Thread }
                    writeJson("trava.json", lockJson(deviceId))
                } catch (_: Exception) {}
            }
        }.apply { isDaemon = true; start() }
    }

    fun release() {
        beat?.interrupt()
        beat = null
        try {
            if (readJson("trava.json")?.optString("owner") == deviceId) writeJson("trava.json", lockJson(""))
        } catch (_: Exception) {}
    }

    // ---------- cópias ----------
    private fun zipDir(dir: File, out: File) {
        ZipOutputStream(FileOutputStream(out).buffered()).use { z ->
            z.setLevel(3)
            val files = dir.walkTopDown().onEnter { it == dir || !(it.parentFile == dir && it.name in skip) }
            for (f in files) {
                if (!f.isFile || f.name == "session.lock" || f.name.endsWith(".part") || (f.parentFile == dir && f.name in skip)) continue
                z.putNextEntry(ZipEntry(f.relativeTo(dir).path.replace('\\', '/')))
                FileInputStream(f).use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /** Envia a pasta do servidor. A cópia antiga só deixa de valer depois que a nova subiu inteira. */
    @Synchronized
    fun push(dir: File, version: String) {
        if (heldByOther(readJson("trava.json"))) throw Exception("outro celular está hospedando; nada foi enviado")
        val zip = File(ctx.cacheDir, "nuvem-envio.zip")
        try {
            status = "Compactando o servidor..."
            zipDir(dir, zip)
            val old = readJson("estado.json")
            val rev = (old?.optLong("rev") ?: 0L) + 1
            val id = upload(zip, "servidor-$rev.zip")
            writeJson("estado.json", JSONObject().put("rev", rev).put("fileId", id).put("previousId", old?.optString("fileId") ?: "")
                .put("version", version).put("device", Build.MODEL).put("savedAt", System.currentTimeMillis()))
            prefs.edit().putLong("rev", rev).apply()
            // Ficam a cópia nova e a anterior.
            val stale = old?.optString("previousId").orEmpty()
            if (stale.isNotEmpty()) try { check(open("$API/$stale", "DELETE")) } catch (_: Exception) {}
            status = "Salvo no Drive"
        } finally {
            zip.delete()
        }
    }

    /** Baixa a cópia do Drive se ela for mais nova. Devolve a versão do Minecraft e se houve download, ou null se o Drive está vazio. */
    @Synchronized
    fun pull(dir: File, backups: File): Pair<String, Boolean>? {
        status = "Consultando o Drive..."
        val st = readJson("estado.json")
        if (st == null || !st.has("fileId")) { status = "O Drive ainda está vazio"; return null }
        val rev = st.getLong("rev")
        val version = st.getString("version")
        if (rev == prefs.getLong("rev", -1) && File(dir, "server.properties").exists()) { status = "Já está atualizado"; return version to false }
        val zip = File(ctx.cacheDir, "nuvem-baixado.zip")
        val fresh = File(dir.parentFile, ".mc-novo")
        try {
            val c = open("$API/" + st.getString("fileId") + "?alt=media")
            if (c.responseCode >= 400) check(c)
            var done = 0L
            c.inputStream.use { input -> FileOutputStream(zip).use { out ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    status = "Baixando do Drive: " + (done / 1048576) + " MB"
                }
            } }
            fresh.deleteRecursively()
            fresh.mkdirs()
            val base = fresh.canonicalPath + File.separator
            ZipInputStream(FileInputStream(zip).buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val out = File(fresh, e.name)
                    if (!out.canonicalPath.startsWith(base)) throw Exception("cópia inválida no Drive")
                    if (e.isDirectory) { out.mkdirs(); continue }
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { z.copyTo(it) }
                }
            }
            // O que este celular tinha (e não está na nuvem) é guardado antes de ser substituído.
            if (File(dir, "server.properties").exists()) {
                backups.mkdirs()
                zipDir(dir, File(backups, "antes-do-drive-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip"))
                backups.listFiles()?.filter { it.name.startsWith("antes-do-drive-") }
                    ?.sortedByDescending { it.name }?.drop(3)?.forEach { it.delete() }
            }
            for (n in skip) File(dir, n).takeIf { it.exists() }?.renameTo(File(fresh, n))
            val trash = File(dir.parentFile, ".mc-velho")
            trash.deleteRecursively()
            if (dir.exists() && !dir.renameTo(trash)) throw IOException("não foi possível trocar a pasta do servidor")
            if (!fresh.renameTo(dir)) { trash.renameTo(dir); throw IOException("não foi possível trocar a pasta do servidor") }
            trash.deleteRecursively()
            prefs.edit().putLong("rev", rev).apply()
            dirty = false
            status = "Servidor baixado do Drive"
            return version to true
        } finally {
            zip.delete()
            fresh.deleteRecursively()
        }
    }
}
