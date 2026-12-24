package com.nebula.assistant.exo

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.nebula.assistant.ui.MainActivity
import com.nebula.assistant.widgets.AskActivity

/**
 * Nebula's door for EXO, Rovian's app connector (Forma's search and EXO page use it). Two actions are registered in
 * the manifest: "ask" and "tasks".
 *
 * Anything arriving here comes from another app, so it is never acted on by itself: a question opens Nebula's Ask
 * box with the words filled in, and you send it. That keeps another app from making Nebula text or call anyone.
 */
class ExoEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val capability = intent?.getStringExtra(EXTRA_CAPABILITY)
        val payload = intent?.getStringExtra(EXTRA_PAYLOAD)?.trim()?.take(2000).orEmpty()
        val next = when (capability) {
            "tasks" -> Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "tasks")
            else -> Intent(this, AskActivity::class.java).putExtra("prefill", payload)
        }
        runCatching { startActivity(next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    companion object {
        const val EXTRA_CAPABILITY = "com.rovian.exo.extra.CAPABILITY"
        const val EXTRA_PAYLOAD = "com.rovian.exo.extra.PAYLOAD"
    }
}
