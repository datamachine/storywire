package app.storywire.data.remote

import app.storywire.model.Book
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef

/** Provider-neutral request for a resumable audio-file transfer. */
data class AudioDownloadRequest(
    val ref: SourcePartRef,
    val offsetBytes: Long,
    val ifRange: String?,
) {
    init {
        require(offsetBytes >= 0L) { "Download offset must not be negative" }
    }
}

/** Provider-neutral response metadata for a resumable audio-file transfer. */
data class AudioDownloadResponse(
    val statusCode: Int,
    val contentLength: Long?,
    val totalLength: Long?,
    val etag: String?,
    val lastModified: String?,
    val contentRange: String?,
)

/** Refreshes source metadata and streams range-addressed audio for one account only. */
interface RemoteDownloadBackend {
    val account: SourceAccount

    suspend fun refreshBook(ref: SourceBookRef): Book

    suspend fun stream(
        request: AudioDownloadRequest,
        onResponse: suspend (AudioDownloadResponse) -> Unit = {},
        sink: suspend (ByteArray) -> Unit,
    ): AudioDownloadResponse
}
