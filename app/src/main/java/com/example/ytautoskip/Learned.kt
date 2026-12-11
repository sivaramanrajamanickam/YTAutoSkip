package com.example.ytautoskip

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the app learns over time:
 *  - ad servers seen during ads that weren't skipped quickly (blocked after 2 sightings)
 *  - new "Skip" button styles, after YouTube changes them
 *  - a log of ads that weren't skipped quickly
 */
object Learned {
    private const val HITS_TO_BLOCK = 2

    private var prefs: SharedPreferences? = null
    private val hostCounts = HashMap<String, Int>()
    private val blocked = LinkedHashSet<String>()
    private val skip = LinkedHashSet<String>()
    private val failed = ArrayList<String>()
    private var ads = 0

    @Synchronized
    fun init(c: Context) {
        val p = c.getSharedPreferences("learned", Context.MODE_PRIVATE)
        prefs = p
        try {
            val o = JSONObject(p.getString("counts", "{}") ?: "{}")
            o.keys().forEach { k -> hostCounts[k] = o.getInt(k) }
            blocked.addAll(readArray(p, "blocked"))
            skip.addAll(readArray(p, "skip"))
            failed.addAll(readArray(p, "failed"))
            ads = p.getInt("ads", 0)
        } catch (_: Exception) {
        }
    }

    private fun readArray(p: SharedPreferences, key: String): List<String> {
        val a = JSONArray(p.getString(key, "[]") ?: "[]")
        return (0 until a.length()).map { a.getString(it) }
    }

    private fun save() {
        val p = prefs ?: return
        p.edit()
            .putString("counts", JSONObject(hostCounts.toMap()).toString())
            .putString("blocked", JSONArray(blocked.toList()).toString())
            .putString("skip", JSONArray(skip.toList()).toString())
            .putString("failed", JSONArray(failed.toList()).toString())
            .putInt("ads", ads)
            .apply()
    }

    /** Count hosts seen during a slow ad; returns hosts that just became blocked. */
    @Synchronized
    fun noteFailedAdHosts(candidates: Collection<String>): List<String> {
        val newly = ArrayList<String>()
        for (h in candidates) {
            val n = (hostCounts[h] ?: 0) + 1
            hostCounts[h] = n
            if (n >= HITS_TO_BLOCK && blocked.add(h)) newly.add(h)
        }
        if (hostCounts.size > 500) {
            hostCounts.keys.toList().take(hostCounts.size - 500).forEach { hostCounts.remove(it) }
        }
        save()
        return newly
    }

    @Synchronized
    fun isLearnedBlocked(host: String): Boolean {
        if (blocked.isEmpty()) return false
        var h = host
        while (h.contains('.')) {
            if (h in blocked) return true
            h = h.substringAfter('.')
        }
        return false
    }

    @Synchronized
    fun blockedList(): List<String> = blocked.toList()

    @Synchronized
    fun unblock(host: String) {
        blocked.remove(host)
        hostCounts.remove(host)
        save()
    }

    @Synchronized
    fun addSkipSelector(sel: String): Boolean {
        val added = skip.add(sel)
        if (added) save()
        return added
    }

    @Synchronized
    fun skipSelectors(): List<String> = skip.toList()

    @Synchronized
    fun skipSelectorsJson(): String = JSONArray(skip.toList()).toString()

    @Synchronized
    fun clearSkipSelectors() {
        skip.clear()
        save()
    }

    @Synchronized
    fun addFailedAd(details: String) {
        val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
        failed.add("$stamp  ${details.take(600)}")
        while (failed.size > 30) failed.removeAt(0)
        save()
    }

    @Synchronized
    fun failedAdList(): List<String> = failed.toList()

    @Synchronized
    fun countAd() {
        ads++
        save()
    }

    @Synchronized
    fun adsHandled(): Int = ads
}
