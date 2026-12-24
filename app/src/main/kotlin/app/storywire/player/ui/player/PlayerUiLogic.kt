package app.storywire.player.ui.player

/** Secondary destinations available from Now Playing when a book is loaded. */
enum class PlayerOverflowAction(val label: String) {
    BOOKMARKS("Bookmarks"),
    HISTORY("Listening history"),
    AUDIO("Listening profile"),
    NOTES("Story notebook"),
}

fun playerOverflowActions(hasBook: Boolean): List<PlayerOverflowAction> =
    if (hasBook) PlayerOverflowAction.entries else emptyList()
