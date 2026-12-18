package com.nebula.assistant.ui.app

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.agent.Jobs
import com.nebula.assistant.data.Conversation
import com.nebula.assistant.data.FileRecord
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.data.Notebooks
import com.nebula.assistant.data.TaskStatus
import com.nebula.assistant.intel.CalendarIntel
import com.nebula.assistant.voice.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ===================================================================== tokens (guardrails: 8pt grid, one curve)

/** Rovian motion: cubic-bezier(0.22, 1, 0.36, 1). Controls 180 ms, panels 380 ms. */
val RovianEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val Cobalt = Color(0xFF3B82F6)
private val Violet = Color(0xFF8B5CF6)
private val Cyan = Color(0xFF22D3EE)
private val Magenta = Color(0xFFEC4899)
private val Amber = Color(0xFFF59E4B)

fun FileRecord.isImage() = mime.startsWith("image/") || ext.lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif")
fun FileRecord.isVideo() = mime.startsWith("video/") || ext.lowercase() in setOf("mp4", "mov", "webm", "mkv")

/** A small image from a file, decoded off the main thread at roughly the size it's shown. */
@Composable
fun rememberThumb(path: String?, px: Int = 480): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, o)
                var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= px) s *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()
        }
    }
    return bmp
}

// ===================================================================== the sidebar

private fun greeting(now: Calendar = Calendar.getInstance()) = when (now.get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Hello"
}

/**
 * The sidebar: a friendly greeting with what Nebula is doing right now, your five domains with their real counts,
 * then your recent chats. Footer: Settings, a new notebook, and a new chat.
 */
@Composable
fun SideDrawer(name: String, list: List<Conversation>, current: String?, tasks: List<NebulaTask>, files: List<FileRecord>,
               onPick: (String) -> Unit, onDelete: (String) -> Unit, onNew: () -> Unit, onGo: (String) -> Unit, onNewNotebook: () -> Unit, onClose: () -> Unit) {
    val p = Pal
    val ctx = LocalContext.current
    val notebooks by Notebooks.all.collectAsState()
    val jobs by Jobs.jobs.collectAsState()
    val waiting = tasks.count { it.status == TaskStatus.REQUIRES_INPUT }
    val now = System.currentTimeMillis()
    val reminders = tasks.count { it.kind == "reminder" && it.dueAt > now && it.status != TaskStatus.COMPLETED }
    val events by produceState(-1, Unit) {
        value = if (!CalendarIntel.connected(ctx)) -1 else withContext(Dispatchers.IO) { runCatching { CalendarIntel.events(ctx, now, now + 7 * 86_400_000L).size }.getOrDefault(-1) }
    }
    val next by produceState<CalendarIntel.Event?>(null, Unit) {
        value = if (!CalendarIntel.connected(ctx)) null else withContext(Dispatchers.IO) { runCatching { CalendarIntel.next(ctx) }.getOrNull() }
    }
    val running = jobs.filter { it.status == Jobs.Status.RUNNING }
    val status = when {
        running.size == 1 -> "${running[0].stage}…"
        running.size > 1 -> "Working on ${running.size} things in the background"
        waiting > 0 -> if (waiting == 1) "1 task needs you" else "$waiting tasks need you"
        next != null -> "Next: ${next!!.title.ifBlank { "Untitled" }} at ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(next!!.start))}"
        else -> "All caught up"
    }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val shown = if (query.isBlank()) list else list.filter { it.title.contains(query.trim(), true) }

    // Gemini's sidebar: full screen, black, big type; title with search and close at the top.
    Box(Modifier.fillMaxSize().background(Color.Black).pressable({})) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (searching) BasicTextField(query, { query = it }, singleLine = true, cursorBrush = SolidColor(Cobalt),
                        textStyle = MaterialTheme.typography.titleLarge.copy(color = Color.White, fontSize = 22.sp), modifier = Modifier.weight(1f))
                    else Text("Nebula", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp), color = Color.White, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.Search, "Search chats", tint = Color.White,
                        modifier = Modifier.size(52.dp).clip(CircleShape).pressable({ searching = !searching; if (!searching) query = "" }).padding(13.dp))
                    Icon(Icons.Rounded.Close, "Close", tint = Color.White, modifier = Modifier.size(52.dp).clip(CircleShape).pressable(onClose).padding(13.dp))
                }
                // Greeting
                Column(Modifier.padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                    Text("${greeting()}${name.trim().takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""}", style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (running.isNotEmpty()) Cyan else if (waiting > 0) p.warn else p.ok))
                        Spacer(Modifier.width(8.dp))
                        Text(status, style = MaterialTheme.typography.bodyMedium, color = p.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    item { Label("Your spaces") }
                    item { DomainRow(Icons.Rounded.Description, "Library", count(files.count { !it.isImage() && !it.isVideo() }, "file")) { onGo("library") } }
                    item { DomainRow(Icons.Rounded.Image, "Images", count(files.count { it.isImage() }, "image")) { onGo("images") } }
                    item { DomainRow(Icons.Rounded.Event, "Schedule", when {
                        events >= 0 -> count(events + reminders, "upcoming", plural = "upcoming")
                        reminders > 0 -> count(reminders, "reminder")
                        else -> "Connect calendar"
                    }) { onGo("schedule") } }
                    item { DomainRow(Icons.Rounded.Videocam, "Videos", count(files.count { it.isVideo() }, "video")) { onGo("videos") } }
                    item { DomainRow(Icons.Rounded.Book, "Notebooks", count(notebooks.size, "notebook")) { onGo("notebooks") } }
                    item { Label("Nebula") }
                    item { DomainRow(Icons.Rounded.GraphicEq, "Nebula Live", null) { onGo("live") } }
                    item { DomainRow(Icons.Rounded.AutoAwesome, "Create", null) { onGo("create") } }
                    item { DomainRow(Icons.Rounded.Checklist, "Tasks", if (waiting > 0) "$waiting waiting" else null, warn = waiting > 0) { onGo("tasks") } }
                    item { DomainRow(Icons.Rounded.Memory, "Memory", null) { onGo("memory") } }
                    item { Label("Recent") }
                    if (shown.isEmpty()) item { Text(if (query.isBlank()) "Your chats will show here." else "No chats match.", color = p.faint, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp)) }
                    items(shown, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clip(CircleShape).background(if (c.id == current) Color(0xFF141414) else Color.Transparent)
                            .pressable({ onPick(c.id) }).padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(c.title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), color = Color.White, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Icon(Icons.Rounded.DeleteOutline, "Delete chat", tint = p.faint, modifier = Modifier.size(40.dp).clip(CircleShape).pressable({ onDelete(c.id) }).padding(10.dp))
                        }
                    }
                }
                // Footer (Gemini's): settings, a new notebook, and the blue Chat button.
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Settings, "Settings", tint = Color.White, modifier = Modifier.size(52.dp).clip(CircleShape).background(Color(0xFF1C1C1C))
                        .pressable({ onGo("settings") }).padding(13.dp))
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.height(52.dp).clip(CircleShape).background(Color(0xFF1C1C1C)).pressable(onNewNotebook)
                        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Add, null, tint = Color.White, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                        Text("Notebook", style = MaterialTheme.typography.titleMedium, color = Color.White)
                    }
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.height(52.dp).clip(CircleShape).background(Color(0xFF3185FF)).pressable(onNew).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Edit, null, tint = Color.White, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(10.dp))
                        Text("Chat", style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp), color = Color.White)
                    }
                }
            }
    }
}

private fun count(n: Int, one: String, plural: String = one + "s") = when (n) { 0 -> "Nothing yet"; 1 -> "1 $one"; else -> "$n $plural" }

@Composable
private fun Label(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = Pal.faint, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))

@Composable
private fun DomainRow(icon: ImageVector, label: String, detail: String?, warn: Boolean = false, onClick: () -> Unit) {
    val p = Pal
    Row(Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).pressable(onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp), color = Color.White, modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, style = MaterialTheme.typography.labelMedium, color = if (warn) p.warn else p.faint)
    }
}

// ===================================================================== the activity bar (background jobs)

/**
 * The top activity bar: one glass capsule per background job, with a liquid gradient mark, the real stage, and a
 * percentage only when Nebula actually knows it. An image being made opens into a shimmer card that resolves into
 * the picture. A finished job settles into a receipt — "Image ready · Tap to view".
 */
@Composable
fun ActivityBar(conversationId: String?, onOpen: (FileRecord) -> Unit) {
    val jobs by Jobs.jobs.collectAsState()
    val now = System.currentTimeMillis()
    val shown = jobs.filter { j ->
        (j.conversationId == conversationId || conversationId == null || j.status == Jobs.Status.RUNNING) &&
            (j.status == Jobs.Status.RUNNING || (!j.seen && now - j.finishedAt < 10 * 60_000))
    }.take(3)
    Column(Modifier.fillMaxWidth().animateContentSize(tween(380, easing = RovianEase)).padding(horizontal = 16.dp)) {
        shown.forEach { j ->
            androidx.compose.runtime.key(j.id) {
                // An image for this chat shows inside the chat itself (a placeholder that becomes the picture).
                if (!(j.kind == "image" && j.conversationId == conversationId)) { JobPill(j, onOpen); Spacer(Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun JobPill(j: Jobs.Job, onOpen: (FileRecord) -> Unit) {
    val p = Pal
    val done = j.status == Jobs.Status.DONE
    val failed = j.status == Jobs.Status.FAILED
    val file = com.nebula.assistant.data.Store.file(j.fileId)
    val what = if (j.kind == "image") "Image" else "Document"
    val text = when {
        done -> "$what ready · Tap to view"
        failed -> j.note.ifBlank { "Couldn't finish" }
        else -> j.stage
    }
    Row(Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(p.glass).border(1.dp, p.glassEdge, CircleShape)
        .pressable({ if (file != null) { Jobs.seen(j.id); onOpen(file) } else if (j.status != Jobs.Status.RUNNING) Jobs.seen(j.id) })
        .semantics { contentDescription = "$text${if (j.progress in 0f..1f && !done) ", ${(j.progress * 100).toInt()} percent" else ""}" }
        .padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            done -> Icon(Icons.Rounded.CheckCircle, null, tint = p.ok, modifier = Modifier.size(24.dp))
            failed -> Icon(Icons.Rounded.ErrorOutline, null, tint = p.bad, modifier = Modifier.size(24.dp))
            else -> LiquidMark(24.dp, warm = j.kind == "image")
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!done && !failed) Text(j.title, style = MaterialTheme.typography.labelSmall, color = p.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!done && !failed && j.progress in 0f..1f) {
            Text("${(j.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = p.dim)
            Spacer(Modifier.width(12.dp))
        }
        if (done || failed) Icon(Icons.Rounded.Close, "Dismiss", tint = p.faint, modifier = Modifier.size(40.dp).clip(CircleShape).pressable({ Jobs.seen(j.id) }).padding(10.dp))
        else Spacer(Modifier.width(8.dp))
    }
}

/** The image placeholder: a soft shimmering card while the picture is made, which becomes the picture. */
@Composable
private fun ImageCard(j: Jobs.Job, onOpen: (FileRecord) -> Unit) {
    val p = Pal
    val reduced = rememberReducedMotion()
    val file = com.nebula.assistant.data.Store.file(j.fileId)
    val thumb = rememberThumb(file?.path)
    val t = rememberInfiniteTransition(label = "shimmer")
    val sweep by t.animateFloat(-0.6f, 1.6f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "sweep")
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(shape).background(Color(0xFF14161C)).border(1.dp, p.glassEdge, shape)
        .pressable({ if (file != null) { Jobs.seen(j.id); onOpen(file) } })
        .semantics { contentDescription = if (thumb != null) "Your image is ready. Tap to view." else j.stage }) {
        if (thumb != null) {
            Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Row(Modifier.align(Alignment.BottomStart).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Tap to view", style = MaterialTheme.typography.labelMedium, color = Color.White)
            }
            Icon(Icons.Rounded.Close, "Dismiss", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(36.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f)).pressable({ Jobs.seen(j.id) }).padding(9.dp))
        } else {
            // Soft colour pools + a diagonal light sweep.
            Box(Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.radialGradient(listOf(Cobalt.copy(alpha = 0.35f), Color.Transparent), Offset(size.width * 0.25f, size.height * 0.3f), size.minDimension * 0.9f))
                drawRect(Brush.radialGradient(listOf(Magenta.copy(alpha = 0.22f), Color.Transparent), Offset(size.width * 0.8f, size.height * 0.75f), size.minDimension * 0.8f))
                if (!reduced) {
                    val x = size.width * sweep
                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent),
                        Offset(x - size.width * 0.3f, 0f), Offset(x + size.width * 0.3f, size.height)))
                }
            })
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (j.status == Jobs.Status.FAILED) j.note else "${j.stage}…", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (j.status == Jobs.Status.FAILED) Icon(Icons.Rounded.Close, "Dismiss", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                .size(36.dp).clip(CircleShape).pressable({ Jobs.seen(j.id) }).padding(9.dp))
        }
    }
}

/** A small turning liquid gradient (cobalt, violet, cyan, magenta). Warm when an image is being made. */
@Composable
fun LiquidMark(size: androidx.compose.ui.unit.Dp, warm: Boolean = false) {
    val reduced = rememberReducedMotion()
    val t = rememberInfiniteTransition(label = "mark")
    val a by t.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "a")
    val colors = if (warm) listOf(Amber, Magenta, Violet, Amber) else listOf(Cobalt, Violet, Cyan, Magenta, Cobalt)
    Box(Modifier.size(size).clip(CircleShape).drawBehind {
        rotate(if (reduced) 0f else a) { drawCircle(Brush.sweepGradient(colors)) }
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent), center = Offset(this.size.width * 0.35f, this.size.height * 0.3f), radius = this.size.minDimension * 0.6f))
    })
}

// ===================================================================== the thinking bloom

/**
 * While Nebula thinks or answers, a soft blue light blooms down from the top of the chat (warm while it creates an
 * image) and breathes slowly; it fades away when the answer lands. Opacity only; still for reduced motion.
 */
@Composable
fun ThinkingBloom(active: Boolean, warm: Boolean, landed: Int = 0, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val on by animateFloatAsState(if (active) 1f else 0f, tween(if (active) 450 else 900, easing = RovianEase), label = "bloom")
    val t = rememberInfiniteTransition(label = "breath")
    val breath by t.animateFloat(0.85f, 1f, infiniteRepeatable(tween(2000, easing = RovianEase), RepeatMode.Reverse), label = "b")
    // When an answer lands, the light runs through green and amber for a moment (as Gemini's does), then clears.
    val land = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(landed) { if (landed > 0 && !reduced) { land.snapTo(1f); land.animateTo(0f, tween(1400, easing = RovianEase)) } }
    val l = land.value
    if (on <= 0.001f && l <= 0.001f) return
    val a = maxOf(on * (if (reduced) 1f else breath), l * 0.9f)
    // measured: top (30,67,147) → (21,44,96) at a quarter → (11,23,49) at 40% → black
    val base = when {
        warm -> Amber
        l > 0.66f -> androidx.compose.ui.graphics.lerp(Color(0xFF1E8A4F), Color(0xFF1E4393), (1f - l) * 3f)
        l > 0.01f -> androidx.compose.ui.graphics.lerp(Color(0xFFB8861E), Color(0xFF1E8A4F), (l - 0.33f).coerceIn(0f, 0.33f) * 3f)
        else -> Color(0xFF1E4393)
    }
    Box(modifier.fillMaxSize().drawBehind {
        drawRect(Brush.verticalGradient(0f to base.copy(alpha = a), 0.13f to base.copy(alpha = a), 0.26f to base.copy(alpha = 0.62f * a),
            0.4f to base.copy(alpha = 0.3f * a), 0.62f to Color.Transparent))
        drawRect(Brush.radialGradient(listOf(Color(0xFF2B6FB8).copy(alpha = 0.35f * a), Color.Transparent), Offset(0f, size.height * 0.12f), size.width * 0.6f))
    })
}

/** Gemini's image placeholder: a dark rounded card with a slow light sweep, in the chat where the picture will appear. */
@Composable
fun ImagePlaceholder(j: Jobs.Job) {
    val reduced = rememberReducedMotion()
    val t = rememberInfiniteTransition(label = "shimmer")
    val sweep by t.animateFloat(-0.6f, 1.6f, infiniteRepeatable(tween(1700, easing = LinearEasing)), label = "sweep")
    val shape = RoundedCornerShape(28.dp)
    Box(Modifier.fillMaxWidth(0.9f).aspectRatio(0.8f).clip(shape).background(Color(0xFF141414))
        .semantics { contentDescription = if (j.status == Jobs.Status.FAILED) j.note else "Creating your image" }
        .drawBehind {
            if (!reduced) {
                val x = size.width * sweep
                drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.06f), Color.Transparent),
                    Offset(x - size.width * 0.4f, 0f), Offset(x + size.width * 0.4f, size.height)))
            }
        }) {
        if (j.status == Jobs.Status.FAILED) Text(j.note, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.align(Alignment.Center).padding(24.dp))
    }
}

// ===================================================================== domain pages

@Composable
private fun Empty(icon: ImageVector, title: String, text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val p = Pal
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = p.dim, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = p.dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(24.dp))
            Row(Modifier.height(44.dp).clip(CircleShape).background(Cobalt).pressable(onAction).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(action, style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
    }
}

@Composable
fun ImagesScreen(files: List<FileRecord>, onOpen: (FileRecord) -> Unit, onCreate: () -> Unit) {
    val images = files.filter { it.isImage() }
    if (images.isEmpty()) { Empty(Icons.Rounded.Image, "No images yet", "Pictures you make or edit with Nebula are kept here.", "Make an image", onCreate); return }
    LazyVerticalGrid(GridCells.Adaptive(112.dp), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(images, key = { it.id }) { f ->
            val th = rememberThumb(f.path, 320)
            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(Pal.surface2).pressable({ onOpen(f) }).semantics { contentDescription = f.title }) {
                if (th != null) Image(th, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
fun VideosScreen(files: List<FileRecord>, onOpen: (FileRecord) -> Unit) {
    val p = Pal
    val videos = files.filter { it.isVideo() }
    if (videos.isEmpty()) { Empty(Icons.Rounded.Videocam, "Nothing yet", "Videos you save with Nebula will appear here. Nebula doesn't make videos yet."); return }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(videos, key = { it.id }) { f ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.glass).pressable({ onOpen(f) }).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Videocam, null, tint = p.text); Spacer(Modifier.width(16.dp))
                Text(f.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Schedule: your real calendar for the next 7 days, with Nebula's reminders woven in. */
@Composable
fun ScheduleScreen(tasks: List<NebulaTask>, onConnect: () -> Unit) {
    val p = Pal
    val ctx = LocalContext.current
    val connected = remember { CalendarIntel.connected(ctx) }
    val now = remember { System.currentTimeMillis() }
    val events by produceState<List<CalendarIntel.Event>?>(null, connected) {
        value = if (!connected) emptyList() else withContext(Dispatchers.IO) { runCatching { CalendarIntel.events(ctx, now, now + 7 * 86_400_000L) }.getOrDefault(emptyList()) }
    }
    data class Item(val at: Long, val title: String, val sub: String, val reminder: Boolean)
    val rows = (events.orEmpty().map { Item(it.start, it.title.ifBlank { "Untitled" }, if (it.allDay) "All day" else
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.start)) + "–" + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.end)) +
        (if (it.location.isNotBlank()) " · ${it.location}" else ""), false) } +
        tasks.filter { it.kind == "reminder" && it.dueAt > now && it.status != TaskStatus.COMPLETED }
            .map { Item(it.dueAt, it.title, "Reminder · " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.dueAt)), true) })
        .sortedBy { it.at }
    Column {
        if (!connected) Row(Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(16.dp))
            .pressable(onConnect).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Event, null, tint = p.text); Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Connect your calendar", style = MaterialTheme.typography.titleSmall)
                Text("Settings › Rovian Intelligence. Then your events show here.", style = MaterialTheme.typography.bodySmall, color = p.dim)
            }
        }
        if (events == null) { Text("Loading your calendar…", color = p.dim, modifier = Modifier.padding(24.dp)); return@Column }
        if (rows.isEmpty()) { Empty(Icons.Rounded.Event, "Nothing coming up", "Nothing in the next 7 days. Ask Nebula to remind you about something."); return@Column }
        val day = SimpleDateFormat("EEEE d MMMM", Locale.getDefault())
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            var last = ""
            rows.forEach { r ->
                val d = day.format(Date(r.at))
                if (d != last) { last = d; item { Label(d) } }
                item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(p.glass).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 4.dp, height = 32.dp).clip(CircleShape).background(if (r.reminder) p.warn else Cobalt))
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(r.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.sub, style = MaterialTheme.typography.bodySmall, color = p.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Notebooks: a list, and a plain editor that saves as you type. */
@Composable
fun NotebooksScreen(openId: String?, onOpenId: (String?) -> Unit) {
    val p = Pal
    val all by Notebooks.all.collectAsState()
    val nb = all.firstOrNull { it.id == openId }
    if (nb != null) { NotebookEditor(nb, onBack = { onOpenId(null) }); return }
    if (all.isEmpty()) { Empty(Icons.Rounded.Book, "No notebooks yet", "Start one here, or ask Nebula: \"start a notebook for my trip\".", "Start a notebook") {
        onOpenId(Notebooks.create("New notebook").id) }; return }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(all, key = { it.id }) { n ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.glass).pressable({ onOpenId(n.id) }).padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(n.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(n.body.lineSequence().firstOrNull { it.isNotBlank() } ?: "Empty", style = MaterialTheme.typography.bodySmall, color = p.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(n.updatedAt)), style = MaterialTheme.typography.labelSmall, color = p.faint)
                }
                Icon(Icons.Rounded.DeleteOutline, "Delete notebook", tint = p.faint, modifier = Modifier.size(40.dp).clip(CircleShape).pressable({ Notebooks.delete(n.id) }).padding(10.dp))
            }
        }
    }
}

@Composable
private fun NotebookEditor(nb: Notebooks.Notebook, onBack: () -> Unit) {
    val p = Pal
    var title by remember(nb.id) { mutableStateOf(nb.title) }
    var body by remember(nb.id) { mutableStateOf(nb.body) }
    LaunchedEffect(title, body) { kotlinx.coroutines.delay(400); if (title != nb.title || body != nb.body) Notebooks.update(nb.id, title, body) }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 24.dp)) {
        BasicTextField(title, { title = it }, textStyle = MaterialTheme.typography.headlineSmall.copy(color = p.text), cursorBrush = SolidColor(Cobalt), singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (body.isEmpty()) Text("Write anything…", style = MaterialTheme.typography.bodyLarge, color = p.faint)
            BasicTextField(body, { body = it }, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text, lineHeight = 24.sp), cursorBrush = SolidColor(Cobalt),
                modifier = Modifier.fillMaxSize())
        }
        Text("Saved on this phone", style = MaterialTheme.typography.labelSmall, color = p.faint, modifier = Modifier.padding(vertical = 8.dp).navigationBarsPadding())
    }
}
