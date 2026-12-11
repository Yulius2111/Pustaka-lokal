package com.stremio.v3

import org.json.JSONObject

/** Jembatan satu proses antara PlayerActivity (KataKlik) dan WebView (stremio-web). */
object PlayerBridge {
    fun interface Listener { fun onEvent(json: String) }

    @Volatile var listener: Listener? = null
    @Volatile var generation: Int = 0

    fun emit(o: JSONObject) { listener?.onEvent(o.toString()) }

    fun status(text: String) = emit(JSONObject().put("type", "status").put("text", text))

    fun error(text: String) = emit(JSONObject().put("type", "error").put("message", text))

    fun started() = emit(JSONObject().put("type", "started"))

    @Volatile private var open = false
    @Volatile private var lastPos = 0L
    @Volatile private var lastLen = 0L

    fun time(posMs: Long, lenMs: Long, playing: Boolean) {
        open = true; lastPos = posMs; lastLen = lenMs
        emit(JSONObject().put("type", "time").put("time", posMs).put("duration", lenMs).put("paused", !playing))
    }

    fun closed(posMs: Long, lenMs: Long, ended: Boolean) {
        open = false
        emit(JSONObject().put("type", "closed").put("time", posMs).put("duration", lenMs).put("ended", ended))
    }

    /** Dipanggil saat PlayerActivity hancur tanpa lewat tombol Back (mis. task digeser). */
    fun closedIfOpen() { if (open) closed(lastPos, lastLen, false) }
}
