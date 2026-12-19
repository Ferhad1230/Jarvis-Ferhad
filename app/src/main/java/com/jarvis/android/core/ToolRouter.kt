package com.jarvis.android.core

import org.json.JSONObject

/**
 * Alət marşrutlaşdırıcısı: hər alət çağırışı ya telefonda (PhoneTools), ya da qoşulu masaüstü JARVIS-də (PcBridge) icra olunur.
 *  - PHONE_ONLY → həmişə telefon
 *  - PC_ONLY   → həmişə PC (bağlı deyilsə anlaşılan xəta)
 *  - DUAL      → `target` arqumenti (phone|pc|auto) → yoxdursa Settings.defaultTarget → PC hazır deyilsə telefon
 * Təhlükəli əməliyyatlar ConfirmGate ilə təsdiqlənir; shell_run üçün Safety.classifyShell (PC tərəfdə təkrar yoxlanır).
 */
class ToolRouter(
    private val settings: Settings,
    private val phone: PhoneTools,
    private val pc: PcBridge,
    private val gate: ConfirmGate,
    private val screen: ScreenAgent,
    private val debug: (String, String) -> Unit,
) {
    enum class Dest { PHONE, PC }

    data class Routed(val dest: Dest?, val error: String? = null)

    fun route(def: ToolDef, explicit: String): Routed {
        val t = explicit.trim().lowercase()
        return when (def.route) {
            Route.PHONE_ONLY -> {
                if (t == "pc") Routed(null, "${def.name} yalnız telefonda işləyir.") else Routed(Dest.PHONE)
            }
            Route.PC_ONLY -> {
                if (pc.isReady) Routed(Dest.PC)
                else Routed(null, pcOfflineMessage(def.name))
            }
            Route.DUAL -> when (t) {
                "pc" -> if (pc.isReady) Routed(Dest.PC) else Routed(null, pcOfflineMessage(def.name))
                "phone" -> Routed(Dest.PHONE)
                else -> if (settings.defaultTarget == "pc") {
                    when {
                        pc.isReady -> Routed(Dest.PC)
                        pc.isConnected || pc.state.value.status == PcBridge.Status.CONNECTING ->
                            Routed(null, pcOfflineMessage(def.name))
                        else -> Routed(Dest.PHONE)
                    }
                } else Routed(Dest.PHONE)
            }
        }
    }

    private fun pcOfflineMessage(tool: String): String {
        val st = pc.state.value
        val why = when {
            st.status == PcBridge.Status.ONLINE && !st.agent -> "Kompüterə qoşulub, amma masaüstü JARVIS ajanı (agent) işləmir."
            st.status == PcBridge.Status.CONNECTING -> "Kompüterə qoşulur, bir az gözlə."
            st.status == PcBridge.Status.AUTH_FAILED -> "Token yanlışdır (kompüter qoşulmanı rədd etdi)."
            else -> "Kompüter bağlı deyil."
        }
        return "$tool kompüter tələb edir. $why Tənzimləmələrdən PC-ni qoş."
    }

    suspend fun execute(name: String, args: JSONObject): String {
        val def = ToolDefs.byName[name] ?: return "Bilinmeyen araç: $name"
        val explicit = args.optString("target", "")
        val clean = JSONObject(args.toString())
        clean.remove("target")

        val r = route(def, explicit)
        if (r.dest == null) return r.error ?: "Marşrut tapılmadı."
        val dest = r.dest

        // ── Təhlükəsizlik / təsdiq ──
        if (name == "shell_run") {
            val cmd = clean.optString("command")
            val v = Safety.classifyShell(cmd, settings.shellMode)
            when (v.verdict) {
                Safety.Verdict.BLOCK -> {
                    debug("WARN", "shell_run bloklandı: $cmd — ${v.reason}")
                    return "Komut güvenlik nedeniyle engellendi: ${v.reason}"
                }
                Safety.Verdict.CONFIRM -> {
                    val ok = gate.ask("Kompüterdə əmr icrası", "$cmd\n\nSəbəb: ${v.reason}", danger = true)
                    if (!ok) return "Komut kullanıcı tarafından onaylanmadı, çalıştırılmadı."
                }
                Safety.Verdict.ALLOW -> {}
            }
        }
        if (name == "delete_calendar_event" && settings.confirmRisky) {
            val where = if (dest == Dest.PC) "kompüter təqvimindən" else "telefon təqvimindən"
            val ok = gate.ask("Təqvim tədbirini sil", "'${clean.optString("title")}' $where silinsin?", danger = true)
            if (!ok) return "Silme işlemi kullanıcı tarafından onaylanmadı."
        }
        if (name == "send_whatsapp_message" && dest == Dest.PC && clean.optBoolean("send_now", false) && settings.confirmRisky) {
            val who = clean.optString("recipient_name").ifBlank { clean.optString("phone_number") }
            val ok = gate.ask("WhatsApp mesajı göndər (PC)", "$who: ${clean.optString("message")}", danger = false)
            if (!ok) return "Mesaj gönderimi kullanıcı tarafından onaylanmadı."
        }

        debug("TOOL", "$name → ${dest.name} ${clean}")
        val out = try {
            when (dest) {
                Dest.PHONE -> when (name) {
                    "phone_agent" -> screen.run(clean.optString("task"))
                    "read_screen" -> screen.describe(clean.optString("question"))
                    else -> phone.execute(name, clean)
                }
                Dest.PC -> pc.call(name, clean)
            }
        } catch (e: Exception) {
            "Hata (${dest.name}): ${e.message ?: e.javaClass.simpleName}"
        }
        debug("TOOL", "$name ← ${out.take(300)}")
        return out
    }
}
