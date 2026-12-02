package app.earix.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.earix.EarixApp
import app.earix.MainActivity
import app.earix.settings.ServiceLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Background playback. Media3 owns the notification, the lock-screen controls,
 * audio focus and the media button handling; this service only hosts the session
 * and applies the audio settings the user chose.
 *
 * The equalizer and the loudness normalizer are inserted into the audio sink, so
 * they run inside the same audio session as playback and cover every track
 * without touching the player's playlist. Skip silence is a player flag, and the
 * service lifecycle follows `ServiceLifecycle`'s tested policy.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var scope: CoroutineScope? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as EarixApp
        val runtime = app.audioRuntime

        val renderers =
            object : DefaultRenderersFactory(this) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink =
                    DefaultAudioSink.Builder(context)
                        // Integer output: both processors are 16-bit PCM stages, and
                        // float output disables audio processing in Media3.
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessors(
                            arrayOf(
                                EqualizerAudioProcessor { runtime.curve() },
                                LoudnessNormalizer { runtime.normalizeVolume },
                            ),
                        )
                        .build()
            }

        val player =
            ExoPlayer.Builder(this, renderers)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    /* handleAudioFocus = */ true,
                )
                .setHandleAudioBecomingNoisy(true)
                .build()

        val intent = Intent(this, MainActivity::class.java)
        val pending =
            PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        session =
            MediaSession.Builder(this, player)
                .setSessionActivity(pending)
                .build()

        // The processors read this state directly, so one collection is all that
        // keeps the audible settings in step with storage.
        scope =
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { serviceScope ->
                serviceScope.launch {
                    app.settings.state.collect { settings ->
                        runtime.applyEqualizer(
                            enabled = settings.equalizerEnabled,
                            bandsDb = settings.equalizerBands,
                            preampDb = settings.equalizerPreampDb,
                        )
                        runtime.normalizeVolume = settings.normalizeVolume
                        runCatching { player.setSkipSilenceEnabled(settings.skipSilence) }
                    }
                }
            }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as EarixApp
        val settings = app.settings.snapshot()
        val player = session?.player
        val playing = player?.isPlaying == true
        when (
            ServiceLifecycle.onTaskRemoved(
                killServiceOnExit = settings.killServiceOnExit,
                keepServiceAlive = settings.keepServiceAlive,
                playing = playing,
            )
        ) {
            ServiceLifecycle.Action.STOP -> {
                runCatching { player?.pause() }
                stopSelf()
            }

            ServiceLifecycle.Action.KEEP -> Unit
        }
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
