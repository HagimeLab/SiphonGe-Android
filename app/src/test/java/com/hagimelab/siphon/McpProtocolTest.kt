package com.hagimelab.siphon

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {
    private fun fakeExecutor(name: String, args: JSONObject): JSONObject {
        if (name == "proxy_switch" && args.optString("action").isEmpty()) {
            throw McpToolException("缺少 action 参数（on / off / toggle）")
        }
        if (name == "proxy_status" && args.optBoolean("boom", false)) {
            throw IllegalStateException("secret internal /data/path")
        }
        return JSONObject().apply {
            put("ok", true)
            put("tool", name)
            if (args.has("action")) put("action", args.optString("action"))
        }
    }

    private fun call(body: String): JSONObject? {
        val raw = McpProtocol.handleBody(body, "9.9.9", ::fakeExecutor) ?: return null
        return JSONObject(raw)
    }

    @Test
    fun initializeReturnsProtocolVersionAndServerInfo() {
        val resp = call(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}"""
        )
        assertNotNull(resp)
        val result = resp!!.getJSONObject("result")
        assertEquals("2025-03-26", result.getString("protocolVersion"))
        assertEquals("siphonge-android", result.getJSONObject("serverInfo").getString("name"))
        assertEquals("9.9.9", result.getJSONObject("serverInfo").getString("version"))
        assertFalse(result.getJSONObject("capabilities").getJSONObject("tools").getBoolean("listChanged"))
    }

    @Test
    fun initializeFallsBackToLatestForUnknownVersion() {
        val resp = call("""{"jsonrpc":"2.0","id":"a","method":"initialize","params":{"protocolVersion":"1999-01-01"}}""")!!
        assertEquals("2025-06-18", resp.getJSONObject("result").getString("protocolVersion"))
        assertEquals("a", resp.getString("id"))
    }

    @Test
    fun toolsListContainsAllSevenTools() {
        val resp = call("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")!!
        val tools = resp.getJSONObject("result").getJSONArray("tools")
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.toSet()
        assertEquals(
            setOf(
                "proxy_status", "proxy_switch", "subscription_list", "subscription_switch",
                "node_list", "node_select", "proxy_mode",
            ),
            names,
        )
    }

    @Test
    fun notificationWithoutIdReturnsNull() {
        assertNull(McpProtocol.handleBody("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", "1.0", ::fakeExecutor))
        assertNull(McpProtocol.handleBody("""{"jsonrpc":"2.0","method":"tools/list"}""", "1.0", ::fakeExecutor))
    }

    @Test
    fun pingReturnsEmptyResult() {
        val resp = call("""{"jsonrpc":"2.0","id":3,"method":"ping"}""")!!
        assertEquals(0, resp.getJSONObject("result").length())
    }

    @Test
    fun invalidRequestMissingJsonrpcOrMethodReturns32600() {
        val noJsonrpc = call("""{"id":1,"method":"ping"}""")!!
        assertEquals(-32600, noJsonrpc.getJSONObject("error").getInt("code"))
        val badJsonrpc = call("""{"jsonrpc":"1.0","id":1,"method":"ping"}""")!!
        assertEquals(-32600, badJsonrpc.getJSONObject("error").getInt("code"))
        val noMethod = call("""{"jsonrpc":"2.0","id":1}""")!!
        assertEquals(-32600, noMethod.getJSONObject("error").getInt("code"))
        val badId = call("""{"jsonrpc":"2.0","id":{"x":1},"method":"ping"}""")!!
        assertEquals(-32600, badId.getJSONObject("error").getInt("code"))
        assertTrue(badId.isNull("id"))
    }

    @Test
    fun parseErrorOnMalformedJson() {
        val resp = call("{not json")!!
        assertEquals(-32700, resp.getJSONObject("error").getInt("code"))
    }

    @Test
    fun batchEmptyAndNonObjectElementsAreInvalidRequests() {
        val empty = call("[]")!!
        assertEquals(-32600, empty.getJSONObject("error").getInt("code"))
        val raw = McpProtocol.handleBody(
            """[1, {"jsonrpc":"2.0","id":5,"method":"ping"}, "x"]""",
            "1.0",
            ::fakeExecutor,
        )!!
        val arr = JSONArray(raw)
        assertEquals(3, arr.length())
        val first = arr.getJSONObject(0)
        assertEquals(-32600, first.getJSONObject("error").getInt("code"))
        assertTrue(first.isNull("id"))
        assertTrue(arr.getJSONObject(1).has("result"))
        val third = arr.getJSONObject(2)
        assertEquals(-32600, third.getJSONObject("error").getInt("code"))
    }

    @Test
    fun batchReturnsResponsesOnlyForRequests() {
        val raw = McpProtocol.handleBody(
            """[1, {"jsonrpc":"2.0","id":5,"method":"ping"}, {"jsonrpc":"2.0","method":"notifications/initialized"}]""",
            "1.0",
            ::fakeExecutor,
        )!!
        val arr = JSONArray(raw)
        assertEquals(2, arr.length())
        val codes = (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            if (o.has("error")) o.getJSONObject("error").getInt("code") else 0
        }
        assertTrue(-32600 in codes)
        val pingOk = (0 until arr.length()).any { arr.getJSONObject(it).optInt("id", -1) == 5 && arr.getJSONObject(it).has("result") }
        assertTrue(pingOk)
    }

    @Test
    fun unknownToolReturns32602() {
        val resp = call("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"nope","arguments":{}}}""")!!
        assertEquals(-32602, resp.getJSONObject("error").getInt("code"))
    }

    @Test
    fun unknownMethodReturns32601() {
        val resp = call("""{"jsonrpc":"2.0","id":7,"method":"nope"}""")!!
        assertEquals(-32601, resp.getJSONObject("error").getInt("code"))
    }

    @Test
    fun toolSuccessWrapsTextContent() {
        val resp = call("""{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"proxy_status","arguments":{}}}""")!!
        val result = resp.getJSONObject("result")
        assertFalse(result.optBoolean("isError", false))
        val text = result.getJSONArray("content").getJSONObject(0).getString("text")
        assertEquals("proxy_status", JSONObject(text).getString("tool"))
    }

    @Test
    fun toolBusinessErrorReturnsIsErrorWithoutProtocolError() {
        val resp = call("""{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"proxy_switch","arguments":{}}}""")!!
        assertTrue(resp.has("result"))
        val result = resp.getJSONObject("result")
        assertTrue(result.getBoolean("isError"))
        val text = JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text"))
        assertFalse(text.getBoolean("ok"))
        assertTrue(text.getString("error").contains("action"))
    }

    @Test
    fun unexpectedToolExceptionHidesInternalMessage() {
        val resp = call("""{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"proxy_status","arguments":{"boom":true}}}""")!!
        val result = resp.getJSONObject("result")
        assertTrue(result.getBoolean("isError"))
        val text = JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text"))
        assertFalse(text.getString("error").contains("secret internal"))
        assertTrue(text.getString("error").contains("IllegalStateException"))
    }
}
