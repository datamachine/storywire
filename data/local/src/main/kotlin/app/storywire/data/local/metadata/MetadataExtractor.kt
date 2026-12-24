package app.storywire.data.local.metadata

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.storywire.model.BookMath

/**
 * Extracts basic tags and embedded artwork from a single file using the framework
 * [MediaMetadataRetriever]. Synchronous and simple; suited to one-shot import.
 *
 * Failures (corrupt/unsupported media, permission loss) degrade to empty metadata with an
 * unknown duration rather than throwing, so a bad file never blocks the rest of an import.
 */
class MetadataExtractor(private val context: Context) {

    fun extract(uri: Uri): ExtractedMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            ExtractedMetadata(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                    ?.substringBefore('/')?.trim()?.toIntOrNull(),
                discNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                    ?.substringBefore('/')?.trim()?.toIntOrNull(),
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.takeIf { it > 0 } ?: BookMath.UNKNOWN_DURATION_MS,
                artworkBytes = retriever.embeddedPicture,
            )
        } catch (e: Exception) {
            ExtractedMetadata(
                title = null,
                artist = null,
                album = null,
                trackNumber = null,
                discNumber = null,
                durationMs = BookMath.UNKNOWN_DURATION_MS,
                artworkBytes = null,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }
}
