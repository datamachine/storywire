package app.storywire.playback

import androidx.media3.common.C
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamRetryPolicyTest {
    @Test
    fun temporaryNetworkErrorsRetryWithBoundedDelayAndAttemptCount() {
        assertEquals(1_000L, streamRetryDelay(IOException(UnknownHostException()), 1))
        assertEquals(5_000L, streamRetryDelay(SocketException(), 6))
        assertEquals(5_000L, streamRetryDelay(SocketTimeoutException(), 10))
        assertEquals(C.TIME_UNSET, streamRetryDelay(SocketTimeoutException(), 11))
    }

    @Test
    fun missingFilesAndUnclassifiedErrorsKeepTheDefaultPolicy() {
        assertNull(streamRetryDelay(FileNotFoundException(), 1))
        assertNull(streamRetryDelay(IOException(), 1))
    }
}
