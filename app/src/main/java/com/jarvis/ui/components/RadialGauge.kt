package com.jarvis.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ui.theme.HudColors

/**
 * mark2.css: .m2-ring / .o-ring + .o-fill — dəyəri halqa şəklində göstərən qauge.
 */
@Composable
fun RadialGauge(
    label: String,
    value: Float, // 0f..1f
    valueText: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false
) {
    Box(modifier = modifier.size(100.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(100.dp)) {
            val stroke = 6.dp.toPx()
            drawArc(
                color = HudColors.AccentFaint,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round)
            )
            drawArc(
                color = if (danger) HudColors.Bad else HudColors.Accent,
                startAngle = -90f,
                sweepAngle = 360f * value.coerceIn(0f, 1f),
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round)
            )
        }
        Text(
            text = valueText,
            color = HudColors.TextBright,
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp
        )
    }
}
