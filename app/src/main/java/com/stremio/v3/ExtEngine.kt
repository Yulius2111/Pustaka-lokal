package com.stremio.v3

import android.net.Uri
import android.webkit.*
import android.widget.FrameLayout
import com.yulius.extstremio.Store
import org.json.JSONArray
import org.json.JSONObject

class ExtEngine(private val act: MainActivity, root: FrameLayout, private val ui: WebView) {
    private val browser = WebView(act)
    init {
        Store.init(act)
        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true
        browser.addJavascriptInterface(this, "ExtOut")
        browser.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) {
                val js = act.assets.open("ext.js").bufferedReader().readText().replace("__SETTINGS__", Store.settingsJson(false))
                v.evaluateJavascript(js, null)
            }
        }
        root.addView(browser, 0, FrameLayout.LayoutParams(-1, -1))
    }
    fun show(on: Boolean) = act.runOnUiThread {
        val h = act.resources.displayMetrics.heightPixels / 2
        browser.layoutParams = FrameLayout.LayoutParams(-1, if (on) h else -1, android.view.Gravity.BOTTOM)
        if (on) browser.bringToFront() else ui.bringToFront()
    }
    fun search(q: String) = act.runOnUiThread { browser.loadUrl(Store.domain + "/browse/?q=" + Uri.encode(q)) }
    fun pick(i: Int) = act.runOnUiThread { browser.evaluateJavascript("window.__mg($i)", null) }

    @JavascriptInterface
    fun post(json: String) = act.runOnUiThread { ui.evaluateJavascript("window.dispatchEvent(new CustomEvent('ext',{detail:$json}))", null) }

    private val session by lazy { org.libtorrent4j.SessionManager().also { it.start() } }
    @Volatile private var gen = 0

    fun files(magnet: String) {
        val g = ++gen
        fun send(o: JSONObject) { if (g == gen) post(o.put("m", magnet).toString()) }
        Thread {
            try {
                val data = session.fetchMagnet(magnet, 60, act.cacheDir)
                    ?: throw Exception("Belum ada peer (60 detik). Coba torrent lain.")
                val f = org.libtorrent4j.TorrentInfo.bdecode(data).files()
                val a = JSONArray()
                for (i in 0 until f.numFiles()) a.put(JSONObject().put("i", i).put("name", f.filePath(i).substringAfterLast('/')).put("size", f.fileSize(i)))
                send(JSONObject().put("t", "files").put("files", a))
            } catch (e: Throwable) {
                send(JSONObject().put("t", "perr").put("text", e.message))
            }
        }.start()
    }
}
