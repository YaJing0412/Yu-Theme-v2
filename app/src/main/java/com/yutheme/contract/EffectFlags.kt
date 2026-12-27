package com.yutheme.contract

/**
 * 主题效果开关位（模块 App 与微信进程共用）：
 * 一个 Long 位掩码，经广播随配置一起下发；微信进程内各模块在应用前查 [isOn]。
 */
object EffectFlags {
    const val WALLPAPER = 1L shl 0          // 壁纸（关闭则退个性纯色 fallback）
    const val CARDS = 1L shl 1              // 玻璃卡片 / 列表净化
    const val BOTTOM_BAR = 1L shl 2         // 悬浮胶囊底栏
    const val CHAT_PAGE = 1L shl 3          // 聊天页：气泡 + 顶栏 + 输入栏
    const val APP_PANEL = 1L shl 4          // 加号面板
    const val EMOJI_PANEL = 1L shl 5        // 表情面板（含删除键）
    const val ICONS = 1L shl 6              // 图标换肤（底栏 / 列表 / 面板 / 菜单）
    const val TAB_BG = 1L shl 7             // 四 Tab 独立背景
    const val UNREAD_HIGHLIGHT = 1L shl 8   // 会话未读突出
    const val ME_SLIM = 1L shl 9            // 我页精简
    const val HIDE_DEVICE_BANNER = 1L shl 10 // 隐藏其他设备横幅
    const val MONET = 1L shl 11             // 莫奈取色（系统壁纸主色）
    const val DIALOG_BLUR = 1L shl 12       // 对话框窗口级模糊
    const val PROFILE_CENTER = 1L shl 13    // 资料卡居中
    const val HIDE_RECENTS = 1L shl 14      // 隐藏下滑「最近」页
    const val HOME_FAB = 1L shl 15          // 主屏悬浮按钮
    const val TAB_LIQUID = 1L shl 16        // 底栏切页液滴动效（主题 token tabSwitchEffect 的软件覆盖开关）

    const val ALL: Long = (1L shl 17) - 1L

    /** 默认开启：除「我页精简」「隐藏下滑最近页」「主屏悬浮按钮」这三个改变入口/实验项外全开。 */
    const val DEFAULT: Long = ALL and ME_SLIM.inv() and HIDE_RECENTS.inv() and HOME_FAB.inv()

    @Volatile
    var current: Long = DEFAULT

    fun isOn(mask: Long): Boolean = (current and mask) != 0L

    fun isOn(flags: Long, mask: Long): Boolean = (flags and mask) != 0L
}
