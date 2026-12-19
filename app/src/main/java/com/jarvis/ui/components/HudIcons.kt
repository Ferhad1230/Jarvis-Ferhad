package com.jarvis.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * `material-icons-extended` asılılığı tələb etməmək üçün sadə, özünəkafi
 * HUD ikonları — birbaşa Canvas üzərində çəkilir, heç bir əlavə Gradle
 * asılılığı lazım deyil.
 */
object HudIcons {

    @Composable
    fun Mic(modifier: Modifier = Modifier, tint: Color = Color.White) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = w * 0.1f
            val capsuleWidth = w * 0.34f
            drawRoundRect(
                color = tint,
                topLeft = Offset((w - capsuleWidth) / 2f, h * 0.06f),
                size = Size(capsuleWidth, h * 0.46f),
                cornerRadius = CornerRadius(capsuleWidth / 2f, capsuleWidth / 2f)
            )
            drawArc(
                color = tint,
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
                topLeft = Offset(w * 0.16f, h * 0.24f),
                size = Size(w * 0.68f, h * 0.52f)
            )
            drawLine(
                color = tint,
                start = Offset(w / 2f, h * 0.76f),
                end = Offset(w / 2f, h * 0.92f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(w * 0.3f, h * 0.92f),
                end = Offset(w * 0.7f, h * 0.92f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }

    @Composable
    fun Eye(modifier: Modifier = Modifier, tint: Color = Color.White) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = w * 0.08f
            drawArc(
                color = tint,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
                topLeft = Offset(w * 0.05f, h * 0.15f),
                size = Size(w * 0.9f, h * 0.7f)
            )
            drawArc(
                color = tint,
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
                topLeft = Offset(w * 0.05f, h * 0.15f),
                size = Size(w * 0.9f, h * 0.7f)
            )
            drawCircle(color = tint, radius = w * 0.14f, center = Offset(w / 2f, h / 2f))
        }
    }

    @Composable
    fun Send(modifier: Modifier = Modifier, tint: Color = Color.White) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.08f, h * 0.5f)
                lineTo(w * 0.92f, h * 0.12f)
                lineTo(w * 0.68f, h * 0.5f)
                lineTo(w * 0.92f, h * 0.88f)
                close()
            }
            drawPath(path = path, color = tint)
        }
    }

    @Composable
    fun Power(modifier: Modifier = Modifier, tint: Color = Color.White) {
        Canvas(modifier = modifier) {
            val w = size.width
            val h = size.height
            val stroke = w * 0.1f
            drawArc(
                color = tint,
                startAngle = -240f,
                sweepAngle = 300f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
                topLeft = Offset(w * 0.1f, h * 0.1f),
                size = Size(w * 0.8f, h * 0.8f)
            )
            drawLine(
                color = tint,
                start = Offset(w / 2f, h * 0.05f),
                end = Offset(w / 2f, h * 0.5f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}
