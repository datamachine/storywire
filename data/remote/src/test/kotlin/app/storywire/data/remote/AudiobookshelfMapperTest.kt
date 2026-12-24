package app.storywire.data.remote

import app.storywire.model.BookMath
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookshelfMapperTest {
    private val mapper = AudiobookshelfMapper()
    private val account = SourceAccount("connection-synthetic", "user-synthetic")

    @Test
    fun `library envelope excludes podcasts and preserves empty libraries`() {
        val libraries = mapper.mapLibraries("""{"libraries":[
            {"id":"books","name":"Books","mediaType":"book"},
            {"id":"podcasts","name":"Podcasts","mediaType":"podcast"}
        ]}""")
        assertEquals(listOf("books"), libraries.map { it.id })
        assertTrue(mapper.mapLibraries("""{"libraries":[]}""").isEmpty())
    }

    @Test
    fun `compact library items retain author names`() {
        val page = mapper.mapPage("""{"results":[{"id":"book","media":{"metadata":{
            "title":"Example","authorName":"Example Author"
        }}}],"total":1,"limit":20,"page":0}""", account, "library", 0)
        assertEquals("Example Author", page.items.single().author)
        assertNull(page.nextPage)
    }

    @Test
    fun `page maps safe summaries and next page`() {
        val page = mapper.mapPage(resource("library-page-1.json"), account, "synthetic-library-001", 0)

        assertEquals(1, page.items.size)
        assertEquals("Synthetic First", page.items.single().title)
        assertEquals("Author One", page.items.single().author)
        assertEquals(1, page.nextPage)
    }

    @Test
    fun `book maps ordered parts chapters and invalid duration`() {
        val book = mapper.mapBook(resource("item-multipart.json"), account, "synthetic-library-001")

        assertEquals("Synthetic Multipart Book", book.title)
        assertEquals("Example Author", book.author)
        assertEquals("Example Series", book.seriesName)
        assertEquals(2.0, book.seriesPosition)
        assertEquals(BookMath.UNKNOWN_DURATION_MS, book.totalDurationMs)
        assertEquals(listOf(0, 1), book.parts.map { it.index })
        assertEquals(listOf(60_250L, BookMath.UNKNOWN_DURATION_MS), book.parts.map { it.durationMs })
        assertTrue(book.parts.all { it.resource is PlaybackResource.Source })
        assertEquals(2, book.chapters.size)
        assertEquals(30_000L, book.chapters[0].endMs)
        assertEquals(30_000L, book.chapters[1].startMs)
        assertNull(book.cover)
        assertEquals("synthetic-item-002", book.sourceRef?.itemId)
    }

    @Test
    fun `compact library items map series and tags`() {
        val page = mapper.mapPage(
            """{"results":[{"id":"book","tags":["Sci-Fi","  Favorites ","Sci-Fi"],
            "media":{"metadata":{"title":"Example","authors":[{"name":"Example Author"}],
            "genres":["Fantasy"],"series":[{"name":"Example Series","sequence":"2.5"}]}}}],"total":1,"limit":20,"page":0}""",
            account,
            "library",
            0,
        )

        val summary = page.items.single()
        assertEquals("Example Series", summary.seriesName)
        assertEquals(2.5, summary.seriesPosition!!, 0.0)
        assertEquals(listOf("Fantasy"), summary.genres)
        assertEquals(listOf("Sci-Fi", "Favorites"), summary.tags)
    }

    @Test
    fun `compact library items default series and tags to empty`() {
        val page = mapper.mapPage(
            """{"results":[{"id":"book","media":{"metadata":{"title":"Example"}}}],"total":1,"limit":20,"page":0}""",
            account,
            "library",
            0,
        )

        val summary = page.items.single()
        assertNull(summary.seriesName)
        assertNull(summary.seriesPosition)
        assertTrue(summary.tags.isEmpty())
    }

    private fun resource(name: String): String =
        checkNotNull(javaClass.classLoader?.getResource("audiobookshelf/$name")).readText()
}
