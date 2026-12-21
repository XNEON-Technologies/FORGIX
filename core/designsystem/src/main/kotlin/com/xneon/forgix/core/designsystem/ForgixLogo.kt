package com.xneon.forgix.core.designsystem

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Geometric XNEON FORGIX emblem cached via [drawWithCache] so Path/Stroke objects
 * are allocated only when layout size changes (zero draw-frame allocation).
 */
@Composable
fun ForgixLogo(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    frameColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Spacer(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val w = this.size.width
                val h = this.size.height
                val strokeWidth = (minOf(w, h) * 0.085f).coerceAtLeast(1.8f)

                val hex = Path().apply {
                    moveTo(w * 0.50f, h * 0.07f)
                    lineTo(w * 0.90f, h * 0.28f)
                    lineTo(w * 0.90f, h * 0.72f)
                    lineTo(w * 0.50f, h * 0.93f)
                    lineTo(w * 0.10f, h * 0.72f)
                    lineTo(w * 0.10f, h * 0.28f)
                    close()
                }
                val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Square, join = StrokeJoin.Miter)

                val core = Path().apply {
                    moveTo(w * 0.34f, h * 0.73f)
                    lineTo(w * 0.34f, h * 0.29f)
                    lineTo(w * 0.70f, h * 0.29f)
                    lineTo(w * 0.64f, h * 0.42f)
                    lineTo(w * 0.48f, h * 0.42f)
                    lineTo(w * 0.48f, h * 0.50f)
                    lineTo(w * 0.63f, h * 0.50f)
                    lineTo(w * 0.58f, h * 0.61f)
                    lineTo(w * 0.48f, h * 0.61f)
                    lineTo(w * 0.48f, h * 0.73f)
                    close()
                }
                val dotRadius = (minOf(w, h) * 0.036f).coerceAtLeast(1.2f)
                val dotCenter = Offset(w * 0.72f, h * 0.68f)
                val tintedFrame = frameColor.copy(alpha = 0.88f)

                onDrawBehind {
                    drawPath(path = hex, color = tintedFrame, style = stroke)
                    drawPath(path = core, color = accentColor)
                    drawCircle(color = accentColor, radius = dotRadius, center = dotCenter)
                }
            }
    )
}
