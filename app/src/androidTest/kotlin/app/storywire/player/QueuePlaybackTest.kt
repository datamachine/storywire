package app.storywire.player

import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.player.catalog.QueuePolicy
import app.storywire.data.local.db.StorywireDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class QueuePlaybackTest {
    @Test
    fun naturalEndHonorsSleepTimerThenAdvances() = runBlocking {
        val fixture = InstrumentationRegistry.getArguments().getString("fixtureTitle") ?: return@runBlocking
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        val container = app.container
        val library = container.listening
        val controller = container.playbackController
        val original = library.settings.value
        val book = container.libraryRepository.observeBooks().first().single { it.title == fixture }
        val db = StorywireDatabase.create(app)
        val dao = db.catalogDao()
        val template = requireNotNull(dao.bookWithRelations(book.id))
        val ids = List(2) { UUID.randomUUID().toString() }
        try {
            for (id in ids) {
                dao.saveAggregate(template.book.copy(id = id, title = id),
                    template.parts.map { it.copy(id = UUID.randomUUID().toString(), bookId = id) }, emptyList())
                library.toggle(id, false)
            }
            library.update { it.copy(queue = QueuePolicy(autoplay = true)) }
            val first = requireNotNull(container.libraryRepository.book(ids.first()))
            withContext(Dispatchers.Main) {
                for (sleep in listOf(true, false)) {
                    container.playBook(first, positionMs = first.totalDurationMs - 1800L)
                    withTimeout(10000) { controller.state.first { it.isPlaying } }
                    if (sleep) {
                        container.sleepTimer.start(60000) {}
                        withTimeout(10000) { controller.state.first { !it.isPlaying && !it.isBuffering } }
                        delay(500)
                        assertEquals(ids.first(), controller.currentBookId())
                        container.cancelSleepTimer()
                        controller.stopAndFlush()
                    } else {
                        withTimeout(10000) {
                            controller.currentBook.first { it?.id == ids.last() }
                            controller.state.first { it.isPlaying }
                        }
                    }
                }
            }
        } finally {
            library.update { original }
            withContext(Dispatchers.Main) {
                container.cancelSleepTimer()
                controller.stopAndFlush()
            }
            for (id in ids) {
                if (id in library.saved.value.later) library.toggle(id, false)
                container.recordsRepository.detach(setOf(id))
                dao.deleteBook(id)
            }
            db.close()
            // Flush pending preference writes before instrumentation terminates the app.
            check(app.getSharedPreferences("listening", android.content.Context.MODE_PRIVATE).edit().commit())
        }
        Unit
    }
}
