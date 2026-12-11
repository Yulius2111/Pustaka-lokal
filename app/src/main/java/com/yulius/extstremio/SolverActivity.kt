package com.yulius.extstremio

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The user passes the Cloudflare check in a real WebView (nothing is scripted or clicked).
 * Once a cf_clearance cookie exists, the host, the WebView's User-Agent and the cookie are stored.
 */
class SolverActivity : Activity() {
    private lateinit var web: WebView
    private val handler = Handler(Looper.getMainLooper())
    private var done = false
    private val startedAt = System.currentTimeMillis()

    private val poll = object : Runnable {
        override fun run() {
            if (done || isFinishing) return
            check(web.url ?: Store.domain)
            if (!done) handler.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        val url = Store.domain + "/"

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val caption = TextView(this).apply {
            text = "Cloudflare sedang mengecek bahwa kamu manusia. Kalau ada kotak, ketuk. Halaman ini tutup otomatis kalau berhasil."
            setPadding(32, 48, 32, 24)
            setTextColor(Color.BLACK)
        }
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, finishedUrl: String) {
                check(finishedUrl)
            }
        }
        root.addView(caption, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        web.loadUrl(url)
        handler.postDelayed(poll, 1500)
    }

    private fun check(url: String) {
        if (done) return
        val host = Uri.parse(Store.domain).host ?: return
        val cookies = CookieManager.getInstance().getCookie(Store.domain + "/") ?: CookieManager.getInstance().getCookie(url) ?: ""
        if (!cookies.contains("cf_clearance")) return
        done = true
        Store.saveClearance(host, web.settings.userAgentString, cookies)
        WebFetch.reset()
        Toast.makeText(this, "Cloudflare lolos. Tersimpan.", Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }
}
