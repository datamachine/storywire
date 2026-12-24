package app.storywire.data.remote

import app.storywire.model.source.SourcePage
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Optional indexes for audiobook agents. Only the selected server is contacted. */
internal class PlexCatalogMetadata(
    private val client: PlexServerClient,
    private val decode: (String) -> PlexContainer,
) {
    private data class Extras(val durations: Map<String, Long>, val moods: Map<String, List<String>>)
    private val sections = ConcurrentHashMap<String, Extras>()

    suspend fun enrich(section: String, page: Int, source: SourcePage): SourcePage = withContext(Dispatchers.Default) {
        if (source.items.isEmpty()) return@withContext source
        if (page == 0) sections.remove(section)
        val extras = sections.getOrPut(section) {
            Extras(optional { durations(section) }.orEmpty(), optional { collections(section) }.orEmpty())
        }
        val books = source.items.chunked(50).flatMap { batch ->
            val ids = batch.map { it.ref.itemId }.filter { it.all(Char::isDigit) }
            val albums = if (ids.isEmpty()) emptyMap() else optional {
                decode(client.album(ids.joinToString(","))).Metadata
                    .filter { it.type == "album" && (it.librarySectionID == null || it.librarySectionID == section) }
                    .associateBy { it.ratingKey }
            }.orEmpty()
            batch.map { book ->
                val album = albums[book.ref.itemId]
                val names = album?.Mood.orEmpty().flatMap { extras.moods[it.id].orEmpty() }
                book.copy(
                    durationMs = extras.durations[book.ref.itemId],
                    narrators = album?.Style.orEmpty().mapNotNull { it.tag }.ifEmpty { book.narrators },
                    collections = (book.collections + album?.Collection.orEmpty().mapNotNull { it.tag } + names).distinct(),
                )
            }
        }
        if (source.nextPage == null) sections.remove(section)
        source.copy(items = books)
    }

    private suspend fun durations(section: String): Map<String, Long> {
        val totals = mutableMapOf<String, Long>()
        val unknown = mutableSetOf<String>()
        pages(section, "all", mapOf("type" to "10")) { track ->
            val id = track.parentRatingKey ?: return@pages
            val ms = track.duration
            if (ms == null || ms <= 0) unknown += id else totals[id] = (totals[id] ?: 0L) + ms
        }
        return totals - unknown
    }

    private suspend fun collections(section: String): Map<String, List<String>> {
        val result = mutableMapOf<String, MutableList<String>>()
        pages(section, "collections", emptyMap()) { collection ->
            val name = collection.title ?: return@pages
            if (collection.subtype != "album") return@pages
            // Match a single mood rule locally. Never follow a URL supplied in collection metadata.
            val query = collection.content?.substringAfter('?', "")?.split('&').orEmpty()
            val rules = query.filterNot { it.substringBefore('=') in setOf("type", "limit", "sort") }
            val rule = rules.singleOrNull()?.takeIf { it.startsWith("album.mood=") } ?: return@pages
            result.getOrPut(rule.substringAfter('=')) { mutableListOf() } += name
        }
        return result
    }

    private suspend fun pages(section: String, path: String, filter: Map<String, String>, visit: (PlexMetadata) -> Unit) {
        var offset = 0
        repeat(1000) {
            val request = RemoteRequest.get("library", "sections", section, path, query = filter + mapOf(
                "X-Plex-Container-Start" to offset.toString(), "X-Plex-Container-Size" to "500",
            ))
            val page = decode(client.metadata(request))
            if (page.offset != null && page.offset != offset) throw RemoteProtocolException("Unexpected index offset")
            page.Metadata.forEach(visit)
            offset += page.Metadata.size
            if (offset >= (page.totalSize ?: offset)) return
            if (page.Metadata.isEmpty()) throw RemoteProtocolException("Incomplete index")
        }
        throw RemoteProtocolException("Index too large")
    }

    private suspend fun <T> optional(load: suspend () -> T): T? = try {
        load()
    } catch (error: IOException) {
        if (error is RemoteSecurityException || error is RemoteHttpException && error.statusCode in listOf(401, 403)) throw error
        null
    }
}
