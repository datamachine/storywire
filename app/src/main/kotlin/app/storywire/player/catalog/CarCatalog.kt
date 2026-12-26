package app.storywire.player.catalog

import app.storywire.playback.CarEntry

internal fun carSearch(books: List<ListeningBook>, query: String) = entries(homeSearch(books, query))

internal fun carQueue(books: List<ListeningBook>, current: String): List<CarEntry> {
    val order = books.filter { it.queued != null }.sortedBy { it.queued }.map { it.item.id }
    return entries(queueAfter(books, order, current))
}

private fun entries(rows: List<ListeningBook>) = rows.map {
    CarEntry("book/${it.item.id}", it.item.title, it.author, playable = true)
}

internal fun carCatalog(books: List<ListeningBook>): Map<String, List<CarEntry>> = buildMap {
    put("continue", entries(shelfBooks(books, BookView.PLAYING)))
    put("offline", entries(shelfBooks(books, BookView.DOWNLOADED)))
    put("queue", entries(shelfBooks(books, BookView.LATER)))
    put("favorites", entries(shelfBooks(books, BookView.FAVORITES)))
    put("recent", entries(shelfBooks(books, BookView.ADDED)))
    for ((key, view) in listOf("authors" to BookView.AUTHORS, "series" to BookView.SERIES)) {
        val groups = books.filter { it.listed }.flatMap { book ->
            val names = book.labels(view).ifEmpty { if (view == BookView.AUTHORS) listOf("Unknown author") else emptyList() }
            names.map { it to book }
        }.groupBy({ it.first }, { it.second })
        put(key, groups.keys.sortedWith(String.CASE_INSENSITIVE_ORDER).map { name ->
            val id = "$key/$name"
            put(id, entries(groups.getValue(name).sortedWith(compareBy({ it.position }, { it.item.title }))))
            CarEntry(id, name)
        })
    }
}
