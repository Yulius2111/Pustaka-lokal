package com.yulius.extstremio

import android.webkit.CookieManager
import java.net.HttpURLConnection
import java.net.URL

/** One-shot report on why ext.to is (not) reachable: shows what each request path gets back. */
object Diag {
    private val titleRe = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val tagRe = Regex("<[^>]*>")
    private val wsRe = Regex("\\s+")

    private fun title(body: String): String = titleRe.find(body)?.groupValues?.get(1)?.trim()?.take(60) ?: "-"

    fun run(): String {
        val sb = StringBuilder()
        val base = Store.domain
        val names = try {
            (CookieManager.getInstance().getCookie("$base/") ?: "").split(";").map { it.trim().substringBefore("=") }.filter { it.isNotEmpty() }
        } catch (e: Throwable) {
            emptyList()
        }
        sb.append("Domain: $base\n")
        sb.append("Tersimpan: host=").append(Store.cfHost.ifEmpty { "-" })
            .append(", cf_clearance=").append(if (Store.cfCookie.contains("cf_clearance")) "ada" else "tidak").append("\n")
        sb.append("Cookie di WebView: ").append(if (names.isEmpty()) "kosong" else names.joinToString(",")).append("\n")

        try {
            val c = URL("$base/").openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "ExtStremio/1.0 (Android)")
            val st = c.responseCode
            val body = (if (st >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() } ?: ""
            sb.append("Langsung: HTTP $st, server=${c.getHeaderField("server")}, cf-mitigated=${c.getHeaderField("cf-mitigated")}, judul=${title(body)}\n")
            c.disconnect()
        } catch (e: Exception) {
            sb.append("Langsung: gagal ${e.message}\n")
        }

        try {
            val u = URL("$base/browse/?cat=1&q=inception")
            val r = WebFetch.fetch(u.protocol + "://" + u.authority, u.toString(), "GET", null, null)
            val flat = r.second.replace(tagRe, " ").replace(wsRe, " ").trim().take(100)
            val rows = Regex("torrent-title-link").findAll(r.second).count()
            sb.append("WebView: HTTP ${r.first}, ${r.second.length} byte, judul=${title(r.second)}, baris hasil=$rows\n")
            sb.append("Isi: $flat\n")
        } catch (e: ProviderError) {
            sb.append("WebView: ${e.kind} (${e.message}), judul halaman='${WebFetch.lastTitle}'\n")
        } catch (e: Exception) {
            sb.append("WebView: gagal ${e.message}\n")
        }
        try {
            val u = URL("$base/browse/?cat=1&q=inception")
            val r = WebFetch.navigate(u.protocol + "://" + u.authority, u.toString())
            val rows = Regex("torrent-title-link").findAll(r.second).count()
            sb.append("Navigasi: HTTP ${r.first}, ${r.second.length} byte, judul=${title(r.second)}, baris hasil=$rows\n")
        } catch (e: ProviderError) {
            sb.append("Navigasi: ${e.kind} (${e.message}), judul halaman='${WebFetch.lastTitle}'\n")
        } catch (e: Exception) {
            sb.append("Navigasi: gagal ${e.message}\n")
        }
        return sb.toString()
    }
}
