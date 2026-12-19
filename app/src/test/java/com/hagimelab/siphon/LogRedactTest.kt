package com.hagimelab.siphon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactTest {

    @Test
    fun maskUrl_stripsUserInfoPathQueryAndFragment() {
        val url = "https://user:pass@sub.example.com/path?token=abc#frag"
        val masked = maskUrl(url)
        assertEquals("https://sub.example.com (len=${url.length})", masked)
        assertFalse(masked.contains("user"))
        assertFalse(masked.contains("pass"))
        assertFalse(masked.contains("token"))
        assertFalse(masked.contains("path"))
    }

    @Test
    fun maskUrl_emptyIsPlaceholder() {
        assertEquals("(empty)", maskUrl(""))
        assertEquals("(empty)", maskUrl("   "))
    }

    @Test
    fun maskUrl_trimsWhitespace() {
        val url = "https://dasho.example.com/api/v1/pq/token"
        assertEquals("https://dasho.example.com (len=${url.length})", maskUrl("  $url  "))
    }

    @Test
    fun maskUrl_unparsableKeepsOnlyLength() {
        val masked = maskUrl("not a valid url ://")
        assertTrue(masked.startsWith("(unparsed,len="))
        assertFalse(masked.contains("valid"))
    }
}