package com.example.ytautoskip

import android.content.Context
import java.io.File
import java.net.URL

/**
 * Domain blocklist. Loads a bundled list, then a cached copy of a public ad-server list,
 * and re-downloads that public list when it is more than a day old.
 */
object AdBlocklist {

    private const val LIST_URL =
        "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0&mimetype=plaintext"
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    // Hosts that must never be blocked or video / login would break.
    private val safeSuffixes = listOf(
        "youtube.com", "googlevideo.com", "ytimg.com", "gstatic.com", "ggpht.com",
        "googleusercontent.com"
    )
    private val safeExact = setOf("www.google.com", "accounts.google.com", "consent.google.com")

    @Volatile
    private var hosts: Set<String> = emptySet()

    fun init(context: Context) {
        val cache = File(context.filesDir, "blocklist.txt")
        load(context, cache)

        if (!cache.exists() || System.currentTimeMillis() - cache.lastModified() > MAX_AGE_MS) {
            Thread {
                try {
                    val tmp = File(context.filesDir, "blocklist.tmp")
                    URL(LIST_URL).openStream().use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    }
                    if (tmp.length() > 1000) {
                        tmp.renameTo(cache)
                        load(context, cache)
                    } else {
                        tmp.delete()
                    }
                } catch (e: Exception) {
                    // Offline or blocked: keep using what we have.
                }
            }.start()
        }
    }

    private fun load(context: Context, cache: File) {
        val set = HashSet<String>()
        try {
            context.assets.open("blocklist.txt").bufferedReader().useLines { lines ->
                lines.forEach { add(set, it) }
            }
        } catch (e: Exception) {}
        if (cache.exists()) {
            try {
                cache.forEachLine { add(set, it) }
            } catch (e: Exception) {}
        }
        hosts = set
    }

    private fun add(set: MutableSet<String>, raw: String) {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) return
        val host = line.split(Regex("\\s+")).last().lowercase()
        if (host.contains('.')) set.add(host)
    }

    fun isBlocked(host: String): Boolean {
        var h = host.lowercase()
        if (h in safeExact || safeSuffixes.any { h == it || h.endsWith(".$it") }) return false
        val list = hosts
        while (h.contains('.')) {
            if (h in list) return true
            h = h.substringAfter('.')
        }
        return false
    }
}
