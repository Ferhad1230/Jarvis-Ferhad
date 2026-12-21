package com.jarvis.android.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Provayderdən asılı olmayan söhbət modeli. */
sealed class Msg {
    data class User(val text: String, val imageB64: String? = null) : Msg()
    data class Assistant(val text: String, val calls: List<ToolCall>, val raw: JSONObject? = null) : Msg()
    data class Tool(val callId: String, val name: String, val result: String) : Msg()
}

data class ToolCall(val id: String, val name: String, val args: JSONObject)
data class Turn(val text: String, val calls: List<ToolCall>, val raw: JSONObject? = null)

class ProviderException(message: String, val httpCode: Int? = null) : Exception(message)

interface LlmProvider {
    suspend fun complete(system: String, history: List<Msg>, useTools: Boolean = true): Turn
}

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
    val JSON = "application/json; charset=utf-8".toMediaType()

    suspend fun postJson(url: String, headers: Map<String, String>, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val rb = Request.Builder().url(url).post(body.toString().toRequestBody(JSON))
            headers.forEach { (k, v) -> rb.header(k, v) }
            val request = rb.build()
            var retry = 0
            while (true) {
                try {
                    return@withContext client.newCall(request).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw ProviderException(friendlyError(resp.code, text), resp.code)
                        try {
                            JSONObject(text)
                        } catch (e: Exception) {
                            throw ProviderException("Provayder yanıtı JSON deyil: ${text.take(160)}")
                        }
                    }
                } catch (e: ProviderException) {
                    // Temporary provider overloads (like the screenshot's HTTP 503) are
                    // safe to retry: the tool/action has not run until a model reply exists.
                    if (e.httpCode !in setOf(502, 503, 504) || retry >= 2) throw e
                    delay(if (retry == 0) 900L else 1800L)
                    retry++
                }
            }
            // The compiler cannot infer the non-terminating retry loop's result type.
            @Suppress("UNREACHABLE_CODE")
            throw IllegalStateException("Sorğu gözlənilmədən dayandı.")
        }

    private fun friendlyError(code: Int, body: String): String {
        val detail = try {
            val o = JSONObject(body)
            val err = o.opt("error")
            when (err) {
                is JSONObject -> err.optString("message", body)
                is String -> err
                else -> body
            }
        } catch (e: Exception) {
            body
        }.take(220)
        return when (code) {
            401, 403 -> "API açarı etibarsızdır və ya icazə yoxdur ($code). $detail"
            404 -> "Model və ya ünvan tapılmadı (404). Model adını / Base URL-i yoxla. $detail"
            429 -> "Limit/kvota aşıldı (429). Bir az gözlə. $detail"
            else -> "Provayder xətası ($code): $detail"
        }
    }
}

/** Fast responses for supported Gemini text models. Unknown models keep their defaults. */
object GeminiThinking {
    fun fastConfig(model: String): JSONObject? {
        val id = model.substringAfterLast('/').lowercase()
        return when {
            id.startsWith("gemini-3.") || id.startsWith("gemini-3-") ->
                JSONObject().put("thinkingLevel", "LOW")
            id.startsWith("gemini-2.5-flash") -> JSONObject().put("thinkingBudget", 0)
            id.startsWith("gemini-2.5-pro") -> JSONObject().put("thinkingBudget", 128)
            else -> null
        }
    }

    suspend fun post(url: String, headers: Map<String, String>, body: JSONObject, model: String, level: String? = null): JSONObject {
        val config = fastConfig(model) ?: return Http.postJson(url, headers, body)
        if (level != null && model.substringAfterLast('/').equals("gemini-3.8-flash", ignoreCase = true)) {
            config.put("thinkingLevel", level)
        }
        val request = JSONObject(body.toString())
        val generation = request.optJSONObject("generationConfig") ?: JSONObject().also { request.put("generationConfig", it) }
        generation.put("thinkingConfig", config)
        return try {
            Http.postJson(url, headers, request)
        } catch (e: ProviderException) {
            if (e.httpCode != 400 || !e.message.orEmpty().contains("thinking", ignoreCase = true)) throw e
            // Some model variants reject thinking configuration. Preserve compatibility.
            Http.postJson(url, headers, body)
        }
    }
}

object Providers {
    fun create(settings: Settings, id: ProviderId): LlmProvider {
        val key = settings.apiKey(id)
        if (key.isBlank()) throw ProviderException("${id.label} üçün API açarı daxil edilməyib.")
        val base = settings.baseUrl(id)
        val model = settings.model(id)
        return when (id) {
            ProviderId.OPENROUTER -> OpenAiCompat(base, key, model, openRouter = true)
            ProviderId.OPENAI -> OpenAiCompat(base, key, model, openRouter = false)
            ProviderId.ANTHROPIC -> AnthropicProvider(base, key, model)
            ProviderId.GEMINI -> GeminiRest(base, key, model)
        }
    }

    /** Qısa əlaqə testi (Tənzimləmələr → TEST). */
    suspend fun test(settings: Settings, id: ProviderId): String {
        return try {
            val p = create(settings, id)
            val t = p.complete("Qısa cavab ver.", listOf(Msg.User("Yalnız 'OK' yaz.")))
            "✔ ${id.label} işləyir: ${t.text.take(60)}"
        } catch (e: Exception) {
            "✘ ${e.message}"
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// OpenAI-uyğun (OpenRouter, OpenAI, istənilən /chat/completions serveri)
// ─────────────────────────────────────────────────────────────────────────────
class OpenAiCompat(
    private val base: String,
    private val key: String,
    private val model: String,
    private val openRouter: Boolean,
) : LlmProvider {

    override suspend fun complete(system: String, history: List<Msg>, useTools: Boolean): Turn {
        val msgs = JSONArray()
        msgs.put(JSONObject().put("role", "system").put("content", system))
        for (m in history) {
            when (m) {
                is Msg.User -> {
                    if (m.imageB64 != null) {
                        val parts = JSONArray()
                            .put(JSONObject().put("type", "text").put("text", m.text))
                            .put(JSONObject().put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,${m.imageB64}")))
                        msgs.put(JSONObject().put("role", "user").put("content", parts))
                    } else {
                        msgs.put(JSONObject().put("role", "user").put("content", m.text))
                    }
                }
                is Msg.Assistant -> {
                    val o = JSONObject().put("role", "assistant")
                    o.put("content", if (m.text.isBlank()) JSONObject.NULL else m.text)
                    if (m.calls.isNotEmpty()) {
                        val tc = JSONArray()
                        for (c in m.calls) tc.put(
                            JSONObject().put("id", c.id).put("type", "function").put(
                                "function", JSONObject().put("name", c.name).put("arguments", c.args.toString()),
                            ),
                        )
                        o.put("tool_calls", tc)
                    }
                    msgs.put(o)
                }
                is Msg.Tool -> msgs.put(
                    JSONObject().put("role", "tool").put("tool_call_id", m.callId).put("content", m.result),
                )
            }
        }
        val body = JSONObject()
            .put("model", model)
            .put("messages", msgs)
        if (useTools) body.put("tools", ToolDefs.openAi()).put("tool_choice", "auto")

        val headers = HashMap<String, String>()
        headers["Authorization"] = "Bearer $key"
        if (openRouter) {
            headers["HTTP-Referer"] = "https://github.com/jarvis-android"
            headers["X-Title"] = "J.A.R.V.I.S Android"
        }
        val resp = Http.postJson("$base/chat/completions", headers, body)
        val choices = resp.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            val err = resp.optJSONObject("error")?.optString("message")
            throw ProviderException(err ?: "Boş yanıt alındı.")
        }
        val message = choices.getJSONObject(0).optJSONObject("message") ?: throw ProviderException("Yanıtda message yoxdur.")
        val text = message.optString("content", "").let { if (it == "null") "" else it }
        val calls = ArrayList<ToolCall>()
        val tcs = message.optJSONArray("tool_calls")
        if (tcs != null) {
            for (i in 0 until tcs.length()) {
                val tc = tcs.getJSONObject(i)
                val fn = tc.optJSONObject("function") ?: continue
                val args = try {
                    JSONObject(fn.optString("arguments", "{}").ifBlank { "{}" })
                } catch (e: Exception) {
                    JSONObject()
                }
                calls.add(ToolCall(tc.optString("id", "call_$i"), fn.optString("name"), args))
            }
        }
        return Turn(text, calls)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Anthropic Messages API
// ─────────────────────────────────────────────────────────────────────────────
class AnthropicProvider(
    private val base: String,
    private val key: String,
    private val model: String,
) : LlmProvider {

    override suspend fun complete(system: String, history: List<Msg>, useTools: Boolean): Turn {
        val msgs = JSONArray()
        var pendingResults: JSONArray? = null

        fun flushResults() {
            val pr = pendingResults
            if (pr != null) {
                msgs.put(JSONObject().put("role", "user").put("content", pr))
                pendingResults = null
            }
        }

        for (m in history) {
            when (m) {
                is Msg.User -> {
                    flushResults()
                    if (m.imageB64 != null) {
                        val parts = JSONArray()
                            .put(JSONObject().put("type", "image").put("source",
                                JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", m.imageB64)))
                            .put(JSONObject().put("type", "text").put("text", m.text))
                        msgs.put(JSONObject().put("role", "user").put("content", parts))
                    } else {
                        msgs.put(JSONObject().put("role", "user").put("content", m.text))
                    }
                }
                is Msg.Assistant -> {
                    flushResults()
                    val blocks = JSONArray()
                    if (m.text.isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", m.text))
                    for (c in m.calls) blocks.put(
                        JSONObject().put("type", "tool_use").put("id", c.id).put("name", c.name).put("input", c.args),
                    )
                    if (blocks.length() == 0) blocks.put(JSONObject().put("type", "text").put("text", "."))
                    msgs.put(JSONObject().put("role", "assistant").put("content", blocks))
                }
                is Msg.Tool -> {
                    if (pendingResults == null) pendingResults = JSONArray()
                    pendingResults!!.put(
                        JSONObject().put("type", "tool_result").put("tool_use_id", m.callId).put("content", m.result),
                    )
                }
            }
        }
        flushResults()

        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("system", system)
            .put("messages", msgs)
        if (useTools) body.put("tools", ToolDefs.anthropic())

        val url = if (base.endsWith("/v1")) "$base/messages" else "$base/v1/messages"
        val resp = Http.postJson(
            url,
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
            body,
        )
        val content = resp.optJSONArray("content") ?: throw ProviderException("Boş yanıt alındı.")
        val text = StringBuilder()
        val calls = ArrayList<ToolCall>()
        for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            when (b.optString("type")) {
                "text" -> text.append(b.optString("text"))
                "tool_use" -> calls.add(ToolCall(b.optString("id"), b.optString("name"), b.optJSONObject("input") ?: JSONObject()))
            }
        }
        return Turn(text.toString().trim(), calls)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Gemini generateContent (mətn rejimi; Live üçün GeminiLive.kt)
// ─────────────────────────────────────────────────────────────────────────────
class GeminiRest(
    private val base: String,
    private val key: String,
    private val model: String,
) : LlmProvider {

    override suspend fun complete(system: String, history: List<Msg>, useTools: Boolean): Turn {
        val contents = JSONArray()
        var pendingResponses: JSONArray? = null

        fun flushResponses() {
            val pr = pendingResponses
            if (pr != null) {
                contents.put(JSONObject().put("role", "user").put("parts", pr))
                pendingResponses = null
            }
        }

        for (m in history) {
            when (m) {
                is Msg.User -> {
                    flushResponses()
                    val parts = JSONArray().put(JSONObject().put("text", m.text))
                    if (m.imageB64 != null) parts.put(
                        JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", m.imageB64)),
                    )
                    contents.put(JSONObject().put("role", "user").put("parts", parts))
                }
                is Msg.Assistant -> {
                    flushResponses()
                    if (m.raw != null) {
                        // Model parçalarını (thoughtSignature daxil) olduğu kimi geri göndər
                        contents.put(m.raw)
                    } else {
                        val parts = JSONArray()
                        if (m.text.isNotBlank()) parts.put(JSONObject().put("text", m.text))
                        for (c in m.calls) parts.put(
                            JSONObject().put("functionCall", JSONObject().put("name", c.name).put("args", c.args)),
                        )
                        if (parts.length() == 0) parts.put(JSONObject().put("text", "."))
                        contents.put(JSONObject().put("role", "model").put("parts", parts))
                    }
                }
                is Msg.Tool -> {
                    if (pendingResponses == null) pendingResponses = JSONArray()
                    pendingResponses!!.put(
                        JSONObject().put(
                            "functionResponse",
                            JSONObject().put("name", m.name).put("response", JSONObject().put("result", m.result)),
                        ),
                    )
                }
            }
        }
        flushResponses()

        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
        if (useTools) body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", ToolDefs.gemini())))

        val resp = GeminiThinking.post(
            "$base/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key),
            body, model,
        )
        val cands = resp.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val reason = resp.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            throw ProviderException(if (reason.isNotBlank()) "Gemini sorğunu blokladı: $reason" else "Gemini boş yanıt qaytardı.")
        }
        val content = cands.getJSONObject(0).optJSONObject("content")
        val parts = content?.optJSONArray("parts") ?: JSONArray()
        val text = StringBuilder()
        val calls = ArrayList<ToolCall>()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            val fc = p.optJSONObject("functionCall")
            if (fc != null) {
                calls.add(ToolCall("g${System.nanoTime()}_$i", fc.optString("name"), fc.optJSONObject("args") ?: JSONObject()))
            } else if (p.has("text") && !p.optBoolean("thought", false)) {
                text.append(p.optString("text"))
            }
        }
        val raw = if (calls.isNotEmpty() && content != null) content else null
        return Turn(text.toString().trim(), calls, raw)
    }
}
