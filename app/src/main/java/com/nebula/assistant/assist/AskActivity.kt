package com.nebula.assistant.assist

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.notch.AskLook
import com.nebula.assistant.notch.NebulaSphere
import com.nebula.assistant.voice.VoiceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Search or Ask, after iOS 27: swipe down on the notch and it stretches into a bar you can type into, with what
 * you asked lately under it. The answer comes back in the notch, not here. An activity (not the overlay) so the
 * keyboard works everywhere.
 */
class AskActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        val prefs = NebulaPrefs(this)
        setContent {
            AskPanel(
                recent = AskSession.recent(this),
                screen = prefs.screenShare,
                onAsk = { q -> AskSession.ask(this, q) },
                onMic = {
                    startActivity(Intent(this, com.nebula.assistant.ui.TalkActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                },
                onDone = { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) },
            )
        }
    }

    override fun onResume() { super.onResume(); AskSession.panel(true) }
    override fun onPause() { super.onPause(); AskSession.panel(false) }

    companion object {
        fun open(context: Context) {
            if (VoiceState.session.value.active) return
            context.startActivity(Intent(context, AskActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }
}

/**
 * The panel itself (also drawn by the film). It grows out of the notch: the bar stretches from the island's size
 * on one spring, then the card of suggestions drops in under it. Closing runs the same in reverse.
 */
@Composable
fun AskPanel(
    recent: List<String>,
    screen: Boolean,
    onAsk: (String) -> Unit,
    onMic: () -> Unit,
    onDone: () -> Unit,
    typed: String? = null,
    focus: Boolean = true,
) {
    var text by remember { mutableStateOf("") }
    val shown = typed ?: text
    val grow = remember { Animatable(0f) }
    val drop = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val focuser = remember { FocusRequester() }
    var leaving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        launch { grow.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 330f)) }
        delay(110)
        drop.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 300f))
    }
    LaunchedEffect(Unit) { if (focus) { delay(160); runCatching { focuser.requestFocus() } } }

    fun leave(then: () -> Unit = {}) {
        if (leaving) return
        leaving = true
        scope.launch {
            launch { drop.animateTo(0f, tween(140)) }
            delay(60)
            grow.animateTo(0f, spring(dampingRatio = 1f, stiffness = 520f))
            then(); onDone()
        }
    }
    fun submit(q: String) { if (q.isNotBlank()) leave { onAsk(q) } }

    BackHandler { leave() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.34f * drop.value))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { leave() },
    ) {
        val fullW: Dp = (maxWidth - 24.dp).coerceAtMost(392.dp)
        val p = grow.value
        val barW = lerp(AskLook.restWidth, fullW, p)
        val barH = lerp(AskLook.restHeight, 54.dp, p)
        Column(Modifier.align(Alignment.TopCenter).padding(top = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // The bar: the notch, stretched.
            Box(
                Modifier
                    .size(barW, barH)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black)
                    .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f * p), Color.White.copy(alpha = 0.04f * p))), RoundedCornerShape(50))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
            ) {
                Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 7.dp).graphicsLayer { alpha = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f) },
                    verticalAlignment = Alignment.CenterVertically) {
                    NebulaSphere(barH - 18.dp, VoiceState.Phase.IDLE, 0f)
                    Spacer(Modifier.width(11.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (shown.isEmpty()) Text("Search or ask Nebula", color = Color.White.copy(alpha = 0.42f), style = AskLook.field)
                        BasicTextField(
                            value = shown, onValueChange = { text = it }, singleLine = true, textStyle = AskLook.field.copy(color = Color.White),
                            cursorBrush = SolidColor(Color(0xFFF2A31B)),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { submit(text) }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focuser),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val send = shown.isNotBlank()
                    Box(
                        Modifier.size(barH - 14.dp).clip(CircleShape)
                            .background(if (send) AskLook.gradient else SolidColor(Color.White.copy(alpha = 0.12f)))
                            .clickable { if (send) submit(shown) else leave { onMic() } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (send) Icons.AutoMirrored.Rounded.ArrowForward else Icons.Rounded.Mic, if (send) "Ask" else "Speak instead",
                            tint = Color.White, modifier = Modifier.size(19.dp))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            // Under it: what you can ask, and what you asked lately.
            Column(
                Modifier
                    .width(fullW)
                    .graphicsLayer { alpha = drop.value; translationY = (1f - drop.value) * -18.dp.toPx(); val k = 0.96f + 0.04f * drop.value; scaleX = k; scaleY = k }
                    .clip(RoundedCornerShape(30.dp))
                    .background(Color(0xF20E0E12))
                    .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.03f))), RoundedCornerShape(30.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    .padding(vertical = 10.dp),
            ) {
                if (screen) AskRow(Icons.Rounded.Visibility, "Ask about this screen", Color(0xFF5AA9FF)) { submit("What's on my screen right now?") }
                if (recent.isNotEmpty()) {
                    Text("Recent", color = Color.White.copy(alpha = 0.5f), style = AskLook.caption, modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 4.dp))
                    recent.take(5).forEach { q -> AskRow(Icons.Rounded.History, q, Color.White.copy(alpha = 0.6f)) { submit(q) } }
                } else {
                    Text("Type a question or a task, or tap the mic. The answer opens from the notch.",
                        color = Color.White.copy(alpha = 0.6f), style = AskLook.row, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun AskRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tint: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = AskLook.row)
    }
}
