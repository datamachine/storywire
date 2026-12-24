package app.storywire.player.ui.player

import android.os.SystemClock
import app.storywire.player.catalog.controls
import app.storywire.player.catalog.routine
import app.storywire.player.catalog.sleepBoundaries
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.formatTime
import app.storywire.player.ui.sync.ProgressSyncConflictBanner
import app.storywire.player.ui.records.BookmarkEditor
import app.storywire.player.ui.records.BookmarkRecordState
import app.storywire.player.ui.records.BookmarksUiState
import app.storywire.player.ui.records.BookmarksViewModel
import app.storywire.playback.UndoUnavailableException
import java.util.UUID
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onLibrary: () -> Unit,
    onBookDetails: (String) -> Unit,
    onOpenBookmarks: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
) {
    val state by container.playbackController.state.collectAsStateWithLifecycle()
    val book by container.playbackController.currentBook.collectAsStateWithLifecycle()
    val sleepRemaining by container.sleepTimer.remainingMs.collectAsStateWithLifecycle()
    val inGrace by container.sleepTimer.inGrace.collectAsStateWithLifecycle()
    val sleepTimerStartPending by container.sleepTimerStartPending.collectAsStateWithLifecycle()
    val showFinishTimes by container.preferencesStore.showFinishTimes.collectAsStateWithLifecycle(initialValue = false)
    val transport by container.activeTransport.collectAsStateWithLifecycle()
    val b = book
    val personal by container.listening.settings.collectAsStateWithLifecycle()
    val bedtime by container.bedtime.collectAsStateWithLifecycle()
    DimPlayer(bedtime?.dim == true)
    var showPreferences by remember(b?.id) { mutableStateOf(false) }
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
    var editingBookmark by remember { mutableStateOf<app.storywire.model.records.Bookmark?>(null) }
    var playerFeedback by remember { mutableStateOf(PlayerFeedbackState()) }
    val context = LocalContext.current
    val feedbackTimeoutMs = remember(context) {
        playerFeedbackTimeoutMs(recommendedTimeoutMs = recommendedPlayerFeedbackTimeoutMs(context))
    }

    LaunchedEffect(currentBookmarkViewModel, bookmarkUiState.savedBookmark?.id, bookmarkUiState.bookmarkSaved) {
        if (bookmarkUiState.bookmarkSaved) {
            kotlinx.coroutines.delay(feedbackTimeoutMs)
            currentBookmarkViewModel?.dismissSavedMessage()
        }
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
    var showAudio by remember(b?.id) { mutableStateOf(false) }
    var notePosition by remember(b?.id) { mutableStateOf<Long?>(null) }
    var showTimer by remember(b?.id) { mutableStateOf(false) }
    var showRecovery by remember(b?.id) { mutableStateOf(false) }
    val recovery = b?.let { current ->
        key(current.id) {
            val point by remember(current.id) { container.preferencesStore.books.recovery(current.id) }
                .collectAsStateWithLifecycle(initialValue = null)
            point?.takeIf { saved ->
                val stop = saved.stop
                saved.start.partIndex in current.parts.indices &&
                    (stop == null || stop.partIndex in current.parts.indices)
            }
        }
    }
    var showPlayerMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now listening", style = MaterialTheme.typography.titleMedium, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (b?.sourceRef != null) {
                        key(b.id) {
                            PlayerDownloadButton(container, b) { onBookDetails(b.id) }
                        }
                        IconButton(onClick = onLibrary) {
                            Icon(Icons.AutoMirrored.Filled.LibraryBooks, "Library")
                        }
                    } else {
                        TextButton(onClick = onLibrary) { Text("Library") }
                    }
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
                                if (b != null) {
                                    DropdownMenuItem(
                                        text = { Text("Book details") },
                                        onClick = { showPlayerMenu = false; onBookDetails(b.id) },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Book preferences") },
                                    onClick = { showPlayerMenu = false; showPreferences = true },
                                )
                                playerMenuActions.forEach { action ->
                                    DropdownMenuItem(
                                        text = { Text(action.label) },
                                        onClick = {
                                            showPlayerMenu = false
                                            when (action) {
                                                PlayerOverflowAction.BOOKMARKS -> onOpenBookmarks()
                                                PlayerOverflowAction.HISTORY -> onOpenHistory()
                                                PlayerOverflowAction.AUDIO -> showAudio = true
                                                PlayerOverflowAction.NOTES -> notePosition = state.wholeBookPositionMs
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
            val syncFlow = remember(b.id) { container.progressSyncRepository.observe(b.id) }
            val syncState by syncFlow.collectAsStateWithLifecycle(initialValue = null)
            var syncResolving by remember(b.id) { mutableStateOf(false) }
            var syncError by remember(b.id) { mutableStateOf<String?>(null) }
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                syncState?.conflict?.let { conflict ->
                    ProgressSyncConflictBanner(
                        conflict = conflict,
                        resolving = syncResolving,
                        error = syncError,
                        onKeepLocal = {
                            if (!syncResolving) {
                                bookmarkScope.launch {
                                    syncResolving = true
                                    syncError = null
                                    container.progressSyncCoordinator.resolveConflictKeepLocal(b.id)
                                        .onFailure { error ->
                                            syncError = error.message ?: "Could not keep this device's position"
                                        }
                                    syncResolving = false
                                }
                            }
                        },
                        onUseServer = {
                            if (!syncResolving) {
                                bookmarkScope.launch {
                                    syncResolving = true
                                    syncError = null
                                    container.progressSyncCoordinator.resolveConflictUseServer(b.id)
                                        .onFailure { error ->
                                            syncError = error.message ?: "Could not move to the server position"
                                        }
                                    syncResolving = false
                                }
                            }
                        },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                PlayerContent(
                    book = b,
                    state = state,
                    showFinishTimes = showFinishTimes,
                    sleepRemainingMs = sleepRemaining,
                    skipIntervalMs = transport.backMs,
                    forwardMs = transport.forwardMs,
                    onRetry = container.playbackController::retry,
                    onPlayPause = container.playbackController::playPause,
                    onSeek = { target, cause ->
                        if (target.partIndex == null) {
                            container.playbackController.seekTo(target.positionMs, cause)
                        } else {
                            container.playbackController.seekToPart(target.partIndex, target.positionMs, cause)
                        }
                    },
                    onSkip = container.playbackController::skip,
                    inGrace = inGrace,
                    onSleepRecovery = if (recovery?.stop != null && !recovery.dismissed) {
                        { showRecovery = true }
                    } else null,
                    onBookDetails = { onBookDetails(b.id) },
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
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showChapters && b != null) {
        ChaptersDialog(book = b, currentIndex = state.currentChapterIndex, currentPartIndex = state.currentPartIndex,
            onPart = { index -> container.playbackController.seekToPart(index, cause = "part"); showChapters = false }, onSeek = { ms ->
            container.playbackController.seekTo(ms, "chapter")
            showChapters = false
        }, onDismiss = { showChapters = false })
    }
    if (showPreferences && b != null) RoutineEditor(container, b.id) { showPreferences = false }
    if (showAudio && b != null) AudioDialog(container.listening, b.id) { showAudio = false }
    if (b != null) notePosition?.let { position ->
        StoryNotebook(container.listening, b.id, position, { notePosition = null }) { target ->
            container.playbackController.seekTo(target, "story_note")
            notePosition = null
        }
    }
    if (showSpeed && b != null) {
        SpeedDialog(current = state.playbackSpeed, bedtime = bedtime?.speed != null, onSelect = { speed ->
            container.changeBookSpeed(b.id, speed)
            if (speed == null) showSpeed = false
        }, onDismiss = { showSpeed = false })
    }
    if (showTimer && b != null) {
        val settings by remember(container) { container.preferencesStore.shakeSettings }
            .collectAsStateWithLifecycle(initialValue = null)
        TimerDialog(
            settings = personal.controls(b.id).shake ?: settings,
            separateShake = personal.controls(b.id).shake != null,
            favoriteMinutes = personal.routine(b.id).favoriteMinutes,
            boundaries = b.sleepBoundaries(state.wholeBookPositionMs),
            useParts = usesParts(b),
            onBoundary = { container.stopAtChapter(it); showTimer = false },
            onPreferences = { showTimer = false; showPreferences = true },
            onSettings = container::saveShakeSettings,
            inGrace = inGrace,
            remainingMs = sleepRemaining,
            isStartPending = sleepTimerStartPending,
            onSelect = { minutes ->
                container.startSleepTimer(minutes * 60_000L)
                showTimer = false
            },
            onExtend = { container.extendSleepTimer(5 * 60_000L) },
            onCancelTimer = {
                container.cancelSleepTimer()
                showTimer = false
            },
            onRecovery = if (recovery == null) null else ({
                showTimer = false
                showRecovery = true
            }),
            onDismiss = { showTimer = false },
        )
    }
    if (showRecovery && recovery != null && b != null) {
        fun closeRecovery() {
            showRecovery = false
            if (recovery.stop != null) container.dismissSleepRecovery(b.id)
        }
        SleepRecoveryDialog(
            point = recovery,
            durations = b.parts.map { it.durationMs },
            onSeek = { target ->
                if (container.playbackController.currentBookId() == b.id) {
                    container.playbackController.seekToPart(target.partIndex, target.offsetMs, cause = "sleep_recovery")
                }
                closeRecovery()
            },
            onHistory = {
                closeRecovery()
                onOpenHistory()
            },
            onDismiss = ::closeRecovery,
        )
    }
    editingBookmark?.let { bookmark ->
        BookmarkEditor(
            bookmark = bookmark,
            positionLabel = app.storywire.player.ui.records.bookmarkPositionLabel(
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
