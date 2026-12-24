package app.storywire.data.remote

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceIdentity
import app.storywire.model.source.SourcePartRef
import app.storywire.playback.RemotePlaybackResolver
import app.storywire.playback.ResolvedPlaybackPart
import app.storywire.playback.ResolvedPlaybackSession

@OptIn(markerClass = [UnstableApi::class])
class PlexPlaybackResolver(private val source: PlexSource) : RemotePlaybackResolver {
    override suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession = ResolvedPlaybackSession(
        id = "plex:${SourceIdentity.bookId(ref)}",
        book = ref,
        parts = directParts(ref).map { ResolvedPlaybackPart(it.ref, it.uri.toUri(), it.title, it.durationMs) },
        dataSourceFactory = dataSourceFactory(),
    )

    internal suspend fun directParts(ref: SourceBookRef): List<PlexDirectPart> {
        val album = source.loadAlbum(ref)
        return album.book.parts.map { part ->
            val partRef = (part.resource as PlaybackResource.Source).ref
            PlexDirectPart(partRef, album.routes.getValue(partRef.audioFileId), part.title, part.durationMs)
        }
    }

    /** Direct originals allocate no server playback session. */
    override suspend fun closeSession(session: ResolvedPlaybackSession) = Unit

    private fun dataSourceFactory(): DataSource.Factory = ResolvingDataSource.Factory(
        OkHttpDataSource.Factory(source.client.http.client),
        object : ResolvingDataSource.Resolver {
            override fun resolveDataSpec(dataSpec: DataSpec): DataSpec = dataSpec.withAdditionalHeaders(
                source.client.mediaHeaders(dataSpec.uri.toString()),
            )
            override fun resolveReportedUri(uri: Uri): Uri {
                source.client.route(uri.toString())
                return uri
            }
        },
    )
}

internal data class PlexDirectPart(val ref: SourcePartRef, val uri: String, val title: String, val durationMs: Long)
