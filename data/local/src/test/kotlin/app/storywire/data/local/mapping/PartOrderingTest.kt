package app.storywire.data.local.mapping

import org.junit.Assert.assertEquals
import org.junit.Test

class PartOrderingTest {

    private fun seed(
        index: Int,
        name: String,
        track: Int? = null,
        disc: Int? = null,
    ) = PartSeed(index, name, null, null, null, track, disc, 1000L)

    @Test
    fun trackAndDiscNumbersSortCorrectly() {
        val seeds = listOf(
            seed(0, "z.mp3", track = 3, disc = 1),
            seed(1, "a.mp3", track = 1, disc = 1),
            seed(2, "m.mp3", track = 2, disc = 1),
            seed(3, "q.mp3", track = 1, disc = 2),
        )
        val ordered = PartOrdering.order(seeds)
        assertEquals(listOf(1, 2, 0, 3), ordered.map { it.sourceIndex })
    }

    @Test
    fun missingTrackNumbersFallBackToNaturalFilenameOrder() {
        val seeds = listOf(
            seed(0, "10.mp3", track = null),
            seed(1, "2.mp3", track = 1),
            seed(2, "1.mp3", track = null),
        )
        // Not all tracked -> filename order, not track order.
        val ordered = PartOrdering.order(seeds)
        assertEquals(listOf("1.mp3", "2.mp3", "10.mp3"), ordered.map { it.displayName })
    }

    @Test
    fun singleSeedIsUnchanged() {
        val seeds = listOf(seed(4, "only.m4b", track = 9))
        assertEquals(seeds, PartOrdering.order(seeds))
    }

    @Test
    fun emptyListIsUnchanged() {
        assertEquals(emptyList<PartSeed>(), PartOrdering.order(emptyList()))
    }
}
