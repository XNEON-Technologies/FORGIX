package com.xneon.forgix.core.designsystem

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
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
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight, GPU-friendly motion tokens for XNEON FORGIX tuned for 60Hz, 90Hz, and 120Hz displays.
 * All helpers honor [LocalForgixMotionEnabled] (Settings -> Animations & Transitions)
 * and avoid nested redraw storms during background I/O.
 */
object ForgixMotionSpecs {
    const val SCREEN_DURATION_MS = 200
    const val TAB_DURATION_MS = 140
    const val THEME_COLOR_MS = 180
    const val STATE_SWAP_MS = 170

    val StandardEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val ExitEase = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    fun <T> responsiveSpring() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )
}

data class FrameMetricsSnapshot(
    val refreshRateHz: Float,
    val totalFrames: Long,
    val jankyFrames: Long,
    val lastFrameMs: Double,
    val maxFrameMs: Double
) {
    val jankPercent: Float
        get() = if (totalFrames <= 0L) 0f else (jankyFrames.toFloat() * 100f / totalFrames.toFloat())
}

/**
 * Zero-allocation local frame timing monitor fed by Android Window.OnFrameMetricsAvailableListener.
 */
object ForgixFrameDiagnostics {
    @Volatile
    var refreshRateHz: Float = 60f
        private set

    private val totalFrames = AtomicLong(0L)
    private val jankyFrames = AtomicLong(0L)
    private val lastFrameNanos = AtomicLong(0L)
    private val maxFrameNanos = AtomicLong(0L)

    fun updateRefreshRate(hz: Float) {
        if (hz >= 30f && hz <= 240f) {
            refreshRateHz = hz
        }
    }

    fun recordFrame(totalDurationNanos: Long) {
        if (totalDurationNanos <= 0L) return
        totalFrames.incrementAndGet()
        lastFrameNanos.set(totalDurationNanos)
        val budgetNanos = (1_000_000_000.0 / refreshRateHz.coerceAtLeast(30f)).toLong()
        if (totalDurationNanos > budgetNanos) {
            jankyFrames.incrementAndGet()
        }
        while (true) {
            val prev = maxFrameNanos.get()
            if (totalDurationNanos <= prev || maxFrameNanos.compareAndSet(prev, totalDurationNanos)) break
        }
    }

    fun snapshot(): FrameMetricsSnapshot = FrameMetricsSnapshot(
        refreshRateHz = refreshRateHz,
        totalFrames = totalFrames.get(),
        jankyFrames = jankyFrames.get(),
        lastFrameMs = lastFrameNanos.get() / 1_000_000.0,
        maxFrameMs = maxFrameNanos.get() / 1_000_000.0
    )

    fun reset() {
        totalFrames.set(0L)
        jankyFrames.set(0L)
        lastFrameNanos.set(0L)
        maxFrameNanos.set(0L)
    }
}

/**
 * Smooth AnimatedContent state container (Loading / Error / Empty / Content) respecting reduced-motion.
 */
@Composable
fun <T> ForgixAnimatedStateContent(
    targetState: T,
    modifier: Modifier = Modifier,
    contentKey: (T) -> Any? = { it },
    label: String = "forgixStateSwap",
    content: @Composable (T) -> Unit
) {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        contentKey = contentKey,
        transitionSpec = {
            if (!motionEnabled) {
                ContentTransform(fadeIn(snap()), fadeOut(snap()))
            } else {
                (fadeIn(tween(ForgixMotionSpecs.STATE_SWAP_MS, easing = ForgixMotionSpecs.StandardEase)) +
                    scaleIn(
                        initialScale = 0.985f,
                        animationSpec = tween(ForgixMotionSpecs.STATE_SWAP_MS, easing = ForgixMotionSpecs.StandardEase)
                    )).togetherWith(
                    fadeOut(tween(110, easing = ForgixMotionSpecs.ExitEase))
                )
            }
        },
        label = label,
        content = { state -> content(state) }
    )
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
