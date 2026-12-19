package com.jarvis.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Mono = FontFamily.Monospace

fun Modifier.dashboardBackground(): Modifier = background(Hud.BG).drawBehind {
    val step = 38.dp.toPx()
    val grid = Hud.MID.copy(alpha = 0.13f)
    var x = 0f
    while (x < size.width) {
        drawLine(grid, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        x += step
    }
    var y = 0f
    while (y < size.height) {
        drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        y += step
    }
}

/** ui.py `_bracket`: panel + 4 küncdə L-xətlər (bl=12, qalınlıq 2). */
fun Modifier.bracketPanel(color: Color = Hud.PRI, fill: Color = Hud.PANEL): Modifier = this
    .background(Brush.linearGradient(listOf(fill, Hud.DIMMER)))
    .drawBehind {
        val bl = 12.dp.toPx()
        val w = 2.dp.toPx()
        val thin = 1.dp.toPx()
        drawRect(Hud.DIM, style = Stroke(thin))
        drawLine(Hud.MID.copy(alpha = 0.45f), Offset(0f, thin), Offset(size.width, thin), thin)
        val c = color
        fun l(a: Offset, b: Offset) = drawLine(c, a, b, w)
        val W = size.width
        val H = size.height
        l(Offset(0f, 0f), Offset(bl, 0f)); l(Offset(0f, 0f), Offset(0f, bl))
        l(Offset(W, 0f), Offset(W - bl, 0f)); l(Offset(W, 0f), Offset(W, bl))
        l(Offset(0f, H), Offset(bl, H)); l(Offset(0f, H), Offset(0f, H - bl))
        l(Offset(W, H), Offset(W - bl, H)); l(Offset(W, H), Offset(W, H - bl))
    }

@Composable
fun HudLabel(text: String, color: Color = Hud.PRI, size: Int = 11, bold: Boolean = false, modifier: Modifier = Modifier) {
    Text(
        text, color = color, fontFamily = Mono, fontSize = size.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, modifier = modifier,
    )
}

/** SİSTEM/ZAMAN/HAVA kartları (başlıq + altında xətt). */
@Composable
fun InfoCard(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.bracketPanel().padding(10.dp)) {
        HudLabel(title, Hud.PRI, 10, true)
        Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(Hud.MID))
        content()
    }
}

@Composable
fun StateBadge(label: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.bracketPanel(color).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Box(Modifier.size(6.dp))
        HudLabel(label, color, 11, true)
    }
}

@Composable
fun HudButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    color: Color = Hud.PRI, active: Boolean = false,
) {
    OutlinedButton(
        onClick = onClick, modifier = modifier,
        border = BorderStroke(1.dp, if (active) color else Hud.MID),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        shape = androidx.compose.ui.graphics.RectangleShape,
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
            containerColor = if (active) color.copy(alpha = 0.18f) else Hud.PANEL,
            contentColor = if (active) color else Hud.TEXT,
        ),
    ) { HudLabel(text, if (active) color else Hud.TEXT, 11, true) }
}

@Composable
fun HudField(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier,
    secret: Boolean = false, singleLine: Boolean = true, onDone: (() -> Unit)? = null,
) {
    Box(modifier.bracketPanel(Hud.MID, Hud.DIMMER).padding(horizontal = 10.dp, vertical = 8.dp)) {
        if (value.isEmpty()) HudLabel(hint, Hud.MID, 12)
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = singleLine,
            textStyle = TextStyle(color = Hud.TEXT, fontFamily = Mono, fontSize = 13.sp),
            cursorBrush = SolidColor(Hud.PRI),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                imeAction = if (onDone != null) androidx.compose.ui.text.input.ImeAction.Send
                else androidx.compose.ui.text.input.ImeAction.Default,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { onDone?.invoke() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun Chip(text: String, color: Color, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.bracketPanel(color)
            .let { if (onClick != null) it.clickable { onClick() } else it }
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) { HudLabel(text, color, 10, true) }
}

@Composable
fun SpacerH(h: Int) = Box(Modifier.height(h.dp))
@Composable
fun SpacerW(w: Int) = Box(Modifier.size(w.dp))
@Composable
fun RowSpaced(content: @Composable () -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { content() }
