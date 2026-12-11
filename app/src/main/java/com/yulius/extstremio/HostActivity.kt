package com.yulius.extstremio

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Layar utama: tombol ON/OFF besar + status host. */
class HostActivity : Activity() {
    private lateinit var power: Button
    private lateinit var status: TextView
    private lateinit var battery: Button
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private fun url() = Store.shareUrl()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF0C0D12.toInt())
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        power = Button(this).apply {
            textSize = 44f
            setTextColor(Color.WHITE)
            stateListAnimator = null
            setOnClickListener { toggle() }
        }
        root.addView(power, LinearLayout.LayoutParams(dp(220), dp(220)))
        status = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFFC8CAD3.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(20))
        }
        root.addView(status)
        fun add(label: String, action: () -> Unit): Button {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { action() }
            }
            root.addView(b, LinearLayout.LayoutParams(-1, -2))
            return b
        }
        add("Pasang lewat Stremio Web") { installWeb() }
        add("Salin URL") { copyUrl() }
        val modes = RadioGroup(this)
        listOf(
            "local" to "Lokal (HP ini saja)",
            "lan" to "Jaringan Wi-Fi / IP",
            "tunnel" to "Cloudflare Tunnel (eksperimental)",
        ).forEach { (value, label) ->
            val r = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                setTextColor(0xFFC8CAD3.toInt())
                setOnClickListener { setMode(value) }
            }
            modes.addView(r)
            if (Store.mode == value) modes.check(r.id)
        }
        root.addView(modes)
        add("Tunnel tetap (eksperimental)") { tunnelDialog() }
        add("Pantau LIVE") { startActivity(Intent(this, LiveActivity::class.java)) }
        add("Ext Finder / Pengaturan") { startActivity(Intent(this, FinderActivity::class.java)) }
        battery = add("Izinkan jalan tanpa batas baterai") { askBattery() }
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0C0D12.toInt())
            addView(root)
        })
    }

    private fun toggle() {
        val i = Intent(this, ServerService::class.java)
        if (Store.hostOn) {
            startService(i.setAction(ServerService.ACTION_STOP))
        } else {
            startForegroundService(i)
        }
        handler.postDelayed({ refresh() }, 300)
    }

    private fun refresh() {
        val on = ServerService.running
        power.text = if (on) "ON" else if (Store.hostOn) "..." else "OFF"
        power.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (on) 0xFF18A957.toInt() else 0xFF4A4D59.toInt())
        }
        status.text = if (on) {
            val s = (SystemClock.elapsedRealtime() - ServerService.since) / 1000
            val up = "%02d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
            val ping = if (ServerService.pingMs >= 0) "${ServerService.pingMs} ms" else "memeriksa..."
            "Aktif $up\nPing lokal: $ping | Restart: ${ServerService.restarts}\nTunnel: ${if (Store.useTunnel) Tunnel.status else "tidak dipakai"}\n${url()}"
        } else {
            ServerService.error.ifEmpty { "Mati. Ketuk tombol untuk menyalakan." }
        }
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        battery.visibility = if (pm.isIgnoringBatteryOptimizations(packageName)) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun setMode(mode: String) {
        if (Store.mode == mode) return
        Store.mode = mode
        apply()
    }

    private fun apply() {
        if (Store.hostOn) startForegroundService(Intent(this, ServerService::class.java).setAction(ServerService.ACTION_APPLY))
    }

    /** Sama seperti installWeb di kode asli: web.stremio.com membuka dialog pasang add-on. */
    private fun installWeb() {
        if (!ServerService.running || url().isEmpty()) {
            Toast.makeText(this, "Nyalakan dulu (ON) dan tunggu siap", Toast.LENGTH_LONG).show()
            return
        }
        val link = "https://web.stremio.com/#/addons?addon=" + Uri.encode(url())
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak ada browser", Toast.LENGTH_LONG).show()
        }
    }

    private fun copyUrl() {
        if (url().isEmpty()) {
            Toast.makeText(this, "Nyalakan dulu dan tunggu status online", Toast.LENGTH_LONG).show()
            return
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("manifest", url()))
        Toast.makeText(this, "URL disalin. Tempel di Addons Stremio pada device lain.", Toast.LENGTH_LONG).show()
    }

    private fun tunnelDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        val token = EditText(this).apply {
            hint = "Token tunnel (kosong = URL acak)"
            setSingleLine()
            setText(Store.tunnelToken)
        }
        val host = EditText(this).apply {
            hint = "Hostname, mis. addon.domainku.com"
            setSingleLine()
            setText(Store.publicHost.removePrefix("https://"))
        }
        box.addView(token)
        box.addView(host)
        AlertDialog.Builder(this)
            .setTitle("Tunnel tetap")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                Store.tunnelToken = token.text.toString()
                Store.publicHost = host.text.toString()
                if (Store.useTunnel) apply()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Exception) { }
        }
    }

    override fun onResume() {
        super.onResume()
        // dipulihkan bila sistem sempat mematikan proses saat host masih ON
        if (Store.hostOn && !ServerService.running) startForegroundService(Intent(this, ServerService::class.java))
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }
}
