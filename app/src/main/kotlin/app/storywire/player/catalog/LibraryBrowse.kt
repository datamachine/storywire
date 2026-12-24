package app.storywire.player.catalog

import app.storywire.data.local.LibraryGroup
import app.storywire.model.source.RemoteBrowseFilter

enum class BookView(val label: String, val directory: Boolean = false) {
    TITLES("Titles"), AUTHORS("Authors", true), SERIES("Series", true), GENRE("Genre", true),
    SHELVES("My shelves", true), TAGS("My tags", true), SMART("Smart shelves", true),
    EDITIONS("Editions", true),
    HIDDEN("Hidden"), ABANDONED("Abandoned"),
    NARRATORS("Narrators", true), COLLECTIONS("Collections", true), YEAR("Release Year", true),
    DURATION("Duration", true), NEXT("Next in Series"), ADDED("Recently Added"), RELEASED("Recently Released"),
    LATER("Listen Later"), FAVORITES("Favorites"), MORE("More From Your Authors"), REDISCOVER("Rediscover Your Library"),
    HISTORY("History"), PLAYING("In Progress"), FINISHED("Finished"), UNPLAYED("Unplayed"), DOWNLOADED("Downloaded"),
}

internal enum class Order(val label: String) {
    DEFAULT("Default"), TITLE("Title A–Z"), AUTHOR("Author"), SHORT("Shortest first"), LONG("Longest first"),
    NEW("Newest release"), PLAYED("Last played"), COUNT("Most books"),
}

internal enum class Selection(val label: String) {
    ALL("All books"), UNPLAYED("Unplayed"), PLAYING("In Progress"), FINISHED("Finished"),
    OFFLINE("Downloaded"), FAVORITE("Favorites"), QUEUED("Listen Later"),
}

internal data class BrowseResult(
    val groups: List<LibraryGroup> = emptyList(),
    val titles: List<ListeningBook> = emptyList(),
)

internal fun browse(
    books: List<ListeningBook>, source: RemoteBrowseFilter, view: BookView, group: String?,
    query: String, filter: Selection, sort: Order,
): BrowseResult {
    val scoped = shelfBooks(books.filter { it.visible(source) }, view).filter { it.matches(filter) }
    val term = query.trim()
    if (view.directory && group == null) {
        val counts = sortedMapOf<String, Int>(String.CASE_INSENSITIVE_ORDER)
        scoped.forEach { book ->
            book.labels(view).filter { it.contains(term, true) }.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val groups = counts.map { LibraryGroup(it.key, it.value) }
        return BrowseResult(groups = when {
            sort == Order.COUNT -> groups.sortedByDescending { it.bookCount }
            sort == Order.TITLE -> groups
            view == BookView.YEAR -> groups.sortedByDescending { it.name.toIntOrNull() }
            view == BookView.DURATION -> groups.sortedBy { group ->
                DurationBand.entries.indexOfFirst { it.label == group.name }
            }
            else -> groups
        })
    }
    val matched = scoped.filter { book ->
        (group == null || book.labels(view).any { it.equals(group, true) }) && book.contains(term)
    }
    val title = compareBy<ListeningBook> { it.item.title.trim().lowercase() }
    val order = when (sort) {
        Order.TITLE -> title
        Order.AUTHOR -> compareBy { it.author?.lowercase() }
        Order.SHORT -> compareBy { it.duration ?: Long.MAX_VALUE }
        Order.LONG -> compareByDescending { it.duration }
        Order.NEW -> compareByDescending { it.release }
        Order.PLAYED -> compareByDescending { it.state?.lastPlayedAtMs }
        else -> when {
            view == BookView.TITLES || view == BookView.FAVORITES || view == BookView.UNPLAYED || view == BookView.DOWNLOADED -> title
            view.directory -> compareBy({ it.series == null }, { it.series?.lowercase() }, { it.position == null }, { it.position })
            else -> null
        }
    }
    return BrowseResult(titles = if (order == null) matched else matched.sortedWith(order.then(title)))
}

internal data class BrowseRequest(
    val books: List<ListeningBook>,
    val source: RemoteBrowseFilter,
    val view: BookView,
    val group: String?,
    val search: String,
    val filter: Selection,
    val order: Order,
) {
    fun run() = browse(books, source, view, group, search, filter, order)
}
