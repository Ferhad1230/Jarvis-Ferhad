package com.jarvis.android.core

import android.content.Context
import android.os.Build
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/**
 * Telefon ekranını görən və mürəkkəb tapşırıqları addım-addım yerinə yetirən agent.
 *
 * Dövrə: ekranı oxu (Accessibility ağacı + istəyə görə ekran görüntüsü) → LLM bir JSON əməl seçir →
 * icra et → təkrar. Təhlükəsizlik: başlamazdan əvvəl təsdiq, həssas düymələr (göndər/ödə/sil...) üçün təsdiq,
 * parol sahələrinə yazmaq qadağan, STOP düyməsi ilə dayandırma, addım limiti, döngü aşkarlanması.
 */
class ScreenAgent(
    private val ctx: Context,
    private val settings: Settings,
    private val phone: PhoneTools,
    private val gate: ConfirmGate,
    private val log: (String) -> Unit,
    private val debug: (String, String) -> Unit,
) {
    @Volatile private var cancelled = false
    @Volatile var running = false
        private set

    fun cancel() { cancelled = true }

    private val SYSTEM = """
Control the user's Android phone from the CURRENT screen snapshot. Return exactly one JSON object, no prose:
{"action":"...","why":"short","risk":"low|high", ...}
Actions: open_app{name}, click{index}, tap{x,y}, long_click{index}, type{index?,text,submit?},
scroll{direction}, swipe{x1,y1,x2,y2}, back, home, recents, notifications, quick_settings,
wait{ms}, ask_user{question}, done{result}, fail{reason}.
Choose indices only from the current snapshot. Prefer labeled clickable elements; use coordinates only when needed.
After each action, the app supplies a fresh screen. Continue toward the full TASK; stop with done as soon as complete.
Track the task's remaining parts using the recent actions. Check the current screen after navigation or typing.
If an action failed or the screen did not change, choose a different relevant action or report the problem.
Use done only when the visible state or an action result confirms the requested outcome. Never claim an unverified result.
Mark risk high for payments, deletion, account/security changes, permissions, and other real-world effects.
Do not ask for a second confirmation when the user clearly requested the action; ask only for missing/ambiguous details.
Never enter passwords, PINs, card numbers, or one-time codes. Do not bypass lock screens or operate JARVIS itself.
For predictable navigation only, you may include "next_click_labels": ["label", "label"] with up to two
exact visible button labels you expect on the following screens. Use this only for ordinary navigation.
Do not include sending, calling, deleting, purchases, permissions, or account changes in this list.
""".trimIndent()

    private val SENSITIVE = Regex(
        "(pay|ödə|ode|buy|satın al|satin al|purchase|order|sifariş|sifaris|checkout|" +
            "transfer|köçür|kocur|install|yüklə|yukle|uninstall|" +
            "submit|publish|subscribe|abunə|factory|reset)",
        RegexOption.IGNORE_CASE,
    )
    private val VISUAL_TASK = Regex(
        "(icon|ikon|image|photo|şəkil|sekil|rəng|reng|color|logo|şəkildə|sekilde)",
        RegexOption.IGNORE_CASE,
    )
    private val OPEN_PREFIX = Regex(
        "^(?:please\\s+|zəhmət olmasa\\s+)?(?:open|launch|start|aç|ac|başlat|baslat|işə sal|ise sal)\\s+([^,.!?]+)[.!?]?$",
        RegexOption.IGNORE_CASE,
    )
    private val OPEN_SUFFIX = Regex(
        "^([^,.!?]+?)\\s+(?:tətbiqini\\s+|uygulamasını\\s+)?(?:aç|ac|open)$",
        RegexOption.IGNORE_CASE,
    )
    private val MULTI_ACTION = Regex("\\b(and|then|after|və|ve|sonra|daha sonra|ardınca)\\b", RegexOption.IGNORE_CASE)
    private val NON_NAVIGATION = Regex(
        "(send|gonder|call|zeng|delete|sil|remove|pay|ode|buy|purchase|confirm|tesdiq|allow|icaze|permission|password|parol|account|hesab|install|reset|transfer|share|paylas|publish|submit)",
        RegexOption.IGNORE_CASE,
    )

    /** Resolve a predicted navigation label against the latest screen only. */
    private fun navigationClick(label: String, snap: ScreenSnapshot): JSONObject? {
        val folded = WakeWord.fold(label).trim()
        if (folded.length < 2 || NON_NAVIGATION.containsMatchIn(folded)) return null
        val matches = snap.nodes.filter {
            it.node.isClickable && it.node.isEnabled && !it.node.isPassword &&
                WakeWord.fold(it.label).trim() == folded
        }
        if (matches.size != 1) return null
        return JSONObject().put("action", "click").put("index", matches[0].index)
    }

    /** Dialoq + bildiriş (agent başqa tətbiqdə olanda dialoq görünmür). */
    private suspend fun askUser(title: String, detail: String): Boolean {
        ConfirmNotify.show(ctx, title, detail)
        try {
            return gate.ask(title, detail, danger = true)
        } finally {
            ConfirmNotify.clear(ctx)
        }
    }

    private fun provider() = Providers.create(settings, settings.activeProvider)

    private fun requireService(): JarvisAccessibilityService? = JarvisAccessibilityService.active()

    fun notReadyMessage(): String? {
        if (!JarvisAccessibilityService.isEnabled(ctx)) {
            return "Ekran idarəsi aktiv deyil. Tənzimləmələr → AGENT bölməsindən 'Əlçatımlılıq'-da JARVIS-i aktivləşdir."
        }
        if (requireService() == null) return "Ekran xidməti Android-ə qoşulmayıb. Əlçatımlılıq ayarlarında JARVIS xidmətini söndürüb yenidən aktivləşdir."
        return null
    }

    // ───────────────────────── Tək atış: ekranda nə var? ─────────────────────────
    suspend fun describe(question: String): String {
        notReadyMessage()?.let { return it }
        val svc = requireService()!!
        val snap = svc.snapshot() ?: return "Ekran oxuna bilmədi (aktiv pəncərə yoxdur)."
        val shot = if (settings.agentVision) svc.screenshotJpegB64() else null
        val q = question.ifBlank { "Ekranda nə var? Qısa izah et." }
        val text = "Sual: $q\n\nTətbiq: ${snap.pkg}\nEkran elementləri:\n${snap.text}"
        return try {
            val turn = provider().complete(
                "You describe an Android phone screen and answer questions about it. Use the element list and screenshot. " +
                    "Answer concisely in the language of the question.",
                listOf(Msg.User(text, shot)), useTools = false,
            )
            turn.text.ifBlank { "Cavab alınmadı.\n" + snap.text.take(1500) }
        } catch (e: Exception) {
            "Ekran təsviri alınmadı (${e.message}). Xam oxunuş:\nTətbiq: ${snap.pkg}\n" + snap.text.take(1800)
        }
    }

    // ───────────────────────── Çoxaddımlı agent ─────────────────────────
    suspend fun run(task: String): String {
        if (running) return "Ekran agenti artıq işləyir."
        val maxSteps = settings.agentMaxSteps.coerceIn(3, 60)

        if (settings.agentConfirmStart) {
            val ok = askUser(
                "Ekran agenti",
                "JARVIS telefonunu idarə edəcək (toxunur, yazır, sürüşdürür).\n\nTapşırıq: $task\n\nİstənilən vaxt STOP ilə dayandıra bilərsən.",
            )
            if (!ok) return "İstifadəçi ekran agentini təsdiqləmədi."
        }

        // Launch requests need no screen-reading/model loop: use PackageManager directly.
        simpleOpenAppName(task)?.let { appName ->
            cancelled = false
            running = true
            try {
                return phone.execute("open_app", JSONObject().put("app_name", appName))
            } finally {
                running = false
            }
        }

        notReadyMessage()?.let { return it }

        cancelled = false
        running = true
        try {
            return loop(task, maxSteps)
        } finally {
            running = false
        }
    }

    private fun simpleOpenAppName(task: String): String? {
        val text = task.trim()
        if (text.isEmpty() || MULTI_ACTION.containsMatchIn(text)) return null
        val raw = OPEN_PREFIX.matchEntire(text)?.groupValues?.get(1)
            ?: OPEN_SUFFIX.matchEntire(text)?.groupValues?.get(1)
            ?: return null
        if (raw.length > 48) return null
        return raw.trim().replace(Regex("[-’']?(ı|i|u|ü)$", RegexOption.IGNORE_CASE), "")
            .removeSuffix(" tətbiqi").removeSuffix(" uygulaması").trim().ifBlank { null }
    }

    /** Resolve clear, single-action commands locally instead of paying for a model turn. */
    private fun directSingleAction(task: String, snap: ScreenSnapshot): Pair<JSONObject, String>? {
        val text = WakeWord.fold(task.trim()).trimEnd('.', '!', '?', ' ')
        val global = when (text) {
            "back", "go back", "geri", "geri don" -> "back"
            "home", "go home", "ana ekran", "ana ekrana kec", "ev ekranina kec" -> "home"
            "recents", "recent apps", "son tetbiqler" -> "recents"
            "notifications", "bildirisler" -> "notifications"
            "quick settings", "quick settings ac", "sureli ayarlar", "sureli ayarlari ac" -> "quick_settings"
            else -> null
        }
        if (global != null) return JSONObject().put("action", global) to global

        val scroll = Regex("^(?:scroll|surusdur|kaydir)\\s+(up|down|left|right|yuxari|asagi|sola|saga)$").matchEntire(text)
        if (scroll != null) {
            val direction = when (scroll.groupValues[1]) {
                "yuxari" -> "up"; "asagi" -> "down"; "sola" -> "left"; "saga" -> "right"
                else -> scroll.groupValues[1]
            }
            return JSONObject().put("action", "scroll").put("direction", direction) to "scroll"
        }

        val prefix = Regex("^(?:tap|click|press|touch|toxun|bas)\\s+(.+)$").matchEntire(text)
        val suffix = Regex("^(.+?)\\s+(?:button|duymesi|duymesine|duymeni)\\s+(?:press|click|tap|bas|toxun)$").matchEntire(text)
        var query = prefix?.groupValues?.get(1) ?: suffix?.groupValues?.get(1) ?: return null
        if (MULTI_ACTION.containsMatchIn(query) || query.length > 48) return null
        query = query.replace(Regex("^(?:on|the|a|to)\\s+"), "")
            .replace(Regex("\\s+(?:button|duymesi|duymesine|duymeni)$"), "").trim()
        if (query.length < 2) return null

        val scored = snap.nodes.asSequence()
            .filter { it.node.isClickable && it.node.isEnabled && !it.node.isPassword }
            .mapNotNull { node ->
                val label = WakeWord.fold(node.label).trim()
                val score = when {
                    label == query -> 100
                    label.split(" / ").any { it.trim() == query } -> 100
                    label.contains(query) -> 75 + query.length.coerceAtMost(20)
                    else -> 0
                }
                if (score == 0) null else node to score
            }
            .sortedByDescending { it.second }
            .toList()
        val best = scored.firstOrNull() ?: return null
        if (scored.getOrNull(1)?.second == best.second) return null
        val act = JSONObject().put("action", "click").put("index", best.first.index)
        if (SENSITIVE.containsMatchIn(best.first.label) || SENSITIVE.containsMatchIn(query)) act.put("risk", "high")
        return act to "click"
    }

    private suspend fun loop(task: String, maxSteps: Int): String {
        val svc = requireService() ?: return "Ekran idarəsi söndürüldü."
        val seen = HashMap<String, Int>()
        val recent = ArrayDeque<String>()
        var lastResult = "Başlanğıc."
        var extraSteps = 0
        val useShot = settings.agentVision && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

        for (step in 1..maxSteps) {
            if (step + extraSteps > maxSteps) break
            coroutineContext.ensureActive()
            if (cancelled) return "Agent istifadəçi tərəfindən dayandırıldı."

            val snap = svc.snapshot()
            if (step == 1 && snap != null) {
                directSingleAction(task, snap)?.let { (act, action) ->
                    log("⌖ direct: $action ${shortParams(act)}")
                    debug("AGENT", "direct $act")
                    val eventRevision = svc.uiRevision()
                    val result = execute(svc, snap, act, action)
                    if (action in setOf("click", "tap", "scroll", "back", "home")) {
                        svc.awaitUiSettled(eventRevision, 240L)
                    }
                    return if (result.startsWith("OK")) "Tamamlandı: $result" else result
                }
            }
            val accessibilityLines = snap?.text?.lineSequence()?.count { it.startsWith("[") } ?: 0
            val hasUsefulTree = (snap?.text?.length ?: 0) >= 220 && accessibilityLines >= 4
            val needsVisualDetails = VISUAL_TASK.containsMatchIn(task)
            val obs = buildString {
                // Keep each request stateless and small: previous screens are represented
                // by the current snapshot plus the result of the last action.
                append("TASK: ").append(task).append("\n")
                append("STEP ").append(step).append('/').append(maxSteps).append('\n')
                append("Last action result: ").append(lastResult).append('\n')
                if (recent.isNotEmpty()) {
                    append("Recent actions (oldest first):\n")
                    recent.forEach { append(it).append('\n') }
                }
                if (snap == null) append("Screen: (unavailable — no active window)\n")
                else {
                    append("App: ").append(snap.pkg).append("  Screen: ").append(snap.width).append('x').append(snap.height).append('\n')
                    append(snap.text.ifBlank { "(no readable elements — rely on the screenshot / try scroll or wait)" })
                }
            }
            // The accessibility tree already has labels and coordinates on most screens.
            // Avoid the costly screenshot capture/encoding/upload unless it adds visual data.
            val shot = if (useShot && (!hasUsefulTree || needsVisualDetails)) {
                svc.screenshotJpegB64(maxDim = 720, quality = 58)
            } else null

            val reply = try {
                provider().complete(SYSTEM, listOf(Msg.User(obs, shot)), useTools = false).text
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return "Agent modelə qoşula bilmədi: ${e.message}"
            }
            val act = parseJson(reply)
            if (act == null) {
                lastResult = "Cavab JSON deyildi. Yalnız bir JSON obyekti qaytar."
                continue
            }
            val action = act.optString("action").lowercase()
            val why = act.optString("why")
            log("⌖ $step: $action ${shortParams(act)}${if (why.isNotBlank()) " — $why" else ""}")
            debug("AGENT", "$step ${act}")

            // döngü aşkarlanması
            val key = action + act.optString("index") + act.optString("text") + (snap?.text?.hashCode() ?: 0)
            val cnt = (seen[key] ?: 0) + 1
            seen[key] = cnt
            if (cnt >= 3) return "Agent eyni addımı təkrarlayır (ekran dəyişmir). Dayandırıldı. Son nəticə: $lastResult"

            when (action) {
                "done" -> return "Tamamlandı: " + act.optString("result").ifBlank { "tapşırıq yerinə yetirildi." }
                "fail" -> return "Alınmadı: " + act.optString("reason").ifBlank { "naməlum səbəb" }
                "ask_user" -> return "İSTİFADƏÇİDƏN SORUŞ: " + act.optString("question") +
                    " (cavab gələndə phone_agent-i yenidən çağır və cavabı tapşırığa əlavə et)"
            }

            val eventRevision = svc.uiRevision()
            lastResult = try {
                execute(svc, snap, act, action)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                "Xəta: ${e.message ?: e.javaClass.simpleName}"
            }
            // Keep a small record so multi-step tasks retain context without resending old screens.
            // Do not retain typed text in the model's action history.
            val detail = when (action) {
                "open_app" -> act.optString("name").take(60)
                "click", "long_click" -> snap?.byIndex(act.optInt("index", -1))?.label.orEmpty().take(60)
                "scroll" -> act.optString("direction").take(12)
                else -> ""
            }
            val outcome = if (lastResult.startsWith("OK")) "OK" else lastResult.take(100)
            recent.addLast("$action $detail → $outcome")
            while (recent.size > 5) recent.removeFirst()
            // Wait for accessibility events to settle the next screen read. A bounded
            // event wait replaces the old fixed 900/250 ms sleep after every action.
            if (action in setOf("open_app", "click", "tap", "long_click", "type", "scroll", "swipe", "back", "home", "recents")) {
                svc.awaitUiSettled(eventRevision, if (action == "open_app") 700L else 240L)
            }
            // Reuse a short navigation plan only while each label resolves uniquely on
            // the current screen. Any mismatch returns control to the model.
            val planned = act.optJSONArray("next_click_labels")
            if (lastResult.startsWith("OK") && action in setOf("click", "open_app", "back", "home") && planned != null) {
                var expectedPackage = if (action == "open_app") "" else snap?.pkg.orEmpty()
                for (i in 0 until minOf(planned.length(), 2)) {
                    coroutineContext.ensureActive()
                    if (cancelled || step + extraSteps >= maxSteps) break
                    val current = svc.snapshot() ?: break
                    if (current.pkg == ctx.packageName || current.pkg.isBlank()) break
                    if (expectedPackage.isBlank()) expectedPackage = current.pkg
                    if (current.pkg != expectedPackage) break
                    val next = navigationClick(planned.optString(i), current) ?: break
                    val revision = svc.uiRevision()
                    val result = execute(svc, current, next, "click")
                    extraSteps++
                    log("⌖ navigation: $result")
                    recent.addLast("click ${planned.optString(i).take(60)} → ${result.take(80)}")
                    while (recent.size > 5) recent.removeFirst()
                    lastResult = result
                    if (!result.startsWith("OK")) break
                    svc.awaitUiSettled(revision, 240L)
                }
            }
        }
        return "Addım limiti ($maxSteps) bitdi, tapşırıq tam bitmədi. Son vəziyyət: $lastResult"
    }

    private fun shortParams(a: JSONObject): String {
        val parts = ArrayList<String>()
        for (k in listOf("name", "index", "text", "direction", "x", "y", "ms")) if (a.has(k)) parts.add("$k=${a.opt(k).toString().take(40)}")
        return parts.joinToString(" ")
    }

    private fun parseJson(s: String): JSONObject? {
        val a = s.indexOf('{')
        val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try { JSONObject(s.substring(a, b + 1)) } catch (e: Exception) { null }
    }

    private suspend fun confirmIfRisky(act: JSONObject, what: String, label: String): String? {
        val flagged = act.optString("risk").equals("high", true)
        val keyword = SENSITIVE.containsMatchIn(label) || SENSITIVE.containsMatchIn(what)
        if (!(flagged || keyword) || !settings.confirmRisky) return null
        val ok = askUser("Həssas addım", "$what\n\nTətbiq/element: ${label.ifBlank { "—" }}")
        return if (ok) null else "İstifadəçi bu addımı RƏDD ETDİ. Başqa yol seç və ya fail/ask_user et."
    }

    private suspend fun execute(svc: JarvisAccessibilityService, snap: ScreenSnapshot?, a: JSONObject, action: String): String {
        val pkg = snap?.pkg.orEmpty()
        val selfScreen = pkg == ctx.packageName
        fun node(): UiNode? = snap?.byIndex(a.optInt("index", -1))

        when (action) {
            "open_app" -> {
                val name = a.optString("name")
                return phone.execute("open_app", JSONObject().put("app_name", name))
            }
            "back", "home", "recents", "notifications", "quick_settings" ->
                return if (svc.global(action)) "OK: $action" else "Alınmadı: $action"
            "wait" -> {
                delay(a.optLong("ms", 1000).coerceIn(200, 8000))
                return "OK: gözlədi"
            }
        }
        if (selfScreen && action in setOf("click", "tap", "long_click", "type", "swipe", "scroll")) {
            return "Fokus JARVIS-in öz ekranındadır. Əvvəlcə open_app və ya home istifadə et."
        }

        when (action) {
            "click", "long_click" -> {
                val n = node() ?: return "Belə element yoxdur (index ${a.optInt("index", -1)}). Ekranı yenidən oxu."
                confirmIfRisky(a, "Toxun: \"${n.label}\" ($pkg)", n.label)?.let { return it }
                val ok = if (action == "click") svc.click(n) else svc.longClick(n)
                return if (ok) "OK: $action [${n.index}] ${n.label}" else "Alınmadı: $action"
            }
            "tap" -> {
                confirmIfRisky(a, "Koordinata toxun (${a.optInt("x")}, ${a.optInt("y")}) ($pkg)", "")?.let { return it }
                return if (svc.tap(a.optInt("x"), a.optInt("y"))) "OK: tap" else "Alınmadı: tap"
            }
            "type" -> {
                val text = a.optString("text")
                val n = if (a.has("index")) node() else null
                if (a.has("index") && n == null) return "Belə element yoxdur."
                if (n?.node?.isPassword == true) return "REFUSED: parol sahəsinə yazmaq qadağandır. ask_user ilə istifadəçiyə özü yazmasını de."
                confirmIfRisky(a, "Mətn yaz: \"${text.take(80)}\" ($pkg)", "")?.let { return it }
                val r = svc.setText(n, text)
                if (r != "OK") return r
                if (a.optBoolean("submit", false)) {
                    delay(250)
                    if (!svc.pressEnter()) return "OK: yazıldı (Enter göndərilə bilmədi — axtarış/göndər düyməsinə toxun)."
                }
                return "OK: yazıldı"
            }
            "scroll" -> return if (svc.scroll(a.optString("direction", "down"))) "OK: scroll" else "Alınmadı: scroll"
            "swipe" -> return if (svc.swipe(a.optInt("x1"), a.optInt("y1"), a.optInt("x2"), a.optInt("y2"))) "OK: swipe" else "Alınmadı: swipe"
        }
        return "Naməlum əməl: $action"
    }
}
