package app.storywire.player

import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.model.records.SavedPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HistoryJumpTest {
    @Test
    fun openingBookThenReturningToEarlierPositionKeepsPlaybackPaused() = runBlocking {
        val title = InstrumentationRegistry.getArguments().getString("fixtureTitle") ?: return@runBlocking
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        val container = app.container
        val book = container.libraryRepository.observeBooks().first().single { it.title == title }
        val record = container.recordsRepository.attach(book)
        val saved = SavedPosition(record.id, book.parts.first().id, 3000L, 3000L, record.layout.revision)
        withContext(Dispatchers.Main) {
            val player = container.playbackController
            try {
                player.connect()
                player.stopAndFlush()
                for (position in listOf(saved, saved.copy(offsetMs = 1000L, wholeBookMs = 1000L))) {
                    container.restoreHistoryPosition(book.id, position).getOrThrow()
                    withTimeout(10000L) {
                        player.state.first { it.isActive && !it.isBuffering && it.currentPartPositionMs == position.offsetMs }
                    }
                    assertFalse(player.state.value.isPlaying)
                }
                val jump = container.recordsRepository.recentJumps(record.id).first()
                assertEquals(3000L, jump.origin.offsetMs)
                assertEquals(1000L, jump.actual?.offsetMs)
            } finally {
                player.stopAndFlush()
            }
        }
    }
}
