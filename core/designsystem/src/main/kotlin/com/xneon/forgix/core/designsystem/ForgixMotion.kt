package com.xneon.forgix.core.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Unified, restrained industrial motion tokens for XNEON FORGIX.
 * All helpers automatically respect [LocalForgixMotionEnabled] (Settings -> Animations & Transitions).
 */
object ForgixMotionSpecs {
    const val SCREEN_DURATION_MS = 260
    const val TAB_DURATION_MS = 190
    const val COLOR_DURATION_MS = 220
    const val ENTRANCE_DURATION_MS = 240
    const val STAGGER_STEP_MS = 38L

    val StandardEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    val PressSpring = spring<Float>(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessMedium
    )

    val NavIconSpring = spring<Float>(
        dampingRatio = 0.72f,
        stiffness = Spring.StiffnessMediumLow
    )
}

/**
 * Applies a subtle press-down scale (0.982f) without distracting bounce.
 * No-op when reduced motion is enabled.
 */
fun Modifier.forgixPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.982f
): Modifier = composed {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && motionEnabled) pressedScale else 1f,
        animationSpec = if (motionEnabled) ForgixMotionSpecs.PressSpring else snap(),
        label = "forgixPressScale"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Restrained staggered fade + vertical entrance for dashboard & tools cards.
 * Plays immediately without delay when reduced motion is enabled.
 */
@Composable
fun ForgixAnimatedEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    if (!motionEnabled) {
        Box(modifier = modifier) { content() }
        return
    }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val cappedIndex = index.coerceAtMost(7)
        if (cappedIndex > 0) delay(cappedIndex * ForgixMotionSpecs.STAGGER_STEP_MS)
        visible = true
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(
            animationSpec = tween(
                durationMillis = ForgixMotionSpecs.ENTRANCE_DURATION_MS,
                easing = ForgixMotionSpecs.StandardEase
            )
        ) + slideInVertically(
            animationSpec = tween(
                durationMillis = ForgixMotionSpecs.ENTRANCE_DURATION_MS,
                easing = ForgixMotionSpecs.StandardEase
            ),
            initialOffsetY = { (it * 0.14f).toInt().coerceIn(8, 36) }
        )
    ) {
        content()
    }
}

/**
 * Smoothly animates a REAL integer metric counter (e.g. task count, workspace count).
 * Never synthesizes fake values.
 */
@Composable
fun ForgixAnimatedCounter(
    value: Int,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    val animated by animateIntAsState(
        targetValue = value,
        animationSpec = if (motionEnabled) {
            tween(durationMillis = 320, easing = FastOutSlowInEasing)
        } else {
            snap()
        },
        label = "forgixCounter"
    )
    Text(
        text = animated.toString(),
        style = style,
        color = color,
        modifier = modifier
    )
}

/**
 * Smooth determinate or indeterminate progress indicator for real processing tasks.
 */
@Composable
fun ForgixAnimatedProgressBar(
    progressFraction: Float?,
    modifier: Modifier = Modifier
) {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    if (progressFraction != null) {
        val clamped = progressFraction.coerceIn(0f, 1f)
        val animated by animateFloatAsState(
            targetValue = clamped,
            animationSpec = if (motionEnabled) {
                tween(durationMillis = 220, easing = ForgixMotionSpecs.StandardEase)
            } else {
                snap()
            },
            label = "forgixProgress"
        )
        LinearProgressIndicator(
            progress = { animated },
            modifier = modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
        )
    } else {
        LinearProgressIndicator(
            modifier = modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
        )
    }
}

/**
 * Lightweight alpha-pulsing placeholder bar for loading states (static when reduced motion is on).
 */
@Composable
fun ForgixPlaceholderBar(
    height: Dp = 14.dp,
    widthFraction: Float = 1f,
    modifier: Modifier = Modifier
) {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    val alpha = if (motionEnabled) {
        val infinite = rememberInfiniteTransition(label = "placeholderPulse")
        val a by infinite.animateFloat(
            initialValue = 0.28f,
            targetValue = 0.56f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 820, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "placeholderAlpha"
        )
        a
    } else {
        0.38f
    }
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = alpha)
    Box(
        modifier = modifier
            .fillMaxWidth(widthFraction)
            .height(height)
            .clip(RoundedCornerShape(6.dp))
            .background(baseColor)
    )
}

@Composable
internal fun animateForgixColor(target: Color, motionEnabled: Boolean): Color {
    val color by animateColorAsState(
        targetValue = target,
        animationSpec = if (motionEnabled) {
            tween(durationMillis = ForgixMotionSpecs.COLOR_DURATION_MS, easing = ForgixMotionSpecs.StandardEase)
        } else {
            snap()
        },
        label = "forgixThemeColor"
    )
    return color
}
