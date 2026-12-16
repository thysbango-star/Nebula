package com.nebula.assistant.ui.app

import android.Manifest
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

/** Nebula Live: one continuous conversation by voice, with the camera or the screen when you switch them on. */
@Composable
fun LiveScreen(prefs: NebulaPrefs, start: String, conversation: String, onClose: () -> Unit, onSettings: () -> Unit) {
    val p = Pal
    val ctx = LocalContext.current
    val phase by Live.phase.collectAsState()
    val lines by Live.lines.collectAsState()
    val level by Live.level.collectAsState()
    val muted by Live.muted.collectAsState()
    val source by Live.source.collectAsState()
    val error by Live.error.collectAsState()
    val coin by Coin.state.collectAsState()
    var front by remember { mutableStateOf(false) }
    val has = { perm: String -> ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED }

    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) Live.setSource(Live.Source.CAMERA) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok && Live.available(prefs)) Live.start(ctx, conversation) }
    fun camera() { if (source == Live.Source.CAMERA) Live.setSource(Live.Source.NONE) else if (has(Manifest.permission.CAMERA)) Live.setSource(Live.Source.CAMERA) else camPerm.launch(Manifest.permission.CAMERA) }
    fun screen() { if (source == Live.Source.SCREEN) Live.setSource(Live.Source.NONE) else ctx.startActivity(Intent(ctx, LiveScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    fun end() { Live.stop(); onClose() }

    LaunchedEffect(Unit) {
        if (!Live.available(prefs)) return@LaunchedEffect
        if (has(Manifest.permission.RECORD_AUDIO)) Live.start(ctx, conversation) else micPerm.launch(Manifest.permission.RECORD_AUDIO)
        when (start) { "camera" -> camera(); "screen" -> screen() }
    }
    androidx.activity.compose.BackHandler { end() }

    Backdrop(Modifier.fillMaxSize(), aurora = true, dim = 0.3f) {
        if (source == Live.Source.CAMERA) {
            CameraFeed(front, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.75f)))))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            // top: what's being shared, always visible
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Live", style = MaterialTheme.typography.titleLarge, color = if (source == Live.Source.CAMERA) Color.White else p.text)
                Spacer(Modifier.width(10.dp))
                val badge = when { source == Live.Source.CAMERA -> "Camera on"; source == Live.Source.SCREEN -> "Sharing screen"; muted -> "Muted"; else -> null }
                if (badge != null) Row(Modifier.clip(CircleShape).background(Color(0xFFE5484D).copy(alpha = 0.9f)).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White)); Spacer(Modifier.width(6.dp))
                    Text(badge, style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
                Spacer(Modifier.weight(1f))
                Text(when (phase) { Live.Phase.CONNECTING -> "Connecting…"; Live.Phase.RECONNECTING -> "Reconnecting…"; Live.Phase.LIVE -> statusOf(coin); else -> "" },
                    style = MaterialTheme.typography.labelMedium, color = if (source == Live.Source.CAMERA) Color.White.copy(alpha = 0.8f) else p.dim)
            }

            Spacer(Modifier.weight(1f))
            when {
                !Live.available(prefs) -> Notice("Nebula Live needs a Gemini key", "Live talks with Google's Gemini Live model. Add your Gemini API key in Settings › Rovian Intelligence.", "Open Settings") { onClose(); onSettings() }
                phase == Live.Phase.ERROR -> Notice("Live stopped", error, "Settings") { Live.stop(); onClose(); onSettings() }
                else -> {
                    val last = lines.lastOrNull()
                    AnimatedContent(last?.text?.takeLast(220) ?: "", transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) }, label = "said") { said ->
                        val mine = last?.who?.removePrefix("")?.startsWith("you") == true
                        Text(buildAnnotatedString {
                            if (said.isBlank()) { withStyle(SpanStyle(color = p.dim)) { append("Go ahead, ") }; withStyle(SpanStyle(fontStyle = FontStyle.Italic, fontFamily = Accent)) { append("I'm listening") } }
                            else if (mine) { val cut = (said.length * 0.6f).toInt().coerceAtLeast(1); append(said.substring(0, cut)); withStyle(SpanStyle(fontStyle = FontStyle.Italic, fontFamily = Accent, color = p.dim)) { append(said.substring(cut)) } }
                            else append(said)
                        }, color = if (source == Live.Source.CAMERA) Color.White else p.text, textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.displaySmall.copy(fontSize = if (mine || said.isBlank()) 30.sp else 22.sp, lineHeight = if (mine || said.isBlank()) 37.sp else 30.sp),
                            modifier = Modifier.padding(horizontal = 28.dp))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (source != Live.Source.CAMERA) NebulaOrb(150.dp, state = if (phase == Live.Phase.LIVE) coin else CoinState.THINKING, level = level)
            Spacer(Modifier.height(28.dp))
            Row(Modifier.padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                LiveButton(Icons.Rounded.PhotoCamera, "Camera", source == Live.Source.CAMERA) { camera() }
                if (source == Live.Source.CAMERA) LiveButton(Icons.Rounded.Cameraswitch, "Flip", false) { front = !front }
                LiveButton(if (source == Live.Source.SCREEN) Icons.Rounded.StopScreenShare else Icons.Rounded.ScreenShare, "Screen", source == Live.Source.SCREEN) { screen() }
                LiveButton(if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, if (muted) "Unmute" else "Mute", muted) { Live.setMuted(!muted) }
                Box(Modifier.size(62.dp).clip(CircleShape).background(Color(0xFFE5484D)).pressable(::end), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, "End", tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

private fun statusOf(c: CoinState) = when (c) {
    CoinState.RESPONDING -> "Speaking"; CoinState.THINKING, CoinState.TOOL_EXECUTION -> "Thinking"; CoinState.INTERRUPTED -> "Listening"; else -> "Listening"
}

@Composable
private fun LiveButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val p = Pal
    Box(Modifier.size(54.dp).clip(CircleShape).background(if (on) Color.White else p.glass).border(1.dp, p.glassEdge, CircleShape).pressable(onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (on) Color.Black else p.text, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun Notice(title: String, text: String, action: String, onAction: () -> Unit) {
    val p = Pal
    Column(Modifier.padding(horizontal = 24.dp).clip(RoundedCornerShape(26.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(26.dp)).padding(20.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = p.dim, modifier = Modifier.padding(top = 6.dp))
        Text(action, style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.padding(top = 14.dp).clip(CircleShape).pressable(onAction).padding(vertical = 6.dp))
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
