package com.jarvis.android.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** app_config.py-nin Android qarşılığı. Açarlar Android Keystore ilə şifrələnir. */

enum class ProviderId(
    val label: String,
    val defaultBase: String,
    val defaultModel: String,
    val presets: List<String>,
    val keyUrl: String,
) {
    OPENROUTER(
        "OpenRouter", "https://openrouter.ai/api/v1", "anthropic/claude-sonnet-4.5",
        listOf("anthropic/claude-sonnet-4.5", "openai/gpt-4o-mini", "google/gemini-2.5-flash", "meta-llama/llama-3.3-70b-instruct"),
        "https://openrouter.ai/keys",
    ),
    ANTHROPIC(
        "Anthropic (Claude)", "https://api.anthropic.com", "claude-sonnet-5-5",
        listOf("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5"),
        "https://console.anthropic.com/settings/keys",
    ),
    GEMINI(
        "Google Gemini", "https://generativelanguage.googleapis.com", "gemini-3.5-flash",
        listOf("gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.1-pro-preview"),
        "https://aistudio.google.com/apikey",
    ),
    OPENAI(
        "OpenAI-uyğun", "https://api.openai.com/v1", "gpt-4o-mini",
        listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini"),
        "https://platform.openai.com/api-keys",
    );

    companion object {
        fun fromName(n: String?): ProviderId =
            values().firstOrNull { it.name == n } ?: GEMINI
    }
}

const val GEMINI_LIVE_MODEL = "models/gemini-2.5-flash-native-audio-latest"
val GEMINI_VOICES = listOf("Charon", "Puck", "Aoede", "Kore", "Fenrir", "Leda", "Orus", "Zephyr")

class Settings(ctx: Context) {
    private val app = ctx.applicationContext
    private val plain: SharedPreferences = app.getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE)
    private val secure: SharedPreferences? = openSecure(app)
    private val memOnly = HashMap<String, String>()

    /** Keystore əlçatmaz olarsa açarlar yalnız yaddaşda qalır (diskə açıq yazılmır). */
    val secureStorageOk: Boolean get() = secure != null

    companion object {
        private fun openSecure(ctx: Context): SharedPreferences? {
            fun create(): SharedPreferences {
                val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
                return EncryptedSharedPreferences.create(
                    ctx, "jarvis_secure", key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
            return try {
                create()
            } catch (e: Exception) {
                try {
                    ctx.deleteSharedPreferences("jarvis_secure")
                    create()
                } catch (e2: Exception) {
                    null
                }
            }
        }
    }

    private fun getSecret(k: String): String = secure?.getString(k, "") ?: memOnly[k] ?: ""
    private fun putSecret(k: String, v: String) {
        if (secure != null) secure.edit().putString(k, v).apply() else memOnly[k] = v
    }

    // ── Provayderlər ─────────────────────────────────────────────────────────
    var activeProvider: ProviderId
        get() = ProviderId.fromName(plain.getString("active_provider", ProviderId.GEMINI.name))
        set(v) { plain.edit().putString("active_provider", v.name).apply() }

    fun apiKey(p: ProviderId): String = getSecret("key_${p.name}").trim()
    fun setApiKey(p: ProviderId, v: String) = putSecret("key_${p.name}", v.trim())

    fun model(p: ProviderId): String =
        (plain.getString("model_${p.name}", "") ?: "").trim().ifBlank { p.defaultModel }
    fun setModel(p: ProviderId, v: String) { plain.edit().putString("model_${p.name}", v.trim()).apply() }

    fun baseUrl(p: ProviderId): String {
        val raw = (plain.getString("base_${p.name}", "") ?: "").trim()
        val valid = (raw.startsWith("https://") || raw.startsWith("http://")) && raw.none { it.isWhitespace() }
        return (if (valid) raw else p.defaultBase).trimEnd('/')
    }
    fun baseUrlRaw(p: ProviderId): String = plain.getString("base_${p.name}", "") ?: ""
    fun setBaseUrl(p: ProviderId, v: String) { plain.edit().putString("base_${p.name}", v.trim()).apply() }

    fun hasKey(p: ProviderId): Boolean = apiKey(p).isNotBlank()

    // ── Səs ──────────────────────────────────────────────────────────────────
    var geminiLive: Boolean
        get() = plain.getBoolean("gemini_live", false)
        set(v) { plain.edit().putBoolean("gemini_live", v).apply() }

    var voice: String
        get() = plain.getString("voice", "Charon") ?: "Charon"
        set(v) { plain.edit().putString("voice", v).apply() }

    /** "Hey Jarvis" oyanma sözü (PAUSE rejimində mikrofonu dinləyir). */
    var wakeWordEnabled: Boolean
        get() = plain.getBoolean("wake_word", true)
        set(v) { plain.edit().putBoolean("wake_word", v).apply() }

    /** google_search / ask_gemini üçün Gemini modeli (Google Search grounding dəstəkləyən). */
    /** solve_math (Python icra edən Gemini) üçün model. */
    var mathModel: String
        get() = (plain.getString("math_model", "") ?: "").trim().ifBlank { "gemini-3.5-flash" }
        set(v) { plain.edit().putString("math_model", v.trim()).apply() }

    var searchModel: String
        get() {
            val v = (plain.getString("search_model", "") ?: "").trim()
            // gemini-2.5-* yeni istifadəçilər üçün bağlanıb → köhnə susmaya görə dəyəri yeniləyirik
            return if (v.isBlank() || v.startsWith("gemini-2.5") || v.startsWith("gemini-2.0")) "gemini-3.5-flash-lite" else v
        }
        set(v) { plain.edit().putString("search_model", v.trim()).apply() }

    // ── Fish Audio səsi (yalnız LLM rejimində; Gemini Live öz səsini işlədir) ──
    var fishEnabled: Boolean
        get() = plain.getBoolean("fish_enabled", false)
        set(v) { plain.edit().putBoolean("fish_enabled", v).apply() }

    var fishKey: String
        get() = getSecret("fish_key").trim()
        set(v) { putSecret("fish_key", v.trim()) }

    var fishVoice: String
        get() = (plain.getString("fish_voice", "") ?: "").trim()
        set(v) { plain.edit().putString("fish_voice", v.trim()).apply() }

    var fishModel: String
        get() = (plain.getString("fish_model", "") ?: "").trim().ifBlank { "s3-pro-free" }
        set(v) { plain.edit().putString("fish_model", v.trim()).apply() }

    fun fishConfig(): FishCfg? = if (fishEnabled && fishKey.isNotBlank()) FishCfg(fishKey, fishVoice, fishModel) else null

    var ttsLang: String
        get() = plain.getString("tts_lang", "tr-TR") ?: "tr-TR"
        set(v) { plain.edit().putString("tts_lang", v.trim()).apply() }

    var sttLang: String
        get() = plain.getString("stt_lang", "tr-TR") ?: "tr-TR"
        set(v) { plain.edit().putString("stt_lang", v.trim()).apply() }

    var ttsRate: Float
        get() = plain.getFloat("tts_rate", 1.0f)
        set(v) { plain.edit().putFloat("tts_rate", v).apply() }

    var speakTypedReplies: Boolean
        get() = plain.getBoolean("speak_typed", true)
        set(v) { plain.edit().putBoolean("speak_typed", v).apply() }

    var defaultCountryCode: String
        get() = plain.getString("country_code", "90") ?: "90"
        set(v) { plain.edit().putString("country_code", v.filter { it.isDigit() }).apply() }

    // ── PC körpüsü ───────────────────────────────────────────────────────────
    var pcUrl: String
        get() = plain.getString("pc_url", "") ?: ""
        set(v) { plain.edit().putString("pc_url", v.trim()).apply() }

    var pcToken: String
        get() = getSecret("pc_token")
        set(v) = putSecret("pc_token", v.trim())

    var pcAutoConnect: Boolean
        get() = plain.getBoolean("pc_auto", true)
        set(v) { plain.edit().putBoolean("pc_auto", v).apply() }

    /** "phone" | "pc": target verilməyəndə ikili alətlər hara getsin. */
    var defaultTarget: String
        get() = plain.getString("default_target", "phone") ?: "phone"
        set(v) { plain.edit().putString("default_target", v).apply() }

    /** "off" | "allowlist" | "confirm" */
    var shellMode: String
        get() = plain.getString("shell_mode", "allowlist") ?: "allowlist"
        set(v) { plain.edit().putString("shell_mode", v).apply() }

    var confirmRisky: Boolean
        get() = plain.getBoolean("confirm_risky", true)
        set(v) { plain.edit().putBoolean("confirm_risky", v).apply() }

    // ── Ekran agenti ──
    /** Agent addımlarında ekran görüntüsünü də modelə göndər (vision modeli lazımdır). */
    var agentVision: Boolean
        get() = plain.getBoolean("agent_vision", true)
        set(v) { plain.edit().putBoolean("agent_vision", v).apply() }

    var agentMaxSteps: Int
        get() = plain.getInt("agent_max_steps", 25)
        set(v) { plain.edit().putInt("agent_max_steps", v.coerceIn(3, 60)).apply() }

    /** Agent başlamazdan əvvəl təsdiq dialoqu. */
    var agentConfirmStart: Boolean
        get() = plain.getBoolean("agent_confirm_start", true)
        set(v) { plain.edit().putBoolean("agent_confirm_start", v).apply() }
}
