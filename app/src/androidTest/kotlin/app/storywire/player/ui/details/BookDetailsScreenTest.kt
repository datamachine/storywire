package app.storywire.player.ui.details

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackResource
import app.storywire.player.StorywireApplication
import app.storywire.player.ui.player.PlaybackAction
import org.junit.Rule
import org.junit.Test

class BookDetailsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun actionsAndToolsRemainReachableAtLargeFontScale() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        val book = sampleBook()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    BookDetailsContent(
                        onLibraryGroup = { _, _ -> },
                        library = app.container.listening,
                        book = book,
                        progress = null,
                        onOpenPlayer = {},
                        playbackAction = PlaybackAction.Play,
                        onPlaybackAction = {},
                        onPlayAt = {},
                        onPlayPart = {},
                        onBookmarks = {},
                        onHistory = {},
                        currentChapterIndex = null,
                        currentPartIndex = null,
                        download = null,
                        onDownloadAction = {},
                        onRemoveDownload = {},
                    )
                }
            }
        }

        compose.onAllNodesWithText("The Long Road").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Play").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Listen Later").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Favorite").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Bookmarks").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("History").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Chapters").assertDoesNotExist()
        compose.onNodeWithText("Chapter 1").assertDoesNotExist()
    }

    private fun sampleBook() = Book(
        id = "compose-details-book",
        title = "The Long Road",
        author = "A. Reader",
        seriesName = null,
        seriesPosition = null,
        description = "A test book description.",
        cover = null,
        totalDurationMs = 600_000L,
        parts = listOf(
            BookPart(
                id = "compose-details-part-1",
                title = "Part 1",
                index = 1,
                durationMs = 600_000L,
                resource = PlaybackResource.Local(Uri.parse("file:///tmp/compose-details.mp3")),
            ),
        ),
        chapters = listOf(Chapter("compose-details-chapter-1", "Chapter 1", 0L, 600_000L)),
        progress = null,
        addedAtMs = 1L,
        lastPlayedAtMs = null,
    )
}
