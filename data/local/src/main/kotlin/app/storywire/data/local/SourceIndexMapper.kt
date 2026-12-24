package app.storywire.data.local

import app.storywire.data.local.db.IndexSearchText
import app.storywire.data.local.db.IndexTagsCodec
import app.storywire.data.local.db.SourceIndexBookEntity
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary

object SourceIndexMapper {
    private fun encodeLabels(labels: List<String>) = IndexTagsCodec.encode(
        labels.map { it.trim().replace("\u001F", " ") }.filter(String::isNotBlank).distinctBy { it.lowercase() },
    )

    fun toEntity(summary: SourceBookSummary, indexedAtMs: Long): SourceIndexBookEntity = SourceIndexBookEntity(
        connectionId = summary.ref.account.connectionId,
        userId = summary.ref.account.userId,
        libraryId = summary.ref.libraryId,
        itemId = summary.ref.itemId,
        title = summary.title,
        sourceAddedAtSeconds = summary.sourceAddedAtSeconds,
        releaseDate = summary.releaseDate,
        author = summary.author,
        seriesName = summary.seriesName,
        seriesPosition = summary.seriesPosition,
        genres = encodeLabels(summary.genres),
        narrators = encodeLabels(summary.narrators),
        collections = encodeLabels(summary.collections),
        durationMs = summary.durationMs,
        releaseYear = summary.releaseYear,
        tags = IndexTagsCodec.encode(summary.tags),
        searchText = IndexSearchText.build(summary),
        indexedAtMs = indexedAtMs,
    )

    fun toDomain(entity: SourceIndexBookEntity): SourceBookSummary = SourceBookSummary(
        ref = SourceBookRef(
            account = SourceAccount(entity.connectionId, entity.userId),
            libraryId = entity.libraryId,
            itemId = entity.itemId,
        ),
        title = entity.title,
        sourceAddedAtSeconds = entity.sourceAddedAtSeconds,
        releaseDate = entity.releaseDate,
        author = entity.author,
        seriesName = entity.seriesName,
        seriesPosition = entity.seriesPosition,
        narrators = IndexTagsCodec.decode(entity.narrators.orEmpty()),
        collections = IndexTagsCodec.decode(entity.collections.orEmpty()),
        durationMs = entity.durationMs,
        releaseYear = entity.releaseYear,
        genres = IndexTagsCodec.decode(entity.genres.orEmpty()),
        tags = IndexTagsCodec.decode(entity.tags),
    )
}
