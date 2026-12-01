package net.wp.client.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.wp.client.core.ChatRow
import net.wp.client.core.Core
import net.wp.client.core.Phase
import net.wp.client.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatsScreen(
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onSearch: (String) -> Unit,
) {
    val chats by Core.chats.collectAsStateWithLifecycle()
    val archived by Core.archived.collectAsStateWithLifecycle()
    val conn by Core.conn.collectAsStateWithLifecycle()
    val syncProgress by Core.syncProgress.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var actionChat by remember { mutableStateOf<ChatRow?>(null) }
    var showArchived by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(chats.size) {
        if (chats.isNotEmpty()) Core.prefetchAvatars()
    }

    val filtered = remember(chats, query) {
        if (query.isBlank()) chats
        else chats.filter {
            Core.chatName(it).contains(query, true) || it.lastText.contains(query, true)
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Compact header: title and status on one line, then the single search
        // box. Everything above the list is kept as short as possible.
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.wp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.width(8.dp))
            Text(
                when (conn.phase) {
                    Phase.ONLINE -> "bağlı"
                    Phase.OFFLINE -> "bağlantı yok"
                    else -> "bağlanıyor…"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (conn.phase == Phase.ONLINE) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onNew) { Icon(Icons.Default.Add, "Yeni sohbet") }
            IconButton(onClick = onSettings) { Icon(Icons.Default.MoreVert, "Ayarlar") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.ara)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Temizle") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        )

            if (archived.isNotEmpty()) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.arsivlenenler)) },
                    supportingContent = { Text("${archived.size} sohbet") },
                    leadingContent = { Icon(Icons.Default.Lock, null) },
                    modifier = Modifier.combinedClickable(
                        onClick = { showArchived = !showArchived },
                        onLongClick = {},
                    ),
                )
                if (showArchived) {
                    for (c in archived) {
                        ChatItem(c, onClick = { onOpen(c.jid) }, onLongClick = { actionChat = c }, indent = true)
                    }
                }
            }

            if (query.isNotBlank()) {
                ListItem(
                    headlineContent = { Text("Mesajlarda ara: \"$query\"") },
                    leadingContent = { Icon(Icons.Default.Search, null) },
                    modifier = Modifier.clickable { onSearch(query) },
                )
            }

            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            when {
                                syncProgress in 0..99 -> "Geçmiş senkronize ediliyor… %$syncProgress"
                                conn.phase == Phase.ONLINE -> "Sohbet yok. Yeni bir sohbet başlat."
                                conn.detail.isNotBlank() -> "Bağlantı hatası: ${conn.detail.take(80)}"
                                else -> "Bağlantı bekleniyor…"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(filtered, key = { it.jid }) { c ->
                        ChatItem(c, onClick = { onOpen(c.jid) }, onLongClick = { actionChat = c })
                    }
                }
            }
    }

    val target = actionChat
    if (target != null) {
        ModalBottomSheet(onDismissRequest = { actionChat = null }) {
            Column(Modifier.padding(bottom = 28.dp)) {
                Text(
                    Core.chatName(target),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ActionRow(if (target.pinned) "Sabitlemeyi kaldır" else "Sohbeti sabitle") {
                    Core.pin(target.jid, !target.pinned); actionChat = null
                }
                ActionRow(if (target.mutedUntil > System.currentTimeMillis()) "Sesi aç" else "Sessize al") {
                    Core.mute(target.jid, target.mutedUntil <= System.currentTimeMillis()); actionChat = null
                }
                ActionRow(if (target.archived) "Arşivden çıkar" else "Arşivle") {
                    Core.archive(target.jid, !target.archived); actionChat = null
                }
                ActionRow("Okunmadı olarak işaretle") {
                    Core.markUnread(target.jid); actionChat = null
                }
                ActionRow("Sohbeti sil", destructive = true) {
                    Core.clearChat(target.jid); actionChat = null
                }
            }
        }
    }
}

@Composable
fun ActionRow(label: String, destructive: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        modifier = Modifier
            .fillMaxWidth()
            .background(androidx.compose.ui.graphics.Color.Transparent)
            .height(52.dp)
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .combinedClickableSimple(onClick),
        color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.bodyLarge,
    )
}

fun Modifier.combinedClickableSimple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatItem(c: ChatRow, onClick: () -> Unit, onLongClick: () -> Unit, indent: Boolean = false) {
    val name = Core.chatName(c)
    val muted = c.mutedUntil > System.currentTimeMillis()
    Surface(
        color = if (c.unread > 0) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = if (indent) 24.dp else 12.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(c.jid, name, c.avatarPath, 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (c.pinned) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Star, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (c.lastFromMe) {
                        Text(stringResource(R.string.sen), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        c.lastText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    fmtChatTime(c.lastTS),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (c.unread > 0) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (muted) Icon(Icons.Default.Lock, "sessiz", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.unread > 0) {
                        Spacer(Modifier.width(4.dp))
                        Badge { Text(if (c.unread > 99) "99+" else c.unread.toString()) }
                    }
                }
            }
        }
    }
}
