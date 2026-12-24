package com.nebula.assistant.ui.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nebula.assistant.agent.TaskEngine
import com.nebula.assistant.data.FileRecord
import com.nebula.assistant.data.NebulaPrefs
import com.nebula.assistant.data.Store
import com.nebula.assistant.data.TaskStatus
import com.nebula.assistant.rovian.Coin
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Things only the Activity can do (open files, ask for permissions…). */
class Host(
    val openFile: (FileRecord) -> Unit,
    val shareFile: (FileRecord) -> Unit,
    val openUrl: (String) -> Unit,
    val voice: (String) -> Unit,
    val requestPerm: (Perm) -> Unit,
    val restricted: () -> Unit,
    val setWake: (Boolean) -> Unit,
    val wakeSensitivity: (Float) -> Unit,
    val previewSound: (Boolean) -> Unit,
    val setDefaultSound: (Boolean) -> Unit,
    val setTheme: (String) -> Unit,
    val getKey: () -> Unit,
    val version: String,
)

@Composable
fun NebulaRoot(engine: TaskEngine, prefs: NebulaPrefs, perms: List<Perm>, host: Host, startTab: Int, startTask: String?, startConv: String? = null) {
    val p = Pal
    val conversations by Store.conversations.collectAsState()
    val tasks by Store.tasks.collectAsState()
    val files by Store.files.collectAsState()
    val activity by engine.activity.collectAsState()
    val drafts by Coin.draft.collectAsState()
    val model by Coin.model.collectAsState()
    val coin by Coin.state.collectAsState()

    var intro by rememberSaveable { mutableStateOf(!prefs.introSeen && !prefs.onboarded) }
    var onboarded by rememberSaveable { mutableStateOf(prefs.onboarded) }
    var overlay by rememberSaveable { mutableStateOf(when { startTask != null -> "task"; startTab == 1 -> "tasks"; startTab == 2 -> "files"; else -> "" }) }
    var taskId by rememberSaveable { mutableStateOf(startTask) }
    var convId by rememberSaveable { mutableStateOf(conversations.firstOrNull { System.currentTimeMillis() - it.updatedAt < 30 * 60_000 }?.id) }
    var hasKey by rememberSaveable { mutableStateOf(prefs.geminiKey.isNotBlank() || prefs.openaiKey.isNotBlank()) }
    var liveMode by rememberSaveable { mutableStateOf("voice") }
    var mode by remember { mutableStateOf(prefs.intelMode) }
    var notebookId by rememberSaveable { mutableStateOf<String?>(null) }
    val jobs by com.nebula.assistant.agent.Jobs.jobs.collectAsState()
    LaunchedEffect(startTab, startTask) { if (startTask != null) { taskId = startTask; overlay = "task" } else if (startTab == 1) overlay = "tasks" else if (startTab == 2) overlay = "files" }
    LaunchedEffect(startConv) { if (startConv != null) { convId = startConv; overlay = "" } }

    val ctx = LocalContext.current
    val speaker = remember { com.nebula.assistant.voice.Speaker(ctx.applicationContext) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { speaker.release() } }
    val speakerScope = androidx.compose.runtime.rememberCoroutineScope()
    val fileMap = files.associateBy { it.id }
    val taskMap = tasks.associateBy { it.id }
    fun ensureConv(): String = convId ?: Store.newConversation().id.also { convId = it }
    val chatActions = ChatActions(
        send = { text, ids -> engine.submit(ensureConv(), text, ids) },
        mic = { host.voice(ensureConv()) },
        stop = { convId?.let { engine.stop(it) } },
        answer = { id, choice -> engine.answer(id, choice) },
        openTask = { taskId = it; overlay = "task" },
        openFile = host.openFile,
        openUrl = host.openUrl,
        live = { m -> if (m == "voice" && prefs.geminiKey.isBlank()) host.voice(ensureConv()) else { liveMode = m; overlay = "live" } },
        create = { overlay = "create" },
        retry = { conversations.firstOrNull { it.id == convId }?.messages?.lastOrNull { it.role == "user" }?.let { engine.submit(ensureConv(), it.text, it.fileIds) } },
        speak = { text -> speakerScope.launch { runCatching { speaker.stop(); speaker.speak(com.nebula.assistant.voice.Names.forSpeech(prefs, text)) } } },
        newChat = { convId = null },
    )

    // Boot: the Nebula mark traced in light, then filled — once per launch.
    var booted by rememberSaveable { mutableStateOf(false) }
    if (!booted) { LogoBoot { booted = true }; return }
    if (intro) { Intro { prefs.introSeen = true; intro = false }; return }
    if (!onboarded) {
        Onboarding(perms, host.requestPerm, host.restricted, { prefs.geminiKey = it; hasKey = true }, { engine.testKey(it) }, host.getKey) {
            prefs.onboarded = true; onboarded = true
        }
        return
    }

    BackHandler(enabled = overlay.isNotEmpty()) { if (overlay == "notebooks" && notebookId != null) notebookId = null else overlay = "" }

    val conv = conversations.firstOrNull { it.id == convId }
    val inThread = !conv?.messages.isNullOrEmpty() || (convId != null && (activity[convId] != null || drafts[convId] != null))
    val dim by androidx.compose.animation.core.animateFloatAsState(if (inThread) 0.5f else 0f, tween(700), label = "dim")
    OnAurora { Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
        // Home: like Gemini, deep blue light rises from the bottom; it clears once a chat starts.
        val rise = 1f - dim * 2f
        if (rise > 0.01f) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
            0.5f to androidx.compose.ui.graphics.Color.Transparent, 0.78f to androidx.compose.ui.graphics.Color(0xFF050C1F).copy(alpha = rise),
            1f to androidx.compose.ui.graphics.Color(0xFF172B70).copy(alpha = rise))))
        // While Nebula thinks, blue light blooms down from the top; when the answer lands it flashes green and amber, then clears.
        val creating = jobs.any { it.kind == "image" && it.status == com.nebula.assistant.agent.Jobs.Status.RUNNING && it.conversationId == convId }
        val thinking = convId != null && activity[convId] != null && drafts[convId] == null
        var landed by remember { mutableStateOf(0) }
        var was by remember { mutableStateOf(false) }
        LaunchedEffect(thinking) { if (was && !thinking) landed++; was = thinking }
        ThinkingBloom(active = thinking || creating, warm = creating, landed = landed)
        val tablet = isTabletLayout()
        var side by rememberSaveable { mutableStateOf(true) }
        androidx.compose.runtime.CompositionLocalProvider(LocalTablet provides tablet) {
        Row(Modifier.fillMaxSize()) {
        // Tablet: the sidebar stays open beside the chat (the menu button shows/hides it).
        if (tablet) AnimatedVisibility(side,
            enter = androidx.compose.animation.expandHorizontally(spring(dampingRatio = 0.9f, stiffness = 380f)) + fadeIn(tween(220)),
            exit = androidx.compose.animation.shrinkHorizontally(tween(240)) + fadeOut(tween(160))) {
            TabletSidebar(prefs.userName, conversations.filter { it.messages.isNotEmpty() }, convId, tasks, files,
                onPick = { convId = it; overlay = "" }, onDelete = { Store.deleteConversation(it); if (convId == it) convId = null },
                onNew = { convId = null; overlay = "" }, onGo = { overlay = it },
                onNotebook = { notebookId = it; overlay = "notebooks" }, onAccount = { overlay = "settings" })
        }
        Column(Modifier.weight(1f).fillMaxHeight().statusBarsPadding()) {
            val livePhase by com.nebula.assistant.live.Live.phase.collectAsState()
            val liveOn = livePhase == com.nebula.assistant.live.Live.Phase.LIVE || livePhase == com.nebula.assistant.live.Live.Phase.RECONNECTING
            if (tablet) TabletHeader(mode, liveOn, tasks.count { it.status == TaskStatus.REQUIRES_INPUT }, onMenu = { side = !side },
                onMode = { mode = it; prefs.intelMode = it }, onLive = { overlay = "live" }, onNew = { convId = null })
            else Header(prefs.userName, mode, inThread, liveOn, onLive = { overlay = "live" }, onMode = { mode = it; prefs.intelMode = it }, onMenu = { overlay = "drawer" }, onNew = { convId = null },
                badge = tasks.count { it.status == TaskStatus.REQUIRES_INPUT }, onGo = { overlay = it })
            SupportBanners()
            ActivityBar(convId, host.openFile)
            Box(Modifier.weight(1f)) {
                ChatScreen(conv?.messages.orEmpty(), taskMap, fileMap,
                    ChatLive(convId?.let { activity[it] }, convId?.let { drafts[it] }, model, coin,
                        images = jobs.filter { it.kind == "image" && it.conversationId == convId && it.conversationId != null &&
                            (it.status == com.nebula.assistant.agent.Jobs.Status.RUNNING) }),
                    hasKey || prefs.geminiKey.isNotBlank() || prefs.openaiKey.isNotBlank(),
                    prefs.userName, chatActions) { overlay = "settings" }
            }
        }
        }
        }

        Sheet(overlay == "drawer", fromLeft = true) {
            SideDrawer(prefs.userName, conversations.filter { it.messages.isNotEmpty() }, convId, tasks, files,
                onPick = { convId = it; overlay = "" }, onDelete = { Store.deleteConversation(it); if (convId == it) convId = null },
                onNew = { convId = null; overlay = "" }, onGo = { overlay = it },
                onNewNotebook = { notebookId = com.nebula.assistant.data.Notebooks.create("New notebook").id; overlay = "notebooks" }, onClose = { overlay = "" })
        }
        Sheet(overlay == "library") {
            Page("Library", { overlay = "" }) {
                FilesScreen(files.filter { !it.isImage() && !it.isVideo() }, host.openFile, host.shareFile, { Store.deleteFile(it.id) }) { overlay = ""; chatActions.send(it, emptyList()) }
            }
        }
        Sheet(overlay == "images") { Page("Images", { overlay = "" }) { ImagesScreen(files, host.openFile) { overlay = "create" } } }
        Sheet(overlay == "videos") { Page("Videos", { overlay = "" }) { VideosScreen(files, host.openFile) } }
        Sheet(overlay == "schedule") { Page("Schedule", { overlay = "" }) { ScheduleScreen(tasks) { overlay = "settings" } } }
        Sheet(overlay == "notebooks") {
            Page(if (notebookId != null) "Notebook" else "Notebooks", { if (notebookId != null) notebookId = null else overlay = "" }) {
                NotebooksScreen(notebookId) { notebookId = it }
            }
        }
        Sheet(overlay == "tasks") {
            Page("Tasks", { overlay = "" }) {
                TasksScreen(tasks, onAssign = { text -> val c = Store.newConversation(); engine.submit(c.id, text) },
                    onOpen = { taskId = it; overlay = "task" }, busy = false, onMic = { host.voice(Store.newConversation().id) })
            }
        }
        Sheet(overlay == "files") {
            Page("Files", { overlay = "" }) {
                FilesScreen(files, host.openFile, host.shareFile, { Store.deleteFile(it.id) }) { overlay = ""; chatActions.send(it, emptyList()) }
            }
        }
        Sheet(overlay == "create") {
            CreateScreen(prefs, files, host.openFile, onClose = { overlay = "" }, onSettings = { overlay = "settings" })
        }
        Sheet(overlay == "memory") { MemoryScreen(prefs, onClose = { overlay = "" }) }
        Sheet(overlay == "task" && taskId != null && taskMap[taskId] != null) {
            taskMap[taskId]?.let { t ->
                Box(Modifier.fillMaxSize().statusBarsPadding()) {
                    TaskDetail(t, fileMap, onClose = { overlay = "" }, onAnswer = { engine.answer(t.id, it) },
                        onCancel = { engine.cancel(t.id) }, onRetry = { overlay = ""; val c = Store.newConversation(); engine.submit(c.id, t.title) },
                        onDelete = { overlay = ""; Store.deleteTask(t.id) }, onOpenFile = host.openFile,
                        onOpenChat = { convId = t.conversationId; overlay = "" })
                }
            }
        }
        Sheet(overlay == "settings") {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                SettingsScreen(prefs, perms, SettingsActions(
                    close = { overlay = ""; hasKey = prefs.geminiKey.isNotBlank() || prefs.openaiKey.isNotBlank(); mode = prefs.intelMode },
                    saveKey = { prefs.geminiKey = it; hasKey = true }, testKey = { engine.testKey(it) }, getKey = host.getKey,
                    setWake = host.setWake, wakeSensitivity = host.wakeSensitivity, requestPerm = host.requestPerm, restricted = host.restricted,
                    previewSound = host.previewSound, setDefaultSound = host.setDefaultSound, setTheme = host.setTheme,
                    replayOnboarding = { prefs.onboarded = false; prefs.introSeen = false; intro = true; onboarded = false; overlay = "" },
                ), host.version)
            }
        }
        // Live grows into place with a soft spring and shrinks away as it closes, so the chat seems to take it back.
        // With "Remove animations" on, it only fades.
        val still = com.nebula.assistant.voice.rememberReducedMotion()
        AnimatedVisibility(overlay == "live",
            enter = if (still) fadeIn(tween(200)) else fadeIn(tween(260)) + androidx.compose.animation.scaleIn(spring(dampingRatio = 0.75f, stiffness = 380f), initialScale = 0.9f),
            exit = if (still) fadeOut(tween(150)) else fadeOut(tween(220)) + androidx.compose.animation.scaleOut(tween(240), targetScale = 0.86f)) {
            LiveScreen(prefs, liveMode, ensureConv(), onClose = { overlay = "" }, onSettings = { overlay = "settings" })
        }
    } }
}

/** Full-screen pages rise from the bottom; the drawer slides in from the left. */
@Composable
private fun Sheet(visible: Boolean, fromLeft: Boolean = false, content: @Composable () -> Unit) {
    AnimatedVisibility(visible,
        enter = if (fromLeft) slideInHorizontally(spring(dampingRatio = 0.86f, stiffness = 340f)) { -it } + fadeIn() else slideInVertically(spring(dampingRatio = 0.86f, stiffness = 340f)) { it / 3 } + fadeIn(tween(220)),
        exit = if (fromLeft) slideOutHorizontally(tween(220)) { -it } + fadeOut() else slideOutVertically(tween(220)) { it / 4 } + fadeOut(tween(180))) { content() }
}

@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Backdrop(Modifier.fillMaxSize(), aurora = true, dim = 0.62f) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
                Spacer(Modifier.width(12.dp))
                Text(title, style = MaterialTheme.typography.headlineSmall)
            }
            content()
        }
    }
}

@Composable
fun GlassIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    val p = Pal
    Icon(icon, desc, tint = p.text, modifier = Modifier.size(44.dp).clip(CircleShape).background(p.glass).border(1.dp, p.glassEdge, CircleShape).pressable(onClick).padding(11.dp))
}

/** Gemini's header: a round black menu button, the model name with ⌄, and a grouped black pill (new chat · more). */
@Composable
internal fun Header(name: String, mode: String, inThread: Boolean, liveOn: Boolean, onLive: () -> Unit, onMode: (String) -> Unit, onMenu: () -> Unit, onNew: () -> Unit,
                   badge: Int, onGo: (String) -> Unit) {
    val p = Pal
    val black = androidx.compose.ui.graphics.Color.Black
    val white = androidx.compose.ui.graphics.Color.White
    var open by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Icon(Icons.Rounded.Menu, "Menu", tint = white, modifier = Modifier.size(52.dp).clip(CircleShape).background(black).pressable(onMenu).padding(13.dp))
            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(10.dp).clip(CircleShape).background(p.warn))
        }
        Box {
            Row(Modifier.clip(CircleShape).pressable({ open = true }).padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(when (mode) { "fast" -> "Nebula Fast"; "reasoning" -> "Nebula Think"; else -> "Nebula Auto" },
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp), color = white.copy(alpha = 0.92f))
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = white.copy(alpha = 0.8f), modifier = Modifier.size(22.dp))
            }
            DropdownMenu(open, { open = false }) {
                listOf("auto" to "Auto · picks the right model", "fast" to "Fast · quickest replies", "reasoning" to "Think · deeper reasoning").forEach { (k, l) ->
                    DropdownMenuItem(text = { Text(l, style = MaterialTheme.typography.bodyMedium) }, onClick = { onMode(k); open = false })
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (liveOn) {
            Row(Modifier.clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFFE5484D)).pressable(onLive).padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(white)); Spacer(Modifier.width(7.dp))
                Text("Live", style = MaterialTheme.typography.labelLarge, color = white)
            }
            Spacer(Modifier.width(8.dp))
        }
        if (inThread) {
            Box {
                Row(Modifier.height(52.dp).clip(CircleShape).background(black), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Edit, "New chat", tint = white, modifier = Modifier.size(52.dp).clip(CircleShape).pressable(onNew).padding(14.dp))
                    Icon(Icons.Rounded.MoreHoriz, "More", tint = white, modifier = Modifier.size(52.dp).clip(CircleShape).pressable({ more = true }).padding(14.dp))
                }
                DropdownMenu(more, { more = false }) {
                    listOf("tasks" to "Tasks", "library" to "Library", "memory" to "Memory", "settings" to "Settings").forEach { (k, l) ->
                        DropdownMenuItem(text = { Text(l, style = MaterialTheme.typography.bodyMedium) }, onClick = { more = false; onGo(k) })
                    }
                }
            }
        } else {
            // Home: your initial, like Gemini's account circle (opens Settings).
            Box(Modifier.size(44.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFFA142C4)).pressable({ onGo("settings") }), contentAlignment = Alignment.Center) {
                Text(name.trim().take(1).uppercase().ifBlank { "N" }, style = MaterialTheme.typography.titleLarge, color = white)
            }
        }
    }
}

@Composable
private fun Drawer(list: List<com.nebula.assistant.data.Conversation>, current: String?, waiting: Int, onPick: (String) -> Unit, onDelete: (String) -> Unit,
                   onNew: () -> Unit, onGo: (String) -> Unit, onClose: () -> Unit) {
    val p = Pal
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)).pressable(onClose)) {
        Backdrop(Modifier.fillMaxHeight().width(316.dp).clip(RoundedCornerShape(topEnd = 30.dp, bottomEnd = 30.dp)).pressable({}), aurora = true, dim = 0.55f) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.padding(start = 20.dp, top = 16.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    NebulaOrb(30.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Nebula", style = MaterialTheme.typography.headlineSmall)
                    Text(" 3.6", fontFamily = Accent, fontStyle = FontStyle.Italic, fontSize = 20.sp, color = p.dim)
                }
                NavRow(Icons.Rounded.Edit, "New chat", null, onNew)
                NavRow(Icons.Rounded.GraphicEq, "Nebula Live", null) { onGo("live") }
                NavRow(Icons.Rounded.AutoAwesome, "Create", null) { onGo("create") }
                NavRow(Icons.Rounded.Checklist, "Tasks", if (waiting > 0) "$waiting waiting" else null) { onGo("tasks") }
                NavRow(Icons.Rounded.Folder, "Files", null) { onGo("files") }
                NavRow(Icons.Rounded.Memory, "Memory", null) { onGo("memory") }
                NavRow(Icons.Rounded.Settings, "Settings", null) { onGo("settings") }
                Text("Recent", style = MaterialTheme.typography.labelMedium, color = p.faint, modifier = Modifier.padding(start = 22.dp, top = 18.dp, bottom = 6.dp))
                LazyColumn(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (list.isEmpty()) item { Text("Your chats will show here.", color = p.faint, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp)) }
                    items(list, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (c.id == current) p.glass else androidx.compose.ui.graphics.Color.Transparent)
                            .pressable({ onPick(c.id) }).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(c.updatedAt)), style = MaterialTheme.typography.labelSmall, color = p.faint)
                            }
                            Icon(Icons.Rounded.DeleteOutline, "Delete", tint = p.faint, modifier = Modifier.size(36.dp).clip(CircleShape).pressable({ onDelete(c.id) }).padding(8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavRow(icon: ImageVector, label: String, badge: String?, onClick: () -> Unit) {
    val p = Pal
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(16.dp)).pressable(onClick).padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = p.text, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (badge != null) Text(badge, style = MaterialTheme.typography.labelMedium, color = p.warn)
    }
}

/** "Update available" (recommended, never forced) and "Nebula crashed last time — report it?" */
@Composable
private fun SupportBanners() {
    val p = Pal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val upd by com.nebula.assistant.support.Updates.available.collectAsState()
    var crash by remember { mutableStateOf(com.nebula.assistant.support.Reporter.lastCrash(ctx)) }
    upd?.let { u ->
        Banner("Update available — ${u.name}", u.notes.ifBlank { "Recommended: it has the latest fixes." }, "Update", { com.nebula.assistant.support.Updates.open(ctx, u) },
            "Later", { com.nebula.assistant.support.Updates.later() }, "Skip this version", { com.nebula.assistant.support.Updates.skip(ctx, u) })
    }
    crash?.let { c ->
        Banner("Nebula closed unexpectedly", "Send the details to Claude to get it fixed in the next update.", "Report to Claude",
            { com.nebula.assistant.support.Reporter.open(ctx, "Crash: ${c.lineSequence().first().take(120)}", c); com.nebula.assistant.support.Reporter.clearCrash(ctx); crash = null },
            "Dismiss", { com.nebula.assistant.support.Reporter.clearCrash(ctx); crash = null })
    }
}

@Composable
private fun Banner(title: String, text: String, primary: String, onPrimary: () -> Unit, second: String, onSecond: () -> Unit, third: String? = null, onThird: (() -> Unit)? = null) {
    val p = Pal
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.surface2).padding(14.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = p.text)
        Text(text, style = MaterialTheme.typography.bodySmall, color = p.dim, maxLines = 4, modifier = Modifier.padding(top = 2.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(primary, style = MaterialTheme.typography.labelLarge, color = p.flame, modifier = Modifier.pressable(onClick = onPrimary))
            Text(second, style = MaterialTheme.typography.labelLarge, color = p.dim, modifier = Modifier.pressable(onClick = onSecond))
            if (third != null && onThird != null) Text(third, style = MaterialTheme.typography.labelLarge, color = p.dim, modifier = Modifier.pressable(onClick = onThird))
        }
    }
}
