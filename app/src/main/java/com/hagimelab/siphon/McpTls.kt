package com.hagimelab.siphon

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.security.auth.x500.X500Principal

/**
 * 局域网 MCP 的 TLS 材料：自签 X.509 证书（RSA 2048 / SHA256withRSA）+ 私钥。
 *
 * 证书与私钥以 PKCS#12 形式保存于应用私有目录 `files/mcp_tls.p12`，首次开放局域网时生成一次，
 * 之后复用（客户端可固定证书指纹）。纯 JVM 实现，不依赖 Android API，便于单测。
 */
internal class McpTlsMaterial(
    val sslContext: SSLContext,
    val certificate: X509Certificate,
) {
    val fingerprintSha256: String = McpTls.fingerprintOf(certificate)
    val certificatePem: String = McpTls.pemOf(certificate)
}

internal object McpTls {
    private const val FILE_NAME = "mcp_tls.p12"
    private const val ALIAS = "siphonge-mcp"
    private val PASSWORD = "siphonge-mcp-tls".toCharArray()
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val VALID_DAYS = 3650L
    private const val RENEW_BEFORE_MS = 30L * DAY_MS

    @Volatile
    private var cache: Pair<String, McpTlsMaterial>? = null

    /** 读取或生成（首次/损坏/即将过期）局域网 TLS 材料；同一 filesDir 结果进程内缓存。 */
    @Synchronized
    fun loadOrCreate(filesDir: File): McpTlsMaterial {
        val file = File(filesDir, FILE_NAME)
        val key = file.absolutePath
        cache?.let { (path, material) -> if (path == key) return material }

        val loaded = runCatching { loadMaterial(file) }.getOrNull()
        val material = if (loaded != null && !needsRenew(loaded.certificate)) {
            loaded
        } else {
            val (privateKey, cert) = generatePair()
            save(file, privateKey, cert)
            buildMaterial(privateKey, cert)
        }
        cache = key to material
        return material
    }

    @Synchronized
    fun resetCache() {
        cache = null
    }

    fun fingerprintOf(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    fun pemOf(cert: X509Certificate): String {
        val encoder = Base64.getMimeEncoder(64, "\n".toByteArray(Charsets.US_ASCII))
        val body = encoder.encodeToString(cert.encoded)
        return "-----BEGIN CERTIFICATE-----\n$body\n-----END CERTIFICATE-----\n"
    }

    private fun needsRenew(cert: X509Certificate): Boolean = runCatching {
        cert.checkValidity(Date(System.currentTimeMillis() + RENEW_BEFORE_MS))
        false
    }.getOrDefault(true)

    private fun loadMaterial(file: File): McpTlsMaterial? {
        if (!file.isFile || file.length() == 0L) return null
        val ks = KeyStore.getInstance("PKCS12")
        file.inputStream().use { ks.load(it, PASSWORD) }
        val key = ks.getKey(ALIAS, PASSWORD) as? PrivateKey ?: return null
        val cert = ks.getCertificate(ALIAS) as? X509Certificate ?: return null
        return buildMaterial(key, cert)
    }

    private fun save(file: File, key: PrivateKey, cert: X509Certificate) {
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry(ALIAS, key, PASSWORD, arrayOf(cert))
        val bos = ByteArrayOutputStream()
        ks.store(bos, PASSWORD)
        val bytes = bos.toByteArray()
        file.parentFile?.mkdirs()
        val tmp = File.createTempFile(file.name + ".", ".tmp", file.parentFile)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.writeBytes(bytes)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun buildMaterial(key: PrivateKey, cert: X509Certificate): McpTlsMaterial {
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry(ALIAS, key, PASSWORD, arrayOf(cert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, PASSWORD)
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, null, null)
        return McpTlsMaterial(ctx, cert)
    }

    private fun generatePair(): Pair<PrivateKey, X509Certificate> {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, SecureRandom())
        val pair = generator.generateKeyPair()
        return pair.private to buildSelfSigned(pair.private, pair.public)
    }

    private fun buildSelfSigned(privateKey: PrivateKey, publicKey: PublicKey): X509Certificate {
        val serial = BigInteger(64, SecureRandom()).abs().add(BigInteger.ONE)
        val signatureAlgorithm = seq(oid("1.2.840.113549.1.1.11"), derNull()) // sha256WithRSAEncryption
        val name = X500Principal("CN=SiphonGe MCP, O=HagimeLab").encoded
        val now = System.currentTimeMillis()
        val validity = seq(derTime(now - DAY_MS), derTime(now + VALID_DAYS * DAY_MS))

        val generalNames = buildList {
            add(generalNameDns("localhost"))
            add(generalNameIp(byteArrayOf(127, 0, 0, 1)))
            for (ip in lanIpv4Bytes()) add(generalNameIp(ip))
        }
        val extensions = seq(
            // basicConstraints: CA=TRUE，自签根可直接作为客户端信任锚
            derExtension("2.5.29.19", critical = true, value = seq(derBoolean(true))),
            // keyUsage: digitalSignature + keyEncipherment + keyCertSign
            derExtension("2.5.29.15", critical = true, value = bitString(byteArrayOf(0xA4.toByte()), unused = 2)),
            // extKeyUsage: serverAuth
            derExtension("2.5.29.37", critical = false, value = seq(oid("1.3.6.1.5.5.7.3.1"))),
            // subjectAltName: localhost / 127.0.0.1 / 当前局域网 IPv4
            derExtension("2.5.29.17", critical = false, value = seq(*generalNames.toTypedArray())),
        )
        val tbs = seq(
            explicit(0, integer(BigInteger.valueOf(2))), // v3
            integer(serial),
            signatureAlgorithm,
            name, // issuer
            validity,
            name, // subject
            publicKey.encoded, // SubjectPublicKeyInfo (已为 DER)
            explicit(3, extensions),
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(tbs)
            sign()
        }
        val der = seq(tbs, signatureAlgorithm, bitString(signature, unused = 0))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        cert.verify(publicKey)
        return cert
    }

    private fun lanIpv4Bytes(): List<ByteArray> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().asSequence()
            .filter {
                it.isUp && !it.isLoopback &&
                    !it.name.startsWith("tun", ignoreCase = true) &&
                    !it.name.equals("dummy0", ignoreCase = true)
            }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { it.address }
            .distinctBy { it.toList() }
            .toList()
    }.getOrDefault(emptyList())

    // ---------------- 最小 DER 编码 ----------------

    private fun derLen(length: Int): ByteArray {
        if (length < 0x80) return byteArrayOf(length.toByte())
        var value = length
        val bytes = ArrayList<Byte>()
        while (value > 0) {
            bytes.add((value and 0xFF).toByte())
            value = value ushr 8
        }
        val out = ByteArray(1 + bytes.size)
        out[0] = (0x80 or bytes.size).toByte()
        for (i in bytes.indices) out[1 + i] = bytes[bytes.size - 1 - i]
        return out
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val len = derLen(content.size)
        val out = ByteArray(1 + len.size + content.size)
        out[0] = tag.toByte()
        System.arraycopy(len, 0, out, 1, len.size)
        System.arraycopy(content, 0, out, 1 + len.size, content.size)
        return out
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var offset = 0
        for (part in parts) {
            System.arraycopy(part, 0, out, offset, part.size)
            offset += part.size
        }
        return out
    }

    private fun seq(vararg parts: ByteArray): ByteArray = tlv(0x30, concat(*parts))
    private fun integer(value: BigInteger): ByteArray = tlv(0x02, value.toByteArray())
    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)
    private fun derBoolean(value: Boolean): ByteArray = tlv(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))
    private fun octetString(value: ByteArray): ByteArray = tlv(0x04, value)
    private fun bitString(bytes: ByteArray, unused: Int): ByteArray =
        tlv(0x03, byteArrayOf(unused.toByte()) + bytes)
    private fun explicit(tagNo: Int, inner: ByteArray): ByteArray = tlv(0xA0 or tagNo, inner)
    private fun generalNameDns(host: String): ByteArray = tlv(0x82, host.toByteArray(Charsets.US_ASCII))
    private fun generalNameIp(address: ByteArray): ByteArray = tlv(0x87, address)

    private fun derExtension(oidDotted: String, critical: Boolean, value: ByteArray): ByteArray {
        val parts = if (critical) {
            arrayOf(oid(oidDotted), derBoolean(true), octetString(value))
        } else {
            arrayOf(oid(oidDotted), octetString(value))
        }
        return seq(*parts)
    }

    private fun derTime(millis: Long): ByteArray {
        val date = Date(millis)
        val year = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply { time = date }
            .get(Calendar.YEAR)
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
            tlv(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
            tlv(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((40 * arcs[0] + arcs[1]).toInt())
        for (i in 2 until arcs.size) writeBase128(out, arcs[i])
        return tlv(0x06, out.toByteArray())
    }

    private fun writeBase128(out: ByteArrayOutputStream, value: Long) {
        if (value < 0x80) {
            out.write(value.toInt())
            return
        }
        var v = value
        val buf = ArrayList<Int>()
        buf.add((v and 0x7F).toInt())
        v = v ushr 7
        while (v > 0) {
            buf.add((v and 0x7F).toInt() or 0x80)
            v = v ushr 7
        }
        for (i in buf.indices.reversed()) out.write(buf[i])
    }
}
