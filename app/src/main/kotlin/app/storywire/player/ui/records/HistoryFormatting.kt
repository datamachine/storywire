package app.storywire.player.ui.records

import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import java.text.DateFormat
import java.util.Date

internal fun historyDateTime(atMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(atMs))

internal fun historySessionTimeRange(session: HistorySession): String {
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    val startDate = date.format(Date(session.startedAtMs))
    val startTime = time.format(Date(session.startedAtMs))
    val endMs = session.endedAtMs ?: return "$startDate · $startTime · End not recorded"
    val endDate = date.format(Date(endMs))
    val endTime = time.format(Date(endMs))
    return if (startDate == endDate) {
        "$startDate · $startTime–$endTime"
    } else {
        "$startDate $startTime – $endDate $endTime"
    }
}

internal fun historyEventTimeRange(events: List<HistoryEvent>): String {
    if (events.isEmpty()) return ""
    val oldestMs = events.last().atMs
    val newestMs = events.first().atMs
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    val startDate = date.format(Date(oldestMs))
    val endDate = date.format(Date(newestMs))
    return if (startDate == endDate) {
        "$startDate · ${time.format(Date(oldestMs))}–${time.format(Date(newestMs))}"
    } else {
        val full = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        "${full.format(Date(oldestMs))} – ${full.format(Date(newestMs))}"
    }
}
