package app.storywire.player.ui.records

import android.text.format.DateFormat
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.model.records.Bookmark
import app.storywire.model.records.SavedPosition
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BookmarkRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val mark = Bookmark(
        id = "mark",
        position = SavedPosition("record", "part", 63_000L, null, "layout"),
        title = "A clue",
        note = "Look again",
        createdAtMs = 1_700_000_000_000L,
        updatedAtMs = 1_800_000_000_000L,
    )

    @Test
    fun showsCreationTimeAndKeepsActionsSeparate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val saved = Date(mark.createdAtMs)
        val date = DateFormat.getDateFormat(context).format(saved)
        val time = DateFormat.getTimeFormat(context).format(saved)
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                BookmarkRow(
                    mark, null, null, playbackEnabled = true,
                    onJump = { actions.add("jump") },
                    onEdit = { actions.add("edit") },
                    onDelete = { actions.add("delete") },
                )
            }
        }
        compose.onNodeWithText("A clue").assertIsDisplayed()
        compose.onNodeWithText("1:03 · Saved position").assertIsDisplayed()
        compose.onNodeWithText("$date · $time").assertIsDisplayed()
        compose.onNodeWithText("Look again").assertIsDisplayed()
        compose.onNodeWithText("Go").performClick()
        compose.onNodeWithContentDescription("Edit bookmark").performClick()
        compose.onNodeWithContentDescription("Delete bookmark").performClick()
        assertEquals(listOf("jump", "edit", "delete"), actions)
    }

    @Test
    fun retainedBookmarkKeepsPositionVisibleWithGoDisabled() {
        compose.setContent {
            MaterialTheme {
                BookmarkRow(
                    mark.copy(title = null, note = null), null, null, playbackEnabled = false,
                    onJump = {}, onEdit = {}, onDelete = {},
                )
            }
        }
        compose.onNodeWithText("1:03 · Saved position").assertIsDisplayed()
        compose.onNodeWithText("Go").assertIsNotEnabled()
    }
}
