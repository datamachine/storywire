package app.storywire.playback

import app.storywire.model.ListeningAudio
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class NarrationMixerTest {
    private fun render(audio: ListeningAudio, vararg samples: Short): ShortArray {
        val input = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(samples)
        val output = ByteBuffer.allocate(input.capacity()).order(ByteOrder.nativeOrder())
        NarrationMixer(48000, 2).process(input, output, audio)
        assertEquals(input.capacity(), output.position())
        output.rewind()
        return ShortArray(samples.size) { output.short }
    }

    @Test fun originalIsBitExactIncludingQuietSamples() {
        val samples = shortArrayOf(-32768, 32767, 1, -1, 0, 2)
        assertArrayEquals(samples, render(ListeningAudio(), *samples))
    }

    @Test fun monoKeepsBothChannelsAndAveragesBeforeGain() {
        assertArrayEquals(shortArrayOf(500, 500, 0, 0),
            render(ListeningAudio(mono = true), 0, 1000, 12000, -12000))
    }

    @Test fun compressionLiftsQuietSpeechAndPreventsOverflow() {
        val samples = render(ListeningAudio(evenVolume = true, gainDb = 6), 90, -90, 32767, -32768)
        assertTrue(samples[0] > 90 && samples[1] < -90)
        assertTrue(samples[2] in 28000..32767 && samples[3] in -32767..-28000)
    }
}
