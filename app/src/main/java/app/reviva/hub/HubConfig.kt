package app.reviva.hub

import android.content.Context
import java.security.SecureRandom

/** Configuração salva no aparelho: limites de recursos, modo, porta e PIN do painel. */
class HubConfig(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("hub", Context.MODE_PRIVATE)
    private val totalMb = SystemStats.totalRamMb(ctx)
    private val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    var port: Int
        get() = p.getInt("port", 8080)
        set(v) = p.edit().putInt("port", v.coerceIn(1024, 65535)).apply()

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

    var minBatteryPct: Int
        get() = p.getInt("minBatteryPct", 0)
        set(v) = p.edit().putInt("minBatteryPct", v.coerceIn(0, 50)).apply()

    var keepAwake: Boolean
        get() = p.getBoolean("keepAwake", true)
        set(v) = p.edit().putBoolean("keepAwake", v).apply()

    var autoStartHub: Boolean
        get() = p.getBoolean("autoStartHub", false)
        set(v) = p.edit().putBoolean("autoStartHub", v).apply()

    var mcAutoStart: Boolean
        get() = p.getBoolean("mcAutoStart", false)
        set(v) = p.edit().putBoolean("mcAutoStart", v).apply()

    /** Edição escolhida na aba Minecraft: "java" ou "bedrock". Só uma roda por vez. */
    var mcEdition: String
        get() = p.getString("mcEdition", "java") ?: "java"
        set(v) = p.edit().putString("mcEdition", if (v == "bedrock") "bedrock" else "java").apply()

    var aiAutoStart: Boolean
        get() = p.getBoolean("aiAutoStart", false)
        set(v) = p.edit().putBoolean("aiAutoStart", v).apply()

    var filesEnabled: Boolean
        get() = p.getBoolean("filesEnabled", true)
        set(v) = p.edit().putBoolean("filesEnabled", v).apply()

    val pin: String
        get() {
            var s = p.getString("pin", null)
            if (s == null) {
                s = newPin()
            }
            return s
        }

    fun newPin(): String {
        val s = String.format("%06d", SecureRandom().nextInt(1000000))
        p.edit().putString("pin", s).apply()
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

    var remoteEnabled: Boolean
        get() = p.getBoolean("remoteEnabled", false)
        set(v) = p.edit().putBoolean("remoteEnabled", v).apply()

    /** "tunnel" (Pinggy HTTPS/TCP) ou "upnp" (roteador UPnP IGD) */
    var remoteMode: String
        get() = p.getString("remoteMode", "tunnel") ?: "tunnel"
        set(v) = p.edit().putString("remoteMode", if (v == "upnp") "upnp" else "tunnel").apply()

    var remoteToken: String
        get() = p.getString("remoteToken", "") ?: ""
        set(v) = p.edit().putString("remoteToken", v.trim()).apply()

    var remoteMcTunnel: Boolean
        get() = p.getBoolean("remoteMcTunnel", false)
        set(v) = p.edit().putBoolean("remoteMcTunnel", v).apply()
}
