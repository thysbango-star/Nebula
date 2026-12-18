package com.nebula.assistant.rovian

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.nebula.assistant.device.NebulaAccessibility
import com.nebula.assistant.intel.CalendarIntel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * C.O.X. — Nebula's contextual awareness layer. Each turn it gathers what a person standing next to you would
 * notice (what's on screen, the time, battery, connection, whether music is playing, your next meeting) and which
 * apps you actually use for notes and documents, so COIN can resolve "my meeting", "this", "write it down" without
 * asking. Everything here is read from the real device at the moment of asking; nothing is guessed or stored.
 */
object Cox {

    /** Apps that can take a note or a document, best first. Only installed ones are ever offered. */
    private val NOTES = listOf(
        "com.samsung.android.app.notes" to "Samsung Notes",
        "com.google.android.keep" to "Google Keep",
        "com.microsoft.office.onenote" to "OneNote",
        "notion.id" to "Notion",
        "md.obsidian" to "Obsidian",
    )
    private val DOCS = listOf(
        "com.google.android.apps.docs.editors.docs" to "Google Docs",
        "com.microsoft.office.word" to "Microsoft Word",
        "com.microsoft.office.officehubrow" to "Microsoft 365",
        "notion.id" to "Notion",
    )

    private fun installed(ctx: Context, pkg: String) = runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    fun notesApps(ctx: Context) = NOTES.filter { installed(ctx, it.first) }
    fun docsApps(ctx: Context) = DOCS.filter { installed(ctx, it.first) }

    private fun label(ctx: Context, pkg: String): String = runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /** The context block added to Nebula's instructions for this turn. Short: every line is something COIN can use. */
    fun block(ctx: Context): String {
        val lines = mutableListOf<String>()
        NebulaAccessibility.instance?.foregroundPackage?.takeIf { it.isNotBlank() }?.let { lines += "On screen: ${label(ctx, it)} ($it)" }

        runCatching {
            val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            if (lvl >= 0) lines += "Battery: ${lvl * 100 / scale}%${if (plugged) ", charging" else ""}"
        }

        runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            lines += "Connection: " + when {
                caps == null -> "offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                else -> "online"
            }
        }

        runCatching {
            val am = ctx.getSystemService(AudioManager::class.java)
            if (am.isMusicActive) lines += "Media: something is playing right now"
            lines += "Ringer: " + when (am.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "on" }
            val bt = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || (android.os.Build.VERSION.SDK_INT >= 31 && it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
            if (bt) lines += "Audio: headphones connected"
        }

        if (CalendarIntel.connected(ctx)) runCatching {
            CalendarIntel.next(ctx)?.let { e ->
                val f = SimpleDateFormat("EEE HH:mm", Locale.ENGLISH)
                lines += "Next event (\"my meeting\"): ${e.title.ifBlank { "Untitled" }} at ${f.format(Date(e.start))}${if (e.location.isNotBlank()) ", ${e.location}" else ""}"
            }
        }

        val notes = notesApps(ctx).map { it.second }
        val docs = docsApps(ctx).map { it.second }
        if (notes.isNotEmpty()) lines += "Notes apps installed (preferred first): ${notes.joinToString()}"
        if (docs.isNotEmpty()) lines += "Document apps installed: ${docs.joinToString()}"

        val jobs = com.nebula.assistant.agent.Jobs.jobs.value.filter { it.status == com.nebula.assistant.agent.Jobs.Status.RUNNING }
        if (jobs.isNotEmpty()) lines += "Working in the background: " + jobs.joinToString { "${it.kind} \"${it.title.take(40)}\" (${it.stage})" }

        return if (lines.isEmpty()) "" else "Right now (C.O.X., read live from the phone; use it, never recite it):\n" + lines.joinToString("\n") { "- $it" }
    }

    /** COIN + COX working rules for every turn. */
    const val RULES = """
How you think in conversation (C.O.I.N.):
- Keep track of what "it", "that", "them", "the second one" refer to from the last few turns, and resolve them yourself. When the user clearly changes topic, let the old thread go.
- Reversible actions (a note, a reminder, a timer, a draft, opening an app): just do it and mention how to change it. Irreversible or outward actions (sending, calling, paying, deleting): if one detail is genuinely missing, ask one crisp question; never guess a recipient.
- Speak the headline; put detail on screen. Never read out long lists, tables, links or numbers in bulk: say the short version and say the rest is on screen.
- If you misheard or got it wrong, fix it in one sentence and move on. No long apologies.
How you use context (C.O.X.):
- "This", "here", "what I'm looking at" mean the app on screen. "My meeting" means the next event. Use the context block; only ask when it doesn't settle it.
- Route by intent to the user's own apps: a quick note goes to their notes app (open it with open_app and type the note with type_text, or create a document if no notes app is installed); a full document is made with start_document.
- Slow work (images, whole documents) runs in the background: start it, say in a few words that it's on its way, and keep the conversation going. It arrives in the chat by itself, so never pretend it's finished and never wait for it.
"""
}
