package com.hagimelab.siphon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendlyErrorTest {

    @Test
    fun friendlyError_nullOrBlankFallsBack() {
        assertEquals("操作失败，请稍后重试", friendlyError(null))
        assertEquals("操作失败，请稍后重试", friendlyError(RuntimeException("   ")))
    }

    @Test
    fun httpStatusMappedToActionableChinese() {
        assertEquals("订阅地址不存在（404），请检查链接是否失效", mapErrorText("Request failed: HTTP 404"))
        assertEquals("订阅地址鉴权失败（401），请检查链接或 Token 是否正确", mapErrorText("HTTP 401 Unauthorized"))
        assertEquals("订阅服务器暂时异常（502），请稍后再试", mapErrorText("http 502 bad gateway"))
    }

    @Test
    fun networkErrorsMapped() {
        assertEquals("连接超时，请检查网络或订阅地址是否可达", mapErrorText("java.net.SocketTimeoutException: timeout"))
        assertEquals("无法解析订阅服务器地址，请检查链接或当前网络", mapErrorText("Unable to resolve host \"dasho.example.com\""))
        assertEquals("无法连接到订阅服务器，请检查网络或订阅地址", mapErrorText("Connection refused"))
        assertEquals("链接格式不正确，请填写以 http(s):// 开头的完整地址", mapErrorText("unsupported scheme: ftp"))
    }

    @Test
    fun chineseBusinessErrorKeepsMeaningAndStripsInternalDetail() {
        val msg = mapErrorText("拉取订阅失败: /data/user/0/com.hagimelab.siphon/files/x.yaml")
        assertEquals("拉取订阅失败", msg)
        assertFalse(msg.contains("/data/"))

        val ip = mapErrorText("连接 192.168.1.10:7890 失败")
        assertFalse(ip.contains("192.168"))
    }

    @Test
    fun unknownEnglishErrorNeverLeaksRawText() {
        val msg = mapErrorText("java.lang.NullPointerException: something internal")
        assertEquals("操作失败，请稍后重试", msg)
        assertTrue(!msg.contains("NullPointerException"))
    }
}