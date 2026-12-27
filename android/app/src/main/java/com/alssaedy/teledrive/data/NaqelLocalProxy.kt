package com.alssaedy.teledrive.data

import android.util.Base64
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight loopback-only (127.0.0.1) HTTP/HTTPS CONNECT proxy for WebView ProxyController.
 * Supports:
 * 1) Direct Smart Bypass: DoH (port 443 via NaqelDns) + safe TCP ClientHello fragmentation.
 * 2) Optional Browser-Only Upstream HTTP Proxy (with optional Basic auth).
 * 3) Optional Browser-Only Upstream SOCKS5 Proxy (RFC 1928 with remote DNS ATYP=0x03 & optional auth).
 */
object NaqelLocalProxy {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var activePort: Int = -1
    @Volatile
    var tlsFragmentEnabled: Boolean = true

    // Upstream custom proxy configuration ("direct", "http", "socks5")
    @Volatile
    var upstreamMode: String = "direct"
    @Volatile
    var upstreamHost: String = ""
    @Volatile
    var upstreamPort: Int = 0
    @Volatile
    var upstreamUser: String = ""
    @Volatile
    var upstreamPass: String = ""

    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "naqel-local-proxy").apply { isDaemon = true }
    }

    fun configureUpstream(
        mode: String,
        host: String,
        port: Int,
        user: String = "",
        pass: String = ""
    ) {
        val cleanMode = mode.trim().lowercase()
        upstreamMode = if (cleanMode in setOf("http", "socks5") && host.isNotBlank() && port in 1..65535) {
            cleanMode
        } else {
            "direct"
        }
        upstreamHost = host.trim()
        upstreamPort = port
        upstreamUser = user.trim()
        upstreamPass = pass
    }

    @Synchronized
    fun ensureStarted(): Int {
        val current = serverSocket
        if (running.get() && current != null && !current.isClosed && activePort > 0) {
            return activePort
        }
        return runCatching {
            val loopback = InetAddress.getByName("127.0.0.1")
            val ss = ServerSocket(0, 64, loopback)
            serverSocket = ss
            activePort = ss.localPort
            running.set(true)
            executor.execute { acceptLoop(ss) }
            activePort
        }.getOrDefault(-1)
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        activePort = -1
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (_: IOException) {
                break
            }
            executor.execute { handleClient(client) }
        }
    }

    private fun handleClient(client: Socket) {
        var remote: Socket? = null
        try {
            client.soTimeout = 15_000
            client.tcpNoDelay = true
            client.keepAlive = true
            val clientIn = BufferedInputStream(client.getInputStream(), 16 * 1024)
            val clientOut = client.getOutputStream()

            val headerBytes = readHttpHeaderBlock(clientIn) ?: return
            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull()?.trim().orEmpty()
            if (requestLine.isBlank()) return

            val parts = requestLine.split(" ")
            if (parts.size < 3) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val version = parts[2]

            if (method == "CONNECT") {
                val (host, port) = parseHostPort(target, 443)
                if (host.isBlank()) return
                remote = openUpstreamTunnel(host, port)
                if (remote == null) {
                    clientOut.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
                    clientOut.flush()
                    return
                }
                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                clientOut.flush()
                // Clear read timeouts once the HTTPS tunnel is live so keep-alive HTTP/2 streams never drop while idle
                client.soTimeout = 0
                remote.soTimeout = 0

                val remoteIn = remote.getInputStream()
                val remoteOut = remote.getOutputStream()

                val downFuture = executor.submit {
                    pipeRaw(remoteIn, clientOut)
                }

                // Apply TLS fragmentation only on direct non-Google hosts (Google uses large PQ TLS 1.3 ClientHello and only needs DoH)
                val lowHost = host.lowercase()
                val isGoogleHost = lowHost == "google.com" || lowHost.endsWith(".google.com") ||
                    lowHost.endsWith(".googleapis.com") || lowHost.endsWith(".gstatic.com") ||
                    lowHost.endsWith(".googleusercontent.com") || lowHost.endsWith(".youtube.com") ||
                    lowHost.endsWith(".googlevideo.com") || lowHost.endsWith(".ytimg.com") ||
                    lowHost.endsWith(".gvt1.com") || lowHost == "flow.google" || lowHost.endsWith(".flow.google")
                val shouldFragment = upstreamMode == "direct" && tlsFragmentEnabled && !isGoogleHost
                pipeClientToRemote(clientIn, remoteOut, shouldFragment)

                runCatching { remote.shutdownOutput() }
                runCatching { downFuture.get() }
            } else {
                val uri = runCatching { URI(target) }.getOrNull()
                val hostHeader = lines.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim().orEmpty()
                val host = uri?.host?.takeIf { it.isNotBlank() }
                    ?: parseHostPort(hostHeader, 80).first
                val port = when {
                    uri != null && uri.port > 0 -> uri.port
                    hostHeader.contains(':') -> parseHostPort(hostHeader, 80).second
                    else -> 80
                }
                if (host.isBlank()) return

                remote = openUpstreamTunnel(host, port)
                if (remote == null) {
                    clientOut.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
                    clientOut.flush()
                    return
                }

                val relPath = buildString {
                    val p = uri?.rawPath.orEmpty()
                    append(if (p.isBlank()) "/" else p)
                    val q = uri?.rawQuery
                    if (!q.isNullOrBlank()) append("?").append(q)
                }
                val rewritten = StringBuilder()
                rewritten.append("$method $relPath $version\r\n")
                for (i in 1 until lines.size) {
                    val ln = lines[i]
                    if (ln.isEmpty()) break
                    if (ln.startsWith("Proxy-Connection:", ignoreCase = true)) continue
                    rewritten.append(ln).append("\r\n")
                }
                rewritten.append("\r\n")

                client.soTimeout = 0
                remote.soTimeout = 0
                val remoteOut = remote.getOutputStream()
                val remoteIn = remote.getInputStream()
                remoteOut.write(rewritten.toString().toByteArray(Charsets.ISO_8859_1))
                remoteOut.flush()

                val downFuture = executor.submit {
                    pipeRaw(remoteIn, clientOut)
                }
                pipeRaw(clientIn, remoteOut)
                runCatching { remote.shutdownOutput() }
                runCatching { downFuture.get() }
            }
        } catch (_: Exception) {
            // Connection closed or reset cleanly
        } finally {
            runCatching { remote?.close() }
            runCatching { client.close() }
        }
    }

    private fun openUpstreamTunnel(targetHost: String, targetPort: Int): Socket? {
        return when (upstreamMode) {
            "http" -> connectViaUpstreamHttpProxy(targetHost, targetPort)
            "socks5" -> connectViaUpstreamSocks5(targetHost, targetPort)
            else -> connectViaDoh(targetHost, targetPort)
        }
    }

    private fun connectViaUpstreamHttpProxy(targetHost: String, targetPort: Int): Socket? {
        val sock = connectViaDoh(upstreamHost, upstreamPort) ?: return null
        return try {
            val out = sock.getOutputStream()
            val inp = BufferedInputStream(sock.getInputStream(), 4096)
            val sb = StringBuilder()
            sb.append("CONNECT $targetHost:$targetPort HTTP/1.1\r\n")
            sb.append("Host: $targetHost:$targetPort\r\n")
            if (upstreamUser.isNotBlank()) {
                val creds = Base64.encodeToString("$upstreamUser:$upstreamPass".toByteArray(), Base64.NO_WRAP)
                sb.append("Proxy-Authorization: Basic $creds\r\n")
            }
            sb.append("\r\n")
            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val respBytes = readHttpHeaderBlock(inp) ?: throw IOException("EMPTY_PROXY_RESP")
            val firstLine = String(respBytes, Charsets.ISO_8859_1).lineSequence().firstOrNull().orEmpty()
            if (!firstLine.contains(" 200 ")) throw IOException("PROXY_REJECTED: $firstLine")
            sock
        } catch (_: Exception) {
            runCatching { sock.close() }
            null
        }
    }

    private fun connectViaUpstreamSocks5(targetHost: String, targetPort: Int): Socket? {
        val sock = connectViaDoh(upstreamHost, upstreamPort) ?: return null
        return try {
            val out = sock.getOutputStream()
            val inp = sock.getInputStream()
            val hasAuth = upstreamUser.isNotBlank()

            // 1. Greeting
            if (hasAuth) {
                out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
            } else {
                out.write(byteArrayOf(0x05, 0x01, 0x00))
            }
            out.flush()

            val greetResp = ByteArray(2)
            readFully(inp, greetResp, 2)
            if (greetResp[0] != 0x05.toByte()) throw IOException("SOCKS5_VER")
            val method = greetResp[1].toInt() and 0xFF
            if (method == 0xFF) throw IOException("SOCKS5_NO_ACCEPTABLE_AUTH")

            // 2. Optional RFC 1929 Username/Password Auth
            if (method == 0x02) {
                val uBytes = upstreamUser.toByteArray(Charsets.UTF_8)
                val pBytes = upstreamPass.toByteArray(Charsets.UTF_8)
                val authBuf = ByteArray(3 + uBytes.size + pBytes.size)
                authBuf[0] = 0x01
                authBuf[1] = uBytes.size.toByte()
                System.arraycopy(uBytes, 0, authBuf, 2, uBytes.size)
                authBuf[2 + uBytes.size] = pBytes.size.toByte()
                System.arraycopy(pBytes, 0, authBuf, 3 + uBytes.size, pBytes.size)
                out.write(authBuf)
                out.flush()

                val authResp = ByteArray(2)
                readFully(inp, authResp, 2)
                if (authResp[1] != 0x00.toByte()) throw IOException("SOCKS5_AUTH_FAIL")
            }

            // 3. CONNECT request with ATYP=0x03 (remote DNS resolution on SOCKS5 server)
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            val reqBuf = ByteArray(7 + hostBytes.size)
            reqBuf[0] = 0x05 // VER
            reqBuf[1] = 0x01 // CMD = CONNECT
            reqBuf[2] = 0x00 // RSV
            reqBuf[3] = 0x03 // ATYP = DOMAINNAME
            reqBuf[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, reqBuf, 5, hostBytes.size)
            reqBuf[5 + hostBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
            reqBuf[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            out.write(reqBuf)
            out.flush()

            // 4. Read CONNECT reply
            val head = ByteArray(4)
            readFully(inp, head, 4)
            if (head[0] != 0x05.toByte() || head[1] != 0x00.toByte()) throw IOException("SOCKS5_CONNECT_FAIL")
            val addrLen = when (head[3].toInt() and 0xFF) {
                0x01 -> 4 // IPv4
                0x04 -> 16 // IPv6
                0x03 -> inp.read().coerceAtLeast(0) // Domain length
                else -> throw IOException("SOCKS5_BAD_ATYP")
            }
            val discard = ByteArray(addrLen + 2)
            readFully(inp, discard, discard.size)
            sock
        } catch (_: Exception) {
            runCatching { sock.close() }
            null
        }
    }

    private fun readFully(inp: InputStream, buf: ByteArray, len: Int) {
        var offset = 0
        while (offset < len) {
            val r = inp.read(buf, offset, len - offset)
            if (r <= 0) throw IOException("EOF")
            offset += r
        }
    }

    private fun connectViaDoh(host: String, port: Int): Socket? {
        val addresses = runCatching { NaqelDns.lookup(host) }.getOrNull().orEmpty()
        var failedAny = false
        for (addr in addresses.take(4)) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.keepAlive = true
                s.soTimeout = 15_000
                s.connect(InetSocketAddress(addr, port), 4_500)
                return s
            } catch (_: Exception) {
                failedAny = true
                runCatching { s.close() }
            }
        }
        if (failedAny) {
            NaqelDns.invalidate(host)
        }
        // Last-resort fallback to system DNS if DoH IPs timed out
        val sysAddrs = runCatching { InetAddress.getAllByName(host).toList() }.getOrNull().orEmpty()
        for (addr in sysAddrs.take(2)) {
            if (addresses.contains(addr)) continue
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.keepAlive = true
                s.soTimeout = 15_000
                s.connect(InetSocketAddress(addr, port), 4_500)
                return s
            } catch (_: Exception) {
                runCatching { s.close() }
            }
        }
        return null
    }

    private fun pipeClientToRemote(input: InputStream, output: OutputStream, fragmentTls: Boolean) {
        val buf = ByteArray(16 * 1024)
        var firstChunk = true
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                if (firstChunk && fragmentTls && n >= 20 && buf[0] == 0x16.toByte()) {
                    firstChunk = false
                    output.write(buf, 0, 5)
                    output.flush()
                    runCatching { Thread.sleep(2L) }
                    output.write(buf, 5, 11)
                    output.flush()
                    runCatching { Thread.sleep(2L) }
                    output.write(buf, 16, n - 16)
                    output.flush()
                } else {
                    firstChunk = false
                    output.write(buf, 0, n)
                    output.flush()
                }
            }
        } catch (_: IOException) {
            // Normal EOF / socket close
        }
    }

    private fun pipeRaw(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: IOException) {
            // Normal EOF / socket close
        }
    }

    private fun readHttpHeaderBlock(input: InputStream): ByteArray? {
        val out = ArrayList<Byte>(512)
        var state = 0
        while (out.size < 32_768) {
            val b = input.read()
            if (b == -1) return null
            out.add(b.toByte())
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) 4 else if (b == '\r'.code) 1 else 0
                else -> 0
            }
            if (state == 4) break
        }
        return ByteArray(out.size) { out[it] }
    }

    private fun parseHostPort(raw: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket > 0) {
                val host = trimmed.substring(1, endBracket)
                val port = trimmed.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val idx = trimmed.lastIndexOf(':')
        return if (idx > 0) {
            val host = trimmed.substring(0, idx)
            val port = trimmed.substring(idx + 1).toIntOrNull() ?: defaultPort
            host to port
        } else {
            trimmed to defaultPort
        }
    }
}
