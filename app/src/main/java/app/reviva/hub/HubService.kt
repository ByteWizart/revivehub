package app.reviva.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import fi.iki.elonen.NanoHTTPD

/** Mantém o hub vivo em segundo plano: servidor do painel, wake lock e proteção contra calor. */
class HubService : Service() {
    private var panel: WebPanel? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val handler = Handler(Looper.getMainLooper())

    private val guard = object : Runnable {
        override fun run() {
            val limit = HubConfig(this@HubService).tempLimitC
            val temp = SystemStats.battery(this@HubService).tempC
            val hot = temp >= limit
            if (hot && !HubState.paused) {
                HubState.paused = true
                notify("Pausado: aparelho quente")
                Mc.pauseForHeat()
                Ai.pauseForHeat()
            } else if (!hot && HubState.paused && temp <= limit - 3) {
                HubState.paused = false
                notify("Hub ativo")
                Mc.resumeAfterHeat()
                Ai.resumeAfterHeat()
            }
            handler.postDelayed(this, 10000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification("Hub ativo"))
        if (panel == null) {
            try {
                val p = WebPanel(this, HubConfig(this))
                p.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                panel = p
                HubState.error = null
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "reviva:hub").also { it.acquire() }
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "reviva:wifi").also { it.acquire() }
                HubState.running = true
                Mc.setup(applicationContext)
                Ai.setup(applicationContext)
                val c = HubConfig(this)
                if (c.mcAutoStart && Mc.installedVersion() != null && Mc.eulaAccepted()) Mc.start()
                handler.post(guard)
            } catch (e: Exception) {
                HubState.error = "Não foi possível abrir a porta: " + (e.message ?: "erro")
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(guard)
        Mc.stop()
        Ai.stop()
        panel?.stop()
        panel = null
        try { wake?.release() } catch (_: Exception) {}
        try { wifi?.release() } catch (_: Exception) {}
        HubState.running = false
        HubState.paused = false
        super.onDestroy()
    }

    private fun notify(text: String) {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, notification(text))
    }

    private fun notification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("hub", "Hub", NotificationManager.IMPORTANCE_LOW))
        }
        val flags = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "hub") else Notification.Builder(this)
        return b.setContentTitle("Reviva")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pi)
            .build()
    }
}
