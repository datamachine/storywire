package app.storywire.player.ui.player

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.storywire.player.ui.components.BookTool
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.formatSpeed
import app.storywire.player.ui.formatTime
import app.storywire.player.ui.formatTimeLeft
import app.storywire.player.ui.listeningTimeMs
import app.storywire.player.ui.records.BookmarksUiState
import app.storywire.player.ui.records.bookmarkActionEnabled
import app.storywire.model.Book

internal fun useCompactHorizontalPlayerLayout(widthDp: Float, heightDp: Float): Boolean =
    widthDp >= 600f && widthDp / heightDp >= 1.45f

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun PlayerContent(
    book: Book,
    state: app.storywire.playback.PlaybackState,
    sleepRemainingMs: Long,
    skipIntervalMs: Long,
    forwardMs: Long,
    onRetry: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    inGrace: Boolean,
    onSleepRecovery: (() -> Unit)?,
    onShowChapters: () -> Unit,
    onShowSpeed: () -> Unit,
    onShowTimer: () -> Unit,
    modifier: Modifier = Modifier,
    playerFeedbackState: PlayerFeedbackState = PlayerFeedbackState(),
    onUndoNavigation: () -> Unit = {},
    bookmarkState: BookmarksUiState = BookmarksUiState(),
    onBookmark: () -> Unit = {},
    onRetryBookmark: () -> Unit = {},
    onEditBookmark: (app.storywire.model.records.Bookmark) -> Unit = {},
) {
    val duration = state.wholeBookDurationMs
    val position = state.wholeBookPositionMs
    var scrubPosition by remember(book.id) { mutableStateOf<Float?>(null) }
    val shownPosition = scrubPosition?.toLong() ?: position
    val chapterLabel = state.currentChapterIndex
        ?.let { book.chapters.getOrNull(it)?.title }
        ?: book.parts.getOrNull(state.currentPartIndex)?.title
        ?: ""
    val locationLabel = if (usesParts(book) && book.parts.size == 1 && chapterLabel.equals(book.title, ignoreCase = true)) {
        ""
    } else if (usesParts(book)) {
        "Part ${state.currentPartIndex + 1}" + chapterLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    } else {
        "Chapter ${(state.currentChapterIndex ?: 0) + 1}" + chapterLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
    val toolColumns = if ((maxWidth - 48.dp) / LocalDensity.current.fontScale < 300.dp) 2 else 4
    val horizontalLayout = useCompactHorizontalPlayerLayout(maxWidth.value, maxHeight.value)
    val artworkSize = if (horizontalLayout) {
        minOf(maxWidth * 0.38f, maxHeight * 0.72f, 220.dp).coerceAtLeast(96.dp)
    } else {
        minOf(maxWidth - 48.dp, maxHeight * 0.39f, 320.dp).coerceAtLeast(96.dp)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (horizontalLayout) {
            Box(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    CoverImage(
                        cover = book.cover,
                        title = book.title,
                        modifier = Modifier.size(artworkSize),
                    )
                    Spacer(Modifier.width(20.dp))
                    PlayerMetadata(book, locationLabel, Modifier.weight(1f))
                }
                PlayerFeedbackHost(
                    playerState = playerFeedbackState,
                    bookmarkState = bookmarkState,
                    onUndo = onUndoNavigation,
                    onEdit = onEditBookmark,
                    onRetry = onRetryBookmark,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        } else {
            Box(Modifier.fillMaxWidth().height(artworkSize)) {
                CoverImage(
                    cover = book.cover,
                    title = book.title,
                    modifier = Modifier.size(artworkSize).align(Alignment.Center),
                )
                PlayerFeedbackHost(
                    playerState = playerFeedbackState,
                    bookmarkState = bookmarkState,
                    onUndo = onUndoNavigation,
                    onEdit = onEditBookmark,
                    onRetry = onRetryBookmark,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            Spacer(Modifier.height(24.dp))
            PlayerMetadata(book, locationLabel)
        }

        Spacer(Modifier.height(16.dp))

        if (duration > 0L) {
            val progress = shownPosition.toFloat().coerceIn(0f, duration.toFloat())
            Slider(
                modifier = Modifier.semantics { contentDescription = "Book progress" },
                value = progress,
                onValueChange = { scrubPosition = it },
                valueRange = 0f..duration.toFloat(),
                onValueChangeFinished = {
                    scrubPosition?.let { onSeek(it.toLong()) }
                    scrubPosition = null
                },
                thumb = { Box(Modifier.size(16.dp).background(MaterialTheme.colorScheme.primary, CircleShape)) },
                track = {
                    Box(Modifier.fillMaxWidth().height(5.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape)) {
                        Box(Modifier.fillMaxWidth(progress / duration).height(5.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    }
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(shownPosition), style = MaterialTheme.typography.labelMedium)
                Text(formatTimeLeft(shownPosition, duration, state.playbackSpeed), style = MaterialTheme.typography.labelMedium)
            }
            ListeningEstimate(book, shownPosition, duration, state.playbackSpeed, state.isPlaying)
        } else {
            Text("Part elapsed · ${formatTime(state.currentPartPositionMs)}", style = MaterialTheme.typography.labelMedium)
        }
        if (inGrace) {
            Text("Shake now to resume and extend", style = MaterialTheme.typography.bodyMedium)
        }
        if (onSleepRecovery != null) {
            TextButton(onClick = onSleepRecovery) { Text("Sleep timer ended · Find my place") }
        }
        if (state.isBuffering) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Buffering…", style = MaterialTheme.typography.bodySmall)
        }
        if (state.hasError) Column {
            Text(state.errorMessage ?: "Playback could not continue.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text("Retry playback") }
        }

        Spacer(Modifier.height(24.dp))
        val transportAction = playbackAction(
            isActive = state.isActive,
            isPlaying = state.isPlaying,
            isBuffering = state.isBuffering,
            hasError = state.hasError,
            hasSavedProgress = book.progress?.let { it.hasStarted && !it.isComplete } == true,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkipControl(skipIntervalMs, forward = false) { onSkip(-skipIntervalMs) }
            RoundControl(
                onClick = when (transportAction) {
                    PlaybackAction.Retry -> onRetry
                    PlaybackAction.Loading -> ({})
                    else -> onPlayPause
                },
                size = 80.dp,
                primary = true,
                enabled = transportAction != PlaybackAction.Loading,
                label = playbackActionLabel(transportAction),
            ) {
                if (transportAction == PlaybackAction.Loading) {
                    CircularProgressIndicator(Modifier.size(28.dp), color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(
                        if (transportAction == PlaybackAction.Pause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                    )
                }
            }
            SkipControl(forwardMs, forward = true) { onSkip(forwardMs) }
        }

        Spacer(Modifier.height(24.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = toolColumns,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BookTool(
                Icons.Outlined.BookmarkBorder,
                if (bookmarkState.isSaving) "Saving…" else "Bookmark",
                onBookmark,
                enabled = bookmarkActionEnabled(bookmarkState),
            )
            BookTool(Icons.AutoMirrored.Outlined.List, if (usesParts(book)) "Parts" else "Chapters", onShowChapters)
            BookTool(Icons.Outlined.Speed, formatSpeed(state.playbackSpeed), onShowSpeed)
            BookTool(
                Icons.Outlined.Bedtime,
                if (sleepRemainingMs > 0L) "Timer ${formatTime(sleepRemainingMs)}" else "Timer",
                onShowTimer,
                active = sleepRemainingMs > 0L,
            )
        }
    }
    }
}

@Composable
private fun SkipControl(intervalMs: Long, forward: Boolean, onClick: () -> Unit) {
    val seconds = intervalMs / 1000
    RoundControl(
        onClick = onClick,
        size = 64.dp,
        label = if (forward) "Skip forward $seconds seconds" else "Skip back $seconds seconds",
    ) {
        Icon(
            Icons.Filled.Replay,
            contentDescription = null,
            modifier = Modifier.size(46.dp).scale(scaleX = if (forward) -1f else 1f, scaleY = 1f),
        )
        // The number is part of the symbol. Its full label is on the surrounding button.
        Text(
            "$seconds",
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            fontSize = with(LocalDensity.current) { 13.dp.toSp() },
            lineHeight = with(LocalDensity.current) { 16.dp.toSp() },
        )
    }
}

@Composable
private fun PlayerFeedbackHost(
    playerState: PlayerFeedbackState,
    bookmarkState: BookmarksUiState,
    onUndo: () -> Unit,
    onEdit: (app.storywire.model.records.Bookmark) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasBookmarkMessage = bookmarkState.isSaving || bookmarkState.bookmarkSaved || bookmarkState.saveError != null
    val hostMinHeight = playerFeedbackHostSlotHeightDp(playerState.isVisible, hasBookmarkMessage).dp
    val hostModifier = modifier.heightIn(min = hostMinHeight)
    when {
        playerState.isVisible -> PlayerFeedbackSlot(
            state = playerState,
            onUndo = onUndo,
            modifier = hostModifier,
        )
        hasBookmarkMessage -> BookmarkFeedbackSlot(
            state = bookmarkState,
            onEdit = onEdit,
            onRetry = onRetry,
            modifier = hostModifier,
        )
    }
}

@Composable
private fun PlayerMetadata(book: Book, locationLabel: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(book.title, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        book.author?.let {
            Text(it, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (locationLabel.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(locationLabel, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BookmarkFeedbackSlot(
    state: BookmarksUiState,
    onEdit: (app.storywire.model.records.Bookmark) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasMessage = state.isSaving || state.bookmarkSaved || state.saveError != null
    if (!hasMessage) return
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(min = playerFeedbackSlotHeightDp(true).dp),
        color = if (state.saveError != null) MaterialTheme.colorScheme.errorContainer
        else MaterialTheme.colorScheme.surface,
    ) {
        when {
            state.isSaving -> BookmarkFeedbackContent {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Saving bookmark…", style = MaterialTheme.typography.bodySmall)
            }
            state.bookmarkSaved -> BookmarkFeedbackContent {
                Text("Bookmark saved", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                state.savedBookmark?.let { bookmark ->
                    TextButton(onClick = { onEdit(bookmark) }) { Text("Edit") }
                }
            }
            state.saveError != null -> BookmarkFeedbackContent {
                Text(state.saveError, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                // Reusing the original operation ID is handled by BookmarksViewModel.
                TextButton(onClick = onRetry) { Text("Retry") }
            }
            else -> Unit
        }
    }
}

@Composable
private fun BookmarkFeedbackContent(content: @Composable RowScope.() -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = playerFeedbackSlotHeightDp(true).dp).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
private fun RoundControl(
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp,
    primary: Boolean = false,
    enabled: Boolean = true,
    label: String? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (primary) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(size).semantics { label?.let { contentDescription = it } },
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) { content() }
    }
}

@Composable
private fun ListeningEstimate(book: Book, position: Long, duration: Long, speed: Float, playing: Boolean) {
    val useParts = remember(book) { usesParts(book) }
    val sectionEnd = if (useParts) {
        val index = book.partIndexForPosition(position)
        book.parts.getOrNull(index)?.let { book.wholeBookPosition(index, it.durationMs) }
    } else {
        book.chapters.lastOrNull { position >= it.startMs && position < it.endMs }?.endMs
    }
    val section = sectionEnd?.takeIf { it > position && it != duration }?.let {
        val label = if (useParts) "Part" else "Chapter"
        "$label ${formatTime(listeningTimeMs(it - position, speed))} left"
    }
    val finish = if (playing && position < duration) {
        val context = LocalContext.current
        val end = System.currentTimeMillis() + listeningTimeMs(duration - position, speed)
        val flags = if (DateUtils.isToday(end)) DateUtils.FORMAT_SHOW_TIME else {
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
        }
        remember(context, end / 60_000L, flags) {
            "Finish at ${DateUtils.formatDateTime(context, end, flags)}"
        }
    } else null
    if (section != null || finish != null) {
        Text(
            listOfNotNull(section, finish).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
