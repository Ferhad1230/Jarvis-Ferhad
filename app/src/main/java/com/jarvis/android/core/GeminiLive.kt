package com.jarvis.android.core

import android.util.Base64
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * main.py-dakı client.aio.live.connect(...) çağırışının xam WebSocket qarşılığı (v1alpha BidiGenerateContent).
 * Mikrofon: PCM16 16 kHz → realtimeInput.audio. Cavab: PCM16 24 kHz (inlineData).
 */
interface LiveListener {
    fun onReady()
    fun onAudio(pcm24k: ByteArray)
    fun onInputText(text: String)
    fun onOutputText(text: String)
    fun onTurnComplete()
    fun onInterrupted()
    fun onToolCalls(calls: List<ToolCall>)
    fun onClosed(reason: String, fatal: Boolean)
}

class GeminiLiveSession(
    private val apiKey: String,
    private val model: String,
    private val voice: String,
    private val systemPrompt: String,
    private val listener: LiveListener,
) {
    private val client = okhttp3.OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var ws: WebSocket? = null
    @Volatile var ready: Boolean = false
    /** Son audio/mətn göndərmə vaxtı (keep-alive üçün). */
    @Volatile var lastSendAt: Long = 0L
        private set
    @Volatile private var closedNotified = false

    fun connect() {
        val url = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContent?key=$apiKey"
        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(buildSetup().toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                notifyClosed("Bağlantı bağlandı ($code) $reason".trim(), (code == 1008 && !reason.contains("inactiv", ignoreCase = true)) || code == 4003)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                val fatal = code == 400 || code == 401 || code == 403
                notifyClosed(
                    if (code != null) "HTTP $code — API açarını yoxla" else (t.message ?: "Şəbəkə xətası"),
                    fatal,
                )
            }
        })
    }

    private fun notifyClosed(reason: String, fatal: Boolean) {
        if (closedNotified) return
        closedNotified = true
        ready = false
        listener.onClosed(reason, fatal)
    }

    private fun buildSetup(): JSONObject {
        val gen = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", JSONObject().put("voiceConfig",
                JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))))
        val setup = JSONObject()
            .put("model", model)
            .put("generationConfig", gen)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", ToolDefs.gemini())))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup)
    }

    private fun handle(raw: String) {
        val o = try { JSONObject(raw) } catch (e: Exception) { return }

        if (o.has("setupComplete")) {
            ready = true
            listener.onReady()
            return
        }
        if (o.has("goAway")) {
            // Sessiya limiti yaxınlaşır; nəzarətçi bağlantı bağlanınca yenidən qoşulacaq.
            return
        }

        val sc = o.optJSONObject("serverContent")
        if (sc != null) {
            if (sc.optBoolean("interrupted", false)) listener.onInterrupted()

            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                    val data = inline.optString("data")
                    if (data.isNotEmpty()) listener.onAudio(Base64.decode(data, Base64.DEFAULT))
                }
            }
            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { listener.onOutputText(it) }
            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { listener.onInputText(it) }
            if (sc.optBoolean("turnComplete", false)) listener.onTurnComplete()
        }

        val tc = o.optJSONObject("toolCall")
        if (tc != null) {
            val fcs = tc.optJSONArray("functionCalls") ?: return
            val calls = ArrayList<ToolCall>()
            for (i in 0 until fcs.length()) {
                val fc = fcs.getJSONObject(i)
                calls.add(ToolCall(fc.optString("id"), fc.optString("name"), fc.optJSONObject("args") ?: JSONObject()))
            }
            if (calls.isNotEmpty()) listener.onToolCalls(calls)
        }
    }

    // ── Göndərmə ─────────────────────────────────────────────────────────────
    fun sendAudio(pcm16k: ByteArray) {
        if (!ready) return
        lastSendAt = System.currentTimeMillis()
        val msg = JSONObject().put("realtimeInput", JSONObject().put("audio",
            JSONObject().put("data", Base64.encodeToString(pcm16k, Base64.NO_WRAP)).put("mimeType", "audio/pcm;rate=16000")))
        ws?.send(msg.toString())
    }

    fun sendVideoFrame(jpeg: ByteArray) {
        if (!ready) return
        val msg = JSONObject().put("realtimeInput", JSONObject().put("video",
            JSONObject().put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)).put("mimeType", "image/jpeg")))
        ws?.send(msg.toString())
    }

    fun sendText(text: String) {
        if (!ready) return
        lastSendAt = System.currentTimeMillis()
        val msg = JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true))
        ws?.send(msg.toString())
    }

    fun sendToolResponses(items: List<Triple<String, String, String>>) {
        val arr = JSONArray()
        for ((id, name, result) in items) {
            arr.put(JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", result)))
        }
        ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", arr)).toString())
    }

    fun close() {
        ready = false
        closedNotified = true
        try { ws?.close(1000, "bye") } catch (_: Exception) {}
        ws = null
    }
}
