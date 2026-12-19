package com.jarvis.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.ui.components.DigitalClock
import com.jarvis.ui.components.HudButton
import com.jarvis.ui.components.HudIcons
import com.jarvis.ui.components.HudPanel
import com.jarvis.ui.components.RadialGauge
import com.jarvis.ui.components.ScanlineOverlay
import com.jarvis.ui.theme.HudColors

/**
 * Jarvis-in Mark-2 HUD ekranının (web/src/mark2/Mark2.tsx + mark2.css) Compose qarşılığı.
 * Üstdə başlıq/status sətri, ortada sol/mərkəz/sağ panellər, altda əmr sətri və
 * dairəvi HUD düymələri. Dəyərlər (saat, CPU/RAM, gündəm) nümunə məlumatdır —
 * öz layihənizdəki canlı data ilə əvəz edin.
 */
@Composable
fun Mark2HudScreen() {
    var command by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HudColors.Background)
    ) {
        ScanlineOverlay(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            // --- Üst: başlıq / status ---
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "JARVIS // MARK-2",
                    color = HudColors.Accent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    letterSpacing = 3.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (listening) "DİNLƏYİR" else "HAZIR",
                    color = if (listening) HudColors.Ok else HudColors.Accent,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )
            }

            Spacer(Modifier.height(12.dp))

            // --- Orta sətir: sol panel / mərkəz / sağ panel ---
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HudPanel(
                    title = "Sistem",
                    modifier = Modifier
                        .weight(0.25f)
                        .fillMaxHeight()
                ) {
                    RadialGauge(label = "CPU", value = 0.42f, valueText = "42%")
                    Spacer(Modifier.height(10.dp))
                    RadialGauge(label = "RAM", value = 0.67f, valueText = "67%")
                }

                Column(
                    modifier = Modifier
                        .weight(0.5f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    DigitalClock(time = "14:07", dateLabel = "ÇRŞ · 17 DEK 2026")
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = "QƏBUL EDİLDİ",
                        color = HudColors.AccentHi,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        letterSpacing = 6.sp
                    )
                }

                HudPanel(
                    title = "Gündəm",
                    modifier = Modifier
                        .weight(0.25f)
                        .fillMaxHeight(),
                    meta = "3 aktiv"
                ) {
                    Text("• Patch.zip workflow testi", color = HudColors.TextPrimary, fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "• UI sinxronizasiyası",
                        color = HudColors.TextPrimary.copy(alpha = 0.7f),
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // --- Alt: əmr sətri + dairəvi düymələr ---
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TextField(
                    value = command,
                    onValueChange = { command = it },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text("Əmr daxil et…", color = HudColors.TextPrimary.copy(alpha = 0.4f))
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { command = "" }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color(0xB2020C18),
                        unfocusedContainerColor = Color(0xB2020C18),
                        focusedTextColor = HudColors.TextBright,
                        unfocusedTextColor = HudColors.TextBright,
                        focusedIndicatorColor = HudColors.Accent,
                        unfocusedIndicatorColor = HudColors.AccentDim
                    )
                )

                HudButton(
                    icon = { m, c -> HudIcons.Mic(m, c) },
                    label = "Dinlə",
                    active = listening,
                    onClick = { listening = !listening }
                )
                HudButton(
                    icon = { m, c -> HudIcons.Eye(m, c) },
                    label = "Görüntü",
                    onClick = {}
                )
                HudButton(
                    icon = { m, c -> HudIcons.Send(m, c) },
                    label = "Göndər",
                    big = true,
                    onClick = { command = "" }
                )
                HudButton(
                    icon = { m, c -> HudIcons.Power(m, c) },
                    label = "Söndür",
                    onClick = {}
                )
            }
        }
    }
}
