package app.storywire.player.catalog

import app.storywire.data.local.UNKNOWN_GENRE
import app.storywire.data.local.db.ListeningState
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey

internal data class ListeningBook(
    val item: LibraryTitle,
    val state: ListeningState? = null,
    val queued: Int? = null,
    val favorite: Boolean = false,
    val profile: BookProfile = BookProfile(),
    val smart: List<String> = emptyList(),
) {
    val listed = !profile.hidden && !profile.abandoned
    val series = profile.series.ifBlank { item.series.orEmpty() }.takeIf(String::isNotBlank)
    val position = profile.number ?: item.position
    val remote = (item as? LibraryTitle.Remote)?.entry
    val device = (item as? LibraryTitle.Device)?.entry
    val summary = remote?.summary
    val addedAtMs = if (device != null) {
        state?.addedAtMs?.takeIf { it > 0 }
    } else {
        summary?.sourceAddedAtSeconds?.times(1_000L)
    }
    val author = summary?.author ?: device?.author
    val duration = state?.durationMs?.takeIf { it > 0 } ?: summary?.durationMs
    val year = summary?.releaseYear ?: summary?.releaseDate?.take(4)?.toIntOrNull()
    val release = summary?.releaseDate ?: year?.toString()
    val library = summary?.ref?.let { RemoteLibraryKey(it.account, it.libraryId) }
    val finished = state?.isComplete == true
    val remaining = duration?.takeIf { it > 0 }?.let { if (finished) 0L else (it - (state?.positionMs ?: 0)).coerceAtLeast(0) }
    val percent = if (finished) 100 else remaining?.let { ((duration!! - it) * 100.0 / duration).toInt().coerceIn(0, 99) }
    val seriesKey = Triple(library, if (library == null) state?.connectionId else null, series?.trim()?.lowercase())
    val started = finished || state?.started == true || state?.lastPlayedAtMs != null

    fun visible(filter: RemoteBrowseFilter) = when (filter) {
        RemoteBrowseFilter.All -> true
        is RemoteBrowseFilter.Connection -> library?.account?.connectionId == filter.connectionId
        is RemoteBrowseFilter.Library -> library == filter.key
    }

    fun matches(filter: Selection) = when (filter) {
        Selection.ALL -> true
        Selection.UNPLAYED -> !started
        Selection.PLAYING -> started && !finished
        Selection.FINISHED -> finished
        Selection.OFFLINE -> state?.downloaded == true
        Selection.FAVORITE -> favorite
        Selection.QUEUED -> queued != null
    }

    fun labels(view: BookView): List<String> = when (view) {
        BookView.SHELVES -> profile.shelves
        BookView.EDITIONS -> listOf(profile.editionGroup)
        BookView.TAGS -> profile.tags
        BookView.SMART -> smart
        BookView.AUTHORS -> listOfNotNull(author)
        BookView.SERIES -> listOfNotNull(series)
        BookView.GENRE -> summary?.genres.orEmpty().ifEmpty { listOf(UNKNOWN_GENRE) }
        BookView.NARRATORS -> summary?.narrators.orEmpty()
        BookView.COLLECTIONS -> summary?.collections.orEmpty()
        BookView.YEAR -> listOf(year?.toString() ?: "Unknown year")
        BookView.DURATION -> listOf(DurationBand.forDuration(duration).label)
        else -> emptyList()
    }.map(String::trim).filter(String::isNotBlank).distinctBy { it.lowercase() }

    fun contains(term: String): Boolean = term.isEmpty() ||
        (profile.tags + profile.shelves).any { it.contains(term, true) } ||
        listOf(item.title, author, series, year?.toString()).any { it?.contains(term, true) == true } ||
        summary?.let { b -> (b.tags + b.genres + b.collections + b.narrators).any { it.contains(term, true) } } == true
}

/** Declaration order is the default directory order, independent of display text. */
internal enum class DurationBand(val label: String, private val upperHours: Int) {
    UNDER_ONE("Under 1 hour", 1),
    SHORT("1–5 hours", 5),
    MEDIUM("5–10 hours", 10),
    LONG("10–20 hours", 20),
    EXTENDED("20+ hours", Int.MAX_VALUE),
    UNKNOWN("Unknown duration", 0);

    companion object {
        fun forDuration(milliseconds: Long?): DurationBand {
            if (milliseconds == null || milliseconds <= 0) return UNKNOWN
            return entries.firstOrNull { milliseconds < it.upperHours * 3_600_000L } ?: EXTENDED
        }
    }
}
