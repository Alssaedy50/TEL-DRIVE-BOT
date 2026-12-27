package com.alssaedy.teledrive.data

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * High-speed parallel DNS-over-HTTPS (DoH over port 443) resolver.
 * Races Google DoH (8.8.8.8) and Cloudflare DoH (1.1.1.1) simultaneously
 * so the fastest answer wins in milliseconds with zero sequential stall.
 */
object NaqelDns : Dns {
    private const val CACHE_TTL_MS = 15 * 60 * 1000L

    private val cache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

    private val raceExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "naqel-doh").apply { isDaemon = true }
    }

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4000, TimeUnit.MILLISECONDS)
            .readTimeout(4000, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun invalidate(hostname: String) {
        val host = hostname.trim().lowercase()
        if (host.isNotEmpty()) cache.remove(host)
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true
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

        val raced = raceDohEndpoints(host)
        if (!raced.isNullOrEmpty()) {
            cache[host] = now to raced
            return raced
        }

        return Dns.SYSTEM.lookup(hostname)
    }

    private fun raceDohEndpoints(host: String): List<InetAddress>? {
        val endpoints = listOf(
            "https://8.8.8.8/resolve",
            "https://1.1.1.1/dns-query",
            "https://dns.google/resolve",
            "https://9.9.9.9:5053/dns-query"
        )
        val winner = AtomicReference<List<InetAddress>?>(null)
        val doneLatch = CountDownLatch(1)
        val allFinished = CountDownLatch(endpoints.size)

        for (ep in endpoints) {
            raceExecutor.execute {
                try {
                    val res = resolveViaDoh(ep, host)
                    if (!res.isNullOrEmpty()) {
                        if (winner.compareAndSet(null, res)) {
                            doneLatch.countDown()
                        }
                    }
                } finally {
                    allFinished.countDown()
                    if (allFinished.count == 0L) {
                        doneLatch.countDown()
                    }
                }
            }
        }

        runCatching { doneLatch.await(4500, TimeUnit.MILLISECONDS) }
        return winner.get()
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
