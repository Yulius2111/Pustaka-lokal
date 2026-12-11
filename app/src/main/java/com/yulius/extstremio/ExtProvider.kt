package com.yulius.extstremio

import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

data class ExtResult(
    val name: String,
    val id: String,
    val sizeBytes: Long?,
    val seeders: Int?,
    val leechers: Int?,
    val category: String?,
    val detailUrl: String,
    /** The row is labelled "Season Packs" on ext.to. */
    val pack: Boolean = false,
    /** Sub-category text, e.g. "Episodes HD". */
    val sub: String = "",
)

/** One file inside a torrent, from the "Torrent Contents" block of the detail page. */
data class FileEntry(val index: Int, val path: String, val sizeBytes: Long?)

data class Detail(val resolved: Resolved, val files: List<FileEntry>)

data class ExtMagnetForm(val torrentId: String, val sessionId: String, val pageToken: String)

data class Resolved(val magnet: String, val infoHash: String)

/**
 * Port of Maglev utils/search/providers/ext.ts (itself ported from prajwalch/TorrentSearch, MIT).
 * Fragile scrape of ext.to: list page has no magnet, the detail page + /ajax/getTorrentMagnet.php gives it.
 */
object ExtProvider {
    private val CAT_ID = mapOf("movies" to 1, "tv" to 2, "music" to 3, "games" to 4, "apps" to 5, "books" to 6, "anime" to 7, "other" to 8)
    private val I = RegexOption.IGNORE_CASE

    private val htmlProbe = Regex("<html|<body|<div|<table", I)
    private val tableRe = Regex("<table[^>]*search-table", I)
    private val trSplit = Regex("<tr[\\s>]", I)
    private val linkRe = Regex("<a\\s+href=\"([^\"]+)\"\\s+class=\"torrent-title-link\"[^>]*>([\\s\\S]*?)</a>", I)
    private val idRe = Regex("search-magnet-btn[^>]*data-id=\"(\\d+)\"", I)
    private val catRe = Regex("\\bin\\s*<a[^>]*href=\"/([a-z-]+)/\"", I)
    private val subRe = Regex("\\bin\\s+[A-Za-z]+\\s*-\\s*([A-Za-z0-9][A-Za-z0-9 ]*?)(?=\\s+\\d|\\s*$)", I)

    private fun cell(row: String, label: String): MatchResult? =
        Regex("add-block\">$label</span>\\s*<span([^>]*)>([\\s\\S]*?)</span>", I).find(row)

    private fun categoryFromPath(seg: String?): String? = when (seg) {
        null -> null
        "anime" -> "anime"
        "applications" -> "apps"
        "books" -> "books"
        "games" -> "games"
        "movies" -> "movies"
        "music" -> "music"
        "tv" -> "tv"
        "xxx" -> "adult"
        else -> "other"
    }

    fun parse(body: String, base: String, category: String?, hideAdult: Boolean, limit: Int): List<ExtResult> {
        if (!htmlProbe.containsMatchIn(body)) throw ProviderError("parse", "Unexpected response")
        val out = ArrayList<ExtResult>()
        val b = base.trimEnd('/')
        val at = tableRe.find(body)?.range?.first ?: return out
        val rows = body.substring(at).split(trSplit).drop(1)
        for (row in rows) {
            val link = linkRe.find(row)
            val id = idRe.find(row)?.groupValues?.get(1)
            if (link == null || id == null) continue
            val name = Text.stripTags(link.groupValues[2])
            if (name.isEmpty()) continue
            val cat = categoryFromPath(catRe.find(row)?.groupValues?.get(1)) ?: category
            if (hideAdult && cat == "adult") continue
            val flat = Text.stripTags(row)
            val sub = subRe.find(flat)?.groupValues?.get(1)?.take(28) ?: ""
            val pack = Regex("season\\s*packs?", I).containsMatchIn(sub) ||
                Regex("\\bin\\s+[A-Za-z]+\\s*-\\s*season\\s*packs?\\b", I).containsMatchIn(flat)
            out.add(
                ExtResult(
                    name = name,
                    id = id,
                    sizeBytes = Text.parseSize(Text.stripTags(cell(row, "Size")?.groupValues?.get(2) ?: "")),
                    seeders = Text.toInt(Text.stripTags(cell(row, "Seeds")?.groupValues?.get(2) ?: "").replace(",", "")),
                    leechers = Text.toInt(Text.stripTags(cell(row, "Leechs")?.groupValues?.get(2) ?: "").replace(",", "")),
                    category = cat,
                    detailUrl = b + Text.decodeEntities(link.groupValues[1]),
                    pack = pack,
                    sub = sub,
                ),
            )
            if (out.size >= limit) break
        }
        return out
    }

    fun parseDetailPage(body: String): ExtMagnetForm {
        val torrentId = Regex("<a[^>]*detail-magnet-link[^>]*data-id=\"(\\d+)\"", I).find(body)?.groupValues?.get(1)
            ?: Regex("<a[^>]*data-id=\"(\\d+)\"[^>]*detail-magnet-link", I).find(body)?.groupValues?.get(1)
        val sessionId = Regex("<meta\\s+name=\"csrf-token\"\\s+content=\"([^\"]*)\"", I).find(body)?.groupValues?.get(1)
            ?: Regex("<meta\\s+content=\"([^\"]*)\"\\s+name=\"csrf-token\"", I).find(body)?.groupValues?.get(1)
        val pageToken = Regex("window\\.pageToken\\s*=\\s*'([^']*)'").find(body)?.groupValues?.get(1)
        if (torrentId == null || sessionId == null || pageToken == null) throw ProviderError("parse", "No magnet on the page")
        return ExtMagnetForm(torrentId, sessionId, pageToken)
    }

    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** Form body for /ajax/getTorrentMagnet.php. The "hmac" is a plain SHA-256 of "<id>|<timestamp>|<page token>". */
    fun magnetFormBody(f: ExtMagnetForm, timestampSec: Long): String {
        val hmac = sha256Hex("${f.torrentId}|$timestampSec|${f.pageToken}")
        val pairs = listOf(
            "torrent_id" to f.torrentId,
            "download_type" to "magnet",
            "timestamp" to timestampSec.toString(),
            "hmac" to hmac,
            "sessid" to f.sessionId,
        )
        return pairs.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }
    }

    fun parseMagnetResponse(body: String): Resolved {
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            if (Regex("^\\s*<(!doctype|html)", I).containsMatchIn(body)) throw ProviderError("blocked", "Blocked by a bot check")
            throw ProviderError("parse", "Unexpected response")
        }
        val magnet = json.optString("url", "")
        val hash = Magnet.infoHashFromMagnet(magnet) ?: throw ProviderError("parse", "No magnet link in the answer")
        return Resolved(magnet, hash)
    }

    fun searchUrl(base: String, q: String, category: String): String {
        val b = base.trimEnd('/')
        val cat = CAT_ID[category]
        return b + "/browse/?" + (if (cat != null) "cat=$cat&" else "") + "q=" + URLEncoder.encode(q.trim(), "UTF-8")
    }

    fun search(q: String, category: String, limit: Int): List<ExtResult> {
        val base = Store.domain
        val text = Http.text(searchUrl(base, q, category), accept = "text/html")
        return parse(text, base, category, hideAdult = true, limit = limit)
    }

    private val fileLine1 = Regex("^(?:(\\d+)\\s+)?(.+?\\.[A-Za-z0-9]{2,5})\\s+([\\d.,]+\\s*(?:[KMGT]i?B|B))$", I)
    private val fileLine2 = Regex("^([\\d.,]+\\s*(?:[KMGT]i?B|B))\\s+(.+?\\.[A-Za-z0-9]{2,5})$", I)

    /** Reads the "Torrent Contents" block of a detail page: name + size per file. The exact HTML is not verified, so it works line by line. */
    fun parseFiles(html: String): List<FileEntry> {
        val at = Regex("torrent\\s*contents|torrent\\s*files|file\\s*list", I).find(html)?.range?.first ?: return emptyList()
        var sec = html.substring(at)
        if (sec.length > 300_000) sec = sec.substring(0, 300_000)
        sec = sec.replace(Regex("<(script|style)[\\s\\S]*?</\\1>", I), " ")
            .replace(Regex("</(tr|li|div|p|h\\d|table|ul|ol)>|<br\\s*/?>", I), "\n")
            .replace(Regex("<[^>]*>"), " ")
        val out = ArrayList<FileEntry>()
        for (raw in Text.decodeEntities(sec).split("\n")) {
            val line = raw.replace(Regex("\\s+"), " ").trim()
            if (line.isEmpty()) continue
            val m1 = fileLine1.find(line)
            if (m1 != null) {
                val idx = m1.groupValues[1].toIntOrNull() ?: out.size
                out.add(FileEntry(idx, m1.groupValues[2].trim(), Text.parseSize(m1.groupValues[3])))
                continue
            }
            val m2 = fileLine2.find(line)
            if (m2 != null) out.add(FileEntry(out.size, m2.groupValues[2].trim(), Text.parseSize(m2.groupValues[1])))
        }
        return out
    }

    /** Token magnet yang ikut ada di halaman daftar; null bila halaman tidak memuatnya. */
    private fun listTokens(body: String): ExtMagnetForm? {
        val sid = Regex("<meta\\s+name=\"csrf-token\"\\s+content=\"([^\"]*)\"", I).find(body)?.groupValues?.get(1)
            ?: Regex("<meta\\s+content=\"([^\"]*)\"\\s+name=\"csrf-token\"", I).find(body)?.groupValues?.get(1)
        val token = Regex("window\\.pageToken\\s*=\\s*'([^']*)'").find(body)?.groupValues?.get(1)
        return if (sid == null || token == null) null else ExtMagnetForm("", sid, token)
    }

    fun searchPage(q: String, limit: Int): Pair<List<ExtResult>, ExtMagnetForm?> {
        val base = Store.domain
        val text = Http.text(searchUrl(base, q, "all"), accept = "text/html")
        return Pair(parse(text, base, "all", hideAdult = true, limit = limit), listTokens(text))
    }

    /** Eksperimen jalur cepat: POST magnet langsung, tanpa membuka halaman detail. */
    fun resolveFast(r: ExtResult, form: ExtMagnetForm): Resolved {
        val u = URL(r.detailUrl)
        val answer = Http.text(
            "${u.protocol}://${u.authority}/ajax/getTorrentMagnet.php",
            accept = "application/json, text/javascript, */*",
            method = "POST",
            body = magnetFormBody(form.copy(torrentId = r.id), System.currentTimeMillis() / 1000),
            contentType = "application/x-www-form-urlencoded",
        )
        return parseMagnetResponse(answer)
    }

    /** One visit to the detail page gives both the magnet and the file list. */
    fun resolveWithFiles(r: ExtResult): Detail {
        if (!Regex("^https?://", I).containsMatchIn(r.detailUrl)) throw ProviderError("parse", "No page to read the magnet from")
        val u = URL(r.detailUrl)
        val origin = u.protocol + "://" + u.authority
        // Opening the detail page and posting from it must not be interleaved with other requests.
        return run {
            val html = Http.text(r.detailUrl, accept = "text/html")
            val form = parseDetailPage(html)
            val files = try { parseFiles(html) } catch (e: Exception) { emptyList() }
            val answer = Http.text(
                "$origin/ajax/getTorrentMagnet.php",
                accept = "application/json, text/javascript, */*",
                method = "POST",
                body = magnetFormBody(form, System.currentTimeMillis() / 1000),
                contentType = "application/x-www-form-urlencoded",
            )
            Detail(parseMagnetResponse(answer), files)
        }
    }

    fun resolveMagnet(r: ExtResult): Resolved = resolveWithFiles(r).resolved
}
