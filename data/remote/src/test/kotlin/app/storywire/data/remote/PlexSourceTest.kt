package app.storywire.data.remote

import app.storywire.model.BookMath
import app.storywire.model.PlaybackResource
import app.storywire.model.source.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PlexSourceTest {
    private val server = MockWebServer().apply { start() }
    private val account = SourceAccount("plex", "user")
    private val ref = SourceBookRef(account, "music-one", "album-001")
    @After fun cleanup() { server.shutdown() }
    private fun source(store: PlexArtworkStore? = null) = PlexSource(plexClient(server), account, store, pageSize = 2)

    @Test fun `album enrichment sums tracks and matches narrator and smart collections by identity`() = runBlocking {
        fun page(metadata: String) = server.enqueue(MockResponse().setBody("""{"MediaContainer":{"Metadata":[$metadata]}}"""))
        page("""{"ratingKey":"42","type":"album","title":"Book","year":2009}""")
        page("""{"parentRatingKey":"42","duration":4500},{"parentRatingKey":"42","duration":900},{"parentRatingKey":"7","duration":300}""")
        page("""{"title":"Cycle","subtype":"album","content":"server://example/path?type=9&sort=titleSort&album.mood=10"}""")
        page("""{"ratingKey":"42","type":"album","Style":[{"tag":"Reader"}],"Mood":[{"id":10,"tag":"Series: Cycle"}],"Collection":[{"tag":"Shelf"}]}""")
        val book = PlexSource(plexClient(server), account, enrichCatalog = true).books("music-one", 0).items.single()
        assertEquals(5400L, book.durationMs)
        assertEquals(2009, book.releaseYear)
        assertEquals(listOf("Reader"), book.narrators)
        assertEquals(listOf("Shelf", "Cycle"), book.collections)
        assertEquals(4, server.requestCount)
    }

    @Test fun `browses music sections and paged album summaries with tags`() = runBlocking {
        server.enqueue(MockResponse().setBody(plexFixture("music-sections.json")))
        server.enqueue(MockResponse().setBody(plexFixture("albums-page.json")))
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"offset":2,"size":0,"totalSize":2}}"""))
        val source = source()
        assertEquals(RemoteProvider.PLEX, source.provider)
        assertEquals(listOf("music-one", "music-two"), source.libraries().map { it.id })
        val page = source.books("music-one", 0)
        assertEquals(listOf("Fiction", "Favorites"), page.items.first().tags)
        assertEquals(1, page.nextPage)
        assertNull(source.books("music-one", 1).nextPage)
        server.takeRequest()
        assertEquals("9", server.takeRequest().requestUrl?.queryParameter("type"))
        assertEquals("2", server.takeRequest().requestUrl?.queryParameter("X-Plex-Container-Start"))
    }

    @Test fun `import fetches metadata and all children pages preserving ordering and unknown duration`() = runBlocking {
        enqueuePlexAlbum(server, childPageSize = 2)
        val book = source().book(ref)
        assertEquals("First Album", book.title)
        assertEquals(listOf("part-track-1", "part-track-3", "part-track-2", "part-track-4"), book.parts.map { (it.resource as PlaybackResource.Source).ref.audioFileId })
        assertEquals(BookMath.UNKNOWN_DURATION_MS, book.parts[1].durationMs)
        assertEquals(ref, book.sourceRef)
        assertEquals("/library/metadata/album-001", server.takeRequest().path)
        assertEquals("0", server.takeRequest().requestUrl?.queryParameter("X-Plex-Container-Start"))
        assertEquals("2", server.takeRequest().requestUrl?.queryParameter("X-Plex-Container-Start"))
    }

    @Test fun `foreign accounts are rejected before metadata artwork or download requests`() = runBlocking {
        val foreign = ref.copy(account = SourceAccount("other", "user"))
        val source = source()
        assertThrows(IllegalArgumentException::class.java) { runBlocking { source.book(foreign) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { source.cover(foreign) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { source.downloadBackend.refreshBook(foreign) } }
        assertEquals(0, server.requestCount)
    }

    @Test fun `artwork is fetched with server credentials and handed to private storage`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"Metadata":[{"ratingKey":"album-001","thumb":"/library/metadata/album-001/thumb/1"}]}}"""))
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody("fixture-image"))
        var stored = ""
        source(PlexArtworkStore { actual, bytes -> assertEquals(ref, actual); stored = bytes.decodeToString(); null }).cover(ref)
        assertEquals("fixture-image", stored)
        server.takeRequest()
        val art = server.takeRequest()
        assertEquals("/library/metadata/album-001/thumb/1", art.path)
        assertEquals("server-secret", art.getHeader("X-Plex-Token"))
        assertFalse(art.path.orEmpty().contains("secret"))
    }

    @Test fun `mismatched album identity and malformed children pagination fail`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"Metadata":[{"ratingKey":"other","title":"Other"}]}}"""))
        assertThrows(RemoteProtocolException::class.java) { runBlocking { source().book(ref) } }
        enqueuePlexAlbum(server, childPageSize = 2, wrongOffset = true)
        assertThrows(RemoteProtocolException::class.java) { runBlocking { source().book(ref) } }
        Unit
    }

    @Test fun `server shortened album pages continue at actual returned offset`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"offset":0,"size":1,"totalSize":2,"Metadata":[{"ratingKey":"one","title":"One"}]}}"""))
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"offset":1,"size":1,"totalSize":2,"Metadata":[{"ratingKey":"two","title":"Two"}]}}"""))
        val source = source()
        val first = source.books("music-one", 0)
        val second = source.books("music-one", first.nextPage!!)
        assertEquals("two", second.items.single().ref.itemId)
        assertNull(second.nextPage)
        server.takeRequest()
        assertEquals("1", server.takeRequest().requestUrl?.queryParameter("X-Plex-Container-Start"))
    }

    @Test fun `album cannot silently move to another section or change metadata type`() = runBlocking {
        for (extra in listOf("\"librarySectionID\":\"other-section\"", "\"type\":\"movie\"")) {
            server.enqueue(MockResponse().setBody("""{"MediaContainer":{"Metadata":[{"ratingKey":"album-001",$extra}]}}"""))
            assertThrows(RemoteProtocolException::class.java) { runBlocking { source(PlexArtworkStore { _, _ -> null }).cover(ref) } }
        }
        assertEquals(2, server.requestCount)
    }
}

internal fun plexClient(server: MockWebServer) = PlexServerClient(ServerAddress.parse(server.url("/").toString()), "server-secret", "device", true)

internal fun enqueuePlexAlbum(server: MockWebServer, fixture: String = "album-with-tracks.json", childPageSize: Int = 100, wrongOffset: Boolean = false, transform: (String) -> String = { it }) {
    val container = Json.parseToJsonElement(transform(plexFixture(fixture))).jsonObject.getValue("MediaContainer").jsonObject
    val items = container.getValue("Metadata").jsonArray
    val album = items.single { it.jsonObject["Media"] == null }
    server.enqueue(MockResponse().setBody(buildJsonObject { put("MediaContainer", buildJsonObject { put("Metadata", JsonArray(listOf(album))) }) }.toString()))
    val tracks = items.filter { it != album }
    tracks.chunked(childPageSize).forEachIndexed { page, children ->
        server.enqueue(MockResponse().setBody(buildJsonObject {
            put("MediaContainer", buildJsonObject {
                put("offset", if (wrongOffset) 999 else page * childPageSize)
                put("totalSize", tracks.size); put("size", children.size); put("Metadata", JsonArray(children))
            })
        }.toString()))
    }
}
