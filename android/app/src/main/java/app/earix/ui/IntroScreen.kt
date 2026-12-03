package app.earix.ui

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** Drop-in location for the supplied brand intro video. */
const val INTRO_ASSET: String = "earix_intro.mp4"

/**
 * Full-screen brand intro.
 *
 * The MP4 is the source of truth: it is played exactly as supplied, in portrait,
 * with `RESIZE_MODE_FIT` so the wordmark is never cropped or stretched, at its
 * original frame rate, with its own embedded audio and no added soundtrack.
 * ExoPlayer takes audio focus for the clip and respects system volume, then the
 * player is released on dispose.
 *
 * Until `assets/earix_intro.mp4` is supplied the clip is skipped straight into
 * Home. No replacement animation is shown, and the intro is never replayed
 * during ordinary navigation because the process-scoped intro flag on
 * `app.earix.EarixApp` is set as soon as it finishes.
 */
@Composable
fun IntroScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val finish by rememberUpdatedState(onFinished)
    val hasClip = remember { assetExists(context, INTRO_ASSET) }

    if (!hasClip) {
        LaunchedEffect(Unit) { finish() }
        return
    }

    // Immersive playback: no system bars eat into the artwork.
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }

    val introPlayer = remember { buildIntroPlayer(context) }

    // Safety net: never trap the user on a broken/never-finishing clip.
    LaunchedEffect(introPlayer) {
        kotlinx.coroutines.delay(15_000)
        finish()
    }

    DisposableEffect(introPlayer) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) finish()
                }

                override fun onPlayerError(error: PlaybackException) {
                    // Never trap the user on a broken clip.
                    finish()
                }
            }
        introPlayer.addListener(listener)
        onDispose {
            introPlayer.removeListener(listener)
            introPlayer.stop()
            introPlayer.release()
        }
    }

    // Surface callback is hoisted so it can be removed again on release.
    val surfaceCallback =
        object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(h: android.view.SurfaceHolder) {
                runCatching {
                    if (introPlayer.playbackState == Player.STATE_IDLE) {
                        introPlayer.setMediaItem(MediaItem.fromUri("asset:///$INTRO_ASSET"))
                        introPlayer.prepare()
                        introPlayer.playWhenReady = true
                    }
                }
            }

            override fun surfaceChanged(
                h: android.view.SurfaceHolder,
                format: Int,
                width: Int,
                height: Int,
            ) {}

            override fun surfaceDestroyed(h: android.view.SurfaceHolder) {}
        }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    keepScreenOn = true
                    // Prepare only once a rendering surface is available, otherwise
                    // ExoPlayer's video renderer stays disabled and a video-only
                    // clip never advances to STATE_ENDED.
                    val surfaceView = videoSurfaceView as? android.view.SurfaceView
                    val holder = surfaceView?.holder
                    holder?.addCallback(surfaceCallback)
                    if (holder?.surface?.isValid == true &&
                        introPlayer.playbackState == Player.STATE_IDLE
                    ) {
                        runCatching {
                            introPlayer.setMediaItem(MediaItem.fromUri("asset:///$INTRO_ASSET"))
                            introPlayer.prepare()
                            introPlayer.playWhenReady = true
                        }
                    }
                    this.player = introPlayer
                }
            },
            update = { it.player = introPlayer },
            onRelease = { pv ->
                (pv.videoSurfaceView as? android.view.SurfaceView)?.holder?.removeCallback(surfaceCallback)
                pv.player = null
            },
        )
    }
}

private fun buildIntroPlayer(context: Context): ExoPlayer =
    ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

/** True only when the asset is actually present and non-empty. */
private fun assetExists(context: Context, name: String): Boolean =
    runCatching { context.assets.open(name).use { it.read() != -1 } }.getOrDefault(false)
