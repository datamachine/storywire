package app.storywire.player.catalog

private val spaces = Regex("\\s+")

internal fun homeSearch(books: List<ListeningBook>, query: String): List<ListeningBook> {
    if (query.isBlank()) return emptyList()
    val words = query.trim().split(spaces)
    val phrase = words.joinToString(" ")
    return books.asSequence()
        .filter { it.listed }
        .mapNotNull { book ->
            val title = book.item.title
            val rank = when {
                title.equals(phrase, ignoreCase = true) -> 0
                title.startsWith(phrase, ignoreCase = true) -> 1
                title.contains(phrase, ignoreCase = true) -> 2
                words.all { title.contains(it, ignoreCase = true) } -> 3
                words.all { book.contains(it) } -> 4
                else -> return@mapNotNull null
            }
            rank to book
        }
        .sortedWith(compareBy<Pair<Int, ListeningBook>> { it.first }
            .thenByDescending { it.second.state?.downloaded == true }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.second.item.title })
        .map { it.second }
        .toList()
}
