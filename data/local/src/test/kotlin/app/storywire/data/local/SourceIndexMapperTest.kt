package app.storywire.data.local

import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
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
        assertEquals("dune\u001ffrank herbert\u001fdune chronicles\u001fsci-fi\u001ffavorites", entity.searchText)
        assertEquals(42L, entity.indexedAtMs)
        assertEquals(summary, SourceIndexMapper.toDomain(entity))
    }
}
