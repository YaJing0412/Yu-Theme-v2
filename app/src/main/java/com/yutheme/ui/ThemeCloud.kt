package com.yutheme.ui

import android.content.Context
import android.content.SharedPreferences

/** 云端主题条目（将来接入云服务时的数据结构）。 */
data class CloudTheme(
    val id: String,
    val name: String,
    val version: String,
    val author: String = "",
    val description: String = "",
    val url: String = "",
    val previewUrl: String = "",
    val tags: List<String> = emptyList(),
    val orderId: String? = null
)

/** 云端主题源接口：后期接入下发服务只需提供实现并赋给 [ThemeCloud.source]。 */
interface ThemeCloudSource {
    fun list(): List<CloudTheme>
    fun fetch(theme: CloudTheme): ByteArray?
    fun orders(): List<String> = emptyList()
    fun preview(url: String): ByteArray? = null
}

object NoopCloudSource : ThemeCloudSource {
    override fun list(): List<CloudTheme> = emptyList()
    override fun fetch(theme: CloudTheme): ByteArray? = null
}

/**
 * 云端下发入口（预留）：默认未接入，所有列表为空、不产生网络请求。
 * 接入后：主题页/订单记录自动读取远程数据，[hasUpdate] 驱动「有更新」角标。
 */
object ThemeCloud {
    @Volatile
    var source: ThemeCloudSource = NoopCloudSource

    val isConfigured: Boolean get() = source !== NoopCloudSource

    private const val PREFS = "yutheme_cloud"
    private var prefsRef: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefsRef == null) prefsRef = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    fun orders(ctx: Context): List<String> {
        if (!isConfigured) return emptyList()
        return runCatching { source.orders() }.getOrDefault(emptyList())
    }

    fun hasUpdate(id: String, localVersion: String): Boolean {
        if (!isConfigured) return false
        val remote = runCatching { source.list().firstOrNull { it.id == id }?.version }.getOrNull() ?: return false
        return compareVersion(remote, localVersion) > 0
    }

    private fun compareVersion(a: String, b: String): Int {
        val pa = a.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val pb = b.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
