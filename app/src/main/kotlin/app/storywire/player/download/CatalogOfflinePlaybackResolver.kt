package app.storywire.player.download

import android.net.Uri
import app.storywire.data.local.OfflineDownloadRepository
import app.storywire.model.Book
import app.storywire.model.OfflineDownloadState
import app.storywire.playback.OfflinePlaybackResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class CatalogOfflinePlaybackResolver(private val downloads: OfflineDownloadRepository) : OfflinePlaybackResolver {
    override fun completedGeneration(id: String) = downloads.observeDownload(id)
        .map { it?.takeIf { row -> row.state == OfflineDownloadState.DOWNLOADED }?.generation }
        .distinctUntilChanged()

    override suspend fun localParts(book: Book): List<Uri>? = withContext(Dispatchers.IO) {
        val row = downloads.find(book.id) ?: return@withContext null
        if (row.state != OfflineDownloadState.DOWNLOADED) return@withContext null
        val parts = downloads.parts(book.id).sortedBy { it.order }
        if (parts.map { it.sourcePartId } != book.parts.map { it.id } ||
            parts.any { it.generation != row.generation }
        ) return@withContext null
        val files = downloads.localParts(book.id) ?: return@withContext null
        files.takeIf { downloads.find(book.id)?.generation == row.generation }
    }
}
