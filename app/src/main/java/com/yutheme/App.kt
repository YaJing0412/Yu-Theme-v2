package com.yutheme

import android.app.Application
import android.content.Context
import com.yutheme.bridge.ConfigServer
import com.yutheme.bridge.ConfigSource
import com.yutheme.contract.Config
import com.yutheme.ui.DiagStore
import com.yutheme.ui.ThemeStore

/**
 * 模块 App 进程的 Application：唯一职责是把 ui 层的配置存储接到桥上
 * （微信进程的广播可能在 App 界面从未打开时就打过来，所以注入必须放在这里而不是 Activity）。
 * 微信进程内不会运行本类（那里只走 Xposed 入口 [ThemeEntry]）。
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ConfigServer.source = object : ConfigSource {
            override fun snapshot(context: Context): Config = Config(
                enabled = ThemeStore.isEnabled(context),
                themeId = ThemeStore.selectedId(context),
                effects = ThemeStore.effects(context),
                animationSpeed = ThemeStore.animationSpeedOverride(context),
                wallpaperOpacity = ThemeStore.wallpaperOpacityOverride(context)
            )

            override fun themeBytes(context: Context, themeId: String?): ByteArray? =
                ThemeStore.pushableZip(context, themeId)

            override fun themeChunk(
                context: Context,
                themeId: String?,
                offset: Long,
                length: Int
            ): com.yutheme.bridge.ConfigSource.ThemeChunk = ThemeStore.readThemeChunk(context, themeId, offset, length)

            override fun onHeartbeat(context: Context, diagJson: String?) {
                diagJson?.let { json -> runCatching { DiagStore.update(context, json) } }
            }
        }
    }
}
