package com.nebula.assistant.ui.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.data.Conversation
import com.nebula.assistant.data.FileRecord
import com.nebula.assistant.data.Notebooks
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.data.TaskStatus

/**
 * Tablet layout (the ChatGPT iPad design): a floating sidebar card on the left that stays open, and the chat
 * on the right with a suggestion list above a wide composer. Used when the screen is wide enough; phones keep
 * their own layout.
 */
internal val LocalTablet = compositionLocalOf { false }

internal val TCard: Color @Composable get() = if (Pal.dark) Color(0xFF161514) else Color.White
internal val TRow: Color @Composable get() = if (Pal.dark) Color(0xFF262523) else Color(0xFFEDEBE7)
internal val TBlue: Color @Composable get() = Pal.vivid
private val TDim: Color @Composable get() = Pal.dim

@Composable
internal fun isTabletLayout(): Boolean {
    val c = LocalConfiguration.current
    return c.screenWidthDp >= 840 || (c.screenWidthDp >= 600 && c.screenWidthDp > c.screenHeightDp)
}

@Composable
internal fun tabletSidebarWidth(): Dp = (LocalConfiguration.current.screenWidthDp * 0.3f).coerceIn(272f, 340f).dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TabletSidebar(name: String, list: List<Conversation>, current: String?, tasks: List<NebulaTask>, files: List<FileRecord>,
                           onPick: (String) -> Unit, onDelete: (String) -> Unit, onNew: () -> Unit, onGo: (String) -> Unit,
                           onNotebook: (String) -> Unit, onAccount: () -> Unit) {
    val notebooks by Notebooks.all.collectAsState()
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val shown = if (query.isBlank()) list else list.filter { it.title.contains(query.trim(), true) }
    val waiting = tasks.count { it.status == TaskStatus.REQUIRES_INPUT }

    Box(Modifier.fillMaxHeight().width(tabletSidebarWidth()).statusBarsPadding().navigationBarsPadding()
        .padding(start = 10.dp, top = 10.dp, bottom = 10.dp).clip(RoundedCornerShape(30.dp)).background(TCard)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 14.dp, bottom = 96.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (searching) BasicTextField(query, { query = it }, singleLine = true, cursorBrush = SolidColor(TBlue),
                        textStyle = MaterialTheme.typography.titleMedium.copy(color = Pal.text, fontSize = 18.sp), modifier = Modifier.weight(1f))
                    else Text("Nebula", color = Pal.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Close search" else "Search chats", tint = Pal.text,
                        modifier = Modifier.size(42.dp).clip(CircleShape).background(TRow).pressable({ searching = !searching; if (!searching) query = "" }).padding(10.dp))
                }
            }
            if (!searching) {
                item { NavRow(Icons.Rounded.Image, "Images", files.count { it.isImage() }.takeIf { it > 0 }?.toString()) { onGo("images") } }
                item { NavRow(Icons.Rounded.Event, "Scheduled") { onGo("schedule") } }
                item { NavRow(Icons.Rounded.Description, "Library", files.count { !it.isImage() && !it.isVideo() }.takeIf { it > 0 }?.toString()) { onGo("library") } }
                item { NavRow(Icons.Rounded.Checklist, "Tasks", if (waiting > 0) "$waiting need you" else null) { onGo("tasks") } }
                item { NavRow(Icons.Rounded.Tune, "Customize") { onGo("settings") } }
                if (notebooks.isNotEmpty()) {
                    item { Section("Notebooks") }
                    items(notebooks.sortedByDescending { it.updatedAt }.take(4), key = { "nb" + it.id }) { nb ->
                        NavRow(Icons.Rounded.Folder, nb.title.ifBlank { "Untitled" }) { onNotebook(nb.id) }
                    }
                }
            }
            if (shown.isNotEmpty()) item { Section(if (searching) "Results" else "Recents") }
            items(shown, key = { it.id }) { c ->
                var menu by remember { mutableStateOf(false) }
                Box {
                    Text(c.title.ifBlank { "New chat" }, color = Pal.text.copy(alpha = if (c.id == current) 1f else 0.88f), fontSize = 16.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .then(if (c.id == current) Modifier.background(TRow) else Modifier)
                            .combinedClickable(onClick = { onPick(c.id) }, onLongClick = { menu = true })
                            .padding(horizontal = 12.dp, vertical = 11.dp))
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Delete chat") }, onClick = { menu = false; onDelete(c.id) })
                    }
                }
            }
            if (searching && shown.isEmpty()) item {
                Text("No chats match “${query.trim()}”.", color = TDim, fontSize = 15.sp, modifier = Modifier.padding(12.dp))
            }
        }
        // Floating at the bottom: a blue Chat button (new chat) and your account circle.
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(CircleShape).background(TBlue).pressable(onNew).padding(horizontal = 20.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Edit, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Chat", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(46.dp).clip(CircleShape).background(Pal.vivid).pressable(onAccount), contentAlignment = Alignment.Center) {
                Text(name.trim().take(1).uppercase().ifBlank { "N" }, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun NavRow(icon: ImageVector, label: String, trailing: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable(onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Pal.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = Pal.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, color = TDim, fontSize = 13.sp)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, color = TDim, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 12.dp, top = 18.dp, bottom = 6.dp))
}

/** Tablet header: round menu (shows/hides the sidebar), the model pill in the middle, and a round new-chat button. */
@Composable
internal fun TabletHeader(mode: String, liveOn: Boolean, badge: Int, onMenu: () -> Unit, onMode: (String) -> Unit, onLive: () -> Unit, onNew: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) {
            Icon(Icons.Rounded.Menu, "Sidebar", tint = Pal.text, modifier = Modifier.size(48.dp).clip(CircleShape).background(TRow).pressable(onMenu).padding(12.dp))
            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(10.dp).clip(CircleShape).background(Color(0xFFF5A524)))
        }
        Box(Modifier.align(Alignment.Center)) {
            Row(Modifier.clip(CircleShape).background(TRow).pressable({ open = true }).padding(start = 16.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = Pal.flame, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text(when (mode) { "fast" -> "Nebula Fast"; "reasoning" -> "Nebula Think"; else -> "Nebula Auto" }, color = Pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = Pal.text.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
            }
            DropdownMenu(open, { open = false }) {
                listOf("auto" to "Auto · picks the right model", "fast" to "Fast · quickest replies", "reasoning" to "Think · deeper reasoning").forEach { (k, l) ->
                    DropdownMenuItem(text = { Text(l, style = MaterialTheme.typography.bodyMedium) }, onClick = { onMode(k); open = false })
                }
            }
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            if (liveOn) {
                Row(Modifier.clip(CircleShape).background(Color(0xFFE5484D)).pressable(onLive).padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White)); Spacer(Modifier.width(7.dp))
                    Text("Live", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(8.dp))
            }
            Icon(Icons.Rounded.Edit, "New chat", tint = Pal.text, modifier = Modifier.size(48.dp).clip(CircleShape).background(TRow).pressable(onNew).padding(13.dp))
        }
    }
}

/** ChatGPT-iPad home: an empty canvas with a short list of starting points just above the composer. */
@Composable
internal fun TabletHome(hasKey: Boolean, onSetup: () -> Unit, onPrefill: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Bottom) {
        if (!hasKey) TabletSuggestion(Icons.Rounded.AutoAwesome, "Add your Gemini key to switch Nebula on", onSetup)
        else {
            TabletSuggestion(Icons.Rounded.Description, "Learn something") { onPrefill("Teach me about ") }
            TabletSuggestion(Icons.Rounded.Image, "Create an image") { onPrefill("Create an image of ") }
            TabletSuggestion(Icons.Rounded.Edit, "Write or edit") { onPrefill("Help me write ") }
            TabletSuggestion(Icons.Rounded.Search, "Search the web") { onPrefill("Search the web for ") }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TabletSuggestion(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(14.dp)).pressable(onClick).padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Pal.text.copy(alpha = 0.9f), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = Pal.text, fontSize = 17.sp)
    }
}
