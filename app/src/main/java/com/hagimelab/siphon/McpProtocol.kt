package com.hagimelab.siphon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * MCP JSON-RPC 2.0 协议层（Streamable HTTP，POST /mcp）。
 * 只实现 tools 能力：initialize / notifications/initialized / ping / tools/list / tools/call。
 *
 * JSON-RPC 帧处理与工具分发解耦为纯 Kotlin 重载（[handleBody] 三参版本），便于 JVM 单测；
 * 带 [Context] 的入口仅负责注入 App 版本与 [McpController] 工具实现。
 */
internal object McpProtocol {
    private const val SERVER_NAME = "siphonge-android"
    internal val SUPPORTED_VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")
    internal const val LATEST_VERSION = "2025-06-18"

    private val TOOL_NAMES = setOf(
        "proxy_status",
        "proxy_switch",
        "subscription_list",
        "subscription_switch",
        "node_list",
        "node_select",
        "proxy_mode",
    )

    fun isSupportedProtocolVersion(version: String): Boolean = version in SUPPORTED_VERSIONS

    fun serverVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0.0.1"

    /** 返回 null 表示整条消息都是通知（HTTP 应回 202 无正文）。 */
    fun handleBody(ctx: Context, body: String): String? =
        handleBody(body, serverVersion(ctx)) { name, args -> executeTool(ctx, name, args) }

    /**
     * 纯协议入口：不依赖 Android Context，[toolExecutor] 返回工具结果 JSON；
     * 工具可抛 [McpToolException] 表达可读的业务错误（转 isError 结果）。
     */
    internal fun handleBody(
        body: String,
        serverVersion: String,
        toolExecutor: (String, JSONObject) -> JSONObject,
    ): String? {
        val text = body.trim()
        if (text.isEmpty()) {
            return errorResponse(null, -32700, "Parse error: empty body").toString()
        }
        if (text.startsWith("[")) {
            val arr = runCatching { JSONArray(text) }.getOrNull()
                ?: return errorResponse(null, -32700, "Parse error").toString()
            if (arr.length() == 0) {
                return errorResponse(null, -32600, "Invalid Request").toString()
            }
            val responses = JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                if (obj == null) {
                    responses.put(errorResponse(null, -32600, "Invalid Request"))
                    continue
                }
                handleObject(obj, serverVersion, toolExecutor)?.let { responses.put(it) }
            }
            if (responses.length() == 0) return null
            return responses.toString()
        }
        val obj = runCatching { JSONObject(text) }.getOrNull()
            ?: return errorResponse(null, -32700, "Parse error").toString()
        return handleObject(obj, serverVersion, toolExecutor)?.toString()
    }

    private fun handleObject(
        req: JSONObject,
        serverVersion: String,
        toolExecutor: (String, JSONObject) -> JSONObject,
    ): JSONObject? {
        val hasId = req.has("id")
        val rawId = if (hasId) req.opt("id") else null
        val id = rawId
        val method = req.optString("method", "").trim()
        val jsonrpc = req.optString("jsonrpc", "")
        val idValid = !hasId || rawId == null || rawId === JSONObject.NULL || rawId is String || rawId is Number
        if (jsonrpc != "2.0" || method.isEmpty() || !idValid) {
            // 通知（无 id）即使字段不合法也不回复，避免打断客户端；带 id 的非法请求返回 -32600。
            if (!hasId) return null
            return errorResponse(if (idValid) id else null, -32600, "Invalid Request")
        }
        if (!hasId) return null
        return try {
            val result: Any = when (method) {
                "initialize" -> initializeResult(serverVersion, req.optJSONObject("params"))
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools", toolDefinitions())
                "tools/call" -> {
                    val params = req.optJSONObject("params") ?: JSONObject()
                    val toolName = params.optString("name", "").trim()
                    if (toolName !in TOOL_NAMES) {
                        return errorResponse(id, -32602, "Unknown tool: $toolName")
                    }
                    val args = params.optJSONObject("arguments") ?: JSONObject()
                    callTool(toolExecutor, toolName, args)
                }
                else -> return errorResponse(id, -32601, "Method not found: $method")
            }
            JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", id)
                put("result", result)
            }
        } catch (e: McpToolException) {
            errorResponse(id, -32602, e.message ?: "Invalid params")
        } catch (e: Throwable) {
            errorResponse(id, -32603, "Internal error")
        }
    }

    private fun initializeResult(serverVersion: String, params: JSONObject?): JSONObject {
        val requested = params?.optString("protocolVersion").orEmpty()
        val version = if (requested in SUPPORTED_VERSIONS) requested else LATEST_VERSION
        return JSONObject().apply {
            put("protocolVersion", version)
            put("capabilities", JSONObject().apply {
                put("tools", JSONObject().apply { put("listChanged", false) })
            })
            put("serverInfo", JSONObject().apply {
                put("name", SERVER_NAME)
                put("version", serverVersion)
            })
            put("instructions", "SiphonGe Android 本地代理控制：可开关代理、列出/切换所有订阅、选择任意节点、切换路由模式。节点名必须使用 node_list 返回的 name 原文。")
        }
    }

    private fun callTool(
        toolExecutor: (String, JSONObject) -> JSONObject,
        name: String,
        args: JSONObject,
    ): JSONObject {
        val result: JSONObject = try {
            toolExecutor(name, args)
        } catch (e: McpToolException) {
            return toolError(e.message ?: "工具执行失败")
        } catch (e: Throwable) {
            // 不把异常原文（可能含内部路径/堆栈细节）透传给 MCP 客户端。
            return toolError("工具执行异常：${e.javaClass.simpleName}")
        }
        return contentResult(result.toString())
    }

    private fun executeTool(ctx: Context, name: String, args: JSONObject): JSONObject {
        return when (name) {
            "proxy_status" -> McpController.status(ctx)
            "proxy_switch" -> {
                val action = args.optString("action", "").trim()
                if (action.isEmpty()) throw McpToolException("缺少 action 参数（on / off / toggle）")
                McpController.proxySwitch(ctx, action, args.optInt("wait_seconds", 5))
            }
            "subscription_list" -> McpController.subscriptionList(ctx)
            "subscription_switch" -> McpController.subscriptionSwitch(
                ctx = ctx,
                query = args.optString("subscription", ""),
            )
            "node_list" -> McpController.nodeList(
                ctx = ctx,
                subscriptionQuery = args.optString("subscription").takeIf { args.has("subscription") && !args.isNull("subscription") },
            )
            "node_select" -> McpController.nodeSelect(
                ctx = ctx,
                nodeArg = args.optString("node", ""),
                subscriptionQuery = args.optString("subscription").takeIf { args.has("subscription") && !args.isNull("subscription") },
                groupArg = args.optString("group").takeIf { args.has("group") && !args.isNull("group") },
            )
            "proxy_mode" -> McpController.setMode(
                ctx = ctx,
                modeArg = if (args.has("mode") && !args.isNull("mode")) args.optString("mode") else null,
            )
            else -> throw McpToolException("未知工具：$name")
        }
    }

    private fun contentResult(text: String): JSONObject = JSONObject().apply {
        put("content", JSONArray().put(JSONObject().apply {
            put("type", "text")
            put("text", text)
        }))
    }

    private fun toolError(message: String): JSONObject = JSONObject().apply {
        val err = JSONObject().apply {
            put("ok", false)
            put("error", message)
        }
        put("content", JSONArray().put(JSONObject().apply {
            put("type", "text")
            put("text", err.toString())
        }))
        put("isError", true)
    }

    private fun errorResponse(id: Any?, code: Int, message: String): JSONObject =
        JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", id ?: JSONObject.NULL)
            put("error", JSONObject().apply {
                put("code", code)
                put("message", message)
            })
        }

    private fun toolDefinitions(): JSONArray = JSONArray().apply {
        put(JSONObject().apply {
            put("name", "proxy_status")
            put("description", "查看代理开关状态、当前激活订阅、路由模式与配置摘要。")
            put("inputSchema", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject())
                put("additionalProperties", false)
            })
        })
        put(JSONObject().apply {
            put("name", "proxy_switch")
            put("description", "打开或关闭 SiphonGe 代理开关。首次使用若未授权 VPN，会返回 needs_vpn_consent 并尝试打开应用等待系统授权（后台可能无法拉起界面，此时需手动打开 App）。")
            put("inputSchema", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("action", JSONObject().apply {
                        put("type", "string")
                        put("enum", JSONArray().put("on").put("off").put("toggle"))
                        put("description", "on=开启代理，off=关闭代理，toggle=按当前状态取反")
                    })
                    put("wait_seconds", JSONObject().apply {
                        put("type", "integer")
                        put("minimum", 0)
                        put("maximum", 15)
                        put("description", "等待状态收敛的秒数，默认 5")
                    })
                })
                put("required", JSONArray().put("action"))
                put("additionalProperties", false)
            })
        })
        put(JSONObject().apply {
            put("name", "subscription_list")
            put("description", "列出所有已导入订阅（ID、名称、节点数、是否当前激活）。")
            put("inputSchema", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject())
                put("additionalProperties", false)
            })
        })
        put(JSONObject().apply {
            put("name", "subscription_switch")
            put("description", "切换当前激活订阅；代理运行中会立即热重载，未运行则下次连接生效。")
            put("inputSchema", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("subscription", JSONObject().apply {
                        put("type", "string")
                        put("description", "订阅 ID 或完整名称（可用 subscription_list 查询）")
                    })
                })
                put("required", JSONArray().put("subscription"))
                put("additionalProperties", false)
            })
        })
        put(JSONObject().apply {
            put("name", "node_list")
            put("description", "列出已导入订阅里的所有节点与策略组。省略 subscription 时返回全部订阅；指定后可只看单个订阅。")
            put("inputSchema", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("subscription", JSONObject().apply {
                        put("type", "string")
                        put("description", "可选：订阅 ID 或名称；省略则返回所有订阅的节点")
                    })
                })
                put("additionalProperties", false)
            })
        })
        put(JSONObject().apply {
            put("name", "node_select")
            put("description", "选择任意已导入订阅里的节点并立即生效（必要时自动切换订阅）；未连接时保存为下次连接默认节点。自动处理嵌套策略组路径。")
            put("inputSchema", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("node", JSONObject().apply {
                        put("type", "string")
                        put("description", "节点名称，必须与 node_list 返回的 name 完全一致")
                    })
                    put("subscription", JSONObject().apply {
                        put("type", "string")
                        put("description", "可选：节点所在订阅 ID 或名称；同名节点冲突时必须指定")
                    })
                    put("group", JSONObject().apply {
                        put("type", "string")
                        put("description", "可选：策略组名（节点须直接属于该组）；省略时从主策略组沿嵌套分组查找包含该节点的分组")
                    })
                })
                put("required", JSONArray().put("node"))
                put("additionalProperties", false)
            })
        })
        put(JSONObject().apply {
            put("name", "proxy_mode")
            put("description", "查看或设置路由模式（rule / global / direct）。")
            put("inputSchema", JSONObject().apply {
                put("type", "object")
                put("properties", JSONObject().apply {
                    put("mode", JSONObject().apply {
                        put("type", "string")
                        put("enum", JSONArray().put("rule").put("global").put("direct"))
                        put("description", "省略则只查询当前模式")
                    })
                })
                put("additionalProperties", false)
            })
        })
    }
}
