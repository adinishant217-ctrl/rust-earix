package app.earix.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.earix.BuildConfig
import app.earix.EarixApp
import app.earix.R
import app.earix.data.BackupFormat
import app.earix.data.BackupPayload
import app.earix.data.BackupRepository
import app.earix.data.BackupResult
import app.earix.data.ImportedTrack
import app.earix.data.PlaylistImport
import app.earix.data.UpdateChecker
import app.earix.data.UpdateResult
import app.earix.playback.EQUALIZER_BANDS_HZ
import app.earix.playback.EQUALIZER_PRESETS
import app.earix.playback.EqualizerPreset
import app.earix.playback.equalizerPresetFor
import app.earix.settings.AppLanguage
import app.earix.settings.AudioQualitySetting
import app.earix.settings.EqualizerDefaults
import app.earix.settings.LanguageManager
import app.earix.settings.LyricsProvider
import app.earix.settings.Settings
import app.earix.settings.SettingsFormat
import app.earix.settings.SettingsKeys
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Settings destination.
 *
 * Every switch and picker here is bound to [app.earix.settings.SettingsRepository]
 * and to the behaviour that consumes it: audio quality reaches the Rust quality
 * ladder, normalization/equalizer/skip-silence are applied inside the playback
 * service, crossfade and the saved queue are handled by the player view model,
 * and the service lifecycle follows the two service switches.
 *
 * Rows for features this build does not have are marked "Not in this build" and
 * cannot be toggled, rather than pretending to work.
 */
@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    onImportPlaylist: suspend (List<ImportedTrack>) -> Int,
) {
    val context = LocalContext.current
    val app = context.applicationContext as EarixApp
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var historyVersion by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val historyCount = remember(historyVersion) { app.history.size() }
    val clearedMessage = stringResource(R.string.settings_history_cleared)

    val scope = rememberCoroutineScope()
    val backup =
        remember(app) {
            BackupRepository(app.settings, app.history, app.playbackState, BuildConfig.VERSION_NAME)
        }
    var pendingRestore by remember { mutableStateOf<BackupPayload?>(null) }
    var updateResult by remember { mutableStateOf<UpdateResult?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    val backupFileName =
        remember {
            "earix-backup-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".txt"
        }

    val createBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri != null) {
                scope.launch {
                    val written = writeTextTo(context, uri, backup.export())
                    message =
                        context.getString(
                            if (written) R.string.settings_backup_created else R.string.settings_backup_failed,
                        )
                }
            }
        }

    val pickBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    val text = readTextFrom(context, uri)
                    when (val parsed = text?.let { backup.inspect(it) }) {
                        is BackupResult.Ok -> pendingRestore = parsed.payload
                        is BackupResult.Invalid ->
                            message = context.getString(R.string.settings_restore_invalid, parsed.reason)
                        null ->
                            message =
                                context.getString(
                                    R.string.settings_restore_invalid,
                                    context.getString(R.string.settings_import_failed),
                                )
                    }
                }
            }
        }

    val pickPlaylist =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    val text = readTextFrom(context, uri)
                    if (text == null) {
                        message = context.getString(R.string.settings_import_failed)
                        return@launch
                    }
                    val parsed = PlaylistImport.parse(text)
                    val added = onImportPlaylist(parsed.tracks)
                    message =
                        if (parsed.tracks.isEmpty()) {
                            context.getString(R.string.settings_import_none)
                        } else {
                            context.getString(
                                R.string.settings_import_result,
                                added,
                                parsed.rejected + parsed.duplicates,
                                (parsed.tracks.size - added).coerceAtLeast(0),
                            )
                        }
                }
            }
        }

    LaunchedEffect(message) {
        if (message != null) {
            delay(2_600)
            message = null
        }
    }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // Precise clearance for this screen: bottom margin (10) + dock (66) +
    // inter-spacing (10) + mini-player (56) = 142 dp in the worst case where
    // the mini-player is visible, plus the navigation bar inset. This replaces
    // the previous reliance on the shared 172 dp padding for the final row.
    val navBarsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockClearance = 10.dp + 66.dp + 10.dp + 56.dp
    val bottomPadding = dockClearance + navBarsBottom
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(top = topInset + 12.dp)
                    .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = bottomPadding + 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item { SettingsHeader() }

            item {
                SettingsSection(stringResource(R.string.settings_section_account)) {
                    InfoRow(
                        icon = Icons.Rounded.AccountCircle,
                        title = stringResource(R.string.settings_signed_out),
                        subtitle = stringResource(R.string.settings_signed_out_desc),
                    )
                }
            }

            item {
                SettingsSection(
                    title = stringResource(R.string.settings_section_content),
                    fixedHeight = true,
                ) {
                    ValueRow(
                        title = stringResource(R.string.settings_language),
                        value = settings.appLanguage.autonym,
                        subtitle = stringResource(R.string.settings_language_desc),
                        onClick = { dialog = SettingsDialog.LANGUAGE },
                    )
                    SettingsDivider()
                    ValueRow(
                        title = stringResource(R.string.settings_quality),
                        value = qualityLabel(settings.audioQuality),
                        subtitle = stringResource(R.string.settings_quality_desc),
                        onClick = { dialog = SettingsDialog.QUALITY },
                    )
                    SettingsDivider()
                    SwitchRow(
                        title = stringResource(R.string.settings_auto_download),
                        subtitle = stringResource(R.string.settings_auto_download_desc),
                        checked = settings.autoDownloadLiked,
                        enabled = false,
                        unavailable = true,
                        onCheckedChange = { app.settings.setAutoDownloadLiked(it) },
                    )
                    SettingsDivider()
                    SwitchRow(
                        title = stringResource(R.string.settings_explicit),
                        subtitle = stringResource(R.string.settings_explicit_desc),
                        checked = settings.playExplicitContent,
                        enabled = false,
                        unavailable = true,
                        onCheckedChange = { app.settings.setPlayExplicitContent(it) },
                    )
                }
            }

            item {
                SettingsSection(stringResource(R.string.settings_section_audio)) {
                    SwitchRow(
                        title = stringResource(R.string.settings_normalize),
                        subtitle = stringResource(R.string.settings_normalize_desc),
                        checked = settings.normalizeVolume,
                        onCheckedChange = { app.settings.setNormalizeVolume(it) },
                    )
                    SettingsDivider()
                    SwitchRow(
                        title = stringResource(R.string.settings_skip_silence),
                        subtitle = stringResource(R.string.settings_skip_silence_desc),
                        checked = settings.skipSilence,
                        onCheckedChange = { app.settings.setSkipSilence(it) },
                    )
                }
            }

            item {
                SettingsSection(stringResource(R.string.settings_section_playback)) {
                    EqualizerCard(
                        settings = settings,
                        onEnabled = { app.settings.setEqualizerEnabled(it) },
                        onBands = { app.settings.setEqualizerBands(it) },
                        onPreamp = { app.settings.setEqualizerPreampDb(it) },
                        onPreset = { preset ->
                            app.settings.setEqualizerBands(preset.bandsDb)
                            app.settings.setEqualizerPreampDb(preset.preampDb)
                        },
                        onReset = { app.settings.resetEqualizer() },
                    )
                    SettingsDivider()
                    SwitchRow(
                        title = stringResource(R.string.settings_save_state),
                        subtitle = stringResource(R.string.settings_save_state_desc),
                        checked = settings.savePlaybackState,
                        onCheckedChange = { app.settings.setSavePlaybackState(it) },
                    )
                    SettingsDivider()
                    SwitchRow(
                        title = stringResource(R.string.settings_kill_service),
                        subtitle = stringResource(R.string.settings_kill_service_desc),
                        checked = settings.killServiceOnExit,
                        onCheckedChange = { app.settings.setKillServiceOnExit(it) },
                    )
                    SettingsDivider()
                    SwitchRow(
                        title = stringResource(R.string.settings_keep_alive),
                        subtitle = stringResource(R.string.settings_keep_alive_desc),
                        checked = settings.keepServiceAlive,
                        onCheckedChange = { app.settings.setKeepServiceAlive(it) },
                    )
                    SettingsDivider()
                    SwitchRow(
                        title = stringResource(R.string.settings_crossfade),
                        subtitle = stringResource(R.string.settings_crossfade_desc),
                        checked = settings.crossfadeEnabled,
                        onCheckedChange = { app.settings.setCrossfadeEnabled(it) },
                    )
                    SettingsDivider()
                    ValueRow(
                        title = stringResource(R.string.settings_crossfade_duration),
                        value = stringResource(R.string.settings_seconds, settings.crossfadeSeconds),
                        subtitle = stringResource(R.string.settings_crossfade_duration_desc),
                        enabled = settings.crossfadeEnabled,
                        onClick = { dialog = SettingsDialog.CROSSFADE },
                    )
                }
            }

            item {
                SettingsSection(stringResource(R.string.settings_section_history)) {
                    ActionRow(
                        title = stringResource(R.string.settings_clear_history),
                        subtitle =
                            if (historyCount == 0) {
                                stringResource(R.string.settings_history_empty)
                            } else {
                                stringResource(R.string.settings_history_count, historyCount)
                            },
                        detail = stringResource(R.string.settings_clear_history_desc),
                        onClick = { confirmClear = true },
                    )
                }
            }

            item {
                SettingsSection(stringResource(R.string.settings_section_lyrics)) {
                    ValueRow(
                        title = stringResource(R.string.settings_lyrics_provider),
                        value = providerLabel(settings.lyricsProvider),
                        subtitle = stringResource(R.string.settings_lyrics_provider_desc),
                        onClick = { dialog = SettingsDialog.LYRICS_PROVIDER },
                    )
                    SettingsDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Lyrics Offset", color = EarixText, fontSize = 14.sp)
                        Text("${settings.lyricsOffsetMs} ms", color = EarixMuted, fontSize = 12.sp)
                        Slider(
                            value = settings.lyricsOffsetMs.toFloat(),
                            onValueChange = { app.settings.setLyricsOffsetMs(it.toInt()) },
                            valueRange = -5000f..5000f,
                        )
                    }
                }
            }

            item {
                SettingsSection(stringResource(R.string.settings_section_backup)) {
                    SwitchRow(
                        title = stringResource(R.string.settings_auto_backup),
                        subtitle = stringResource(R.string.settings_auto_backup_desc),
                        checked = false,
                        enabled = false,
                        unavailable = true,
                        onCheckedChange = { },
                    )
                    SettingsDivider()
                    ActionRow(
                        title = stringResource(R.string.settings_backup_now),
                        subtitle = stringResource(R.string.settings_backup_now_desc),
                        onClick = { createBackup.launch(backupFileName) },
                    )
                    SettingsDivider()
                    ActionRow(
                        title = stringResource(R.string.settings_restore),
                        subtitle = stringResource(R.string.settings_restore_desc),
                        onClick = { pickBackup.launch(arrayOf("text/plain", "*/*")) },
                    )
                    SettingsDivider()
                    ActionRow(
                        title = stringResource(R.string.settings_import_playlist),
                        subtitle = stringResource(R.string.settings_import_playlist_desc),
                        onClick = { pickPlaylist.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "text/plain", "*/*")) },
                    )
                }
            }

            item {
                SettingsSection(stringResource(R.string.settings_section_about)) {
                    InfoRow(
                        icon = Icons.Rounded.Info,
                        title = stringResource(R.string.settings_version),
                        subtitle = stringResource(R.string.settings_version_desc, BuildConfig.VERSION_NAME),
                    )
                    SettingsDivider()
                    InfoRow(
                        icon = null,
                        title = stringResource(R.string.settings_about_us),
                        subtitle = stringResource(R.string.settings_about_us_blank),
                    )
                    SettingsDivider()
                    ActionRow(
                        title = stringResource(R.string.settings_updates),
                        subtitle =
                            if (checkingUpdate) {
                                stringResource(R.string.settings_update_checking)
                            } else {
                                stringResource(R.string.settings_updates_desc)
                            },
                        enabled = !checkingUpdate,
                        onClick = {
                            checkingUpdate = true
                            scope.launch {
                                updateResult =
                                    UpdateChecker(installedVersion = BuildConfig.VERSION_NAME).check()
                                checkingUpdate = false
                            }
                        },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = message != null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomPadding + 10.dp),
            enter = EarixMotion.fadeInDefault(),
            exit = EarixMotion.fadeOutFast(),
        ) {
            GlassSurface(shape = RoundedCornerShape(18.dp), glow = 10.dp) {
                Text(
                    text = message.orEmpty(),
                    color = EarixText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }
    }

    when (dialog) {
        SettingsDialog.LANGUAGE ->
            ChoiceDialog(
                title = stringResource(R.string.settings_dialog_language),
                options =
                    AppLanguage.entries.map {
                        Choice(id = it.tag, label = it.autonym, selected = it == settings.appLanguage)
                    },
                onDismiss = { dialog = null },
                onChoose = { tag ->
                    dialog = null
                    val language = AppLanguage.fromTag(tag)
                    app.settings.setLanguage(language)
                    LanguageManager.apply(context, language)
                },
            )

        SettingsDialog.QUALITY ->
            ChoiceDialog(
                title = stringResource(R.string.settings_dialog_quality),
                options =
                    AudioQualitySetting.entries.map {
                        Choice(
                            id = it.id,
                            label = qualityLabel(it),
                            detail = if (it == AudioQualitySetting.HIGHEST) {
                                stringResource(R.string.settings_quality_highest_note)
                            } else {
                                null
                            },
                            selected = it == settings.audioQuality,
                        )
                    },
                onDismiss = { dialog = null },
                onChoose = { id ->
                    dialog = null
                    app.settings.setAudioQuality(AudioQualitySetting.fromId(id))
                },
            )

        SettingsDialog.LYRICS_PROVIDER ->
            ChoiceDialog(
                title = stringResource(R.string.settings_dialog_provider),
                options =
                    LyricsProvider.entries.map {
                        Choice(id = it.id, label = providerLabel(it), selected = it == settings.lyricsProvider)
                    },
                onDismiss = { dialog = null },
                onChoose = { id ->
                    dialog = null
                    app.settings.setLyricsProvider(LyricsProvider.fromId(id))
                },
            )

        SettingsDialog.CROSSFADE ->
            ChoiceDialog(
                title = stringResource(R.string.settings_dialog_crossfade),
                options =
                    (SettingsKeys.MIN_CROSSFADE_SECONDS..SettingsKeys.MAX_CROSSFADE_SECONDS).map {
                        Choice(
                            id = it.toString(),
                            label = stringResource(R.string.settings_seconds, it),
                            selected = it == settings.crossfadeSeconds,
                        )
                    },
                onDismiss = { dialog = null },
                onChoose = { value ->
                    dialog = null
                    value.toIntOrNull()?.let { app.settings.setCrossfadeSeconds(it) }
                },
            )

        null -> Unit
    }

    pendingRestore?.let { payload ->
        ConfirmDialog(
            title = stringResource(R.string.settings_restore_title),
            body =
                stringResource(
                    R.string.settings_restore_body,
                    payload.summary.historyCount,
                    payload.summary.queueTracks,
                ),
            confirmLabel = stringResource(R.string.settings_restore_action),
            onDismiss = { pendingRestore = null },
            onConfirm = {
                pendingRestore = null
                val outcome = backup.restore(payload)
                historyVersion += 1
                message = context.getString(R.string.settings_restore_done)
                if (outcome.settingsApplied > 0) {
                    // A restored language must be applied the same way the picker does.
                    LanguageManager.apply(context, app.settings.snapshot().appLanguage)
                }
            },
        )
    }

    updateResult?.let { result ->
        UpdateDialog(
            result = result,
            onDismiss = { updateResult = null },
            onOpen = { url ->
                updateResult = null
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            },
        )
    }

    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.settings_dialog_clear_title),
            body = stringResource(R.string.settings_dialog_clear_body),
            confirmLabel = stringResource(R.string.settings_clear),
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                app.history.clear()
                historyVersion += 1
                message = clearedMessage
            },
        )
    }
}

private enum class SettingsDialog { LANGUAGE, QUALITY, LYRICS_PROVIDER, CROSSFADE }

@Composable
private fun qualityLabel(quality: AudioQualitySetting): String =
    stringResource(
        when (quality) {
            AudioQualitySetting.LOW -> R.string.settings_quality_low
            AudioQualitySetting.NORMAL -> R.string.settings_quality_normal
            AudioQualitySetting.HIGH -> R.string.settings_quality_high
            AudioQualitySetting.HIGHEST -> R.string.settings_quality_highest
        },
    )

@Composable
private fun providerLabel(provider: LyricsProvider): String =
    stringResource(
        when (provider) {
            LyricsProvider.LRCLIB -> R.string.settings_provider_lrclib
            LyricsProvider.LOCAL -> R.string.settings_provider_local
            LyricsProvider.OFF -> R.string.settings_provider_off
        },
    )

// ---------------------------------------------------------------------------
// Chrome
// ---------------------------------------------------------------------------

@Composable
private fun SettingsHeader() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EarixWordmark(fontSize = 20)
        Text(
            text = stringResource(R.string.settings_title),
            color = EarixText,
            fontSize = 26.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 0.4.sp,
        )
        Text(
            text = stringResource(R.string.settings_tagline),
            color = EarixMuted,
            fontSize = 12.sp,
            letterSpacing = 0.3.sp,
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    fixedHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(13.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Brush.verticalGradient(listOf(EarixAccentBright, EarixAccentDeep))),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = title.uppercase(),
                color = EarixAccent.copy(alpha = 0.78f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.1.sp,
            )
        }
        GlassSurface(
            modifier = if (fixedHeight) {
                Modifier.fillMaxWidth().height(260.dp)
            } else {
                Modifier.fillMaxWidth().height(IntrinsicSize.Min)
            },
            shape = RoundedCornerShape(26.dp),
            glow = 12.dp,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalArrangement = Arrangement.Top,
                content = content,
            )
        }
    }
}

@Composable
private fun SettingsDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0x33C4B5FD), Color(0x14FFFFFF), Color(0x00FFFFFF)),
                ),
            ),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean = true,
    unavailable: Boolean = false,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = if (enabled) EarixText else EarixMuted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (unavailable) {
                    Spacer(Modifier.width(8.dp))
                    UnavailablePill()
                }
            }
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(subtitle, color = EarixMuted.copy(alpha = 0.9f), fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = EarixBase,
                    checkedTrackColor = EarixAccent,
                    checkedBorderColor = EarixAccentBright,
                    uncheckedThumbColor = EarixMuted,
                    uncheckedTrackColor = Color(0x24FFFFFF),
                    uncheckedBorderColor = Color(0x3DFFFFFF),
                    disabledCheckedTrackColor = EarixAccent.copy(alpha = 0.4f),
                    disabledUncheckedTrackColor = Color(0x1AFFFFFF),
                    disabledUncheckedBorderColor = Color(0x1FFFFFFF),
                ),
        )
    }
}

@Composable
private fun ValueRow(
    title: String,
    value: String,
    subtitle: String?,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) EarixText else EarixMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(subtitle, color = EarixMuted.copy(alpha = 0.9f), fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = if (enabled) EarixAccentBright else EarixMuted.copy(alpha = 0.7f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun InfoRow(
    icon: ImageVector?,
    title: String,
    subtitle: String?,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            GlassSurface(Modifier.size(34.dp), shape = CircleShape, glow = 6.dp) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = EarixAccentBright, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = EarixText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(subtitle, color = EarixMuted.copy(alpha = 0.9f), fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
    }
}

@Composable
private fun ActionRow(
    title: String,
    subtitle: String?,
    detail: String? = null,
    enabled: Boolean = true,
    unavailable: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = if (enabled) EarixText else EarixMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (unavailable) {
                Spacer(Modifier.width(8.dp))
                UnavailablePill()
            }
        }
        if (subtitle != null) {
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = EarixMuted.copy(alpha = 0.9f), fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (detail != null) {
            Spacer(Modifier.height(4.dp))
            Text(detail, color = EarixMuted.copy(alpha = 0.65f), fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun UnavailablePill() {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x1FC4B5FD))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_unavailable),
            color = EarixAccentBright.copy(alpha = 0.85f),
            fontSize = 9.sp,
            letterSpacing = 0.3.sp,
        )
    }
}

// ---------------------------------------------------------------------------
// Equalizer
// ---------------------------------------------------------------------------

@Composable
private fun EqualizerCard(
    settings: Settings,
    onEnabled: (Boolean) -> Unit,
    onBands: (List<Float>) -> Unit,
    onPreamp: (Float) -> Unit,
    onPreset: (EqualizerPreset) -> Unit,
    onReset: () -> Unit,
) {
    var presetMenu by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(settings.equalizerBands) }
    var preampDraft by remember { mutableStateOf(settings.equalizerPreampDb) }
    val activePreset = remember(settings.equalizerBands) { equalizerPresetFor(settings.equalizerBands) }

    LaunchedEffect(settings.equalizerPreampDb) { preampDraft = settings.equalizerPreampDb }

    // The stored curve wins whenever it changes from anywhere else. Dragging only
    // moves the draft; the commit below debounces the writes so a drag does not
    // hit storage on every frame while still being audible almost immediately.
    LaunchedEffect(settings.equalizerBands) {
        if (settings.equalizerBands != draft) draft = settings.equalizerBands
    }
    LaunchedEffect(draft) {
        delay(140)
        if (settings.equalizerEnabled && draft != settings.equalizerBands) onBands(draft)
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(Color(0x24A78BFA)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = EarixAccentBright, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_equalizer),
                    color = EarixText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.settings_equalizer_desc),
                    color = EarixMuted.copy(alpha = 0.9f),
                    fontSize = 11.sp,
                )
            }
            Switch(
                checked = settings.equalizerEnabled,
                onCheckedChange = onEnabled,
                colors =
                    SwitchDefaults.colors(
                        checkedThumbColor = EarixBase,
                        checkedTrackColor = EarixAccent,
                        checkedBorderColor = EarixAccentBright,
                        uncheckedThumbColor = EarixMuted,
                        uncheckedTrackColor = Color(0x24FFFFFF),
                        uncheckedBorderColor = Color(0x3DFFFFFF),
                    ),
            )
        }

        AnimatedVisibility(
            visible = settings.equalizerEnabled,
            enter = EarixMotion.fadeInDefault() + expandVertically(EarixMotion.tweenMedium()),
            exit = EarixMotion.fadeOutFast() + shrinkVertically(EarixMotion.tweenDefault()),
        ) {
            Column {
                Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.settings_eq_preset),
                color = EarixMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.width(10.dp))
            Box {
                Row(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0x1FC4B5FD))
                            .clickable { presetMenu = true }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activePreset?.name ?: stringResource(R.string.settings_eq_custom),
                        color = EarixAccentBright,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                DropdownMenu(
                    expanded = presetMenu,
                    onDismissRequest = { presetMenu = false },
                    containerColor = EarixSurface,
                ) {
                    EQUALIZER_PRESETS.forEach { preset ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = preset.name,
                                    color = if (preset == activePreset) EarixAccentBright else EarixText,
                                    fontSize = 13.sp,
                                )
                            },
                            onClick = {
                                presetMenu = false
                                onPreset(preset)
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onReset) {
                Text(stringResource(R.string.settings_eq_reset), color = EarixMuted, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EQUALIZER_BANDS_HZ.forEachIndexed { index, hz ->
                BandSlider(
                    value = draft.getOrElse(index) { 0f },
                    label = hzLabel(hz),
                    modifier = Modifier.weight(1f),
                    onValueChange = { value ->
                        draft = draft.toMutableList().also { it[index] = value }
                    },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.settings_eq_preamp),
                color = EarixMuted,
                fontSize = 12.sp,
                modifier = Modifier.width(58.dp),
            )
            Slider(
                value = preampDraft,
                onValueChange = { preampDraft = it },
                onValueChangeFinished = { onPreamp(preampDraft) },
                valueRange = EqualizerDefaults.MIN_PREAMP_DB..0f,
                modifier = Modifier.weight(1f),
                colors =
                    SliderDefaults.colors(
                        thumbColor = EarixAccentBright,
                        activeTrackColor = EarixAccent,
                        inactiveTrackColor = Color(0x24FFFFFF),
                    ),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${SettingsFormat.formatDb(preampDraft)} dB",
                color = EarixMuted,
                fontSize = 11.sp,
                modifier = Modifier.width(54.dp),
                textAlign = TextAlign.End,
            )
        }
            }
        }
    }
}

@Composable
private fun BandSlider(
    value: Float,
    label: String,
    modifier: Modifier = Modifier,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(138.dp),
            contentAlignment = Alignment.Center,
        ) {
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = EqualizerDefaults.MIN_GAIN_DB..EqualizerDefaults.MAX_GAIN_DB,
                modifier = Modifier.width(122.dp).rotate(-90f),
                colors =
                    SliderDefaults.colors(
                        thumbColor = EarixAccentBright,
                        activeTrackColor = EarixAccent,
                        inactiveTrackColor = Color(0x1FFFFFFF),
                    ),
            )
        }
        Text(label, color = EarixMuted.copy(alpha = 0.85f), fontSize = 9.sp, maxLines = 1)
    }
}

private fun hzLabel(hz: Int): String = if (hz >= 1_000) "${hz / 1_000}k" else "$hz"

// ---------------------------------------------------------------------------
// Dialogs
// ---------------------------------------------------------------------------

private data class Choice(
    val id: String,
    val label: String,
    val detail: String? = null,
    val selected: Boolean,
)

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Choice>,
    onDismiss: () -> Unit,
    onChoose: (String) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color(0xB3000000)).padding(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), glow = 22.dp) {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    Text(
                        text = title,
                        color = EarixText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                    options.forEach { option ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onChoose(option.id) }
                                .padding(horizontal = 20.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = option.label,
                                    color = if (option.selected) EarixAccentBright else EarixText,
                                    fontSize = 15.sp,
                                )
                                if (option.detail != null) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(option.detail, color = EarixMuted, fontSize = 11.sp)
                                }
                            }
                            if (option.selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = EarixAccentBright,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color(0xB3000000)).padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), glow = 22.dp) {
                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                    Text(title, color = EarixText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(body, color = EarixMuted, fontSize = 13.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.settings_cancel), color = EarixMuted, fontSize = 14.sp)
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = onConfirm) {
                            Text(confirmLabel, color = EarixDanger, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

/**
 * The result of a real update check, never a placeholder.
 *
 * There is no in-app installer, so the only action is opening the release page
 * in a browser — the user decides whether to act on it.
 */
@Composable
private fun UpdateDialog(
    result: UpdateResult,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val body: String
    val url: String?
    when (result) {
        is UpdateResult.Available -> {
            body = stringResource(R.string.settings_update_available, result.latest, result.installed)
            url = result.url
        }
        is UpdateResult.UpToDate -> {
            body = stringResource(R.string.settings_update_up_to_date, result.installed)
            url = result.url
        }
        is UpdateResult.NoReleases -> {
            body = stringResource(R.string.settings_update_none, result.installed)
            url = null
        }
        is UpdateResult.Failed -> {
            body = stringResource(R.string.settings_update_failed, result.reason)
            url = null
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color(0xB3000000)).padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), glow = 22.dp) {
                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                    Text(
                        text = stringResource(R.string.settings_update_title),
                        color = EarixText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(body, color = EarixMuted, fontSize = 13.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.settings_close), color = EarixMuted, fontSize = 14.sp)
                        }
                        if (url != null) {
                            Spacer(Modifier.width(6.dp))
                            TextButton(onClick = { onOpen(url) }) {
                                Text(
                                    stringResource(R.string.settings_update_open),
                                    color = EarixAccentBright,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Reads a picked document, bounded so a huge file cannot be loaded whole. */
private suspend fun readTextFrom(
    context: Context,
    uri: Uri,
): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader().use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(8 * 1024)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read <= 0) break
                        out.append(buffer, 0, read)
                        if (out.length > BackupFormat.MAX_CHARS) break
                    }
                    out.toString()
                }
            }
        }.getOrNull()
    }

private suspend fun writeTextTo(
    context: Context,
    uri: Uri,
    text: String,
): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                true
            } ?: false
        }.getOrDefault(false)
    }
