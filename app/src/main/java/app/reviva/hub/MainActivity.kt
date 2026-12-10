package app.reviva.hub

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Outline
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
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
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
    private val bg = 0xFF0D0F12.toInt()
    private val card = 0xFF161A20.toInt()
    private val hero = 0xFF1B2028.toInt()
    private val heroBorder = 0xFF2E3542.toInt()
    private val line = 0xFF272D37.toInt()
    private val ink = 0xFFF2F4F8.toInt()
    private val darkInk = 0xFF0D0F12.toInt()
    private val muted = 0xFF9BA3B0.toInt()
    private val orange = 0xFFFF5A1F.toInt()
    private val chipBg = 0xFF222730.toInt()
    private val okGreen = 0xFF4ADE80.toInt()
    private val okBg = 0xFF132A1E.toInt()
    private val warnBg = 0xFF2D1B14.toInt()
    private val h = Handler(Looper.getMainLooper())

    private lateinit var cfg: HubConfig
    private lateinit var scroll: ScrollView
    private lateinit var pill: TextView
    private lateinit var urlTv: TextView
    private lateinit var pinTv: TextView
    private lateinit var pinSettingsTv: TextView
    private lateinit var toggle: Button
    private lateinit var optBtn: Button
    private lateinit var batRowTv: TextView
    private lateinit var ramRowTv: TextView
    private lateinit var cpuRowTv: TextView
    private lateinit var protRowTv: TextView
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

    private val tabBtns = ArrayList<Button>()
    private val tabPages = ArrayList<LinearLayout>()
    private var activeTab = 0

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

    private fun box(bgColor: Int, stroke: Int? = line) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(18).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun btn(t: String, bgColor: Int, fg: Int, stroke: Int? = null) = Button(this).apply {
        text = t
        setAllCaps(false)
        setTextColor(fg)
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(12).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }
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
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(8); bottomMargin = dp(6) }
    }

    private fun infoRow(label: String): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val k = tv(label, 14f, muted)
        val v = tv("", 14f, ink, true)
        v.gravity = Gravity.END
        row.addView(k, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(v)
        return row to v
    }

    private fun switchRow(label: String, initial: Boolean, onChange: (Boolean) -> Unit): Switch {
        return Switch(this).apply {
            text = label
            textSize = 14f
            setTextColor(ink)
            isChecked = initial
            minHeight = dp(48)
            setPadding(0, dp(4), 0, dp(4))
            if (Build.VERSION.SDK_INT >= 23) {
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(orange, 0xFF9BA3B0.toInt())
                )
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(0x66FF5A1F, 0xFF2B323D.toInt())
                )
            }
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
    }

    private fun styleSeek(bar: SeekBar) = bar.apply {
        progressTintList = ColorStateList.valueOf(orange)
        thumbTintList = ColorStateList.valueOf(orange)
        progressBackgroundTintList = ColorStateList.valueOf(heroBorder)
    }

    private fun seek(bar: SeekBar, change: (Int) -> Unit, done: (Int) -> Unit) {
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) change(p) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) { done(s.progress) }
        })
    }

    private fun selectTab(idx: Int) {
        activeTab = idx
        tabPages.forEachIndexed { i, page -> page.visibility = if (i == idx) View.VISIBLE else View.GONE }
        tabBtns.forEachIndexed { i, b ->
            val on = i == idx
            b.setTextColor(if (on) darkInk else muted)
            b.background = GradientDrawable().apply {
                setColor(if (on) ink else card)
                if (!on) setStroke(dp(1), line)
                cornerRadius = dp(12).toFloat()
            }
        }
        scroll.scrollTo(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        cfg = HubConfig(this)
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf("android.permission.WRITE_EXTERNAL_STORAGE"), 1)
        val total = SystemStats.totalRamMb(this)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        // Fixed Dark Header with minimalist CellHost phone logo
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(12))
            setBackgroundColor(bg)
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.cellhost_logo_1796935311960)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Logo CellHost"
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, dp(12).toFloat())
                }
            }
        }
        head.addView(logo, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(tv("CellHost", 22f, ink, true))
        titleBox.addView(tv("Servidor local no celular", 12f, muted))
        head.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f))
        pill = tv("Parado", 13f, muted, true).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply { setColor(chipBg); cornerRadius = dp(999).toFloat() }
        }
        head.addView(pill)
        topBar.addView(head)

        // 3-Tab Navigation Bar
        val tabBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        listOf("Painel", "Recursos", "Ajustes").forEachIndexed { idx, label ->
            val b = Button(this).apply {
                text = label
                setAllCaps(false)
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                stateListAnimator = null
                minHeight = dp(48)
                setOnClickListener { selectTab(idx) }
            }
            tabBtns.add(b)
            tabBar.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx < 2) marginEnd = dp(8)
            })
        }
        topBar.addView(tabBar)
        root.addView(topBar)
        root.addView(View(this).apply {
            setBackgroundColor(line)
            layoutParams = LinearLayout.LayoutParams(-1, dp(1))
        })

        // Scrollable tab container
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(28))
        }

        // ---------- TAB 1: PAINEL ----------
        val tabPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val plate = box(hero, heroBorder)
        plate.addView(tv("Painel na rede local", 13f, muted))
        urlTv = tv("", 18f, ink, true, true)
        plate.addView(urlTv, lp(6))
        val pinRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pinRow.addView(tv("PIN  ", 13f, muted))
        pinTv = tv(cfg.pin, 28f, orange, true, true)
        pinRow.addView(pinTv, LinearLayout.LayoutParams(0, -2, 1f))
        pinRow.addView(outlineBtn("Copiar", ink, heroBorder).apply {
            setOnClickListener { copyText("PIN", cfg.pin) }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        pinRow.addView(outlineBtn("Novo PIN", ink, heroBorder).apply {
            setOnClickListener {
                val np = cfg.newPin()
                pinTv.text = np
                pinSettingsTv.text = np
                toast("Novo PIN gerado")
            }
        })
        plate.addView(pinRow, lp(10))

        toggle = btn("Iniciar hub", orange, darkInk)
        toggle.setOnClickListener { toggleHub() }
        plate.addView(toggle, lp(14))

        val quickRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        quickRow.addView(outlineBtn("Abrir no navegador", ink, heroBorder).apply {
            setOnClickListener {
                if (!HubState.running) toast("Inicie o hub primeiro")
                else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + cfg.port)))
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        quickRow.addView(outlineBtn("Copiar link", ink, heroBorder).apply {
            setOnClickListener { copyText("Link", "http://" + SystemStats.localIp() + ":" + cfg.port) }
        })
        plate.addView(quickRow, lp(10))
        tabPanel.addView(plate)

        val mon = box(card)
        mon.addView(tv("Monitor ao vivo", 17f, ink, true))
        val (r1, v1) = infoRow("Bateria e temperatura")
        val (r2, v2) = infoRow("Memória RAM livre")
        val (r3, v3) = infoRow("CPU do hub")
        val (r4, v4) = infoRow("Proteção ativa")
        batRowTv = v1; ramRowTv = v2; cpuRowTv = v3; protRowTv = v4
        mon.addView(r1, lp(8)); mon.addView(divider()); mon.addView(r2)
        mon.addView(divider()); mon.addView(r3); mon.addView(divider()); mon.addView(r4)
        tabPanel.addView(mon, lp(16))

        val mods = box(card)
        mods.addView(tv("Servidores", 17f, ink, true))
        filesTv = tv("", 15f, ink, true)
        mods.addView(filesTv, lp(10))
        mods.addView(divider())
        mcTv = tv("", 15f, ink, true)
        mods.addView(mcTv, lp(4))
        mods.addView(divider())
        aiTv = tv("", 15f, ink, true)
        mods.addView(aiTv, lp(4))
        pathTv = tv("", 13f, muted)
        mods.addView(pathTv, lp(10))
        tabPanel.addView(mods, lp(16))

        optBtn = btn("Permitir uso contínuo (bateria)", card, ink, line)
        optBtn.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 23) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } else {
                    toast("Uso contínuo já está permitido")
                }
            }
        }
        tabPanel.addView(optBtn, lp(16))

        // ---------- TAB 2: RECURSOS ----------
        val tabResources = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val perf = box(card)
        perf.addView(tv("Desempenho dos servidores", 17f, ink, true))
        val ramTv = tv("", 15f, ink)
        perf.addView(ramTv, lp(12))
        val ramBar = styleSeek(SeekBar(this).apply {
            max = (total / 256 - 1).coerceAtLeast(1)
            progress = (cfg.ramMb / 256 - 1).coerceIn(0, max)
        })
        fun ramLabel(p: Int) { ramTv.text = "Memória para servidores: " + gb((p + 1) * 256) + " de " + gb(total) }
        ramLabel(ramBar.progress)
        seek(ramBar, { ramLabel(it) }, { cfg.ramMb = (it + 1) * 256 })
        perf.addView(ramBar, lp(4))

        val coresTv = tv("", 15f, ink)
        perf.addView(coresTv, lp(14))
        val coresBar = styleSeek(SeekBar(this).apply {
            max = cores - 1
            progress = (cfg.cores - 1).coerceIn(0, max)
        })
        fun coresLabel(p: Int) { coresTv.text = "Núcleos: " + (p + 1) + " de " + cores }
        coresLabel(coresBar.progress)
        seek(coresBar, { coresLabel(it) }, { cfg.cores = it + 1 })
        perf.addView(coresBar, lp(4))

        perf.addView(tv("Modo de energia", 15f, ink, true), lp(14))
        val rg = RadioGroup(this)
        val modes = listOf("eco" to "Econômico", "balanced" to "Equilibrado", "max" to "Máximo")
        var current = 0
        modes.forEachIndexed { i, (k, n) ->
            val rb = RadioButton(this).apply {
                text = n
                tag = k
                id = View.generateViewId()
                minHeight = dp(48)
                setTextColor(ink)
                buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(orange, muted)
                )
            }
            rg.addView(rb)
            if (k == cfg.mode) current = i
        }
        rg.check(rg.getChildAt(current).id)
        rg.setOnCheckedChangeListener { g, id -> cfg.mode = g.findViewById<RadioButton>(id).tag as String }
        perf.addView(rg, lp(2))
        tabResources.addView(perf)

        val guardCard = box(card)
        guardCard.addView(tv("Proteção automática", 17f, ink, true))
        tempTv = tv("", 15f, ink)
        guardCard.addView(tempTv, lp(12))
        tempBar = styleSeek(SeekBar(this).apply {
            max = 25
            progress = (cfg.tempLimitC - 35).coerceIn(0, 25)
        })
        fun tempLabel(p: Int) { tempTv.text = "Pausar acima de " + (p + 35) + " °C" }
        tempLabel(tempBar.progress)
        seek(tempBar, { tempLabel(it) }, { cfg.tempLimitC = it + 35 })
        guardCard.addView(tempBar, lp(4))

        batTv = tv("", 15f, ink)
        guardCard.addView(batTv, lp(14))
        batBar = styleSeek(SeekBar(this).apply {
            max = 10
            progress = (cfg.minBatteryPct / 5).coerceIn(0, 10)
        })
        fun batLabel(p: Int) {
            val pct = p * 5
            batTv.text = if (pct == 0) "Pausar por bateria baixa: desativado" else "Pausar se bateria abaixo de $pct% (sem carregador)"
        }
        batLabel(batBar.progress)
        seek(batBar, { batLabel(it) }, { cfg.minBatteryPct = it * 5 })
        guardCard.addView(batBar, lp(4))
        guardCard.addView(tv("GPU: sem root o Android não permite limitar. A IA local usa CPU arm64 nos aparelhos compatíveis.", 13f, muted), lp(12))
        tabResources.addView(guardCard, lp(16))

        // ---------- TAB 3: AJUSTES ----------
        val tabSettings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val netCard = box(card)
        netCard.addView(tv("Rede e acesso", 17f, ink, true))
        netCard.addView(tv("Porta do painel web (1024–65535)", 14f, muted), lp(10))
        val portRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        portEt = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(cfg.port.toString())
            setTextColor(ink)
            setHintTextColor(muted)
            textSize = 15f
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(bg)
                setStroke(dp(1), heroBorder)
                cornerRadius = dp(10).toFloat()
            }
        }
        val savePortBtn = outlineBtn("Aplicar", ink, heroBorder).apply {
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
        netCard.addView(portRow, lp(6))
        netCard.addView(divider())
        netCard.addView(tv("PIN de acesso ao painel", 14f, muted), lp(4))
        pinSettingsTv = tv(cfg.pin, 20f, orange, true, true)
        netCard.addView(pinSettingsTv, lp(4))
        val pinSetRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pinSetRow.addView(outlineBtn("Copiar PIN", ink, heroBorder).apply {
            setOnClickListener { copyText("PIN", cfg.pin) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        pinSetRow.addView(outlineBtn("Gerar novo PIN", ink, heroBorder).apply {
            setOnClickListener {
                val np = cfg.newPin()
                pinTv.text = np
                pinSettingsTv.text = np
                toast("Novo PIN gerado")
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        netCard.addView(pinSetRow, lp(8))
        tabSettings.addView(netCard)

        val bootCard = box(card)
        bootCard.addView(tv("Inicialização e energia", 17f, ink, true))
        swBoot = switchRow("Ligar o hub ao reiniciar o celular", cfg.autoStartHub) { cfg.autoStartHub = it }
        swWake = switchRow("Manter CPU e Wi-Fi ativos em segundo plano", cfg.keepAwake) {
            val changed = cfg.keepAwake != it
            cfg.keepAwake = it
            if (changed && HubState.running && swWake.isPressed) toast("Reinicie o hub para aplicar o bloqueio de energia")
        }
        bootCard.addView(swBoot, lp(8))
        bootCard.addView(divider())
        bootCard.addView(swWake)
        tabSettings.addView(bootCard, lp(16))

        val modCard = box(card)
        modCard.addView(tv("Módulos e API da IA", 17f, ink, true))
        swFiles = switchRow("Servidor de arquivos ligado", cfg.filesEnabled) { cfg.filesEnabled = it }
        swMc = switchRow("Iniciar Minecraft junto com o hub", cfg.mcAutoStart) { cfg.mcAutoStart = it }
        swAi = switchRow("Iniciar IA local junto com o hub", cfg.aiAutoStart) { cfg.aiAutoStart = it }
        swAiApi = switchRow("Ativar API OpenAI local (/v1)", cfg.aiApi) { cfg.aiApi = it }
        modCard.addView(swFiles, lp(8))
        modCard.addView(divider()); modCard.addView(swMc)
        modCard.addView(divider()); modCard.addView(swAi)
        modCard.addView(divider()); modCard.addView(swAiApi)
        modCard.addView(divider())
        modCard.addView(tv("Chave da API local (/v1)", 14f, muted), lp(4))
        aiKeyTv = tv(cfg.aiKey, 13f, ink, false, true)
        modCard.addView(aiKeyTv, lp(4))
        val keyRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        keyRow.addView(outlineBtn("Copiar chave", ink, heroBorder).apply {
            setOnClickListener { copyText("Chave da API", cfg.aiKey) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        keyRow.addView(outlineBtn("Nova chave", ink, heroBorder).apply {
            setOnClickListener {
                aiKeyTv.text = cfg.newAiKey()
                toast("Nova chave da API gerada")
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        modCard.addView(keyRow, lp(8))
        tabSettings.addView(modCard, lp(16))

        tabPages.addAll(listOf(tabPanel, tabResources, tabSettings))
        tabPages.forEach { body.addView(it) }

        scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        selectTab(0)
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
        pinSettingsTv.text = cfg.pin
        tempBar.progress = (cfg.tempLimitC - 35).coerceIn(0, 25)
        tempTv.text = "Pausar acima de " + cfg.tempLimitC + " °C"
        batBar.progress = (cfg.minBatteryPct / 5).coerceIn(0, 10)
        batTv.text = if (cfg.minBatteryPct == 0) "Pausar por bateria baixa: desativado" else "Pausar se bateria abaixo de ${cfg.minBatteryPct}% (sem carregador)"
    }

    private val tick = object : Runnable {
        override fun run() {
            val on = HubState.running
            val paused = HubState.paused
            pill.text = if (paused) "Pausado" else if (on) "No ar" else "Parado"
            pill.setTextColor(if (paused) orange else if (on) okGreen else muted)
            pill.background = GradientDrawable().apply {
                setColor(if (paused) warnBg else if (on) okBg else chipBg)
                cornerRadius = dp(999).toFloat()
            }
            urlTv.text = HubState.error ?: if (on) "http://" + SystemStats.localIp() + ":" + cfg.port else "Hub parado"
            toggle.text = if (on) "Parar hub" else "Iniciar hub"
            pathTv.text = "Pasta de arquivos: " + FileStore(this@MainActivity).root.path
            filesTv.text = "Arquivos  ·  " + (if (!on) "hub parado" else if (cfg.filesEnabled) "ativo" else "desligado")
            mcTv.text = "Minecraft  ·  " + (if (on) Mc.label() else "hub parado")
            aiTv.text = "IA local  ·  " + (if (on) Ai.label() + (if (cfg.aiApi) " · API /v1 ativa" else "") else "hub parado")

            val b = SystemStats.battery(this@MainActivity)
            batRowTv.text = "${b.level}% · ${b.tempC} °C" + (if (b.charging) " (carregando)" else "")
            ramRowTv.text = "${SystemStats.availRamMb(this@MainActivity)} MB"
            cpuRowTv.text = "${SystemStats.hubCpuPercent()}%"
            val batLimit = if (cfg.minBatteryPct == 0) "sem mín." else "mín. ${cfg.minBatteryPct}%"
            protRowTv.text = "${cfg.tempLimitC} °C · $batLimit"

            if (Build.VERSION.SDK_INT >= 23) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                optBtn.text = if (pm.isIgnoringBatteryOptimizations(packageName)) {
                    "Uso contínuo (bateria) já permitido"
                } else {
                    "Permitir uso contínuo (bateria)"
                }
            }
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
