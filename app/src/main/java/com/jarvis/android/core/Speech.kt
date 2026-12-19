package com.jarvis.android.core

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Gemini Live olmayan rejimlərdə (OpenRouter, Claude, OpenAI, Gemini REST) səs girişi.
 * SpeechRecognizer yalnız əsas thread-də işləyir; bütün çağırışlar Handler ilə yönləndirilir.
 */
class SttEngine(
    private val ctx: Context,
    private val lang: () -> String,
    private val onFinal: (String) -> Unit,
    private val onPartial: () -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var wanted = false
    private var failures = 0

    fun available(): Boolean = SpeechRecognizer.isRecognitionAvailable(ctx)

    fun start() {
        wanted = true
        failures = 0
        main.post { listen() }
    }

    fun pause() {
        wanted = false
        main.post { destroy() }
    }

    fun stop() = pause()

    private fun destroy() {
        try { recognizer?.cancel() } catch (_: Exception) {}
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
    }

    private fun listen() {
        if (!wanted) return
        destroy()
        if (!available()) {
            onProblem("Bu cihazda səs tanıma xidməti yoxdur (Google tətbiqini quraşdırın).")
            wanted = false
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() { onPartial() }
            override fun onRmsChanged(rmsdB: Float) { onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { onLevel(0f) }
            override fun onPartialResults(partialResults: Bundle?) { onPartial() }
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onResults(results: Bundle?) {
                failures = 0
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) onFinal(text)
                restart(250)
            }

            override fun onError(error: Int) {
                onLevel(0f)
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        wanted = false
                        onProblem("Mikrofon icazəsi yoxdur.")
                    }
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> restart(200)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> restart(1200)
                    else -> {
                        failures++
                        if (failures >= 6) {
                            wanted = false
                            onProblem("Səs tanıma təkrar xəta verdi (kod $error).")
                        } else restart(900)
                    }
                }
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        }
        try { r.startListening(i) } catch (e: Exception) { restart(1000) }
    }

    private fun restart(delayMs: Long) {
        if (!wanted) return
        main.postDelayed({ listen() }, delayMs)
    }
}

/** Android TTS. Konuşma başlayanda/bitəndə geri çağırış verir ki, mikrofon özünü eşitməsin. */
class TtsEngine(
    ctx: Context,
    private val lang: () -> String,
    private val rate: () -> Float,
    private val fish: () -> FishCfg? = { null },
    private val onFishError: (String) -> Unit = {},
) {
    private val fishSpk = FishSpeaker()
    @Volatile private var fishDone: (() -> Unit)? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private val callbacks = HashMap<String, Pair<() -> Unit, () -> Unit>>()

    init {
        tts = TextToSpeech(ctx.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        callbacks[utteranceId]?.first?.invoke()
                    }
                    override fun onDone(utteranceId: String?) {
                        callbacks.remove(utteranceId)?.second?.invoke()
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        callbacks.remove(utteranceId)?.second?.invoke()
                    }
                })
            }
        }
    }

    fun speak(text: String, onStart: () -> Unit, onDone: () -> Unit) {
        val clean = text.replace(Regex("[*_`#>]"), "").take(3500)
        val cfg = fish()
        if (cfg != null) {
            fishDone = onDone
            fishSpk.speak(
                cfg, clean.take(2500), rate(), onStart,
                onDone = { val d = fishDone; fishDone = null; d?.invoke() },
                onFail = { msg ->
                    fishDone = null
                    onFishError(msg)
                    speakAndroid(clean, onStart, onDone)      // Fish alınmadısa Android səsi ilə yedək
                },
            )
            return
        }
        speakAndroid(clean, onStart, onDone)
    }

    private fun speakAndroid(clean: String, onStart: () -> Unit, onDone: () -> Unit) {
        val t = tts
        if (t == null || !ready) {
            onDone()
            return
        }
        t.language = Locale.forLanguageTag(lang())
        t.setSpeechRate(rate())
        val id = "u${System.nanoTime()}"
        callbacks[id] = Pair(onStart, onDone)
        t.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stop() {
        try { tts?.stop() } catch (_: Exception) {}
        fishSpk.stop()
        val fd = fishDone
        fishDone = null
        val pending = callbacks.values.toList()
        callbacks.clear()
        pending.forEach { it.second.invoke() }
        fd?.invoke()
    }

    fun shutdown() {
        stop()
        try { tts?.shutdown() } catch (_: Exception) {}
        fishSpk.release()
        tts = null
    }
}
