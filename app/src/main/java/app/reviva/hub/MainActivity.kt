package app.reviva.hub

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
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
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    // Obsidian & Fiery Orange-Amber Palette (aligned with CellHost logo)
    private val bg = 0xFF050608.toInt()
    private val headerBg = 0xFF090B0F.toInt()
    private val card = 0xFF0E1118.toInt()
    private val surface2 = 0xFF141822.toInt()
    private val line = 0xFF1F2533.toInt()
    private val warmLine = 0xFF4A2511.toInt()
    private val ink = 0xFFF5F7FA.toInt()
    private val darkInk = 0xFF08090C.toInt()
    private val muted = 0xFF8C96A8.toInt()
    private val dim = 0xFF5E6778.toInt()

    private val flame = 0xFFFF4D00.toInt()
    private val amber = 0xFFFF8C1A.toInt()
    private val flameSoft = 0xFF24130C.toInt()

    private val okGreen = 0xFF22C55E.toInt()
    private val okText = 0xFF4ADE80.toInt()
    private val okBg = 0xFF0F261A.toInt()
    private val okBorder = 0xFF1E4B32.toInt()

    private val warnText = 0xFFFBBF24.toInt()
    private val warnBg = 0xFF26180E.toInt()
    private val warnBorder = 0xFF4D2E16.toInt()

    private val badText = 0xFFFCA5A5.toInt()
    private val badBg = 0xFF221114.toInt()
    private val badBorder = 0xFF532227.toInt()

    private val chipBg = 0xFF171B24.toInt()

    private val h = Handler(Looper.getMainLooper())

    private lateinit var cfg: HubConfig
    private lateinit var scroll: ScrollView
    private lateinit var heroBox: LinearLayout
    private lateinit var pill: TextView
    private lateinit var urlTv: TextView
    private lateinit var heroSubTv: TextView
    private lateinit var pinTv: TextView
    private lateinit var pinSettingsTv: TextView
    private lateinit var toggle: Button
    private lateinit var optBtn: Button

    private lateinit var batRowTv: TextView
    private lateinit var ramRowTv: TextView
    private lateinit var cpuRowTv: TextView
    private lateinit var protRowTv: TextView
    private lateinit var batBarLive: ProgressBar
    private lateinit var ramBarLive: ProgressBar
    private lateinit var cpuBarLive: ProgressBar

    private lateinit var pathTv: TextView
    private lateinit var filesTv: TextView
    private lateinit var filesBadge: TextView
    private lateinit var mcTv: TextView
    private lateinit var mcBadge: TextView
    private lateinit var aiTv: TextView
    private lateinit var aiBadge: TextView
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

    private lateinit var remoteHeroBox: LinearLayout
    private lateinit var remoteHeroUrlTv: TextView
    private lateinit var remoteHeroBadge: TextView
    private lateinit var remoteHeroMcTv: TextView
    private lateinit var swRemote: Switch
    private lateinit var swRemoteMc: Switch
    private lateinit var remoteModeRg: RadioGroup
    private lateinit var remoteTokenEt: EditText
    private lateinit var remoteSettingsUrlTv: TextView
    private lateinit var remoteSettingsBadge: TextView

    private val navTabs = ArrayList<LinearLayout>()
    private val navLabels = ArrayList<TextView>()
    private val navBars = ArrayList<View>()
    private val tabPages = ArrayList<LinearLayout>()
    private var activeTab = 0
    private var lastLiveState: Boolean? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun gb(mb: Int) = String.format(Locale.getDefault(), "%.1f GB", mb / 1024.0)
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun copyText(label: String, value: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        toast("$label copiado")
    }

    private fun tv(
        t: String,
        sp: Float,
        color: Int,
        bold: Boolean = false,
        mono: Boolean = false,
        caps: Boolean = false
    ) = TextView(this).apply {
        text = t
        textSize = sp
        setTextColor(color)
        typeface = Typeface.create(
            if (mono) Typeface.MONOSPACE else Typeface.DEFAULT,
            if (bold) Typeface.BOLD else Typeface.NORMAL
        )
        if (caps) {
            isAllCaps = true
            letterSpacing = 0.08f
        }
    }

    private fun cardBox(bgColor: Int = card, stroke: Int? = line, padH: Int = 18, padV: Int = 16) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(18).toFloat()
                if (stroke != null) setStroke(dp(1), stroke)
            }
        }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun flameGrad(radiusDp: Int = 14) = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(flame, amber)
    ).apply {
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun solidDrawable(color: Int, stroke: Int? = null, radiusDp: Int = 12) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun solidBtn(t: String, bgColor: Int, fg: Int, stroke: Int? = null) = Button(this).apply {
        text = t
        setAllCaps(false)
        setTextColor(fg)
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        background = solidDrawable(bgColor, stroke, 14)
        stateListAnimator = null
        minHeight = dp(50)
    }

    private fun outlineBtn(t: String, fg: Int = ink, strokeColor: Int = line, bgFill: Int = surface2) = Button(this).apply {
        text = t
        setAllCaps(false)
        setTextColor(fg)
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = solidDrawable(bgFill, strokeColor, 12)
        stateListAnimator = null
        minHeight = dp(48)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(line)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(10) }
    }

    private fun metricBar(fillStart: Int = flame, fillEnd: Int = amber): ProgressBar {
        val track = GradientDrawable().apply {
            setColor(surface2)
            cornerRadius = dp(999).toFloat()
        }
        val fill = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(fillStart, fillEnd)).apply {
            cornerRadius = dp(999).toFloat()
        }
        val clip = ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf(track, clip)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        return ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressDrawable = ld
            layoutParams = LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6) }
        }
    }

    private fun metricTile(title: String): Triple<LinearLayout, TextView, ProgressBar> {
        val tile = cardBox(surface2, line, 14, 12)
        tile.addView(tv(title, 11f, muted, bold = true, caps = true))
        val valueTv = tv("-", 15f, ink, bold = true)
        tile.addView(valueTv, lp(4))
        val bar = metricBar()
        tile.addView(bar)
        return Triple(tile, valueTv, bar)
    }

    private fun moduleRow(name: String): Triple<LinearLayout, TextView, TextView> {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = solidDrawable(surface2, line, 12)
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(tv(name, 14f, ink, bold = true))
        val sub = tv("Aguardando", 12f, muted)
        left.addView(sub, lp(2))
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        val badge = tv("Parado", 11.5f, muted, bold = true).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = solidDrawable(chipBg, line, 999)
        }
        row.addView(badge)
        return Triple(row, sub, badge)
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
                    intArrayOf(amber, muted)
                )
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(0x66FF5A1F, 0xFF232938.toInt())
                )
            }
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
    }

    private fun styleSeek(bar: SeekBar) = bar.apply {
        progressTintList = ColorStateList.valueOf(flame)
        thumbTintList = ColorStateList.valueOf(amber)
        progressBackgroundTintList = ColorStateList.valueOf(line)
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
        navTabs.forEachIndexed { i, tab ->
            val on = i == idx
            tab.background = if (on) solidDrawable(flameSoft, warmLine, 14) else null
            navLabels[i].setTextColor(if (on) amber else muted)
            navLabels[i].typeface = Typeface.create(Typeface.DEFAULT, if (on) Typeface.BOLD else Typeface.NORMAL)
            navBars[i].background = if (on) flameGrad(999) else solidDrawable(0x00000000, null, 999)
        }
        scroll.scrollTo(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = headerBg
        window.navigationBarColor = headerBg
        cfg = HubConfig(this)
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf("android.permission.WRITE_EXTERNAL_STORAGE"), 1)
        val total = SystemStats.totalRamMb(this)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        // ---------- HEADER ----------
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setBackgroundColor(headerBg)
        }
        val logoWrap = LinearLayout(this).apply {
            setPadding(dp(2), dp(2), dp(2), dp(2))
            background = solidDrawable(0xFF020101.toInt(), warmLine, 14)
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.cellhost_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Logo CellHost"
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, dp(12).toFloat())
                }
            }
        }
        logoWrap.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)))
        topBar.addView(logoWrap, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })

        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(tv("CellHost", 21f, ink, bold = true))
        titleBox.addView(tv("HOST MÓVEL · REDE LOCAL", 10.5f, muted, bold = true, caps = true))
        topBar.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f))

        pill = tv("● Parado", 12.5f, muted, bold = true).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = solidDrawable(chipBg, line, 999)
        }
        topBar.addView(pill)
        root.addView(topBar)

        // Subtle flame hairline under header
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(line, flame, amber, line)
            )
            layoutParams = LinearLayout.LayoutParams(-1, dp(1))
        })

        // ---------- BODY ----------
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        // ---------- TAB 1: PAINEL ----------
        val tabPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        heroBox = cardBox(card, line, 18, 18)
        val heroHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heroHeader.addView(tv("ENDEREÇO NA REDE LOCAL", 11f, muted, bold = true, caps = true), LinearLayout.LayoutParams(0, -2, 1f))
        heroSubTv = tv("Porta ${cfg.port}", 11.5f, amber, bold = true, mono = true)
        heroHeader.addView(heroSubTv)
        heroBox.addView(heroHeader)

        urlTv = tv("Servidor parado", 20f, ink, bold = true, mono = true)
        heroBox.addView(urlTv, lp(6))

        // Dedicated PIN strip
        val pinPlate = cardBox(headerBg, line, 14, 12)
        val pinRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val pinInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pinInfo.addView(tv("PIN DE ACESSO", 10.5f, muted, bold = true, caps = true))
        pinTv = tv(cfg.pin, 26f, amber, bold = true, mono = true)
        pinInfo.addView(pinTv, lp(2))
        pinRow.addView(pinInfo, LinearLayout.LayoutParams(0, -2, 1f))
        pinRow.addView(outlineBtn("Copiar", ink, line, surface2).apply {
            setOnClickListener { copyText("PIN", cfg.pin) }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        pinRow.addView(outlineBtn("Novo", amber, warmLine, flameSoft).apply {
            setOnClickListener {
                val np = cfg.newPin()
                pinTv.text = np
                pinSettingsTv.text = np
                toast("Novo PIN gerado")
            }
        })
        pinPlate.addView(pinRow)
        heroBox.addView(pinPlate, lp(14))

        toggle = Button(this).apply {
            text = "Iniciar servidor"
            setAllCaps(false)
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(darkInk)
            background = flameGrad(14)
            stateListAnimator = null
            minHeight = dp(52)
            setOnClickListener { toggleHub() }
        }
        heroBox.addView(toggle, lp(14))

        val quickRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        quickRow.addView(outlineBtn("Abrir painel web", ink, line, surface2).apply {
            setOnClickListener {
                if (!HubState.running) toast("Inicie o servidor primeiro")
                else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + cfg.port)))
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        quickRow.addView(outlineBtn("Copiar link", ink, line, surface2).apply {
            setOnClickListener { copyText("Link", "http://" + SystemStats.localIp() + ":" + cfg.port) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        heroBox.addView(quickRow, lp(10))

        // External (Internet) URL strip when remote access is enabled
        remoteHeroBox = cardBox(headerBg, warmLine, 14, 12).apply {
            visibility = if (cfg.remoteEnabled) View.VISIBLE else View.GONE
        }
        val remHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        remHead.addView(tv("LINK EXTERNO (INTERNET)", 10.5f, muted, bold = true, caps = true), LinearLayout.LayoutParams(0, -2, 1f))
        remoteHeroBadge = tv("Aguardando", 11f, muted, bold = true).apply {
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = solidDrawable(chipBg, line, 999)
        }
        remHead.addView(remoteHeroBadge)
        remoteHeroBox.addView(remHead)
        remoteHeroUrlTv = tv("Aguardando hub iniciar...", 13.5f, amber, bold = true, mono = true)
        remoteHeroBox.addView(remoteHeroUrlTv, lp(4))
        remoteHeroMcTv = tv("", 12f, muted, mono = true).apply { visibility = View.GONE }
        remoteHeroBox.addView(remoteHeroMcTv, lp(4))
        val remAct = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        remAct.addView(outlineBtn("Copiar link externo", ink, line, surface2).apply {
            setOnClickListener {
                val u = RemoteAccess.publicUrl
                if (u.isNullOrEmpty()) toast("Link externo ainda não disponível")
                else copyText("Link externo", u)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        remAct.addView(outlineBtn("Abrir link", amber, warmLine, flameSoft).apply {
            setOnClickListener {
                val u = RemoteAccess.publicUrl
                if (u.isNullOrEmpty()) toast("Link externo ainda não disponível")
                else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
            }
        })
        remoteHeroBox.addView(remAct, lp(8))
        heroBox.addView(remoteHeroBox, lp(12))

        tabPanel.addView(heroBox)

        // Telemetria card with 2x2 metric tiles + live bars
        val mon = cardBox(card, line)
        mon.addView(tv("TELEMETRIA DO APARELHO", 11.5f, muted, bold = true, caps = true))
        val grid1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (tBat, vBat, bBat) = metricTile("Bateria & Temp")
        val (tRam, vRam, bRam) = metricTile("RAM Livre")
        batRowTv = vBat; batBarLive = bBat
        ramRowTv = vRam; ramBarLive = bRam
        grid1.addView(tBat, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        grid1.addView(tRam, LinearLayout.LayoutParams(0, -2, 1f))
        mon.addView(grid1, lp(12))

        val grid2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (tCpu, vCpu, bCpu) = metricTile("CPU do Hub")
        val tProt = cardBox(surface2, line, 14, 12)
        tProt.addView(tv("Proteção Ativa", 11f, muted, bold = true, caps = true))
        protRowTv = tv("-", 15f, amber, bold = true)
        tProt.addView(protRowTv, lp(4))
        tProt.addView(tv("Limite automático", 11.5f, dim), lp(6))
        cpuRowTv = vCpu; cpuBarLive = bCpu
        grid2.addView(tCpu, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        grid2.addView(tProt, LinearLayout.LayoutParams(0, -1, 1f))
        mon.addView(grid2, lp(8))
        tabPanel.addView(mon, lp(14))

        // Modules status card
        val mods = cardBox(card, line)
        mods.addView(tv("SERVIÇOS HOSPEDADOS", 11.5f, muted, bold = true, caps = true))
        val (rFiles, sFiles, bFiles) = moduleRow("Servidor de Arquivos")
        val (rMc, sMc, bMc) = moduleRow("Minecraft Host (Paper)")
        val (rAi, sAi, bAi) = moduleRow("IA Local (llama.cpp)")
        filesTv = sFiles; filesBadge = bFiles
        mcTv = sMc; mcBadge = bMc
        aiTv = sAi; aiBadge = bAi
        mods.addView(rFiles, lp(12))
        mods.addView(rMc, lp(8))
        mods.addView(rAi, lp(8))
        pathTv = tv("", 12f, dim, mono = true)
        mods.addView(pathTv, lp(10))
        tabPanel.addView(mods, lp(14))

        optBtn = solidBtn("Permitir uso contínuo (bateria)", surface2, ink, line)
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
        tabPanel.addView(optBtn, lp(14))

        // ---------- TAB 2: RECURSOS ----------
        val tabResources = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val perf = cardBox(card, line)
        perf.addView(tv("ALOCAÇÃO DE HARDWARE", 11.5f, muted, bold = true, caps = true))

        val ramTv = tv("", 15f, ink, bold = true)
        perf.addView(ramTv, lp(12))
        val ramBar = styleSeek(SeekBar(this).apply {
            max = (total / 256 - 1).coerceAtLeast(1)
            progress = (cfg.ramMb / 256 - 1).coerceIn(0, max)
        })
        fun ramLabel(p: Int) { ramTv.text = "Memória para servidores: " + gb((p + 1) * 256) + " de " + gb(total) }
        ramLabel(ramBar.progress)
        seek(ramBar, { ramLabel(it) }, { cfg.ramMb = (it + 1) * 256 })
        perf.addView(ramBar, lp(6))

        perf.addView(divider())
        val coresTv = tv("", 15f, ink, bold = true)
        perf.addView(coresTv)
        val coresBar = styleSeek(SeekBar(this).apply {
            max = cores - 1
            progress = (cfg.cores - 1).coerceIn(0, max)
        })
        fun coresLabel(p: Int) { coresTv.text = "Núcleos reservados: " + (p + 1) + " de " + cores }
        coresLabel(coresBar.progress)
        seek(coresBar, { coresLabel(it) }, { cfg.cores = it + 1 })
        perf.addView(coresBar, lp(6))

        perf.addView(divider())
        perf.addView(tv("MODO DE ENERGIA", 11.5f, muted, bold = true, caps = true))
        val rg = RadioGroup(this)
        val modes = listOf(
            "eco" to "Econômico — menor aquecimento e consumo",
            "balanced" to "Equilibrado — ideal para uso contínuo",
            "max" to "Máximo — desempenho total para jogos e IA"
        )
        var current = 0
        modes.forEachIndexed { i, (k, n) ->
            val rb = RadioButton(this).apply {
                text = n
                tag = k
                id = View.generateViewId()
                minHeight = dp(48)
                textSize = 14f
                setTextColor(ink)
                buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(amber, muted)
                )
            }
            rg.addView(rb)
            if (k == cfg.mode) current = i
        }
        rg.check(rg.getChildAt(current).id)
        rg.setOnCheckedChangeListener { g, id -> cfg.mode = g.findViewById<RadioButton>(id).tag as String }
        perf.addView(rg, lp(4))
        tabResources.addView(perf)

        val guardCard = cardBox(card, line)
        guardCard.addView(tv("PROTEÇÃO AUTOMÁTICA", 11.5f, muted, bold = true, caps = true))
        tempTv = tv("", 15f, ink, bold = true)
        guardCard.addView(tempTv, lp(12))
        tempBar = styleSeek(SeekBar(this).apply {
            max = 25
            progress = (cfg.tempLimitC - 35).coerceIn(0, 25)
        })
        fun tempLabel(p: Int) { tempTv.text = "Pausar acima de " + (p + 35) + " °C" }
        tempLabel(tempBar.progress)
        seek(tempBar, { tempLabel(it) }, { cfg.tempLimitC = it + 35 })
        guardCard.addView(tempBar, lp(6))

        guardCard.addView(divider())
        batTv = tv("", 15f, ink, bold = true)
        guardCard.addView(batTv)
        batBar = styleSeek(SeekBar(this).apply {
            max = 10
            progress = (cfg.minBatteryPct / 5).coerceIn(0, 10)
        })
        fun batLabel(p: Int) {
            val pct = p * 5
            batTv.text = if (pct == 0) "Pausar por bateria baixa: desativado" else "Pausar abaixo de $pct% (fora da tomada)"
        }
        batLabel(batBar.progress)
        seek(batBar, { batLabel(it) }, { cfg.minBatteryPct = it * 5 })
        guardCard.addView(batBar, lp(6))

        val hwNote = cardBox(surface2, line, 12, 10)
        hwNote.addView(tv("Nota de hardware: sem root o Android não limita GPU diretamente. A IA local executa via CPU arm64.", 12.5f, muted))
        guardCard.addView(hwNote, lp(12))
        tabResources.addView(guardCard, lp(14))

        // ---------- TAB 3: AJUSTES ----------
        val tabSettings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val netCard = cardBox(card, line)
        netCard.addView(tv("REDE E ACESSO", 11.5f, muted, bold = true, caps = true))
        netCard.addView(tv("Porta HTTP do painel web (1024–65535)", 13.5f, muted), lp(10))
        val portRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        portEt = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(cfg.port.toString())
            setTextColor(ink)
            setHintTextColor(dim)
            textSize = 15f
            typeface = Typeface.MONOSPACE
            minHeight = dp(48)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = solidDrawable(headerBg, line, 12)
        }
        val savePortBtn = outlineBtn("Aplicar", amber, warmLine, flameSoft).apply {
            setOnClickListener {
                val p = portEt.text.toString().trim().toIntOrNull()
                if (p == null || p !in 1024..65535) {
                    toast("Use uma porta entre 1024 e 65535")
                } else {
                    cfg.port = p
                    heroSubTv.text = "Porta $p"
                    toast(if (HubState.running) "Porta salva. Reinicie o hub para aplicar." else "Porta $p salva")
                }
            }
        }
        portRow.addView(portEt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        portRow.addView(savePortBtn)
        netCard.addView(portRow, lp(6))
        netCard.addView(divider())
        netCard.addView(tv("PIN de acesso ao painel", 13.5f, muted))
        pinSettingsTv = tv(cfg.pin, 22f, amber, bold = true, mono = true)
        netCard.addView(pinSettingsTv, lp(4))
        val pinSetRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pinSetRow.addView(outlineBtn("Copiar PIN", ink, line, surface2).apply {
            setOnClickListener { copyText("PIN", cfg.pin) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        pinSetRow.addView(outlineBtn("Gerar novo PIN", amber, warmLine, flameSoft).apply {
            setOnClickListener {
                val np = cfg.newPin()
                pinTv.text = np
                pinSettingsTv.text = np
                toast("Novo PIN gerado")
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        netCard.addView(pinSetRow, lp(8))
        tabSettings.addView(netCard)

        val remoteCard = cardBox(card, if (cfg.remoteEnabled) warmLine else line)
        val rcHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        rcHead.addView(tv("ACESSO EXTERNO (INTERNET)", 11.5f, muted, bold = true, caps = true), LinearLayout.LayoutParams(0, -2, 1f))
        remoteSettingsBadge = tv("Desativado", 11f, muted, bold = true).apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = solidDrawable(chipBg, line, 999)
        }
        rcHead.addView(remoteSettingsBadge)
        remoteCard.addView(rcHead)
        swRemote = switchRow("Permitir acesso fora da rede local", cfg.remoteEnabled) {
            cfg.remoteEnabled = it
            remoteCard.background = solidDrawable(card, if (it) warmLine else line, 18)
            RemoteAccess.sync(this)
            toast(if (it) "Acesso externo ativado" else "Acesso externo desativado")
        }
        remoteCard.addView(swRemote, lp(8))
        remoteCard.addView(divider())
        remoteCard.addView(tv("Método de conexão externa", 13.5f, muted))
        remoteModeRg = RadioGroup(this)
        val rModes = listOf(
            "tunnel" to "Túnel Público (Recomendado — funciona em 4G/Wi-Fi sem abrir portas)",
            "upnp" to "UPnP no Roteador (abre porta direto no Wi-Fi da casa)"
        )
        var rIdx = 0
        rModes.forEachIndexed { i, (k, n) ->
            val rb = RadioButton(this).apply {
                text = n
                tag = k
                id = View.generateViewId()
                minHeight = dp(48)
                textSize = 13.5f
                setTextColor(ink)
                buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(amber, muted)
                )
            }
            remoteModeRg.addView(rb)
            if (k == cfg.remoteMode) rIdx = i
        }
        remoteModeRg.check(remoteModeRg.getChildAt(rIdx).id)
        remoteModeRg.setOnCheckedChangeListener { g, id ->
            val tag = g.findViewById<RadioButton>(id)?.tag as? String ?: return@setOnCheckedChangeListener
            if (cfg.remoteMode != tag) {
                cfg.remoteMode = tag
                RemoteAccess.sync(this)
            }
        }
        remoteCard.addView(remoteModeRg, lp(4))
        remoteCard.addView(divider())
        swRemoteMc = switchRow("Expor também Minecraft Java pela internet", cfg.remoteMcTunnel) {
            cfg.remoteMcTunnel = it
            RemoteAccess.sync(this)
        }
        remoteCard.addView(swRemoteMc)
        remoteCard.addView(divider())
        remoteCard.addView(tv("Link público atual", 13f, muted))
        val remPreview = cardBox(headerBg, line, 12, 10)
        remoteSettingsUrlTv = tv("Desativado", 13f, amber, bold = true, mono = true)
        remPreview.addView(remoteSettingsUrlTv)
        remoteCard.addView(remPreview, lp(6))
        val remBtns = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        remBtns.addView(outlineBtn("Copiar link externo", ink, line, surface2).apply {
            setOnClickListener {
                val u = RemoteAccess.publicUrl
                if (u.isNullOrEmpty()) toast("Nenhum link externo ativo")
                else copyText("Link externo", u)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        remBtns.addView(outlineBtn("Copiar IP MC", ink, line, surface2).apply {
            setOnClickListener {
                val m = RemoteAccess.publicMcAddr
                if (m.isNullOrEmpty()) toast("Endereço público do Minecraft não está ativo")
                else copyText("IP Minecraft", m)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        remoteCard.addView(remBtns, lp(8))
        remoteCard.addView(divider())
        remoteCard.addView(tv("Token Pinggy (opcional — evita expirar em 60 min)", 13f, muted))
        val tokRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        remoteTokenEt = EditText(this).apply {
            hint = "Cole o token ou deixe vazio"
            setText(cfg.remoteToken)
            setTextColor(ink)
            setHintTextColor(dim)
            textSize = 14f
            typeface = Typeface.MONOSPACE
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = solidDrawable(headerBg, line, 12)
        }
        val saveTokBtn = outlineBtn("Salvar", amber, warmLine, flameSoft).apply {
            setOnClickListener {
                cfg.remoteToken = remoteTokenEt.text.toString()
                RemoteAccess.sync(this@MainActivity)
                toast("Token atualizado")
            }
        }
        tokRow.addView(remoteTokenEt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        tokRow.addView(saveTokBtn)
        remoteCard.addView(tokRow, lp(6))
        remoteCard.addView(tv("Segurança: o acesso externo continua exigindo seu PIN de 6 dígitos.", 12f, dim), lp(8))
        tabSettings.addView(remoteCard, lp(14))

        val bootCard = cardBox(card, line)
        bootCard.addView(tv("INICIALIZAÇÃO E ENERGIA", 11.5f, muted, bold = true, caps = true))
        swBoot = switchRow("Ligar o CellHost ao reiniciar o aparelho", cfg.autoStartHub) { cfg.autoStartHub = it }
        swWake = switchRow("Manter CPU e Wi-Fi ativos em segundo plano", cfg.keepAwake) {
            val changed = cfg.keepAwake != it
            cfg.keepAwake = it
            if (changed && HubState.running && swWake.isPressed) toast("Reinicie o hub para aplicar")
        }
        bootCard.addView(swBoot, lp(8))
        bootCard.addView(divider())
        bootCard.addView(swWake)
        tabSettings.addView(bootCard, lp(14))

        val modCard = cardBox(card, line)
        modCard.addView(tv("MÓDULOS E API DA IA", 11.5f, muted, bold = true, caps = true))
        swFiles = switchRow("Servidor de arquivos ligado", cfg.filesEnabled) { cfg.filesEnabled = it }
        swMc = switchRow("Iniciar Minecraft junto com o hub", cfg.mcAutoStart) { cfg.mcAutoStart = it }
        swAi = switchRow("Iniciar IA local junto com o hub", cfg.aiAutoStart) { cfg.aiAutoStart = it }
        swAiApi = switchRow("Ativar API OpenAI local (/v1)", cfg.aiApi) { cfg.aiApi = it }
        modCard.addView(swFiles, lp(8))
        modCard.addView(divider()); modCard.addView(swMc)
        modCard.addView(divider()); modCard.addView(swAi)
        modCard.addView(divider()); modCard.addView(swAiApi)
        modCard.addView(divider())
        modCard.addView(tv("Chave da API local (/v1)", 13.5f, muted))
        val keyBox = cardBox(headerBg, line, 12, 10)
        aiKeyTv = tv(cfg.aiKey, 12.5f, ink, mono = true)
        keyBox.addView(aiKeyTv)
        modCard.addView(keyBox, lp(6))
        val keyRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        keyRow.addView(outlineBtn("Copiar chave", ink, line, surface2).apply {
            setOnClickListener { copyText("Chave da API", cfg.aiKey) }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        keyRow.addView(outlineBtn("Nova chave", amber, warmLine, flameSoft).apply {
            setOnClickListener {
                aiKeyTv.text = cfg.newAiKey()
                toast("Nova chave da API gerada")
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        modCard.addView(keyRow, lp(8))
        tabSettings.addView(modCard, lp(14))

        tabPages.addAll(listOf(tabPanel, tabResources, tabSettings))
        tabPages.forEach { body.addView(it) }

        scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---------- BOTTOM NAVIGATION BAR ----------
        root.addView(View(this).apply {
            setBackgroundColor(line)
            layoutParams = LinearLayout.LayoutParams(-1, dp(1))
        })
        val bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(headerBg)
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        listOf("Painel", "Recursos", "Ajustes").forEachIndexed { idx, label ->
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                isClickable = true
                isFocusable = true
                contentDescription = "Aba $label"
                setOnClickListener { selectTab(idx) }
            }
            val indicator = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(3)).apply { bottomMargin = dp(4) }
            }
            val txt = tv(label, 13.5f, muted, bold = true)
            tab.addView(indicator)
            tab.addView(txt)
            navTabs.add(tab)
            navBars.add(indicator)
            navLabels.add(txt)
            bottomNav.addView(tab, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx < 2) marginEnd = dp(8)
            })
        }
        root.addView(bottomNav)

        setContentView(root)
        selectTab(0)
    }

    override fun onBackPressed() {
        if (activeTab != 0) selectTab(0)
        else super.onBackPressed()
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
        swRemote.isChecked = cfg.remoteEnabled
        swRemoteMc.isChecked = cfg.remoteMcTunnel
        remoteTokenEt.setText(cfg.remoteToken)
        for (i in 0 until remoteModeRg.childCount) {
            val rb = remoteModeRg.getChildAt(i) as? RadioButton
            if (rb?.tag == cfg.remoteMode) remoteModeRg.check(rb.id)
        }
        aiKeyTv.text = cfg.aiKey
        pinTv.text = cfg.pin
        pinSettingsTv.text = cfg.pin
        heroSubTv.text = "Porta ${cfg.port}"
        tempBar.progress = (cfg.tempLimitC - 35).coerceIn(0, 25)
        tempTv.text = "Pausar acima de " + cfg.tempLimitC + " °C"
        batBar.progress = (cfg.minBatteryPct / 5).coerceIn(0, 10)
        batTv.text = if (cfg.minBatteryPct == 0) "Pausar por bateria baixa: desativado" else "Pausar abaixo de ${cfg.minBatteryPct}% (fora da tomada)"
    }

    private fun styleBadge(tv: TextView, label: String, fg: Int, bgFill: Int, border: Int) {
        tv.text = label
        tv.setTextColor(fg)
        tv.background = solidDrawable(bgFill, border, 999)
    }

    private val tick = object : Runnable {
        override fun run() {
            val on = HubState.running
            val paused = HubState.paused

            when {
                paused -> styleBadge(pill, "● Pausado", warnText, warnBg, warnBorder)
                on -> styleBadge(pill, "● No ar", okText, okBg, okBorder)
                else -> styleBadge(pill, "● Parado", muted, chipBg, line)
            }

            if (lastLiveState != on) {
                lastLiveState = on
                heroBox.background = solidDrawable(card, if (on) warmLine else line, 18)
                toggle.text = if (on) "Parar servidor" else "Iniciar servidor"
                if (on) {
                    toggle.setTextColor(badText)
                    toggle.background = solidDrawable(badBg, badBorder, 14)
                } else {
                    toggle.setTextColor(darkInk)
                    toggle.background = flameGrad(14)
                }
            }

            urlTv.text = HubState.error ?: if (on) "http://" + SystemStats.localIp() + ":" + cfg.port else "Servidor offline"
            heroSubTv.text = if (on) "ONLINE · PORTA ${cfg.port}" else "PORTA ${cfg.port}"
            pathTv.text = "Pasta raiz: " + FileStore(this@MainActivity).root.path

            // External access live status
            val remOn = cfg.remoteEnabled
            remoteHeroBox.visibility = if (remOn) View.VISIBLE else View.GONE
            val remUrl = RemoteAccess.publicUrl
            val remMc = RemoteAccess.publicMcAddr
            when {
                !remOn -> {
                    styleBadge(remoteSettingsBadge, "Desativado", muted, chipBg, line)
                    remoteSettingsUrlTv.text = "Desativado"
                }
                !on -> {
                    styleBadge(remoteHeroBadge, "Hub parado", muted, chipBg, line)
                    styleBadge(remoteSettingsBadge, "Hub parado", muted, chipBg, line)
                    remoteHeroUrlTv.text = "Inicie o servidor para abrir o acesso externo"
                    remoteSettingsUrlTv.text = "Inicie o servidor para gerar o link público"
                }
                RemoteAccess.active && !remUrl.isNullOrEmpty() -> {
                    val isWarn = RemoteAccess.cgnatWarning
                    if (isWarn) {
                        styleBadge(remoteHeroBadge, "CGNAT", warnText, warnBg, warnBorder)
                        styleBadge(remoteSettingsBadge, "CGNAT", warnText, warnBg, warnBorder)
                    } else {
                        styleBadge(remoteHeroBadge, "● Internet", okText, okBg, okBorder)
                        styleBadge(remoteSettingsBadge, "● Online", okText, okBg, okBorder)
                    }
                    remoteHeroUrlTv.text = remUrl
                    remoteSettingsUrlTv.text = remUrl + (if (isWarn) "\nAviso: CGNAT detectado (tente Túnel Público)" else "")
                }
                else -> {
                    styleBadge(remoteHeroBadge, "Conectando", warnText, warnBg, warnBorder)
                    styleBadge(remoteSettingsBadge, "Conectando", warnText, warnBg, warnBorder)
                    remoteHeroUrlTv.text = RemoteAccess.statusText
                    remoteSettingsUrlTv.text = RemoteAccess.statusText
                }
            }
            if (!remMc.isNullOrEmpty() && remOn && on) {
                remoteHeroMcTv.visibility = View.VISIBLE
                remoteHeroMcTv.text = "Minecraft Internet: $remMc"
            } else {
                remoteHeroMcTv.visibility = View.GONE
            }

            // Modules
            if (!on) {
                filesTv.text = "Aguardando servidor iniciar"
                styleBadge(filesBadge, "Parado", muted, chipBg, line)
                mcTv.text = "Aguardando servidor iniciar"
                styleBadge(mcBadge, "Parado", muted, chipBg, line)
                aiTv.text = "Aguardando servidor iniciar"
                styleBadge(aiBadge, "Parado", muted, chipBg, line)
            } else {
                filesTv.text = if (cfg.filesEnabled) "Compartilhamento ativo na rede" else "Desativado nos ajustes"
                if (cfg.filesEnabled) styleBadge(filesBadge, "Ativo", okText, okBg, okBorder)
                else styleBadge(filesBadge, "Off", muted, chipBg, line)

                mcTv.text = Mc.label()
                when (Mc.state) {
                    McState.RUNNING -> styleBadge(mcBadge, "Online", okText, okBg, okBorder)
                    McState.STARTING, McState.INSTALLING, McState.STOPPING -> styleBadge(mcBadge, "Ocupado", warnText, warnBg, warnBorder)
                    McState.ERROR -> styleBadge(mcBadge, "Erro", badText, badBg, badBorder)
                    else -> styleBadge(mcBadge, "Parado", muted, chipBg, line)
                }

                aiTv.text = Ai.label() + (if (cfg.aiApi) " · /v1" else "")
                when (Ai.state) {
                    McState.RUNNING -> styleBadge(aiBadge, "Online", okText, okBg, okBorder)
                    McState.STARTING, McState.INSTALLING, McState.STOPPING -> styleBadge(aiBadge, "Ocupado", warnText, warnBg, warnBorder)
                    McState.ERROR -> styleBadge(aiBadge, "Erro", badText, badBg, badBorder)
                    else -> styleBadge(aiBadge, "Parado", muted, chipBg, line)
                }
            }

            // Telemetry + Progress bars
            val b = SystemStats.battery(this@MainActivity)
            batRowTv.text = "${b.level}% · ${b.tempC} °C" + (if (b.charging) " ⚡" else "")
            batBarLive.progress = b.level.coerceIn(0, 100)

            val totalRam = SystemStats.totalRamMb(this@MainActivity).coerceAtLeast(1)
            val freeRam = SystemStats.availRamMb(this@MainActivity).coerceIn(0, totalRam)
            val usedPct = ((totalRam - freeRam) * 100 / totalRam).coerceIn(0, 100)
            ramRowTv.text = "$freeRam MB"
            ramBarLive.progress = usedPct

            val cpu = SystemStats.hubCpuPercent()
            cpuRowTv.text = "$cpu%"
            cpuBarLive.progress = cpu.coerceIn(0, 100)

            val batLimit = if (cfg.minBatteryPct == 0) "sem mín." else "mín. ${cfg.minBatteryPct}%"
            protRowTv.text = "${cfg.tempLimitC} °C · $batLimit"

            if (Build.VERSION.SDK_INT >= 23) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val ignoring = pm.isIgnoringBatteryOptimizations(packageName)
                optBtn.text = if (ignoring) "✓ Uso contínuo (bateria) ativo" else "Permitir uso contínuo (bateria)"
                optBtn.setTextColor(if (ignoring) okText else ink)
                optBtn.background = if (ignoring) solidDrawable(okBg, okBorder, 14) else solidDrawable(surface2, line, 14)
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
