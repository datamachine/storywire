package app.storywire.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

@UnstableApi
class NarrationProcessorTest {
    private fun skippedFrames(durationMs: Int, amplitude: Short, channels: Int = 1): Long {
        val processor = narrationSilenceProcessor()
        processor.setEnabled(true)
        processor.configure(AudioProcessor.AudioFormat(16000, channels, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val frames = 16 * durationMs
        val input = ByteBuffer.allocateDirect((frames + 3200) * 2 * channels).order(ByteOrder.nativeOrder())
        repeat(1600 * channels) { input.putShort(4000) }
        repeat(frames * channels) { input.putShort(amplitude) }
        repeat(1600 * channels) { input.putShort(4000) }
        input.flip()
        var output = 0
        while (input.hasRemaining()) {
            val start = input.position()
            processor.queueInput(input)
            val bytes = processor.output.remaining()
            assertTrue(input.position() > start || bytes > 0)
            output += bytes / (2 * channels)
        }
        processor.queueEndOfStream()
        output += processor.output.remaining() / (2 * channels)
        assertEquals((frames + 3200).toLong(), processor.skippedFrames + output)
        return processor.skippedFrames
    }

    @Test fun emptyPipelineInputProducesNoOutput() {
        val processor = NarrationProcessor { app.storywire.model.ListeningAudio() }
        processor.configure(AudioProcessor.AudioFormat(16000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertFalse(processor.output.hasRemaining())
    }

    @Test fun shortPauseAndQuietPassageSurvive() {
        assertEquals(0L, skippedFrames(450, 0))
        assertEquals(0L, skippedFrames(550, 0, 2))
        assertEquals(0L, skippedFrames(3000, 110))
    }

    @Test fun longSilenceIsShortenedButNotEliminated() {
        assertTrue(skippedFrames(3000, 0) in 1L..40000L)
        assertTrue(skippedFrames(3000, 0, 2) in 1L..40000L)
    }
}
