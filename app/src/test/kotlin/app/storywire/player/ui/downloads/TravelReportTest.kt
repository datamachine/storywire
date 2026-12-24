package app.storywire.player.ui.downloads

import org.junit.Assert.*
import org.junit.Test

class TravelReportTest {
    @Test fun incompleteAudioNeverCountsTowardsTimeOrStorage() {
        val ready = TravelCheck("Ready", null, 3600000, 900, chapters = 5, cover = true)
        val damaged = TravelCheck("Broken", "Missing part 2", 7200000, 500)
        val unknown = TravelCheck("Unknown", null, -1, 5)
        val report = travelReport(listOf(ready, damaged, unknown))
        assertTrue(report.contains("2 of 3 verified"))
        assertTrue(report.contains("1h audio · 905 B"))
        assertTrue(report.contains("1 unknown"))
        assertTrue(ready.summary().contains("5 chapters"))
        assertTrue(unknown.summary().contains("No offline cover"))
        assertEquals("Missing part 2", damaged.summary())
    }
}
