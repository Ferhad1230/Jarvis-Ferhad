package com.jarvis.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * mark2.css: .m2-scan + @keyframes m2-scanline — yuxarıdan aşağıya tsiklik axan
 * holoqram zolağı. Ekranın üstünə (BlendMode.Screen ilə) çəkilir.
 */
@Composable
fun ScanlineOverlay(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "scanline")
    val offset by transition.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3000, easing = LinearEasing)
        ),
        label = "scanlineOffset"
    )
    Canvas(modifier = modifier) {
        val bandHeight = size.height * 0.08f
        val y = offset * size.height
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0x5978DCFF),
                    Color.Transparent
                ),
                startY = y - bandHeight,
                endY = y + bandHeight
            ),
            blendMode = BlendMode.Screen
        )
    }
}
