package app.storywire.data.local.mapping

import app.storywire.model.BookMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookAssemblyTest {

    private fun seed(
        index: Int,
        name: String,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        track: Int? = null,
        disc: Int? = null,
        durationMs: Long = 1000L,
    ) = PartSeed(index, name, title, artist, album, track, disc, durationMs)

    @Test
    fun singleFileBecomesOnePartBookWithAlbumTitle() {
        val result = BookAssembly.assemble(
            listOf(seed(0, "book.m4b", title = "Chapter 1", artist = "Jane Author", album = "My Book")),
            containerName = null,
        )
        assertEquals("My Book", result.title)
        assertEquals("Jane Author", result.author)
        assertEquals(1, result.orderedParts.size)
        assertEquals(1000L, result.totalDurationMs)
    }

    @Test
    fun singleFileTitleFallsBackToTrackTitleThenFilename() {
        assertEquals(
            "Track Title",
            BookAssembly.assemble(
                listOf(seed(0, "file.m4b", title = "Track Title", album = null)),
                null,
            ).title,
        )
        assertEquals(
            "file.m4b",
            BookAssembly.assemble(
                listOf(seed(0, "file.m4b", title = null, album = null)),
                null,
            ).title,
        )
    }

    @Test
    fun multipleFilesBecomeOneOrderedBook() {
        val result = BookAssembly.assemble(
            listOf(
                seed(0, "003.mp3", track = 3, durationMs = 100L),
                seed(1, "001.mp3", track = 1, durationMs = 200L),
                seed(2, "002.mp3", track = 2, durationMs = 300L),
            ),
            containerName = "My Book",
        )
        assertEquals(listOf(1, 2, 0), result.orderedParts.map { it.sourceIndex })
        assertEquals(3, result.orderedParts.size)
        assertEquals(600L, result.totalDurationMs)
        assertEquals("My Book", result.title)
    }

    @Test
    fun missingOptionalMetadataDoesNotCrashMapping() {
        val result = BookAssembly.assemble(
            listOf(
                seed(0, "1.mp3", title = null, artist = null, album = null, track = null),
                seed(1, "2.mp3", title = null, artist = null, album = null, track = null),
            ),
            containerName = "Folder Book",
        )
        assertEquals("Folder Book", result.title)
        assertNull(result.author)
        assertEquals(2, result.orderedParts.size)
    }

    @Test
    fun commonAlbumAcrossFilesWinsOverContainerName() {
        val result = BookAssembly.assemble(
            listOf(
                seed(0, "1.mp3", album = "Shared Album", track = 1),
                seed(1, "2.mp3", album = "Shared Album", track = 2),
            ),
            containerName = "Folder Name",
        )
        assertEquals("Shared Album", result.title)
    }

    @Test
    fun authorIsCommonArtistOnlyWhenUnambiguous() {
        val shared = BookAssembly.assemble(
            listOf(
                seed(0, "1.mp3", artist = "Jane Author", track = 1),
                seed(1, "2.mp3", artist = "Jane Author", track = 2),
            ),
            null,
        )
        assertEquals("Jane Author", shared.author)

        val mixed = BookAssembly.assemble(
            listOf(
                seed(0, "1.mp3", artist = "Jane Author", track = 1),
                seed(1, "2.mp3", artist = "Other Author", track = 2),
            ),
            null,
        )
        assertNull(mixed.author)
    }

    @Test
    fun unknownDurationMakesTotalUnknown() {
        val result = BookAssembly.assemble(
            listOf(seed(0, "1.mp3", durationMs = BookMath.UNKNOWN_DURATION_MS)),
            null,
        )
        assertEquals(BookMath.UNKNOWN_DURATION_MS, result.totalDurationMs)
        assertTrue(result.orderedParts.isNotEmpty())
    }

    @Test
    fun emptyInputProducesUntitledBook() {
        val result = BookAssembly.assemble(emptyList(), containerName = null)
        assertEquals("Untitled", result.title)
        assertEquals(0L, result.totalDurationMs)
    }
}
