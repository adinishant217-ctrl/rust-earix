package app.earix.playback

import app.earix.settings.EqualizerDefaults

/**
 * The live audio state the DSP reads.
 *
 * Written only by the playback service from the one `SettingsRepository` flow,
 * read by the two audio processors on the audio thread.
 *
 * The curve is held as one instance and replaced only when it actually changes:
 * the processor compares by identity to decide whether to rebuild its biquad
 * coefficients, so handing it a fresh equal-valued curve per buffer would make
 * it recompute ten filters every few milliseconds for no reason.
 */
class AudioRuntime {
    @Volatile private var curve: EqualizerCurve = EqualizerCurve.FLAT

    @Volatile var normalizeVolume: Boolean = false

    /** The curve to apply right now; flat while the equalizer is switched off. */
    fun curve(): EqualizerCurve = curve

    fun applyEqualizer(
        enabled: Boolean,
        bandsDb: List<Float>,
        preampDb: Float,
    ) {
        val next =
            if (enabled) {
                EqualizerCurve(
                    bandsDb = bandsDb.ifEmpty { EqualizerDefaults.FLAT_BANDS },
                    preampDb = preampDb,
                )
            } else {
                EqualizerCurve.FLAT
            }
        if (next != curve) curve = next
    }
}
