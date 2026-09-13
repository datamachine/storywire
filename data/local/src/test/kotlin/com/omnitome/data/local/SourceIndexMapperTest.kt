package com.omnitome.data.local

import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceIndexMapperTest {
    private val summary = SourceBookSummary(
        ref = SourceBookRef(SourceAccount("conn", "user"), "library", "item"),
        title = "Dune",
        author = "Frank Herbert",
        seriesName = "Dune Chronicles",
        seriesPosition = 1.0,
        tags = listOf("Sci-Fi", "Favorites"),
    )

    @Test
    fun roundTripsAllFields() {
        val entity = SourceIndexMapper.toEntity(summary, indexedAtMs = 42L)

        assertEquals("conn", entity.connectionId)
        assertEquals("user", entity.userId)
        assertEquals("library", entity.libraryId)
        assertEquals("item", entity.itemId)
        assertEquals("dune\u0000frank herbert\u0000dune chronicles\u0000sci-fi\u0000favorites", entity.searchText)
        assertEquals(42L, entity.indexedAtMs)
        assertEquals(summary, SourceIndexMapper.toDomain(entity))
    }
}
