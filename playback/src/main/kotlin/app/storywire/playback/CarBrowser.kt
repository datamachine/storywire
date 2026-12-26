package app.storywire.playback

import app.storywire.model.Book
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Active-book rows are resolved locally. Controller strings never supply a seek coordinate. */
internal class CarBrowser {
    val book = MutableStateFlow<Book?>(null)
    val hasNext = MutableStateFlow(false)
    private var chapters = emptyList<CarJump>()
    private var bookmarks = emptyList<CarJump>()
    private var queue = emptyList<CarEntry>()
    private var owner: Book? = null

    fun rows(parent: String): List<CarEntry>? = when (parent) {
        "chapters" -> chapters.map { it.entry }
        "bookmarks" -> bookmarks.map { it.entry }
        "up-next" -> queue
        else -> null
    }

    fun jump(id: String, active: Book): CarJump? {
        if (owner != active) return null
        return chapters.find { it.entry.id == id } ?: bookmarks.find { it.entry.id == id }
    }

    fun nextId(active: Book): String? = queue.firstOrNull()?.id?.removePrefix("book/")?.takeIf { owner == active }

    suspend fun observe(dependencies: PlaybackServiceDependencies, notify: (String, Int) -> Unit) {
        book.collectLatest { current ->
            owner = current
            chapters = current?.carChapters().orEmpty()
            bookmarks = emptyList()
            queue = emptyList()
            hasNext.value = false
            notify("chapters", chapters.size)
            notify("bookmarks", 0)
            notify("up-next", 0)
            if (current == null) return@collectLatest
            coroutineScope {
                launch {
                    dependencies.carQueue(current.id).collect {
                        queue = it
                        hasNext.value = it.isNotEmpty()
                        notify("up-next", it.size)
                    }
                }
                val records = dependencies.recordsRepository()
                val record = records.recordBook(current.id) ?: return@coroutineScope
                records.bookmarks(record.id).collectLatest { marks ->
                    bookmarks = withContext(Dispatchers.Default) { current.carBookmarks(record.id, marks) }
                    notify("bookmarks", bookmarks.size)
                }
            }
        }
    }
}
