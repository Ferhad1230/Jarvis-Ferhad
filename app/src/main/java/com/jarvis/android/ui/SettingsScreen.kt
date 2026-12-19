package com.jarvis.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.android.core.GEMINI_VOICES
import com.jarvis.android.core.JarvisController
import com.jarvis.android.core.PcBridge
import com.jarvis.android.core.ProviderId
import kotlinx.coroutines.launch

private val TABS = listOf("PROVIDERS", "VOICE", "PC", "AGENT", "DEBUG")

@Composable
fun SettingsScreen(c: JarvisController, onBack: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton("←", onBack)
            HudLabel("JARVIS / TƏNZİMLƏMƏLƏR", Hud.PRI, 16, true)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).bracketPanel().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TABS.forEachIndexed { i, t -> HudButton(t, { tab = i }, color = Hud.PRI, active = tab == i) }
        }
        when (tab) {
            0 -> ProvidersTab(c)
            1 -> VoiceTab(c)
            2 -> PcTab(c)
            3 -> AgentTab(c)
            else -> DebugTab(c)
        }
    }
}

@Composable
private fun ProvidersTab(c: JarvisController) {
    val s = c.settings
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf(s.activeProvider) }
    var key by remember(active) { mutableStateOf(s.apiKey(active)) }
    var model by remember(active) { mutableStateOf(s.model(active)) }
    var base by remember(active) { mutableStateOf(s.baseUrlRaw(active)) }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun save() {
        s.setApiKey(active, key); s.setModel(active, model); s.setBaseUrl(active, base)
    }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!s.secureStorageOk) HudLabel("⚠ Keystore əlçatmazdır: açarlar yalnız yaddaşda saxlanır (tətbiq bağlananda silinir).", Hud.ORG, 10)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ProviderId.values().forEach { p ->
                HudButton(p.name.take(6), { save(); active = p }, Modifier.weight(1f), Hud.PRI, active == p)
            }
        }
        HudLabel(active.label + (if (s.activeProvider == active) "  ● AKTİV" else ""), Hud.GREEN, 12, true)
        HudLabel("API açarı (Keystore ilə şifrələnir)", Hud.MID, 10)
        HudField(key, { key = it }, "sk-… / AIza…", secret = true)
        HudLabel("Model", Hud.MID, 10)
        HudField(model, { model = it }, active.defaultModel)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState()).fillMaxWidth()) {
            active.presets.take(3).forEach { m -> Chip(m.takeLast(18), Hud.ORG2) { model = m } }
        }
        HudLabel("Base URL (ixtiyari; OpenAI-uyğun serverlər üçün)", Hud.MID, 10)
        HudField(base, { base = it }, active.defaultBase)
        HudLabel("Açar al: ${active.keyUrl}", Hud.MID, 9)

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HudButton("TEST", {
                save(); busy = true; result = "Test edilir…"
                scope.launch { result = c.testProvider(active); busy = false }
            }, active = busy)
            HudButton("AKTİV ET / TƏTBİQ", {
                save(); s.activeProvider = active; c.reconfigure(); result = "Tətbiq olundu: ${active.label}"
            }, color = Hud.GREEN, active = true)
        }
        if (result.isNotBlank()) HudLabel(result, if (result.startsWith("✘")) Hud.RED else Hud.GREEN, 11)
        if (active == ProviderId.GEMINI) HudLabel("Gemini seçiləndə VOICE tabında 'Gemini Live' açıqdırsa səs birbaşa Gemini Live ilə işləyir.", Hud.MID, 10)
    }
}

@Composable
private fun VoiceTab(c: JarvisController) {
    val s = c.settings
    var live by remember { mutableStateOf(s.geminiLive) }
    var voice by remember { mutableStateOf(s.voice) }
    var tts by remember { mutableStateOf(s.ttsLang) }
    var stt by remember { mutableStateOf(s.sttLang) }
    var rate by remember { mutableStateOf(s.ttsRate.toString()) }
    var typed by remember { mutableStateOf(s.speakTypedReplies) }
    var cc by remember { mutableStateOf(s.defaultCountryCode) }
    var wake by remember { mutableStateOf(s.wakeWordEnabled) }
    var searchModel by remember { mutableStateOf(s.searchModel) }
    var mathModel by remember { mutableStateOf(s.mathModel) }
    var fish by remember { mutableStateOf(s.fishEnabled) }
    var fishKey by remember { mutableStateOf(s.fishKey) }
    var fishVoice by remember { mutableStateOf(s.fishVoice) }
    var fishModel by remember { mutableStateOf(s.fishModel) }
    var msg by remember { mutableStateOf("") }

    fun saveFish() {
        s.fishEnabled = fish; s.fishKey = fishKey; s.fishVoice = fishVoice; s.fishModel = fishModel
    }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HudButton("Hey Jarvis oyanma sözü: " + if (wake) "AÇIQ" else "BAĞLI", { wake = !wake }, active = wake, color = Hud.GREEN)
        HudLabel("PAUSE zamanı mikrofon yalnız 'Hey Jarvis' üçün dinlənir (Google səs tanıma; fon rejimində cihazdan asılıdır).", Hud.MID, 9)
        HudLabel("Axtarış modeli (google_search / ask_gemini; Gemini açarı lazımdır)", Hud.MID, 10)
        HudField(searchModel, { searchModel = it }, "gemini-3.5-flash-lite")
        HudLabel("Riyaziyyat modeli (solve_math: Python icra edir; daha güclü model daha dəqiqdir)", Hud.MID, 10)
        HudField(mathModel, { mathModel = it }, "gemini-3.5-flash")
        HudButton("Gemini Live: " + if (live) "AÇIQ" else "BAĞLI", { live = !live }, active = live, color = Hud.GREEN)
        HudLabel("Gemini Live səsi", Hud.MID, 10)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GEMINI_VOICES.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { v -> HudButton(v, { voice = v }, Modifier.weight(1f), Hud.PRI, voice == v) }
                }
            }
        }
        HudLabel("TTS dili (LLM rejimi)", Hud.MID, 10)
        HudField(tts, { tts = it }, "tr-TR / az-AZ / en-US")
        HudLabel("STT dili", Hud.MID, 10)
        HudField(stt, { stt = it }, "tr-TR / az-AZ / en-US")
        HudLabel("TTS sürəti (0.5–2.0)", Hud.MID, 10)
        HudField(rate, { rate = it }, "1.0")
        HudLabel("FISH AUDIO SƏSİ (yalnız LLM rejimi: Gemini Live BAĞLI olmalıdır)", Hud.PRI, 11, true)
        HudButton("Fish Audio: " + if (fish) "AÇIQ" else "BAĞLI", { fish = !fish }, active = fish, color = Hud.GREEN)
        HudLabel("API açarı (fish.audio/app/api-keys)", Hud.MID, 10)
        HudField(fishKey, { fishKey = it }, "Fish API açarı", secret = true)
        HudLabel("Səs ID-si (reference_id): fish.audio/m/XXXX linkindəki XXXX; boş = susmaya görə səs", Hud.MID, 10)
        HudField(fishVoice, { fishVoice = it }, "802e3bc2b27e49c2995d23ef70e6ac89")
        HudLabel("Model: s3-pro-free (pulsuz), s3-pro, s2.1-pro, s1", Hud.MID, 10)
        HudField(fishModel, { fishModel = it }, "s3-pro-free")
        HudButton("TEST: Fish səsini dinlə", { saveFish(); c.testFishVoice(); msg = "Test göndərildi (nəticə Debug-da)." }, color = Hud.BLUE)
        HudButton("Yazılı cavabları da səsləndir: " + if (typed) "BƏLİ" else "XEYR", { typed = !typed }, active = typed)
        HudLabel("Ölkə kodu (WhatsApp nömrələri üçün; Azərbaycan 994, Türkiyə 90)", Hud.MID, 10)
        HudField(cc, { cc = it }, "994")
        HudButton("YADDA SAXLA", {
            s.geminiLive = live; s.voice = voice; s.ttsLang = tts; s.sttLang = stt
            s.ttsRate = rate.toFloatOrNull()?.coerceIn(0.5f, 2f) ?: 1f
            s.speakTypedReplies = typed; s.defaultCountryCode = cc
            s.wakeWordEnabled = wake; s.searchModel = searchModel; s.mathModel = mathModel
            saveFish()
            c.reconfigure(); msg = "Saxlanıldı."
        }, color = Hud.GREEN, active = true)
        if (msg.isNotBlank()) HudLabel(msg, Hud.GREEN, 11)
    }
}

@Composable
private fun PcTab(c: JarvisController) {
    val s = c.settings
    val ctx = LocalContext.current
    val st by c.pc.state.collectAsStateWithLifecycle()
    var url by remember { mutableStateOf(s.pcUrl) }
    var token by remember { mutableStateOf(s.pcToken) }
    var auto by remember { mutableStateOf(s.pcAutoConnect) }
    var target by remember { mutableStateOf(s.defaultTarget) }
    var shell by remember { mutableStateOf(s.shellMode) }
    var confirm by remember { mutableStateOf(s.confirmRisky) }
    var msg by remember { mutableStateOf("") }

    fun save() {
        s.pcUrl = url; s.pcToken = token; s.pcAutoConnect = auto
        s.defaultTarget = target; s.shellMode = shell; s.confirmRisky = confirm
    }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val (txt, col) = when (st.status) {
            PcBridge.Status.ONLINE -> (if (st.agent) "BAĞLI — agent hazır (${st.host})" else "Qoşulub, agent işləmir (${st.host})") to (if (st.agent) Hud.GREEN else Hud.GOLD)
            PcBridge.Status.CONNECTING -> "Qoşulur…" to Hud.GOLD
            PcBridge.Status.AUTH_FAILED -> "Token rədd edildi" to Hud.RED
            PcBridge.Status.ERROR -> "Xəta: ${st.detail}" to Hud.RED
            PcBridge.Status.OFF -> "Qoşulu deyil (müstəqil rejim)" to Hud.MID
        }
        HudLabel(txt, col, 12, true)
        if (st.detail.isNotBlank() && st.status != PcBridge.Status.ERROR) HudLabel(st.detail, Hud.MID, 10)

        HudLabel("PC ünvanı: LAN (http://192.168.x.x:8765) və ya trycloudflare linki; ?t=TOKEN daxil ola bilər", Hud.MID, 10)
        HudField(url, { url = it }, "https://xxxx.trycloudflare.com/?t=…")
        HudLabel("Token (boş ola bilər, əgər linkdədirsə)", Hud.MID, 10)
        HudField(token, { token = it }, "JARVIS_WEB_TOKEN", secret = true)

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HudButton("QR SKAN", {
                scanQr(ctx, { raw ->
                    if (c.pairPc(raw)) {
                        url = s.pcUrl; token = s.pcToken
                        msg = if (s.pcToken.isBlank()) "Ünvan alındı, amma QR-da token yoxdur — tokeni aşağıya əl ilə yaz və QOŞUL bas."
                        else "QR qəbul edildi, qoşulur…"
                    } else msg = "QR tanınmadı. Oxunan mətn: " + raw.take(80)
                }, { msg = it })
            })
            HudButton("QOŞUL", { save(); c.connectPc(); msg = "" }, color = Hud.GREEN, active = true)
            HudButton("KƏS", { c.disconnectPc() }, color = Hud.RED)
        }
        if (msg.isNotBlank()) HudLabel(msg, Hud.GOLD, 11)

        HudButton("Avto-qoşul: " + if (auto) "BƏLİ" else "XEYR", { auto = !auto; save() }, active = auto)
        HudLabel("İkili əmrlərin (open_app, calendar…) susmaya görə hədəfi", Hud.MID, 10)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HudButton("TELEFON", { target = "phone"; save() }, active = target == "phone")
            HudButton("PC (hazırsa)", { target = "pc"; save() }, active = target == "pc", color = Hud.BLUE)
        }
        HudLabel("shell_run siyasəti", Hud.MID, 10)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HudButton("SÖNÜK", { shell = "off"; save() }, active = shell == "off", color = Hud.RED)
            HudButton("ALLOWLIST", { shell = "allowlist"; save() }, active = shell == "allowlist")
            HudButton("HƏR DƏFƏ SOR", { shell = "confirm"; save() }, active = shell == "confirm", color = Hud.ORG)
        }
        HudButton("Riskli əməliyyatlarda təsdiq: " + if (confirm) "BƏLİ" else "XEYR", { confirm = !confirm; save() }, active = confirm)
        HudLabel("Qeyd: PC tərəfdə remote_gateway.py quraşdırılmalıdır (README).", Hud.MID, 10)
    }
}

@Composable
private fun DebugTab(c: JarvisController) {
    val ui by c.ui.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().bracketPanel().padding(8.dp), reverseLayout = true) {
        items(ui.debug.reversed()) { d ->
            val col = when (d.level) { "ERROR" -> Hud.RED; "WARN" -> Hud.GOLD; "TOOL" -> Hud.BLUE; else -> Hud.MID }
            HudLabel("${d.level} ${d.text.take(400)}", col, 10)
        }
    }
}

@Composable
private fun AgentTab(c: JarvisController) {
    val s = c.settings
    val ctx = LocalContext.current
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var enabled by remember { mutableStateOf(c.screenReady()) }
    var vision by remember { mutableStateOf(s.agentVision) }
    var confirmStart by remember { mutableStateOf(s.agentConfirmStart) }
    var steps by remember { mutableStateOf(s.agentMaxSteps.toString()) }
    var msg by remember { mutableStateOf("") }

    // Ayarlardan qayıdanda statusu təzələ
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) enabled = c.screenReady()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HudLabel("EKRAN İDARƏSİ (Əlçatımlılıq xidməti): " + if (enabled) "AKTİV ●" else "SÖNÜK", if (enabled) Hud.GREEN else Hud.RED, 12, true)
        HudLabel(
            "JARVIS-in telefon ekranını görməsi və toxunma/yazma/sürüşdürmə etməsi üçün Android Ayarlar → Əlçatımlılıq → " +
                "Quraşdırılmış xidmətlər → J.A.R.V.I.S bölməsindən əl ilə aktivləşdirilməlidir. (Android bunu proqramla etməyə icazə vermir.)",
            Hud.MID, 10,
        )
        HudButton("ƏLÇATIMLILIQ AYARLARINI AÇ", {
            try {
                ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { msg = "Ayarlar açılmadı." }
        }, color = Hud.GREEN, active = !enabled)
        HudButton("Ekran görüntüsünü modelə göndər (vision): " + if (vision) "BƏLİ" else "XEYR", { vision = !vision; s.agentVision = vision }, active = vision)
        HudButton("Agent başlamazdan əvvəl təsdiq: " + if (confirmStart) "BƏLİ" else "XEYR", { confirmStart = !confirmStart; s.agentConfirmStart = confirmStart }, active = confirmStart)
        HudLabel("Maks. addım sayı (3–60)", Hud.MID, 10)
        HudField(steps, { steps = it.filter { ch -> ch.isDigit() }.take(2); s.agentMaxSteps = steps.toIntOrNull() ?: 25 }, "25")
        if (msg.isNotBlank()) HudLabel(msg, Hud.GOLD, 11)
        HudLabel("Təhlükəsizlik: göndər/ödə/sil kimi həssas addımlar bildiriş və dialoqla təsdiq tələb edir (Riskli əməliyyatlarda təsdiq açıqdırsa). " +
            "Parol/PIN sahələrinə heç vaxt yazmır. İstənilən vaxt STOP düyməsi agenti dayandırır.", Hud.MID, 10)
        HudLabel("Qeyd: bəzi tətbiqlər (bank, FLAG_SECURE) ekran görüntüsünü qara göstərir; ağac oxunuşu yenə işləyə bilər. " +
            "Ekran görüntüsü Android 11+ tələb edir.", Hud.MID, 10)
    }
}
