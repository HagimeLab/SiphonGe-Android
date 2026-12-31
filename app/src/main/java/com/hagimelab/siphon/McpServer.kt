package com.hagimelab.siphon

import android.content.Context
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket

/**
 * 极简 MCP Streamable HTTP 服务端（无第三方依赖）：
 *  - 仅本机模式：监听 127.0.0.1:<port>，明文 HTTP，校验 Host 为回环地址
 *  - 局域网模式：监听 0.0.0.0:<port>，强制 TLS（HTTPS，自签证书由调用方通过 sslContext 提供），
 *    未提供 sslContext 时拒绝启动，绝不降级为明文
 *  - 所有 /mcp 请求必须携带 Authorization: Bearer <token>（或 X-MCP-Token）
 *  - 任何模式都拒绝带 Origin 的跨源请求（防 DNS rebinding / 浏览器跨源）
 *  - POST /mcp 处理 JSON-RPC 2.0，响应 application/json
 *  - GET /mcp 返回 405（不提供服务端主动推送的 SSE 流），符合无状态 Streamable HTTP 客户端预期
 *  - 有界连接数 + 有界工作队列，避免慢连接/请求洪水打满线程或内存
 */
internal class McpServer(
    val port: Int,
    val allowLan: Boolean,
    private val token: String,
    private val bodyHandler: (String) -> String?,
    private val logInfo: (String) -> Unit = {},
    private val logWarn: (String) -> Unit = {},
    private val sslContext: SSLContext? = null,
) {
    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val connectionSlots = Semaphore(MAX_CONNECTIONS)
    private val workers = ThreadPoolExecutor(
        WORKER_THREADS,
        WORKER_THREADS,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(WORKER_QUEUE),
        { r -> Thread(r, "SiphonMcpWorker").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )

    val isRunning: Boolean
        get() = running.get() && serverSocket?.isClosed == false

    fun matches(port: Int, allowLan: Boolean, token: String): Boolean =
        this.port == port && this.allowLan == allowLan && this.token == token

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val host = if (allowLan) "0.0.0.0" else "127.0.0.1"
        var bound: ServerSocket? = null
        try {
            val ss: ServerSocket = if (allowLan) {
                val ctx = sslContext ?: error("局域网模式必须启用 TLS")
                (ctx.serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
                    needClientAuth = false
                }
            } else {
                ServerSocket()
            }
            bound = ss
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(host, port), 50)
        } catch (e: Throwable) {
            runCatching { bound?.close() }
            running.set(false)
            throw e
        }
        val server = bound!!
        serverSocket = server
        logInfo("listening on $host:$port allowLan=$allowLan tls=$allowLan")
        acceptThread = Thread({
            while (running.get()) {
                val client = try {
                    server.accept()
                } catch (e: Throwable) {
                    if (running.get()) {
                        logWarn("accept failed: ${e.javaClass.simpleName}: ${e.message}")
                        running.set(false)
                        runCatching { server.close() }
                    }
                    break
                }
                if (!connectionSlots.tryAcquire()) {
                    logWarn("connection limit reached, closing client")
                    runCatching { client.close() }
                    continue
                }
                try {
                    workers.execute {
                        try {
                            handleClient(client)
                        } finally {
                            connectionSlots.release()
                        }
                    }
                } catch (e: RejectedExecutionException) {
                    connectionSlots.release()
                    logWarn("worker queue full, closing client")
                    runCatching { client.close() }
                }
            }
        }, "SiphonMcpAccept").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.compareAndSet(true, false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptThread?.interrupt() }
        acceptThread = null
        runCatching { workers.shutdownNow() }
        logInfo("stopped")
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = SOCKET_TIMEOUT_MS
                s.tcpNoDelay = true
                val input = BufferedInputStream(s.getInputStream(), 8 * 1024)
                val output = BufferedOutputStream(s.getOutputStream(), 8 * 1024)
                val requestLine = try {
                    readLine(input)
                } catch (e: LineTooLongException) {
                    writeJsonError(output, 431, "Request Header Fields Too Large", "request line too long")
                    return
                } ?: return
                val parts = requestLine.split(" ").filter { it.isNotBlank() }
                if (parts.size < 2) {
                    writeJsonError(output, 400, "Bad Request", "bad request")
                    return
                }
                val method = parts[0].uppercase(Locale.US)
                val target = parts[1]
                val path = target.substringBefore('?')
                val headers = HashMap<String, String>()
                try {
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        if (headers.size >= MAX_HEADERS) {
                            writeJsonError(output, 431, "Request Header Fields Too Large", "too many headers")
                            return
                        }
                        val idx = line.indexOf(':')
                        if (idx <= 0) continue
                        val k = line.substring(0, idx).trim().lowercase(Locale.US)
                        val v = line.substring(idx + 1).trim()
                        headers[k] = if (headers.containsKey(k)) headers[k] + ", " + v else v
                    }
                } catch (e: LineTooLongException) {
                    writeJsonError(output, 431, "Request Header Fields Too Large", "header line too long")
                    return
                }
                logInfo("$method $path")

                // 防 DNS rebinding / 跨源请求：本机模式 Host 必须是回环地址；任何 Origin 都拒绝。
                if (!allowLan && !isLoopbackHost(headers["host"].orEmpty())) {
                    writeJsonError(output, 403, "Forbidden", "invalid Host header")
                    return
                }
                if (headers.containsKey("origin")) {
                    writeJsonError(output, 403, "Forbidden", "cross-origin requests are not allowed")
                    return
                }
                if (method == "OPTIONS") {
                    writeResponse(output, 204, "No Content", null, null, extra = mapOf("Allow" to "POST, OPTIONS"))
                    return
                }
                if (method == "GET" && path == "/health") {
                    // 最小化未鉴权端点信息：只表示进程存活，不暴露版本、端口等细节。
                    writeResponse(
                        output,
                        200,
                        "OK",
                        "application/json; charset=utf-8",
                        """{"ok":true,"service":"siphonge-mcp"}""",
                    )
                    return
                }
                if (path != "/mcp" && path != "/mcp/" && path != "/") {
                    writeJsonError(output, 404, "Not Found", "not found")
                    return
                }
                if (!authorized(headers)) {
                    writeResponse(
                        output,
                        401,
                        "Unauthorized",
                        "application/json; charset=utf-8",
                        """{"error":"unauthorized: missing or invalid Bearer token"}""",
                        extra = mapOf("WWW-Authenticate" to "Bearer realm=\"SiphonGe MCP\""),
                    )
                    return
                }
                if (method == "GET") {
                    writeResponse(
                        output,
                        405,
                        "Method Not Allowed",
                        "application/json; charset=utf-8",
                        """{"error":"SSE stream not supported; use POST /mcp"}""",
                        extra = mapOf("Allow" to "POST, OPTIONS"),
                    )
                    return
                }
                if (method != "POST") {
                    writeResponse(
                        output,
                        405,
                        "Method Not Allowed",
                        "application/json; charset=utf-8",
                        """{"error":"method not allowed"}""",
                        extra = mapOf("Allow" to "POST, OPTIONS"),
                    )
                    return
                }
                val protocolVersion = headers["mcp-protocol-version"].orEmpty().trim()
                if (protocolVersion.isNotEmpty() && !McpProtocol.isSupportedProtocolVersion(protocolVersion)) {
                    writeResponse(
                        output,
                        400,
                        "Bad Request",
                        "application/json; charset=utf-8",
                        """{"jsonrpc":"2.0","id":null,"error":{"code":-32600,"message":"Unsupported MCP-Protocol-Version"}}""",
                    )
                    return
                }
                if (headers["expect"].orEmpty().contains("100-continue", ignoreCase = true)) {
                    output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                    output.flush()
                }
                val body = try {
                    readBody(input, headers)
                } catch (e: BodyTooLargeException) {
                    writeJsonError(output, 413, "Payload Too Large", "request body too large")
                    return
                } catch (e: BadRequestException) {
                    writeJsonError(output, 400, "Bad Request", e.message ?: "bad request")
                    return
                } catch (e: LineTooLongException) {
                    writeJsonError(output, 400, "Bad Request", "line too long")
                    return
                }
                val response = try {
                    bodyHandler(body)
                } catch (e: Throwable) {
                    logWarn("body handler failed: ${e.javaClass.simpleName}: ${e.message}")
                    writeJsonError(output, 500, "Internal Server Error", "internal error")
                    return
                }
                if (response == null) {
                    writeResponse(output, 202, "Accepted", null, null, extra = mapOf("MCP-Protocol-Version" to McpProtocol.LATEST_VERSION))
                } else {
                    writeResponse(
                        output,
                        200,
                        "OK",
                        "application/json; charset=utf-8",
                        response,
                        extra = mapOf("MCP-Protocol-Version" to McpProtocol.LATEST_VERSION),
                    )
                }
            }.onFailure { e ->
                // TLS 端口遇到明文连接/扫描器会抛 SSLException，属预期噪声，不刷日志
                if (e !is SocketTimeoutException && e !is EOFException && e !is SSLException) {
                    logWarn("client handling failed: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }
    }

    private fun isLoopbackHost(raw: String): Boolean {
        val h = raw.trim().lowercase(Locale.US)
        if (h.isEmpty()) return false
        val host = if (h.startsWith("[")) {
            val end = h.indexOf(']')
            if (end <= 0) return false
            val rest = h.substring(end + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return false
            h.substring(1, end)
        } else {
            val firstColon = h.indexOf(':')
            val lastColon = h.lastIndexOf(':')
            if (firstColon != -1 && firstColon != lastColon) return false
            if (lastColon >= 0) h.substring(0, lastColon) else h
        }
        return host == "127.0.0.1" || host == "localhost" || host == "::1"
    }

    private fun authorized(headers: Map<String, String>): Boolean {
        val auth = headers["authorization"].orEmpty().trim()
        if (auth.regionMatches(0, "Bearer ", 0, 7, ignoreCase = true)) {
            val supplied = auth.substring(7).trim()
            if (supplied.isNotEmpty() && constantTimeEquals(supplied, token)) return true
        }
        val alt = headers["x-mcp-token"].orEmpty().trim()
        return alt.isNotEmpty() && constantTimeEquals(alt, token)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val ab = a.toByteArray(StandardCharsets.UTF_8)
        val bb = b.toByteArray(StandardCharsets.UTF_8)
        var diff = ab.size xor bb.size
        val n = maxOf(ab.size, bb.size)
        for (i in 0 until n) {
            val x = if (i < ab.size) ab[i].toInt() else 0
            val y = if (i < bb.size) bb[i].toInt() else 0
            diff = diff or (x xor y)
        }
        return diff == 0
    }

    private class BodyTooLargeException : Exception()
    private class BadRequestException(message: String) : Exception(message)
    private class LineTooLongException : Exception()

    private fun readBody(input: InputStream, headers: Map<String, String>): String {
        val te = headers["transfer-encoding"].orEmpty().trim().lowercase(Locale.US)
        val chunked = te.contains("chunked")
        if (te.isNotEmpty() && !chunked) throw BadRequestException("unsupported Transfer-Encoding")
        val hasCl = headers.containsKey("content-length")
        if (chunked && hasCl) throw BadRequestException("both Content-Length and Transfer-Encoding")
        if (chunked) {
            val bos = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readLine(input) ?: throw BadRequestException("missing chunk size")
                val sizeToken = sizeLine.substringBefore(';').trim()
                if (sizeToken.isEmpty()) throw BadRequestException("empty chunk size")
                val size = sizeToken.toLongOrNull(16) ?: throw BadRequestException("invalid chunk size")
                if (size < 0) throw BadRequestException("invalid chunk size")
                if (size == 0L) {
                    var trailers = 0
                    while (true) {
                        val l = readLine(input) ?: throw BadRequestException("missing chunk terminator")
                        if (l.isEmpty()) break
                        if (++trailers > MAX_HEADERS) throw BadRequestException("too many trailers")
                    }
                    break
                }
                if (size > MAX_BODY_BYTES || bos.size().toLong() + size > MAX_BODY_BYTES) throw BodyTooLargeException()
                val chunk = ByteArray(size.toInt())
                readFully(input, chunk)
                bos.write(chunk)
                val crlf = readLine(input) ?: throw BadRequestException("missing chunk terminator")
                if (crlf.isNotEmpty()) throw BadRequestException("invalid chunk terminator")
            }
            return bos.toString(StandardCharsets.UTF_8.name())
        }
        val clRaw = headers["content-length"]
        val len: Long = if (clRaw == null) {
            0L
        } else {
            val s = clRaw.trim()
            if (s.isEmpty() || !s.all { it.isDigit() }) throw BadRequestException("invalid Content-Length")
            val parsed = s.toLongOrNull() ?: throw BadRequestException("invalid Content-Length")
            if (parsed > MAX_BODY_BYTES) throw BodyTooLargeException()
            parsed
        }
        if (len == 0L) return ""
        val buf = ByteArray(len.toInt())
        readFully(input, buf)
        return String(buf, StandardCharsets.UTF_8)
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) throw EOFException("unexpected EOF")
            off += n
        }
    }

    private fun readLine(input: InputStream): String? {
        val bos = ByteArrayOutputStream()
        var readAny = false
        while (true) {
            val b = input.read()
            if (b < 0) return if (readAny) bos.toString(StandardCharsets.UTF_8.name()) else null
            readAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                if (bos.size() >= MAX_LINE_BYTES) throw LineTooLongException()
                bos.write(b)
            }
        }
        return bos.toString(StandardCharsets.UTF_8.name())
    }

    private fun writeJsonError(output: BufferedOutputStream, code: Int, reason: String, message: String) {
        val esc = message.replace("\\", "\\\\").replace("\"", "\\\"")
        writeResponse(
            output,
            code,
            reason,
            "application/json; charset=utf-8",
            """{"error":"$esc"}""",
        )
    }

    private fun writeResponse(
        output: BufferedOutputStream,
        code: Int,
        reason: String,
        contentType: String?,
        body: String?,
        extra: Map<String, String> = emptyMap(),
    ) {
        val bytes = body?.toByteArray(StandardCharsets.UTF_8)
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        if (contentType != null && bytes != null) {
            sb.append("Content-Type: ").append(contentType).append("\r\n")
        }
        sb.append("Content-Length: ").append(bytes?.size ?: 0).append("\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Connection: close\r\n")
        for ((k, v) in extra) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
        if (bytes != null && bytes.isNotEmpty()) output.write(bytes)
        output.flush()
    }

    companion object {
        private const val MAX_BODY_BYTES = 2L * 1024 * 1024
        private const val MAX_LINE_BYTES = 16 * 1024
        private const val MAX_HEADERS = 64
        private const val SOCKET_TIMEOUT_MS = 5_000
        private const val MAX_CONNECTIONS = 16
        private const val WORKER_THREADS = 6
        private const val WORKER_QUEUE = 32
    }
}

/** 进程内单例管理，保证开关/改端口/改令牌时旧监听先关闭再重建。 */
internal object McpServerManager {
    private const val TAG = "SiphonMcpServer"

    @Volatile
    private var server: McpServer? = null

    @Volatile
    var lastError: String = ""
        private set

    val isRunning: Boolean
        get() = server?.isRunning == true

    @Synchronized
    fun start(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val port = McpConfig.port(app)
        val allowLan = McpConfig.allowLan(app)
        val token = McpConfig.token(app)
        server?.let { cur ->
            if (cur.matches(port, allowLan, token) && cur.isRunning) {
                lastError = ""
                return true
            }
            runCatching { cur.stop() }
            server = null
        }
        var fresh: McpServer? = null
        return try {
            val sslContext = if (allowLan) {
                McpTls.loadOrCreate(app.filesDir).sslContext
            } else {
                null
            }
            fresh = McpServer(
                port = port,
                allowLan = allowLan,
                token = token,
                bodyHandler = { body -> McpProtocol.handleBody(app, body) },
                logInfo = { Log.i(TAG, it) },
                logWarn = { Log.w(TAG, it) },
                sslContext = sslContext,
            )
            fresh.start()
            if (!fresh.isRunning) error("MCP 服务启动失败")
            server = fresh
            lastError = ""
            true
        } catch (e: Throwable) {
            runCatching { fresh?.stop() }
            lastError = e.message ?: e.javaClass.simpleName
            false
        }
    }

    @Synchronized
    fun stop() {
        runCatching { server?.stop() }
        server = null
    }
}
