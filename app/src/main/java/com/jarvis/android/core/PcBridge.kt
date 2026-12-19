package com.jarvis.android.core

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Masaüstü JARVIS.exe ilə körpü.
 *
 * Bağlantı ünvanı JARVIS-in öz verdiyi cüt ola bilər:
 *   https://xxxx.trycloudflare.com/?t=<token>      → wss://xxxx.trycloudflare.com/ws/remote?token=<token>
 *   https://192.168.1.5:8766/?t=<token>            → ws://192.168.1.5:8765/ws/remote?token=<token>
 *   http://192.168.1.5:8765/?t=<token>             → ws://192.168.1.5:8765/ws/remote?token=<token>
 * (LAN-da 8766 öz-imzalı HTTPS-dir; Android üçün eyni serverin düz 8765 portu istifadə olunur.)
 */
data class PcEndpoint(val wsBase: String, val token: String, val display: String, val alts: List<String> = emptyList(),
                      val v4: Boolean = false, val key: String = "", val lan: Boolean = false)

object PairingParser {
    private val PRIVATE_HOST = Regex("^(10\\.|127\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.|localhost$)")

    private val URL_RE = Regex("(?i)\\b(?:https?|wss?)://[^\\s\"'<>]+")
    private val HOSTPORT_RE = Regex("\\b(?:\\d{1,3}(?:\\.\\d{1,3}){3}|[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+)(?::\\d{2,5})?(?:/[^\\s\"'<>]*)?")

    /** QR/yapışdırılan mətndən (URL, JSON, əlavə mətn, ws://, #t=) ünvanı və tokeni çıxarır. */
    fun extract(input: String): Pair<String, String>? {
        var text = input.trim().trim('\uFEFF')
        if (text.isEmpty()) return null
        var jsonToken = ""
        if (text.startsWith("{")) {
            try {
                val o = JSONObject(text)
                jsonToken = listOf("token", "t", "key").map { o.optString(it) }.firstOrNull { it.isNotBlank() } ?: ""
                text = listOf("url", "address", "addr", "host", "link").map { o.optString(it) }.firstOrNull { it.isNotBlank() } ?: return null
            } catch (_: Exception) {}
        }
        val m = URL_RE.find(text)?.value ?: HOSTPORT_RE.find(text)?.value ?: return null
        var u = m.trimEnd('.', ',', ';', ')')
        u = u.replaceFirst(Regex("(?i)^wss://"), "https://").replaceFirst(Regex("(?i)^ws://"), "http://")
        if (!u.contains("://")) u = "http://$u"
        // #t=... və ya #token=... → sorğu parametrinə çevir
        if (u.contains('#')) {
            val frag = u.substringAfter('#'); u = u.substringBefore('#')
            if (!u.contains("t=") && !u.contains("token=")) u += (if (u.contains('?')) "&" else "?") + frag + "&v=4"
        }
        return u to jsonToken
    }

    fun parse(rawUrl: String, tokenOverride: String = ""): PcEndpoint? {
        val (raw, jsonTok) = extract(rawUrl) ?: return null
        val uri = try { Uri.parse(raw) } catch (e: Exception) { return null }
        val host = uri.host ?: return null
        val token = tokenOverride.trim().ifBlank {
            uri.getQueryParameter("t") ?: uri.getQueryParameter("token") ?: uri.getQueryParameter("key") ?: jsonTok
        }.trim()
        if (token.isBlank()) return null

        val isLan = PRIVATE_HOST.containsMatchIn(host) || host.endsWith(".local")
        val key = (uri.getQueryParameter("k") ?: "").trim()
        // JARVIS.exe (V4): öz /ws protokolu — QR-da #t=…&k=… olur
        val v4 = key.isNotEmpty() || uri.getQueryParameter("v") == "4" || rawUrl.contains("#t=") || rawUrl.contains("#token=")
        if (v4) {
            val port = if (uri.port == -1) (if (isLan) ":8765" else "") else ":${uri.port}"
            return PcEndpoint("wss://$host$port", token, host, emptyList(), true, key, isLan)
        }
        val wsBase: String
        if (isLan) {
            val port = when (val p = uri.port) {
                -1, 8766 -> 8765
                else -> p
            }
            wsBase = "ws://$host:$port"
            // Başqa JARVIS/instans eyni portu tutubsa: bilinən ehtiyat portlar (remote_standalone.py 8790+ istifadə edir)
            val alts = (listOf(8765) + (8790..8799) + listOf(8767, 8768, 8000, 8080))
                .filter { it != port }.map { "ws://$host:$it" }
            return PcEndpoint(wsBase, token, host, alts)
        } else {
            val secure = uri.scheme != "http"
            val port = if (uri.port == -1) "" else ":${uri.port}"
            wsBase = (if (secure) "wss://" else "ws://") + host + port
        }
        return PcEndpoint(wsBase, token, host)
    }
}

/** Android alət adı → JARVIS.exe (V4) reyestrindəki ad (fərqli olanlar). */
private val V4_NAMES = mapOf("control_media" to "media_control")

class PcBridge(private val settings: Settings, private val debug: (String, String) -> Unit) {
    enum class Status { OFF, CONNECTING, ONLINE, AUTH_FAILED, ERROR }
    data class State(
        val status: Status = Status.OFF,
        val agent: Boolean = false,
        val host: String = "",
        val detail: String = "",
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var wanted = false
    @Volatile private var generation = 0
    private var retry = 0
    @Volatile private var upSince = 0L
    private var reconnectJob: Job? = null
    @Volatile private var v4Active = false
    @Volatile var pcToolNames: Set<String> = emptySet()
        private set
    private var candIdx = 0          // hazırkı namizəd (0 = istifadəçinin verdiyi ünvan)
    private var lastGood: String? = null

    /** PC bağlıdır VƏ masaüstündəki ajan (agent.py) işləyir. */
    val isReady: Boolean get() = _state.value.status == Status.ONLINE && _state.value.agent
    val isConnected: Boolean get() = _state.value.status == Status.ONLINE

    fun connect() {
        wanted = true
        retry = 0
        open()
    }

    fun disconnect() {
        wanted = false
        reconnectJob?.cancel()
        generation++
        try { ws?.close(1000, "bye") } catch (_: Exception) {}
        ws = null
        failAll("Bağlantı kəsildi.")
        _state.value = State(Status.OFF)
    }

    private fun open() {
        val ep = PairingParser.parse(settings.pcUrl, settings.pcToken)
        if (ep == null) {
            _state.value = State(Status.ERROR, detail = "Ünvan və ya token yoxdur / yanlışdır.")
            wanted = false
            return
        }
        val gen = ++generation
        try { ws?.cancel() } catch (_: Exception) {}
        _state.value = State(Status.CONNECTING, host = ep.display)
        v4Active = ep.v4
        if (ep.v4) { openV4(ep, gen); return }
        // Sıra: son işləyən → verilən ünvan → ehtiyat portlar
        val cands = (listOfNotNull(lastGood) + ep.wsBase + ep.alts).distinct()
        if (candIdx >= cands.size) candIdx = 0
        val base = cands[candIdx]
        val url = base + "/ws/remote?token=" + URLEncoder.encode(ep.token, "UTF-8")
        debug("INFO", "PC körpüsü qoşulur: $base (${candIdx + 1}/${cands.size})")

        ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != generation) return
                retry = 0
                lastGood = base
                candIdx = 0
                _state.value = State(Status.ONLINE, agent = false, host = ep.display)
                webSocket.send(JSONObject().put("type", "hello").put("client", "android").put("proto", 1).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != generation) return
                val o = try { JSONObject(text) } catch (e: Exception) { return }
                when (o.optString("type")) {
                    "hello" -> _state.value = _state.value.copy(
                        agent = o.optBoolean("agent", false),
                        host = o.optString("host", ep.display).ifBlank { ep.display },
                    )
                    "agent_status" -> _state.value = _state.value.copy(agent = o.optBoolean("connected", false))
                    "tool_result" -> pending.remove(o.optString("id"))?.complete(o.optString("result"))
                    "error" -> debug("ERROR", "PC: ${o.optString("text")}")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != generation) return
                failAll("PC bağlantısı kəsildi.")
                if (code == 4401 && candIdx + 1 < cands.size) {
                    candIdx++            // bu port başqa JARVIS-dir (token uyğun deyil) — digərlərini yoxla
                    scope.launch { delay(150); if (wanted) open() }
                } else if (code == 4401) {
                    candIdx = 0
                    wanted = false
                    _state.value = State(Status.AUTH_FAILED, detail = "Token yanlışdır (4401).")
                } else if (code == 4403) {
                    wanted = false
                    _state.value = State(Status.ERROR, detail = "Server bu rejimi rədd etdi (4403).")
                } else scheduleReconnect("Bağlantı bağlandı ($code)")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != generation) return
                failAll("PC bağlantısı kəsildi.")
                val code = response?.code
                // Bu port cavab vermədi / başqa proqramdır → dərhal növbəti portu yoxla
                if (candIdx + 1 < cands.size && wanted) {
                    candIdx++
                    scope.launch { delay(150); if (wanted) open() }
                    return
                }
                candIdx = 0
                val hint = when (code) {
                    401, 403, 404 -> "Server /ws/remote tanımır — PC tərəfində remote_gateway.py yamasını tətbiq et ($code)."
                    else -> t.message ?: "Şəbəkə xətası"
                }
                scheduleReconnect(hint)
            }
        })
    }

    // ───────── JARVIS.exe (V4) körpüsü: wss://host:port/ws, role=app ─────────
    private fun sha256Hex(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** X.509 SubjectPublicKeyInfo → PKCS#1 RSAPublicKey (JARVIS parmaq izi bunun SHA-256-sıdır). */
    private fun spkiToPkcs1(spki: ByteArray): ByteArray {
        var i = 0
        fun len(): Int {
            val l = spki[i++].toInt() and 0xff
            if (l < 0x80) return l
            var v = 0
            repeat(l and 0x7f) { v = (v shl 8) or (spki[i++].toInt() and 0xff) }
            return v
        }
        require(spki[i++].toInt() == 0x30); len()
        require(spki[i++].toInt() == 0x30); val al = len(); i += al
        require(spki[i++].toInt() == 0x03); val bl = len(); i += 1
        return spki.copyOfRange(i, i + bl - 1)
    }

    private fun v4Client(ep: PcEndpoint): OkHttpClient {
        if (!ep.lan) return client   // tunel (trycloudflare) — normal sertifikat
        val tm = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {
                if (ep.key.isBlank()) { debug("WARN", "QR-da parmaq izi (k=) yoxdur — sertifikat yoxlanmır"); return }
                val h = sha256Hex(spkiToPkcs1(chain[0].publicKey.encoded))
                if (!h.equals(ep.key, ignoreCase = true)) throw java.security.cert.CertificateException("Sertifikat parmaq izi uyğun deyil")
            }
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
        }
        val ctx = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf<javax.net.ssl.TrustManager>(tm), null) }
        return client.newBuilder().sslSocketFactory(ctx.socketFactory, tm).hostnameVerifier { _, _ -> true }.build()
    }

    private fun openV4(ep: PcEndpoint, gen: Int) {
        debug("INFO", "JARVIS.exe körpüsü qoşulur: ${ep.wsBase}/ws")
        ws = v4Client(ep).newWebSocket(Request.Builder().url(ep.wsBase + "/ws").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != generation) return
                _state.value = State(Status.ONLINE, agent = false, host = ep.display)
                webSocket.send(JSONObject().put("type", "hello").put("token", ep.token).put("role", "app")
                    .put("device", android.os.Build.MODEL ?: "Android").toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != generation) return
                val o = try { JSONObject(text) } catch (e: Exception) { return }
                when (o.optString("type")) {
                    "welcome" -> {
                        val names = mutableSetOf<String>()
                        val arr = o.optJSONArray("tools")
                        if (arr != null) for (i in 0 until arr.length()) {
                            val t = arr.optJSONObject(i) ?: continue
                            val decls = t.optJSONArray("function_declarations") ?: t.optJSONArray("functionDeclarations")
                            if (decls != null) for (j in 0 until decls.length()) decls.optJSONObject(j)?.optString("name")?.let { names += it }
                            else t.optString("name").takeIf { it.isNotBlank() }?.let { names += it }
                        }
                        pcToolNames = names
                        // Yerli siyahıda olmayan PC alətlərini modelə göstər (find_files, read_file, qeydlər, taymer…)
                        val local = ToolDefs.all.map { it.name }.toSet() + V4_NAMES.values
                        val extras = mutableListOf<ToolDef>()
                        if (arr != null) for (i in 0 until arr.length()) {
                            val t = arr.optJSONObject(i) ?: continue
                            val decls = t.optJSONArray("function_declarations") ?: t.optJSONArray("functionDeclarations")
                            val list = if (decls != null) (0 until decls.length()).mapNotNull { decls.optJSONObject(it) } else listOf(t)
                            for (dj in list) ToolDefs.fromDeclaration(dj)?.let { if (it.name !in local) extras += it }
                        }
                        ToolDefs.extra = extras
                        upSince = System.currentTimeMillis()
                        debug("INFO", "JARVIS.exe alətləri (${names.size}): ${names.sorted().joinToString(", ")}")
                        _state.value = _state.value.copy(agent = true, host = o.optString("mac", ep.display).ifBlank { ep.display })
                    }
                    "result" -> {
                        var r = o.optString("result")
                        if (!o.optBoolean("ok", true) && r.isBlank()) r = "PC alət xətası."
                        pending.remove(o.optString("id"))?.complete(r)
                    }
                    "denied" -> debug("ERROR", "PC: ${o.optString("text").ifBlank { o.optString("reason") }}")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != generation) return
                failAll("PC bağlantısı kəsildi.")
                debug("WARN", "PC bağlantısı bağlandı: kod=$code səbəb='$reason'")
                if (upSince > 0 && System.currentTimeMillis() - upSince > 15_000) retry = 0   // sabit işləmişdi
                upSince = 0
                when (code) {
                    4001 -> { wanted = false; _state.value = State(Status.AUTH_FAILED, detail = "Giriş kodu yanlışdır — PC-dəki QR-ı yenidən oxut (4001).") }
                    4003 -> { wanted = false; _state.value = State(Status.ERROR, detail = "Çox yanlış cəhd — bir neçə dəqiqə gözlə, sonra QR-ı yenidən oxut.") }
                    else -> scheduleReconnect("Bağlantı bağlandı ($code${if (reason.isNotBlank()) " $reason" else ""})")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != generation) return
                failAll("PC bağlantısı kəsildi.")
                debug("WARN", "PC bağlantı xətası: ${t.javaClass.simpleName}: ${t.message}")
                upSince = 0
                val hint = when {
                    t is javax.net.ssl.SSLException || t.cause is java.security.cert.CertificateException ->
                        "TLS xətası: ${t.message} — QR-ı yenidən oxut (parmaq izi dəyişib?)"
                    else -> (t.message ?: "Şəbəkə xətası") + " — telefon və PC eyni Wi-Fi-dadır? Windows Firewall JARVIS-ə icazə verir?"
                }
                scheduleReconnect(hint)
            }
        })
    }

    private fun scheduleReconnect(detail: String) {
        if (!wanted) {
            _state.value = State(Status.OFF, detail = detail)
            return
        }
        retry++
        val wait = minOf(2000.0 * Math.pow(1.6, (retry - 1).toDouble()), 15000.0).toLong()
        _state.value = State(Status.ERROR, host = _state.value.host, detail = "$detail — ${wait / 1000}s sonra təkrar")
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(wait)
            if (wanted) open()
        }
    }

    private fun failAll(msg: String) {
        if (v4Active) ToolDefs.extra = emptyList()
        for ((_, d) in pending) if (!d.isCompleted) d.complete(msg)
        pending.clear()
    }

    /** Alət çağırışını PC ajanına göndərir. agent.py-dakı execute_tool ilə eyni ad/arqumentlər. */
    suspend fun call(name: String, args: JSONObject, timeoutMs: Long = 65_000): String {
        if (!isConnected) return "Bilgisayar bağlı değil — PC körpüsünə qoşul (Tənzimləmələr → PC)."
        if (!_state.value.agent) {
            return "Bilgisayara qoşuldum ama JARVIS ajanı (agent.py) işləmir. PC-də JARVIS telefon rejimini başlat."
        }
        val id = UUID.randomUUID().toString().replace("-", "")
        val d = CompletableDeferred<String>()
        pending[id] = d
        val payload = JSONObject().put("type", if (v4Active) "call" else "tool_call").put("id", id).put("name", if (v4Active) (V4_NAMES[name] ?: name) else name).put("args", args)
        val sent = ws?.send(payload.toString()) ?: false
        if (!sent) {
            pending.remove(id)
            return "Komanda PC-yə göndərilə bilmədi (bağlantı yoxdur)."
        }
        return try {
            withTimeout(timeoutMs) { d.await() }
        } catch (e: TimeoutCancellationException) {
            "Araç zaman aşımına uğradı: $name"
        } finally {
            pending.remove(id)
        }
    }
}
