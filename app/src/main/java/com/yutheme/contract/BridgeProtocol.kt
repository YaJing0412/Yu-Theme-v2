package com.yutheme.contract

/** 模块 App 进程 与 微信进程内 Hook 之间通过「显式有序广播」通信（不依赖包可见性 / ContentProvider）。 */
object BridgeProtocol {
    const val MODULE_PACKAGE = "com.yutheme"
    const val RECEIVER_CLASS = "com.yutheme.bridge.ConfigReceiver" // layer:allow 类名字符串，与 AndroidManifest 的 receiver 保持一致

    const val ACTION_QUERY_CONFIG = "com.yutheme.action.QUERY_CONFIG"
    const val ACTION_QUERY_THEME = "com.yutheme.action.QUERY_THEME"
    const val ACTION_CONFIG_CHANGED = "com.yutheme.action.CONFIG_CHANGED"

    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_THEME_ID = "themeId"
    const val EXTRA_ZIP = "zip"
    const val EXTRA_EFFECTS = "effects"
    /** 软件内的动效速度覆盖值（float 倍率；<=0 表示未覆盖、跟随主题包 animationSpeed）。 */
    const val EXTRA_ANIM_SPEED = "animationSpeed"
    /** 软件内的壁纸悬浮层不透明度覆盖值（float 0.05~1.0；<=0 表示未覆盖、跟随主题包 wallpaperOverlayOpacity）。 */
    const val EXTRA_WP_OPACITY = "wallpaperOpacity"
    /** 微信进程回传给模块 App 的诊断快照（JSON 字符串），随 ACTION_QUERY_CONFIG 查询携带。 */
    const val EXTRA_DIAG = "diag"

    const val BUILTIN_THEME_ID = "aurora"
}
