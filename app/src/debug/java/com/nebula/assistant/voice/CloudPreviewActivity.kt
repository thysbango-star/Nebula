package com.nebula.assistant.voice

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.rovian.CoinState
import com.nebula.assistant.ui.app.CloudOrb
import com.nebula.assistant.ui.app.NebulaAppTheme
import com.nebula.assistant.ui.app.NebulaTheme
import com.nebula.assistant.ui.app.Pal
import com.nebula.assistant.ui.app.Themes
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/**
 * Debug only: the cloud orb and the call-up pill, for the emulator test. Plays the call-up, a few seconds of
 * simulated voice (listening), thinking, then speaking. Extra "theme" picks a theme by name; "dark" forces dark.
 */
class CloudPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("theme")?.let { Themes.set(this, NebulaTheme.of(it.uppercase())) }
        val mode = if (intent.getBooleanExtra("dark", false)) "dark" else "light"
        android.util.Log.i("NebulaCloud", "preview on API ${Build.VERSION.SDK_INT}: ${if (CloudEngine.gpu) "AGSL" else "drawn fallback"}")
        setContent {
            NebulaAppTheme(mode) {
                LaunchedEffect(Unit) {
                    VoiceState.reset()
                    delay(600)
                    VoiceState.update { it.copy(phase = VoiceState.Phase.LISTENING, startedAt = System.currentTimeMillis()) }
                    val start = System.currentTimeMillis()
                    while (true) {
                        val s = (System.currentTimeMillis() - start) / 1000f
                        when {
                            s < 6f -> VoiceState.update { it.copy(phase = VoiceState.Phase.LISTENING,
                                level = if (s < 1.2f) 0f else (0.3f + 0.42f * abs(sin(s * 7.3f) * sin(s * 2.1f + 1f))).coerceIn(0f, 1f)) }
                            s < 9f -> VoiceState.update { it.copy(phase = VoiceState.Phase.THINKING, level = 0f) }
                            s < 14f -> VoiceState.update { it.copy(phase = VoiceState.Phase.SPEAKING, level = (0.25f + 0.4f * abs(sin(s * 6.1f))).coerceIn(0f, 1f),
                                // A long answer, so the walk shows the pill grown into a panel keeping its shape.
                                reply = "It's a light drizzle today, with temperatures around 27 to 28 °C, a 52% chance of rain overall and a 95% chance during the peak hour. The UV index tops out at about 10, and the air quality is moderate.") }
                            else -> VoiceState.update { it.copy(phase = VoiceState.Phase.LISTENING, level = 0.05f) }
                        }
                        delay(50)
                    }
                }
                val s = VoiceState.session.collectAsState().value
                val coin = when (s.phase) {
                    VoiceState.Phase.LISTENING -> CoinState.LISTENING
                    VoiceState.Phase.THINKING -> CoinState.THINKING
                    VoiceState.Phase.SPEAKING -> CoinState.RESPONDING
                    else -> CoinState.IDLE
                }
                Box(Modifier.fillMaxSize().background(Pal.bg)) {
                    Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        CloudOrb(200.dp, coin = coin, level = s.level)
                        Text("${Themes.selected.value.label} · ${if (CloudEngine.gpu) "AGSL" else "drawn"} · ${s.phase.name.lowercase()}",
                            color = Pal.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
                        CallIsland(onPlus = {}, onLive = {}, liveReady = true)
                    }
                }
            }
        }
    }
}

