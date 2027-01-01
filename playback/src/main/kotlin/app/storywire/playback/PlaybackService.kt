package app.storywire.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.LibraryResult
import androidx.media3.common.MediaItem
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import app.storywire.model.Book
import app.storywire.model.records.Bookmark
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import java.util.LinkedHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/** Owns playable media, recording order, and authenticated source sessions. */
@UnstableApi
class PlaybackService : MediaLibraryService() {
    private val artworkRoot by lazy { Uri.parse("content://$packageName.carart/books") }

    // Only the player-facing copy uses the car provider. Keep the original cover in storage.
    private fun Book.forMediaSession() = copy(
        cover = artworkRoot.buildUpon().appendPath("now-playing").appendPath(id).build(),
    )

    private val catalog = MutableStateFlow<Map<String, List<CarEntry>>>(emptyMap())
    private lateinit var catalogPlayer: CatalogPlayer
    private val carChapters = MutableStateFlow(false)
    private var embeddedBook: Book? = null

    private fun discoverChapters(player: Player) {
        val book = recordingPlayer?.currentBook() ?: return
        val item = player.currentMediaItem ?: return
        if (book.id != MediaItems.catalogBookId(item) || book.parts.singleOrNull()?.id != item.mediaId) return
        if (book.chapters.isNotEmpty() || (embeddedBook?.id == book.id && embeddedBook?.parts == book.parts)) return
        val chapters = embeddedChapters(book.id, book.totalDurationMs, player.currentTracks.chapterMarkers())
        if (chapters.isEmpty()) return
        embeddedBook = book.copy(chapters = chapters)
        serviceScope.launch { dependencies.onEmbeddedChapters(book, chapters) }
    }

    private fun activeSessionBook(player: RecordingPlayer): Book? {
        val book = player.currentBook() ?: return null
        val item = player.currentMediaItem ?: return null
        if (book.id != MediaItems.catalogBookId(item)) return null
        return embeddedBook?.takeIf { it.id == book.id && it.parts == book.parts && book.chapters.isEmpty() } ?: book
    }

    private suspend fun moveChapter(forward: Boolean): SessionResult {
        val player = recordingPlayer ?: return SessionResult(SessionError.ERROR_INVALID_STATE)
        val book = activeSessionBook(player) ?: return SessionResult(SessionError.ERROR_INVALID_STATE)
        val target = book.carChapterTarget(
            index = player.currentMediaItemIndex,
            offsetMs = player.currentPosition,
            playing = player.isPlaying,
            forward = forward,
        ) ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
        return seekFromCar(player, book, target, "external_chapter")
    }

    private suspend fun seekFromCar(
        player: RecordingPlayer,
        book: Book,
        target: PlayerSeek,
        cause: String,
    ): SessionResult {
        val request = RecordingSeekRequest.absolute(
            operationId = java.util.UUID.randomUUID().toString(),
            mediaItemIndex = target.partIndex ?: book.partIndexForPosition(target.positionMs),
            positionMs = if (target.partIndex != null) target.positionMs else book.offsetInPart(target.positionMs),
            cause = cause,
        )
        val result = player.recordedSeek(request) { activeSessionBook(player) === book }
        return SessionResult(if (result.isSuccess) SessionResult.RESULT_SUCCESS else SessionError.ERROR_IO)
    }

    private val browserRows = CarBrowser()
    private var showFinish = false
    private var notice: String? = null
    private var noticeJob: Job? = null

    private fun showNotice(text: String) {
        noticeJob?.cancel()
        notice = text
        updateDashboard()
        noticeJob = serviceScope.launch {
            delay(3_000L)
            notice = null
            updateDashboard()
        }
    }

    private suspend fun nextCarBook(): SessionResult {
        val player = recordingPlayer ?: return SessionResult(SessionError.ERROR_INVALID_STATE)
        val active = activeSessionBook(player) ?: return SessionResult(SessionError.ERROR_INVALID_STATE)
        val id = browserRows.nextId(active) ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
        val selection = withContext(Dispatchers.IO) { dependencies.carSelection(id) }
            ?: return SessionResult(SessionError.ERROR_IO)
        if (selection.book.id != id) return SessionResult(SessionError.ERROR_BAD_VALUE)
        return withContext(Dispatchers.IO) {
            transitionGuard.withTransition {
                val valid = withContext(Dispatchers.Main.immediate) {
                    activeSessionBook(player) === active && browserRows.nextId(active) == id
                }
                if (!valid) return@withTransition SessionResult(SessionError.ERROR_INVALID_STATE)
                loadBook(player, selection.book, selection.partIndex, selection.partOffsetMs, selection.speed, startPlaying = true)
                dependencies.onPlaybackStopped()
                SessionResult(SessionResult.RESULT_SUCCESS)
            }
        }
    }

    private val carConnected = MutableStateFlow(false)
    private var dashboardJob: Job? = null

    // Some hosts disable Play until the session has a current item.
    private suspend fun prepareCarResume() {
        if (recordingPlayer?.currentBook() != null) return
        try {
            val selection = dependencies.lastSelection() ?: return
            transitionGuard.withTransition {
                val player = recordingPlayer ?: return@withTransition
                if (carConnected.value && player.currentBook() == null) {
                    loadSelection(player, selection)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Leave browsing available if the previous source is unreachable.
        }
    }

    private suspend fun loadSelection(player: RecordingPlayer, selection: CarSelection) {
        loadBook(
            player, selection.book, selection.partIndex, selection.partOffsetMs,
            selection.speed, startPlaying = false,
        )
    }

    private fun updateDashboard() {
        dashboardJob?.cancel()
        dashboardJob = serviceScope.launch {
            do {
                val player = recordingPlayer ?: return@launch
                val active = activeSessionBook(player)
                val book = active.takeIf { carConnected.value }
                if (browserRows.book.value?.id != book?.id) {
                    noticeJob?.cancel()
                    notice = null
                }
                browserRows.book.value = book
                carChapters.value = book?.hasChapterNavigation() == true
                val display = book?.carDisplay(
                    player.currentMediaItemIndex, player.currentPosition, player.playbackParameters.speed,
                    finish = if (showFinish) { remaining ->
                        android.text.format.DateFormat.getTimeFormat(this@PlaybackService)
                            .format(java.util.Date(System.currentTimeMillis() + remaining))
                    } else null,
                    notice = notice,
                )
                catalogPlayer.setDashboard(display ?: active?.phoneDisplay(
                    player.currentMediaItemIndex, player.currentPosition, player.playbackParameters.speed,
                ))
                if (active == null) return@launch
                when {
                    player.isPlaying -> delay(5_000L)
                    showFinish && book != null && book.totalDurationMs > 0 -> delay(60_000L)
                    else -> return@launch
                }
            } while (true)
        }
    }

    private var mediaSession: MediaLibrarySession? = null
    private var disconnectRouteMonitor: (() -> Unit)? = null
    private var exoPlayer: ExoPlayer? = null
    private var recordingPlayer: RecordingPlayer? = null
    private class Stream(val owner: RemoteSessionIdentity)
    @Volatile private var completedSource: DirectPlaySource? = null
    private val streaming = MutableStateFlow<Stream?>(null)
    private var remotePlayback: RemoteSessionIdentity?
        get() = streaming.value?.owner
        set(value) { streaming.value = value?.let(::Stream) }
    @Volatile
    private var remoteRecoveryUsed = false
    @Volatile
    private var recoveringRemotePlayback = false
    @Volatile
    private var stoppingPlayback = false
    /** Serializes source negotiation, playlist replacement, recovery, and stop transitions. */
    private val transitionGuard = PlaybackTransitionGuard()
    private lateinit var dependencies: PlaybackServiceDependencies
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recordingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bookmarkResults = object : LinkedHashMap<String, Bookmark>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bookmark>?): Boolean = size > 32
    }

    override fun onCreate() {
        super.onCreate()
        dependencies = application as? PlaybackServiceDependencies
            ?: error("Application must provide playback dependencies")
        val dataSourceFactory = DefaultDataSource.Factory(
            this,
            DynamicRemoteDataSourceFactory { remotePlayback?.directSource ?: completedSource },
        )
        val renderers = NarrationRenderers(this)
        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dataSourceFactory)
                .setLoadErrorHandlingPolicy(StreamRetryPolicy { remotePlayback != null }))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exoPlayer = player
        var audioJob: kotlinx.coroutines.Job? = null
        var audioBook: String? = null
        player.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                discoverChapters(player)
                updateDashboard()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.let(MediaItems::catalogBookId)
                if (id == audioBook) return
                if (embeddedBook?.id != id) embeddedBook = null
                audioBook = id
                audioJob?.cancel()
                if (id == null) {
                    renderers.settings = app.storywire.model.ListeningAudio()
                    player.skipSilenceEnabled = false
                    return
                }
                audioJob = serviceScope.launch {
                    dependencies.listeningAudio(id).collect { audio ->
                        renderers.settings = audio
                        player.skipSilenceEnabled = audio.shortenSilence
                    }
                }
            }
        })
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val monitor = BluetoothResume(this, player) { dependencies.transport().resumeBluetooth }
            monitor.start()
            disconnectRouteMonitor = monitor::close
        }
        var bedtimeGain = 1f
        var fadeGain = player.volume
        serviceScope.launch {
            dependencies.bedtimeVolume().collect { gain ->
                bedtimeGain = gain
                player.volume = fadeGain * bedtimeGain
            }
        }
        serviceScope.launch {
            applySleepFade(
                remainingMs = dependencies.sleepRemainingMs(),
                readVolume = { fadeGain },
                setVolume = { fadeGain = it; player.volume = it * bedtimeGain },
                isPlaying = { player.isPlaying },
            )
        }

        val coordinator = RecordingCoordinator(
            repository = dependencies.recordsRepository(),
            scope = recordingScope,
        )
        val recording = RecordingPlayer(
            delegate = player,
            coordinator = coordinator,
            scope = recordingScope,
            onExternalStop = ::requestExternalStop,
            onNavigationCompleted = ::broadcastNavigationCompleted,
            contextRewindEnabled = { dependencies.contextRewindEnabled() },
            transport = dependencies::transport,
        )
        recordingPlayer = recording
        dependencies.offlinePlaybackResolver()?.let { offline ->
            serviceScope.launch(Dispatchers.IO) {
                streaming.collectLatest { stream ->
                    val owner = stream?.owner ?: return@collectLatest
                    val id = owner.catalogBookId ?: return@collectLatest
                    offline.completedGeneration(id).collect { generation ->
                        if (generation == null) return@collect
                        try {
                            val book = dependencies.recordingBook(id) ?: return@collect
                            val files = offline.localParts(book) ?: return@collect
                            val parts = owner.session.parts
                            val expected = book.parts.map { (it.resource as? app.storywire.model.PlaybackResource.Source)?.ref }
                            if (parts.map { it.ref } != expected) return@collect
                            transitionGuard.withTransitionIfActive {
                                if (!owner.matchesCurrent(remotePlayback) ||
                                    offline.completedGeneration(id).first() != generation
                                ) return@withTransitionIfActive
                                val direct = owner.directSource.takeIf { it.publish(parts.map { part -> part.uri }, files) }
                                if (direct != null || recording.switchToDownload(book, MediaItems.forLocalBook(book.forMediaSession(), files))) {
                                    completedSource = direct
                                    withContext(kotlinx.coroutines.NonCancellable) {
                                        remotePlayback = null
                                        owner.resolver.closeSession(owner.session)
                                    }
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            android.util.Log.w("Storywire", "Could not switch to the completed download")
                        }
                    }
                }
            }
        }

        catalogPlayer = CatalogPlayer(recording)
        val sessionBuilder = MediaLibrarySession.Builder(this, catalogPlayer, SessionCallback())
        launchPendingIntent()?.let(sessionBuilder::setSessionActivity)
        val session = sessionBuilder.build()
        mediaSession = session
        serviceScope.launch {
            browserRows.observe(dependencies) { folder, count ->
                session.notifyChildrenChanged(folder, count, null)
            }
        }
        serviceScope.launch {
            dependencies.showFinishTimes().collect {
                showFinish = it
                if (carConnected.value) updateDashboard()
            }
        }
        serviceScope.launch {
            carConnected.collectLatest { connected ->
                updateDashboard()
                if (connected) {
                    serviceScope.launch(Dispatchers.IO) { prepareCarResume() }
                    combine(
                        dependencies.transportChanges(), carChapters, browserRows.hasNext, ::carButtons,
                    ).collect { buttons ->
                        session.setMediaButtonPreferences(buttons)
                    }
                } else {
                    session.setMediaButtonPreferences(emptyList())
                }
            }
        }
        serviceScope.launch {
            dependencies.carCatalog().collect { next ->
                val old = catalog.value
                catalog.value = next
                (old.keys + next.keys).filter { old[it] != next[it] }.forEach { id ->
                    mediaSession?.notifyChildrenChanged(id, next[id].orEmpty().size, null)
                }
            }
        }

        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val changed = events.containsAny(
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                )
                if (changed) updateDashboard()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_IDLE &&
                    player.playerError == null &&
                    remotePlayback != null &&
                    !recoveringRemotePlayback &&
                    !stoppingPlayback
                ) {
                    closeRemoteSession()
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (remotePlayback != null && !remoteRecoveryUsed && !recoveringRemotePlayback) {
                    recoverRemotePlayback()
                }
            }
        })

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("playback")
                .setChannelName(R.string.playback_channel_name)
                .setNotificationId(1001)
                .build().apply { setSmallIcon(R.drawable.ic_stat_storywire) },
        )
    }

    // The platform browser binds with a legacy placeholder. Check individual callers in onConnect.
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    private fun broadcastNavigationCompleted(event: PlaybackNavigationEvent) {
        serviceScope.launch {
            val session = mediaSession ?: return@launch
            session.connectedControllers.filter { it.uid == applicationInfo.uid }.forEach { controller ->
                session.sendCustomCommand(
                    controller,
                    SessionCommand(RecordingCommands.NAVIGATION_COMPLETED, Bundle.EMPTY),
                    RecordingCommands.navigationCompleted(event),
                )
            }
        }
    }

    override fun onDestroy() {
        revokeUriPermission(artworkRoot, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        disconnectRouteMonitor?.invoke()
        if (::dependencies.isInitialized) dependencies.onPlaybackStopped()
        // Invalidate queued transitions before waiting for the boundary. A transition that is
        // already in flight may finish, but it cannot start a new player operation after this
        // point; teardown owns the next boundary entry.
        transitionGuard.beginTeardown()
        // onDestroy runs on the player's application looper. Capture synchronously while that
        // looper is available, then flush using the immutable value so teardown never waits for
        // a snapshot posted back to this blocked looper.
        val recording = recordingPlayer
        val finalSnapshot = recording?.captureSnapshot()
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_DRAIN_MS) {
                transitionGuard.withTeardown {
                    stoppingPlayback = true
                    try {
                        try {
                            recording?.stopAndFlush(finalSnapshot, clearPlayer = false)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Teardown is best effort; periodic writes are the primary durability path.
                        }
                        try {
                            closeRemoteSessionAndWait()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Session expiry also handles a remote close that cannot finish here.
                        }
                    } finally {
                        stoppingPlayback = false
                    }
                }
            }
        }
        recording?.stopAndClearNow()
        recording?.close()
        recordingPlayer = null
        mediaSession?.release()
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
        serviceScope.cancel()
        recordingScope.cancel()
        super.onDestroy()
    }

    private inner class SessionCallback : MediaLibrarySession.Callback {
        private fun canBrowse(session: MediaSession, controller: MediaSession.ControllerInfo): Boolean =
            controller.uid == applicationInfo.uid || session.isAutoCompanionController(controller) ||
                session.isAutomotiveController(controller)

        @Suppress("DEPRECATION")
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val event = intent.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT)
            if (event?.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_NEXT &&
                event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                dependencies.extendFromHeadset()
            ) return true
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ) = Futures.immediateFuture(
            if (canBrowse(session, browser)) LibraryResult.ofItem(carRoot.mediaItem(artworkRoot), params)
            else LibraryResult.ofError<MediaItem>(SessionError.ERROR_PERMISSION_DENIED),
        )

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (!canBrowse(session, browser) || page < 0 || pageSize <= 0) {
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
            return serviceScope.future {
                val rows = if (parentId == carRoot.id) carFolders else browserRows.rows(parentId) ?: run {
                    val ready = withTimeoutOrNull(5_000L) { catalog.first { it.isNotEmpty() } }
                    ready?.get(parentId).orEmpty()
                }
                pageResult(rows, page, pageSize, params)
            }
        }

        private fun pageResult(
            rows: List<CarEntry>,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): LibraryResult<ImmutableList<MediaItem>> {
            val start = (page.toLong() * pageSize).coerceAtMost(rows.size.toLong()).toInt()
            val end = (start.toLong() + pageSize).coerceAtMost(rows.size.toLong()).toInt()
            return LibraryResult.ofItemList(rows.subList(start, end).map { it.mediaItem(artworkRoot) }, params)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            if (!canBrowse(session, browser)) {
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_PERMISSION_DENIED))
            }
            return serviceScope.future {
                val count = dependencies.carSearch(query).size
                session.notifySearchResultChanged(browser, query, count, params)
                LibraryResult.ofVoid(params)
            }
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (!canBrowse(session, browser) || page < 0 || pageSize <= 0) {
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
            return serviceScope.future {
                pageResult(dependencies.carSearch(query), page, pageSize, params)
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val row = if (!canBrowse(session, browser)) null else
                browserRows.book.value?.let { browserRows.jump(mediaId, it)?.entry }
                    ?: (sequenceOf(carRoot) + carFolders.asSequence() + catalog.value.values.asSequence().flatten())
                        .firstOrNull { it.id == mediaId }
            return Futures.immediateFuture(
                if (row == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                else LibraryResult.ofItem(row.mediaItem(artworkRoot), null),
            )
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val item = mediaItems.singleOrNull()
            if (!canBrowse(mediaSession, controller) || item == null) {
                return Futures.immediateFailedFuture(IllegalArgumentException("Select one catalog book"))
            }
            val query = item.requestMetadata.searchQuery?.trim()
            if (query == null && (item.mediaId.startsWith("chapter/") || item.mediaId.startsWith("bookmark/"))) {
                return serviceScope.future {
                    val player = requireNotNull(recordingPlayer)
                    val book = requireNotNull(activeSessionBook(player))
                    val jump = requireNotNull(browserRows.jump(item.mediaId, book))
                    val cause = if (item.mediaId.startsWith("chapter/")) "external_chapter" else "bookmark"
                    check(seekFromCar(player, book, jump.target, cause).resultCode == SessionResult.RESULT_SUCCESS)
                    MediaSession.MediaItemsWithStartPosition(listOf(catalogPlayer.handledSelection), 0, 0L)
                }
            }
            return selectBook(resume = query == "") {
                val id = when {
                    query == null -> item.mediaId
                    query.isEmpty() -> return@selectBook dependencies.lastSelection()
                    else -> {
                        val matches = dependencies.carSearch(query)
                        val match = matches.singleOrNull { it.title.equals(query, ignoreCase = true) }
                            ?: matches.singleOrNull() ?: return@selectBook null
                        match.id
                    }
                }
                require(id.startsWith("book/"))
                dependencies.carSelection(id.removePrefix("book/"))?.takeIf { id == "book/${it.book.id}" }
            }
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (!canBrowse(mediaSession, controller) && !controller.isTrusted) {
                return Futures.immediateFailedFuture(SecurityException())
            }
            return selectBook(resume = true, preview = !isForPlayback) { dependencies.lastSelection() }
        }

        private fun selectBook(
            resume: Boolean,
            preview: Boolean = false,
            resolve: suspend () -> CarSelection?,
        ) = serviceScope.future(Dispatchers.IO) {
            try {
                val selection = requireNotNull(resolve())
                val book = selection.book
                if (preview) {
                    val entry = CarEntry("book/${book.id}", book.title, book.author, playable = true)
                    return@future MediaSession.MediaItemsWithStartPosition(
                        listOf(entry.mediaItem(artworkRoot)), 0, selection.positionMs,
                    )
                }
                transitionGuard.withTransition {
                    val player = requireNotNull(recordingPlayer)
                    val current = player.currentBook()
                    // A phone or car selection may have won the race during a cold resume.
                    if (resume && current != null) return@withTransition
                    if (current?.id != book.id || book.progress?.isComplete == true) {
                        loadSelection(player, selection)
                        dependencies.onPlaybackStopped()
                    }
                }
                MediaSession.MediaItemsWithStartPosition(listOf(catalogPlayer.handledSelection), 0, 0L)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw IllegalStateException("Unable to prepare a catalog book")
            }
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            if (!canBrowse(session, controller) && !controller.isTrusted) {
                return MediaSession.ConnectionResult.reject()
            }
            val defaults = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).build()
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            builder.setAvailablePlayerCommands(
                PlaybackCommandPolicy.withoutPlaylistMutation(defaults.availablePlayerCommands),
            )
            if (canBrowse(session, controller)) {
                if (controller.uid != applicationInfo.uid) {
                    carConnected.value = true
                    grantUriPermission(
                        controller.packageName,
                        artworkRoot,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
                    )
                }
                builder.setAvailablePlayerCommands(defaults.availablePlayerCommands.buildUpon()
                    .add(Player.COMMAND_SET_MEDIA_ITEM).remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).build())
                val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    .add(CarCommands.nextBook)
                    .add(CarCommands.speed)
                    .add(CarCommands.bookmark)
                    .add(CarCommands.previous)
                    .add(CarCommands.next)
                if (controller.uid == applicationInfo.uid) commands.addSessionCommands(RecordingCommands.commands)
                builder.setAvailableSessionCommands(commands.build())
            }
            return builder.build()
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            if (session.isAutoCompanionController(controller) || session.isAutomotiveController(controller)) {
                carConnected.value = session.connectedControllers.any {
                    it != controller && (session.isAutoCompanionController(it) || session.isAutomotiveController(it))
                }
            }
        }

        @Suppress("DEPRECATION")
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int,
        ): Int = if (PlaybackCommandPolicy.isPlaylistMutation(playerCommand) &&
            !(playerCommand == Player.COMMAND_SET_MEDIA_ITEM && canBrowse(session, controller))
        ) {
            SessionError.ERROR_PERMISSION_DENIED
        } else {
            SessionResult.RESULT_SUCCESS
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (canBrowse(session, controller)) {
                when (customCommand) {
                    CarCommands.nextBook -> return serviceScope.future {
                        try {
                            nextCarBook()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            SessionResult(SessionError.ERROR_IO)
                        }
                    }
                    CarCommands.speed -> return serviceScope.future {
                        transitionGuard.withTransition {
                            val player = recordingPlayer ?: return@withTransition SessionResult(SessionError.ERROR_INVALID_STATE)
                            val book = activeSessionBook(player) ?: return@withTransition SessionResult(SessionError.ERROR_INVALID_STATE)
                            val speed = nextCarSpeed(player.playbackParameters.speed)
                            try {
                                dependencies.saveCarSpeed(book.id, speed)
                                if (activeSessionBook(player)?.id != book.id) {
                                    return@withTransition SessionResult(SessionError.ERROR_INVALID_STATE)
                                }
                                player.setPlaybackSpeed(speed)
                                showNotice(carSpeedLabel(speed))
                                SessionResult(SessionResult.RESULT_SUCCESS)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                SessionResult(SessionError.ERROR_IO)
                            }
                        }
                    }
                    CarCommands.previous -> return serviceScope.future { moveChapter(forward = false) }
                    CarCommands.next -> return serviceScope.future { moveChapter(forward = true) }
                    CarCommands.bookmark -> return serviceScope.future {
                        try {
                            val result = handleRecordingCommand(
                                RecordingCommands.CAPTURE_BOOKMARK,
                                RecordingCommands.captureBookmark(java.util.UUID.randomUUID().toString()),
                            )
                            if (result.resultCode == SessionResult.RESULT_SUCCESS) showNotice("Bookmark saved")
                            SessionResult(result.resultCode)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            SessionResult(SessionError.ERROR_IO)
                        }
                    }
                }
            }
            if (controller.uid != applicationInfo.uid) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            if (RecordingCommands.commands.none { it.customAction == customCommand.customAction }) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            val result = SettableFuture.create<SessionResult>()
            serviceScope.launch {
                val response = try {
                    handleRecordingCommand(customCommand.customAction, args)
                } catch (cancelled: CancellationException) {
                    result.cancel(false)
                    throw cancelled
                } catch (_: IllegalArgumentException) {
                    SessionResult(SessionError.ERROR_BAD_VALUE)
                } catch (_: Exception) {
                    SessionResult(SessionError.ERROR_IO)
                }
                if (!result.isDone) result.set(response)
            }
            return result
        }
    }

    private suspend fun handleRecordingCommand(action: String, args: Bundle): SessionResult {
        val recording = requireNotNull(recordingPlayer)
        return when (action) {
            RecordingCommands.LOAD_BOOK -> {
                val operationId = RecordingCommands.operationId(args)
                val catalogBookId = RecordingCommands.catalogBookId(args)
                val book = dependencies.recordingBook(catalogBookId)
                    ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                val destination = withContext(Dispatchers.IO) {
                    transitionGuard.withTransition {
                        loadBook(
                            recording = recording,
                            book = book,
                            partIndex = RecordingCommands.partIndex(args),
                            partOffsetMs = RecordingCommands.partOffsetMs(args),
                            speed = RecordingCommands.speed(args),
                            startPlaying = RecordingCommands.startPlaying(args),
                        )
                    }
                }
                SessionResult(
                    SessionResult.RESULT_SUCCESS,
                    RecordingCommands.success(operationId, navigation = destination),
                )
            }
            RecordingCommands.SEEK -> {
                val operationId = RecordingCommands.operationId(args)
                val seek = RecordingSeekRequest.absolute(
                    operationId = operationId,
                    mediaItemIndex = RecordingCommands.partIndex(args),
                    positionMs = RecordingCommands.partOffsetMs(args),
                    cause = RecordingCommands.cause(args),
                )
                val expectedId = RecordingCommands.expectedCatalogBookId(args)
                val event = recording.recordedSeek(seek) {
                    when {
                        expectedId == null -> true
                        recording.currentBook()?.id != expectedId -> false
                        !RecordingCommands.automatic(args) -> true
                        else -> {
                            val latest = dependencies.recordingBook(expectedId)
                            latest != null && latest.progress?.updatedAtMs == RecordingCommands.expectedUpdatedAtMs(args) &&
                                recording.captureSnapshot()?.playWhenReady == false
                        }
                    }
                }.getOrElse {
                    return SessionResult(SessionError.ERROR_IO)
                }
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(event.id))
            }
            RecordingCommands.CAPTURE_BOOKMARK -> {
                val operationId = RecordingCommands.operationId(args)
                val bookmark = bookmarkResults[operationId] ?: run {
                    val position = recording.currentPosition()
                        ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                    val records = dependencies.recordsRepository()
                    val persisted = records.bookmarks(position.recordBookId)
                        .first()
                        .firstOrNull { it.id == operationId }
                    persisted ?: run {
                        val now = System.currentTimeMillis()
                        records.putBookmark(
                            Bookmark(
                                operationId,
                                position,
                                title = null,
                                note = null,
                                createdAtMs = now,
                                updatedAtMs = now,
                            ),
                        )
                    }
                }.also { bookmarkResults[operationId] = it }
                SessionResult(
                    SessionResult.RESULT_SUCCESS,
                    RecordingCommands.success(operationId, bookmark.id),
                )
            }
            RecordingCommands.RESTORE -> {
                val operationId = RecordingCommands.operationId(args)
                val position = RecordingCommands.savedPosition(args)
                val book = recording.currentBook()
                    ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                val current = recording.currentPosition()
                    ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                if (position.recordBookId != current.recordBookId ||
                    position.layoutRevision != current.layoutRevision
                ) {
                    return SessionResult(SessionError.ERROR_BAD_VALUE)
                }
                val resolved = PositionResolver.resolve(position, book.mediaLayout())
                if (resolved !is PositionResolution.Resolved) {
                    return SessionResult(SessionError.ERROR_BAD_VALUE)
                }
                recording.recordedSeek(
                    RecordingSeekRequest.absolute(
                        operationId = operationId,
                        mediaItemIndex = resolved.partIndex,
                        positionMs = resolved.offsetMs,
                        cause = "restore",
                        recovery = true,
                    ),
                ).getOrElse { return SessionResult(SessionError.ERROR_IO) }
                recording.pause()
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(operationId))
            }
            RecordingCommands.STOP_AND_FLUSH -> {
                val operationId = RecordingCommands.operationId(args)
                val expected = RecordingCommands.expectedCatalogBookId(args)
                val applied = withContext(Dispatchers.IO) {
                    transitionGuard.withTransition {
                        (expected == null || remotePlayback?.catalogBookId == expected).also { if (it) stopPlaybackAndFlush(recording) }
                    }
                }
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.stopResult(operationId, applied))
            }
            RecordingCommands.CLEAR_HISTORY -> {
                recording.clearHistory(RecordingCommands.recordBookId(args))
                SessionResult(SessionResult.RESULT_SUCCESS)
            }
            RecordingCommands.UNDO -> {
                val operationId = RecordingCommands.operationId(args)
                val result = withContext(Dispatchers.IO) {
                    transitionGuard.withTransition { recording.undo(operationId) }
                }
                val code = undoSessionResultCode(result)
                if (code == SessionResult.RESULT_SUCCESS) {
                    SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(operationId))
                } else {
                    SessionResult(code)
                }
            }
            else -> SessionResult(SessionError.ERROR_NOT_SUPPORTED)
        }
    }

    private suspend fun loadBook(
        recording: RecordingPlayer,
        book: Book,
        partIndex: Int,
        partOffsetMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ): RecordingNavigationDestination {
        transitionGuard.checkActive()
        require(book.parts.isNotEmpty()) { "Book has no playable parts" }
        val index = partIndex.coerceIn(0, book.parts.lastIndex)
        val sourceRef = book.sourceRef
        val localParts = dependencies.offlinePlaybackResolver()?.localParts(book)
        val prepared = when {
            localParts != null -> PreparedPlaylist(MediaItems.forLocalBook(book.forMediaSession(), localParts), null, null)
            sourceRef == null -> PreparedPlaylist(MediaItems.forBook(book.forMediaSession()), null, null)
            else -> {
                val resolver = dependencies.remotePlaybackResolver()
                    ?: error("Remote playback is not configured")
                val resolved = resolver.openBook(sourceRef)
                require(resolved.book == sourceRef) { "Remote playback returned a different book" }
                require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
                PreparedPlaylist(
                    items = MediaItems.forResolvedSession(book.forMediaSession(), resolved),
                    resolver = resolver,
                    session = resolved,
                )
            }
        }

        // Resolve and build all new media before touching the outgoing recording or session.
        // RecordingPlayer.replaceBook holds its own operation lock while it samples/flushes the
        // outgoing position, attaches the new identity, and installs this prepared playlist.
        val oldPlayback = remotePlayback
        val loadResult = try {
            transitionGuard.checkActive()
            // Media3 creates the source while replacing the playlist. Install the prepared
            // session first so its own factory is selected, but retain the old owner until the
            // replacement succeeds.
            remotePlayback = prepared.session?.let {
                RemoteSessionIdentity(requireNotNull(prepared.resolver), it, book.id)
            }
            val result = recording.replaceBook(
                book = book,
                mediaItems = prepared.items,
                startIndex = index,
                startPositionMs = partOffsetMs,
                speed = speed,
                startPlaying = startPlaying,
            )
            transitionGuard.checkActive()
            result
        } catch (failure: Throwable) {
            // The old source is still active here. Dispose only the newly opened session so a
            // failed player/coordinator transition does not leak it or disturb the old state.
            remotePlayback = oldPlayback
            prepared.session?.let { session ->
                runCatching { prepared.resolver?.closeSession(session) }
            }
            throw failure
        }

        // Playlist events may arrive before the recording has committed the new book.
        serviceScope.launch {
            if (recording.currentBook() === book) discoverChapters(recording)
            updateDashboard()
        }
        completedSource = null
        if (oldPlayback != null && !oldPlayback.matchesCurrent(remotePlayback)) {
            runCatching { oldPlayback.resolver.closeSession(oldPlayback.session) }
        }
        remoteRecoveryUsed = false
        val destination = loadResult.destination
        return RecordingNavigationDestination(
            catalogBookId = book.id,
            recordBookId = loadResult.recordBook.id,
            partIndex = destination.mediaItemIndex,
            partPositionMs = destination.offsetMs,
            wholeBookPositionMs = book.wholeBookPosition(
                destination.mediaItemIndex.coerceIn(0, book.parts.lastIndex),
                destination.offsetMs,
            ),
            wasPlaying = loadResult.wasPlaying,
        )
    }

    /** Reopens an expired source session once, preserving transport, speed, part, and offset. */
    private fun recoverRemotePlayback() {
        val expected = remotePlayback ?: return
        val expectedCatalogBookId = expected.catalogBookId ?: return
        val player = exoPlayer ?: return
        val recording = recordingPlayer ?: return
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                transitionGuard.withTransitionIfActive {
                    if (!expected.matchesCurrent(remotePlayback) ||
                        remoteRecoveryUsed
                    ) return@withTransitionIfActive
                    val resolver = expected.resolver
                    remoteRecoveryUsed = true
                    recoveringRemotePlayback = true
                    var openedSession: ResolvedPlaybackSession? = null
                    try {
                        transitionGuard.checkActive()
                        val book = dependencies.recordingBook(expectedCatalogBookId)
                            ?: error("Remote book is no longer in the catalog")
                        val files = dependencies.offlinePlaybackResolver()?.localParts(book)
                        if (files != null && recording.switchToDownload(book, MediaItems.forLocalBook(book.forMediaSession(), files))) {
                            remotePlayback = null
                            runCatching { resolver.closeSession(expected.session) }
                            return@withTransitionIfActive
                        }
                        val resolved = resolver.openBook(requireNotNull(book.sourceRef))
                        openedSession = resolved
                        require(resolved.book == book.sourceRef) { "Remote playback returned a different book" }
                        require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
                        // Respect pauses and seeks made while the remote session was reopening.
                        val (snapshot, speed) = withContext(Dispatchers.Main.immediate) {
                            requireNotNull(recording.captureSnapshot()) to player.playbackParameters.speed
                        }
                        require(snapshot.catalogBookId == expectedCatalogBookId)
                        transitionGuard.checkActive()
                        remotePlayback = RemoteSessionIdentity(resolver, resolved, book.id)
                        recording.replacePlaylist(
                            MediaItems.forResolvedSession(book.forMediaSession(), resolved),
                            snapshot.mediaItemIndex.coerceIn(0, resolved.parts.lastIndex),
                            snapshot.offsetMs,
                            speed,
                            startPlaying = snapshot.playWhenReady,
                        )
                        transitionGuard.checkActive()
                        if (!expected.matchesCurrent(remotePlayback)) {
                            runCatching { resolver.closeSession(expected.session) }
                        }
                        openedSession = null
                    } catch (error: Exception) {
                        openedSession?.let { session ->
                            remotePlayback = expected
                            withContext(kotlinx.coroutines.NonCancellable) {
                                runCatching { resolver.closeSession(session) }
                            }
                        }
                        if (error is CancellationException) throw error
                        // Keep the current identity and playlist in place; pause so the caller can
                        // retry recovery without ever installing a mismatched source.
                        if (!transitionGuard.isTeardownStarted()) {
                            Handler(player.applicationLooper).post {
                                if (!transitionGuard.isTeardownStarted() && expected.matchesCurrent(remotePlayback)) {
                                    player.playWhenReady = false
                                }
                            }
                        }
                    } finally {
                        recoveringRemotePlayback = false
                    }
                }
            }
        }
    }

    private fun closeRemoteSession() {
        val expected = remotePlayback ?: return
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                transitionGuard.withTransitionIfActive { closeRemoteSessionAndWait(expected) }
            }
        }
    }

    private suspend fun stopPlaybackAndFlush(recording: RecordingPlayer) {
        dependencies.onPlaybackStopped()
        stoppingPlayback = true
        try {
            recording.stopAndFlush()
            completedSource = null
            closeRemoteSessionAndWait()
        } finally {
            stoppingPlayback = false
        }
    }

    private suspend fun closeRemoteSessionAndWait(expected: RemoteSessionIdentity? = null) {
        val current = remotePlayback ?: return
        val expectedIdentity = expected ?: current
        closeRemoteSessionIfCurrent(
            expected = expectedIdentity,
            current = { remotePlayback },
            closeSession = { identity ->
                runCatching { identity.resolver.closeSession(identity.session) }
            },
            clearCurrent = {
                remotePlayback = null
            },
        )
    }

    private fun requestExternalStop() {
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                transitionGuard.withTransitionIfActive {
                    val recording = recordingPlayer ?: run {
                        dependencies.onPlaybackStopped()
                        return@withTransitionIfActive
                    }
                    runCatching { stopPlaybackAndFlush(recording) }
                }
            }
        }
    }

    private data class PreparedPlaylist(
        val items: List<androidx.media3.common.MediaItem>,
        val resolver: RemotePlaybackResolver?,
        val session: ResolvedPlaybackSession?,
    )

    private fun launchPendingIntent(): PendingIntent? {
        val launchIntent: Intent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private companion object {
        const val SHUTDOWN_DRAIN_MS = 2_000L
    }
}

internal fun undoSessionResultCode(result: Result<*>): Int = result.fold(
    onSuccess = { SessionResult.RESULT_SUCCESS },
    onFailure = { error ->
        if (error is UndoUnavailableException) {
            SessionError.ERROR_NOT_SUPPORTED
        } else {
            SessionError.ERROR_IO
        }
    },
)
