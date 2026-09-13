package com.omnitome.data.remote

import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourcePartRef
import com.omnitome.model.source.BookSource

data class AudiobookshelfDownloadBackend(
    val account: SourceAccount,
    val source: BookSource,
    val transport: AudioDownloadTransport,
)

data class AudioDownloadRequest(
    val ref: SourcePartRef,
    val offsetBytes: Long,
    val ifRange: String?,
) {
    init {
        require(offsetBytes >= 0L) { "Download offset must not be negative" }
    }
}

data class AudioDownloadResponse(
    val statusCode: Int,
    val contentLength: Long?,
    val totalLength: Long?,
    val etag: String?,
    val lastModified: String?,
    val contentRange: String?,
)

interface AudioDownloadTransport {
    suspend fun stream(
        request: AudioDownloadRequest,
        onResponse: suspend (AudioDownloadResponse) -> Unit = {},
        sink: suspend (ByteArray) -> Unit,
    ): AudioDownloadResponse
}

class AudiobookshelfDownloadTransport(
    private val coordinator: TokenCoordinator,
    private val address: ServerAddress,
    private val account: SourceAccount,
) : AudioDownloadTransport {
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
