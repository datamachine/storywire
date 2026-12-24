package app.storywire.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the same local content URI and Media3 source boundary used by imported books. */
@RunWith(AndroidJUnit4::class)
class LocalPlaybackInstrumentationTest {

    @Test
    fun completedDownloadKeepsPartPositionSpeedAndTransport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = File(context.cacheDir, "original.wav").apply {
            writeBytes(wavPcm(durationMs = 8_000L, frequencyHz = 440))
        }
        val downloaded = File(context.cacheDir, "verified.wav")
        original.copyTo(downloaded, overwrite = true)
        fun items(file: File) = (1..2).map { index ->
            val extras = android.os.Bundle().apply { putString("app.storywire.playback.catalog_book_id", "server-a/book") }
            val metadata = androidx.media3.common.MediaMetadata.Builder().setExtras(extras).build()
            MediaItem.Builder().setMediaId("part-$index").setMediaMetadata(metadata).setUri(Uri.fromFile(file)).build()
        }
        var player: ExoPlayer? = null
        try {
            runOnMain {
                val active = ExoPlayer.Builder(context).build()
                player = active
                active.setMediaItems(items(original), 1, 1_200L)
                active.setPlaybackSpeed(1.5f)
                active.prepare()
                assertTrue(!active.switchToVerifiedParts("server-b/book", items(downloaded)))
                assertTrue(!active.switchToVerifiedParts("server-a/book", items(downloaded).reversed()))
                assertTrue(active.switchToVerifiedParts("server-a/book", items(downloaded)))
                assertEquals(false, active.playWhenReady)
                assertEquals(1, active.currentMediaItemIndex)
                assertEquals(1_200L, active.currentPosition)
                assertEquals(1.5f, active.playbackParameters.speed)
                assertEquals(Uri.fromFile(downloaded), active.currentMediaItem?.localConfiguration?.uri)
                active.play()
            }
            assertTrue(waitForPosition(player, 1_500L, 5_000L))
            var before = 0L
            runOnMain {
                val active = requireNotNull(player)
                before = active.currentPosition
                assertTrue(active.switchToVerifiedParts("server-a/book", items(original)))
                assertEquals(true, active.playWhenReady)
                assertEquals(1, active.currentMediaItemIndex)
                assertTrue(kotlin.math.abs(before - active.currentPosition) < 100L)
            }
            assertTrue(waitForPosition(player, before + 300L, 5_000L))
        } finally {
            runOnMain { player?.release() }
            original.delete()
            downloaded.delete()
        }
    }

    @Test
    fun localContentPlaylistDecodesAdvancesAndTransitions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = File(context.cacheDir, "local-playback-first.wav").apply {
            writeBytes(wavPcm(durationMs = 1_200L, frequencyHz = 440))
        }
        val second = File(context.cacheDir, "local-playback-second.wav").apply {
            writeBytes(wavPcm(durationMs = 1_200L, frequencyHz = 660))
        }
        val firstUri = providerUri(first)
        val secondUri = providerUri(second)
        val ready = CountDownLatch(1)
        val transition = CountDownLatch(1)
        val error = AtomicReference<Throwable?>(null)
        val activeIndex = AtomicInteger(-1)
        var player: ExoPlayer? = null

        try {
            runOnMain {
                val dataSourceFactory = DefaultDataSource.Factory(
                    context,
                    DynamicRemoteDataSourceFactory { null },
                )
                val created = ExoPlayer.Builder(context)
                    .setMediaSourceFactory(
                        DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory),
                    )
                    .setAudioAttributes(AudioAttributes.DEFAULT, false)
                    .setWakeMode(C.WAKE_MODE_NONE)
                    .build()
                created.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) ready.countDown()
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        activeIndex.set(created.currentMediaItemIndex)
                        if (created.currentMediaItemIndex == 1) transition.countDown()
                    }

                    override fun onPlayerError(playbackException: androidx.media3.common.PlaybackException) {
                        error.set(playbackException)
                        ready.countDown()
                        transition.countDown()
                    }
                })
                created.setMediaItems(
                    listOf(MediaItem.fromUri(firstUri), MediaItem.fromUri(secondUri)),
                    0,
                    0L,
                )
                created.prepare()
                created.playWhenReady = true
                player = created
            }

            assertTrue("local content playlist did not become ready", ready.await(5, TimeUnit.SECONDS))
            assertNull("local content playlist failed before decoding", error.get())

            val advanced = waitForPosition(player, minimumMs = 250L, timeoutMs = 3_000L)
            assertTrue("decoded local content did not advance", advanced)
            assertTrue(
                "decoded local playlist did not transition to its second part (active=$activeIndex)",
                transition.await(5, TimeUnit.SECONDS),
            )
            assertEquals(1, activeIndex.get())
            assertNull(error.get())
        } finally {
            player?.let { created -> runOnMain { created.release() } }
            first.delete()
            second.delete()
        }
    }

    private fun waitForPosition(player: ExoPlayer?, minimumMs: Long, timeoutMs: Long): Boolean {
        val created = requireNotNull(player)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            var position = 0L
            runOnMain { position = created.currentPosition }
            if (position >= minimumMs) return true
            Thread.sleep(100L)
        }
        return false
    }

    private fun providerUri(file: File): Uri = Uri.Builder()
        .scheme("content")
        .authority("app.storywire.playback.test.provider")
        .appendQueryParameter("path", file.absolutePath)
        .build()

    private fun runOnMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }

    private fun wavPcm(durationMs: Long, frequencyHz: Int): ByteArray {
        val sampleRate = 8_000
        val channels = 1
        val bitsPerSample = 16
        val sampleCount = (sampleRate * durationMs / 1_000L).toInt()
        val pcm = ByteArrayOutputStream(sampleCount * 2)
        for (sample in 0 until sampleCount) {
            val phase = 2.0 * Math.PI * frequencyHz * sample / sampleRate
            val value = (Math.sin(phase) * Short.MAX_VALUE * 0.15).toInt().toShort()
            pcm.write(value.toInt() and 0xff)
            pcm.write((value.toInt() ushr 8) and 0xff)
        }
        val data = pcm.toByteArray()
        val header = ByteArrayOutputStream(44)
        header.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeLeInt(header, 36 + data.size)
        header.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        writeLeInt(header, 16)
        writeLeShort(header, 1)
        writeLeShort(header, channels)
        writeLeInt(header, sampleRate)
        writeLeInt(header, sampleRate * channels * bitsPerSample / 8)
        writeLeShort(header, channels * bitsPerSample / 8)
        writeLeShort(header, bitsPerSample)
        header.write("data".toByteArray(Charsets.US_ASCII))
        writeLeInt(header, data.size)
        header.write(data)
        return header.toByteArray()
    }

    private fun writeLeInt(output: ByteArrayOutputStream, value: Int) {
        output.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
    }

    private fun writeLeShort(output: ByteArrayOutputStream, value: Int) {
        output.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array())
    }
}
