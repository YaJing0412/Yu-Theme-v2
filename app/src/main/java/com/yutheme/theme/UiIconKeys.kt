package com.yutheme.theme

/**
 * 通用 UI 图标主题化 key 规范（assets.uiIcons / assets/icons/ui_<key>.png）。
 *
 * 覆盖老接口（bottomBarIcons / appPanel / menu / pageIcons）之外、此前写死在微信原生控件里的图标：
 * 首页右上角搜索、+号、已登录电脑横幅、会话免打扰铃铛、服务页 16 项功能图标。
 * 匹配优先按可见文案与无障碍描述，不依赖混淆类名/资源 id。
 */
object UiIconKeys {
    const val TOP_SEARCH = "topSearch"
    const val TOP_PLUS = "topPlus"
    const val LOGGED_IN_PC = "loggedInPc"
    const val MUTE_BELL = "muteBell"

    /** 服务页卡片内可见标签 → 规范 key。 */
    val SERVICE_RULES: List<Pair<String, String>> = listOf(
        "信用卡还款" to "serviceCreditRepay",
        "微粒贷借钱" to "serviceWeilidai",
        "手机充值" to "servicePhoneRecharge",
        "火车票机票" to "serviceTrainFlight",
        "电影演出玩乐" to "serviceMovie",
        "生活缴费" to "serviceUtility",
        "城市服务" to "serviceCity",
        "医疗健康" to "serviceMedical",
        "出行服务" to "serviceTravel",
        "滴滴出行" to "serviceDidi",
        "酒店民宿" to "serviceHotel",
        "品牌发现" to "serviceBrand",
        "京东购物" to "serviceJD",
        "收付款" to "servicePayment",
        "理财通" to "serviceLicaitong",
        "钱包" to "serviceWallet"
    )

    private val CANON: Map<String, String> = buildMap {
        val all = SERVICE_RULES.map { it.second } + listOf(TOP_SEARCH, TOP_PLUS, LOGGED_IN_PC, MUTE_BELL)
        for (k in all) put(compact(k), k)
        put("search", TOP_SEARCH); put("topsearch", TOP_SEARCH); put("magnifier", TOP_SEARCH)
        put("plus", TOP_PLUS); put("topplus", TOP_PLUS); put("add", TOP_PLUS)
        put("pc", LOGGED_IN_PC); put("computer", LOGGED_IN_PC); put("loggedinpc", LOGGED_IN_PC)
        put("mute", MUTE_BELL); put("bell", MUTE_BELL); put("donotdisturb", MUTE_BELL); put("silent", MUTE_BELL)
        put("payment", "servicePayment"); put("pay", "servicePayment")
        put("creditrepay", "serviceCreditRepay")
        put("weilidai", "serviceWeilidai")
        put("licaitong", "serviceLicaitong")
        put("phonerecharge", "servicePhoneRecharge")
        put("utility", "serviceUtility")
        put("city", "serviceCity")
        put("medical", "serviceMedical")
        put("travel", "serviceTravel")
        put("trainflight", "serviceTrainFlight")
        put("didi", "serviceDidi")
        put("hotel", "serviceHotel")
        put("brand", "serviceBrand")
        put("jd", "serviceJD")
        put("movie", "serviceMovie")
    }

    private fun compact(raw: String): String =
        raw.trim().lowercase().replace("_", "").replace("-", "").replace(" ", "")

    fun canonical(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return CANON[compact(t)] ?: t
    }

    fun serviceKeyForLabel(label: String): String? {
        val t = label.trim().replace("\u200b", "").replace("\ufeff", "")
        if (t.isEmpty()) return null
        for ((kw, key) in SERVICE_RULES) {
            if (t.equals(kw, ignoreCase = true)) return key
        }
        for ((kw, key) in SERVICE_RULES.sortedByDescending { it.first.length }) {
            if (t.contains(kw, ignoreCase = true)) return key
        }
        return null
    }
}
