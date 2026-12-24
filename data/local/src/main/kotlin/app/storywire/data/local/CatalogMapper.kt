package app.storywire.data.local

import android.net.Uri
import app.storywire.data.local.db.BookEntity
import app.storywire.data.local.db.BookPartEntity
import app.storywire.data.local.db.BookWithRelations
import app.storywire.data.local.db.ChapterEntity
import app.storywire.data.local.db.ProgressEntity
import app.storywire.data.local.db.ResourceCodec
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackProgress
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef

/** Maps between Room entities and the immutable domain model. */
object CatalogMapper {

    fun toDomain(row: BookWithRelations): Book {
        val parts = row.parts.sortedBy { it.partIndex }.map { it.toDomain() }
        val chapters = row.chapters.sortedBy { it.startMs }.map { it.toDomain() }
        val progress = row.progress.firstOrNull()?.toDomain()
        val sourceRef = listOf(
            row.book.sourceConnectionId,
            row.book.sourceUserId,
            row.book.sourceLibraryId,
            row.book.sourceItemId,
        ).takeIf { values -> values.all { it != null } }?.let { values ->
            SourceBookRef(
                account = SourceAccount(values[0]!!, values[1]!!),
                libraryId = values[2]!!,
                itemId = values[3]!!,
            )
        }
        return Book(
            id = row.book.id,
            title = row.book.title,
            author = row.book.author,
            seriesName = row.book.seriesName,
            seriesPosition = row.book.seriesPosition,
            description = row.book.description,
            cover = row.book.coverUri?.let(Uri::parse),
            totalDurationMs = BookMath.totalDuration(parts.map { it.durationMs }),
            parts = parts,
            chapters = chapters,
            progress = progress,
            addedAtMs = row.book.addedAtMs,
            lastPlayedAtMs = row.book.lastPlayedAtMs,
            sourceRef = sourceRef,
        )
    }

    fun Book.toEntity() = BookEntity(
        id = id,
        title = title,
        author = author,
        seriesName = seriesName,
        seriesPosition = seriesPosition,
        description = description,
        coverUri = cover?.toString(),
        totalDurationMs = totalDurationMs,
        addedAtMs = addedAtMs,
        lastPlayedAtMs = lastPlayedAtMs,
        sourceConnectionId = sourceRef?.account?.connectionId,
        sourceUserId = sourceRef?.account?.userId,
        sourceLibraryId = sourceRef?.libraryId,
        sourceItemId = sourceRef?.itemId,
    )

    fun BookPart.toEntity(bookId: String): BookPartEntity {
        val columns = ResourceCodec.toColumns(resource)
        return BookPartEntity(
            id = id,
            bookId = bookId,
            title = title,
            partIndex = index,
            durationMs = durationMs,
            resourceKind = columns.kind,
            resourceUri = columns.uri,
            resourceHeadersJson = columns.headersJson,
        )
    }

    fun Chapter.toEntity(bookId: String, chapterIndex: Int) = ChapterEntity(
        id = id,
        bookId = bookId,
        title = title,
        startMs = startMs,
        endMs = endMs,
        chapterIndex = chapterIndex,
    )

    fun PlaybackProgress.toEntity() = ProgressEntity(
        bookId = bookId,
        positionMs = positionMs,
        durationMs = durationMs,
        isComplete = isComplete,
        updatedAtMs = updatedAtMs,
        partIndex = partIndex,
        partPositionMs = partPositionMs,
    )

    private fun BookPartEntity.toDomain() = BookPart(
        id = id,
        title = title,
        index = partIndex,
        durationMs = durationMs,
        resource = ResourceCodec.fromColumns(resourceKind, resourceUri, resourceHeadersJson),
    )

    private fun ChapterEntity.toDomain() = Chapter(
        id = id,
        title = title,
        startMs = startMs,
        endMs = endMs,
    )

    private fun ProgressEntity.toDomain() = PlaybackProgress(
        bookId = bookId,
        positionMs = positionMs,
        durationMs = durationMs,
        isComplete = isComplete,
        updatedAtMs = updatedAtMs,
        partIndex = partIndex,
        partPositionMs = partPositionMs,
    )
}
