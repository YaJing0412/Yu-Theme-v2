package com.yutheme.ui

import android.content.Context

/**
 * 模块 App 侧的诊断存储：保存微信进程最近一次 QUERY_CONFIG 心跳携带的诊断快照。
 * 收到查询 = 微信进程里 Hook 代码正在运行（注入存活的最硬证据）。
 */
object DiagStore {
    private const val PREFS = "yutheme_diag"
    private const val KEY_JSON = "diag_json"
    private const val KEY_SEEN = "last_seen_at"

    /** 记录一次心跳（微信侧发来 QUERY_CONFIG 时调用）。 */
    fun update(context: Context, json: String?) {
        prefs(context).edit()
            .putString(KEY_JSON, json ?: "{}")
            .putLong(KEY_SEEN, System.currentTimeMillis())
            .apply()
        // 快照里带热目录主题信息 → 同步到主题列表的数据源
        runCatching { HotThemes.update(context, json) }
    }

    /** 最近一次诊断快照 JSON（无心跳时返回 null）。 */
    fun json(context: Context): String? = prefs(context).getString(KEY_JSON, null)

    /** 最近一次心跳时间戳（0 = 从未收到）。 */
    fun lastSeenAt(context: Context): Long = prefs(context).getLong(KEY_SEEN, 0L)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
