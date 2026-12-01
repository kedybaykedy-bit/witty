package net.wp.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.wp.client.core.ConnState
import net.wp.client.core.Core
import net.wp.client.core.Phase
import net.wp.client.R

@Composable
fun PairScreen(conn: ConnState) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var phone by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(32.dp))
            Text(stringResource(R.string.wp_3), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(
                "Hafif WhatsApp istemcisi",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))

            if (conn.phase == Phase.BOOT) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.baslatiliyor))
                return@Column
            }

            if (conn.phase == Phase.LOGGED_OUT) {
                Text(
                    "Bu cihazın oturumu telefondan kaldırıldı.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = {
                    Core.logout()
                    scope.launch {
                        withContext(Dispatchers.IO) { Thread.sleep(400) }
                        Core.startBridge()
                        Core.connect()
                    }
                }) { Text(stringResource(R.string.yeniden_eslestir)) }
                return@Column
            }

            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.qr_kod_2)) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.telefon_kodu)) })
            }
            Spacer(Modifier.height(24.dp))

            if (tab == 0) {
                Text(
                    "Telefonunda WhatsApp > Ayarlar > Bağlı cihazlar > Cihaz bağla yolunu izle ve bu kodu okut.",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Box(
                    Modifier
                        .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(16.dp))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (conn.qr.isNotBlank()) {
                        QrImage(conn.qr, 260.dp)
                    } else {
                        Box(Modifier.width(260.dp).height(260.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    conn.detail.ifBlank { "QR kod 20 saniyede bir yenilenir." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(
                    "Telefon numaranı ülke koduyla yaz. WhatsApp > Bağlı cihazlar > Telefon numarasıyla bağlan ekranına çıkan kodu burada göreceksin.",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it.filter { ch -> ch.isDigit() || ch == '+' } },
                    label = { Text(stringResource(R.string.telefon_905551112233)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    enabled = !busy && phone.length >= 8,
                    onClick = {
                        busy = true; error = ""
                        scope.launch {
                            runCatching { Core.requestPairCode(phone) }
                                .onSuccess { code = it }
                                .onFailure { error = it.message ?: "Kod alınamadı" }
                            busy = false
                        }
                    },
                ) { Text(if (busy) "Kod isteniyor…" else "Bağlantı kodu al") }

                if (code.isNotBlank()) {
                    Spacer(Modifier.height(20.dp))
                    Text(
                        formatPairCode(code),
                        fontSize = 32.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 4.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Bu kodu telefonundaki ekrana gir. Kod yaklaşık 160 saniye geçerli.",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (conn.phase) {
                        Phase.CONNECTING -> "Sunucuya bağlanılıyor…"
                        Phase.PAIRING -> "Eşleştirme bekleniyor…"
                        Phase.OFFLINE -> "Bağlantı yok"
                        else -> "Hazır"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = {
                Core.connect()
            }) { Text(stringResource(R.string.yeniden_baglan)) }
            Spacer(Modifier.height(40.dp))
            Text(
                "Bu istemci resmî WhatsApp uygulaması değildir. Bağlı cihaz olarak çalışır; " +
                    "WhatsApp kullanım şartlarına aykırı istemciler hesap kısıtlamasına yol açabilir.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun formatPairCode(code: String): String {
    val clean = code.replace("-", "")
    return if (clean.length >= 8) clean.substring(0, 4) + "-" + clean.substring(4, 8) else code
}
