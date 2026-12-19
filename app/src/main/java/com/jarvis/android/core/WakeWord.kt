package com.jarvis.android.core

/**
 * wake_word.py-nin Android portu: "Hey Jarvis" oyanma sözünü tanıyır və ardınca gələn əmri ayırır.
 * Səs tərəfi Controller-də SttEngine (SpeechRecognizer) ilə həll olunur; burada yalnız mətn analizi var.
 */
object WakeWord {
    // Hər simvol tək simvola çevrilir → uzunluq dəyişmir, indekslər orijinal mətnlə üst-üstə düşür.
    private fun foldChar(c: Char): Char = when (c) {
        'ı', 'İ' -> 'i'
        'ç', 'Ç' -> 'c'
        'ş', 'Ş' -> 's'
        'ğ', 'Ğ' -> 'g'
        'ö', 'Ö' -> 'o'
        'ü', 'Ü' -> 'u'
        'ə', 'Ə' -> 'e'
        else -> c.lowercaseChar()
    }

    fun fold(text: String): String = CharArray(text.length) { foldChar(text[it]) }.concatToString()

    private val WAKE = Regex(
        """\W*(?:(?:hey|hay|hei|ey|hi|ok|okay|alo|salam|merhaba)\W+)?""" +
            """(?:[jcg]arv[iy][sz]|cerv[iy][sz]|jarvi|j\W?a\W?r\W?v\W?i\W?s)\b[\s,.:;!?\-–]*(.*)""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** (oyanma sözü var?, ondan sonrakı əmr). Əmrin hərf registri orijinal mətndəki kimi qalır. */
    fun extract(text: String?): Pair<Boolean, String> {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return false to ""
        val m = WAKE.matchEntire(fold(raw)) ?: return false to ""
        val g = m.groups[1] ?: return true to ""
        val start = g.range.first.coerceIn(0, raw.length)
        return true to raw.substring(start).trim()
    }
}
