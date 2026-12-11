package com.yulius.extstremio

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Pantau LIVE: atas = browser mesin yang dipakai add-on, bawah = catatan pencarian. */
class LiveActivity : Activity() {
    private lateinit var holder: FrameLayout
    private lateinit var logView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val t = Live.text().ifEmpty { "Menunggu permintaan dari Stremio..." }
            if (logView.text.toString() != t) logView.text = t
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0C0D12.toInt())
        }
        holder = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        logView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFC8CAD3.toInt())
            setPadding(24, 16, 24, 16)
        }
        root.addView(holder, LinearLayout.LayoutParams(-1, 0, 3f))
        root.addView(ScrollView(this).apply { addView(logView) }, LinearLayout.LayoutParams(-1, 0, 2f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        WebFetch.attach(holder)
        Thread { WebFetch.warm(Store.domain) }.start()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        WebFetch.detach(holder)
        super.onPause()
    }
}
