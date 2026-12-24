package app.storywire.data.remote

internal data class PlexSeries(val name: String, val position: Double?)

// Plex's album index is not a series number. Audiobook agents often put it in titleSort.
private val numberedSeries = Regex(
    """^(.+?),\s*Book\s+(\d+(?:\.\d+)?|[IVX]+)(?:\s*[-–&]\s*\d+)?(?:\s+[-–—]\s+.*)?$""",
    RegexOption.IGNORE_CASE,
)
private val romanNumbers = listOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")
private val issueTitle = Regex("""^\d{4}[a-z]\s+-\s+(.+?),\s+\p{L}+(?:[-–]\p{L}+)?$""")

internal fun plexSeries(titleSort: String?, title: String): PlexSeries? {
    for (value in listOfNotNull(titleSort, title)) {
        val text = value.trim()
        val match = numberedSeries.matchEntire(text)
            ?: numberedSeries.matchEntire(text.substringAfterLast(" (", "").removeSuffix(")"))
        if (match != null) {
            val (name, number) = match.destructured
            val position = number.toDoubleOrNull()
                ?: (romanNumbers.indexOf(number.uppercase()) + 1).takeIf { it > 0 }?.toDouble()
            return PlexSeries(name.trim(), position)
        }
        // Year and issue letter already sort chronologically in the displayed title.
        issueTitle.matchEntire(text)?.let { return PlexSeries(it.groupValues[1], null) }
    }
    return null
}
