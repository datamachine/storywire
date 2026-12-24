package app.storywire.data.local.db

import androidx.core.net.toUri
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef

/** Serializes [PlaybackResource] into the columns stored on [BookPartEntity]. */
object ResourceCodec {
    const val KIND_LOCAL = "LOCAL"
    const val KIND_SOURCE = "SOURCE"
    const val KIND_REMOTE_LEGACY = "REMOTE"

    fun toColumns(resource: PlaybackResource): Columns = when (resource) {
        is PlaybackResource.Local -> Columns(KIND_LOCAL, resource.uri.toString(), null)
        is PlaybackResource.Source -> Columns(KIND_SOURCE, sourceToJson(resource.ref), null)
    }

    fun fromColumns(kind: String, uri: String, headersJson: String?): PlaybackResource = when (kind) {
        KIND_SOURCE -> PlaybackResource.Source(sourceFromJson(uri))
        KIND_REMOTE_LEGACY -> throw IllegalArgumentException("Legacy authenticated remote resource is unsupported")
        KIND_LOCAL -> PlaybackResource.Local(uri.toUri())
        else -> throw IllegalArgumentException("Unknown playback resource kind: $kind")
    }

    /** Length-prefixing avoids delimiter/escaping bugs and has no framework JSON dependency. */
    private fun sourceToJson(ref: SourcePartRef): String = listOf(
        ref.book.account.connectionId,
        ref.book.account.userId,
        ref.book.libraryId,
        ref.book.itemId,
        ref.audioFileId,
    ).joinToString(separator = "") { value -> "${value.length}:$value" }

    private fun sourceFromJson(json: String): SourcePartRef {
        val values = buildList {
            var cursor = 0
            repeat(5) {
                val separator = json.indexOf(':', cursor)
                require(separator > cursor) { "Malformed source resource" }
                val length = json.substring(cursor, separator).toIntOrNull()
                    ?: throw IllegalArgumentException("Malformed source resource")
                val start = separator + 1
                val end = start + length
                require(end <= json.length) { "Malformed source resource" }
                add(json.substring(start, end))
                cursor = end
            }
            require(cursor == json.length) { "Malformed source resource" }
        }
        return SourcePartRef(
            book = SourceBookRef(
                account = SourceAccount(
                    connectionId = values[0],
                    userId = values[1],
                ),
                libraryId = values[2],
                itemId = values[3],
            ),
            audioFileId = values[4],
        )
    }

    data class Columns(val kind: String, val uri: String, val headersJson: String?)
}
