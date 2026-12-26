package com.yutheme.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.yutheme.BuildConfig

/**
 * Yu-Theme v2 主题引擎管理界面（纯原生 View 自绘，Figma 小清新玻璃风）。
 * 四个 Tab：主页 / 主题 / 日志 / 设置；底栏为悬浮胶囊（与微信内注入底栏同一视觉语言）。
 */
class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var contentHost: FrameLayout
    private lateinit var tabBar: LinearLayout

    private var currentTab = 0
    private var themeSegment = 0
    private var topInset = 0
    private var bottomInset = 0
    private var lastRenderedAt = 0L
    private var switchSelected: Switch? = null

    // ── 视觉 token ────────────────────────────────────────────────────────────
    private val ink = 0xFF1B2A38.toInt()
    private val ink2 = 0xFF5B6E7F.toInt()
    private val ink3 = 0xFF93A6B8.toInt()
    private val accent = 0xFF2BB89A.toInt()
    private val accentBlue = 0xFF3B8CFF.toInt()
    private val pillSelBg = 0xFFDDF5EF.toInt()
    private val pillSelText = 0xFF0E9F7E.toInt()
    private val activeBg = 0xFFDCF7EA.toInt()
    private val activeText = 0xFF12A150.toInt()
    private val warnBg = 0xFFFFECE8.toInt()
    private val warnText = 0xFFE5484D.toInt()
    private val coral = 0xFFF26D7D.toInt()
    private val starColor = 0xFFF5A623.toInt()

    private data class TabItem(val title: String, val icon: Int)

    private val tabs = listOf(
        TabItem("主页", TabIconView.ICON_HOME),
        TabItem("主题", TabIconView.ICON_THEME),
        TabItem("日志", TabIconView.ICON_LOG),
        TabItem("设置", TabIconView.ICON_SETTINGS)
    )

    private data class EffectItem(val mask: Long, val title: String, val desc: String)

    private val effectGroups: List<Pair<String, List<EffectItem>>> = listOf(
        "基础外观" to listOf(
            EffectItem(com.yutheme.core.EffectFlags.WALLPAPER, "壁纸", "主题壁纸铺底；关闭后退个性纯色"),
            EffectItem(com.yutheme.core.EffectFlags.CARDS, "玻璃卡片", "首页/二级页玻璃卡片与列表净化"),
            EffectItem(com.yutheme.core.EffectFlags.ICONS, "图标换肤", "底栏 / 列表 / 面板 / 菜单图标替换")
        ),
        "页面与面板" to listOf(
            EffectItem(com.yutheme.core.EffectFlags.BOTTOM_BAR, "悬浮胶囊底栏", "独立悬浮圆角底栏，复用原生 4 Tab"),
            EffectItem(com.yutheme.core.EffectFlags.CHAT_PAGE, "聊天页", "气泡、顶栏、输入栏主题化"),
            EffectItem(com.yutheme.core.EffectFlags.APP_PANEL, "加号面板", "聊天「+」面板玻璃表面与图标"),
            EffectItem(com.yutheme.core.EffectFlags.EMOJI_PANEL, "表情面板", "表情面板底色与删除键主题化"),
            EffectItem(com.yutheme.core.EffectFlags.TAB_BG, "四 Tab 独立背景", "主题包可为 4 个 Tab 各配一张背景图")
        ),
        "附加美化" to listOf(
            EffectItem(com.yutheme.core.EffectFlags.UNREAD_HIGHLIGHT, "会话未读突出", "有未读消息的会话行加主题色描边高亮"),
            EffectItem(com.yutheme.core.EffectFlags.ME_SLIM, "我页精简", "隐藏 朋友圈 / 视频号 / 卡包 / 表情 行"),
            EffectItem(com.yutheme.core.EffectFlags.HIDE_DEVICE_BANNER, "隐藏其他设备横幅", "隐藏首页顶部「其他设备已登录」提示"),
            EffectItem(com.yutheme.core.EffectFlags.MONET, "莫奈取色", "按系统壁纸主色覆盖强调色与发送气泡色"),
            EffectItem(com.yutheme.core.EffectFlags.DIALOG_BLUR, "对话框背景模糊", "对话框窗口级背景模糊（Android 12+）"),
            EffectItem(com.yutheme.core.EffectFlags.PROFILE_CENTER, "资料卡居中", "「我」页资料卡水平居中"),
            EffectItem(com.yutheme.core.EffectFlags.HIDE_RECENTS, "隐藏下滑「最近」页", "拦截主页下滑呼出「最近」页手势"),
            EffectItem(com.yutheme.core.EffectFlags.HOME_FAB, "主屏悬浮按钮（实验）", "预留位；当前版本不改变界面")
        )
    )

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density
    private fun color(hex: Long): Int = hex.toInt()

    // ── 生命周期 ─────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeCloud.init(applicationContext)
        // v1 旧配置可能指向已下线的主题（如 visionglass）：自动回落到内置 Aurora
        if (ThemeStore.find(this, ThemeStore.selectedId(this)) == null) {
            ThemeStore.select(this, ThemeStore.BUILTIN_ID)
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        runCatching {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }

        root = FrameLayout(this)
        root.addView(GlassBackdropView(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        contentHost = FrameLayout(this)
        root.addView(contentHost, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = roundedBg(0xD9FFFFFF.toInt(), dpf(30f), dp(1), 0xCCFFFFFF.toInt())
            elevation = dpf(10f)
        }
        val barLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64)
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            leftMargin = dp(16)
            rightMargin = dp(16)
            bottomMargin = dp(14)
        }
        root.addView(tabBar, barLp)

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            topInset = bars.top
            bottomInset = bars.bottom
            applyInsets()
            insets
        }
        setContentView(root)
        applyInsets()
        rebuildTabBar()
        renderCurrent()
    }

    private fun applyInsets() {
        if (!::contentHost.isInitialized) return
        (contentHost.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.topMargin = topInset
            lp.bottomMargin = bottomInset + dp(86)
            contentHost.layoutParams = lp
        }
        (tabBar.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.bottomMargin = bottomInset + dp(14)
            tabBar.layoutParams = lp
        }
    }

    override fun onResume() {
        super.onResume()
        if (::contentHost.isInitialized) {
            renderCurrent()
            ThemeStore.refresh(this)
        }
    }

    // ── 底栏 ─────────────────────────────────────────────────────────────────

    private fun rebuildTabBar() {
        tabBar.removeAllViews()
        for ((i, t) in tabs.withIndex()) {
            val sel = i == currentTab
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                setPadding(dp(4), dp(6), dp(4), dp(6))
                background = if (sel) roundedBg(pillSelBg, dpf(22f)) else null
                setOnClickListener {
                    if (currentTab != i) {
                        currentTab = i
                        rebuildTabBar()
                        renderCurrent()
                    }
                }
            }
            item.addView(TabIconView(this, t.icon).apply {
                setColor(if (sel) accent else ink3)
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            })
            item.addView(TextView(this).apply {
                text = t.title
                textSize = 11f
                setTextColor(if (sel) pillSelText else ink3)
                if (sel) setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            })
            tabBar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    // ── 渲染调度 ─────────────────────────────────────────────────────────────

    private fun renderCurrent() {
        lastRenderedAt = System.currentTimeMillis()
        contentHost.removeAllViews()
        val page: View = when (currentTab) {
            0 -> buildHomePage()
            1 -> buildThemesPage()
            2 -> buildLogsPage()
            else -> buildSettingsPage()
        }
        contentHost.addView(page, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun scrollPage(): Pair<ScrollView, LinearLayout> {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        scroll.addView(box, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return scroll to box
    }

    // ── 主页 ─────────────────────────────────────────────────────────────────

    private fun buildHomePage(): View {
        val ctx = this
        val (scroll, box) = scrollPage()
        val enabled = ThemeStore.isEnabled(ctx)
        val themes = ThemeStore.list(ctx)
        val selectedId = ThemeStore.selectedId(ctx)
        val selected = themes.firstOrNull { it.id == selectedId } ?: themes.firstOrNull()
        val activeEffects = EffectFlagsCount.count(ThemeStore.effects(ctx))

        // 头部
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(TextView(ctx).apply {
            text = "Yu-Theme"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
        })
        titleBox.addView(TextView(ctx).apply {
            text = "微信主题引擎 · 主题包驱动"
            textSize = 12f
            setTextColor(ink2)
            setPadding(0, dp(2), 0, 0)
        })
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(pill(
            if (enabled) "运行中" else "已关闭",
            if (enabled) activeBg else 0xFFF1F4F7.toInt(),
            if (enabled) activeText else ink2
        ))
        box.addView(header, lpTop(dp(4)))

        // Hero 卡片：当前主题
        val hero = glassCard()
        val heroRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val thumb = FrameLayout(ctx)
        val thumbView = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = roundedOutline(dp(14))
        }
        val preview = selected?.preview
        if (preview != null) thumbView.setImageBitmap(preview) else thumbView.setBackground(
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    selected?.accent ?: accent,
                    selected?.bubbleOut ?: accentBlue
                )
            )
        )
        thumb.addView(thumbView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        heroRow.addView(thumb, LinearLayout.LayoutParams(dp(72), dp(92)).apply { rightMargin = dp(14) })

        val heroTexts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        heroTexts.addView(TextView(ctx).apply {
            text = selected?.name ?: "Aurora 极光"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        heroTexts.addView(TextView(ctx).apply {
            text = buildString {
                append("v${selected?.version ?: "1.7.0"}")
                if (!selected?.author.isNullOrBlank()) append(" · ${selected?.author}")
                if (selected?.builtin == true) append(" · 内置")
            }
            textSize = 11f
            setTextColor(ink2)
            setPadding(0, dp(2), 0, 0)
        })
        heroTexts.addView(TextView(ctx).apply {
            text = selected?.description?.ifBlank { "极光粉彩主题" } ?: "极光粉彩主题"
            textSize = 12f
            setTextColor(ink2)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })
        heroRow.addView(heroTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hero.addView(heroRow)

        val divider = View(ctx).apply { setBackgroundColor(0x1A1B2A38) }
        hero.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(12); bottomMargin = dp(10)
        })

        val switchRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val switchTexts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        switchTexts.addView(TextView(ctx).apply {
            text = "启用主题引擎"
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
        })
        switchTexts.addView(TextView(ctx).apply {
            text = "关闭后立即还原微信原生界面"
            textSize = 11f
            setTextColor(ink2)
        })
        switchRow.addView(switchTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        switchRow.addView(accentSwitch(enabled) { checked ->
            ThemeStore.setEnabled(ctx, checked)
            Toast.makeText(ctx, if (checked) "主题已启用" else "主题已关闭，微信将还原原生界面", Toast.LENGTH_SHORT).show()
            renderCurrent()
        })
        hero.addView(switchRow)
        box.addView(hero, lpTop(dp(16)))

        // 统计三宫格
        val statsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val favCount = themes.count { it.favorite }
        statsRow.addView(statCard("已安装", themes.size.toString(), "个主题"), lpWeight(1f, right = dp(8)))
        statsRow.addView(statCard("已开启", "$activeEffects", "项效果"), lpWeight(1f, right = dp(8)))
        statsRow.addView(statCard("已收藏", favCount.toString(), "个主题"), lpWeight(1f))
        box.addView(statsRow, lpTop(dp(10)))

        // 快捷操作
        box.addView(sectionTitle("快捷操作"), lpTop(dp(18)))
        val quick = glassCard(paddingV = 4)
        quick.addView(actionRow("打开主题页", "浏览、切换、收藏与点赞主题", "→") {
            currentTab = 1; rebuildTabBar(); renderCurrent()
        })
        quick.addView(thinDivider())
        quick.addView(actionRow("从 SD 卡导入主题包", "支持 .hctheme.zip 与 wcx 目录式主题 zip", "＋") { pickThemeFile() })
        quick.addView(thinDivider())
        quick.addView(actionRow("推送配置到微信", "强制微信进程重读当前主题与效果开关", "↻") {
            ThemeStore.refresh(ctx)
            Toast.makeText(ctx, "已推送配置", Toast.LENGTH_SHORT).show()
        })
        box.addView(quick, lpTop(dp(8)))

        // 效果概览
        box.addView(sectionTitle("效果开关"), lpTop(dp(18)))
        val effCard = glassCard()
        val effRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val effTexts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        effTexts.addView(TextView(ctx).apply {
            text = "已开启 $activeEffects / ${EffectFlagsCount.TOTAL} 项界面美化"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
        })
        effTexts.addView(TextView(ctx).apply {
            text = "按页面与组件逐项控制，实时生效"
            textSize = 11f
            setTextColor(ink2)
        })
        effRow.addView(effTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        effRow.addView(actionPill("去设置") {
            currentTab = 3; rebuildTabBar(); renderCurrent()
        })
        effCard.addView(effRow)
        box.addView(effCard, lpTop(dp(8)))

        // 设备与构建信息
        box.addView(sectionTitle("设备与构建"), lpTop(dp(18)))
        val infoCard = glassCard()
        infoCard.addView(infoLine("微信版本", weChatVersion()))
        infoCard.addView(infoLine("系统", "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"))
        infoCard.addView(infoLine("机型", "${android.os.Build.BRAND} ${android.os.Build.MODEL}"))
        infoCard.addView(infoLine("模块版本", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"))
        infoCard.addView(infoLine("主题目录", "/sdcard/Android/data/com.yutheme/files/themes/"))
        box.addView(infoCard, lpTop(dp(8)))

        box.addView(TextView(ctx).apply {
            text = "Yu-Theme v2 主题引擎 · 基于 wcx 界面美化思路（GPL-3.0）"
            textSize = 10f
            setTextColor(ink3)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })
        return scroll
    }

    // ── 主题页 ───────────────────────────────────────────────────────────────

    private fun buildThemesPage(): View {
        val ctx = this
        val (scroll, box) = scrollPage()

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(TextView(ctx).apply {
            text = "主题"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
        })
        titleBox.addView(TextView(ctx).apply {
            text = "主题包即装即用，支持 wcx 主题转换导入"
            textSize = 12f
            setTextColor(ink2)
        })
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(accentButton("从 SD 卡导入") { pickThemeFile() })
        box.addView(header, lpTop(dp(4)))

        // 分段：本地 / 收藏 / 点赞 / 订单记录
        val segments = listOf("本地", "收藏", "点赞", "订单记录")
        val segBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = roundedBg(0x99FFFFFF.toInt(), dpf(18f), dp(1), 0xCCFFFFFF.toInt())
        }
        for ((i, name) in segments.withIndex()) {
            val sel = i == themeSegment
            segBar.addView(TextView(ctx).apply {
                text = name
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(8))
                setTextColor(if (sel) pillSelText else ink2)
                if (sel) setTypeface(typeface, Typeface.BOLD)
                background = if (sel) roundedBg(pillSelBg, dpf(14f)) else null
                setOnClickListener {
                    if (themeSegment != i) {
                        themeSegment = i
                        renderCurrent()
                    }
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(segBar, lpTop(dp(16)))

        // 列表数据
        val all = ThemeStore.list(ctx)
        val selectedId = ThemeStore.selectedId(ctx)
        val list: List<ThemeStore.ThemeInfo> = when (themeSegment) {
            0 -> all
            1 -> all.filter { it.favorite }
            2 -> all.filter { it.liked }
            else -> emptyList()
        }

        if (themeSegment == 3) {
            val orders = ThemeStore.orders(ctx)
            val card = glassCard()
            if (orders.isEmpty()) {
                card.addView(emptyBox(
                    "暂无订单记录",
                    if (ThemeCloud.isConfigured) "还没有主题订单" else "云端主题商城接入后，购买与领取记录会显示在这里"
                ))
            } else {
                for ((i, o) in orders.withIndex()) {
                    if (i > 0) card.addView(thinDivider())
                    card.addView(infoLine("订单 ${i + 1}", o))
                }
            }
            box.addView(card, lpTop(dp(14)))
            return scroll
        }

        if (list.isEmpty()) {
            val card = glassCard()
            card.addView(emptyBox(
                when (themeSegment) {
                    0 -> "还没有主题"
                    1 -> "还没有收藏的主题"
                    else -> "还没有点赞的主题"
                },
                when (themeSegment) {
                    0 -> "点击右上角「从 SD 卡导入」添加主题包"
                    1 -> "点主题卡上的 ♥ 就能收藏到这里"
                    else -> "点主题卡上的 ★ 就能点赞到这里"
                }
            ))
            box.addView(card, lpTop(dp(14)))
            return scroll
        }

        // 3 列网格
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        for ((index, info) in list.withIndex()) {
            if (index % 3 == 0) {
                row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = 3f
                }
                grid.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = if (index == 0) 0 else dp(10) })
            }
            val cell = buildThemeCard(info, selectedId == info.id)
            row?.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = if (index % 3 == 0) 0 else dp(5)
                rightMargin = if (index % 3 == 2) 0 else dp(5)
            })
        }
        // 补齐末行空位保持列宽
        val rem = list.size % 3
        if (rem != 0 && row != null) {
            for (k in rem until 3) {
                row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            }
        }
        box.addView(grid, lpTop(dp(14)))
        return scroll
    }

    private fun buildThemeCard(info: ThemeStore.ThemeInfo, active: Boolean): View {
        val ctx = this
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(7), dp(7), dp(8))
            background = roundedBg(
                0xD9FFFFFF.toInt(), dpf(18f),
                if (active) dp(2) else dp(1),
                if (active) accent else 0xCCFFFFFF.toInt()
            )
            elevation = dpf(if (active) 3f else 1.5f)
        }

        // 预览图 + 角标
        val previewBox = FrameLayout(ctx)
        val img = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = roundedOutline(dp(12))
        }
        if (info.preview != null) {
            img.setImageBitmap(info.preview)
        } else {
            img.setBackground(GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(info.accent, info.bubbleOut, 0xFF9CC8FF.toInt())
            ))
        }
        previewBox.addView(img, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        if (active) {
            previewBox.addView(badge("正在使用", activeText, activeBg), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.TOP or Gravity.START; leftMargin = dp(5); topMargin = dp(5) })
        }
        if (info.updateAvailable) {
            previewBox.addView(badge("有更新", warnText, warnBg), FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.TOP or Gravity.START; leftMargin = dp(5); topMargin = dp(5) })
        }
        if (info.favorite) {
            previewBox.addView(TextView(ctx).apply {
                text = "♥"
                textSize = 14f
                setTextColor(coral)
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.TOP or Gravity.END; rightMargin = dp(5); topMargin = dp(3) })
        }
        card.addView(previewBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(138)
        ))

        // 名称 / 版本
        card.addView(TextView(ctx).apply {
            text = info.name
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(6), dp(2), 0)
        })
        card.addView(TextView(ctx).apply {
            text = "v${info.version}" + if (info.author.isNotBlank()) " · ${info.author}" else ""
            textSize = 10f
            setTextColor(ink2)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(1), dp(2), 0)
        })

        // 操作行：使用 / ♥ / ★ / ✕
        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        actions.addView(TextView(ctx).apply {
            text = if (active) "使用中" else "使用"
            textSize = 11f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (active) activeText else Color.WHITE)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = roundedBg(if (active) activeBg else accent, dpf(10f))
            setOnClickListener {
                if (!active) {
                    ThemeStore.select(ctx, info.id)
                    Toast.makeText(ctx, "已切换：${info.name}", Toast.LENGTH_SHORT).show()
                    renderCurrent()
                }
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        actions.addView(cardAction(
            if (info.favorite) "♥" else "♡",
            if (info.favorite) coral else ink3
        ) {
            ThemeStore.setFavorite(ctx, info.id, !info.favorite)
            renderCurrent()
        })
        actions.addView(cardAction(
            if (info.liked) "★" else "☆",
            if (info.liked) starColor else ink3
        ) {
            ThemeStore.setLiked(ctx, info.id, !info.liked)
            renderCurrent()
        })
        if (!info.builtin) {
            actions.addView(cardAction("✕", ink3) {
                AlertDialog.Builder(ctx)
                    .setTitle("删除主题")
                    .setMessage("确定删除「${info.name}」？")
                    .setPositiveButton("删除") { _, _ ->
                        ThemeStore.delete(ctx, info.id)
                        renderCurrent()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            })
        }
        card.addView(actions)
        card.setOnClickListener {
            if (!active) {
                ThemeStore.select(ctx, info.id)
                Toast.makeText(ctx, "已切换：${info.name}", Toast.LENGTH_SHORT).show()
                renderCurrent()
            }
        }
        return card
    }

    private fun cardAction(symbol: String, color: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(color)
            setPadding(dp(5), dp(2), dp(5), dp(2))
            setOnClickListener { onClick() }
        }
    }

    // ── 日志页 ───────────────────────────────────────────────────────────────

    private fun buildLogsPage(): View {
        val ctx = this
        val (scroll, box) = scrollPage()

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(TextView(ctx).apply {
            text = "运行日志"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
        })
        titleBox.addView(TextView(ctx).apply {
            text = "配置切换、导入与恢复记录（最近 240 条）"
            textSize = 12f
            setTextColor(ink2)
        })
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(actionPill("清空") {
            AppLog.clear()
            renderCurrent()
        })
        box.addView(header, lpTop(dp(4)))

        val entries = AppLog.snapshot()
        val card = glassCard(paddingV = 10)
        if (entries.isEmpty()) {
            card.addView(emptyBox("暂无日志", "切换主题、调整开关或导入主题后，这里会出现记录"))
        } else {
            val tv = TextView(ctx).apply {
                textSize = 11f
                setTextColor(ink2)
                setLineSpacing(dpf(2f), 1f)
                typeface = Typeface.MONOSPACE
                text = entries.reversed().joinToString("\n") { e ->
                    val t = android.text.format.DateFormat.format("HH:mm:ss", e.time)
                    "[$t] [${e.tag}] ${e.msg}"
                }
            }
            card.addView(tv)
        }
        box.addView(card, lpTop(dp(14)))
        return scroll
    }

    // ── 设置页 ───────────────────────────────────────────────────────────────

    private fun buildSettingsPage(): View {
        val ctx = this
        val (scroll, box) = scrollPage()
        val enabled = ThemeStore.isEnabled(ctx)
        val effects = ThemeStore.effects(ctx)

        box.addView(TextView(ctx).apply {
            text = "设置"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink)
            setPadding(0, dp(4), 0, 0)
        })
        box.addView(TextView(ctx).apply {
            text = "主题效果开关 · 按需开启，实时生效"
            textSize = 12f
            setTextColor(ink2)
        })

        // 总开关
        val master = glassCard()
        master.addView(switchRowView(
            "启用主题引擎",
            "总开关；关闭后微信恢复原生界面",
            enabled
        ) { checked ->
            ThemeStore.setEnabled(ctx, checked)
            renderCurrent()
        })
        box.addView(master, lpTop(dp(14)))

        // 效果开关
        val effHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        effHeader.addView(TextView(ctx).apply {
            text = "主题效果"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ink2)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        effHeader.addView(TextView(ctx).apply {
            text = "恢复默认"
            textSize = 12f
            setTextColor(accent)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(6), dp(4), dp(6))
            setOnClickListener {
                ThemeStore.resetEffects(ctx)
                Toast.makeText(ctx, "已恢复默认效果开关", Toast.LENGTH_SHORT).show()
                renderCurrent()
            }
        })
        box.addView(effHeader, lpTop(dp(18)))

        for ((groupName, items) in effectGroups) {
            box.addView(TextView(ctx).apply {
                text = groupName
                textSize = 12f
                setTextColor(ink3)
                setPadding(dp(6), dp(10), 0, dp(4))
            })
            val card = glassCard(paddingV = 2)
            for ((i, item) in items.withIndex()) {
                if (i > 0) card.addView(thinDivider())
                val on = (effects and item.mask) != 0L
                card.addView(switchRowView(item.title, item.desc, on) { checked ->
                    ThemeStore.setEffect(ctx, item.mask, checked)
                    renderCurrent()
                })
            }
            box.addView(card)
        }

        // 主题包目录
        box.addView(sectionTitle("主题包目录"), lpTop(dp(18)))
        val dirs = glassCard()
        dirs.addView(infoLine("模块主题目录", "/sdcard/Android/data/com.yutheme/files/themes/"))
        dirs.addView(infoLine("微信热加载目录", "/sdcard/Android/data/com.tencent.mm/files/YuTheme/"))
        dirs.addView(TextView(ctx).apply {
            text = "把 .hctheme.zip 放到模块主题目录，或把 theme.json + assets/ 放到微信热加载目录，即可免构建生效。"
            textSize = 11f
            setTextColor(ink2)
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(dirs, lpTop(dp(8)))

        // 关于
        box.addView(sectionTitle("关于"), lpTop(dp(18)))
        val about = glassCard()
        about.addView(infoLine("版本", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"))
        about.addView(infoLine("协议", "GPL-3.0（界面美化思路参考 wcx）"))
        about.addView(infoLine("包名", packageName))
        box.addView(about, lpTop(dp(8)))
        return scroll
    }

    // ── 组件助手 ─────────────────────────────────────────────────────────────

    private fun lpTop(top: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
        }

    private fun lpWeight(weight: Float, right: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { rightMargin = right }

    private fun glassCard(paddingV: Int = 14): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(paddingV), dp(16), dp(paddingV))
        background = roundedBg(0xCCFFFFFF.toInt(), dpf(22f), dp(1), 0xE6FFFFFF.toInt())
        elevation = dpf(2f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun roundedBg(fill: Int, radius: Float, strokeW: Int = 0, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            if (strokeW > 0) setStroke(strokeW, stroke)
        }

    private fun pill(text: String, bg: Int, fg: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = 11f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        setTextColor(fg)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = roundedBg(bg, dpf(12f))
    }

    private fun badge(text: String, fg: Int, bg: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = 9f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(fg)
        setPadding(dp(5), dp(2), dp(5), dp(2))
        background = roundedBg(bg, dpf(7f))
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(ink2)
        setPadding(dp(4), 0, 0, 0)
    }

    private fun thinDivider(): View = View(this).apply {
        setBackgroundColor(0x141B2A38)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(2); bottomMargin = dp(2)
        }
    }

    private fun statCard(label: String, value: String, unit: String): View {
        val ctx = this
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(0xCCFFFFFF.toInt(), dpf(18f), dp(1), 0xE6FFFFFF.toInt())
            elevation = dpf(1.5f)
            addView(TextView(ctx).apply {
                text = label
                textSize = 11f
                setTextColor(ink2)
            })
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            row.addView(TextView(ctx).apply {
                text = value
                textSize = 22f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
                setPadding(0, dp(2), dp(4), 0)
            })
            row.addView(TextView(ctx).apply {
                text = unit
                textSize = 10f
                setTextColor(ink2)
                setPadding(0, 0, 0, dp(3))
            })
            addView(row)
        }
    }

    private fun actionRow(title: String, desc: String, symbol: String, onClick: () -> Unit): View {
        val ctx = this
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setPadding(dp(4), dp(12), dp(4), dp(12))
            setOnClickListener { onClick() }
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(ctx).apply {
                text = title
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
            })
            texts.addView(TextView(ctx).apply {
                text = desc
                textSize = 11f
                setTextColor(ink2)
                setPadding(0, dp(1), 0, 0)
            })
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(ctx).apply {
                text = symbol
                textSize = 16f
                setTextColor(accent)
                setPadding(dp(10), 0, dp(4), 0)
            })
        }
    }

    private fun infoLine(label: String, value: String): View {
        val ctx = this
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(5), 0, dp(5))
            addView(TextView(ctx).apply {
                text = label
                textSize = 12f
                setTextColor(ink2)
            }, LinearLayout.LayoutParams(dp(88), ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(TextView(ctx).apply {
                text = value
                textSize = 12f
                setTextColor(ink)
                setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun emptyBox(title: String, desc: String): View {
        val ctx = this
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(34), dp(12), dp(34))
            addView(TextView(ctx).apply {
                text = title
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
                gravity = Gravity.CENTER
            })
            addView(TextView(ctx).apply {
                text = desc
                textSize = 12f
                setTextColor(ink2)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), 0)
            })
        }
    }

    private fun accentSwitch(checked: Boolean, onChange: (Boolean) -> Unit): Switch {
        return Switch(this).apply {
            isChecked = checked
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf(-android.R.attr.state_checked))
            thumbTintList = ColorStateList(states, intArrayOf(accent, 0xFFCBD5DF.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0x662BB89A, 0xFFE3EAF0.toInt()))
            setOnCheckedChangeListener { _, isChecked -> if (isChecked != checked) onChange(isChecked) }
        }
    }

    private fun switchRowView(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val ctx = this
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(ctx).apply {
                text = title
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
            })
            texts.addView(TextView(ctx).apply {
                text = desc
                textSize = 11f
                setTextColor(ink2)
                setPadding(0, dp(1), dp(8), 0)
            })
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(accentSwitch(checked, onChange))
        }
    }

    private fun accentButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accent, accentBlue)
        ).apply { cornerRadius = dpf(16f) }
        elevation = dpf(2f)
        setOnClickListener { onClick() }
    }

    private fun actionPill(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(pillSelText)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = roundedBg(pillSelBg, dpf(14f))
        setOnClickListener { onClick() }
    }

    private fun roundedOutline(radiusPx: Int): ViewOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx.toFloat())
        }
    }

    private fun weChatVersion(): String {
        return runCatching {
            val pi = packageManager.getPackageInfo("com.tencent.mm", 0)
            pi.versionName ?: "未知"
        }.getOrDefault("未安装")
    }

    // ── 导入 ─────────────────────────────────────────────────────────────────

    private fun pickThemeFile() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream", "application/json"))
            }
            startActivityForResult(intent, REQ_IMPORT)
        } catch (t: Throwable) {
            Toast.makeText(this, "无法打开文件选择器：${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            val res = ThemeStore.importFromUri(this, uri)
            Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
            if (res.ok && res.id != null) {
                ThemeStore.select(this, res.id)
                currentTab = 1
                themeSegment = 0
                rebuildTabBar()
            }
            renderCurrent()
        }
    }

    // ── 视图 ─────────────────────────────────────────────────────────────────

    /** 玻璃风背景：浅蓝白渐变 + 三枚柔和粉彩光斑。 */
    private class GlassBackdropView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            bgPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(Color.parseColor("#F7FBFD"), Color.parseColor("#EAF4FA"), Color.parseColor("#E4F2F0")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            drawBlob(canvas, w * 0.12f, h * 0.10f, w * 0.62f, Color.parseColor("#5534D3B4"))
            drawBlob(canvas, w * 0.92f, h * 0.24f, w * 0.58f, Color.parseColor("#553B8CFF"))
            drawBlob(canvas, w * 0.18f, h * 0.80f, w * 0.66f, Color.parseColor("#44FFD1DC"))
            drawBlob(canvas, w * 0.88f, h * 0.92f, w * 0.55f, Color.parseColor("#44FFE3A8"))
        }

        private fun drawBlob(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
            blobPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(color, color and 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, blobPaint)
        }
    }

    /** 底栏自绘图标：home / theme / log / settings。 */
    private class TabIconView(context: Context, private val kind: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fun setColor(c: Int) {
            paint.color = c
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val d = resources.displayMetrics.density
            paint.strokeWidth = 1.9f * d
            val l = w * 0.16f
            val t = h * 0.16f
            val r = w * 0.84f
            val b = h * 0.84f
            when (kind) {
                ICON_HOME -> {
                    val path = android.graphics.Path().apply {
                        moveTo(w * 0.14f, h * 0.48f)
                        lineTo(w * 0.5f, h * 0.16f)
                        lineTo(w * 0.86f, h * 0.48f)
                        moveTo(w * 0.24f, h * 0.46f)
                        lineTo(w * 0.24f, h * 0.82f)
                        lineTo(w * 0.76f, h * 0.82f)
                        lineTo(w * 0.76f, h * 0.46f)
                        moveTo(w * 0.42f, h * 0.82f)
                        lineTo(w * 0.42f, h * 0.60f)
                        lineTo(w * 0.58f, h * 0.60f)
                        lineTo(w * 0.58f, h * 0.82f)
                    }
                    canvas.drawPath(path, paint)
                }
                ICON_THEME -> {
                    canvas.drawCircle(w * 0.5f, h * 0.5f, w * 0.30f, paint)
                    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = paint.color }
                    canvas.drawCircle(w * 0.5f, h * 0.5f, w * 0.11f, fill)
                }
                ICON_LOG -> {
                    canvas.drawRoundRect(RectF(l, t, r, b), 3f * d, 3f * d, paint)
                    canvas.drawLine(w * 0.30f, h * 0.38f, w * 0.70f, h * 0.38f, paint)
                    canvas.drawLine(w * 0.30f, h * 0.52f, w * 0.70f, h * 0.52f, paint)
                    canvas.drawLine(w * 0.30f, h * 0.66f, w * 0.56f, h * 0.66f, paint)
                }
                else -> {
                    canvas.drawCircle(w * 0.5f, h * 0.5f, w * 0.17f, paint)
                    val angles = intArrayOf(0, 45, 90, 135, 180, 225, 270, 315)
                    for (a in angles) {
                        val rad = Math.toRadians(a.toDouble())
                        val x1 = (w * 0.5f + (w * 0.25f) * Math.cos(rad)).toFloat()
                        val y1 = (h * 0.5f + (h * 0.25f) * Math.sin(rad)).toFloat()
                        val x2 = (w * 0.5f + (w * 0.34f) * Math.cos(rad)).toFloat()
                        val y2 = (h * 0.5f + (h * 0.34f) * Math.sin(rad)).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, paint)
                    }
                }
            }
        }

        companion object {
            const val ICON_HOME = 0
            const val ICON_THEME = 1
            const val ICON_LOG = 2
            const val ICON_SETTINGS = 3
        }
    }

    private object EffectFlagsCount {
        const val TOTAL = 16
        fun count(mask: Long): Int {
            var c = 0
            for (i in 0 until 16) if ((mask and (1L shl i)) != 0L) c++
            return c
        }
    }

    companion object {
        private const val REQ_IMPORT = 1001
    }
}
