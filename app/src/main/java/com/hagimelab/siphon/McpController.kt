package com.hagimelab.siphon

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import bridge.Bridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal class McpToolException(message: String) : Exception(message)

/**
 * MCP 工具的实际执行层：全部复用 App 现有订阅保险库、RuntimeConfig 与内核 Bridge，
 * 不引入第二套配置/路由状态。
 *
 * 并发策略：
 *  - 只读查询（status / subscriptionList / nodeList）不加全局锁，避免慢操作阻塞状态查询；
 *  - 状态变更（subscriptionSwitch / nodeSelect / setMode）在 [mutationLock] 内串行；
 *  - proxySwitch 的等待循环不持锁，仅串行化服务编排本身。
 */
internal object McpController {
    private const val TAG = "SiphonMcp"

    private data class CachedInspect(val stamp: String, val data: JSONObject)

    private val cache = HashMap<String, CachedInspect>()
    private val mutationLock = Any()

    // ---------------------------------------------------------------------
    // 状态与开关
    // ---------------------------------------------------------------------

    fun status(ctx: Context): JSONObject {
        val st = VpnStateHolder.state.value
        val running = SiphonVpnService.running || st.running
        val subs = SubscriptionStore.load(ctx)
        val active = SubscriptionStore.active(ctx)
        val summaryObj = RuntimeConfig.summary(ctx)
            .takeIf { it.isNotBlank() }
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
        return JSONObject().apply {
            put("ok", true)
            put("running", running)
            put("desired_running", st.desiredRunning)
            put("connecting", st.connecting)
            put("message", st.message)
            put("last_error", st.lastError.ifBlank { SiphonVpnService.lastError })
            put("subscription_count", subs.size)
            put("active_subscription", active?.let {
                JSONObject().apply {
                    put("id", it.id)
                    put("name", it.name)
                    put("proxies", it.proxies)
                    put("groups", it.groups)
                    put("rules", it.rules)
                }
            } ?: JSONObject.NULL)
            put("mode", currentMode(ctx, running))
            put("config_summary", summaryObj ?: JSONObject.NULL)
        }
    }

    fun proxySwitch(ctx: Context, action: String, waitSeconds: Int = 5): JSONObject {
        // 只在「下发指令」的短临界区内串行；等待状态收敛不持锁，避免阻塞状态查询与其他变更。
        val prepared = synchronized(mutationLock) { prepareProxySwitch(ctx, action) }
        if (prepared.result != null) return prepared.result
        val waitMs = waitSeconds.coerceIn(0, 15) * 1000L
        val deadline = SystemClock.elapsedRealtime() + waitMs
        if (prepared.wantOn) {
            while (SystemClock.elapsedRealtime() < deadline) {
                val cur = VpnStateHolder.state.value
                if (SiphonVpnService.running || cur.running) break
                val failed = !cur.connecting && (cur.lastError.isNotBlank() || SiphonVpnService.lastError.isNotBlank())
                if (failed) break
                runCatching { Thread.sleep(100) }
            }
            val after = VpnStateHolder.state.value
            val nowRunning = SiphonVpnService.running || after.running
            val lastErr = after.lastError.ifBlank { SiphonVpnService.lastError }
            return JSONObject().apply {
                put("ok", nowRunning)
                put("accepted", true)
                put("running", nowRunning)
                put("connecting", after.connecting)
                put("message", if (nowRunning) {
                    "代理已开启"
                } else if (lastErr.isNotBlank()) {
                    lastErr
                } else {
                    "连接请求已下发，仍在启动中，可用 proxy_status 查询"
                })
                if (!nowRunning && lastErr.isNotBlank()) put("error", lastErr)
            }
        }
        while (SystemClock.elapsedRealtime() < deadline) {
            if (!SiphonVpnService.running && !VpnStateHolder.state.value.running) break
            runCatching { Thread.sleep(100) }
        }
        val nowRunning = SiphonVpnService.running || VpnStateHolder.state.value.running
        return JSONObject().apply {
            put("ok", !nowRunning)
            put("accepted", true)
            put("running", nowRunning)
            put("message", if (nowRunning) "断开请求已下发，仍在关闭中，可用 proxy_status 查询" else "代理已关闭")
        }
    }

    private data class ProxySwitchPrep(val result: JSONObject? = null, val wantOn: Boolean = false)

    /** 必须在 [mutationLock] 内调用：校验前置条件并下发启停指令，不等待状态收敛。 */
    private fun prepareProxySwitch(ctx: Context, action: String): ProxySwitchPrep {
        val act = action.trim().lowercase(Locale.US)
        val st = VpnStateHolder.state.value
        val live = SiphonVpnService.running || st.running
        val wantOn = when (act) {
            "on", "start", "enable", "true" -> true
            "off", "stop", "disable", "false" -> false
            "toggle" -> !(live || st.desiredRunning || st.connecting)
            else -> throw McpToolException("action 仅支持 on / off / toggle")
        }
        if (wantOn) {
            if (live) {
                return ProxySwitchPrep(status(ctx).put("message", "代理已处于开启状态"), true)
            }
            if (SubscriptionStore.active(ctx.applicationContext) == null) {
                return ProxySwitchPrep(JSONObject().apply {
                    put("ok", false)
                    put("accepted", false)
                    put("running", false)
                    put("error", SiphonVpnService.MSG_NO_SUBSCRIPTION)
                    put("message", SiphonVpnService.MSG_NO_SUBSCRIPTION)
                }, true)
            }
            val consent = runCatching { VpnService.prepare(ctx.applicationContext) }.getOrNull()
            if (consent != null) {
                val requested = openAppForConsent(ctx)
                // Android 10+ 后台启动 Activity 可能被系统静默拦截，补一条可点击通知作为可靠入口。
                val notified = postConsentNotification(ctx)
                return ProxySwitchPrep(JSONObject().apply {
                    put("ok", false)
                    put("needs_vpn_consent", true)
                    // 只是"已请求"拉起 Activity；后台启动限制下不保证界面真的弹出。
                    put("opened_app_requested", requested)
                    put("consent_notification_posted", notified)
                    put("message", "尚未授权 VPN，请点击通知或手动打开 SiphonGe，在系统弹窗中允许后重试")
                }, true)
            }
            VpnStateHolder.update {
                it.copy(
                    desiredRunning = true,
                    connecting = true,
                    message = "MCP 请求连接…",
                    lastError = "",
                )
            }
            val err = sendServiceAction(ctx, SiphonVpnService.ACTION_START)
            if (err != null) {
                VpnStateHolder.update {
                    it.copy(desiredRunning = false, connecting = false, message = "未连接", lastError = err)
                }
                return ProxySwitchPrep(JSONObject().apply {
                    put("ok", false)
                    put("error", err)
                    put("message", "拉起 VPN 服务失败：$err")
                }, true)
            }
            return ProxySwitchPrep(null, true)
        }
        if (!live && !st.desiredRunning && !st.connecting) {
            return ProxySwitchPrep(status(ctx).put("message", "代理已处于关闭状态"), false)
        }
        VpnStateHolder.update {
            it.copy(
                desiredRunning = false,
                connecting = false,
                message = if (it.running) "正在断开…" else "已断开",
            )
        }
        val err = sendServiceAction(ctx, SiphonVpnService.ACTION_STOP)
        if (err != null) {
            return ProxySwitchPrep(JSONObject().apply {
                put("ok", false)
                put("error", err)
                put("message", "发送断开指令失败：$err")
            }, false)
        }
        return ProxySwitchPrep(null, false)
    }

    fun setMode(ctx: Context, modeArg: String?): JSONObject {
        if (modeArg.isNullOrBlank()) {
            val running = SiphonVpnService.running || VpnStateHolder.state.value.running
            return JSONObject().apply {
                put("ok", true)
                put("mode", currentMode(ctx, running))
            }
        }
        val mode = modeArg.trim().lowercase(Locale.US)
        if (mode !in setOf("rule", "global", "direct")) {
            throw McpToolException("mode 仅支持 rule / global / direct")
        }
        synchronized(mutationLock) {
            val running = SiphonVpnService.running || VpnStateHolder.state.value.running
            if (running) {
                // 先切换内核，成功后才落盘偏好，避免内核失败但下次启动悄悄使用新模式。
                val err = runCatching { Bridge.setMode(mode) }.exceptionOrNull()
                if (err != null) throw McpToolException("切换路由模式失败：${err.message ?: err.javaClass.simpleName}")
            }
            ctx.applicationContext
                .getSharedPreferences(SiphonVpnService.PREFS, Context.MODE_PRIVATE)
                .edit().putString(SiphonVpnService.KEY_MODE, mode).apply()
            return JSONObject().apply {
                put("ok", true)
                put("mode", mode)
                put("applied", running)
                put("message", if (running) "路由模式已切换为 $mode" else "已保存路由模式 $mode，下次连接时生效")
            }
        }
    }

    private fun currentMode(ctx: Context, running: Boolean): String {
        if (running) {
            runCatching { Bridge.mode() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return ctx.applicationContext
            .getSharedPreferences(SiphonVpnService.PREFS, Context.MODE_PRIVATE)
            .getString(SiphonVpnService.KEY_MODE, "rule") ?: "rule"
    }

    private fun sendServiceAction(ctx: Context, action: String): String? = runCatching {
        val i = Intent(ctx.applicationContext, SiphonVpnService::class.java).setAction(action)
        ContextCompat.startForegroundService(ctx.applicationContext, i)
    }.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }

    private fun openAppForConsent(ctx: Context): Boolean = runCatching {
        val intent = Intent(ctx.applicationContext, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_AUTO_CONNECT, true)
        }
        ctx.applicationContext.startActivity(intent)
    }.isSuccess

    private fun postConsentNotification(ctx: Context): Boolean = runCatching {
        val app = ctx.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(McpService.CHANNEL) == null) {
            nm.createNotificationChannel(
                android.app.NotificationChannel(
                    McpService.CHANNEL,
                    "SiphonGe MCP",
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        if (!nm.areNotificationsEnabled()) return@runCatching false
        val pi = PendingIntent.getActivity(
            app,
            2,
            Intent(app, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_AUTO_CONNECT, true)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val noti = NotificationCompat.Builder(app, McpService.CHANNEL)
            .setContentTitle("SiphonGe 需要 VPN 授权")
            .setContentText("外部 Agent 请求开启代理，点击打开应用完成系统授权")
            .setSmallIcon(R.drawable.ic_mascot_line)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(McpService.CONSENT_NOTI_ID, noti)
        true
    }.getOrDefault(false)

    // ---------------------------------------------------------------------
    // 订阅与节点
    // ---------------------------------------------------------------------

    fun subscriptionList(ctx: Context): JSONObject {
        val list = SubscriptionStore.load(ctx)
        val activeId = SubscriptionStore.activeId(ctx)
        val arr = JSONArray()
        for (sub in list) {
            arr.put(JSONObject().apply {
                put("id", sub.id)
                put("name", sub.name)
                put("kind", sub.kind)
                put("proxies", sub.proxies)
                put("groups", sub.groups)
                put("rules", sub.rules)
                put("active", sub.id == activeId)
                put("description", sub.desc)
                put("added_at", sub.addedAt)
                put("updated_at", sub.updatedAt)
            })
        }
        return JSONObject().apply {
            put("count", list.size)
            put("active_id", activeId)
            put("subscriptions", arr)
        }
    }

    private fun resolveSubscription(ctx: Context, query: String): Subscription {
        val q = query.trim()
        if (q.isEmpty()) throw McpToolException("subscription 不能为空")
        val all = SubscriptionStore.load(ctx)
        val byId = all.firstOrNull { it.id == q }
        if (byId != null) return byId
        val byName = all.filter { it.name.equals(q, ignoreCase = true) }
        if (byName.size == 1) return byName[0]
        if (byName.size > 1) {
            throw McpToolException("存在多个同名订阅「$q」，请改用订阅 ID：" + byName.joinToString(", ") { it.id })
        }
        throw McpToolException("未找到订阅「$q」，可调用 subscription_list 查看全部订阅")
    }

    fun subscriptionSwitch(ctx: Context, query: String): JSONObject = synchronized(mutationLock) {
        val sub = resolveSubscription(ctx, query)
        val running = SiphonVpnService.running || VpnStateHolder.state.value.running
        val configFile = SiphonVpnService.configFile(ctx.filesDir)
        val previousActiveId = SubscriptionStore.activeId(ctx)
        val previousSub = if (previousActiveId.isNotBlank() && previousActiveId != sub.id) {
            SubscriptionStore.load(ctx).firstOrNull { it.id == previousActiveId }
        } else {
            null
        }
        val ok = SubscriptionStore.activate(ctx, sub, configFile, materialize = running)
        if (!ok) throw McpToolException("切换失败：订阅文件缺失或无法解密")
        var reloadError: String? = null
        var rolledBack = false
        if (running) {
            val err = runCatching { Bridge.reloadConfig() }.exceptionOrNull()
            if (err != null) {
                val raw = err.message ?: err.javaClass.simpleName
                if (previousSub != null) {
                    rolledBack = runCatching {
                        SubscriptionStore.activate(ctx, previousSub, configFile, materialize = true) &&
                            runCatching { Bridge.reloadConfig() }.isSuccess
                    }.getOrDefault(false)
                    if (rolledBack) notifyServiceReload(ctx)
                }
                reloadError = if (rolledBack) "$raw（已回滚到原订阅）" else "$raw（回滚原订阅失败，请手动重新选择订阅）"
            } else {
                notifyServiceReload(ctx)
            }
        }
        val effective = if (rolledBack && previousSub != null) previousSub else sub
        return JSONObject().apply {
            put("ok", reloadError == null)
            put("active_id", effective.id)
            put("name", effective.name)
            put("running", running)
            put("reloaded", running && reloadError == null)
            put("rolled_back", rolledBack)
            if (reloadError != null) {
                put("error", if (rolledBack) "热重载失败，已回滚到原订阅：$reloadError" else "已切换但热重载失败：$reloadError")
            }
            put("message", when {
                !running -> "已切换到「${effective.name}」，下次连接生效"
                reloadError == null -> "已切换到「${effective.name}」并热重载生效"
                rolledBack -> "热重载失败，已回滚到原订阅「${effective.name}」：$reloadError"
                else -> "已切换但热重载失败，且回滚失败，请手动重新选择订阅：$reloadError"
            })
            put("groups", if (running && reloadError == null) runtimeGroupBriefs() else JSONArray())
        }
    }

    fun nodeList(ctx: Context, subscriptionQuery: String?): JSONObject {
        val all = SubscriptionStore.load(ctx)
        val activeId = SubscriptionStore.activeId(ctx)
        val targets = if (subscriptionQuery.isNullOrBlank()) all else listOf(resolveSubscription(ctx, subscriptionQuery))
        val arr = JSONArray()
        for (sub in targets) {
            val info = inspectSubscription(ctx, sub)
            arr.put(JSONObject().apply {
                put("id", sub.id)
                put("name", sub.name)
                put("active", sub.id == activeId)
                put("proxies", info.optJSONArray("proxies") ?: JSONArray())
                put("groups", info.optJSONArray("groups") ?: JSONArray())
                put("rules", info.optInt("rules", sub.rules))
            })
        }
        return JSONObject().apply {
            put("active_id", activeId)
            put("subscription_count", arr.length())
            put("subscriptions", arr)
        }
    }

    fun nodeSelect(ctx: Context, nodeArg: String, subscriptionQuery: String?, groupArg: String?): JSONObject =
        synchronized(mutationLock) {
            val node = nodeArg.trim()
            if (node.isEmpty()) throw McpToolException("node 不能为空")
            val all = SubscriptionStore.load(ctx)
            if (all.isEmpty()) throw McpToolException("尚未导入任何订阅，请先在 App 中导入订阅")
            val activeId = SubscriptionStore.activeId(ctx)

            val candidates: List<Subscription> = if (!subscriptionQuery.isNullOrBlank()) {
                listOf(resolveSubscription(ctx, subscriptionQuery))
            } else {
                val matching = all.filter { McpSelectionPlanner.containsNode(inspectSubscription(ctx, it), node) }
                if (matching.isEmpty()) {
                    throw McpToolException("所有已导入订阅中都没有名为「$node」的节点，请先调用 node_list 查看准确节点名")
                }
                if (matching.size == 1) {
                    matching
                } else {
                    matching.firstOrNull { it.id == activeId }?.let { listOf(it) }
                        ?: throw McpToolException(
                            "多个订阅包含同名节点「$node」，请指定 subscription：" +
                                matching.joinToString(", ") { "${it.name}(${it.id})" }
                        )
                }
            }
            val sub = candidates[0]
            val info = inspectSubscription(ctx, sub)
            if (!McpSelectionPlanner.containsNode(info, node)) {
                throw McpToolException("订阅「${sub.name}」中不存在节点「$node」，请先调用 node_list 查看")
            }
            // 先用离线配置校验节点与分组（包括嵌套分组），避免切换订阅后才发现参数错误。
            val offlinePlan = McpSelectionPlanner.plan(info.optJSONArray("groups"), node, groupArg)

            val running = SiphonVpnService.running || VpnStateHolder.state.value.running
            val configFile = SiphonVpnService.configFile(ctx.filesDir)
            val wasActive = sub.id == activeId
            val previousSub = if (!wasActive) {
                SubscriptionStore.load(ctx).firstOrNull { it.id == activeId }
            } else {
                null
            }
            if (!wasActive) {
                val ok = SubscriptionStore.activate(ctx, sub, configFile, materialize = running)
                if (!ok) throw McpToolException("激活订阅「${sub.name}」失败：文件缺失或无法解密")
                if (running) {
                    val err = runCatching { Bridge.reloadConfig() }.exceptionOrNull()
                    if (err != null) {
                        val raw = err.message ?: err.javaClass.simpleName
                        val restored = previousSub != null && runCatching {
                            SubscriptionStore.activate(ctx, previousSub, configFile, materialize = true) &&
                                runCatching { Bridge.reloadConfig() }.isSuccess
                        }.getOrDefault(false)
                        if (restored) notifyServiceReload(ctx)
                        throw McpToolException(
                            "切换到订阅「${sub.name}」后热重载失败：$raw" +
                                if (restored) "（已回滚到原订阅）" else "（回滚原订阅失败，请手动重新选择订阅）"
                        )
                    }
                    notifyServiceReload(ctx)
                }
            }

            if (running) {
                val groupsBefore = runtimeGroups()
                val primary = runCatching { Bridge.primaryGroup() }.getOrDefault("")
                val runtimePlan = try {
                    McpSelectionPlanner.plan(groupsBefore, node, groupArg, primary.ifBlank { null })
                } catch (e: McpToolException) {
                    rollbackSubscriptionSwitch(ctx, configFile, wasActive, previousSub)
                    throw e
                }
                if (runtimePlan.steps.isEmpty()) {
                    rollbackSubscriptionSwitch(ctx, configFile, wasActive, previousSub)
                    throw McpToolException("当前运行配置中没有可选择的策略组，无法立即切换节点")
                }
                val applied = ArrayList<SelectionStep>()
                try {
                    for (step in runtimePlan.steps) {
                        applied.add(step)
                        // gomobile 绑定：Go 的非 nil error 会抛异常，成功无返回值（Unit）
                        Bridge.selectProxy(step.group, step.member)
                    }
                } catch (e: Throwable) {
                    rollbackRuntimeSteps(groupsBefore, applied)
                    rollbackSubscriptionSwitch(ctx, configFile, wasActive, previousSub)
                    if (e is McpToolException) throw e
                    throw McpToolException("切换节点失败：${e.message ?: e.javaClass.simpleName}")
                }
                val after = runtimeGroups()
                val now = McpSelectionPlanner.resolveLeaf(after, runtimePlan.targetGroup).ifBlank { node }
                val primaryNow = McpSelectionPlanner.resolveLeaf(after, primary)
                JSONObject().apply {
                    put("ok", true)
                    put("applied", "runtime")
                    put("subscription_id", sub.id)
                    put("subscription_name", sub.name)
                    put("group", runtimePlan.targetGroup)
                    put("node", node)
                    put("now", now)
                    if (primaryNow.isNotBlank()) put("primary_now", primaryNow)
                    put("affects_primary", runtimePlan.affectsPrimary)
                    put("switched_subscription", !wasActive)
                    if (!runtimePlan.affectsPrimary) {
                        put("warning", "该节点不在主策略组当前可达路径中，仅切换了「${runtimePlan.targetGroup}」，实际出口可能不变")
                    }
                    put("message", if (runtimePlan.affectsPrimary) {
                        "已切换到「${sub.name}」的节点「$node」（分组：${runtimePlan.targetGroup}），立即生效"
                    } else {
                        "已切换「${runtimePlan.targetGroup}」到节点「$node」，但该组不在主策略组路径中，实际出口可能不变"
                    })
                }
            } else {
                writePendingSelection(configFile, offlinePlan)
                val fields = McpSelectionPlanner.pendingSelectionFields(offlinePlan)
                JSONObject().apply {
                    put("ok", true)
                    put("applied", "pending_next_connect")
                    put("subscription_id", sub.id)
                    put("subscription_name", sub.name)
                    put("group", offlinePlan.targetGroup.ifEmpty { fields.first })
                    put("node", node)
                    put("now", node)
                    put("affects_primary", offlinePlan.affectsPrimary)
                    put("switched_subscription", !wasActive)
                    if (!offlinePlan.affectsPrimary) {
                        put("warning", "该节点不在主策略组可达路径中，下次连接时可能不会生效")
                    }
                    put("message", "已选择「${sub.name}」的节点「$node」，并保存为下次连接默认节点")
                }
            }
        }

    // ---------------------------------------------------------------------
    // 内部工具
    // ---------------------------------------------------------------------

    private fun inspectSubscription(ctx: Context, sub: Subscription): JSONObject {
        val src = SubscriptionStore.fileOf(ctx, sub.id)
        if (!src.exists()) throw McpToolException("订阅「${sub.name}」的加密文件不存在")
        val stamp = "${sub.updatedAt}:${src.lastModified()}:${src.length()}"
        synchronized(cache) {
            cache[sub.id]?.let { if (it.stamp == stamp) return it.data }
        }
        val plain = runCatching { Vault.readDecrypted(src) }.getOrElse { e ->
            throw McpToolException("解密订阅「${sub.name}」失败：${e.message ?: e.javaClass.simpleName}")
        }
        // 与运行时 config.yaml 放在同一目录（filesDir），provider 的相对路径/缓存才能正确解析；
        // 使用 sub_probe_mcp_ 前缀，App 启动清理与订阅删除会自动回收残留明文。
        val tmp = File.createTempFile("sub_probe_mcp_", ".yaml", ctx.filesDir)
        try {
            tmp.writeBytes(plain)
            val raw = runCatching { Bridge.inspectConfig(tmp.absolutePath) }.getOrElse { e ->
                throw McpToolException("解析订阅「${sub.name}」失败：${e.message ?: e.javaClass.simpleName}")
            }
            val obj = runCatching { JSONObject(raw) }.getOrElse {
                throw McpToolException("解析订阅「${sub.name}」返回异常")
            }
            if (obj.has("error")) throw McpToolException("解析订阅「${sub.name}」失败：${obj.optString("error")}")
            synchronized(cache) { cache[sub.id] = CachedInspect(stamp, obj) }
            return obj
        } finally {
            runCatching { tmp.delete() }
        }
    }

    private fun runtimeGroups(): JSONArray =
        runCatching { JSONArray(Bridge.proxiesJSON()) }.getOrDefault(JSONArray())

    private fun runtimeGroupBriefs(): JSONArray {
        val groups = runtimeGroups()
        val arr = JSONArray()
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            arr.put(JSONObject().apply {
                put("name", g.optString("name"))
                put("type", g.optString("type"))
                put("now", g.optString("now"))
            })
        }
        return arr
    }

    private fun findGroupNow(groups: JSONArray, group: String): String {
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            if (g.optString("name") == group) return g.optString("now")
        }
        return ""
    }

    /** 逆序恢复节点切换过程中已经改动的分组当前成员。 */
    private fun rollbackRuntimeSteps(groupsBefore: JSONArray, applied: List<SelectionStep>) {
        for (step in applied.asReversed()) {
            val prevNow = findGroupNow(groupsBefore, step.group)
            if (prevNow.isNotBlank() && prevNow != step.member) {
                runCatching { Bridge.selectProxy(step.group, prevNow) }
            }
        }
    }

    private fun rollbackSubscriptionSwitch(
        ctx: Context,
        configFile: File,
        wasActive: Boolean,
        previousSub: Subscription?,
    ) {
        if (wasActive || previousSub == null) return
        val restored = runCatching {
            SubscriptionStore.activate(ctx, previousSub, configFile, materialize = true) &&
                runCatching { Bridge.reloadConfig() }.isSuccess
        }.getOrDefault(false)
        if (restored) notifyServiceReload(ctx) else Log.w(TAG, "rollback subscription failed")
    }

    /** 未连接时把选点写入内核的 selection.json（与 Bridge 保存格式一致），下次 Start 自动恢复。 */
    private fun writePendingSelection(configFile: File, plan: SelectionPlan) {
        val path = File(configFile.parentFile, "selection.json")
        val (group, member, leaf) = McpSelectionPlanner.pendingSelectionFields(plan)
        val json = JSONObject().apply {
            put("group", group)
            put("member", member)
            put("node", leaf)
            if (plan.persistSteps.isNotEmpty()) {
                put("path", JSONArray().apply {
                    for (step in plan.persistSteps) {
                        put(JSONObject().apply {
                            put("group", step.group)
                            put("member", step.member)
                        })
                    }
                })
            }
        }.toString()
        val parent = path.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        // 唯一临时名，避免与 Bridge 保存 selection.json 并发时互相踩 .tmp。
        val tmp = File.createTempFile("selection.", ".tmp", parent)
        try {
            tmp.writeText(json)
            if (!tmp.renameTo(path)) {
                path.writeText(json)
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    private fun notifyServiceReload(ctx: Context) {
        runCatching {
            ctx.applicationContext.startService(
                Intent(ctx.applicationContext, SiphonVpnService::class.java)
                    .setAction(SiphonVpnService.ACTION_RELOAD)
            )
        }.onFailure { Log.w(TAG, "notify service reload failed: ${it.message}") }
    }
}
