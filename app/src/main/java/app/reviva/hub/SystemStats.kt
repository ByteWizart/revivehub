package app.reviva.hub

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

data class Battery(val level: Int, val tempC: Double, val charging: Boolean)

object SystemStats {
    private fun memInfo(c: Context): ActivityManager.MemoryInfo {
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi
    }

    fun totalRamMb(c: Context): Int = (memInfo(c).totalMem / 1048576L).toInt()
    fun availRamMb(c: Context): Int = (memInfo(c).availMem / 1048576L).toInt()

    fun battery(c: Context): Battery {
        val i: Intent? = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return Battery(if (level < 0 || scale <= 0) -1 else level * 100 / scale, temp, charging)
    }

    fun localIp(): String {
        try {
            for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in Collections.list(ni.inetAddresses)) {
                    if (a is Inet4Address && a.isSiteLocalAddress) return a.hostAddress ?: "0.0.0.0"
                }
            }
        } catch (_: Exception) {
        }
        return "0.0.0.0"
    }

    private var lastCpu = Process.getElapsedCpuTime()
    private var lastWall = SystemClock.elapsedRealtime()
    private var lastPct = 0

    /** CPU usada só pelo processo do hub, em % do total de núcleos (o /proc/stat é bloqueado no Android 8+). */
    @Synchronized
    fun hubCpuPercent(): Int {
        val cpu = Process.getElapsedCpuTime()
        val wall = SystemClock.elapsedRealtime()
        val dw = wall - lastWall
        if (dw >= 1000) {
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            lastPct = ((cpu - lastCpu) * 100 / (dw * cores)).toInt().coerceIn(0, 100)
            lastCpu = cpu
            lastWall = wall
        }
        return lastPct
    }
}
