package com.omnitome.data.remote

import com.omnitome.model.Book
import com.omnitome.model.source.SourceBookRef
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrl

class PlexDownloadTransport(private val source: PlexSource) : RemoteDownloadBackend {
    override val account get() = source.account
    override suspend fun refreshBook(ref: SourceBookRef): Book = source.book(ref)

    override suspend fun stream(
        request: AudioDownloadRequest,
        onResponse: suspend (AudioDownloadResponse) -> Unit,
        sink: suspend (ByteArray) -> Unit,
    ): AudioDownloadResponse {
        source.requireAccount(request.ref.book)
        val album = try { source.loadAlbum(request.ref.book) } catch (error: RemoteHttpException) {
            val response = AudioDownloadResponse(error.statusCode, null, null, null, null, null)
            onResponse(response)
            return response
        }
        val route = album.routes[request.ref.audioFileId] ?: throw RemoteUnsupportedPlaybackException("Plex original media part is no longer available")
        val url = route.toHttpUrl().newBuilder().setQueryParameter("download", "1").build().toString()
        val headers = buildMap {
            put("Accept", "application/octet-stream")
            put("Accept-Encoding", "identity")
            if (request.offsetBytes > 0) put("Range", "bytes=${request.offsetBytes}-")
            request.ifRange?.takeIf(String::isNotBlank)?.let { put("If-Range", it) }
        }
        return source.client.http.withResponse(url, headers = headers) { response ->
            val lengthHeader = response.header("Content-Length")
            val length = lengthHeader?.toLongOrNull()
            val contentRange = response.header("Content-Range")
            val range = if (response.code == 206) parseRange(contentRange) else null
            if (response.code in 200..299) {
                if (lengthHeader != null && (length == null || length < 0)) throw RemoteProtocolException("Plex returned an invalid content length")
                if (response.header("Content-Encoding")?.let { !it.equals("identity", true) } == true) throw RemoteProtocolException("Plex returned encoded original media")
                if (response.code != 200 && response.code != 206) throw RemoteProtocolException("Plex returned an unsupported media response")
                if (response.code == 206 && (range == null || range.start != request.offsetBytes || length != null && length != range.end - range.start + 1)) {
                    throw RemoteProtocolException("Plex returned an invalid content range")
                }
            }
            val metadata = AudioDownloadResponse(response.code, length, range?.total, response.header("ETag"), response.header("Last-Modified"), contentRange)
            onResponse(metadata)
            // Preserve HTTP statuses for the coordinator's authentication, permission, restart and retry categories.
            if (response.code !in 200..299) return@withResponse metadata
            val input = response.body?.source() ?: throw RemoteProtocolException("Plex original media response was empty")
            val buffer = ByteArray(64 * 1024)
            var received = 0L
            val expected = range?.let { it.end - it.start + 1 } ?: length
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                received += count
                if (expected != null && received > expected) throw RemoteProtocolException("Plex original media exceeded its declared length")
                sink(buffer.copyOf(count))
            }
            if (expected != null && received != expected) throw RemoteProtocolException("Plex original media was incomplete")
            metadata
        }
    }

    private fun parseRange(value: String?): PlexByteRange? {
        val match = RANGE.matchEntire(value.orEmpty()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = if (match.groupValues[3] == "*") null else match.groupValues[3].toLongOrNull() ?: return null
        if (end < start || end == Long.MAX_VALUE || total != null && end >= total) return null
        return PlexByteRange(start, end, total)
    }

    private data class PlexByteRange(val start: Long, val end: Long, val total: Long?)
    private companion object { val RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)") }
}
