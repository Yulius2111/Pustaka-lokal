package com.stremio.v3

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

/** Objek JS `StremioNative` di WebView. Dipakai oleh NativeVideo (stremio-web) untuk memutar lewat KataKlik. */
class NativeBridge(activity: Activity) {
    private val ref = WeakReference(activity)

    @JavascriptInterface
    fun version(): String = "stremio-v3"

    /** req: {url?, infoHash?, fileIdx?, trackers[], title, startMs, season?, episode?, filename?, mustInclude[]} */
    @JavascriptInterface
    fun play(json: String) {
        val gen = ++PlayerBridge.generation
        Thread {
            try {
                val j = JSONObject(json)
                var url = j.optString("url", "")
                val hash = j.optString("infoHash", "")
                if (hash.isNotEmpty()) {
                    val eng = Core.engine()
                    val trackers = ArrayList<String>()
                    j.optJSONArray("trackers")?.let { a -> for (i in 0 until a.length()) trackers.add(a.optString(i)) }
                    PlayerBridge.status("Menghubungkan ke jaringan torrent...")
                    val e = eng.prepare(hash, trackers, 150_000) { PlayerBridge.status(it) }
                    if (gen != PlayerBridge.generation) return@Thread
                    if (e == null) { PlayerBridge.error("Torrent tidak ditemukan atau tidak ada peer."); return@Thread }
                    val must = ArrayList<String>()
                    j.optJSONArray("mustInclude")?.let { a -> for (i in 0 until a.length()) must.add(a.optString(i)) }
                    val idx = eng.guessFile(
                        e,
                        if (j.has("fileIdx") && !j.isNull("fileIdx")) j.optInt("fileIdx") else null,
                        j.optString("filename", "").ifEmpty { null },
                        if (j.has("season") && !j.isNull("season")) j.optInt("season") else null,
                        if (j.has("episode") && !j.isNull("episode")) j.optInt("episode") else null,
                        must
                    )
                    if (idx < 0) { PlayerBridge.error("File video tidak ditemukan di torrent."); return@Thread }
                    eng.waitInitialBuffer(e, idx, 6L * 1024 * 1024, 90_000) { PlayerBridge.status(it) }
                    if (gen != PlayerBridge.generation) return@Thread
                    url = "${LocalServer.BASE}/$hash/$idx"
                }
                if (url.isEmpty()) { PlayerBridge.error("Stream tidak punya URL."); return@Thread }
                val act = ref.get()
                if (act == null) { PlayerBridge.error("Aplikasi tidak aktif."); return@Thread }
                val title = j.optString("title", "Video")
                val start = j.optLong("startMs", 0L)
                act.runOnUiThread {
                    val v = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
                    v.putExtra("title", title)
                    if (start > 0) v.putExtra("position", start.toInt())
                    act.startActivity(Intent.createChooser(v, "Putar dengan"))
                    PlayerBridge.started()
                }
            } catch (t: Throwable) {
                PlayerBridge.error("Gagal memutar: ${t.message}")
            }
        }.start()
    }

    /** Batalkan persiapan yang sedang berjalan (mis. pengguna kembali sebelum buffer siap). */
    @JavascriptInterface
    fun stop() {
        PlayerBridge.generation++
    }

    @JavascriptInterface
    fun extSearch(q: String) { (ref.get() as? MainActivity)?.ext?.search(q) }

    @JavascriptInterface
    fun extPick(i: Int) { (ref.get() as? MainActivity)?.ext?.pick(i) }

    @JavascriptInterface
    fun extFiles(m: String) { (ref.get() as? MainActivity)?.ext?.files(m) }

    @JavascriptInterface
    fun extWeb(on: Boolean) { (ref.get() as? MainActivity)?.ext?.show(on) }

    // ---- Tab Offline (eksperimen, terisolasi) ----
    @JavascriptInterface
    fun offlineAccess(): Boolean = try { ref.get()?.let { OfflineScan.hasAccess(it) } ?: false } catch (_: Throwable) { false }

    @JavascriptInterface
    fun offlineRequest() {
        val a = ref.get() ?: return
        a.runOnUiThread { try { OfflineScan.request(a) } catch (_: Throwable) {} }
    }

    /** Hasil dikirim ke web sebagai event 'offlinescan' dengan detail {files:[...]} atau {error:"..."}. */
    @JavascriptInterface
    fun offlineScan(minMb: Int) {
        val act = ref.get() as? MainActivity ?: return
        Thread {
            val detail = try {
                JSONObject().put("files", OfflineScan.scan(minMb.coerceAtLeast(1) * 1048576L, ref.get()))
            } catch (t: Throwable) {
                JSONObject().put("files", JSONArray()).put("error", t.message ?: "gagal memindai")
            }
            act.js("window.dispatchEvent(new CustomEvent('offlinescan',{detail:$detail}))")
        }.start()
    }

    @JavascriptInterface
    fun exitApp() {
        ref.get()?.runOnUiThread { ref.get()?.finishAndRemoveTask() }
    }
}
