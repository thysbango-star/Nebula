package com.nebula.assistant.ui.app

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import android.Manifest
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.animation.core.animateFloat
import kotlinx.coroutines.launch
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import com.nebula.assistant.voice.drawUnderlight
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.live.Live
import com.nebula.assistant.live.LiveScreenActivity
import com.nebula.assistant.rovian.Coin
import com.nebula.assistant.rovian.CoinState
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Nebula Live, following Gemini Live's rules: black, calm, the conversation is the interface.
 *  - Nebula's words large at the top; yours in a caption card above the controls.
 *  - A glow of Nebula's gradient rises from the bottom and breathes with the voices.
 *  - One control bar: + photo, camera, the voice light, mute, end. "Share screen with Live" sits above it.
 *  - The chevron minimises: Live keeps going and a floating bar takes over on top of other apps.
 */
@Composable
fun LiveScreen(prefs: NebulaPrefs, start: String, conversation: String, onClose: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val phase by Live.phase.collectAsState()
    val lines by Live.lines.collectAsState()
    val level by Live.level.collectAsState()
    val mic by Live.mic.collectAsState()
    val muted by Live.muted.collectAsState()
    val source by Live.source.collectAsState()
    val error by Live.error.collectAsState()
    val coin by Coin.state.collectAsState()
    var front by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val has = { perm: String -> ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED }

    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) Live.setSource(Live.Source.CAMERA) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok && Live.available(prefs)) Live.start(ctx, conversation) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val src = ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } ?: return@runCatching
                val k = 1024f / maxOf(src.width, src.height)
                val bmp = if (k < 1f) Bitmap.createScaledBitmap(src, (src.width * k).toInt(), (src.height * k).toInt(), true) else src
                Live.sendImage(ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray())
            }
        }
    }
    fun camera() { if (source == Live.Source.CAMERA) Live.setSource(Live.Source.NONE) else if (has(Manifest.permission.CAMERA)) Live.setSource(Live.Source.CAMERA) else camPerm.launch(Manifest.permission.CAMERA) }
    fun screen() { if (source == Live.Source.SCREEN) Live.setSource(Live.Source.NONE) else ctx.startActivity(Intent(ctx, LiveScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun end() { Live.stop(); onClose() }
    fun minimise() { if (Live.active) onClose() else end() }

    LaunchedEffect(Unit) {
        Live.setMinimized(false)
        if (!Live.available(prefs) || Live.active) return@LaunchedEffect
        if (has(Manifest.permission.RECORD_AUDIO)) Live.start(ctx, conversation) else micPerm.launch(Manifest.permission.RECORD_AUDIO)
        when (start) { "camera" -> camera(); "screen" -> screen() }
    }
    // Leaving the app (home, another app, screen sharing) hands over to the floating bar; coming back takes it away.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP && Live.active) Live.setMinimized(true)
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) Live.setMinimized(false)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); if (Live.active) Live.setMinimized(true) }
    }
    androidx.activity.compose.BackHandler { minimise() }

    val cam = source == Live.Source.CAMERA
    val nebulaSaid = lines.lastOrNull { it.who.startsWith("nebula") }?.text
    val youSaid = lines.lastOrNull()?.takeIf { it.who.startsWith("you") }?.text
    val first = prefs.userName.trim().substringBefore(' ').ifBlank { "there" }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (cam) {
            CameraFeed(front, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.8f)))))
        } else BottomGlow(level, if (muted) 0f else mic, Modifier.fillMaxSize())

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // header: minimise · status pill · flip
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Rounded.KeyboardArrowDown, "Minimise") { minimise() }
                Spacer(Modifier.weight(1f))
                Row(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val on = cam || source == Live.Source.SCREEN
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) Color(0xFFE5484D) else if (phase == Live.Phase.LIVE) Color(0xFF34C17B) else Color.White.copy(alpha = 0.5f)))
                    Spacer(Modifier.width(8.dp))
                    Text(when {
                        phase == Live.Phase.CONNECTING -> "Connecting"; phase == Live.Phase.RECONNECTING -> "Reconnecting"
                        cam -> "Live · Camera on"; source == Live.Source.SCREEN -> "Live · Sharing screen"; muted -> "Live · Muted"
                        else -> "Live · " + statusOf(coin)
                    }, style = MaterialTheme.typography.labelLarge, color = Color.White)
                }
                Spacer(Modifier.weight(1f))
                if (cam) RoundIcon(Icons.Rounded.Cameraswitch, "Flip camera") { front = !front } else Spacer(Modifier.size(44.dp))
            }

            // Nebula's words, large, at the top
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp)) {
                when {
                    !Live.available(prefs) -> Notice("Nebula Live needs a Gemini key", "Live talks with Google's Gemini Live model. Add your Gemini API key in Settings › Rovian Intelligence.", "Open Settings", Modifier.align(Alignment.Center)) { onClose(); onSettings() }
                    phase == Live.Phase.ERROR -> Notice("Live stopped", error, "Settings", Modifier.align(Alignment.Center)) { Live.stop(); onClose(); onSettings() }
                    nebulaSaid.isNullOrBlank() && youSaid.isNullOrBlank() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        CloudOrb(180.dp, coin = coin, level = maxOf(level, if (muted) 0f else mic * 0.8f))
                        Spacer(Modifier.height(4.dp))
                        Text("Your move, $first!", color = Color.White, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 28.sp), textAlign = TextAlign.Center)
                        Text(if (phase == Live.Phase.LIVE) "Just start talking" else "Connecting to Nebula…", color = Color.White.copy(alpha = 0.55f),
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                    }
                    else -> AnimatedContent(nebulaSaid.orEmpty().takeLast(320), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "said",
                        modifier = Modifier.padding(top = 18.dp)) { said ->
                        Text(said, color = Color.White, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Normal))
                    }
                }
            }

            com.nebula.assistant.live.ApprovalCard(Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp))
            // your words in a caption card
            AnimatedVisibility(!youSaid.isNullOrBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Text(youSaid.orEmpty().takeLast(200), color = Color.White.copy(alpha = 0.92f), fontStyle = FontStyle.Italic, fontSize = 15.sp, lineHeight = 21.sp,
                    modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
                        .background(Color(0xE6151519)).border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 12.dp))
            }
            if (source != Live.Source.SCREEN && Live.available(prefs)) Row(Modifier.padding(start = 14.dp, bottom = 10.dp).clip(CircleShape).background(Color(0xE6151519))
                .border(1.dp, Color.White.copy(alpha = 0.1f), CircleShape).pressable({ screen() }).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ScreenShare, null, tint = Color.White, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Share screen with Live", style = MaterialTheme.typography.labelLarge, color = Color.White)
            }

            // The Live pill (as circled in the reference): dark frosted glass, the Nebula Liquid Engine flowing along its
            // lower half in electric blue, and its light spilling out beneath. Plain white icons, a quiet caption.
            val lv = maxOf(level, if (muted) 0f else mic * 0.8f)
            val liquid = com.nebula.assistant.voice.rememberLiquid(com.nebula.assistant.live.liveMood(), lv, fill = 0.42f + 0.22f * lv)
            Box(Modifier.padding(horizontal = 20.dp).padding(bottom = 18.dp).fillMaxWidth().height(76.dp)) {
                // the glow beneath and around the pill
                val U = com.nebula.assistant.voice.Underlight
                val under = com.nebula.assistant.voice.rememberUnderlight(when {
                    muted -> U.Idle
                    coin == CoinState.THINKING || coin == CoinState.TOOL_EXECUTION -> U.Thinking
                    coin == CoinState.RESPONDING -> U.Speaking
                    else -> U.Listening
                }, lv, com.nebula.assistant.voice.rememberReducedMotion())
                val lite = remember { prefs.lighterEffects }
                if (!lite && (android.os.Build.VERSION.SDK_INT >= 31 || com.nebula.assistant.voice.LiquidEngine.gpuOnOldAndroid)) com.nebula.assistant.voice.LiquidSurface(liquid, Modifier.matchParentSize().padding(horizontal = 6.dp).graphicsLayer { translationY = 14.dp.toPx() }
                    .blur(24.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded), alpha = 0.7f, grain = 0f,
                    soft = if (android.os.Build.VERSION.SDK_INT >= 31) 0f else 1f)
                // the light pooling beneath the pill (no blur needed)
                androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                    under.tick
                    drawOval(Brush.radialGradient(listOf(under.mid.copy(alpha = 0.5f * under.intensity), under.mid.copy(alpha = 0.15f * under.intensity), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height), radius = size.width * 0.5f),
                        topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.03f, size.height - size.width * 0.16f), size = androidx.compose.ui.geometry.Size(size.width * 0.94f, size.width * 0.32f))
                }
                Box(Modifier.matchParentSize().clip(CircleShape).drawBehind {
                    drawUnderlight(under, size.height / 2f, lite = lite)
                }) {
                    Row(Modifier.matchParentSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        PillIcon(Icons.Rounded.Add, "Show a photo", false) { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        PillIcon(Icons.Rounded.Videocam, "Camera", cam) { camera() }
                        Text(when {
                            muted -> "Muted"
                            coin == CoinState.THINKING || coin == CoinState.TOOL_EXECUTION -> "Thinking…"
                            coin == CoinState.RESPONDING -> "Nebula is speaking"
                            else -> "Ask Nebula…"
                        }, color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.titleMedium, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                        PillIcon(if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, if (muted) "Unmute" else "Mute", muted) { Live.setMuted(!muted) }
                        PillIcon(Icons.Rounded.Close, "End Live", false, ::end)
                    }
                }
            }
        }
    }
}

private fun statusOf(c: CoinState) = when (c) {
    CoinState.RESPONDING -> "Speaking"; CoinState.THINKING, CoinState.TOOL_EXECUTION -> "Thinking"; else -> "Listening"
}

/** The Liquid Engine rising softly from the bottom of the black screen, breathing with the voices. */
@Composable
private fun BottomGlow(level: Float, mic: Float, modifier: Modifier) {
    val liquid = com.nebula.assistant.voice.rememberLiquid(com.nebula.assistant.live.liveMood(), maxOf(level, mic * 0.7f), fill = 0.3f + 0.08f * maxOf(level, mic))
    Box(modifier) {
        com.nebula.assistant.voice.LiquidSurface(liquid, Modifier.matchParentSize()
            .then(if (android.os.Build.VERSION.SDK_INT >= 31) Modifier.blur(40.dp) else Modifier), alpha = 0.7f, grain = 0f,
            soft = if (android.os.Build.VERSION.SDK_INT >= 31) 0f else 1f)
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).pressable(onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(24.dp))
    }
}

/** A plain white icon in the Live pill; when switched on it sits in a soft white circle (animated, not swapped). */
@Composable
private fun PillIcon(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val k by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, tween(200), label = "on")
    Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.9f * k)).pressable(onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = androidx.compose.ui.graphics.lerp(Color.White, Color.Black, k), modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun BarBtn(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.1f)).pressable(onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (on) Color.Black else Color.White, modifier = Modifier.size(23.dp))
    }
}

@Composable
private fun Notice(title: String, text: String, action: String, modifier: Modifier, onAction: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(26.dp)).background(Color(0xFF151519)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(26.dp)).padding(20.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(top = 6.dp))
        Text(action, style = MaterialTheme.typography.labelLarge, color = Color(0xFF9CC6F6), modifier = Modifier.padding(top = 14.dp).clip(CircleShape).pressable(onAction).padding(vertical = 6.dp))
    }
}

/** The camera, with one frame a second going to Live (scaled to 768 px, JPEG). */
@Composable
private fun CameraFeed(front: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner, front) {
        val future = ProcessCameraProvider.getInstance(ctx)
        val exec = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null
        future.addListener({
            val pr = runCatching { future.get() }.getOrNull() ?: return@addListener
            provider = pr
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
            var last = 0L
            analysis.setAnalyzer(exec) { img ->
                try {
                    val now = System.currentTimeMillis()
                    if (now - last >= 1000) {
                        last = now
                        val raw = img.toBitmap()
                        val scale = 768f / maxOf(raw.width, raw.height)
                        val m = Matrix().apply { postRotate(img.imageInfo.rotationDegrees.toFloat()); if (scale < 1f) postScale(scale, scale) }
                        val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                        Live.sendFrame(ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 72, it) }.toByteArray(), Live.Source.CAMERA)
                        if (bmp !== raw) bmp.recycle()
                    }
                } catch (_: Throwable) {} finally { img.close() }
            }
            runCatching {
                pr.unbindAll()
                pr.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { provider?.unbindAll() }; exec.shutdown() }
    }
    AndroidView({ view }, modifier)
}
