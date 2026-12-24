package app.storywire.player.catalog

import app.storywire.data.local.IndexedSourceBook
import app.storywire.data.local.db.ListeningEvent
import app.storywire.data.local.db.ListeningState
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import org.junit.Assert.*
import org.junit.Test

class PersonalLibraryTest {
    private fun row(n: Int, percent: Int = 0, server: String = "home"): ListeningBook {
        val ref = SourceBookRef(SourceAccount(server, "listener"), "lib", n.toString())
        val summary = SourceBookSummary(ref, "Volume $n", "Author", "Saga", n.toDouble(),
            narrators = listOf("Alice"), durationMs = 36000000L)
        val item = LibraryTitle.Remote(IndexedSourceBook(summary, server, "Library"))
        return ListeningBook(item, ListeningState(item.id, if (percent > 0) 1 else null, 36000000L,
            percent == 100, percent > 0, true, positionMs = percent * 360000L))
    }

    @Test fun automaticSeriesUsesSourceIdentityThresholdAndFractionalNumbers() {
        val second = row(2).copy(profile = BookProfile(number = 1.5))
        val other = row(2, server = "other")
        fun next(percent: Int, enabled: Boolean) = automaticBooks(
            listOf(row(1, percent), other, row(3), second), emptyList(), row(1).item.id, QueuePolicy(series = enabled),
        )
        assertTrue(next(79, true).isEmpty())
        assertTrue(next(80, false).isEmpty())
        assertEquals(listOf(second), next(80, true))
        assertEquals(listOf(2), possibleGaps(listOf(row(1), second, row(3))))
    }

    @Test fun queueSkipsArchivedAndCompletedAndNeverWraps() {
        val all = listOf(row(1), row(2).copy(profile = BookProfile(hidden = true)), row(3, 100),
            row(4).copy(profile = BookProfile(abandoned = true)), row(5))
        val order = all.map { it.item.id }
        assertEquals(listOf(all.last()), queueAfter(all, order, order.first()))
        assertTrue(queueAfter(all, order, order.last()).isEmpty())
        assertEquals(listOf(all.first()), automaticBooks(all, order, null, QueuePolicy(count = 1)))
        assertEquals(listOf(all[1]), shelfBooks(all, BookView.HIDDEN))
        assertEquals(listOf(all[3]), shelfBooks(all, BookView.ABANDONED))
    }

    @Test fun smartShelfRequiresEveryRule() {
        val shelf = SmartShelf("Resume", Selection.PLAYING, offline = true, narrator = "ali",
            leftHours = 4, minPercent = 70, maxPercent = 99, dormantDays = 60)
        val now = 60 * 86400000L + 1
        assertTrue(shelf.accepts(row(1, 70), now, false))
        assertFalse(shelf.accepts(row(1, 70), now - 1, false))
        assertFalse(shelf.accepts(row(1, 69), now, false))
        assertFalse(shelf.accepts(row(1, 100), now, false))
    }

    @Test fun insightsClipIntervalsExcludeJumpsAndCountReplayedAudio() {
        fun event(at: Long, kind: String, from: Long, to: Long = from, session: String = "a") =
            ListeningEvent(session, null, "r", "Book", "Author", at, kind, from, to, "COMPLETED")
        val result = summarize(listOf(
            event(0, "START", 0), event(10, "SEEK", 20, 90), event(15, "PAUSE", 95),
            event(50, "RESUME", 95), event(52, "SEEK", 97, 90), event(62, "COMPLETE", 100),
            event(80, "START", 0, session = "b"), event(130, "COMPLETE", 100, session = "b"),
        ), emptyList(), 5)
        assertEquals(72L, result.elapsed)
        assertEquals(127L, result.covered)
        assertEquals(2, result.completions.size)
        assertEquals(listOf("Author"), result.authors)
    }

    @Test fun notebookHidesSpoilersAndSeparatesSources() {
        val first = StoryNote("a", "Name", "Details", 500)
        val later = first.copy(id = "b", positionMs = 1000)
        val notes = listOf(first, later)
        assertEquals(listOf(first), notes.atPosition(500, false))
        assertEquals(listOf(later, first), notes.atPosition(500, true))
        val profile = BookProfile(notes = notes)
        val start = row(1, 100).copy(profile = profile)
        val current = row(3)
        val books = listOf(start, current, row(1, 100, "other").copy(profile = profile),
            row(2, 99).copy(profile = profile), row(4, 100).copy(profile = profile))
        assertEquals(listOf(start), earlierVolumes(books, current.item.id))
    }

    @Test fun groupedEditionsKeepIndependentProgressAcrossServers() {
        val a = row(1, 40).copy(profile = BookProfile(editionGroup = "Novel"))
        val b = row(1, 75, "other").copy(profile = BookProfile(editionGroup = "novel"))
        val copies = browse(listOf(a, b, row(2)), app.storywire.model.source.RemoteBrowseFilter.All,
            BookView.EDITIONS, "Novel", "", Selection.ALL, Order.DEFAULT).titles
        assertEquals(mapOf(a.item.id to 40, b.item.id to 75), copies.associate { it.item.id to it.percent })
    }
}
