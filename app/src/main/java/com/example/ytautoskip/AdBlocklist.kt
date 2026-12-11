package com.example.ytautoskip

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ad-server blocking: a bundled list, a public list downloaded daily,
 * ad paths on YouTube itself, and servers the app has learned.
 */
object AdBlocklist {

    private const val LIST_URL =
        "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0&mimetype=plaintext"
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    // Never block these, or video, images or sign-in would break.
    private val safeSuffixes = listOf(
        "youtube.com", "youtu.be", "youtube-nocookie.com", "googlevideo.com", "ytimg.com",
        "gstatic.com", "ggpht.com", "googleusercontent.com", "googleapis.com"
    )
    private val safeExact = setOf("google.com", "www.google.com", "accounts.google.com", "consent.google.com")

    // Ad and ad-tracking addresses on YouTube's own servers.
    private val blockedPaths = listOf(
        "/pagead/", "/api/stats/ads", "/ptracking", "/pcs/activeview", "/get_midroll_info"
    )

    @Volatile
    private var hosts: Set<String> = emptySet()
    private var appContext: Context? = null
    val blockedCount = AtomicInteger(0)

    fun init(context: Context) {
        appContext = context.applicationContext
        load()
        val cache = cacheFile() ?: return
        if (!cache.exists() || System.currentTimeMillis() - cache.lastModified() > MAX_AGE_MS) {
            updateNow(null)
        }
    }

    private fun cacheFile(): File? = appContext?.let { File(it.filesDir, "blocklist.txt") }

    fun updateNow(done: ((Boolean) -> Unit)?) {
        Thread {
            val ok = download()
            if (ok) load()
            if (done != null) Handler(Looper.getMainLooper()).post { done(ok) }
        }.start()
    }

    private fun download(): Boolean {
        val ctx = appContext ?: return false
        val cache = cacheFile() ?: return false
        return try {
            val tmp = File(ctx.filesDir, "blocklist.tmp")
            URL(LIST_URL).openStream().use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            }
            if (tmp.length() > 1000) {
                tmp.renameTo(cache)
                EventLog.add("Ad-server list updated")
                true
            } else {
                tmp.delete()
                false
            }
        } catch (e: Exception) {
            EventLog.add("Ad-server list update failed: ${e.message}")
            false
        }
    }

    private fun load() {
        val ctx = appContext ?: return
        val set = HashSet<String>()
        try {
            ctx.assets.open("blocklist.txt").bufferedReader().useLines { lines -> lines.forEach { add(set, it) } }
        } catch (_: Exception) {
        }
        val cache = cacheFile()
        if (cache != null && cache.exists()) {
            try {
                cache.forEachLine { add(set, it) }
            } catch (_: Exception) {
            }
        }
        hosts = set
    }

    private fun add(set: MutableSet<String>, raw: String) {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) return
        val host = line.split(Regex("\\s+")).last().lowercase()
        if (host.contains('.')) set.add(host)
    }

    fun size(): Int = hosts.size

    fun isSafe(host: String): Boolean {
        val h = host.lowercase()
        return h in safeExact || safeSuffixes.any { h == it || h.endsWith(".$it") }
    }

    fun isBlockedHost(host: String): Boolean {
        val lower = host.lowercase()
        if (isSafe(lower)) return false
        if (Learned.isLearnedBlocked(lower)) return true
        val list = hosts
        var h = lower
        while (h.contains('.')) {
            if (h in list) return true
            h = h.substringAfter('.')
        }
        return false
    }

    fun isBlocked(url: Uri): Boolean {
        val host = url.host ?: return false
        val path = url.path ?: ""
        val blocked = blockedPaths.any { path.startsWith(it) } || isBlockedHost(host)
        if (blocked) blockedCount.incrementAndGet()
        return blocked
    }
}
