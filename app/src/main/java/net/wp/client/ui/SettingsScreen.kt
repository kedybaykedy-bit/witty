package net.wp.client.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.wp.client.BuildConfig
import net.wp.client.core.Core
import net.wp.client.core.Phase
import net.wp.client.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: (() -> Unit)?, onOpenPrivacy: () -> Unit = {}) {
    val conn by Core.conn.collectAsStateWithLifecycle()
    val lockEnabled by Core.lockEnabled.collectAsStateWithLifecycle()
    val lockDeviceScreen by Core.lockDeviceScreen.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val adminLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // The system dialog is the only place the grant can happen; mirror the
        // result instead of trusting the switch position.
        Core.setLockDeviceScreen(Core.deviceAdminActive())
    }
    val storage by Core.storage.collectAsStateWithLifecycle()
    val theme by Core.theme.collectAsStateWithLifecycle()
    var editName by remember { mutableStateOf(false) }
    var editAbout by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(conn.ownName) }
    var about by remember { mutableStateOf("") }
    var confirmLogout by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(Core.mediaQuality()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ben)) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(conn.ownJid, conn.ownName.ifBlank { "Ben" }, null, 72.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        conn.ownName.ifBlank { Core.resolveName(conn.ownJid) },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        conn.ownJid.substringBefore('@').let { if (it.isBlank()) "" else "+$it" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = { name = conn.ownName; editName = true }, modifier = Modifier.padding(start = 16.dp)) {
                Text(stringResource(R.string.adi_duzenle))
            }
            TextButton(onClick = { editAbout = true }, modifier = Modifier.padding(start = 16.dp)) {
                Text(stringResource(R.string.hakkimda_yazisini_duzenle))
            }

            SectionTitle("Bağlantı")
            Card {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when (conn.phase) {
                                Phase.ONLINE -> "Bağlı"
                                Phase.CONNECTING -> "Bağlanıyor…"
                                Phase.OFFLINE -> "Bağlantı yok"
                                else -> conn.phase.name
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (conn.detail.isNotBlank()) {
                            Text(conn.detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    OutlinedButton(onClick = { Core.connect() }) { Text(stringResource(R.string.yeniden_baglan_2)) }
                }
            }

            SectionTitle("Depolama")
            Card {
                Column(Modifier.padding(14.dp)) {
                    val pct = if (storage.limitBytes > 0)
                        (storage.usedBytes.toFloat() / storage.limitBytes).coerceIn(0f, 1f) else 0f
                    Text(
                        "${fmtBytes(storage.usedBytes)} / ${fmtBytes(storage.limitBytes)} · ${storage.files} dosya",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth().height(8.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
                    ) {
                        Box(
                            Modifier.fillMaxWidth(pct).height(8.dp)
                                .background(
                                    if (pct > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(4.dp)
                                )
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Sınır aşıldığında en eski medya otomatik silinir.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    for (rowItems in listOf(listOf(100, 200, 500), listOf(1024, 2048))) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (mb in rowItems) {
                                FilterChip(
                                    selected = storage.limitBytes == mb.toLong() * 1024 * 1024,
                                    onClick = { Core.setQuotaLimit(mb.toLong() * 1024 * 1024) },
                                    label = { Text(if (mb >= 1024) "${mb / 1024} GB" else "$mb MB") },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            SectionTitle("Görünüm")
            Card {
                Column(Modifier.padding(14.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((value, label) in listOf(
                            "system" to "Sistem", "light" to "Açık",
                            "dark" to "Koyu", "amoled" to "AMOLED",
                        )) {
                            FilterChip(
                                selected = theme == value,
                                onClick = { Core.setTheme(value) },
                                label = { Text(label) },
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Fotoğraf kalitesi",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((value, label) in listOf(
                            0 to "Otomatik", 1 to "Yüksek", 2 to "Orta", 3 to "Orijinal",
                        )) {
                            FilterChip(
                                selected = quality == value,
                                onClick = { quality = value; Core.setMediaQuality(value) },
                                label = { Text(label) },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Otomatik: uzun kenar 1600 px, JPEG %82. Orijinal: hiç yeniden sıkıştırılmaz.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionTitle("Gizlilik ve güvenlik")
            Card {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.uygulama_kilidi), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Uygulama arka plana geçince parmak izi / ekran kilidi sorar.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = lockEnabled,
                            onCheckedChange = { Core.setLockEnabled(it) },
                        )
                    }
                    if (lockEnabled) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Telefon ekranını da kilitle",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    "Uygulama kilitlenince telefonun kendi ekran kilidi de devreye girer. " +
                                        "Bunun için cihaz yöneticisi izni gerekir.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = lockDeviceScreen,
                                onCheckedChange = { on ->
                                    when {
                                        !on -> Core.setLockDeviceScreen(false)
                                        Core.deviceAdminActive() -> Core.setLockDeviceScreen(true)
                                        else -> runCatching {
                                            adminLauncher.launch(Core.deviceAdminRequestIntent())
                                        }.onFailure {
                                            net.wp.client.core.Notifier.toast(
                                                context, "Cihaz yöneticisi ekranı açılamadı"
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = onOpenPrivacy) {
                        Text(stringResource(R.string.durum_gizliligi_ve_engellenenler))
                    }
                }
            }

            SectionTitle("Oturum")
            Card {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "Bu cihaz, telefonundaki WhatsApp'a bağlı bir cihaz olarak çalışır.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { confirmLogout = true },
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        ),
                    ) { Text(stringResource(R.string.cikis_yap)) }
                }
            }

            SectionTitle("Hakkında")
            Card {
                Column(Modifier.padding(14.dp)) {
                    Text("wp ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Bağımsız, açık kaynak bir istemci. Resmî WhatsApp uygulaması değildir. " +
                            "Mesajlar uçtan uca şifreli kalır; protokol motoru cihazın içinde çalışır.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(30.dp))
        }
    }

    if (editName) {
        AlertDialog(
            onDismissRequest = { editName = false },
            title = { Text(stringResource(R.string.adin)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { Core.setPushName(name); editName = false }) { Text(stringResource(R.string.kaydet_2)) }
            },
            dismissButton = { TextButton(onClick = { editName = false }) { Text(stringResource(R.string.i_ptal_7)) } },
        )
    }
    if (editAbout) {
        AlertDialog(
            onDismissRequest = { editAbout = false },
            title = { Text(stringResource(R.string.hakkimda)) },
            text = { OutlinedTextField(value = about, onValueChange = { about = it }) },
            confirmButton = {
                TextButton(onClick = { Core.setAbout(about); editAbout = false }) { Text(stringResource(R.string.kaydet_3)) }
            },
            dismissButton = { TextButton(onClick = { editAbout = false }) { Text(stringResource(R.string.i_ptal_8)) } },
        )
    }
    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(stringResource(R.string.cikis_yapilsin_mi)) },
            text = { Text(stringResource(R.string.bu_cihazdaki_oturum_ve_yerel_veriler_s)) },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; Core.logout() }) {
                    Text(stringResource(R.string.cikis_yap_2), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(stringResource(R.string.i_ptal_9)) } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 20.dp, top = 18.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) { content() }
}
