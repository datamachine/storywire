package app.storywire.player.catalog

import app.storywire.data.local.db.ListeningEvent

internal data class ListeningInsights(
    val elapsed: Long,
    val covered: Long,
    val completions: List<ListeningEvent>,
    val authors: List<String>,
    val narrators: List<String>,
)

// Events arrive in session and sequence order. A seek ends one interval at its
// origin and starts the next at its destination, excluding the jump itself.
internal fun summarize(events: List<ListeningEvent>, books: List<ListeningBook>, since: Long): ListeningInsights {
    val catalog = books.associateBy { it.item.id }
    val authors = mutableMapOf<String, Long>()
    val narrators = mutableMapOf<String, Long>()
    val completions = mutableListOf<ListeningEvent>()
    var elapsed = 0L
    var covered = 0L
    var previous: ListeningEvent? = null
    for (event in events) {
        val prior = previous?.takeIf { it.sessionId == event.sessionId }
        if (prior != null && event.atMs > since && event.atMs > prior.atMs) {
            val start = prior.actualMs?.takeIf { prior.status == "COMPLETED" } ?: prior.originMs
            val finish = event.originMs
            val duration = event.atMs - maxOf(prior.atMs, since)
            if (start == null || finish == null || finish > start) {
                elapsed += duration
                if (start != null && finish != null) {
                    covered += ((finish - start).toDouble() * duration / (event.atMs - prior.atMs)).toLong()
                }
                event.author?.let { authors[it] = (authors[it] ?: 0) + duration }
                catalog[event.catalogId]?.summary?.narrators?.forEach { narrators[it] = (narrators[it] ?: 0) + duration }
            }
        }
        if (event.kind == "COMPLETE" && event.atMs >= since) completions.add(event)
        previous = when (event.kind) {
            "START", "RESUME" -> event
            "PAUSE", "COMPLETE", "STOP" -> null
            else -> if (prior != null) event else null
        }
    }
    fun top(times: Map<String, Long>) = times.entries.sortedByDescending { it.value }.take(3).map { it.key }
    return ListeningInsights(elapsed, covered, completions.sortedByDescending { it.atMs }, top(authors), top(narrators))
}
