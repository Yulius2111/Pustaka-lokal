package com.yulius.extstremio

import android.text.Html
import java.util.Calendar
import java.util.TimeZone

/** Tolerant string helpers, ported from Maglev utils/search/text.ts and dates.ts. */
object Text {
    private val tagRe = Regex("<[^>]*>")
    private val wsRe = Regex("\\s+")

    fun decodeEntities(s: String): String {
        if (!s.contains('&')) return s
        return Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString()
    }

    fun stripTags(s: String): String =
        decodeEntities(s.replace(tagRe, " ")).replace('\u00a0', ' ').replace(wsRe, " ").trim()

    private val units = mapOf(
        "b" to 1.0, "kb" to 1e3, "mb" to 1e6, "gb" to 1e9, "tb" to 1e12,
        "kib" to 1024.0, "mib" to 1024.0 * 1024, "gib" to 1024.0 * 1024 * 1024, "tib" to 1024.0 * 1024 * 1024 * 1024,
    )
    private val sizeRe = Regex("^\\s*([\\d.,]+)\\s*([A-Za-z]*)\\s*$")

    /** "624.0 MiB" -> bytes. */
    fun parseSize(s: String?): Long? {
        if (s == null) return null
        val m = sizeRe.find(s) ?: return null
        val n = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].lowercase().ifEmpty { "b" }
        val mult = units[unit] ?: return null
        return Math.round(n * mult)
    }

    private val intRe = Regex("^\\d+")
    fun toInt(s: String?): Int? {
        if (s == null) return null
        return intRe.find(s.trim())?.value?.toIntOrNull()
    }

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val dmyRe = Regex("(\\d{1,2})\\s+([A-Za-z]{3})[a-z]*\\.?,?\\s+(\\d{2,4})(?:\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?")

    /** "11 Nov 2026 18:04:58" -> epoch ms (UTC). */
    fun parseDayMonthYear(s: String?): Long? {
        if (s == null) return null
        val m = dmyRe.find(s) ?: return null
        val g = m.groupValues
        val month = months.indexOf(g[2].lowercase())
        if (month < 0) return null
        var year = g[3].toIntOrNull() ?: return null
        if (g[3].length == 2) year += 2000
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(year, month, g[1].toInt(), g[4].toIntOrNull() ?: 0, g[5].toIntOrNull() ?: 0, g[6].toIntOrNull() ?: 0)
        return cal.timeInMillis
    }

    /** All <tag>...</tag> blocks (RSS items). */
    fun blocks(xml: String, tag: String): List<String> =
        Regex("<$tag(?:\\s[^>]*)?>([\\s\\S]*?)</$tag>", RegexOption.IGNORE_CASE).findAll(xml).map { it.groupValues[1] }.toList()

    /** Text of the first <tag> (namespaces allowed), CDATA unwrapped, entities decoded. */
    fun tagText(block: String, tag: String): String? {
        val t = Regex.escape(tag)
        val m = Regex("<$t(?:\\s[^>]*)?>([\\s\\S]*?)</$t>", RegexOption.IGNORE_CASE).find(block) ?: return null
        val v = m.groupValues[1].trim()
        val cd = Regex("^<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>$").find(v)
        return if (cd != null) cd.groupValues[1].trim() else decodeEntities(v)
    }
}
