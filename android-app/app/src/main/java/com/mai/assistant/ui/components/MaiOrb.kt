package com.mai.assistant.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.data.OrbState
import com.mai.assistant.ui.theme.MaiColors

/**
 * Low-RAM Canvas pulse orb for Redmi 12 5G. Animates only alpha/scale during listening or thinking.
 */
@Composable
fun MaiOrb(
    state: OrbState,
    size: Dp = 92.dp,
    label: String = "MAi",
    onClick: () -> Unit,
) {
    val active = state == OrbState.LISTENING || state == OrbState.THINKING || state == OrbState.SPEAKING
    val transition = rememberInfiniteTransition(label = "orbPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = if (active) 1.12f else 0.98f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state == OrbState.LISTENING) 650 else 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseValue",
    )

    Box(
        modifier = Modifier
            .size(size)
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val baseRadius = this.size.minDimension / 2f
            val ringColor = when (state) {
                OrbState.LISTENING -> MaiColors.Cyan
                OrbState.THINKING -> MaiColors.CyanDeep
                OrbState.SPEAKING -> MaiColors.Success
                OrbState.IDLE -> MaiColors.Cyan.copy(alpha = 0.5f)
            }
            // Outer subtle animated ring
            drawCircle(
                color = ringColor.copy(alpha = if (active) 0.55f else 0.25f),
                radius = baseRadius * pulse * 0.92f,
                style = Stroke(width = 2.dp.toPx()),
            )
            // Soft radial core
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = 0.35f),
                        MaiColors.Card,
                        MaiColors.Background,
                    ),
                    radius = baseRadius * 0.8f,
                ),
                radius = baseRadius * 0.78f,
            )
            drawCircle(
                color = ringColor.copy(alpha = 0.8f),
                radius = baseRadius * 0.74f,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
        Text(
            text = when (state) {
                OrbState.LISTENING -> "REC"
                OrbState.THINKING -> "..."
                OrbState.SPEAKING -> "SPK"
                OrbState.IDLE -> label
            },
            color = MaiColors.Cyan,
            fontWeight = FontWeight.Bold,
            fontSize = if (size >= 72.dp) 15.sp else 10.sp,
            softWrap = false,
            maxLines = 1,
        )
    }
}
