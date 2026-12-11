package com.yulius.extstremio

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONArray
import org.json.JSONObject

/** Stremio add-on HTTP server: /manifest.json and /stream/{type}/{id}.json. */
class AddonServer(host: String?, port: Int) : NanoHTTPD(host, port) {
    private val streamRe = Regex("^/stream/(movie|series|anime)/(.+)\\.json$")

    private fun json(status: Response.Status, body: String): Response =
        NanoHTTPD.newFixedLengthResponse(status, "application/json; charset=utf-8", body)

    private fun manifest(): String = JSONObject()
        .put("id", "com.yulius.hostext")
        .put("version", "2.0.0")
        .put("name", "HostExt")
        .put("description", "Ext.to: semua hasil, season pack, dan isi bundle (diatur di app).")
        .put("resources", JSONArray().put("stream"))
        .put("types", JSONArray().put("movie").put("series").put("anime"))
        .put("idPrefixes", JSONArray().put("tt").put("kitsu"))
        .put("catalogs", JSONArray())
        .put("behaviorHints", JSONObject().put("p2p", true))
        .toString()

    private fun route(session: IHTTPSession): Response {
        val path = session.uri
        if (path == "/" || path == "/manifest.json") return json(Response.Status.OK, manifest())
        streamRe.find(path)?.let {
            return json(Response.Status.OK, Streams.forId(it.groupValues[1], it.groupValues[2]))
        }
        return json(Response.Status.NOT_FOUND, "{\"error\":\"not found\"}")
    }

    override fun serve(session: IHTTPSession): Response {
        val resp = if (session.method == NanoHTTPD.Method.OPTIONS) {
            json(Response.Status.OK, "{}")
        } else {
            try {
                route(session)
            } catch (e: Throwable) {
                json(Response.Status.INTERNAL_ERROR, JSONObject().put("error", e.message ?: "error").toString())
            }
        }
        resp.addHeader("Access-Control-Allow-Origin", "*")
        resp.addHeader("Access-Control-Allow-Headers", "*")
        // Chrome: izinkan web.stremio.com mengakses server di HP / jaringan lokal
        resp.addHeader("Access-Control-Allow-Private-Network", "true")
        resp.addHeader("Cache-Control", "no-cache")
        return resp
    }
}
