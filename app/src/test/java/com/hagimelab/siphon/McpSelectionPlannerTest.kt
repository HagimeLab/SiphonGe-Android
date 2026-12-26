package com.hagimelab.siphon

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpSelectionPlannerTest {
    private fun offlineInfo(): JSONObject = JSONObject(
        """
        {
          "proxies": [
            {"name":"香港01","type":"ss"},
            {"name":"日本01","type":"ss"},
            {"name":"美国01","type":"ss"}
          ],
          "groups": [
            {"name":"🚀节点选择","type":"select","members":["♻️自动选择","🇭🇰香港子组","日本01"]},
            {"name":"♻️自动选择","type":"url-test","members":["香港01","日本01","美国01"]},
            {"name":"🇭🇰香港子组","type":"select","members":["香港01","香港02"]}
          ],
          "rules": 3
        }
        """.trimIndent()
    )

    private fun runtimeGroups(): JSONArray = JSONArray(
        """
        [
          {"name":"🚀节点选择","type":"select","members":[{"name":"♻️自动选择","type":"url-test"},{"name":"🇭🇰香港子组","type":"select"},{"name":"日本01","type":"ss"}],"now":"🇭🇰香港子组"},
          {"name":"♻️自动选择","type":"url-test","members":[{"name":"香港01","type":"ss"},{"name":"日本01","type":"ss"},{"name":"美国01","type":"ss"}],"now":"日本01"},
          {"name":"🇭🇰香港子组","type":"select","members":[{"name":"香港01","type":"ss"},{"name":"香港02","type":"ss"}],"now":"香港01"}
        ]
        """.trimIndent()
    )

    @Test
    fun containsNodeFindsProxyAndGroupMember() {
        val info = offlineInfo()
        assertTrue(McpSelectionPlanner.containsNode(info, "香港02"))
        assertTrue(McpSelectionPlanner.containsNode(info, "美国01"))
        assertFalse(McpSelectionPlanner.containsNode(info, "不存在"))
    }

    @Test
    fun primaryGroupPrefersNameContainingSelect() {
        val info = offlineInfo()
        assertEquals("🚀节点选择", McpSelectionPlanner.primaryGroup(info))
        val onlyAuto = JSONObject("""{"groups":[{"name":"a","type":"url-test","members":[]},{"name":"b","type":"select","members":[]}]}""")
        assertEquals("b", McpSelectionPlanner.primaryGroup(onlyAuto))
    }

    @Test
    fun runtimePlanDowngoesThroughNestedSelectGroup() {
        val plan = McpSelectionPlanner.plan(runtimeGroups(), "香港01", null, "🚀节点选择")
        assertTrue(plan.affectsPrimary)
        assertEquals("🇭🇰香港子组", plan.targetGroup)
        assertEquals(
            listOf(
                SelectionStep("🚀节点选择", "🇭🇰香港子组"),
                SelectionStep("🇭🇰香港子组", "香港01"),
            ),
            plan.steps,
        )
        assertEquals(plan.steps, plan.persistSteps)
    }

    @Test
    fun runtimePlanPrefersDirectNodeInPrimary() {
        val plan = McpSelectionPlanner.plan(runtimeGroups(), "日本01", null, "🚀节点选择")
        assertTrue(plan.affectsPrimary)
        assertEquals("🚀节点选择", plan.targetGroup)
        assertEquals(listOf(SelectionStep("🚀节点选择", "日本01")), plan.steps)
    }

    @Test
    fun runtimePlanTraversesAutoGroupToNestedSelect() {
        val plan = McpSelectionPlanner.plan(runtimeGroups(), "美国01", null, "🚀节点选择")
        assertTrue(plan.affectsPrimary)
        assertEquals("♻️自动选择", plan.targetGroup)
        assertEquals(
            listOf(
                SelectionStep("🚀节点选择", "♻️自动选择"),
                SelectionStep("♻️自动选择", "美国01"),
            ),
            plan.steps,
        )
        // 自动组不写入持久化 path，避免重启后把自动选路钉死
        assertEquals(listOf(SelectionStep("🚀节点选择", "♻️自动选择")), plan.persistSteps)
    }

    @Test
    fun explicitAncestorGroupFindsDescendantContainingNode() {
        val plan = McpSelectionPlanner.plan(runtimeGroups(), "香港01", "🚀节点选择", "🚀节点选择")
        assertTrue(plan.affectsPrimary)
        assertEquals("🇭🇰香港子组", plan.targetGroup)
        assertEquals(2, plan.steps.size)
        val direct = McpSelectionPlanner.plan(runtimeGroups(), "香港01", "🇭🇰香港子组", "🚀节点选择")
        assertEquals(plan.steps, direct.steps)
    }

    @Test
    fun explicitGroupOutsidePrimaryPathMarksNotAffectingPrimary() {
        val info = JSONObject(
            """
            {
              "proxies":[{"name":"A"},{"name":"B"}],
              "groups":[
                {"name":"主组","type":"select","members":["A"]},
                {"name":"旁组","type":"select","members":["B"]}
              ]
            }
            """.trimIndent()
        )
        val plan = McpSelectionPlanner.plan(info.optJSONArray("groups"), "B", "旁组")
        assertFalse(plan.affectsPrimary)
        assertEquals("旁组", plan.targetGroup)
        assertEquals(listOf(SelectionStep("旁组", "B")), plan.steps)
    }

    @Test
    fun explicitUnknownGroupOrNodeThrows() {
        val groups = runtimeGroups()
        val missingGroup = runCatching { McpSelectionPlanner.plan(groups, "香港01", "不存在", "🚀节点选择") }.exceptionOrNull()
        assertTrue(missingGroup is McpToolException)
        val missingNode = runCatching { McpSelectionPlanner.plan(groups, "不存在", null, "🚀节点选择") }.exceptionOrNull()
        assertTrue(missingNode is McpToolException)
        val wrongGroup = runCatching { McpSelectionPlanner.plan(groups, "香港01", "主组不存在", "🚀节点选择") }.exceptionOrNull()
        assertTrue(wrongGroup is McpToolException)
    }

    @Test
    fun relayGroupIsNotSelectable() {
        val info = JSONObject(
            """
            {"proxies":[{"name":"A"}],"groups":[
              {"name":"主组","type":"select","members":["中继","A"]},
              {"name":"中继","type":"relay","members":["A"]}
            ]}
            """.trimIndent()
        )
        val plan = McpSelectionPlanner.plan(info.optJSONArray("groups"), "A", null)
        assertTrue(plan.affectsPrimary)
        assertEquals("主组", plan.targetGroup)
        val relay = runCatching { McpSelectionPlanner.plan(info.optJSONArray("groups"), "A", "中继") }.exceptionOrNull()
        assertTrue(relay is McpToolException)
    }

    @Test
    fun offlinePlanWritesPathForNestedSelectGroups() {
        val info = offlineInfo()
        val plan = McpSelectionPlanner.plan(info.optJSONArray("groups"), "香港01", null)
        // 离线 JSON 中主组直接包含「🇭🇰香港子组」，子组包含香港01
        assertEquals(
            listOf(
                SelectionStep("🚀节点选择", "🇭🇰香港子组"),
                SelectionStep("🇭🇰香港子组", "香港01"),
            ),
            plan.persistSteps,
        )
        assertEquals(Triple("🚀节点选择", "🇭🇰香港子组", "香港01"), McpSelectionPlanner.pendingSelectionFields(plan))
    }

    @Test
    fun resolveLeafFollowsNestedGroups() {
        val groups = runtimeGroups()
        assertEquals("香港01", McpSelectionPlanner.resolveLeaf(groups, "🚀节点选择"))
        assertEquals("日本01", McpSelectionPlanner.resolveLeaf(groups, "♻️自动选择"))
        assertEquals("DIRECT", McpSelectionPlanner.resolveLeaf(groups, "DIRECT"))
    }

    @Test
    fun emptyGroupsReturnsEmptyPlanButRejectsExplicitGroup() {
        val empty = JSONArray()
        val plan = McpSelectionPlanner.plan(empty, "A", null)
        assertTrue(plan.steps.isEmpty())
        assertFalse(plan.affectsPrimary)
        val err = runCatching { McpSelectionPlanner.plan(empty, "A", "G") }.exceptionOrNull()
        assertTrue(err is McpToolException)
    }
}
