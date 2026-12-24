package app.storywire.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothResumeTest {
    @Test
    fun resumeRequiresTheSameKnownRouteAndBookWithinFiveMinutes() {
        val route = DisconnectedRoute("headphones", "server-a/book", 1_000L)
        assertTrue(route.matches("headphones", "server-a/book", 301_000L))
        assertFalse(route.matches("headphones", "server-a/book", 301_001L))
        assertFalse(route.matches("headphones", "server-b/book", 2_000L))
        assertFalse(route.matches(null, "server-a/book", 2_000L))
        assertFalse(route.matches("car", "server-a/book", 2_000L))
    }
}
