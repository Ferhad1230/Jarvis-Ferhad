package com.jarvis.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.android.core.JState
import com.jarvis.android.core.JarvisController
import com.jarvis.android.core.PcBridge
import com.jarvis.android.core.ProviderId
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun JarvisRoot(c: JarvisController) {
    JarvisTheme {
        var page by remember { mutableStateOf("main") }
        val pending by c.gate.pending.collectAsStateWithLifecycle()
        Box(Modifier.fillMaxSize().dashboardBackground()) {
            if (page == "main") MainScreen(c, onSettings = { page = "settings" })
            else SettingsScreen(c, onBack = { page = "main" })
        }
        pending?.let { p ->
            AlertDialog(
                onDismissRequest = { c.gate.resolve(false) },
                containerColor = Hud.PANEL,
                title = { HudLabel(p.title, if (p.danger) Hud.ORG else Hud.PRI, 14, true) },
                text = { HudLabel(p.detail, Hud.TEXT, 12) },
                confirmButton = { TextButton({ c.gate.resolve(true) }) { HudLabel("TƏSDİQ ET", Hud.GREEN, 12, true) } },
                dismissButton = { TextButton({ c.gate.resolve(false) }) { HudLabel("LƏĞV ET", Hud.RED, 12, true) } },
            )
        }
    }
}

@Composable
fun MainScreen(c: JarvisController, onSettings: () -> Unit) {
    HtmlDashboard(c, onSettings)
}

@Composable
private fun CompactMainScreen(c: JarvisController, onSettings: () -> Unit) {
    val ui by c.ui.collectAsStateWithLifecycle()
    val pcState by c.pc.state.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var showLog by remember { mutableStateOf(true) }
    var showPanels by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val stateColor = Hud.stateColor(ui.state)

    LaunchedEffect(ui.log.size) { if (ui.log.isNotEmpty()) listState.animateScrollToItem(ui.log.size - 1) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // ── Header ──
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                HudLabel("JARVIS", Hud.PRI, 26, true)
                HudLabel("NEURAL CONTROL INTERFACE", Hud.MID, 9)
            }
            StateBadge(ui.state.label, stateColor)
        }
        if (ui.status.isNotBlank() && ui.state != JState.LISTENING) {
            HudLabel(ui.status.take(140), if (ui.state == JState.ERROR) Hud.RED else Hud.MID, 10)
        }

        // ── Status çipləri: provayder / model / rejim / PC ──
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProviderChip(c, ui.providerLabel)
            ModelChip(c, ui.model)
            Chip(ui.mode, if (ui.mode == "LIVE") Hud.GREEN else Hud.BLUE)
            val (txt, col) = when {
                pcState.status == PcBridge.Status.ONLINE && pcState.agent -> "PC ●" to Hud.GREEN
                pcState.status == PcBridge.Status.ONLINE -> "PC (agent yox)" to Hud.GOLD
                pcState.status == PcBridge.Status.CONNECTING -> "PC …" to Hud.GOLD
                pcState.status == PcBridge.Status.AUTH_FAILED -> "PC TOKEN" to Hud.RED
                pcState.status == PcBridge.Status.ERROR -> "PC XƏTA" to Hud.RED
                else -> "PC —" to Hud.MID
            }
            Chip(txt, col, onSettings)
        }

        // ── Orb + kamera PiP ──
        Box(Modifier.fillMaxWidth().height(230.dp)) {
            Orb(ui.state, { c.micLevel }, { c.outLevel })
            if (ui.cameraOn) {
                Box(Modifier.align(Alignment.TopEnd).size(width = 90.dp, height = 120.dp).bracketPanel(Hud.PRI)) {
                    CameraPreview(Modifier.fillMaxSize().padding(2.dp).clip(androidx.compose.ui.graphics.RectangleShape)) { c.onCameraFrame(it) }
                }
            }
        }

        // ── Info kartları ──
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InfoCard("SİSTEM", Modifier.weight(1f)) {
                if (ui.sysLines.isEmpty()) HudLabel("…", Hud.MID, 10)
                ui.sysLines.take(3).forEach { HudLabel(it.substringAfter(": ", it).take(28), Hud.TEXT, 10) }
            }
            InfoCard("ZAMAN", Modifier.weight(1f)) {
                val now by produceState(LocalDateTime.now()) { while (true) { value = LocalDateTime.now(); delay(1000) } }
                HudLabel(now.format(DateTimeFormatter.ofPattern("HH:mm:ss")), Hud.TEXT, 16, true)
                HudLabel(now.format(DateTimeFormatter.ofPattern("d MMM, EEE", Locale("tr"))), Hud.MID, 10)
            }
            InfoCard("HAVA", Modifier.weight(1f)) {
                HudLabel(ui.weather.ifBlank { "…" }.substringAfter("için hava durumu: ", ui.weather).take(60), Hud.TEXT, 10)
            }
        }

        // ── Log ──
        HudButton(if (showPanels) "PANELLƏR ▲" else "SİSTEM · MODULLAR · ŞƏBƏKƏ ▼",
            { showPanels = !showPanels }, Modifier.fillMaxWidth(), active = showPanels)
        if (showPanels) {
            Column(Modifier.fillMaxWidth().height(190.dp).bracketPanel().padding(8.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SystemIndicators(ui.sysLines)
                ModuleIndicators(ui.muted, ui.cameraOn, pcState.status == PcBridge.Status.ONLINE && pcState.agent)
                NetworkVisual()
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().bracketPanel()) {
            LazyColumn(Modifier.fillMaxSize().padding(8.dp), state = listState, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(ui.log) { l ->
                    val col = when (l.who) { "YOU" -> Hud.GREEN; "JARVIS" -> Hud.PRI; else -> Hud.ORG2 }
                    Row {
                        HudLabel(when (l.who) { "YOU" -> "SİZ"; "JARVIS" -> "JARVIS"; else -> "SYS" }, col, 10, true, Modifier.width(48.dp))
                        HudLabel(l.text, if (l.who == "SYS") Hud.MID else Hud.TEXT, 12)
                    }
                }
            }
        }

        // ── Mətn girişi ──
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val send = { if (input.isNotBlank()) { c.sendText(input); input = "" } }
            HudField(input, { input = it }, "Mətn yaz…", Modifier.weight(1f), onDone = send)
            HudButton("↵", send, active = true)
        }

        // ── Nəzarət düymələri ──
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HudButton("MUTE", c::toggleMute, Modifier.weight(1f), Hud.MUTED, ui.muted)
            HudButton("PAUSE", c::togglePause, Modifier.weight(1f), Hud.GOLD, ui.paused)
            HudButton("CAM", { c.setCameraUi(!ui.cameraOn) }, Modifier.weight(1f), Hud.BLUE, ui.cameraOn)
            HudButton("STOP", c::stopSpeaking, Modifier.weight(1f), Hud.ORG)
            HudButton("⚙", onSettings, Modifier.weight(1f))
        }
    }
}

/** Desktop-style layout from ui.py: left status rail, centered orb and right conversation rail. */
@Composable
private fun DesktopMainScreen(c: JarvisController, onSettings: () -> Unit) {
    val ui by c.ui.collectAsStateWithLifecycle()
    val pcState by c.pc.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    val stateColor = Hud.stateColor(ui.state)
    val now by produceState(LocalDateTime.now()) {
        while (true) { value = LocalDateTime.now(); delay(1000) }
    }

    LaunchedEffect(ui.log.size) {
        if (ui.log.isNotEmpty()) listState.animateScrollToItem(ui.log.size - 1)
    }

    val battery = ui.sysLines.firstOrNull { it.contains("pil", true) || it.contains("battery", true) }
        ?.substringAfter(": ", "")?.take(36).orEmpty()
    val pcReady = pcState.status == PcBridge.Status.ONLINE && pcState.agent
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .dashboardBackground().padding(horizontal = 9.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // HUD header: title, live engine information and controls.
        Row(Modifier.fillMaxWidth().height(48.dp).bracketPanel(Hud.MID).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                HudLabel("J A R V I S", Hud.PRI, 20, true)
                HudLabel("NEURAL CONTROL INTERFACE", Hud.MID, 8)
            }
            Row(Modifier.weight(1.1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                ProviderChip(c, ui.providerLabel)
                ModelChip(c, ui.model)
            }
            Row(Modifier.weight(0.9f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Chip(ui.mode, if (ui.mode == "LIVE") Hud.GREEN else Hud.BLUE)
                Spacer(Modifier.width(4.dp))
                StateBadge(ui.state.label, stateColor)
                Spacer(Modifier.width(5.dp))
                HudButton("⚙", onSettings)
            }
        }

        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            // Left telemetry rail keeps battery, weather and clock visible.
            Column(Modifier.width(190.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoCard("SİSTEM GÖSTƏRİCİLƏRİ", Modifier.fillMaxWidth()) {
                    SystemIndicators(ui.sysLines)
                }
                InfoCard("MODULLAR", Modifier.fillMaxWidth()) {
                    ModuleIndicators(ui.muted, ui.cameraOn, pcReady)
                }
                InfoCard("LOCAL WEATHER", Modifier.weight(0.31f).fillMaxWidth()) {
                    HudLabel("⌖  WEATHER", Hud.MID, 9, true)
                    HudLabel(ui.weather.substringAfter("için hava durumu: ", ui.weather).take(90).ifBlank { "Yüklənir…" }, Hud.TEXT, 10, true)
                }
                InfoCard("LOCAL TIME", Modifier.weight(0.32f).fillMaxWidth()) {
                    HudLabel(now.format(DateTimeFormatter.ofPattern("HH:mm:ss")), Hud.PRI, 23, true)
                    HudLabel(now.format(DateTimeFormatter.ofPattern("dd MMM yyyy · EEEE", Locale.ENGLISH)).uppercase(), Hud.GOLD, 8, true)
                }
            }

            // Central neural core and familiar voice controls.
            Column(Modifier.weight(1f).fillMaxHeight().bracketPanel(Hud.MID, Color(0xFF030D12)).padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HudLabel("Salam, komandir.", Hud.TEXT, 22, true)
                HudLabel("JARVIS • MƏRKƏZİ İDARƏETMƏ", Hud.MID, 9)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Orb(ui.state, { c.micLevel }, { c.outLevel })
                    if (ui.cameraOn) {
                        Box(Modifier.align(Alignment.TopEnd).size(width = 72.dp, height = 96.dp).bracketPanel(Hud.PRI)) {
                            CameraPreview(Modifier.fillMaxSize().padding(2.dp).clip(androidx.compose.ui.graphics.RectangleShape)) { c.onCameraFrame(it) }
                        }
                    }
                }
                HudLabel("NEURAL CORE / 01", Hud.PRI, 11, true)
                HudLabel("● ${ui.status.ifBlank { ui.state.label }.take(70)}", stateColor, 9, true)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    HudButton(if (ui.muted) "UNMUTE" else "MUTE", c::toggleMute, Modifier.weight(1f), Hud.MUTED, ui.muted)
                    HudButton(if (ui.paused) "RESUME" else "PAUSE", c::togglePause, Modifier.weight(1f), Hud.GOLD, ui.paused)
                    HudButton(if (ui.cameraOn) "CAM ON" else "CAM", { c.setCameraUi(!ui.cameraOn) }, Modifier.weight(1f), Hud.BLUE, ui.cameraOn)
                    HudButton("STOP", c::stopSpeaking, Modifier.weight(1f), Hud.ORG)
                }
            }

            // Right rail combines model status, multimodal controls and conversation.
            Column(Modifier.width(245.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoCard("NETWORK ACTIVITY", Modifier.weight(0.25f).fillMaxWidth()) {
                    NetworkVisual()
                }
                InfoCard("SİQNAL MONİTORU", Modifier.weight(0.20f).fillMaxWidth()) {
                    HudLabel("VOICE   ${if (ui.muted) "MUTED" else "ACTIVE"}", if (ui.muted) Hud.GOLD else Hud.GREEN, 9, true)
                    HudLabel("VISION  ${if (ui.cameraOn) "ACTIVE" else "STANDBY"}", if (ui.cameraOn) Hud.GREEN else Hud.MID, 9)
                    HudLabel("PC      ${if (pcReady) "CONNECTED" else "OFFLINE"}", if (pcReady) Hud.GREEN else Hud.MID, 9)
                    AudioSignal({ c.micLevel }, { c.outLevel }, Modifier.fillMaxWidth().height(25.dp))
                }
                Column(Modifier.weight(0.55f).fillMaxWidth().bracketPanel(Hud.MID, Color(0xFF030D0D)).padding(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        HudLabel("CONVERSATION TERMINAL", Hud.PRI, 9, true, Modifier.weight(1f))
                        HudLabel(ui.state.label, stateColor, 8, true)
                    }
                    Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(Hud.DIM))
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(ui.log) { line ->
                            val color = when (line.who) { "YOU" -> Hud.GREEN; "JARVIS" -> Hud.PRI; else -> Hud.ORG2 }
                            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                HudLabel(when (line.who) { "YOU" -> "YOU"; "JARVIS" -> "JARVIS"; else -> "SYS" }, color, 8, true)
                                HudLabel(line.text, if (line.who == "SYS") Hud.MID else Hud.TEXT, 9)
                            }
                        }
                    }
                }
            }
        }

        // Bottom command terminal, like the reference, with a direct settings shortcut.
        Row(Modifier.fillMaxWidth().height(46.dp).bracketPanel(Hud.MID).padding(horizontal = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            HudLabel("USER INPUT", Hud.MID, 8, true)
            val send = { if (input.isNotBlank()) { c.sendText(input); input = "" } }
            HudField(input, { input = it }, "Əmr yaz və ya səsli danış…", Modifier.weight(1f), onDone = send)
            HudButton("SEND  ↵", send, active = true)
            HudButton("SETTINGS", onSettings, color = Hud.MID)
        }
    }
}

@Composable
private fun SystemIndicators(lines: List<String>) {
    if (lines.isEmpty()) HudLabel("Məlumat gözlənilir…", Hud.MID, 10)
    val percent = Regex("""(\d{1,3})\s*%""")
    lines.take(6).forEach { line ->
        HudLabel(line.take(64), Hud.TEXT, 10)
        val value = percent.find(line)?.groupValues?.get(1)?.toIntOrNull()
        if (value != null) {
            Box(Modifier.fillMaxWidth().height(5.dp).background(Hud.DIM)) {
                Box(Modifier.fillMaxWidth(value.coerceIn(0, 100) / 100f).height(5.dp).background(Hud.PRI))
            }
        }
    }
}

@Composable
private fun ModuleIndicators(muted: Boolean, camera: Boolean, pc: Boolean) {
    HudLabel("● Səs interfeysi · " + if (muted) "Sönük" else "Aktiv", if (muted) Hud.MID else Hud.GREEN, 10)
    HudLabel("● Komanda paneli · Aktiv", Hud.PRI, 10)
    HudLabel("● Vizual nüvə · " + if (camera) "Aktiv" else "Gözləmə", if (camera) Hud.GREEN else Hud.MID, 10)
    HudLabel("● PC · " + if (pc) "Hazır" else "Gözləmə", if (pc) Hud.GREEN else Hud.MID, 10)
}

@Composable
private fun NetworkVisual() {
    var rx by remember { mutableStateOf<Long?>(null) }
    var tx by remember { mutableStateOf<Long?>(null) }
    var samples by remember { mutableStateOf(List(32) { 0f to 0f }) }
    LaunchedEffect(Unit) {
        val uid = android.os.Process.myUid()
        var lastRx = android.net.TrafficStats.getUidRxBytes(uid)
        var lastTx = android.net.TrafficStats.getUidTxBytes(uid)
        while (true) {
            delay(1000)
            val r = android.net.TrafficStats.getUidRxBytes(uid)
            val t = android.net.TrafficStats.getUidTxBytes(uid)
            rx = r.takeIf { it >= 0 }
            tx = t.takeIf { it >= 0 }
            val dr = if (lastRx >= 0 && r >= lastRx) (r - lastRx) / 1048576f else 0f
            val dt = if (lastTx >= 0 && t >= lastTx) (t - lastTx) / 1048576f else 0f
            samples = samples.drop(1) + (dr to dt)
            lastRx = r
            lastTx = t
        }
    }
    fun mb(bytes: Long?): String = bytes?.let { String.format(Locale.US, "%.2f MB", it / 1048576.0) } ?: "—"
    HudLabel("↓ RX  ${mb(rx)}", Hud.PRI, 11, true)
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val max = maxOf(.001f, samples.maxOf { maxOf(it.first, it.second) })
        for (i in 1..3) {
            val y = size.height * i / 4
            drawLine(Hud.DIM, Offset(0f, y), Offset(size.width, y), 1f)
        }
        for (channel in 0..1) {
            fun point(i: Int): Offset {
                val v = if (channel == 0) samples[i].first else samples[i].second
                return Offset(size.width * i / (samples.size - 1), size.height * (1f - v / max))
            }
            for (i in 1 until samples.size) drawLine(if (channel == 0) Hud.PRI else Hud.BLUE, point(i - 1), point(i), 2f)
        }
    }
    HudLabel("↑ TX  ${mb(tx)}", Hud.BLUE, 11, true)
    HudLabel("JARVIS · CƏMİ MB", Hud.MID, 8)
}

@Composable
private fun SignalGraph(modifier: Modifier = Modifier) {
    var phase by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { withFrameNanos { phase = (it % 100_000_000_000L) / 1_000_000_000f } } }
    Canvas(modifier) {
        for (i in 1..3) {
            val y = size.height * i / 4
            drawLine(Hud.DIM, Offset(0f, y), Offset(size.width, y), 1f)
        }
        for (line in 0..1) {
            var previous = Offset(0f, size.height / 2)
            for (i in 1..48) {
                val x = size.width * i / 48
                val y = size.height * (.5f + .23f * sin(i * .47f + phase * 2 + line * 2) + .12f * sin(i * 1.3f + phase))
                val next = Offset(x, y)
                drawLine(if (line == 0) Hud.PRI else Hud.BLUE, previous, next, 2f)
                previous = next
            }
        }
    }
}

@Composable
private fun AudioSignal(mic: () -> Float, output: () -> Float, modifier: Modifier = Modifier) {
    var phase by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) withFrameNanos { phase = it / 1_000_000_000f }
    }
    Canvas(modifier) {
        val center = size.height / 2f
        val level = maxOf(mic(), output()).coerceIn(0f, 1f)
        val step = size.width / 42f
        for (i in 0 until 42) {
            val x = step * (i + 0.5f)
            val envelope = 0.25f + 0.75f * abs(sin(i * 0.32f))
            val wave = abs(sin(i * 0.82f + phase * 3.2f))
            val height = (2.5f + wave * (4f + level * 14f)) * envelope
            drawLine(Hud.PRI.copy(alpha = 0.45f + envelope * 0.45f), Offset(x, center - height), Offset(x, center + height), strokeWidth = 2.dp.toPx())
        }
    }
}

@Composable
private fun ProviderChip(c: JarvisController, label: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        Chip(label.ifBlank { "PROVAYDER" }.uppercase().take(14) + " ▾", Hud.PRI) { open = true }
        DropdownMenu(open, { open = false }, modifier = Modifier.background(Hud.PANEL)) {
            ProviderId.values().forEach { p ->
                DropdownMenuItem(
                    text = { HudLabel(p.label + if (c.settings.hasKey(p)) "" else "  (açar yox)", if (p == c.settings.activeProvider) Hud.GREEN else Hud.TEXT, 12) },
                    onClick = { open = false; c.switchProvider(p) },
                )
            }
        }
    }
}

@Composable
private fun ModelChip(c: JarvisController, model: String) {
    var open by remember { mutableStateOf(false) }
    val p = c.settings.activeProvider
    Box {
        Chip(model.takeLast(16).ifBlank { "MODEL" } + " ▾", Hud.ORG2) { open = true }
        DropdownMenu(open, { open = false }, modifier = Modifier.background(Hud.PANEL)) {
            val list = (p.presets + c.settings.model(p)).distinct()
            list.forEach { m ->
                DropdownMenuItem(
                    text = { HudLabel(m, if (m == c.settings.model(p)) Hud.GREEN else Hud.TEXT, 12) },
                    onClick = { open = false; c.switchModel(p, m) },
                )
            }
        }
    }
}


@Composable
private fun HtmlDashboard(c: JarvisController, onSettings: () -> Unit) {
    val ui by c.ui.collectAsStateWithLifecycle()
    val pc by c.pc.state.collectAsStateWithLifecycle()
    val now by produceState(LocalDateTime.now()) { while (true) { value = LocalDateTime.now(); delay(1000) } }
    var page by remember { mutableStateOf("İcmal") }
    var input by remember { mutableStateOf("") }
    val ready = pc.status == PcBridge.Status.ONLINE && pc.agent
    val send = { if (input.isNotBlank()) { c.sendText(input); input = "" } }
    BoxWithConstraints(Modifier.fillMaxSize().dashboardBackground().statusBarsPadding().navigationBarsPadding().imePadding()) {
        val wide = maxWidth >= 850.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(Hud.DIMMER).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    HudLabel("J A R V I S", Hud.PRI, 22, true)
                    HudLabel("NEURAL CONTROL INTERFACE", Hud.MID, 9)
                }
                HudLabel("● ONLINE  " + now.format(DateTimeFormatter.ofPattern("HH:mm:ss")), Hud.GREEN, 10, true)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("İcmal", "Sistem", "Şəbəkə", "Terminal", "Modullar").forEach { name ->
                    HudButton(name, { page = name }, active = page == name)
                }
                HudButton("⚙ Parametrlər", onSettings)
            }
            Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val system: @Composable (Modifier) -> Unit = { mod ->
                    InfoCard("SİSTEM GÖSTƏRİCİLƏRİ", mod) { SystemIndicators(ui.sysLines) }
                }
                val modules: @Composable (Modifier) -> Unit = { mod ->
                    InfoCard("MODULLAR", mod) { ModuleIndicators(ui.muted, ui.cameraOn, ready) }
                }
                val network: @Composable (Modifier) -> Unit = { mod ->
                    InfoCard("NETWORK ACTIVITY", mod) { NetworkVisual() }
                }
                val terminal: @Composable (Modifier) -> Unit = { mod ->
                    Column(mod.bracketPanel().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HudLabel("TERMINAL", Hud.PRI, 12, true)
                        val list = rememberLazyListState()
                        LaunchedEffect(ui.log.size) { if (ui.log.isNotEmpty()) list.animateScrollToItem(ui.log.size - 1) }
                        LazyColumn(Modifier.fillMaxWidth().height(160.dp), state = list) {
                            items(ui.log) { line ->
                                HudLabel((if (line.who == "YOU") "Siz" else line.who) + " › " + line.text, Hud.TEXT, 12)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            HudField(input, { input = it }, "Komanda daxil edin…", Modifier.weight(1f), onDone = send)
                            HudButton("Göndər", send, active = true)
                        }
                    }
                }
                val core: @Composable (Modifier) -> Unit = { mod ->
                    Column(mod.bracketPanel(Hud.MID, Hud.DIMMER).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        HudLabel("Salam, komandir.", Hud.TEXT, 22, true)
                        HudLabel("JARVIS • MƏRKƏZİ İDARƏETMƏ", Hud.MID, 9)
                        HudLabel("NEURAL CORE / 01", Hud.PRI, 10, true)
                        Box(Modifier.fillMaxWidth().height(280.dp)) { Orb(ui.state, { c.micLevel }, { c.outLevel }) }
                        HudLabel(ui.state.label, Hud.PRI, 11, true)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            HudButton(if (ui.muted) "Səsi aç" else "◉ Səs", c::toggleMute, Modifier.weight(1f), active = !ui.muted)
                            HudButton(if (ui.paused) "Davam" else "PAUSE", c::togglePause, Modifier.weight(1f), active = ui.paused)
                            HudButton("CAM", { c.setCameraUi(!ui.cameraOn) }, Modifier.weight(1f), active = ui.cameraOn)
                            HudButton("STOP", c::stopSpeaking, Modifier.weight(1f))
                        }
                        if (ui.cameraOn) CameraPreview(Modifier.fillMaxWidth().height(140.dp)) { c.onCameraFrame(it) }
                    }
                }
                when (page) {
                    "Sistem" -> system(Modifier.fillMaxWidth())
                    "Modullar" -> modules(Modifier.fillMaxWidth())
                    "Şəbəkə" -> network(Modifier.fillMaxWidth())
                    "Terminal" -> terminal(Modifier.fillMaxWidth())
                    else -> {
                        if (wide) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    system(Modifier.fillMaxWidth()); modules(Modifier.fillMaxWidth())
                                    InfoCard("HAVA / ZAMAN", Modifier.fillMaxWidth()) {
                                        HudLabel(now.format(DateTimeFormatter.ofPattern("HH:mm:ss")), Hud.PRI, 18)
                                        HudLabel(ui.weather.ifBlank { "Hava məlumatı gözlənilir" }, Hud.TEXT, 10)
                                    }
                                }
                                Column(Modifier.weight(2.4f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    core(Modifier.fillMaxWidth()); terminal(Modifier.fillMaxWidth())
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    network(Modifier.fillMaxWidth())
                                    InfoCard("SİQNAL MONİTORU", Modifier.fillMaxWidth()) {
                                        AudioSignal({ c.micLevel }, { c.outLevel }, Modifier.fillMaxWidth().height(54.dp))
                                    }
                                    InfoCard("SEANS", Modifier.fillMaxWidth()) {
                                        HudLabel(ui.log.count { it.who == "YOU" }.toString().padStart(2, '0'), Hud.PRI, 26)
                                        HudLabel("İSTƏKLƏR", Hud.MID, 9)
                                    }
                                }
                            }
                        } else {
                            core(Modifier.fillMaxWidth())
                            terminal(Modifier.fillMaxWidth())
                            system(Modifier.fillMaxWidth())
                            modules(Modifier.fillMaxWidth())
                            network(Modifier.fillMaxWidth())
                            InfoCard("HAVA / ZAMAN", Modifier.fillMaxWidth()) {
                                HudLabel(now.format(DateTimeFormatter.ofPattern("HH:mm:ss")), Hud.PRI, 18)
                                HudLabel(ui.weather.ifBlank { "Hava məlumatı gözlənilir" }, Hud.TEXT, 10)
                            }
                        }
                    }
                }
                HudLabel("JARVIS INTERFACE / v1.0     •     LOCAL SYSTEM", Hud.MID, 9)
            }
        }
    }
}

