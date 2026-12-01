package net.wp.client.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.wp.client.R

val WALLPAPER_PRESETS = listOf(
    "#0B141A", "#123B4A", "#1F3B33", "#2E2A4A",
    "#4A2E2E", "#3B3B2A", "#5A4632", "#1A1A1A",
)

/**
 * Chat background. Accepts an empty value (theme default), a "#RRGGBB" colour,
 * or "img:<path>" for a picture picked from the gallery.
 */
@Composable
fun WallpaperBackground(raw: String) {
    when {
        raw.startsWith("img:") -> {
            val path = raw.removePrefix("img:")
            val bmp by produceState<Bitmap?>(null, path) { this.value = loadBitmap(path, 1600) }
            bmp?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alpha = 0.55f,
                )
            } ?: Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
        raw.startsWith("#") -> {
            val color = runCatching {
                Color(android.graphics.Color.parseColor(raw))
            }.getOrDefault(MaterialTheme.colorScheme.background)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(color, color.copy(alpha = 0.92f)))
                )
            )
        }
        else -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
    }
}

@Composable
fun WallpaperPicker(
    current: String,
    onPickColor: (String) -> Unit,
    onPickImage: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sohbet_duvar_kagidi)) },
        text = {
            Column {
                Text(
                    "Renk seç",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WALLPAPER_PRESETS.take(4).forEach { hex ->
                        Swatch(hex, current, onPickColor)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WALLPAPER_PRESETS.drop(4).forEach { hex ->
                        Swatch(hex, current, onPickColor)
                    }
                }
                Spacer(Modifier.height(14.dp))
                TextButton(onClick = onPickImage) { Text(stringResource(R.string.galeriden_fotograf_sec)) }
                TextButton(onClick = onReset) { Text(stringResource(R.string.varsayilana_don)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.kapat_3)) } },
    )
}

@Composable
private fun Swatch(hex: String, current: String, onPick: (String) -> Unit) {
    val color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(color)
            .clickable { onPick(hex) },
        contentAlignment = Alignment.Center,
    ) {
        if (current == hex) {
            Text(stringResource(R.string.text), color = Color.White)
        }
    }
}

@Composable
fun TextBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

