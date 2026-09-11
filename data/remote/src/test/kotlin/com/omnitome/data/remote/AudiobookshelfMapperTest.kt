package com.omnitome.data.remote

import com.omnitome.model.BookMath
import com.omnitome.model.PlaybackResource
import com.omnitome.model.source.SourceAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookshelfMapperTest {
    private val mapper = AudiobookshelfMapper()
    private val account = SourceAccount("connection-synthetic", "user-synthetic")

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

    private fun resource(name: String): String =
        checkNotNull(javaClass.classLoader?.getResource("audiobookshelf/$name")).readText()
}
