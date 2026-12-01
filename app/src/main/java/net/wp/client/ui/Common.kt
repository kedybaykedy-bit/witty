package net.wp.client.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import net.wp.client.R

private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

suspend fun loadBitmap(path: String, maxSide: Int): Bitmap? = withContext(Dispatchers.IO) {
    val key = "$path@$maxSide"
    cache.get(key)?.let { return@withContext it }
    val file = File(path)
    if (!file.exists()) return@withContext null
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, opts)
    var sample = 1
    while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) sample *= 2
    val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    if (bmp != null) cache.put(key, bmp)
    bmp
}

fun decodeThumb(b64: String?): Bitmap? {
    if (b64.isNullOrEmpty()) return null
    return runCatching { Base64.decode(b64, Base64.DEFAULT) }
        .mapCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }
        .getOrNull()
}

@Composable
fun Avatar(jid: String, name: String, path: String?, size: Dp = 48.dp) {
    val bmp by produceState<Bitmap?>(initialValue = null, path) {
        value = if (path != null) loadBitmap(path, 160) else null
    }
    Box(
        Modifier.size(size).clip(CircleShape).background(Color(colorFor(jid))),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = name,
                modifier = Modifier.size(size),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text(
                text = initials(name),
                color = Color.White,
                fontSize = (size.value / 2.6f).sp,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

fun initials(name: String): String {
    val parts = name.trim().split(' ').filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(1).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

private fun colorFor(seed: String): Int {
    val palette = intArrayOf(
        0xFF1F7A5C.toInt(), 0xFF2A5D8F.toInt(), 0xFF7A4B8C.toInt(),
        0xFF8C5B2A.toInt(), 0xFF8C2A4B.toInt(), 0xFF3F7A2A.toInt(),
        0xFF2A7A7A.toInt(), 0xFF6B6B2A.toInt(),
    )
    return palette[(seed.hashCode() and 0x7FFFFFFF) % palette.size]
}

@Composable
fun QrImage(code: String, size: Dp = 240.dp) {
    val bmp by produceState<Bitmap?>(initialValue = null, code) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val hints = mapOf(EncodeHintType.MARGIN to 1)
                val matrix = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 640, 640, hints)
                val b = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
                for (x in 0 until 640) for (y in 0 until 640) {
                    b.setPixel(x, y, if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
                b
            }.getOrNull()
        }
    }
    bmp?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = stringResource(R.string.qr_kod),
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit,
        )
    }
}

fun roundedBitmap(src: Bitmap, radius: Float): Bitmap {
    val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val rect = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
    canvas.drawRoundRect(rect, radius, radius, paint)
    paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
    canvas.drawBitmap(src, 0f, 0f, paint)
    return out
}

// ---------------- formatting ----------------

private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
private val dayFmt = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
private val weekdayFmt = SimpleDateFormat("EEEE", Locale("tr"))

fun fmtTime(ts: Long): String = if (ts <= 0) "" else timeFmt.format(Date(ts))

fun fmtChatTime(ts: Long): String {
    if (ts <= 0) return ""
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ts }
    return when {
        sameDay(now, then) -> timeFmt.format(Date(ts))
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) -> dayFmt.format(Date(ts)).dropLast(5)
        else -> dayFmt.format(Date(ts))
    }
}

fun fmtDayHeader(ts: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ts }
    return when {
        sameDay(now, then) -> "Bugün"
        isYesterday(now, then) -> "Dün"
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) ->
            weekdayFmt.format(Date(ts)).replaceFirstChar { it.uppercase() } + ", " + dayFmt.format(Date(ts)).dropLast(5)
        else -> dayFmt.format(Date(ts))
    }
}

private fun sameDay(a: Calendar, b: Calendar) =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

private fun isYesterday(now: Calendar, then: Calendar): Boolean {
    val y = Calendar.getInstance().apply { timeInMillis = now.timeInMillis; add(Calendar.DAY_OF_YEAR, -1) }
    return sameDay(y, then)
}

fun fmtDuration(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "%d:%02d".format(m, s)
}

fun fmtBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.0f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}

fun fmtLastSeen(online: Boolean, lastSeen: Long): String = when {
    online -> "çevrimiçi"
    lastSeen <= 0 -> "son görülme bilinmiyor"
    else -> "son görülme " + fmtChatTime(lastSeen)
}

