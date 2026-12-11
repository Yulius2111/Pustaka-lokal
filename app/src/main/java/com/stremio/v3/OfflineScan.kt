package com.stremio.v3

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * EKSPERIMEN (tab Offline): memindai penyimpanan HP untuk file video.
 * Sengaja berdiri sendiri: tidak menyentuh torrent engine, server stream, maupun player.
 * Gagal di sini tidak boleh mengganggu bagian lain, jadi semua pemanggilnya dibungkus try/catch.
 */
object OfflineScan {
    val VIDEO_EXT = setOf("mkv", "mp4", "avi", "m4v", "ts", "mov", "webm", "wmv", "flv", "mpg", "mpeg", "3gp")
    private const val MAX_DEPTH = 14

    fun hasAccess(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Buka layar "Akses semua file" untuk app ini (Android 11+), atau minta izin baca (Android 10 ke bawah). */
    fun request(act: Activity) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                act.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${act.packageName}")))
            } else {
                act.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 77)
            }
        } catch (_: Throwable) {
            try { act.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (_: Throwable) {}
        }
    }

    private fun roots(): List<File> {
        val out = ArrayList<File>()
        try { Environment.getExternalStorageDirectory()?.let { if (it.canRead()) out.add(it) } } catch (_: Throwable) {}
        try {
            File("/storage").listFiles()?.forEach {
                if (it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead()) out.add(it)
            }
        } catch (_: Throwable) {}
        return out
    }

    /** Durasi dari indeks media Android (MediaStore). */
    private fun durations(ctx: Context): Map<String, Long> {
        val map = HashMap<String, Long>()
        try {
            ctx.contentResolver.query(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                arrayOf("_data", "duration"), null, null, null)?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let { map[it] = c.getLong(1) }
            }
        } catch (_: Throwable) {}
        return map
    }

    fun scan(minBytes: Long, ctx: Context? = null): JSONArray {
        val out = JSONArray()
        val seen = HashSet<String>()
        for (root in roots()) walk(root, 0, minBytes, out, seen)
        if (ctx != null) {
            val d = durations(ctx)
            for (i in 0 until out.length()) out.getJSONObject(i).let { it.put("duration", d[it.getString("path")] ?: 0L) }
        }
        return out
    }

    private fun walk(dir: File, depth: Int, minBytes: Long, out: JSONArray, seen: HashSet<String>) {
        if (depth > MAX_DEPTH) return
        val kids = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
        for (f in kids) {
            val name = f.name
            if (f.isDirectory) {
                if (name.startsWith(".")) continue
                if (depth == 0 && name == "Android") continue
                walk(f, depth + 1, minBytes, out, seen)
            } else {
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in VIDEO_EXT) continue
                val size = f.length()
                if (size < minBytes) continue
                if (!seen.add(f.absolutePath)) continue
                out.put(JSONObject().put("path", f.absolutePath).put("name", name).put("size", size).put("mtime", f.lastModified()))
            }
        }
    }
}
