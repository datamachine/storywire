package app.storywire.player.catalog

/** Recommend at most one successor per series and source. A later start takes priority. */
internal fun nextBooks(books: List<ListeningBook>): List<ListeningBook> = books
    .filter { !it.series.isNullOrBlank() && it.position != null }
    .groupBy { it.seriesKey }
    .values.mapNotNull { series ->
        val last = series.filter { it.finished }.maxByOrNull { it.position!! } ?: return@mapNotNull null
        val later = series.filter { it.position!! > last.position!! }
        if (later.any { it.started }) return@mapNotNull null
        val next = later.minByOrNull { it.position!! } ?: return@mapNotNull null
        next to (last.state?.lastPlayedAtMs ?: 0L)
    }.sortedByDescending { it.second }.map { it.first }

internal fun shelfBooks(
    all: List<ListeningBook>,
    view: BookView,
    day: Long = System.currentTimeMillis() / 86_400_000L,
): List<ListeningBook> {
    if (view == BookView.HIDDEN) return all.filter { it.profile.hidden }
    if (view == BookView.ABANDONED) return all.filter { it.profile.abandoned }
    val books = all.filter { it.listed }
    return when (view) {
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
            .shuffled(kotlin.random.Random(day))
        else -> books
    }
}
