package com.jarvis.android.core

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Telefon ekranını "görmək" (element ağacı + skrinşot) və idarə etmək (toxun, yaz, sürüşdür, geri/ev).
 * Hamısı JarvisAccessibilityService vasitəsilə; xidmət aktiv deyilsə Əlçatanlıq ayarları açılır.
 */
object ScreenControl {
    /** DAYAN düyməsi / PAUSE basılanda true olur; yeni istifadəçi əmrində sıfırlanır. */
    @Volatile var aborted = false

    private val lock = Any()
    private val lastNodes = ArrayList<AccessibilityNodeInfo>()
    private val exec = Executors.newSingleThreadExecutor()

    private val svc: JarvisAccessibilityService? get() = JarvisAccessibilityService.active()
    val isEnabled: Boolean get() = svc != null

    const val NOT_ENABLED =
        "Ekran idarəsi üçün Əlçatanlıq xidməti aktiv deyil. Əlçatanlıq ayarlarını açdım: " +
            "'J.A.R.V.I.S ekran idarəsi' xidmətini aç. (Android 13+: Tətbiq məlumatı → ⋮ → 'Məhdud ayarlara icazə ver' əvvəlcə lazım ola bilər.)"

    fun openSettings(ctx: Context) {
        try {
            ctx.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    fun currentPackage(): String = try { svc?.rootInActiveWindow?.packageName?.toString().orEmpty() } catch (_: Exception) { "" }

    // ───────────────────────── Risk qiymətləndirməsi ─────────────────────────
    private val RISKY = Regex(
        "\\b(gonder|send|sil|delete|remove|ode|pay|satin al|buy|purchase|transfer|kocur|tesdiq|confirm|order|sifaris|" +
            "post|paylas|share|cixis|logout|log out|sign out|uninstall|sifirla|reset|format)\\b",
    )
    private val MESSAGING = listOf(
        "whatsapp", "telegram", "messaging", "mms", "sms", "android.gm", "gmail", "outlook", "instagram", "facebook",
        "messenger", "viber", "signal", "twitter", "discord", "slack", "teams", "snapchat",
    )

    fun isRisky(label: String): Boolean = RISKY.containsMatchIn(WakeWord.fold(label))
    fun isMessagingApp(): Boolean {
        val p = currentPackage().lowercase()
        return MESSAGING.any { p.contains(it) }
    }

    /** Əməliyyatın hədəfinin adı (təsdiq mətni / risk yoxlaması üçün). */
    fun targetLabel(a: JSONObject): String {
        val idx = a.optInt("index", -1)
        return when {
            a.optString("action").lowercase() == "tap_text" -> a.optString("text")
            idx >= 0 -> synchronized(lock) { lastNodes.getOrNull(idx) }?.let { labelOf(it) }.orEmpty()
            else -> ""
        }
    }

    // ───────────────────────── Ekranı oxuma ─────────────────────────
    private fun labelOf(n: AccessibilityNodeInfo): String {
        if (n.isPassword) return "[parol sahəsi]"
        val t = n.text?.toString().orEmpty()
        if (t.isNotBlank()) return t.replace('\n', ' ')
        val c = n.contentDescription?.toString().orEmpty()
        if (c.isNotBlank()) return c.replace('\n', ' ')
        val h = n.hintText?.toString().orEmpty()
        if (h.isNotBlank()) return h.replace('\n', ' ')
        return ""
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (n == null || depth > 40 || out.size > 400) return
        if (n.isVisibleToUser) {
            if (labelOf(n).isNotBlank() || n.isClickable || n.isEditable || n.isScrollable) out.add(n)
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), out, depth + 1)
    }

    private fun line(i: Int, n: AccessibilityNodeInfo): String {
        val r = Rect()
        n.getBoundsInScreen(r)
        val flags = ArrayList<String>()
        if (n.isClickable) flags.add("klik")
        if (n.isEditable) flags.add("yazı")
        if (n.isScrollable) flags.add("scroll")
        if (n.isCheckable) flags.add(if (n.isChecked) "seçili" else "seçilməyib")
        val cls = n.className?.toString()?.substringAfterLast('.') ?: "View"
        val label = labelOf(n).take(70)
        return "[$i] $cls \"$label\" ${flags.joinToString("/")} @${r.centerX()},${r.centerY()}"
    }

    fun read(ctx: Context, maxItems: Int = 80): String {
        val s = svc ?: run { openSettings(ctx); return NOT_ENABLED }
        val root = s.rootInActiveWindow
            ?: return "Ekran məzmunu oxuna bilmədi (aktiv pəncərə yoxdur və ya tətbiq oxumağa icazə vermir). see_phone_screen sına."
        val items = ArrayList<AccessibilityNodeInfo>()
        collect(root, items, 0)
        val max = maxItems.coerceIn(10, 200)
        val shown = items.take(max)
        synchronized(lock) { lastNodes.clear(); lastNodes.addAll(shown) }
        val dm = ctx.resources.displayMetrics
        val sb = StringBuilder("Tətbiq: ${root.packageName}\nEkran: ${dm.widthPixels}x${dm.heightPixels}\n")
        shown.forEachIndexed { i, n -> sb.append(line(i, n)).append('\n') }
        if (items.size > max) sb.append("… (${items.size - max} element daha; scroll et və ya max_items artır)\n")
        if (shown.isEmpty()) sb.append("(oxuna bilən element yoxdur — see_phone_screen sına)\n")
        return sb.toString().trim()
    }

    // ───────────────────────── Jestlər ─────────────────────────
    private suspend fun gesture(s: AccessibilityService, path: Path, durMs: Long): Boolean {
        val d = CompletableDeferred<Boolean>()
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durMs.coerceAtLeast(1)))
            .build()
        val started = s.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { d.complete(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { d.complete(false) }
        }, null)
        if (!started) return false
        return d.await()
    }

    private suspend fun tapPoint(s: AccessibilityService, x: Float, y: Float, durMs: Long = 50): Boolean {
        val p = Path()
        p.moveTo(x, y)
        return gesture(s, p, durMs)
    }

    private suspend fun swipe(s: AccessibilityService, x1: Float, y1: Float, x2: Float, y2: Float, durMs: Long): Boolean {
        val p = Path()
        p.moveTo(x1, y1)
        p.lineTo(x2, y2)
        return gesture(s, p, durMs)
    }

    private fun clickableAncestor(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var d = 0
        while (c != null && d < 6) {
            if (c.isClickable) return c
            c = c.parent
            d++
        }
        return null
    }

    private suspend fun clickNode(s: AccessibilityService, n: AccessibilityNodeInfo, long: Boolean): Boolean {
        val c = clickableAncestor(n)
        if (!long && c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val r = Rect()
        n.getBoundsInScreen(r)
        return tapPoint(s, r.centerX().toFloat(), r.centerY().toFloat(), if (long) 900 else 50)
    }

    private fun findEditable(n: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        if (n.isVisibleToUser && n.isEditable) return n
        for (i in 0 until n.childCount) findEditable(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    private fun findScrollable(n: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        if (n.isVisibleToUser && n.isScrollable) return n
        for (i in 0 until n.childCount) findScrollable(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    // ───────────────────────── Əməliyyatlar ─────────────────────────
    suspend fun act(ctx: Context, a: JSONObject): String {
        val s = svc ?: run { openSettings(ctx); return NOT_ENABLED }
        if (aborted) return "Dayandırıldı (DAYAN/PAUSE). İstifadəçi yeni əmr verməyincə ekran əməliyyatı edilmir."
        val action = a.optString("action").trim().lowercase()
        val idx = a.optInt("index", -1)
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        val result: String = when (action) {
            "back" -> if (s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) "Geri basıldı." else "Geri alınmadı."
            "home" -> if (s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) "Ana ekrana keçildi." else "Ana ekrana keçilmədi."
            "recents" -> if (s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) "Son tətbiqlər açıldı." else "Açılmadı."
            "notifications" -> if (s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)) "Bildiriş paneli açıldı." else "Açılmadı."
            "quick_settings" -> if (s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)) "Sürətli ayarlar açıldı." else "Açılmadı."

            "wait" -> {
                delay(a.optLong("duration_ms", 1000).coerceIn(200, 8000))
                "Gözlənildi."
            }

            "tap", "long_press" -> {
                val long = action == "long_press"
                if (idx >= 0) {
                    val n = synchronized(lock) { lastNodes.getOrNull(idx) }
                        ?: return "[$idx] elementi tapılmadı. Əvvəl read_screen çağır."
                    if (!n.refresh()) return "Ekran dəyişib; read_screen ilə yenidən oxu."
                    val label = labelOf(n).take(40)
                    if (clickNode(s, n, long)) "Toxunuldu: [$idx] \"$label\"" else "Toxunuş alınmadı: [$idx]"
                } else if (a.has("x") && a.has("y")) {
                    val x = a.optDouble("x").toFloat().coerceIn(0f, w)
                    val y = a.optDouble("y").toFloat().coerceIn(0f, h)
                    if (tapPoint(s, x, y, if (long) 900 else 50)) "Toxunuldu: ${x.toInt()},${y.toInt()}" else "Toxunuş alınmadı."
                } else "tap üçün index və ya x,y lazımdır."
            }

            "tap_text" -> {
                val text = a.optString("text").trim()
                if (text.isEmpty()) return "tap_text üçün text lazımdır."
                val root = s.rootInActiveWindow ?: return "Ekran oxuna bilmədi."
                val hit = root.findAccessibilityNodeInfosByText(text).firstOrNull { it.isVisibleToUser }
                    ?: return "'$text' ekranda tapılmadı. read_screen ilə baxıb dəqiq mətni seç."
                if (clickNode(s, hit, false)) "Toxunuldu: \"$text\"" else "Toxunuş alınmadı: \"$text\""
            }

            "type" -> {
                val txt = a.optString("text")
                val root = s.rootInActiveWindow ?: return "Ekran oxuna bilmədi."
                var target: AccessibilityNodeInfo? =
                    if (idx >= 0) synchronized(lock) { lastNodes.getOrNull(idx) } else root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (target == null || !target.isEditable) target = findEditable(root)
                if (target == null) return "Yazı sahəsi tapılmadı. Əvvəl sahəyə toxun (tap), sonra type et."
                if (target.isPassword) return "Parol sahəsinə yazmaq qadağandır. İstifadəçi özü yazmalıdır."
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle()
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, txt)
                val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!ok) return "Mətn yazıla bilmədi."
                delay(300)
                val sub = if (a.optBoolean("submit", false)) pressEnter(s) else ""
                "Yazıldı: \"${txt.take(60)}\"$sub"
            }

            "enter" -> pressEnter(s).trim().ifEmpty { "Enter göndərilmədi." }

            "scroll" -> {
                val dir = a.optString("direction", "down").lowercase()
                val sc = findScrollable(s.rootInActiveWindow)
                val acted = when (dir) {
                    "down" -> sc?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    "up" -> sc?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    else -> null
                }
                if (acted == true) "Sürüşdürüldü: $dir"
                else {
                    val ok = when (dir) {
                        "down" -> swipe(s, w / 2, h * 0.72f, w / 2, h * 0.28f, 350)
                        "up" -> swipe(s, w / 2, h * 0.28f, w / 2, h * 0.72f, 350)
                        "left" -> swipe(s, w * 0.8f, h / 2, w * 0.2f, h / 2, 350)
                        "right" -> swipe(s, w * 0.2f, h / 2, w * 0.8f, h / 2, 350)
                        else -> return "direction: up | down | left | right"
                    }
                    if (ok) "Sürüşdürüldü: $dir" else "Sürüşdürmə alınmadı."
                }
            }

            "swipe" -> {
                if (!(a.has("x") && a.has("y") && a.has("x2") && a.has("y2"))) return "swipe üçün x,y,x2,y2 lazımdır."
                val ok = swipe(
                    s, a.optDouble("x").toFloat(), a.optDouble("y").toFloat(),
                    a.optDouble("x2").toFloat(), a.optDouble("y2").toFloat(), a.optLong("duration_ms", 350).coerceIn(50, 3000),
                )
                if (ok) "Sürüşdürüldü." else "Sürüşdürmə alınmadı."
            }

            else -> return "Naməlum action: $action. tap | tap_text | long_press | type | enter | scroll | swipe | back | home | recents | notifications | quick_settings | wait"
        }
        delay(600) // UI otursun
        return "$result (nəticəni read_screen ilə yoxla)"
    }

    private fun pressEnter(s: AccessibilityService): String {
        val root = s.rootInActiveWindow ?: return ""
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return ""
        if (Build.VERSION.SDK_INT < 30) return " (Enter üçün Android 11+ lazımdır; ekrandakı Göndər/Axtar düyməsinə toxun)"
        val ok = f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return if (ok) " + Enter" else " (Enter alınmadı; ekrandakı düyməyə toxun)"
    }

    // ───────────────────────── Skrinşot (Android 11+) ─────────────────────────
    suspend fun screenshotB64(): String? {
        val s = svc ?: return null
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { cont ->
            try {
                s.takeScreenshot(Display.DEFAULT_DISPLAY, exec, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                        try {
                            val hw = r.hardwareBuffer
                            val hwBmp = Bitmap.wrapHardwareBuffer(hw, r.colorSpace)
                            val soft = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                            hw.close()
                            if (soft == null) { cont.resume(null); return }
                            val maxW = 1000
                            val bmp = if (soft.width > maxW)
                                Bitmap.createScaledBitmap(soft, maxW, soft.height * maxW / soft.width, true) else soft
                            val out = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
                            cont.resume(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                        } catch (e: Exception) {
                            cont.resume(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) { cont.resume(null) }
                })
            } catch (e: Exception) {
                cont.resume(null)
            }
        }
    }
}
