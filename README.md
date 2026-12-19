# J.A.R.V.I.S — Android

## Əməkdaşlar

Layihə [Mirunex](https://mirunex.com) və **@_.ibosh** ilə əməkdaşlıq edir.

Mirunex ideyaları veb saytlar, mobil tətbiqlər və rəqəmsal platformalar vasitəsilə həyata keçirən IT komandasıdır. Komandanın dizayna və istifadəçi təcrübəsinə verdiyi önəmi yüksək qiymətləndiririk.

Mirunex ilə əlaqə [info@mirunex.com](mailto:info@mirunex.com) vasitəsilə mümkündür.

Masaüstü J.A.R.V.I.S layihəsinin Android portu (Kotlin + Jetpack Compose). Alət adları/arqumentləri `tool_defs.py` ilə eynidir.

> ⚠ Bu kod yazıldığı mühitdə **kompilyasiya olunmayıb** (Android SDK/Maven əlçatmaz idi). İlk build-də kiçik kompilyasiya xətaları ola bilər — GitHub Actions log-unu göndər, düzəldim.

## Modul xəritəsi
| Masaüstü | Android |
|---|---|
| `main.py` JarvisLive | `core/Controller.kt` (LIVE + LLM rejimləri), `core/GeminiLive.kt`, `core/Audio.kt` |
| `ui.py` JarvisUI | `ui/Theme.kt`, `HudComponents.kt`, `Orb.kt`, `MainScreen.kt`, `SettingsScreen.kt` |
| `tool_defs.py` | `core/ToolDefs.kt` (+ `target`, `set_alarm`) |
| `actions/*` | `core/PhoneTools.kt` (yerli), PC-də `agent.py` (uzaq) |
| `actions/shell.py` siyahıları | `core/Safety.kt` + `pc_side/remote_gateway.py` |
| `app_config.py` | `core/Config.kt` (EncryptedSharedPreferences) |
| `server.py`/`agent.py` | `core/PcBridge.kt` ↔ `/ws/remote` (`pc_side/remote_gateway.py`) |
| `memory` | `core/MemoryStore.kt` |

## Yeni: Hey Jarvis + araşdırma alətləri (wake-search patch)
- **Hey Jarvis** (`core/WakeWord.kt` + Controller): PAUSE rejimində mikrofon yalnız oyanma sözü üçün dinlənir (SpeechRecognizer). "Hey Jarvis, Google-da X-i araşdır" kimi birləşik cümlədə əmr dərhal icra olunur. Yazılı "Hey Jarvis" də işləyir. Tənzimləmələr → VOICE-dan söndürülə bilər.
- **google_search / ask_gemini / deliver_answer** (`core/GeminiTools.kt`): Gemini Google Search grounding (açar: PROVIDERS → Gemini; aktiv provayder başqası olsa da işləyir), xəta olsa DuckDuckGo yedəyi. `deliver_answer`: `chat` (söhbət siyahısı), `whatsapp` (telefonda qaralama), `file` (Download/JARVIS), `clipboard`.
- Masaüstü (Python) patch-i `pc_side/desktop_patch/` altındadır (PC JARVIS üçün; Android üçün lazım deyil).
- Məhdudiyyət: gözləmə dinləməsi Google səs tanıma ilə işləyir (bəzi cihazlarda hər yenidən başlamada səs siqnalı ola bilər; fonda dinləmə cihazdan asılıdır).

## Provayderlər (BYOK)
OpenRouter, Anthropic, Gemini, OpenAI-uyğun (base URL ilə). Tənzimləmələr → PROVIDERS: açar, model, base URL, TEST. Ana ekranda çiplə sürətli provayder/model keçidi. Gemini + "Gemini Live" açıqdırsa səs Gemini Live ilə; digər halda SpeechRecognizer → provayder tool-calling (max 6 dövrə) → Android TTS.

## PC ilə birləşmə
1. `pc_side/remote_gateway.py`-ni `jarvis_web/`-ə at, `SERVER_PATCH.md`-dəki 2 sətri `server.py`-yə əlavə et.
2. PC-də JARVIS web server + agent işləsin (`WEB_BASLAT`). QR/link: `https://xxx.trycloudflare.com/?t=TOKEN` və ya LAN `http://192.168.x.x:8765/?t=TOKEN`.
3. Telefonda Tənzimləmələr → PC → QR SKAN (və ya linki yapışdır) → QOŞUL.
Marşrut: `shell_run`, `analyze_screen`, `get_youtube_channel_report` yalnız PC; `get_weather`, `set_alarm`, `toggle_webcam`, yaddaş yalnız telefon; qalan ikili alətlər PC agenti hazırdırsa standart olaraq PC-də işləyir. PC oflayndırsa telefon rejiminə keçir. Hədəfi Tənzimləmələr → PC bölməsindən dəyişmək və ya əmrdə `telefonda` demək olar.
LAN-da şifrələmə yoxdur (ws://); internetdən istifadə üçün cloudflare tunel (wss) işlət. Token gizli saxlanmalıdır.

## Təhlükəsizlik
- Açarlar Android Keystore ilə şifrələnir (`security-crypto`).
- `shell_run`: telefonda Safety (BLOCK/ALLOW/CONFIRM + təsdiq dialoqu) və PC-də yenidən yoxlama; whitelist alətlər; audit log.
- `delete_calendar_event` və PC-də WhatsApp `send_now` təsdiq tələb edir.

## İcazələr
RECORD_AUDIO, CAMERA, READ/WRITE_CALENDAR, READ_CONTACTS, POST_NOTIFICATIONS (13+), SET_ALARM, QUERY_ALL_PACKAGES (open_app üçün), FOREGROUND_SERVICE_MICROPHONE. İcazələr lazım olduqda işləmə zamanı soruşulur.

## Build

### APK-nin lokal kompüterə avtomatik endirilməsi

Android mənbə və Gradle faylları dəyişəndə `main` üçün APK build-i başlayır. Windows-da `scripts/Install-JarvisApkSync.ps1` skripti **JARVIS APK Sync** tapşırığını yaradır. Tapşırıq hər 5 dəqiqədə uğurlu build-i yoxlayır. Yeni build olduqda APK-ni GitHub Release kimi yayımlayır və `local-apk/JARVIS-latest.apk` yoluna endirir. İlk işə düşmədə mövcud build başlanğıc kimi qeyd olunur. Bu qovluq Git-ə əlavə edilmir.

GitHub CLI quraşdırılmış və hesabınıza daxil edilmiş olmalıdır. İlkin qurulum üçün PowerShell-də `pwsh -NoProfile -File .\scripts\Install-JarvisApkSync.ps1` işlədin. Nəticələr `local-apk/sync.log` faylında görünür.
**GitHub Actions:** repo-nu push et → Actions → "Android" → artifact `jarvis-apk` (debug APK). 
**Lokal:** JDK 17 + Android SDK + Gradle 8.7: `gradle :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
**Release imzası:** `keytool -genkey -v -keystore jarvis.jks -alias jarvis -keyalg RSA -keysize 2048 -validity 10000`, sonra env: `KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD`, `gradle :app:assembleRelease`. (CI üçün secrets: `KEYSTORE_B64` və s.)

## Məlum məhdudiyyətlər
- Telefonda WhatsApp-a mesaj göndərmək üçün Əlçatanlıq xidməti aktiv olmalıdır; PC-də `send_now` agent üzərindən işləyir.
- Android 10+ arxa fonda başqa tətbiq açmağı məhdudlaşdırır; `open_app` tətbiq ön plandayka ən etibarlıdır.
- Gemini Live sessiyaları ~10 dəq-dən sonra bağlanır; avtomatik yenidən qoşulur (söhbət konteksti sıfırlanır).
- Xatırlatmalar inexact alarm ilə (bir neçə dəqiqə gecikə bilər).
- `QUERY_ALL_PACKAGES` Play Store siyasətinə tabedir (şəxsi/sideload istifadə üçün problemsizdir).
- Grift şrifti qoşulmayıb (monospace istifadə olunur).

## Telefon ekranını görmə və idarə (Screen Agent)

JARVIS artıq telefonun ekranını oxuyub mürəkkəb, çox addımlı işləri özü həll edə bilir
(məs. "Bakıya bilet axtar", "WhatsApp-da Əliyə yaz ki gec qalıram").

**Qurulum:** Settings → AGENT → "Accessibility ayarlarını aç" → *JARVIS* → aktiv et.
(Android bunu yalnız istifadəçinin özü etməsinə icazə verir.)

**İşləmə qaydası:** ekranı oxu (accessibility ağacı + istəyə görə screenshot) → LLM bir JSON əmr qaytarır
(open_app, click, type, scroll, back, ask_user, done...) → icra → təkrar. Maks. addım sayı AGENT tabında.

**Təhlükəsizlik:** başlamazdan əvvəl təsdiq; ödəniş/silmə/göndərmə kimi riskli addımlarda
təsdiq (bildiriş vasitəsilə Allow/Deny); parol sahələrinə yazmır; JARVIS-in öz ekranında işləmir;
eyni hərəkət 3 dəfə təkrarlansa dayanır; STOP/pauza dərhal ləğv edir.

**Məhdudiyyətlər:** screenshot Android 11+ tələb edir; FLAG_SECURE olan tətbiqlər (bank və s.) qara görünür;
Google Play accessibility siyasəti səbəbilə bu build yalnız şəxsi istifadə üçündür; arxa fonda
tətbiq açmaq Android məhdudiyyətlərinə düşə bilər.

> Qeyd: repo kökündəki təkrar `workflows/android.yml` lazım deyil — işləyən fayl `.github/workflows/android.yml`-dir.

## PC-də başqa JARVIS olduqda qoşulma

- **Telefon tərəfi:** ünvan cavab verməsə və ya token başqa JARVIS-ə aid olsa, tətbiq avtomatik ehtiyat portları yoxlayır (8765, 8790–8799, 8767, 8768, 8000, 8080) və son işləyəni yadda saxlayır.
- **PC tərəfi:** `pc_side/remote_standalone.py` (`jarvis_web/` qovluğunda `remote_gateway.py` ilə yan-yana) `python remote_standalone.py` — öz boş portunda (8790+) ayrıca körpü açır, alətləri birbaşa icra edir; digər JARVIS-ə toxunmur. Çıxışdakı "Telefon ünvanı" sətrini telefonun PC tab-ına yapışdır.

### PC yaması (bir komanda)
`python pc_side/apply_android_patch.py "<JARVIS qovluğu>"` — gateway fayllarını kopyalayır və `jarvis_web/server.py`-yə `/ws/remote` əlavə edir (yedək: `server.py.bak_android`, təkrar işlətmək təhlükəsizdir). `--check` yalnız yoxlayır.

## JARVIS.exe (V4, Windows) ilə qoşulma
PC-dəki `JARVIS.exe` öz telefon serveri ilə gəlir (TELEFON tabı → QR). Android bunu birbaşa dəstəkləyir:
- QR-ı oxut (QR SKAN) — format `https://IP:8765/#t=KOD&k=PARMAQİZİ`; tətbiq `wss://IP:8765/ws`-ə `role=app` ilə qoşulur, sertifikatı parmaq izi (`k`) ilə yoxlayır.
- Telefon Gemini-ni özü işlədir, alətlər (open_app, sys_info, send_whatsapp_message, analyze_screen…) PC-də icra olunur. Qoşulanda PC-nin alət siyahısı DEBUG tabında görünür.
- `shell_run` telefondan susmaya görə bağlıdır: JARVIS.exe → Ayarlar → TELEFON-dan açılır. Eyni anda yalnız bir telefon qoşulur.
- Telefon və PC eyni Wi-Fi-da olmalıdır; Windows-da şəbəkə "Ortaq" profildirsə, Firewall-da JARVIS-ə icazə ver (JARVIS TELEFON tabı bunu özü deyir).
