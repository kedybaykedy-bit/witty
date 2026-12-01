package net.wp.client.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.wp.client.core.Core
import net.wp.client.core.MsgRow
import net.wp.client.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusScreen() {
    val statuses by Core.statuses.collectAsStateWithLifecycle()
    val conn by Core.conn.collectAsStateWithLifecycle()
    var showPost by remember { mutableStateOf(false) }
    var viewerGroup by remember { mutableStateOf<String?>(null) }

    val mine = statuses.filter { it.fromMe }
    val others = statuses.filter { !it.fromMe }
    val bySender = others.groupBy { it.sender }.toList().sortedByDescending { it.second.maxOf { s -> s.ts } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            Core.postStatusMedia(uri, "image", "") { ok, err ->
                if (!ok) net.wp.client.core.Notifier.toast(Core.app, "Durum gönderilemedi: $err")
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.durum)) }) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            ListRow(
                title = "Durumum",
                subtitle = if (mine.isEmpty()) "Durum güncellemesi ekle" else "${mine.size} güncelleme",
                leading = {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Avatar(Core.ownJid(), Core.conn.value.ownName.ifBlank { "Ben" }, null, 48.dp)
                        Box(
                            Modifier.size(20.dp).align(Alignment.BottomEnd).background(MaterialTheme.colorScheme.primary, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Default.Add, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                    }
                },
                onClick = { showPost = true },
            )

            Text(
                "Güncellemeler",
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )

            if (bySender.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Henüz durum güncellemesi yok.\nKişilerin durumları burada görünür.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(bySender, key = { it.first }) { (sender, list) ->
                        val latest = list.maxByOrNull { it.ts }!!
                        ListRow(
                            title = Core.resolveName(sender),
                            subtitle = fmtChatTime(latest.ts),
                            leading = {
                                Avatar(sender, Core.resolveName(sender), Core.db.contact(sender)?.avatarPath, 48.dp)
                            },
                            onClick = { viewerGroup = sender },
                        )
                    }
                }
            }
        }
    }

    if (showPost) {
        AlertDialog(
            onDismissRequest = { showPost = false },
            title = { Text(stringResource(R.string.durum_ekle)) },
            text = {
                Column {
                    var text by remember { mutableStateOf("") }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.metin_durumu)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = {
                        Core.postStatusText(text) { ok, err ->
                            if (!ok) net.wp.client.core.Notifier.toast(Core.app, "Gönderilemedi: $err")
                        }
                        showPost = false
                    }) { Text(stringResource(R.string.metin_olarak_paylas)) }
                    TextButton(onClick = { showPost = false; picker.launch("image/*") }) {
                        Text(stringResource(R.string.fotograf_sec))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPost = false }) { Text(stringResource(R.string.kapat)) } },
        )
    }

    viewerGroup?.let { sender ->
        val list = statuses.filter { it.sender == sender }.sortedBy { it.ts }
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { viewerGroup = null },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            StatusViewer(list, onClose = { viewerGroup = null })
        }
    }
}

@Composable
private fun StatusViewer(list: List<MsgRow>, onClose: () -> Unit) {
    var index by remember { mutableStateOf(0) }
    if (list.isEmpty()) { onClose(); return }
    val cur = list[index.coerceIn(0, list.size - 1)]
    val media = cur.payload.optJSONObject("media")
    val path = cur.mediaPath

    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)
            .clickable {
                Core.markStatusSeen(cur.id)
                if (index + 1 < list.size) index++ else onClose()
            },
    ) {
        if (path != null) {
            val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(
                null, path
            ) { value = loadBitmap(path, 1600) }
            bmp?.let {
                androidx.compose.foundation.Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
            }
        }
        if (path == null && media != null) {
            androidx.compose.material3.Surface(
                color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.align(Alignment.Center),
            ) {
                androidx.compose.material3.TextButton(onClick = { Core.download(cur) }) {
                    androidx.compose.material3.Text(stringResource(R.string.durumu_indir))
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in list.indices) {
                    Box(
                        Modifier.weight(1f).height(3.dp).background(
                            if (i <= index) androidx.compose.ui.graphics.Color.White
                            else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.35f)
                        )
                    )
                }
            }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(cur.sender, Core.resolveName(cur.sender), null, 36.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    Core.resolveName(cur.sender),
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    fmtChatTime(cur.ts),
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Spacer(Modifier.weight(1f))
            val text = cur.text.ifBlank { cur.caption }
            if (text.isNotBlank()) {
                androidx.compose.material3.Surface(
                    color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f),
                ) {
                    Text(
                        text,
                        Modifier.fillMaxWidth().padding(12.dp),
                        color = androidx.compose.ui.graphics.Color.White,
                    )
                }
            }
            TextButton(onClick = onClose) { Text(stringResource(R.string.kapat_2)) }
        }
    }
}

@Composable
fun ListRow(
    title: String,
    subtitle: String,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
