package com.nebula.assistant.voice

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nebula.assistant.data.ChatMessage
import com.nebula.assistant.data.Conversation
import com.nebula.assistant.ui.app.ChatActions
import com.nebula.assistant.ui.app.ChatLive
import com.nebula.assistant.ui.app.ChatScreen
import com.nebula.assistant.ui.app.LocalTablet
import com.nebula.assistant.ui.app.OnAurora
import com.nebula.assistant.ui.app.TabletHeader
import com.nebula.assistant.ui.app.TabletSidebar
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config
import java.io.File

/** Stills of the tablet layout (the ChatGPT-iPad design) at a 10" landscape tablet size. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h600dp-land-mdpi")
class TabletStills {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var which by mutableStateOf("home")

    @Test
    fun stills() {
        assumeTrue(System.getProperty("nebula.film") == "1")
        com.nebula.assistant.ui.app.chatItemMotion = false
        val out = File((System.getProperty("nebula.filmDir") ?: "build/notch-film").replace("notch-film", "tablet-stills")).apply { deleteRecursively(); mkdirs() }
        val convs = listOf("Jazz night poster", "Plan Saturday", "Rovian pitch notes", "Kotlin build error", "Birthday ideas for Mum")
            .map { Conversation(title = it, messages = listOf(ChatMessage(role = "user", text = it))) }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            OnAurora {
                CompositionLocalProvider(LocalTablet provides true) {
                    Row(Modifier.fillMaxSize().background(Color.Black)) {
                        TabletSidebar("Simon", convs, convs[1].id, emptyList(), emptyList(), {}, {}, {}, {}, {}, {})
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            TabletHeader("auto", false, 0, {}, {}, {}, {})
                            Box(Modifier.weight(1f)) {
                                val msgs = if (which == "home") emptyList() else listOf(
                                    ChatMessage(role = "user", text = "Plan my Saturday around the jazz night"),
                                    ChatMessage(role = "assistant", text = "Here's a relaxed plan: brunch at 11, a walk by the river, a nap, then doors at 8 for the jazz night at The Blue Room."))
                                ChatScreen(msgs, emptyMap(), emptyMap(), ChatLive(null, null, "Gemini · Fast", com.nebula.assistant.rovian.CoinState.IDLE),
                                    true, "Simon", ChatActions({ _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {})) {}
                            }
                        }
                    }
                }
            }
        }
        fun snap(name: String) {
            rule.mainClock.advanceTimeBy(1500)
            val v = (rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(out, "tablet-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        snap("home")
        which = "chat"; snap("chat")
    }
}
