package com.stremio.v3

import android.content.Context
import android.util.Log
import com.frostwire.jlibtorrent.Priority
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.Sha1Hash
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.TorrentInfo
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Mesin torrent NATIVE (libtorrent lewat jlibtorrent). Menggantikan server stream Rust/vcpkg yang
 * gagal dibuild di V2: tidak ada Rust, vcpkg, atau NDK yang perlu dikompilasi, cukup AAR dari Maven.
 *
 * Alur: prepare(infoHash) -> metadata didapat -> pilih file -> piece di depan posisi baca diberi
 * deadline (prioritas streaming) -> readAt() menunggu piece lalu membaca dari file di disk.
 */
class TorrentEngine(private val ctx: Context) {

    class Entry(val hash: String) {
        @Volatile var info: TorrentInfo? = null
        @Volatile var handle: TorrentHandle? = null
        @Volatile var activeFile: Int = -1
        @Volatile var lastUsed: Long = System.currentTimeMillis()
        val trackers = LinkedHashSet<String>()
        // posisi jendela prioritas terakhir (supaya tidak memanggil JNI berlebihan)
        @Volatile var winPiece: Int = -1
        @Volatile var winAt: Long = 0L
        val files = ConcurrentHashMap<Int, RandomAccessFile>()
    }

    class FileInfo(val index: Int, val path: String, val name: String, val size: Long, val offset: Long)

    private val tag = "V3Torrent"
    private val session = SessionManager()
    private val entries = ConcurrentHashMap<String, Entry>()
    @Volatile private var started = false

    val baseDir: File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "torrents").also { it.mkdirs() }

    @Synchronized
    fun start() {
        if (started) return
        try {
            session.start()
            started = true
            Log.i(tag, "libtorrent mulai")
        } catch (t: Throwable) {
            Log.e(tag, "libtorrent gagal mulai", t)
        }
    }

    fun isStarted() = started

    private fun cleanHash(h: String) = h.trim().lowercase()

    fun entry(hash: String): Entry? = entries[cleanHash(hash)]

    /** Siapkan torrent: gabung swarm, tunggu metadata (blocking). Mengembalikan null jika gagal/timeout. */
    fun prepare(infoHash: String, trackers: List<String>, timeoutMs: Long = 120_000, onStatus: ((String) -> Unit)? = null): Entry? {
        start()
        if (!started) return null
        val hash = cleanHash(infoHash)
        if (hash.length != 40) return null
        val e = entries.getOrPut(hash) { Entry(hash) }
        e.lastUsed = System.currentTimeMillis()
        synchronized(e) {
            for (t in trackers) if (t.isNotBlank()) e.trackers.add(t.removePrefix("tracker:"))
            if (e.handle == null) {
                pruneOthers(hash)
                val sb = StringBuilder("magnet:?xt=urn:btih:").append(hash)
                for (t in e.trackers) if (t.startsWith("http") || t.startsWith("udp") || t.startsWith("wss")) {
                    sb.append("&tr=").append(URLEncoder.encode(t, "UTF-8"))
                }
                try {
                    session.download(sb.toString(), baseDir)
                } catch (t: Throwable) {
                    Log.e(tag, "download gagal", t)
                    return null
                }
            }
        }
        // tunggu handle + metadata
        val sha = try { Sha1Hash(hash) } catch (t: Throwable) { return null }
        val t0 = System.currentTimeMillis()
        var lastMsg = 0L
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            var h = e.handle
            if (h == null) {
                h = try { session.find(sha) } catch (_: Throwable) { null }
                if (h != null && h.isValid) e.handle = h
            }
            if (h != null && h.isValid) {
                val ti = try { h.torrentFile() } catch (_: Throwable) { null }
                if (ti != null && ti.isValid) {
                    e.info = ti
                    try { h.resume() } catch (_: Throwable) {}
                    return e
                }
                val now = System.currentTimeMillis()
                if (onStatus != null && now - lastMsg > 800) {
                    lastMsg = now
                    val peers = try { h.status().numPeers() } catch (_: Throwable) { 0 }
                    onStatus("Mencari metadata torrent... peers: $peers")
                }
            } else if (onStatus != null && System.currentTimeMillis() - lastMsg > 800) {
                lastMsg = System.currentTimeMillis()
                onStatus("Menghubungkan ke jaringan torrent...")
            }
            try { Thread.sleep(250) } catch (_: InterruptedException) { return null }
        }
        return null
    }

    fun listFiles(e: Entry): List<FileInfo> {
        val ti = e.info ?: return emptyList()
        val fs = ti.files()
        val out = ArrayList<FileInfo>()
        for (i in 0 until ti.numFiles()) {
            val p = fs.filePath(i)
            out.add(FileInfo(i, p, p.substringAfterLast('/'), fs.fileSize(i), fs.fileOffset(i)))
        }
        return out
    }

    private val videoExt = setOf("mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv", "3gp", "ogv")

    private fun isVideo(name: String) = videoExt.contains(name.substringAfterLast('.', "").lowercase())

    /** Pilih file yang diputar: fileIdx dari addon, nama file, SxxExx, atau file video terbesar. */
    fun guessFile(e: Entry, fileIdx: Int?, filename: String?, season: Int?, episode: Int?, mustInclude: List<String> = emptyList()): Int {
        val files = listFiles(e)
        if (files.isEmpty()) return -1
        if (fileIdx != null && fileIdx >= 0 && fileIdx < files.size) return fileIdx
        var cand = files.filter { isVideo(it.name) }
        if (cand.isEmpty()) cand = files
        if (mustInclude.isNotEmpty()) {
            val m = cand.filter { f -> mustInclude.any { rx -> try { Regex(rx, RegexOption.IGNORE_CASE).containsMatchIn(f.path) } catch (_: Exception) { false } } }
            if (m.isNotEmpty()) cand = m
        }
        if (!filename.isNullOrBlank()) {
            val fn = filename.lowercase()
            cand.firstOrNull { it.name.lowercase() == fn || it.path.lowercase().endsWith(fn) }?.let { return it.index }
        }
        if (season != null && episode != null) {
            val s = season.toString()
            val ep = episode.toString()
            val pats = listOf(
                Regex("s0*$s[ ._-]*e0*$ep(?!\\d)", RegexOption.IGNORE_CASE),
                Regex("(?<!\\d)0*${s}x0*$ep(?!\\d)", RegexOption.IGNORE_CASE),
                Regex("season[ ._-]*0*$s.*episode[ ._-]*0*$ep(?!\\d)", RegexOption.IGNORE_CASE)
            )
            for (rx in pats) {
                val hit = cand.filter { rx.containsMatchIn(it.path) }.maxByOrNull { it.size }
                if (hit != null) return hit.index
            }
            if (season == 1) {
                val rx = Regex("(?<![\\d])0*$ep(?![\\d])")
                val hit = cand.filter { rx.containsMatchIn(it.name) }.maxByOrNull { it.size }
                if (hit != null) return hit.index
            }
        }
        return cand.maxByOrNull { it.size }!!.index
    }

    /** Pilih file aktif: hanya file ini yang diunduh. */
    fun selectFile(e: Entry, idx: Int) {
        val ti = e.info ?: return
        val h = e.handle ?: return
        if (e.activeFile == idx) return
        e.activeFile = idx
        try {
            val arr = Array(ti.numFiles()) { if (it == idx) Priority.NORMAL else Priority.IGNORE }
            h.prioritizeFiles(arr)
            h.clearPieceDeadlines()
            e.winPiece = -1
        } catch (t: Throwable) { Log.e(tag, "selectFile", t) }
    }

    private fun lastPieceOfFile(ti: TorrentInfo, f: FileInfo): Int =
        (((f.offset + f.size - 1) / ti.pieceLength())).toInt().coerceAtMost(ti.numPieces() - 1)

    /** Beri deadline pada piece di depan posisi baca (jendela streaming). */
    private fun prioritizeWindow(e: Entry, ti: TorrentInfo, h: TorrentHandle, f: FileInfo, fromPiece: Int, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && fromPiece == e.winPiece && now - e.winAt < 2500) return
        val far = e.winPiece >= 0 && (fromPiece < e.winPiece || fromPiece > e.winPiece + 64)
        if (far) { try { h.clearPieceDeadlines() } catch (_: Throwable) {} }
        e.winPiece = fromPiece
        e.winAt = now
        val pl = max(1, ti.pieceLength())
        val window = ((24L * 1024 * 1024) / pl).toInt().coerceIn(6, 96)
        val last = lastPieceOfFile(ti, f)
        var n = 0
        var p = fromPiece
        while (p <= last && n < window) {
            try {
                if (!h.havePiece(p)) {
                    h.piecePriority(p, Priority.SEVEN)
                    h.setPieceDeadline(p, 150 * n + 50)
                }
            } catch (_: Throwable) {}
            p++; n++
        }
    }

    /** Tunggu buffer awal (awal file + sedikit akhir untuk indeks MKV/MP4). */
    fun waitInitialBuffer(e: Entry, idx: Int, bytes: Long, timeoutMs: Long, onStatus: ((String) -> Unit)?): Boolean {
        val ti = e.info ?: return false
        val h = e.handle ?: return false
        val f = listFiles(e).getOrNull(idx) ?: return false
        selectFile(e, idx)
        val pl = max(1, ti.pieceLength())
        val first = (f.offset / pl).toInt()
        val need = min(f.size, bytes)
        val lastNeeded = ((f.offset + need - 1) / pl).toInt().coerceAtMost(lastPieceOfFile(ti, f))
        prioritizeWindow(e, ti, h, f, first, true)
        // piece terakhir file (indeks MP4 moov / MKV cues)
        val tail = lastPieceOfFile(ti, f)
        try { h.piecePriority(tail, Priority.SEVEN); h.setPieceDeadline(tail, 1500) } catch (_: Throwable) {}
        val t0 = System.currentTimeMillis()
        var lastMsg = 0L
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            var ok = true
            var have = 0
            val total = lastNeeded - first + 1
            for (p in first..lastNeeded) { if (h.havePiece(p)) have++ else ok = false }
            if (ok) return true
            val now = System.currentTimeMillis()
            if (onStatus != null && now - lastMsg > 700) {
                lastMsg = now
                val st = try { h.status() } catch (_: Throwable) { null }
                val peers = st?.numPeers() ?: 0
                val kbps = (st?.downloadRate() ?: 0) / 1024
                onStatus("Buffering ${have * 100 / max(1, total)}% - peers $peers - $kbps KB/s")
            }
            try { Thread.sleep(200) } catch (_: InterruptedException) { return false }
        }
        return false
    }

    /**
     * Baca byte dari file torrent pada posisi pos. Menunggu piece yang dibutuhkan.
     * Mengembalikan jumlah byte, atau -1 bila EOF / dibatalkan.
     */
    fun readAt(e: Entry, idx: Int, pos: Long, buf: ByteArray, off: Int, len: Int, aborted: () -> Boolean): Int {
        val ti = e.info ?: return -1
        val h = e.handle ?: return -1
        val fs = ti.files()
        val fSize = fs.fileSize(idx)
        if (pos >= fSize) return -1
        val fOff = fs.fileOffset(idx)
        val pl = max(1, ti.pieceLength())
        val n = min(len.toLong(), fSize - pos).toInt()
        val abs = fOff + pos
        val first = (abs / pl).toInt()
        val last = ((abs + n - 1) / pl).toInt()
        e.lastUsed = System.currentTimeMillis()
        val fi = FileInfo(idx, "", "", fSize, fOff)
        if (e.activeFile != idx) selectFile(e, idx)
        prioritizeWindow(e, ti, h, fi, first, false)

        var p = first
        var waited = 0L
        while (p <= last) {
            if (h.havePiece(p)) { p++; continue }
            if (aborted()) return -1
            // mendesak untuk piece yang sedang ditunggu
            if (waited % 2000L == 0L) {
                try { h.piecePriority(p, Priority.SEVEN); h.setPieceDeadline(p, 0) } catch (_: Throwable) {}
            }
            try { Thread.sleep(40) } catch (_: InterruptedException) { return -1 }
            waited += 40
            if (waited > 10 * 60_000L) return -1   // 10 menit tanpa kemajuan: menyerah
        }
        val raf = e.files.getOrPut(idx) {
            RandomAccessFile(File(h.savePath(), fs.filePath(idx)), "r")
        }
        synchronized(raf) {
            raf.seek(pos)
            var done = 0
            while (done < n) {
                val r = raf.read(buf, off + done, n - done)
                if (r <= 0) break
                done += r
            }
            return if (done == 0) -1 else done
        }
    }

    data class Stats(val peers: Int, val downSpeed: Long, val upSpeed: Long, val downloaded: Long, val progress: Float)

    fun stats(e: Entry): Stats {
        val h = e.handle ?: return Stats(0, 0, 0, 0, 0f)
        return try {
            val st = h.status()
            Stats(st.numPeers(), st.downloadRate().toLong(), st.uploadRate().toLong(), st.totalDone(), st.progress())
        } catch (_: Throwable) { Stats(0, 0, 0, 0, 0f) }
    }

    /** Hentikan unduhan sementara (tanpa menghapus data). */
    fun pause(hash: String) {
        entries[cleanHash(hash)]?.handle?.let { try { it.pause() } catch (_: Throwable) {} }
    }

    fun remove(hash: String, deleteFiles: Boolean = true) {
        val e = entries.remove(cleanHash(hash)) ?: return
        e.files.values.forEach { try { it.close() } catch (_: Throwable) {} }
        e.files.clear()
        val h = e.handle ?: return
        try {
            if (deleteFiles) session.remove(h, SessionHandle.DELETE_FILES) else session.remove(h)
        } catch (t: Throwable) { Log.e(tag, "remove", t) }
    }

    fun removeAll() {
        for (k in entries.keys.toList()) remove(k, true)
    }

    /** Simpan paling banyak 2 torrent sebelumnya (dijeda); sisanya dihapus beserta datanya. */
    private fun pruneOthers(keepHash: String) {
        val others = entries.values.filter { it.hash != keepHash }.sortedByDescending { it.lastUsed }
        others.forEachIndexed { i, o ->
            if (i < 2) pause(o.hash) else remove(o.hash, true)
        }
    }

    fun shutdown() {
        try { session.stop() } catch (_: Throwable) {}
        started = false
    }
}
