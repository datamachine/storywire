package app.storywire.data.remote

import android.net.Uri
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourceIdentity
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourcePartRef
import app.storywire.playback.RemotePlaybackResolver
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToLong

/** Maps only the stable, playback-relevant Audiobookshelf fields into the domain model. */
class AudiobookshelfMapper(
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun mapLibraries(body: String): List<SourceLibrary> = json.decodeFromString<LibrariesDto>(body).libraries
        .filter { it.mediaType == "book" }
        .mapNotNull { library ->
            val id = library.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SourceLibrary(id, library.name?.takeIf { it.isNotBlank() } ?: id)
        }

    fun mapPage(body: String, account: SourceAccount, libraryId: String, requestedPage: Int): SourcePage {
        require(requestedPage >= 0) { "Page must not be negative" }
        val response = json.decodeFromString<LibraryItemsDto>(body)
        val items = response.results.mapNotNull { item -> mapSummary(item, account, libraryId) }
        val effectivePage = response.page ?: requestedPage
        val limit = response.limit ?: items.size
        val total = response.total ?: items.size
        val hasNext = limit > 0 && (effectivePage + 1L) * limit < total
        return SourcePage(items, nextPage = (effectivePage + 1).takeIf { hasNext })
    }

    fun mapBook(body: String, account: SourceAccount, libraryId: String): Book {
        val item = json.decodeFromString<LibraryItemDto>(body)
        val itemId = item.id?.takeIf { it.isNotBlank() }
            ?: throw RemoteProtocolException("Audiobookshelf item response was missing an id")
        val media = item.media ?: throw RemoteProtocolException("Audiobookshelf item has no media")
        val ref = SourceBookRef(account, item.libraryId?.takeIf { it.isNotBlank() } ?: libraryId, itemId)
        val audioFiles = media.audioFiles
            .mapIndexed { index, file -> mapAudioFile(file, index, media.duration.takeIf { media.audioFiles.size == 1 }) }
            .sortedBy { it.first }
        if (audioFiles.isEmpty()) throw RemoteProtocolException("Audiobookshelf item has no playable audio files")

        val parts = audioFiles.mapIndexed { partIndex, file ->
            val partRef = SourcePartRef(ref, file.id)
            BookPart(
                id = SourceIdentity.partId(partRef),
                title = file.title,
                index = partIndex,
                durationMs = file.durationMs,
                resource = PlaybackResource.Source(partRef),
            )
        }
        val totalDurationMs = BookMath.totalDuration(parts.map { it.durationMs })
        val chapters = mapChapters(media.chapters, totalDurationMs, ref)
        val metadata = media.metadata
        val title = metadata?.title?.trim().orEmpty().ifBlank { "Untitled" }
        return Book(
            id = SourceIdentity.bookId(ref),
            title = title,
            author = authorName(metadata),
            seriesName = metadata?.series?.firstOrNull()?.name,
            seriesPosition = metadata?.series?.firstOrNull()?.sequence?.toDoubleOrNull(),
            description = metadata?.description,
            cover = null,
            totalDurationMs = totalDurationMs,
            parts = parts,
            chapters = chapters,
            progress = null,
            addedAtMs = System.currentTimeMillis(),
            lastPlayedAtMs = null,
            sourceRef = ref,
        )
    }

    private fun mapSummary(item: LibraryItemDto, account: SourceAccount, libraryId: String): SourceBookSummary? {
        val itemId = item.id?.takeIf { it.isNotBlank() } ?: return null
        val metadata = item.media?.metadata
        val title = metadata?.title?.trim().orEmpty().ifBlank { return null }
        val ref = SourceBookRef(account, item.libraryId?.takeIf { it.isNotBlank() } ?: libraryId, itemId)
        return SourceBookSummary(
            ref = ref,
            title = title,
            author = authorName(metadata),
            seriesName = seriesName(metadata),
            seriesPosition = seriesPosition(metadata),
            tags = summaryTags(item, metadata),
            genres = metadata?.genres.orEmpty(),
            narrators = metadata?.narrators.orEmpty(),
            releaseYear = metadata?.publishedYear?.toIntOrNull(),
            releaseDate = metadata?.publishedDate?.takeIf { it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) },
            durationMs = item.media?.duration?.takeIf { it > 0 }?.let(::secondsToMillis),
        )
    }

    private fun seriesName(metadata: MetadataDto?): String? =
        metadata?.series?.firstOrNull()?.name?.trim()?.takeIf(String::isNotBlank)

    private fun seriesPosition(metadata: MetadataDto?): Double? =
        metadata?.series?.firstOrNull()?.sequence?.trim()?.toDoubleOrNull()

    private fun summaryTags(item: LibraryItemDto, metadata: MetadataDto?): List<String> {
        val source = item.tags.ifEmpty { metadata?.tags.orEmpty() }
        return source.mapNotNull { it.trim().takeIf(String::isNotBlank) }.distinct()
    }

    private fun mapAudioFile(file: AudioFileDto, index: Int, fallbackDuration: Double?): MappedAudioFile {
        val metadata = file.metadata
        val id = file.ino?.takeIf { it.isNotBlank() }
            ?: file.id?.takeIf { it.isNotBlank() }
            ?: metadata?.ino?.takeIf { it.isNotBlank() }
            ?: "index:$index"
        val duration = file.duration ?: metadata?.duration ?: fallbackDuration
        val title = fileTitle(metadata?.filename ?: id, index)
        return MappedAudioFile(file.index ?: index, id, title, secondsToMillis(duration))
    }

    private fun mapChapters(chapters: List<ChapterDto>, totalDurationMs: Long, ref: SourceBookRef): List<Chapter> {
        val sorted = chapters.mapNotNull { chapter ->
            val start = secondsToMillis(chapter.start)
            if (start == BookMath.UNKNOWN_DURATION_MS) return@mapNotNull null
            Triple(chapter, start, secondsToMillis(chapter.end))
        }.sortedBy { it.second }
        return sorted.mapIndexed { index, (chapter, start, parsedEnd) ->
            val nextStart = sorted.getOrNull(index + 1)?.second
            val end = when {
                parsedEnd != BookMath.UNKNOWN_DURATION_MS && parsedEnd >= start -> parsedEnd
                nextStart != null -> nextStart
                totalDurationMs != BookMath.UNKNOWN_DURATION_MS -> totalDurationMs
                else -> start
            }
            Chapter(
                id = "${SourceIdentity.bookId(ref)}:chapter:$index",
                title = chapter.title?.takeIf { it.isNotBlank() } ?: "Track ${index + 1} of ${sorted.size}",
                startMs = start,
                endMs = end.coerceAtLeast(start),
            )
        }
    }

    private fun fileTitle(entry: String, index: Int): String =
        entry.substringAfterLast('/').substringAfterLast('\\').ifBlank { "Part ${index + 1}" }

    private fun authorName(metadata: MetadataDto?): String? = metadata?.authors
        ?.mapNotNull { it.name?.trim()?.takeIf(String::isNotBlank) }
        ?.distinct()
        ?.joinToString(", ")
        ?.takeIf(String::isNotBlank) ?: metadata?.authorName?.takeIf(String::isNotBlank)

    private fun secondsToMillis(seconds: Double?): Long {
        if (seconds == null || !seconds.isFinite() || seconds < 0.0) return BookMath.UNKNOWN_DURATION_MS
        val millis = seconds * 1_000.0
        if (!millis.isFinite() || millis > Long.MAX_VALUE) return BookMath.UNKNOWN_DURATION_MS
        return millis.roundToLong()
    }

    private data class MappedAudioFile(
        val first: Int,
        val id: String,
        val title: String,
        val durationMs: Long,
    )
}

class AudiobookshelfSource(
    private val coordinator: TokenCoordinator,
    val account: SourceAccount,
    private val mapper: AudiobookshelfMapper = AudiobookshelfMapper(),
) : app.storywire.model.source.BookSource {
    override suspend fun libraries(): List<SourceLibrary> {
        val response = coordinator.authorizedRequest(RemoteRequest.get("libraries"))
        return mapper.mapLibraries(requireBody(response, "libraries"))
    }

    override suspend fun books(libraryId: String, page: Int): SourcePage {
        val response = coordinator.authorizedRequest(
            RemoteRequest.get(
                "libraries", libraryId, "items",
                query = mapOf("limit" to PAGE_SIZE.toString(), "page" to page.toString()),
            ),
        )
        return mapper.mapPage(requireBody(response, "library items"), account, libraryId, page)
    }

    override suspend fun book(ref: SourceBookRef): Book {
        require(ref.account == account) { "Source account does not match the active connection" }
        val response = coordinator.authorizedRequest(RemoteRequest.get("items", ref.itemId))
        return mapper.mapBook(requireBody(response, "item"), account, ref.libraryId)
    }

    private fun requireBody(response: RemoteResponse, operation: String): String {
        if (response.statusCode !in 200..299) throw RemoteHttpException(response.statusCode, operation)
        if (response.body.isBlank()) throw RemoteProtocolException("Audiobookshelf $operation response was empty")
        return response.body
    }

    private companion object {
        const val PAGE_SIZE = 100
    }
}

/** Binds Audiobookshelf's source, artwork, playback, and download capabilities to one account. */
class AudiobookshelfSourceAdapter(
    private val source: AudiobookshelfSource,
    private val cover: suspend (SourceBookRef) -> Uri?,
    override val playbackResolver: RemotePlaybackResolver,
    override val downloadBackend: RemoteDownloadBackend,
    override val progressSync: RemoteProgressSync? = null,
) : RemoteSourceAdapter {
    override val provider: RemoteProvider = RemoteProvider.AUDIOBOOKSHELF
    override val account: SourceAccount = source.account

    init {
        require(downloadBackend.account == account) { "Download backend account does not match the source account" }
    }

    override suspend fun libraries(): List<SourceLibrary> = source.libraries()

    override suspend fun books(libraryId: String, page: Int): SourcePage = source.books(libraryId, page)

    override suspend fun book(ref: SourceBookRef): Book {
        requireAccount(ref)
        return source.book(ref)
    }

    override suspend fun cover(ref: SourceBookRef): Uri? {
        requireAccount(ref)
        return cover.invoke(ref)
    }

    private fun requireAccount(ref: SourceBookRef) {
        require(ref.account == account) { "Source account does not match the active connection" }
    }
}

@Serializable
internal data class LibrariesDto(val libraries: List<LibraryDto>)

@Serializable
internal data class LibraryDto(
    val id: String? = null,
    val name: String? = null,
    val mediaType: String? = null,
)

@Serializable
internal data class LibraryItemsDto(
    val results: List<LibraryItemDto> = emptyList(),
    val total: Int? = null,
    val limit: Int? = null,
    val page: Int? = null,
)

@Serializable
internal data class LibraryItemDto(
    val id: String? = null,
    val libraryId: String? = null,
    val media: MediaDto? = null,
    val tags: List<String> = emptyList(),
)

@Serializable
internal data class MediaDto(
    val metadata: MetadataDto? = null,
    val audioFiles: List<AudioFileDto> = emptyList(),
    val chapters: List<ChapterDto> = emptyList(),
    val duration: Double? = null,
)

@Serializable
internal data class MetadataDto(
    val genres: List<String> = emptyList(),
    val narrators: List<String> = emptyList(),
    val publishedYear: String? = null,
    val publishedDate: String? = null,
    val authorName: String? = null,
    val title: String? = null,
    val description: String? = null,
    val authors: List<AuthorDto> = emptyList(),
    val series: List<SeriesDto> = emptyList(),
    val tags: List<String> = emptyList(),
)

@Serializable
internal data class AuthorDto(val name: String? = null)

@Serializable
internal data class SeriesDto(val name: String? = null, val sequence: String? = null)

@Serializable
internal data class AudioFileDto(
    val index: Int? = null,
    val ino: String? = null,
    val id: String? = null,
    val duration: Double? = null,
    val metadata: AudioMetadataDto? = null,
)

@Serializable
internal data class AudioMetadataDto(
    val filename: String? = null,
    val ino: String? = null,
    val duration: Double? = null,
)

@Serializable
internal data class ChapterDto(
    val start: Double? = null,
    val end: Double? = null,
    val title: String? = null,
)
