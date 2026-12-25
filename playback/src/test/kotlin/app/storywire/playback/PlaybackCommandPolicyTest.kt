package app.storywire.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.SessionError
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.PlaybackProgress
import app.storywire.model.PlaybackResource
import app.storywire.model.TransportSettings
import app.storywire.model.records.Bookmark
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

import kotlinx.coroutines.ExperimentalCoroutinesApi

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackCommandPolicyTest {

    @Test
    fun playPublishesServiceDestinationWhenReplicatedStateIsStillIdle() = runTest {
        val destination = RecordingNavigationDestination(
            catalogBookId = "catalog-book-2",
            recordBookId = "record-book-2",
            partIndex = 1,
            partPositionMs = 2_500L,
            wholeBookPositionMs = 62_500L,
            wasPlaying = true,
        )
        val controller = PlaybackController(
            backgroundScope,
            PlaybackLoadCommand { request ->
                Result.success(PlaybackLoadResponse(request.operationId, destination))
            },
        )
        val events = mutableListOf<PlaybackNavigationEvent>()
        val collector = backgroundScope.launch { controller.navigationEvents.collect(events::add) }
        runCurrent()

        assertTrue(controller.play(fixtureBook("catalog-book-2"), navigationCause = "part").isSuccess)
        runCurrent()

        assertEquals(1, events.size)
        assertEquals("catalog-book-2", events.single().bookId)
        assertEquals("record-book-2", events.single().recordBookId)
        assertEquals(62_500L, events.single().wholeBookPositionMs)
        assertEquals(2_500L, events.single().partPositionMs)
        assertTrue(events.single().wasPlaying)
        collector.cancel()
    }

    @Test
    fun failedPlayDoesNotPublishOrClearTheExistingNavigationTarget() = runTest {
        var attempts = 0
        val destination = RecordingNavigationDestination("book", "record", 0, 1_000L, 1_000L, true)
        val controller = PlaybackController(
            backgroundScope,
            PlaybackLoadCommand { request ->
                if (attempts++ == 0) {
                    Result.success(PlaybackLoadResponse(request.operationId, destination))
                } else {
                    Result.failure(IllegalStateException("rejected"))
                }
            },
        )
        val events = mutableListOf<PlaybackNavigationEvent>()
        val collector = backgroundScope.launch { controller.navigationEvents.collect(events::add) }
        val book = fixtureBook("book")
        runCurrent()

        assertTrue(controller.play(book, navigationCause = "part").isSuccess)
        runCurrent()
        val existingEventId = events.single().eventId
        assertTrue(controller.play(book, navigationCause = "part").isFailure)
        runCurrent()

        assertEquals(1, events.size)
        assertEquals(existingEventId, events.single().eventId)
        collector.cancel()
    }

    @Test
    fun initialRestorePlayWithNoCauseDoesNotPublishUndoNavigation() = runTest {
        val controller = PlaybackController(
            backgroundScope,
            PlaybackLoadCommand { request ->
                Result.success(
                    PlaybackLoadResponse(
                        request.operationId,
                        RecordingNavigationDestination("book", "record", 0, 0L, 0L, false),
                    ),
                )
            },
        )
        val events = mutableListOf<PlaybackNavigationEvent>()
        val collector = backgroundScope.launch { controller.navigationEvents.collect(events::add) }

        assertTrue(controller.play(fixtureBook("book")).isSuccess)
        runCurrent()

        assertTrue(events.isEmpty())
        collector.cancel()
    }

    @Test
    fun controllerBridgeDeliversOneExternalEventWithPersistedDestinationAndTransportIntent() {
        val delivered = mutableListOf<PlaybackNavigationEvent>()
        val bridge = PlaybackNavigationEventBridge(delivered::add)
        val persisted = PlaybackNavigationEvent(
            bookId = "book",
            cause = "external_seek",
            wholeBookPositionMs = 7_500L,
            partIndex = 1,
            partPositionMs = 2_500L,
            eventId = "persisted-event",
            wasPlaying = true,
        )

        bridge.receive(persisted)

        assertEquals(listOf(persisted), delivered)
        assertEquals("book", delivered.single().bookId)
        assertEquals("persisted-event", delivered.single().eventId)
        assertEquals(2_500L, delivered.single().partPositionMs)
        assertTrue(delivered.single().wasPlaying)
    }

    @Test
    fun contextRewindNavigationRoundTripsItsAdjustmentForFeedback() {
        val event = PlaybackNavigationEvent(
            bookId = "book",
            cause = "context_rewind",
            wholeBookPositionMs = 7_500L,
            partIndex = 0,
            partPositionMs = 7_500L,
            eventId = "context-event",
            wasPlaying = true,
            contextRewindMs = 30_000L,
        )

        val delivered = mutableListOf<PlaybackNavigationEvent>()
        PlaybackNavigationEventBridge(delivered::add).receive(event)

        assertEquals(listOf(event), delivered)
    }

    @Test
    fun loadResponseUsesServiceDestinationBeforeControllerStateReplicates() {
        val destination = RecordingNavigationDestination(
            catalogBookId = "catalog-book-2",
            recordBookId = "record-book-2",
            partIndex = 1,
            partPositionMs = 2_500L,
            wholeBookPositionMs = 62_500L,
            wasPlaying = true,
        )
        val event = navigationEventFromDestination(
            cause = "part",
            eventId = "load-operation",
            destination = destination,
        )

        assertEquals(
            PlaybackNavigationEvent(
                bookId = "catalog-book-2",
                recordBookId = "record-book-2",
                cause = "part",
                wholeBookPositionMs = 62_500L,
                partIndex = 1,
                partPositionMs = 2_500L,
                eventId = "load-operation",
                wasPlaying = true,
            ),
            event,
        )
    }

    @Test
    fun failedLoadCannotCreateNavigationFromExistingControllerState() {
        val event = navigationEventFromDestination(
            cause = "part",
            eventId = "failed-load",
            destination = null,
        )

        assertEquals(null, event)
    }

    @Test
    fun appAndExternalBridgeDeliveryOfOneEventIsPublishedOnlyOnce() {
        val delivered = mutableListOf<PlaybackNavigationEvent>()
        val publisher = PlaybackNavigationEventPublisher(delivered::add)
        val bridge = PlaybackNavigationEventBridge(publisher::publish)
        val event = PlaybackNavigationEvent(
            bookId = "book",
            cause = "part",
            wholeBookPositionMs = 4_000L,
            partIndex = 0,
            partPositionMs = 4_000L,
            eventId = "same-operation",
        )

        publisher.publish(event)
        bridge.receive(event.copy(cause = "external_seek"))

        assertEquals(listOf(event), delivered)
    }

    @Test
    fun controllerMapsUnavailableUndoSeparatelyFromIoFailure() {
        val unavailable = playbackCommandFailure(
            RecordingCommands.UNDO,
            SessionError.ERROR_NOT_SUPPORTED,
        )
        val io = playbackCommandFailure(RecordingCommands.UNDO, SessionError.ERROR_IO)

        assertTrue(unavailable is UndoUnavailableException)
        assertFalse(io is UndoUnavailableException)

        assertEquals(SessionError.ERROR_NOT_SUPPORTED, undoSessionResultCode(Result.failure<Unit>(unavailable)))
        assertEquals(SessionError.ERROR_IO, undoSessionResultCode(Result.failure<Unit>(io)))
        assertEquals(androidx.media3.session.SessionResult.RESULT_SUCCESS, undoSessionResultCode(Result.success(Unit)))
    }

    @Test
    fun trustedControllerNegotiationKeepsTransportButDeniesPlaylistMutation() {
        val trustedDefaults = setOf(
            Player.COMMAND_SET_MEDIA_ITEM,
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_STOP,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
        )

        val negotiated = PlaybackCommandPolicy.withoutPlaylistMutation(trustedDefaults)

        assertFalse(Player.COMMAND_SET_MEDIA_ITEM in negotiated)
        assertFalse(Player.COMMAND_CHANGE_MEDIA_ITEMS in negotiated)
        assertTrue(Player.COMMAND_PLAY_PAUSE in negotiated)
        assertTrue(Player.COMMAND_STOP in negotiated)
        assertTrue(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM in negotiated)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM in negotiated)
        assertTrue(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM in negotiated)
        assertTrue(Player.COMMAND_SEEK_BACK in negotiated)
        assertTrue(Player.COMMAND_SEEK_FORWARD in negotiated)
    }

    @Test
    fun aTrustedControllerMutationAttemptLeavesPlaylistAndRecordingIdentityUnchanged() = runTest {
        assertTrue(PlaybackCommandPolicy.isPlaylistMutation(Player.COMMAND_SET_MEDIA_ITEM))
        assertTrue(PlaybackCommandPolicy.isPlaylistMutation(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        assertFalse(PlaybackCommandPolicy.isPlaylistMutation(Player.COMMAND_PLAY_PAUSE))

        val originalPlaylist = listOf(MediaItem.Builder().setMediaId("part-0").build())
        val delegate = playerProxy()
        val dispatch = TestDispatch(originalPlaylist.toMutableList())
        val coordinator = RecordingCoordinator(UnusedRecordsRepository, scope = backgroundScope)
        val recording = RecordingPlayer(
            delegate = delegate,
            coordinator = coordinator,
            scope = backgroundScope,
            dispatchOverride = dispatch,
        )
        try {
            val result = runCatching {
                recording.setMediaItems(
                    listOf(MediaItem.Builder().setMediaId("attacker-item").build()),
                )
            }

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is UnsupportedOperationException)
            assertEquals(originalPlaylist, dispatch.playlist)
            assertEquals(null, recording.currentBook())
        } finally {
            recording.close()
        }
    }

    @Test
    fun skipByTimeNavigationKeepsNextAndPreviousAvailableAtPlaylistBoundaries() {
        assertEquals(
            setOf(
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            ),
            PlaybackCommandPolicy.skipByTimeNavigationCommands(
                skipInsteadOfParts = true,
                canSeekForward = true,
                canSeekBack = true,
            ),
        )
        assertTrue(
            PlaybackCommandPolicy.skipByTimeNavigationCommands(
                skipInsteadOfParts = false,
                canSeekForward = true,
                canSeekBack = true,
            ).isEmpty(),
        )
        assertTrue(
            PlaybackCommandPolicy.skipByTimeNavigationCommands(
                skipInsteadOfParts = true,
                canSeekForward = true,
                canSeekBack = false,
            ).isEmpty(),
        )
    }

    @Test
    fun skipByTimeAdvertisesNextAndPreviousWhenTheLastPartHasNoAdjacentParts() = runTest {
        val recording = RecordingPlayer(
            delegate = playerProxy(
                setOf(
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_SEEK_BACK,
                    Player.COMMAND_SEEK_FORWARD,
                ),
            ),
            coordinator = RecordingCoordinator(UnusedRecordsRepository, scope = backgroundScope),
            scope = backgroundScope,
            dispatchOverride = TestDispatch(mutableListOf()),
            transport = { TransportSettings(skipInsteadOfParts = true) },
        )
        try {
            assertTrue(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
            assertTrue(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
            assertTrue(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
            assertTrue(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        } finally {
            recording.close()
        }
    }

    @Test
    fun partNavigationLeavesNextUnavailableWhenTheLastPartHasNoAdjacentParts() = runTest {
        val recording = RecordingPlayer(
            delegate = playerProxy(
                setOf(
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_SEEK_BACK,
                    Player.COMMAND_SEEK_FORWARD,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                ),
            ),
            coordinator = RecordingCoordinator(UnusedRecordsRepository, scope = backgroundScope),
            scope = backgroundScope,
            dispatchOverride = TestDispatch(mutableListOf()),
            transport = { TransportSettings(skipInsteadOfParts = false) },
        )
        try {
            assertFalse(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
            assertFalse(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
            assertTrue(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        } finally {
            recording.close()
        }
    }

    @Test
    fun skipByTimeLeavesNextAndPreviousUnavailableWhenMediaIsNotSeekable() = runTest {
        val recording = RecordingPlayer(
            delegate = playerProxy(setOf(Player.COMMAND_PLAY_PAUSE)),
            coordinator = RecordingCoordinator(UnusedRecordsRepository, scope = backgroundScope),
            scope = backgroundScope,
            dispatchOverride = TestDispatch(mutableListOf()),
            transport = { TransportSettings(skipInsteadOfParts = true) },
        )
        try {
            assertFalse(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
            assertFalse(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
            assertFalse(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
            assertFalse(recording.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        } finally {
            recording.close()
        }
    }

    private fun playerProxy(
        availableCommands: Set<Int> = emptySet(),
    ): Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java),
    ) { _, method, args ->
        when (method.name) {
            "isCommandAvailable" -> (args!![0] as Int) in availableCommands
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                Double::class.javaPrimitiveType -> 0.0
                else -> null
            }
        }
    } as Player

    private class TestDispatch(
        var playlist: MutableList<MediaItem>,
    ) : RecordingPlayerDispatch {
        override suspend fun snapshot(): RecordingPlayerSnapshot? = null
        override suspend fun resolve(request: RecordingSeekRequest): RecordingPlayerSnapshot? = null
        override suspend fun dispatch(request: RecordingSeekRequest) = Unit
        override suspend fun stopAndClear() {
            playlist.clear()
        }

        override suspend fun replacePlaylist(
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
            speed: Float,
            startPlaying: Boolean,
        ) {
            playlist = mediaItems.toMutableList()
        }
    }

    private object UnusedRecordsRepository : RecordsRepository {
        override suspend fun attach(book: Book): RecordBook = error("unused")
        override suspend fun putBookmark(bookmark: Bookmark): Bookmark = error("unused")
        override suspend fun deleteBookmark(id: String): Bookmark? = error("unused")
        override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> = emptyFlow()
        override suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession> =
            error("unused")
        override suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent> =
            error("unused")
        override suspend fun beginSession(session: HistorySession): Long = error("unused")
        override suspend fun append(
            event: HistoryEvent,
            generation: Long,
            progress: PlaybackProgress?,
        ): Boolean = error("unused")
        override suspend fun finish(
            event: HistoryEvent,
            generation: Long,
            progress: PlaybackProgress?,
        ): Boolean = error("unused")
        override suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean) = Unit
        override suspend fun interruptOpenSessions(atMs: Long) = Unit
        override suspend fun clearHistory(recordBookId: String): Long = error("unused")
        override suspend fun detach(catalogBookIds: Set<String>) = Unit
        override suspend fun retainedBooks(): List<RecordBook> = error("unused")
        override suspend fun deleteRecords(recordBookId: String) = Unit
    }

    private fun fixtureBook(id: String) = Book(
        id = id,
        title = "Book",
        author = "Author",
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 120_000L,
        parts = listOf(
            BookPart(
                id = "part-1",
                title = "Part 1",
                index = 0,
                durationMs = 60_000L,
                resource = PlaybackResource.Source(
                    SourcePartRef(
                        SourceBookRef(SourceAccount("connection", "user"), "library", id),
                        "audio-1",
                    ),
                ),
            ),
            BookPart(
                id = "part-2",
                title = "Part 2",
                index = 1,
                durationMs = 60_000L,
                resource = PlaybackResource.Source(
                    SourcePartRef(
                        SourceBookRef(SourceAccount("connection", "user"), "library", id),
                        "audio-2",
                    ),
                ),
            ),
        ),
        chapters = emptyList(),
        progress = null,
        addedAtMs = 0L,
        lastPlayedAtMs = null,
    )
}
