package com.nebula.assistant.ui.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nebula.assistant.data.ChatMessage
import com.nebula.assistant.rovian.CoinState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Pull up past the end of a chat to start a new one: a full pull starts one, a short or taken-back pull doesn't. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h860dp-mdpi")
class PullNewChatTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var started = 0

    @Before
    fun show() {
        chatItemMotion = false
        val msgs = listOf(
            ChatMessage(role = "user", text = "Plan my Saturday around the jazz night"),
            ChatMessage(role = "assistant", text = "Brunch at 11, a walk by the river, then doors at 8 for the jazz night."))
        rule.setContent {
            OnAurora {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    ChatScreen(msgs, emptyMap(), emptyMap(), ChatLive(null, null, "", CoinState.IDLE), true, "Simon",
                        ChatActions({ _, _ -> }, {}, {}, { _, _ -> }, {}, {}, {}, newChat = { started++ })) {}
                }
            }
        }
        rule.waitForIdle()
    }

    /** Finger down near the bottom of the thread, moved by each step in turn (negative = up), then lifted. */
    private fun drag(vararg steps: Float) {
        rule.onNodeWithTag("thread").performTouchInput {
            down(Offset(centerX, bottom - 60f))
            for (s in steps) { val n = 12; repeat(n) { moveBy(Offset(0f, s / n), delayMillis = 16) } }
            up()
        }
        rule.waitForIdle()
    }

    @Test fun fullPullStartsOneNewChat() { drag(-420f); assertEquals(1, started) }

    @Test fun shortPullDoesNothing() { drag(-70f); assertEquals(0, started) }

    @Test fun pullTakenBackDoesNothing() { drag(-420f, 400f); assertEquals(0, started) }

    @Test fun twoPullsStartTwo() { drag(-420f); drag(-420f); assertEquals(2, started) }

    /** Stills of the ring part-way, nearly there and armed, for review (CI uploads them on branch builds). */
    @Test
    fun stills() {
        val out = File((System.getProperty("nebula.filmDir") ?: "build/notch-film").replace("notch-film", "pull-stills")).apply { mkdirs() }
        fun snap(name: String) {
            rule.mainClock.advanceTimeBy(600)
            val v = rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(out, "pull-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        rule.mainClock.autoAdvance = false
        val node = rule.onNodeWithTag("thread")
        node.performTouchInput { down(Offset(centerX, bottom - 60f)) }
        listOf(-60f to "1-start", -40f to "2-half", -25f to "3-near", -60f to "4-armed").forEach { (dy, name) ->
            node.performTouchInput { repeat(8) { moveBy(Offset(0f, dy / 8), delayMillis = 16) } }
            snap(name)
        }
        node.performTouchInput { up() }
        snap("5-released")
        assertEquals(1, started)
    }
}
