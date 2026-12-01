package net.wp.client.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.wp.client.core.Core
import net.wp.client.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewChatScreen(onBack: () -> Unit, onOpen: (String) -> Unit, onCreateGroup: () -> Unit) {
    val contacts by Core.contacts.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var phoneDialog by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf("") }

    val filtered = remember(contacts, query) {
        if (query.isBlank()) contacts
        else contacts.filter { it.display.contains(query, true) || it.phone.contains(query) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.yeni_sohbet)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") } },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.kisi_ara)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCreateGroup, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.yeni_grup)) }
                Button(onClick = { phoneDialog = true }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.numara_ile)) }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(filtered, key = { it.jid }) { c ->
                    ListRow(
                        title = c.display,
                        subtitle = if (c.about.isNotBlank()) c.about else c.phone,
                        leading = { Avatar(c.jid, c.display, c.avatarPath, 44.dp) },
                        onClick = { onOpen(c.jid) },
                    )
                }
            }
        }
    }

    if (phoneDialog) {
        AlertDialog(
            onDismissRequest = { phoneDialog = false },
            title = { Text(stringResource(R.string.numara_ile_sohbet)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = { Text(stringResource(R.string.s_905551112233)) },
                        singleLine = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Numaranın WhatsApp'ta kayıtlı olması gerekir.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cleaned = phone.filter { it.isDigit() || it == '+' }
                    Core.checkPhone(listOf(cleaned)) { jids ->
                        if (jids.isNotEmpty()) {
                            onOpen(jids.first())
                        } else {
                            net.wp.client.core.Notifier.toast(Core.app, "Bu numara WhatsApp'ta bulunamadı")
                        }
                    }
                    phoneDialog = false
                }) { Text(stringResource(R.string.ac)) }
            },
            dismissButton = { TextButton(onClick = { phoneDialog = false }) { Text(stringResource(R.string.i_ptal_6)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewGroupScreen(onBack: () -> Unit, onDone: (String) -> Unit) {
    val contacts by Core.contacts.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    val selected = remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.yeni_grup_2)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") } },
                actions = {
                    TextButton(
                        enabled = name.isNotBlank() && selected.value.isNotEmpty() && !busy,
                        onClick = {
                            busy = true
                            Core.createGroup(name, selected.value.joinToString(",")) { ok, result ->
                                busy = false
                                if (ok && result.isNotEmpty()) onDone(result)
                                else net.wp.client.core.Notifier.toast(Core.app, "Grup kurulamadı: $result")
                            }
                        },
                    ) { Text(stringResource(R.string.olustur)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.grup_adi_2)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            Text(
                "Üyeler (${selected.value.size})",
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            LazyColumn(Modifier.fillMaxSize()) {
                items(contacts, key = { it.jid }) { c ->
                    val isSel = selected.value.contains(c.jid)
                    ListRow(
                        title = c.display,
                        subtitle = c.phone,
                        leading = { Avatar(c.jid, c.display, c.avatarPath, 44.dp) },
                        onClick = {
                            selected.value = if (isSel) selected.value - c.jid else selected.value + c.jid
                        },
                    )
                }
            }
        }
    }
}
