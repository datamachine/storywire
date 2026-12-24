package app.storywire.player.ui.records

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import app.storywire.model.records.Bookmark
import app.storywire.model.records.SavedPosition
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BookmarkEditorTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun editorFieldsAndActionsFitAtLargeFontScale() {
        val original = Bookmark(
            id = "bookmark-editor-test",
            position = SavedPosition("record-book", "part-1", 3_000L, 3_000L, "layout"),
            title = "Original",
            note = "Old note",
            createdAtMs = 1L,
            updatedAtMs = 1L,
        )
        var saved: Bookmark? = null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    BookmarkEditor(
                        bookmark = original,
                        positionLabel = "Saved position · 0:03",
                        onSave = { saved = it },
                        onDismiss = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Edit bookmark").assertIsDisplayed()
        compose.onNodeWithText("Saved position · 0:03").assertIsDisplayed()
        compose.onNodeWithText("Title").assertIsDisplayed()
        compose.onNodeWithText("Note").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Save").performClick()
        assertEquals(original, saved)
    }
}
