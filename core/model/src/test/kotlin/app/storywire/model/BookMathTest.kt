package app.storywire.model

import org.junit.Assert.assertEquals
import org.junit.Test

class BookMathTest {

    // --- total duration ---

    @Test
    fun singlePartDuration() {
        assertEquals(1000L, BookMath.totalDuration(listOf(1000L)))
    }

    @Test
    fun multiPartTotalDuration() {
        assertEquals(3500L, BookMath.totalDuration(listOf(1000L, 2000L, 500L)))
    }

    @Test
    fun unknownDurationMakesTotalUnknown() {
        assertEquals(BookMath.UNKNOWN_DURATION_MS, BookMath.totalDuration(listOf(1000L, -1L)))
    }

    @Test
    fun emptyBookHasZeroDuration() {
        assertEquals(0L, BookMath.totalDuration(emptyList()))
    }

    // --- whole-book position ---

    @Test
    fun wholeBookPositionInFirstPart() {
        assertEquals(500L, BookMath.wholeBookPosition(listOf(1000L, 2000L, 500L), 0, 500L))
    }

    @Test
    fun wholeBookPositionInMiddlePart() {
        assertEquals(2000L, BookMath.wholeBookPosition(listOf(1000L, 2000L, 500L), 1, 1000L))
    }

    @Test
    fun wholeBookPositionInLastPart() {
        assertEquals(3500L, BookMath.wholeBookPosition(listOf(1000L, 2000L, 500L), 2, 500L))
    }

    // --- seek ---

    @Test
    fun seekIntoFirstPart() {
        assertEquals(0, BookMath.partIndexForPosition(listOf(1000L, 2000L, 500L), 500L))
        assertEquals(500L, BookMath.offsetInPart(listOf(1000L, 2000L, 500L), 500L))
    }

    @Test
    fun seekExactlyToPartBoundary() {
        // position 1000 == end of part 0 == start of part 1
        assertEquals(1, BookMath.partIndexForPosition(listOf(1000L, 2000L, 500L), 1000L))
        assertEquals(0L, BookMath.offsetInPart(listOf(1000L, 2000L, 500L), 1000L))
    }

    @Test
    fun seekIntoMiddlePart() {
        assertEquals(1, BookMath.partIndexForPosition(listOf(1000L, 2000L, 500L), 1500L))
        assertEquals(500L, BookMath.offsetInPart(listOf(1000L, 2000L, 500L), 1500L))
    }

    @Test
    fun seekIntoFinalPart() {
        assertEquals(2, BookMath.partIndexForPosition(listOf(1000L, 2000L, 500L), 3200L))
        assertEquals(200L, BookMath.offsetInPart(listOf(1000L, 2000L, 500L), 3200L))
    }

    @Test
    fun seekToEnd() {
        assertEquals(2, BookMath.partIndexForPosition(listOf(1000L, 2000L, 500L), 3500L))
        assertEquals(500L, BookMath.offsetInPart(listOf(1000L, 2000L, 500L), 3500L))
    }

    @Test
    fun seekBeyondEndClampsToFinalOffset() {
        assertEquals(2, BookMath.partIndexForPosition(listOf(1000L, 2000L, 500L), 999_999L))
        assertEquals(500L, BookMath.offsetInPart(listOf(1000L, 2000L, 500L), 999_999L))
    }

    @Test
    fun seekNegativeClampsToStart() {
        assertEquals(0, BookMath.partIndexForPosition(listOf(1000L, 2000L, 500L), -100L))
        assertEquals(0L, BookMath.offsetInPart(listOf(1000L, 2000L, 500L), -100L))
    }

    // --- zero-duration edge cases ---

    @Test
    fun zeroDurationPartContributesNothingToTotal() {
        assertEquals(1500L, BookMath.totalDuration(listOf(0L, 500L, 1000L)))
    }

    @Test
    fun zeroDurationFirstPartIsSkippedForSeek() {
        // A zero-length leading part has no span; position 0 falls into the first real part.
        assertEquals(1, BookMath.partIndexForPosition(listOf(0L, 500L, 1000L), 0L))
        assertEquals(0L, BookMath.offsetInPart(listOf(0L, 500L, 1000L), 0L))
    }

    @Test
    fun allZeroDurationPartsDoNotCrash() {
        assertEquals(0L, BookMath.totalDuration(listOf(0L, 0L)))
        assertEquals(1, BookMath.partIndexForPosition(listOf(0L, 0L), 0L))
        assertEquals(0L, BookMath.offsetInPart(listOf(0L, 0L), 0L))
    }

    // --- unknown-duration behavior ---

    @Test
    fun unknownDurationPartIsPreservedForSeek() {
        assertEquals(0, BookMath.partIndexForPosition(listOf(-1L, 1000L), 0L))
        assertEquals(0, BookMath.partIndexForPosition(listOf(-1L, 1000L), 500L))
        assertEquals(500L, BookMath.offsetInPart(listOf(-1L, 1000L), 500L))
    }

    @Test
    fun unknownPriorPartCountsAsZeroInPosition() {
        assertEquals(500L, BookMath.wholeBookPosition(listOf(-1L, 1000L), 1, 500L))
    }

    // --- empty input ---

    @Test
    fun emptyInputsAreSafe() {
        assertEquals(0L, BookMath.totalDuration(emptyList()))
        assertEquals(0, BookMath.partIndexForPosition(emptyList(), 100L))
        assertEquals(0L, BookMath.offsetInPart(emptyList(), 100L))
        assertEquals(0L, BookMath.wholeBookPosition(emptyList(), 0, 100L))
    }
}
