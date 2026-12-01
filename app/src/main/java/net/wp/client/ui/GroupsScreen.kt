package net.wp.client.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.wp.client.core.Core
import org.json.JSONObject
import net.wp.client.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(onOpen: (String) -> Unit) {
    val groups by Core.groups.collectAsStateWithLifecycle()

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.gruplar)) }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (groups.isEmpty()) {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.grup_yok), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Sohbetler sekmesinden yeni grup oluşturabilirsin.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(groups, key = { it.optString("jid") }) { g ->
                        val jid = g.optString("jid")
                        val name = g.optString("name").ifBlank { "Grup" }
                        ListRow(
                            title = name,
                            subtitle = listOfNotNull(
                                g.optInt("count").takeIf { it > 0 }?.let { "$it üye" },
                                g.optString("topic").takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            leading = { Avatar(jid, name, Core.db.chat(jid)?.avatarPath, 48.dp) },
                            onClick = { onOpen(jid) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoScreen(jid: String, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val groups by Core.groups.collectAsStateWithLifecycle()
    val g: JSONObject? = remember(groups, jid) { Core.db.group(jid) }
    var rename by remember { mutableStateOf(false) }
    var addMember by remember { mutableStateOf(false) }
    val contacts by Core.contacts.collectAsStateWithLifecycle()
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) Core.setGroupPhoto(jid, uri)
    }
    var newName by remember { mutableStateOf("") }
    var newMember by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }

    LaunchedEffect(jid) { Core.refreshGroup(jid) }

    val name = g?.optString("name").orEmpty().ifBlank { "Grup" }
    val count = g?.optInt("count") ?: 0
    val participants = g?.optJSONArray("participants")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.grup_bilgisi)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Avatar(jid, name, Core.db.chat(jid)?.avatarPath, 96.dp)
                        Box(
                            Modifier
                                .size(96.dp)
                                .clickable { photoPicker.launch("image/*") },
                        )
                    }
                    TextButton(onClick = { photoPicker.launch("image/*") }) { Text(stringResource(R.string.fotografi_degistir)) }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = MaterialTheme.typography.headlineSmall)
                        IconButton(onClick = { newName = name; rename = true }) {
                            Icon(Icons.Default.Edit, "Yeniden adlandır")
                        }
                    }
                    Text("$count üye", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val topic = g?.optString("topic").orEmpty()
                    if (topic.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(topic, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        TextButton(onClick = { onOpenChat(jid) }) { Text(stringResource(R.string.sohbete_git)) }
                        TextButton(onClick = { Core.groupInviteLink(jid) { invite = it } }) {
                            Text(stringResource(R.string.davet_linkini_al))
                        }
                        if (invite.isNotBlank()) {
                            Text(invite, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { addMember = true }) { Text(stringResource(R.string.uye_ekle)) }
                        TextButton(onClick = { Core.leaveGroup(jid); onBack() }) {
                            Text(stringResource(R.string.gruptan_ayril), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            item {
                Text(
                    "Üyeler",
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (participants == null) {
                item {
                    Text(
                        "Üye listesi yükleniyor…",
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            } else {
                items(participants.length()) { i ->
                    val p = participants.optJSONObject(i) ?: return@items
                    val pj = p.optString("jid")
                    val pn = if (p.optString("displayName").isNotBlank()) p.optString("displayName")
                    else Core.resolveName(pj)
                    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable {
                        onOpenChat(pj)
                    }) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(pj, pn, Core.db.contact(pj)?.avatarPath, 40.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (p.optBoolean("isSuperAdmin")) {
                                    Text(stringResource(R.string.kurucu), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                } else if (p.optBoolean("isAdmin")) {
                                    Text(stringResource(R.string.yonetici), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            IconButton(onClick = { Core.groupRemove(jid, pj) }) {
                                Text(stringResource(R.string.cikar), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (rename) {
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text(stringResource(R.string.grup_adi)) },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { Core.setGroupName(jid, newName); rename = false }) { Text(stringResource(R.string.kaydet)) }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text(stringResource(R.string.i_ptal_4)) } },
        )
    }
    if (addMember) {
        val selected = remember { mutableStateOf<Set<String>>(emptySet()) }
        AlertDialog(
            onDismissRequest = { addMember = false },
            title = { Text(stringResource(R.string.uye_ekle_2)) },
            text = {
                if (contacts.isEmpty()) {
                    Text(
                        "Kişi listesi henüz senkronize edilmedi.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(contacts, key = { it.jid }) { c ->
                            val on = selected.value.contains(c.jid)
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    selected.value =
                                        if (on) selected.value - c.jid else selected.value + c.jid
                                }.padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = on, onCheckedChange = null)
                                Avatar(c.jid, c.display, c.avatarPath, 34.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(c.display, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selected.value.isNotEmpty(),
                    onClick = {
                        Core.groupAdd(jid, selected.value.joinToString(","))
                        addMember = false
                    },
                ) { Text("Ekle (${selected.value.size})") }
            },
            dismissButton = { TextButton(onClick = { addMember = false }) { Text(stringResource(R.string.i_ptal_5)) } },
        )
    }
}
