package app.storywire.player.ui.player

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackResource
import app.storywire.playback.PlaybackState
import org.junit.Rule
import org.junit.Test

class PlayerContentTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun primaryControlsAndToolsRemainReachableAtLargeFontScale() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MaterialTheme {
                    PlayerContent(
                        book = sampleBook(),
                        state = sampleState(),
                        showFinishTimes = false,
                        sleepRemainingMs = 0L,
                        skipIntervalMs = 30_000L,
                        forwardMs = 30_000L,
                        onRetry = {},
                        onPlayPause = {},
                        onSeek = { _, _ -> },
                        onSkip = {},
                        inGrace = false,
                        onSleepRecovery = null,
                        onShowChapters = {},
                        onBookDetails = {},
                        onShowSpeed = {},
                        onShowTimer = {},
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("Pause").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Skip back 30 seconds").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Skip forward 30 seconds").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Bookmark").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Chapters").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1.25×").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Timer").performScrollTo().assertIsDisplayed()
    }

    private fun sampleBook() = Book(
        id = "compose-player-book",
        title = "The Long Road",
        author = "A. Reader",
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 600_000L,
        parts = listOf(
            BookPart(
                id = "compose-part-1",
                title = "Part 1",
                index = 1,
                durationMs = 600_000L,
                resource = PlaybackResource.Local(Uri.parse("file:///tmp/compose-book.mp3")),
            ),
        ),
        chapters = listOf(
            Chapter("compose-chapter-1", "Chapter 1", 0L, 300_000L),
            Chapter("compose-chapter-2", "Chapter 2", 300_000L, 600_000L),
        ),
        progress = null,
        addedAtMs = 1L,
        lastPlayedAtMs = null,
    )

    private fun sampleState() = PlaybackState(
        isActive = true,
        isPlaying = true,
        isBuffering = false,
        wholeBookPositionMs = 120_000L,
        wholeBookDurationMs = 600_000L,
        currentPartIndex = 0,
        currentPartPositionMs = 120_000L,
        currentChapterIndex = 0,
        playbackSpeed = 1.25f,
        hasError = false,
    )
}
