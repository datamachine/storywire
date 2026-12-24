package app.storywire.data.local.mapping

import android.net.Uri
import app.storywire.data.local.metadata.ExtractedMetadata
import app.storywire.data.local.metadata.RawChapter
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackProgress
import app.storywire.model.PlaybackResource

/**
 * A single imported file plus its extracted metadata and playable resource. This is what the
 * SAF import path produces before [BookFactory] assembles a domain [Book].
 */
data class ImportedFile(
    val resource: PlaybackResource,
    val displayName: String,
    val metadata: ExtractedMetadata,
) {
    fun toSeed(sourceIndex: Int) = PartSeed(
        sourceIndex = sourceIndex,
        displayName = displayName,
        title = metadata.title,
        artist = metadata.artist,
        album = metadata.album,
        trackNumber = metadata.trackNumber,
        discNumber = metadata.discNumber,
        durationMs = metadata.durationMs,
    )
}

/**
 * Assembles domain [Book]/[BookPart] from imported files. The ordering/title logic lives in the
 * pure [BookAssembly]; this factory only attaches resources and chapter metadata.
 */
object BookFactory {

    fun create(
        id: String,
        files: List<ImportedFile>,
        containerName: String?,
        cover: Uri?,
        rawChapters: List<RawChapter>,
        progress: PlaybackProgress?,
        addedAtMs: Long,
        lastPlayedAtMs: Long?,
    ): Book {
        val assembled = BookAssembly.assemble(files.mapIndexed { i, f -> f.toSeed(i) }, containerName)

        val parts = assembled.orderedParts.mapIndexed { partIndex, seed ->
            val file = files[seed.sourceIndex]
            BookPart(
                id = "$id:part:$partIndex",
                title = partTitle(file, partIndex),
                index = partIndex,
                durationMs = seed.durationMs,
                resource = file.resource,
            )
        }

        val chapters = buildChapters(id, parts, assembled.totalDurationMs, rawChapters)

        return Book(
            id = id,
            title = assembled.title,
            author = assembled.author,
            seriesName = null,
            seriesPosition = null,
            description = null,
            cover = cover,
            totalDurationMs = assembled.totalDurationMs,
            parts = parts,
            chapters = chapters,
            progress = progress,
            addedAtMs = addedAtMs,
            lastPlayedAtMs = lastPlayedAtMs,
        )
    }

    private fun partTitle(file: ImportedFile, partIndex: Int): String =
        file.metadata.title?.takeIf { it.isNotBlank() }
            ?: file.displayName.trim()
            ?: "Part ${partIndex + 1}"

    private fun buildChapters(
        bookId: String,
        parts: List<BookPart>,
        totalDurationMs: Long,
        rawChapters: List<RawChapter>,
    ): List<Chapter> {
        val embedded = rawChapters
            .mapNotNull { rc ->
                val start = rc.startMs
                if (start == BookMath.UNKNOWN_DURATION_MS) null
                else rc.copy(title = rc.title?.takeIf { it.isNotBlank() } ?: "Chapter")
            }
            .sortedBy { it.startMs }

        if (embedded.isNotEmpty()) {
            return embedded.mapIndexed { index, rc ->
                val end = if (rc.endMs > rc.startMs) rc.endMs
                else embedded.getOrNull(index + 1)?.startMs
                    ?: totalDurationMs.takeIf { it != BookMath.UNKNOWN_DURATION_MS }
                    ?: rc.startMs
                Chapter(
                    id = "$bookId:chapter:$index",
                    title = rc.title ?: "Chapter ${index + 1}",
                    startMs = rc.startMs,
                    endMs = end,
                )
            }
        }

        // No embedded chapters. For multi-part books, expose each part as a chapter-like entry.
        if (parts.size > 1) {
            var cursor = 0L
            return parts.mapIndexed { index, part ->
                val start = cursor
                val end = when {
                    part.durationMs > 0L -> start + part.durationMs
                    index == parts.lastIndex && totalDurationMs != BookMath.UNKNOWN_DURATION_MS -> totalDurationMs
                    else -> start
                }
                cursor = end.coerceAtLeast(start)
                Chapter(
                    id = "$bookId:chapter:$index",
                    title = part.title,
                    startMs = start,
                    endMs = end,
                )
            }
        }

        return emptyList()
    }
}
