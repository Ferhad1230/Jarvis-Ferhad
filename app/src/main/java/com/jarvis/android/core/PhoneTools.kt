package com.jarvis.android.core

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings as AndroidSettings
import android.view.KeyEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

interface PhoneHost {
    suspend fun setCamera(on: Boolean): String
    /** deliver_answer(destination=chat): mətni söhbət siyahısına JARVIS cavabı kimi yazır. */
    fun writeAnswer(text: String)
}

/**
 * Android-yerli alətlər. Mətnlər masaüstü ilə eyni tonda (qısa, türkcə/azərbaycan oxunaqlı) qaytarılır.
 * Xəta nəticələri "hata/izin gerekiyor/bulunamadı" kimi açar sözlər daşıyır ki, nəzarətçi onları tanısın.
 */
class PhoneTools(
    private val ctx: Context,
    private val memory: MemoryStore,
    private val settings: Settings,
    private val host: PhoneHost,
) {
    private val trLocale = Locale("tr")

    private val gem = GeminiTools(ctx, settings, host, { whatsapp(it) }, { browser("search", "", it) })

    suspend fun execute(name: String, a: JSONObject): String = try {
        when (name) {
            "open_app" -> openApp(a.optString("app_name"))
            "sys_info" -> sysInfo(a.optString("query", "all"))
            "get_weather" -> weather(a.optString("location").ifBlank { null })
            "get_calendar_events" -> getCalendar(a.optString("query", "today"), a.optInt("limit", 0))
            "add_calendar_event" -> addCalendar(a)
            "delete_calendar_event" -> deleteCalendar(a)
            "get_reminders" -> getReminders(a.optString("query", "upcoming"), a.optInt("limit", 8))
            "add_reminder" -> addReminder(a)
            "set_alarm" -> setAlarm(a.optInt("hour", -1), a.optInt("minute", -1), a.optString("label"))
            "browser_control" -> browser(a.optString("action"), a.optString("url"), a.optString("query"))
            "play_media" -> playMedia(a.optString("query"), a.optString("provider", "auto"), a.optBoolean("autoplay", true))
            "control_media" -> controlMedia(a.optString("action", "pause"))
            "toggle_webcam" -> host.setCamera(a.optString("action", "start").trim().lowercase() == "start")
            "save_memory" -> saveMemory(a)
            "delete_memory" -> memory.delete(a.optString("category"), a.optString("key"), a.optString("match_text"))
            "send_whatsapp_message" -> whatsapp(a)
            "save_whatsapp_contact" -> saveContact(a)
            "read_screen" -> ScreenControl.read(ctx, a.optInt("max_items", 80))
            "screen_action" -> ScreenControl.act(ctx, a)
            "see_phone_screen" -> gem.lookAtScreen(a.optString("query"))
            "calculate" -> MathEval.run(a.optString("expression"))
            "solve_math" -> gem.solveMath(a.optString("problem"))
            "code_assist" -> gem.codeAssist(a)
            "google_search" -> gem.googleSearch(a.optString("query"), a.optInt("max_results", 5), a.optBoolean("open_browser", false))
            "ask_gemini" -> gem.askGemini(a)
            "deliver_answer" -> gem.deliverAnswer(a)
            "get_youtube_channel_report" -> "Bu araç yalnız bilgisayar ajanında çalışır (PC bağlı değil)."
            "analyze_screen" -> "Ekran analizi yalnız bilgisayarda mümkün. PC bağlantısını aç."
            "shell_run" -> "shell_run yalnız bilgisayarda çalışır (PC bağlı değil)."
            else -> "Bilinmeyen araç: $name"
        }
    } catch (e: SecurityException) {
        "İzin gerekiyor: ${e.message}"
    } catch (e: Exception) {
        "Hata: ${e.message ?: e.javaClass.simpleName}"
    }

    // ═════════════════════════ Ümumi köməkçilər ═════════════════════════
    private fun start(i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(i); true } catch (e: Exception) { false }
    }

    private fun fold(s: String): String {
        val t = Normalizer.normalize(s.trim().lowercase(trLocale).replace("ı", "i"), Normalizer.Form.NFD)
        return t.replace(Regex("\\p{Mn}+"), "").replace(Regex("\\s+"), " ")
    }

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            dp[i][j] = minOf(
                dp[i - 1][j] + 1, dp[i][j - 1] + 1,
                dp[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
            )
        }
        return 1.0 - dp[a.length][b.length].toDouble() / maxOf(a.length, b.length)
    }

    private suspend fun need(vararg perms: String): Boolean = PermissionGate.ensure(ctx, arrayOf(*perms))

    // ═════════════════════════ open_app ═════════════════════════
    private val packageAliases = mapOf(
        "chrome" to "com.android.chrome", "krom" to "com.android.chrome", "google chrome" to "com.android.chrome",
        "whatsapp" to "com.whatsapp", "youtube" to "com.google.android.youtube", "spotify" to "com.spotify.music",
        "telegram" to "org.telegram.messenger", "instagram" to "com.instagram.android",
        "maps" to "com.google.android.apps.maps", "haritalar" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm", "photos" to "com.google.android.apps.photos",
        "fotograflar" to "com.google.android.apps.photos", "discord" to "com.discord", "zoom" to "us.zoom.videomeetings",
        "teams" to "com.microsoft.teams", "slack" to "com.Slack", "notion" to "notion.id",
    )

    private suspend fun openApp(appName: String): String {
        val raw = appName.trim()
        if (raw.isEmpty()) return "Uygulama adı belirtilmedi."
        val needle = fold(raw)

        // Sistem qısayolları
        val special: Intent? = when (needle) {
            "ayarlar", "settings" -> Intent(AndroidSettings.ACTION_SETTINGS)
            "kamera", "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "saat", "clock", "alarm" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "telefon", "phone", "dialer" -> Intent(Intent.ACTION_DIAL)
            "takvim", "calendar" -> Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time"))
            else -> null
        }
        if (special != null && start(special)) return "$raw açıldı."

        val pm = ctx.packageManager
        val pkgAlias = packageAliases[needle]
        if (pkgAlias != null) {
            val li = pm.getLaunchIntentForPackage(pkgAlias)
            if (li != null && start(li)) return "$raw açıldı."
        }

        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = withContext(Dispatchers.Default) {
            pm.queryIntentActivities(main, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        }
        var best: Pair<String, String>? = null
        var bestScore = 0.0
        for (app in apps) {
            val cand = fold(app.first)
            if (cand.isEmpty()) continue
            var score = when {
                cand == needle -> 300.0
                cand.startsWith(needle) -> 220.0
                cand.contains(needle) -> 160.0
                else -> {
                    var r = similarity(needle, cand)
                    for (w in cand.split(" ")) r = maxOf(r, similarity(needle, w))
                    if (r < 0.72) 0.0 else 60.0 + r * 50.0
                }
            }
            if (score > 0) score -= minOf(40.0, cand.length / 4.0)
            if (score > bestScore) { bestScore = score; best = app }
        }
        val hit = best ?: return "'$appName' bulunamadı veya açılamadı."
        val li = pm.getLaunchIntentForPackage(hit.second) ?: return "'${hit.first}' açılamadı."
        return if (start(li)) "${hit.first} açıldı." else "'${hit.first}' açılamadı (arka planda başlatma kısıtlı olabilir)."
    }

    // ═════════════════════════ sys_info ═════════════════════════
    private fun sysInfo(q0: String): String {
        val q = q0.lowercase().trim()
        val out = ArrayList<String>()
        fun has(vararg k: String) = q == "all" || q in k
        if (has("battery", "pil")) out.add(battery())
        if (has("cpu", "işlemci", "islemci")) out.add("CPU: ${Runtime.getRuntime().availableProcessors()} çekirdek (Android kullanım yüzdesini uygulamalara açmaz).")
        if (has("ram", "bellek", "memory")) out.add(ram())
        if (has("disk", "depolama")) out.add(disk())
        if (has("time", "saat", "zaman")) out.add("Saat: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")))
        if (has("date", "tarih")) out.add("Tarih: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("d MMMM yyyy, EEEE", trLocale)))
        if (has("network", "ağ", "ag", "wifi")) out.add(network())
        if (out.isEmpty()) out.add("Bilinmeyen sorgu: $q. battery/cpu/ram/disk/time/date/network/all kullanın.")
        return out.joinToString("\n")
    }

    private fun battery(): String {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val st = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (st?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) > 0
        return "Pil: %$pct — ${if (plugged) "Şarj oluyor" else "Pilde"}"
    }

    private fun ram(): String {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val total = mi.totalMem / 1073741824.0
        val used = (mi.totalMem - mi.availMem) / 1073741824.0
        return String.format(Locale.US, "RAM: %.1fGB / %.1fGB kullanımda (%%%d)", used, total, (used / total * 100).toInt())
    }

    private fun disk(): String {
        val sf = StatFs(Environment.getDataDirectory().path)
        val total = sf.blockCountLong * sf.blockSizeLong / 1073741824.0
        val free = sf.availableBlocksLong * sf.blockSizeLong / 1073741824.0
        return String.format(Locale.US, "Depolama: %.1fGB kullanıldı, %.1fGB boş (toplam %.1fGB)", total - free, free, total)
    }

    private fun network(): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "Ağ bağlantısı bulunamadı."
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Ağ: Wi-Fi bağlı"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Ağ: Mobil veri bağlı"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ağ: Ethernet bağlı"
            else -> "Ağ: bağlı"
        }
    }

    // ═════════════════════════ get_weather (wttr.in) ═════════════════════════
    @Volatile var lastWeatherCity: String = ""

    suspend fun weather(location: String?): String = withContext(Dispatchers.IO) {
        val target = location?.trim().orEmpty()
        val url = (if (target.isNotEmpty()) "https://wttr.in/${Uri.encode(target)}" else "https://wttr.in") + "?format=j1"
        val payload = try {
            Http.client.newCall(Request.Builder().url(url).header("User-Agent", "JARVIS Android").build()).execute().use { r ->
                if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
                JSONObject(r.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            return@withContext if (target.isNotEmpty()) "$target için hava durumu bilgisi şu anda alınamadı."
            else "Hava durumu bilgisi şu anda alınamadı."
        }
        var detected = ""
        try {
            val area = payload.getJSONArray("nearest_area").getJSONObject(0)
            val region = area.optJSONArray("region")?.optJSONObject(0)?.optString("value").orEmpty()
            val an = area.optJSONArray("areaName")?.optJSONObject(0)?.optString("value").orEmpty()
            detected = region.ifBlank { an }
        } catch (_: Exception) {}
        if (target.isEmpty() && detected.isNotEmpty()) lastWeatherCity = detected
        val city = target.ifEmpty { detected }
        val cur = payload.optJSONArray("current_condition")?.optJSONObject(0)
            ?: return@withContext "Hava durumu bilgisi şu anda alınamadı."
        val parts = ArrayList<String>()
        val t = cur.optString("temp_C")
        val feels = cur.optString("FeelsLikeC")
        val desc = cur.optJSONArray("weatherDesc")?.optJSONObject(0)?.optString("value").orEmpty()
        val hum = cur.optString("humidity")
        if (t.isNotEmpty()) parts.add("$t derece")
        if (desc.isNotEmpty()) parts.add(desc.lowercase())
        if (feels.isNotEmpty() && feels != t) parts.add("hissedilen $feels derece")
        if (hum.isNotEmpty()) parts.add("nem yüzde $hum")
        if (parts.isEmpty()) "Hava durumu bilgisi şu anda alınamadı."
        else "${city.ifEmpty { "Bulunduğun konum" }} için hava durumu: ${parts.joinToString(", ")}."
    }

    // ═════════════════════════ Tarix köməkçiləri ═════════════════════════
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val trMonths = listOf("", "Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
    private val trDays = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")

    /** → (yerli vaxt, bütün gün?) */
    private fun parseDt(raw0: String): Pair<LocalDateTime, Boolean>? {
        val raw = raw0.trim()
        if (raw.isEmpty()) return null
        try { return OffsetDateTime.parse(raw).atZoneSameInstant(zone).toLocalDateTime() to false } catch (_: Exception) {}
        try { return LocalDateTime.parse(raw) to false } catch (_: Exception) {}
        for (f in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "dd.MM.yyyy HH:mm", "dd/MM/yyyy HH:mm")) {
            try { return LocalDateTime.parse(raw, DateTimeFormatter.ofPattern(f)) to false } catch (_: Exception) {}
        }
        try { return LocalDate.parse(raw).atStartOfDay() to true } catch (_: Exception) {}
        for (f in listOf("dd.MM.yyyy", "dd/MM/yyyy")) {
            try { return LocalDate.parse(raw, DateTimeFormatter.ofPattern(f)).atStartOfDay() to true } catch (_: Exception) {}
        }
        return null
    }

    private fun ms(t: LocalDateTime): Long = t.atZone(zone).toInstant().toEpochMilli()
    private fun fromMs(m: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(m), zone)

    private fun dayLabel(t: LocalDateTime, now: LocalDateTime): String {
        val d = t.toLocalDate()
        val today = now.toLocalDate()
        return when (d) {
            today -> "bugün"
            today.plusDays(1) -> "yarın"
            else -> "${t.dayOfMonth} ${trMonths[t.monthValue]} ${trDays[t.dayOfWeek.value - 1]}"
        }
    }

    // ═════════════════════════ Təqvim ═════════════════════════
    private data class Ev(val start: LocalDateTime, val end: LocalDateTime, val title: String, val cal: String, val loc: String, val allDay: Boolean, val id: Long = 0)
    private data class Win(val start: LocalDateTime, val end: LocalDateTime, val kind: String, val limit: Int, val header: String, val empty: String)

    private fun normalizeCal(query: String): Win {
        val q = query.trim().lowercase().ifBlank { "today" }
        val now = LocalDateTime.now()
        val today = now.toLocalDate().atStartOfDay()
        val monthStart = now.toLocalDate().withDayOfMonth(1).atStartOfDay()
        Regex("(\\d+)\\s*(ay|month|months)").find(q)?.let { m ->
            if (!q.contains("gelecek ay") && !q.contains("bu ay")) {
                val n = m.groupValues[1].toInt().coerceIn(1, 12)
                return Win(today, monthStart.plusMonths(n.toLong()), "months", minOf(60, maxOf(12, n * 12)),
                    "Önümüzdeki $n ay için {count} etkinlik buldum:", "Önümüzdeki $n ayda takviminde etkinlik görünmüyor.")
            }
        }
        if (q.contains("gelecek ay") || q.contains("önümüzdeki ay") || q.contains("onumuzdeki ay") || q.contains("next month")) {
            val s = monthStart.plusMonths(1)
            return Win(s, s.plusMonths(1), "next_month", 24, "Gelecek ay için {count} etkinlik buldum:", "Gelecek ay takviminde etkinlik görünmüyor.")
        }
        if (q.contains("bu ay") || q.contains("this month")) {
            return Win(monthStart, monthStart.plusMonths(1), "this_month", 24, "Bu ay için {count} etkinlik buldum:", "Bu ay takviminde etkinlik görünmüyor.")
        }
        Regex("(\\d+)\\s*(hafta|week|weeks)").find(q)?.let { m ->
            val n = m.groupValues[1].toInt().coerceIn(1, 12)
            return Win(today, today.plusDays(n * 7L), "weeks", minOf(60, maxOf(8, n * 8)),
                "Önümüzdeki $n hafta için {count} etkinlik buldum:", "Önümüzdeki $n haftada takviminde etkinlik görünmüyor.")
        }
        Regex("(\\d+)\\s*(gün|gun|day|days)").find(q)?.let { m ->
            val n = m.groupValues[1].toInt().coerceIn(1, 365)
            return Win(today, today.plusDays(n.toLong()), "days", minOf(60, maxOf(8, n * 2)),
                "Önümüzdeki $n gün için {count} etkinlik buldum:", "Önümüzdeki $n günde takviminde etkinlik görünmüyor.")
        }
        if (q.contains("yarin") || q.contains("yarın") || q.contains("tomorrow")) {
            return Win(today.plusDays(1), today.plusDays(2), "tomorrow", 6, "Yarın için {count} etkinlik buldum:", "Yarın takviminde etkinlik görünmüyor.")
        }
        if (q.contains("hafta") || q.contains("week") || q.contains("7 gun")) {
            return Win(today, today.plusDays(7), "week", 10, "Önümüzdeki 7 gün için {count} etkinlik buldum:", "Önümüzdeki 7 günde takviminde etkinlik görünmüyor.")
        }
        if (listOf("siradaki", "sıradaki", "sonraki", "next").any { q.contains(it) }) {
            return Win(now, now.plusDays(365), "next", 1, "", "Sıradaki takvim etkinliğini bulamadım.")
        }
        if (listOf("ajanda", "agenda", "yaklasan", "yaklaşan", "upcoming").any { q.contains(it) }) {
            return Win(now, now.plusDays(30), "agenda", 8, "Yaklaşan ajandanda {count} etkinlik var:", "Yaklaşan takvim etkinliği görünmüyor.")
        }
        return Win(today, today.plusDays(1), "today", 6, "Bugün için {count} etkinlik buldum:", "Bugün takviminde etkinlik görünmüyor.")
    }

    private fun evLine(e: Ev, now: LocalDateTime): String {
        val time = if (e.allDay) "${dayLabel(e.start, now)} tüm gün"
        else "${dayLabel(e.start, now)} ${e.start.format(DateTimeFormatter.ofPattern("HH:mm"))}-${e.end.format(DateTimeFormatter.ofPattern("HH:mm"))}"
        val sb = StringBuilder("$time - ${e.title}")
        if (e.cal.isNotBlank()) sb.append(" [${e.cal}]")
        if (e.loc.isNotBlank()) sb.append(" @ ${e.loc}")
        return sb.toString()
    }

    private suspend fun getCalendar(query: String, limit0: Int): String {
        if (!need(Manifest.permission.READ_CALENDAR)) return "Takvim izni gerekiyor — izin verilmedi."
        val w = normalizeCal(query)
        val limit = (if (limit0 > 0) limit0 else w.limit).coerceIn(1, 60)
        val events = withContext(Dispatchers.IO) { queryInstances(w.start, w.end) }
        val now = LocalDateTime.now()
        val list = if (w.kind == "next" || w.kind == "agenda") events.filter { it.end.isAfter(now) } else events
        if (list.isEmpty()) return w.empty
        if (w.kind == "next") return "Sıradaki etkinlik: ${evLine(list[0], now)}."
        val sel = list.take(limit)
        val sb = StringBuilder(w.header.replace("{count}", sel.size.toString()))
        for (e in sel) sb.append("\n- ").append(evLine(e, now))
        return sb.toString()
    }

    private fun queryInstances(start: LocalDateTime, end: LocalDateTime): List<Ev> {
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, ms(start))
        ContentUris.appendId(b, ms(end))
        val proj = arrayOf(
            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        )
        val out = ArrayList<Ev>()
        ctx.contentResolver.query(b.build(), proj, null, null, "begin ASC")?.use { c ->
            while (c.moveToNext()) {
                val allDay = c.getInt(3) == 1
                var s = fromMs(c.getLong(1))
                var e = fromMs(c.getLong(2))
                if (allDay) {
                    // Bütün gün tədbirləri UTC gecəyarısı saxlanır
                    s = LocalDateTime.ofInstant(Instant.ofEpochMilli(c.getLong(1)), ZoneOffset.UTC).toLocalDate().atStartOfDay()
                    e = LocalDateTime.ofInstant(Instant.ofEpochMilli(c.getLong(2)), ZoneOffset.UTC).toLocalDate().atStartOfDay()
                }
                out.add(Ev(s, e, c.getString(0)?.trim().orEmpty().ifBlank { "Adsız etkinlik" }, c.getString(5).orEmpty(), c.getString(4).orEmpty(), allDay))
            }
        }
        return out
    }

    private fun pickCalendarId(name: String): Long? {
        val proj = arrayOf(
            CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        var first: Long? = null
        var primary: Long? = null
        var named: Long? = null
        ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI, proj,
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?", arrayOf("500"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (first == null) first = id
                if (c.getInt(2) == 1 && primary == null) primary = id
                if (name.isNotBlank() && c.getString(1).orEmpty().lowercase().contains(name.lowercase()) && named == null) named = id
            }
        }
        return named ?: primary ?: first
    }

    private suspend fun addCalendar(a: JSONObject): String {
        val title = a.optString("title").trim()
        if (title.isEmpty()) return "Takvime eklemek için etkinlik başlığı gerekli."
        val startRaw = a.optString("start_iso").trim()
        if (startRaw.isEmpty()) return "Takvime eklemek için başlangıç tarihi gerekli."
        if (!need(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) return "Takvim izni gerekiyor — izin verilmedi."

        val (s0, startAllDay) = parseDt(startRaw) ?: return "Başlangıç tarihi anlaşılamadı. 'YYYY-MM-DD' veya 'YYYY-MM-DDTHH:MM' kullan."
        val allDay = a.optBoolean("all_day", false) || startAllDay
        var start = s0
        var end = parseDt(a.optString("end_iso"))?.first
        if (allDay) {
            start = start.toLocalDate().atStartOfDay()
            if (end == null || !end.isAfter(start)) end = start.plusDays(1)
        } else {
            if (end == null || !end.isAfter(start)) end = start.plusHours(1)
        }
        return withContext(Dispatchers.IO) {
            val calId = pickCalendarId(a.optString("calendar_name")) ?: return@withContext "Yazıla bilən təqvim tapılmadı. Telefonda bir Google/yerli təqvim hesabı əlavə et."
            val v = ContentValues()
            v.put(CalendarContract.Events.CALENDAR_ID, calId)
            v.put(CalendarContract.Events.TITLE, title)
            v.put(CalendarContract.Events.DESCRIPTION, a.optString("notes"))
            v.put(CalendarContract.Events.EVENT_LOCATION, a.optString("location"))
            if (allDay) {
                v.put(CalendarContract.Events.DTSTART, start.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                v.put(CalendarContract.Events.DTEND, end!!.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                v.put(CalendarContract.Events.ALL_DAY, 1)
                v.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                v.put(CalendarContract.Events.DTSTART, ms(start))
                v.put(CalendarContract.Events.DTEND, ms(end!!))
                v.put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
            }
            val uri = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v)
                ?: return@withContext "Takvim etkinliği eklenemedi."
            val ev = Ev(start, end!!, title, "", a.optString("location"), allDay, ContentUris.parseId(uri))
            "Takvime eklendi: ${evLine(ev, LocalDateTime.now())}."
        }
    }

    private suspend fun deleteCalendar(a: JSONObject): String {
        val title = a.optString("title").trim()
        if (title.isEmpty()) return "Takvimden silmek için etkinlik başlığı gerekli."
        if (!need(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) return "Takvim izni gerekiyor — izin verilmedi."
        val filter = parseDt(a.optString("start_iso"))?.first
        val deleteAll = a.optBoolean("delete_all_matches", false)

        return withContext(Dispatchers.IO) {
            val found = ArrayList<Ev>()
            val proj = arrayOf(
                CalendarContract.Events._ID, CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND, CalendarContract.Events.ALL_DAY, CalendarContract.Events.EVENT_LOCATION,
            )
            ctx.contentResolver.query(
                CalendarContract.Events.CONTENT_URI, proj,
                "${CalendarContract.Events.TITLE} LIKE ? AND ${CalendarContract.Events.DELETED} = 0",
                arrayOf("%$title%"), "${CalendarContract.Events.DTSTART} ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val s = fromMs(c.getLong(2))
                    if (filter != null && Math.abs(java.time.Duration.between(s, filter).seconds) > 3600) continue
                    found.add(Ev(s, fromMs(if (c.isNull(3)) c.getLong(2) else c.getLong(3)), c.getString(1).orEmpty(), "", c.getString(5).orEmpty(), c.getInt(4) == 1, c.getLong(0)))
                }
            }
            if (found.isEmpty()) return@withContext "Takvim etkinliği silinemedi: '$title' başlıklı bir etkinlik bulunamadı."
            val now = LocalDateTime.now()
            if (found.size > 1 && !deleteAll) {
                val prev = found.take(3).joinToString(" | ") { evLine(it, now) }
                return@withContext "Takvim etkinliği silinemedi: '$title' ile eşleşen ${found.size} etkinlik var. Hangisini sileceğimi belirt (başlangıç saatiyle) ya da tümünü sil. Eşleşenler: $prev"
            }
            val targets = if (deleteAll) found else listOf(found[0])
            for (e in targets) ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id), null, null)
            "Takvimden silindi: ${evLine(targets[0], now)}."
        }
    }

    // ═════════════════════════ Xatırlatmalar ═════════════════════════
    private fun remindersMode(q0: String): String {
        val q = q0.trim().lowercase()
        return when {
            listOf("bugun", "bugün", "today").any { q.contains(it) } -> "today"
            listOf("geciken", "gecmis", "geçmiş", "overdue").any { q.contains(it) } -> "overdue"
            listOf("siradaki", "sıradaki", "next").any { q.contains(it) } -> "next"
            listOf("hepsi", "tum", "tüm", "all", "listele").any { q.contains(it) } -> "all"
            else -> "upcoming"
        }
    }

    private fun getReminders(query: String, limit0: Int): String {
        val mode = remindersMode(query)
        val limit = (if (limit0 > 0) limit0 else 8).coerceIn(1, 20)
        val now = LocalDateTime.now()
        val nowMs = ms(now)
        val todayEnd = ms(now.toLocalDate().atTime(23, 59, 59))
        val open = ReminderStore.load(ctx).filter { !it.optBoolean("completed", false) }
        fun due(o: JSONObject) = o.optLong("due_ms", 0)
        val sel = when (mode) {
            "today" -> open.filter { due(it) in 1..todayEnd }
            "overdue" -> open.filter { due(it) in 1 until nowMs }
            "next" -> open.filter { due(it) >= nowMs }
            "all" -> open
            else -> open.filter { due(it) == 0L || due(it) >= nowMs }
        }.sortedWith(compareBy({ due(it) <= 0 }, { due(it) })).take(limit)
        if (sel.isEmpty()) return when (mode) {
            "today" -> "Bugün için anımsatıcı görünmüyor."
            "overdue" -> "Geciken anımsatıcı görünmüyor."
            "next" -> "Sıradaki anımsatıcıyı bulamadım."
            "all" -> "Kayıtlı açık anımsatıcı görünmüyor."
            else -> "Yaklaşan anımsatıcı görünmüyor."
        }
        fun line(o: JSONObject): String {
            val d = due(o)
            val whenText = if (d <= 0) "zaman atanmamış" else {
                val t = fromMs(d)
                if (o.optBoolean("all_day")) "${dayLabel(t, now)} tüm gün" else "${dayLabel(t, now)} ${t.format(DateTimeFormatter.ofPattern("HH:mm"))}"
            }
            val pr = if (o.optInt("priority") == 1) " (yüksek öncelik)" else ""
            return "$whenText - ${o.optString("title")}$pr"
        }
        if (mode == "next") return "Sıradaki anımsatıcı: ${line(sel[0])}."
        val header = when (mode) {
            "today" -> "Bugün için ${sel.size} anımsatıcı buldum:"
            "overdue" -> "Gecikmiş ${sel.size} anımsatıcı buldum:"
            "all" -> "Açık ${sel.size} anımsatıcı buldum:"
            else -> "Yaklaşan ${sel.size} anımsatıcı buldum:"
        }
        return header + sel.joinToString("") { "\n- ${line(it)}" }
    }

    private suspend fun addReminder(a: JSONObject): String {
        val title = a.optString("title").trim()
        if (title.isEmpty()) return "Anımsatıcı başlığı boş olamaz."
        var dueMs = 0L
        var allDay = a.optBoolean("all_day", false)
        val dueRaw = a.optString("due_iso").trim()
        if (dueRaw.isNotEmpty()) {
            val (t, dateOnly) = parseDt(dueRaw) ?: return "Anımsatıcı tarihi geçersiz. due_iso için 'YYYY-MM-DD' veya 'YYYY-MM-DDTHH:MM' kullan."
            allDay = allDay || dateOnly
            dueMs = ms(if (dateOnly) t.toLocalDate().atTime(9, 0) else t)
        }
        val pr = a.optString("priority").trim().lowercase()
        val o = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("title", title).put("due_ms", dueMs).put("all_day", allDay)
            .put("notes", a.optString("notes")).put("list_name", a.optString("list_name"))
            .put("priority", if (pr in setOf("high", "yuksek", "yüksek", "1")) 1 else 0)
            .put("completed", false)
        ReminderStore.add(ctx, o)
        if (dueMs > System.currentTimeMillis()) {
            if (android.os.Build.VERSION.SDK_INT >= 33) need(Manifest.permission.POST_NOTIFICATIONS) // rədd olunsa da qeyd saxlanır
            ReminderStore.schedule(ctx, o)
        }
        val now = LocalDateTime.now()
        val whenText = if (dueMs <= 0) "zaman atanmamış" else {
            val t = fromMs(dueMs)
            if (allDay) "${dayLabel(t, now)} tüm gün" else "${dayLabel(t, now)} ${t.format(DateTimeFormatter.ofPattern("HH:mm"))}"
        }
        return "Anımsatıcı eklendi: $whenText - $title"
    }

    private fun setAlarm(h: Int, m: Int, label: String): String {
        if (h !in 0..23 || m !in 0..59) return "Geçersiz saat. hour 0-23, minute 0-59 olmalı."
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return if (start(i)) String.format(Locale.US, "Alarm kuruldu: %02d:%02d%s", h, m, if (label.isNotBlank()) " — $label" else "")
        else "Alarm kurulamadı: saat uygulaması bulunamadı."
    }

    // ═════════════════════════ Brauzer / media ═════════════════════════
    private fun firstYoutubeId(query: String): String? {
        val url = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8")
        val html = Http.client.newCall(
            Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36").build(),
        ).execute().use { it.body?.string().orEmpty() }
        return Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(html)?.groupValues?.get(1)
    }

    private suspend fun playYoutube(query: String): String {
        val id = withContext(Dispatchers.IO) { try { firstYoutubeId(query) } catch (e: Exception) { null } }
        val uri = if (id != null) "https://www.youtube.com/watch?v=$id" else "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        val ok = start(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
        return when {
            !ok -> "YouTube açılamadı."
            id != null -> "YouTube'da oynatılıyor: $query"
            else -> "YouTube'da doğrudan video bulunamadı. Arama sonuçları açıldı: $query"
        }
    }

    private suspend fun browser(action: String, url0: String, query: String): String {
        when (action) {
            "open_url" -> {
                if (url0.isBlank()) return "URL belirtilmedi."
                val u = if (url0.startsWith("http://") || url0.startsWith("https://")) url0 else "https://$url0"
                return if (start(Intent(Intent.ACTION_VIEW, Uri.parse(u)))) "Açıldı: $u" else "Açılamadı: $u"
            }
            "search" -> {
                if (query.isBlank()) return "Arama sorgusu belirtilmedi."
                val u = "https://www.google.com/search?q=" + Uri.encode(query)
                return if (start(Intent(Intent.ACTION_VIEW, Uri.parse(u)))) "'$query' için arama açıldı." else "Arama açılamadı."
            }
            "play_youtube", "youtube_play", "play_music" -> {
                if (query.isBlank()) return "YouTube için arama sorgusu belirtilmedi."
                return playYoutube(query)
            }
        }
        return "Bilinmeyen eylem: $action"
    }

    private fun spotifyInstalled(): Boolean = ctx.packageManager.getLaunchIntentForPackage("com.spotify.music") != null

    private suspend fun playMedia(query: String, provider0: String, autoplay: Boolean): String {
        if (query.isBlank()) return "Çalınacak içerik belirtilmedi."
        val provider = when (provider0.trim().lowercase()) {
            "yt", "youtube music", "youtube" -> "youtube"
            "spotify" -> "spotify"
            "apple music", "music", "apple_music" -> "apple_music"
            else -> "auto"
        }
        if (provider == "youtube") return playYoutube(query)

        val wantSpotify = provider == "spotify" || provider == "apple_music" || (provider == "auto" && spotifyInstalled())
        if (wantSpotify) {
            if (!spotifyInstalled()) return if (provider == "spotify") "Spotify yüklü görünmüyor." else playYoutube(query) + " (Spotify yüklü değil, YouTube kullanıldı.)"
            val note = if (provider == "apple_music") " (Android'de Apple Music otomasyonu yok, Spotify kullanıldı.)" else ""
            if (autoplay) {
                val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                    .setPackage("com.spotify.music")
                    .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    .putExtra(android.app.SearchManager.QUERY, query)
                if (start(i)) return "Spotify'da oynatılıyor: $query$note"
            }
            val ok = start(Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(query))))
            return if (ok) "Spotify içinde '$query' araması açıldı.$note" else "Spotify açılamadı."
        }
        return playYoutube(query)
    }

    private val mediaAliases = mapOf(
        "pause" to "pause", "duraklat" to "pause", "durdur" to "pause", "sustur" to "pause", "beklet" to "pause",
        "stop" to "stop", "kapat" to "stop", "bitir" to "stop",
        "resume" to "resume", "play" to "resume", "devam" to "resume", "devam et" to "resume", "baslat" to "resume",
        "next" to "next", "sonraki" to "next", "ileri" to "next", "gec" to "next", "geç" to "next",
        "previous" to "previous", "onceki" to "previous", "önceki" to "previous", "geri" to "previous", "prev" to "previous",
    )

    private fun controlMedia(action: String): String {
        val key = mediaAliases[action.trim().lowercase()]
            ?: return "Bilinmeyen medya eylemi: $action. Kullanılabilir: durdur, devam et, sonraki, önceki."
        val (code, label) = when (key) {
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE to "duraklatıldı"
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP to "durduruldu"
            "resume" -> KeyEvent.KEYCODE_MEDIA_PLAY to "devam ettirildi"
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT to "sonraki parçaya geçildi"
            else -> KeyEvent.KEYCODE_MEDIA_PREVIOUS to "önceki parçaya geçildi"
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "Medya $label (çalan uygulamaya komut gönderildi)."
    }

    // ═════════════════════════ Yaddaş / WhatsApp ═════════════════════════
    private fun saveMemory(a: JSONObject): String {
        val cat = a.optString("category").trim().ifBlank { "notes" }
        val key = a.optString("key").trim()
        val value = a.optString("value").trim()
        if (key.isEmpty() || value.isEmpty()) {
            return "Hafızaya yazılamadı: key ve value dolu olmalı. Örnek: category='identity', key='name', value='Alp'"
        }
        memory.update(cat, key, value)
        return "Hafızaya kaydedildi: $cat/$key = $value"
    }

    private fun normalizePhone(raw: String): String {
        val trimmed = raw.trim()
        var digits = trimmed.filter { it.isDigit() }
        if (!trimmed.startsWith("+")) {
            val cc = settings.defaultCountryCode.ifBlank { "90" }
            if (digits.startsWith("00")) digits = digits.substring(2)
            else if (digits.length == 11 && digits.startsWith("0")) digits = cc + digits.substring(1)
            else if (digits.length == 10) digits = cc + digits
        }
        if (digits.length < 8 || digits.length > 15) {
            throw IllegalArgumentException("Telefon numarası uluslararası formatta olmalı. Örn: +905551112233")
        }
        return digits
    }

    private fun contactKey(name: String) = fold(name).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "contact" }

    private fun findSavedContact(name: String): Pair<String, String>? {
        val needle = fold(name)
        if (needle.isEmpty()) return null
        val all = memory.get("whatsapp_contacts")
        var best: Pair<String, String>? = null
        var bestScore = 0
        for (k in all.keys().asSequence().toList()) {
            val e = all.optJSONObject(k) ?: continue
            val names = ArrayList<String>()
            names.add(e.optString("display_name", k)); names.add(k)
            e.optJSONArray("aliases")?.let { arr -> for (i in 0 until arr.length()) names.add(arr.optString(i)) }
            for (n in names) {
                val c = fold(n)
                val s = when {
                    c.isEmpty() -> 0
                    c == needle -> 300
                    c.startsWith(needle) || needle.startsWith(c) -> 220
                    c.contains(needle) -> 160
                    else -> 0
                }
                if (s > bestScore) { bestScore = s; best = e.optString("display_name", k) to e.optString("value") }
            }
        }
        return best
    }

    private suspend fun findPhoneBookContact(name: String): Pair<String, String>? {
        if (!need(Manifest.permission.READ_CONTACTS)) return null
        return withContext(Dispatchers.IO) {
            val proj = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"), null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) to c.getString(1) else null }
        }
    }

    private suspend fun whatsapp(a: JSONObject): String {
        val message = a.optString("message").trim()
        if (message.isEmpty()) return "Mesaj boş olamaz."
        var name = a.optString("recipient_name").trim()
        var phone = ""
        val phoneRaw = a.optString("phone_number").trim()
        if (phoneRaw.isNotEmpty()) {
            phone = try { normalizePhone(phoneRaw) } catch (e: IllegalArgumentException) { return e.message ?: "Telefon numarası geçersiz." }
        } else if (name.isNotEmpty()) {
            val saved = findSavedContact(name)
            val hit = saved ?: findPhoneBookContact(name)
            if (hit != null) {
                name = hit.first.ifBlank { name }
                phone = try { normalizePhone(hit.second) } catch (e: Exception) { "" }
            }
        }
        if (phone.isEmpty()) {
            return if (name.isNotEmpty()) "'$name' için kayıtlı bir telefon numarası bulamadım. İstersen önce kişiyi numarasıyla kaydet."
            else "WhatsApp mesajı için kişi adı veya telefon numarası gerekli."
        }
        val uri = Uri.parse("https://wa.me/$phone?text=" + Uri.encode(message))
        var opened = false
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b", null)) {
            val i = Intent(Intent.ACTION_VIEW, uri)
            if (pkg != null) i.setPackage(pkg)
            if (start(i)) { opened = true; break }
        }
        val label = name.ifEmpty { "+$phone" }
        if (!opened) return "WhatsApp açılamadı."
        // Dürüst nəticə: Android-də başqa tətbiqdə "Göndər"ə avtomatik basmaq Accessibility xidməti tələb edir.
        return "WhatsApp'ta $label için mesaj taslağı hazır. Göndermek için gönder düğmesine dokun."
    }

    private fun saveContact(a: JSONObject): String {
        val name = a.optString("display_name").trim()
        if (name.isEmpty()) return "Kişi adı boş olamaz."
        val phone = try { normalizePhone(a.optString("phone_number")) } catch (e: IllegalArgumentException) { return e.message ?: "Geçersiz numara." }
        val aliases = a.optString("aliases").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        memory.update("whatsapp_contacts", contactKey(name), "+$phone",
            mapOf("display_name" to name, "aliases" to JSONArray(aliases)))
        return if (aliases.isNotEmpty()) "$name WhatsApp kişilerine kaydedildi. Takma adlar: ${aliases.joinToString(", ")}"
        else "$name WhatsApp kişilerine kaydedildi."
    }
}

// ═════════════════════════ Xatırlatma deposu + alarm qəbuledicisi ═════════════════════════
object ReminderStore {
    const val CHANNEL_ID = "jarvis_reminders"
    private val lock = Any()
    private fun file(ctx: Context) = File(ctx.filesDir, "reminders.json")

    fun load(ctx: Context): List<JSONObject> = synchronized(lock) {
        try {
            val arr = JSONArray(file(ctx).readText())
            (0 until arr.length()).map { arr.getJSONObject(it) }
        } catch (e: Exception) { emptyList() }
    }

    private fun saveAll(ctx: Context, list: List<JSONObject>) = synchronized(lock) {
        try { file(ctx).writeText(JSONArray(list).toString()) } catch (_: Exception) {}
    }

    fun add(ctx: Context, o: JSONObject) = saveAll(ctx, load(ctx) + o)

    fun complete(ctx: Context, id: String) {
        val list = load(ctx)
        for (o in list) if (o.optString("id") == id) o.put("completed", true)
        saveAll(ctx, list)
    }

    fun schedule(ctx: Context, o: JSONObject) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val i = Intent(ctx, ReminderReceiver::class.java)
            .putExtra("id", o.optString("id")).putExtra("title", o.optString("title"))
        val pi = PendingIntent.getBroadcast(
            ctx, o.optString("id").hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // İnexact amma Doze-da işləyən alarm: əlavə "exact alarm" icazəsi tələb etmir (bir neçə dəqiqə gecikə bilər).
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, o.optLong("due_ms"), pi)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title").orEmpty()
        val id = intent.getStringExtra("id").orEmpty()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val n = android.app.Notification.Builder(context, ReminderStore.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("J.A.R.V.I.S — Anımsatıcı")
            .setContentText(title)
            .setAutoCancel(true)
            .build()
        try { nm.notify(id.hashCode(), n) } catch (_: SecurityException) {}
        if (id.isNotEmpty()) ReminderStore.complete(context, id)
    }
}
