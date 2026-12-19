package com.jarvis.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.jarvis.ui.theme.HudColors

/**
 * mark2.css: .m2-clock — böyük, parlaq rəqəmsal saat.
 * Qeyd: css tərəfdə `font-family: 'Rajdhani'` istifadə olunur; burada standart
 * FontFamily.Monospace qoyulub — eyni şrifti istəsəniz res/font/rajdhani.ttf
 * əlavə edib FontFamily(Font(R.font.rajdhani)) ilə əvəzləyin.
 */
@Composable
fun DigitalClock(time: String, dateLabel: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = time,
            color = HudColors.TextBright,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            fontSize = 40.sp
        )
        Text(
            text = dateLabel,
            color = HudColors.TextPrimary.copy(alpha = 0.6f),
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp
        )
    }
}
