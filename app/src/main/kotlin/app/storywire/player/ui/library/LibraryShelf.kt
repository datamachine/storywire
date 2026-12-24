package app.storywire.player.ui.library

import app.storywire.model.Book

internal enum class LibraryShelf(val label: String) {
    ALL("All on device"),
    RECENT("Recent"),
    DOWNLOADED("Downloaded"),
}

internal fun libraryBooks(
    books: List<Book>,
    shelf: LibraryShelf,
    downloadedIds: Set<String>,
    query: String,
): List<Book> {
    val term = query.trim()
    val matches = if (term.isEmpty()) books else books.filter {
        it.title.contains(term, ignoreCase = true) ||
            it.author?.contains(term, ignoreCase = true) == true ||
            it.seriesName?.contains(term, ignoreCase = true) == true
    }
    return when (shelf) {
        LibraryShelf.ALL -> matches
        LibraryShelf.DOWNLOADED -> matches.filter { it.id in downloadedIds }
        LibraryShelf.RECENT -> matches.filter { it.lastPlayedAtMs != null }
            .sortedByDescending { it.lastPlayedAtMs }
    }
}
