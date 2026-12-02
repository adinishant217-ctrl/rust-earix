package app.earix

import app.earix.settings.AppLanguage
import app.earix.settings.AudioQualitySetting
import app.earix.settings.EqualizerDefaults
import app.earix.settings.LyricsProvider
import app.earix.settings.Settings
import app.earix.settings.SettingsFormat
import app.earix.settings.SettingsKeys
import app.earix.settings.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The approved defaults are product decisions. A build that silently flips one
 * must fail here rather than ship a different behaviour.
 */
class SettingsDefaultsTest {
    @Test
    fun `a new settings value carries the approved defaults`() {
        val settings = Settings()
        assertEquals(AppLanguage.ENGLISH, settings.appLanguage)
        assertEquals(AudioQualitySetting.HIGHEST, settings.audioQuality)
        assertFalse(settings.autoDownloadLiked)
        assertTrue(settings.playExplicitContent)
        assertFalse(settings.normalizeVolume)
        assertFalse(settings.skipSilence)
        assertFalse(settings.equalizerEnabled)
        assertEquals(EqualizerDefaults.FLAT_BANDS, settings.equalizerBands)
        assertEquals(0f, settings.equalizerPreampDb, 0f)
        assertFalse(settings.savePlaybackState)
        assertTrue(settings.killServiceOnExit)
        assertFalse(settings.keepServiceAlive)
        assertFalse(settings.crossfadeEnabled)
        assertEquals(SettingsKeys.DEFAULT_CROSSFADE_SECONDS, settings.crossfadeSeconds)
        assertEquals(LyricsProvider.LRCLIB, settings.lyricsProvider)
    }

    @Test
    fun `an empty store loads exactly the defaults`() {
        val repository = SettingsRepository(InMemoryPreferenceStore())
        assertEquals(Settings(), repository.snapshot())
    }

    @Test
    fun `the equalizer default is ten flat bands`() {
        assertEquals(10, EqualizerDefaults.FLAT_BANDS.size)
        assertTrue(EqualizerDefaults.FLAT_BANDS.all { it == 0f })
    }
}

class SettingsRepositoryTest {
    @Test
    fun `every setting survives a restart`() {
        val store = InMemoryPreferenceStore()
        val first = SettingsRepository(store)
        first.setLanguage(AppLanguage.HINDI)
        first.setAudioQuality(AudioQualitySetting.HIGH)
        first.setAutoDownloadLiked(true)
        first.setPlayExplicitContent(false)
        first.setNormalizeVolume(true)
        first.setSkipSilence(true)
        first.setEqualizerEnabled(true)
        first.setEqualizerBands(listOf(1f, -2f, 3.5f, 0f, 0f, 0f, 0f, 4f, -5f, 6f))
        first.setEqualizerPreampDb(-3.5f)
        first.setSavePlaybackState(true)
        first.setKeepServiceAlive(true)
        first.setCrossfadeEnabled(true)
        first.setCrossfadeSeconds(9)
        first.setLyricsProvider(LyricsProvider.OFF)

        val restored = SettingsRepository(store).snapshot()
        assertEquals(first.snapshot(), restored)
        assertEquals(AppLanguage.HINDI, restored.appLanguage)
        assertEquals(AudioQualitySetting.HIGH, restored.audioQuality)
        assertEquals(9, restored.crossfadeSeconds)
        assertEquals(LyricsProvider.OFF, restored.lyricsProvider)
        assertEquals(-3.5f, restored.equalizerPreampDb, 0.001f)
        assertEquals(listOf(1f, -2f, 3.5f, 0f, 0f, 0f, 0f, 4f, -5f, 6f), restored.equalizerBands)
    }

    @Test
    fun `audio quality ids are the ones the rust ladder parses`() {
        assertEquals("low", AudioQualitySetting.LOW.id)
        assertEquals("normal", AudioQualitySetting.NORMAL.id)
        assertEquals("high", AudioQualitySetting.HIGH.id)
        assertEquals("highest", AudioQualitySetting.HIGHEST.id)
        assertEquals(AudioQualitySetting.HIGHEST, AudioQualitySetting.fromId("highest"))
        assertEquals(AudioQualitySetting.DEFAULT, AudioQualitySetting.fromId("nonsense"))
    }

    @Test
    fun `enabling keep alive turns kill on exit off`() {
        val repository = SettingsRepository(InMemoryPreferenceStore())
        assertTrue(repository.snapshot().killServiceOnExit)

        repository.setKeepServiceAlive(true)
        assertTrue(repository.snapshot().keepServiceAlive)
        assertFalse(repository.snapshot().killServiceOnExit)

        repository.setKillServiceOnExit(true)
        assertTrue(repository.snapshot().killServiceOnExit)
        assertFalse(repository.snapshot().keepServiceAlive)
    }

    @Test
    fun `turning kill service off leaves keep alive off as well`() {
        val repository = SettingsRepository(InMemoryPreferenceStore())
        repository.setKillServiceOnExit(false)
        assertFalse(repository.snapshot().killServiceOnExit)
        assertFalse(repository.snapshot().keepServiceAlive)
    }

    @Test
    fun `crossfade duration is clamped to the offered range`() {
        val repository = SettingsRepository(InMemoryPreferenceStore())
        repository.setCrossfadeSeconds(1)
        assertEquals(SettingsKeys.MIN_CROSSFADE_SECONDS, repository.snapshot().crossfadeSeconds)
        repository.setCrossfadeSeconds(99)
        assertEquals(SettingsKeys.MAX_CROSSFADE_SECONDS, repository.snapshot().crossfadeSeconds)
    }

    @Test
    fun `equalizer gains are clamped to the band range`() {
        val repository = SettingsRepository(InMemoryPreferenceStore())
        repository.setEqualizerBands(listOf(40f, -40f))
        val bands = repository.snapshot().equalizerBands
        assertEquals(EqualizerDefaults.BAND_COUNT, bands.size)
        assertEquals(EqualizerDefaults.MAX_GAIN_DB, bands[0], 0f)
        assertEquals(EqualizerDefaults.MIN_GAIN_DB, bands[1], 0f)
        assertEquals(0f, bands[9], 0f)
    }

    @Test
    fun `preamp only cuts`() {
        val repository = SettingsRepository(InMemoryPreferenceStore())
        repository.setEqualizerPreampDb(6f)
        assertEquals(0f, repository.snapshot().equalizerPreampDb, 0f)
        repository.setEqualizerPreampDb(-99f)
        assertEquals(EqualizerDefaults.MIN_PREAMP_DB, repository.snapshot().equalizerPreampDb, 0f)
    }

    @Test
    fun `resetting the equalizer keeps the enable switch as set`() {
        val repository = SettingsRepository(InMemoryPreferenceStore())
        repository.setEqualizerEnabled(true)
        repository.setEqualizerBands(listOf(6f, 6f, 6f, 6f, 6f, 6f, 6f, 6f, 6f, 6f))
        repository.setEqualizerPreampDb(-6f)
        repository.resetEqualizer()
        assertEquals(EqualizerDefaults.FLAT_BANDS, repository.snapshot().equalizerBands)
        assertEquals(0f, repository.snapshot().equalizerPreampDb, 0f)
        assertTrue(repository.snapshot().equalizerEnabled)
    }

    @Test
    fun `corrupt stored values fall back instead of throwing`() {
        val store = InMemoryPreferenceStore()
        store.putString(SettingsKeys.LANGUAGE, "klingon")
        store.putString(SettingsKeys.AUDIO_QUALITY, "bogus")
        store.putString(SettingsKeys.EQUALIZER_BANDS, "not,a,number")
        store.putString(SettingsKeys.EQUALIZER_PREAMP, "loud")
        store.putString(SettingsKeys.LYRICS_PROVIDER, "?")
        store.putInt(SettingsKeys.CROSSFADE_SECONDS, -4)

        val settings = SettingsRepository(store).snapshot()
        assertEquals(AppLanguage.DEFAULT, settings.appLanguage)
        assertEquals(AudioQualitySetting.DEFAULT, settings.audioQuality)
        assertEquals(EqualizerDefaults.FLAT_BANDS, settings.equalizerBands)
        assertEquals(0f, settings.equalizerPreampDb, 0f)
        assertEquals(LyricsProvider.DEFAULT, settings.lyricsProvider)
        assertEquals(SettingsKeys.MIN_CROSSFADE_SECONDS, settings.crossfadeSeconds)
    }

    @Test
    fun `the stored curve keeps one decimal place and its locale`() {
        assertEquals("1.50,-2.25,0.00", SettingsFormat.bandsToString(listOf(1.5f, -2.25f)).substring(0, 15))
        assertNotEquals("1,50", SettingsFormat.formatDb(1.5f))
        assertEquals(listOf(1.5f, -2.25f), SettingsFormat.bandsFromString("1.5,-2.25").take(2))
    }
}

class LyricsProviderTest {
    @Test
    fun `the provider ids and defaults are stable`() {
        assertEquals("lrclib", LyricsProvider.LRCLIB.id)
        assertEquals("local", LyricsProvider.LOCAL.id)
        assertEquals("off", LyricsProvider.OFF.id)
        assertEquals(LyricsProvider.LRCLIB, LyricsProvider.DEFAULT)
        assertEquals(LyricsProvider.LOCAL, LyricsProvider.fromId("local"))
        assertEquals(LyricsProvider.DEFAULT, LyricsProvider.fromId(null))
    }

    @Test
    fun `language tags are the android locale tags`() {
        assertEquals("en", AppLanguage.ENGLISH.tag)
        assertEquals("hi", AppLanguage.HINDI.tag)
        assertEquals("es", AppLanguage.SPANISH.tag)
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag(null))
    }
}
