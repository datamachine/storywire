@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import android.net.Uri
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectPlaySourceTest {
    @Test
    fun runningReadAndLaterSeeksUseLocalBytesWithoutReopeningNetwork() {
        val route = Uri.parse("https://example.invalid/part")
        var opens = 0
        val factory = DirectPlaySource {
            opens++
            ByteArrayDataSource("0123456789".toByteArray())
        }
        val file = File.createTempFile("verified", ".audio", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        val source = factory.createDataSource()
        try {
            file.writeText("ABCDEFGHIJ")
            val output = ByteArray(6)
            val request = DataSpec.Builder().setUri(route).setPosition(2L).setLength(6L).build()
            source.open(request)
            assertEquals(2, source.read(output, 0, 2))
            assertFalse(factory.publish(listOf(route, route), listOf(Uri.fromFile(file), Uri.fromFile(file))))
            assertTrue(factory.publish(listOf(route), listOf(Uri.fromFile(file))))
            assertEquals(4, source.read(output, 2, 4))
            assertEquals("23EFGH", String(output))
            assertEquals(-1, source.read(output, 0, 1))
            source.close()
            source.open(request)
            assertEquals(6, source.read(output, 0, 6))
            assertEquals("CDEFGH", String(output))
            assertEquals(1, opens)
        } finally {
            source.close()
            file.delete()
        }
    }
}
