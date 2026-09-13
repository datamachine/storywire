package com.omnitome.app.download

import com.omnitome.data.local.OfflineDownloadRepository
import com.omnitome.model.Book
import com.omnitome.playback.OfflinePlaybackResolver

class CatalogOfflinePlaybackResolver(
    private val downloads: OfflineDownloadRepository,
) : OfflinePlaybackResolver {
    override suspend fun localParts(book: Book) = downloads.localParts(book.id)
}
