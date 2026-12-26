package app.storywire.player.ui.player

internal fun chapterLabel(index: Int?, title: String?): String = when {
    index == null -> "Introduction"
    title.isNullOrBlank() -> "Chapter ${index + 1}"
    else -> title.trim()
}
