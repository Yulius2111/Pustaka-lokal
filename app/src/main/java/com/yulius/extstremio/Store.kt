package com.yulius.extstremio

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Settings store (SharedPreferences). Call init() from every entry point. */
object Store {
    const val PORT = 7000
    private var sp: SharedPreferences? = null
    private var app: Context? = null

    @Synchronized
    fun init(ctx: Context) {
        if (sp == null) {
            app = ctx.applicationContext
            sp = ctx.applicationContext.getSharedPreferences("extstremio", Context.MODE_PRIVATE)
        }
    }

    fun appCtx(): Context = app ?: error("Store not initialised")
    private fun p(): SharedPreferences = sp ?: error("Store not initialised")

    /** Posisi tombol ON/OFF terakhir. */
    var hostOn: Boolean
        get() = p().getBoolean("hostOn", false)
        set(v) { p().edit().putBoolean("hostOn", v).apply() }

    val localUrl: String get() = "http://127.0.0.1:$PORT/manifest.json"

    /** "local" = HP ini saja, "lan" = Wi-Fi/IP, "tunnel" = Cloudflare Tunnel (eksperimental). */
    var mode: String
        get() = p().getString("mode", "local") ?: "local"
        set(v) { p().edit().putString("mode", v).apply() }

    val useTunnel: Boolean get() = mode == "tunnel"

    /** Link yang dibagikan: tunnel bila aktif, selain itu IP HP ini (jaringan yang sama / IP publik). */
    fun shareUrl(): String {
        if (mode == "local") return localUrl
        if (useTunnel) return if (Tunnel.url.isEmpty()) "" else Tunnel.url + "/manifest.json"
        val ip = try {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedByDescending { it.name.startsWith("wlan") }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is java.net.Inet4Address }?.hostAddress
        } catch (e: Exception) { null }
        return "http://${ip ?: "127.0.0.1"}:$PORT/manifest.json"
    }

    /** Token named tunnel; kosong = quick tunnel. */
    var tunnelToken: String
        get() = p().getString("tunnelToken", "") ?: ""
        set(v) { p().edit().putString("tunnelToken", v.trim().substringAfterLast(' ')).apply() }

    /** Hostname milik named tunnel, disimpan sebagai https://host. */
    var publicHost: String
        get() = p().getString("publicHost", "") ?: ""
        set(v) {
            val h = v.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
            p().edit().putString("publicHost", if (h.isEmpty()) "" else "https://$h").apply()
        }

    var domain: String
        get() = (p().getString("domain", "https://ext.to") ?: "https://ext.to").trimEnd('/')
        set(v) {
            var d = v.trim().trimEnd('/')
            if (d.isNotEmpty() && !d.startsWith("http://") && !d.startsWith("https://")) d = "https://$d"
            if (d.isEmpty()) d = "https://ext.to"
            p().edit().putString("domain", d).apply()
        }

    /** Tags to exclude (see Filters.tags): 4k, 1080p, 3d, cam, hdr, remux, unknown, ... */
    var exclude: Set<String>
        get() = p().getStringSet("exclude", setOf("3d", "cam", "screener")) ?: emptySet()
        set(v) { p().edit().putStringSet("exclude", v).apply() }

    /** e.g. "2GB" or "500MB"; empty = no limit. */
    var sizeLimit: String
        get() = p().getString("sizeLimit", "") ?: ""
        set(v) { p().edit().putString("sizeLimit", v.trim()).apply() }

    /** Add-on layers shown in Stremio: "1" all, "2" season packs / bundles. */
    var layers: Set<String>
        get() = (p().getStringSet("layers", setOf("1", "2")) ?: emptySet()).intersect(setOf("1", "2"))
        set(v) { p().edit().putStringSet("layers", v).apply() }

    var maxResults: Int
        get() = p().getInt("maxResults", 6)
        set(v) { p().edit().putInt("maxResults", v.coerceIn(1, 15)).apply() }

    fun settingsJson(serverOn: Boolean): String = JSONObject()
        .put("exclude", JSONArray(exclude.toList()))
        .put("sizeLimit", sizeLimit)
        .put("layers", JSONArray(layers.toList()))
        .put("maxResults", maxResults)
        .put("domain", domain)
        .put("cf", cfHost)
        .put("serverOn", serverOn)
        .put("url", localUrl)
        .toString()

    /** Returns true when the domain changed. */
    fun saveSettings(json: String): Boolean {
        val o = JSONObject(json)
        val ex = HashSet<String>()
        o.optJSONArray("exclude")?.let { for (i in 0 until it.length()) ex.add(it.optString(i)) }
        exclude = ex
        sizeLimit = o.optString("sizeLimit", "")
        val ly = HashSet<String>()
        o.optJSONArray("layers")?.let { for (i in 0 until it.length()) ly.add(it.optString(i)) }
        layers = ly
        maxResults = o.optInt("maxResults", 6)
        val old = domain
        if (o.has("domain")) domain = o.optString("domain", old)
        return domain != old
    }

    // Cloudflare clearance the user passed in the WebView (host, its User-Agent, cookie header).
    val cfHost: String get() = p().getString("cfHost", "") ?: ""
    val cfUa: String get() = p().getString("cfUa", "") ?: ""
    val cfCookie: String get() = p().getString("cfCookie", "") ?: ""

    fun saveClearance(host: String, ua: String, cookie: String) {
        p().edit().putString("cfHost", host.lowercase()).putString("cfUa", ua).putString("cfCookie", cookie).apply()
    }

    fun dropClearance() {
        p().edit().remove("cfHost").remove("cfUa").remove("cfCookie").apply()
    }
}
