package app.storywire.data.remote

import app.storywire.model.source.RemoteBookProgress
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToLong

/** Audiobookshelf implementation of the provider-neutral progress sync contract. */
class AudiobookshelfProgressSync(
    private val coordinator: TokenCoordinator,
    override val account: SourceAccount,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : RemoteProgressSync {
    private val requestJson = Json {
        encodeDefaults = true
        explicitNulls = false
    }
    private val serverFinished = ConcurrentHashMap<String, Boolean>()

    override suspend fun fetchProgress(ref: SourceBookRef): RemoteBookProgress? {
        require(ref.account == account) { "Source account does not match the active connection" }
        val response = coordinator.authorizedRequest(
            RemoteRequest.get("me", "progress", ref.itemId),
        )
        if (response.statusCode == 404) {
            serverFinished.remove(ref.itemId)
            return null
        }
        if (response.statusCode !in 200..299) {
            throw RemoteHttpException(response.statusCode, "progress")
        }
        rejectHtmlChallenge(response)
        val body = response.body
        if (body.isBlank()) throw RemoteProtocolException("Audiobookshelf progress response was empty")
        val dto = try {
            json.decodeFromString<ProgressResponseDto>(body)
        } catch (error: SerializationException) {
            throw RemoteProtocolException("Audiobookshelf progress response was malformed", error)
        } catch (error: IllegalArgumentException) {
            throw RemoteProtocolException("Audiobookshelf progress response was malformed", error)
        }
        val currentTime = dto.currentTime
            ?: throw RemoteProtocolException("Audiobookshelf progress response was missing currentTime")
        val durationMs = dto.duration?.let { seconds ->
            secondsToMillis(seconds)
                ?: throw RemoteProtocolException("Audiobookshelf progress duration was invalid")
        }
        val positionMs = secondsToMillis(currentTime)
            ?: throw RemoteProtocolException("Audiobookshelf progress currentTime was invalid")
        serverFinished[ref.itemId] = dto.isFinished
        return RemoteBookProgress(
            positionMs = positionMs,
            durationMs = durationMs,
            isComplete = dto.isFinished,
            updatedAtMs = dto.lastUpdate ?: 0L,
        )
    }

    override suspend fun pushProgress(ref: SourceBookRef, progress: RemoteBookProgress) {
        require(ref.account == account) { "Source account does not match the active connection" }
        require(progress.positionMs >= 0L) { "Progress position must not be negative" }
        val durationMs = progress.durationMs?.takeIf { it > 0L }
        val fraction = when {
            progress.isComplete -> 1.0
            durationMs != null -> (progress.positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
            else -> 0.0
        }
        val serverWasFinished = serverFinished[ref.itemId] == true
        val isFinishedField: Boolean? = when {
            progress.isComplete -> true
            serverWasFinished -> null
            else -> false
        }
        val body = requestJson.encodeToString(
            ProgressPushRequest.serializer(),
            ProgressPushRequest(
                currentTime = progress.positionMs / 1_000.0,
                duration = durationMs?.let { it / 1_000.0 },
                progress = fraction,
                isFinished = isFinishedField,
            ),
        )
        val response = coordinator.authorizedRequest(
            RemoteRequest.patch("me", "progress", ref.itemId, body = body, replayable = true),
        )
        if (response.statusCode !in 200..299) {
            throw RemoteHttpException(response.statusCode, "progress")
        }
        if (progress.isComplete) serverFinished[ref.itemId] = true
    }

    private fun rejectHtmlChallenge(response: RemoteResponse) {
        val contentType = response.headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
            .orEmpty()
        if (contentType.startsWith("text/html", ignoreCase = true) ||
            response.body.trimStart().startsWith('<')
        ) {
            throw RemoteProtocolException("Audiobookshelf progress returned an HTML challenge")
        }
    }

    private fun secondsToMillis(seconds: Double): Long? {
        if (!seconds.isFinite() || seconds < 0.0) return null
        val millis = seconds * 1_000.0
        if (!millis.isFinite() || millis > Long.MAX_VALUE.toDouble()) return null
        return millis.roundToLong()
    }
}

@Serializable
private data class ProgressResponseDto(
    val currentTime: Double? = null,
    val duration: Double? = null,
    val isFinished: Boolean = false,
    val lastUpdate: Long? = null,
)

@Serializable
private data class ProgressPushRequest(
    @SerialName("currentTime") val currentTime: Double,
    val duration: Double? = null,
    val progress: Double,
    @SerialName("isFinished") val isFinished: Boolean? = null,
)
