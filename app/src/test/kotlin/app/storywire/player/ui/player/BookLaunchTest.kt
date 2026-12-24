package app.storywire.player.ui.player

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class BookLaunchTest {
    @Test
    fun rapidTapsOnlyLaunchOnce() = runTest {
        val request = BookLaunch(this)
        var calls = 0
        repeat(3) { request.start { calls++ } }
        assertEquals(LaunchStatus.OPENING, request.state.value)
        yield()
        assertEquals(1, calls)
        assertEquals(LaunchStatus.READY, request.state.value)
    }

    @Test
    fun failureAllowsRetryWithoutOpeningPlayer() = runTest {
        val request = BookLaunch(this)
        request.start { error("Unavailable") }
        yield()
        assertEquals(LaunchStatus.FAILED, request.state.value)
        request.dismiss()
        request.start {}
        yield()
        assertEquals(LaunchStatus.READY, request.state.value)
    }

    @Test
    fun immediateCancelDoesNotLeaveOpeningDialogStuck() = runTest {
        val request = BookLaunch(this)
        request.start { error("Should not start") }
        request.cancel()
        yield()
        assertEquals(LaunchStatus.IDLE, request.state.value)
    }

    @Test
    fun cancelledLoadDoesNotOpenPlayer() = runTest {
        val request = BookLaunch(this)
        request.start { awaitCancellation() }
        yield()
        request.cancel()
        yield()
        assertEquals(LaunchStatus.IDLE, request.state.value)
    }
}
