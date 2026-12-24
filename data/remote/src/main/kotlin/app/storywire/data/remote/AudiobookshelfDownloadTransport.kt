package app.storywire.data.remote

import app.storywire.model.Book
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef

class AudiobookshelfDownloadTransport(
    private val coordinator: TokenCoordinator,
    private val address: ServerAddress,
    override val account: SourceAccount,
    private val refresh: suspend (SourceBookRef) -> Book,
) : RemoteDownloadBackend {
    override suspend fun refreshBook(ref: SourceBookRef): Book {
        require(ref.account == account) { "Source account does not match the active connection" }
        return refresh(ref)
    }

    override suspend fun stream(
        request: AudioDownloadRequest,
        onResponse: suspend (AudioDownloadResponse) -> Unit,
        sink: suspend (ByteArray) -> Unit,
    ): AudioDownloadResponse {
        require(request.ref.book.account == account) { "Source account does not match the active connection" }
        val headers = buildMap {
            if (request.offsetBytes > 0L) put("Range", "bytes=${request.offsetBytes}-")
            request.ifRange?.takeIf { it.isNotBlank() }?.let { put("If-Range", it) }
        }
        val response = coordinator.authorizedStream(
            RemoteRequest.get("items", request.ref.book.itemId, "file", request.ref.audioFileId),
            headers,
            onResponse = { streamResponse ->
                onResponse(streamResponse.toDownloadResponse())
            },
            sink = sink,
        )
        val downloadResponse = response.toDownloadResponse()
        val contentRange = response.header("Content-Range")
        if (response.statusCode == 206) {
            val range = parseRange(contentRange)
            require(range != null && range.first == request.offsetBytes) {
                "Audiobookshelf returned an invalid content range"
            }
        }
        return downloadResponse
    }

    private fun RemoteStreamResponse.toDownloadResponse() = AudioDownloadResponse(
        statusCode = statusCode,
        contentLength = header("Content-Length")?.toLongOrNull(),
        totalLength = parseRange(header("Content-Range"))?.third,
        etag = header("ETag"),
        lastModified = header("Last-Modified"),
        contentRange = header("Content-Range"),
    )

    private fun RemoteStreamResponse.header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun parseRange(value: String?): Triple<Long, Long, Long?>? {
        val match = RANGE.matchEntire(value.orEmpty()) ?: return null
        val total = match.groupValues[3].takeUnless { it == "*" }?.toLongOrNull()
        return Triple(match.groupValues[1].toLong(), match.groupValues[2].toLong(), total)
    }

    private companion object {
        val RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")
    }
}
