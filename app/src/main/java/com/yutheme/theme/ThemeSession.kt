package com.yutheme.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Log
import com.yutheme.contract.EffectFlags

/** 九宫格气泡图片（源图像素四边不拉伸区）。 */
class BubblePatch(val bitmap: Bitmap, val left: Int, val top: Int, val right: Int, val bottom: Int)

/** 底栏 Tab 图标（Bitmaps 已解码；tint=true 时按选中/未选中用主题色着色）。 */
class TabIcon(val normal: Bitmap, val selected: Bitmap?, val tint: Boolean)

/**
 * 一次主题加载的运行时快照：主题参数 + 解码后的壁纸/气泡/图标 Bitmap。
 * 所有像素值在这里一次算好，绘制/布局阶段不再解析 JSON。
 */
class ThemeSession(
    val theme: Theme,
    val background: Bitmap?,
    val density: Float,
    val version: Int,
    /** 效果开关位掩码（EffectFlags）；关闭某些位时对应资源不加载。 */
    val effects: Long = EffectFlags.ALL,
    overrideAccent: Int? = null,
    overrideBubbleOut: Int? = null,
    /** 软件内写入的速度覆盖值；<=0 表示未覆盖、跟随主题 token。 */
    animationSpeedOverride: Float = 0f,
    /** 软件内写入的壁纸悬浮层不透明度覆盖值；<=0 表示未覆盖、跟随主题 token。 */
    wallpaperOpacityOverride: Float = 0f,
    /** 莫奈取色 accent：仅在主题包未显式定义 accent token 时兜底，避免系统壁纸色覆盖主题设计色。 */
    monetAccent: Int? = null
) {
    val themeId: String get() = theme.id
    val styleKey: String = "v$version:${theme.id}:$effects:${overrideAccent ?: 0}:${overrideBubbleOut ?: 0}"

    private fun dp(token: String, default: Float): Float = theme.dp(token, default) * density

    private fun dpAny(primary: String, fallback: String, default: Float): Float = when {
        theme.has(primary) -> theme.dp(primary, default) * density
        theme.has(fallback) -> theme.dp(fallback, default) * density
        else -> default * density
    }

    val cardColor: Int = theme.color("backdropCard", ThemeDefaults.BACKDROP_CARD)
    val barColor: Int = theme.color("backdropBar", ThemeDefaults.BACKDROP_BAR)
    val scrimColor: Int = theme.color("backdropScrim", ThemeDefaults.BACKDROP_SCRIM)
    val bottomColor: Int = theme.color("backdropBottom", ThemeDefaults.BACKDROP_BOTTOM)
    val footerColor: Int = theme.color("backdropFooter", ThemeDefaults.BACKDROP_FOOTER)
    val fallbackColor: Int = theme.color("backdropFallback", ThemeDefaults.BACKDROP_FALLBACK)
    val rimColor: Int = theme.color("glassRim", 0xFFFFFFFF.toInt())
    val dividerColor: Int = theme.color("divider", ThemeDefaults.DIVIDER)
    val textPrimary: Int = theme.color("textPrimary", ThemeDefaults.TEXT_PRIMARY)
    val textSecondary: Int = theme.color("textSecondary", ThemeDefaults.TEXT_SECONDARY)
    val textTertiary: Int = theme.color("textTertiary", ThemeDefaults.TEXT_TERTIARY)
    val textOnDark: Int = theme.color("textOnDark", ThemeDefaults.TEXT_ON_DARK)
    /** 由主题包主文字亮度自动推断主题是浅底（暗字）还是深底（白字），用于状态栏图标与对比度统一。 */
    val isLightTheme: Boolean = run {
        val lum = (Color.red(textPrimary) * 299 + Color.green(textPrimary) * 587 + Color.blue(textPrimary) * 114) / 1000
        lum < 140
    }
    val accentColor: Int = overrideAccent
        ?: (if (theme.has("accent")) theme.color("accent", ThemeDefaults.ACCENT) else monetAccent)
        ?: theme.color("accent", ThemeDefaults.ACCENT)
    val bubbleIn: Int = theme.color("bubbleIn", ThemeDefaults.BUBBLE_IN)
    val bubbleOut: Int = overrideBubbleOut ?: theme.color("bubbleOut", ThemeDefaults.BUBBLE_OUT)
    val bubbleInText: Int = theme.color("bubbleInText", ThemeDefaults.BUBBLE_IN_TEXT)
    val bubbleOutText: Int = theme.color("bubbleOutText", ThemeDefaults.BUBBLE_OUT_TEXT)
    /** 可选气泡图片（assets.bubbles.in/out 九宫格）；为空时按 bubbleIn/bubbleOut 颜色 + radiusBubble 绘制。 */
    val bubbleInPatch: BubblePatch? = decodeBubblePatch(theme, out = false)
    val bubbleOutPatch: BubblePatch? = decodeBubblePatch(theme, out = true)
    /** 纯色气泡是否在靠头像一侧画小尾巴（图片气泡自带造型时不画）。 */
    val bubbleTail: Boolean = theme.flag("bubbleTail", true)
    val bubbleTailPx: Float = 6f * density
    /** 悬浮底栏 4 个 Tab 的可替换图标（顺序：首页/通讯录/发现/我），缺省项为 null 走原生镜像。 */
    val bottomBarIcons: List<TabIcon?> = if (EffectFlags.isOn(effects, EffectFlags.ICONS)) decodeTabIcons(theme) else emptyList()
    /** 切页动画总闸见下方「动画主题能力」段：主题自带 effects.tabSwitch 用自带动画，否则回退默认水滴动效。 */
    /**
     * 动效速度倍率（1=原速，2=两倍速，时长 = 基准 / 倍率）：作用于底栏切页液滴飞行/落点爆开与胶囊果冻回弹。
     * 取值优先级：软件覆盖值（>0）> 主题 token `animationSpeed` > 默认 1；非法/越界钳制到 [0.25, 4]。
     */
    val animationSpeed: Float = run {
        val raw = if (animationSpeedOverride > 0f) animationSpeedOverride else theme.number("animationSpeed", ThemeDefaults.ANIMATION_SPEED)
        if (raw.isFinite() && raw > 0f) raw.coerceIn(ThemeDefaults.ANIMATION_SPEED_MIN, ThemeDefaults.ANIMATION_SPEED_MAX)
        else ThemeDefaults.ANIMATION_SPEED
    }
    /** 聊天「+」加号面板：底色 / 磁贴底色 / 圆角 / 图标尺寸，全部可由主题 token 驱动。 */
    val panelColor: Int = theme.color("panelColor", ThemeDefaults.PANEL)
    val panelItemColor: Int = theme.color("panelItemColor", ThemeDefaults.PANEL_ITEM)
    /** 面板线框颜色（缺省沿用 glassRim 66% 高光）；panelColor 全透明时由它框住面板区域。 */
    val panelBorderColor: Int = theme.color("panelBorderColor", withAlpha(rimColor, 0x66))
    val panelBorderWidthPx: Float = dp("panelBorderWidth", ThemeDefaults.PANEL_BORDER_WIDTH).coerceAtLeast(0f)
    val panelCornerPx: Float = dp("panelRadius", ThemeDefaults.PANEL_RADIUS)
    val panelItemCornerPx: Float = dp("panelItemRadius", ThemeDefaults.PANEL_ITEM_RADIUS)
    val panelIconSizePx: Float = dp("panelIconSize", ThemeDefaults.PANEL_ICON_SIZE)
    /** 加号面板可替换图标：规范 key → Bitmap（assets.appPanel.icons 或 assets/icons/panel_<key>.png 约定）。 */
    val appPanelIcons: Map<String, Bitmap> = if (EffectFlags.isOn(effects, EffectFlags.ICONS)) decodeAppPanelIcons(theme) else emptyMap()
    /** 首页右上角「+」菜单可替换图标：规范 key → Bitmap（assets.menu.icons 或 assets/icons/menu_<key>.png）。 */
    val menuIcons: Map<String, Bitmap> = if (EffectFlags.isOn(effects, EffectFlags.ICONS)) decodeNamedIcons(theme, theme.pack?.menuIconSpecs, "menu") else emptyMap()
    /** 通讯录/发现/我 页面列表可替换图标：规范 key → Bitmap（assets.pageIcons 或 assets/icons/page_<key>.png）。 */
    val pageIcons: Map<String, Bitmap> = if (EffectFlags.isOn(effects, EffectFlags.ICONS)) decodeNamedIcons(theme, theme.pack?.pageIconSpecs, "page") else emptyMap()
    /** 通用 UI 图标（顶栏搜索/+号/已登录电脑/免打扰/服务页 16 项）：规范 key → Bitmap（assets.uiIcons 或 assets/icons/ui_<key>.png）。 */
    val uiIcons: Map<String, Bitmap> = if (EffectFlags.isOn(effects, EffectFlags.ICONS)) decodeUiIcons(theme) else emptyMap()
    /** 四 Tab 独立背景（0 首页 / 1 通讯录 / 2 发现 / 3 我）；空列表表示统一壁纸。 */
    val tabBackgrounds: List<Bitmap?> = if (EffectFlags.isOn(effects, EffectFlags.TAB_BG)) decodeTabBackgrounds(theme) else emptyList()

    val cornerCardPx: Float = dp("radiusCard", ThemeDefaults.RADIUS_CARD)
    /** 兼容 theme.json 里的 barRadius 与旧字段 radiusBar。 */
    val barCornerPx: Float = dpAny("barRadius", "radiusBar", ThemeDefaults.RADIUS_BAR)
    val inputRadiusPx: Float = dp("radiusInput", ThemeDefaults.RADIUS_INPUT)
    val inputOutlineColor: Int = theme.color("inputOutlineColor", ThemeDefaults.INPUT_OUTLINE_COLOR)
    val inputOutlineWidthPx: Float = dp("inputOutlineWidth", ThemeDefaults.INPUT_OUTLINE_WIDTH).coerceAtLeast(1f)
    val bubbleRadiusPx: Float = dp("radiusBubble", ThemeDefaults.RADIUS_BUBBLE)
    val cardInsetPx: Int = dp("cardInset", ThemeDefaults.CARD_INSET).toInt()
    val cardGapPx: Int = dp("cardGap", ThemeDefaults.CARD_GAP).toInt()
    val rowMinHeightPx: Int = dp("rowMinHeight", ThemeDefaults.ROW_MIN_HEIGHT).toInt()
    val rowMaxHeightPx: Int = dp("rowMaxHeight", ThemeDefaults.ROW_MAX_HEIGHT).toInt()
    val bubblePadHPx: Int = dp("bubblePaddingH", ThemeDefaults.BUBBLE_PAD_H).toInt()
    val bubblePadVPx: Int = dp("bubblePaddingV", ThemeDefaults.BUBBLE_PAD_V).toInt()
    val glassBlurPx: Float = dp("glassBlur", ThemeDefaults.GLASS_BLUR).coerceIn(0f, 80f * density)
    val wallpaperBlurPx: Float = dp("wallpaperBlur", ThemeDefaults.WALLPAPER_BLUR).coerceIn(0f, 40f * density)
    val rimWidthPx: Float = (density * 1.0f).coerceAtLeast(1f)

    // ---- 全屏壁纸悬浮层（对标 wcx 主题工坊的顶层蒙版方案）----
    /** 总开关：主题可用 token `wallpaperOverlay=false` 关闭。默认开。 */
    val wallpaperOverlayEnabled: Boolean = theme.flag("wallpaperOverlay", true)
    /** 悬浮层不透明度（0.05~1.0）：软件覆盖值 > 主题 token `wallpaperOverlayOpacity`（默认 0.40，对标 wcx）。 */
    val wallpaperOverlayOpacity: Float = run {
        val raw = if (wallpaperOpacityOverride > 0f) wallpaperOpacityOverride
        else theme.number("wallpaperOverlayOpacity", 0.40f)
        raw.coerceIn(0.05f, 1.0f)
    }
    /** 悬浮层壁纸字节：token assets.wallpaper > 聊天背景图（同图双用，不重复打资源）。 */
    val wallpaperOverlayBytes: ByteArray? = run {
        val rel = theme.pack?.assetIndex?.get("wallpaper")?.takeIf { it.isNotBlank() }
        theme.pack?.assetBytes(rel) ?: theme.pack?.backgroundBytes()
    }

    // ---- 拟物（Soft Depth）主题能力：全部由 token 驱动，缺省关闭 ----
    /** 总开关：false 时所有组件走原有玻璃/描边逻辑，老主题零变化。 */
    val depthEnabled: Boolean = theme.flag("depthEnabled", false)
    val depthMode: String = theme.pack?.rawTokens?.get("depthMode")?.toString()?.trim()?.lowercase()
        ?: ThemeDefaults.DEPTH_MODE
    val depthLightColor: Int = theme.color("depthLightColor", ThemeDefaults.DEPTH_LIGHT)
    val depthShadowColor: Int = theme.color("depthShadowColor", ThemeDefaults.DEPTH_SHADOW)
    val depthBlurPx: Float = dp("depthBlur", ThemeDefaults.DEPTH_BLUR).coerceIn(0f, 24f * density)
    val depthOffsetPx: Float = dp("depthOffset", ThemeDefaults.DEPTH_OFFSET).coerceIn(0f, 12f * density)
    val depthIntensity: Float = theme.number("depthIntensity", ThemeDefaults.DEPTH_INTENSITY)
        .let { if (it.isFinite()) it.coerceIn(0f, 2f) else ThemeDefaults.DEPTH_INTENSITY }
    val depthRim: Boolean = theme.flag("depthRim", ThemeDefaults.DEPTH_RIM)
    private val depthTargets: Set<String> = run {
        val raw = theme.pack?.rawTokens?.get("depthTargets")?.toString()
            ?: ThemeDefaults.DEPTH_TARGETS
        raw.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    }

    /** 查询某个组件是否启用拟物以及凸起/凹槽模式。 */
    fun depthModeFor(target: String): DepthMode {
        if (!depthEnabled || target !in depthTargets) return DepthMode.OFF
        return when (depthMode) {
            "raised" -> DepthMode.RAISED
            "inset" -> DepthMode.INSET
            "mixed" -> if (target == "input") DepthMode.INSET else DepthMode.RAISED
            else -> DepthMode.OFF
        }
    }

    // ---- 布局主题能力（缺省保持引擎原值） ----
    // 注意：必须用 theme.dp（裸 dp 数值）钳制——dp() 已乘 density，若在 px 上按 dp 区间
    // 钳制再乘一次 density，会把 58dp 的胶囊钳成 96dp（v2.2 起底栏/弹窗全部尺寸膨胀的根因）
    private fun dpClamped(token: String, default: Float, min: Float, max: Float): Float =
        theme.dp(token, default).coerceIn(min, max)
    val barHeightPx: Int = (dpClamped("barHeight", ThemeDefaults.BAR_HEIGHT, 40f, 96f) * density).toInt()
    val barSideMarginPx: Int = (dpClamped("barSideMargin", ThemeDefaults.BAR_SIDE_MARGIN, 0f, 64f) * density).toInt()
    val barBottomMarginPx: Int = (dpClamped("barBottomMargin", ThemeDefaults.BAR_BOTTOM_MARGIN, 0f, 64f) * density).toInt()
    val barIconSizePx: Int = (dpClamped("barIconSize", ThemeDefaults.BAR_ICON_SIZE, 14f, 40f) * density).toInt()
    val barBadgeSizePx: Int = (dpClamped("barBadgeSize", ThemeDefaults.BAR_BADGE_SIZE, 10f, 28f) * density).toInt()
    val barDotSizePx: Int = (dpClamped("barDotSize", ThemeDefaults.BAR_DOT_SIZE, 4f, 18f) * density).toInt()
    val barTextSizeSp: Float = theme.number("barTextSize", ThemeDefaults.BAR_TEXT_SIZE).coerceIn(7f, 18f)
    val barPaddingHPx: Int = (dpClamped("barPaddingH", ThemeDefaults.BAR_PADDING_H, 0f, 32f) * density).toInt()
    val popupRadiusPx: Float = dpClamped("popupRadius", ThemeDefaults.POPUP_RADIUS, 0f, 32f) * density
    val popupPaddingVPx: Int = (dpClamped("popupPaddingV", ThemeDefaults.POPUP_PADDING_V, 0f, 24f) * density).toInt()

    // ---- 效果主题能力 ----
    val barElevationPx: Float = dpClamped("barElevation", ThemeDefaults.BAR_ELEVATION, 0f, 24f) * density
    val popupElevationPx: Float = dpClamped("popupElevation", ThemeDefaults.POPUP_ELEVATION, 0f, 24f) * density
    val popupShadowColor: Int = theme.color("popupShadowColor", ThemeDefaults.POPUP_SHADOW)

    // ---- 动画主题能力（时长/形态参数，均受 animationSpeed 统一倍率） ----
    // 切页动画两级规则：主题包 theme.json 声明了 effects.tabSwitch 节点（解析为 tabFx.* token）时
    // 使用主题自带切页动画（Tap Bar 胶囊式）；未声明的主题回退引擎默认水滴动效（TabLiquidEffect）。
    /** 主题包是否声明了自带切页动画（effects.tabSwitch 节点）。 */
    private val tabFxDeclared: Boolean = theme.flag("tabFx.defined", false)
    /** 自带切页动画开关：声明了节点则读 tabFx.enabled（默认开）；未声明视作走默认动画。 */
    private val tabFxEnabled: Boolean = if (tabFxDeclared) theme.flag("tabFx.enabled", true) else true
    /** 切页动效总闸（软件开关 EffectFlags.TAB_LIQUID，主题页控制）：自带/默认动画共用。 */
    val tabSwitchEffect: Boolean = tabFxEnabled && EffectFlags.isOn(effects, EffectFlags.TAB_LIQUID)
    /** 主题自带切页动画（Tap Bar 胶囊式）生效：仅当主题包声明并启用了 effects.tabSwitch。 */
    val tabCustomEffect: Boolean = tabFxDeclared && tabSwitchEffect
    /** 引擎默认水滴动效生效：主题包未声明自带动画时回退使用。 */
    val tabLiquidEffect: Boolean = !tabFxDeclared && tabSwitchEffect
    /** 动画专属颜色：动画色独立于 UI accent（不受莫奈取色/换主题影响），缺省跟随主题 accent。 */
    val tabEffectColor: Int = theme.color("tabFx.color", accentColor)
    /** tabFx.* 优先，兼容回退 v1 旧 token 名，再回退内置默认。 */
    private fun fxNum(primary: String, legacy: String, default: Float): Float = when {
        theme.has(primary) -> theme.number(primary, default)
        theme.has(legacy) -> theme.number(legacy, default)
        else -> default
    }
    val tabLiquidFlightMs: Float = fxNum("tabFx.flightMs", "tabLiquidFlightMs", ThemeDefaults.TAB_LIQUID_FLIGHT_MS)
        .let { if (it.isFinite()) it.coerceIn(40f, 2000f) else ThemeDefaults.TAB_LIQUID_FLIGHT_MS }
    val tabLiquidSplashMs: Float = fxNum("tabFx.splashMs", "tabLiquidSplashMs", ThemeDefaults.TAB_LIQUID_SPLASH_MS)
        .let { if (it.isFinite()) it.coerceIn(40f, 2000f) else ThemeDefaults.TAB_LIQUID_SPLASH_MS }
    val tabLiquidArcLiftPx: Float = fxNum("tabFx.arcLift", "tabLiquidArcLift", ThemeDefaults.TAB_LIQUID_ARC_LIFT)
        .let { if (it.isFinite()) it.coerceIn(0f, 40f) else ThemeDefaults.TAB_LIQUID_ARC_LIFT } * density
    val tabLiquidDotSizePx: Float = fxNum("tabFx.dotSize", "tabLiquidDotSize", ThemeDefaults.TAB_LIQUID_DOT_SIZE)
        .let { if (it.isFinite()) it.coerceIn(1f, 16f) else ThemeDefaults.TAB_LIQUID_DOT_SIZE } * density
    val tabLiquidParticles: Int = fxNum("tabFx.particles", "tabLiquidParticles", ThemeDefaults.TAB_LIQUID_PARTICLES.toFloat())
        .toInt().coerceIn(0, 80)
    val tabLiquidGravityPx: Float = fxNum("tabFx.gravity", "tabLiquidGravity", ThemeDefaults.TAB_LIQUID_GRAVITY)
        .let { if (it.isFinite()) it.coerceIn(0f, 48f) else ThemeDefaults.TAB_LIQUID_GRAVITY } * density
    /** 胶囊果冻回弹：默认随动画总闸（自带/默认动画共用）；主题可用 tabFx.bounce=false 单独关掉。 */
    val tabBounceEffect: Boolean = theme.flag("tabFx.bounce", true) && tabSwitchEffect
    val tabBounceDurationMs: Float = fxNum("tabFx.bounceDurationMs", "tabBounceDurationMs", ThemeDefaults.TAB_BOUNCE_DURATION_MS)
        .let { if (it.isFinite()) it.coerceIn(80f, 3000f) else ThemeDefaults.TAB_BOUNCE_DURATION_MS }
    val tabBounceAmplitude: Float = fxNum("tabFx.bounceAmplitude", "tabBounceAmplitude", ThemeDefaults.TAB_BOUNCE_AMPLITUDE)
        .let { if (it.isFinite()) it.coerceIn(0f, 0.3f) else ThemeDefaults.TAB_BOUNCE_AMPLITUDE }
    val tabRefreshDelayMs: Long = theme.number("tabRefreshDelayMs", ThemeDefaults.TAB_REFRESH_DELAY_MS.toFloat())
        .toLong().coerceIn(0L, 1000L)

    companion object {
        private const val TAG = "YuTheme"

        fun decodeBackground(bytes: ByteArray?, density: Float): Bitmap? {
            if (bytes == null || bytes.isEmpty()) return null
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                // 壁纸本身是虚化图，半分辨率解码即可，省 3/4 内存
                var sample = 2
                while (bounds.outWidth / sample > 1080) sample *= 2
                BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                )
            } catch (t: Throwable) {
                Log.w(TAG, "decode background failed: ${t.message}")
                null
            }
        }

        private fun decodeAssetBitmap(theme: Theme, rel: String?): Bitmap? {
            val bytes = theme.pack?.assetBytes(rel) ?: return null
            if (bytes.isEmpty()) return null
            return try {
                BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                )
            } catch (t: Throwable) {
                Log.w(TAG, "decode asset $rel failed: ${t.message}")
                null
            }
        }

        private fun decodeAppPanelIcons(theme: Theme): Map<String, Bitmap> {
            val out = HashMap<String, Bitmap>()
            val pack = theme.pack ?: return out
            for ((k, rel) in pack.appPanelIconSpecs) {
                decodeAssetBitmap(theme, rel)?.let { out[k] = it }
            }
            // 约定兜底：assets/icons/panel_<key>.png 无需在 theme.json 声明也会被识别（方便热替换单张图）
            for (rel in pack.files.keys) {
                val name = rel.substringAfterLast('/')
                if (!name.startsWith("panel_") || !name.endsWith(".png", ignoreCase = true)) continue
                val stem = name.removePrefix("panel_").let { it.substring(0, it.length - 4) }
                val key = PanelKeys.normalize(stem)
                if (key.isEmpty() || out.containsKey(key)) continue
                decodeAssetBitmap(theme, rel)?.let { out[key] = it }
            }
            return out
        }

        private fun decodeNamedIcons(theme: Theme, specs: Map<String, String>?, prefix: String): Map<String, Bitmap> {
            val out = HashMap<String, Bitmap>()
            val pack = theme.pack ?: return out
            specs?.forEach { (k, rel) ->
                decodeAssetBitmap(theme, rel)?.let { out[IconKeys.canonical(k)] = it }
            }
            // 约定兜底：assets/icons/<prefix>_<key>.png 无需在 theme.json 声明
            for (rel in pack.files.keys) {
                val name = rel.substringAfterLast('/')
                if (!name.startsWith(prefix + "_") || !name.endsWith(".png", ignoreCase = true)) continue
                val stem = name.removePrefix(prefix + "_").let { it.substring(0, it.length - 4) }
                val key = IconKeys.canonical(stem)
                if (key.isEmpty() || out.containsKey(key)) continue
                decodeAssetBitmap(theme, rel)?.let { out[key] = it }
            }
            return out
        }

        /** 通用 UI 图标：assets.uiIcons（spec 键经 UiIconKeys.canonical）+ assets/icons/ui_<key>.png 兜底。 */
        private fun decodeUiIcons(theme: Theme): Map<String, Bitmap> {
            val out = HashMap<String, Bitmap>()
            val pack = theme.pack ?: return out
            pack.uiIconSpecs.forEach { (k, rel) ->
                decodeAssetBitmap(theme, rel)?.let { out[UiIconKeys.canonical(k)] = it }
            }
            for (rel in pack.files.keys) {
                val name = rel.substringAfterLast('/')
                if (!name.startsWith("ui_") || !name.endsWith(".png", ignoreCase = true)) continue
                val stem = name.removePrefix("ui_").let { it.substring(0, it.length - 4) }
                val key = UiIconKeys.canonical(stem)
                if (key.isEmpty() || out.containsKey(key)) continue
                decodeAssetBitmap(theme, rel)?.let { out[key] = it }
            }
            return out
        }

        private fun decodeBubblePatch(theme: Theme, out: Boolean): BubblePatch? {
            val spec = if (out) theme.pack?.bubbleOutSpec else theme.pack?.bubbleInSpec
            if (spec == null) return null
            val bmp = decodeAssetBitmap(theme, spec.path) ?: return null
            val w = bmp.width
            val h = bmp.height
            if (w < 4 || h < 4) return null
            val ins = spec.insets
            val l = (ins?.getOrNull(0) ?: (w / 4)).coerceIn(1, w / 2)
            val t = (ins?.getOrNull(1) ?: (h / 4)).coerceIn(1, h / 2)
            val r = (ins?.getOrNull(2) ?: (w / 4)).coerceIn(1, w / 2)
            val b = (ins?.getOrNull(3) ?: (h / 4)).coerceIn(1, h / 2)
            return BubblePatch(bmp, l, t, r, b)
        }

        private fun decodeTabBackgrounds(theme: Theme): List<Bitmap?> {
            val specs = theme.pack?.tabBackgroundSpecs ?: return emptyList()
            if (specs.isEmpty()) return emptyList()
            return List(4) { i -> specs[i]?.let { decodeAssetBitmap(theme, it) } }
        }

        private fun decodeTabIcons(theme: Theme): List<TabIcon?> {
            val specs = theme.pack?.tabIconSpecs ?: return emptyList()
            if (specs.isEmpty()) return emptyList()
            return List(4) { i ->
                val spec = specs.getOrNull(i) ?: return@List null
                val normal = decodeAssetBitmap(theme, spec.normal) ?: return@List null
                val selected = decodeAssetBitmap(theme, spec.selected)
                TabIcon(normal, selected, spec.tint)
            }
        }

        fun blend(color: Int, other: Int, ratio: Float): Int {
            val r = ratio.coerceIn(0f, 1f)
            fun ch(c: Int) = Color.red(c) + ((Color.red(other) - Color.red(c)) * r).toInt()
            fun cg(c: Int) = Color.green(c) + ((Color.green(other) - Color.green(c)) * r).toInt()
            fun cb(c: Int) = Color.blue(c) + ((Color.blue(other) - Color.blue(c)) * r).toInt()
            return Color.argb(
                Color.alpha(color),
                ch(color).coerceIn(0, 255),
                cg(color).coerceIn(0, 255),
                cb(color).coerceIn(0, 255)
            )
        }

        fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}
