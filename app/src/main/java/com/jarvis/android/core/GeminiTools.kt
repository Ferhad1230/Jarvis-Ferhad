package com.jarvis.android.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * actions/gemini_tools.py-nin Android portu:
 *  - google_search : Gemini Google Search grounding (açar yoxdursa / xəta olarsa DuckDuckGo yedəyi)
 *  - ask_gemini    : ayrıca Gemini sorğusu (istəyə görə axtarışla) + cavabı istənilən yerə ötürmə
 *  - deliver_answer: hazır mətni chat / whatsapp / file / clipboard-a ötürür
 * Gemini açarı: Tənzimləmələr → PROVIDERS → Gemini (aktiv provayder başqası olsa belə istifadə olunur).
 */
class GeminiTools(
    private val ctx: Context,
    private val settings: Settings,
    private val host: PhoneHost,
    private val whatsapp: suspend (JSONObject) -> String,
    private val openSearch: suspend (String) -> Unit,
) {
    private companion object {
        const val MAX_SOURCES = 8
        const val MAX_ANSWER_CHARS = 6000
        const val REASONING_MODEL = "gemini-3.8-flash"
        const val UA = "Mozilla/5.0 (Linux; Android 14) JARVIS"
    }

    private data class Gen(val text: String, val sources: List<Pair<String, String>>)
    private val mathCache = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 32
    }

    // ───────────────────────── Ortaq ─────────────────────────
    private suspend fun generate(
        prompt: String, useSearch: Boolean, system: String, imageB64: String? = null,
        codeExec: Boolean = false, model: String? = null, reasoning: Boolean = false,
    ): Gen {
        val key = settings.apiKey(ProviderId.GEMINI)
        if (key.isBlank()) throw IllegalStateException("Gemini API açarı yoxdur (Tənzimləmələr → PROVIDERS → Gemini).")
        val body = JSONObject()
            .put("contents", JSONArray().put(
                JSONObject().put("role", "user").put("parts", JSONArray().apply {
                    if (imageB64 != null) put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", imageB64)))
                    put(JSONObject().put("text", prompt))
                }),
            ))
            .put("generationConfig", JSONObject().put("temperature", 0.3))
        if (system.isNotBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }
        if (useSearch) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        else if (codeExec) body.put("tools", JSONArray().put(JSONObject().put("code_execution", JSONObject())))

        val base = settings.baseUrl(ProviderId.GEMINI)
        val selectedModel = model ?: settings.searchModel
        val url = "$base/v1beta/models/$selectedModel:generateContent"
        val headers = mapOf("x-goog-api-key" to key)
        val resp = if (reasoning && selectedModel == REASONING_MODEL)
            GeminiThinking.post(url, headers, body, selectedModel, "MEDIUM")
            else if (codeExec) Http.postJson(url, headers, body)
            else GeminiThinking.post(url, headers, body, selectedModel)
        val cand = resp.optJSONArray("candidates")?.optJSONObject(0)
        val parts = cand?.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        var lastPy = ""
        if (parts != null) for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i)
            sb.append(part?.optString("text").orEmpty())
            val out = part?.optJSONObject("codeExecutionResult")?.optString("output").orEmpty().trim()
            if (out.isNotEmpty()) lastPy = out
        }
        if (codeExec && lastPy.isNotEmpty()) sb.append("\n[Python nəticəsi: ${lastPy.take(400)}]")
        val sources = ArrayList<Pair<String, String>>()
        val chunks = cand?.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
        if (chunks != null) for (i in 0 until chunks.length()) {
            val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
            val uri = web.optString("uri")
            if (uri.isNotBlank() && sources.none { it.second == uri }) sources.add(web.optString("title").trim() to uri)
        }
        return Gen(sb.toString().trim(), sources.take(MAX_SOURCES))
    }

    private fun formatSources(src: List<Pair<String, String>>): String {
        if (src.isEmpty()) return ""
        return "\nMənbələr:\n" + src.mapIndexed { i, (t, u) -> "${i + 1}. ${t.ifBlank { "Mənbə" }} — $u" }.joinToString("\n")
    }

    // ───────────────────────── DuckDuckGo yedəyi ─────────────────────────
    private fun plain(s: String): String = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    private fun ddg(query: String, n: Int): List<Triple<String, String, String>> {
        val req = Request.Builder().url("https://html.duckduckgo.com/html/")
            .header("User-Agent", UA)
            .post(FormBody.Builder().add("q", query).build()).build()
        val html = Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val pat = Regex(
            """class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>.*?class="result__snippet"[^>]*>(.*?)</a>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        val out = ArrayList<Triple<String, String, String>>()
        for (m in pat.findAll(html)) {
            var url = plain(m.groupValues[1])
            if (url.contains("uddg=")) {
                url = try { URLDecoder.decode(url.substringAfter("uddg=").substringBefore("&"), "UTF-8") } catch (_: Exception) { url }
            }
            if (url.startsWith("//")) url = "https:$url"
            out.add(Triple(plain(m.groupValues[2]), plain(m.groupValues[3]), url))
            if (out.size >= n) break
        }
        return out
    }

    // ───────────────────────── google_search ─────────────────────────
    suspend fun googleSearch(query0: String, maxResults: Int, openBrowser: Boolean): String {
        val query = query0.trim()
        if (query.isEmpty()) return "Axtarış sorğusu boşdur."
        val n = maxResults.coerceIn(1, MAX_SOURCES)

        var result = ""
        try {
            val g = generate(
                "Google-da araşdır və dəqiq, qısa xülasə ver: $query", true,
                "Sən araşdırma köməkçisisən. Yalnız axtarış nəticələrinə əsaslan, uydurma. " +
                    "Sualın dilində cavab ver. Əsas faktları 3-6 cümlə və ya qısa maddələrlə yaz. " +
                    "Tarix/rəqəm varsa göstər; əmin deyilsənsə bunu de.",
            )
            if (g.text.isNotBlank()) {
                result = "Axtarış: $query\n\nXülasə:\n${g.text.take(MAX_ANSWER_CHARS)}${formatSources(g.sources.take(n))}"
            }
        } catch (e: Exception) {
            // Gemini işləmədi → yedək
        }

        if (result.isEmpty()) {
            val rows = try {
                withContext(Dispatchers.IO) { ddg(query, n) }
            } catch (e: Exception) {
                return "Axtarış alınmadı: ${e.message ?: e.javaClass.simpleName}"
            }
            if (rows.isEmpty()) return "'$query' üçün nəticə tapılmadı."
            result = "Axtarış (DuckDuckGo yedəyi): $query\n\n" +
                rows.mapIndexed { i, (t, s, u) -> "${i + 1}. $t\n   $s\n   $u" }.joinToString("\n")
        }
        if (openBrowser) try { openSearch(query) } catch (_: Exception) {}
        return result
    }

    // ───────────────────────── deliver_answer ─────────────────────────
    private fun normDest(d: String): String = when (val x = d.trim().lowercase(Locale.ROOT)) {
        "bura", "here", "sohbet", "söhbət", "log" -> "chat"
        "wa" -> "whatsapp"
        "dosya", "fayl" -> "file"
        "pano", "buffer", "copy" -> "clipboard"
        else -> x
    }

    private fun safeName(raw: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        var n = raw.trim().substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").trim('.', ' ')
        if (n.isEmpty()) n = "JARVIS_cavab_$stamp"
        val okExt = listOf(".txt", ".md", ".py", ".kt", ".java", ".js", ".ts", ".html", ".css", ".json", ".cpp", ".c", ".cs", ".go", ".rs", ".sh", ".sql", ".xml", ".yaml", ".yml")
        if (okExt.none { n.lowercase(Locale.ROOT).endsWith(it) }) n += ".txt"
        return n.take(120)
    }

    private fun writeFile(rawName: String, text: String): String {
        val name = safeName(rawName)
        val bytes = (text + "\n").toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (name.endsWith(".md", true)) "text/markdown" else "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/JARVIS")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw IllegalStateException("Fayl yaradıla bilmədi.")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Fayla yazıla bilmədi.")
            return "Download/JARVIS/$name"
        }
        val dir = ctx.getExternalFilesDir("Documents") ?: ctx.filesDir
        dir.mkdirs()
        val f = File(dir, name)
        f.writeBytes(bytes)
        return f.absolutePath
    }

    suspend fun deliverAnswer(a: JSONObject, textOverride: String? = null): String {
        val text = (textOverride ?: a.optString("text")).trim()
        if (text.isEmpty()) return "İletiləcək mətn boşdur."
        val dest = normDest(a.optString("destination", "chat").ifBlank { "chat" })
        return when (dest) {
            "chat" -> { host.writeAnswer(text); "Cavab söhbət pəncərəsinə yazıldı." }
            "whatsapp" -> whatsapp(
                JSONObject().put("message", text)
                    .put("recipient_name", a.optString("recipient_name"))
                    .put("phone_number", a.optString("phone_number")),
            )
            "file" -> try {
                val where = withContext(Dispatchers.IO) { writeFile(a.optString("file_path"), text) }
                "Cavab fayla yazıldı: $where"
            } catch (e: Exception) {
                "Fayla yazıla bilmədi: ${e.message ?: e.javaClass.simpleName}"
            }
            "clipboard" -> try {
                withContext(Dispatchers.Main) {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("JARVIS", text.take(8000)))
                }
                "Cavab panoya kopyalandı."
            } catch (e: Exception) {
                "Panoya kopyalanmadı: ${e.message ?: e.javaClass.simpleName}"
            }
            else -> "Naməlum təyinat: ${a.optString("destination")}. chat | whatsapp | file | clipboard istifadə et."
        }
    }

    // ───────────────────────── solve_math ─────────────────────────
    /** Mürəkkəb riyaziyyat: Gemini Python kodunu icra edib nəticəni yoxlayır (code_execution). */
    suspend fun solveMath(problem: String): String {
        val p = problem.trim()
        if (p.isEmpty()) return "Məsələ boşdur."
        MathEval.tryExpression(p)?.let { return it }
        val models = listOf(REASONING_MODEL, settings.mathModel, settings.searchModel).distinct()
        val cacheKey = models.joinToString("\u0000") + "\u0000" + p
        synchronized(mathCache) { mathCache[cacheKey] }?.let { return it }
        val sys = "Sən dəqiq elmi-texniki həllediçisən (riyaziyyat, fizika, kimya, biologiya hesabları, mühəndislik, statistika, maliyyə, " +
            "vahid çevirmə, tarix/vaxt hesabı, həndəsə). Bütün hesablamaları Python kodu icra edərək (code execution) yoxla; " +
            "sympy, numpy, scipy (scipy.constants elmi sabitlər üçün) istifadə et; kodsuz təxmin etmə. " +
            "Cavabı məsələnin dilində, qısa addımlarla, düsturla və aydın YEKUN CAVAB sətri ilə (vahidlərlə) ver. " +
            "Rəqəmləri dəqiq yaz; yuvarlaqlaşdırma lazımdırsa göstər."
        var lastErr = ""
        for (m in models) {
            try {
                val g = generate(p, false, sys, codeExec = true, model = m, reasoning = m == REASONING_MODEL)
                if (g.text.isNotBlank()) {
                    val answer = g.text.take(MAX_ANSWER_CHARS)
                    synchronized(mathCache) { mathCache[cacheKey] = answer }
                    return answer
                }
                lastErr = "boş cavab"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = e.message ?: e.javaClass.simpleName
                if (e is ProviderException && e.httpCode in setOf(401, 403)) break
            }
        }
        return "solve_math alınmadı ($lastErr). Sadə ifadə üçün calculate aləti ilə hesabla; cavabı təxmin etmə."
    }

    // ───────────────────────── code_assist ─────────────────────────
    private fun extFor(lang: String): String = when (lang.lowercase(Locale.ROOT)) {
        "python", "py", "python3" -> "py"
        "kotlin", "kt" -> "kt"
        "java" -> "java"
        "javascript", "js", "node" -> "js"
        "typescript", "ts" -> "ts"
        "c++", "cpp" -> "cpp"
        "c" -> "c"
        "c#", "csharp" -> "cs"
        "go", "golang" -> "go"
        "rust", "rs" -> "rs"
        "bash", "shell", "sh" -> "sh"
        "sql" -> "sql"
        "html" -> "html"
        "css" -> "css"
        else -> "txt"
    }

    /** Kod yazır; Python-u həqiqətən icra edib yoxlayır, digər dillərdə ikinci yoxlama (review) edir. */
    suspend fun codeAssist(a: JSONObject): String {
        val task = a.optString("task").trim()
        if (task.isEmpty()) return "Kod tapşırığı boşdur."
        val lang = a.optString("language").trim().ifBlank { "Python" }
        val isPy = extFor(lang) == "py"
        val models = listOf(settings.mathModel, settings.searchModel).distinct()
        val sys = if (isPy)
            "Sən təcrübəli proqramçısan. Kodu YAZ, sonra code execution ilə mütləq İCRA ET: nümunə girişlərlə test et, xəta varsa düzəlt və yenidən icra et. " +
                "Yekun cavabda: 1) tam işlək kod bir ```python bloku ilə, 2) icra/test nəticəsi (kod blokundan kənarda), 3) 1-2 cümləlik izah. Uydurma nəticə yazma."
        else
            "Sən təcrübəli proqramçısan. $lang dilində tam, işlək, təhlükəsiz kod yaz. Yekun cavabda tam kod bir ``` blokunda və 1-2 cümləlik izah olsun. " +
                "Kod icra edilmir, ona görə sintaksisi və məntiqi diqqətlə yoxla."

        var out = ""
        var lastErr = ""
        for (m in models) {
            try {
                val g = generate(task, false, sys, codeExec = isPy, model = m)
                if (g.text.isNotBlank()) { out = g.text; break }
                lastErr = "boş cavab"
            } catch (e: Exception) {
                lastErr = e.message ?: e.javaClass.simpleName
            }
        }
        if (out.isBlank()) return "Kod yaradıla bilmədi ($lastErr)."

        var reviewed = false
        if (!isPy) {
            try {
                val r = generate(
                    "Bu $lang kodunu yoxla: sintaksis, məntiq və kənar hallar. Səhv varsa düzəldilmiş TAM kodu eyni formatda ver; " +
                        "yoxdursa eynisini qaytar.\n\n$out",
                    false, "Sən ciddi kod rəyçisisən. Uydurma, yalnız real səhvləri düzəlt.", model = models.first(),
                )
                if (r.text.contains("```")) { out = r.text; reviewed = true }
            } catch (_: Exception) {}
        }

        val fence = Regex("```[A-Za-z0-9+#_-]*\\n([\\s\\S]*?)```").find(out)
        val codeOnly = fence?.groupValues?.get(1)?.trim().orEmpty()
        val dest = normDest((if (a.has("deliver_to")) a.optString("deliver_to") else "chat").ifBlank { "chat" })
        val args = JSONObject(a.toString()).put("destination", dest)
        if (dest == "file" && args.optString("file_path").isBlank()) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
            args.put("file_path", "kod_$stamp.${extFor(lang)}")
        }
        val payload = if (dest == "file" || dest == "clipboard") codeOnly.ifBlank { out } else out
        val status = deliverAnswer(args, payload.take(MAX_ANSWER_CHARS))
        val summary = out.replace(Regex("```[\\s\\S]*?```"), "[kod]").trim().take(700)
        val how = if (isPy) "Python-da həqiqətən icra edilib" else if (reviewed) "icra edilməyib, ikinci yoxlama aparılıb" else "icra edilməyib"
        return "$status ($how). Kodu səslə OXUMA.\nQısa nəticə: $summary"
    }

    // ───────────────────────── see_phone_screen ─────────────────────────
    suspend fun lookAtScreen(query: String): String {
        if (!ScreenControl.isEnabled) { ScreenControl.openSettings(ctx); return ScreenControl.NOT_ENABLED }
        val b64 = ScreenControl.screenshotB64()
            ?: return "Skrinşot alınmadı (Android 11+ lazımdır, çox tez-tez çəkilə bilməz və ya tətbiq ekran çəkilişini bloklayır). read_screen sına."
        val q = query.ifBlank { "Ekranda nə var? Əsas düymələri və mətnləri qısa təsvir et." }
        return try {
            val g = generate(
                q, false,
                "Sən telefon ekranı təhlilçisisən. Skrinşotda görünənləri dəqiq və qısa təsvir et; düymə/sahələrin təxmini yerini (yuxarı/aşağı/sol/sağ) de. Uydurma.",
                b64,
            )
            g.text.ifBlank { "Gemini boş cavab qaytardı." }
        } catch (e: Exception) {
            "Ekran təhlil olunmadı: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ───────────────────────── ask_gemini ─────────────────────────
    suspend fun askGemini(a: JSONObject): String {
        val question = a.optString("question").trim()
        if (question.isEmpty()) return "Gemini üçün sual boşdur."
        val useSearch = a.optBoolean("use_search", false)
        val reasoning = a.optBoolean("reasoning", false)
        val model = if (reasoning) REASONING_MODEL else null
        val sys = "Sualın dilində dəqiq və qısa cavab ver. Uydurma; bilmirsənsə bunu de."
        suspend fun request(search: Boolean): Gen = try {
            generate(question, search, sys, model = model, reasoning = reasoning)
        } catch (e: ProviderException) {
            if (!reasoning || e.httpCode !in setOf(404, 429, 502, 503, 504)) throw e
            generate(question, search, sys)
        }
        var searched = useSearch
        val g = try {
            request(useSearch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Axtarış grounding-i bəzi açarlarda (pulsuz səviyyə) bağlıdır → axtarışsız yenidən cəhd
            if (!useSearch) return "Gemini cavab verə bilmədi: ${e.message ?: e.javaClass.simpleName}"
            try {
                searched = false
                request(false)
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                return "Gemini cavab verə bilmədi: ${e2.message ?: e2.javaClass.simpleName}"
            }
        }
        if (g.text.isBlank()) return "Gemini boş cavab qaytardı."
        val full = g.text.take(MAX_ANSWER_CHARS) + if (searched) formatSources(g.sources) else ""
        val dest = (if (a.has("deliver_to")) a.optString("deliver_to") else "chat").trim().lowercase(Locale.ROOT)
        if (dest.isEmpty() || dest in setOf("model", "none", "yox", "yoxdur")) return full
        val args = JSONObject(a.toString()).put("destination", dest)
        val status = deliverAnswer(args, full)
        return "$status\n\n$full"
    }
}
