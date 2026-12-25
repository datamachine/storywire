package app.storywire.model

/**
 * Pure whole-book position/duration arithmetic over part durations (milliseconds).
 *
 * Deliberately operates on `List<Long>` durations rather than `Book` so the math is trivially
 * unit-testable on the JVM without Android `Uri`/framework classes.
 *
 * Duration semantics:
 *  - [UNKNOWN_DURATION_MS] (-1) means the duration is not known.
 *  - Zero-length parts are skipped. Unknown parts retain the remaining seek offset because
 *    their end cannot safely be inferred. Persist part coordinates for unambiguous resume.
 *  - Seek positions are clamped: below zero to the start, beyond the end to the final part's
 *    final offset.
 */
object BookMath {
    const val COMPLETION_THRESHOLD_MS = 5_000L
    const val UNKNOWN_DURATION_MS = -1L

    /** Whole-book duration: sum of part durations, or [UNKNOWN_DURATION_MS] if any is unknown. */
    fun totalDuration(durations: List<Long>): Long {
        if (durations.isEmpty()) return 0L
        if (durations.any { it == UNKNOWN_DURATION_MS }) return UNKNOWN_DURATION_MS
        return durations.sumOf { it.coerceAtLeast(0L) }
    }

    /** Whole-book position for a (part index, in-part offset). Unknown prior parts count as 0. */
    fun wholeBookPosition(durations: List<Long>, partIndex: Int, offsetMs: Long): Long {
        if (durations.isEmpty()) return 0L
        val idx = partIndex.coerceIn(0, durations.lastIndex)
        val prior = durations.take(idx).sumOf { it.coerceAtLeast(0L) }
        return prior + offsetMs.coerceAtLeast(0L)
    }

    /** Index of the part containing [positionMs]. Clamped to `0..lastIndex`. */
    fun partIndexForPosition(durations: List<Long>, positionMs: Long): Int {
        if (durations.isEmpty()) return 0
        var remaining = positionMs.coerceAtLeast(0L)
        for (i in 0 until durations.lastIndex) {
            if (durations[i] == UNKNOWN_DURATION_MS) return i
            val d = durations[i].coerceAtLeast(0L)
            if (remaining < d) return i
            remaining -= d
        }
        return durations.lastIndex
    }

    /** In-part offset for [positionMs], clamped to the containing part's duration when known. */
    fun offsetInPart(durations: List<Long>, positionMs: Long): Long {
        if (durations.isEmpty()) return 0L
        val idx = partIndexForPosition(durations, positionMs)
        val prior = durations.take(idx).sumOf { it.coerceAtLeast(0L) }
        val offset = positionMs.coerceAtLeast(0L) - prior
        val partDuration = durations[idx]
        return if (partDuration == UNKNOWN_DURATION_MS) {
            offset.coerceAtLeast(0L)
        } else {
            offset.coerceIn(0L, partDuration.coerceAtLeast(0L))
        }
    }
}
