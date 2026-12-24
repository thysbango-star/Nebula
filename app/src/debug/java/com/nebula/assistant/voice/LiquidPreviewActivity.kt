package com.nebula.assistant.voice

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Debug only: every mood of the Liquid Engine, sharp and feathered, so a test can see which path draws it. */
class LiquidPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = when {
            Build.VERSION.SDK_INT >= 33 -> "AGSL"
            LiquidEngine.gpuOnOldAndroid -> "OpenGL ES 2.0"
            else -> "drawn fallback"
        }
        android.util.Log.i("NebulaLiquid", "preview on API ${Build.VERSION.SDK_INT}: $path")
        setContent {
            Column(Modifier.fillMaxSize().background(Color(0xFF05060B)).padding(top = 24.dp)) {
                Text("Liquid Engine on API ${Build.VERSION.SDK_INT}: $path", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                LiquidEngine.Mood.entries.forEach { m -> Band(m, 0f, m.name) }
                Band(LiquidEngine.Mood.SPEAKING, 1f, "SPEAKING, feathered")
            }
        }
    }

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Band(mood: LiquidEngine.Mood, soft: Float, label: String) {
        val st = rememberLiquid(mood, if (mood == LiquidEngine.Mood.SPEAKING) 0.7f else 0.2f, 0.75f)
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)) {
            LiquidSurface(st, Modifier.fillMaxSize(), soft = soft)
            Text(label, color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
        }
    }
}
