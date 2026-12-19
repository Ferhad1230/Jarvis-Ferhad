package com.jarvis.android.core

import android.content.Context
import org.json.JSONObject
import java.io.File

/** memory_manager.py-nin sadə portu: {kateqoriya: {açar: {value, updated}}} formatında JSON fayl. */
class MemoryStore(ctx: Context) {
    private val file = File(ctx.filesDir, "memory.json")
    private val lock = Any()
    private val whitespace = Regex("\\s+")
    @Volatile private var cachedRaw: String? = null
    @Volatile private var cachedStamp = Long.MIN_VALUE
    @Volatile private var cachedLength = -1L
    @Volatile private var cachedPrompt: String? = null
    @Volatile private var cachedPromptStamp = Long.MIN_VALUE
    @Volatile private var cachedPromptLength = -1L

    private fun load(): JSONObject = synchronized(lock) {
        val stamp = file.lastModified()
        val length = file.length()
        val raw = cachedRaw?.takeIf { stamp == cachedStamp && length == cachedLength }
            ?: try { file.readText().also { cachedRaw = it; cachedStamp = stamp; cachedLength = length } }
            catch (e: Exception) { "{}" }
        try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
    }

    private fun save(o: JSONObject) = synchronized(lock) {
        try {
            file.writeText(o.toString(2))
            cachedRaw = o.toString()
            cachedStamp = file.lastModified()
            cachedLength = file.length()
            cachedPrompt = null
        } catch (_: Exception) {}
    }

    fun update(category: String, key: String, value: String, extra: Map<String, Any> = emptyMap()) {
        val root = load()
        val cat = root.optJSONObject(category) ?: JSONObject().also { root.put(category, it) }
        val entry = JSONObject().put("value", value).put("updated", System.currentTimeMillis())
        for ((k, v) in extra) entry.put(k, v)
        cat.put(key, entry)
        save(root)
    }

    fun get(category: String): JSONObject = load().optJSONObject(category) ?: JSONObject()

    fun delete(category: String, key: String, matchText: String): String {
        val root = load()
        if (category.isNotBlank() && key.isNotBlank()) {
            val cat = root.optJSONObject(category)
            if (cat != null && cat.has(key)) {
                cat.remove(key)
                save(root)
                return "Yaddaşdan silindi: $category/$key"
            }
        }
        val words = matchText.lowercase().split(whitespace).filter { it.length > 1 }
        if (words.isEmpty()) return "Silinəcək qeyd tapılmadı."
        var removed = 0
        val cats = root.keys().asSequence().toList()
        for (c in cats) {
            val cat = root.optJSONObject(c) ?: continue
            for (k in cat.keys().asSequence().toList()) {
                val v = cat.optJSONObject(k)?.optString("value").orEmpty()
                val hay = "$k $v".lowercase()
                if (words.all { hay.contains(it) }) {
                    cat.remove(k)
                    removed++
                }
            }
        }
        if (removed > 0) save(root)
        return if (removed > 0) "$removed qeyd yaddaşdan silindi." else "Uyğun qeyd tapılmadı."
    }

    fun forPrompt(): String {
        cachedPrompt?.let { if (file.lastModified() == cachedPromptStamp && file.length() == cachedPromptLength) return it }
        return synchronized(lock) {
            cachedPrompt?.let {
                if (file.lastModified() == cachedPromptStamp && file.length() == cachedPromptLength) return@synchronized it
            }
            val root = load()
            val sb = StringBuilder()
            for (c in root.keys().asSequence().toList()) {
                if (c == "whatsapp_contacts") continue
                val cat = root.optJSONObject(c) ?: continue
                for (k in cat.keys().asSequence().toList()) {
                    val v = cat.optJSONObject(k)?.optString("value").orEmpty()
                    if (v.isNotBlank()) sb.append("- $c / $k: $v\n")
                }
            }
            (if (sb.isEmpty()) "" else "[KULLANICI HAKKINDA BİLGİLER]\n$sb").also {
                cachedPrompt = it
                cachedPromptStamp = file.lastModified()
                cachedPromptLength = file.length()
            }
        }
    }
}
