package com.hagimelab.siphon

import android.content.Context
import android.util.Log
import bridge.Bridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一份已保存的订阅，内容落在 filesDir/subscriptions 下的独立 yaml（密文）。 */
data class Subscription(
    val id: String,
    val name: String,
    val proxies: Int,
    val groups: Int,
    val rules: Int,
    val addedAt: Long,
    val desc: String = "",
    val kind: String = SubscriptionStore.KIND_LOCAL,
    val url: String = "",
    val ua: String = "",
    val intervalMin: Int = 0,
    val updatedAt: Long = addedAt,
)

private val SUB_TIME_FMT = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

fun Subscription.addedLabel(): String =
    runCatching { SUB_TIME_FMT.format(Date(addedAt)) }.getOrDefault("—")

fun Subscription.updatedLabel(): String =
    runCatching { SUB_TIME_FMT.format(Date(if (updatedAt > 0) updatedAt else addedAt)) }.getOrDefault("—")

/** 刷新间隔的人话描述。 */
fun Subscription.intervalLabel(): String = when {
    kind == SubscriptionStore.KIND_LOCAL -> "本地文件"
    intervalMin <= 0 -> "不自动刷新"
    intervalMin < 60 -> "每 $intervalMin 分钟"
    intervalMin % 60 == 0 -> "每 ${intervalMin / 60} 小时"
    else -> "每 ${intervalMin / 60} 小时 ${intervalMin % 60} 分"
}

/** 导入设置表单收集到的元信息。 */
data class SubMeta(
    val name: String,
    val desc: String,
    val kind: String,
    val url: String = "",
    val ua: String = "",
    val intervalMin: Int = 0,
)

/**
 * 多订阅档案：每份订阅独立存一个 yaml，索引放 index.json，
 * 当前生效的那份在隧道运行期间解密进 config.yaml（见 [RuntimeConfig]）。
 *
 * 落盘加密（v0.5.1 起）：订阅文件用 Keystore AES-GCM 加密（"SPG1" 魔数密文），
 * index.json 里的订阅 URL / UA 同样密文保存；旧版本遗留的明文文件在 [migrate] 中原地加密。
 */
object SubscriptionStore {

    const val KIND_REMOTE = "remote"
    const val KIND_LOCAL = "local"

    private const val TAG = "SiphonSubs"
    private const val DIR = "subscriptions"
    private const val INDEX = "index.json"
    private const val KEY_ACTIVE = "active_subscription"
    // 版本号统一来源：app/build.gradle.kts 的 versionName（经 BuildConfig 注入）
    private val DEFAULT_UA = "SiphonGe/${BuildConfig.VERSION_NAME} (Android)"

    private fun dir(ctx: Context): File = File(ctx.filesDir, DIR).apply { if (!exists()) mkdirs() }

    private fun indexFile(ctx: Context) = File(dir(ctx), INDEX)

    fun fileOf(ctx: Context, id: String): File = File(dir(ctx), "$id.yaml")

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(SiphonVpnService.PREFS, Context.MODE_PRIVATE)

    fun activeId(ctx: Context): String = prefs(ctx).getString(KEY_ACTIVE, "").orEmpty()

    fun setActive(ctx: Context, id: String) {
        prefs(ctx).edit().putString(KEY_ACTIVE, id).apply()
    }

    private fun decodeField(o: JSONObject, key: String): String {
        val raw = o.optString(key, "")
        if (raw.isEmpty()) return ""
        if (o.optInt("enc", 0) != 1) return raw // 旧版明文索引
        return runCatching { Vault.decryptText(raw) }.getOrElse {
            Log.w(TAG, "decrypt field $key failed: ${it.javaClass.simpleName}")
            ""
        }
    }

    @Synchronized
    fun load(ctx: Context): List<Subscription> {
        val f = indexFile(ctx)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                if (id.isBlank() || !fileOf(ctx, id).exists()) return@mapNotNull null
                val added = o.optLong("addedAt")
                Subscription(
                    id = id,
                    name = o.optString("name", "订阅"),
                    proxies = o.optInt("proxies"),
                    groups = o.optInt("groups"),
                    rules = o.optInt("rules"),
                    addedAt = added,
                    desc = o.optString("desc", ""),
                    kind = o.optString("kind", KIND_LOCAL),
                    url = decodeField(o, "url"),
                    ua = decodeField(o, "ua"),
                    intervalMin = o.optInt("intervalMin", 0),
                    updatedAt = o.optLong("updatedAt", added),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun active(ctx: Context): Subscription? {
        val id = activeId(ctx)
        if (id.isBlank()) return null
        return load(ctx).firstOrNull { it.id == id }
    }

    @Synchronized
    private fun save(ctx: Context, list: List<Subscription>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("proxies", s.proxies)
                    put("groups", s.groups)
                    put("rules", s.rules)
                    put("addedAt", s.addedAt)
                    put("desc", s.desc)
                    put("kind", s.kind)
                    // 订阅链接与 UA 视为凭据：Keystore 加密后只存密文
                    put("url", Vault.encryptText(s.url))
                    put("ua", Vault.encryptText(s.ua))
                    put("enc", 1)
                    put("intervalMin", s.intervalMin)
                    put("updatedAt", s.updatedAt)
                }
            )
        }
        runCatching { indexFile(ctx).writeText(arr.toString()) }
    }

    /**
     * 旧版明文数据迁移：订阅文件就地加密；index.json 重新以密文保存 url/ua。
     * 幂等，可重复调用。
     */
    @Synchronized
    fun migrate(ctx: Context) {
        runCatching {
            var indexNeedsRewrite = false
            val idx = indexFile(ctx)
            if (idx.exists()) {
                val arr = runCatching { JSONArray(idx.readText()) }.getOrNull()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        if (o.optInt("enc", 0) != 1) indexNeedsRewrite = true
                    }
                }
            }
            val list = load(ctx)
            var encCount = 0
            list.forEach { s ->
                val f = fileOf(ctx, s.id)
                if (f.exists() && !Vault.isEncrypted(f)) {
                    Vault.writeEncrypted(f, f.readBytes())
                    encCount++
                }
            }
            if (indexNeedsRewrite) save(ctx, list)
            if (encCount > 0 || indexNeedsRewrite) {
                Log.i(TAG, "vault migrate: encrypted $encCount subscription files, indexRewritten=$indexNeedsRewrite")
            }
        }.onFailure { Log.w(TAG, "vault migrate failed: ${it.javaClass.simpleName}") }
    }

    /**
     * 「验证」的产物：已经抓取、解析好并加密落在缓存里。
     * 确认导入时直接搬走这个文件，不用再拉一次网络。
     */
    class ProbeResult(
        val proxies: Int,
        val groups: Int,
        val rules: Int,
        val tmp: File,
    )

    /** 抓一段远端订阅文本。Kotlin 侧直连（App 本身被排除在 VPN 外），能带自定义 UA。 */
    fun fetch(url: String, ua: String): String {
        val clean = url.trim()
        val conn = (URL(clean).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", ua.ifBlank { DEFAULT_UA })
            setRequestProperty("Accept", "*/*")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("拉取订阅失败：HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** 把一段配置文本解析到临时文件（随即加密），失败当场清掉。 */
    fun probeText(ctx: Context, raw: String): ProbeResult {
        val tmp = File.createTempFile("sub_probe_", ".yaml", ctx.cacheDir)
        try {
            Bridge.importConfig(raw, tmp.absolutePath)
            val s = summaryOf(tmp)
            if (s[0] <= 0) {
                throw IllegalStateException("没有解析出任何节点，请检查地址是否有效")
            }
            // 校验完立刻加密暂存：探测临时文件不长期保留明文凭据
            val plain = tmp.readBytes()
            Vault.writeEncrypted(tmp, plain)
            return ProbeResult(s[0], s[1], s[2], tmp)
        } catch (e: Throwable) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    /** 先下载再解析，给远端订阅的「校验」步骤用。 */
    fun probeRemote(ctx: Context, url: String, ua: String): ProbeResult =
        probeText(ctx, fetch(url, ua))

    /** 把验证通过的临时文件（密文）正式收编成一份订阅。 */
    @Synchronized
    fun commit(ctx: Context, p: ProbeResult, meta: SubMeta): Subscription {
        val list = load(ctx)
        val id = newId()
        val target = fileOf(ctx, id)
        p.tmp.copyTo(target, overwrite = true)
        runCatching { p.tmp.delete() }
        val now = System.currentTimeMillis()
        val sub = Subscription(
            id = id,
            name = meta.name.ifBlank { "订阅 ${list.size + 1}" },
            proxies = p.proxies,
            groups = p.groups,
            rules = p.rules,
            addedAt = now,
            desc = meta.desc,
            kind = meta.kind,
            url = meta.url,
            ua = meta.ua,
            intervalMin = meta.intervalMin.coerceAtLeast(0),
            updatedAt = now,
        )
        save(ctx, list + sub)
        Log.i(TAG, "commit subscription id=$id kind=${sub.kind} nodes=${sub.proxies}")
        return sub
    }

    /** 重新拉一遍远端订阅，覆盖原文件。失败抛异常，不动已有内容。 */
    fun refresh(ctx: Context, sub: Subscription): Subscription {
        if (sub.kind != KIND_REMOTE || sub.url.isBlank()) return sub
        // 网络下载与解析在锁外进行，避免长时间阻塞其他订阅读写。
        val p = probeRemote(ctx, sub.url, sub.ua)
        return synchronized(this) {
            val target = fileOf(ctx, sub.id)
            try {
                p.tmp.copyTo(target, overwrite = true)
            } finally {
                runCatching { p.tmp.delete() }
            }
            val fresh = sub.copy(
                proxies = p.proxies,
                groups = p.groups,
                rules = p.rules,
                updatedAt = System.currentTimeMillis(),
            )
            save(ctx, load(ctx).map { if (it.id == sub.id) fresh else it })
            Log.i(TAG, "refresh subscription id=${sub.id} nodes=${fresh.proxies}")
            fresh
        }
    }

    /** 哪些订阅到点该刷了（只在「概览」活着时用，不追求后台精准）。 */
    fun dueForRefresh(ctx: Context, now: Long = System.currentTimeMillis()): List<Subscription> =
        load(ctx).filter {
            it.kind == KIND_REMOTE &&
                it.url.isNotBlank() &&
                it.intervalMin > 0 &&
                now - it.updatedAt >= it.intervalMin * 60_000L
        }

    /** 改元信息（名字、描述、间隔）。 */
    @Synchronized
    fun updateMeta(ctx: Context, id: String, block: (Subscription) -> Subscription) {
        save(ctx, load(ctx).map { if (it.id == id) block(it) else it })
    }

    /**
     * 激活订阅。
     * [materialize] = true（隧道运行中）：解密内容原子写入内核读取的 config.yaml 后热重载立即生效；
     * [materialize] = false（未连接）：只记录激活项，不落明文——下次连接时由 [RuntimeConfig.materializeActive] 解密生成。
     */
    @Synchronized
    fun activate(ctx: Context, sub: Subscription, configFile: File, materialize: Boolean = true): Boolean {
        val src = fileOf(ctx, sub.id)
        if (!src.exists()) return false
        if (!materialize) {
            setActive(ctx, sub.id)
            Log.i(TAG, "activate subscription id=${sub.id} (deferred, vault only)")
            return true
        }
        return runCatching {
            val plain = Vault.readDecrypted(src)
            // 唯一临时名，避免与 MCP/内核热重载并发写 config.yaml 时互相覆盖 .tmp。
            val tmp = File.createTempFile(configFile.name + ".", ".tmp", configFile.parentFile)
            try {
                tmp.writeBytes(plain)
                if (!tmp.renameTo(configFile)) {
                    configFile.writeBytes(plain)
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
            setActive(ctx, sub.id)
            Log.i(TAG, "activate subscription id=${sub.id} (${plain.size} bytes)")
            true
        }.getOrElse { e ->
            Log.e(TAG, "activate failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /** 删除订阅，返回删除的订阅里是否包含当前激活项。 */
    fun remove(ctx: Context, id: String, configFile: File? = null): Boolean =
        removeMany(ctx, setOf(id), configFile)

    /**
     * 批量删除订阅（支持包含当前激活项）：
     * 索引与加密文件同步移除；若删掉了激活项，清空激活标记并删除运行时明文 config.yaml，
     * 同时清理订阅校验遗留的临时文件，避免已删除订阅的明文残留。
     */
    @Synchronized
    fun removeMany(ctx: Context, ids: Set<String>, configFile: File? = null): Boolean {
        if (ids.isEmpty()) return false
        val all = load(ctx)
        val wasActive = activeId(ctx).let { it.isNotBlank() && it in ids }
        save(ctx, all.filterNot { it.id in ids })
        ids.forEach { id -> runCatching { fileOf(ctx, id).delete() } }
        // 兜底清理不在索引里的残留 .yaml（写入中断等极端情况）
        ids.forEach { id -> runCatching { File(dir(ctx), "$id.yaml").delete() } }
        if (wasActive) {
            setActive(ctx, "")
            if (configFile != null) runCatching { if (configFile.exists()) configFile.delete() }
        }
        runCatching {
            ctx.cacheDir.listFiles { f -> f.isFile && f.name.startsWith("sub_probe_") }?.forEach { it.delete() }
        }
        return wasActive
    }

    /** 首次升级时，把已经在用的 config.yaml 登记成一份订阅（加密存档），免得用户丢档。 */
    @Synchronized
    fun ensureMigrated(ctx: Context, configFile: File) {
        if (load(ctx).isNotEmpty()) return
        if (!configFile.exists()) return
        val s = summaryOf(configFile)
        if (s[0] <= 0) return // 默认直连模板，不登记
        val id = "legacy"
        runCatching { Vault.writeEncrypted(fileOf(ctx, id), configFile.readBytes()) }
        save(
            ctx,
            listOf(
                Subscription(
                    id = id,
                    name = "原有配置",
                    proxies = s[0],
                    groups = s[1],
                    rules = s[2],
                    addedAt = configFile.lastModified(),
                    desc = "升级前已经在用的配置",
                    kind = KIND_LOCAL,
                )
            )
        )
        setActive(ctx, id)
    }

    private fun newId(): String =
        System.currentTimeMillis().toString(36) + (1000..9999).random()

    private fun summaryOf(f: File): IntArray = runCatching {
        val o = JSONObject(Bridge.configSummary(f.absolutePath))
        intArrayOf(o.optInt("proxies"), o.optInt("groups"), o.optInt("rules"))
    }.getOrDefault(intArrayOf(0, 0, 0))

    fun nameOfUrl(url: String, ordinal: Int): String {
        val host = runCatching { java.net.URI(url.trim()).host.orEmpty() }.getOrDefault("")
        return if (host.isNotBlank()) host.removePrefix("www.") else "订阅 $ordinal"
    }
}