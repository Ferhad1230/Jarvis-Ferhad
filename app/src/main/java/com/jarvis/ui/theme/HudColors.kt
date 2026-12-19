package com.jarvis.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Jarvis / Mark-2 HUD rəng palitrası.
 * web/src/mark2/mark2.css-dəki CSS dəyişənlərinin (--m2, --m2-dim və s.) birbaşa qarşılığıdır.
 */
object HudColors {
    val Background = Color(0xFF01060D)
    val Accent = Color(0xFF3FB8FF)        // --m2
    val AccentHi = Color(0xFFC8F1FF)      // --m2-hi
    val AccentDim = Color(0x473FB8FF)     // --m2-dim  (~28% alpha)
    val AccentFaint = Color(0x1A3FB8FF)   // --m2-faint (~10% alpha)
    val Warn = Color(0xFFFFB547)          // --m2-warn
    val Bad = Color(0xFFFF5D5D)           // --m2-bad
    val Ok = Color(0xFF5DFFB0)            // --m2-ok
    val TextPrimary = Color(0xFFCDEFFF)
    val TextBright = Color(0xFFE9F9FF)
}
