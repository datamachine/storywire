package app.storywire.player.ui.components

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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/**
 * Use a stable, title-specific jacket when artwork is missing or unavailable.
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
        val palette = listOf(0xFF131735, 0xFF22294F, 0xFF2B2D42, 0xFF214577, 0xFF392951)
        val color = Color(palette[(title.hashCode() and Int.MAX_VALUE) % palette.size])
        BoxWithConstraints(
            modifier = modifier.clip(shape).background(color),
        ) {
            if (maxWidth < 72.dp) {
                Icon(
                    painter = painterResource(app.storywire.playback.R.drawable.ic_stat_storywire),
                    contentDescription = title,
                    modifier = Modifier.align(Alignment.Center).fillMaxSize(0.62f),
                    tint = Color(0xFFFFFDFC),
                )
                return@BoxWithConstraints
            }
            val compact = maxWidth < 90.dp
            val coverWidth = maxWidth.value
            Column(Modifier.fillMaxSize().padding(if (compact) 6.dp else 16.dp)) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0xFF2F66FF))) {
                    Box(Modifier.fillMaxWidth(0.38f).height(3.dp).background(Color(0xFFFF4D3D)))
                }
                Spacer(Modifier.weight(1f))
                Text(title.ifBlank { "Untitled" }, fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 12.sp else (coverWidth / 10).coerceIn(16f, 28f).sp,
                    lineHeight = if (compact) 14.sp else (coverWidth / 8).coerceIn(20f, 34f).sp,
                    maxLines = if (compact) 2 else 4, overflow = TextOverflow.Ellipsis,
                    color = Color(0xFFFFFDFC))
                Spacer(Modifier.weight(1f))
                if (!compact) Text("AUDIOBOOK", fontSize = 9.sp, letterSpacing = 2.sp, color = Color(0xFFF59E0B))
            }
        }
    }
}
