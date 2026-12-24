package app.storywire.data.local.metadata

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.metadata.Chapter
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.inspector.MetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.guava.await

/** Raw embedded chapter marker as reported by Media3. */
data class RawChapter(
    val title: String?,
    val startMs: Long,
    val endMs: Long,
)

/**
 * Extracts embedded M4B chapter markers (QuickTime `chap` track or ID3 `CHAP`) via Media3's
 * [MetadataRetriever].
 *
 * Findings:
 *  - Media3 models chapters as the `androidx.media3.extractor.metadata.Chapter` interface
 *    (not `ChapterFrame`, which is ID3-CHAP-specific).
 *  - The default [MetadataRetriever] media source sets `Mp4Extractor.FLAG_OMIT_TRACK_SAMPLE_TABLE`,
 *    which prevents QuickTime chapter reading. We build a custom [DefaultMediaSourceFactory] that
 *    omits that flag so chapter sample tables are read.
 *
 * Failures return an empty list — chapter extraction never blocks playback or import.
 */
class ChapterExtractor(private val context: Context) {

    @OptIn(markerClass = [UnstableApi::class])
    suspend fun extract(uri: Uri): List<RawChapter> = withContext(Dispatchers.IO) {
        runCatching {
            val extractorsFactory = DefaultExtractorsFactory()
                .setMp4ExtractorFlags(Mp4Extractor.FLAG_READ_SEF_DATA)
            val mediaSourceFactory = DefaultMediaSourceFactory(context, extractorsFactory)
            val retriever = MetadataRetriever.Builder(context, MediaItem.fromUri(uri))
                .setMediaSourceFactory(mediaSourceFactory)
                .build()
            try {
                val trackGroups = retriever.retrieveTrackGroups().await()
                buildList {
                    for (groupIndex in 0 until trackGroups.length) {
                        val group = trackGroups[groupIndex]
                        for (formatIndex in 0 until group.length) {
                            val metadata = group.getFormat(formatIndex).metadata ?: continue
                            for (entryIndex in 0 until metadata.length()) {
                                val entry = metadata[entryIndex]
                                if (entry is Chapter) {
                                    add(
                                        RawChapter(
                                            title = entry.title?.value,
                                            startMs = entry.startTimeMs,
                                            endMs = entry.endTimeMs,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            } finally {
                retriever.close()
            }
        }.getOrDefault(emptyList())
    }
}
