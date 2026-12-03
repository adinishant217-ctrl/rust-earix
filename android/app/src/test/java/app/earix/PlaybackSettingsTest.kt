package app.earix

import app.earix.playback.CrossfadePolicy
import app.earix.playback.EQUALIZER_BANDS_HZ
import app.earix.playback.EQUALIZER_PRESETS
import app.earix.playback.EqualizerCurve
import app.earix.playback.equalizerPresetFor
import app.earix.settings.EqualizerDefaults
import app.earix.settings.ServiceLifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The same cases as `earix-core`'s `timing.rs` tests: the Kotlin side drives the
 * fade from the controller's position, so it must agree with the audited policy.
 */
class CrossfadePolicyTest {
    @Test
    fun `the fade starts at duration minus the fade`() {
        assertFalse(CrossfadePolicy.shouldStart(54_999, 60_000, 5_000))
        assertTrue(CrossfadePolicy.shouldStart(55_000, 60_000, 5_000))
        assertTrue(CrossfadePolicy.shouldStart(59_900, 60_000, 5_000))
    }

    @Test
    fun `an unknown duration never starts a fade`() {
        assertFalse(CrossfadePolicy.shouldStart(1_000_000, null, 5_000))
    }

    @Test
    fun `disabled or very short tracks never fade`() {
        assertFalse(CrossfadePolicy.shouldStart(10_000, 10_000, 0))
        assertFalse(CrossfadePolicy.shouldStart(1_000, 1_500, 5_000))
    }

    @Test
    fun `progress is zero before the cue and one at the end`() {
        assertEquals(0f, CrossfadePolicy.progress(50_000, 60_000, 5_000), 0f)
        assertEquals(0f, CrossfadePolicy.progress(55_000, 60_000, 5_000), 0f)
        assertEquals(0.5f, CrossfadePolicy.progress(57_500, 60_000, 5_000), 0.001f)
        assertEquals(1f, CrossfadePolicy.progress(60_000, 60_000, 5_000), 0f)
        assertEquals(1f, CrossfadePolicy.progress(90_000, 60_000, 5_000), 0f)
    }

    @Test
    fun `the outgoing gain follows the same curve`() {
        assertEquals(1f, CrossfadePolicy.outgoingGain(55_000, 60_000, 5_000), 0f)
        assertEquals(0.5f, CrossfadePolicy.outgoingGain(57_500, 60_000, 5_000), 0.001f)
        assertEquals(0f, CrossfadePolicy.outgoingGain(60_000, 60_000, 5_000), 0f)
    }

    @Test
    fun `a fade as long as the track is treated as a full fade`() {
        assertEquals(1f, CrossfadePolicy.progress(1_000, 5_000, 5_000), 0f)
    }

    @Test
    fun `a fade longer than the track is capped at half the track`() {
        assertEquals(5_000L, CrossfadePolicy.effectiveFadeMs(10_000, 6_000))
        assertEquals(1_500L, CrossfadePolicy.effectiveFadeMs(3_000, 12_000))
        assertEquals(0L, CrossfadePolicy.effectiveFadeMs(null, 6_000))
        assertEquals(0L, CrossfadePolicy.effectiveFadeMs(1_500, 6_000))
        assertEquals(0L, CrossfadePolicy.effectiveFadeMs(60_000, 0))
    }

    @Test
    fun `the capped fade starts half way through a short track`() {
        val fade = CrossfadePolicy.effectiveFadeMs(3_000, 12_000)
        assertFalse(CrossfadePolicy.shouldStart(1_499, 3_000, fade))
        assertTrue(CrossfadePolicy.shouldStart(1_500, 3_000, fade))
    }

    @Test
    fun `only the last track of a non-repeating queue has no successor`() {
        assertFalse(CrossfadePolicy.hasFollowingTrack("off", 2, 3))
        assertTrue(CrossfadePolicy.hasFollowingTrack("off", 1, 3))
        assertTrue(CrossfadePolicy.hasFollowingTrack("all", 2, 3))
        assertTrue(CrossfadePolicy.hasFollowingTrack("one", 2, 3))
        assertFalse(CrossfadePolicy.hasFollowingTrack("off", 0, 0))
    }
}

class ServiceLifecycleTest {
    @Test
    fun `kill on exit always stops`() {
        assertEquals(
            ServiceLifecycle.Action.STOP,
            ServiceLifecycle.onTaskRemoved(killServiceOnExit = true, keepServiceAlive = false, playing = true),
        )
        assertEquals(
            ServiceLifecycle.Action.STOP,
            ServiceLifecycle.onTaskRemoved(killServiceOnExit = true, keepServiceAlive = false, playing = false),
        )
    }

    @Test
    fun `keep alive never stops`() {
        assertEquals(
            ServiceLifecycle.Action.KEEP,
            ServiceLifecycle.onTaskRemoved(killServiceOnExit = false, keepServiceAlive = true, playing = false),
        )
    }

    @Test
    fun `with both off playback decides`() {
        assertEquals(
            ServiceLifecycle.Action.KEEP,
            ServiceLifecycle.onTaskRemoved(killServiceOnExit = false, keepServiceAlive = false, playing = true),
        )
        assertEquals(
            ServiceLifecycle.Action.STOP,
            ServiceLifecycle.onTaskRemoved(killServiceOnExit = false, keepServiceAlive = false, playing = false),
        )
    }

    @Test
    fun `the switches cannot contradict each other in the settings model`() {
        // ServiceLifecycle is given both flags, so a stored contradiction is still
        // decided in one place: kill wins.
        assertEquals(
            ServiceLifecycle.Action.STOP,
            ServiceLifecycle.onTaskRemoved(killServiceOnExit = true, keepServiceAlive = true, playing = true),
        )
    }
}

class EqualizerPresetsTest {
    @Test
    fun `the band grid matches the settings band count`() {
        assertEquals(EqualizerDefaults.BAND_COUNT, EQUALIZER_BANDS_HZ.size)
        assertEquals(31, EQUALIZER_BANDS_HZ.first())
        assertEquals(16_000, EQUALIZER_BANDS_HZ.last())
    }

    @Test
    fun `presets cover ten bands and start with flat`() {
        assertEquals(22, EQUALIZER_PRESETS.size)
        EQUALIZER_PRESETS.forEach { preset ->
            assertEquals(preset.name, EqualizerDefaults.BAND_COUNT, preset.bandsDb.size)
        }
        assertEquals("Flat", EQUALIZER_PRESETS.first().name)
        assertTrue(EQUALIZER_PRESETS.first().bandsDb.all { it == 0f })
    }

    @Test
    fun `preamp pulls back the tallest boost`() {
        val bassBooster = EQUALIZER_PRESETS.first { it.name == "Bass booster" }
        assertEquals(-6f, bassBooster.preampDb, 0f)
        val bassReducer = EQUALIZER_PRESETS.first { it.name == "Bass reducer" }
        assertEquals(0f, bassReducer.preampDb, 0f)
    }

    @Test
    fun `the active preset is read back off the curve`() {
        val rock = EQUALIZER_PRESETS.first { it.name == "Rock" }
        assertEquals(rock, equalizerPresetFor(rock.bandsDb))
        assertNull(equalizerPresetFor(listOf(0.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)))
    }

    @Test
    fun `a flat curve is the bypass case`() {
        assertTrue(EqualizerCurve.FLAT.isFlat)
        assertTrue(EqualizerCurve(EqualizerDefaults.FLAT_BANDS, 0f).isFlat)
        assertFalse(EqualizerCurve(listOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), 0f).isFlat)
        assertFalse(EqualizerCurve(EqualizerDefaults.FLAT_BANDS, -3f).isFlat)
    }

    @Test
    fun `presets differ from one another`() {
        assertNotEquals(EQUALIZER_PRESETS[1].bandsDb, EQUALIZER_PRESETS[2].bandsDb)
    }
}
