package com.jarvis.android.core

import android.Manifest
import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** ui.py-dakı state adları (rəng/etiket UI-də). */
enum class JState(val label: String) {
    INITIALISING("INITIALISING"), LISTENING("LISTENING"), SPEAKING("SPEAKING"),
    THINKING("THINKING"), MUTED("MUTED"), PAUSED("PAUSED"), ERROR("ERROR"),
}

data class LogLine(val who: String, val text: String, val ts: Long = System.currentTimeMillis())
data class DebugLine(val level: String, val text: String, val ts: Long = System.currentTimeMillis())

data class UiState(
    val state: JState = JState.INITIALISING,
    val status: String = "",
    val mode: String = "—",           // "LIVE" | "LLM" | "—"
    val muted: Boolean = false,
    val paused: Boolean = false,
    val cameraOn: Boolean = false,
    val log: List<LogLine> = emptyList(),
    val debug: List<DebugLine> = emptyList(),
    val sysLines: List<String> = emptyList(),
    val weather: String = "",
    val providerLabel: String = "",
    val model: String = "",
    val settingsVersion: Int = 0,
)

/**
 * main.py-dakı JarvisLive-in Android qarşılığı. İki rejim:
 *  - LIVE: Gemini Live (mikrofon PCM → WebSocket → audio cavab + tool call)
 *  - LLM : SpeechRecognizer → seçilmiş provayder (tool-calling döngüsü) → Android TTS
 */
class JarvisController(private val app: Context) : PhoneHost {
    val settings = Settings(app)
    val memory = MemoryStore(app)
    val gate = ConfirmGate()

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    @Volatile var micLevel = 0f
    @Volatile var outLevel = 0f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val pc = PcBridge(settings) { lvl, msg -> debug(lvl, msg) }
    private val phone = PhoneTools(app, memory, settings, this)
    private val screen = ScreenAgent(app, settings, phone, gate, { addLog("SYS", it) }) { lvl, msg -> debug(lvl, msg) }
    private val router = ToolRouter(settings, phone, pc, gate, screen) { lvl, msg -> debug(lvl, msg) }

    @Volatile private var latestFrame: ByteArray? = null
    @Volatile private var started = false

    // Live
    private var session: GeminiLiveSession? = null
    private var mic: MicCapture? = null
    private var player: PcmPlayer? = null
    @Volatile private var speaking = false
    @Volatile private var genId = 0
    private var liveRetry = 0
    private var reconnectJob: Job? = null
    private var keepAliveJob: Job? = null
    private val inBuf = StringBuilder()
    private val outBuf = StringBuilder()
    private val bufLock = Any()

    // LLM
    private var stt: SttEngine? = null
    private var tts: TtsEngine? = null
    private val history = ArrayList<Msg>()
    private val llmMutex = Mutex()

    // "Hey Jarvis": PAUSE rejimində ayrıca SpeechRecognizer yalnız oyanma sözünü dinləyir
    private var wakeStt: SttEngine? = null
    @Volatile private var pendingWake: String? = null
    // Uzun alət (phone_agent və s.) işləyərkən mikrofon Gemini-yə göndərilmir: fon səsi cavabı/alət zəngini kəsməsin
    private val toolBusy = java.util.concurrent.atomic.AtomicInteger(0)
    private var llmJob: Job? = null

    private var infoJob: Job? = null

    // ───────────────────────── UI köməkçiləri ─────────────────────────
    private fun upd(f: (UiState) -> UiState) = _ui.update(f)

    fun debug(level: String, msg: String) {
        upd { it.copy(debug = (it.debug + DebugLine(level, msg)).takeLast(300)) }
    }

    private fun addLog(who: String, text: String) {
        if (text.isBlank()) return
        upd { it.copy(log = (it.log + LogLine(who, text.trim())).takeLast(200)) }
    }

    private fun idleState(): JState {
        val u = _ui.value
        return when {
            u.paused -> JState.PAUSED
            u.muted -> JState.MUTED
            else -> JState.LISTENING
        }
    }

    private fun setState(s: JState, status: String = "") = upd { it.copy(state = s, status = status) }
    private fun setIdle() = setState(idleState())
    private fun setError(msg: String) {
        debug("ERROR", msg)
        addLog("SYS", msg)
        setState(JState.ERROR, msg)
    }

    fun touchSettings() {
        val p = settings.activeProvider
        upd { it.copy(settingsVersion = it.settingsVersion + 1, providerLabel = p.label, model = settings.model(p)) }
    }

    // ───────────────────────── Həyat dövrü ─────────────────────────
    fun start() {
        if (started) return
        started = true
        touchSettings()
        scope.launch {
            pc.state.map { it.status to it.agent }.distinctUntilChanged().collect { (st, ag) ->
                when {
                    st == PcBridge.Status.ONLINE && ag -> addLog("SYS", "PC bağlandı — masaüstü JARVIS hazırdır.")
                    st == PcBridge.Status.ONLINE -> addLog("SYS", "PC-yə qoşuldu, amma agent işləmir.")
                    st == PcBridge.Status.AUTH_FAILED -> addLog("SYS", "PC: token rədd edildi.")
                    else -> {}
                }
            }
        }
        if (settings.pcAutoConnect && settings.pcUrl.isNotBlank()) pc.connect()
        startVoice()
        infoJob = scope.launch {
            var tick = 0
            while (isActive) {
                refreshSys()
                if (tick % 20 == 0) refreshWeather()
                tick++
                delay(30_000)
            }
        }
    }

    private suspend fun refreshSys() {
        val s = phone.execute("sys_info", JSONObject().put("query", "battery")) + "\n" +
            phone.execute("sys_info", JSONObject().put("query", "ram")) + "\n" +
            phone.execute("sys_info", JSONObject().put("query", "disk"))
        upd { it.copy(sysLines = s.lines().filter { l -> l.isNotBlank() }) }
    }

    private suspend fun refreshWeather() {
        val w = phone.weather(null)
        upd { it.copy(weather = w) }
    }

    fun reconfigure() {
        history.clear()
        touchSettings()
        startVoice()
    }

    private fun stopVoice() {
        genId++
        reconnectJob?.cancel()
        keepAliveJob?.cancel()
        llmJob?.cancel()
        try { mic?.stop() } catch (_: Exception) {}
        try { player?.stop() } catch (_: Exception) {}
        try { session?.close() } catch (_: Exception) {}
        try { stt?.stop() } catch (_: Exception) {}
        try { wakeStt?.stop() } catch (_: Exception) {}
        try { tts?.shutdown() } catch (_: Exception) {}
        mic = null; player = null; session = null; stt = null; tts = null; wakeStt = null
        speaking = false
        micLevel = 0f; outLevel = 0f
        synchronized(bufLock) { inBuf.setLength(0); outBuf.setLength(0) }
    }

    fun shutdown() {
        stopVoice()
        pc.disconnect()
        infoJob?.cancel()
        started = false
    }

    fun startVoice() {
        stopVoice()
        val provider = settings.activeProvider
        val live = provider == ProviderId.GEMINI && settings.geminiLive
        if (!settings.hasKey(provider)) {
            upd { it.copy(mode = "—") }
            setError("${provider.label} üçün API açarı yoxdur — ⚙ Tənzimləmələr → PROVIDERS.")
            return
        }
        setState(JState.INITIALISING, "Başlayır…")
        scope.launch {
            val ok = PermissionGate.ensure(app, arrayOf(Manifest.permission.RECORD_AUDIO))
            if (!ok) {
                setError("Mikrofon icazəsi verilmədi. Mətn girişi işləyir; səs üçün icazə ver.")
                upd { it.copy(mode = if (live) "LIVE" else "LLM") }
                return@launch
            }
            if (live) startLive() else startLlm()
        }
    }

    // ───────────────────────── LIVE rejimi ─────────────────────────
    private fun startLive() {
        upd { it.copy(mode = "LIVE") }
        val gen = genId
        player = PcmPlayer(
            onLevel = { outLevel = it },
            onIdle = {
                speaking = false
                if (gen == genId && _ui.value.state == JState.SPEAKING) setIdle()
            },
        ).also { it.start() }
        mic = MicCapture { bytes, rms ->
            micLevel = rms
            val u = _ui.value
            if (!u.muted && !u.paused && !speaking && toolBusy.get() == 0) session?.sendAudio(bytes)
        }
        connectLive(gen)
    }

    private fun connectLive(gen: Int) {
        if (gen != genId) return
        setState(JState.INITIALISING, "Gemini Live qoşulur…")
        val prompt = Prompt.build(memory, pc.state.value, settings.defaultTarget, _ui.value.cameraOn)
        val s = GeminiLiveSession(
            settings.apiKey(ProviderId.GEMINI), GEMINI_LIVE_MODEL, settings.voice, prompt,
            liveListener(gen),
        )
        session = s
        s.connect()
    }

    private fun flushUserBuf() {
        val t = synchronized(bufLock) { val x = inBuf.toString(); inBuf.setLength(0); x }
        addLog("YOU", t)
    }

    private fun liveListener(gen: Int) = object : LiveListener {
        override fun onReady() {
            if (gen != genId) return
            liveRetry = 0
            setIdle()
            debug("INFO", "Gemini Live hazırdır.")
            // Mikrofon susduğunda (mute/PAUSE/danışıq/alət) Gemini "client inactivity" ilə bağlamasın: 5 san-də bir sükut göndər
            keepAliveJob?.cancel()
            keepAliveJob = scope.launch {
                while (true) {
                    delay(5000)
                    val s = session ?: break
                    if (gen != genId || !s.ready) break
                    if (System.currentTimeMillis() - s.lastSendAt > 6000) s.sendAudio(ByteArray(3200))   // 100 ms sükut (16 kHz, 16-bit)
                }
            }
            if (_ui.value.paused) startStandby()
            else if (mic?.start() == false) setError("Mikrofon açıla bilmədi.")
            pendingWake?.let { pendingWake = null; session?.sendText(it) }
        }

        override fun onAudio(pcm24k: ByteArray) {
            if (gen != genId || _ui.value.paused) return
            if (!speaking) {
                speaking = true
                flushUserBuf()
                setState(JState.SPEAKING)
            }
            player?.write(pcm24k)
        }

        override fun onInputText(text: String) {
            if (gen != genId) return
            synchronized(bufLock) { inBuf.append(text) }
        }

        override fun onOutputText(text: String) {
            if (gen != genId) return
            flushUserBuf()
            synchronized(bufLock) { outBuf.append(text) }
        }

        override fun onTurnComplete() {
            if (gen != genId) return
            flushUserBuf()
            val t = synchronized(bufLock) { val x = outBuf.toString(); outBuf.setLength(0); x }
            addLog("JARVIS", t)
            if (speaking) player?.finishTurn()
            else if (_ui.value.state != JState.ERROR) setIdle()
        }

        override fun onInterrupted() {
            if (gen != genId) return
            player?.flush()
            speaking = false
            synchronized(bufLock) { outBuf.setLength(0) }
            setIdle()
        }

        override fun onToolCalls(calls: List<ToolCall>) {
            if (gen != genId) return
            scope.launch {
                val s0 = session
                toolBusy.incrementAndGet()
                setState(JState.THINKING, calls.joinToString { it.name })
                val results = ArrayList<Triple<String, String, String>>()
                try {
                    for (c in calls) results.add(Triple(c.id, c.name, execTool(c)))
                } finally {
                    toolBusy.decrementAndGet()
                }
                if (gen != genId) return@launch
                val s1 = session
                if (s1 != null && s1 === s0 && s1.ready) {
                    s1.sendToolResponses(results)
                } else {
                    // Alət işləyərkən Live sessiyası yenilənib: köhnə zəng ID-ləri keçərsizdir → nəticəni mətn kimi ötür
                    val summary = "[ALƏT NƏTİCƏSİ] " + results.joinToString("; ") { "${it.second}: ${it.third.take(400)}" } +
                        " — nəticəni istifadəçiyə qısaca bildir."
                    if (s1 != null && s1.ready) s1.sendText(summary) else pendingWake = summary
                }
            }
        }

        override fun onClosed(reason: String, fatal: Boolean) {
            if (gen != genId) return
            player?.flush()
            speaking = false
            debug("WARN", "Live bağlantısı bağlandı: $reason")
            if (fatal) {
                setError("Gemini Live: $reason")
                return
            }
            liveRetry++
            if (liveRetry > 3) setError("Gemini Live bağlantısı kəsildi: $reason — 5 san sonra təkrar.")
            else setState(JState.INITIALISING, "Yenidən qoşulur…")
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(if (liveRetry > 3) 5000 else 1200)
                connectLive(gen)
            }
        }
    }

    // ───────────────────────── LLM rejimi (STT + provayder + TTS) ─────────────────────────
    private fun startLlm() {
        upd { it.copy(mode = "LLM") }
        tts = TtsEngine(app, { settings.ttsLang }, { settings.ttsRate }, { settings.fishConfig() }, { debug("ERROR", "Fish Audio: $it"); addLog("SYS", "Fish Audio xətası: $it — bu cümlə Android səsi ilə oxundu.") })
        stt = SttEngine(
            app, { settings.sttLang },
            onFinal = { text -> handleUser(text, spoken = true) },
            onPartial = { if (_ui.value.state == JState.LISTENING) micLevel = maxOf(micLevel, 0.3f) },
            onLevel = { micLevel = it },
            onProblem = { setError(it) },
        )
        history.clear()
        setIdle()
        val u = _ui.value
        if (u.paused) startStandby()
        else if (!u.muted) stt?.start()
    }

    private fun trimHistory() {
        // Köhnə mesajları istifadəçi sərhədində kəs (tool cütlərini pozmamaq üçün)
        while (history.size > 40) {
            history.removeAt(0)
            while (history.isNotEmpty() && history[0] !is Msg.User) history.removeAt(0)
        }
    }

    private fun resumeListening() {
        micLevel = 0f
        setIdle()
        val u = _ui.value
        if (!u.muted && !u.paused) stt?.start()
    }

    fun sendText(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (_ui.value.paused) {
            val (hit, cmd) = WakeWord.extract(t)
            if (hit) wakeUp(cmd) else addLog("SYS", "Pauzadadır — 'Hey Jarvis' yaz/de və ya PAUSE düyməsinə bas.")
            return
        }
        if (_ui.value.mode == "LIVE") {
            val s = session
            if (s == null || !s.ready) { addLog("SYS", "Gemini Live hələ hazır deyil."); return }
            addLog("YOU", t)
            s.sendText(t)
        } else {
            handleUser(t, spoken = false)
        }
    }

    private fun handleUser(text: String, spoken: Boolean) {
        if (_ui.value.mode != "LLM") return
        tts?.stop()
        llmJob?.cancel()
        llmJob = scope.launch { llmMutex.withLock { runTurn(text, spoken) } }
    }

    private suspend fun runTurn(text: String, spoken: Boolean) {
        addLog("YOU", text)
        stt?.pause()
        setState(JState.THINKING)
        val img = if (_ui.value.cameraOn) latestFrame?.let { Base64.encodeToString(it, Base64.NO_WRAP) } else null
        val mark = history.size
        history.add(Msg.User(text, img))
        try {
            val provider = Providers.create(settings, settings.activeProvider)
            var reply = ""
            for (i in 0 until 6) {
                val system = Prompt.build(memory, pc.state.value, settings.defaultTarget, _ui.value.cameraOn)
                val turn = provider.complete(system, history)
                history.add(Msg.Assistant(turn.text, turn.calls, turn.raw))
                if (turn.calls.isEmpty()) { reply = turn.text; break }
                for (c in turn.calls) history.add(Msg.Tool(c.id, c.name, execTool(c)))
                if (i == 5) reply = turn.text.ifBlank { "Alət döngüsü limitinə çatdı." }
            }
            if (img != null) history[mark] = Msg.User(text, null)
            trimHistory()
            addLog("JARVIS", reply)
            if (reply.isNotBlank() && (spoken || settings.speakTypedReplies) && !_ui.value.paused) {
                setState(JState.SPEAKING)
                val t = tts
                if (t == null) resumeListening()
                else t.speak(reply, onStart = {}, onDone = { resumeListening() })
            } else resumeListening()
        } catch (e: CancellationException) {
            while (history.size > mark) history.removeAt(history.size - 1)
            throw e
        } catch (e: Exception) {
            while (history.size > mark) history.removeAt(history.size - 1)
            val msg = e.message ?: e.javaClass.simpleName
            addLog("SYS", "Xəta: $msg")
            debug("ERROR", msg)
            setState(JState.ERROR, msg)
            delay(2500)
            resumeListening()
        }
    }

    // ───────────────────────── Alət icrası ─────────────────────────
    private suspend fun execTool(c: ToolCall): String {
        addLog("SYS", "⚙ ${c.name}")
        return try {
            router.execute(c.name, c.args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Hata: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ───────────────────────── Düymələr ─────────────────────────
    fun toggleMute() {
        val m = !_ui.value.muted
        upd { it.copy(muted = m) }
        if (_ui.value.mode == "LLM") { if (m) stt?.pause() else if (!_ui.value.paused) stt?.start() }
        if (_ui.value.state in setOf(JState.LISTENING, JState.MUTED)) setIdle()
        if (_ui.value.paused) { if (m) wakeStt?.stop() else startStandby() }
    }

    fun togglePause() {
        val p = !_ui.value.paused
        upd { it.copy(paused = p) }
        if (p) {
            tts?.stop(); player?.flush(); speaking = false; stt?.pause()
            screen.cancel()
            if (_ui.value.mode == "LIVE") mic?.stop()   // mikrofon SpeechRecognizer üçün boşalsın
            setState(JState.PAUSED)
            startStandby()
        } else {
            resumeFromPause()
        }
    }

    private fun resumeFromPause() {
        wakeStt?.stop()
        val live = _ui.value.mode == "LIVE"
        setIdle()
        if (!live) {
            if (!_ui.value.muted) stt?.start()
            return
        }
        scope.launch {
            delay(400)
            if (!_ui.value.paused && mic?.start() == false) setError("Mikrofon açıla bilmədi.")
        }
    }

    // ───────────────────────── "Hey Jarvis" ─────────────────────────
    private val wakeGreeting =
        "[UYANDIRMA] Kullanıcı 'Hey Jarvis' diyerek seni uyandırdı. Tek kısa cümleyle selamla ve dinlediğini söyle."

    /** PAUSED vəziyyətində yalnız oyanma sözünü dinləyir (Tənzimləmələrdən söndürülə bilər). */
    private fun startStandby() {
        if (!settings.wakeWordEnabled || _ui.value.muted) return
        val w = wakeStt ?: SttEngine(
            app, { settings.sttLang },
            onFinal = { onWakeHeard(it) },
            onPartial = {},
            onLevel = {},
            onProblem = { debug("WARN", "Oyanma sözü dinləməsi: $it"); addLog("SYS", "Hey Jarvis dinləməsi: $it") },
        ).also { wakeStt = it }
        val live = _ui.value.mode == "LIVE"
        scope.launch {
            if (live) delay(400)                      // AudioRecord-un boşalmasını gözlə
            if (_ui.value.paused && !_ui.value.muted) {
                debug("INFO", "Gözləmə rejimi: 'Hey Jarvis' dinlənilir")
                w.start()
            }
        }
    }

    private fun onWakeHeard(text: String) {
        if (!_ui.value.paused) return
        val (hit, cmd) = WakeWord.extract(text)
        debug("INFO", "Wake: '$text' → hit=$hit cmd='$cmd'")
        if (hit) wakeUp(cmd)
    }

    /** Səsli və ya yazılı "Hey Jarvis" (PAUSED ikən). Əmr də varsa dərhal icra olunur. */
    private fun wakeUp(command: String) {
        if (!_ui.value.paused) return
        wakeStt?.stop()
        upd { it.copy(paused = false) }
        setIdle()
        if (_ui.value.mode == "LIVE") {
            scope.launch {
                delay(400)
                if (mic?.start() == false) setError("Mikrofon açıla bilmədi.")
            }
            val msg = command.ifBlank { wakeGreeting }
            if (command.isNotBlank()) addLog("YOU", command) else addLog("SYS", "Hey Jarvis — oyandı.")
            val s = session
            if (s != null && s.ready) s.sendText(msg) else pendingWake = msg
        } else if (command.isNotBlank()) {
            handleUser(command, spoken = true)
        } else {
            addLog("SYS", "Hey Jarvis — oyandı.")
            val t = tts
            if (t == null || _ui.value.muted) { resumeListening(); return }
            stt?.pause()
            setState(JState.SPEAKING)
            t.speak("Buyurun, dinliyorum.", onStart = {}, onDone = { resumeListening() })
        }
    }

    fun stopSpeaking() {
        screen.cancel()
        tts?.stop(); player?.flush(); speaking = false
        if (_ui.value.state == JState.SPEAKING) resumeListeningSafe()
    }

    private fun resumeListeningSafe() = if (_ui.value.mode == "LLM") resumeListening() else setIdle()

    fun screenReady(): Boolean = JarvisAccessibilityService.isEnabled(app)

    private val fishTest = FishSpeaker()

    /** Tənzimləmələr → VOICE → "TEST": Fish Audio açarını/səs ID-sini yoxlayır (istənilən rejimdə). */
    fun testFishVoice() {
        val cfg = settings.fishConfig()
        if (cfg == null) { addLog("SYS", "Fish Audio söndürülüb və ya API açarı boşdur."); return }
        addLog("SYS", "Fish Audio testi: model=${cfg.model}, səs=${cfg.voice.ifBlank { "(susmaya görə)" }.take(40)}")
        fishTest.speak(cfg, "Salam, mən JARVIS. Fish Audio səsi işləyir.", settings.ttsRate, {}, {},
            { addLog("SYS", "Fish Audio xətası: $it") })
    }

    // deliver_answer(destination=chat) (PhoneHost)
    override fun writeAnswer(text: String) = addLog("JARVIS", text)

    // Kamera (PhoneHost)
    override suspend fun setCamera(on: Boolean): String {
        if (on) {
            if (!PermissionGate.ensure(app, arrayOf(Manifest.permission.CAMERA))) return "Kamera icazəsi verilmədi."
            upd { it.copy(cameraOn = true) }
            return "Kamera açıldı. İndi görürəm."
        }
        upd { it.copy(cameraOn = false) }
        latestFrame = null
        return "Kamera söndürüldü."
    }

    fun setCameraUi(on: Boolean) {
        scope.launch { addLog("SYS", setCamera(on)) }
    }

    fun onCameraFrame(jpeg: ByteArray) {
        latestFrame = jpeg
        if (_ui.value.mode == "LIVE") session?.sendVideoFrame(jpeg)
    }

    // ───────────────────────── Provayder və PC idarəsi ─────────────────────────
    fun switchProvider(p: ProviderId) {
        if (settings.activeProvider == p) return
        settings.activeProvider = p
        reconfigure()
    }

    fun switchModel(p: ProviderId, model: String) {
        settings.setModel(p, model)
        touchSettings()
        if (p == settings.activeProvider) history.clear()
        // Gemini Live modeli sabitdir; digər rejimlərdə yeni model növbəti sorğuda istifadə olunur.
    }

    suspend fun testProvider(p: ProviderId): String = Providers.test(settings, p)

    fun connectPc() {
        pc.disconnect()
        pc.connect()
    }

    fun disconnectPc() = pc.disconnect()

    /** QR / yapışdırılan URL. Uğurludursa true. */
    fun pairPc(raw: String): Boolean {
        val (url, _) = PairingParser.extract(raw) ?: return false
        val ep = PairingParser.parse(raw, "")
        if (ep == null) {
            // Ünvan var, token yoxdur (PC tərəfdə token boş yazılıb) → ünvanı saxla, token əl ilə daxil edilsin
            if (android.net.Uri.parse(url).host == null) return false
            settings.pcUrl = url.substringBefore("?")
            touchSettings()
            return true
        }
        settings.pcUrl = url
        settings.pcToken = ep.token
        touchSettings()
        connectPc()
        return true
    }
}
