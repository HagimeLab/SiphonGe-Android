package com.hagimelab.siphon

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import bridge.ProcLookup
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * M4.1 规则级按应用分流：把 TUN 侧连接的源/目的端点交给
 * ConnectivityManager.getConnectionOwnerUid 反查所属 uid，再映射成包名供内核
 * PROCESS-NAME / PROCESS-PATH 规则使用。
 *
 * - 仅 API 29+ 可用；低版本、系统异常、连接已消失一律返回 -1 / 空串，
 *   内核侧自动降级为“无进程信息”，不影响其余分流逻辑。
 * - uid → 包名在进程内缓存（同一 uid 的包名在进程生命周期内不会变）。
 * - 调用发生在 Go 数据面协程里，异常绝不能外抛，否则会打断连接建立。
 */
class AppProcLookup(context: Context) : ProcLookup {

    private val app = context.applicationContext
    private val cm: ConnectivityManager? = app.getSystemService(ConnectivityManager::class.java)
    private val pkgCache = ConcurrentHashMap<Int, String>()

    override fun packageName(uid: Int): String {
        if (uid < 0) return ""
        pkgCache[uid]?.let { return it }
        val result = runCatching {
            app.packageManager.getPackagesForUid(uid)?.firstOrNull().orEmpty()
        }
        // PackageManager 瞬态异常（如 DeadObjectException）不写负缓存，下次仍可恢复查询
        if (result.isFailure) return ""
        val name = result.getOrDefault("")
        // 负结果（该 uid 确实无包）才缓存；容量有上限，避免长期运行无限增长
        if (pkgCache.size >= MAX_PKG_CACHE) pkgCache.clear()
        pkgCache[uid] = name
        return name
    }

    override fun ownerUID(
        udp: Boolean,
        srcIP: String,
        srcPort: Int,
        dstIP: String,
        dstPort: Int,
    ): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        val manager = cm ?: return -1
        if (srcIP.isBlank() || dstIP.isBlank()) return -1
        if (srcPort !in 0..65535 || dstPort !in 0..65535) return -1
        return runCatching {
            val protocol = if (udp) IPPROTO_UDP else IPPROTO_TCP
            val local = InetSocketAddress(InetAddress.getByName(srcIP), srcPort)
            val remote = InetSocketAddress(InetAddress.getByName(dstIP), dstPort)
            manager.getConnectionOwnerUid(protocol, local, remote)
        }.getOrDefault(-1)
    }

    private companion object {
        const val IPPROTO_TCP = 6
        const val IPPROTO_UDP = 17
        const val MAX_PKG_CACHE = 512
    }
}