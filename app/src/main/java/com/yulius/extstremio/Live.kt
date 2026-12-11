package com.yulius.extstremio

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Catatan aktivitas mesin untuk layar Pantau LIVE. */
object Live {
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun log(msg: String) {
        lines.addFirst(time.format(Date()) + "  " + msg)
        while (lines.size > 80) lines.removeLast()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")
}
