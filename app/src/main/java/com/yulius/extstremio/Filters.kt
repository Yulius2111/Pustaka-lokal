package com.yulius.extstremio

/** Release-name tags used by the exclude settings (same rules as the tags in finder.html). */
object Filters {
    private val I = RegexOption.IGNORE_CASE
    private val rx = linkedMapOf(
        "4k" to Regex("2160p|\\b4k\\b|\\buhd\\b", I),
        "1080p" to Regex("1080p", I),
        "720p" to Regex("720p", I),
        "480p" to Regex("480p|576p", I),
        "3d" to Regex("\\b3d\\b|half-?sbs|\\bhsbs\\b", I),
        "cam" to Regex("\\bcam(rip)?\\b|hdcam|\\bts\\b|telesync|\\btc\\b|telecine|hdts", I),
        "screener" to Regex("\\bscr(eener)?\\b|dvdscr", I),
        "remux" to Regex("remux", I),
        "other" to Regex("dvdrip|hdrip|bdrip|brrip|\\bdvd\\b|\\bhdtv\\b", I),
    )
    private val hdrLit = Regex("\\bhdr(10)?\\+?", I)
    private val dvRe = Regex("dolby[ ._-]?vision|\\bdv\\b", I)
    private val known = setOf("4k", "1080p", "720p", "480p", "cam", "screener", "other")

    fun tags(name: String): Set<String> {
        val t = rx.filter { it.value.containsMatchIn(name) }.keys.toMutableSet()
        val hdr = hdrLit.containsMatchIn(name)
        val dv = dvRe.containsMatchIn(name)
        if (hdr || dv) t.add("hdr")
        if (dv) t.add("dv")
        if (hdr && dv) t.add("dvhdr")
        if (t.none { it in known }) t.add("unknown")
        return t
    }

    fun resolution(name: String): String? =
        listOf("4k", "1080p", "720p", "480p").firstOrNull { rx.getValue(it).containsMatchIn(name) }

    /** True when the release passes the exclude list and the size limit. */
    fun pass(name: String, sizeBytes: Long?): Boolean {
        if (Filters.tags(name).any { it in Store.exclude }) return false
        val limit = Text.parseSize(Store.sizeLimit.ifEmpty { null })
        if (limit != null && sizeBytes != null && sizeBytes > limit) return false
        return true
    }
}
