package com.yulius.extstremio

import android.annotation.SuppressLint
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Main screen of the engine. Top: the real ext.to site in a browser (hidden by default, shown when Cloudflare
 * needs a tap). Below: assets/finder.html, which scrapes the page the browser shows (ext.ts logic),
 * lists results as cards, and opens the magnet in Stremio.
 */
class FinderActivity : Activity() {
    private lateinit var browser: WebView
    private lateinit var panel: WebView
    private lateinit var toggle: Button
    private var panelReady = false
    private var lastHtml = ""
    private var lastUrl = ""
    private var webShown = false
    private var lastCf = ""

    inner class Bridge {
        @JavascriptInterface
        fun open(url: String) {
            runOnUiThread { browser.loadUrl(url) }
        }

        @JavascriptInterface
        fun magnet(m: String) {
            runOnUiThread { openMagnet(Uri.parse(m)) }
        }

        @JavascriptInterface
        fun showWeb() {
            runOnUiThread { setWeb(true) }
        }

        @JavascriptInterface
        fun getSettings(): String = Store.settingsJson(ServerService.running)

        @JavascriptInterface
        fun saveSettings(json: String) {
            try {
                if (Store.saveSettings(json)) runOnUiThread { recreate() }
            } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun solve() {
            runOnUiThread { startActivity(Intent(this@FinderActivity, SolverActivity::class.java)) }
        }

        @JavascriptInterface
        fun diag() {
            Thread {
                val msg = try { Diag.run() } catch (e: Throwable) { "Diagnosa gagal: ${e.message}" }
                runOnUiThread { panel.evaluateJavascript("window.onDiag&&window.onDiag(" + JSONObject.quote(msg) + ")", null) }
            }.start()
        }

        @JavascriptInterface
        fun server(on: Boolean) {
            runOnUiThread {
                if (on) startServerService()
                else startService(Intent(this@FinderActivity, ServerService::class.java).setAction(ServerService.ACTION_STOP))
            }
        }

        @JavascriptInterface
        fun copyUrl() {
            runOnUiThread { copyManifest() }
        }

        /** stremio:// would become https:// inside Stremio, so: copy the URL and open Stremio to paste it. */
        @JavascriptInterface
        fun install() {
            runOnUiThread {
                copyManifest()
                val launch = packageManager.getLaunchIntentForPackage("com.stremio.one")
                if (launch != null) {
                    Toast.makeText(this@FinderActivity, "URL disalin. Di Stremio: Addons, tambah, tempel URL.", Toast.LENGTH_LONG).show()
                    startActivity(launch)
                } else {
                    Toast.makeText(this@FinderActivity, "URL disalin. Buka Stremio lalu tempel di Addons.", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun installWeb() {
            runOnUiThread {
                val link = "https://web.stremio.com/#/addons?addon=" + Uri.encode(manifestUrl())
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun battery() {
            runOnUiThread {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Exception) { }
                }
            }
        }
    }

    private fun manifestUrl() = Store.shareUrl().ifEmpty { Store.localUrl }

    private fun copyManifest() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("manifest", manifestUrl()))
        Toast.makeText(this, "URL disalin", Toast.LENGTH_SHORT).show()
    }

    private fun startServerService() {
        if (!ServerService.running) startForegroundService(Intent(this, ServerService::class.java))
    }

    /** Stremio first; any app that handles magnet links if Stremio is not there. */
    private fun openMagnet(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, uri)
        try {
            startActivity(Intent(intent).setClassName(this, "com.stremio.v3.ParseActivity"))
        } catch (e: Exception) {
            try {
                startActivity(intent)
            } catch (e2: Exception) {
                Toast.makeText(this, "Tidak ada app yang bisa membuka magnet", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setWeb(show: Boolean) {
        webShown = show
        val lp = browser.layoutParams as LinearLayout.LayoutParams
        // hidden = 1px tall, not GONE, so the page keeps loading and feeding the panel
        lp.height = if (show) 0 else 1
        lp.weight = if (show) 1f else 0f
        browser.layoutParams = lp
        toggle.text = if (show) "Sembunyikan web" else "Tampilkan web"
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        CookieManager.getInstance().setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        lastCf = Store.cfCookie

        browser = WebView(this)
        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, true)
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.scheme == "magnet") {
                    openMagnet(request.url)
                    return true
                }
                return false
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                finish()
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                saveClearanceIfAny(url)
                push()
            }
        }

        panel = WebView(this)
        panel.settings.javaScriptEnabled = true
        panel.settings.domStorageEnabled = true
        panel.setBackgroundColor(0xFF0C0D12.toInt())
        panel.addJavascriptInterface(Bridge(), "Android")
        panel.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.scheme == "magnet") {
                    openMagnet(request.url)
                    return true
                }
                return false
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                finish()
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                panelReady = true
                if (lastHtml.isNotEmpty()) send()
            }
        }
        val html = assets.open("finder.html").bufferedReader().use { it.readText() }
        panel.loadDataWithBaseURL(Store.domain + "/", html, "text/html", "UTF-8", null)

        toggle = Button(this).apply { isAllCaps = false }
        toggle.setOnClickListener { setWeb(!webShown) }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(toggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(browser, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2f))
        setContentView(root)
        setWeb(false)
        val q = intent.getStringExtra("q") ?: ""
        browser.loadUrl(Store.domain + if (q.isEmpty()) "/" else "/browse/?q=" + Uri.encode(q))
    }

    /** Browsing here also passes the check for Tes cari and Diagnosa: keep the clearance. */
    private fun saveClearanceIfAny(url: String) {
        val host = try { java.net.URL(url).host.lowercase() } catch (e: Exception) { return }
        val cookies = CookieManager.getInstance().getCookie(url) ?: return
        if (cookies.contains("cf_clearance") && cookies != Store.cfCookie) {
            Store.saveClearance(host, browser.settings.userAgentString, cookies)
            WebFetch.reset()
        }
    }

    private fun push() {
        browser.evaluateJavascript("document.documentElement.outerHTML") { h ->
            lastHtml = try { JSONArray("[" + (h ?: "\"\"") + "]").getString(0) } catch (e: Exception) { "" }
            lastUrl = browser.url ?: ""
            if (panelReady) send()
        }
    }

    private fun send() {
        panel.evaluateJavascript(
            "window.onPage&&window.onPage(" + JSONObject.quote(lastHtml) + "," + JSONObject.quote(lastUrl) + ")",
            null,
        )
    }

    override fun onResume() {
        super.onResume()
        if (Store.cfCookie != lastCf) {
            lastCf = Store.cfCookie
            if (::browser.isInitialized) browser.reload()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (browser.canGoBack()) browser.goBack() else super.onBackPressed()
    }
}
