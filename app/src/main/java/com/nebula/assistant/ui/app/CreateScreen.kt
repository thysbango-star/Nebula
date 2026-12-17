package com.nebula.assistant.ui.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.data.FileRecord
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.rovian.Create
import com.nebula.assistant.rovian.Memory
import kotlinx.coroutines.launch

private val STYLES = listOf("Photo" to "a realistic photograph", "Cinematic" to "cinematic lighting, film still", "Illustration" to "a clean modern illustration",
    "3D" to "a soft 3D render", "Poster" to "a bold graphic poster, strong typography space", "Watercolour" to "a loose watercolour painting")

/** Nebula Create: make an image, or change one you made. Every creation keeps its prompt. */
@Composable
fun CreateScreen(prefs: NebulaPrefs, files: List<FileRecord>, onOpen: (FileRecord) -> Unit, onClose: () -> Unit, onSettings: () -> Unit) {
    val p = Pal
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf("") }
    var style by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<FileRecord?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<FileRecord?>(null) }
    val made = files.filter { it.mime.startsWith("image/") && it.specPath != null }.sortedByDescending { it.createdAt }

    fun go() {
        if (prompt.isBlank() || busy) return
        busy = true; error = null
        val full = prompt.trim() + (style?.let { s -> STYLES.firstOrNull { it.first == s }?.let { ", ${it.second}" } } ?: "")
        scope.launch {
            runCatching { Create.image(ctx, prefs, full, editing) }
                .onSuccess { result = it.file; editing = it.file; prompt = "" }
                .onFailure { error = it.message }
            busy = false
        }
    }

    Page("Create", onClose) {
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Text(if (editing != null) "Change your image" else "What should Nebula make?", fontFamily = Accent, fontStyle = FontStyle.Italic, fontSize = 24.sp, color = p.text)
                Text("Images by Gemini (Nano Banana) or OpenAI, whichever key you've added. Speech and music come next.", style = MaterialTheme.typography.bodySmall, color = p.dim,
                    modifier = Modifier.padding(top = 4.dp))
            }
            if (!Create.available(prefs)) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(22.dp)).padding(16.dp)) {
                    Text("Add a Gemini or OpenAI key to create images", style = MaterialTheme.typography.titleSmall)
                    Text("Create uses Google's Gemini image model, or OpenAI's if you've added that key.", style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(top = 4.dp))
                    Text("Open Settings", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.padding(top = 10.dp).pressable(onSettings))
                }
            }
            item {
                editing?.let { f ->
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(28.dp)).border(1.dp, p.glassEdge, RoundedCornerShape(28.dp))) {
                        LocalImage(f.path, Modifier.fillMaxSize().pressable({ onOpen(f) }))
                        Icon(Icons.Rounded.Close, "Start fresh", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(34.dp).clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f)).pressable({ editing = null; result = null }).padding(7.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(26.dp)).padding(16.dp)) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
                        if (prompt.isEmpty()) Text(if (editing != null) "e.g. make the sky orange, add a small boat" else "Describe the image: subject, place, mood, style…",
                            color = p.faint, style = MaterialTheme.typography.bodyLarge)
                        BasicTextField(prompt, { prompt = it }, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text), cursorBrush = SolidColor(p.flame), modifier = Modifier.fillMaxWidth())
                    }
                    if (editing == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        STYLES.forEach { (name, _) ->
                            val on = style == name
                            Text(name, style = MaterialTheme.typography.labelLarge, color = if (on) p.bg else p.text, modifier = Modifier.clip(CircleShape)
                                .background(if (on) p.text else p.surface2.copy(alpha = 0.6f)).pressable({ style = if (on) null else name }).padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (busy) "Creating… this can take up to a minute" else error ?: "", style = MaterialTheme.typography.bodySmall,
                            color = if (error != null && !busy) p.bad else p.dim, modifier = Modifier.weight(1f))
                        if (busy) NebulaOrb(36.dp, state = com.nebula.assistant.rovian.CoinState.THINKING)
                        else Text(if (editing != null) "Change it" else "Create", style = MaterialTheme.typography.labelLarge, color = p.bg,
                            modifier = Modifier.clip(CircleShape).background(if (prompt.isNotBlank() && Create.available(prefs)) p.text else p.faint).pressable({ go() }).padding(horizontal = 20.dp, vertical = 11.dp))
                    }
                }
            }
            if (made.isNotEmpty()) {
                item { Text("Your creations", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp)) }
                items(made.chunked(2)) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { f ->
                            Column(Modifier.weight(1f)) {
                                LocalImage(f.path, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(22.dp)).pressable({ onOpen(f) }), maxPx = 600)
                                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(Create.promptOf(f).ifBlank { f.title }, style = MaterialTheme.typography.labelMedium, color = p.dim, maxLines = 2, modifier = Modifier.weight(1f))
                                    Text("Edit", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.clip(CircleShape).pressable({ editing = f }).padding(6.dp))
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Nebula Memory: off until you turn it on; everything saved is here to edit or delete. */
@Composable
fun MemoryScreen(prefs: NebulaPrefs, onClose: () -> Unit) {
    val p = Pal
    val items by Memory.items.collectAsState()
    var on by remember { mutableStateOf(prefs.memoryOn) }
    var adding by remember { mutableStateOf("") }
    Page("Memory", onClose) {
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(22.dp)).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Let Nebula remember", style = MaterialTheme.typography.titleSmall)
                        Text("Short facts and preferences you share, used only when relevant. Your words right now always win.", style = MaterialTheme.typography.bodySmall, color = p.dim)
                    }
                    Switch(on, { on = it; prefs.memoryOn = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = p.flame,
                        uncheckedTrackColor = p.surface2, uncheckedBorderColor = p.line))
                }
            }
            if (on) item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (adding.isEmpty()) Text("Add something to remember…", color = p.faint, style = MaterialTheme.typography.bodyMedium)
                        BasicTextField(adding, { adding = it }, textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text), cursorBrush = SolidColor(p.flame))
                    }
                    Text("Save", style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.clip(CircleShape).pressable({ Memory.add(adding); adding = "" }).padding(8.dp))
                }
            }
            if (items.isEmpty()) item { Text(if (on) "Nothing saved yet. Say \"remember that…\" in a chat." else "Memory is off.", style = MaterialTheme.typography.bodyMedium, color = p.faint, modifier = Modifier.padding(8.dp)) }
            items(items, key = { it.id }) { m ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.glass).padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.DeleteOutline, "Delete", tint = p.faint, modifier = Modifier.size(40.dp).clip(CircleShape).pressable({ Memory.remove(m.id) }).padding(9.dp))
                }
            }
            if (items.isNotEmpty()) item {
                Text("Delete all memories", style = MaterialTheme.typography.labelLarge, color = p.bad, modifier = Modifier.padding(top = 6.dp).clip(CircleShape).pressable({ Memory.clear() }).padding(10.dp))
            }
        }
    }
}
