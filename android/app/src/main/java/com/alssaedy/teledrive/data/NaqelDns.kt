package com.alssaedy.teledrive.data

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Lightweight zero-dependency DNS-over-HTTPS (DoH over port 443) resolver
 * with in-memory TTL cache and automatic fallback to system DNS.
 * Works reliably on networks that block/throttle port 853 (DoT) or stall port 53.
 */
object NaqelDns : Dns {
    private const val CACHE_TTL_MS = 10 * 60 * 1000L

    private val cache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true // IPv6
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.trim().lowercase()
        if (host.isEmpty() || host == "localhost" || isIpLiteral(host)) {
            return Dns.SYSTEM.lookup(hostname)
        }

        val now = System.currentTimeMillis()
        cache[host]?.let { (ts, addrs) ->
            if (now - ts < CACHE_TTL_MS && addrs.isNotEmpty()) {
                return addrs
            }
        }

        val dohResult = resolveViaDoh("https://8.8.8.8/resolve", host)
            ?: resolveViaDoh("https://1.1.1.1/dns-query", host)

        if (!dohResult.isNullOrEmpty()) {
            cache[host] = now to dohResult
            return dohResult
        }

        return Dns.SYSTEM.lookup(hostname)
    }

    private fun resolveViaDoh(endpoint: String, host: String): List<InetAddress>? {
        return runCatching {
            val url = "$endpoint?name=${URLEncoder.encode(host, "UTF-8")}&type=A"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .get()
                .build()
            dohClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@runCatching null
                val json = JSONObject(body)
                val answers = json.optJSONArray("Answer") ?: return@runCatching null
                val ips = ArrayList<InetAddress>()
                for (i in 0 until answers.length()) {
                    val item = answers.optJSONObject(i) ?: continue
                    // Type 1 = A (IPv4)
                    if (item.optInt("type") == 1) {
                        val ip = item.optString("data").trim()
                        if (isIpLiteral(ip)) {
                            runCatching { InetAddress.getByName(ip) }.getOrNull()?.let { ips.add(it) }
                        }
                    }
                }
                ips.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }
}
