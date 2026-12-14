package com.obrolin.ui.chat

import com.obrolin.ui.theme.CodeText
import com.obrolin.ui.theme.CodeHeader
import com.obrolin.ui.theme.CodeBg
import androidx.compose.material.icons.outlined.Code
import com.obrolin.domain.ToolTrace
import com.obrolin.domain.ToolStep
import com.obrolin.ui.preview.PreviewActivity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.obrolin.AppContainer
import com.obrolin.data.db.AttachmentEntity
import com.obrolin.data.db.ConversationEntity
import com.obrolin.data.db.MessageEntity
import com.obrolin.domain.Cost
import com.obrolin.engine.ChatEngine
import com.obrolin.ui.MainActivity
import com.obrolin.ui.Routes
import com.obrolin.ui.theme.Danger
import com.obrolin.ui.theme.DangerBg
import com.obrolin.ui.theme.Warn
import com.obrolin.ui.theme.WarnBg
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar
import java.util.Locale

/** Item yang ditampilkan di daftar pesan: pesan tunggal atau grup hasil "Bandingkan". */
private sealed interface DisplayItem {
    val key: String
    data class Single(val m: MessageEntity) : DisplayItem {
        override val key: String get() = m.id
    }
    data class Group(val groupId: String, val items: List<MessageEntity>) : DisplayItem {
        override val key: String get() = "g_$groupId"
    }
}

private fun toDisplay(messages: List<MessageEntity>): List<DisplayItem> {
    val out = ArrayList<DisplayItem>()
    var i = 0
    while (i < messages.size) {
        val m = messages[i]
        val g = m.compareGroupId
        if (m.role == "assistant" && g != null) {
            val group = ArrayList<MessageEntity>()
            while (i < messages.size && messages[i].compareGroupId == g) { group.add(messages[i]); i++ }
            out.add(DisplayItem.Group(g, group))
        } else {
            out.add(DisplayItem.Single(m)); i++
        }
    }
    return out
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    container: AppContainer,
    vm: ChatViewModel,
    activity: MainActivity,
    onNavigate: (String) -> Unit
) {
    val s by vm.ui.collectAsStateWithLifecycle()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }
    var showCompareModels by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MessageEntity?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(s.draft) { s.draft?.let { input = it; vm.consumeDraft() } }

    // "Bagikan ke Obrolin" dari app lain: buka chat baru berisi teks/file itu.
    LaunchedEffect(Unit) {
        container.share.collect { payload ->
            if (payload != null) {
                container.share.value = null
                vm.openChat(null)
                payload.text?.let { input = it }
                payload.uris.forEach { vm.attach(it) }
            }
        }
    }

    // Chat privat: blokir screenshot & pratinjau recent apps.
    DisposableEffect(s.isPrivate) {
        if (s.isPrivate) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    // Bacakan jawaban (TTS bawaan Android, gratis).
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale("id", "ID")
                tts = engine
            }
        }
        onDispose { engine?.shutdown() }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.attach(it) } }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) vm.attach(u)
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val said = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!said.isNullOrBlank()) input = if (input.isBlank()) said else "$input $said"
    }

    // Pratinjau HTML (proses terpisah). Tombol "Perbaiki" di sana mengirim teks error kembali ke kotak ketik.
    val preview = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        res.data?.getStringExtra(PreviewActivity.EXTRA_FIX)?.let { input = it }
    }
    val mdActions = remember(s.isPrivate) {
        MdActions(
            onFix = { input = it },
            onPreview = { html -> preview.launch(PreviewActivity.intent(context, html, s.isPrivate)) }
        )
    }

    fun takePhoto() {
        try {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "foto_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
            cameraUri = uri
            camera.launch(uri)
        } catch (e: Exception) {
            vm.showError("Kamera tidak tersedia: ${e.message}")
        }
    }

    CompositionLocalProvider(LocalMdActions provides mdActions) {
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            HistoryDrawer(
                container = container,
                currentId = s.conversation?.id,
                onNew = { vm.openChat(null); scope.launch { drawer.close() } },
                onOpen = { vm.openChat(it); scope.launch { drawer.close() } },
                onNavigate = { scope.launch { drawer.close() }; onNavigate(it) }
            )
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Default.Menu, "Buka riwayat") }
                    },
                    title = { ChatTitle(s) { showModels = true } },
                    actions = {
                        if (s.conversation != null) IconButton(onClick = { showInfo = true }) { Icon(Icons.Default.MoreVert, "Info percakapan") }
                    }
                )
            },
            bottomBar = {
                Column(Modifier.navigationBarsPadding().imePadding()) {
                    if (s.providerMismatch) ProviderBanner(s.convProviderName ?: "penyedia lain", s.conversation?.modelId ?: "", s.provider?.name ?: "", s.modelId ?: "", vm)
                    s.status?.let { StatusStrip(it) }
                    if (!s.locked && s.hasKey) Composer(
                        text = input,
                        onText = { input = it },
                        state = s,
                        onSend = { vm.send(input); input = "" },
                        onStop = vm::stop,
                        onPickFile = { filePicker.launch(arrayOf("*/*")) },
                        onCamera = { takePhoto() },
                        onMic = {
                            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                            try { voice.launch(i) } catch (e: ActivityNotFoundException) { vm.showError("Input suara tidak tersedia di perangkat ini.") }
                        },
                        onRemovePending = vm::removePending,
                        onToggleTool = vm::toggleTool,
                        onCompare = { if (s.compareModelId != null) vm.setCompareModel(null) else showCompareModels = true }
                    )
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when {
                    s.locked -> LockedView {
                        activity.authenticate("Buka Chat privat", onOk = { vm.unlocked() }, onNoLock = { vm.unlocked() }, onFail = {})
                    }
                    !s.hasKey -> NoKeyView { onNavigate(Routes.PROVIDERS) }
                    s.messages.isEmpty() && s.forkedFromTitle == null -> EmptyView(s.provider?.name, s.modelId, s.newPrivate, s.isKenari)
                    else -> MessageList(
                        s = s,
                        onRegenerate = vm::regenerate,
                        onBookmark = vm::toggleBookmark,
                        onFork = vm::forkFrom,
                        onEditFork = vm::editAndFork,
                        onEdit = { editing = it },
                        onSelectAlt = vm::selectAlternative,
                        onOpenOrigin = vm::openOrigin,
                        onSettings = { onNavigate(Routes.PROVIDERS) },
                        onSpeak = { text -> tts?.speak(stripForSpeech(text), TextToSpeech.QUEUE_FLUSH, null, "obrolin") }
                    )
                }
            }
        }
    }
    }

    if (showModels) ModelPickerSheet(
        container, s, s.modelId, "Pilih model",
        onPick = { vm.selectModel(it); showModels = false }, onDismiss = { showModels = false }
    )
    if (showCompareModels) ModelPickerSheet(
        container, s, s.compareModelId, "Bandingkan dengan",
        onPick = { vm.setCompareModel(it); showCompareModels = false }, onDismiss = { showCompareModels = false },
        onClear = { vm.setCompareModel(null); showCompareModels = false }
    )
    if (showInfo && s.conversation != null) ChatInfoSheet(container, vm, s, onDismiss = { showInfo = false })

    editing?.let { m ->
        val isUser = m.role == "user"
        TextDialog(
            if (isUser) "Edit pesan (jawaban sesudahnya akan dibuat ulang)" else "Edit jawaban",
            m.content, multiline = true, onDismiss = { editing = null }
        ) { v ->
            if (isUser) vm.editUserMessage(m, v) else vm.editAssistantMessage(m, v)
            editing = null
        }
    }

    s.error?.let { msg ->
        AlertDialog(
            onDismissRequest = vm::dismissError,
            confirmButton = { TextButton(onClick = vm::dismissError) { Text("OK") } },
            dismissButton = {
                if (msg.contains("API key") || msg.contains("Penyedia")) {
                    TextButton(onClick = { vm.dismissError(); onNavigate(Routes.PROVIDERS) }) { Text("Pengaturan") }
                }
            },
            title = { Text("Ada masalah") },
            text = { Text(msg) }
        )
    }
    s.limitPrompt?.let { msg ->
        AlertDialog(
            onDismissRequest = vm::dismissLimit,
            confirmButton = { TextButton(onClick = { vm.dismissLimit(); vm.send(input, force = true); input = "" }) { Text("Tetap kirim") } },
            dismissButton = { TextButton(onClick = vm::dismissLimit) { Text("Batal") } },
            title = { Text("Batas biaya tercapai") },
            text = { Text("$msg Kirim pesan ini tetap?") }
        )
    }
}

private fun stripForSpeech(md: String): String =
    md.replace(Regex("```[\\s\\S]*?```"), " (kode dilewati) ")
        .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        .replace(Regex("[*#`>_|]"), "")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTitle(s: ChatUiState, onModel: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.isPrivate) {
                Icon(Icons.Outlined.Lock, "Privat", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
            }
            Text(
                s.conversation?.title ?: if (s.newPrivate) "Chat privat baru" else "Chat baru",
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                onClick = onModel,
                shape = RoundedCornerShape(13.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Row(Modifier.padding(start = 10.dp, end = 6.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.modelId ?: "pilih model", fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
                    Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(14.dp))
                }
            }
            if (s.messages.isNotEmpty()) {
                val budget = s.budget
                val ratio = if (budget <= 0) 0f else (s.contextTokens.toFloat() / budget).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier.width(32.dp).height(5.dp).clip(RoundedCornerShape(3.dp)),
                    color = if (ratio > 0.8f) Warn else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant
                )
                Text(
                    if (budget <= 0) Cost.formatTokens(s.contextTokens.toLong())
                    else "${Cost.formatTokens(minOf(s.contextTokens, budget).toLong())}/${Cost.formatTokens(budget.toLong())}",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (s.conversation?.summary != null) Text("· ringkas", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

// ---------------- Daftar pesan ----------------

@Composable
private fun MessageList(
    s: ChatUiState,
    onRegenerate: () -> Unit,
    onBookmark: (MessageEntity) -> Unit,
    onFork: (MessageEntity) -> Unit,
    onEditFork: (MessageEntity) -> Unit,
    onEdit: (MessageEntity) -> Unit,
    onSelectAlt: (MessageEntity) -> Unit,
    onOpenOrigin: () -> Unit,
    onSettings: () -> Unit,
    onSpeak: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val display = remember(s.messages) { toDisplay(s.messages) }
    val streamLen = s.streams.values.sumOf { it.text.length + it.reasoning.length + it.steps.size * 100 }
    val lastIndex = display.lastIndex + if (s.forkedFromTitle != null) 1 else 0
    LaunchedEffect(display.size) { if (lastIndex >= 0) listState.animateScrollToItem(lastIndex) }
    LaunchedEffect(streamLen / 200) {
        val visibleLast = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (lastIndex >= 0 && visibleLast >= lastIndex - 1) listState.scrollToItem(lastIndex, Int.MAX_VALUE / 2)
    }
    val lastId = s.messages.lastOrNull()?.id
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        s.forkedFromTitle?.let { origin -> item(key = "fork_header") { ForkHeader(origin, onOpenOrigin) } }
        items(display, key = { it.key }) { item ->
            when (item) {
                is DisplayItem.Single -> {
                    val m = item.m
                    if (m.role == "user") {
                        UserBubble(
                            m, s.attachments[m.id].orEmpty(),
                            canEdit = !s.isStreaming && m.id in s.editableUserIds,
                            canFork = !s.isStreaming,
                            onEdit = { onEdit(m) }, onEditFork = { onEditFork(m) }
                        )
                    } else {
                        val st = s.streams[m.id]
                        AssistantMessage(
                            m = m, text = st?.text ?: m.content, reasoning = st?.reasoning ?: m.reasoning.orEmpty(), liveSteps = st?.steps,
                            streaming = st != null, isLast = m.id == lastId, busy = s.isStreaming,
                            onRegenerate = onRegenerate, onBookmark = { onBookmark(m) }, onFork = { onFork(m) },
                            onEdit = { onEdit(m) }, onSettings = onSettings, onSpeak = { onSpeak(m.content) }
                        )
                    }
                }
                is DisplayItem.Group -> CompareGroup(
                    item.items, s, isLast = item.items.any { it.id == lastId },
                    onSelect = onSelectAlt, onRegenerate = onRegenerate, onBookmark = onBookmark,
                    onFork = onFork, onEdit = onEdit, onSettings = onSettings, onSpeak = onSpeak
                )
            }
        }
    }
}

@Composable
private fun ForkHeader(origin: String, onOpenOrigin: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpenOrigin)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AccountTree, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text("Cabang dari: $origin", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("Buka asal", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(
    m: MessageEntity, files: List<AttachmentEntity>,
    canEdit: Boolean, canFork: Boolean,
    onEdit: () -> Unit, onEditFork: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        files.forEach { f -> FileCard(f.fileName, f.kind, "≈${Cost.formatTokens(f.estTokens.toLong())} token" + (f.pageCount?.let { " · $it hal" } ?: "")) }
        if (m.content.isNotBlank()) {
            Box {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
                    modifier = Modifier.widthIn(max = 300.dp)
                        .clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                        .combinedClickable(onClick = {}, onLongClick = { menu = true })
                ) {
                    Text(m.content, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), fontSize = 15.sp, lineHeight = 21.sp)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Salin") }, onClick = { clipboard.setText(AnnotatedString(m.content)); menu = false })
                    if (canEdit) DropdownMenuItem(text = { Text("Edit pesan") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Edit & buat cabang") }, enabled = canFork, onClick = { menu = false; onEditFork() })
                }
            }
            if (canEdit) {
                TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
                    Icon(Icons.Outlined.Edit, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Text("Edit", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FileCard(name: String, kind: String, meta: String, trailing: (@Composable () -> Unit)? = null) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(if (kind == "image") Icons.Outlined.Image else Icons.Outlined.Description, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.widthIn(max = 200.dp)) {
                Text(name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun ReasoningBox(reasoning: String, streaming: Boolean, answerStarted: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Lightbulb, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (streaming && !answerStarted) "Berpikir…" else "Proses berpikir",
                    fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (streaming && !answerStarted) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (expanded) "Tutup" else "Buka",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded) {
                Text(
                    reasoning.trim(), fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                )
            } else if (streaming && !answerStarted) {
                Text(
                    reasoning.trim().takeLast(160), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                )
            }
        }
    }
}

/** "Kode yang dijalankan": langkah agen, bisa dibuka untuk melihat kode & hasilnya. */
@Composable
private fun ToolStepsBox(steps: List<ToolStep>, streaming: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    val running = steps.any { it.running }
    val errors = steps.count { it.error }
    val clipboard = LocalClipboardManager.current
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Code, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        running -> "Menjalankan kode… (langkah ${steps.size})"
                        else -> "Kode yang dijalankan (${steps.size})" + if (errors > 0) " · $errors error" else ""
                    },
                    fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (running && streaming) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (expanded) "Tutup" else "Buka",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded) Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                steps.forEachIndexed { i, st ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CodeBg)) {
                        Row(Modifier.fillMaxWidth().background(CodeHeader).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}. JavaScript" + if (st.ms > 0) " · ${st.ms} ms" else "",
                                color = CodeText.copy(alpha = 0.8f), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                            TextButton(onClick = { clipboard.setText(AnnotatedString(st.code)) }) {
                                Text("Salin", color = CodeText.copy(alpha = 0.8f), fontSize = 11.5.sp)
                            }
                        }
                        Text(
                            st.code, color = CodeText, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, softWrap = false,
                            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp)
                        )
                    }
                    if (st.running) Text("Berjalan…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Text(
                        st.output, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
                        color = if (st.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surface).padding(8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SourcesList(json: String?) {
    val sources = remember(json) { ChatEngine.parseSources(json) }
    if (sources.isEmpty()) return
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Sumber", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        sources.take(10).forEachIndexed { i, src ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { runCatching { uri.openUri(src.url) } }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${i + 1}.", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(22.dp))
                Column(Modifier.weight(1f)) {
                    Text(src.title ?: src.url, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Uri.parse(src.url).host ?: src.url, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    m: MessageEntity,
    text: String,
    reasoning: String,
    streaming: Boolean,
    isLast: Boolean,
    busy: Boolean,
    onRegenerate: () -> Unit,
    onBookmark: () -> Unit,
    onFork: () -> Unit,
    onEdit: () -> Unit,
    onSettings: () -> Unit,
    onSpeak: () -> Unit,
    showRegenerate: Boolean = true,
    liveSteps: List<ToolStep>? = null
) {
    val saved = remember(m.toolTrace) { ToolTrace.decode(m.toolTrace) }
    val steps = liveSteps ?: saved
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (reasoning.isNotBlank()) ReasoningBox(reasoning, streaming, text.isNotEmpty())
        if (steps.isNotEmpty()) ToolStepsBox(steps, streaming)
        if (text.isNotEmpty()) MarkdownText(text)
        if (streaming && text.isEmpty() && reasoning.isBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Menulis…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!streaming) {
            SourcesList(m.sourcesJson)
            MessageFooter(m, isLast && showRegenerate, busy, onRegenerate, onBookmark, onFork, onEdit, onSettings, onSpeak)
        }
    }
}

@Composable
private fun MessageFooter(
    m: MessageEntity,
    isLast: Boolean,
    busy: Boolean,
    onRegenerate: () -> Unit,
    onBookmark: () -> Unit,
    onFork: () -> Unit,
    onEdit: () -> Unit,
    onSettings: () -> Unit,
    onSpeak: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var more by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (m.status == "ERROR") {
            Surface(color = DangerBg, shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.Warning, null, tint = Danger, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(m.errorMessage ?: "Gagal", fontSize = 13.5.sp, color = Color(0xFF3F1410))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isLast && !busy) OutlinedButton(onClick = onRegenerate) { Text("Coba lagi") }
                        val msg = m.errorMessage.orEmpty()
                        if (msg.contains("API key") || msg.contains("Saldo")) OutlinedButton(onClick = onSettings) { Text("Pengaturan") }
                    }
                }
            }
        }
        if (m.status == "STOPPED") Text("Dihentikan", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { clipboard.setText(AnnotatedString(m.content)) }, Modifier.size(38.dp)) {
                Icon(Icons.Outlined.ContentCopy, "Salin jawaban", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isLast && !busy) IconButton(onClick = onRegenerate, Modifier.size(38.dp)) {
                Icon(Icons.Outlined.Refresh, "Ulangi jawaban", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onBookmark, Modifier.size(38.dp)) {
                if (m.bookmarked) Icon(Icons.Filled.Star, "Hapus dari tersimpan", Modifier.size(18.dp), tint = Warn)
                else Icon(Icons.Outlined.StarBorder, "Simpan jawaban", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (m.status != "ERROR" && m.content.isNotBlank()) IconButton(onClick = onFork, enabled = !busy, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Outlined.AccountTree, "Buat cabang dari sini", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { more = true }, Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.MoreHoriz, "Lainnya", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(
                        text = { Text("Bacakan") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.VolumeUp, null) },
                        onClick = { more = false; onSpeak() }
                    )
                    DropdownMenuItem(
                        text = { Text("Salin teks polos") },
                        onClick = {
                            more = false
                            clipboard.setText(AnnotatedString(m.content.replace(Regex("[*#`>]"), "")))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Edit jawaban") },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                        enabled = !busy && m.content.isNotBlank(),
                        onClick = { more = false; onEdit() }
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            val tokens = (m.promptTokens ?: 0) + (m.completionTokens ?: 0)
            if (tokens > 0) {
                val prefix = if (m.costEstimated) "~" else "≈"
                Text(
                    "${Cost.formatTokens(tokens.toLong())} tok · $prefix${Cost.format(m.costRupiah)}",
                    fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CompareGroup(
    items: List<MessageEntity>,
    s: ChatUiState,
    isLast: Boolean,
    onSelect: (MessageEntity) -> Unit,
    onRegenerate: () -> Unit,
    onBookmark: (MessageEntity) -> Unit,
    onFork: (MessageEntity) -> Unit,
    onEdit: (MessageEntity) -> Unit,
    onSettings: () -> Unit,
    onSpeak: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CompareArrows, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text("Bandingkan ${items.size} model · biaya ≈${items.size}×", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items.forEach { m ->
            val st = s.streams[m.id]
            val selected = m.isSelected
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.modelId ?: "", fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        if (selected) Text("Dipakai", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        else if (st == null && m.status == "DONE") TextButton(onClick = { onSelect(m) }) { Text("Pakai jawaban ini", fontSize = 12.5.sp) }
                    }
                    AssistantMessage(
                        m = m, text = st?.text ?: m.content, reasoning = st?.reasoning ?: m.reasoning.orEmpty(), liveSteps = st?.steps,
                        streaming = st != null, isLast = isLast && selected, busy = s.isStreaming,
                        onRegenerate = onRegenerate, onBookmark = { onBookmark(m) }, onFork = { onFork(m) },
                        onEdit = { onEdit(m) }, onSettings = onSettings, onSpeak = { onSpeak(m.content) }
                    )
                }
            }
        }
        Text("Hanya jawaban yang dipakai yang dikirim sebagai konteks pesan berikutnya.",
            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- Composer ----------------

@Composable
private fun Composer(
    text: String,
    onText: (String) -> Unit,
    state: ChatUiState,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPickFile: () -> Unit,
    onCamera: () -> Unit,
    onMic: () -> Unit,
    onRemovePending: (String) -> Unit,
    onToggleTool: (String) -> Unit,
    onCompare: () -> Unit
) {
    var attachMenu by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp)) {
        // Chip aktif: alat Kenari & mode bandingkan.
        val chips = buildList {
            if (state.isKenari) {
                if (state.toolWebSearch) add("Cari web" to "web_search")
                if (state.toolWebFetch) add("Baca link" to "web_fetch")
                if (state.toolXSearch) add("Cari di X" to "x_search")
                if (state.toolDatetime) add("Waktu sekarang" to "datetime")
            }
        }
        if (chips.isNotEmpty() || state.compareModelId != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chips.forEach { (label, key) -> ActiveChip(label) { onToggleTool(key) } }
                state.compareModelId?.let { ActiveChip("Bandingkan: $it · ≈2× biaya") { onCompare() } }
            }
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
                state.pending.forEach { p ->
                    val model = state.currentModel
                    val noVision = p.kind == "image" && model?.vision != true
                    val cost = Cost.rupiah(p.estTokens, 0, model)
                    val meta = when {
                        noVision -> "Model ini tidak bisa membaca gambar"
                        else -> buildString {
                            p.pageCount?.let { append("$it hal · ") }
                            append("≈${Cost.formatTokens(p.estTokens.toLong())} token")
                            cost?.let { append(" · ≈${Cost.format(it)}/pesan") }
                            p.warning?.let { append(" · $it") }
                        }
                    }
                    Box(Modifier.padding(bottom = 6.dp)) {
                        FileCard(p.fileName, p.kind, meta) {
                            IconButton(onClick = { onRemovePending(p.id) }) { Icon(Icons.Outlined.Close, "Hapus lampiran", Modifier.size(16.dp)) }
                        }
                    }
                }
                val overBudget = state.budget > 0 && state.pending.sumOf { it.estTokens } > state.budget
                if (overBudget) {
                    Surface(color = WarnBg, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        Text(
                            "Lampiran melebihi anggaran konteks (${Cost.formatTokens(state.budget.toLong())}). Isinya tetap dikirim penuh pada pesan ini; pertimbangkan memotong file atau menaikkan anggaran di Pengaturan.",
                            fontSize = 12.5.sp, color = Color(0xFF5A2A05), modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                TextField(
                    value = text,
                    onValueChange = onText,
                    placeholder = { Text(if (state.toolWebSearch && state.isKenari) "Tanya apa saja, AI bisa mencari di web…" else "Tulis pesan…") },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                    ),
                    maxLines = 6
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { attachMenu = true }, enabled = !state.isStreaming) {
                            if (state.attaching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Outlined.AttachFile, "Lampirkan")
                        }
                        DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                            DropdownMenuItem(text = { Text("File / dokumen") }, leadingIcon = { Icon(Icons.Outlined.Description, null) },
                                onClick = { attachMenu = false; onPickFile() })
                            DropdownMenuItem(text = { Text("Foto dari kamera") }, leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) },
                                onClick = { attachMenu = false; onCamera() })
                        }
                    }
                    IconButton(onClick = onMic, enabled = !state.isStreaming) { Icon(Icons.Outlined.Mic, "Input suara") }
                    Box {
                        IconButton(onClick = { toolsMenu = true }, enabled = !state.isStreaming) {
                            Icon(
                                if (state.activeTools > 0 && state.isKenari) Icons.Outlined.Language else Icons.Outlined.Tune,
                                "Alat & mode",
                                tint = if ((state.activeTools > 0 && state.isKenari) || state.compareModelId != null) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(expanded = toolsMenu, onDismissRequest = { toolsMenu = false }) {
                            if (state.isKenari) {
                                ToolItem("Cari web", "kenari:web_search", state.toolWebSearch) { onToggleTool("web_search") }
                                ToolItem("Baca isi link", "kenari:web_fetch", state.toolWebFetch) { onToggleTool("web_fetch") }
                                ToolItem("Cari di X", "kenari:x_search", state.toolXSearch) { onToggleTool("x_search") }
                                ToolItem("Waktu sekarang", "kenari:datetime", state.toolDatetime) { onToggleTool("datetime") }
                                HorizontalDivider()
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Cari web: tersedia saat penyedia Kenari aktif", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    leadingIcon = { Icon(Icons.Outlined.Language, null) },
                                    enabled = false, onClick = {}
                                )
                                HorizontalDivider()
                            }
                            DropdownMenuItem(
                                text = { Text(if (state.compareModelId != null) "Matikan Bandingkan" else "Bandingkan 2 model (≈2× biaya)") },
                                leadingIcon = { Icon(Icons.Outlined.CompareArrows, null) },
                                onClick = { toolsMenu = false; onCompare() }
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (state.isStreaming) {
                        IconButton(
                            onClick = onStop,
                            modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface)
                        ) { Icon(Icons.Filled.Stop, "Hentikan", tint = MaterialTheme.colorScheme.surface) }
                    } else {
                        val can = text.isNotBlank() || state.pending.isNotEmpty()
                        IconButton(
                            onClick = onSend, enabled = can,
                            modifier = Modifier.size(40.dp).clip(CircleShape)
                                .background(if (can) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                        ) { Icon(Icons.Filled.ArrowUpward, "Kirim", tint = Color.White) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolItem(label: String, code: String, checked: Boolean, onToggle: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text(label)
                Text(code, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
            }
        },
        leadingIcon = { Checkbox(checked = checked, onCheckedChange = { onToggle() }) },
        onClick = onToggle
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActiveChip(label: String, onRemove: () -> Unit) {
    Surface(onClick = onRemove, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Outlined.Close, "Matikan", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
private fun StatusStrip(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp)
    }
}

@Composable
private fun ProviderBanner(convProvider: String, convModel: String, active: String, activeModel: String, vm: ChatViewModel) {
    Surface(color = WarnBg, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Chat ini dibuat dengan $convProvider · $convModel. Penyedia aktif sekarang: $active.", fontSize = 13.sp, color = Color(0xFF3A1D04))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::activateConversationProvider) { Text("Aktifkan $convProvider", fontSize = 12.5.sp) }
                Button(onClick = vm::continueWithActiveProvider) { Text("Lanjut dengan $activeModel", fontSize = 12.5.sp, maxLines = 1) }
            }
        }
    }
}

// ---------------- Kondisi kosong ----------------

@Composable
private fun EmptyView(provider: String?, model: String?, isPriv: Boolean, isKenari: Boolean) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (isPriv) Icon(Icons.Outlined.Lock, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
        Text(if (isPriv) "Chat privat" else "Mau ngobrol soal apa?", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            if (isPriv) "Tidak tampil di riwayat dan isinya dienkripsi di HP. Pesan tetap dikirim ke penyedia."
            else "${provider ?: "Penyedia"} · ${model ?: "pilih model"}",
            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        if (isKenari && !isPriv) {
            Spacer(Modifier.height(6.dp))
            Text("Tips: aktifkan Cari web lewat tombol alat di kolom ketik.", fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun NoKeyView(onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("Hubungkan penyedia dulu", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tempel API key di Pengaturan › Penyedia. Untuk NusaGate, key dibuat di Console › API keys dan hanya tampil sekali.",
            fontSize = 14.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onSettings) { Text("Isi API key") }
    }
}

@Composable
private fun LockedView(onUnlock: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("Chat privat terkunci", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onUnlock) { Text("Buka dengan sidik jari / PIN") }
    }
}

// ---------------- Drawer riwayat ----------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryDrawer(
    container: AppContainer,
    currentId: String?,
    onNew: () -> Unit,
    onOpen: (String) -> Unit,
    onNavigate: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var folderFilter by remember { mutableStateOf<String?>(null) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    val convs by remember(query, folderFilter, tagFilter) { container.chats.observeNormal(query, folderFilter, tagFilter) }
        .collectAsState(initial = emptyList())
    val folders by remember { container.chats.observeFolders() }.collectAsState(initial = emptyList())
    val tags by remember { container.chats.observeTags() }.collectAsState(initial = emptyList())
    val monthCost by remember { container.chats.observeTotalCostSince(monthStartMillis()) }.collectAsState(initial = 0L)
    val scope = rememberCoroutineScope()
    var menuFor by remember { mutableStateOf<ConversationEntity?>(null) }
    var renameFor by remember { mutableStateOf<ConversationEntity?>(null) }
    var folderFor by remember { mutableStateOf<ConversationEntity?>(null) }
    var tagsFor by remember { mutableStateOf<ConversationEntity?>(null) }
    var manage by remember { mutableStateOf(false) }

    ModalDrawerSheet(Modifier.widthIn(max = 330.dp)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Obrolin", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Button(onClick = onNew) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Chat baru")
                }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text("Cari judul & isi pesan") },
                singleLine = true, shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterPill("Semua", folderFilter == null && tagFilter == null) { folderFilter = null; tagFilter = null }
                folders.forEach { f -> FilterPill(f.name, folderFilter == f.id) { folderFilter = if (folderFilter == f.id) null else f.id; tagFilter = null } }
                tags.forEach { t -> FilterPill("#${t.name}", tagFilter == t.id) { tagFilter = if (tagFilter == t.id) null else t.id; folderFilter = null } }
                FilterPill("Atur…", false) { manage = true }
            }
            LazyColumn(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                val groups = convs.groupBy { c -> if (c.pinned) "DISEMATKAN" else dayGroup(c.updatedAt) }
                if (convs.isEmpty()) item {
                    Text(if (query.isBlank() && folderFilter == null && tagFilter == null) "Belum ada percakapan." else "Tidak ada yang cocok.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
                groups.forEach { (label, list) ->
                    item(key = "h_$label") {
                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 4.dp))
                    }
                    items(list, key = { it.id }) { c ->
                        Box {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                                    .background(if (c.id == currentId) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                    .combinedClickable(onClick = { onOpen(c.id) }, onLongClick = { menuFor = c })
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (c.pinned) { Icon(Icons.Outlined.PushPin, null, Modifier.size(15.dp)); Spacer(Modifier.width(8.dp)) }
                                if (c.forkedFromConversationId != null) {
                                    Icon(Icons.Outlined.AccountTree, "Cabang", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, modifier = Modifier.weight(1f),
                                    fontWeight = if (c.id == currentId) FontWeight.SemiBold else FontWeight.Normal)
                                folders.firstOrNull { it.id == c.folderId }?.let {
                                    Icon(Icons.Outlined.Folder, it.name, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            DropdownMenu(expanded = menuFor?.id == c.id, onDismissRequest = { menuFor = null }) {
                                DropdownMenuItem(text = { Text(if (c.pinned) "Lepas sematan" else "Sematkan") }, onClick = {
                                    scope.launch { container.chats.updateConversation(c.copy(pinned = !c.pinned)) }; menuFor = null
                                })
                                DropdownMenuItem(text = { Text("Ganti nama") }, onClick = { renameFor = c; menuFor = null })
                                DropdownMenuItem(text = { Text("Pindahkan ke folder…") }, onClick = { folderFor = c; menuFor = null })
                                DropdownMenuItem(text = { Text("Atur tag…") }, onClick = { tagsFor = c; menuFor = null })
                                DropdownMenuItem(text = { Text("Pindahkan ke Privat") }, onClick = {
                                    container.vault.open()
                                    scope.launch { container.chats.setPrivate(c.id, true) }; menuFor = null
                                })
                                DropdownMenuItem(text = { Text("Hapus", color = Danger) }, onClick = {
                                    container.engine.stop(c.id)
                                    scope.launch { container.chats.deleteConversation(c.id) }
                                    if (c.id == currentId) onNew()
                                    menuFor = null
                                })
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            DrawerLink(Icons.Outlined.StarBorder, "Tersimpan") { onNavigate(Routes.SAVED) }
            DrawerLink(Icons.Outlined.Lock, "Chat privat") { onNavigate(Routes.PRIVATE) }
            DrawerLink(Icons.Outlined.BarChart, "Pemakaian", "≈${Cost.format(monthCost)} bln ini") { onNavigate(Routes.USAGE) }
            DrawerLink(Icons.Outlined.Settings, "Pengaturan") { onNavigate(Routes.SETTINGS) }
            Spacer(Modifier.height(8.dp))
        }
    }

    renameFor?.let { c ->
        TextDialog("Ganti nama", c.title, onDismiss = { renameFor = null }) { t ->
            scope.launch { container.chats.updateConversation(c.copy(title = t.ifBlank { c.title }, autoTitled = true)) }
            renameFor = null
        }
    }
    folderFor?.let { c ->
        FolderPickerDialog(container, c.folderId, onDismiss = { folderFor = null }) { fid ->
            scope.launch { container.chats.setFolder(c.id, fid) }; folderFor = null
        }
    }
    tagsFor?.let { c -> TagPickerDialog(container, c.id, onDismiss = { tagsFor = null }) }
    if (manage) ManageFoldersTagsDialog(container, onDismiss = { manage = false })
}

@Composable
private fun DrawerLink(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, trailing: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        trailing?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private fun monthStartMillis(): Long = Calendar.getInstance().apply {
    set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayGroup(t: Long): String {
    val today = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val day = 86_400_000L
    return when {
        t >= today -> "HARI INI"
        t >= today - day -> "KEMARIN"
        t >= today - 7 * day -> "7 HARI TERAKHIR"
        t >= today - 30 * day -> "30 HARI TERAKHIR"
        else -> "LEBIH LAMA"
    }
}
