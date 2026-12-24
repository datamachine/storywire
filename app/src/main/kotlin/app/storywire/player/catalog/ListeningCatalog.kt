package app.storywire.player.catalog

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import androidx.core.content.edit
import app.storywire.data.local.LocalLibraryRepository
import app.storywire.data.local.RemoteLibraryIndex
import app.storywire.model.source.RemoteBrowseFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal data class SavedBooks(val later: List<String>, val favorites: Set<String>)

/** Joins the enabled catalog to this device's listening history and saved lists. */
internal class ListeningCatalog(
    context: Context,
    scope: CoroutineScope,
    index: RemoteLibraryIndex,
    local: LocalLibraryRepository,
) {
    private val prefs = context.getSharedPreferences("listening", Context.MODE_PRIVATE)
    private val marks = MutableStateFlow(SavedBooks(
        prefs.getString("later", null)?.lines().orEmpty().filter(String::isNotBlank),
        prefs.getStringSet("favorites", null).orEmpty().toSet(),
    ))
    val saved = marks.asStateFlow()
    private val personal = MutableStateFlow(runCatching {
        Json.decodeFromString<PersonalLibrary>(prefs.getString("personal", null) ?: "{}")
    }.getOrDefault(PersonalLibrary()))
    val settings = personal.asStateFlow()

    fun update(change: (PersonalLibrary) -> PersonalLibrary) {
        val next = change(personal.value)
        prefs.edit { putString("personal", Json.encodeToString(next)) }
        personal.value = next
    }

    fun move(id: String, target: String) {
        val list = marks.value.later.toMutableList()
        val index = list.indexOf(target)
        if (index < 0 || !list.remove(id)) return
        list.add(index, id)
        prefs.edit { putString("later", list.joinToString("\n")) }
        marks.value = marks.value.copy(later = list)
    }

    fun merge(imported: SavedBooks) {
        val old = marks.value
        val next = SavedBooks((old.later + imported.later).distinct(), old.favorites + imported.favorites)
        prefs.edit {
            putString("later", next.later.joinToString("\n"))
            putStringSet("favorites", next.favorites)
        }
        marks.value = next
    }

    fun toggle(id: String, favorite: Boolean) {
        val old = marks.value
        if (favorite) {
            val next = if (id in old.favorites) old.favorites - id else old.favorites + id
            prefs.edit { putStringSet("favorites", next) }
            marks.value = old.copy(favorites = next)
        } else {
            val next = if (id in old.later) old.later - id else old.later + id
            prefs.edit { putString("later", next.joinToString("\n")) }
            marks.value = old.copy(later = next)
        }
    }

    fun <T : Enum<T>> preference(key: String, default: T): T =
        default.declaringJavaClass.enumConstants?.find { it.name == prefs.getString(key, null) } ?: default

    fun persist(key: String, value: Enum<*>) = prefs.edit { putString(key, value.name) }

    // Only lightweight index rows are needed. Parts, chapters and artwork are loaded on demand.
    private val titles = combine(
        index.observe(RemoteBrowseFilter.All, "", 0, Int.MAX_VALUE).map { it.map(LibraryTitle::Remote) },
        index.deviceTitles().distinctUntilChanged(),
    ) { remote, device -> (remote + device.map(LibraryTitle::Device)).distinctBy { it.id } }
    val snapshots = combine(titles, local.listeningStates().distinctUntilChanged(), saved, settings) { rows, states, saved, settings ->
        val byId = states.associateBy { it.id }
        val queue = saved.later.withIndex().associate { it.value to it.index }
        val books = rows.map { ListeningBook(it, byId[it.id], queue[it.id], it.id in saved.favorites,
            settings.profiles[it.id] ?: BookProfile()) }
        if (settings.rules.isEmpty()) return@combine books
        val now = System.currentTimeMillis()
        val next = if (settings.rules.any { it.next }) nextBooks(books.filter { it.listed }).toSet() else emptySet()
        books.map { book -> book.copy(smart = settings.rules.filter { it.accepts(book, now, book in next) }.map { it.name }) }
    }.flowOn(Dispatchers.Default)
    val books = snapshots.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())
}
