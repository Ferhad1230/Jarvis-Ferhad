package com.jarvis.android.core

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import java.net.Inet4Address
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Kompüterin IP-si dəyişəndə (router yenidən başlayanda və s.) JARVIS.exe-ni eyni Wi-Fi-da avtomatik tapır:
 * telefonun /24 şəbəkəsində 8765 portunda GET /mode cavab verən ilk cihaz.
 */
object PcDiscovery {
    private val client by lazy {
        Http.client.newBuilder()
            .connectTimeout(600, TimeUnit.MILLISECONDS)
            .readTimeout(900, TimeUnit.MILLISECONDS)
            .callTimeout(1500, TimeUnit.MILLISECONDS)
            .build()
    }

    private fun localIpv4(ctx: Context): String? {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
            lp.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }?.hostAddress
        } catch (_: Exception) { null }
    }

    private suspend fun probe(host: String, port: Int): Boolean = suspendCancellableCoroutine { cont ->
        val req = Request.Builder().url("http://$host:$port/mode").build()
        val call = client.newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        try {
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (cont.isActive) cont.resume(false)
                }
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    response.use { if (cont.isActive) cont.resume(it.isSuccessful) }
                }
            })
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(false)
        }
    }

    /** Tapılan IP (və ya null). own = telefonun öz IP-si (atlanır). */
    suspend fun find(ctx: Context, port: Int = 8765): String? {
        val own = localIpv4(ctx) ?: return null
        val prefix = own.substringBeforeLast('.')
        return coroutineScope {
            // Keep the LAN probe bounded and return on the first hit. Canceling the scope
            // also cancels in-flight OkHttp calls, instead of waiting for every host timeout.
            val limit = Semaphore(32)
            val results = Channel<String>(Channel.UNLIMITED)
            repeat(254) { i ->
                val h = "$prefix.${i + 1}"
                launch(Dispatchers.IO) {
                    limit.withPermit {
                        results.send(if (h != own && probe(h, port)) h else "")
                    }
                }
            }
            repeat(254) {
                val host = results.receive()
                if (host.isNotEmpty()) return@coroutineScope host
            }
            null
        }
    }
}
