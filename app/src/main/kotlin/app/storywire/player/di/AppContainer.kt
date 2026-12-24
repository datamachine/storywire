package app.storywire.player.di

import app.storywire.player.catalog.ListeningCatalog
import app.storywire.player.catalog.controls
import app.storywire.player.catalog.routine
import app.storywire.player.catalog.changeBook
import android.content.Context
import androidx.core.content.edit
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.SavedPosition
import app.storywire.data.local.PreferencesStore
import app.storywire.data.local.SleepPosition
import app.storywire.data.local.SleepRecovery
import app.storywire.data.local.createLocalData
import app.storywire.player.download.DownloadCoordinator
import app.storywire.player.download.DownloadScheduler
import app.storywire.player.download.CatalogOfflinePlaybackResolver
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
import app.storywire.player.catalog.automaticBooks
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

    val remoteLibraryIndex = localData.remoteIndex
    internal val listening = ListeningCatalog(appContext, applicationScope, remoteLibraryIndex, libraryRepository)

    val offlinePlaybackResolver = CatalogOfflinePlaybackResolver(offlineDownloadRepository)

    private val downloadScheduler = DownloadScheduler(appContext)

    val downloadCoordinator: DownloadCoordinator

    val recordsRepository = localData.records

    val recordLinker = localData.recordLinker

    val archiveGateway = RecordsArchiveGateway(localData.recordsArchive)

    val playbackController = PlaybackController(appContext, applicationScope)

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

    private val managed = appContext.getSharedPreferences("managed_downloads", Context.MODE_PRIVATE)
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
            },
            allowRefreshesForAccount = remoteLibrarySyncCoordinator::allowAccount,
            allowRefreshForLibrary = remoteLibrarySyncCoordinator::allowLibrary,
        )
        downloadCoordinator = DownloadCoordinator(
            downloads = offlineDownloadRepository,
            backendProvider = { account -> remoteConnectionRegistry.downloadBackend(account) },
            bookProvider = { bookId -> libraryRepository.book(bookId) },
            sourceLabelProvider = remoteConnectionRegistry::downloadSourceLabel,
            onScheduled = { bookId, requiresUnmetered -> downloadScheduler.schedule(bookId, requiresUnmetered) },
            networkAllowed = ::isDownloadNetworkAllowed,
            onRemoved = { id -> managed.edit { putString(id, "removed") } },
            managedLimit = { id, generation ->
                if (managed.getString(id, null) == generation) listening.settings.value.queue.budgetMb * 1048576L else null
            },
            onCancelled = downloadScheduler::cancel,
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
            var lastBookId: String? = null
            playbackController.state.collect { state ->
                if (state.isPlaying || state.hasError) sleepTimer.cancelGrace()
                sleepListeningTime?.update(state.isPlaying)
                playbackController.currentBookId()?.let { lastBookId = it }
                if (wasPlaying && !state.isPlaying && !state.isBuffering) {
                    lastBookId?.let { bookId ->
                        val now = System.currentTimeMillis()
                        libraryRepository.touchLastPlayed(bookId, now)
                        libraryRepository.touchContextRewind(bookId, now)
                    }
                }
                if (!state.isBuffering) wasPlaying = state.isPlaying
            }
        }
        applicationScope.launch {
            playbackController.navigationEvents.collect { sleepTimer.cancelGrace() }
        }
        applicationScope.launch {
            downloadCoordinator.reconcile()
            remoteConnectionRegistry.restore()
            observeAutomaticDownloads()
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
                    }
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

    fun changeBookSpeed(id: String, speed: Float?) {
        if (bedtime.value?.speed != null) {
            listening.update { library ->
                val controls = library.controls(id)
                val routine = library.routine(id).copy(speed = speed)
                library.changeBook(id) { it.copy(controls = controls.copy(routine = routine)) }
            }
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

    internal fun extendFromHeadset(): Boolean {
        val id = playbackController.currentBookId() ?: return false
        return listening.settings.value.routine(id).headset && sleepTimer.extendActive(5 * 60_000L)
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

    private suspend fun observeAutomaticDownloads() {
        listening.settings.map { it.queue }.distinctUntilChanged().collectLatest { policy ->
            if (policy.count == 0 && !policy.series && policy.cleanupSince == 0L) return@collectLatest
            val connected = remoteConnectionRegistry.connections.map { state ->
                state.connections.filter { it.authState == RemoteConnectionAuthState.CONNECTED }
                    .map { it.config.connectionId }.toSet()
            }.distinctUntilChanged()
            combine(listening.snapshots, playbackController.currentBook, connected, networkRevision) { rows, current, ids, _ ->
                val order = listening.saved.value.later
                val requests = automaticBooks(rows, order, current?.id, policy)
                    .mapNotNull { it.summary?.ref }.filter { it.account.connectionId in ids }
                    .filter { isDownloadNetworkAllowed(OfflineNetworkPolicy.UNMETERED) }
                val cutoff = System.currentTimeMillis() - 7 * 86400000L
                val expired = if (policy.cleanupSince !in 1..cutoff) emptyList() else rows.filter {
                    it.finished && it.state?.downloaded == true && it.library?.account?.connectionId in ids &&
                        it.item.id != current?.id && !it.profile.pinned && (it.state.lastPlayedAtMs ?: 0L) in 1..cutoff
                }.map { it.item.id }
                requests to expired
            }.distinctUntilChanged().collect { (requests, expired) ->
                for (id in expired) {
                    downloadCoordinator.removeManaged(id) { row ->
                        val cutoff = System.currentTimeMillis() - 7 * 86400000L
                        val book = libraryRepository.book(id)
                        managed.getString(id, null) == row.generation && row.createdAtMs in 1..cutoff &&
                            book?.progress?.isComplete == true && book.progress!!.updatedAtMs in 1..cutoff &&
                            (book.lastPlayedAtMs ?: 0L) in 1..cutoff &&
                            remoteConnectionRegistry.connections.value.connections.any {
                                it.config.connectionId == row.accountConnectionId && it.authState == RemoteConnectionAuthState.CONNECTED
                            } && playbackController.currentBookId() != id &&
                            listening.settings.value.profiles[id]?.pinned != true && listening.settings.value.queue == policy
                    }
                }
                for (ref in requests) {
                    val id = app.storywire.model.source.SourceIdentity.bookId(ref)
                    if (managed.getString(id, null) == "removed" || offlineDownloadRepository.find(id) != null) continue
                    if (!isDownloadNetworkAllowed(OfflineNetworkPolicy.UNMETERED)) break
                    val used = kotlinx.coroutines.withContext(Dispatchers.IO) { offlineDownloadRepository.offlineBytes() }
                    if (used >= policy.budgetMb * 1048576L) break
                    val book = libraryRepository.book(id) ?: remoteConnectionRegistry.prepareBook(ref).getOrNull() ?: continue
                    downloadCoordinator.enqueue(book, OfflineNetworkPolicy.UNMETERED) { generation ->
                        managed.edit { putString(id, generation) }
                    }
                }
            }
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
        remoteConnectionRegistry.awaitRestored()
        playbackController.connect()
        if (restored || playbackController.state.value.isActive) return@withLock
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
            ?: run { restored = true; return@withLock }
        val saved = last.progress
        val originalStart = saved?.positionMs ?: 0L
        val contextLastActiveAt = libraryRepository.contextRewindLastActiveAt(last.id)
        val start = contextRewindResumePosition(
            positionMs = originalStart,
            durationMs = last.totalDurationMs,
            lastPlayedAtMs = contextLastActiveAt,
            nowMs = System.currentTimeMillis(),
            enabled = contextRewindEnabled,
            explicitPosition = false,
        )
        val adjusted = start != originalStart
        playbackController.play(last, start, startPlaying = false,
            resumePartIndex = if (adjusted && last.totalDurationMs != app.storywire.model.BookMath.UNKNOWN_DURATION_MS) {
                last.partIndexForPosition(start)
            } else saved?.partIndex,
            resumePartPositionMs = if (adjusted) last.offsetInPart(start) else saved?.partPositionMs,
            speed = bookSpeed(last.id)).onFailure { failure ->
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            // An unavailable book must not block startup. Keep its progress for a manual retry.
            android.util.Log.w("Storywire", "Could not prepare the last book during startup")
        }
        restored = true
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
}
