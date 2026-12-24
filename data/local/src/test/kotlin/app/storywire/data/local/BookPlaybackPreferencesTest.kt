package app.storywire.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookPlaybackPreferencesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun speedAndTimerPositionsAreIsolatedByCatalogBook() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) {
                folder.root.resolve("settings.preferences_pb")
            }
            val books = BookPlaybackPreferences(store)
            val first = "server-a/item"
            val second = "server-b/item"
            val point = SleepRecovery(SleepPosition(0, 42L), SleepPosition(2, 12L), elapsedMs = 300_000L)
            books.setSpeed(first, 1.5f)
            books.saveRecovery(first, point)
            assertNull(books.speedOverride(second))
            assertNull(books.recovery(second).first())
            assertEquals(point, books.recovery(first).first())
            books.dismissRecovery(first)
            assertEquals(point.copy(dismissed = true), books.recovery(first).first())
            books.setSpeed(second, 2f)
            books.setSpeed(first, null)
            assertNull(books.speedOverride(first))
            val replacement = SleepRecovery(SleepPosition(1, 123L))
            books.saveRecovery(first, replacement)
            assertEquals(replacement, books.recovery(first).first())
            books.clear(setOf(first))
            assertNull(books.recovery(first).first())
            assertEquals(2f, books.speedOverride(second))
        } finally {
            scope.cancel()
        }
    }
}
