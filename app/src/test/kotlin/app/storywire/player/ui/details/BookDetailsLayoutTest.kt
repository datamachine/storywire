package app.storywire.player.ui.details

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookDetailsLayoutTest {
    @Test
    fun usesSideBySideIdentityOnWideWindows() {
        assertTrue(useWideBookDetailsLayout(800f))
        assertFalse(useWideBookDetailsLayout(599f))
    }
}
