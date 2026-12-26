package com.hagimelab.siphon

import org.json.JSONArray
import org.json.JSONObject

internal data class SelectionStep(val group: String, val member: String)

internal data class SelectionPlan(
    val steps: List<SelectionStep>,
    val targetGroup: String,
    val primary: String,
    val node: String,
    /** 选择路径是否从主策略组出发（决定是否会影响实际出口）。 */
    val affectsPrimary: Boolean,
    /** 持久化到 selection.json 的 path：只包含需要手动钉住的 select 组。 */
    val persistSteps: List<SelectionStep>,
)

/**
 * 纯 Kotlin 的选点规划器：统一处理离线 InspectConfig JSON（members 为字符串数组）
 * 与运行期 ProxiesJSON（members 为对象数组），支持嵌套策略组路径推导。
 */
internal object McpSelectionPlanner {
    private data class GroupInfo(
        val name: String,
        val type: String,
        val members: List<String>,
        val now: String,
    )

    fun containsNode(info: JSONObject, node: String): Boolean {
        val proxies = info.optJSONArray("proxies") ?: JSONArray()
        for (i in 0 until proxies.length()) {
            if (proxies.optJSONObject(i)?.optString("name") == node) return true
        }
        return parseGroups(info.optJSONArray("groups")).any { node in it.members }
    }

    fun primaryGroup(info: JSONObject): String? = primaryGroup(parseGroups(info.optJSONArray("groups")))

    /**
     * 生成选择路径。
     *  - 省略 group：从主策略组沿子组 BFS，找到包含 node 的策略组；主组不可达时回退到第一个直接包含 node 的组并标记 affectsPrimary=false。
     *  - 指定 group：既可指定直接包含 node 的组，也可指定其祖先组（会在该组子树内继续向下寻找）。
     */
    fun plan(
        groupsArray: JSONArray?,
        node: String,
        groupArg: String?,
        primaryOverride: String? = null,
    ): SelectionPlan {
        val nodeName = node.trim()
        if (nodeName.isEmpty()) throw McpToolException("node 不能为空")
        val groups = parseGroups(groupsArray)
        val byName = groups.associateBy { it.name }
        val primary = primaryOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: primaryGroup(groups)
            ?: ""
        val explicit = groupArg?.trim().orEmpty()
        if (groups.isEmpty()) {
            if (explicit.isNotEmpty()) throw McpToolException("策略组「$explicit」不存在")
            return SelectionPlan(
                steps = emptyList(),
                targetGroup = "",
                primary = "",
                node = nodeName,
                affectsPrimary = false,
                persistSteps = emptyList(),
            )
        }
        if (explicit.isNotEmpty()) {
            val start = byName[explicit]
                ?: throw McpToolException("策略组「$explicit」不存在")
            if (start.type == "relay") throw McpToolException("relay 策略组不支持手动选择节点")
            val fromGroup = findPathToNode(byName, start.name, nodeName)
                ?: throw McpToolException("策略组「$explicit」及其子组中不包含节点「$nodeName」；可先调用 node_list 查看分组结构")
            val toGroup = if (primary.isNotEmpty()) findGroupPath(byName, primary, start.name) else null
            val chain: List<String>
            val affectsPrimary: Boolean
            if (toGroup != null) {
                chain = toGroup + fromGroup.drop(1)
                affectsPrimary = true
            } else {
                chain = fromGroup
                affectsPrimary = fromGroup.firstOrNull() == primary
            }
            return buildPlan(byName, chain, nodeName, primary, affectsPrimary)
        }

        if (primary.isEmpty()) {
            return SelectionPlan(emptyList(), "", "", nodeName, false, emptyList())
        }
        val fromPrimary = findPathToNode(byName, primary, nodeName)
        if (fromPrimary != null) {
            return buildPlan(byName, fromPrimary, nodeName, primary, true)
        }
        // 主策略组不可达该节点：回退到第一个直接包含该节点的非 relay 组，并如实标记不影响主出口。
        val fallback = groups.firstOrNull { it.type != "relay" && nodeName in it.members }
            ?: throw McpToolException("未找到包含节点「$nodeName」的可选策略组；可先调用 node_list 查看分组结构")
        return buildPlan(byName, listOf(fallback.name), nodeName, primary, fallback.name == primary)
    }

    /** 从 start 沿 `now` 字段一直解析到实际叶子节点；遇到非分组成员即返回。 */
    fun resolveLeaf(groupsArray: JSONArray?, start: String): String {
        val groups = parseGroups(groupsArray).associateBy { it.name }
        var cur = start.trim()
        if (cur.isEmpty()) return ""
        val seen = HashSet<String>()
        while (seen.add(cur)) {
            val g = groups[cur] ?: return cur
            val next = g.now.trim()
            if (next.isEmpty() || next == cur) return if (next == cur) cur else ""
            if (next !in groups) return next
            cur = next
        }
        return cur
    }

    /** 生成离线 selection.json 的 group/member/node 顶层字段（供 Go 端 RestoreStartupSelection 使用）。 */
    fun pendingSelectionFields(plan: SelectionPlan): Triple<String, String, String> {
        val first = plan.steps.firstOrNull()
            ?: return Triple("", plan.node, plan.node)
        val group = if (plan.affectsPrimary) (plan.primary.ifEmpty { first.group }) else first.group
        val member = if (plan.affectsPrimary) first.member else plan.node
        return Triple(group, member, plan.node)
    }

    private fun buildPlan(
        byName: Map<String, GroupInfo>,
        chain: List<String>,
        node: String,
        primary: String,
        affectsPrimary: Boolean,
    ): SelectionPlan {
        val steps = buildSteps(chain, node)
        val persist = steps.filter { step -> byName[step.group]?.type == "select" }
        return SelectionPlan(
            steps = steps,
            targetGroup = steps.lastOrNull()?.group.orEmpty(),
            primary = primary,
            node = node,
            affectsPrimary = affectsPrimary,
            persistSteps = persist,
        )
    }

    private fun buildSteps(chain: List<String>, node: String): List<SelectionStep> {
        if (chain.isEmpty()) return emptyList()
        val steps = ArrayList<SelectionStep>(chain.size)
        for (i in 0 until chain.size - 1) {
            steps.add(SelectionStep(chain[i], chain[i + 1]))
        }
        steps.add(SelectionStep(chain.last(), node))
        return steps
    }

    private fun primaryGroup(groups: List<GroupInfo>): String? {
        groups.firstOrNull { it.type == "select" && it.name.contains("选择") }?.let { return it.name }
        groups.firstOrNull { it.type == "select" }?.let { return it.name }
        return groups.firstOrNull()?.name
    }

    /**
     * 从 start 出发 BFS，返回能直接包含 node 的策略组链 [start, ..., target]；relay 组不可选、不展开。
     * 优先落在 select 手动组（避免明明有专门的分组却把节点钉进自动组），找不到再允许自动组兜底。
     */
    private fun findPathToNode(byName: Map<String, GroupInfo>, start: String, node: String): List<String>? =
        findPathToNodePass(byName, start, node, requireSelect = true)
            ?: findPathToNodePass(byName, start, node, requireSelect = false)

    private fun findPathToNodePass(
        byName: Map<String, GroupInfo>,
        start: String,
        node: String,
        requireSelect: Boolean,
    ): List<String>? {
        val begin = byName[start] ?: return null
        if (begin.type == "relay") return null
        val prev = HashMap<String, String?>()
        val queue = ArrayDeque<String>()
        prev[start] = null
        queue.add(start)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val g = byName[cur] ?: continue
            if (g.type == "relay") continue
            if (node in g.members && (!requireSelect || g.type == "select")) return reconstruct(prev, cur)
            for (member in g.members) {
                val next = byName[member] ?: continue
                if (next.type == "relay" || prev.containsKey(member)) continue
                prev[member] = cur
                queue.add(member)
            }
        }
        return null
    }

    /** 从 from 到 to 的分组链（含两端）；不穿过 relay 组。 */
    private fun findGroupPath(byName: Map<String, GroupInfo>, from: String, to: String): List<String>? {
        if (from !in byName || to !in byName) return null
        if (from == to) return listOf(from)
        if (byName[from]?.type == "relay" || byName[to]?.type == "relay") return null
        val prev = HashMap<String, String?>()
        val queue = ArrayDeque<String>()
        prev[from] = null
        queue.add(from)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val g = byName[cur] ?: continue
            if (g.type == "relay") continue
            for (member in g.members) {
                val next = byName[member] ?: continue
                if (next.type == "relay" || prev.containsKey(member)) continue
                prev[member] = cur
                if (member == to) return reconstruct(prev, to)
                queue.add(member)
            }
        }
        return null
    }

    private fun reconstruct(prev: Map<String, String?>, end: String): List<String> {
        val chain = ArrayList<String>()
        var cur: String? = end
        while (cur != null) {
            chain.add(cur)
            cur = prev[cur]
        }
        chain.reverse()
        return chain
    }

    private fun parseGroups(array: JSONArray?): List<GroupInfo> {
        if (array == null) return emptyList()
        val out = ArrayList<GroupInfo>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim()
            if (name.isEmpty()) continue
            val members = ArrayList<String>()
            val rawMembers = obj.optJSONArray("members")
            if (rawMembers != null) {
                for (j in 0 until rawMembers.length()) {
                    val member = when (val value = rawMembers.opt(j)) {
                        is String -> value.trim()
                        is JSONObject -> value.optString("name").trim()
                        else -> ""
                    }
                    if (member.isNotEmpty()) members.add(member)
                }
            }
            out.add(
                GroupInfo(
                    name = name,
                    type = obj.optString("type").trim().lowercase(),
                    members = members,
                    now = obj.optString("now").trim(),
                )
            )
        }
        return out
    }
}
