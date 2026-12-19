package com.jarvis.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.jarvis.android.core.JState

/** ui.py palitrasının birə-bir portu. */
object Hud {
    val BG = Color(0xFF071014)
    val PRI = Color(0xFF83DCE4)
    val ORG = Color(0xFFFF6600)
    val ORG2 = Color(0xFFFF9900)
    val MID = Color(0xFF397684)
    val DIM = Color(0xFF24434B)
    val DIMMER = Color(0xFF091419)
    val TEXT = Color(0xFFBDE6EB)
    val PANEL = Color(0xFF102128)
    val GREEN = Color(0xFF00E5A8)
    val RED = Color(0xFFFF3344)
    val MUTED = Color(0xFFCC2255)
    val BLUE = Color(0xFF4F9BFF)
    val GOLD = Color(0xFFFFC857)

    const val SYSTEM_NAME = "J.A.R.V.I.S"

    fun stateColor(s: JState): Color = when (s) {
        JState.LISTENING -> GREEN
        JState.SPEAKING -> BLUE
        JState.THINKING -> GOLD
        JState.MUTED -> MUTED
        JState.PAUSED -> MID
        JState.INITIALISING, JState.ERROR -> RED
    }

    /** ORB_COLORS (RGB) */
    fun orbColor(s: JState): Color = when (s) {
        JState.LISTENING -> Color(0, 255, 136)
        JState.SPEAKING -> Color(68, 136, 255)
        JState.THINKING -> Color(255, 204, 0)
        JState.MUTED -> Color(200, 30, 80)
        JState.PAUSED -> Color(30, 60, 55)
        JState.ERROR, JState.INITIALISING -> Color(255, 51, 68)
    }
}

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Hud.PRI, onPrimary = Hud.BG, secondary = Hud.ORG, background = Hud.BG,
            surface = Hud.PANEL, onSurface = Hud.TEXT, onBackground = Hud.TEXT, error = Hud.RED,
        ),
        content = content,
    )
}
