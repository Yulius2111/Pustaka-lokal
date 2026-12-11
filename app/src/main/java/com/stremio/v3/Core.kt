package com.stremio.v3

import android.content.Context

/** Singleton: mesin torrent + server lokal, hidup selama proses app. */
object Core {
    @Volatile private var engine: TorrentEngine? = null
    @Volatile private var server: LocalServer? = null

    @Synchronized
    fun ensure(ctx: Context): Boolean {
        val app = ctx.applicationContext
        if (engine == null) engine = TorrentEngine(app)
        if (server == null) server = LocalServer(app, engine!!)
        Thread { engine!!.start() }.start()
        return server!!.start()
    }

    fun engine(): TorrentEngine = engine!!
}
