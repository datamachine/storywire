package app.storywire.player.catalog

import app.storywire.model.Book
import app.storywire.model.ShakeSettings
import app.storywire.model.TransportSettings
import kotlinx.serialization.Serializable
import java.util.Calendar

@Serializable
internal data class ListeningRoutine(
    val startHour: Int = 22,
    val endHour: Int = 7,
    val scheduled: Boolean = false,
    val dim: Boolean = true,
    val speed: Float? = null,
    val volumePercent: Int = 100,
    val headset: Boolean = false,
    val favoriteMinutes: Int = 15,
) {
    init {
        require(startHour in 0..23 && endHour in 0..23)
        require(speed == null || speed in 0.5f..3f)
        require(volumePercent in 1..100 && favoriteMinutes in 1..180)
    }

    fun active(hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): Boolean =
        scheduled && startHour != endHour && if (startHour < endHour) hour in startHour until endHour else hour >= startHour || hour < endHour
}

@Serializable
internal data class BookControls(
    val backMs: Long? = null,
    val forwardMs: Long? = null,
    val routine: ListeningRoutine? = null,
    val shake: ShakeSettings? = null,
) {
    init {
        require(backMs == null || backMs in 1000..300000)
        require(forwardMs == null || forwardMs in 1000..300000)
    }

    fun transport(defaults: TransportSettings) = defaults.copy(
        backMs = backMs ?: defaults.backMs,
        forwardMs = forwardMs ?: defaults.forwardMs,
    )
}

internal fun PersonalLibrary.controls(id: String?) = profiles[id]?.controls ?: BookControls()

internal fun PersonalLibrary.routine(id: String?) = controls(id).routine ?: bedtime

internal fun Book.sleepBoundaries(positionMs: Long): List<Long> {
    if (positionMs < 0) return emptyList()
    val ends = if (chapters.isNotEmpty()) {
        chapters.mapIndexed { index, chapter ->
            chapters.getOrNull(index + 1)?.startMs ?: chapter.endMs.takeIf { it > chapter.startMs } ?: totalDurationMs
        }
    } else {
        parts.takeWhile { it.durationMs > 0 }.runningFold(0L) { sum, part -> sum + part.durationMs }.drop(1)
    }
    return ends.filter { it > positionMs }.distinct().sorted()
}
