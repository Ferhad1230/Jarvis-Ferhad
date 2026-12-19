package com.jarvis.android.core

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/** Ekranın oxunmuş bir elementi. `index` agent üçün qısa ünvandır. */
class UiNode(val index: Int, val node: AccessibilityNodeInfo, val rect: Rect, val line: String, val label: String)

class ScreenSnapshot(val pkg: String, val width: Int, val height: Int, val text: String, val nodes: List<UiNode>) {
    fun byIndex(i: Int): UiNode? = nodes.firstOrNull { it.index == i }
}

/**
 * Telefon ekranını oxuyan və idarə edən xidmət. İstifadəçi onu Ayarlar → Əlçatımlılıq bölməsindən əl ilə aktivləşdirməlidir
 * (Android bunu proqramla etməyə icazə vermir).
 */
class JarvisAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: JarvisAccessibilityService? = null
        private val screenshotExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "jarvis-screenshot").apply { isDaemon = true }
        }

        fun isEnabled(ctx: Context): Boolean {
            val want = ComponentName(ctx, JarvisAccessibilityService::class.java).flattenToString()
            val enabled = AndroidSettings.Secure.getString(ctx.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            return enabled.split(':').any { it.equals(want, ignoreCase = true) }
        }

        fun active(): JarvisAccessibilityService? {
            val service = instance ?: return null
            return service.takeIf { isEnabled(it) }
        }
    }

    @Volatile private var last: ScreenSnapshot? = null
    @Volatile private var uiEventRevision = 0L
    @Volatile private var lastUiEventAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        last = null
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            uiEventRevision++
            lastUiEventAt = android.os.SystemClock.elapsedRealtime()
        }
    }
    override fun onInterrupt() {}

    fun uiRevision(): Long = uiEventRevision

    /** Wait for a screen update to settle, with a short timeout if the app emits no event. */
    suspend fun awaitUiSettled(previousRevision: Long, timeoutMs: Long) {
        val started = android.os.SystemClock.elapsedRealtime()
        var sawChange = false
        while (android.os.SystemClock.elapsedRealtime() - started < timeoutMs) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (uiEventRevision != previousRevision) {
                sawChange = true
                if (now - lastUiEventAt >= 110L) return
            } else if (!sawChange && now - started >= 180L) {
                return
            }
            delay(35L)
        }
    }

    // ───────────────────────── Oxuma ─────────────────────────
    private fun clip(s: CharSequence?, n: Int = 70): String {
        val t = (s?.toString() ?: "").replace("\n", " ").trim()
        return if (t.length > n) t.take(n) + "…" else t
    }

    fun foregroundPackage(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    /** Aktiv pəncərənin sadələşdirilmiş ağacı (maks. ~150 element). */
    fun snapshot(maxNodes: Int = 150): ScreenSnapshot? {
        val root = rootInActiveWindow ?: return null
        val dm = resources.displayMetrics
        val out = ArrayList<UiNode>()
        val sb = StringBuilder()

        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (out.size >= maxNodes || depth > 40) return
            if (!n.isVisibleToUser) return
            val text = clip(n.text)
            val desc = clip(n.contentDescription)
            val interactive = n.isClickable || n.isLongClickable || n.isEditable || n.isScrollable || n.isCheckable
            if (text.isNotEmpty() || desc.isNotEmpty() || interactive) {
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) {
                    val idx = out.size + 1
                    val cls = (n.className?.toString() ?: "").substringAfterLast('.')
                    val flags = ArrayList<String>()
                    if (n.isClickable) flags.add("click")
                    if (n.isLongClickable) flags.add("long")
                    if (n.isEditable) flags.add("edit")
                    if (n.isScrollable) flags.add("scroll")
                    if (n.isCheckable) flags.add(if (n.isChecked) "checked" else "unchecked")
                    if (n.isFocused) flags.add("focused")
                    if (n.isPassword) flags.add("PASSWORD")
                    if (!n.isEnabled) flags.add("disabled")
                    val id = n.viewIdResourceName?.substringAfter(":id/").orEmpty()
                    val label = listOf(text, desc).filter { it.isNotEmpty() }.joinToString(" / ")
                    val line = buildString {
                        append('[').append(idx).append("] ").append(cls)
                        if (text.isNotEmpty()) append(" \"").append(text).append('"')
                        if (desc.isNotEmpty() && desc != text) append(" desc=\"").append(desc).append('"')
                        if (id.isNotEmpty()) append(" id=").append(id)
                        if (flags.isNotEmpty()) append(" {").append(flags.joinToString(",")).append('}')
                        append(" @").append(r.centerX()).append(',').append(r.centerY())
                    }
                    out.add(UiNode(idx, n, r, line, label))
                    sb.append(line).append('\n')
                }
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                walk(c, depth + 1)
            }
        }
        walk(root, 0)
        val snap = ScreenSnapshot(root.packageName?.toString().orEmpty(), dm.widthPixels, dm.heightPixels, sb.toString().trimEnd(), out)
        last = snap
        return snap
    }

    fun lastSnapshot(): ScreenSnapshot? = last

    /** JPEG (base64) ekran görüntüsü. Android 11+ tələb olunur; FLAG_SECURE pəncərələr qara çıxır. */
    suspend fun screenshotJpegB64(maxDim: Int = 900, quality: Int = 68): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                // Bitmap copy, scaling, JPEG compression and Base64 run off the main/UI thread.
                takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val hb = result.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                            var bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hb.close()
                            if (bmp == null) { if (cont.isActive) cont.resume(null); return }
                            val longest = maxOf(bmp.width, bmp.height)
                            if (longest > maxDim) {
                                val s = maxDim.toFloat() / longest
                                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
                            }
                            val bos = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                            if (cont.isActive) cont.resume(Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                })
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    // ───────────────────────── Hərəkətlər ─────────────────────────
    private suspend fun gesture(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(1))).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    suspend fun tap(x: Int, y: Int): Boolean {
        val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return gesture(p, 60)
    }

    suspend fun longPress(x: Int, y: Int): Boolean {
        val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return gesture(p, 700)
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 350): Boolean {
        val p = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
        return gesture(p, durationMs)
    }

    /** direction: down = məzmun aşağı sürüşür (barmaq yuxarı), up, left, right */
    suspend fun scroll(direction: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        return when (direction.lowercase()) {
            "down" -> swipe(w / 2, (h * 0.72f).toInt(), w / 2, (h * 0.28f).toInt())
            "up" -> swipe(w / 2, (h * 0.28f).toInt(), w / 2, (h * 0.72f).toInt())
            "left" -> swipe((w * 0.8f).toInt(), h / 2, (w * 0.2f).toInt(), h / 2)
            "right" -> swipe((w * 0.2f).toInt(), h / 2, (w * 0.8f).toInt(), h / 2)
            else -> false
        }
    }

    /** Elementə toxun: əvvəl ACTION_CLICK (özü və ya klik edilən ata), alınmazsa koordinat toxunuşu. */
    suspend fun click(n: UiNode): Boolean {
        var cur: AccessibilityNodeInfo? = n.node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable && cur.isEnabled && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }
        return tap(n.rect.centerX(), n.rect.centerY())
    }

    suspend fun longClick(n: UiNode): Boolean {
        if (n.node.isLongClickable && n.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
        return longPress(n.rect.centerX(), n.rect.centerY())
    }

    /** Mətn yaz. node null isə fokuslanmış/ilk redaktə olunan sahə. Parol sahələri rədd edilir. */
    fun setText(n: UiNode?, text: String): String {
        val snap = last
        val target = n?.node
            ?: findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: snap?.nodes?.firstOrNull { it.node.isEditable }?.node
            ?: return "Redaktə olunan sahə tapılmadı."
        if (target.isPassword) return "REFUSED: parol sahəsinə yazmaq qadağandır."
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "OK" else "Mətn yazıla bilmədi (sahə mətn qəbul etmir)."
    }

    fun pressEnter(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (f != null && f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
        }
        return false
    }

    fun global(name: String): Boolean = when (name.lowercase()) {
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        else -> false
    }
}
