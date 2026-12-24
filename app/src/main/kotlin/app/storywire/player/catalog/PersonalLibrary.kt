package app.storywire.player.catalog

import kotlinx.serialization.Serializable
import app.storywire.model.ListeningAudio

@Serializable
internal data class BookProfile(
    val shelves: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val rating: Int = 0,
    val review: String = "",
    val series: String = "",
    val number: Double? = null,
    val hidden: Boolean = false,
    val abandoned: Boolean = false,
    val pinned: Boolean = false,
    val audio: ListeningAudio? = null,
    val editionGroup: String = "",
    val controls: BookControls? = null,
    val notes: List<StoryNote> = emptyList(),
)

@Serializable
internal data class PersonalLibrary(
    val profiles: Map<String, BookProfile> = emptyMap(),
    val rules: List<SmartShelf> = emptyList(),
    val goal: Int = 0,
    val audio: ListeningAudio = ListeningAudio(),
    val bedtime: ListeningRoutine = ListeningRoutine(),
    val queue: QueuePolicy = QueuePolicy(),
)

@Serializable
internal data class StoryNote(
    val id: String,
    val subject: String,
    val text: String,
    val positionMs: Long,
)

@Serializable
internal data class QueuePolicy(
    val autoplay: Boolean = false,
    val count: Int = 0,
    val series: Boolean = false,
    val budgetMb: Int = 2048,
    val cleanupSince: Long = 0,
)

@Serializable
internal data class SmartShelf(
    val name: String,
    val status: Selection = Selection.ALL,
    val offline: Boolean = false,
    val narrator: String = "",
    val minHours: Int? = null,
    val maxHours: Int? = null,
    val leftHours: Int? = null,
    val minPercent: Int? = null,
    val maxPercent: Int? = null,
    val dormantDays: Int? = null,
    val addedDays: Int? = null,
    val next: Boolean = false,
) {
    fun accepts(book: ListeningBook, now: Long, successor: Boolean): Boolean = with(book) {
        val added = summary?.sourceAddedAtSeconds?.times(1000L) ?: state?.addedAtMs
        matches(status) && (!offline || state?.downloaded == true) && (!next || successor) &&
            (narrator.isBlank() || summary?.narrators?.any { it.contains(narrator, true) } == true) &&
            (minHours == null || duration != null && duration >= minHours * 3600000L) &&
            (maxHours == null || duration != null && duration > 0 && duration < maxHours * 3600000L) &&
            (leftHours == null || remaining != null && remaining < leftHours * 3600000L) &&
            (minPercent == null || percent != null && percent >= minPercent) &&
            (maxPercent == null || percent != null && percent <= maxPercent) &&
            (dormantDays == null || !finished && state?.lastPlayedAtMs?.let { now - it >= dormantDays * 86400000L } == true) &&
            (addedDays == null || added != null && added > 0 && now - added in 0..addedDays * 86400000L)
    }
}

internal fun queueAfter(rows: List<ListeningBook>, order: List<String>, current: String?): List<ListeningBook> {
    val byId = rows.associateBy { it.item.id }
    return order.drop(order.indexOf(current) + 1).mapNotNull(byId::get).filter { it.listed && !it.finished }
}

internal fun automaticBooks(rows: List<ListeningBook>, order: List<String>, current: String?, policy: QueuePolicy): List<ListeningBook> {
    val queue = queueAfter(rows, order, current).take(policy.count.coerceIn(0, 10))
    if (!policy.series) return queue
    val last = rows.find { it.item.id == current && it.listed && (it.percent ?: 0) >= 80 } ?: return queue
    val position = last.position ?: return queue
    if (last.series == null) return queue
    val next = rows.filter { it.seriesKey == last.seriesKey && it.position != null && it.position > position }
        .minByOrNull { it.position!! } ?: return queue
    return if (next.listed && !next.started && next !in queue) queue + next else queue
}

internal fun possibleGaps(rows: List<ListeningBook>): List<Int> {
    val numbers = rows.mapNotNull { it.position }.filter { it in 1.0..100000.0 }.toSet()
    val end = numbers.maxOrNull()?.toInt() ?: return emptyList()
    return (1..end).asSequence().filter { it.toDouble() !in numbers }.take(10).toList()
}

internal fun PersonalLibrary.changeBook(id: String, change: (BookProfile) -> BookProfile): PersonalLibrary =
    copy(profiles = profiles + (id to change(profiles[id] ?: BookProfile())))

internal fun earlierVolumes(books: List<ListeningBook>, id: String): List<ListeningBook> {
    val current = books.find { it.item.id == id } ?: return emptyList()
    val number = current.position ?: return emptyList()
    if (current.series == null) return emptyList()
    return books.filter {
        it.listed && it.finished && it.profile.notes.isNotEmpty() && it.seriesKey == current.seriesKey &&
            it.position != null && it.position < number
    }.sortedBy { it.position }
}

internal fun PersonalLibrary.restorePersonal(incoming: PersonalLibrary, restoreSettings: Boolean): PersonalLibrary {
    val merged = profiles.toMutableMap()
    for ((id, imported) in incoming.profiles) {
        val existing = profiles[id]
        val notes = (existing?.notes.orEmpty() + imported.notes).distinctBy { it.id }
        merged[id] = (existing ?: imported).copy(
            audio = if (restoreSettings) imported.audio else existing?.audio,
            controls = if (restoreSettings) imported.controls else existing?.controls,
            notes = notes,
        )
    }
    return copy(
        profiles = merged,
        bedtime = if (restoreSettings) incoming.bedtime else bedtime,
        audio = if (restoreSettings) incoming.audio else audio,
        goal = if (restoreSettings) incoming.goal else goal,
        rules = (rules + incoming.rules).distinctBy { it.name.lowercase() },
    )
}

internal fun List<StoryNote>.atPosition(positionMs: Long, reveal: Boolean) =
    filter { reveal || it.positionMs <= positionMs }.sortedByDescending { it.positionMs }
