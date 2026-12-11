package com.yulius.extstremio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Magnet dan judul disimpan permanen: sekali diambil, berikutnya langsung. */
object DiskCache {
    private fun p() = Store.appCtx().getSharedPreferences("hostext_cache", Context.MODE_PRIVATE)

    fun title(id: String): String? = p().getString("t|$id", null)
    fun saveTitle(id: String, name: String) = p().edit().putString("t|$id", name).apply()

    /** full = daftar berkas sudah ikut diambil dari halaman detail. */
    fun detail(key: String): Pair<Detail, Boolean>? {
        val raw = p().getString("m|$key", null) ?: return null
        return try {
            val o = JSONObject(raw)
            val a = o.getJSONArray("f")
            val files = (0 until a.length()).map {
                val x = a.getJSONArray(it)
                FileEntry(x.getInt(0), x.getString(1), if (x.isNull(2)) null else x.getLong(2))
            }
            Pair(Detail(Resolved(o.getString("m"), o.getString("h")), files), o.getBoolean("full"))
        } catch (e: Exception) {
            null
        }
    }

    fun saveDetail(key: String, d: Detail, full: Boolean) {
        val files = JSONArray()
        for (f in d.files) files.put(JSONArray().put(f.index).put(f.path).put(f.sizeBytes ?: JSONObject.NULL))
        val o = JSONObject().put("m", d.resolved.magnet).put("h", d.resolved.infoHash).put("f", files).put("full", full)
        if (p().all.size > 2000) p().edit().clear().apply()
        p().edit().putString("m|$key", o.toString()).apply()
    }
}
