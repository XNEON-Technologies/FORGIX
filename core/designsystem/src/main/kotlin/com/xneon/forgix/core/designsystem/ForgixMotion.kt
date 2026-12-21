package com.xneon.forgix.core.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lightweight, GPU-friendly motion tokens for XNEON FORGIX.
 * All helpers automatically respect [LocalForgixMotionEnabled] (Settings -> Animations & Transitions)
 * and avoid per-card snapshot allocations or infinite redraw loops during scrolling.
 */
object ForgixMotionSpecs {
    const val SCREEN_DURATION_MS = 190
    const val TAB_DURATION_MS = 120

    val StandardEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val ExitEase = CubicBezierEasing(0.4f, 0f, 1f, 1f)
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
            tween(durationMillis = 220, easing = FastOutSlowInEasing)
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
                tween(durationMillis = 160, easing = ForgixMotionSpecs.StandardEase)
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
 * Zero-overhead static skeleton bar for loading states (avoids GPU redraw overhead while I/O runs).
 */
@Composable
fun ForgixPlaceholderBar(
    height: Dp = 14.dp,
    widthFraction: Float = 1f,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth(widthFraction)
            .height(height)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
    )
}
