package com.yutheme.core

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 微信进程内的诊断状态：各 Hook 模块 install 成败、session 摘要、微信版本。
 * 随 ACTION_QUERY_CONFIG 查询广播回传给模块 App —— 模块 App 收到查询本身即证明
 * Hook 注入存活（心跳），回传内容供「模块自检」逐项展示。
 */
object DiagnosticsState {
    private const val MODULE_VERSION = "2.1.0"

    /** install 结果：模块名 -> 错误信息（空串 = 成功；ConcurrentHashMap 不接受 null value）。 */
    private val installs = ConcurrentHashMap<String, String>()

    /** session 摘要（setSession 后更新）。 */
    @Volatile
    private var sessionJson: JSONObject = JSONObject()

    @Volatile
    var startedAt: Long = 0L
        private set

    fun markStart() {
        if (startedAt == 0L) startedAt = System.currentTimeMillis()
    }

    /** 记录一个 Hook 模块的安装结果（err 为 null 表示成功）。 */
    fun recordInstall(name: String, err: String? = null) {
        installs[name] = err?.take(160) ?: ""
    }

    /** 记录 session 摘要（setSession 后调用）。 */
    fun recordSession(
        themeId: String,
        version: Int,
        effects: Long,
        animSpeed: Float,
        tabIcons: Int,
        panels: Int,
        hasBackground: Boolean
    ) {
        sessionJson = JSONObject().apply {
            put("theme", themeId)
            put("v", version)
            put("effects", effects)
            put("animSpeed", animSpeed.toDouble())
            put("tabIcons", tabIcons)
            put("panels", panels)
            put("bg", hasBackground)
        }
    }

    /** 热目录（微信 files/YuTheme）当前解析出的主题；null = 热目录为空。 */
    @Volatile
    private var hotJson: JSONObject? = null

    /** 登记热目录主题（onHotTheme 调用）；id 为 null 表示热目录已清空。 */
    fun recordHot(id: String?, name: String? = null, version: String? = null) {
        hotJson = if (id == null) null else JSONObject().apply {
            put("id", id)
            put("name", name ?: id)
            put("version", version ?: "")
        }
    }

    /** 汇总诊断快照 JSON（微信进程内运行时真值）。 */
    fun snapshotJson(context: Context?): String {
        return try {
            JSONObject().apply {
                put("modVer", MODULE_VERSION)
                put("wechat", hostVersion(context))
                put("android", Build.VERSION.RELEASE ?: "")
                put("device", Build.MODEL ?: "")
                put("uptime", startedAt)
                put("hooks", JSONObject().apply { for ((k, v) in installs) put(k, v.isEmpty()) })
                put("hookErrors", JSONObject().apply {
                    for ((k, v) in installs) if (v.isNotEmpty()) put(k, v)
                })
                put("session", sessionJson)
                put("hotTheme", hotJson ?: JSONObject.NULL)
            }.toString()
        } catch (_: Throwable) {
            "{}"
        }
    }

    /** 微信宿主版本名（拿不到时返回空串）。 */
    private fun hostVersion(context: Context?): String = runCatching {
        val ctx = context ?: return ""
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    }.getOrDefault("")
}
