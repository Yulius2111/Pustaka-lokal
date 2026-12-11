package com.yulius.extstremio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import fi.iki.elonen.NanoHTTPD
import java.net.HttpURLConnection
import java.net.URL

/** Host add-on: wake lock + wifi lock + watchdog yang menghidupkan ulang server bila tidak menjawab. */
class ServerService : Service() {
    companion object {
        const val ACTION_STOP = "com.yulius.extstremio.STOP"
        const val ACTION_APPLY = "com.yulius.extstremio.APPLY"
        private const val CHANNEL = "server"
        private const val CHECK_MS = 5_000L
        @Volatile var running = false
        @Volatile var since = 0L
        @Volatile var pingMs = -1L
        @Volatile var restarts = 0
        @Volatile var error = ""
    }

    private var server: AddonServer? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var watchdog: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Store.init(this)
        if (intent?.action == ACTION_STOP) {
            Store.hostOn = false
            shutdown()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        Store.hostOn = true
        if (intent?.action == ACTION_APPLY) {
            // ganti opsi saat ON: server dan tunnel dimulai ulang
            Tunnel.stop()
            stopServer()
        }
        goForeground()
        acquireLocks()
        startServer()
        startWatchdog()
        // panaskan mesin web supaya permintaan pertama tidak menunggu
        Thread { WebFetch.warm(Store.domain) }.start()
        if (Store.useTunnel) Tunnel.start(this)
        return START_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "HostExt", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(
            this, 0, Intent(this, ServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val openPi = PendingIntent.getActivity(
            this, 1, Intent(this, HostActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("HostExt ON")
            .setContentText("Add-on online aktif")
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(0, "Matikan", stopPi).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notif)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wake == null) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hostext:wake").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifi == null) {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "hostext:wifi").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    @Synchronized
    private fun startServer() {
        if (server != null) return
        try {
            val s = AddonServer(if (Store.mode == "lan") null else "127.0.0.1", Store.PORT)
            s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            server = s
            if (!running) since = SystemClock.elapsedRealtime()
            running = true
            error = ""
        } catch (e: Exception) {
            // port dipakai app lain; watchdog akan mencoba lagi
            error = "Port ${Store.PORT} dipakai app lain (matikan Streamio Auth lama)"
        }
    }

    @Synchronized
    private fun stopServer() {
        try { server?.stop() } catch (e: Exception) { }
        server = null
    }

    private fun ping(): Long {
        var c: HttpURLConnection? = null
        return try {
            val start = SystemClock.elapsedRealtime()
            c = URL(Store.localUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 3_000
            c.readTimeout = 3_000
            if (c.responseCode != 200) return -1L
            c.inputStream.use { it.readBytes() }
            SystemClock.elapsedRealtime() - start
        } catch (e: Exception) {
            -1L
        } finally {
            c?.disconnect()
        }
    }

    private fun startWatchdog() {
        if (watchdog?.isAlive == true) return
        watchdog = Thread {
            var fails = 0
            var beat = 0
            try {
                while (!Thread.currentThread().isInterrupted) {
                    pingMs = if (server != null) ping() else -1L
                    fails = if (pingMs < 0) fails + 1 else 0
                    if (fails >= 2) {
                        synchronized(this) {
                            if (!Thread.currentThread().isInterrupted) {
                                stopServer()
                                startServer()
                                restarts++
                            }
                        }
                        fails = 0
                    }
                    // tiap 4 menit: jaga sesi ext.to tetap hangat
                    if (++beat >= 48) {
                        beat = 0
                        Thread {
                            try { Http.text(Store.domain + "/", accept = "text/html") } catch (e: Exception) { }
                        }.start()
                    }
                    Thread.sleep(CHECK_MS)
                }
            } catch (e: InterruptedException) { }
        }.apply { start() }
    }

    @Synchronized
    private fun shutdown() {
        watchdog?.interrupt()
        watchdog = null
        Tunnel.stop()
        stopServer()
        running = false
        pingMs = -1L
        restarts = 0
        error = ""
        try { wake?.release() } catch (e: Exception) { }
        try { wifi?.release() } catch (e: Exception) { }
        wake = null
        wifi = null
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }
}
