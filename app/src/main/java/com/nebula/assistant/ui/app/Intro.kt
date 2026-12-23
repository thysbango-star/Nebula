package com.nebula.assistant.ui.app

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.rovian.CoinState
import kotlinx.coroutines.launch

private data class IntroPage(val lead: String, val accent: String, val text: String, val top: Color, val bottom: Color, val art: Int)

private val PAGES = listOf(
    IntroPage("Your companion ", "for every idea", "Nebula thinks with you, talks with you, and gets things done on your phone.", Color(0xFF2B2B30), Color(0xFF0C0C0E), 0),
    IntroPage("Ask anything, ", "anytime", "Type, talk, or go Live and show it your world through the camera or your screen.", Color(0xFF3A2F7A), Color(0xFF120E2A), 1),
    IntroPage("Tailored ", "to you", "Remembers what you choose to share, picks the right model for each question, and stays out of the way.", Color(0xFF4A4A52), Color(0xFF16161A), 2),
    IntroPage("More than ", "just text", "Images, documents, messages and tasks. Powered by Rovian Intelligence 26.4.", Color(0xFF5B4E3C), Color(0xFF17130E), 3),
)

/** First run: four big panels, swipe or tap Continue. */
@Composable
fun Intro(onDone: () -> Unit) {
    val pager = rememberPagerState { PAGES.size }
    val scope = rememberCoroutineScope()
    Backdrop(Modifier.fillMaxSize(), aurora = true, dim = 0.15f) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Nebula", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Spacer(Modifier.weight(1f))
                Text("Skip", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.clip(CircleShape).pressable(onDone).padding(10.dp))
            }
            HorizontalPager(pager, Modifier.weight(1f), pageSpacing = 12.dp, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) { i ->
                val pg = PAGES[i]
                Column(Modifier.fillMaxSize().clip(RoundedCornerShape(34.dp)).background(Color.White.copy(alpha = 0.14f))
                    .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(34.dp)).padding(26.dp)) {
                    // Landscape (short screens, tablets on their side): art beside the words so nothing is cut off.
                    val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 520
                    val words: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
                        Text(buildAnnotatedString {
                            append(pg.lead)
                            withStyle(SpanStyle(fontFamily = Accent, fontStyle = FontStyle.Italic, color = Color.White.copy(alpha = 0.72f))) { append(pg.accent) }
                        }, color = Color.White, style = MaterialTheme.typography.displaySmall.copy(fontSize = if (short) 28.sp else 34.sp, lineHeight = if (short) 33.sp else 40.sp))
                        Text(pg.text, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                    }
                    if (short) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { Art(pg.art) }
                        Column(Modifier.weight(1.4f).padding(start = 20.dp), content = words)
                    } else {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { Art(pg.art) }
                        words()
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.Center) {
                repeat(PAGES.size) { i ->
                    val w by animateDpAsState(if (pager.currentPage == i) 22.dp else 7.dp, spring(dampingRatio = 0.7f), label = "dot")
                    Box(Modifier.padding(horizontal = 3.dp).height(7.dp).width(w).clip(CircleShape).background(Color.White.copy(alpha = if (pager.currentPage == i) 0.95f else 0.3f)))
                }
            }
            val last = pager.currentPage == PAGES.lastIndex
            Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp).fillMaxWidth().height(58.dp).clip(CircleShape).background(Color.White)
                .pressable({ if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }), contentAlignment = Alignment.Center) {
                Text(if (last) "Get started" else "Continue", style = MaterialTheme.typography.titleMedium, color = Color(0xFF0B0B0D))
            }
        }
    }
}

@Composable
private fun Art(kind: Int) {
    when (kind) {
        0 -> NebulaLogoMark(150.dp, gradient = true)
        1 -> Box(contentAlignment = Alignment.Center) { NebulaOrb(150.dp, state = CoinState.LISTENING, level = 0.4f) }
        2 -> Canvas(Modifier.size(220.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            for (k in 0 until 5) drawCircle(Color.White.copy(alpha = 0.10f + k * 0.05f), size.minDimension / 2 * (1f - k * 0.17f), c, style = Stroke(2f + k))
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), c, size.minDimension * 0.18f), size.minDimension * 0.18f, c)
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Color(0xFFE8D9C4), Color(0xFFB9AEFF), Color(0xFFDADADF)).forEachIndexed { i, col ->
                Box(Modifier.size(width = 78.dp, height = (150 - i * 22).dp).clip(RoundedCornerShape(22.dp)).background(Brush.verticalGradient(listOf(col, col.copy(alpha = 0.35f)))))
            }
        }
    }
}
