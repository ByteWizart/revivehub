package app.reviva.hub

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity() {
    private val ink = 0xFF15171A.toInt()
    private val bone = 0xFFEDEAE3.toInt()
    private val card = 0xFFF7F5F0.toInt()
    private val muted = 0xFF565B62.toInt()
    private val orange = 0xFFFF5A1F.toInt()
    private val h = Handler(Looper.getMainLooper())
    private lateinit var cfg: HubConfig
    private lateinit var pill: TextView
    private lateinit var urlTv: TextView
    private lateinit var pinTv: TextView
    private lateinit var toggle: Button
    private lateinit var monTv: TextView
    private lateinit var pathTv: TextView
    private lateinit var mcTv: TextView
    private lateinit var aiTv: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun gb(mb: Int) = String.format(Locale.getDefault(), "%.1f GB", mb / 1024.0)

    private fun tv(t: String, sp: Float, color: Int, bold: Boolean = false, mono: Boolean = false) = TextView(this).apply {
        text = t
        textSize = sp
        setTextColor(color)
        typeface = Typeface.create(if (mono) Typeface.MONOSPACE else Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun box(bg: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(18))
        background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(20).toFloat() }
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun btn(t: String, bg: Int, fg: Int) = Button(this).apply {
        text = t
        setAllCaps(false)
        setTextColor(fg)
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(12).toFloat() }
        stateListAnimator = null
        minHeight = dp(48)
    }

    private fun seek(bar: SeekBar, change: (Int) -> Unit, done: (Int) -> Unit) {
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) change(p) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) { done(s.progress) }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = HubConfig(this)
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf("android.permission.WRITE_EXTERNAL_STORAGE"), 1)
        val total = SystemStats.totalRamMb(this)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }

        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv("Reviva", 30f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        pill = tv("Parado", 14f, muted, true)
        head.addView(pill)
        col.addView(head)

        val plate = box(ink)
        val soft = 0xFFB9BDC4.toInt()
        plate.addView(tv("Painel na rede local", 14f, soft))
        urlTv = tv("", 18f, bone, true, true)
        plate.addView(urlTv, lp(8))
        val pinRow = LinearLayout(this).apply { gravity = Gravity.BOTTOM }
        pinRow.addView(tv("PIN  ", 14f, soft))
        pinTv = tv(cfg.pin, 30f, orange, true, true)
        pinRow.addView(pinTv)
        plate.addView(pinRow, lp(12))
        toggle = btn("Iniciar hub", orange, ink)
        toggle.setOnClickListener { toggleHub() }
        plate.addView(toggle, lp(16))
        col.addView(plate, lp(20))

        val res = box(card)
        res.addView(tv("Recursos", 17f, ink, true))
        val ramTv = tv("", 15f, ink)
        res.addView(ramTv, lp(14))
        val ramBar = SeekBar(this).apply {
            max = (total / 256 - 1).coerceAtLeast(1)
            progress = (cfg.ramMb / 256 - 1).coerceIn(0, max)
        }
        fun ramLabel(p: Int) { ramTv.text = "Memória para servidores: " + gb((p + 1) * 256) + " de " + gb(total) }
        ramLabel(ramBar.progress)
        seek(ramBar, { ramLabel(it) }, { cfg.ramMb = (it + 1) * 256 })
        res.addView(ramBar, lp(4))

        val coresTv = tv("", 15f, ink)
        res.addView(coresTv, lp(14))
        val coresBar = SeekBar(this).apply {
            max = cores - 1
            progress = (cfg.cores - 1).coerceIn(0, max)
        }
        fun coresLabel(p: Int) { coresTv.text = "Núcleos: " + (p + 1) + " de " + cores }
        coresLabel(coresBar.progress)
        seek(coresBar, { coresLabel(it) }, { cfg.cores = it + 1 })
        res.addView(coresBar, lp(4))

        res.addView(tv("Modo", 15f, ink), lp(14))
        val rg = RadioGroup(this)
        val modes = listOf("eco" to "Econômico", "balanced" to "Equilibrado", "max" to "Máximo")
        var current = 0
        modes.forEachIndexed { i, (k, n) ->
            val rb = RadioButton(this).apply { text = n; tag = k; id = View.generateViewId() }
            rg.addView(rb)
            if (k == cfg.mode) current = i
        }
        rg.check(rg.getChildAt(current).id)
        rg.setOnCheckedChangeListener { g, id -> cfg.mode = g.findViewById<RadioButton>(id).tag as String }
        res.addView(rg, lp(2))
        res.addView(tv("GPU: sem root o Android não permite limitar. A IA poderá usar a GPU nos aparelhos compatíveis.", 13f, muted), lp(12))
        col.addView(res, lp(20))

        val mon = box(card)
        mon.addView(tv("Monitor", 17f, ink, true))
        monTv = tv("", 15f, ink)
        mon.addView(monTv, lp(8))
        col.addView(mon, lp(16))

        val mods = box(card)
        mods.addView(tv("Servidores", 17f, ink, true))
        Modules.all.forEach {
            if (it.id == "minecraft") { mcTv = tv("", 15f, ink, true); mods.addView(mcTv, lp(10)) }
            else if (it.id == "ai") { aiTv = tv("", 15f, ink, true); mods.addView(aiTv, lp(10)) }
            else if (it.available) mods.addView(tv(it.name + "  ·  ativo", 15f, ink, true), lp(10))
            else mods.addView(tv(it.name + "  ·  etapa " + it.stage + ", em breve", 15f, muted), lp(10))
        }
        pathTv = tv("", 13f, muted)
        mods.addView(pathTv, lp(10))
        col.addView(mods, lp(16))

        val opt = btn("Permitir uso contínuo (bateria)", ink, bone)
        opt.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 23) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                }
            }
        }
        col.addView(opt, lp(16))

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bone)
            addView(col)
        })
    }

    private fun toggleHub() {
        val i = Intent(this, HubService::class.java)
        if (HubState.running) stopService(i)
        else if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
        else startService(i)
    }

    private val tick = object : Runnable {
        override fun run() {
            val on = HubState.running
            pill.text = if (HubState.paused) "Pausado (calor)" else if (on) "No ar" else "Parado"
            pill.setTextColor(if (on && !HubState.paused) 0xFF1B6B3A.toInt() else muted)
            urlTv.text = HubState.error ?: if (on) "http://" + SystemStats.localIp() + ":" + cfg.port else "Hub parado"
            toggle.text = if (on) "Parar hub" else "Iniciar hub"
            pathTv.text = "Pasta de arquivos: " + FileStore(this@MainActivity).root.path
            mcTv.text = "Minecraft  ·  " + (if (on) Mc.label() else "hub parado")
            aiTv.text = "IA local  ·  " + (if (on) Ai.label() else "hub parado")
            val b = SystemStats.battery(this@MainActivity)
            monTv.text = "Bateria " + b.level + "% · " + b.tempC + " °C" + (if (b.charging) " · carregando" else "") +
                "\nRAM livre: " + SystemStats.availRamMb(this@MainActivity) + " MB · CPU do hub: " + SystemStats.hubCpuPercent() + "%" +
                "\nPausa automática acima de " + cfg.tempLimitC + " °C"
            h.postDelayed(this, 2000)
        }
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
}
