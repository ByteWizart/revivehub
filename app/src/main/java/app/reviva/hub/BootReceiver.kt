package app.reviva.hub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Liga o hub sozinho quando o celular reinicia (se a opção estiver marcada no painel). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!HubConfig(c).autoStartHub) return
        val s = Intent(c, HubService::class.java)
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s) else c.startService(s)
    }
}
