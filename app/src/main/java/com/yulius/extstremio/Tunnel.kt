package com.yulius.extstremio

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/** Menjalankan cloudflared (dibundel sebagai libcloudflared.so) dan menyalakannya lagi bila mati. */
object Tunnel {
    private val quickUrl = Regex("https://(?!api\\.)[a-z0-9-]+\\.trycloudflare\\.com")

    /** Alamat publik (https://...), kosong bila belum siap. */
    @Volatile var url = ""
    @Volatile var status = "mati"
    private var worker: Thread? = null
    @Volatile private var process: Process? = null

    @Synchronized
    fun start(ctx: Context) {
        if (worker?.isAlive == true) return
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libcloudflared.so")
        if (!bin.exists()) {
            status = "cloudflared tidak ada di APK (cek langkah build / HP harus arm64)"
            return
        }
        val home = ctx.filesDir.absolutePath
        val t = Thread { loop(bin.absolutePath, home) }
        worker = t
        t.start()
    }

    private fun loop(bin: String, home: String) {
        val me = Thread.currentThread()
        var wait = 2_000L
        while (worker === me) {
            val token = Store.tunnelToken
            val named = token.isNotEmpty()
            var last = ""
            var p: Process? = null
            try {
                status = "menyambung..."
                url = ""
                val cmd = if (named) listOf(bin, "tunnel", "--no-autoupdate", "run")
                else listOf(bin, "tunnel", "--no-autoupdate", "--url", "http://127.0.0.1:${Store.PORT}")
                val pb = ProcessBuilder(cmd).redirectErrorStream(true)
                pb.environment()["HOME"] = home
                if (named) pb.environment()["TUNNEL_TOKEN"] = token
                p = pb.start()
                synchronized(this) {
                    if (worker === me) { process = p } else { p.destroy() }
                    Unit
                }
                var found = ""
                p.inputStream.bufferedReader().forEachLine { line ->
                    if (worker !== me) return@forEachLine
                    last = line.takeLast(160)
                    if (!named) quickUrl.find(line)?.let { found = it.value }
                    if (line.contains("Registered tunnel connection")) {
                        url = if (named) Store.publicHost else found
                        status = "online"
                        wait = 2_000L
                    }
                }
                p.waitFor()
            } catch (e: Exception) {
                last = e.message ?: "gagal menjalankan cloudflared"
            } finally {
                p?.destroy()
            }
            if (worker !== me) break
            url = ""
            status = "terputus, coba lagi. $last"
            try { Thread.sleep(wait) } catch (e: InterruptedException) { break }
            wait = (wait * 2).coerceAtMost(30_000L)
        }
    }

    @Synchronized
    fun stop() {
        worker?.interrupt()
        worker = null
        process?.let {
            it.destroy()
            try { if (!it.waitFor(2, TimeUnit.SECONDS)) it.destroyForcibly() } catch (e: Exception) { }
        }
        process = null
        url = ""
        status = "mati"
    }
}
