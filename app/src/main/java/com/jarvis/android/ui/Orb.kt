package com.jarvis.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import com.jarvis.android.core.JState
import kotlin.math.*

@Composable
fun Orb(state: JState, micLevel: () -> Float, outLevel: () -> Float, modifier: Modifier = Modifier) {
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame = it } }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val t = frame / 1_000_000_000.0
            val c = Offset(size.width / 2, size.height / 2)
            val r = min(size.width, size.height) * .40f
            if (r <= 0f) return@Canvas
            val level = when (state) {
                JState.SPEAKING -> outLevel()
                JState.LISTENING -> micLevel()
                else -> 0f
            }.coerceIn(0f, 1f)
            val cyan = Color(0xFF62E6FF)
            val breath = (.5 + .5 * sin(t * 1.6)).toFloat()
            drawCircle(Brush.radialGradient(listOf(cyan.copy(alpha = .16f + .08f * breath), Color.Transparent), c, r * 1.3f), r * 1.3f, c)
            drawCircle(Brush.radialGradient(listOf(cyan.copy(alpha = .27f + level * .18f), Color.Transparent), c, r * 1.22f), r * 1.22f, c)
            drawCircle(cyan.copy(alpha = .45f), r, c, style = Stroke(1f))
            drawCircle(Color(0xFF1B9CCA).copy(alpha = .85f), r * .94f, c,
                style = Stroke(r * .035f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(r * .09f, r * .045f), (t * 12 % 10000).toFloat())))
            for (i in 0 until 4) {
                val rr = r * (.82f - i * .09f)
                val angle = (t * (15 + i * 12) * (if (i % 2 == 0) 1 else -1) % 360).toFloat()
                for (j in 0 until 3) drawArc(cyan.copy(alpha = .72f - i * .1f), angle + j * 120, 68f, false,
                    Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(if (i == 0) 2.5f else 1.5f))
            }
            val core = r * .49f
            drawCircle(Brush.radialGradient(listOf(Color(0xFF2389A5), Color(0xFF07374D), Color(0xFF061C31)), c, core), core, c)
            for (i in 0 until 72) {
                val a = i * PI * 2 / 72 + t * .05
                val inner = core * .72f
                val outer = core * .97f
                drawLine(cyan.copy(alpha = .18f),
                    Offset(c.x + cos(a).toFloat() * inner, c.y + sin(a).toFloat() * inner),
                    Offset(c.x + cos(a).toFloat() * outer, c.y + sin(a).toFloat() * outer), 1f)
            }
            for (i in 1..6) drawCircle(cyan.copy(alpha = .15f), core * i / 6, c, style = Stroke(1f))
            for (i in 0 until 48) {
                val a = i * PI * 2 / 48 + t * .12
                val rr = r * (.68 + .38 * ((i * 37 % 47) / 47.0))
                val p = Offset(c.x + (cos(a) * rr).toFloat(), c.y + (sin(a) * rr).toFloat())
                drawCircle(cyan.copy(alpha = .3f + .5f * abs(sin(t * 1.5 + i)).toFloat()), if (i % 7 == 0) 3f else 1.5f, p)
            }
            drawCircle(cyan, core, c, style = Stroke(1.5f))
        }
        HudLabel("J", Color(0xFFB4F8FF), 38, true)
    }
}

