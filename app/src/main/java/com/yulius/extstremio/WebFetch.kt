package com.yulius.extstremio

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Uses a hidden WebView on the ext.to origin as the HTTP client, so TLS, User-Agent and cookies are the
 * browser's own. Two modes:
 *  - navigate(): a real page load, then the rendered HTML is read from the DOM (most browser-like).
 *  - fetch(): fetch() inside the page (fast; used for the magnet POST and as a quick first try for GET).
 */
object WebFetch {
    private val main = Handler(Looper.getMainLooper())
    private val counter = AtomicInteger(0)
    private val pending = ConcurrentHashMap<Int, CompletableFuture<Pair<Int, String>>>()
    private val lock = Any()
    /** fetch() boleh paralel (read); pindah halaman sendirian (write). */
    private val pageLock = ReentrantReadWriteLock()
    private var host: ViewGroup? = null
    private val challengeBody = Regex("challenge-platform|cf-chl", RegexOption.IGNORE_CASE)

    @Volatile private var web: WebView? = null
    @Volatile private var ready: CompletableFuture<Boolean>? = null
    @Volatile private var loadedBase: String = ""
    @Volatile private var navFuture: CompletableFuture<Pair<Int, String>>? = null
    @Volatile private var navStatus: Int = 200
    @Volatile var lastTitle: String = ""

    class Bridge {
        @JavascriptInterface
        fun done(id: Int, status: Int, body: String) {
            pending.remove(id)?.complete(Pair(status, body))
        }

        @JavascriptInterface
        fun fail(id: Int, msg: String) {
            pending.remove(id)?.completeExceptionally(RuntimeException(msg))
        }
    }

    fun warm(base: String) {
        val start = System.currentTimeMillis()
        val ok = ensureReady(base)
        Live.log("Mesin web " + (if (ok) "siap" else "BELUM lolos (buka Pantau LIVE)") + " " + (System.currentTimeMillis() - start) + " ms")
    }

    /** Menampilkan browser mesin di layar (dipanggil di main thread). */
    fun attach(view: ViewGroup) {
        host = view
        web?.let { show(it) }
    }

    fun detach(view: ViewGroup) {
        if (host !== view) return
        view.removeAllViews()
        host = null
    }

    private fun show(w: WebView) {
        (w.parent as? ViewGroup)?.removeView(w)
        host?.addView(w, ViewGroup.LayoutParams(-1, -1))
    }

    fun reset() {
        synchronized(lock) { ready = null }
        main.post {
            try {
                (web?.parent as? ViewGroup)?.removeView(web)
                web?.destroy()
            } catch (e: Throwable) { }
            web = null
        }
    }

    private fun ensureReady(base: String): Boolean {
        val f = synchronized(lock) {
            val cur = ready
            if (cur != null && loadedBase == base) cur else startLoad(base)
        }
        val ok = try { f.get(30, TimeUnit.SECONDS) } catch (e: Exception) { false }
        if (!ok) synchronized(lock) { if (ready === f) ready = null }
        return ok
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startLoad(base: String): CompletableFuture<Boolean> {
        val f = CompletableFuture<Boolean>()
        ready = f
        loadedBase = base
        main.post {
            try {
                (web?.parent as? ViewGroup)?.removeView(web)
                web?.destroy()
                val w = WebView(Store.appCtx())
                w.settings.javaScriptEnabled = true
                w.settings.domStorageEnabled = true
                CookieManager.getInstance().setAcceptCookie(true)
                w.addJavascriptInterface(Bridge(), "AndroidBridge")
                w.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                        navStatus = 200
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                        if (request.isForMainFrame) navStatus = errorResponse.statusCode
                    }

                    // renderer dimatikan sistem: buang WebView, request berikutnya membuat yang baru
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        synchronized(lock) { if (ready === f) ready = null }
                        f.complete(false)
                        navFuture?.completeExceptionally(RuntimeException("renderer gone"))
                        for (p in pending.values) p.completeExceptionally(RuntimeException("renderer gone"))
                        pending.clear()
                        if (web === view) web = null
                        view.destroy()
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        val nf = navFuture
                        if (nf != null && !nf.isDone) harvest(view, nf, 0) else waitPastChallenge(view, f, 0)
                    }
                }
                w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                w.resumeTimers()
                web = w
                // beri ukuran walau tidak tampil, agar halaman diproses seperti browser biasa
                w.layout(0, 0, 1080, 1920)
                show(w)
                w.loadUrl("$base/")
            } catch (e: Throwable) {
                f.complete(false)
            }
        }
        return f
    }

    private fun waitPastChallenge(view: WebView, f: CompletableFuture<Boolean>, tries: Int) {
        if (f.isDone) return
        view.evaluateJavascript("document.title") { t ->
            lastTitle = t ?: ""
            val challenged = lastTitle.lowercase().contains("just a moment")
            if (challenged && tries < 20) {
                main.postDelayed({ waitPastChallenge(view, f, tries + 1) }, 1000)
            } else {
                f.complete(!challenged)
            }
        }
    }

    /** Reads the rendered HTML once the page is past any Cloudflare check. */
    private fun harvest(view: WebView, nf: CompletableFuture<Pair<Int, String>>, tries: Int) {
        if (nf.isDone) return
        view.evaluateJavascript("document.title") { t ->
            lastTitle = t ?: ""
            val titleChallenge = lastTitle.lowercase().contains("just a moment")
            if (titleChallenge) {
                retryHarvest(view, nf, tries)
            } else {
                view.evaluateJavascript("document.documentElement.outerHTML") { h ->
                    val html = try { JSONArray("[" + (h ?: "\"\"") + "]").getString(0) } catch (e: Exception) { "" }
                    val st = navStatus
                    if ((st == 403 || st == 503) && challengeBody.containsMatchIn(html)) {
                        retryHarvest(view, nf, tries)
                    } else {
                        nf.complete(Pair(st, html))
                    }
                }
            }
        }
    }

    private fun retryHarvest(view: WebView, nf: CompletableFuture<Pair<Int, String>>, tries: Int) {
        if (tries < 20) {
            main.postDelayed({ harvest(view, nf, tries + 1) }, 1000)
        } else {
            nf.completeExceptionally(ProviderError("challenge", "Needs a quick check"))
        }
    }

    /** Real page load; returns (HTTP status, rendered HTML). */
    fun navigate(base: String, url: String): Pair<Int, String> = pageLock.write {
        Live.log("Buka halaman " + url.removePrefix(base))
        if (!ensureReady(base)) throw ProviderError("challenge", "Needs a quick check")
        val nf = CompletableFuture<Pair<Int, String>>()
        navFuture = nf
        try {
            main.post {
                navStatus = 200
                web?.loadUrl(url)
            }
            nf.get(40, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            val c = e.cause
            if (c is ProviderError) throw c
            throw ProviderError("network", c?.message ?: "navigation failed")
        } catch (e: TimeoutException) {
            throw ProviderError("timeout", "Timed out")
        } finally {
            navFuture = null
        }
    }

    /** fetch() inside the page. Returns (HTTP status, body). */
    fun fetch(base: String, url: String, method: String, body: String?, contentType: String?): Pair<Int, String> = pageLock.read {
        if (!ensureReady(base)) throw ProviderError("challenge", "Needs a quick check")
        val id = counter.incrementAndGet()
        val fut = CompletableFuture<Pair<Int, String>>()
        pending[id] = fut
        val headers = JSONObject()
        if (contentType != null) headers.put("Content-Type", contentType)
        val opts = JSONObject().put("method", method).put("credentials", "include").put("headers", headers)
        if (body != null) opts.put("body", body)
        val js = "fetch(" + JSONObject.quote(url) + ", " + opts.toString() +
            ").then(function(r){return r.text().then(function(t){AndroidBridge.done(" + id + ", r.status, t);});})" +
            ".catch(function(e){AndroidBridge.fail(" + id + ", String(e));});"
        main.post { web?.evaluateJavascript(js, null) }
        try {
            fut.get(20, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw ProviderError("network", e.cause?.message ?: "fetch failed")
        } catch (e: TimeoutException) {
            pending.remove(id)
            throw ProviderError("timeout", "Timed out")
        }
    }
}
