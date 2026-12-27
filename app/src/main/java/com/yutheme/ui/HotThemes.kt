package com.yutheme.ui

import android.content.Context
import org.json.JSONObject

/**
 * 微信热目录主题在 App 侧的登记表。
 *
 * 背景：热目录 `/sdcard/Android/data/com.tencent.mm/files/YuTheme/` 是微信进程私有目录，模块 App 读不到。
 * 所以热目录里有哪些主题，只能由微信进程通过心跳（QUERY_CONFIG 携带的诊断快照 `hotTheme` 字段）告知 App。
 * App 把它显示在主题列表里；用户选中它之后，微信侧就对该 id 启用热目录版本（即改即看）。
 *
 * 输入：[update] 收到的诊断快照 JSON；输出：[current] 当前热目录主题（null = 热目录为空或尚未收到心跳）。
 */
object HotThemes {
    private const val PREFS = "yutheme_hot"
    private const val KEY_ID = "id"
    private const val KEY_NAME = "name"
    private const val KEY_VERSION = "version"

    data class HotTheme(val id: String, val name: String, val version: String)

    fun update(context: Context, diagJson: String?) {
        val hot = diagJson?.let { runCatching { JSONObject(it).optJSONObject("hotTheme") }.getOrNull() }
        val edit = prefs(context).edit()
        if (hot == null) {
            edit.remove(KEY_ID).remove(KEY_NAME).remove(KEY_VERSION)
        } else {
            edit.putString(KEY_ID, hot.optString("id"))
                .putString(KEY_NAME, hot.optString("name"))
                .putString(KEY_VERSION, hot.optString("version"))
        }
        edit.apply()
    }

    fun current(context: Context): HotTheme? {
        val p = prefs(context)
        val id = p.getString(KEY_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        return HotTheme(id, p.getString(KEY_NAME, id) ?: id, p.getString(KEY_VERSION, "") ?: "")
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
