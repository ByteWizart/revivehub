package app.reviva.hub

import android.content.Context
import java.security.SecureRandom

/** Configuração salva no aparelho: limites de recursos, modo, porta e PIN do painel. */
class HubConfig(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("hub", Context.MODE_PRIVATE)
    private val totalMb = SystemStats.totalRamMb(ctx)
    private val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    val port: Int get() = p.getInt("port", 8080)

    var ramMb: Int
        get() { val v = p.getInt("ramMb", 0); return if (v <= 0) (totalMb / 2 / 256 * 256).coerceAtLeast(256) else v }
        set(v) = p.edit().putInt("ramMb", v).apply()

    var cores: Int
        get() { val v = p.getInt("cores", 0); return if (v <= 0) (maxCores / 2).coerceAtLeast(1) else v }
        set(v) = p.edit().putInt("cores", v).apply()

    /** "eco", "balanced" ou "max" */
    var mode: String
        get() = p.getString("mode", "balanced") ?: "balanced"
        set(v) = p.edit().putString("mode", v).apply()

    var tempLimitC: Int
        get() = p.getInt("tempLimitC", 45)
        set(v) = p.edit().putInt("tempLimitC", v).apply()

    var autoStartHub: Boolean
        get() = p.getBoolean("autoStartHub", false)
        set(v) = p.edit().putBoolean("autoStartHub", v).apply()

    var mcAutoStart: Boolean
        get() = p.getBoolean("mcAutoStart", false)
        set(v) = p.edit().putBoolean("mcAutoStart", v).apply()

    var filesEnabled: Boolean
        get() = p.getBoolean("filesEnabled", true)
        set(v) = p.edit().putBoolean("filesEnabled", v).apply()

    val pin: String
        get() {
            var s = p.getString("pin", null)
            if (s == null) {
                s = String.format("%06d", SecureRandom().nextInt(1000000))
                p.edit().putString("pin", s).apply()
            }
            return s
        }

    var aiApi: Boolean
        get() = p.getBoolean("aiApi", false)
        set(v) = p.edit().putBoolean("aiApi", v).apply()

    val aiKey: String
        get() {
            var s = p.getString("aiKey", null)
            if (s == null) {
                s = newAiKey()
            }
            return s
        }

    fun newAiKey(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        val s = "rv-" + bytes.joinToString("") { "%02x".format(it) }
        p.edit().putString("aiKey", s).apply()
        return s
    }
}
