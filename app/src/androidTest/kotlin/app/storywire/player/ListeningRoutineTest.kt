package app.storywire.player

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.player.catalog.BookControls
import app.storywire.player.catalog.ListeningRoutine
import app.storywire.player.catalog.changeBook
import app.storywire.data.local.db.BookEntity
import app.storywire.data.local.db.BookPartEntity
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.model.records.PositionResolution
import app.storywire.playback.previewPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.UUID

class ListeningRoutineTest {
    @Test
    fun previewDoesNotMovePausedPlayerAndChapterStopFollowsPlayback() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        val container = app.container
        val player = container.playbackController
        val db = StorywireDatabase.create(app)
        val id = UUID.randomUUID().toString()
        val audio = File(app.cacheDir, "$id.wav")
        val initial = container.listening.settings.value
        try {
            val size = 16000 * 8
            val wav = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
                .putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
            audio.writeBytes(wav.array())
            db.catalogDao().saveAggregate(
                BookEntity(id, "Timer test", null, null, null, null, null, 8000, 1, null),
                listOf(BookPartEntity("$id-part", id, "Audio", 0, 8000, "LOCAL", Uri.fromFile(audio).toString(), null)),
                emptyList(),
            )
            val book = requireNotNull(container.libraryRepository.book(id))
            withContext(Dispatchers.Main) {
                player.connect()
                player.play(book, startPositionMs = 1000, startPlaying = false).getOrThrow()
                withTimeout(10000) { player.state.first { it.isActive && !it.isBuffering && it.currentPartPositionMs == 1000L } }
                var sampled = false
                previewPosition(app, book, PositionResolution.Resolved(0, 6000), container.offlinePlaybackResolver,
                    container.remoteConnectionRegistry.playbackResolver) { sampled = true }
                assertTrue(sampled)
                assertEquals(1000L, player.currentWholeBookPosition())
                assertFalse(player.state.value.isPlaying)
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val bedtime = ListeningRoutine(hour, (hour + 2) % 24, scheduled = true, speed = 0.75f, headset = true)
                container.listening.update { settings ->
                    settings.changeBook(id) { it.copy(controls = BookControls(backMs = 10000, routine = bedtime)) }
                }
                withTimeout(5000) {
                    container.activeTransport.first { it.backMs == 10000L }
                    player.state.first { it.playbackSpeed == 0.75f }
                }
                container.startSleepTimer(60000)
                withTimeout(5000) { container.sleepTimer.remainingMs.first { it > 0 } }
                assertTrue(container.extendFromHeadset())
                assertTrue(container.sleepTimer.remainingMs.value > 300000)
                container.cancelSleepTimer()
                container.listening.update { initial }
                withTimeout(5000) { player.state.first { it.playbackSpeed == container.bookSpeed(id) } }
                container.stopAtChapter(2500)
                withTimeout(5000) { container.sleepTimer.remainingMs.first { it > 0 } }
                delay(1800)
                assertTrue(container.sleepTimer.isActive)
                player.play()
                withTimeout(10000) {
                    player.state.first { it.isPlaying }
                    player.state.first { !it.isPlaying && !it.isBuffering }
                }
                assertTrue(player.currentWholeBookPosition() in 2450L..3300L)

                player.play()
                withTimeout(5_000L) { player.state.first { it.isPlaying } }
                val other = book.copy(id = "$id-preview", title = "Another book")
                previewPosition(
                    app,
                    other,
                    PositionResolution.Resolved(0, 6_000),
                    container.offlinePlaybackResolver,
                    container.remoteConnectionRegistry.playbackResolver,
                ) { assertFalse(player.state.value.isPlaying) }
                withTimeout(5_000L) { player.state.first { it.isPlaying } }
                assertEquals(id, player.currentBookId())
            }
        } finally {
            withContext(Dispatchers.Main) {
                container.cancelSleepTimer()
                container.listening.update { initial }
                player.stopAndFlush()
            }
            container.libraryRepository.deleteBook(id)
            db.close()
            audio.delete()
        }
        Unit
    }
}
