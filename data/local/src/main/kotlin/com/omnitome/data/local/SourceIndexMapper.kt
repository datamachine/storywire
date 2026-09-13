package com.omnitome.data.local

import com.omnitome.data.local.db.IndexSearchText
import com.omnitome.data.local.db.IndexTagsCodec
import com.omnitome.data.local.db.SourceIndexBookEntity
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary

object SourceIndexMapper {
    fun toEntity(summary: SourceBookSummary, indexedAtMs: Long): SourceIndexBookEntity = SourceIndexBookEntity(
        connectionId = summary.ref.account.connectionId,
        userId = summary.ref.account.userId,
        libraryId = summary.ref.libraryId,
        itemId = summary.ref.itemId,
        title = summary.title,
        author = summary.author,
        seriesName = summary.seriesName,
        seriesPosition = summary.seriesPosition,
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
        author = entity.author,
        seriesName = entity.seriesName,
        seriesPosition = entity.seriesPosition,
        tags = IndexTagsCodec.decode(entity.tags),
    )
}
