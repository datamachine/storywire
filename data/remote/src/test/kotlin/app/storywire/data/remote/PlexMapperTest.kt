package app.storywire.data.remote

import app.storywire.model.BookMath
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexMapperTest {
    private val mapper = PlexMapper()
    private val account = SourceAccount("plex-connection", "plex-user")

    @Test fun `keeps server addition and release dates distinct across album formats`() {
        val page = mapper.mapAlbumPage(
            """{"MediaContainer":{
                "Metadata":[{"ratingKey":"1","title":"Classic","addedAt":1800000000,"originallyAvailableAt":"1992-06-05"}],
                "Directory":[{"ratingKey":"2","title":"Missing","addedAt":0,"originallyAvailableAt":""}]
            }}""",
            account, "music", 0,
        )
        val classic = page.items.single { it.title == "Classic" }
        assertEquals(1800000000L, classic.sourceAddedAtSeconds)
        assertEquals("1992-06-05", classic.releaseDate)
        val missing = page.items.single { it.title == "Missing" }
        assertEquals(null, missing.sourceAddedAtSeconds)
        assertEquals(null, missing.releaseDate)
    }

    @Test fun `sort titles supply series order without replacing the displayed title`() {
        val album = resource("album-with-tracks.json").replace(
            "\"First Album\"", "\"First Album\", \"titleSort\": \"Northern Lights, Book 10 - First Album\"",
        )
        val book = mapper.mapBook(album, account)
        val summary = mapper.mapAlbumPage(album, account, "music-one", 0).items.first()
        assertEquals("First Album", summary.title)
        assertEquals("Northern Lights", summary.seriesName)
        assertEquals(10.0, summary.seriesPosition)
        assertEquals(summary.seriesName, book.seriesName)
        assertEquals(summary.seriesPosition, book.seriesPosition)
    }

    @Test fun `series inference requires explicit markers or a dated issue`() {
        assertEquals(null, plexSeries("Moon", "The Moon"))
        assertEquals(PlexSeries("Sky", 2.5), plexSeries(null, "Sky, Book 2.5 - Clouds"))
        assertEquals(PlexSeries("Sky", 1.0), plexSeries("Sky, Book 1-3 - Omnibus", "Omnibus"))
        assertEquals(PlexSeries("Sky", 4.0), plexSeries("Sky, Book IV - Stars", "Stars"))
        assertEquals(PlexSeries("Sky", 2.0), plexSeries(null, "Clouds (Sky, Book 2)"))
        assertEquals(PlexSeries("Night", null), plexSeries(null, "2023b - Night, March"))
    }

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
        assertEquals(listOf("Fiction"), page.items[0].genres)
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
