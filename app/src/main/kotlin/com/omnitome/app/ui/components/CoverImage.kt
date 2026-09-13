package com.omnitome.app.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/**
 * Cover art with a deterministic placeholder (first letter of the title) when artwork is missing
 * or unavailable.
 */
@Composable
fun CoverImage(
    cover: Uri?,
    title: String,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
) {
    var failed by remember(cover) { mutableStateOf(false) }
    if (cover != null && !failed) {
        AsyncImage(
            model = cover,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape),
            onError = { failed = true },
        )
    } else {
        val palette = listOf(0xFF2F5143, 0xFF695441, 0xFF495766, 0xFF665266, 0xFF6A603B)
        val color = Color(palette[(title.hashCode() and Int.MAX_VALUE) % palette.size])
        BoxWithConstraints(
            modifier = modifier.clip(shape).background(color),
        ) {
            val compact = maxWidth < 90.dp
            val coverWidth = maxWidth.value
            Column(Modifier.fillMaxSize().padding(if (compact) 6.dp else 16.dp)) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFFE4C78F)))
                Spacer(Modifier.weight(1f))
                Text(title.ifBlank { "Untitled" }, fontFamily = FontFamily.Serif,
                    fontSize = if (compact) 12.sp else (coverWidth / 10).coerceIn(16f, 28f).sp,
                    lineHeight = if (compact) 14.sp else (coverWidth / 8).coerceIn(20f, 34f).sp,
                    maxLines = if (compact) 2 else 4, overflow = TextOverflow.Ellipsis,
                    color = Color(0xFFFFF5DF))
                Spacer(Modifier.weight(1f))
                if (!compact) Text("AUDIOBOOK", fontSize = 9.sp, letterSpacing = 2.sp, color = Color(0xFFE4C78F))
            }
        }
    }
}
