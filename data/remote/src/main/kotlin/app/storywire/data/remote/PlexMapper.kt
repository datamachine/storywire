package app.storywire.data.remote

import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.BookPart
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourceIdentity
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import app.storywire.model.source.SourcePartRef
import kotlinx.serialization.json.Json

private val ISO_DATE = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}""")

class PlexMapper(private val json: Json = Json { ignoreUnknownKeys = true }) {
    fun mapLibraries(body: String): List<SourceLibrary> = decode(body).MediaContainer.Directory
        .filter { it.type.equals("artist", ignoreCase = true) }
        .mapNotNull { d -> val id = d.key?.trim().orEmpty(); if (id.isBlank()) null else SourceLibrary(id, d.title?.trim().orEmpty().ifBlank { id }) }

    fun mapAlbumPage(body: String, account: SourceAccount, requestedPage: Int): SourcePage {
        require(requestedPage >= 0) { "Page must not be negative" }
        val c = decode(body).MediaContainer
        val section = c.Directory.firstOrNull()?.parentKey?.trim().orEmpty()
            .ifBlank { c.Metadata.firstOrNull()?.parentKey?.substringAfterLast('/')?.takeIf { it.isNotBlank() }.orEmpty() }
        val items = c.Directory.mapNotNull { summary(it, account, section) } + c.Metadata.mapNotNull { summary(it, account, section) }
        val offset = c.offset ?: requestedPage * (c.size ?: items.size)
        val pageSize = c.size ?: items.size
        val total = c.totalSize ?: items.size
        return SourcePage(items.map { it.second }, (requestedPage + 1).takeIf { pageSize > 0 && offset + pageSize < total })
    }

    fun mapAlbumPage(body: String, account: SourceAccount, sectionKey: String, requestedPage: Int): SourcePage {
        require(requestedPage >= 0) { "Page must not be negative" }
        val c = decode(body).MediaContainer
        val items = (c.Directory.mapNotNull { summary(it, account, sectionKey) } + c.Metadata.mapNotNull { summary(it, account, sectionKey) }).map { it.second }
        val offset = c.offset ?: requestedPage * (c.size ?: items.size)
        val size = c.size ?: items.size
        return SourcePage(items, (requestedPage + 1).takeIf { size > 0 && offset + size < (c.totalSize ?: items.size) })
    }

    fun mapBook(body: String, account: SourceAccount): Book = mapBook(body, account, null)

    fun mapBook(body: String, account: SourceAccount, sectionKey: String?): Book {
        val c = decode(body).MediaContainer
        val album = c.Metadata.firstOrNull { it.Media.isEmpty() } ?: c.Metadata.lastOrNull()
            ?: throw RemoteProtocolException("Plex album response had no metadata")
        val albumId = album.ratingKey?.takeIf { it.isNotBlank() } ?: throw RemoteProtocolException("Plex album was missing ratingKey")
        val section = sectionKey?.trim()?.takeIf { it.isNotBlank() }
            ?: album.parentKey?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "unknown"
        val ref = SourceBookRef(account, section, albumId)
        val tracks = c.Metadata.filter { it !== album }.map { track(it, albumId) }.sortedWith(trackComparator)
        if (tracks.isEmpty()) throw RemoteProtocolException("Plex album has no tracks")
        val parts = tracks.mapIndexed { i, t -> BookPart(SourceIdentity.partId(SourcePartRef(ref, t.mediaPartId)), t.title, i, t.durationMs, PlaybackResource.Source(SourcePartRef(ref, t.mediaPartId))) }
        val title = album.title?.trim().orEmpty().ifBlank { "Untitled" }
        val series = plexSeries(album.titleSort, title)
        return Book(
            SourceIdentity.bookId(ref), title, album.parentTitle?.trim()?.takeIf(String::isNotBlank),
            series?.name, series?.position, album.summary?.trim(), null,
            BookMath.totalDuration(parts.map { it.durationMs }), parts, emptyList(), null,
            System.currentTimeMillis(), null, ref,
        )
    }

    private fun summary(d: PlexDirectory, account: SourceAccount, section: String): Pair<PlexAlbumSummary, SourceBookSummary>? {
        val id = (d.ratingKey ?: d.key)?.trim().orEmpty(); val title = d.title?.trim().orEmpty(); if (id.isBlank() || title.isBlank() || section.isBlank()) return null
        val tags = tags(d.Genre + d.Collection)
        val p = PlexAlbumSummary(id, section, title, d.parentTitle?.trim(), d.summary?.trim(), d.thumb, tags)
        val series = plexSeries(d.titleSort, title)
        return p to SourceBookSummary(
            SourceBookRef(account, section, id), title, p.artist, series?.name, series?.position, tags,
            sourceAddedAtSeconds = d.addedAt?.takeIf { it > 0L },
            genres = tags(d.Genre),
            collections = tags(d.Collection),
            narrators = tags(d.Style),
            releaseYear = d.year,
            releaseDate = d.originallyAvailableAt?.takeIf { it.matches(ISO_DATE) },
        )
    }

    private fun summary(d: PlexMetadata, account: SourceAccount, section: String): Pair<PlexAlbumSummary, SourceBookSummary>? = summary(PlexDirectory(d.parentRatingKey ?: d.ratingKey, d.title, null, d.ratingKey, d.parentKey, d.parentTitle, d.summary, d.thumb, d.Genre, d.Collection, d.titleSort, d.addedAt, d.originallyAvailableAt, d.year, d.Style), account, section)
    private fun tags(values: List<PlexTag>) = values.mapNotNull { it.tag?.trim()?.takeIf(String::isNotBlank) }.distinct()
    private fun track(m: PlexMetadata, album: String): PlexTrack {
        val p = selectPart(m)
        val id = p.id?.takeIf { it.isNotBlank() } ?: p.key?.takeIf { it.isNotBlank() } ?: throw RemoteProtocolException("Plex track has media part without identity")
        return PlexTrack(m.ratingKey?.takeIf { it.isNotBlank() } ?: id, album, m.parentIndex, m.index, m.title?.trim().orEmpty().ifBlank { id }, (p.duration ?: m.duration)?.takeIf { it >= 0 } ?: BookMath.UNKNOWN_DURATION_MS, id)
    }

    internal fun selectPart(m: PlexMetadata): PlexPart {
        if (m.Media.any { it.Part.size > 1 }) throw RemoteUnsupportedPlaybackException("Plex track has unsupported multiple media parts")
        val candidates = m.Media.mapNotNull { it.Part.singleOrNull() }
        return candidates.filter(::supported)
            .sortedBy { it.id ?: it.key ?: "" }
            .firstOrNull() ?: throw RemoteUnsupportedPlaybackException("Plex track has no supported original media part")
    }
    private fun supported(part: PlexPart): Boolean {
        val path = part.file ?: part.key ?: return false
        return path.substringAfterLast('.', "").lowercase() in setOf("m4a", "m4b", "mp3", "flac", "ogg", "wav")
    }
    private val trackComparator = compareBy<PlexTrack>({ it.discNumber ?: Int.MAX_VALUE }, { it.trackNumber ?: Int.MAX_VALUE }, { naturalKey(it.title) }, { it.ratingKey }, { it.mediaPartId })
    private fun naturalKey(s: String): String = s.lowercase().replace(Regex("(\\d+)")) { it.value.padStart(12, '0') }
    private fun decode(body: String) = try { json.decodeFromString<PlexEnvelope>(body) } catch (e: Exception) { throw RemoteProtocolException("Invalid Plex response", e) }
}
