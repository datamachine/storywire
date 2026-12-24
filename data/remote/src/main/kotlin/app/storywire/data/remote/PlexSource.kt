package app.storywire.data.remote

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import app.storywire.model.Book
import app.storywire.model.PlaybackResource
import app.storywire.model.source.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Receives authenticated artwork bytes and returns an app-owned, token-free URI. */
fun interface PlexArtworkStore {
    suspend fun store(ref: SourceBookRef, bytes: ByteArray): Uri?
}

class PlexArtworkCache(context: Context) : PlexArtworkStore {
    private val context = context.applicationContext
    private val directories = java.util.concurrent.ConcurrentHashMap<String, File>()

    /** Resolve app-owned artwork even if the server is currently unreachable. */
    suspend fun cached(ref: SourceBookRef, allowStale: Boolean = false): Uri? = withContext(Dispatchers.IO) {
        val connection = ref.account.connectionId
        if (connection.isBlank() || connection == ".." || '/' in connection) return@withContext null
        val file = File(context.filesDir, "covers/remote/plex/$connection/${fileName(ref)}")
        if (!file.isFile || file.length() == 0L) return@withContext null
        if (!allowStale && System.currentTimeMillis() - file.lastModified() > 86_400_000L) return@withContext null
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun fileName(ref: SourceBookRef) = SourceIdentity.bookId(ref).substringAfter(':') + ".img"

    override suspend fun store(ref: SourceBookRef, bytes: ByteArray): Uri = withContext(Dispatchers.IO) {
        val directory = directories.getOrPut(ref.account.connectionId) {
            File(context.filesDir, "covers/remote/plex/${ref.account.connectionId}")
        }.apply { mkdirs() }
        val target = File(directory, fileName(ref))
        val temporary = File.createTempFile("plex-", ".tmp", directory)
        try {
            temporary.outputStream().use { it.write(bytes) }
            check(temporary.renameTo(target)) { "Could not commit Plex cover cache" }
        } finally { temporary.delete() }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
    }

    suspend fun clear(account: SourceAccount) = clearExcept(account, emptySet())

    suspend fun clearExcept(account: SourceAccount, preservedRefs: Set<SourceBookRef>) = withContext(Dispatchers.IO) {
        val retained = preservedRefs
            .asSequence()
            .filter { it.account == account }
            .map { SourceIdentity.bookId(it).substringAfter(':') + ".img" }
            .toSet()
        val directory = directories[account.connectionId]
            ?: File(context.filesDir, "covers/remote/plex/${account.connectionId}")
        if (retained.isEmpty()) {
            directory.deleteRecursively()
            directories.remove(account.connectionId)
            return@withContext
        }
        directory.listFiles()?.forEach { file ->
            if (file.name !in retained) file.deleteRecursively()
        }
        if (!directory.exists()) directories.remove(account.connectionId)
    }
}

/** Music sections are libraries, albums are books, and original media parts are stable audio identities. */
class PlexSource(
    internal val client: PlexServerClient,
    override val account: SourceAccount,
    private val artworkStore: PlexArtworkStore? = null,
    private val pageSize: Int = 100,
    enrichCatalog: Boolean = false,
) : RemoteSourceAdapter {
    init { require(pageSize in 1..1000) }
    override val provider = RemoteProvider.PLEX
    private val json = Json { ignoreUnknownKeys = true }
    private val mapper = PlexMapper(json)
    private val extras = if (enrichCatalog) PlexCatalogMetadata(client, ::decode) else null
    private val pageOffsets = ConcurrentHashMap<Pair<String, Int>, Int>()
    override val playbackResolver = PlexPlaybackResolver(this)
    override val downloadBackend = PlexDownloadTransport(this)

    override suspend fun libraries(): List<SourceLibrary> = mapper.mapLibraries(client.libraries())

    override suspend fun books(libraryId: String, page: Int): SourcePage {
        require(libraryId.isNotBlank() && page >= 0 && page <= Int.MAX_VALUE / pageSize)
        val offset = if (page == 0) 0 else pageOffsets[libraryId to page] ?: page * pageSize
        val body = client.albums(libraryId, offset, pageSize)
        val container = decode(body)
        validatePage(container, offset, container.Directory.size + container.Metadata.size)
        val result = mapper.mapAlbumPage(body, account, libraryId, page)
        result.nextPage?.let { pageOffsets[libraryId to it] = Math.addExact(offset, container.Directory.size + container.Metadata.size) }
        return extras?.enrich(libraryId, page, result) ?: result
    }

    override suspend fun book(ref: SourceBookRef): Book = loadAlbum(ref).book

    override suspend fun cover(ref: SourceBookRef): Uri? {
        requireAccount(ref)
        val store = artworkStore ?: return null
        val album = albumMetadata(ref)
        val route = album.thumb?.takeIf(String::isNotBlank)?.let(client::route) ?: return null
        return client.http.withResponse(route) { response ->
            if (response.code == 404) return@withResponse null
            if (response.code !in 200..299) throw RemoteHttpException(response.code, "artwork", "Plex")
            if (response.header("Content-Type")?.substringBefore(';')?.startsWith("image/", true) != true) return@withResponse null
            val body = response.body ?: return@withResponse null
            if (body.contentLength() > MAX_COVER_BYTES || body.source().request(MAX_COVER_BYTES + 1)) throw RemoteProtocolException("Plex artwork too large")
            val bytes = body.bytes()
            if (bytes.isEmpty()) throw RemoteProtocolException("Plex artwork was empty")
            store.store(ref, bytes)
        }
    }

    internal fun requireAccount(ref: SourceBookRef) {
        require(ref.account == account) { "Source account does not match the Plex connection" }
    }

    internal suspend fun loadAlbum(ref: SourceBookRef): PlexLoadedAlbum {
        requireAccount(ref)
        val album = albumMetadata(ref)
        val tracks = mutableListOf<PlexMetadata>()
        var offset = 0
        do {
            val children = decode(client.tracks(ref.itemId, offset, pageSize))
            validatePage(children, offset, children.Metadata.size)
            children.Metadata.forEach { track ->
                if (track.parentRatingKey != ref.itemId) throw RemoteProtocolException("Plex track belongs to a different album")
                if (track.type != null && track.type != "track") throw RemoteUnsupportedPlaybackException("Plex album contains unsupported metadata")
                if (track.Media.isEmpty()) throw RemoteUnsupportedPlaybackException("Plex track has no original media")
            }
            tracks += children.Metadata
            offset = Math.addExact(offset, children.Metadata.size)
            val more = children.totalSize?.let { offset < it } ?: false
            if (more && children.Metadata.isEmpty()) throw RemoteProtocolException("Plex track pagination made no progress")
        } while (more)
        val routes = linkedMapOf<String, String>()
        tracks.forEach { track ->
            val part = mapper.selectPart(track)
            val id = part.id?.takeIf(String::isNotBlank) ?: part.key?.takeIf(String::isNotBlank)
                ?: throw RemoteProtocolException("Plex media part has no identity")
            val path = part.key?.takeIf(String::isNotBlank) ?: throw RemoteUnsupportedPlaybackException("Plex media part has no direct route")
            val route = client.route(path)
            if (!java.net.URI(route).path.startsWith(client.address.pathPrefix + "library/parts/")) {
                throw RemoteUnsupportedPlaybackException("Plex media requires an unsupported playback method")
            }
            if (routes.put(id, route) != null) throw RemoteProtocolException("Plex album has duplicate media identities")
        }
        val book = mapper.mapBook(json.encodeToString(PlexEnvelope(PlexContainer(Metadata = listOf(album) + tracks))), account, ref.libraryId)
        return PlexLoadedAlbum(book, routes)
    }

    private suspend fun albumMetadata(ref: SourceBookRef): PlexMetadata {
        val metadata = decode(client.album(ref.itemId)).Metadata
        if (metadata.size != 1 || metadata.single().ratingKey != ref.itemId) throw RemoteProtocolException("Plex album identity did not match the request")
        val album = metadata.single()
        if (album.librarySectionID != null && album.librarySectionID != ref.libraryId) throw RemoteProtocolException("Plex album belongs to a different library")
        if (album.type != null && album.type != "album") throw RemoteUnsupportedPlaybackException("Plex metadata is not a music album")
        return album
    }

    private fun validatePage(container: PlexContainer, offset: Int, count: Int) {
        if (count == 0 && container.totalSize != null && offset < container.totalSize) throw RemoteProtocolException("Plex pagination made no progress")
        if (container.offset != null && container.offset != offset || container.size != null && container.size != count || container.totalSize != null && (container.totalSize < 0 || offset.toLong() + count > container.totalSize)) {
            throw RemoteProtocolException("Plex returned inconsistent pagination")
        }
    }

    private fun decode(body: String): PlexContainer = try { json.decodeFromString<PlexEnvelope>(body).MediaContainer }
    catch (_: SerializationException) { throw RemoteProtocolException("Invalid Plex metadata") }

    private companion object { const val MAX_COVER_BYTES = 5 * 1024 * 1024L }
}

internal data class PlexLoadedAlbum(val book: Book, val routes: Map<String, String>)
