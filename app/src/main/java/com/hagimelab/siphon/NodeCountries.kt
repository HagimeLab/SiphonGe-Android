package com.hagimelab.siphon

import java.util.Locale

/**
 * 从节点名提取国家/地区信息（与 Go 内核 router.nodeCountry 同口径）：
 * 优先识别国旗 emoji（成对区域指示符），其次匹配常见中英文地名/代码。
 */
internal object NodeCountries {

    private val countryNames: Map<String, String> = mapOf(
        "CN" to "中国",
        "HK" to "中国香港",
        "MO" to "中国澳门",
        "TW" to "中国台湾",
        "SG" to "新加坡",
        "JP" to "日本",
        "US" to "美国",
        "KR" to "韩国",
        "GB" to "英国",
        "DE" to "德国",
        "FR" to "法国",
        "CA" to "加拿大",
        "AU" to "澳大利亚",
        "NL" to "荷兰",
        "RU" to "俄罗斯",
        "IN" to "印度",
        "TR" to "土耳其",
        "FI" to "芬兰",
        "SE" to "瑞典",
        "CH" to "瑞士",
        "IT" to "意大利",
        "ES" to "西班牙",
        "AE" to "阿联酋",
        "MY" to "马来西亚",
        "TH" to "泰国",
        "VN" to "越南",
        "PH" to "菲律宾",
        "ID" to "印度尼西亚",
        "BR" to "巴西",
        "MX" to "墨西哥",
        "AR" to "阿根廷",
        "CL" to "智利",
        "PL" to "波兰",
        "UA" to "乌克兰",
        "CZ" to "捷克",
        "AT" to "奥地利",
        "BE" to "比利时",
        "IE" to "爱尔兰",
        "PT" to "葡萄牙",
        "GR" to "希腊",
        "NO" to "挪威",
        "DK" to "丹麦",
        "HU" to "匈牙利",
        "RO" to "罗马尼亚",
        "IL" to "以色列",
        "SA" to "沙特阿拉伯",
        "ZA" to "南非",
        "EG" to "埃及",
        "NZ" to "新西兰",
        "PK" to "巴基斯坦",
        "BD" to "孟加拉国",
        "LK" to "斯里兰卡",
        "KH" to "柬埔寨",
        "MM" to "缅甸",
        "LA" to "老挝",
        "MN" to "蒙古",
        "KZ" to "哈萨克斯坦",
        "IR" to "伊朗",
        "QA" to "卡塔尔",
        "KW" to "科威特",
        "OM" to "阿曼",
        "JO" to "约旦",
        "CY" to "塞浦路斯",
        "IS" to "冰岛",
        "LU" to "卢森堡",
        "LT" to "立陶宛",
        "LV" to "拉脱维亚",
        "EE" to "爱沙尼亚",
        "SK" to "斯洛伐克",
        "SI" to "斯洛文尼亚",
        "HR" to "克罗地亚",
        "RS" to "塞尔维亚",
        "BG" to "保加利亚",
        "MD" to "摩尔多瓦",
        "GE" to "格鲁吉亚",
        "AM" to "亚美尼亚",
        "AZ" to "阿塞拜疆",
        "UZ" to "乌兹别克斯坦",
        "NG" to "尼日利亚",
        "KE" to "肯尼亚",
        "MA" to "摩洛哥",
        "PE" to "秘鲁",
        "CO" to "哥伦比亚",
        "UY" to "乌拉圭",
        "CR" to "哥斯达黎加",
        "PA" to "巴拿马",
    )

    private val nameKeys: List<Pair<String, List<String>>> = listOf(
        "HK" to listOf("香港", "hong kong", "hkg"),
        "MO" to listOf("澳门", "澳門", "macau", "macao"),
        "TW" to listOf("台湾", "台灣", "taiwan"),
        "SG" to listOf("新加坡", "狮城", "獅城", "singapore"),
        "JP" to listOf("日本", "东京", "東京", "大阪", "japan"),
        "US" to listOf("美国", "美國", "圣何塞", "聖何塞", "洛杉矶", "洛杉磯", "西雅图", "纽约", "united states", "usa"),
        "KR" to listOf("韩国", "韓國", "首尔", "korea"),
        "GB" to listOf("英国", "英國", "伦敦", "united kingdom"),
        "DE" to listOf("德国", "德國", "法兰克福", "germany"),
        "FR" to listOf("法国", "法國", "巴黎", "france"),
        "CA" to listOf("加拿大", "多伦多", "温哥华", "canada"),
        "AU" to listOf("澳大利亚", "澳洲", "悉尼", "australia"),
        "NL" to listOf("荷兰", "阿姆斯特丹", "netherlands"),
        "RU" to listOf("俄罗斯", "莫斯科", "russia"),
        "IN" to listOf("印度", "孟买", "india"),
        "TR" to listOf("土耳其", "伊斯坦布尔", "turkey"),
        "FI" to listOf("芬兰", "赫尔辛基", "finland"),
        "SE" to listOf("瑞典", "斯德哥尔摩", "sweden"),
        "CH" to listOf("瑞士", "苏黎世", "switzerland"),
        "IT" to listOf("意大利", "米兰", "italy"),
        "ES" to listOf("西班牙", "马德里", "spain"),
        "AE" to listOf("迪拜", "阿联酋", "dubai"),
        "MY" to listOf("马来西亚", "吉隆坡", "malaysia"),
        "TH" to listOf("泰国", "曼谷", "thailand"),
        "VN" to listOf("越南", "vietnam"),
        "PH" to listOf("菲律宾", "马尼拉", "philippines"),
        "ID" to listOf("印尼", "印度尼西亚", "雅加达", "indonesia"),
    )

    /** 提取 ISO-3166 alpha-2 大写国家/地区代码；无法识别返回空串。 */
    fun codeOf(rawName: String): String {
        val name = rawName.trim()
        if (name.isEmpty()) return ""
        val cps = name.codePoints().toArray()
        for (i in 0 until cps.size - 1) {
            val a = cps[i]
            val b = cps[i + 1]
            if (a in 0x1F1E6..0x1F1FF && b in 0x1F1E6..0x1F1FF) {
                return "${'A' + (a - 0x1F1E6)}${'A' + (b - 0x1F1E6)}"
            }
        }
        val plain = stripEmoji(name).lowercase(Locale.US)
        if (plain.isEmpty()) return ""
        for ((code, keys) in nameKeys) {
            if (keys.any { plain.contains(it) }) return code
        }
        return ""
    }

    fun displayName(code: String): String = countryNames[code] ?: code

    /** 通知栏等窄空间用短标签：如「日本」「中国香港」「直连」「未知」。 */
    fun shortLabel(rawName: String): String {
        val name = rawName.trim()
        if (name.isEmpty()) return "未知"
        if (name.equals("DIRECT", ignoreCase = true) || name == "直连") return "直连"
        val code = codeOf(name)
        return if (code.isEmpty()) "未知" else displayName(code)
    }

    /** 弹窗/详情用展示文案：如「日本（JP）」；直连/未知给出明确说明。 */
    fun displayOf(rawName: String): String {
        val name = rawName.trim()
        if (name.isEmpty()) return "未知（连接后以实际出口为准）"
        if (name.equals("DIRECT", ignoreCase = true) || name == "直连") {
            return "直连（不经过代理节点）"
        }
        val code = codeOf(name)
        if (code.isEmpty()) return "未知（当前节点名未包含国家信息）"
        return "${displayName(code)}（$code）"
    }
}
