package com.hagimelab.siphon

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 一次可用的 GitHub Release 更新信息。 */
data class UpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val tag: String,
    val title: String,
    val notes: String,
    val releaseUrl: String,
    val publishedAt: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
)

/**
 * 应用内更新：读取 GitHub 最新 Release（tag / 更新日志 / APK 资产），下载到私有缓存，
 * 通过 FileProvider 拉起系统安装器覆盖安装。
 *
 * 覆盖安装不会清除应用数据目录，因此已导入的订阅（files/subscriptions 加密库）、
 * 设置与 Keystore 密钥都会保留；前提是 APK 使用与当前安装包相同的签名。
 */
object Updater {
    const val OWNER = "HagimeLab"
    const val REPO = "SiphonGe-Android"
    const val LATEST_API = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"

    private const val UA = "SiphonGe-Android-Updater"

    fun currentVersion(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME

    /** 语义化版本比较：忽略前缀 v，按数字段逐位比较；返回 >0 表示 a 比 b 新。 */
    fun compareVersion(a: String, b: String): Int {
        fun parts(s: String): List<Int> =
            s.trim().removePrefix("v").removePrefix("V")
                .split(Regex("[^0-9]+"))
                .filter { it.isNotEmpty() }
                .map { it.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    /**
     * 解析 GitHub /releases/latest 的响应。无 APK 资产或版本不高于当前版本时返回 null。
     * 抽成纯函数便于单测与排错。
     */
    fun parseUpdate(json: String, currentVersion: String): UpdateInfo? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (o.optString("message").isNotBlank() && o.optString("tag_name").isBlank()) return null
        val tag = o.optString("tag_name").trim()
        if (tag.isBlank()) return null
        val latest = tag.removePrefix("v").removePrefix("V")
        if (compareVersion(latest, currentVersion) <= 0) return null

        val assets = o.optJSONArray("assets")
        var apkUrl = ""
        var apkName = ""
        var apkSize = 0L
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                val url = a.optString("browser_download_url")
                if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
                // 如果同时提供 arm64 / 其他 ABI，优先 arm64 包
                if (apkUrl.isBlank() || name.contains("arm64", ignoreCase = true)) {
                    apkUrl = url
                    apkName = name
                    apkSize = a.optLong("size", 0L)
                    if (name.contains("arm64", ignoreCase = true)) break
                }
            }
        }
        if (apkUrl.isBlank()) return null

        return UpdateInfo(
            currentVersion = currentVersion,
            latestVersion = latest,
            tag = tag,
            title = o.optString("name").ifBlank { "SiphonGe $tag" },
            notes = o.optString("body").trim(),
            releaseUrl = o.optString("html_url"),
            publishedAt = o.optString("published_at"),
            apkUrl = apkUrl,
            apkName = apkName,
            apkSize = apkSize,
        )
    }

    /** 检查 GitHub 最新 Release；有更新返回 UpdateInfo，否则 null。网络/解析错误会抛出。 */
    fun checkForUpdate(context: Context): UpdateInfo? {
        val current = currentVersion(context)
        val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "$UA/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IllegalStateException("GitHub 返回 HTTP $code")
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parseUpdate(text, current)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** 下载更新 APK 到 cacheDir/updates/，返回本地文件。失败会清理半成品并抛出。 */
    fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): File {
        val dir = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }
        // 简单清理旧版本残留
        runCatching {
            dir.listFiles()?.forEach { if (it.isFile && it.name != info.apkName) it.delete() }
        }
        val safeName = info.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "SiphonGe-update.apk" }
        val target = File(dir, safeName)
        val part = File(dir, "$safeName.part")
        val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "$UA/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("下载安装包失败：HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: info.apkSize
            if (part.exists()) part.delete()
            var done = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (done - lastReport >= 128 * 1024 || done == total) {
                            lastReport = done
                            onProgress(done, total)
                        }
                    }
                    output.flush()
                }
            }
            if (done <= 0L) throw IllegalStateException("下载的安装包为空")
            if (info.apkSize > 0L && done != info.apkSize) {
                throw IllegalStateException("安装包大小不匹配（$done / ${info.apkSize}）")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            onProgress(done, total.coerceAtLeast(done))
            return target
        } catch (e: Throwable) {
            runCatching { part.delete() }
            throw e
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** 打开本应用的「安装未知应用」授权页。 */
    fun openUnknownSourcesSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /** 拉起系统安装器覆盖安装（保留应用数据与订阅）。 */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}