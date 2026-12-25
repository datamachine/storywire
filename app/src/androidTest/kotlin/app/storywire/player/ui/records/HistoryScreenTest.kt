package app.storywire.player.ui.records

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.data.local.db.BookEntity
import app.storywire.data.local.db.BookPartEntity
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.SavedPosition
import app.storywire.player.StorywireApplication
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class HistoryScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun tabsAndSessionDetailsKeepIndependentScrollPositions() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        val id = UUID.randomUUID().toString()
        val db = StorywireDatabase.create(app)
        val records = app.container.recordsRepository
        try {
            runBlocking {
                db.catalogDao().saveAggregate(
                    BookEntity(id, "History sample", null, null, null, null, null, 120_000L, 1L, null),
                    listOf(BookPartEntity("$id-part", id, "Opening", 0, 120_000L, "LOCAL", "content://fixture/audio", null)),
                    emptyList(),
                )
                val record = records.attach(checkNotNull(app.container.libraryRepository.book(id)))
                for (index in 1..24) {
                    val session = HistorySession("$id-$index", record.id, 1_000L, null, false, false)
                    val generation = records.beginSession(session)
                    val time = index * 1_000L
                    val point = SavedPosition(record.id, "$id-part", time, time, record.layout.revision)
                    val event = HistoryEvent(
                        session.id, session.id, 1L, 1_000L, EventKind.START, point, null, point,
                        OperationStatus.COMPLETED, null, null,
                    )
                    check(records.append(event, generation, null))
                    records.endSession(session.id, 2_000L, interrupted = false)
                }
            }
            compose.setContent {
                MaterialTheme {
                    HistoryScreen(container = app.container, catalogBookId = id, onBack = {})
                }
            }
            compose.waitUntil(timeoutMillis = 5_000L) {
                compose.onAllNodesWithText("Earlier").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(13)
            compose.onNodeWithText("0:12").assertIsDisplayed()
            compose.onNodeWithText("Sessions").performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(16)
            compose.onNodeWithText("0:08", substring = true).performClick()
            compose.onNodeWithText("Session").assertIsDisplayed()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("0:08", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Saved positions").performClick()
            compose.onNodeWithText("0:12").assertIsDisplayed()
        } finally {
            runBlocking {
                records.recordBook(id)?.let { records.deleteRecords(it.id) }
                app.container.libraryRepository.deleteBook(id)
            }
            db.close()
        }
    }

    @Test
    fun missingRecordKeepsBackActionVisibleAtLargeFontScale() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    HistoryScreen(
                        container = app.container,
                        recordBookId = "compose-missing-history-record",
                        onBack = {},
                    )
                }
            }
        }

        compose.waitUntil(timeoutMillis = 5_000L) {
            compose.onAllNodesWithText("This history record is no longer available.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Listening history").assertIsDisplayed()
        compose.onNodeWithText("This history record is no longer available.").assertIsDisplayed()
        compose.onNodeWithText("Back").assertIsDisplayed()
    }
}
