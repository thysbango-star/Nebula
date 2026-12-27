package com.nebula.assistant.ui.app

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nebula.assistant.data.FileRecord

/** File types: the filter label, the accent colour, and the name shown under each card. */
private data class FileKind(val filter: String, val color: Color, val name: String)

private fun kindOf(ext: String) = when (ext) {
    "docx" -> FileKind("Word", Color(0xFF2B5BD7), "Word")
    "xlsx" -> FileKind("Excel", Color(0xFF13804A), "Excel")
    "csv" -> FileKind("Excel", Color(0xFF13804A), "CSV")
    "pptx" -> FileKind("Slides", Color(0xFFD24E1B), "PowerPoint")
    "pdf" -> FileKind("PDF", Color(0xFFC8262E), "PDF")
    else -> FileKind("Other", Color(0xFF6B6560), ext.uppercase())
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(files: List<FileRecord>, onOpen: (FileRecord) -> Unit, onShare: (FileRecord) -> Unit, onDelete: (FileRecord) -> Unit, onCreate: (String) -> Unit) {
    val p = Pal
    var filter by remember { mutableStateOf("All") }
    val filters = listOf("All", "Word", "Excel", "Slides", "PDF", "Other")
    val shown = if (filter == "All") files else files.filter { kindOf(it.ext).filter == filter }
    Column(Modifier.fillMaxSize()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filters) { f -> Chip(f, filter == f) { filter = f } }
        }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 30.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (files.isEmpty()) item(span = { GridItemSpan(2) }) {
                Column(Modifier.padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No files yet", style = MaterialTheme.typography.bodyLarge, color = p.dim, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    listOf("Make an Excel sheet tracking my monthly expenses", "Create a PowerPoint about artificial intelligence", "Write a professional CV template in Word")
                        .forEach { s -> Chip(s) { onCreate(s) }; Spacer(Modifier.height(8.dp)) }
                }
            } else if (shown.isEmpty()) item(span = { GridItemSpan(2) }) {
                Text("No files here", style = MaterialTheme.typography.bodyLarge, color = p.dim, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp))
            }
            items(shown, key = { it.id }) { f ->
                Box(Modifier.animateItem(fadeInSpec = tween(250), placementSpec = spring(dampingRatio = 0.8f))) {
                    FileCard(f, { onOpen(f) }, { onShare(f) }, { onDelete(f) })
                }
            }
            item(span = { GridItemSpan(2) }) { Spacer(Modifier.navigationBarsPadding().height(1.dp)) }
        }
    }
}

@Composable
private fun FileCard(f: FileRecord, onOpen: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    val p = Pal
    val k = kindOf(f.ext)
    var menu by remember { mutableStateOf(false) }
    NCard(Modifier.fillMaxWidth(), color = p.raised, radius = 24.dp, onClick = onOpen) {
        Column(Modifier.padding(10.dp)) {
            // A little page in the file's colour: a heading bar and lines of text.
            Box(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(16.dp)).background(k.color.copy(alpha = if (p.dark) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center) {
                Column(Modifier.size(70.dp, 88.dp).shadow(6.dp, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp)).background(Color.White)
                    .padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth(0.7f).height(6.dp).clip(CircleShape).background(k.color))
                    listOf(1f, 1f, 0.8f, 0.6f).forEach { w ->
                        Box(Modifier.fillMaxWidth(w).height(4.dp).clip(CircleShape).background(Color(0x24141312)))
                    }
                }
                Box(Modifier.align(Alignment.TopEnd)) {
                    Icon(Icons.Rounded.MoreHoriz, "More for ${f.title}", tint = p.text,
                        modifier = Modifier.padding(4.dp).size(40.dp).clip(CircleShape).pressable({ menu = true }).padding(8.dp))
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { menu = false; onShare() })
                        DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) }, onClick = { menu = false; onDelete() })
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text(f.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(k.name, style = MaterialTheme.typography.bodySmall, color = p.dim)
                    Spacer(Modifier.width(6.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
