package app.storywire.data.local.db

import org.junit.Assert.assertEquals
import org.junit.Test

class IndexTagsCodecTest {
    @Test
    fun roundTripsTags() {
        val tags = listOf("Sci-Fi", "Favorites")

        assertEquals(tags, IndexTagsCodec.decode(IndexTagsCodec.encode(tags)))
    }

    @Test
    fun encodesEmptyAsEmpty() {
        assertEquals("", IndexTagsCodec.encode(emptyList()))
        assertEquals(emptyList<String>(), IndexTagsCodec.decode(""))
    }
}
