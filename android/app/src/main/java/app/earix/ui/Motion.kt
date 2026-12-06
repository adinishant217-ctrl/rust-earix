package app.earix.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Unified motion language for ƎΛRIx.
 *
 * Every animation spec in the app resolves through here so durations, springs,
 * easing and enter/exit transitions stay consistent. Standard Compose animation
 * APIs already respect the system animation scale, so users with "Remove
 * animations" enabled get an immediate snap with no extra handling.
 */
object EarixMotion {
    object Durations {
        const val Instant = 0
        const val Fast = 120
        const val Default = 220
        const val Medium = 320
        const val Slow = 420
        const val Emphasis = 560
        const val Intro = 500
    }

    fun <T> spatialSpring(): SpringSpec<T> =
        spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)

    fun <T> effectsSpring(): SpringSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)

    fun <T> snappySpring(): SpringSpec<T> =
        spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium)

    fun <T> gentleSpring(): SpringSpec<T> =
        spring(dampingRatio = 1.0f, stiffness = Spring.StiffnessLow)

    fun <T> tweenFast(easing: androidx.compose.animation.core.Easing = FastOutSlowInEasing): TweenSpec<T> =
        tween(Durations.Fast, easing = easing)

    fun <T> tweenDefault(easing: androidx.compose.animation.core.Easing = FastOutSlowInEasing): TweenSpec<T> =
        tween(Durations.Default, easing = easing)

    fun <T> tweenMedium(easing: androidx.compose.animation.core.Easing = FastOutSlowInEasing): TweenSpec<T> =
        tween(Durations.Medium, easing = easing)

    fun <T> tweenSlow(easing: androidx.compose.animation.core.Easing = FastOutSlowInEasing): TweenSpec<T> =
        tween(Durations.Slow, easing = easing)

    fun <T> tweenEmphasized(): TweenSpec<T> =
        tween(Durations.Emphasis, easing = EmphasizedEasing)

    fun <T> tweenIntro(): TweenSpec<T> =
        tween(Durations.Intro, easing = StandardEasing)

    val StandardEasing: androidx.compose.animation.core.Easing = FastOutSlowInEasing
    val EmphasizedEasing: androidx.compose.animation.core.Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val DecelerateEasing: androidx.compose.animation.core.Easing = CubicBezierEasing(0f, 0f, 0f, 1f)
    val AccelerateEasing: androidx.compose.animation.core.Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    fun fadeInFast(): EnterTransition = fadeIn(tweenFast())
    fun fadeInDefault(): EnterTransition = fadeIn(tweenDefault())
    fun fadeInSlow(): EnterTransition = fadeIn(tweenSlow())
    fun fadeOutFast(): ExitTransition = fadeOut(tweenFast())
    fun fadeOutDefault(): ExitTransition = fadeOut(tweenDefault())

    fun slideInFromBottom(): EnterTransition = slideInVertically(tweenDefault()) { it }
    fun slideOutToBottom(): ExitTransition = slideOutVertically(tweenFast()) { it }
    fun slideInFromTop(): EnterTransition = slideInVertically(tweenDefault()) { -it }
    fun slideOutToTop(): ExitTransition = slideOutVertically(tweenFast()) { -it }
    fun slideInFromStart(): EnterTransition = slideInHorizontally(tweenDefault()) { -it / 4 }
    fun slideOutToEnd(): ExitTransition = slideOutHorizontally(tweenFast()) { it / 4 }

    fun staggerDelay(index: Int, base: Int = 40, cap: Int = 240): Int =
        (index * base).coerceAtMost(cap)
}

@Composable
fun pressScaleModifier(interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = EarixMotion.snappySpring<Float>(),
        label = "pressScale",
    )
    return Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
}
