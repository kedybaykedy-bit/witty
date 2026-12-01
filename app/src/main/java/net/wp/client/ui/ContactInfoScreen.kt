package net.wp.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.wp.client.core.Core
import net.wp.client.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactInfoScreen(jid: String, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val contacts by Core.contacts.collectAsStateWithLifecycle()
    val chats by Core.chats.collectAsStateWithLifecycle()
    val contact = remember(contacts, jid) { contacts.firstOrNull { it.jid == jid } }
    val chat = remember(chats, jid) { Core.db.chat(jid) }
    val name = chat?.let { Core.chatName(it) } ?: contact?.display ?: Core.resolveName(jid)
    val phone = contact?.phone?.takeIf { it.isNotBlank() } ?: jid.substringBefore('@')

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.kisi_bilgisi)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(jid, name, chat?.avatarPath ?: contact?.avatarPath, 110.dp)
                Spacer(Modifier.height(12.dp))
                Text(name, style = MaterialTheme.typography.headlineSmall)
                if (phone.all { it.isDigit() }) {
                    Text(
                        "+$phone",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            InfoCard("Hakkımda", contact?.about?.ifBlank { "—" } ?: "—")
            val seen = when {
                contact == null -> "bilinmiyor"
                contact.online -> "çevrimiçi"
                contact.lastSeen > 0 -> fmtLastSeen(false, contact.lastSeen)
                else -> "bilinmiyor"
            }
            InfoCard("Son görülme", seen)

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { onOpenChat(jid) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.mesaj_gonder))
                        }
                        OutlinedButton(
                            onClick = { Core.pin(jid, chat?.pinned != true) },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (chat?.pinned == true) "Sabitlemeyi kaldır" else "Sabitle") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { Core.mute(jid, (chat?.mutedUntil ?: 0) <= System.currentTimeMillis()) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if ((chat?.mutedUntil ?: 0) > System.currentTimeMillis()) "Sesi aç" else "Sessize al")
                        }
                        OutlinedButton(
                            onClick = { Core.block(jid) },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.engelle), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            InfoCard(
                "Bu sohbetteki medya",
                "${Core.db.countMedia(jid)} dosya · ${fmtBytes(Core.db.mediaBytes(jid))}",
            )
            Spacer(Modifier.height(30.dp))
        }
    }
}

@Composable
private fun InfoCard(label: String, value: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
