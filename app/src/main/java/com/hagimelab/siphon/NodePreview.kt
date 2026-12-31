package com.hagimelab.siphon

import bridge.Bridge
import org.json.JSONObject
import java.io.File

/**
 * 解析当前实际生效的出口节点（用于通知栏显示节点国家/地区）。
 * 优先从运行中内核的 ProxiesJSON 沿主策略组解析到叶子节点；
 * 内核暂时不可用时退回读取持久化的 selection.json。
 */
internal object NodePreview {

    fun persistedSelectionNode(filesDir: File): String {
        val selection = File(filesDir, "selection.json")
        return runCatching {
            if (selection.exists()) JSONObject(selection.readText()).optString("node").trim() else ""
        }.getOrDefault("")
    }

    fun runtimeCurrentNode(): String {
        val raw = runCatching { Bridge.proxiesJSON() }.getOrNull().orEmpty()
        val primary = runCatching { Bridge.primaryGroup() }.getOrNull().orEmpty()
        return leafFromProxiesJson(raw, primary)
    }

    /** 纯 Kotlin 解析：ProxiesJSON 中主策略组的 now 链解析到最终叶子节点。 */
    internal fun leafFromProxiesJson(raw: String, primary: String = ""): String {
        if (raw.isBlank() || raw == "[]") return ""
        val groups = runCatching { parseGroups(raw) }.getOrDefault(emptyList())
        if (groups.isEmpty()) return ""
        val nowMap = groups.associate { it.name to it.now }
        val g = groups.firstOrNull { it.name == primary } ?: groups.first()
        var node = resolveName(g.now, nowMap)
        if (node.isBlank()) node = resolveName(groups.first().now, nowMap)
        return node
    }
}
