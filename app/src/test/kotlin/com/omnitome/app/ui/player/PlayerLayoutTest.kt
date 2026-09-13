package com.omnitome.app.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLayoutTest {
    @Test
    fun usesHorizontalCompositionForShortLandscapeWindows() {
        assertTrue(useCompactHorizontalPlayerLayout(widthDp = 640f, heightDp = 360f))
        assertFalse(useCompactHorizontalPlayerLayout(widthDp = 412f, heightDp = 915f))
    }
}
