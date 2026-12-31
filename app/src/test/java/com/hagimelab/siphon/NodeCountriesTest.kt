package com.hagimelab.siphon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class NodeCountriesTest {

    @Test
    fun extractsCountryCodeFromFlagAndNames() {
        val cases = listOf(
            "🇯🇵AWS日本09 | 电信移动联通推荐" to "JP",
            "🇸🇬新加坡01-0.1倍" to "SG",
            "🇺🇸美国圣何塞01-0.1倍" to "US",
            "🇭🇰香港HKT | 高速专线-hy2" to "HK",
            "🇹🇼台湾 | 避免晚高峰使用" to "TW",
            "日本东京01-0.1倍" to "JP",
            "新加坡 | 高速专线" to "SG",
            "美国洛杉矶08 | 三网推荐" to "US",
            "🇵🇱华沙01" to "PL",
            "剩余流量：35.81 GB" to "",
            "DIRECT" to "",
            "" to "",
        )
        for ((name, want) in cases) {
            assertEquals("nodeCountry($name)", want, NodeCountries.codeOf(name))
        }
    }

    @Test
    fun displaysChineseCountryNameWithCode() {
        assertEquals("日本（JP）", NodeCountries.displayOf("🇯🇵AWS日本09 | 推荐"))
        assertEquals("新加坡（SG）", NodeCountries.displayOf("新加坡01"))
        assertEquals("波兰（PL）", NodeCountries.displayOf("🇵🇱华沙01"))
        assertEquals("直连（不经过代理节点）", NodeCountries.displayOf("DIRECT"))
        assertTrue(NodeCountries.displayOf("未知节点").startsWith("未知"))
        assertTrue(NodeCountries.displayOf("").startsWith("未知"))
    }

    @Test
    fun shortLabelForNotificationTitles() {
        assertEquals("日本", NodeCountries.shortLabel("🇯🇵AWS日本05 | 电信移动联通推荐"))
        assertEquals("美国", NodeCountries.shortLabel("美国洛杉矶08"))
        assertEquals("中国香港", NodeCountries.shortLabel("🇭🇰香港HKT"))
        assertEquals("直连", NodeCountries.shortLabel("DIRECT"))
        assertEquals("未知", NodeCountries.shortLabel("剩余流量：10 GB"))
        assertEquals("未知", NodeCountries.shortLabel(""))
    }

    @Test
    fun runtimeLeafResolvesPrimaryGroupNowChain() {
        val raw = JSONArray().apply {
            put(JSONObject().apply {
                put("name", "🚀 节点选择")
                put("type", "select")
                put("now", "自动选择")
                put("members", JSONArray().apply {
                    put(JSONObject().apply {
                        put("name", "自动选择")
                        put("type", "url-test")
                        put("delay", 0)
                        put("ok", false)
                    })
                    put(JSONObject().apply {
                        put("name", "🇯🇵 日本 01")
                        put("type", "vless")
                        put("delay", 80)
                        put("ok", true)
                    })
                })
            })
            put(JSONObject().apply {
                put("name", "自动选择")
                put("type", "url-test")
                put("now", "🇸🇬 新加坡 01")
                put("members", JSONArray().apply {
                    put(JSONObject().apply {
                        put("name", "🇸🇬 新加坡 01")
                        put("type", "vless")
                        put("delay", 60)
                        put("ok", true)
                    })
                })
            })
        }.toString()
        assertEquals("🇸🇬 新加坡 01", NodePreview.leafFromProxiesJson(raw, "🚀 节点选择"))
        assertEquals("新加坡", NodeCountries.shortLabel(NodePreview.leafFromProxiesJson(raw, "🚀 节点选择")))
    }
}
