package app.reviva.hub

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.SecureRandom

/** Links temporários para baixar um arquivo sem PIN (só na rede local). */
object Share {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("modules", Context.MODE_PRIVATE)
    private fun load(ctx: Context): JSONArray = try { JSONArray(prefs(ctx).getString("shares", "[]")) } catch (_: Exception) { JSONArray() }

    private fun live(ctx: Context): JSONArray {
        val now = System.currentTimeMillis()
        val a = load(ctx); val out = JSONArray()
        for (i in 0 until a.length()) if (a.getJSONObject(i).getLong("exp") > now) out.put(a.getJSONObject(i))
        if (out.length() != a.length()) prefs(ctx).edit().putString("shares", out.toString()).apply()
        return out
    }

    fun create(ctx: Context, path: String, hours: Int): JSONObject {
        val f = FileStore(ctx).resolve(path)
        if (f == null || !f.isFile) throw Exception("arquivo não encontrado")
        val a = live(ctx)
        if (a.length() >= 100) throw Exception("limite de 100 links")
        val tok = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { String.format("%02x", it) }
        val o = JSONObject().put("t", tok).put("path", path).put("exp", System.currentTimeMillis() + hours.coerceIn(1, 720) * 3_600_000L)
        a.put(o)
        prefs(ctx).edit().putString("shares", a.toString()).apply()
        return JSONObject().put("token", tok)
    }

    fun list(ctx: Context): JSONArray {
        val a = live(ctx); val out = JSONArray()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.put(JSONObject().put("token", o.getString("t")).put("name", File(o.getString("path")).name).put("exp", o.getLong("exp")))
        }
        return out
    }

    fun delete(ctx: Context, tok: String) {
        val a = live(ctx); val out = JSONArray()
        for (i in 0 until a.length()) if (a.getJSONObject(i).getString("t") != tok) out.put(a.getJSONObject(i))
        prefs(ctx).edit().putString("shares", out.toString()).apply()
    }

    fun file(ctx: Context, tok: String): File? {
        if (!Regex("[0-9a-f]{32}").matches(tok)) return null
        val a = live(ctx)
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.getString("t") == tok) return FileStore(ctx).resolve(o.getString("path"))?.takeIf { it.isFile }
        }
        return null
    }
}

/** Histórico de uso do aparelho: uma amostra por minuto, até 24 horas. */
object Stats {
    private class S(val t: Long, val ram: Int, val temp: Int, val bat: Int, val cpu: Int)
    private val samples = ArrayDeque<S>()
    private var thread: Thread? = null
    @Volatile private var running = false

    @Synchronized
    fun start(ctx: Context) {
        if (running) return
        running = true
        val app = ctx.applicationContext
        thread = Thread({
            while (running) {
                try {
                    val b = SystemStats.battery(app)
                    synchronized(samples) {
                        samples.addLast(S(System.currentTimeMillis(), SystemStats.availRamMb(app), b.tempC.toInt(), b.level, SystemStats.hubCpuPercent()))
                        while (samples.size > 1440) samples.removeFirst()
                    }
                } catch (_: Exception) {}
                try { Thread.sleep(60_000) } catch (_: InterruptedException) { break }
            }
        }, "CellHost-Stats").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() { running = false; thread?.interrupt(); thread = null }

    fun data(): JSONObject {
        val t = JSONArray(); val ram = JSONArray(); val temp = JSONArray(); val bat = JSONArray(); val cpu = JSONArray()
        synchronized(samples) { samples.forEach { t.put(it.t); ram.put(it.ram); temp.put(it.temp); bat.put(it.bat); cpu.put(it.cpu) } }
        return JSONObject().put("t", t).put("ram", ram).put("temp", temp).put("bat", bat).put("cpu", cpu)
    }
}

/** Achar o celular: toca o alarme no volume máximo. */
object FindPhone {
    private var ring: Ringtone? = null
    private var oldVol = -1
    @Volatile var ringing = false
    private var gen = 0

    @Synchronized
    fun start(ctx: Context, seconds: Int) {
        stop(ctx)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        oldVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        val r = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)) ?: throw Exception("sem toque de alarme")
        if (android.os.Build.VERSION.SDK_INT >= 28) r.audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        else @Suppress("DEPRECATION") r.streamType = AudioManager.STREAM_ALARM
        r.play()
        ring = r
        ringing = true
        val my = ++gen
        val app = ctx.applicationContext
        Thread {
            try { Thread.sleep(seconds.coerceIn(5, 300) * 1000L) } catch (_: InterruptedException) {}
            synchronized(this) { if (gen == my) stop(app) }
        }.apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop(ctx: Context) {
        try { ring?.stop() } catch (_: Exception) {}
        ring = null
        if (ringing && oldVol >= 0) try { (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0) } catch (_: Exception) {}
        ringing = false
    }
}

/** Corpo de zeros para o teste de velocidade. */
class ZeroStream(private var left: Long) : InputStream() {
    override fun read(): Int = if (left-- > 0) 0 else -1
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left <= 0) return -1
        val n = minOf(len.toLong(), left).toInt()
        java.util.Arrays.fill(b, off, off + n, 0)
        left -= n
        return n
    }
}
