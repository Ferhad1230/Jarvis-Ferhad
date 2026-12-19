package com.jarvis.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.ui.theme.HudColors

/**
 * mark2.css: .m2-btn / .m2-btn .spin — dairəvi HUD düyməsi, nazik fırlanan halqa ilə.
 * Basılı olanda (CSS: .m2-btn:hover .spin) fırlanma sürəti artır (14s -> 3s dövrə).
 *
 * `icon`: (Modifier, tint rəngi) alıb ikonu özü çəkən composable — bax HudIcons.kt.
 * Bununla material-icons-extended asılılığına ehtiyac qalmır.
 */
@Composable
fun HudButton(
    icon: @Composable (Modifier, Color) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    big: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val durationMs = if (pressed) 3000 else 14000

    val transition = rememberInfiniteTransition(label = "btnSpin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMs, easing = LinearEasing)),
        label = "spinAngle"
    )

    val btnSize: Dp = if (big) 84.dp else 62.dp
    val iconSize: Dp = if (big) 30.dp else 24.dp
    val ringColor = if (active) HudColors.Ok else HudColors.Accent

    Box(
        modifier = modifier
            .size(btnSize)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(btnSize)) {
            val strokeWidth = 1.5.dp.toPx()
            drawCircle(
                color = HudColors.AccentDim,
                radius = size.minDimension / 2 - strokeWidth,
                style = Stroke(width = strokeWidth)
            )
            rotate(angle) {
                drawArc(
                    color = ringColor,
                    startAngle = 0f,
                    sweepAngle = 70f,
                    useCenter = false,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
        icon(Modifier.size(iconSize), Color(0xFFDFF6FF))
    }
}
