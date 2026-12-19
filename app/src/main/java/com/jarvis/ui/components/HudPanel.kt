package com.jarvis.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ui.theme.HudColors

/**
 * Mark-2 HUD-dakı .m2-box qarşılığı: kəsik künclü, şüşəvari panel.
 * Header-də nöqtə (.m2-notch) + başlıq (.m2-title) + sağda meta mətn (.m2-meta).
 */
@Composable
fun HudPanel(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(CutCornerShape(14f))
            .background(
                Brush.verticalGradient(
                    listOf(Color(0x8C081E34), Color(0x5A020C18))
                )
            )
            .border(1.dp, HudColors.AccentDim, CutCornerShape(14f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(HudColors.Accent)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title.uppercase(),
                color = HudColors.Accent,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                letterSpacing = 2.sp
            )
            if (meta != null) {
                Spacer(Modifier.weight(1f))
                Text(
                    text = meta,
                    color = HudColors.TextPrimary.copy(alpha = 0.55f),
                    fontSize = 10.sp
                )
            }
        }
        content()
    }
}
