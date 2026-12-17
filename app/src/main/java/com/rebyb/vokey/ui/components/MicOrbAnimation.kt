package com.rebyb.vokey.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rebyb.vokey.ui.AssistantStatus
import com.rebyb.vokey.ui.theme.VokeyPrimary
import com.rebyb.vokey.ui.theme.VokeySecondary
import com.rebyb.vokey.ui.theme.VokeySuccess
import com.rebyb.vokey.ui.theme.VokeySurfaceElevated

/**
 * Large animated microphone centerpiece reflecting the current AssistantStatus.
 */
@Composable
fun MicOrbAnimation(
    status: AssistantStatus,
    rmsLevel: Float = 0f,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val targetColor by animateColorAsState(
        targetValue = when (status) {
            AssistantStatus.SLEEPING -> Color(0xFF64748B)
            AssistantStatus.LISTENING -> VokeyPrimary
            AssistantStatus.THINKING -> VokeySecondary
            AssistantStatus.SPEAKING -> VokeySuccess
        },
        animationSpec = tween(durationMillis = 350),
        label = "orbAccentColor"
    )

    val transition = rememberInfiniteTransition(label = "micOrbTransition")

    val pulseScale by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = if (status == AssistantStatus.SLEEPING) 0.94f else 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (status) {
                    AssistantStatus.SLEEPING -> 2600
                    AssistantStatus.LISTENING -> 1100
                    AssistantStatus.THINKING -> 900
                    AssistantStatus.SPEAKING -> 750
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    val rippleProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rippleProgress"
    )

    val rotationAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "thinkingRotation"
    )

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .size(196.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = "Assistant microphone orb, status ${status.label}"
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(196.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.28f

            if (status != AssistantStatus.SLEEPING) {
                val rippleRadius = baseRadius + (size.minDimension * 0.20f) * rippleProgress
                val rippleAlpha = (1f - rippleProgress) * 0.35f
                drawCircle(
                    color = targetColor.copy(alpha = rippleAlpha),
                    radius = rippleRadius,
                    center = center,
                    style = Stroke(width = 3.dp.toPx())
                )
            }

            // Outer breathing glow boosted by live microphone RMS level when listening
            val effectiveScale = if (status == AssistantStatus.LISTENING) {
                pulseScale + (rmsLevel.coerceIn(0f, 1f) * 0.25f)
            } else {
                pulseScale
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        targetColor.copy(alpha = if (status == AssistantStatus.SLEEPING) 0.14f else 0.32f),
                        targetColor.copy(alpha = 0f)
                    ),
                    center = center,
                    radius = baseRadius * effectiveScale * 1.45f
                ),
                radius = baseRadius * effectiveScale * 1.45f,
                center = center
            )

            // Thinking spinner arc
            if (status == AssistantStatus.THINKING) {
                val arcRadius = baseRadius * 1.24f
                drawArc(
                    color = targetColor,
                    startAngle = rotationAngle,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                    size = Size(arcRadius * 2f, arcRadius * 2f),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Core orb disc
            drawCircle(
                color = VokeySurfaceElevated,
                radius = baseRadius,
                center = center
            )
            drawCircle(
                color = targetColor,
                radius = baseRadius,
                center = center,
                style = Stroke(width = 2.5.dp.toPx())
            )

            // Crisp microphone glyph drawn in vector primitives
            val capsuleWidth = baseRadius * 0.38f
            val capsuleHeight = baseRadius * 0.68f
            val capsuleTop = center.y - capsuleHeight * 0.62f
            drawRoundRect(
                color = targetColor,
                topLeft = Offset(center.x - capsuleWidth / 2f, capsuleTop),
                size = Size(capsuleWidth, capsuleHeight),
                cornerRadius = CornerRadius(capsuleWidth / 2f, capsuleWidth / 2f)
            )

            val cradleRadius = capsuleWidth * 0.85f
            val cradleCenterY = capsuleTop + capsuleHeight - capsuleWidth * 0.38f
            drawArc(
                color = targetColor,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(center.x - cradleRadius, cradleCenterY - cradleRadius),
                size = Size(cradleRadius * 2f, cradleRadius * 2f),
                style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round)
            )

            val stemTop = cradleCenterY + cradleRadius
            val stemBottom = stemTop + baseRadius * 0.22f
            drawLine(
                color = targetColor,
                start = Offset(center.x, stemTop),
                end = Offset(center.x, stemBottom),
                strokeWidth = 2.8.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = targetColor,
                start = Offset(center.x - cradleRadius * 0.6f, stemBottom),
                end = Offset(center.x + cradleRadius * 0.6f, stemBottom),
                strokeWidth = 2.8.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}
