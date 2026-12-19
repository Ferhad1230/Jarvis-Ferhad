package com.jarvis.android

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Ekranı oxuyur və istifadəçi əvəzinə toxunur/yazır/sürüşdürür (ScreenControl bu xidmətdən istifadə edir).
 * Təsdiq pəncərəsi TYPE_ACCESSIBILITY_OVERLAY ilə istənilən tətbiqin üstündə göstərilir (əlavə icazə lazım deyil).
 */
class JarvisAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: JarvisAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /** Ekran üstündə TƏSDİQ / LƏĞV pəncərəsi. 60 san cavab verilməzsə → false. */
    suspend fun confirm(title: String, message: String): Boolean = withContext(Dispatchers.Main) {
        val ctx = this@JarvisAccessibilityService
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val d = CompletableDeferred<Boolean>()
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(px(18), px(16), px(18), px(16))
        box.setBackgroundColor(Color.parseColor("#F2061A1F"))

        val t = TextView(ctx)
        t.text = title
        t.setTextColor(Color.parseColor("#00E5C8"))
        t.textSize = 16f
        box.addView(t)

        val m = TextView(ctx)
        m.text = message
        m.setTextColor(Color.WHITE)
        m.textSize = 14f
        m.setPadding(0, px(8), 0, px(12))
        box.addView(m)

        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        val no = Button(ctx)
        no.text = "LƏĞV"
        no.setOnClickListener { d.complete(false) }
        val yes = Button(ctx)
        yes.text = "TƏSDİQ"
        yes.setOnClickListener { d.complete(true) }
        row.addView(no, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(yes, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(row)

        val lp = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.9).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.CENTER
        wm.addView(box, lp)
        val ok = withTimeoutOrNull(60_000L) { d.await() } ?: false
        try { wm.removeView(box) } catch (_: Exception) {}
        ok
    }
}
