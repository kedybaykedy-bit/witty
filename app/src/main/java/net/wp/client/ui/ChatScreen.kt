package net.wp.client.ui

import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import net.wp.client.R
import net.wp.client.core.ChatRow
import net.wp.client.core.ContactRow
import net.wp.client.core.Core
import net.wp.client.core.MsgRow
import net.wp.client.core.TypingInfo
import org.json.JSONObject
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    chatJid: String,
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit,
    onOpenContact: (String) -> Unit,
) {
    val messages by Core.openMessages.collectAsStateWithLifecycle()
    val chats by Core.chats.collectAsStateWithLifecycle()
    val contacts by Core.contacts.collectAsStateWithLifecycle()
    val typing by Core.typing.collectAsStateWithLifecycle()
    val conn by Core.conn.collectAsStateWithLifecycle()

    val chat = remember(chats, chatJid) { Core.db.chat(chatJid) }
    val contact = remember(contacts, chatJid) { contacts.firstOrNull { it.jid == chatJid } }
    val name = chat?.let { Core.chatName(it) } ?: Core.resolveName(chatJid)
    val isGroup = chat?.kind == "group"

    // Messages and day separators in one keyed list, so prepending an older
    // page keeps the message the user is looking at in place.
    val rows = remember(messages) {
        buildList<Any>(messages.size + 16) {
            var lastDay = ""
            for (m in messages) {
                val day = fmtDayHeader(m.ts)
                if (day != lastDay) {
                    lastDay = day
                    add(day)
                }
                add(m)
            }
        }
    }

    var text by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<MsgRow?>(null) }
    var editing by remember { mutableStateOf<MsgRow?>(null) }
    var actionTarget by remember { mutableStateOf<MsgRow?>(null) }
    var viewer by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showAttach by remember { mutableStateOf(false) }
    var showPoll by remember { mutableStateOf(false) }
    var forwardTarget by remember { mutableStateOf<MsgRow?>(null) }
    var emojiTarget by remember { mutableStateOf<MsgRow?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var searching by remember(chatJid) { mutableStateOf(false) }
    var searchQuery by remember(chatJid) { mutableStateOf("") }
    var hitIndex by remember(chatJid) { mutableIntStateOf(0) }
    var wallpaperPicker by remember { mutableStateOf(false) }
    val wallpaperRev by Core.wallpaperRev.collectAsStateWithLifecycle()
    val wallpaper = remember(chatJid, wallpaperRev) { Core.chatWallpaper(chatJid) }
    val wallpaperImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) Core.setChatWallpaperFromUri(chatJid, uri)
    }
    val quickReactions by Core.quickReactions.collectAsStateWithLifecycle()
    var recording by remember { mutableStateOf(false) }
    val recorder = remember { Recorder() }
    val scope = rememberCoroutineScope()

    val listState = rememberLazyListState()
    var lastCount by remember(chatJid) { mutableIntStateOf(0) }
    var lastId by remember(chatJid) { mutableStateOf<String?>(null) }
    var nearBottom by remember(chatJid) { mutableStateOf(true) }
    var loadingOlder by remember(chatJid) { mutableStateOf(false) }
    var exhausted by remember(chatJid) { mutableStateOf(false) }
    var ready by remember(chatJid) { mutableStateOf(false) }
    var pendingJump by remember(chatJid) { mutableStateOf<String?>(null) }

    LaunchedEffect(chatJid) {
        Core.openChatWith(chatJid)
        Core.refreshGroup(chatJid)
        // Restore an unsent draft left over from the previous visit.
        if (text.isEmpty()) {
            val saved = runCatching { Core.db.draft(chatJid) }.getOrDefault("")
            if (saved.isNotBlank()) text = saved
        }
    }
    DisposableEffect(chatJid) {
        onDispose {
            runCatching { Core.db.setDraft(chatJid, text) }
            Core.closeChat()
        }
    }

    // Track whether the newest message is on screen: only then should a new
    // incoming message pull the list down.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastVisible -> nearBottom = lastVisible >= lastCount - 2 }
    }

    LaunchedEffect(messages.size, chatJid) {
        val n = messages.size
        if (n == 0) return@LaunchedEffect
        if (pendingJump != null) {
            lastCount = n
            lastId = messages.lastOrNull()?.id
            return@LaunchedEffect
        }
        val tail = messages.lastOrNull()
        when {
            // First paint after opening a chat: land on the newest message
            // instantly instead of animating from the top.
            lastId == null -> {
                listState.scrollToItem(n - 1)
                ready = true
            }
            // A new message arrived at the end (not an older page being
            // prepended) and the user is reading the latest part of the chat.
            tail != null && tail.id != lastId && (tail.fromMe || nearBottom) ->
                listState.animateScrollToItem(n - 1)
        }
        lastCount = n
        lastId = tail?.id
    }

    // Search runs on the database, so matches that are not loaded yet are found
    // too; jumping loads a window around the hit.
    val hits = remember(searchQuery, chatJid) {
        if (searchQuery.isBlank()) emptyList() else Core.searchInChat(chatJid, searchQuery)
    }
    LaunchedEffect(hits, hitIndex) {
        val hit = hits.getOrNull(hitIndex.coerceIn(0, (hits.size - 1).coerceAtLeast(0))) ?: return@LaunchedEffect
        if (messages.none { it.id == hit.id }) {
            Core.jumpTo(hit)
        }
        pendingJump = hit.id
    }
    LaunchedEffect(pendingJump, rows) {
        val id = pendingJump ?: return@LaunchedEffect
        val idx = rows.indexOfFirst { it is MsgRow && it.id == id }
        if (idx >= 0) {
            listState.scrollToItem(idx)
            pendingJump = null
        }
    }

    // Media arrives after the first paint and makes its bubble taller. Keep the
    // newest message in view when the user is already reading the bottom.
    LaunchedEffect(messages) {
        if (pendingJump != null) return@LaunchedEffect
        if (nearBottom && messages.isNotEmpty()) {
            listState.scrollToItem(messages.size - 1)
        }
    }

    // Reaching the top pulls in the previous page.
    val liveMessages by rememberUpdatedState(messages)
    LaunchedEffect(listState, chatJid) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { first ->
                if (first <= 1 && !loadingOlder && !exhausted && liveMessages.isNotEmpty()) {
                    loadingOlder = true
                    val more = runCatching { Core.loadOlder() }.getOrDefault(false)
                    if (!more) exhausted = true
                    delay(200)
                    loadingOlder = false
                }
            }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) Core.sendMediaUri(chatJid, uri, "image", replyTo = replyTo?.id)
        replyTo = null
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) Core.sendMediaUri(chatJid, uri, "video", replyTo = replyTo?.id)
        replyTo = null
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) Core.sendMediaUri(chatJid, uri, "document", replyTo = replyTo?.id)
        replyTo = null
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching {
                recorder.start(File(Core.cacheDir, "voice_${System.currentTimeMillis()}.m4a"))
                recording = true
            }.onFailure { net.wp.client.core.Notifier.toast(Core.app, "Kayıt başlatılamadı") }
        } else {
            net.wp.client.core.Notifier.toast(Core.app, "Mikrofon izni gerekli")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable {
                            if (isGroup) onOpenGroup(chatJid) else onOpenContact(chatJid)
                        },
                    ) {
                        Avatar(chatJid, name, chat?.avatarPath, 38.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                subtitle(chatJid, isGroup, contact, typing, conn.phase.name),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (typing[chatJid] != null) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Menü") }
                    androidx.compose.material3.DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(stringResource(R.string.sohbette_ara)) },
                            onClick = { menuOpen = false; searching = true },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(stringResource(R.string.duvar_kagidi)) },
                            onClick = { menuOpen = false; wallpaperPicker = true },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (isGroup) "Grup bilgisi" else "Kişi bilgisi") },
                            onClick = {
                                menuOpen = false
                                if (isGroup) onOpenGroup(chatJid) else onOpenContact(chatJid)
                            },
                        )
                        val muted = (chat?.mutedUntil ?: 0) > System.currentTimeMillis()
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (muted) "Sesi aç" else "Sessize al") },
                            onClick = { menuOpen = false; Core.mute(chatJid, !muted) },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (chat?.pinned == true) "Sabitlemeyi kaldır" else "Sabitle") },
                            onClick = { menuOpen = false; Core.pin(chatJid, chat?.pinned != true) },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(stringResource(R.string.sohbeti_temizle), color = MaterialTheme.colorScheme.error) },
                            onClick = { menuOpen = false; Core.clearChat(chatJid); onBack() },
                        )
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            if (searching) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it; hitIndex = 0 },
                        placeholder = { Text(stringResource(R.string.sohbette_ara_2)) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (hits.isEmpty()) "0" else "${hitIndex + 1}/${hits.size}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    IconButton(
                        onClick = { hitIndex = (hitIndex - 1 + hits.size) % hits.size },
                        enabled = hits.isNotEmpty(),
                    ) { Icon(Icons.Default.KeyboardArrowUp, "Önceki") }
                    IconButton(
                        onClick = { hitIndex = (hitIndex + 1) % hits.size },
                        enabled = hits.isNotEmpty(),
                    ) { Icon(Icons.Default.KeyboardArrowDown, "Sonraki") }
                    IconButton(onClick = { searching = false; searchQuery = "" }) {
                        Icon(Icons.Default.Close, "Kapat")
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                WallpaperBackground(wallpaper)
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.Bottom,
                    // Hidden for the first frame so the list never flashes its
                    // top before jumping to the newest message.
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer { alpha = if (ready || messages.isEmpty()) 1f else 0f },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                ) {
                items(rows, key = { item ->
                    when (item) {
                        is MsgRow -> item.id
                        else -> "day:$item"
                    }
                }) { item ->
                    when (item) {
                        is MsgRow -> MessageRow(
                            m = item,
                            isGroup = isGroup,
                            highlight = if (searching) searchQuery else "",
                            onLongPress = { actionTarget = item },
                            onOpenMedia = { path, kind -> viewer = path to kind },
                        )
                        else -> DayDivider(item as String)
                    }
                }
                }
            }

            if (replyTo != null || editing != null) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (editing != null) "Düzenleniyor" else "Yanıtlanıyor: ${Core.resolveName(replyTo?.sender ?: "")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                replyTo?.let { Core.previewOf(it) } ?: editing?.text.orEmpty(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        IconButton(onClick = { replyTo = null; editing = null }) { Icon(Icons.Default.Close, "İptal") }
                    }
                }
            }

            if (recording) {
                Surface(color = MaterialTheme.colorScheme.errorContainer) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.kayit_yapiliyor), Modifier.weight(1f))
                        TextButton(onClick = {
                            val f = recorder.stop()
                            recording = false
                            if (f != null) Core.sendMediaUri(chatJid, Uri.fromFile(f), "voice")
                        }) { Text(stringResource(R.string.gonder)) }
                        TextButton(onClick = { recorder.cancel(); recording = false }) { Text(stringResource(R.string.i_ptal)) }
                    }
                }
            }

            InputBar(
                text = text,
                onText = { text = it; Core.setTyping(chatJid, it.isNotEmpty()) },
                onSend = {
                    if (editing != null) {
                        Core.editMessage(editing!!, text)
                        editing = null
                    } else {
                        Core.sendText(chatJid, text, replyTo?.id, replyTo?.sender)
                    }
                    text = ""
                    Core.setTyping(chatJid, false)
                    replyTo = null
                },
                onAttach = { showAttach = true },
                onMic = { micPermission.launch(android.Manifest.permission.RECORD_AUDIO) },
            )
        }
    }

    if (showAttach) {
        ModalBottomSheet(onDismissRequest = { showAttach = false }) {
            Column(Modifier.padding(bottom = 24.dp)) {
                ActionRow("Fotoğraf") { showAttach = false; imagePicker.launch("image/*") }
                ActionRow("Video") { showAttach = false; videoPicker.launch("video/*") }
                ActionRow("Belge") { showAttach = false; filePicker.launch("*/*") }
                ActionRow("Anket oluştur") { showAttach = false; showPoll = true }
            }
        }
    }

    if (showPoll) {
        var question by remember { mutableStateOf("") }
        var options by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showPoll = false },
            title = { Text(stringResource(R.string.anket_olustur)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it },
                        label = { Text(stringResource(R.string.soru)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = options,
                        onValueChange = { options = it },
                        label = { Text(stringResource(R.string.secenekler_her_satira_bir_tane)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    Core.sendPoll(chatJid, question, options, multi = false)
                    showPoll = false
                }) { Text(stringResource(R.string.gonder_2)) }
            },
            dismissButton = { TextButton(onClick = { showPoll = false }) { Text(stringResource(R.string.i_ptal_2)) } },
        )
    }

    val target = actionTarget
    if (target != null) {
        ModalBottomSheet(onDismissRequest = { actionTarget = null }) {
            Column(Modifier.padding(bottom = 28.dp)) {
                QuickReactionRow(
                    quick = quickReactions,
                    onPick = { emoji -> Core.react(target, emoji); actionTarget = null },
                    onMore = { emojiTarget = target; actionTarget = null },
                )
                ActionRow("Yanıtla") { replyTo = target; actionTarget = null }
                if (target.kind == "text" && target.fromMe) {
                    ActionRow("Düzenle") { editing = target; text = target.text; actionTarget = null }
                }
                if (target.kind == "text") {
                    ActionRow("Kopyala") {
                        val cm = Core.app.getSystemService(android.content.ClipboardManager::class.java)
                        cm.setPrimaryClip(android.content.ClipData.newPlainText(Core.app.getString(R.string.msg), target.text))
                        actionTarget = null
                    }
                }
                if (target.fromMe) {
                    ActionRow("Herkes için sil", destructive = true) { Core.revoke(target); actionTarget = null }
                }
                ActionRow("İlet") { forwardTarget = target; actionTarget = null }
                ActionRow("Sadece bende sil", destructive = true) { Core.deleteLocal(target); actionTarget = null }
            }
        }
    }

    if (wallpaperPicker) {
        WallpaperPicker(
            current = wallpaper,
            onPickColor = { hex -> Core.setChatWallpaper(chatJid, hex) },
            onPickImage = { wallpaperPicker = false; wallpaperImagePicker.launch("image/*") },
            onReset = { Core.setChatWallpaper(chatJid, "") },
            onDismiss = { wallpaperPicker = false },
        )
    }

    emojiTarget?.let { src ->
        EmojiPicker(
            quick = quickReactions,
            onReact = { emoji -> Core.react(src, emoji); emojiTarget = null },
            onSetQuick = { index, emoji -> Core.setQuickReaction(index, emoji) },
            onResetQuick = { Core.resetQuickReactions() },
            onDismiss = { emojiTarget = null },
        )
    }

    forwardTarget?.let { src ->
        ForwardDialog(
            source = src,
            onDismiss = { forwardTarget = null },
            onPick = { targets -> Core.forward(src, targets); forwardTarget = null },
        )
    }

    viewer?.let { (path, kind) ->
        MediaViewer(path = path, kind = kind, onClose = { viewer = null })
    }
}

private fun subtitle(
    chatJid: String,
    isGroup: Boolean,
    contact: ContactRow?,
    typing: Map<String, TypingInfo>,
    phase: String,
): String {
    val t = typing[chatJid]
    if (t != null) return "yazıyor…"
    if (isGroup) {
        val g = Core.db.group(chatJid)
        val count = g?.optInt("count") ?: 0
        return if (count > 0) "$count üye" else "grup"
    }
    return when {
        contact == null -> if (phase == "ONLINE") "" else "bağlantı yok"
        else -> fmtLastSeen(contact.online, contact.lastSeen)
    }
}

@Composable
private fun ForwardDialog(
    source: MsgRow,
    onDismiss: () -> Unit,
    onPick: (List<String>) -> Unit,
) {
    val chats by Core.chats.collectAsStateWithLifecycle()
    val selected = remember { mutableStateOf<Set<String>>(emptySet()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.i_let)) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.heightIn(max = 380.dp),
            ) {
                items(chats.size) { i ->
                    val c = chats[i]
                    val on = selected.value.contains(c.jid)
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                selected.value = if (on) selected.value - c.jid else selected.value + c.jid
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(c.jid, Core.chatName(c), c.avatarPath, 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            Core.chatName(c),
                            Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(if (on) "✓" else "", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected.value.isNotEmpty(),
                onClick = { onPick(selected.value.toList()) },
            ) { Text("Gönder (${selected.value.size})") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.i_ptal_3)) } },
    )
}

@Composable
private fun DayDivider(day: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                day,
                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun InputBar(
    text: String,
    onText: (String) -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit,
    onMic: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            IconButton(onClick = onAttach) { Icon(Icons.Default.Add, "Ekle") }
            OutlinedTextField(
                value = text,
                onValueChange = onText,
                modifier = Modifier.weight(1f).heightIn(max = 140.dp),
                placeholder = { Text(stringResource(R.string.mesaj)) },
                shape = RoundedCornerShape(22.dp),
                maxLines = 6,
            )
            if (text.isBlank()) {
                IconButton(onClick = onMic) {
                    Icon(
                        painterResource(R.drawable.ic_mic),
                        contentDescription = stringResource(R.string.sesli_mesaj),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                IconButton(onClick = onSend) { Icon(Icons.Default.Send, "Gönder", tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}

class Recorder {
    private var recorder: android.media.MediaRecorder? = null
    private var file: File? = null

    fun start(out: File) {
        val r = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S)
            android.media.MediaRecorder(Core.app) else @Suppress("DEPRECATION") android.media.MediaRecorder()
        r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
        r.setAudioSamplingRate(44100)
        r.setAudioEncodingBitRate(64000)
        r.setOutputFile(out.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        file = out
    }

    fun stop(): File? {
        val r = recorder ?: return null
        runCatching { r.stop() }
        r.release()
        recorder = null
        return file
    }

    fun cancel() {
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
        file?.delete()
    }
}

@Composable
fun VoicePlayer(path: String, seconds: Int) {
    val player = remember(path) {
        runCatching { MediaPlayer().apply { setDataSource(path); prepare() } }.getOrNull()
    }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableIntStateOf(0) }
    var totalMs by remember { mutableIntStateOf(player?.duration ?: (seconds * 1000)) }

    DisposableEffect(player) {
        onDispose { runCatching { player?.release() } }
    }
    LaunchedEffect(playing, player) {
        while (playing) {
            position = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
            kotlinx.coroutines.delay(200)
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.widthIn(min = 200.dp),
    ) {
        IconButton(onClick = {
            runCatching {
                if (player == null) return@runCatching
                if (playing) {
                    player.pause()
                    playing = false
                } else {
                    if (position >= totalMs - 250) player.seekTo(0)
                    player.start()
                    playing = true
                    if (player.duration > 0) totalMs = player.duration
                }
            }
        }) {
            if (playing) {
                Icon(painterResource(R.drawable.ic_pause), "Durdur")
            } else {
                Icon(Icons.Default.PlayArrow, "Oynat")
            }
        }
        androidx.compose.material3.Slider(
            value = position.toFloat().coerceIn(0f, totalMs.toFloat().coerceAtLeast(1f)),
            onValueChange = { v ->
                position = v.toInt()
                runCatching { player?.seekTo(v.toInt()) }
            },
            valueRange = 0f..totalMs.toFloat().coerceAtLeast(1f),
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
        )
        Text(
            fmtDuration((totalMs - position) / 1000),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
