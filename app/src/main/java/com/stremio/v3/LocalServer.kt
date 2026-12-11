package com.stremio.v3

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Server HTTP lokal di 127.0.0.1:11470 (hanya loopback).
 *  1) Menyajikan UI stremio-web dari assets/web  (origin sama dengan server stream, tanpa CORS/mixed content).
 *  2) Meniru API server stream Stremio yang dipakai stremio-core: /settings, /network-info, /device-info,
 *     /casting, /{hash}/create, /{hash}/{idx} (Range), stats.json, remove.
 * Mesin unduh = TorrentEngine (libtorrent native).
 */
class LocalServer(private val ctx: Context, private val engine: TorrentEngine) {

    companion object {
        const val PORT = 11470
        const val BASE = "http://127.0.0.1:$PORT"
        private const val TAG = "V3Server"
    }

    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile var running = false
    private val settings = JSONObject()
    private val hashRx = Regex("^[0-9a-fA-F]{40}$")

    init {
        val root = engine.baseDir.absolutePath
        settings.put("serverVersion", "4.20.8")
        settings.put("appPath", root)
        settings.put("cacheRoot", root)
        settings.put("cacheSize", 5368709120.0)
        settings.put("btMaxConnections", 200)
        settings.put("btHandshakeTimeout", 20000)
        settings.put("btRequestTimeout", 4000)
        settings.put("btDownloadSpeedSoftLimit", 2621440.0)
        settings.put("btDownloadSpeedHardLimit", 3670016.0)
        settings.put("btMinPeersForStable", 5)
        settings.put("remoteHttps", "")
        settings.put("proxyStreamsEnabled", false)
        settings.put("transcodeProfile", JSONObject.NULL)
    }

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 64)
            server = ss
            running = true
            pool.execute {
                while (running) {
                    try {
                        val s = ss.accept()
                        pool.execute { handle(s) }
                    } catch (e: IOException) {
                        if (running) Log.w(TAG, "accept", e)
                    }
                }
            }
            Log.i(TAG, "server mulai di $BASE")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "server gagal mulai (port $PORT dipakai?)", t)
            false
        }
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: Throwable) {}
    }

    // ---------------------------------------------------------------- HTTP dasar

    private class Req(val method: String, val path: String, val query: Map<String, List<String>>, val headers: Map<String, String>, val body: ByteArray)

    private fun readLine(i: BufferedInputStream): String? {
        val sb = ByteArrayOutputStream()
        while (true) {
            val c = i.read()
            if (c < 0) return if (sb.size() == 0) null else sb.toString("ISO-8859-1")
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.write(c)
            if (sb.size() > 16384) return null
        }
        return sb.toString("ISO-8859-1")
    }

    private fun parse(s: Socket): Req? {
        val i = BufferedInputStream(s.getInputStream(), 8192)
        val line = readLine(i) ?: return null
        val parts = line.split(" ")
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val h = readLine(i) ?: break
            if (h.isEmpty()) break
            val k = h.indexOf(':')
            if (k > 0) headers[h.substring(0, k).trim().lowercase()] = h.substring(k + 1).trim()
        }
        val target = parts[1]
        val qi = target.indexOf('?')
        val rawPath = if (qi >= 0) target.substring(0, qi) else target
        val q = LinkedHashMap<String, MutableList<String>>()
        if (qi >= 0) for (kv in target.substring(qi + 1).split('&')) {
            if (kv.isEmpty()) continue
            val e = kv.indexOf('=')
            val k = URLDecoder.decode(if (e >= 0) kv.substring(0, e) else kv, "UTF-8")
            val v = if (e >= 0) URLDecoder.decode(kv.substring(e + 1), "UTF-8") else ""
            q.getOrPut(k) { ArrayList() }.add(v)
        }
        var body = ByteArray(0)
        val cl = headers["content-length"]?.toIntOrNull() ?: 0
        if (cl > 0) {
            val b = ByteArray(minOf(cl, 4 * 1024 * 1024))
            var n = 0
            while (n < b.size) { val r = i.read(b, n, b.size - n); if (r <= 0) break; n += r }
            body = b.copyOf(n)
        }
        val path = try { URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { rawPath }
        return Req(parts[0].uppercase(), path, q, headers, body)
    }

    private fun head(o: OutputStream, code: Int, msg: String, extra: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 $code $msg\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n")
        sb.append("Access-Control-Allow-Headers: *\r\n")
        sb.append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
        sb.append("Connection: close\r\n")
        for ((k, v) in extra) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("\r\n")
        o.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun sendBytes(o: OutputStream, code: Int, type: String, data: ByteArray, headOnly: Boolean, cache: String? = null) {
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = type
        h["Content-Length"] = data.size.toString()
        h["Cache-Control"] = cache ?: "no-store"
        head(o, code, if (code == 200) "OK" else if (code == 204) "No Content" else if (code == 404) "Not Found" else "Error", h)
        if (!headOnly) o.write(data)
        o.flush()
    }

    private fun sendJson(o: OutputStream, code: Int, j: Any, headOnly: Boolean = false) =
        sendBytes(o, code, "application/json; charset=utf-8", j.toString().toByteArray(Charsets.UTF_8), headOnly)

    private fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html; charset=utf-8"
        "js", "mjs" -> "application/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "json", "map", "webmanifest" -> "application/json; charset=utf-8"
        "wasm" -> "application/wasm"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "ico" -> "image/x-icon"
        "ttf" -> "font/ttf"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "txt" -> "text/plain; charset=utf-8"
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        else -> "application/octet-stream"
    }

    // ---------------------------------------------------------------- routing

    private fun handle(s: Socket) {
        try {
            s.tcpNoDelay = true
            s.soTimeout = 0
            val req = parse(s) ?: return
            val o = s.getOutputStream()
            route(s, o, req)
            try { o.flush() } catch (_: Throwable) {}
        } catch (_: IOException) {
        } catch (t: Throwable) {
            Log.w(TAG, "handle", t)
        } finally {
            try { s.close() } catch (_: Throwable) {}
        }
    }

    private fun route(s: Socket, o: OutputStream, r: Req) {
        val headOnly = r.method == "HEAD"
        if (r.method == "OPTIONS") { head(o, 204, "No Content", mapOf("Content-Length" to "0")); return }
        val seg = r.path.split('/').filter { it.isNotEmpty() }

        when {
            r.path == "/settings" -> {
                if (r.method == "POST") {
                    try {
                        val j = JSONObject(String(r.body, Charsets.UTF_8))
                        for (k in j.keys()) if (k != "cacheRoot") settings.put(k, j.get(k))
                    } catch (_: Throwable) {}
                    sendJson(o, 200, JSONObject().put("success", true))
                } else {
                    sendJson(o, 200, settingsResponse(), headOnly)
                }
            }
            r.path == "/network-info" -> sendJson(o, 200, JSONObject().put("availableInterfaces", JSONArray().put("127.0.0.1")), headOnly)
            r.path == "/device-info" -> sendJson(o, 200, JSONObject().put("availableHardwareAccelerations", JSONArray()), headOnly)
            r.path == "/casting" -> sendJson(o, 200, JSONArray(), headOnly)
            r.path == "/stats.json" -> sendJson(o, 200, JSONObject(), headOnly)
            r.path == "/heartbeat" -> sendJson(o, 200, JSONObject().put("success", true), headOnly)
            r.path == "/removeAll" -> { engine.removeAll(); sendJson(o, 200, JSONObject().put("success", true)) }
            r.path == "/opensubHash" -> sendJson(o, 200, JSONObject().put("error", "tidak didukung"), headOnly)
            seg.size == 2 && hashRx.matches(seg[0]) && seg[1] == "create" -> create(o, seg[0], r)
            seg.size == 2 && hashRx.matches(seg[0]) && seg[1] == "remove" -> { engine.remove(seg[0], true); sendJson(o, 200, JSONObject().put("success", true)) }
            seg.size == 2 && hashRx.matches(seg[0]) && seg[1] == "stats.json" -> stats(o, seg[0], -1)
            seg.size == 3 && hashRx.matches(seg[0]) && seg[2] == "stats.json" -> stats(o, seg[0], seg[1].toIntOrNull() ?: -1)
            seg.size == 2 && hashRx.matches(seg[0]) && (seg[1].toIntOrNull() != null) -> stream(s, o, r, seg[0], seg[1].toInt())
            r.path == "/localfile" -> localFile(s, o, r)
            r.method == "GET" || headOnly -> staticFile(o, r.path, headOnly)
            else -> sendJson(o, 404, JSONObject().put("error", "not found"))
        }
    }

    private fun settingsResponse(): JSONObject {
        val opts = JSONArray()
        opts.put(JSONObject().put("id", "cacheSize").put("label", "CACHING").put("type", "select").put("class", "caching").put("icon", true)
            .put("selections", JSONArray()
                .put(JSONObject().put("name", "2GB").put("val", 2147483648.0))
                .put(JSONObject().put("name", "5GB").put("val", 5368709120.0))
                .put(JSONObject().put("name", "10GB").put("val", 10737418240.0))
                .put(JSONObject().put("name", "20GB").put("val", 21474836480.0))))
        return JSONObject().put("options", opts).put("values", settings).put("baseUrl", BASE)
    }

    private fun staticFile(o: OutputStream, path: String, headOnly: Boolean) {
        var p = path.trimStart('/')
        if (p.isEmpty()) p = "index.html"
        if (p.contains("..")) { sendJson(o, 404, JSONObject().put("error", "bad path")); return }
        try {
            val data = ctx.assets.open("web/$p").use { it.readBytes() }
            val cache = if (p.endsWith(".html") || p.endsWith("sw.js")) "no-cache" else "public, max-age=86400"
            sendBytes(o, 200, mime(p), data, headOnly, cache)
        } catch (_: java.io.FileNotFoundException) {
            sendJson(o, 404, JSONObject().put("error", "not found"), headOnly)
        }
    }

    // ---------------------------------------------------------------- file lokal (tab Offline)

    /** Menyajikan file video di penyimpanan HP lewat loopback (dengan Range) supaya player eksternal bisa membukanya. */
    private fun localFile(s: Socket, o: OutputStream, r: Req) {
        val path = r.query["p"]?.firstOrNull()
        val f = if (path.isNullOrEmpty()) null else java.io.File(path)
        val allowed = try {
            val c = f?.canonicalPath ?: ""
            f != null && (c.startsWith("/storage/") || c.startsWith("/sdcard/") || c.startsWith("/mnt/")) &&
                f.name.substringAfterLast('.', "").lowercase() in OfflineScan.VIDEO_EXT && f.isFile && f.canRead()
        } catch (_: Throwable) { false }
        if (!allowed || f == null) { sendJson(o, 404, JSONObject().put("error", "file tidak ada")); return }

        val size = f.length()
        var start = 0L
        var end = size - 1
        var partial = false
        r.headers["range"]?.let { rg ->
            val m = Regex("bytes=(\\d*)-(\\d*)").find(rg)
            if (m != null) {
                val a = m.groupValues[1]
                val b = m.groupValues[2]
                if (a.isEmpty() && b.isNotEmpty()) { start = maxOf(0L, size - b.toLong()) }
                else if (a.isNotEmpty()) { start = a.toLong(); if (b.isNotEmpty()) end = minOf(end, b.toLong()) }
                partial = true
            }
        }
        if (size == 0L || start >= size || start > end) {
            head(o, 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$size", "Content-Length" to "0"))
            return
        }
        val len = end - start + 1
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = mime(f.name)
        h["Accept-Ranges"] = "bytes"
        h["Content-Length"] = len.toString()
        h["Cache-Control"] = "no-store"
        if (partial) h["Content-Range"] = "bytes $start-$end/$size"
        head(o, if (partial) 206 else 200, if (partial) "Partial Content" else "OK", h)
        o.flush()
        if (r.method == "HEAD") return

        java.io.RandomAccessFile(f, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(256 * 1024)
            var remaining = len
            while (remaining > 0 && running && !s.isClosed) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n <= 0) break
                o.write(buf, 0, n)
                remaining -= n
            }
        }
        o.flush()
    }

    // ---------------------------------------------------------------- torrent

    private fun trackersFrom(r: Req, body: JSONObject?): List<String> {
        val out = LinkedHashSet<String>()
        r.query["tr"]?.forEach { out.add(it.removePrefix("tracker:")) }
        val ps = body?.optJSONObject("peerSearch")?.optJSONArray("sources")
        if (ps != null) for (i in 0 until ps.length()) {
            val v = ps.optString(i)
            if (v.startsWith("dht:")) continue
            out.add(v.removePrefix("tracker:"))
        }
        return out.toList()
    }

    private fun create(o: OutputStream, hash: String, r: Req) {
        val body = try { JSONObject(String(r.body, Charsets.UTF_8)) } catch (_: Throwable) { JSONObject() }
        val e = engine.prepare(hash, trackersFrom(r, body))
        if (e == null) { sendJson(o, 500, JSONObject().put("error", "torrent tidak ditemukan atau tidak ada peer")); return }
        var season: Int? = null
        var episode: Int? = null
        val g = body.optJSONObject("guessFileIdx")
        if (g != null) {
            if (g.has("season")) season = g.optInt("season")
            if (g.has("episode")) episode = g.optInt("episode")
        }
        val idx = engine.guessFile(e, null, null, season, episode)
        sendJson(o, 200, JSONObject().put("guessedFileIdx", idx).put("infoHash", hash))
    }

    private fun stats(o: OutputStream, hash: String, idx: Int) {
        val e = engine.entry(hash)
        if (e == null || e.info == null) { sendJson(o, 200, JSONObject().put("infoHash", hash).put("peers", 0)); return }
        val st = engine.stats(e)
        val files = JSONArray()
        for (f in engine.listFiles(e)) files.put(JSONObject().put("name", f.name).put("path", f.path).put("length", f.size).put("offset", f.offset))
        val j = JSONObject()
            .put("infoHash", hash)
            .put("name", e.info?.name() ?: "")
            .put("peers", st.peers).put("unchoked", st.peers).put("queued", 0).put("unique", st.peers)
            .put("connectionTries", 0).put("swarmPaused", false)
            .put("swarmConnections", st.peers).put("swarmSize", st.peers)
            .put("downloaded", st.downloaded).put("uploaded", 0)
            .put("downloadSpeed", st.downSpeed).put("uploadSpeed", st.upSpeed)
            .put("files", files)
        if (idx >= 0) {
            val f = engine.listFiles(e).getOrNull(idx)
            if (f != null) j.put("streamLen", f.size).put("streamName", f.name).put("streamProgress", st.progress.toDouble())
        }
        sendJson(o, 200, j)
    }

    private fun stream(s: Socket, o: OutputStream, r: Req, hash: String, idxIn: Int) {
        var e = engine.entry(hash)
        if (e == null || e.info == null) e = engine.prepare(hash, trackersFrom(r, null))
        if (e == null) { sendJson(o, 504, JSONObject().put("error", "torrent tidak tersedia")); return }
        val files = engine.listFiles(e)
        val idx = if (idxIn in files.indices) idxIn else engine.guessFile(e, null, null, null, null)
        val f = files.getOrNull(idx)
        if (f == null) { sendJson(o, 404, JSONObject().put("error", "file tidak ada")); return }
        engine.selectFile(e, idx)

        val size = f.size
        var start = 0L
        var end = size - 1
        var partial = false
        r.headers["range"]?.let { rg ->
            val m = Regex("bytes=(\\d*)-(\\d*)").find(rg)
            if (m != null) {
                val a = m.groupValues[1]
                val b = m.groupValues[2]
                if (a.isEmpty() && b.isNotEmpty()) { start = maxOf(0L, size - b.toLong()) }
                else if (a.isNotEmpty()) { start = a.toLong(); if (b.isNotEmpty()) end = minOf(end, b.toLong()) }
                partial = true
            }
        }
        if (start >= size || start > end) {
            head(o, 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$size", "Content-Length" to "0"))
            return
        }
        val len = end - start + 1
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = mime(f.name)
        h["Accept-Ranges"] = "bytes"
        h["Content-Length"] = len.toString()
        h["Cache-Control"] = "no-store"
        if (partial) h["Content-Range"] = "bytes $start-$end/$size"
        head(o, if (partial) 206 else 200, if (partial) "Partial Content" else "OK", h)
        o.flush()
        if (r.method == "HEAD") return

        val buf = ByteArray(256 * 1024)
        var pos = start
        var remaining = len
        while (remaining > 0 && running && !s.isClosed) {
            val want = minOf(buf.size.toLong(), remaining).toInt()
            val n = engine.readAt(e, idx, pos, buf, 0, want) { s.isClosed || !running }
            if (n <= 0) break
            o.write(buf, 0, n)
            pos += n
            remaining -= n
        }
        o.flush()
    }
}
