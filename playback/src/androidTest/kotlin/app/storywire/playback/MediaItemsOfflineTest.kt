package app.storywire.playback

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.PlaybackResource
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaItemsOfflineTest {
    @Test
    fun localPartsAreUsedForAnOfflineBook() {
        val first = Uri.Builder().scheme("file").path("/data/offline/0.audio").build()
        val second = Uri.Builder().scheme("file").path("/data/offline/1.audio").build()

        val items = MediaItems.forLocalBook(book(), listOf(first, second))

        assertEquals(first, items[0].localConfiguration?.uri)
        assertEquals(second, items[1].localConfiguration?.uri)
    }

    private fun book() = Book(
        id = "book",
        title = "Book",
        author = "Author",
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 2_000L,
        parts = listOf(
            BookPart("part-1", "Part 1", 0, 1_000L, PlaybackResource.Local(Uri.EMPTY)),
            BookPart("part-2", "Part 2", 1, 1_000L, PlaybackResource.Local(Uri.EMPTY)),
        ),
        chapters = emptyList(),
        progress = null,
        addedAtMs = 1L,
        lastPlayedAtMs = null,
    )
}
