package app.earix.playback

import app.earix.settings.EqualizerDefaults
import kotlin.math.abs

/**
 * The ten band centres the equalizer runs on, in Hz.
 *
 * These are the ISO octave centres, the same grid the reference app uses, so a
 * curve means the same thing here as it does there.
 */
val EQUALIZER_BANDS_HZ: IntArray = intArrayOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)

/** Q per band; matches the reference app's `width=1.41` peaking filters. */
const val EQUALIZER_Q: Double = 1.41

/**
 * One equalizer setting: the ten gains plus the preamp that makes room for them.
 *
 * Immutable and compared by identity in the processor, so a curve change is one
 * reference check per buffer and can never be read half-updated.
 */
data class EqualizerCurve(
    val bandsDb: List<Float>,
    val preampDb: Float,
) {
    /** Nothing to do: the processor can copy the buffer straight through. */
    val isFlat: Boolean = preampDb == 0f && bandsDb.all { it == 0f }

    companion object {
        val FLAT = EqualizerCurve(EqualizerDefaults.FLAT_BANDS, 0f)
    }
}

/**
 * A named curve over [EQUALIZER_BANDS_HZ], in dB per band.
 *
 * Names follow the set the reference app shows, and the gains are the reference
 * app's own published curves rather than a claim about anyone else's.
 */
data class EqualizerPreset(
    val name: String,
    val bandsDb: List<Float>,
) {
    /**
     * Headroom the curve needs: the tallest boost, pulled back down. A curve that
     * only cuts asks for nothing.
     */
    val preampDb: Float
        get() {
            val loudest = bandsDb.maxOrNull() ?: 0f
            return if (loudest > 0f) -loudest else 0f
        }
}

/** The preset list, in the order it is offered. Flat is first and is the reset point. */
val EQUALIZER_PRESETS: List<EqualizerPreset> =
    listOf(
        preset("Flat", 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        preset("Acoustic", 4f, 4f, 3f, 1f, 1.5f, 1.5f, 3f, 3.5f, 3f, 1.5f),
        preset("Bass booster", 6f, 5.5f, 4.5f, 2.5f, 0.5f, 0f, 0f, 0f, 0f, 0f),
        preset("Bass reducer", -6f, -5.5f, -4.5f, -2.5f, -0.5f, 0f, 0f, 0f, 0f, 0f),
        preset("Classical", 4.5f, 3.5f, 3f, 2.5f, -1.5f, -1.5f, 0f, 2f, 3f, 3.5f),
        preset("Dance", 5f, 6f, 3.5f, 0f, 2f, 3f, 4f, 4f, 3f, 0f),
        preset("Deep", 6f, 5f, 3f, 1.5f, 3f, 2f, 0.5f, -2.5f, -4f, -5f),
        preset("Electronic", 5f, 4.5f, 1.5f, 0f, -1.5f, 2f, 1f, 1.5f, 4.5f, 5f),
        preset("HipHop", 6f, 5f, 1.5f, 3f, -1f, -1f, 1.5f, -1f, 2f, 3f),
        preset("Jazz", 4f, 3f, 1.5f, 2f, -1.5f, -1.5f, 0f, 1.5f, 3f, 4f),
        preset("Latin", 5f, 3f, 0f, 0f, -1.5f, -1.5f, -1.5f, 0f, 3f, 5f),
        preset("Loudness", 6f, 5f, 0f, 0f, -2f, 0f, -1f, -5f, 5f, 1f),
        preset("Lounge", -3f, -1.5f, -0.5f, 1.5f, 4f, 2.5f, 0f, -1.5f, 2f, 1f),
        preset("Piano", 3f, 2f, 0f, 2.5f, 3f, 1f, 2f, 4f, 3f, 3f),
        preset("Pop", -1.5f, -1f, 0f, 2f, 4f, 4f, 2f, 0f, -1f, -1.5f),
        preset("RnB", 5.5f, 6f, 4.5f, 1f, -2.5f, -1f, 2.5f, 3f, 3.5f, 4f),
        preset("Rock", 5f, 4f, 3f, 1.5f, -0.5f, -1f, 0.5f, 3f, 4f, 4.5f),
        preset("Small speakers", 6f, 5f, 3.5f, 2f, 0f, -0.5f, 0f, 1.5f, 2.5f, 2f),
        preset("Spoken word", -4f, -3.5f, -2f, 0f, 3f, 4.5f, 5f, 4f, 2f, -1f),
        preset("Treble booster", 0f, 0f, 0f, 0f, 0f, 0f, 2.5f, 4.5f, 5.5f, 6f),
        preset("Treble reducer", 0f, 0f, 0f, 0f, 0f, 0f, -2.5f, -4.5f, -5.5f, -6f),
        preset("Vocal booster", -2.5f, -3f, -2.5f, 1.5f, 4f, 4f, 3.5f, 2f, 0f, -1.5f),
    )

private fun preset(
    name: String,
    vararg bandsDb: Float,
) = EqualizerPreset(name, bandsDb.toList())

/**
 * The preset whose curve equals [bandsDb], or null once the curve has been moved
 * off every preset. Read back off the curve so "Custom" needs no stored state.
 */
fun equalizerPresetFor(bandsDb: List<Float>): EqualizerPreset? =
    EQUALIZER_PRESETS.firstOrNull { preset ->
        preset.bandsDb.indices.all { i -> abs(preset.bandsDb[i] - bandsDb.getOrElse(i) { 0f }) < 0.01f }
    }
