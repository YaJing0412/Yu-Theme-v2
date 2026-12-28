package com.yutheme.contract

/**
 * 模块配置快照：模块 App ↔ 微信进程之间传递的**唯一**配置结构（广播 extras 的类型化视图）。
 *
 * 这是跨进程契约的一部分 —— 字段只能新增（给默认值），不得改名、改类型、删除。
 * 新增字段时必须同步三处：[BridgeProtocol] 的 EXTRA 常量、bridge/ConfigReceiver（App 侧打包）、
 * bridge/ConfigClient（微信侧解包）。
 */
data class Config(
    /** 主题引擎总开关；false = 微信保持原生界面（微信行为类功能不受影响）。 */
    val enabled: Boolean,
    /** 选中的主题 id；[BridgeProtocol.BUILTIN_THEME_ID] 表示内置 Aurora。 */
    val themeId: String,
    /** 效果开关位掩码，见 [EffectFlags]。 */
    val effects: Long = EffectFlags.ALL,
    /** 软件覆盖的动效速度倍率（<=0 = 未覆盖、跟随主题 token）。 */
    val animationSpeed: Float = 0f,
    /** 软件覆盖的壁纸悬浮层不透明度（<=0 = 未覆盖、跟随主题 token）。 */
    val wallpaperOpacity: Float = 0f
)
