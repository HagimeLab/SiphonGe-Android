package com.hagimelab.siphon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory

class McpTlsTest {
    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "siphon-tls-test-" + System.nanoTime()).apply { mkdirs() }

    @Test
    fun selfSignedCertificateIsValidAndStableAcrossReload() {
        val dir = tempDir()
        try {
            McpTls.resetCache()
            val first = McpTls.loadOrCreate(dir)
            val cert = first.certificate
            assertEquals("X.509", cert.type)
            cert.checkValidity()
            cert.verify(cert.publicKey)
            assertTrue(cert.subjectX500Principal.name.contains("SiphonGe MCP"))
            assertEquals(cert.subjectX500Principal, cert.issuerX500Principal)
            assertTrue(first.fingerprintSha256.matches(Regex("^([0-9A-F]{2}:){31}[0-9A-F]{2}$")))
            assertTrue(first.certificatePem.startsWith("-----BEGIN CERTIFICATE-----"))
            assertTrue(first.certificatePem.trim().endsWith("-----END CERTIFICATE-----"))

            val sans = cert.subjectAlternativeNames.orEmpty()
            assertTrue(sans.any { it[0] == 2 && it[1] == "localhost" })
            assertTrue(sans.any { it[0] == 7 })

            // 同目录复用同一证书
            val second = McpTls.loadOrCreate(dir)
            assertEquals(first.fingerprintSha256, second.fingerprintSha256)
            assertEquals(first.certificatePem, second.certificatePem)

            // 模拟进程重启：清内存缓存后从 mcp_tls.p12 加载，证书与私钥仍可用
            McpTls.resetCache()
            val third = McpTls.loadOrCreate(dir)
            assertEquals(first.fingerprintSha256, third.fingerprintSha256)
            val ks = KeyStore.getInstance("PKCS12")
            File(dir, "mcp_tls.p12").inputStream().use { ks.load(it, "siphonge-mcp-tls".toCharArray()) }
            assertTrue(ks.isKeyEntry("siphonge-mcp"))
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, "siphonge-mcp-tls".toCharArray())
            assertTrue(kmf.keyManagers.isNotEmpty())
        } finally {
            McpTls.resetCache()
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptKeystoreIsRegenerated() {
        val dir = tempDir()
        try {
            McpTls.resetCache()
            val first = McpTls.loadOrCreate(dir)
            File(dir, "mcp_tls.p12").writeBytes(byteArrayOf(1, 2, 3, 4))
            McpTls.resetCache()
            val second = McpTls.loadOrCreate(dir)
            second.certificate.checkValidity()
            second.certificate.verify(second.certificate.publicKey)
            assertNotEquals(first.fingerprintSha256, second.fingerprintSha256)
            assertTrue(File(dir, "mcp_tls.p12").length() > 0)
        } finally {
            McpTls.resetCache()
            dir.deleteRecursively()
        }
    }
}
