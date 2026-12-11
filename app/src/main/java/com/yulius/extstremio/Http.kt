package com.yulius.extstremio

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ProviderError(val kind: String, message: String, val status: Int? = null) : Exception(message)

/**
 * Thin HTTP wrapper, ported from Maglev utils/search/http.ts + challenge.ts.
 * A host the user passed a Cloudflare check on gets the WebView's User-Agent and cookies.
 */
object Http {
    private const val GENERIC_UA = "ExtStremio/1.0 (Android)"
    private val botMarkers = Regex(
        "ddos-guard|ddos guard|cloudflare|cf-chl|challenge-platform|just a moment|checking your browser|captcha|attention required|enable javascript and cookies|sucuri|verify you are human",
        RegexOption.IGNORE_CASE,
    )
    private val cfMarkers = Regex("challenge-platform|cf-chl|<title>\\s*just a moment", RegexOption.IGNORE_CASE)
    private val htmlStart = Regex("^\\s*<(!doctype|html)", RegexOption.IGNORE_CASE)

    /** Turns a finished response into text or a ProviderError. */
    private fun judge(status: Int, text: String, type: String, cfMitigated: String, server: String, viaWeb: Boolean): String {
        val isHtml = type.contains("html", ignoreCase = true) || htmlStart.containsMatchIn(text)
        val challenged = (status == 403 || status == 503) &&
            (cfMitigated.contains("challenge") || (server.contains("cloudflare") && isHtml && cfMarkers.containsMatchIn(text)))
        if (challenged) {
            // A cleared host that is challenged again has lost its clearance.
            Store.dropClearance()
            if (viaWeb) WebFetch.reset()
            throw ProviderError("challenge", "Needs a quick check", status)
        }
        if (status == 403 || (status == 503 && isHtml && botMarkers.containsMatchIn(text))) {
            if (isHtml) throw ProviderError("blocked", "Blocked by a bot check", status)
        }
        if (status == 502 || status == 503 || status == 504) {
            throw ProviderError("http", if (status == 503) "Down for maintenance" else "Not answering right now", status)
        }
        if (status !in 200..299) throw ProviderError("http", "HTTP $status", status)
        return text
    }

    fun text(
        url: String,
        accept: String,
        method: String = "GET",
        body: String? = null,
        contentType: String? = null,
    ): String {
        val u = try { URL(url) } catch (e: IOException) { throw ProviderError("network", "Bad URL") }
        val host = u.host.lowercase()
        // ext.to selalu lewat browser mesin, sama seperti Ext Finder
        val cleared = host == URL(Store.domain).host.lowercase()

        if (cleared) {
            val base = u.protocol + "://" + u.authority
            if (method == "GET") {
                // Quick try with fetch() in the page; if the site still challenges it, load the page for real.
                val quick = try { WebFetch.fetch(base, url, method, null, null) } catch (e: ProviderError) { null }
                if (quick != null && quick.first != 403 && quick.first != 503) {
                    return judge(quick.first, quick.second, "", "", "cloudflare", true)
                }
                val nav = WebFetch.navigate(base, url)
                return judge(nav.first, nav.second, "", "", "cloudflare", true)
            }
            val r = WebFetch.fetch(base, url, method, body, contentType)
            return judge(r.first, r.second, "", "", "cloudflare", true)
        }

        var conn: HttpURLConnection? = null
        try {
            conn = u.openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", GENERIC_UA)
            conn.setRequestProperty("Accept", accept)
            if (contentType != null) conn.setRequestProperty("Content-Type", contentType)
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val type = conn.contentType ?: ""
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val cfMitigated = (conn.getHeaderField("cf-mitigated") ?: "").lowercase()
            val server = (conn.getHeaderField("server") ?: "").lowercase()
            return judge(status, text, type, cfMitigated, server, false)
        } catch (e: ProviderError) {
            throw e
        } catch (e: IOException) {
            throw ProviderError("network", e.message ?: "Network error")
        } finally {
            conn?.disconnect()
        }
    }

    /** Plain GET without any clearance (for Cinemeta). Returns null on any failure. */
    fun plain(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", GENERIC_UA)
            conn.setRequestProperty("Accept", "application/vnd.api+json, application/json")
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
