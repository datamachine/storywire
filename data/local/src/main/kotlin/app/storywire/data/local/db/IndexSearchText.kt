package app.storywire.data.local.db

import app.storywire.model.source.SourceBookSummary

object IndexSearchText {
    private const val SEPARATOR = "\u001F"

    fun build(summary: SourceBookSummary): String =
        build(summary.title, summary.author, summary.seriesName, summary.tags + summary.genres + summary.narrators + summary.collections)

    fun build(title: String, author: String?, seriesName: String?, tags: List<String>): String =
        (listOf(title) + listOfNotNull(author, seriesName) + tags)
            .joinToString(SEPARATOR) { it.trim().lowercase() }

    fun escapeQuery(query: String): String = query.trim().lowercase()
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    fun likePattern(query: String): String = "%${escapeQuery(query)}%"
}
