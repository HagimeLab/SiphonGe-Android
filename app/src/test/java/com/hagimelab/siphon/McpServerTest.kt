package com.hagimelab.siphon

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

class McpServerTest {
    private val token = "0123456789abcdef0123456789abcdef0123456789abcdef"

    private class RawResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: String,
    )

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun newServer(port: Int): McpServer = McpServer(
        port = port,
        allowLan = false,
        token = token,
        bodyHandler = { body ->
            McpProtocol.handleBody(body, "1.0.0") { name, args ->
                JSONObject().apply {
                    put("ok", true)
                    put("tool", name)
                    if (args.has("action")) put("action", args.optString("action"))
                }
            }
        },
    )

    private fun parseRaw(raw: String): RawResponse {
        val sep = raw.indexOf("\r\n\r\n")
        require(sep >= 0) { "no header terminator: $raw" }
        val head = raw.substring(0, sep)
        val body = raw.substring(sep + 4)
        val lines = head.split("\r\n")
        val status = lines.first().split(" ")[1].toInt()
        val headers = lines.drop(1).filter { it.contains(':') }.associate { line ->
            val i = line.indexOf(':')
            line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
        }
        return RawResponse(status, headers, body)
    }

    private fun send(port: Int, request: String): RawResponse {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 5000
            s.getOutputStream().write(request.toByteArray(Charsets.ISO_8859_1))
            s.getOutputStream().flush()
            val bytes = s.getInputStream().readBytes()
            return parseRaw(String(bytes, Charsets.UTF_8))
        }
    }

    private fun clientTrusting(tls: McpTlsMaterial): SSLContext {
        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        ks.load(null, null)
        ks.setCertificateEntry("server", tls.certificate)
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(ks)
        return SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }
    }

    private fun sendTls(tls: McpTlsMaterial, port: Int, request: String): RawResponse {
        val factory = clientTrusting(tls).socketFactory
        (factory.createSocket("127.0.0.1", port) as SSLSocket).use { s ->
            s.soTimeout = 5000
            s.startHandshake()
            s.outputStream.write(request.toByteArray(Charsets.ISO_8859_1))
            s.outputStream.flush()
            val bytes = s.inputStream.readBytes()
            return parseRaw(String(bytes, Charsets.UTF_8))
        }
    }

    private fun post(
        port: Int,
        body: String,
        extraHeaders: String = "",
        path: String = "/mcp",
        host: String = "127.0.0.1:$port",
        auth: String? = token,
    ): String {
        val authLine = if (auth != null) "Authorization: Bearer $auth\r\n" else ""
        val bytes = body.toByteArray(Charsets.UTF_8)
        return "POST $path HTTP/1.1\r\nHost: $host\r\n$authLine" +
            "Content-Type: application/json\r\nAccept: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\n$extraHeaders\r\n$body"
    }

    private fun withServer(block: (McpServer, Int) -> Unit) {
        val port = freePort()
        val server = newServer(port)
        server.start()
        try {
            assertTrue(server.isRunning)
            block(server, port)
        } finally {
            server.stop()
        }
        assertFalse(server.isRunning)
    }

    @Test
    fun healthIsMinimalAndUnauthenticated() = withServer { _, port ->
        val resp = send(port, "GET /health HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n")
        assertEquals(200, resp.status)
        val json = JSONObject(resp.body)
        assertEquals(true, json.getBoolean("ok"))
        assertEquals("siphonge-mcp", json.getString("service"))
        assertFalse(json.has("version"))
        assertFalse(json.has("port"))
    }

    @Test
    fun mcpRequiresBearerToken() = withServer { _, port ->
        val missing = send(port, post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = null))
        assertEquals(401, missing.status)
        assertTrue(missing.headers["www-authenticate"]?.contains("Bearer") == true)
        val wrong = send(port, post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", auth = "wrong"))
        assertEquals(401, wrong.status)
        val xToken = "X-MCP-Token: $token\r\n"
        val ok = send(port, post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", extraHeaders = xToken, auth = null))
        assertEquals(200, ok.status)
        assertEquals(0, JSONObject(ok.body).getJSONObject("result").length())
    }

    @Test
    fun rejectsInvalidHostAndOrigin() = withServer { _, port ->
        val badHost = send(
            port,
            post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", host = "evil.example.com:$port"),
        )
        assertEquals(403, badHost.status)
        val badOrigin = send(
            port,
            post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", extraHeaders = "Origin: https://evil.example\r\n"),
        )
        assertEquals(403, badOrigin.status)
        val localhost = send(
            port,
            post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", host = "localhost:$port"),
        )
        assertEquals(200, localhost.status)
        val ipv6 = send(
            port,
            post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", host = "[::1]:$port"),
        )
        assertEquals(200, ipv6.status)
    }

    @Test
    fun optionsAndGetMpcHaveNoCorsAndCorrectStatus() = withServer { _, port ->
        val options = send(port, "OPTIONS /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n")
        assertEquals(204, options.status)
        assertNull(options.headers["access-control-allow-origin"])
        val get = send(
            port,
            "GET /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nAuthorization: Bearer $token\r\n\r\n",
        )
        assertEquals(405, get.status)
        assertNull(get.headers["access-control-allow-origin"])
        assertTrue(get.headers["allow"]?.contains("POST") == true)
    }

    @Test
    fun toolsListWorksOverHttpAndAcceptsTrailingSlash() = withServer { _, port ->
        val resp = send(port, post(port, """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""", path = "/mcp/"))
        assertEquals(200, resp.status)
        assertEquals("application/json; charset=utf-8", resp.headers["content-type"])
        assertEquals("no-store", resp.headers["cache-control"])
        assertEquals("2025-06-18", resp.headers["mcp-protocol-version"])
        val result = JSONObject(resp.body).getJSONObject("result")
        assertEquals(7, result.getJSONArray("tools").length())
    }

    @Test
    fun notificationReturns202WithEmptyBody() = withServer { _, port ->
        val resp = send(port, post(port, """{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
        assertEquals(202, resp.status)
        assertTrue(resp.body.isEmpty())
    }

    @Test
    fun rejectsUnsupportedProtocolVersionHeader() = withServer { _, port ->
        val resp = send(
            port,
            post(
                port,
                """{"jsonrpc":"2.0","id":1,"method":"ping"}""",
                extraHeaders = "MCP-Protocol-Version: 1999-01-01\r\n",
            ),
        )
        assertEquals(400, resp.status)
        val ok = send(
            port,
            post(
                port,
                """{"jsonrpc":"2.0","id":1,"method":"ping"}""",
                extraHeaders = "MCP-Protocol-Version: 2025-03-26\r\n",
            ),
        )
        assertEquals(200, ok.status)
    }

    @Test
    fun chunkedRequestBodyIsDecoded() = withServer { _, port ->
        val body = """{"jsonrpc":"2.0","id":9,"method":"ping"}"""
        val chunks = body.chunked(10)
        val req = buildString {
            append("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n")
            append("Authorization: Bearer ").append(token).append("\r\n")
            append("Transfer-Encoding: chunked\r\n\r\n")
            for (c in chunks) append(Integer.toHexString(c.length)).append("\r\n").append(c).append("\r\n")
            append("0\r\n\r\n")
        }
        val resp = send(port, req)
        assertEquals(200, resp.status)
        assertEquals(9, JSONObject(resp.body).getInt("id"))
    }

    @Test
    fun badFramingIsRejected() = withServer { _, port ->
        val badCl = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
            "Authorization: Bearer $token\r\nContent-Length: abc\r\n\r\n{}"
        assertEquals(400, send(port, badCl).status)

        val both = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
            "Authorization: Bearer $token\r\nContent-Length: 2\r\nTransfer-Encoding: chunked\r\n\r\n{}"
        assertEquals(400, send(port, both).status)

        val badChunk = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
            "Authorization: Bearer $token\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n"
        assertEquals(400, send(port, badChunk).status)

        val tooLarge = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
            "Authorization: Bearer $token\r\nContent-Length: ${2 * 1024 * 1024 + 1}\r\n\r\n"
        assertEquals(413, send(port, tooLarge).status)
    }

    @Test
    fun oversizedHeaderLineGets431() = withServer { _, port ->
        val big = "x".repeat(20 * 1024)
        val req = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nX-Big: $big\r\n\r\n"
        assertEquals(431, send(port, req).status)
    }

    @Test
    fun expect100ContinueIsHandled() = withServer { _, port ->
        val body = """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"proxy_switch","arguments":{"action":"on"}}}"""
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 5000
            val out = s.getOutputStream()
            val input = s.getInputStream()
            val headers = "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
                "Authorization: Bearer $token\r\nContent-Type: application/json\r\n" +
                "Expect: 100-continue\r\nContent-Length: ${bodyBytes.size}\r\n\r\n"
            out.write(headers.toByteArray(Charsets.ISO_8859_1))
            out.flush()
            val interim = readUntilHeaderEnd(input)
            assertTrue(interim.startsWith("HTTP/1.1 100 Continue"))
            out.write(bodyBytes)
            out.flush()
            val rest = input.readBytes()
            val final = parseRaw(String(rest, Charsets.UTF_8))
            assertEquals(200, final.status)
            val result = JSONObject(final.body).getJSONObject("result")
            val text = result.getJSONArray("content").getJSONObject(0).getString("text")
            assertEquals("on", JSONObject(text).getString("action"))
        }
    }

    private fun readUntilHeaderEnd(input: java.io.InputStream): String {
        val bos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) break
            bos.write(b)
            val n = bos.size()
            if (n >= 4) {
                val arr = bos.toByteArray()
                if (arr[n - 4] == '\r'.code.toByte() && arr[n - 3] == '\n'.code.toByte() &&
                    arr[n - 2] == '\r'.code.toByte() && arr[n - 1] == '\n'.code.toByte()
                ) break
            }
        }
        return bos.toString(Charsets.ISO_8859_1.name())
    }

    @Test
    fun lanModeRequiresTlsAndServesHttps() {
        val dir = File(System.getProperty("java.io.tmpdir"), "siphon-mcp-tls-" + System.nanoTime())
        dir.mkdirs()
        try {
            McpTls.resetCache()
            val tls = McpTls.loadOrCreate(dir)
            val port = freePort()

            // 局域网模式缺少 TLS 配置必须直接拒绝启动，不能静默降级为明文 HTTP
            val missingTls = McpServer(
                port = port,
                allowLan = true,
                token = token,
                bodyHandler = { "{}" },
            )
            assertThrows(IllegalStateException::class.java) { missingTls.start() }
            assertFalse(missingTls.isRunning)
            missingTls.stop()

            val server = McpServer(
                port = port,
                allowLan = true,
                token = token,
                bodyHandler = { body ->
                    McpProtocol.handleBody(body, "1.0.0") { name, args ->
                        JSONObject().apply {
                            put("ok", true)
                            put("tool", name)
                            if (args.has("action")) put("action", args.optString("action"))
                        }
                    }
                },
                sslContext = tls.sslContext,
            )
            server.start()
            try {
                assertTrue(server.isRunning)
                val lanHost = "192.168.1.50:$port"
                val health = sendTls(tls, port, "GET /health HTTP/1.1\r\nHost: $lanHost\r\n\r\n")
                assertEquals(200, health.status)
                assertEquals("siphonge-mcp", JSONObject(health.body).getString("service"))

                val ping = sendTls(
                    tls,
                    port,
                    post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", host = lanHost),
                )
                assertEquals(200, ping.status)

                // Bearer 令牌校验在 TLS 模式下仍然生效
                val noAuth = sendTls(
                    tls,
                    port,
                    post(port, """{"jsonrpc":"2.0","id":1,"method":"ping"}""", host = lanHost, auth = null),
                )
                assertEquals(401, noAuth.status)

                // 明文 HTTP 打到 TLS 端口拿不到正常响应
                val plainReply = runCatching {
                    Socket("127.0.0.1", port).use { s ->
                        s.soTimeout = 3000
                        s.getOutputStream().write(
                            "GET /health HTTP/1.1\r\nHost: $lanHost\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
                        )
                        s.getOutputStream().flush()
                        val buf = ByteArray(256)
                        val n = s.getInputStream().read(buf)
                        if (n <= 0) "" else String(buf, 0, n, Charsets.ISO_8859_1)
                    }
                }.getOrDefault("")
                assertFalse(plainReply.startsWith("HTTP/1.1 200"))

                // 非法握手后服务仍可正常响应
                assertEquals(200, sendTls(tls, port, "GET /health HTTP/1.1\r\nHost: $lanHost\r\n\r\n").status)
            } finally {
                server.stop()
            }
            assertFalse(server.isRunning)
        } finally {
            McpTls.resetCache()
            dir.deleteRecursively()
        }
    }
}
