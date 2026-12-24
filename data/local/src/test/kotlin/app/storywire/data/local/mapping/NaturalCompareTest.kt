package app.storywire.data.local.mapping

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalCompareTest {

    @Test
    fun numericRunsCompareNumerically() {
        val names = listOf("10.mp3", "2.mp3", "11.mp3", "1.mp3")
        val sorted = names.sortedWith(Comparator { a, b -> naturalCompare(a, b) })
        assertEquals(listOf("1.mp3", "2.mp3", "10.mp3", "11.mp3"), sorted)
    }

    @Test
    fun chapterNumbersCompareNumerically() {
        assertLess("Chapter 2", "Chapter 10")
        assertLess("Chapter 10", "Chapter 11")
        assertLess("Chapter 1", "Chapter 2")
    }

    @Test
    fun comparisonIsCaseInsensitive() {
        assertEquals(0, naturalCompare("Track 01.mp3", "track 01.mp3"))
        assertLess("Alpha", "beta")
    }

    @Test
    fun equalStringsCompareEqual() {
        assertEquals(0, naturalCompare("same.mp3", "same.mp3"))
    }

    @Test
    fun prefixOrdering() {
        assertLess("001.mp3", "001b.mp3")
        assertLess("01.mp3", "01.mp3.old")
    }

    private fun assertLess(a: String, b: String) {
        assertEquals(true, naturalCompare(a, b) < 0)
    }
}
