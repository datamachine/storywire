package app.storywire.player.ui.downloads

import app.storywire.player.ui.formatDurationReadable

internal data class TravelCheck(
    val title: String,
    val problem: String?,
    val durationMs: Long = 0,
    val bytes: Long = 0,
    val chapters: Int = 0,
    val cover: Boolean = false,
)

internal fun travelReport(checks: List<TravelCheck>): String = buildString {
    val ready = checks.filter { it.problem == null }
    val known = ready.filter { it.durationMs > 0 }
    append("Last check · ${ready.size} of ${checks.size} verified")
    append("\n${formatDurationReadable(known.sumOf { it.durationMs })} audio · ${formatOfflineBytes(ready.sumOf { it.bytes })}")
    if (known.size < ready.size) append(" · ${ready.size - known.size} unknown lengths")
}

internal fun TravelCheck.summary(): String = problem ?: listOf(
    "Verified",
    when (chapters) {
        0 -> "No chapter list"
        1 -> "1 chapter"
        else -> "$chapters chapters"
    },
    if (cover) "Cover available" else "No offline cover",
).joinToString(" · ")

internal sealed interface TravelStatus {
    data object Idle : TravelStatus
    data object Checking : TravelStatus
    data class Report(val rows: List<TravelCheck>) : TravelStatus
}
