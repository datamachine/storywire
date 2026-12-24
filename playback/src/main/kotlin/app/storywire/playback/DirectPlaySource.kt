@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Both backends stream original files. Once every local part verifies, keep the decoder and
 * its buffer running and satisfy the next read at the exact byte offset already delivered.
 * Each factory belongs to one session, including readers created before publication.
 */
internal class DirectPlaySource(private val upstream: DataSource.Factory) : DataSource.Factory {
    @Volatile private var files: Map<Uri, Uri>? = null

    fun publish(routes: List<Uri>, verified: List<Uri>): Boolean {
        if (routes.isEmpty() || routes.size != verified.size || routes.distinct().size != routes.size ||
            verified.any { it.scheme != "file" }
        ) return false
        files = routes.zip(verified).toMap()
        return true
    }

    override fun createDataSource(): DataSource = Reader()

    private inner class Reader : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var source: DataSource? = null
        private lateinit var request: DataSpec
        private var delivered = 0L
        private var local = false

        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            source?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            request = dataSpec
            delivered = 0L
            val available = files
            local = available != null
            if (available != null) return openFile(available)
            val stream = upstream.createDataSource()
            source = stream
            listeners.forEach(stream::addTransferListener)
            return stream.open(dataSpec)
        }

        private fun openFile(available: Map<Uri, Uri>): Long {
            val file = available[request.uri] ?: throw IOException("Unknown direct-play part")
            val reader = FileDataSource()
            source = reader
            listeners.forEach(reader::addTransferListener)
            local = true
            return reader.open(request.subrange(delivered).withUri(file))
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (request.length != C.LENGTH_UNSET.toLong() && delivered >= request.length) return C.RESULT_END_OF_INPUT
            if (!local) files?.let { available ->
                runCatching { source?.close() }
                openFile(available)
            }
            val count = try {
                requireNotNull(source).read(buffer, offset, length)
            } catch (error: IOException) {
                // A session may close while the loader is waiting on its last remote read.
                val available = files ?: throw error
                if (local) throw error
                runCatching { source?.close() }
                openFile(available)
                requireNotNull(source).read(buffer, offset, length)
            }
            if (count > 0) delivered += count
            return count
        }

        override fun getUri(): Uri? = if (source == null) null else request.uri
        override fun getResponseHeaders(): Map<String, List<String>> = source?.responseHeaders.orEmpty()
        override fun close() {
            val previous = source
            source = null
            previous?.close()
        }
    }
}
