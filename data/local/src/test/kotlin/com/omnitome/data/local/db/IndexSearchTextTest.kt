package com.omnitome.data.local.db

import org.junit.Assert.assertEquals
import org.junit.Test

class IndexSearchTextTest {
    @Test
    fun lowercasesAndConcatenatesApprovedFields() {
        val text = IndexSearchText.build(
            title = "Dune",
            author = "Frank Herbert",
            seriesName = "Dune Chronicles",
            tags = listOf("Sci-Fi", "Favorites"),
        )

        assertEquals("dune\u0000frank herbert\u0000dune chronicles\u0000sci-fi\u0000favorites", text)
    }

    @Test
    fun omitsAbsentOptionalFields() {
        val text = IndexSearchText.build(title = "Dune", author = null, seriesName = null, tags = emptyList())

        assertEquals("dune", text)
    }

    @Test
    fun escapesLikeWildcardsInQueries() {
        assertEquals("%100\\%\\_done%", IndexSearchText.likePattern("100%_done"))
    }
}
