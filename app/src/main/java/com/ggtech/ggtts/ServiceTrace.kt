package com.ggtech.ggtts

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ServiceTrace {
    private val lock = Any()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(context: Context, msg: String) {
        Log.d("GGTTS_SVC", msg)
        synchronized(lock) {
            try {
                val file = File(context.applicationContext.filesDir, "service_trace.txt")
                val lines = if (file.exists()) file.readLines().takeLast(35).toMutableList() else mutableListOf()
                lines.add("${fmt.format(Date())} | $msg")
                file.writeText(lines.joinToString("\n"))
            } catch (_: Exception) {
            }
        }
    }

    fun read(context: Context): String {
        synchronized(lock) {
            return try {
                val file = File(context.applicationContext.filesDir, "service_trace.txt")
                if (file.exists()) file.readText() else "No service events yet."
            } catch (e: Exception) {
                "Trace read error: ${e.message}"
            }
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            try {
                File(context.applicationContext.filesDir, "service_trace.txt").delete()
            } catch (_: Exception) {
            }
        }
    }
}
