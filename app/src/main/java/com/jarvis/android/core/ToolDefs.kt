package com.jarvis.android.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * tool_defs.py-nin Kotlin portu. Alət adları və arqumentlər eynidir.
 * Əlavələr: `target` (phone|pc|auto) ikili alətlərdə, `set_alarm` Android-yerli alət kimi.
 */
enum class Route { PHONE_ONLY, PC_ONLY, DUAL }

data class Param(val name: String, val type: String, val desc: String)

data class ToolDef(
    val name: String,
    val desc: String,
    val params: List<Param>,
    val required: List<String>,
    val route: Route,
)

object ToolDefs {
    private val TARGET = Param(
        "target", "string",
        "phone | pc | auto. Əmr telefonda yoxsa kompüterdə işləsin. İstifadəçi 'kompüterdə/PC-də' desə pc, " +
            "'telefonda' desə phone; deməsə boş burax.",
    )

    private fun s(n: String, d: String) = Param(n, "string", d)
    private fun n(n: String, d: String) = Param(n, "number", d)
    private fun b(n: String, d: String) = Param(n, "boolean", d)

    val all: List<ToolDef> = listOf(
        ToolDef("open_app", "Tətbiq açır (telefonda quraşdırılmış tətbiqlər; target=pc isə kompüterdə).",
            listOf(s("app_name", "Tətbiq adı (məs. 'Spotify', 'Chrome', 'WhatsApp')"), TARGET), listOf("app_name"), Route.DUAL),
        ToolDef("sys_info", "Sistem məlumatı: batareya, CPU, RAM, disk, saat, tarix, şəbəkə.",
            listOf(s("query", "battery | cpu | ram | disk | time | date | network | all"), TARGET), listOf("query"), Route.DUAL),
        ToolDef("get_weather", "Cari havanı xülasə edir. Məkan verilməsə istifadəçinin olduğu şəhər avtomatik tapılır.",
            listOf(s("location", "Şəhər və ya məkan. Boş buraxıla bilər.")), emptyList(), Route.PHONE_ONLY),
        ToolDef("get_calendar_events", "Təqvimi oxuyur: bu gün, sabah, növbəti tədbir, gündəm.",
            listOf(s("query", "today | tomorrow | next | agenda | week və ya 'önümüzdeki 30 gün', 'bu ay', 'gelecek ay'"),
                n("limit", "Maksimum tədbir sayı"), TARGET), listOf("query"), Route.DUAL),
        ToolDef("add_calendar_event", "Təqvimə yeni tədbir əlavə edir. Başlanğıc real tarix/saat olmalıdır.",
            listOf(s("title", "Tədbir başlığı"), s("start_iso", "Başlanğıc. ISO və ya yyyy-MM-dd HH:mm"),
                s("end_iso", "Bitmə (ixtiyari)"), s("location", "Məkan (ixtiyari)"), s("notes", "Qeydlər (ixtiyari)"),
                s("calendar_name", "Təqvim adı (ixtiyari)"), b("all_day", "true isə bütün gün"), TARGET),
            listOf("title", "start_iso"), Route.DUAL),
        ToolDef("delete_calendar_event", "Təqvimdən tədbir silir. Eyni adlı bir neçə tədbir varsa start_iso ver.",
            listOf(s("title", "Silinəcək tədbir başlığı"), s("start_iso", "Seçmək üçün tarix/saat (ixtiyari)"),
                s("calendar_name", "Təqvim adı (ixtiyari)"), b("delete_all_matches", "true isə hamısını sil"), TARGET),
            listOf("title"), Route.DUAL),
        ToolDef("get_reminders", "Xatırlatmaları oxuyur: bugün, yaxınlaşan, gecikən, hamısı.",
            listOf(s("query", "today | upcoming | overdue | all | next"), n("limit", "Maksimum say"),
                s("list_name", "Siyahı adı (ixtiyari)"), TARGET), listOf("query"), Route.DUAL),
        ToolDef("add_reminder", "Yeni xatırlatma əlavə edir. Nisbi vaxtı bugünkü tarixə görə ISO formatına çevir.",
            listOf(s("title", "Xatırlatma başlığı"), s("due_iso", "Tarix/saat. Məs. 2026-04-13T09:00 və ya 2026-04-13"),
                s("notes", "Qeyd"), s("list_name", "Siyahı"), s("priority", "low | medium | high"),
                b("all_day", "Bütün gün isə true"), TARGET), listOf("title"), Route.DUAL),
        ToolDef("set_alarm", "Telefonun zəngli saatında həyəcan qurur (yalnız Android).",
            listOf(n("hour", "Saat 0-23"), n("minute", "Dəqiqə 0-59"), s("label", "Etiket (ixtiyari)")),
            listOf("hour", "minute"), Route.PHONE_ONLY),
        ToolDef("browser_control", "Brauzerdə URL açır, Google-da axtarır və ya YouTube-da ilk nəticəni oynadır.",
            listOf(s("action", "open_url | search | play_youtube"), s("url", "URL (open_url üçün)"),
                s("query", "Sorğu (search / play_youtube üçün)"), TARGET), listOf("action"), Route.DUAL),
        ToolDef("shell_run", "Kompüterdə terminal əmri icra edir (YALNIZ PC). Təhlükəsizlik yoxlamasından keçir.",
            listOf(s("command", "İcra ediləcək əmr")), listOf("command"), Route.PC_ONLY),
        ToolDef("toggle_webcam", "Telefonun ön kamerasını canlı başladır/dayandırır. 'bax', 'nə görürsən' kimi əmrlərdə start.",
            listOf(s("action", "start | stop")), listOf("action"), Route.PHONE_ONLY),
        ToolDef("play_media", "YouTube və ya Spotify-da mahnı/video açır.",
            listOf(s("query", "Mahnı, ifaçı, albom və ya video"), s("provider", "auto | youtube | spotify | apple_music"),
                b("autoplay", "true isə mümkünsə dərhal oynat"), TARGET), listOf("query"), Route.DUAL),
        ToolDef("control_media", "Çalan medianı idarə edir: dayandır, davam et, növbəti, əvvəlki. Yeni mahnı üçün play_media istifadə et.",
            listOf(s("action", "pause | resume | stop | next | previous"), TARGET), listOf("action"), Route.DUAL),
        ToolDef("get_youtube_channel_report", "YouTube kanalının açıq statistikasını və son videoların performansını göstərir (PC).",
            listOf(s("query", "Təbii dildə analiz tələbi"), s("handle", "Kanal handle/link/ID (ixtiyari)"),
                n("video_limit", "Son video sayı, defolt 6")), listOf("query"), Route.PC_ONLY),
        ToolDef("analyze_screen", "Kompüterdə aktiv pəncərənin ekran görüntüsünü analiz edir (YALNIZ PC).",
            listOf(s("query", "Ekranla bağlı sual"), s("target", "Hazırda yalnız active_window")), listOf("query"), Route.PC_ONLY),
        ToolDef("save_memory", "İstifadəçi haqqında vacib məlumatı daimi yaddaşa yazır. Səssizcə çağır.",
            listOf(s("category", "identity | preferences | projects | notes"), s("key", "Qısa açar (məs. 'name')"),
                s("value", "Dəyər (ingiliscə)")), listOf("category", "key", "value"), Route.PHONE_ONLY),
        ToolDef("delete_memory", "Daimi yaddaşdan qeydi silir. Mümkünsə category+key, əmin deyilsənsə match_text.",
            listOf(s("category", "notes | identity | preferences | projects"), s("key", "Silinəcək açar"),
                s("match_text", "Qeydi tapmaq üçün təbii dil parçası")), emptyList(), Route.PHONE_ONLY),
        ToolDef("send_whatsapp_message", "WhatsApp mesajı hazırlayır/göndərir. Telefonda WhatsApp açılır və mesaj hazır olur; kompüterdə (target=pc) Desktop/Web istifadə olunur.",
            listOf(s("recipient_name", "Şəxs adı"), s("phone_number", "Beynəlxalq nömrə, məs. +905551112233"),
                s("message", "Mesaj mətni"), s("app_target", "desktop | web | auto (yalnız PC üçün)"),
                b("send_now", "true isə dərhal göndərməyə cəhd et"), TARGET), listOf("message"), Route.DUAL),
        ToolDef("calculate", "Dəqiq riyazi ifadə hesablayır. Hər hesab-kitabda (toplama, vurma, faiz, kök, qüvvət, triqonometriya, faktorial, vahid çevirməsi) nəticəni KAFADAN demə, bunu çağır. " +
            "Operatorlar: + - * / ^ ! %(faiz) və mötərizə; funksiyalar: sqrt cbrt abs ln log exp sin cos tan sind cosd tand asin acos atan floor ceil round pow min max mod fact gcd lcm ncr npr; sabitlər pi e. Onluq ayırıcı nöqtə (3.5), arqument ayırıcı vergül.",
            listOf(s("expression", "İfadə, məs: (12.5*8)/3 + 2^10 və ya sqrt(144)+15% və ya sind(30)")), listOf("expression"), Route.PHONE_ONLY),
        ToolDef("solve_math", "Mürəkkəb riyazi VƏ elmi-texniki hesabları həll edir: tənlik/sistem, törəmə, inteqral, ehtimal, statistika, həndəsə, FİZİKA, KİMYA (molyar kütlə, konsentrasiya, stexiometriya), biologiya hesabları, mühəndislik, maliyyə/faiz, vahid çevirmə, tarix/vaxt hesabı, söz məsələləri. Gemini Python kodunu (sympy/numpy/scipy) icra edərək nəticəni yoxlayır. Məsələni tam və dəqiq yaz.",
            listOf(s("problem", "Məsələnin tam mətni, bütün ədədlərlə")), listOf("problem"), Route.PHONE_ONLY),
        ToolDef("code_assist", "Kod yazma / düzəltmə / test: kodu YAZIR; Python üçün Gemini kodu həqiqətən İCRA edib yoxlayır, digər dillərdə (Kotlin, JS, Java, C++ ...) ikinci yoxlama aparır. " +
            "'kod yaz', 'script', 'funksiya', 'proqram', 'debug et', 'bunu düzəlt' istəklərində istifadə et. Kodu heç vaxt səslə oxuma: deliver_to ilə chat/fayl/panoya yaz.",
            listOf(s("task", "Kod tapşırığı və ya düzəldiləcək kod + xəta təsviri (tam mətn)"),
                s("language", "Python | Kotlin | JavaScript | Java | C++ | ... (susmaya görə Python)"),
                s("deliver_to", "chat | file | clipboard | whatsapp (susmaya görə chat)"),
                s("file_path", "deliver_to=file üçün fayl adı (məs. kalkulyator.py)"),
                s("recipient_name", "whatsapp üçün şəxs adı"), s("phone_number", "whatsapp üçün nömrə")),
            listOf("task"), Route.PHONE_ONLY),
        ToolDef("google_search", "Google-da / internetdə araşdırma aparır; aktual məlumatı xülasə + mənbə linkləri ilə qaytarır. " +
            "'Google-da axtar', 'araşdır', 'internetdən bax', 'son xəbərlər', 'aktual qiymət' və aktual məlumat tələb edən hər sualda istifadə et. " +
            "'Bilmirəm' deməzdən əvvəl mütləq bunu sına.",
            listOf(s("query", "Axtarılacaq mövzu/sorğu"), n("max_results", "Göstəriləcək mənbə sayı (susmaya görə 5)"),
                b("open_browser", "true isə nəticələr brauzerdə də açılır")), listOf("query"), Route.PHONE_ONLY),
        ToolDef("ask_gemini", "Ayrıca Gemini sorğusu edir və cavabı istənilən yerə ötürür. Aktual məlumat lazım olduqda use_search=true ver. " +
            "'Gemini-yə sor', 'Gemini-dən cavabı al və bura/WhatsApp-a/fayla göndər' kimi istəklərdə istifadə et. " +
            "deliver_to: chat (bura = JARVIS söhbət siyahısı), whatsapp, file, clipboard və ya boş (yalnız sənə qayıdır).",
            listOf(s("question", "Gemini-yə veriləcək sual/tapşırıq"), b("use_search", "Aktual məlumat üçün Google axtarışı istifadə et (susmaya görə false)"),
                b("reasoning", "Mürəkkəb məntiq və çoxaddımlı suallar üçün Gemini 3.8 Flash seç (susmaya görə false)"),
                s("deliver_to", "chat | whatsapp | file | clipboard | boş"), s("recipient_name", "deliver_to=whatsapp üçün şəxs adı"),
                s("phone_number", "deliver_to=whatsapp üçün nömrə"), s("file_path", "deliver_to=file üçün fayl adı (.txt/.md)")),
            listOf("question"), Route.PHONE_ONLY),
        ToolDef("deliver_answer", "Hazır mətni (məs. indicə aldığın Gemini/araşdırma cavabı) istənilən yerə ötürür: " +
            "chat (bura = JARVIS söhbət siyahısı), whatsapp, file, clipboard. " +
            "İstifadəçi 'cavabı bura yaz', 'bunu WhatsApp-dan göndər', 'fayla saxla', 'panoya kopyala' deyəndə istifadə et.",
            listOf(s("text", "Ötürüləcək tam mətn"), s("destination", "chat | whatsapp | file | clipboard"),
                s("recipient_name", "WhatsApp şəxs adı"), s("phone_number", "WhatsApp nömrəsi"),
                s("file_path", "Fayl adı (.txt/.md)")), listOf("text", "destination"), Route.PHONE_ONLY),
        ToolDef("read_screen", "Telefon ekranını OXUYUR/görür (Accessibility + ekran görüntüsü) və ekranla bağlı suala cavab verir. " +
            "'Ekranda nə var', 'bu nədir', 'buna bax' kimi hallarda istifadə et.",
            listOf(s("question", "Ekranla bağlı sual (boş = ümumi təsvir)")), emptyList(), Route.PHONE_ONLY),
        ToolDef("phone_agent", "Telefonda MÜRƏKKƏB, çoxaddımlı tapşırığı ekranı görərək özü yerinə yetirir (tətbiq açır, toxunur, yazır, sürüşdürür). " +
            "Məs: 'Telegram-da Əlinin son mesajını tap', 'Ayarlarda Bluetooth-u söndür'. " +
            "Sadə tək əmrlər üçün (open_app, set_alarm və s.) bunu deyil, uyğun alətləri istifadə et.",
            listOf(s("task", "Tapşırığın tam təsviri, istifadəçinin dilində, konkret")), listOf("task"), Route.PHONE_ONLY),
        ToolDef("save_whatsapp_contact", "Tez-tez istifadə olunan WhatsApp şəxsini ad və nömrə ilə yadda saxlayır.",
            listOf(s("display_name", "Ad"), s("phone_number", "Beynəlxalq nömrə"),
                s("aliases", "Vergüllə ayrılmış alternativ adlar"), TARGET), listOf("display_name", "phone_number"), Route.DUAL),
    )

    /** Qoşulu PC-nin (JARVIS.exe) bildirdiyi, yerli siyahıda olmayan alətlər. */
    @Volatile var extra: List<ToolDef> = emptyList()

    private fun everything(): List<ToolDef> = all + extra
    val byName: Map<String, ToolDef> get() = everything().associateBy { it.name }

    /** Gemini function declaration (PC-dən) → ToolDef (PC_ONLY). */
    fun fromDeclaration(d: JSONObject): ToolDef? {
        val name = d.optString("name").ifBlank { return null }
        val props = d.optJSONObject("parameters")?.optJSONObject("properties")
        val params = mutableListOf<Param>()
        if (props != null) for (k in props.keys()) {
            val pj = props.optJSONObject(k) ?: continue
            params += Param(k, pj.optString("type", "string").lowercase().ifBlank { "string" }, pj.optString("description"))
        }
        val req = d.optJSONObject("parameters")?.optJSONArray("required")
        val required = if (req != null) (0 until req.length()).map { req.optString(it) } else emptyList()
        return ToolDef(name, d.optString("description").ifBlank { name } + " (kompüterdə işləyir)", params, required, Route.PC_ONLY)
    }

    private fun schema(d: ToolDef, upper: Boolean): JSONObject {
        val props = JSONObject()
        for (p in d.params) {
            props.put(p.name, JSONObject().put("type", if (upper) p.type.uppercase() else p.type).put("description", p.desc))
        }
        val o = JSONObject().put("type", if (upper) "OBJECT" else "object").put("properties", props)
        if (d.required.isNotEmpty()) o.put("required", JSONArray(d.required))
        return o
    }

    /** Gemini (Live və REST): functionDeclarations massivi. */
    fun gemini(): JSONArray {
        val arr = JSONArray()
        for (d in everything()) arr.put(JSONObject().put("name", d.name).put("description", d.desc).put("parameters", schema(d, true)))
        return arr
    }

    fun openAi(): JSONArray {
        val arr = JSONArray()
        for (d in everything()) arr.put(
            JSONObject().put("type", "function").put(
                "function",
                JSONObject().put("name", d.name).put("description", d.desc).put("parameters", schema(d, false)),
            ),
        )
        return arr
    }

    fun anthropic(): JSONArray {
        val arr = JSONArray()
        for (d in everything()) arr.put(JSONObject().put("name", d.name).put("description", d.desc).put("input_schema", schema(d, false)))
        return arr
    }
}
