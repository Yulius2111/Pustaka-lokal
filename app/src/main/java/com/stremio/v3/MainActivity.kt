package com.stremio.v3

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Tuan rumah UI stremio-web (WebView). Pemutaran dialihkan ke PlayerActivity (KataKlik) lewat NativeBridge. */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var splash: TextView
    private var lastBack = 0L
    private var loaded = false
    var ext: ExtEngine? = null

    /** Jalankan JavaScript di WebView (aman dipanggil dari thread mana pun). */
    fun js(code: String) {
        web.post { try { web.evaluateJavascript(code, null) } catch (_: Throwable) {} }
    }

    private fun openMagnet(i: android.content.Intent?) {
        val m = i?.dataString ?: return
        if (m.startsWith("magnet:")) web.postDelayed({ web.evaluateJavascript("window.dispatchEvent(new CustomEvent('extopen',{detail:${org.json.JSONObject.quote(m)}}))", null) }, 1500)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openMagnet(intent)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.parseColor("#0C0B11")
        window.navigationBarColor = Color.parseColor("#0C0B11")

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#0C0B11"))
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0C0B11"))
        splash = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = android.view.Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0C0B11"))
        }
        root.addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(splash, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setContentView(root)
        ext = ExtEngine(this, root, web)

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.userAgentString = s.userAgentString + " StremioV3"
        WebView.setWebContentsDebuggingEnabled(true)

        web.addJavascriptInterface(NativeBridge(this), "StremioNative")
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                android.util.Log.d("V3Web", "${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                return true
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (!loaded) { loaded = true; splash.visibility = View.GONE; openMagnet(intent) }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    splash.visibility = View.VISIBLE
                    splash.text = "Gagal memuat UI: ${error.description}\nKetuk untuk ulangi."
                    splash.setOnClickListener { startWeb() }
                }
            }
        }

        // Jembatan event dari player native -> web
        PlayerBridge.listener = PlayerBridge.Listener { json ->
            web.post { web.evaluateJavascript("window.__stremioNative&&window.__stremioNative.event($json)", null) }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript(
                    "(function(){if(window.__extClose){window.__extClose();return 'ext';}var h=location.hash||'';return (h===''||h==='#/'||h==='#')?'root':'sub';})()"
                ) { r ->
                    if (r != null && r.contains("ext")) {
                    } else if (r != null && r.contains("root")) {
                        val now = System.currentTimeMillis()
                        if (now - lastBack < 2000) finishAndRemoveTask()
                        else { lastBack = now; Toast.makeText(this@MainActivity, "Tekan sekali lagi untuk keluar", Toast.LENGTH_SHORT).show() }
                    } else if (web.canGoBack()) web.goBack()
                    else { lastBack = System.currentTimeMillis(); web.loadUrl("${LocalServer.BASE}/index.html#/") }
                }
            }
        })

        startWeb()
    }

    private fun startWeb() {
        splash.text = ""
        Thread {
            val ok = Core.ensure(this)
            runOnUiThread {
                if (ok) web.loadUrl("${LocalServer.BASE}/index.html#/")
                else {
                    splash.text = "Stremio v4: server lokal gagal mulai (port ${LocalServer.PORT} dipakai app lain?).\nKetuk untuk ulangi."
                    splash.setOnClickListener { startWeb() }
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.show(WindowInsetsCompat.Type.systemBars())
    }

    override fun onDestroy() {
        PlayerBridge.listener = null
        try { web.removeJavascriptInterface("StremioNative"); web.destroy() } catch (_: Throwable) {}
        super.onDestroy()
    }
}
