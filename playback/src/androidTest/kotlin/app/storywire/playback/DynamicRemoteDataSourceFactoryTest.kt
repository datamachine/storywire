package app.storywire.playback

import android.net.Uri
import android.content.Context
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.model.source.SourceBookRef
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DynamicRemoteDataSourceFactoryTest {

    @Test
    fun factoryCreationWithoutResolverDoesNotThrow() {
        val defaultFactory = DefaultDataSource.Factory(
            ApplicationProvider.getApplicationContext(),
            DynamicRemoteDataSourceFactory { null },
        )

        assertNotNull(defaultFactory.createDataSource())
    }

    @Test
    fun unconfiguredRemoteUriFailsOnlyWhenOpened() {
        val dataSource = DynamicRemoteDataSourceFactory { null }.createDataSource()

        val failure = runCatching {
            dataSource.open(DataSpec(Uri.parse("https://remote.invalid/audio.mp3")))
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals("Remote playback is not configured", requireNotNull(failure).message)
    }

    @Test
    fun currentSessionDataSourceFactoryIsSelected() {
        val delegate = RecordingDataSource()

        val dataSource = DynamicRemoteDataSourceFactory { DataSource.Factory { delegate } }.createDataSource()

        assertSame(delegate, dataSource)
    }

    @Test
    fun eachPreparedPlaylistUsesItsOwnSessionFactory() {
        val firstDataSource = RecordingDataSource()
        val secondDataSource = RecordingDataSource()
        var currentFactory: DataSource.Factory? = DataSource.Factory { firstDataSource }
        val factory = DynamicRemoteDataSourceFactory { currentFactory }

        assertSame(firstDataSource, factory.createDataSource())
        currentFactory = DataSource.Factory { secondDataSource }
        assertSame(secondDataSource, factory.createDataSource())
    }

    @Test
    fun currentSessionFactoryFailureIsPreserved() {
        val expected = IOException("resolver factory failed")

        val failure = runCatching {
            DynamicRemoteDataSourceFactory { DataSource.Factory { throw expected } }.createDataSource()
        }.exceptionOrNull()

        assertSame(expected, failure)
    }

    @Test
    fun localContentUriIsOpenedByDefaultDataSourceWithoutRemoteResolver() {
        val source = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "local-audio.bin")
        source.writeBytes(byteArrayOf(1, 2, 3, 4))
        val uri = Uri.Builder()
            .scheme("content")
            .authority("app.storywire.playback.test.provider")
            .appendQueryParameter("path", source.absolutePath)
            .build()
        val dataSource = DefaultDataSource.Factory(
            ApplicationProvider.getApplicationContext(),
            DynamicRemoteDataSourceFactory { null },
        ).createDataSource()

        try {
            assertEquals(4L, dataSource.open(DataSpec(uri)))
            val buffer = ByteArray(4)
            assertEquals(4, dataSource.read(buffer, 0, buffer.size))
            assertEquals(byteArrayOf(1, 2, 3, 4).toList(), buffer.toList())
        } finally {
            dataSource.close()
            source.delete()
        }
    }

    @Test
    fun localContentUriDoesNotOpenConfiguredRemoteDataSource() {
        val source = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "local-audio-configured.bin")
        source.writeBytes(byteArrayOf(5, 6, 7))
        val uri = Uri.Builder()
            .scheme("content")
            .authority("app.storywire.playback.test.provider")
            .appendQueryParameter("path", source.absolutePath)
            .build()
        val remoteDataSource = RecordingDataSource()
        val dataSource = DefaultDataSource.Factory(
            ApplicationProvider.getApplicationContext(),
            DynamicRemoteDataSourceFactory { DataSource.Factory { remoteDataSource } },
        ).createDataSource()

        try {
            assertEquals(3L, dataSource.open(DataSpec(uri)))
            assertEquals(0, remoteDataSource.openCount)
        } finally {
            dataSource.close()
            source.delete()
        }
    }

    private class RecordingDataSource : DataSource {
        var openCount = 0

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            openCount += 1
            return 0L
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1

        override fun getUri(): Uri? = null

        override fun close() = Unit
    }

}
