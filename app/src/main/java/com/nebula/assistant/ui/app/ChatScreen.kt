package com.nebula.assistant.ui.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.data.ChatMessage
import com.nebula.assistant.data.FileRecord
import com.nebula.assistant.data.InputRequest
import com.nebula.assistant.data.NebulaTask
import com.nebula.assistant.data.StepStatus
import com.nebula.assistant.data.TaskStatus
import com.nebula.assistant.rovian.CoinState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatActions(
    val send: (String, List<String>) -> Unit,
    val mic: () -> Unit,
    val stop: () -> Unit,
    val answer: (String, List<String>) -> Unit,
    val openTask: (String) -> Unit,
    val openFile: (FileRecord) -> Unit,
    val openUrl: (String) -> Unit,
    /** Opens Nebula Live: "voice", "camera" or "screen". */
    val live: (String) -> Unit = {},
    val create: () -> Unit = {},
)

/** What the chat needs to know about the conversation right now. */
data class ChatLive(val activity: String?, val draft: String?, val model: String, val coin: CoinState)

@Composable
fun ChatScreen(
    messages: List<ChatMessage>, tasks: Map<String, NebulaTask>, files: Map<String, FileRecord>,
    live: ChatLive, hasKey: Boolean, name: String, actions: ChatActions, onSetup: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val attached = remember { mutableStateListOf<FileRecord>() }
    val busy = live.activity != null || live.draft != null
    val send = {
        if (draft.isNotBlank() || attached.isNotEmpty()) {
            actions.send(draft.trim().ifBlank { "What's in this picture?" }, attached.map { it.id }); draft = ""; attached.clear()
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(messages.isEmpty() && live.draft == null && live.activity == null,
                transitionSpec = { fadeIn(tween(420)) togetherWith fadeOut(tween(220)) }, label = "chat") { empty ->
                if (empty) Home(hasKey, name, live.coin, onSetup, actions, onPrefill = { draft = it })
                else Thread(messages, tasks, files, live, actions)
            }
        }
        Composer(draft, { draft = it }, send, attached, busy, live.coin, actions,
            Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp).navigationBarsPadding())
    }
}

// ---------------------------------------------------------------------- home: orb, greeting, things you can do

@Composable
private fun Home(hasKey: Boolean, name: String, coin: CoinState, onSetup: () -> Unit, a: ChatActions, onPrefill: (String) -> Unit) {
    val p = Pal
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(0.7f))
        NebulaOrb(84.dp, state = coin)
        Spacer(Modifier.height(22.dp))
        Text(if (name.isNotBlank()) "Hey ${name.trim().substringBefore(' ')}" else "Hey there", fontFamily = Accent, fontStyle = FontStyle.Italic,
            fontSize = 22.sp, color = p.dim)
        Spacer(Modifier.height(4.dp))
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = p.dim, fontWeight = FontWeight.Normal)) { append("How ") }
            withStyle(SpanStyle(color = p.text)) { append("can I help you?") }
        }, style = MaterialTheme.typography.displaySmall.copy(fontSize = 31.sp, lineHeight = 37.sp), textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
        if (!hasKey) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(22.dp))
                .pressable(onSetup).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(p.warn))
                Spacer(Modifier.width(12.dp))
                Text("Add an AI key to switch Nebula's brain on", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("Set up", style = MaterialTheme.typography.labelLarge, color = p.flame)
            }
            Spacer(Modifier.height(14.dp))
        }
        Text("Things you can do", style = MaterialTheme.typography.labelMedium, color = p.dim, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 10.dp))
        val cards = listOf(
            Triple(Icons.Rounded.AutoAwesome, "Create" to "an image") { a.create() },
            Triple(Icons.Rounded.GraphicEq, "Talk" to "live") { a.live("voice") },
            Triple(Icons.Rounded.Description, "Write" to "a document") { onPrefill("Write a document about ") },
            Triple(Icons.Rounded.WbSunny, "Plan" to "my day") { a.send("Plan my day for me", emptyList()) },
        )
        cards.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                row.forEach { (icon, label, go) -> ThingCard(icon, label.first, label.second, Modifier.weight(1f), go) }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ThingCard(icon: ImageVector, word: String, accent: String, modifier: Modifier, onClick: () -> Unit) {
    val p = Pal
    Column(modifier.height(118.dp).clip(RoundedCornerShape(26.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(26.dp))
        .pressable(onClick).padding(16.dp)) {
        Icon(icon, null, tint = p.text, modifier = Modifier.size(24.dp))
        Spacer(Modifier.weight(1f))
        Text(word, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp), color = p.text)
        Text(accent, fontFamily = Accent, fontStyle = FontStyle.Italic, fontSize = 17.sp, color = p.dim)
    }
}

// ---------------------------------------------------------------------- the thread

@Composable
private fun Thread(messages: List<ChatMessage>, tasks: Map<String, NebulaTask>, files: Map<String, FileRecord>, live: ChatLive, a: ChatActions) {
    val state = rememberLazyListState()
    val extra = if (live.draft != null || live.activity != null) 1 else 0
    LaunchedEffect(messages.size, extra, (live.draft?.length ?: 0) / 120) {
        val last = (messages.size + extra - 1).coerceAtLeast(0)
        if (live.draft != null) state.scrollToItem(last, Int.MAX_VALUE / 4) else state.animateScrollToItem(last)
    }
    val lastForTask = messages.filter { it.taskId != null }.associateBy { it.taskId }.values.map { it.id }.toSet()
    val lastAssistant = messages.lastOrNull { it.role == "assistant" }?.id
    LazyColumn(state = state, contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxSize()) {
        items(messages, key = { it.id }) { m ->
            Box(Modifier.animateItem(fadeInSpec = tween(300), placementSpec = spring(dampingRatio = 0.8f, stiffness = 380f))) {
                Message(m, if (m.id in lastForTask) tasks[m.taskId] else null, files, a, if (m.id == lastAssistant && live.draft == null) live.model else null)
            }
        }
        if (extra == 1) item(key = "live") {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NebulaOrb(22.dp, state = live.coin)
                    Spacer(Modifier.width(10.dp))
                    if (live.draft == null) {
                        Text(live.activity ?: "Thinking…", style = MaterialTheme.typography.bodyMedium, color = Pal.dim)
                        Spacer(Modifier.width(8.dp)); ThinkingDots(Pal.dim)
                    } else Text(live.model, style = MaterialTheme.typography.labelMedium, color = Pal.faint)
                }
                live.draft?.let { Spacer(Modifier.height(10.dp)); Markdown(it + " \u258D") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Message(m: ChatMessage, task: NebulaTask?, files: Map<String, FileRecord>, a: ChatActions, model: String?) {
    val p = Pal
    val mine = m.role == "user"
    val mFiles = m.fileIds.mapNotNull { files[it] }
    val images = mFiles.filter { it.mime.startsWith("image/") }
    val others = mFiles - images.toSet()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (images.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                images.take(3).forEach { f ->
                    LocalImage(f.path, Modifier.size(if (mine) 120.dp else 280.dp).clip(RoundedCornerShape(22.dp)).border(1.dp, p.glassEdge, RoundedCornerShape(22.dp)).pressable({ a.openFile(f) }))
                }
            }
        }
        val showText = !(task?.input != null && task.status == TaskStatus.REQUIRES_INPUT && m.text == task.input.question)
        if (showText && m.text.isNotBlank()) {
            when (m.role) {
                "user" -> Box(Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(24.dp, 24.dp, 8.dp, 24.dp)).background(p.glass)
                    .border(1.dp, p.glassEdge, RoundedCornerShape(24.dp, 24.dp, 8.dp, 24.dp)).padding(horizontal = 16.dp, vertical = 11.dp)) {
                    Text(m.text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp), color = p.text)
                }
                "error" -> Row(Modifier.clip(RoundedCornerShape(18.dp)).background(p.bad.copy(alpha = 0.1f)).padding(14.dp)) {
                    Text(m.text, style = MaterialTheme.typography.bodyMedium, color = p.bad)
                }
                else -> Markdown(m.text, Modifier.fillMaxWidth())
            }
        }
        if (task != null) { Spacer(Modifier.height(10.dp)); TaskCard(task, a) }
        others.forEach { f -> Spacer(Modifier.height(8.dp)); FileChip(f) { a.openFile(f) } }
        if (m.sources.isNotEmpty()) {
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                m.sources.forEachIndexed { i, s ->
                    Row(Modifier.clip(CircleShape).background(p.glass).border(1.dp, p.glassEdge, CircleShape).pressable({ a.openUrl(s.url) })
                        .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = p.flame)
                        Spacer(Modifier.width(6.dp))
                        Text(s.title, style = MaterialTheme.typography.labelMedium, color = p.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
                    }
                }
            }
        }
        if (m.role == "assistant" && m.text.isNotBlank()) {
            val clip = LocalClipboardManager.current
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ContentCopy, "Copy", tint = p.faint, modifier = Modifier.size(32.dp).clip(CircleShape).pressable({ clip.setText(AnnotatedString(m.text)) }).padding(8.dp))
                if (model != null && model.isNotBlank()) Text(model, style = MaterialTheme.typography.labelSmall, color = p.faint, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------- composer

@Composable
private fun Composer(value: String, onChange: (String) -> Unit, onSend: () -> Unit, attached: MutableList<FileRecord>, busy: Boolean,
                     coin: CoinState, a: ChatActions, modifier: Modifier) {
    val p = Pal
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(3)) { uris ->
        scope.launch {
            uris.forEach { u ->
                val rec = withContext(Dispatchers.IO) {
                    runCatching {
                        val mime = ctx.contentResolver.getType(u) ?: "image/jpeg"
                        val bytes = ctx.contentResolver.openInputStream(u)?.use { it.readBytes() } ?: return@runCatching null
                        com.nebula.assistant.rovian.Create.saveAttachment(ctx, bytes, mime)
                    }.getOrNull()
                }
                if (rec != null) attached.add(rec)
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
        AnimatedVisibility(menu, enter = fadeIn() + expandVertically(spring(dampingRatio = 0.8f)), exit = fadeOut() + shrinkVertically()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(26.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(26.dp))
                .padding(vertical = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                MenuItem(Icons.Rounded.Image, "Photos") { menu = false; pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                MenuItem(Icons.Rounded.PhotoCamera, "Camera") { menu = false; a.live("camera") }
                MenuItem(Icons.Rounded.ScreenShare, "Screen") { menu = false; a.live("screen") }
                MenuItem(Icons.Rounded.AutoAwesome, "Create") { menu = false; a.create() }
            }
        }
        if (attached.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            items(attached.toList(), key = { it.id }) { f ->
                Box {
                    LocalImage(f.path, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)))
                    Icon(Icons.Rounded.Close, "Remove", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                        .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).pressable({ attached.remove(f) }).padding(3.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(p.glass).border(1.dp, p.glassEdge, RoundedCornerShape(28.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (menu) Icons.Rounded.Close else Icons.Rounded.Add, "Add", tint = p.text,
                    modifier = Modifier.size(44.dp).clip(CircleShape).pressable({ menu = !menu }).padding(11.dp))
                Box(Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 8.dp)) {
                    if (value.isEmpty()) Text("Ask Nebula", color = p.faint, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp))
                    BasicTextField(value, onChange, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text, fontSize = 16.sp),
                        cursorBrush = SolidColor(p.flame), maxLines = 6, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { onSend() }))
                }
                val canSend = value.isNotBlank() || attached.isNotEmpty()
                AnimatedContent(when { busy -> 2; canSend -> 1; else -> 0 }, label = "act") { mode ->
                    when (mode) {
                        2 -> Icon(Icons.Rounded.Stop, "Stop", tint = p.bg, modifier = Modifier.size(44.dp).clip(CircleShape).background(p.text).pressable(a.stop).padding(12.dp))
                        1 -> Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Send", tint = p.bg, modifier = Modifier.size(44.dp).clip(CircleShape).background(p.text).pressable(onSend).padding(12.dp))
                        else -> Icon(Icons.Rounded.Mic, "Talk", tint = p.text, modifier = Modifier.size(44.dp).clip(CircleShape).pressable(a.mic).padding(11.dp))
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            // Nebula Live: the orb is the door.
            Box(Modifier.size(56.dp).clip(CircleShape).border(1.dp, p.glassEdge, CircleShape).pressable({ a.live("voice") }), contentAlignment = Alignment.Center) {
                NebulaOrb(56.dp, state = if (coin == CoinState.LISTENING) CoinState.LISTENING else CoinState.IDLE)
            }
        }
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    val p = Pal
    Column(Modifier.clip(RoundedCornerShape(18.dp)).pressable(onClick).padding(horizontal = 10.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = p.text, modifier = Modifier.size(48.dp).clip(CircleShape).background(p.surface2.copy(alpha = 0.7f)).padding(13.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = p.dim)
    }
}

/** Live task card inside the chat: status, steps, and any question/approval to answer. */
@Composable
fun TaskCard(t: NebulaTask, a: ChatActions) {
    val p = Pal
    NCard(Modifier.fillMaxWidth().animateContentSize(spring(dampingRatio = 0.8f, stiffness = 380f)), color = p.surface, onClick = { a.openTask(t.id) }) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KindIcon(t.kind, 38.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(statusLabel(t.status), style = MaterialTheme.typography.labelMedium, color = when (t.status) {
                        TaskStatus.COMPLETED -> p.ok; TaskStatus.FAILED -> p.bad; TaskStatus.REQUIRES_INPUT -> p.warn; else -> p.dim })
                }
                StatusMark(t.status, t.progress)
            }
            val shownSteps = t.steps.filter { it.status != StepStatus.WAITING }.takeLast(4)
            if (shownSteps.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                shownSteps.forEach { s -> StepRow(s.label, s.status, s.verified) }
            }
            AnimatedVisibility(t.input != null && t.status == TaskStatus.REQUIRES_INPUT, enter = fadeIn() + expandVertically(spring(dampingRatio = 0.8f))) {
                t.input?.let { InputCard(it) { choice -> a.answer(t.id, choice) } }
            }
        }
    }
}

@Composable
fun StepRow(label: String, status: StepStatus, verified: Boolean) {
    val p = Pal
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(when (status) {
            StepStatus.DONE -> if (verified) p.ok else p.warn; StepStatus.FAILED -> p.bad; StepStatus.RUNNING -> p.flame
            StepStatus.WAITING -> p.warn; StepStatus.SKIPPED -> p.faint }))
        Spacer(Modifier.size(10.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = p.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (status == StepStatus.DONE) Text(if (verified) "verified" else "unconfirmed", style = MaterialTheme.typography.labelSmall,
            color = if (verified) p.ok else p.warn)
    }
}

/** Tappable question / approval (the "checklist" pattern). */
@Composable
fun InputCard(input: InputRequest, onAnswer: (List<String>) -> Unit) {
    val p = Pal
    val picked = remember(input) { mutableStateListOf<String>() }
    var text by remember(input) { mutableStateOf("") }
    Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(p.raised).border(1.dp, p.line, RoundedCornerShape(20.dp)).padding(16.dp)) {
        Text(input.question, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(12.dp))
        when (input.kind) {
            "confirm" -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                input.options.forEachIndexed { i, o ->
                    Box(Modifier.weight(1f).clip(CircleShape).background(if (i == 0) p.text else p.surface2).pressable({ onAnswer(listOf(o)) })
                        .padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                        Text(o, style = MaterialTheme.typography.labelLarge, color = if (i == 0) p.bg else p.text)
                    }
                }
            }
            "choice" -> {
                input.options.forEach { o ->
                    val on = o in picked
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable({
                        if (input.multiple) { if (on) picked.remove(o) else picked.add(o) } else onAnswer(listOf(o))
                    }).padding(vertical = 9.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (input.multiple) (if (on) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank) else Icons.Rounded.RadioButtonUnchecked,
                            null, tint = if (on) p.flame else p.faint, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.size(12.dp))
                        Text(o, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (input.multiple) Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (picked.isEmpty()) "Not selected" else "Selected ${picked.size}", style = MaterialTheme.typography.labelMedium, color = p.faint)
                    Spacer(Modifier.weight(1f))
                    Text("Skip", style = MaterialTheme.typography.labelLarge, color = p.dim, modifier = Modifier.clip(CircleShape).pressable({ onAnswer(listOf("Skip")) }).padding(10.dp))
                    Box(Modifier.clip(CircleShape).background(if (picked.isEmpty()) p.surface2 else p.text)
                        .pressable({ if (picked.isNotEmpty()) onAnswer(picked.toList()) }).padding(horizontal = 18.dp, vertical = 10.dp)) {
                        Text("Continue", style = MaterialTheme.typography.labelLarge, color = if (picked.isEmpty()) p.faint else p.bg)
                    }
                }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(p.surface).padding(12.dp)) {
                    if (text.isEmpty()) Text("Type your answer…", color = p.faint, style = MaterialTheme.typography.bodyMedium)
                    BasicTextField(text, { text = it }, textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.text), cursorBrush = SolidColor(p.flame))
                }
                Spacer(Modifier.size(8.dp))
                Box(Modifier.clip(CircleShape).background(p.text).pressable({ if (text.isNotBlank()) onAnswer(listOf(text.trim())) })
                    .padding(horizontal = 16.dp, vertical = 12.dp)) { Text("Send", color = p.bg, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

@Composable
fun FileChip(f: FileRecord, onClick: () -> Unit) {
    val p = Pal
    NCard(Modifier.widthIn(max = 320.dp), color = p.raised, radius = 18.dp, onClick = onClick) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            FileBadge(f.ext)
            Column(Modifier.padding(horizontal = 12.dp).weight(1f, fill = false)) {
                Text(f.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${com.nebula.assistant.docs.DocumentStore.kb(f.size.toInt())} · tap to open", style = MaterialTheme.typography.labelMedium, color = p.dim)
            }
        }
    }
}

@Composable
fun FileBadge(ext: String, size: androidx.compose.ui.unit.Dp = 42.dp) {
    val color = when (ext) {
        "docx" -> Color(0xFF2F6FE4); "xlsx" -> Color(0xFF1E9E5A); "pptx" -> Color(0xFFE5642A); "pdf" -> Color(0xFFD93A3A)
        "csv" -> Color(0xFF16A394); "html" -> Color(0xFF8A5CF6); else -> Color(0xFF7A746E)
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(color), contentAlignment = Alignment.Center) {
        Text(ext.uppercase().take(4), color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}
