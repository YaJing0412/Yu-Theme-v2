package com.yutheme.bridge

import android.content.Context
import com.yutheme.contract.Config

/**
 * 模块 App 进程向微信进程提供数据的入口（依赖倒置：bridge 不认识 ui / ThemeStore）。
 *
 * 由 App 进程启动时（[com.yutheme.App]）注入实现；[ConfigReceiver] 收到查询广播时只调用本接口。
 * 换掉配置存储（SharedPreferences → 数据库 / 云端）时只需替换实现，广播协议与微信侧代码不动。
 */
interface ConfigSource {
    /** 当前配置快照（原始值；越界钳制由微信侧 ConfigClient 统一负责）。 */
    fun snapshot(context: Context): Config

    /** 按 id 返回主题包 zip 字节；内置主题返回 null（微信侧自带内置包字节）。 */
    fun themeBytes(context: Context, themeId: String?): ByteArray?

    /** 主题包 zip 分片：total = 总字节数（-1 表示不存在），bytes = 当前偏移处的分片。 */
    data class ThemeChunk(val total: Long, val bytes: ByteArray?)

    /**
     * 按 offset/length 随机读取主题包 zip 分片（大主题分片广播兜底用，避免 Binder 事务上限）。
     * 默认不支持（返回不存在），实现方按存储能力覆写。
     */
    fun themeChunk(context: Context, themeId: String?, offset: Long, length: Int): ThemeChunk = ThemeChunk(-1L, null)

    /** 微信进程每次查询配置都会带上诊断快照（= Hook 存活心跳）；默认忽略。 */
    fun onHeartbeat(context: Context, diagJson: String?) {}
}
