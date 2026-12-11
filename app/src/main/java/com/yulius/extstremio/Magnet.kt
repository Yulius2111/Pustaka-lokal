package com.yulius.extstremio

import java.net.URLDecoder
import java.net.URLEncoder

/** Magnet / info-hash helpers, ported from Maglev utils/search/magnet.ts. */
object Magnet {
    val DEFAULT_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://open.stealth.si:80/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.tiny-vps.com:6969/announce",
    )

    private const val B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val hexRe = Regex("^[0-9a-fA-F]{40}$")
    private val b32Re = Regex("^[A-Za-z2-7]{32}$")
    private val btihRe = Regex("[?&]xt=urn:btih:([0-9A-Za-z]+)", RegexOption.IGNORE_CASE)
    private val trRe = Regex("[?&]tr=([^&]+)")

    private fun base32ToHex(s: String): String? {
        val bits = StringBuilder()
        for (ch in s.uppercase()) {
            val i = B32.indexOf(ch)
            if (i < 0) return null
            bits.append(i.toString(2).padStart(5, '0'))
        }
        val hex = StringBuilder()
        var i = 0
        while (i + 4 <= bits.length && hex.length < 40) {
            hex.append(bits.substring(i, i + 4).toInt(2).toString(16))
            i += 4
        }
        return if (hex.length == 40) hex.toString() else null
    }

    fun normalizeInfoHash(raw: String?): String? {
        if (raw == null) return null
        val s = raw.trim()
        if (hexRe.matches(s)) {
            val h = s.lowercase()
            return if (h == "0".repeat(40)) null else h
        }
        if (b32Re.matches(s)) return base32ToHex(s)
        return null
    }

    fun infoHashFromMagnet(magnet: String?): String? {
        if (magnet.isNullOrEmpty()) return null
        val m = btihRe.find(magnet) ?: return null
        return normalizeInfoHash(m.groupValues[1])
    }

    fun build(hash: String, name: String, extra: List<String> = emptyList()): String {
        val sb = StringBuilder("magnet:?xt=urn:btih:" + hash.lowercase() + "&dn=" + URLEncoder.encode(name, "UTF-8"))
        for (t in extra + DEFAULT_TRACKERS) sb.append("&tr=").append(URLEncoder.encode(t, "UTF-8"))
        return sb.toString()
    }

    fun trackers(magnet: String): List<String> =
        trRe.findAll(magnet)
            .mapNotNull { try { URLDecoder.decode(it.groupValues[1], "UTF-8") } catch (e: Exception) { null } }
            .distinct()
            .toList()
}
