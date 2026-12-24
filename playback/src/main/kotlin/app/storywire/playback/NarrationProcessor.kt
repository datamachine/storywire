package app.storywire.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import app.storywire.model.ListeningAudio
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

@UnstableApi
internal class NarrationRenderers(context: Context) : DefaultRenderersFactory(context) {
    @Volatile var settings = ListeningAudio()

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParameters: Boolean,
    ): AudioSink {
        // Media3 tracks skipped frames in the playback clock. Preserve short pauses
        // and use a low threshold to avoid treating quiet voices as silence.
        val chain = DefaultAudioSink.DefaultAudioProcessorChain(
            arrayOf(NarrationProcessor { settings }),
            narrationSilenceProcessor(),
            SonicAudioProcessor(),
        )
        return DefaultAudioSink.Builder(context).setAudioProcessorChain(chain).build()
    }
}

@UnstableApi
internal class NarrationProcessor(private val settings: () -> ListeningAudio) : BaseAudioProcessor() {
    private lateinit var mixer: NarrationMixer

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount in 1..2) {
            inputAudioFormat
        } else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        mixer = NarrationMixer(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        mixer.process(inputBuffer, replaceOutputBuffer(inputBuffer.remaining()), settings()).flip()
    }
}

/** One output frame per input frame. The linked peak envelope preserves stereo balance. */
internal class NarrationMixer(rate: Int, private val channels: Int) {
    private val low = FloatArray(2)
    private val frame = FloatArray(2)
    private val smoothing = (1 - exp(-2 * Math.PI * 1200 / rate)).toFloat()
    private val release = exp(-1.0 / (0.25 * rate)).toFloat()
    private var peak = 0f
    private var previous: ListeningAudio? = null

    fun process(input: ByteBuffer, output: ByteBuffer, settings: ListeningAudio): ByteBuffer {
        if (settings != previous) {
            low.fill(0f)
            peak = 0f
            previous = settings
        }
        if (!settings.mono && !settings.clarity && !settings.evenVolume && settings.gainDb == 0) {
            return output.put(input)
        }
        val gain = 10.0.pow(settings.gainDb / 20.0).toFloat()
        while (input.hasRemaining()) {
            for (c in 0 until channels) frame[c] = input.short.toFloat()
            if (settings.mono && channels == 2) {
                frame[0] = (frame[0] + frame[1]) * 0.5f
                frame[1] = frame[0]
            }
            peak *= release
            for (c in 0 until channels) {
                if (settings.clarity) {
                    low[c] += smoothing * (frame[c] - low[c])
                    frame[c] += 0.4f * (frame[c] - low[c])
                }
                peak = maxOf(peak, abs(frame[c]))
            }
            // Up to 6 dB of make-up gain, with a 2:1 slope above a quarter scale.
            val level = if (settings.evenVolume) 2f / kotlin.math.sqrt(maxOf(1f, peak / 8192f)) else 1f
            for (c in 0 until channels) {
                val value = frame[c] * gain * level
                val excess = abs(value) - 28000f
                val limited = if (excess > 0 && (gain > 1 || settings.evenVolume || settings.clarity)) {
                    kotlin.math.sign(value) * (28000f + 4767f * excess / (4767f + excess))
                } else value
                output.putShort(limited.roundToInt().coerceIn(-32768, 32767).toShort())
            }
        }
        return output
    }
}

@UnstableApi
// Media3 1.11 sizes the detection buffer in bytes from a frame count. Allow
// four bytes per stereo frame to preserve at least 600 ms on both layouts.
internal fun narrationSilenceProcessor() =
    SilenceSkippingAudioProcessor(2_400_000L, 0.5f, 3_000_000L, 100, 64)
