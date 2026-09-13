package com.omnitome.data.remote

import com.omnitome.model.BookMath
import com.omnitome.model.PlaybackResource
import com.omnitome.model.source.SourceAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexMapperTest {
    private val mapper = PlexMapper()
    private val account = SourceAccount("plex-connection", "plex-user")

    @Test fun `maps only music sections and preserves names`() {
        val libraries = mapper.mapLibraries(resource("music-sections.json"))
        assertEquals(listOf("music-one", "music-two"), libraries.map { it.id })
        assertEquals("Audiobooks", libraries[0].name)
    }

    @Test fun `maps album page with pagination and trimmed distinct tags`() {
        val page = mapper.mapAlbumPage(resource("albums-page.json"), account, 0)
        assertEquals(2, page.items.size)
        assertEquals("album-001", page.items[0].ref.itemId)
        assertEquals("The Author", page.items[0].author)
        assertEquals(listOf("Fiction", "Favorites"), page.items[0].tags)
        assertEquals(1, page.nextPage)
    }

    @Test fun `maps tracks deterministically and retains unknown duration`() {
        val book = mapper.mapBook(resource("album-with-tracks.json"), account)
        assertEquals("album-001", book.sourceRef?.itemId)
        assertEquals(listOf("part-track-1", "part-track-3", "part-track-2", "part-track-4"), book.parts.map { (it.resource as PlaybackResource.Source).ref.audioFileId })
        assertEquals(BookMath.UNKNOWN_DURATION_MS, book.parts[1].durationMs)
        assertEquals(listOf(0, 1, 2, 3), book.parts.map { it.index })
    }

    @Test fun `selects one alternate media part`() {
        val book = mapper.mapBook(resource("album-alternate-media.json"), account)
        assertEquals("part-supported", (book.parts.single().resource as PlaybackResource.Source).ref.audioFileId)
    }

    @Test(expected = RemoteProtocolException::class)
    fun `rejects track with multiple media parts`() {
        mapper.mapBook(resource("invalid-media.json"), account)
    }

    @Test(expected = RemoteProtocolException::class)
    fun `rejects track when no media part has a supported audio format`() {
        mapper.mapBook(
            """{"MediaContainer":{"Metadata":[{"ratingKey":"album","parentKey":"/library/sections/music","title":"Album"},{"ratingKey":"track","parentRatingKey":"album","title":"Track","Media":[{"id":1,"Part":[{"id":2,"file":"/track.mkv"}]}]}]}}""",
            account,
        )
    }

    private fun resource(name: String): String = checkNotNull(javaClass.classLoader?.getResource("plex/$name")).readText()
}
