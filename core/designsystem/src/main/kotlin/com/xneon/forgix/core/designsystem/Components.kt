package com.xneon.forgix.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xneon.forgix.core.model.ModuleAvailability
import com.xneon.forgix.core.model.ModuleId
import com.xneon.forgix.core.model.TaskStatus

fun moduleIconFor(id: ModuleId): ImageVector = when (id) {
    ModuleId.BOOTFORGE -> Icons.Outlined.Memory
    ModuleId.IMAGEFORGE -> Icons.Outlined.Storage
    ModuleId.PAYLOADFORGE -> Icons.Outlined.Inventory2
    ModuleId.PARTITIONFORGE -> Icons.Outlined.Layers
    ModuleId.FIRMWAREFORGE -> Icons.Outlined.Build
    ModuleId.ARCHIVEFORGE -> Icons.Outlined.Archive
    ModuleId.DROIDDOCTOR -> Icons.Outlined.HealthAndSafety
    ModuleId.DROIDTERMINAL -> Icons.Outlined.Terminal
    ModuleId.ROMWORKSPACE -> Icons.Outlined.FolderOpen
}

@Composable
fun ForgixCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color = ForgixThemeTokens.semantic.border,
    animateSize: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = MaterialTheme.shapes.medium
    val spacing = ForgixThemeTokens.spacing
    val motionEnabled = ForgixThemeTokens.motionEnabled
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedContainer by animateColorAsState(
        targetValue = containerColor,
        animationSpec = if (motionEnabled) tween(ForgixMotionSpecs.COLOR_DURATION_MS, easing = ForgixMotionSpecs.StandardEase) else snap(),
        label = "cardContainer"
    )
    val resolvedBorder by animateColorAsState(
        targetValue = borderColor,
        animationSpec = if (motionEnabled) tween(ForgixMotionSpecs.COLOR_DURATION_MS, easing = ForgixMotionSpecs.StandardEase) else snap(),
        label = "cardBorder"
    )

    val clickModifier = if (onClick != null) {
        Modifier
            .forgixPressScale(interactionSource)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick
            )
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(clickModifier),
        shape = shape,
        color = resolvedContainer,
        border = BorderStroke(1.dp, resolvedBorder)
    ) {
        Column(
            modifier = Modifier
                .then(
                    if (animateSize && motionEnabled) {
                        Modifier.animateContentSize(
                            animationSpec = tween(200, easing = ForgixMotionSpecs.StandardEase)
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(spacing.cardPadding),
            content = content
        )
    }
}

@Composable
fun ForgixSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (actionLabel != null && onActionClick != null) {
            TextButton(onClick = onActionClick) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun ForgixStatusPill(
    label: String,
    foreground: Color,
    background: Color,
    modifier: Modifier = Modifier
) {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    val fg by animateColorAsState(
        targetValue = foreground,
        animationSpec = if (motionEnabled) tween(ForgixMotionSpecs.COLOR_DURATION_MS, easing = ForgixMotionSpecs.StandardEase) else snap(),
        label = "pillFg"
    )
    val bg by animateColorAsState(
        targetValue = background,
        animationSpec = if (motionEnabled) tween(ForgixMotionSpecs.COLOR_DURATION_MS, easing = ForgixMotionSpecs.StandardEase) else snap(),
        label = "pillBg"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun ModuleAvailabilityPill(availability: ModuleAvailability, modifier: Modifier = Modifier) {
    val sem = ForgixThemeTokens.semantic
    val (fg, bg) = when (availability) {
        ModuleAvailability.AVAILABLE -> sem.success to sem.successContainer
        ModuleAvailability.INSPECT_ONLY -> sem.info to sem.infoContainer
        ModuleAvailability.PLANNED -> sem.warning to sem.warningContainer
    }
    ForgixStatusPill(label = availability.label, foreground = fg, background = bg, modifier = modifier)
}

@Composable
fun TaskStatusPill(status: TaskStatus, modifier: Modifier = Modifier) {
    val sem = ForgixThemeTokens.semantic
    val (fg, bg) = when (status) {
        TaskStatus.RUNNING -> sem.info to sem.infoContainer
        TaskStatus.QUEUED -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
        TaskStatus.COMPLETED -> sem.success to sem.successContainer
        TaskStatus.FAILED -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
        TaskStatus.CANCELLED -> sem.warning to sem.warningContainer
    }
    ForgixStatusPill(label = status.label, foreground = fg, background = bg, modifier = modifier)
}

@Composable
fun ForgixMetricRow(
    label: String,
    value: String,
    monospaceValue: Boolean = false,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.42f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = if (monospaceValue) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = ForgixThemeTokens.monoFamily)
            } else {
                MaterialTheme.typography.bodySmall
            },
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.58f)
        )
    }
}

@Composable
fun ForgixEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    ForgixCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onActionClick != null) {
                Spacer(modifier = Modifier.height(14.dp))
                Button(onClick = onActionClick) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
fun ForgixLoadingState(
    message: String = "Loading…",
    modifier: Modifier = Modifier
) {
    val spacing = ForgixThemeTokens.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.screenHorizontal, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        ForgixCard {
            ForgixPlaceholderBar(height = 14.dp, widthFraction = 0.55f)
            Spacer(modifier = Modifier.height(8.dp))
            ForgixPlaceholderBar(height = 12.dp, widthFraction = 0.92f)
            Spacer(modifier = Modifier.height(6.dp))
            ForgixPlaceholderBar(height = 12.dp, widthFraction = 0.70f)
        }
        ForgixCard {
            ForgixPlaceholderBar(height = 14.dp, widthFraction = 0.42f)
            Spacer(modifier = Modifier.height(8.dp))
            ForgixPlaceholderBar(height = 12.dp, widthFraction = 0.85f)
        }
    }
}

@Composable
fun ForgixErrorState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null
) {
    ForgixCard(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (retryLabel != null && onRetry != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    TextButton(onClick = onRetry) {
                        Text(retryLabel)
                    }
                }
            }
        }
    }
}

@Composable
fun ForgixConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean = false,
    dismissLabel: String = "Cancel",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val motionEnabled = ForgixThemeTokens.motionEnabled
    var appeared by remember { mutableStateOf(!motionEnabled) }
    LaunchedEffect(Unit) { appeared = true }
    val scale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.94f,
        animationSpec = if (motionEnabled) ForgixMotionSpecs.PressSpring else snap(),
        label = "dialogScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = if (motionEnabled) tween(160, easing = ForgixMotionSpecs.StandardEase) else snap(),
        label = "dialogAlpha"
    )
    AlertDialog(
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
            this.alpha = alpha
        },
        onDismissRequest = onDismiss,
        title = { Text(text = title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(text = message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (destructive) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(dismissLabel)
            }
        }
    )
}
