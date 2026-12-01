package net.wp.client.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import net.wp.client.core.Core
import org.json.JSONObject
import java.io.File

@Composable
fun MediaViewer(path: String, kind: String, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ViewerContent(path, kind, onClose)
    }
}

@Composable
private fun ViewerContent(path: String, kind: String, onClose: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, path) {
        value = loadBitmap(path, 2000)
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (kind == "image" || kind == "sticker") {
            bmp?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offsetX, translationY = offsetY)
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                offsetX += pan.x
                                offsetY += pan.y
                            }
                        },
                    contentScale = ContentScale.Fit,
                )
            }
        } else {
            androidx.compose.material3.Text(
                "Harici oynatıcıda açmak için dokun",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).background(Color.DarkGray).padding(),
            )
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart),
        ) { Icon(Icons.Default.Close, "Kapat", tint = Color.White) }

        if (kind != "image" && kind != "sticker") {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGesturesCompat {
                    openExternal(path, kind)
                }
            })
        }
    }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectTapGesturesCompat(onTap: () -> Unit) {
    detectTapGestures(onTap = { onTap() })
}

fun openExternal(path: String, kind: String) {
    runCatching {
        val file = File(path)
        val uri = FileProvider.getUriForFile(Core.app, "${Core.app.packageName}.files", file)
        val mime = when (kind) {
            "video", "gif" -> "video/*"
            "audio", "voice" -> "audio/*"
            else -> "*/*"
        }
        Core.app.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
