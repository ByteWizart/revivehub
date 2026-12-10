package app.reviva.hub

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private val ink = 0xFF15171A.toInt()
    private val bone = 0xFFEDEAE3.toInt()
    private val card = 0xFFF7F5F0.toInt()
    private val line = 0xFFD5D0C4.toInt()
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
    private lateinit var filesTv: TextView
    private lateinit var mcTv: TextView
    private lateinit var aiTv: TextView
    private lateinit var aiKeyTv: TextView
    private lateinit var portEt: EditText
    private lateinit var swBoot: Switch
    private lateinit var swWake: Switch
    private lateinit var swFiles: Switch
    private lateinit var swMc: Switch
    private lateinit var swAi: Switch
    private lateinit var swAiApi: Switch
    private lateinit var tempBar: SeekBar
    private lateinit var tempTv: TextView
    private lateinit var batBar: SeekBar
    private lateinit var batTv: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun gb(mb: Int) = String.format(Locale.getDefault(), "%.1f GB", mb / 1024.0)
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun copyText(label: String, value: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        toast("$label copiado")
    }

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

    private fun outlineBtn(t: String, fg: Int, strokeColor: Int) = Button(this).apply {
        text = t
        setAllCaps(false)
        setTextColor(fg)
        textSize = 13f
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = GradientDrawable().apply {
            setColor(0x00000000)
            setStroke(dp(1), strokeColor)
            cornerRadius = dp(10).toFloat()
        }
        stateListAnimator = null
        minHeight = dp(48)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(line)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(6) }
    }

    private fun switchRow(label: String, initial: Boolean, onChange: (Boolean) -> Unit): Switch {
        val sw = Switch(this).apply {
            text = label
            textSize = 14f
            setTextColor(ink)
            isChecked = initial
            minHeight = dp(48)
            setPadding(0, dp(4), 0, dp(4))
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        return sw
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
        val pinRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pinRow.addView(tv("PIN  ", 14f, soft))
        pinTv = tv(cfg.pin, 30f, orange, true, true)
        pinRow.addView(pinTv, LinearLayout.LayoutParams(0, -2, 1f))
        val newPinBtn = outlineBtn("Novo PIN", bone, soft).apply {
            setOnClickListener {
                pinTv.text = cfg.newPin()
                toast("Novo PIN gerado")
            }
        }
        pinRow.addView(newPinBtn)
        plate.addView(pinRow, lp(12))

        toggle = btn("Iniciar hub", orange, ink)
        toggle.setOnClickListener { toggleHub() }
        plate.addView(toggle, lp(14))

        val quickRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val openPanelBtn = outlineBtn("Abrir painel no navegador", bone, soft).apply {
            setOnClickListener {
                if (!HubState.running) toast("Inicie o hub primeiro")
                else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + cfg.port)))
            }
        }
        val copyUrlBtn = outlineBtn("Copiar link", bone, soft).apply {
            setOnClickListener { copyText("Link", "http://" + SystemStats.localIp() + ":" + cfg.port) }
        }
        quickRow.addView(openPanelBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        quickRow.addView(copyUrlBtn)
        plate.addView(quickRow, lp(10))
        col.addView(plate, lp(20))

        val res = box(card)
        res.addView(tv("Recursos e proteção", 17f, ink, true))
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

        tempTv = tv("", 15f, ink)
        res.addView(tempTv, lp(14))
        tempBar = SeekBar(this).apply {
            max = 25
            progress = (cfg.tempLimitC - 35).coerceIn(0, 25)
        }
        fun tempLabel(p: Int) { tempTv.text = "Pausar acima de " + (p + 35) + " °C" }
        tempLabel(tempBar.progress)
        seek(tempBar, { tempLabel(it) }, { cfg.tempLimitC = it + 35 })
        res.addView(tempBar, lp(4))

        batTv = tv("", 15f, ink)
        res.addView(batTv, lp(14))
        batBar = SeekBar(this).apply {
            max = 10
            progress = (cfg.minBatteryPct / 5).coerceIn(0, 10)
        }
        fun batLabel(p: Int) {
            val pct = p * 5
            batTv.text = if (pct == 0) "Pausar por bateria baixa: desativado" else "Pausar se bateria abaixo de $pct% (fora do carregador)"
        }
        batLabel(batBar.progress)
        seek(batBar, { batLabel(it) }, { cfg.minBatteryPct = it * 5 })
        res.addView(batBar, lp(4))

        res.addView(tv("Modo", 15f, ink), lp(14))
        val rg = RadioGroup(this)
        val modes = listOf("eco" to "Econômico", "balanced" to "Equilibrado", "max" to "Máximo")
        var current = 0
        modes.forEachIndexed { i, (k, n) ->
            val rb = RadioButton(this).apply { text = n; tag = k; id = View.generateViewId(); minHeight = dp(48) }
            rg.addView(rb)
            if (k == cfg.mode) current = i
        }
        rg.check(rg.getChildAt(current).id)
        rg.setOnCheckedChangeListener { g, id -> cfg.mode = g.findViewById<RadioButton>(id).tag as String }
        res.addView(rg, lp(2))
        res.addView(tv("GPU: sem root o Android não permite limitar. A IA usa a CPU arm64 nos aparelhos compatíveis.", 13f, muted), lp(10))
        col.addView(res, lp(20))

        val settings = box(card)
        settings.addView(tv("Configurações do hub", 17f, ink, true))
        settings.addView(tv("Porta do painel web (1024–65535)", 14f, muted), lp(12))
        val portRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        portEt = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(cfg.port.toString())
            setTextColor(ink)
            textSize = 15f
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                setStroke(dp(1), ink)
                cornerRadius = dp(10).toFloat()
            }
        }
        val savePortBtn = outlineBtn("Aplicar porta", ink, ink).apply {
            setOnClickListener {
                val p = portEt.text.toString().trim().toIntOrNull()
                if (p == null || p !in 1024..65535) {
                    toast("Use uma porta entre 1024 e 65535")
                } else {
                    cfg.port = p
                    toast(if (HubState.running) "Porta salva. Reinicie o hub para aplicar." else "Porta $p salva")
                }
            }
        }
        portRow.addView(portEt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        portRow.addView(savePortBtn)
        settings.addView(portRow, lp(6))

        settings.addView(divider())
        swBoot = switchRow("Ligar o hub ao reiniciar o celular", cfg.autoStartHub) { cfg.autoStartHub = it }
        swWake = switchRow("Manter CPU e Wi-Fi ativos em segundo plano", cfg.keepAwake) {
            val changed = cfg.keepAwake != it
            cfg.keepAwake = it
            if (changed && HubState.running && swWake.isPressed) toast("Reinicie o hub para aplicar o bloqueio de energia")
        }
        swFiles = switchRow("Servidor de arquivos ligado", cfg.filesEnabled) { cfg.filesEnabled = it }
        swMc = switchRow("Iniciar Minecraft junto com o hub", cfg.mcAutoStart) { cfg.mcAutoStart = it }
        swAi = switchRow("Iniciar IA local junto com o hub", cfg.aiAutoStart) { cfg.aiAutoStart = it }
        swAiApi = switchRow("Ativar API OpenAI local (/v1)", cfg.aiApi) { cfg.aiApi = it }
        settings.addView(swBoot)
        settings.addView(swWake)
        settings.addView(swFiles)
        settings.addView(swMc)
        settings.addView(swAi)
        settings.addView(swAiApi)

        settings.addView(divider())
        settings.addView(tv("Chave da API local (/v1)", 14f, muted), lp(4))
        aiKeyTv = tv(cfg.aiKey, 13f, ink, false, true)
        settings.addView(aiKeyTv, lp(4))
        val keyRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val copyKeyBtn = outlineBtn("Copiar chave", ink, ink).apply {
            setOnClickListener { copyText("Chave da API", cfg.aiKey) }
        }
        val regenKeyBtn = outlineBtn("Nova chave", ink, ink).apply {
            setOnClickListener {
                aiKeyTv.text = cfg.newAiKey()
                toast("Nova chave da API gerada")
            }
        }
        keyRow.addView(copyKeyBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        keyRow.addView(regenKeyBtn, LinearLayout.LayoutParams(0, -2, 1f))
        settings.addView(keyRow, lp(8))
        col.addView(settings, lp(16))

        val mon = box(card)
        mon.addView(tv("Monitor", 17f, ink, true))
        monTv = tv("", 15f, ink)
        mon.addView(monTv, lp(8))
        col.addView(mon, lp(16))

        val mods = box(card)
        mods.addView(tv("Servidores", 17f, ink, true))
        filesTv = tv("", 15f, ink, true)
        mods.addView(filesTv, lp(10))
        mcTv = tv("", 15f, ink, true)
        mods.addView(mcTv, lp(10))
        aiTv = tv("", 15f, ink, true)
        mods.addView(aiTv, lp(10))
        pathTv = tv("", 13f, muted)
        mods.addView(pathTv, lp(10))
        col.addView(mods, lp(16))

        val opt = btn("Permitir uso contínuo (bateria)", ink, bone)
        opt.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 23) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } else {
                    toast("Uso contínuo já está permitido")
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

    private fun syncSettingsFromConfig() {
        swBoot.isChecked = cfg.autoStartHub
        swWake.isChecked = cfg.keepAwake
        swFiles.isChecked = cfg.filesEnabled
        swMc.isChecked = cfg.mcAutoStart
        swAi.isChecked = cfg.aiAutoStart
        swAiApi.isChecked = cfg.aiApi
        aiKeyTv.text = cfg.aiKey
        pinTv.text = cfg.pin
        tempBar.progress = (cfg.tempLimitC - 35).coerceIn(0, 25)
        tempTv.text = "Pausar acima de " + cfg.tempLimitC + " °C"
        batBar.progress = (cfg.minBatteryPct / 5).coerceIn(0, 10)
        batTv.text = if (cfg.minBatteryPct == 0) "Pausar por bateria baixa: desativado" else "Pausar se bateria abaixo de ${cfg.minBatteryPct}% (fora do carregador)"
    }

    private val tick = object : Runnable {
        override fun run() {
            val on = HubState.running
            pill.text = if (HubState.paused) "Pausado" else if (on) "No ar" else "Parado"
            pill.setTextColor(if (on && !HubState.paused) 0xFF1B6B3A.toInt() else muted)
            urlTv.text = HubState.error ?: if (on) "http://" + SystemStats.localIp() + ":" + cfg.port else "Hub parado"
            toggle.text = if (on) "Parar hub" else "Iniciar hub"
            pathTv.text = "Pasta de arquivos: " + FileStore(this@MainActivity).root.path
            filesTv.text = "Arquivos  ·  " + (if (!on) "hub parado" else if (cfg.filesEnabled) "ativo" else "desligado")
            mcTv.text = "Minecraft  ·  " + (if (on) Mc.label() else "hub parado")
            aiTv.text = "IA local  ·  " + (if (on) Ai.label() + (if (cfg.aiApi) " · API /v1 ativa" else "") else "hub parado")
            val b = SystemStats.battery(this@MainActivity)
            val batLimit = if (cfg.minBatteryPct == 0) "desativada" else "${cfg.minBatteryPct}%"
            monTv.text = "Bateria " + b.level + "% · " + b.tempC + " °C" + (if (b.charging) " · carregando" else "") +
                "\nRAM livre: " + SystemStats.availRamMb(this@MainActivity) + " MB · CPU do hub: " + SystemStats.hubCpuPercent() + "%" +
                "\nPausa térmica: " + cfg.tempLimitC + " °C · Bateria mín.: " + batLimit
            h.postDelayed(this, 2000)
        }
    }

    override fun onResume() {
        super.onResume()
        syncSettingsFromConfig()
        h.post(tick)
    }

    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
}
