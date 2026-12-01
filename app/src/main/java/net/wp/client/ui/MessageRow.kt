package net.wp.client.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.wp.client.R
import net.wp.client.core.Core
import net.wp.client.core.MsgRow
import org.json.JSONObject
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageRow(
    m: MsgRow,
    isGroup: Boolean,
    onLongPress: () -> Unit,
    onOpenMedia: (String, String) -> Unit,
    highlight: String = "",
) {
    val mine = m.fromMe
    // Incoming bubbles get a touch more green than surfaceVariant, which was
    // almost the same tone as the chat background.
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bubbleColor = if (mine) MaterialTheme.colorScheme.primaryContainer
    else if (darkTheme) Color(0xFF1A2B22) else Color(0xFFE4F1E6)
    val sticker = m.kind == "sticker"

    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .widthIn(max = 280.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 14.dp,
                        topEnd = 14.dp,
                        bottomStart = if (mine) 14.dp else 2.dp,
                        bottomEnd = if (mine) 2.dp else 14.dp,
                    )
                )
                .then(if (sticker) Modifier else Modifier.background(bubbleColor))
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .padding(if (sticker) 2.dp else 8.dp),
        ) {
            if (!mine && isGroup && m.sender.isNotEmpty()) {
                Text(
                    Core.resolveName(m.sender),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            m.payload.optJSONObject("quote")?.let { QuoteBlock(it) }

            if (m.deleted) {
                Text(
                    "Bu mesaj silindi",
                    fontStyle = FontStyle.Italic,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                when (m.kind) {
                    "text" -> {
                        if (highlight.isBlank()) {
                            Text(m.text, style = MaterialTheme.typography.bodyLarge)
                        } else {
                            Text(highlightMatches(m.text, highlight), style = MaterialTheme.typography.bodyLarge)
                        }
                        m.payload.optJSONObject("link")?.let { LinkBlock(it) }
                    }
                    "image", "video", "gif" -> MediaBlock(m, onOpenMedia)
                    "sticker" -> StickerBlock(m, onOpenMedia)
                    "voice", "audio" -> AudioBlock(m)
                    "document" -> DocumentBlock(m)
                    "location" -> LocationBlock(m)
                    "poll" -> PollBlock(m)
                    "contact" -> ContactBlock(m)
                    "system" -> Text(
                        "Sistem mesajı",
                        fontStyle = FontStyle.Italic,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> Text(
                        m.text.ifBlank { "Desteklenmeyen mesaj" },
                        fontStyle = FontStyle.Italic,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if ((m.kind == "image" || m.kind == "video" || m.kind == "gif" || m.kind == "document") && m.caption.isNotBlank()) {
                    Text(m.caption, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
                }
            }

            ReactionStrip(m)

            // Align.End keeps this row wrapping its content: a fillMaxWidth row
            // here stretched every bubble, stickers included, to the full width.
            Row(
                Modifier.align(Alignment.End).padding(top = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (m.payload.optBoolean("edited")) {
                    Icon(Icons.Default.Edit, null, Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(3.dp))
                }
                Text(
                    fmtTime(m.ts),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (mine) {
                    Spacer(Modifier.width(4.dp))
                    StateIcon(m.state)
                }
            }
        }
    }
}

@Composable
private fun StateIcon(state: Int) {
    when (state) {
        -1 -> Icon(
            Icons.Default.Warning, "gönderilemedi",
            Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error,
        )
        0 -> Icon(
            painterResource(R.drawable.ic_clock), "bekliyor",
            Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        1 -> Icon(
            painterResource(R.drawable.ic_check), "gönderildi",
            Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        2 -> Icon(
            painterResource(R.drawable.ic_checks), "teslim edildi",
            Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        3 -> Icon(
            painterResource(R.drawable.ic_checks), "okundu",
            Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
fun FloatingBadge(
    icon: Int,
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = tint)
        Spacer(Modifier.width(5.dp))
        Text(text, color = tint, style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Wraps every occurrence of [query] in the search highlight colour.
 *
 * The search runs on the original string with ignoreCase rather than on
 * lowercase copies: Turkish "İ" lowercases to two code points, which made the
 * match index point past the end of the text and crash the bubble.
 */
private fun highlightMatches(text: String, query: String): AnnotatedString {
    if (query.isBlank()) return AnnotatedString(text)
    return buildAnnotatedString {
        var start = 0
        while (start <= text.length) {
            val at = text.indexOf(query, start, ignoreCase = true)
            if (at < 0) {
                append(text.substring(start))
                break
            }
            append(text.substring(start, at))
            val end = (at + query.length).coerceAtMost(text.length)
            withStyle(SpanStyle(background = Color(0x66FFC107))) {
                append(text.substring(at, end))
            }
            start = end
            if (end <= at) break
        }
    }
}

@Composable
private fun ReactionStrip(m: MsgRow) {
    val reactions = runCatching { JSONObject(m.reactions) }.getOrNull() ?: return
    if (reactions.length() == 0) return
    val counts = mutableMapOf<String, Int>()
    reactions.keys().forEach { k ->
        val e = reactions.optString(k)
        if (e.isNotEmpty()) counts[e] = (counts[e] ?: 0) + 1
    }
    if (counts.isEmpty()) return
    Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((emoji, n) in counts) {
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
                Text(
                    if (n > 1) "$emoji $n" else emoji,
                    Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun QuoteBlock(q: JSONObject) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
    ) {
        Column(Modifier.padding(6.dp)) {
            Text(
                Core.resolveName(q.optString("sender")),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                q.optString("text").ifBlank { q.optString("caption").ifBlank { "medya" } },
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun LinkBlock(l: JSONObject) {
    val url = l.optString("url")
    if (url.isBlank()) return
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clickable {
            runCatching {
                Core.app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
    ) {
        Column(Modifier.padding(8.dp)) {
            Text(l.optString("title").ifBlank { url }, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
            val desc = l.optString("desc")
            if (desc.isNotBlank()) Text(desc, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MediaBlock(m: MsgRow, onOpen: (String, String) -> Unit) {
    val media = m.payload.optJSONObject("media") ?: return
    val w = media.optInt("width")
    val h = media.optInt("height")
    val ratio = if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.5f, 1.9f) else 1.2f
    val path = m.mediaPath
    val thumb by produceState<Bitmap?>(null, path, media.optString("thumb")) {
        value = when {
            path != null -> loadBitmap(path, 720)
            else -> decodeThumb(media.optString("thumb"))
        }
    }

    val noPreview = thumb == null && path == null
    Box(
        Modifier
            .widthIn(max = 300.dp)
            .height(if (noPreview) 96.dp else ((300 / ratio).coerceIn(120f, 380f)).dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.15f))
            .clickable {
                if (path != null) onOpen(path, m.kind) else Core.download(m)
            },
        contentAlignment = Alignment.Center,
    ) {
        thumb?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth(),
                contentScale = ContentScale.Crop,
            )
        }
        if (m.kind != "image" && !noPreview) {
            Box(
                Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PlayArrow, "Oynat", tint = Color.White)
            }
        }
        if (path == null) {
            FloatingBadge(
                icon = if (noPreview) {
                    when (m.kind) {
                        "image" -> R.drawable.ic_camera
                        "video", "gif" -> R.drawable.ic_camera
                        "document" -> R.drawable.ic_doc
                        else -> R.drawable.ic_download
                    }
                } else R.drawable.ic_download,
                text = if (noPreview) when (m.kind) {
                    "image" -> "Fotoğrafı indir"
                    "video", "gif" -> "Videoyu indir"
                    "voice", "audio" -> "Sesi indir"
                    "document" -> "Belgeyi indir"
                    else -> "İndir"
                } else "İndir",
            )
        }
        if (m.payload.optBoolean("viewOnce")) {
            FloatingBadge(
                icon = R.drawable.ic_eye,
                text = "Tek gösterim",
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
            )
        }
    }
}

@Composable
private fun StickerBlock(m: MsgRow, onOpen: (String, String) -> Unit) {
    val path = m.mediaPath
    val media = m.payload.optJSONObject("media")
    if (path != null && path.endsWith(".webp", true) && File(path).exists()) {
        // WhatsApp stickers are animated WebP; play them with the bundled
        // decoder instead of showing only the first frame.
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { ctx ->
                android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    runCatching {
                        setImageDrawable(
                            com.github.penfeizhou.animation.webp.WebPDrawable
                                .fromFile(path)
                                .apply { start() }
                        )
                    }
                }
            },
            onRelease = { view ->
                runCatching {
                    (view.drawable as? com.github.penfeizhou.animation.webp.WebPDrawable)?.stop()
                }
            },
            modifier = Modifier.size(180.dp).clickable { onOpen(path, "sticker") },
        )
        return
    }
    val bmp by produceState<Bitmap?>(null, path) {
        value = path?.let { loadBitmap(it, 400) } ?: decodeThumb(media?.optString("thumb"))
    }
    Box(
        Modifier.size(180.dp).clickable { if (path != null) onOpen(path, "sticker") else Core.download(m) },
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bmp!!.asImageBitmap(), null,
                Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painterResource(R.drawable.ic_doc),
                    null,
                    Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Çıkartma · indir",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AudioBlock(m: MsgRow) {
    val path = m.mediaPath
    val media = m.payload.optJSONObject("media")
    val seconds = media?.optInt("seconds") ?: 0
    if (path != null && File(path).exists()) {
        VoicePlayer(path, seconds)
    } else {
        Row(
            Modifier.clickable { Core.download(m) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.PlayArrow, "İndir")
            Spacer(Modifier.width(6.dp))
            Text("Sesli mesaj · ${fmtDuration(seconds)} · indir", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DocumentBlock(m: MsgRow) {
    val media = m.payload.optJSONObject("media")
    val name = media?.optString("filename").orEmpty().ifBlank { "Belge" }
    val size = media?.optLong("length") ?: 0
    val path = m.mediaPath
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
            if (path != null) {
                runCatching {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        Core.app, "${Core.app.packageName}.files", File(path)
                    )
                    Core.app.startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, media?.optString("mimetype") ?: "*/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            } else Core.download(m)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_doc),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (path != null) fmtBytes(size) else "${fmtBytes(size)} · indir",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LocationBlock(m: MsgRow) {
    val loc = m.payload.optJSONObject("location") ?: return
    val lat = loc.optDouble("lat")
    val lng = loc.optDouble("lng")
    Row(
        Modifier.fillMaxWidth().clickable {
            runCatching {
                Core.app.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.LocationOn, null)
        Spacer(Modifier.width(6.dp))
        Column {
            Text(loc.optString("name").ifBlank { "Konum" }, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.s_5f_5f).format(lat, lng), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun PollBlock(m: MsgRow) {
    val poll = m.payload.optJSONObject("poll") ?: return
    Column(Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_poll), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            Text(poll.optString("name"), style = MaterialTheme.typography.bodyMedium)
        }
        val opts = poll.optJSONArray("options")
        if (opts != null) {
            for (i in 0 until opts.length()) {
                Text("• ${opts.optString(i)}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (poll.optBoolean("multi")) {
            Text(stringResource(R.string.cok_secimli), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ContactBlock(m: MsgRow) {
    val arr = m.payload.optJSONArray("vcards") ?: return
    Column {
        for (i in 0 until arr.length()) {
            val v = arr.optJSONObject(i) ?: continue
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_person), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(v.optString("displayName").ifBlank { "Kişi" }, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
