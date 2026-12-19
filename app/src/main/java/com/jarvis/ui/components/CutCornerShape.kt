package com.jarvis.ui.components

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * Jarvis HUD panellərindəki "kəsik künc" effekti.
 * CSS qarşılığı: clip-path: polygon(0 0, calc(100% - N) 0, 100% N, 100% 100%, N 100%, 0 calc(100% - N))
 *
 * @param cut kəsiyin ölçüsü (px, Density ilə scale olunmur — lazım olsa .dp.toPx() ötürün)
 */
class CutCornerShape(private val cut: Float = 24f) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val c = cut.coerceAtMost(minOf(size.width, size.height) / 2f)
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width - c, 0f)
            lineTo(size.width, c)
            lineTo(size.width, size.height)
            lineTo(c, size.height)
            lineTo(0f, size.height - c)
            close()
        }
        return Outline.Generic(path)
    }
}
