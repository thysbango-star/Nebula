package com.nebula.assistant.ui.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.TableChart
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import com.nebula.assistant.data.FileRecord
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.data.StepStatus
import com.nebula.assistant.data.TaskStatus
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TasksScreen(tasks: List<NebulaTask>, onAssign: (String) -> Unit, onOpen: (String) -> Unit, busy: Boolean, onMic: () -> Unit) {
    val p = Pal
    var filter by remember { mutableStateOf("All") }
    var draft by remember { mutableStateOf("") }
    val shown = when (filter) {
        "In progress" -> tasks.filter { it.status == TaskStatus.IN_PROGRESS && !it.isReminder }
        "Reminders" -> tasks.filter { it.isReminder }.sortedBy { if (it.isActive) it.dueAt else Long.MAX_VALUE }
        "Needs you" -> tasks.filter { it.status == TaskStatus.REQUIRES_INPUT }
        "Done" -> tasks.filter { it.status == TaskStatus.COMPLETED }
        else -> tasks
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("All", "In progress", "Needs you", "Done", "Reminders")) { f -> Chip(f, filter == f) { filter = f } }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (shown.isEmpty()) item {
                Text(if (tasks.isEmpty()) "No tasks yet" else "No tasks here", style = MaterialTheme.typography.bodyLarge, color = p.dim,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp))
            }
            items(shown, key = { it.id }) { t ->
                Box(Modifier.padding(horizontal = 16.dp).animateItem(fadeInSpec = tween(250), placementSpec = spring(dampingRatio = 0.8f, stiffness = 400f))) {
                    TaskRow(t) { onOpen(t.id) }
                }
            }
        }
        AskBar(draft, { draft = it }, { if (draft.isNotBlank()) { onAssign(draft.trim()); draft = "" } }, onMic, busy = false, onStop = {},
            placeholder = "Assign a task", modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp).navigationBarsPadding())
    }
}

@Composable
fun TaskRow(t: NebulaTask, onClick: () -> Unit) {
    val p = Pal
    NCard(Modifier.fillMaxWidth().animateContentSize(spring(dampingRatio = 0.85f)), color = p.raised, radius = 24.dp, onClick = onClick) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KindIcon(t.kind, 40.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (t.status == TaskStatus.CANCELLED) p.dim else p.text)
                    if (t.isReminder && t.isActive) Text(if (t.dueAt > 0) SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(t.dueAt)) else "Reminder",
                        style = MaterialTheme.typography.bodySmall, color = p.dim, maxLines = 1)
                }
                StatusChip(t.status)
            }
            if (t.status == TaskStatus.IN_PROGRESS && !t.isReminder) {
                val prog by animateFloatAsState(t.progress, tween(600), label = "prog")
                Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(p.surface2)) {
                    Box(Modifier.fillMaxWidth(prog.coerceAtLeast(0.04f)).height(6.dp).clip(CircleShape).background(p.vivid))
                }
            }
        }
    }
}

/** Full detail of one task: plan, verified log, input, files, result. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TaskDetail(
    t: NebulaTask, files: Map<String, FileRecord>, onClose: () -> Unit, onAnswer: (List<String>) -> Unit,
    onCancel: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit, onOpenFile: (FileRecord) -> Unit, onOpenChat: () -> Unit,
) {
    val p = Pal
    Column(Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClose)
        }
        Spacer(Modifier.height(22.dp))
        KindIcon(t.kind, 56.dp)
        Spacer(Modifier.height(14.dp))
        Text(t.title, style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(t.status, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "st") { StatusChip(it) }
            Spacer(Modifier.size(12.dp))
            if (t.status == TaskStatus.IN_PROGRESS && !t.isReminder) {
                val prog by animateFloatAsState(t.progress, tween(600), label = "dprog")
                Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(p.surface2)) {
                    Box(Modifier.fillMaxWidth(prog.coerceAtLeast(0.04f)).height(6.dp).clip(CircleShape).background(p.vivid))
                }
            } else {
                Spacer(Modifier.weight(1f))
                Text(SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(t.createdAt)), style = MaterialTheme.typography.labelMedium, color = p.dim)
            }
        }
        if (t.status == TaskStatus.REQUIRES_INPUT && t.input != null) InputCard(t.input, onAnswer)

        if (t.summary.isNotBlank() && !t.isActive) {
            Spacer(Modifier.height(16.dp))
            NCard(Modifier.fillMaxWidth(), color = p.raised) {
                Column(Modifier.padding(16.dp)) {
                    Text("Result", style = MaterialTheme.typography.labelLarge, color = p.dim)
                    Spacer(Modifier.height(6.dp))
                    Text(t.summary, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if (t.plan.isNotEmpty()) {
            Section("Plan")
            val done = t.steps.count { it.status == StepStatus.DONE }
            t.plan.forEachIndexed { i, s ->
                val st = when { i < done -> StepStatus.DONE; i == done && t.isActive -> StepStatus.RUNNING; else -> StepStatus.SKIPPED }
                Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(when (st) { StepStatus.DONE -> p.greenTint; StepStatus.RUNNING -> p.blueTint; else -> p.surface2 }),
                        contentAlignment = Alignment.Center) { Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = when (st) { StepStatus.DONE -> p.greenInk; StepStatus.RUNNING -> p.blueInk; else -> p.dim }) }
                    Spacer(Modifier.size(12.dp))
                    Text(s, style = MaterialTheme.typography.bodyMedium, color = if (st == StepStatus.SKIPPED) p.dim else p.text)
                }
            }
        }
        if (t.steps.isNotEmpty()) {
            Section("Steps")
            NCard(Modifier.fillMaxWidth(), color = p.raised, radius = 28.dp) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                    t.steps.forEach { s ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            StepRow(s.label, s.status, s.verified)
                            if (s.detail.isNotBlank()) Text(s.detail, style = MaterialTheme.typography.bodySmall, color = p.dim, modifier = Modifier.padding(start = 36.dp))
                        }
                    }
                }
            }
        }
        val fs = t.fileIds.mapNotNull { files[it] }
        if (fs.isNotEmpty()) {
            Section("Files")
            fs.forEach { f -> FileChip(f) { onOpenFile(f) }; Spacer(Modifier.height(8.dp)) }
        }
        Spacer(Modifier.height(22.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (t.isActive) Action("Stop", p.redInk, onClick = onCancel)
            if (t.status == TaskStatus.FAILED || t.status == TaskStatus.CANCELLED) Action("Try again", Color.White, primary = true, onClick = onRetry)
            if (t.status == TaskStatus.FAILED) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                Action("Report to Claude", p.text) {
                    com.nebula.assistant.support.Reporter.open(ctx, "Task failed: ${t.title}",
                        (listOf("Summary: ${t.summary}", "Plan: ${t.plan.joinToString(" → ")}") + t.steps.takeLast(8).map { it.toString() }).joinToString("\n"))
                }
            }
            Action("Open chat", Color.White, primary = t.status != TaskStatus.FAILED && t.status != TaskStatus.CANCELLED, onClick = onOpenChat)
            if (!t.isActive) Action("Delete", p.dim, onClick = onDelete)
        }
        Spacer(Modifier.height(30.dp))
    }
}

@Composable private fun Section(title: String) {
    Spacer(Modifier.height(22.dp))
    Text(title, style = MaterialTheme.typography.labelLarge, color = Pal.dim, modifier = Modifier.padding(start = 4.dp))
    Spacer(Modifier.height(8.dp))
}

@Composable private fun Action(label: String, color: Color, primary: Boolean = false, onClick: () -> Unit) {
    val p = Pal
    Box(Modifier.heightIn(min = 52.dp).pressable(onClick)
        .then(if (primary) Modifier.clip(CircleShape).background(p.vivid) else Modifier.glass(CircleShape, 6.dp))
        .padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = if (primary) Color.White else if (color == Color.White) p.text else color)
    }
}
