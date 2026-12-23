package com.nebula.assistant.voice

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nebula.assistant.ui.app.RovianLogo
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Underlight states and the Rovian mark's loop, rendered on Android 8.0 (API 26). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26], qualifiers = "w392dp-h1100dp-xhdpi")
class UnderlightStills {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun stills() {
        assumeTrue(System.getProperty("nebula.film") == "1")
        val out = File((System.getProperty("nebula.filmDir") ?: "build/notch-film").replace("notch-film", "underlight-stills")).apply { deleteRecursively(); mkdirs() }
        val tones = listOf("Idle" to Underlight.Idle, "Listening" to Underlight.Listening, "Thinking" to Underlight.Thinking, "Speaking" to Underlight.Speaking,
            "Call" to Underlight.Call, "Message" to Underlight.Message, "Volume" to Underlight.Volume, "Bluetooth" to Underlight.Bluetooth, "Task" to Underlight.Task)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Column(Modifier.fillMaxSize().background(Color(0xFF0A1330)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                tones.forEachIndexed { i, (name, t) ->
                    val st = rememberUnderlight(t, level = if (name == "Speaking" || name == "Listening") 0.6f else 0f)
                    val lite = i == 1   // one in lighter-effects mode, for comparison
                    Box(Modifier.fillMaxWidth().height(64.dp)) {
                        Canvas(Modifier.matchParentSize()) { drawUnderlight(st, size.height / 2f, lite = false) }
                        Text(name, color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 24.dp))
                    }
                    if (lite) Box(Modifier.fillMaxWidth().height(64.dp)) {
                        Canvas(Modifier.matchParentSize()) { drawUnderlight(st, size.height / 2f, lite = true) }
                        Text("Listening · lighter effects", color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 24.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0f, 0.35f, 0.9f, 1.4f, 1.9f, 2.4f, 3.1f, 4.6f).forEach { t ->
                        Box(Modifier.size(40.dp).background(Color(0xFFF0F0F4))) { Canvas(Modifier.fillMaxSize()) { with(RovianLogo) { drawRovian(t) } } }
                    }
                }
            }
        }
        fun snap(name: String) {
            rule.mainClock.advanceTimeBy(2500)
            val v = (rule.activity.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        snap("underlight-a"); snap("underlight-b")
    }
}
