package net.wp.client.ui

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.wp.client.R

/**
 * Full emoji picker used for message reactions. Two modes: tapping an emoji
 * sends it as the reaction, or "hızlıları düzenle" lets the user replace one of
 * the five quick reaction slots.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmojiPicker(
    quick: List<String>,
    onReact: (String) -> Unit,
    onSetQuick: (Int, String) -> Unit,
    onResetQuick: () -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var slot by remember { mutableIntStateOf(0) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (editing) "Sık kullanılanları düzenle" else "Tepki seç",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            if (editing) "Önce bir yuva seç, sonra emojiye dokun. Boş yuvalar en çok kullandıklarınla dolar."
                            else "Bir emojiye dokun, mesaja tepki olarak gider.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Kapat") }
                }

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quick.forEachIndexed { index, emoji ->
                        val selected = editing && slot == index
                        Box(
                            Modifier
                                .weight(1f)
                                .height(52.dp)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    if (editing) {
                                        slot = index
                                    } else {
                                        onReact(emoji)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(emoji, fontSize = 24.sp)
                        }
                    }
                }

                TextButton(
                    onClick = { editing = !editing; slot = 0 },
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text(if (editing) "Düzenlemeyi bitir" else "Sık kullanılanları düzenle")
                }

                if (editing) {
                    TextButton(
                        onClick = onResetQuick,
                        modifier = Modifier.padding(start = 8.dp),
                    ) { Text(stringResource(R.string.otomatige_don_en_cok_kullanilanlar)) }
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(46.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                ) {
                    items(ALL_EMOJIS) { emoji ->
                        Box(
                            Modifier
                                .size(46.dp)
                                .clickable {
                                    if (editing) {
                                        onSetQuick(slot, emoji)
                                        editing = false
                                    } else {
                                        onReact(emoji)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(emoji, fontSize = 24.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun QuickReactionRow(
    quick: List<String>,
    onPick: (String) -> Unit,
    onMore: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        quick.forEach { emoji ->
            TextButton(onClick = { onPick(emoji) }, modifier = Modifier.weight(1f)) {
                Text(emoji, fontSize = 22.sp)
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(38.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                    .clickable(onClick = onMore),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.tum_emojiler), modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Curated emoji set. Kept as one space-separated string so multi-code-point
 * emoji (hearts with variation selectors) stay intact.
 */
val ALL_EMOJIS: List<String> = (
    "👍 👎 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐️ 🖖 👋 🤝 🙏 ✍️ 💅 🤳 💪 " +
        "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟 " +
        "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 🥲 😋 😛 😜 🤪 😝 🤑 " +
        "🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 🤥 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🤧 🥵 🥶 🥴 😵 🤯 " +
        "🤠 🥳 😎 🤓 🧐 😕 😟 🙁 ☹️ 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 " +
        "😤 😡 😠 🤬 😈 👿 💀 ☠️ 💩 🤡 👹 👺 👻 👽 🤖 😺 😸 😹 😻 😼 😽 🙀 😿 😾 " +
        "🔥 ✨ 🎉 🎊 🎈 🎁 🏆 🥇 ⚡ 💯 💥 💫 ⭐ 🌟 ✅ ❌ ⭕ ❗ ❓ 💤 💬 👏 🙌 👀 🫶 " +
        "🍕 🍔 🍟 🌮 🍺 ☕ 🍰 🍎 🍉 🍇 🍓 🥑 🌶️ 🍫 " +
        "🐶 🐱 🐼 🦊 🐸 🐵 🦁 🐯 🐨 🐷 🐔 🦄 🐝 🦋 🌸 🌻 🌈 ☀️ 🌙 ⛄ " +
        "⚽ 🏀 🎾 🎮 🎧 🎸 🚗 ✈️ 🏠 📱 💻 📷 🎯 🎓 💼 🔔 ⏰ 🕐"
    ).split(" ").filter { it.isNotBlank() }
