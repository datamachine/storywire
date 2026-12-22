package com.omnitome.app.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnitome.app.di.AppContainer
import com.omnitome.app.ui.components.CoverImage
import com.omnitome.app.ui.formatSpeed
import com.omnitome.app.ui.formatTime
import com.omnitome.app.ui.formatTimeLeft
import com.omnitome.app.ui.records.BookmarkEditor
import com.omnitome.app.ui.records.BookmarkRecordState
import com.omnitome.app.ui.records.BookmarksUiState
import com.omnitome.app.ui.records.BookmarksViewModel
import com.omnitome.app.ui.records.bookmarkActionEnabled
import com.omnitome.model.Book
import com.omnitome.model.BookMath
import com.omnitome.playback.UndoUnavailableException
import android.os.SystemClock
import androidx.compose.ui.platform.LocalContext
import java.util.UUID
import kotlinx.coroutines.launch

private val SPEED_OPTIONS = listOf(0.75f, 1.0f, 1.1f, 1.2f, 1.25f, 1.5f, 1.75f, 2.0f)
private val TIMER_OPTIONS_MINUTES = listOf(5, 10, 15, 30, 60)

internal fun useCompactHorizontalPlayerLayout(widthDp: Float, heightDp: Float): Boolean =
    widthDp >= 600f && widthDp / heightDp >= 1.45f

internal fun chapterSheetInitialIndex(
    useParts: Boolean,
    currentIndex: Int?,
    currentPartIndex: Int,
    entryCount: Int,
): Int {
    if (entryCount <= 0) return 0
    val index = if (useParts) currentPartIndex else currentIndex ?: 0
    return index.coerceIn(0, entryCount - 1)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onLibrary: () -> Unit,
    onOpenBookmarks: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
) {
    val state by container.playbackController.state.collectAsStateWithLifecycle()
    val book by container.playbackController.currentBook.collectAsStateWithLifecycle()
    val sleepRemaining by container.sleepTimer.remainingMs.collectAsStateWithLifecycle()
    val sleepTimerStartPending by container.sleepTimerStartPending.collectAsStateWithLifecycle()
    val skipIntervalMs by container.skipIntervalMs.collectAsStateWithLifecycle()
    val b = book
    val playerMenuActions = playerOverflowActions(hasBook = b != null)
    val currentBookmarkViewModel: BookmarksViewModel? = b?.let { current ->
        androidx.lifecycle.viewmodel.compose.viewModel(
            key = "player-bookmarks-${current.id}",
            factory = BookmarksViewModel.factory(current),
        )
    }
    val bookmarkUiState by (currentBookmarkViewModel?.uiState ?: kotlinx.coroutines.flow.MutableStateFlow(BookmarksUiState()))
        .collectAsStateWithLifecycle()
    val bookmarkRecordState by (currentBookmarkViewModel?.recordState ?: kotlinx.coroutines.flow.MutableStateFlow(BookmarkRecordState()))
        .collectAsStateWithLifecycle()
    val bookmarkScope = rememberCoroutineScope()
    var editingBookmark by remember { mutableStateOf<com.omnitome.model.records.Bookmark?>(null) }
    var playerFeedback by remember { mutableStateOf(PlayerFeedbackState()) }
    val context = LocalContext.current
    val feedbackTimeoutMs = remember(context) {
        playerFeedbackTimeoutMs(recommendedTimeoutMs = recommendedPlayerFeedbackTimeoutMs(context))
    }

    LaunchedEffect(container.playbackController) {
        container.playbackController.navigationEvents.collect { event ->
            val contextRewindMs = event.contextRewindMs
            val destination = if (event.cause == "context_rewind" && contextRewindMs != null) {
                "Rewound ${contextRewindMs / 1000} seconds to recover context"
            } else if (event.wholeBookPositionMs >= 0L) {
                "Moved to ${formatTime(event.wholeBookPositionMs)}"
            } else {
                "Navigation completed"
            }
            playerFeedback = reducePlayerFeedback(
                current = playerFeedback,
                feedback = PlayerNavigationFeedback(
                    bookId = event.bookId,
                    cause = event.cause,
                    destinationMessage = destination,
                    eventId = event.eventId,
                ),
                nowElapsedMs = SystemClock.elapsedRealtime(),
                timeoutMs = feedbackTimeoutMs,
            )
        }
    }
    LaunchedEffect(playerFeedback.target?.eventId, playerFeedback.expiresAtElapsedMs, playerFeedback.phase) {
        if (playerFeedback.phase == PlayerFeedbackPhase.Undoing) return@LaunchedEffect
        val expiresAt = playerFeedback.expiresAtElapsedMs ?: return@LaunchedEffect
        val remaining = expiresAt - SystemClock.elapsedRealtime()
        if (remaining > 0L) kotlinx.coroutines.delay(remaining)
        playerFeedback = expirePlayerFeedback(playerFeedback, SystemClock.elapsedRealtime())
    }

    var showChapters by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showTimer by remember { mutableStateOf(false) }
    var showPlayerMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now listening", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = onLibrary) { Text("Library") }
                    if (playerMenuActions.isNotEmpty()) {
                        Box {
                            IconButton(
                                onClick = { showPlayerMenu = true },
                                modifier = Modifier.semantics { contentDescription = "Now Playing options" },
                            ) {
                                Icon(Icons.Filled.MoreVert, contentDescription = null)
                            }
                            DropdownMenu(
                                expanded = showPlayerMenu,
                                onDismissRequest = { showPlayerMenu = false },
                            ) {
                                playerMenuActions.forEach { action ->
                                    DropdownMenuItem(
                                        text = { Text(action.label) },
                                        onClick = {
                                            showPlayerMenu = false
                                            when (action) {
                                                PlayerOverflowAction.BOOKMARKS -> onOpenBookmarks()
                                                PlayerOverflowAction.HISTORY -> onOpenHistory()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (b == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Nothing is playing", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            PlayerContent(
                book = b,
                state = state,
                sleepRemainingMs = sleepRemaining,
                skipIntervalMs = skipIntervalMs,
                onRetry = container.playbackController::retry,
                onPlayPause = container.playbackController::playPause,
                onSeek = { position -> container.playbackController.seekTo(position, "scrub") },
                onSkip = container.playbackController::skip,
                onSpeed = container.playbackController::setSpeed,
                onShowChapters = { showChapters = true },
                onShowSpeed = { showSpeed = true },
                onShowTimer = { showTimer = true },
                playerFeedbackState = playerFeedback,
                onUndoNavigation = {
                    val pending = beginPlayerFeedbackUndo(playerFeedback)
                    if (pending != playerFeedback) {
                        playerFeedback = pending
                        bookmarkScope.launch {
                            val result = container.playbackController.undo()
                            val outcome = result.fold(
                                onSuccess = { PlayerFeedbackUndoOutcome.Success },
                                onFailure = { error ->
                                    if (error is UndoUnavailableException) {
                                        PlayerFeedbackUndoOutcome.Unavailable
                                    } else {
                                        PlayerFeedbackUndoOutcome.Error("Could not undo navigation")
                                    }
                                },
                            )
                            playerFeedback = finishPlayerFeedbackUndo(playerFeedback, outcome).let { finished ->
                                if (finished.phase == PlayerFeedbackPhase.Hidden) finished
                                else finished.copy(
                                    expiresAtElapsedMs = SystemClock.elapsedRealtime() + feedbackTimeoutMs,
                                )
                            }
                        }
                    }
                },
                bookmarkState = bookmarkUiState,
                onBookmark = {
                    currentBookmarkViewModel?.let { vm ->
                        bookmarkScope.launch { vm.saveCurrent(UUID.randomUUID().toString()) }
                    }
                },
                onRetryBookmark = {
                    currentBookmarkViewModel?.let { vm ->
                        bookmarkScope.launch { vm.saveCurrent(UUID.randomUUID().toString()) }
                    }
                },
                onEditBookmark = { editingBookmark = it },
                // Consume Scaffold's already-applied insets before adding the remaining bottom/IME
                // insets inside the scroll container; this keeps Android navigation buttons from
                // overlapping controls without double-padding nested Scaffolds.
                modifier = Modifier.padding(padding).consumeWindowInsets(padding),
            )
        }
    }

    if (showChapters && b != null) {
        ChaptersDialog(book = b, currentIndex = state.currentChapterIndex, currentPartIndex = state.currentPartIndex,
            onPart = { index -> container.playbackController.seekToPart(index, cause = "part"); showChapters = false }, onSeek = { ms ->
            container.playbackController.seekTo(ms, "chapter")
            showChapters = false
        }, onDismiss = { showChapters = false })
    }
    if (showSpeed) {
        SpeedDialog(current = state.playbackSpeed, onSelect = { speed ->
            container.playbackController.setSpeed(speed)
            showSpeed = false
        }, onDismiss = { showSpeed = false })
    }
    if (showTimer) {
        TimerDialog(
            remainingMs = sleepRemaining,
            isStartPending = sleepTimerStartPending,
            onSelect = { minutes ->
                container.startSleepTimer(minutes * 60_000L)
                showTimer = false
            },
            onCancelTimer = container::cancelSleepTimer,
            onDismiss = { showTimer = false },
        )
    }
    editingBookmark?.let { bookmark ->
        BookmarkEditor(
            bookmark = bookmark,
            positionLabel = com.omnitome.app.ui.records.bookmarkPositionLabel(
                bookmark,
                b,
                bookmarkRecordState.recordBook,
            ),
            onSave = { edited ->
                currentBookmarkViewModel?.let { vm -> bookmarkScope.launch { vm.edit(edited) } }
                editingBookmark = null
            },
            onDismiss = { editingBookmark = null },
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PlayerContent(
    book: Book,
    state: com.omnitome.playback.PlaybackState,
    sleepRemainingMs: Long,
    skipIntervalMs: Long,
    onRetry: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onSpeed: (Float) -> Unit,
    onShowChapters: () -> Unit,
    onShowSpeed: () -> Unit,
    onShowTimer: () -> Unit,
    playerFeedbackState: PlayerFeedbackState = PlayerFeedbackState(),
    onUndoNavigation: () -> Unit = {},
    bookmarkState: BookmarksUiState = BookmarksUiState(),
    onBookmark: () -> Unit = {},
    onRetryBookmark: () -> Unit = {},
    onEditBookmark: (com.omnitome.model.records.Bookmark) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val duration = state.wholeBookDurationMs
    val position = state.wholeBookPositionMs
    var scrubPosition by remember(book.id) { mutableStateOf<Float?>(null) }
    val shownPosition = scrubPosition?.toLong() ?: position
    val chapterLabel = state.currentChapterIndex
        ?.let { book.chapters.getOrNull(it)?.title }
        ?: book.parts.getOrNull(state.currentPartIndex)?.title
        ?: ""
    val locationLabel = if (usesParts(book)) {
        "Part ${state.currentPartIndex + 1}" + chapterLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    } else {
        "Chapter ${(state.currentChapterIndex ?: 0) + 1}" + chapterLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
    val horizontalLayout = useCompactHorizontalPlayerLayout(maxWidth.value, maxHeight.value)
    val artworkSize = if (horizontalLayout) {
        minOf(maxWidth * 0.38f, maxHeight * 0.72f, 220.dp).coerceAtLeast(96.dp)
    } else {
        minOf(maxWidth - 48.dp, maxHeight * 0.36f, 320.dp).coerceAtLeast(96.dp)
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

        Spacer(Modifier.height(24.dp))

        if (duration > 0L) {
            Text("Book progress", style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.Start))
            Slider(
                value = shownPosition.toFloat().coerceIn(0f, duration.toFloat()),
                onValueChange = { scrubPosition = it },
                valueRange = 0f..duration.toFloat(),
                onValueChangeFinished = { scrubPosition?.let { onSeek(it.toLong()) }; scrubPosition = null },
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(shownPosition), style = MaterialTheme.typography.labelMedium)
                Text(formatTimeLeft(shownPosition, duration, state.playbackSpeed), style = MaterialTheme.typography.labelMedium)
            }
        } else {
            Text("Part elapsed · ${formatTime(state.currentPartPositionMs)}", style = MaterialTheme.typography.labelMedium)
        }
        if (state.isBuffering) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Buffering…", style = MaterialTheme.typography.bodySmall)
        }
        if (state.hasError) Column {
            Text(state.errorMessage ?: "Playback could not continue.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text("Retry playback") }
        }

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
            RoundControl(onClick = { onSkip(-skipIntervalMs) }, size = 64.dp, label = "Skip back ${skipIntervalMs / 1000} seconds") { Text("↶ ${skipIntervalMs / 1000}") }
            RoundControl(
                onClick = when (transportAction) {
                    PlaybackAction.Retry -> onRetry
                    PlaybackAction.Loading -> ({})
                    else -> onPlayPause
                },
                size = 84.dp,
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
                    )
                }
            }
            RoundControl(onClick = { onSkip(skipIntervalMs) }, size = 64.dp, label = "Skip forward ${skipIntervalMs / 1000} seconds") { Text("${skipIntervalMs / 1000} ↷") }
        }

        Spacer(Modifier.height(24.dp))

        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            FilledTonalButton(onClick = onBookmark, enabled = bookmarkActionEnabled(bookmarkState)) {
                Text(if (bookmarkState.isSaving) "Saving…" else "Bookmark")
            }
            FilledTonalButton(onClick = onShowChapters) { Text(if (usesParts(book)) "Parts" else "Chapters") }
            FilledTonalButton(onClick = onShowSpeed) { Text(formatSpeed(state.playbackSpeed)) }
            FilledTonalButton(onClick = onShowTimer) {
                Text(if (sleepRemainingMs > 0L) "Timer ${formatTime(sleepRemainingMs)}" else "Timer")
            }
        }
    }
    }
}

@Composable
private fun PlayerFeedbackHost(
    playerState: PlayerFeedbackState,
    bookmarkState: BookmarksUiState,
    onUndo: () -> Unit,
    onEdit: (com.omnitome.model.records.Bookmark) -> Unit,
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
    Column(modifier) {
        Text(book.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        book.author?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(4.dp))
        Text(locationLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BookmarkFeedbackSlot(
    state: BookmarksUiState,
    onEdit: (com.omnitome.model.records.Bookmark) -> Unit,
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
        color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(size).semantics { label?.let { contentDescription = it } },
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) { content() }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ChaptersDialog(
    book: Book,
    currentIndex: Int?,
    currentPartIndex: Int,
    onPart: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val useParts = usesParts(book)
    val entries = if (!useParts) book.chapters
    else book.parts.mapIndexed { i, part ->
        com.omnitome.model.Chapter(
            id = part.id,
            title = part.title,
            startMs = book.wholeBookPosition(i, 0L),
            endMs = book.wholeBookPosition(i, part.durationMs.coerceAtLeast(0L)),
        )
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = chapterSheetInitialIndex(
            useParts = useParts,
            currentIndex = currentIndex,
            currentPartIndex = currentPartIndex,
            entryCount = entries.size,
        ),
    )
    ModalBottomSheet(onDismissRequest = onDismiss) {
        SheetHeader(title = if (!useParts) "Chapters" else "Parts", onDismiss = onDismiss)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().height(420.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
        ) {
            itemsIndexed(entries, key = { _, e -> e.id }) { index, entry ->
                val selected = index == if (useParts) currentPartIndex else currentIndex
                Surface(
                    onClick = { if (useParts) onPart(index) else onSeek(entry.startMs) },
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${index + 1}", modifier = Modifier.width(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.title,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val duration = (entry.endMs - entry.startMs).coerceAtLeast(0L)
                            if (duration > 0L) {
                                Text(
                                    formatTime(duration),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (selected) Icon(Icons.Filled.Check, contentDescription = "Current chapter", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun SpeedDialog(current: Float, onSelect: (Float) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        SheetHeader(title = "Playback speed", onDismiss = onDismiss)
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SPEED_OPTIONS.forEach { speed ->
                val selected = kotlin.math.abs(speed - current) < 0.001f
                FilterChip(
                    selected = selected,
                    onClick = { onSelect(speed) },
                    label = { Text(formatSpeed(speed)) },
                    leadingIcon = if (selected) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else null,
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun SheetHeader(title: String, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) {
            Icon(Icons.Filled.Close, contentDescription = "Close")
        }
    }
}

@Composable
private fun TimerDialog(
    remainingMs: Long,
    isStartPending: Boolean,
    onSelect: (Int) -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TIMER_OPTIONS_MINUTES.forEach { minutes ->
                    TextButton(onClick = { onSelect(minutes) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${minutes} minutes")
                    }
                }
                if (remainingMs > 0L || isStartPending) {
                    OutlinedButton(onClick = onCancelTimer, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancel timer")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun usesParts(book: Book): Boolean = book.chapters.isEmpty() ||
    (book.parts.size > 1 && book.chapters.size == book.parts.size && book.chapters.map { it.title } == book.parts.map { it.title })
