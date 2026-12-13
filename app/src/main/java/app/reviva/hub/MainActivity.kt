package app.reviva.hub

import android.app.Activity
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Tela do aplicativo: liga o hub e mostra endereço e PIN. Todo o resto (arquivos, Minecraft,
 * IA e ajustes) é o mesmo painel web, aberto aqui dentro.
 */
class MainActivity : Activity() {
    private val bg = 0xFF111214.toInt()
    private val surface = 0xFF191B1F.toInt()
    private val line = 0xFF2E3238.toInt()
    private val ink = 0xFFECEEF1.toInt()
    private val muted = 0xFF9AA1AC.toInt()
    private val accent = 0xFFFF6A1A.toInt()
    private val accentInk = 0xFF1A0C02.toInt()

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var cfg: HubConfig
    private lateinit var root: FrameLayout
    private lateinit var home: ScrollView
    private var web: WebView? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private lateinit var stateTv: TextView
    private lateinit var addressTv: TextView
    private lateinit var remoteSwitch: android.widget.Switch
    private lateinit var remoteTv: TextView
    private lateinit var pinTv: TextView
    private lateinit var toggle: Button
    private lateinit var openBtn: Button
    private lateinit var batteryBtn: Button

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            askCamera()
            handler.postDelayed(this, 2000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun shape(color: Int, stroke: Int = color) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun text(t: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(t: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = t
        setAllCaps(false)
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) accentInk else ink)
        background = if (primary) shape(accent) else shape(surface, line)
        stateListAnimator = null
        minHeight = dp(52)
        setOnClickListener { onClick() }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = shape(surface, line)
    }

    private fun lp(top: Int = 12) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun copy(label: String, value: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText(label, value))
        toast("$label copiado")
    }

    private fun address() = "http://" + SystemStats.localIp() + ":" + cfg.port

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = HubConfig(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf("android.permission.WRITE_EXTERNAL_STORAGE"), 1)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(this).apply { setImageResource(R.drawable.cellhost_logo) },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(14) })
        val title = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        title.addView(text("CellHost", 24f, ink, true))
        stateTv = text("Parado", 13f, muted)
        title.addView(stateTv)
        head.addView(title)
        column.addView(head)

        val access = card()
        access.addView(text("Endereço na rede", 12.5f, muted))
        addressTv = text("—", 20f, ink, true).apply {
            typeface = Typeface.MONOSPACE
            setOnClickListener { if (HubState.running) copy("Endereço", address()) }
        }
        access.addView(addressTv, lp(2))
        access.addView(text("PIN", 12.5f, muted), lp(14))
        val pinRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pinTv = text(cfg.pin, 30f, accent, true).apply {
            typeface = Typeface.MONOSPACE
            setOnClickListener { copy("PIN", cfg.pin) }
        }
        pinRow.addView(pinTv, LinearLayout.LayoutParams(0, -2, 1f))
        pinRow.addView(button("Novo PIN") { pinTv.text = cfg.newPin() })
        access.addView(pinRow)
        column.addView(access, lp(22))

        val remote = card()
        remoteSwitch = android.widget.Switch(this).apply {
            text = "Acesso de fora da rede"
            textSize = 16f
            setTextColor(ink)
            isChecked = cfg.remoteEnabled
            setOnClickListener {
                cfg.remoteEnabled = isChecked
                RemoteAccess.sync(applicationContext)
                refresh()
            }
        }
        remote.addView(remoteSwitch)
        remoteTv = text("Sem conta e sem mexer no roteador.", 12.5f, muted).apply {
            setOnClickListener {
                val u = RemoteAccess.publicUrl
                if (u != null) copy("Link", u)
            }
        }
        remote.addView(remoteTv, lp(6))
        column.addView(remote, lp(14))

        toggle = button("Iniciar hub", true) { toggleHub() }
        column.addView(toggle, lp(16))
        openBtn = button("Abrir painel") { openPanel() }
        column.addView(openBtn, lp(10))
        batteryBtn = button("Permitir uso contínuo (bateria)") { askBattery() }
        column.addView(batteryBtn, lp(10))

        val portCard = card()
        portCard.addView(text("Porta do painel (vale ao reiniciar o hub)", 12.5f, muted))
        val portRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val port = EditText(this).apply {
            setText(cfg.port.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(ink)
        }
        portRow.addView(port, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
        portRow.addView(button("Salvar") {
            val v = port.text.toString().toIntOrNull()
            if (v == null || v !in 1024..65535) toast("Use um número entre 1024 e 65535")
            else { cfg.port = v; toast("Porta salva") }
        })
        portCard.addView(portRow)
        column.addView(portCard, lp(18))

        home = ScrollView(this).apply { addView(column) }
        root = FrameLayout(this).apply {
            setBackgroundColor(bg)
            addView(home)
        }
        setContentView(root)
    }

    private var cameraAsked = false
    /** A câmera IP só funciona com a permissão: pede uma vez, na tela do app, quando o módulo está ligado. */
    private fun askCamera() {
        if (cameraAsked || Build.VERSION.SDK_INT < 23) return
        if (Modules.enabled(this, "cam") && !Cam.granted(this)) {
            cameraAsked = true
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 77)
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
        web?.onResume()
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        web?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        web?.destroy()
        super.onDestroy()
    }

    private fun refresh() {
        val on = HubState.running
        stateTv.text = HubState.error ?: when {
            !on -> "Parado"
            HubState.paused -> "Pausado para proteger o aparelho"
            else -> "No ar"
        }
        addressTv.text = if (on) address() else "—"
        remoteSwitch.isChecked = cfg.remoteEnabled
        remoteTv.text = when {
            !cfg.remoteEnabled -> "Sem conta e sem mexer no roteador."
            !on -> "Liga junto com o hub."
            RemoteAccess.publicUrl != null ->
                RemoteAccess.publicUrl + (RemoteAccess.publicMcAddr?.let { "\nMinecraft: $it" } ?: "") + "\n(toque para copiar)"
            else -> RemoteAccess.statusText
        }
        toggle.text = if (on) "Parar hub" else "Iniciar hub"
        openBtn.isEnabled = on
        openBtn.alpha = if (on) 1f else 0.4f
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        batteryBtn.visibility =
            if (Build.VERSION.SDK_INT >= 23 && !pm.isIgnoringBatteryOptimizations(packageName)) View.VISIBLE else View.GONE
    }

    private fun toggleHub() {
        val i = Intent(this, HubService::class.java)
        if (HubState.running) stopService(i)
        else if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
        else startService(i)
        handler.postDelayed({ refresh() }, 400)
    }

    private fun askBattery() {
        if (Build.VERSION.SDK_INT < 23) return
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            toast("Libere o CellHost nas configurações de bateria do Android")
        }
    }

    private fun openPanel() {
        if (!HubState.running) return
        val view = WebView(this)
        view.setBackgroundColor(Color.TRANSPARENT)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.mediaPlaybackRequiresUserGesture = false
        view.webViewClient = object : WebViewClient() {
            // Só o próprio painel abre aqui dentro; links de fora vão para o navegador.
            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(v: WebView, url: String): Boolean {
                if (url.startsWith("http://127.0.0.1:")) return false
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    val pick = Intent(Intent.ACTION_GET_CONTENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    startActivityForResult(Intent.createChooser(pick, "Enviar arquivos"), 2)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }
        }
        view.setDownloadListener { url, _, disposition, mime, _ ->
            if (!url.startsWith("http")) {
                toast("Para exportar, abra o painel no navegador")
                return@setDownloadListener
            }
            try {
                val name = URLUtil.guessFileName(url, disposition, mime)
                val request = DownloadManager.Request(Uri.parse(url))
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                toast("Baixando $name")
            } catch (e: Exception) {
                toast("Não foi possível baixar: " + e.message)
            }
        }
        web = view
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        home.visibility = View.GONE
        view.loadUrl("http://127.0.0.1:" + cfg.port + "/#pin=" + cfg.pin)
    }

    private fun closePanel() {
        val view = web ?: return
        root.removeView(view)
        view.destroy()
        web = null
        home.visibility = View.VISIBLE
        pinTv.text = cfg.pin
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 2) return
        val uris = ArrayList<Uri>()
        if (resultCode == RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            else data.data?.let { uris.add(it) }
        }
        fileCallback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        fileCallback = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web != null) closePanel() else @Suppress("DEPRECATION") super.onBackPressed()
    }
}
