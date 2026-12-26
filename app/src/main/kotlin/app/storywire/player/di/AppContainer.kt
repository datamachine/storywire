package app.storywire.player.di

import app.storywire.player.catalog.ListeningCatalog
import app.storywire.player.catalog.controls
import app.storywire.player.catalog.routine
import app.storywire.player.catalog.changeBook
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.SavedPosition
import app.storywire.data.local.PreferencesStore
import app.storywire.data.local.SleepPosition
import app.storywire.data.local.SleepRecovery
import app.storywire.data.local.createLocalData
import app.storywire.player.download.AutoDownloadManager
import app.storywire.player.download.DownloadCoordinator
import app.storywire.player.download.DownloadScheduler
import app.storywire.player.download.CatalogOfflinePlaybackResolver
import app.storywire.player.download.ManagedDownloadStore
import app.storywire.player.sync.ProgressSyncCoordinator
import app.storywire.player.sync.ProgressSyncPlayback
import app.storywire.playback.AccelerometerMotionResetMonitor
import app.storywire.playback.PlaybackController
import app.storywire.playback.SleepTimer
import app.storywire.player.ui.records.RecordsArchiveGateway
import app.storywire.player.ui.remote.RemoteCatalogGateway
import app.storywire.player.ui.remote.RemoteLibraryIndexSyncer
import app.storywire.player.ui.remote.RemoteLibrarySyncCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import app.storywire.player.catalog.queueAfter
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import app.storywire.model.Book
import app.storywire.playback.CarSelection
import app.storywire.model.ShakeSettings
import app.storywire.model.OfflineNetworkPolicy

/**
 * Manual dependency assembly. Small enough that Hilt would add ceremony without buying anything
 * here; a single container owned by the Application is sufficient.
 */
class AppContainer(context: Context) {

    val appContext = context.applicationContext

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val preferencesStore = PreferencesStore(appContext)

    private val localData = createLocalData(appContext)

    val libraryRepository = localData.library

    val offlineDownloadRepository = localData.downloads

    val progressSyncRepository = localData.progressSync

    val remoteLibraryIndex = localData.remoteIndex
    internal val listening = ListeningCatalog(appContext, applicationScope, remoteLibraryIndex, libraryRepository)

    val offlinePlaybackResolver = CatalogOfflinePlaybackResolver(offlineDownloadRepository)

    private val downloadScheduler = DownloadScheduler(appContext)

    val downloadCoordinator: DownloadCoordinator

    val recordsRepository = localData.records

    val recordLinker = localData.recordLinker

    val archiveGateway = RecordsArchiveGateway(localData.recordsArchive)

    val playbackController = PlaybackController(appContext, applicationScope)

    private val progressSyncPlayback = object : ProgressSyncPlayback {
        override fun currentBookId(): String? = playbackController.currentBookId()

        override fun isActivelyPlaying(bookId: String): Boolean =
            playbackController.currentBookId() == bookId && playbackController.state.value.isPlaying

        override suspend fun moveToPositionPaused(
            bookId: String,
            positionMs: Long,
            cause: String,
            automatic: Boolean,
            expectedUpdatedAtMs: Long?,
        ): Result<Unit> {
            if (playbackController.currentBookId() != bookId) {
                return Result.failure(IllegalStateException("Book is not loaded"))
            }
            return playbackController.moveToPositionPaused(
                positionMs,
                cause,
                automatic = automatic,
                expectedUpdatedAtMs = expectedUpdatedAtMs,
            )
        }
    }

    private val motionMonitor = AccelerometerMotionResetMonitor(appContext)
    val sleepTimer = SleepTimer(applicationScope, motionMonitor)

    @Volatile
    private var sleepListeningTime: SleepListeningTime? = null

    private var pendingChapterEnd: Long? = null
    private val sleepTimerStarts = SleepTimerStartCoordinator(
        scope = applicationScope,
        readSettings = {
            listening.settings.value.controls(playbackController.currentBookId()).shake ?: preferencesStore.shakeSettings.first()
        },
        startTimer = start@{ durationMs, settings ->
            val id = playbackController.currentBookId() ?: return@start
            val start = sleepPosition(id) ?: return@start
            val end = pendingChapterEnd
            val listening = SleepListeningTime(playbackController.state.value.isPlaying)
            sleepListeningTime = listening
            saveSleepPoint(id, SleepRecovery(start))
            motionMonitor.thresholdMs2 = settings.sensitivity.thresholdMs2
            var pausedByTimer = false
            sleepTimer.start(
                durationMs = durationMs,
                chapterRemainingMs = end?.let { target ->
                    {
                        if (playbackController.currentBookId() != id) 0L
                        else chapterTimeLeft(target)
                    }
                },
                resetOnMovement = settings.enabled,
                extensionMs = settings.extraMinutes * 60_000L,
                allowGrace = { settings.resumeAfterExpiry && pausedByTimer },
                onExtended = extended@{ resume ->
                    if (playbackController.currentBookId() != id) {
                        cancelSleepTimer()
                        return@extended
                    }
                    if (resume) {
                        sleepListeningTime = listening
                        saveSleepPoint(id, SleepRecovery(start))
                        playbackController.play()
                    }
                    if (settings.vibrate) confirmTimerExtension(appContext)
                },
            ) {
                invalidatePendingSleepTimerStart()
                sleepListeningTime = null
                pausedByTimer = playbackController.snapshot(id)?.isPlaying == true
                if (playbackController.currentBookId() == id) {
                    playbackController.pause()
                    val elapsed = listening.finish()
                    sleepPosition(id)?.let { stop ->
                        saveSleepPoint(id, SleepRecovery(start, stop, elapsed))
                    }
                }
            }
        },
    )

    val sleepTimerStartPending: StateFlow<Boolean> = sleepTimerStarts.isPending

    val remoteConnectionRegistry: RemoteConnectionRegistry

    lateinit var progressSyncCoordinator: ProgressSyncCoordinator
        private set

    val remoteCatalogGateway: RemoteCatalogGateway get() = remoteConnectionRegistry

    val remoteLibraryIndexSyncer = RemoteLibraryIndexSyncer(
        index = remoteLibraryIndex,
        fetchPage = { account, libraryId, page -> remoteConnectionRegistry.books(account, libraryId, page) },
    )

    val remoteLibrarySyncCoordinator = RemoteLibrarySyncCoordinator(
        index = remoteLibraryIndex,
        syncer = remoteLibraryIndexSyncer,
        isRefreshAllowed = { key ->
            remoteConnectionRegistry.connections.value.connections.any { status ->
                status.config.connectionId == key.account.connectionId &&
                    status.config.userId == key.account.userId &&
                    key.libraryId in status.config.enabledLibraryIds
            }
        },
        workerScope = applicationScope,
    )

    val transport = preferencesStore.transport.stateIn(
        applicationScope, SharingStarted.Eagerly, app.storywire.model.TransportSettings(),
    )
    internal val activeTransport = combine(transport, playbackController.currentBook, listening.settings) { base, book, library ->
        library.controls(book?.id).transport(base)
    }.stateIn(applicationScope, SharingStarted.Eagerly, transport.value)

    private val localHour = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
            kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }.distinctUntilChanged()

    internal val bedtime = combine(playbackController.currentBook, listening.settings, localHour) { book, library, hour ->
        book?.let { library.routine(it.id).takeIf { routine -> routine.active(hour) } }
    }.stateIn(applicationScope, SharingStarted.Eagerly, null)

    @Volatile
    var contextRewindEnabled: Boolean = true
        private set
    private val operations = Mutex()
    private var restored = false

    private val managedDownloads = ManagedDownloadStore(
        appContext.getSharedPreferences("managed_downloads", Context.MODE_PRIVATE),
    )
    private val networkRevision = MutableStateFlow(0)

    init {
        remoteConnectionRegistry = RemoteConnectionRegistry(
            context = appContext,
            scope = applicationScope,
            localLibrary = libraryRepository,
            recordsRepository = recordsRepository,
            playbackController = playbackController,
            preserveOfflineBooksForAccount = { connectionId -> downloadCoordinator.preserveCompletedForAccount(connectionId) },
            deleteIndexForAccount = { connectionId -> localData.remoteIndex.deleteForAccount(connectionId) },
            invalidateRefreshesForAccount = remoteLibrarySyncCoordinator::invalidate,
            invalidateRefreshForLibrary = remoteLibrarySyncCoordinator::invalidate,
            onAuthenticated = { account ->
                applicationScope.launch { downloadCoordinator.restorePausedDownloads(account, signedIn = true) }
                applicationScope.launch { progressSyncCoordinator.flushPending(account.connectionId) }
            },
            allowRefreshesForAccount = remoteLibrarySyncCoordinator::allowAccount,
            allowRefreshForLibrary = remoteLibrarySyncCoordinator::allowLibrary,
            cancelProgressSyncForAccount = { connectionId -> progressSyncCoordinator.cancelInFlight(connectionId) },
            deleteProgressSyncForAccount = { connectionId -> progressSyncCoordinator.deleteForConnection(connectionId) },
            onProgressSyncEnabled = { account ->
                applicationScope.launch { progressSyncCoordinator.syncConnection(account.connectionId) }
            },
            onProgressSyncDisabled = { connectionId -> progressSyncCoordinator.onSyncDisabled(connectionId) },
        )
        progressSyncCoordinator = ProgressSyncCoordinator(
            repository = progressSyncRepository,
            connections = remoteConnectionRegistry,
            bookProvider = { bookId -> libraryRepository.book(bookId) },
            applyServerProgress = libraryRepository::applyServerProgress,
            bookIdsForConnection = { connectionId -> libraryRepository.bookIdsForSource(connectionId) },
            playback = progressSyncPlayback,
        )
        downloadCoordinator = DownloadCoordinator(
            downloads = offlineDownloadRepository,
            backendProvider = { account -> remoteConnectionRegistry.downloadBackend(account) },
            bookProvider = { bookId -> libraryRepository.book(bookId) },
            sourceLabelProvider = remoteConnectionRegistry::downloadSourceLabel,
            onScheduled = { bookId, requiresUnmetered -> downloadScheduler.schedule(bookId, requiresUnmetered) },
            networkAllowed = ::isDownloadNetworkAllowed,
            onRemoved = managedDownloads::markRemoved,
            managedLimit = { id, generation ->
                if (managedDownloads.generation(id) == generation) listening.settings.value.queue.budgetMb * 1048576L else null
            },
            onCancelled = downloadScheduler::cancel,
        )
        val autoDownloadManager = AutoDownloadManager(
            listening = listening,
            libraryRepository = libraryRepository,
            offlineDownloads = offlineDownloadRepository,
            playbackController = playbackController,
            remoteConnections = remoteConnectionRegistry,
            networkRevision = networkRevision,
            networkAllowed = ::isDownloadNetworkAllowed,
            managed = managedDownloads,
        )
        playbackController.onBookEnded = { id ->
            if (mayAdvance(id)) applicationScope.launch { advanceQueue(id) }
        }
        watchNetwork()
        applicationScope.launch {
            bedtime.map { it?.speed }.distinctUntilChanged().collectLatest {
                val id = playbackController.currentBookId() ?: return@collectLatest
                val speed = bookSpeed(id)
                if (playbackController.currentBookId() == id) playbackController.setSpeed(speed)
            }
        }
        applicationScope.launch {
            preferencesStore.contextRewindEnabled.collect { contextRewindEnabled = it }
        }
        applicationScope.launch {
            var wasPlaying = false
            var wasComplete = false
            var lastBookId: String? = null
            var lastProgressSyncCheckpointAt = 0L
            playbackController.state.collect { state ->
                if (state.isPlaying || state.hasError) sleepTimer.cancelGrace()
                sleepListeningTime?.update(state.isPlaying)
                val currentId = playbackController.currentBookId()
                if (currentId != null) {
                    val previousId = lastBookId
                    if (previousId != null && previousId != currentId) {
                        applicationScope.launch {
                            progressSyncCoordinator.onLocalProgressChanged(previousId, isTerminalOrPaused = true)
                        }
                    }
                    lastBookId = currentId
                }
                if (wasPlaying && !state.isPlaying && !state.isBuffering) {
                    lastBookId?.let { bookId ->
                        val now = System.currentTimeMillis()
                        libraryRepository.touchLastPlayed(bookId, now)
                        libraryRepository.touchContextRewind(bookId, now)
                        applicationScope.launch {
                            progressSyncCoordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = true)
                        }
                    }
                }
                if (state.isComplete && !wasComplete) {
                    lastBookId?.let { bookId ->
                        applicationScope.launch {
                            progressSyncCoordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = true)
                        }
                    }
                }
                if (state.isPlaying && currentId != null) {
                    val now = System.currentTimeMillis()
                    if (now - lastProgressSyncCheckpointAt >= PROGRESS_SYNC_CHECKPOINT_MS) {
                        lastProgressSyncCheckpointAt = now
                        applicationScope.launch {
                            progressSyncCoordinator.onLocalProgressChanged(currentId, isTerminalOrPaused = false)
                        }
                    }
                }
                if (!state.isBuffering) wasPlaying = state.isPlaying
                wasComplete = state.isComplete
            }
        }
        applicationScope.launch {
            playbackController.navigationEvents.collect { event ->
                sleepTimer.cancelGrace()
                applicationScope.launch {
                    progressSyncCoordinator.onNavigationCompleted(event)
                }
            }
        }
        applicationScope.launch {
            downloadCoordinator.reconcile()
            remoteConnectionRegistry.restore()
            autoDownloadManager.observe(downloadCoordinator)
        }
        applicationScope.launch {
            remoteConnectionRegistry.connections
                .map { state ->
                    state.connections.filter { it.authState == RemoteConnectionAuthState.CONNECTED }
                        .map { app.storywire.model.source.SourceAccount(it.config.connectionId, it.config.userId) }.toSet()
                }
                .distinctUntilChanged()
                .collect { accounts ->
                    accounts.forEach { account ->
                        downloadCoordinator.restorePausedDownloads(account, signedIn = false)
                        downloadCoordinator.scheduleQueued(account.connectionId)
                        applicationScope.launch {
                            progressSyncCoordinator.flushPending(account.connectionId)
                        }
                    }
                }
        }
    }

    /** Starts a best-effort background pull/check when opening book details. */
    fun requestProgressSync(bookId: String) {
        applicationScope.launch {
            try {
                progressSyncCoordinator.syncBookIfEnabled(bookId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Details remain usable offline; errors are recorded on the book's sync state.
            }
        }
    }

    private fun sleepPosition(id: String): SleepPosition? =
        playbackController.snapshot(id)?.let { SleepPosition(it.currentPartIndex, it.currentPartPositionMs) }

    private fun saveSleepPoint(id: String, point: SleepRecovery) =
        updateBookPreferences { preferencesStore.books.saveRecovery(id, point) }

    fun dismissSleepRecovery(id: String) =
        updateBookPreferences { preferencesStore.books.dismissRecovery(id) }

    private fun updateBookPreferences(update: suspend () -> Unit) {
        applicationScope.launch {
            try {
                update()
            } catch (error: java.io.IOException) {
                android.util.Log.w("Storywire", "Could not update book preferences", error)
            }
        }
    }

    internal suspend fun bookSpeed(id: String): Float =
        listening.settings.value.routine(id).takeIf { it.active() }?.speed
            ?: preferencesStore.books.speedOverride(id) ?: preferencesStore.defaultSpeed.first()

    private fun updateRoutineSpeed(id: String, speed: Float?) {
        listening.update { library ->
            val controls = library.controls(id)
            val routine = library.routine(id).copy(speed = speed)
            library.changeBook(id) { it.copy(controls = controls.copy(routine = routine)) }
        }
    }

    internal suspend fun saveCarSpeed(id: String, speed: Float) {
        val routine = listening.settings.value.routine(id)
        if (routine.active() && routine.speed != null) updateRoutineSpeed(id, speed)
        else preferencesStore.books.setSpeed(id, speed)
    }

    fun changeBookSpeed(id: String, speed: Float?) {
        if (bedtime.value?.speed != null) {
            updateRoutineSpeed(id, speed)
            return
        }
        updateBookPreferences {
            val effective = speed ?: preferencesStore.defaultSpeed.first()
            if (playbackController.currentBookId() != id) return@updateBookPreferences
            playbackController.setSpeed(effective)
            preferencesStore.books.setSpeed(id, speed)
        }
    }

    fun saveShakeSettings(settings: ShakeSettings) {
        val id = playbackController.currentBookId()
        if (id != null && listening.settings.value.controls(id).shake != null) {
            listening.update { library ->
                library.changeBook(id) { it.copy(controls = library.controls(id).copy(shake = settings)) }
            }
            return
        }
        updateBookPreferences { preferencesStore.setShakeSettings(settings) }
    }

    /** Starts the sleep timer to pause playback after [durationMs]. */
    fun startSleepTimer(durationMs: Long) {
        pendingChapterEnd = null
        sleepTimerStarts.start(durationMs)
    }

    private fun chapterTimeLeft(target: Long): Long {
        val delta = target - playbackController.currentWholeBookPosition()
        return if (delta <= 0L || playbackController.state.value.isComplete) 0L
        else (delta / playbackController.state.value.playbackSpeed.toDouble()).toLong().coerceAtLeast(1L)
    }

    internal fun stopAtChapter(endMs: Long) {
        val duration = chapterTimeLeft(endMs)
        if (duration <= 0L) return
        pendingChapterEnd = endMs
        sleepTimerStarts.start(duration)
    }

    fun extendSleepTimer(extraMs: Long): Boolean {
        val extended = sleepTimer.extendActive(extraMs)
        if (extended) pendingChapterEnd = null
        return extended
    }

    internal fun extendFromHeadset(): Boolean {
        val id = playbackController.currentBookId() ?: return false
        return listening.settings.value.routine(id).headset && extendSleepTimer(5 * 60_000L)
    }

    fun cancelSleepTimer() {
        sleepTimerStarts.cancel()
        sleepTimer.cancel()
        sleepListeningTime = null
    }

    private fun invalidatePendingSleepTimerStart() {
        sleepTimerStarts.cancelPendingStart()
    }

    private fun mayAdvance(id: String) = listening.settings.value.queue.autoplay &&
        !sleepTimer.isActive && !sleepTimer.inGrace.value && !sleepTimerStartPending.value &&
        playbackController.endedWithPlayIntent(id)

    private suspend fun advanceQueue(id: String) {
        try {
            val order = listening.saved.value.later
            val next = queueAfter(listening.snapshots.first(), order, id).firstOrNull() ?: return
            val book = libraryRepository.book(next.item.id)
                ?: next.summary?.ref?.let { remoteConnectionRegistry.prepareBook(it).getOrNull() } ?: return
            if (order != listening.saved.value.later) return
            val profile = listening.settings.value.profiles[book.id]
            if (profile?.hidden == true || profile?.abandoned == true) return
            playBook(book, navigationCause = "queue", afterBook = id)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("Queue", "Could not start next book", error)
        }
    }

    private fun watchNetwork() {
        val manager = appContext.getSystemService(ConnectivityManager::class.java)
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: android.net.Network, capabilities: NetworkCapabilities) {
                networkRevision.value++
            }

            override fun onAvailable(network: android.net.Network) {
                applicationScope.launch {
                    remoteConnectionRegistry.awaitRestored()
                    applicationScope.launch { progressSyncCoordinator.flushPending() }
                    val keys = remoteConnectionRegistry.state.value.connections
                        .filter { it.authState == RemoteConnectionAuthState.CONNECTED }
                        .flatMap { status ->
                            val config = status.config
                            val account = app.storywire.model.source.SourceAccount(config.connectionId, config.userId)
                            config.enabledLibraryIds.map { app.storywire.model.source.RemoteLibraryKey(account, it) }
                        }.toSet()
                    if (keys.isNotEmpty()) remoteLibrarySyncCoordinator.refresh(keys, force = false)
                }
            }
        })
    }

    private fun isDownloadNetworkAllowed(policy: OfflineNetworkPolicy): Boolean {
        val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return policy == OfflineNetworkPolicy.ANY ||
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Restores the most recently played, unfinished book (paused) on app start. */
    suspend fun restoreLastBook() = operations.withLock {
        playbackController.connect()
        if (restored || playbackController.state.value.isActive) return@withLock
        val selection = lastSelection() ?: run { restored = true; return@withLock }
        if (playbackController.state.value.isActive) return@withLock
        playbackController.play(
            selection.book, selection.positionMs, startPlaying = false,
            resumePartIndex = selection.partIndex,
            resumePartPositionMs = selection.partOffsetMs,
            speed = selection.speed,
        ).onFailure { failure ->
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            // An unavailable book must not block startup. Keep its progress for a manual retry.
            android.util.Log.w("Storywire", "Could not prepare the last book during startup")
        }
        restored = true
    }

    internal suspend fun lastSelection(): CarSelection? {
        remoteConnectionRegistry.awaitRestored()
        val books = libraryRepository.observeBooks().first()
        val last = books
            .filter { it.progress?.let { progress -> progress.hasStarted && !progress.isComplete } == true }
            .filter { book ->
                val source = book.sourceRef
                source == null || offlinePlaybackResolver.localParts(book) != null ||
                    remoteConnectionRegistry.state.value.connections.any { status ->
                    status.authState == RemoteConnectionAuthState.CONNECTED &&
                        status.config.connectionId == source.account.connectionId &&
                        status.config.userId == source.account.userId
                }
            }
            .maxByOrNull { it.lastPlayedAtMs ?: 0L }
            ?: return null
        return resumeSelection(last)
    }

    internal suspend fun resumeSelection(book: Book): CarSelection {
        val saved = book.progress?.takeUnless { it.isComplete }
        val originalStart = saved?.positionMs ?: 0L
        val contextLastActiveAt = libraryRepository.contextRewindLastActiveAt(book.id)
        val start = contextRewindResumePosition(
            positionMs = originalStart,
            durationMs = book.totalDurationMs,
            lastPlayedAtMs = contextLastActiveAt,
            nowMs = System.currentTimeMillis(),
            enabled = contextRewindEnabled,
            explicitPosition = false,
        )
        val adjusted = start != originalStart && book.totalDurationMs > 0L
        return CarSelection(
            book = book,
            speed = bookSpeed(book.id),
            positionMs = if (adjusted) start else originalStart,
            partIndex = if (adjusted) book.partIndexForPosition(start) else saved?.partIndex ?: 0,
            partOffsetMs = if (adjusted) book.offsetInPart(start) else saved?.partPositionMs ?: 0L,
        )
    }

    suspend fun playBook(
        book: Book,
        positionMs: Long? = null,
        partIndex: Int? = null,
        navigationCause: String = "details",
        afterBook: String? = null,
    ) = operations.withLock {
        playbackController.connect()
        val current = checkNotNull(libraryRepository.book(book.id)) { "Book is no longer in the library" }
        val restartCompleted = positionMs == null && partIndex == null && current.progress?.isComplete == true
        val explicitPosition = positionMs != null || partIndex != null || restartCompleted
        if (playbackController.currentBookId() == book.id) {
            when {
                restartCompleted -> playbackController.seekTo(0L, "restart")
                partIndex != null -> playbackController.seekToPart(partIndex, cause = navigationCause)
                positionMs != null -> playbackController.seekTo(positionMs, navigationCause)
            }
            playbackController.play()
            val now = System.currentTimeMillis()
            libraryRepository.touchLastPlayed(current.id, now)
            libraryRepository.touchContextRewind(current.id, now)
            restored = true
            return@withLock
        }
        val originalStart = if (restartCompleted) 0L else positionMs ?: current.progress?.positionMs ?: 0L
        val contextLastActiveAt = libraryRepository.contextRewindLastActiveAt(current.id)
        val start = contextRewindResumePosition(
            positionMs = originalStart,
            durationMs = current.totalDurationMs,
            lastPlayedAtMs = contextLastActiveAt,
            nowMs = System.currentTimeMillis(),
            enabled = contextRewindEnabled,
            explicitPosition = explicitPosition,
        )
        val adjusted = start != originalStart && !explicitPosition
        if (afterBook != null && (!mayAdvance(afterBook) || restartCompleted)) return@withLock
        playbackController.play(current, start,
            resumePartIndex = if (adjusted && current.totalDurationMs != app.storywire.model.BookMath.UNKNOWN_DURATION_MS) {
                current.partIndexForPosition(start)
            } else partIndex ?: current.progress?.partIndex.takeIf { positionMs == null && !restartCompleted },
            resumePartPositionMs = if (adjusted) current.offsetInPart(start)
            else if (partIndex != null) 0L else current.progress?.partPositionMs.takeIf { positionMs == null && !restartCompleted },
            speed = bookSpeed(current.id),
            navigationCause = navigationCause,
        ).getOrThrow()
        cancelSleepTimer()
        libraryRepository.touchLastPlayed(current.id, System.currentTimeMillis())
        libraryRepository.touchContextRewind(current.id, System.currentTimeMillis())
        restored = true
    }

    /** History jumps leave playback paused, including when switching books. */
    suspend fun restoreHistoryPosition(bookId: String, position: SavedPosition): Result<Unit> = operations.withLock {
        playbackController.connect()
        if (playbackController.currentBookId() == bookId) {
            return@withLock playbackController.restore(position)
        }
        val book = checkNotNull(libraryRepository.book(bookId)) { "Book is no longer in the library" }
        val record = recordsRepository.attach(book)
        check(record.id == position.recordBookId) { "Position belongs to another book" }
        val resolved = PositionResolver.resolve(position, record.layout)
        check(resolved is PositionResolution.Resolved) { "Saved position is unavailable" }
        playbackController.play(
            book = book,
            startPositionMs = book.wholeBookPosition(resolved.partIndex, resolved.offsetMs),
            startPlaying = false,
            resumePartIndex = resolved.partIndex,
            resumePartPositionMs = resolved.offsetMs,
            speed = bookSpeed(book.id),
        ).onSuccess {
            cancelSleepTimer()
            restored = true
        }
    }

    suspend fun restorePositions(rows: List<app.storywire.model.PlaybackProgress>, replace: Boolean) =
        kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
            operations.withLock {
                for (row in rows) {
                    val current = libraryRepository.book(row.bookId) ?: continue
                    if (!replace && (current.progress?.hasStarted == true || current.progress?.isComplete == true)) continue
                    if (playbackController.currentBookId() == row.bookId) {
                        cancelSleepTimer()
                        playbackController.stopAndFlush()
                        restored = false
                    }
                    libraryRepository.restoreProgress(row)
                }
            }
        }

    suspend fun deleteBook(bookId: String) = operations.withLock {
        playbackController.connect()
        if (playbackController.currentBookId() == bookId) {
            cancelSleepTimer()
            playbackController.stopAndFlush()
        }
        recordsRepository.detach(setOf(bookId))
        libraryRepository.deleteBook(bookId)
        preferencesStore.books.clear(setOf(bookId))
        offlineDownloadRepository.remove(bookId)
    }

    suspend fun clearLibrary() = operations.withLock {
        val bookIds = libraryRepository.observeBooks().first().mapTo(mutableSetOf()) { it.id }
        cancelSleepTimer()
        playbackController.stopAndFlush()
        recordsRepository.detach(bookIds)
        val downloadIds = offlineDownloadRepository.observeDownloads().first().map { it.bookId }
        libraryRepository.clearLibrary()
        preferencesStore.books.clear(bookIds)
        downloadIds.forEach { offlineDownloadRepository.remove(it) }
    }

    private companion object {
        const val PROGRESS_SYNC_CHECKPOINT_MS = 45_000L
    }
}
