package app.storywire.player.ui.player

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlayerContentTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun primaryControlsAndToolsRemainReachableAtLargeFontScale() {
        showPlayer(fontScale = 2f) { sampleState() }

        compose.onNodeWithContentDescription("Pause").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Skip back 30 seconds").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Skip forward 30 seconds").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Bookmark").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Chapters").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1.25×").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Timer").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun skipControlsStayInPlaceWhileBuffering() {
        val state = mutableStateOf(sampleState())
        showPlayer(fontScale = 1f, showFinishTimes = true) { state.value }
        val skip = compose.onNodeWithContentDescription("Skip forward 30 seconds")
        skip.performScrollTo().assertIsDisplayed()
        val before = skip.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { state.value = sampleState().copy(isPlaying = false, isBuffering = true) }
        compose.onNodeWithContentDescription("Loading…").assertIsDisplayed()
        assertEquals(before, skip.fetchSemanticsNode().boundsInRoot)
    }

    private fun showPlayer(fontScale: Float, showFinishTimes: Boolean = false, state: () -> PlaybackState) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = fontScale)) {
                MaterialTheme {
                    PlayerContent(
                        book = sampleBook(),
                        state = state(),
                        showFinishTimes = showFinishTimes,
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
