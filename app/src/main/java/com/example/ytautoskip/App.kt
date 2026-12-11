package com.example.ytautoskip

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        EventLog.init(this)
        Learned.init(this)
        AdBlocklist.init(this)

        // Save any crash so it can be sent from the Tools screen.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                CrashStore.save(this, "Thread: ${thread.name}\n$sw")
                EventLog.add("App crashed: ${error.javaClass.simpleName}: ${error.message}")
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }
}

object CrashStore {
    private fun file(c: Context) = File(c.filesDir, "crash.txt")

    @Synchronized
    fun save(c: Context, text: String) {
        val f = file(c)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val old = if (f.exists()) f.readText() else ""
        f.writeText((old + "\n===== $stamp =====\n" + text).takeLast(30000))
    }

    @Synchronized
    fun read(c: Context): String = file(c).let { if (it.exists()) it.readText().trim() else "" }

    @Synchronized
    fun clear(c: Context) {
        file(c).delete()
    }
}

object EventLog {
    private const val MAX = 400
    private var file: File? = null
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    @Synchronized
    fun init(c: Context) {
        val f = File(c.filesDir, "events.log")
        file = f
        if (f.exists()) {
            try {
                f.readLines().takeLast(MAX).forEach { lines.addLast(it) }
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    fun add(msg: String) {
        lines.addLast(fmt.format(Date()) + "  " + msg)
        while (lines.size > MAX) lines.removeFirst()
        try {
            file?.writeText(lines.joinToString("\n"))
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun all(): List<String> = lines.toList()

    @Synchronized
    fun clear() {
        lines.clear()
        file?.delete()
    }
}
