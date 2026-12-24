package app.storywire.data.local.mapping

/**
 * A resource-free snapshot of a file's ordering-relevant fields, used by [PartOrdering] and
 * [BookAssembly]. Kept free of `Uri`/`PlaybackResource` so ordering logic is unit-testable on
 * the JVM. [sourceIndex] links a seed back to its original [BookFactory.ImportedFile].
 */
data class PartSeed(
    val sourceIndex: Int,
    val displayName: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
)

/** Deterministic part ordering for a single book's files. */
object PartOrdering {

    /**
     * Orders parts by (disc, track) when every file carries a track number; otherwise falls back
     * to natural filename ordering (so `02.mp3` sorts before `10.mp3`).
     */
    fun order(seeds: List<PartSeed>): List<PartSeed> {
        if (seeds.size <= 1) return seeds
        val allTracked = seeds.all { it.trackNumber != null }
        return if (allTracked) {
            seeds.sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: 0 }))
        } else {
            seeds.sortedWith(Comparator { a, b -> naturalCompare(a.displayName, b.displayName) })
        }
    }
}

/**
 * Case-insensitive natural string comparison: numeric runs compare numerically, the rest
 * lexicographically. "Chapter 2" < "Chapter 10" < "Chapter 11".
 */
fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var ii = i
            var jj = j
            while (ii < a.length && a[ii].isDigit()) ii++
            while (jj < b.length && b[jj].isDigit()) jj++
            val na = a.substring(i, ii).toLongOrNull() ?: return a.compareTo(b)
            val nb = b.substring(j, jj).toLongOrNull() ?: return a.compareTo(b)
            if (na != nb) return na.compareTo(nb)
            i = ii
            j = jj
        } else {
            val la = ca.lowercaseChar()
            val lb = cb.lowercaseChar()
            if (la != lb) return la.compareTo(lb)
            i++
            j++
        }
    }
    return (a.length - i) - (b.length - j)
}
