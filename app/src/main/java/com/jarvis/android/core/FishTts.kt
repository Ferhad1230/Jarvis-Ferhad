package com.jarvis.android.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

data class FishCfg(val key: String, val voice: String, val model: String)

/**
 * Fish Audio TTS: POST https://api.fish.audio/v1/tts (Bearer açar, `model` başlığı, reference_id = səs ID-si).
 * Cavab axınla PCM (24 kHz, mono, 16-bit) gəlir və gəldikcə PcmPlayer ilə oxunur.
 */
class FishSpeaker {
    private val gen = AtomicInteger(0)
    @Volatile private var call: okhttp3.Call? = null
    @Volatile private var player: PcmPlayer? = null

    private fun ensurePlayer(): PcmPlayer {
        player?.let { return it }
        val p = PcmPlayer({ _ -> }, { })
        p.start()
        player = p
        return p
    }

    private fun friendly(code: Int, body: String): String {
        val msg = try { JSONObject(body).optString("message") } catch (_: Exception) { "" }
        return when {
            code == 401 -> "açar yanlışdır (401)"
            code == 402 -> "balans/plan çatmır (402)"
            code == 403 -> "icazə yoxdur (403) $msg"
            code == 400 && msg.contains("Reference", true) -> "səs ID-si (reference_id) tapılmadı"
            code == 503 -> "server yüklüdür (503)"
            else -> "HTTP $code ${msg.ifBlank { body.take(120) }}"
        }
    }

    /** Arxa plan thread-də işləyir. onStart: ilk səs gələndə; onDone: səs bitəndə; onFail: xəta (heç nə oxunmayıbsa). */
    fun speak(cfg: FishCfg, text: String, speed: Float, onStart: () -> Unit, onDone: () -> Unit, onFail: (String) -> Unit) {
        val my = gen.incrementAndGet()
        try { call?.cancel() } catch (_: Exception) {}
        Thread {
            var started = false
            var total = 0L
            var t0 = 0L
            var error: String? = null
            try {
                val p = ensurePlayer()
                p.flush()
                val body = JSONObject()
                    .put("text", text)
                    .put("format", "pcm")
                    .put("sample_rate", 24000)
                    .put("latency", "balanced")
                    .put("prosody", JSONObject().put("speed", speed.coerceIn(0.5f, 2f).toDouble()))
                val ref = Regex("[0-9a-fA-F]{32}").find(cfg.voice)?.value ?: cfg.voice.trim()
                if (ref.isNotBlank()) body.put("reference_id", ref)
                val req = Request.Builder().url("https://api.fish.audio/v1/tts")
                    .header("Authorization", "Bearer ${cfg.key}")
                    .header("model", cfg.model.ifBlank { "s3-pro-free" })
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                val c = Http.client.newCall(req)
                call = c
                c.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error = friendly(resp.code, resp.body?.string().orEmpty())
                    } else {
                        val ins = resp.body!!.byteStream()
                        val buf = ByteArray(4800)
                        var carry = -1
                        while (true) {
                            if (gen.get() != my) return@use
                            val n = ins.read(buf)
                            if (n < 0) break
                            if (n == 0) continue
                            var chunk = if (carry >= 0) byteArrayOf(carry.toByte()) + buf.copyOf(n) else buf.copyOf(n)
                            carry = -1
                            if (chunk.size % 2 == 1) {
                                carry = chunk[chunk.size - 1].toInt() and 0xFF
                                chunk = chunk.copyOf(chunk.size - 1)
                            }
                            if (chunk.isEmpty()) continue
                            if (!started) { started = true; t0 = System.nanoTime(); onStart() }
                            total += chunk.size
                            p.write(chunk)
                        }
                    }
                }
            } catch (e: Exception) {
                if (gen.get() != my) return@Thread          // STOP / yeni cümlə ilə ləğv olunub
                error = "${e.javaClass.simpleName}: ${e.message ?: ""}".trim()
            }
            if (gen.get() != my) return@Thread
            val err = error
            if (err != null && !started) { onFail(err); return@Thread }
            if (!started) { onFail("boş səs gəldi"); return@Thread }
            // oxunuşun bitməsini gözlə (24 kHz mono 16-bit = 48 bayt/ms)
            val endMs = t0 / 1_000_000L + total / 48L + 200L
            while (System.nanoTime() / 1_000_000L < endMs) {
                if (gen.get() != my) return@Thread
                try { Thread.sleep(40) } catch (_: InterruptedException) { return@Thread }
            }
            if (gen.get() == my) onDone()
        }.also { it.name = "jarvis-fish"; it.isDaemon = true; it.start() }
    }

    fun stop() {
        gen.incrementAndGet()
        try { call?.cancel() } catch (_: Exception) {}
        try { player?.flush() } catch (_: Exception) {}
    }

    fun release() {
        stop()
        try { player?.stop() } catch (_: Exception) {}
        player = null
    }
}
