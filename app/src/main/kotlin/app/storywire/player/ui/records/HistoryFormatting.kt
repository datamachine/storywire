package app.storywire.player.ui.records

import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.player.ui.formatTime
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private fun sameDay(a: Calendar, b: Calendar): Boolean =
    a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

internal fun historyDayLabel(atMs: Long): String {
    val today = Calendar.getInstance()
    val value = Calendar.getInstance().apply { timeInMillis = atMs }
    if (sameDay(today, value)) return "Today"
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (sameDay(yesterday, value)) return "Yesterday"
    return DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(atMs))
}

internal fun historyDateTimeShort(atMs: Long): String {
    val day = historyDayLabel(atMs)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMs))
    return if (day == "Today" || day == "Yesterday") {
        "$day, $time"
    } else {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(atMs))
    }
}

internal fun historySessionHeading(row: HistorySessionRow): String {
    val range = historySessionTimeRange(row.session)
    val duration = row.summary.listeningMs
    return if (duration >= 1_000L) "$range · ${formatTime(duration)} listened" else range
}

/** Preserve session order even if the device clock moved backwards. */
internal fun historyDayGroups(
    positions: List<HistorySavedPosition>,
    now: Calendar = Calendar.getInstance(),
): List<Pair<String, List<HistorySavedPosition>>> {
    val today = (now.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val groups = mutableListOf<Pair<String, MutableList<HistorySavedPosition>>>()
    for (position in positions) {
        val day = when {
            position.atMs >= today.timeInMillis -> "Today"
            position.atMs >= yesterday.timeInMillis -> "Yesterday"
            else -> "Earlier"
        }
        if (groups.lastOrNull()?.first != day) groups.add(day to mutableListOf())
        groups.last().second.add(position)
    }
    return groups
}

internal fun historyRowTime(atMs: Long, day: String): String =
    if (day == "Earlier") historyDateTimeShort(atMs) else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMs))

internal fun historySessionTimeRange(session: HistorySession): String {
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    val startDay = historyDayLabel(session.startedAtMs)
    val startTime = time.format(Date(session.startedAtMs))
    val endMs = session.endedAtMs ?: return "$startDay · $startTime"
    val endDay = historyDayLabel(endMs)
    val endTime = time.format(Date(endMs))
    return if (startDay == endDay) {
        "$startDay · $startTime–$endTime"
    } else {
        "$startDay $startTime – $endDay $endTime"
    }
}

internal fun historyEventTimeRange(events: List<HistoryEvent>): String {
    if (events.isEmpty()) return ""
    val oldestMs = events.last().atMs
    val newestMs = events.first().atMs
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    val startDay = historyDayLabel(oldestMs)
    val endDay = historyDayLabel(newestMs)
    return if (startDay == endDay) {
        "$startDay · ${time.format(Date(oldestMs))}–${time.format(Date(newestMs))}"
    } else {
        "${historyDateTimeShort(oldestMs)} – ${historyDateTimeShort(newestMs)}"
    }
}
