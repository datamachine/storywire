package app.storywire.model

/**
 * A chapter (or part) of a book, with start/end positions relative to the whole book in
 * milliseconds. The final chapter's [endMs] is the whole-book duration when known.
 */
data class Chapter(
    val id: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
)
