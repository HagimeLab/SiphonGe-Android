package com.hagimelab.siphon

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 订阅保险库（P0-3）：用 Android Keystore 中不可导出的 AES-256-GCM 密钥加密落盘内容。
 *
 * 加密范围：
 *   - files/subscriptions/<id>.yaml：订阅原文（节点密码/UUID/端口都在里面）
 *   - files/subscriptions/index.json 的 url / ua 字段（订阅链接本身就是凭据）
 *
 * 密文格式：魔数 "SPG1" + 12 字节随机 IV + AES-GCM 密文（尾部 16 字节认证标签）。
 * 明文文件（旧版本遗留）仍可被 [readDecrypted] 读取，[SubscriptionStore.migrate] 会就地加密迁移。
 */
object Vault {
    private const val TAG = "SiphonVault"
    private const val ALIAS = "siphon_vault_aes_gcm_v1"
    private const val KEYSTORE = "AndroidKeyStore"
    private val MAGIC = "SPG1".toByteArray(Charsets.US_ASCII)
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    private const val MIN_BLOB_LEN = 4 + IV_LEN + TAG_BITS / 8

    /** 是否以密文魔数开头（不检查长度）。 */
    private fun hasMagicPrefix(blob: ByteArray): Boolean {
        if (blob.size < MAGIC.size) return false
        for (i in MAGIC.indices) if (blob[i] != MAGIC[i]) return false
        return true
    }

    private fun isMagic(blob: ByteArray): Boolean =
        blob.size >= MIN_BLOB_LEN && hasMagicPrefix(blob)

    /** 文件是否已经是保险库密文格式。 */
    fun isEncrypted(file: File): Boolean = runCatching {
        file.inputStream().use { ins ->
            val head = ByteArray(MAGIC.size)
            ins.read(head) == MAGIC.size && hasMagicPrefix(head)
        }
    }.getOrDefault(false)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    @Synchronized
    fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        return MAGIC + iv + ct
    }

    @Synchronized
    fun decrypt(blob: ByteArray): ByteArray {
        require(isMagic(blob)) { "不是有效的保险库密文" }
        val iv = blob.copyOfRange(MAGIC.size, MAGIC.size + IV_LEN)
        val ct = blob.copyOfRange(MAGIC.size + IV_LEN, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ct)
    }

    fun encryptText(s: String): String =
        if (s.isEmpty()) "" else Base64.encodeToString(encrypt(s.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

    fun decryptText(s: String): String =
        if (s.isEmpty()) "" else String(decrypt(Base64.decode(s, Base64.NO_WRAP)), Charsets.UTF_8)

    /** 原子写入密文：先写唯一临时文件再改名，避免半截密文覆盖旧档或并发覆盖 .tmp。 */
    fun writeEncrypted(file: File, plain: ByteArray) {
        val blob = encrypt(plain)
        val tmp = File.createTempFile(file.name + ".", ".tmp", file.parentFile)
        try {
            tmp.writeBytes(blob)
            if (!tmp.renameTo(file)) {
                file.writeBytes(blob)
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    /** 读明文内容：密文自动解密；旧版本遗留的明文文件原样返回（调用方随后可迁移加密）。 */
    fun readDecrypted(file: File): ByteArray {
        val raw = file.readBytes()
        if (isMagic(raw)) return decrypt(raw)
        if (hasMagicPrefix(raw)) {
            // 以密文魔数开头但长度不足：说明密文被截断/损坏，不能静默当明文返回
            Log.w(TAG, "保险库密文损坏：文件长度=${raw.size}，最小应为 $MIN_BLOB_LEN")
            throw IllegalStateException("保险库密文损坏，请重新导入订阅")
        }
        return raw
    }

    }