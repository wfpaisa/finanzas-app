package app.finanzas

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.*
import android.view.*
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.webkit.*
import android.widget.*
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.*
import androidx.biometric.BiometricPrompt
import androidx.core.graphics.ColorUtils
import androidx.core.view.*
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewFeature
import app.finanzas.bridge.Bridge
import app.finanzas.capture.AlertNotifications
import app.finanzas.server.PocketBaseServer
import app.finanzas.server.PocketBaseServer.ORIGIN
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val server = PocketBaseServer
    private val app get() = application as FinanzasApp
    private lateinit var bridge: Bridge
    private lateinit var attachments: Attachments
    private lateinit var root: FrameLayout
    private lateinit var panel: LinearLayout
    private lateinit var label: TextView
    private lateinit var button: Button
    private var web: WebView? = null
    private var loaded = false
    private var failed = false
    private var active = false
    private var prompting = false
    // Lo que falta por buscar en esta apertura: se busca cuando la app ya se ve.
    private var opened = false
    private var fresh = false
    // Evita pedir la autenticación una y otra vez si la persona la cancela.
    private var asked = false
    private val locked get() = bridge.enabled && app.lock.isLocked
    private val credential = registerForActivityResult(StartActivityForResult()) {
        prompting = false
        if (it.resultCode == RESULT_OK) unlock()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.isNavigationBarContrastEnforced = false
        bridge = Bridge(this, ::themeColors)
        attachments = Attachments(this)
        root = FrameLayout(this)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val padding = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            WindowInsetsCompat.CONSUMED
        }
        val dp = resources.displayMetrics.density
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val inset = (24 * dp).toInt()
            setPadding(inset, inset, inset, inset)
        }
        val size = (80 * dp).toInt()
        panel.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }, size, size)
        label = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setPadding(0, (20 * dp).toInt(), 0, (16 * dp).toInt())
        }
        button = Button(this).apply {
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            stateListAnimator = null
            minHeight = (52 * dp).toInt()
            compoundDrawablePadding = (10 * dp).toInt()
            val side = (28 * dp).toInt()
            setPadding(side, 0, side, 0)
            setOnClickListener {
                if (locked) authenticate() else {
                    failed = false
                    removeWeb()
                    startServer()
                    render()
                }
            }
        }
        panel.addView(label)
        panel.addView(button, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        root.addView(panel)
        setContentView(root)
        val prefs = getSharedPreferences("finanzas", 0)
        val dark = prefs.getBoolean("dark", resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        themeColors(prefs.getInt("background", if (dark) 0xff040405.toInt() else 0xfff5f5f7.toInt()), dark)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        onBackPressedDispatcher.addCallback(this) {
            val view = web
            if (locked || !loaded || view == null) moveTaskToBack(true)
            else if (view.canGoBack()) view.goBack()
            // canGoBack no cuenta lo que se abrió sin un toque, como el aviso de versión nueva (ver router.svelte.ts).
            else view.evaluateJavascript("!!history.state?.capa && (history.back(), true)") {
                if (it != "true") moveTaskToBack(true)
            }
        }
        onNotice(intent)
        lifecycleScope.launch {
            server.state.collect {
                if (it is PocketBaseServer.Failed || (it == PocketBaseServer.Stopped && !active)) removeWeb()
                render()
            }
        }
    }

    private var destination: String? = null
    private fun onNotice(intent: Intent) {
        val route = intent.getStringExtra("route")
        if (route != null && route.matches(Regex("avisos(&movimiento=[a-zA-Z0-9]+)?|avisos-config|respaldos"))) destination = route
        if (intent.getBooleanExtra(AlertNotifications.OPEN_DISCARDED, false)) destination = "avisos&grupo=descartados"
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        onNotice(intent)
    }

    private fun themeColors(background: Int, dark: Boolean) {
        root.setBackgroundColor(background)
        window.decorView.setBackgroundColor(background)
        web?.setBackgroundColor(background)
        window.isStatusBarContrastEnforced = false
        label.setTextColor(if (dark) Color.WHITE else Color.BLACK)
        // El botón toma el tono del fondo que la persona eligió en Apariencia.
        val fill = if (dark) ColorUtils.blendARGB(background, Color.WHITE, 0.92f)
            else ColorUtils.blendARGB(background, Color.BLACK, 0.82f)
        val content = if (dark) ColorUtils.blendARGB(background, Color.BLACK, 0.6f) else Color.WHITE
        val shape = GradientDrawable().apply {
            cornerRadius = 100 * resources.displayMetrics.density
            setColor(fill)
        }
        button.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(content, 60)), shape, null)
        button.setTextColor(content)
        button.compoundDrawableTintList = ColorStateList.valueOf(content)
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    override fun onStart() {
        super.onStart()
        app.lock.onForeground()
        active = true
        opened = true
        render()
        if (server.state.value == PocketBaseServer.Stopped) startServer()
        else if (server.state.value == PocketBaseServer.Ready) app.syncOrigins()
    }

    override fun onResume() {
        super.onResume()
        if (!locked) {
            window.clearFlags(FLAG_SECURE)
            bridge.notifyState()
        }
        root.post {
            if (locked && !asked && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) authenticate()
        }
    }

    override fun onPause() {
        window.addFlags(FLAG_SECURE)
        super.onPause()
    }

    override fun onStop() {
        active = false
        // Al salir y volver se pide de nuevo. La pantalla del PIN también detiene la actividad, pero no cuenta como salir.
        if (!prompting) asked = false
        app.lock.onBackground()
        web?.isVisible = false
        super.onStop()
    }

    private fun startServer() {
        app.captureScope.launch { server.ensureRunning() }
    }

    private fun unlock() {
        app.lock.onUnlocked()
        asked = false
        if (active) window.clearFlags(FLAG_SECURE)
        render()
    }

    @Suppress("DEPRECATION")
    private fun useCredential() {
        val intent = getSystemService(KeyguardManager::class.java)
            .createConfirmDeviceCredentialIntent(getString(R.string.unlock_title), null)
        if (intent == null) prompting = false else credential.launch(intent)
    }

    private fun authenticate() {
        if (prompting) return
        prompting = true
        asked = true
        val legacy = Build.VERSION.SDK_INT == 29
        if (legacy && BiometricManager.from(this).canAuthenticate(BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
            useCredential()
            return
        }
        val prompt = BiometricPrompt(this, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false
                unlock()
            }
            override fun onAuthenticationError(code: Int, message: CharSequence) {
                if (legacy && code in listOf(BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                        BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT)) useCredential()
                else {
                    prompting = false
                    // Android cierra el aviso si la persona sale de la aplicación.
                    if (code == BiometricPrompt.ERROR_CANCELED && !active) asked = false
                }
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(getString(R.string.unlock_title))
        if (legacy) info.setAllowedAuthenticators(BIOMETRIC_STRONG).setNegativeButtonText(getString(R.string.credential))
        else info.setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        prompt.authenticate(info.build())
    }

    private fun render() {
        if (!active) return
        val state = server.state.value
        if (!bridge.enabled) app.lock.onUnlocked()
        if (!locked && state == PocketBaseServer.Ready && web == null && !failed) createWeb()
        val visible = !locked && loaded && !failed && state == PocketBaseServer.Ready
        if (visible) destination?.let {
            destination = null
            web?.loadUrl("$ORIGIN/#/m?ver=$it")
        }
        if (visible && (opened || fresh)) {
            bridge.checkUpdates(fresh)
            opened = false
            fresh = false
        }
        web?.isVisible = visible
        panel.isVisible = !visible
        button.isVisible = locked || failed || state is PocketBaseServer.Failed
        button.setText(if (locked) R.string.unlock else R.string.retry)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(if (locked) R.drawable.ic_lock else 0, 0, 0, 0)
        label.text = when {
            locked -> getString(R.string.locked)
            state is PocketBaseServer.Failed -> state.motivo
            failed -> getString(R.string.web_error)
            else -> getString(R.string.opening)
        }
    }

    private fun removeWeb() {
        loaded = false
        web?.let {
            web = null
            attachments.cancel()
            bridge.detach()
            root.removeView(it)
            it.destroy()
        }
    }

    private fun navigate(uri: Uri): Boolean {
        val url = uri.toString()
        when {
            url.startsWith("$ORIGIN/api/files/") -> attachments.open(url)
            url.startsWith("$ORIGIN/") -> return false
            uri.scheme in setOf("https", "http", "mailto", "tel") ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
        }
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWeb() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            failed = true
            return
        }
        val view = WebView(this)
        web = view
        fresh = true
        root.addView(view, 0)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            textZoom = 100
            setSupportZoom(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            setSupportMultipleWindows(true)
        }
        bridge.attach(view)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean =
                req.isForMainFrame && navigate(req.url)

            override fun onPageFinished(v: WebView, url: String) {
                if (v === web && url.startsWith("$ORIGIN/")) {
                    loaded = true
                    render()
                }
            }

            override fun onReceivedError(v: WebView, req: WebResourceRequest, error: WebResourceError) {
                if (req.isForMainFrame && v === web) {
                    failed = true
                    render()
                }
            }

            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (v === web) {
                    removeWeb()
                    root.post { render() }
                }
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onShowFileChooser(v: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams) =
                attachments.choose(params, callback)

            override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, result: Message): Boolean {
                if (!gesture) return false
                val popup = WebView(this@MainActivity)
                popup.settings.allowFileAccess = false
                popup.settings.allowContentAccess = false
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(w: WebView, req: WebResourceRequest): Boolean {
                        if (!navigate(req.url)) v.loadUrl(req.url.toString())
                        root.post { w.destroy() }
                        return true
                    }
                    override fun onRenderProcessGone(w: WebView, detail: RenderProcessGoneDetail): Boolean {
                        w.destroy()
                        return true
                    }
                }
                (result.obj as WebView.WebViewTransport).webView = popup
                result.sendToTarget()
                return true
            }
        }
        view.setDownloadListener { url, _, _, _, _ -> navigate(Uri.parse(url)) }
        view.loadUrl("$ORIGIN/#/m")
    }

    override fun onDestroy() {
        active = false
        removeWeb()
        bridge.clearExport()
        super.onDestroy()
    }
}
