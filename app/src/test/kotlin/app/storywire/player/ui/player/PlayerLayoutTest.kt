package app.storywire.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLayoutTest {
    @Test
    fun usesHorizontalCompositionForShortLandscapeWindows() {
        assertTrue(useCompactHorizontalPlayerLayout(widthDp = 640f, heightDp = 360f))
        assertFalse(useCompactHorizontalPlayerLayout(widthDp = 412f, heightDp = 915f))
    }

    @Test
    fun finishTimesFitPhoneWidthAndStackWithLargeTextOrNarrowWindows() {
        assertTrue(fitsFinishColumn(312f, 1f))
        assertFalse(fitsFinishColumn(312f, 1.3f))
        assertFalse(fitsFinishColumn(260f, 1f))
    }

    @Test
    fun chapterSheetStartsAtCurrentEntryAndClampsToAvailableEntries() {
        assertEquals(0, chapterSheetInitialIndex(false, null, 0, 12))
        assertEquals(5, chapterSheetInitialIndex(false, 5, 0, 12))
        assertEquals(11, chapterSheetInitialIndex(false, 20, 0, 12))
        assertEquals(3, chapterSheetInitialIndex(true, null, 3, 12))
        assertEquals(0, chapterSheetInitialIndex(true, null, 3, 0))
    }
}
