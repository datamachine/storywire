package com.omnitome.app.ui.remote

import android.content.Context
import com.omnitome.data.local.LocalLibraryRepository
import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.data.local.UNKNOWN_GENRE
import com.omnitome.data.local.db.ListeningState
import com.omnitome.model.source.RemoteBrowseFilter
import com.omnitome.model.source.RemoteLibraryKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*

enum class BookView(val label: String, val directory: Boolean = false) {
    TITLES("Titles"), AUTHORS("Authors", true), SERIES("Series", true), GENRE("Genre", true),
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

internal data class SavedBooks(val later: List<String>, val favorites: Set<String>)

internal class ListeningCatalog(context: Context, scope: CoroutineScope, index: RemoteLibraryIndex, local: LocalLibraryRepository) {
    private val prefs = context.getSharedPreferences("listening", Context.MODE_PRIVATE)
    private val marks = MutableStateFlow(SavedBooks(
        prefs.getString("later", null)?.lines().orEmpty().filter(String::isNotBlank),
        prefs.getStringSet("favorites", null).orEmpty().toSet(),
    ))
    val saved = marks.asStateFlow()

    fun toggle(id: String, favorite: Boolean) {
        val old = marks.value
        if (favorite) {
            val next = if (id in old.favorites) old.favorites - id else old.favorites + id
            prefs.edit().putStringSet("favorites", next).apply()
            marks.value = old.copy(favorites = next)
        } else {
            val next = if (id in old.later) old.later - id else old.later + id
            prefs.edit().putString("later", next.joinToString("\n")).apply()
            marks.value = old.copy(later = next)
        }
    }

    fun <T : Enum<T>> preference(key: String, default: T): T =
        default.declaringJavaClass.enumConstants?.find { it.name == prefs.getString(key, null) } ?: default

    fun persist(key: String, value: Enum<*>) = prefs.edit().putString(key, value.name).apply()

    // Only lightweight index rows are needed. Parts, chapters and artwork are loaded on demand.
    private val titles = combine(
        index.observe(RemoteBrowseFilter.All, "", 0, Int.MAX_VALUE).map { it.map(LibraryTitle::Remote) },
        index.deviceTitles().distinctUntilChanged(),
    ) { remote, device -> (remote + device.map(LibraryTitle::Device)).distinctBy { it.id } }
    val books = combine(titles, local.listeningStates().distinctUntilChanged(), saved) { rows, states, saved ->
        val byId = states.associateBy { it.id }
        val queue = saved.later.withIndex().associate { it.value to it.index }
        rows.map { ListeningBook(it, byId[it.id], queue[it.id], it.id in saved.favorites) }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())
}

internal data class ListeningBook(
    val item: LibraryTitle,
    val state: ListeningState? = null,
    val queued: Int? = null,
    val favorite: Boolean = false,
) {
    val remote = (item as? LibraryTitle.Remote)?.entry
    val device = (item as? LibraryTitle.Device)?.entry
    val summary = remote?.summary
    val author = summary?.author ?: device?.author
    val duration = state?.durationMs?.takeIf { it > 0 } ?: summary?.durationMs
    val year = summary?.releaseYear ?: summary?.releaseDate?.take(4)?.toIntOrNull()
    val release = summary?.releaseDate ?: year?.toString()
    val library = summary?.ref?.let { RemoteLibraryKey(it.account, it.libraryId) }
    val finished = state?.isComplete == true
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
        BookView.AUTHORS -> listOfNotNull(author)
        BookView.SERIES -> listOfNotNull(item.series)
        BookView.GENRE -> summary?.genres.orEmpty().ifEmpty { listOf(UNKNOWN_GENRE) }
        BookView.NARRATORS -> summary?.narrators.orEmpty()
        BookView.COLLECTIONS -> summary?.collections.orEmpty()
        BookView.YEAR -> listOf(year?.toString() ?: "Unknown year")
        BookView.DURATION -> listOf(when {
            duration == null || duration <= 0 -> "Unknown duration"
            duration < 3_600_000 -> "Under 1 hour"
            duration < 18_000_000 -> "1–5 hours"
            duration < 36_000_000 -> "5–10 hours"
            duration < 72_000_000 -> "10–20 hours"
            else -> "20+ hours"
        })
        else -> emptyList()
    }.map(String::trim).filter(String::isNotBlank).distinctBy { it.lowercase() }

    fun contains(term: String): Boolean = term.isEmpty() ||
        listOf(item.title, author, item.series, year?.toString()).any { it?.contains(term, true) == true } ||
        summary?.let { b -> (b.tags + b.genres + b.collections + b.narrators).any { it.contains(term, true) } } == true
}

internal fun nextBooks(books: List<ListeningBook>): List<ListeningBook> = books
    .filter { !it.item.series.isNullOrBlank() && it.item.position != null }
    .groupBy { it.library to it.item.series!!.trim().lowercase() }
    .values.mapNotNull { series ->
        val last = series.filter { it.finished }.maxByOrNull { it.item.position!! } ?: return@mapNotNull null
        val later = series.filter { it.item.position!! > last.item.position!! }
        if (later.any { it.started }) return@mapNotNull null
        val next = later.minByOrNull { it.item.position!! } ?: return@mapNotNull null
        next to (last.state?.lastPlayedAtMs ?: 0L)
    }.sortedByDescending { it.second }.map { it.first }

internal fun shelfBooks(books: List<ListeningBook>, view: BookView): List<ListeningBook> = when (view) {
    BookView.NEXT -> nextBooks(books)
    BookView.ADDED -> books.filter { it.summary?.sourceAddedAtSeconds != null }.sortedByDescending { it.summary?.sourceAddedAtSeconds }
    BookView.RELEASED -> books.filter { it.release != null }.sortedByDescending { it.release }
    BookView.LATER -> books.filter { it.queued != null }.sortedBy { it.queued }
    BookView.FAVORITES -> books.filter { it.favorite }
    BookView.HISTORY -> books.filter { it.started }.sortedByDescending { it.state?.lastPlayedAtMs }
    BookView.PLAYING -> books.filter { it.started && !it.finished }.sortedByDescending { it.state?.lastPlayedAtMs }
    BookView.FINISHED -> books.filter { it.finished }.sortedByDescending { it.state?.lastPlayedAtMs }
    BookView.DOWNLOADED -> books.filter { it.state?.downloaded == true }
    BookView.UNPLAYED -> books.filterNot { it.started }
    BookView.MORE -> {
        val authors = books.filter { it.started }.mapNotNull { it.author?.trim()?.lowercase() }.toSet()
        books.filter { !it.started && it.author?.trim()?.lowercase() in authors }.sortedByDescending { it.release }
    }
    BookView.REDISCOVER -> books.filter { !it.started && it.queued == null }
        .shuffled(kotlin.random.Random(System.currentTimeMillis() / 86_400_000L))
    else -> books
}

internal data class BrowseResult(
    val groups: List<com.omnitome.data.local.LibraryGroup> = emptyList(),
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
        val groups = counts.map { com.omnitome.data.local.LibraryGroup(it.key, it.value) }
        return BrowseResult(groups = when {
            sort == Order.COUNT -> groups.sortedByDescending { it.bookCount }
            sort == Order.TITLE -> groups
            view == BookView.YEAR -> groups.sortedByDescending { it.name.toIntOrNull() }
            view == BookView.DURATION -> groups.sortedBy {
                when (it.name.first()) {
                    'U' -> if (it.name.startsWith("Under")) 0 else Int.MAX_VALUE
                    else -> it.name.takeWhile(Char::isDigit).toInt()
                }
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
            view.directory -> compareBy({ it.item.series == null }, { it.item.series?.lowercase() }, { it.item.position == null }, { it.item.position })
            else -> null
        }
    }
    return BrowseResult(titles = if (order == null) matched else matched.sortedWith(order.then(title)))
}

internal data class BrowseRequest(
    val books: List<ListeningBook>, val source: RemoteBrowseFilter, val view: BookView,
    val group: String?, val search: String, val filter: Selection, val order: Order,
) {
    fun run() = browse(books, source, view, group, search, filter, order)
}
