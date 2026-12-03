package app.earix

import app.earix.data.BackupFormat
import app.earix.data.BackupRepository
import app.earix.data.BackupResult
import app.earix.data.HistoryEntry
import app.earix.data.HistoryStore
import app.earix.data.PlaybackStateStore
import app.earix.data.SavedTrack
import app.earix.settings.AppLanguage
import app.earix.settings.AudioQualitySetting
import app.earix.settings.SettingsKeys
import app.earix.settings.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFormatTest {
    private fun payload(): Triple<SettingsRepository, HistoryStore, PlaybackStateStore> {
        val settingsStore = InMemoryPreferenceStore()
        val settings = SettingsRepository(settingsStore)
        settings.setLanguage(AppLanguage.SPANISH)
        settings.setAudioQuality(AudioQualitySetting.HIGH)
        settings.setEqualizerEnabled(true)
        settings.setEqualizerBands(listOf(1f, -2f, 3f, 0f, 0f, 0f, 0f, 4f, -5f, 6f))
        settings.setSavePlaybackState(true)

        val history = HistoryStore(InMemoryPreferenceStore(), clock = { 1_000L })
        history.record("aaaaaaaaaaa", "One", "Artist")

        val playback = PlaybackStateStore(settingsStore)
        playback.save(
            listOf(SavedTrack("bbbbbbbbbbb", "Two", "Artist", 210_000)),
            index = 0,
            positionMs = 5_000,
            wasPlaying = true,
            savedAtMs = 42,
        )
        return Triple(settings, history, playback)
    }

    @Test
    fun `a backup round trips settings history and the saved queue`() {
        val (settings, history, playback) = payload()
        val repository =
            BackupRepository(settings, history, playback, appVersion = "0.1.0-dev", clock = { 999 })

        val result = repository.inspect(repository.export())
        assertTrue("expected a valid backup, got $result", result is BackupResult.Ok)
        val backup = (result as BackupResult.Ok).payload

        assertEquals(999L, backup.summary.createdAtMs)
        assertEquals("0.1.0-dev", backup.summary.appVersion)
        assertEquals(SettingsKeys.ALL.size, backup.summary.settingsCount)
        assertEquals(1, backup.summary.historyCount)
        assertEquals(1, backup.summary.queueTracks)
        assertEquals(0, backup.summary.skippedLines)
        assertEquals("One", backup.history.single().title)
        assertEquals("bbbbbbbbbbb", backup.playback?.tracks?.single()?.videoId)
    }

    @Test
    fun `an edited body fails the checksum`() {
        val (settings, history, playback) = payload()
        val text = BackupRepository(settings, history, playback, "0.1.0-dev").export()
        val tampered = text.replace("One", "Hacked")
        val result = BackupFormat.decode(tampered)
        assertTrue(result is BackupResult.Invalid)
        assertTrue(
            (result as BackupResult.Invalid).reason.contains("checksum"),
        )
    }

    @Test
    fun `a file missing its checksum line is refused`() {
        val (settings, history, playback) = payload()
        val text = BackupRepository(settings, history, playback, "0.1.0-dev").export()
        val chopped = text.lines().dropLast(1).joinToString("\n")
        val result = BackupFormat.decode(chopped)
        assertTrue(result is BackupResult.Invalid)
        assertTrue((result as BackupResult.Invalid).reason.contains("incomplete"))
    }

    @Test
    fun `header counts that exceed the body are refused even with a fresh checksum`() {
        val text =
            BackupFormat.encode(
                createdAtMs = 1,
                appVersion = "x",
                settings = mapOf(SettingsKeys.LANGUAGE to "en"),
                history = listOf(HistoryEntry("aaaaaaaaaaa", "One", "A", 1), HistoryEntry("bbbbbbbbbbb", "Two", "B", 2)),
                playback = null,
            )
        val lines = text.lines().toMutableList()
        // Drop one history line but keep the header claiming two.
        lines.removeAt(lines.size - 2)
        val body = lines.dropLast(1).joinToString("\n")
        val rebuilt = body + "\ncrc|" + BackupFormat.crcHex(body)

        val result = BackupFormat.decode(rebuilt)
        assertTrue(result is BackupResult.Invalid)
        assertTrue((result as BackupResult.Invalid).reason.contains("truncated"))
    }

    @Test
    fun `an unsupported version is refused rather than half read`() {
        val text =
            BackupFormat.encode(
                createdAtMs = 1,
                appVersion = "x",
                settings = mapOf(SettingsKeys.LANGUAGE to "en"),
                history = emptyList(),
                playback = null,
            )
        val lines = text.lines().toMutableList()
        lines[0] = lines[0].replace("|${BackupFormat.VERSION}|", "|9|")
        val body = lines.dropLast(1).joinToString("\n")
        val rebuilt = body + "\ncrc|" + BackupFormat.crcHex(body)

        val result = BackupFormat.decode(rebuilt)
        assertTrue(result is BackupResult.Invalid)
        assertTrue((result as BackupResult.Invalid).reason.contains("version 9"))
    }

    @Test
    fun `a file that is not a backup is refused`() {
        assertTrue(BackupFormat.decode(null) is BackupResult.Invalid)
        assertTrue(BackupFormat.decode("") is BackupResult.Invalid)
        assertTrue(BackupFormat.decode("hello\nworld") is BackupResult.Invalid)
        assertTrue(BackupFormat.decode("{\"json\":true}") is BackupResult.Invalid)
    }

    @Test
    fun `unknown settings keys are skipped and counted`() {
        val settings = linkedMapOf(SettingsKeys.LANGUAGE to "hi", "from_the_future" to "42")
        val text =
            BackupFormat.encode(
                createdAtMs = 1,
                appVersion = "x",
                settings = settings,
                history = emptyList(),
                playback = null,
            )
        val result = BackupFormat.decode(text)
        assertTrue(result is BackupResult.Ok)
        val payload = (result as BackupResult.Ok).payload
        assertEquals(1, payload.settings.size)
        assertEquals(1, payload.summary.skippedLines)
        assertFalse(payload.settings.containsKey("from_the_future"))
    }

    @Test
    fun `restoring applies settings and merges history without losing local plays`() {
        val (sourceSettings, sourceHistory, sourcePlayback) = payload()
        val text = BackupRepository(sourceSettings, sourceHistory, sourcePlayback, "0.1.0-dev").export()
        val backup = (BackupRepository(sourceSettings, sourceHistory, sourcePlayback, "0.1.0-dev").inspect(text) as BackupResult.Ok).payload

        val targetStore = InMemoryPreferenceStore()
        val targetSettings = SettingsRepository(targetStore)
        val targetHistory = HistoryStore(InMemoryPreferenceStore())
        targetHistory.record("ccccccccccc", "Local Only", "Artist")
        val targetPlayback = PlaybackStateStore(targetStore)
        val target = BackupRepository(targetSettings, targetHistory, targetPlayback, "0.1.0-dev")

        val outcome = target.restore(backup)

        assertEquals(SettingsKeys.ALL.size, outcome.settingsApplied)
        assertEquals(1, outcome.historyAdded)
        assertEquals(1, outcome.queueTracksRestored)
        assertEquals(AppLanguage.SPANISH, targetSettings.snapshot().appLanguage)
        assertEquals(AudioQualitySetting.HIGH, targetSettings.snapshot().audioQuality)
        assertEquals(
            listOf(1f, -2f, 3f, 0f, 0f, 0f, 0f, 4f, -5f, 6f),
            targetSettings.snapshot().equalizerBands,
        )

        val ids = targetHistory.entries().map { it.videoId }.toSet()
        assertTrue("the local play must survive a restore", ids.contains("ccccccccccc"))
        assertTrue("the backup play must be added", ids.contains("aaaaaaaaaaa"))

        // A restore never starts audio.
        val saved = targetPlayback.load()
        assertNotNull(saved)
        assertEquals(1, saved!!.tracks.size)
        assertFalse(saved.wasPlaying)
    }

    @Test
    fun `restoring the same backup twice does not duplicate history`() {
        val (settings, history, playback) = payload()
        val backup = (BackupRepository(settings, history, playback, "x").inspect(BackupRepository(settings, history, playback, "x").export()) as BackupResult.Ok).payload

        val targetHistory = HistoryStore(InMemoryPreferenceStore())
        val target = BackupRepository(SettingsRepository(InMemoryPreferenceStore()), targetHistory, PlaybackStateStore(InMemoryPreferenceStore()), "x")

        assertEquals(1, target.restore(backup).historyAdded)
        assertEquals(0, target.restore(backup).historyAdded)
        assertEquals(1, targetHistory.size())
    }

    @Test
    fun `a contradictory service pair in a backup is resolved on read`() {
        val text =
            BackupFormat.encode(
                createdAtMs = 1,
                appVersion = "x",
                settings =
                    linkedMapOf(
                        SettingsKeys.KILL_SERVICE_ON_EXIT to "true",
                        SettingsKeys.KEEP_SERVICE_ALIVE to "true",
                    ),
                history = emptyList(),
                playback = null,
            )
        val backup = (BackupFormat.decode(text) as BackupResult.Ok).payload
        val settings = SettingsRepository(InMemoryPreferenceStore())
        BackupRepository(settings, HistoryStore(InMemoryPreferenceStore()), PlaybackStateStore(InMemoryPreferenceStore()), "x")
            .restore(backup)

        assertTrue(settings.snapshot().killServiceOnExit)
        assertFalse(settings.snapshot().keepServiceAlive)
    }

    @Test
    fun `an unreadable value is not written`() {
        val text =
            BackupFormat.encode(
                createdAtMs = 1,
                appVersion = "x",
                settings = linkedMapOf(SettingsKeys.PLAY_EXPLICIT to "maybe"),
                history = emptyList(),
                playback = null,
            )
        val backup = (BackupFormat.decode(text) as BackupResult.Ok).payload
        val settings = SettingsRepository(InMemoryPreferenceStore())
        val outcome =
            BackupRepository(settings, HistoryStore(InMemoryPreferenceStore()), PlaybackStateStore(InMemoryPreferenceStore()), "x")
                .restore(backup)

        assertEquals(0, outcome.settingsApplied)
        assertTrue("the default must be untouched", settings.snapshot().playExplicitContent)
    }

    @Test
    fun `a queue is not written when playback state saving is off`() {
        val text =
            BackupFormat.encode(
                createdAtMs = 1,
                appVersion = "x",
                settings = linkedMapOf(SettingsKeys.SAVE_PLAYBACK_STATE to "false"),
                history = emptyList(),
                playback =
                    app.earix.data.SavedPlayback(
                        tracks = listOf(SavedTrack("bbbbbbbbbbb", "Two", "Artist", 1_000)),
                        index = 0,
                        positionMs = 0,
                        wasPlaying = true,
                        savedAtMs = 1,
                    ),
            )
        val backup = (BackupFormat.decode(text) as BackupResult.Ok).payload
        val targetStore = InMemoryPreferenceStore()
        val targetPlayback = PlaybackStateStore(targetStore)
        val targetSettings = SettingsRepository(targetStore)
        targetSettings.setSavePlaybackState(false)

        val outcome =
            BackupRepository(targetSettings, HistoryStore(InMemoryPreferenceStore()), targetPlayback, "x")
                .restore(backup)

        assertEquals(0, outcome.queueTracksRestored)
        assertNull(targetPlayback.load())
    }
}
