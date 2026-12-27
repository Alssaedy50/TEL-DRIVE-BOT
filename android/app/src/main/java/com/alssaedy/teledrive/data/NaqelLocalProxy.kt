package com.alssaedy.teledrive.data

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
 * Combines DoH (port 443 via NaqelDns) with standards-compliant TCP fragmentation of the
 * initial TLS ClientHello packet to bypass ISP DNS poisoning and SNI throttling without VPN.
 */
object NaqelLocalProxy {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var activePort: Int = -1
    @Volatile
    var tlsFragmentEnabled: Boolean = true

    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "naqel-local-proxy").apply { isDaemon = true }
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
            client.soTimeout = 30_000
            client.tcpNoDelay = true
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
                remote = connectViaDoh(host, port)
                if (remote == null) {
                    clientOut.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
                    clientOut.flush()
                    return
                }
                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                clientOut.flush()

                val remoteIn = remote.getInputStream()
                val remoteOut = remote.getOutputStream()

                // Pipe remote -> client on a background worker
                val downFuture = executor.submit {
                    pipeRaw(remoteIn, clientOut)
                }

                // Pipe client -> remote with safe TCP fragmentation on first TLS ClientHello
                pipeClientToRemote(clientIn, remoteOut)

                runCatching { remote.shutdownOutput() }
                runCatching { downFuture.get() }
            } else {
                // Plain HTTP proxy request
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

                remote = connectViaDoh(host, port)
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

    private fun connectViaDoh(host: String, port: Int): Socket? {
        val addresses = runCatching { NaqelDns.lookup(host) }.getOrNull()
        if (addresses.isNullOrEmpty()) return null
        for (addr in addresses.take(3)) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.soTimeout = 30_000
                s.connect(InetSocketAddress(addr, port), 10_000)
                return s
            } catch (_: Exception) {
                runCatching { s.close() }
            }
        }
        return null
    }

    private fun pipeClientToRemote(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        var firstChunk = true
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                if (firstChunk && tlsFragmentEnabled && n >= 20 && buf[0] == 0x16.toByte()) {
                    firstChunk = false
                    // Standards-compliant TCP segmentation of initial TLS ClientHello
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
