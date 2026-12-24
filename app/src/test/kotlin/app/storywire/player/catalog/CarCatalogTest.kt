package app.storywire.player.catalog

import app.storywire.data.local.DeviceTitle
import app.storywire.data.local.db.ListeningState
import org.junit.Assert.assertEquals
import org.junit.Test

class CarCatalogTest {
    @Test
    fun equalTitlesRemainDistinctAndQueueAndSeriesUseTheirOwnOrder() {
        fun row(id: String, order: Double, queued: Int, offline: Boolean) = ListeningBook(
            item = LibraryTitle.Device(DeviceTitle(id, "Title", "Author", "Series", order, null)),
            state = ListeningState(id, 1L, 10L, isComplete = false, started = true, downloaded = offline),
            queued = queued,
            favorite = offline,
        )
        val catalog = carCatalog(listOf(row("a/item", 2.0, 0, true), row("b/item", 1.0, 1, false)))
        fun ids(folder: String) = catalog.getValue(folder).map { it.id }
        assertEquals(listOf("book/a/item", "book/b/item"), ids("queue"))
        assertEquals(listOf("book/b/item", "book/a/item"), ids("series/Series"))
        assertEquals(listOf("book/a/item"), ids("offline"))
        assertEquals(ids("offline"), ids("favorites"))
        assertEquals(2, ids("continue").size)
    }
}
