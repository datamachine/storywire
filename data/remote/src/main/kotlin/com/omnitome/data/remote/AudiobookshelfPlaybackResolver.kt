package com.omnitome.data.remote

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.common.util.UnstableApi
import androidx.core.net.toUri
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.playback.ResolvedPlaybackPart
import com.omnitome.playback.ResolvedPlaybackSession
import com.omnitome.model.BookMath
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourcePartRef
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

data class RemotePlaybackSession(
    val id: String,
    val book: SourceBookRef,
    val playMethod: String,
    val parts: List<RemotePlaybackPart>,
)

data class RemotePlaybackPart(
    val ref: SourcePartRef,
    val uri: String,
    val title: String,
    val durationMs: Long,
    val startOffsetMs: Long,
    val mimeType: String?,
)

/** Negotiates a direct-play session and returns origin/prefix-checked, token-free media routes. */
@OptIn(markerClass = [UnstableApi::class])
class AudiobookshelfPlaybackResolver(
    private val coordinator: TokenCoordinator,
    private val address: ServerAddress,
    private val account: SourceAccount,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val mediaHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    fun dataSourceFactory(): DataSource.Factory = ResolvingDataSource.Factory(
        OkHttpDataSource.Factory(mediaHttpClient),
        object : ResolvingDataSource.Resolver {
            override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                require(address.allows(dataSpec.uri.toString())) { "Remote media request left the configured endpoint" }
                val token = coordinator.accessTokenSnapshot()
                    ?: throw java.io.IOException("Audiobookshelf authentication is required")
                return dataSpec.withAdditionalHeaders(mapOf("Authorization" to "Bearer $token"))
            }

            override fun resolveReportedUri(uri: Uri): Uri {
                require(address.allows(uri.toString())) { "Remote media redirect left the configured endpoint" }
                return uri
            }
        },
    )

    suspend fun openBook(ref: SourceBookRef): RemotePlaybackSession {
        require(ref.account == account) { "Source account does not match the active connection" }
        val body = json.encodeToString(
            PlaybackRequest(
                deviceInfo = DeviceInfoDto(
                    deviceId = "omnitome-android",
                    clientName = "Omnitome",
                    clientVersion = "0.1.0",
                    deviceType = "mobile",
                ),
                forceDirectPlay = true,
                forceTranscode = false,
                mediaPlayer = "Omnitome",
                supportedMimeTypes = SUPPORTED_MIME_TYPES,
            ),
        )
        val response = coordinator.authorizedRequest(
            RemoteRequest.post("items", ref.itemId, "play", body = body, replayable = false),
        )
        if (response.statusCode !in 200..299) throw RemoteHttpException(response.statusCode, "playback session")
        val session = try {
            json.decodeFromString<PlaybackSessionDto>(response.body)
        } catch (error: Exception) {
            throw RemoteProtocolException("Audiobookshelf playback session was malformed", error)
        }
        val sessionId = session.id?.takeIf { it.isNotBlank() }
            ?: throw RemoteProtocolException("Audiobookshelf playback session was missing an id")
        val playMethod = session.playMethod?.lowercase().orEmpty()
        if (playMethod != "directplay" && playMethod != "direct_play") {
            throw RemoteUnsupportedPlaybackException("Audiobookshelf returned an unsupported playback method")
        }
        val parts = session.audioTracks.sortedBy { it.index ?: Int.MAX_VALUE }.mapIndexed { index, track ->
            val contentUrl = track.contentUrl?.takeIf { it.isNotBlank() }
                ?: throw RemoteProtocolException("Audiobookshelf playback track was missing a content URL")
            val audioFileId = track.metadata?.ino?.takeIf { it.isNotBlank() }
                ?: contentUrl.substringAfterLast('/').substringBefore('?').takeIf { it.isNotBlank() }
                ?: throw RemoteProtocolException("Audiobookshelf playback track was missing an audio file id")
            val mime = track.mimeType?.lowercase()
            if (mime != null && mime !in SUPPORTED_MIME_TYPES) {
                throw RemoteUnsupportedPlaybackException("Audiobookshelf returned an unsupported audio format")
            }
            RemotePlaybackPart(
                ref = SourcePartRef(ref, audioFileId),
                uri = runCatching { address.resolveServerPath(contentUrl) }
                    .getOrElse { throw RemoteSecurityException("Audiobookshelf media route was unsafe") },
                title = track.title?.takeIf { it.isNotBlank() } ?: "Part ${index + 1}",
                durationMs = secondsToMillis(track.duration),
                startOffsetMs = secondsToMillis(track.startOffset).coerceAtLeast(0L),
                mimeType = mime,
            )
        }
        if (parts.isEmpty()) throw RemoteProtocolException("Audiobookshelf playback session had no tracks")
        return RemotePlaybackSession(sessionId, ref, playMethod, parts)
    }

    suspend fun closeSession(sessionId: String) {
        require(sessionId.isNotBlank()) { "Playback session id must not be blank" }
        val response = coordinator.authorizedRequest(
            RemoteRequest.post("session", sessionId, "close", replayable = false),
        )
        if (response.statusCode !in 200..299) throw RemoteHttpException(response.statusCode, "close playback session")
    }

    private fun secondsToMillis(seconds: Double?): Long {
        if (seconds == null || !seconds.isFinite() || seconds < 0.0) return BookMath.UNKNOWN_DURATION_MS
        val milliseconds = seconds * 1_000.0
        if (!milliseconds.isFinite() || milliseconds > Long.MAX_VALUE) return BookMath.UNKNOWN_DURATION_MS
        return milliseconds.roundToLong()
    }

    private companion object {
        val SUPPORTED_MIME_TYPES = listOf(
            "audio/aac",
            "audio/flac",
            "audio/mp4",
            "audio/mpeg",
            "audio/ogg",
            "audio/opus",
            "audio/wav",
            "audio/x-m4a",
            "audio/x-m4b",
            "audio/x-wav",
        )
    }
}

/** Adapts the remote protocol result to the service contract without exposing remote tokens. */
class AudiobookshelfServicePlaybackResolver(
    private val delegate: AudiobookshelfPlaybackResolver,
) : RemotePlaybackResolver {
    override suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession {
        val session = delegate.openBook(ref)
        return ResolvedPlaybackSession(
            id = session.id,
            book = session.book,
            parts = session.parts.map { part ->
                ResolvedPlaybackPart(
                    ref = part.ref,
                    uri = part.uri.toUri(),
                    title = part.title,
                    durationMs = part.durationMs,
                )
            },
        )
    }

    override suspend fun closeSession(sessionId: String) = delegate.closeSession(sessionId)

    override fun dataSourceFactory(): DataSource.Factory = delegate.dataSourceFactory()
}

@Serializable
private data class PlaybackRequest(
    val deviceInfo: DeviceInfoDto,
    val forceDirectPlay: Boolean,
    val forceTranscode: Boolean,
    val mediaPlayer: String,
    val supportedMimeTypes: List<String>,
)

@Serializable
private data class DeviceInfoDto(
    val deviceId: String,
    val clientName: String,
    val clientVersion: String,
    val deviceType: String,
)

@Serializable
private data class PlaybackSessionDto(
    val id: String? = null,
    val playMethod: String? = null,
    val audioTracks: List<AudioTrackDto> = emptyList(),
)

@Serializable
private data class AudioTrackDto(
    val index: Int? = null,
    val startOffset: Double? = null,
    val duration: Double? = null,
    val title: String? = null,
    val contentUrl: String? = null,
    val mimeType: String? = null,
    val metadata: AudioTrackMetadataDto? = null,
)

@Serializable
private data class AudioTrackMetadataDto(val ino: String? = null)
