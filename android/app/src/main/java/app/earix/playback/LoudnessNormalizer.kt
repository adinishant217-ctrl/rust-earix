package app.earix.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Volume normalization as a Media3 [AudioProcessor].
 *
 * A true loudness leveler needs an EBU R128 meter and a look-ahead limiter; this
 * is deliberately the smaller, stable version: a block RMS follower that pulls
 * quiet material up and loud material down toward a fixed target, with separate
 * attack and release so it does not pump on every beat. It runs on the decoded
 * samples, so it works for every source format the player can decode rather than
 * relying on ReplayGain tags YouTube streams do not carry.
 *
 * Switched off, it is a byte copy and the gain resets, so toggling it can never
 * leave a track stuck at a modified level.
 */
@UnstableApi
class LoudnessNormalizer(
    private val enabled: () -> Boolean,
) : BaseAudioProcessor() {
    private var channelCount = 0
    private var gain = 1.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channelCount = inputAudioFormat.channelCount
        gain = 1.0
        return inputAudioFormat
    }

    override fun onFlush() {
        gain = 1.0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        if (!enabled() || channelCount == 0) {
            gain = 1.0
            val output = replaceOutputBuffer(inputBuffer.remaining())
            output.put(inputBuffer)
            output.flip()
            return
        }

        val size = inputBuffer.remaining()
        val output = replaceOutputBuffer(size)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        output.order(ByteOrder.LITTLE_ENDIAN)
        val input = inputBuffer.asShortBuffer()
        val out = output.asShortBuffer()

        val frames = input.remaining() / channelCount
        var frame = 0
        while (frame < frames) {
            val block = min(BLOCK_FRAMES, frames - frame)
            val samples = block * channelCount
            val start = input.position()

            var sum = 0.0
            for (i in 0 until samples) {
                val value = input.get(start + i).toDouble() / PCM16_MAX
                sum += value * value
            }
            val rms = kotlin.math.sqrt(sum / samples.toDouble())

            if (rms > SILENCE_RMS) {
                val desired = (TARGET_RMS / rms).coerceIn(MIN_GAIN, MAX_GAIN)
                val smoothing = if (desired < gain) ATTACK else RELEASE
                gain += (desired - gain) * smoothing
            } else {
                // Digital silence says nothing about programme level, so hold the
                // current gain instead of winding it up to the maximum.
                gain += (1.0 - gain) * RELEASE
            }
            gain = gain.coerceIn(MIN_GAIN, MAX_GAIN)

            for (i in 0 until samples) {
                val value = input.get(start + i) * gain
                out.put(value.coerceIn(PCM16_MIN, PCM16_MAX).toInt().toShort())
            }
            // Absolute reads above do not move the buffer, so the position is
            // advanced here. Without this the trailing copy below would re-read
            // every sample and overrun the output buffer.
            input.position(start + samples)
            frame += block
        }

        while (input.hasRemaining()) {
            out.put(input.get())
        }
        inputBuffer.position(inputBuffer.limit())
        // Writing through the ShortBuffer view does not move the byte buffer, so
        // the view's position is what tells the sink how much audio was produced.
        out.flip()
        output.position(0).limit(out.remaining() * Short.SIZE_BYTES)
    }

    private companion object {
        /** -18 dBFS, a comfortable target for music playback. */
        const val TARGET_RMS = 0.125

        /** Below this the block is treated as silence. */
        const val SILENCE_RMS = 0.0015

        const val MIN_GAIN = 0.2
        const val MAX_GAIN = 3.0
        const val ATTACK = 0.35
        const val RELEASE = 0.06
        const val BLOCK_FRAMES = 2_048
        const val PCM16_MIN = -32_768.0
        const val PCM16_MAX = 32_767.0
    }
}
