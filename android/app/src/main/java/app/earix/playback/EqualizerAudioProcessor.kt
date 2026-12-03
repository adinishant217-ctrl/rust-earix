package app.earix.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Ten-band peaking equalizer as a Media3 [AudioProcessor].
 *
 * The bands are Robert Bristow-Johnson's peaking-EQ biquads — the same formulas
 * the reference app's processor uses — run in-app rather than through
 * `android.media.audiofx.Equalizer`. That choice is deliberate: the platform
 * equalizer's band count, centres and response are up to the device's audio HAL,
 * so a saved curve would not sound the same on a different phone, and it cannot
 * be attached to the audio session reliably across format changes.
 *
 * The processor follows the chain's rules:
 *  - the curve is read from a supplier on every buffer, so a band moved while
 *    music plays is audible immediately and no player rebuild is needed;
 *  - filter history is kept across curve changes, so adjustments do not click;
 *  - only 16-bit PCM is accepted, matching what the sources decode to; other
 *    encodings put the processor in the inactive state instead of corrupting
 *    audio.
 */
@UnstableApi
class EqualizerAudioProcessor(
    private val curve: () -> EqualizerCurve,
) : BaseAudioProcessor() {
    private var sampleRate = 0
    private var channelCount = 0
    private var appliedCurve: EqualizerCurve? = null
    private var coefficients = DoubleArray(0)
    private var state = DoubleArray(0)
    private var preampGain = 1.0
    private var bypass = true

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        state = DoubleArray(EQUALIZER_BANDS_HZ.size * STATE_PER_BAND * channelCount)
        appliedCurve = null
        return inputAudioFormat
    }

    override fun onFlush() {
        state.fill(0.0)
        appliedCurve = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val target = curve()
        if (target !== appliedCurve) {
            appliedCurve = target
            rebuild(target)
            bypass = target.isFlat
        }
        if (bypass || coefficients.isEmpty()) {
            copyThrough(inputBuffer)
            return
        }

        val size = inputBuffer.remaining()
        val output = replaceOutputBuffer(size)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        output.order(ByteOrder.LITTLE_ENDIAN)
        val input = inputBuffer.asShortBuffer()
        val out = output.asShortBuffer()

        val frames = input.remaining() / channelCount
        for (frame in 0 until frames) {
            for (channel in 0 until channelCount) {
                var sample = input.get().toDouble() * preampGain
                for (band in 0 until EQUALIZER_BANDS_HZ.size) {
                    val coefficient = band * COEFFS_PER_BAND
                    val s = (band * channelCount + channel) * STATE_PER_BAND
                    val y =
                        coefficients[coefficient] * sample +
                            coefficients[coefficient + 1] * state[s] +
                            coefficients[coefficient + 2] * state[s + 1] -
                            coefficients[coefficient + 3] * state[s + 2] -
                            coefficients[coefficient + 4] * state[s + 3]
                    state[s + 1] = state[s]
                    state[s] = sample
                    state[s + 3] = state[s + 2]
                    state[s + 2] = y
                    sample = y
                }
                out.put(
                    sample
                        .coerceIn(PCM16_MIN, PCM16_MAX)
                        .toInt()
                        .toShort(),
                )
            }
        }
        // A trailing partial frame cannot happen with real audio, but it must not
        // be dropped silently if it ever does.
        while (input.hasRemaining()) {
            out.put(input.get())
        }
        inputBuffer.position(inputBuffer.limit())
        publish(out, output)
    }

    /**
     * Hands the samples written through the [ShortBuffer] view back to the byte
     * buffer.
     *
     * A view keeps its own position, so writing through it does not move the
     * parent `ByteBuffer`; flipping the parent directly would publish a
     * zero-length buffer and the sink would play silence. The view's position is
     * therefore the authoritative sample count.
     */
    private fun publish(
        out: java.nio.ShortBuffer,
        output: ByteBuffer,
    ) {
        out.flip()
        output.position(0).limit(out.remaining() * Short.SIZE_BYTES)
    }

    private fun copyThrough(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining())
        output.put(inputBuffer)
        output.flip()
    }

    private fun rebuild(target: EqualizerCurve) {
        val bandCount = EQUALIZER_BANDS_HZ.size
        if (coefficients.size != bandCount * COEFFS_PER_BAND) {
            coefficients = DoubleArray(bandCount * COEFFS_PER_BAND)
        }
        val nyquist = sampleRate / 2.0
        for (band in 0 until bandCount) {
            // A 16 kHz centre on a 32 kHz sample rate would sit on Nyquist, where
            // the biquad degenerates; pinning below it keeps the filter stable.
            val f0 = EQUALIZER_BANDS_HZ[band].toDouble().coerceAtMost(nyquist * 0.9)
            val gainDb = target.bandsDb.getOrElse(band) { 0f }.toDouble()
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f0 / sampleRate.toDouble()
            val alpha = sin(w0) / (2.0 * EQUALIZER_Q)
            val cosw = cos(w0)
            val a0 = 1.0 + alpha / a
            val at = band * COEFFS_PER_BAND
            coefficients[at] = (1.0 + alpha * a) / a0
            coefficients[at + 1] = (-2.0 * cosw) / a0
            coefficients[at + 2] = (1.0 - alpha * a) / a0
            coefficients[at + 3] = (-2.0 * cosw) / a0
            coefficients[at + 4] = (1.0 - alpha / a) / a0
        }
        preampGain = 10.0.pow(target.preampDb.toDouble() / 20.0)
    }

    private companion object {
        const val COEFFS_PER_BAND = 5
        const val STATE_PER_BAND = 4
        const val PCM16_MIN = -32_768.0
        const val PCM16_MAX = 32_767.0
    }
}
