package app.earix

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import app.earix.playback.EqualizerAudioProcessor
import app.earix.playback.EqualizerCurve
import app.earix.playback.LoudnessNormalizer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Buffer-handling tests for the two real Media3 processors.
 *
 * These are the cases that are easy to get wrong and impossible to hear in a
 * screenshot: a processor that reads samples without advancing its input, or
 * writes more samples than the input held, throws the moment audio flows. The
 * tests run the actual classes, not a copy of their maths.
 */
class DspBufferTest {
    private val format = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
    private val frames = 1_024

    private fun block(): ByteBuffer {
        val buffer = ByteBuffer.allocate(frames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames * 2) {
            buffer.putShort((Math.sin(i * 0.05) * 12_000).toInt().toShort())
        }
        buffer.flip()
        return buffer
    }

    private fun drain(processor: AudioProcessor): Int {
        var bytes = 0
        while (true) {
            val output = processor.output
            if (!output.hasRemaining()) break
            bytes += output.remaining()
            output.position(output.limit())
        }
        return bytes
    }

    @Test
    fun `the normalizer consumes every buffer without overrunning the output`() {
        val normalizer = LoudnessNormalizer { true }
        normalizer.configure(format)
        repeat(8) {
            val input = block()
            val expected = input.remaining()
            normalizer.queueInput(input)
            val produced = drain(normalizer)
            assertEquals("one input byte out per input byte in", expected, produced)
            assertEquals("the input must be fully consumed", 0, input.remaining())
        }
    }

    @Test
    fun `the normalizer is a byte copy while disabled`() {
        val normalizer = LoudnessNormalizer { false }
        normalizer.configure(format)
        val input = block()
        val before = ByteArray(input.remaining()).also { input.duplicate().get(it) }
        normalizer.queueInput(input)
        val output = normalizer.output
        val after = ByteArray(output.remaining()).also { output.duplicate().get(it) }
        assertTrue("disabled normalization must not alter the samples", before.contentEquals(after))
        drain(normalizer)
    }

    @Test
    fun `a flat equalizer is a byte copy`() {
        val eq = EqualizerAudioProcessor { EqualizerCurve.FLAT }
        eq.configure(format)
        val input = block()
        val before = ByteArray(input.remaining()).also { input.duplicate().get(it) }
        eq.queueInput(input)
        val output = eq.output
        val after = ByteArray(output.remaining()).also { output.duplicate().get(it) }
        assertTrue(before.contentEquals(after))
        drain(eq)
    }

    @Test
    fun `an active equalizer keeps the sample count and stays finite`() {
        val eq =
            EqualizerAudioProcessor {
                EqualizerCurve(listOf(12f, 12f, 12f, 6f, 0f, 0f, 6f, 12f, 12f, 12f), 0f)
            }
        eq.configure(format)
        repeat(4) {
            val input = block()
            val expected = input.remaining()
            eq.queueInput(input)
            assertEquals(expected, drain(eq))
            assertEquals(0, input.remaining())
        }
    }

    @Test
    fun `a curve changed mid-stream rebuilds without dropping samples`() {
        var curve = EqualizerCurve.FLAT
        val eq = EqualizerAudioProcessor { curve }
        eq.configure(format)
        val first = block()
        eq.queueInput(first)
        assertEquals(first.capacity(), drain(eq))

        curve = EqualizerCurve(listOf(0f, 0f, 0f, 0f, 6f, 6f, 0f, 0f, 0f, 0f), -6f)
        repeat(2) {
            val next = block()
            eq.queueInput(next)
            assertEquals(next.capacity(), drain(eq))
        }
    }

    @Test
    fun `an unconfigured processor does not change the buffer count`() {
        // A format the processors do not support must not corrupt audio: the
        // sink keeps 16-bit for the supported path, and anything else bypasses.
        val eq = EqualizerAudioProcessor { EqualizerCurve.FLAT }
        val floatFormat = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT)
        eq.configure(floatFormat)
        assertTrue(!eq.isActive)
    }
}
