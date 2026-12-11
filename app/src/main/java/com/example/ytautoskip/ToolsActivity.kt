package com.example.ytautoskip

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewCompat

/** Separate screen: crash report, learned ad servers and skip buttons, recent activity. */
class ToolsActivity : Activity() {

    private lateinit var list: LinearLayout
    private val dp by lazy { resources.displayMetrics.density }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(0xFF12142B.toInt())
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * dp).toInt()
            setPadding(p, p, p, p)
        }
        scroll.addView(list)
        setContentView(scroll)
        title = "YT AutoSkip tools"
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        list.removeAllViews()

        heading("Status")
        text(
            "Ad servers in public list: ${AdBlocklist.size()}\n" +
                "Ad servers learned: ${Learned.blockedList().size}\n" +
                "Skip buttons learned: ${Learned.skipSelectors().size}\n" +
                "Video ads handled: ${Learned.adsHandled()}\n" +
                "Ad requests blocked since opening: ${AdBlocklist.blockedCount.get()}"
        )
        button("Send crash report") { sendReport() }
        button("Update ad-server list now") { v ->
            v.isEnabled = false
            AdBlocklist.updateNow { ok ->
                Toast.makeText(
                    this,
                    if (ok) "Ad-server list updated" else "Update failed. Check your internet.",
                    Toast.LENGTH_SHORT
                ).show()
                refresh()
            }
        }
        button("Stop background play and close app") { stopApp() }

        heading("Last crash")
        text(CrashStore.read(this).ifBlank { "No crashes recorded." }.takeLast(4000))
        button("Clear crash log and activity") {
            CrashStore.clear(this)
            EventLog.clear()
            refresh()
        }

        heading("Learned ad servers")
        hint("Blocked automatically after appearing during two ads that weren't skipped quickly. Tap one to unblock it.")
        val learned = Learned.blockedList()
        if (learned.isEmpty()) text("None yet.")
        learned.forEach { host ->
            text(host).apply {
                setTextColor(0xFFFF8A8E.toInt())
                setOnClickListener { confirmUnblock(host) }
            }
        }

        heading("Learned skip buttons")
        hint("New Skip-button styles found after YouTube changed its page. They're used automatically next time.")
        val skips = Learned.skipSelectors()
        text(if (skips.isEmpty()) "None yet." else skips.joinToString("\n"))
        if (skips.isNotEmpty()) button("Forget learned skip buttons") {
            Learned.clearSkipSelectors()
            refresh()
        }

        heading("Ads not skipped quickly")
        val failed = Learned.failedAdList()
        text(if (failed.isEmpty()) "None." else failed.takeLast(20).reversed().joinToString("\n\n")).apply {
            textSize = 12f
        }

        heading("Recent activity")
        text(EventLog.all().takeLast(80).reversed().joinToString("\n").ifBlank { "Nothing yet." }).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
        }
    }

    private fun heading(s: String) {
        list.addView(TextView(this).apply {
            text = s
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, (18 * dp).toInt(), 0, (6 * dp).toInt())
        })
    }

    private fun hint(s: String) {
        list.addView(TextView(this).apply {
            text = s
            textSize = 13f
            setTextColor(0xFF9EA3D6.toInt())
            setPadding(0, 0, 0, (6 * dp).toInt())
        })
    }

    private fun text(s: String): TextView {
        val tv = TextView(this).apply {
            text = s
            textSize = 14f
            setTextColor(0xFFE6E7F5.toInt())
            setTextIsSelectable(false)
            setPadding(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
        }
        list.addView(tv)
        return tv
    }

    private fun button(label: String, onClick: (View) -> Unit) {
        list.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener(onClick)
        })
    }

    private fun confirmUnblock(host: String) {
        AlertDialog.Builder(this)
            .setMessage("Unblock $host?")
            .setPositiveButton("Unblock") { _, _ ->
                Learned.unblock(host)
                EventLog.add("Unblocked $host")
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun sendReport() {
        val appVersion = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Exception) {
            "?"
        }
        val webViewVersion = try {
            WebViewCompat.getCurrentWebViewPackage(this)?.versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        val report = buildString {
            appendLine("YT AutoSkip report")
            appendLine("App version: $appVersion")
            appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("WebView: $webViewVersion")
            appendLine()
            appendLine("== Crashes ==")
            appendLine(CrashStore.read(this@ToolsActivity).ifBlank { "None" })
            appendLine()
            appendLine("== Ads not skipped quickly ==")
            Learned.failedAdList().takeLast(20).forEach { appendLine(it) }
            appendLine()
            appendLine("== Learned skip buttons ==")
            Learned.skipSelectors().forEach { appendLine(it) }
            appendLine()
            appendLine("== Learned ad servers ==")
            Learned.blockedList().forEach { appendLine(it) }
            appendLine()
            appendLine("== Recent activity ==")
            EventLog.all().takeLast(150).forEach { appendLine(it) }
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "YT AutoSkip report")
            putExtra(Intent.EXTRA_TEXT, report.take(90000))
        }
        startActivity(Intent.createChooser(send, "Send report"))
    }

    private fun stopApp() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_EXIT, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
        finish()
    }
}
