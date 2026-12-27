package com.yutheme.core

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.yutheme.BuildConfig
import com.yutheme.contract.BridgeProtocol
import com.yutheme.contract.Config
import com.yutheme.bridge.ConfigClient
import com.yutheme.theme.Theme
import com.yutheme.theme.ThemePack
import com.yutheme.theme.ThemeSession
import com.yutheme.theme.AuroraBuiltin
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import com.yutheme.contract.EffectFlags

/**
 * Yu-Theme 主题引擎（融合 Weave 分组件架构 + DXWeChat 防回弹哨兵守护）。
 *
 * 架构组成：
 *  - [PageScope]：黑名单安全排除，覆盖微信常规全流程页面，跳过支付/相机/扫码/音视频/小程序/网页
 *  - [GuardRegistry]：登记表 + 节流 PreDraw 哨兵守护 + OnHierarchyChangeListener（零回弹、零全树狂扫）
 *  - [PageBackdropModule]：decor child0 壁纸 + FrostedContentView 关磨砂 + EdgeToEdge 系统栏清透 + 顶栏切片
 *  - [FloatingBottomBarModule]：独立悬浮胶囊底栏（复用原生 4 Tab + 异常自动降级）
 *  - [HomePagesModule]：全局页面与首页 4 Tab 黑白灰中性底板净化 + 列表复用行净化
 *  - [ChatPageModule]：独立与内嵌聊天（TestTimeForChatting）完整接管 + 原生气泡保留 + ChatFooter 清透描边
 *  - [TextStyler]：覆盖 TextView / NoMeasuredTextView / AddressView / NeatTextView 的双向对比度映射
 *  - [ViewStateBackup]：全量状态快照，关闭总开关时干净还原微信原生界面
 */
object ThemeEngine {
    const val TAG = "YuTheme"

    @Volatile
    var session: ThemeSession? = null
        private set

    @Volatile
    var started: Boolean = false
        private set

    @Volatile
    var config: Config = Config(true, BridgeProtocol.BUILTIN_THEME_ID, EffectFlags.DEFAULT)
        private set

    private var app: Application? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val version = AtomicInteger(0)
    private val packCache = ConcurrentHashMap<String, Theme>()
    private val activeActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
    private val pendingRefreshes = WeakHashMap<Activity, Runnable>()
    private var pendingThemeId: String? = null

    /** 热加载主题包（WeChat 外置目录）优先级高于模块 App 里选中的主题；为 null 时走常规配置。 */
    @Volatile
    private var hotTheme: Theme? = null

    /** 前台 Activity 计数（仅主线程读写），用于控制热加载轮询只在微信前台时运行。 */
    private var resumedCount: Int = 0

    /**
     * 挂层禁令：安全页 / Flutter 容器页（设置等，窗口半透明）在前台期间，禁止任何路径给任何
     * 存活页面重新挂壁纸悬浮层。v2.7 只在 resume 时摘一次，补扫（1.1s/2.4s/3.8s）与 resume+180ms
     * 等延迟任务会把蒙版重新挂回 LauncherUI，设置页透出的又是蒙版 → 文字看不清。入口统一拦截。
     */
    @Volatile
    var overlaySuspended: Boolean = false

    fun isActive(): Boolean = session != null

    /**
     * 引擎已安装（微信进程内 Hook 已就位）。「微信行为功能」（我页精简/隐藏横幅/隐藏最近页/
     * 资料卡居中/未读突出/对话框模糊等，不依赖主题资产）只要引擎装了就生效，不需要应用主题——
     * 支持用户「不应用主题、只用设置里的功能」。
     */
    fun featuresEnabled(): Boolean = started

    fun start(app: Application, classLoader: ClassLoader) {
        if (started) return
        started = true
        this.app = app
        Log.i(TAG, "ThemeEngine start pkg=${app.packageName} theme=${config.themeId} enabled=${config.enabled}")

        // 1. 默认不应用主题（未做过选择/总开关关闭时微信保持原生界面）；
        //    效果开关位照常同步，「微信行为功能」不依赖主题也能生效。
        EffectFlags.current = config.effects
        if (config.enabled) setSession(loadBuiltinTheme())

        // 2. 安装分组件精准 Hook（0 全局 View.setBackground* / setTranslationY / onDraw 反射）
        DiagnosticsState.markStart()
        fun installDiag(name: String, block: () -> Unit) {
            runCatching { block() }
                .onSuccess { DiagnosticsState.recordInstall(name) }
                .onFailure {
                    DiagnosticsState.recordInstall(name, it.message ?: it.javaClass.simpleName)
                    Log.w(TAG, "$name install failed: ${it.message}")
                }
        }
        installDiag("PageBackdrop") { PageBackdropModule.install(classLoader) }
        installDiag("FloatingBottomBar") { FloatingBottomBarModule.install(classLoader) }
        installDiag("HomePages") { HomePagesModule.install(classLoader) }
        installDiag("ChatPage") { ChatPageModule.install(classLoader) }
        installDiag("PopupMenu") { PopupMenuModule.install() }
        installDiag("TextStyler") { TextStyler.install() }
        installDiag("Effects") { EffectsModule.install(classLoader) }

        // 3. Activity 生命周期调度：onCreated 预铺壁纸消闪屏，onResumed 全量净化 + 安装轻量哨兵守护
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                val s = session ?: return
                if (PageScope.isSupportedActivity(activity)) {
                    runCatching { PageBackdropModule.applyWindowPreFrame(activity, s) }
                }
            }

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) {
                if (PageScope.isSupportedActivity(activity)) {
                    // 回到普通页面：解除挂层禁令，正常挂回壁纸悬浮层
                    overlaySuspended = false
                    activeActivities.add(activity)
                    resumedCount++
                    HotThemeWatcher.setForeground(true)
                    val s = session
                    if (s != null) {
                        runCatching { PageBackdropModule.applyWindowPreFrame(activity, s) }
                        scheduleRefresh(activity, "resume", delayMs = 0L)
                        mainHandler.postDelayed({
                            if (isActive() && !activity.isFinishing && !activity.isDestroyed) {
                                applyToActivity(activity, "resume+180")
                            }
                        }, 180L)
                        if (PageScope.isLauncher(activity)) {
                            // 微信冷启动联网后异步弹出的 PC 登录横幅等 Header 在 1~3s 内出现，补扫两次立即透底
                            for (delay in longArrayOf(1100L, 2400L, 3800L)) {
                                mainHandler.postDelayed({
                                    if (isActive() && !activity.isFinishing && !activity.isDestroyed) {
                                        applyToActivity(activity, "resume+$delay")
                                    }
                                }, delay)
                            }
                        }
                    } else if (featuresEnabled()) {
                        // 未应用主题：只跑「微信行为功能」（不依赖主题资产的开关），
                        // 用户可以不应用主题、只用设置里的功能。
                        runCatching { EffectsModule.applyBehaviorOnly(activity) }
                    }
                } else if (PageScope.isSecureActivity(activity) || PageScope.isFlutterHost(activity)) {
                    // 安全页（FLAG_SECURE）与 Flutter 容器页（设置/关于，窗口半透明）：都会透出底下
                    // LauncherUI 的壁纸悬浮层蒙版叠在自身文字上导致看不清。置挂层禁令 + 摘掉所有存活
                    // 页面的悬浮层，让这类页面透出原生底色；返回普通页面 resume 时解除禁令自动挂回。
                    overlaySuspended = true
                    Log.i(TAG, "overlay-exempt activity resumed: ${activity.javaClass.simpleName} -> suspend overlays & remove all")
                    if (PageScope.isSecureActivity(activity)) {
                        runCatching { restoreSingleActivity(activity) }
                    }
                    runCatching {
                        val snapshot = synchronized(activeActivities) { activeActivities.toList() }
                        snapshot.forEach { act ->
                            PageBackdropModule.removeWallpaperOverlay(act)
                        }
                    }
                }
                ConfigClient.refreshConfig(activity.applicationContext ?: app)
            }

            override fun onActivityPaused(activity: Activity) {
                if (PageScope.isSupportedActivity(activity) && resumedCount > 0) resumedCount--
                if (resumedCount == 0) HotThemeWatcher.setForeground(false)
            }

            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                activeActivities.remove(activity)
                cancelPendingRefresh(activity)
                runCatching { GuardRegistry.detachFromActivity(activity) }
            }
        })

        // 4. 调试视图树导出：仅限 BuildConfig.DEBUG 构建
        if (BuildConfig.DEBUG) {
            registerDebugReceiver(app)
        }

        // 5. 跨进程配置桥
        ConfigClient.diagProvider = { ctx -> DiagnosticsState.snapshotJson(ctx) }
        ConfigClient.start(app, object : ConfigClient.Listener {
            override fun onConfig(config: Config, forceReload: Boolean) {
                applyConfig(config, forceReload)
            }

            override fun onThemeZip(themeId: String, bytes: ByteArray?) {
                onThemeBytes(themeId, bytes)
            }
        })

        // 6. 免装包热加载：监听微信外置目录 /sdcard/Android/data/com.tencent.mm/files/YuTheme/
        HotThemeWatcher.start(app) { theme, desc -> onHotTheme(theme, desc) }
    }

    /** 合并短时间内的多次刷新请求，仅在主线程执行单次刷新。 */
    fun scheduleRefresh(activity: Activity, reason: String, delayMs: Long = 0L) {
        if (!isActive() || !PageScope.isSupportedActivity(activity)) return
        val run: () -> Unit = {
            if (!activity.isFinishing && !activity.isDestroyed && isActive()) {
                cancelPendingRefresh(activity)
                val task = Runnable {
                    pendingRefreshes.remove(activity)
                    if (!activity.isFinishing && !activity.isDestroyed && isActive()) {
                        applyToActivity(activity, reason)
                    }
                }
                pendingRefreshes[activity] = task
                if (delayMs <= 0L) mainHandler.post(task) else mainHandler.postDelayed(task, delayMs)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else mainHandler.post(run)
    }

    private fun cancelPendingRefresh(activity: Activity) {
        val old = pendingRefreshes.remove(activity)
        if (old != null) mainHandler.removeCallbacks(old)
    }

    private fun applyToActivity(activity: Activity, reason: String) {
        val s = session ?: return
        if (!PageScope.isSupportedActivity(activity)) return
        val decor = activity.window?.decorView ?: return
        if (decor.width <= 0 || decor.height <= 0) {
            decor.post {
                if (isActive() && !activity.isFinishing && !activity.isDestroyed) {
                    applyToActivity(activity, "$reason:post")
                }
            }
            return
        }

        val t0 = SystemClock.elapsedRealtimeNanos()

        // 1. 先安装本页的轻量哨兵登记表与 PreDraw 守护，后续各模块把关键控件登记进来
        runCatching { GuardRegistry.installOnActivity(activity) }
            .onFailure { Log.w(TAG, "GuardRegistry install failed: ${it.message}") }

        // 2. 窗口壁纸底座 + 系统栏透明 + FrostedContentView 关磨砂 + 顶栏
        runCatching { PageBackdropModule.apply(activity, s) }
            .onFailure { Log.w(TAG, "PageBackdropModule failed: ${it.message}") }

        // 3. 分场景内容净化（受效果开关位控制）
        when {
            PageScope.isChatActivity(activity) -> {
                if (EffectFlags.isOn(EffectFlags.CHAT_PAGE)) {
                    runCatching { ChatPageModule.apply(activity, s) }
                        .onFailure { Log.w(TAG, "ChatPageModule failed: ${it.message}") }
                }
            }
            PageScope.isLauncher(activity) -> {
                if (EffectFlags.isOn(EffectFlags.CARDS)) {
                    runCatching { HomePagesModule.apply(activity, s) }
                        .onFailure { Log.w(TAG, "HomePagesModule failed: ${it.message}") }
                }
                if (EffectFlags.isOn(EffectFlags.BOTTOM_BAR)) {
                    runCatching { FloatingBottomBarModule.apply(activity, s) }
                        .onFailure { Log.w(TAG, "FloatingBottomBarModule failed: ${it.message}") }
                } else {
                    runCatching { FloatingBottomBarModule.restore(activity) }
                }
                if (EffectFlags.isOn(EffectFlags.CHAT_PAGE)) {
                    runCatching { ChatPageModule.apply(activity, s) }
                        .onFailure { Log.w(TAG, "ChatPageModule(embedded) failed: ${it.message}") }
                }
                // 通讯录/发现/我 页面列表图标替换（立即扫一次 + 延迟补扫，覆盖切页后异步绑定/渲染的行）
                val decorVg = decor as? ViewGroup
                if (decorVg != null && EffectFlags.isOn(EffectFlags.ICONS)) {
                    runCatching { PageIconsModule.sync(activity, decorVg, s, force = true) }
                        .onFailure { Log.w(TAG, "PageIconsModule failed: ${it.message}") }
                    decor.postDelayed({
                        if (isActive() && !activity.isFinishing) {
                            val cur = session ?: return@postDelayed
                            runCatching { PageIconsModule.sync(activity, decorVg, cur, force = true) }
                        }
                    }, 420L)
                }
            }
            else -> {
                // 所有其他普通微信页面（设置 / 资料 / 群聊信息 / 朋友圈 / 搜索 / 收藏等）
                if (EffectFlags.isOn(EffectFlags.CARDS)) {
                    runCatching { HomePagesModule.apply(activity, s) }
                        .onFailure { Log.w(TAG, "HomePagesModule(subpage) failed: ${it.message}") }
                }
            }
        }

        // 3.5 附加美化效果（我页精简 / 隐藏设备横幅 / 主屏 FAB / 未读突出 / 资料卡居中）
        runCatching { EffectsModule.apply(activity, decor as? ViewGroup, s) }
            .onFailure { Log.w(TAG, "EffectsModule failed: ${it.message}") }

        // 4. 全类型文字对比度补刷（TextView / NoMeasuredTextView / AddressView / NeatTextView）
        runCatching { TextStyler.applyTree(decor, activity, s) }
            .onFailure { Log.w(TAG, "TextStyler.applyTree failed: ${it.message}") }

        val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
        if (BuildConfig.DEBUG && ms > 5f) {
            Log.i(TAG, "PERF ${activity.javaClass.simpleName} $reason ${"%.1f".format(ms)}ms")
        }
    }

    private fun applyAllActive(reason: String) {
        val run: () -> Unit = {
            val snapshot = synchronized(activeActivities) { activeActivities.toList() }
            for (act in snapshot) {
                if (act.isFinishing || act.isDestroyed) continue
                applyToActivity(act, reason)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else mainHandler.post(run)
    }

    private fun restoreSingleActivity(act: Activity) {
        cancelPendingRefresh(act)
        runCatching { GuardRegistry.detachFromActivity(act) }
        runCatching { FloatingBottomBarModule.restore(act) }
        runCatching { EffectsModule.restore(act) }
        runCatching { PageBackdropModule.restore(act) }
        runCatching { ViewStateBackup.restoreActivity(act) }
    }

    /** 关闭总开关时，干净还原所有存活页面的原生外观并卸载 PreDraw 守护。 */
    private fun restoreAllActive() {
        val run: () -> Unit = {
            val snapshot = synchronized(activeActivities) { activeActivities.toList() }
            for (act in snapshot) {
                if (act.isFinishing || act.isDestroyed) continue
                restoreSingleActivity(act)
            }
            Log.i(TAG, "restored ${snapshot.size} active activities to native WeChat UI")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else mainHandler.post(run)
    }

    // ── 配置与主题包加载 ──────────────────────────────────────────────────────

    private fun loadBuiltinTheme(): Theme {
        return packCache.getOrPut(BridgeProtocol.BUILTIN_THEME_ID) {
            ThemePack.parse(AuroraBuiltin.zipBytes())?.toTheme() ?: Theme(null)
        }
    }

    /** 当前 session 构建时使用的动效速度覆盖值，用于检测「仅速度覆盖变化」并重建 session。 */
    private var sessionSpeedOverride = 0f
    /** 当前 session 构建时使用的壁纸不透明度覆盖值，用于检测「仅透明度覆盖变化」并重建 session。 */
    private var sessionWpOpacityOverride = 0f

    private fun applyConfig(newConfig: Config, forceReload: Boolean) {
        config = newConfig
        // 微信侧回查一次配置：携带最新诊断快照回传模块 App（心跳），cfg 未变不会再触发 onConfig，无死循环
        val appRef = app
        if (appRef != null) runCatching { ConfigClient.refreshConfig(appRef) }
        EffectFlags.current = newConfig.effects
        if (!newConfig.enabled) {
            Log.i(TAG, "theme disabled by config -> restoring native UI")
            session = null
            pendingThemeId = null
            restoreAllActive()
            // 主题还原后，「微信行为功能」照常维护（不依赖主题）
            val snapshot = activeActivities.toList()
            snapshot.forEach { act -> runCatching { EffectsModule.applyBehaviorOnly(act) } }
            return
        }

        // 热目录优先：微信 files/YuTheme 里放了主题包 = 用户要「即改即看」，直接应用，
        // 热加载主题包仅在用户选中的就是该主题时优先（即改即看）；App 端选谁用谁，
        // 热目录里其他主题不压制选择（v2.10 的无条件覆盖会拿测试包顶掉用户选中的主题）。
        val hot = hotTheme
        if (hot != null && hot.id == newConfig.themeId) {
            if (session?.theme !== hot || session?.effects != newConfig.effects || sessionSpeedOverride != newConfig.animationSpeed || sessionWpOpacityOverride != newConfig.wallpaperOpacity) {
                Log.i(TAG, "config applied; HOT theme override active id=${hot.id}")
                setSession(hot)
            }
            return
        }

        val id = newConfig.themeId
        if (id == BridgeProtocol.BUILTIN_THEME_ID) {
            setSession(loadBuiltinTheme())
            return
        }

        if (forceReload) {
            packCache.remove(id)
        } else {
            val cached = packCache[id]
            if (cached != null) {
                setSession(cached)
                return
            }
        }

        pendingThemeId = id
        Log.i(TAG, "request theme zip for $id (forceReload=$forceReload)")
        app?.let { ConfigClient.requestThemeZip(it, id) }
    }

    private fun onThemeBytes(themeId: String, bytes: ByteArray?) {
        if (pendingThemeId != null && pendingThemeId != themeId) return
        if (bytes == null || bytes.isEmpty()) {
            Log.w(TAG, "theme zip empty for $themeId, fallback to builtin")
            pendingThemeId = null
            if (config.enabled && config.themeId == themeId) {
                setSession(loadBuiltinTheme())
            }
            return
        }
        val parsed = ThemePack.parse(bytes)?.toTheme()
        if (parsed == null) {
            Log.w(TAG, "theme zip invalid: $themeId")
            pendingThemeId = null
            return
        }
        packCache[themeId] = parsed
        pendingThemeId = null
        // id 已精确匹配用户选中主题，直接套用；hotTheme 存在但 id 不同（旧守卫 hotTheme == null
        // 会让「loose 目录有其他 HOT 包」时热切换 zip 到手也不生效，只能重启微信——已移除）
        if (config.enabled && config.themeId == themeId) {
            setSession(parsed)
        }
    }

    /** 热加载目录发生变更（theme 非空 = 应用新主题；null = 热加载文件被移除，回退常规配置）。 */
    private fun onHotTheme(theme: Theme?, desc: String?) {
        if (theme != null) {
            hotTheme = theme
            // 随下次心跳回传给 App：热目录主题出现在 App 主题列表里可被选中（选中 = 唯一真相）
            DiagnosticsState.recordHot(theme.id, theme.name, theme.version)
            Log.i(TAG, "hot theme applied: id=${theme.id} name=${theme.name} v=${theme.version} enabled=${config.enabled} from=$desc")
            // 仅当用户选中的就是该 HOT 主题时即时套用；否则只登记并通过心跳出现在 App 列表里，不压制用户选择
            if (config.enabled && theme.id == config.themeId) setSession(theme)
            return
        }
        if (hotTheme == null) return
        hotTheme = null
        DiagnosticsState.recordHot(null)
        Log.i(TAG, "hot theme cleared -> revert to configured theme=${config.themeId}")
        if (config.enabled) applyConfig(config, forceReload = true)
    }

    private fun setSession(theme: Theme) {
        val currentApp = app ?: return
        val density = currentApp.resources.displayMetrics.density
        val effects = config.effects
        EffectFlags.current = effects
        // 全局壁纸开关关闭 → 不加载壁纸，绘制时退 backfill 纯色
        val bgBytes = if (EffectFlags.isOn(effects, EffectFlags.WALLPAPER)) theme.backgroundBytes() else null
        val bmp = ThemeSession.decodeBackground(bgBytes, density)
        // 莫奈取色：系统壁纸主色覆盖 accent / bubbleOut
        val monet = if (EffectFlags.isOn(effects, EffectFlags.MONET)) MonetColors.read(currentApp) else null
        val next = ThemeSession(
            theme, bmp, density, version.incrementAndGet(), effects,
            null, monet?.bubbleOut, config.animationSpeed, config.wallpaperOpacity,
            monetAccent = monet?.accent
        )
        session = next
        sessionSpeedOverride = config.animationSpeed
        sessionWpOpacityOverride = config.wallpaperOpacity
        val bubbleCount = listOfNotNull(next.bubbleInPatch, next.bubbleOutPatch).size
        val iconCount = next.bottomBarIcons.count { it != null }
        Log.i(TAG, "session applied: theme=${theme.id} v=${next.version} effects=${java.lang.Long.toHexString(effects)} bg=${bmp?.width}x${bmp?.height} bubbleImg=$bubbleCount tabIcons=$iconCount panelIcons=${next.appPanelIcons.size} animSpeed=${next.animationSpeed} wpOpacity=${next.wallpaperOverlayOpacity} monet=${monet != null}")
        DiagnosticsState.recordSession(
            theme.id, next.version, effects, next.animationSpeed,
            iconCount, next.appPanelIcons.size, bmp != null
        )
        applyAllActive("theme")
    }

    // ── Debug 专用视图树导出 ──────────────────────────────────────────────────

    private fun registerDebugReceiver(app: Application) {
        runCatching {
            app.registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        if (i?.action == "com.yutheme.action.DEBUG_DUMP") {
                            dumpActiveTrees()
                        }
                    }
                },
                IntentFilter("com.yutheme.action.DEBUG_DUMP"),
                Context.RECEIVER_EXPORTED
            )
        }
    }

    @Volatile
    var lastDebugDumpAt: Long = 0L

    private fun dumpActiveTrees() {
        lastDebugDumpAt = System.currentTimeMillis()
        mainHandler.post {
            val snapshot = synchronized(activeActivities) { activeActivities.toList() }
            for (act in snapshot) {
                if (act.isFinishing || act.isDestroyed) continue
                val decor = act.window?.decorView ?: continue
                // 若当前存在可见 ChatFooter，优先完整输出其内部深层节点（排查输入栏细节）
                val footers = ArrayList<View>(2)
                PageScope.collectByClassName(decor, "ChatFooter", footers, maxDepth = 18)
                for (ft in footers) {
                    if (ft.visibility == View.VISIBLE && ft.height > 0) {
                        val fsb = StringBuilder()
                        fun walkFt(v: View, d: Int) {
                            if (fsb.length > 16000 || d > 16) return
                            val bg = v.background
                            val bgName = when (bg) {
                                null -> "-"
                                is TransparentSentinelDrawable -> "Sentinel#" + Integer.toHexString(bg.lockedColor)
                                is ColorDrawable -> "Color#" + Integer.toHexString(bg.color)
                                else -> bg.javaClass.simpleName
                            }
                            val srcName = if (v is android.widget.ImageView && v.drawable != null) {
                                " src=" + v.drawable.javaClass.simpleName
                            } else ""
                            fsb.append("  ".repeat(d))
                                .append(v.javaClass.simpleName)
                                .append('[').append(v.width).append('x').append(v.height).append("]/").append(bgName).append(srcName)
                            if (v.visibility != View.VISIBLE) fsb.append(" vis=").append(v.visibility)
                            if (v.alpha != 1f) fsb.append(" a=").append(v.alpha)
                            if (v is TextView && !v.text.isNullOrBlank()) fsb.append("=\"").append(v.text.take(12)).append('"')
                            fsb.append('\n')
                            if (v is ViewGroup && !v.javaClass.name.endsWith(".ChatFooterBottom")) {
                                for (i in 0 until v.childCount) walkFt(v.getChildAt(i) ?: continue, d + 1)
                            }
                        }
                        walkFt(ft, 0)
                        Log.i(TAG, "FOOTER_TREE:\n$fsb")
                    }
                }
                val sb = StringBuilder()
                fun walk(v: View, depth: Int) {
                    if (sb.length > 48000 || depth > 20) return
                    val bg = v.background
                    val bgName = when (bg) {
                        null -> "-"
                        is TransparentSentinelDrawable -> "Sentinel#" + Integer.toHexString(bg.lockedColor)
                        is ColorDrawable -> "Color#" + Integer.toHexString(bg.color)
                        else -> bg.javaClass.simpleName
                    }
                    sb.append("  ".repeat(depth))
                        .append(v.javaClass.simpleName)
                        .append('[').append(v.width).append('x').append(v.height).append("]/").append(bgName)
                    if (v.visibility != View.VISIBLE) sb.append(" vis=").append(v.visibility)
                    if (v.alpha != 1f) sb.append(" a=").append(v.alpha)
                    if (v is TextView && !v.text.isNullOrBlank()) sb.append("=\"").append(v.text.take(12)).append('"')
                    sb.append('\n')
                    if (v is ViewGroup) {
                        for (i in 0 until v.childCount) walk(v.getChildAt(i) ?: continue, depth + 1)
                    }
                }
                walk(decor, 0)
                val text = sb.toString()
                var idx = 0
                while (idx < text.length) {
                    val end = (idx + 3500).coerceAtMost(text.length)
                    Log.i(TAG, "TREE ${act.javaClass.simpleName} [${idx / 3500 + 1}]:\n" + text.substring(idx, end))
                    idx = end
                }
                // 聊天气泡专门导出：只看消息列表前 4 行里的气泡视图与文字，方便真机验收
                val bubbleLists = ArrayList<View>(2)
                PageScope.collectByClassName(decor, "ScrollControlRecyclerView", bubbleLists, maxDepth = 18)
                for (bl in bubbleLists) {
                    val bg = bl as? ViewGroup ?: continue
                    val bsb = StringBuilder()
                    val rows = minOf(2, bg.childCount)
                    for (ri in 0 until rows) {
                        val row = bg.getChildAt(ri) ?: continue
                        bsb.append("ROW[").append(ri).append("] ").append(row.javaClass.simpleName)
                            .append(' ').append(row.width).append('x').append(row.height).append('\n')
                        fun walkB(v: View, d: Int) {
                            if (d > 8 || bsb.length > 3000) return
                            val n = v.javaClass.name
                            val isBubble = v.getTag(Tags.BUBBLE_VIEW) != null || v.background is BubbleDrawable
                            val isAvatar = n.contains("AvatarImageView")
                            if (isBubble || isAvatar || n.contains("Neat") || v.background != null) {
                                val bgd = v.background
                                val bgName = when (bgd) {
                                    is BubbleDrawable -> "BubbleDrawable(out=${bgd.outgoing})"
                                    null -> "-"
                                    else -> bgd.javaClass.name
                                }
                                bsb.append("  ".repeat(d + 1)).append(v.javaClass.name)
                                    .append('[').append(v.width).append('x').append(v.height).append("]/").append(bgName)
                                    .append(" pad=").append(v.paddingLeft).append(',').append(v.paddingTop)
                                    .append(',').append(v.paddingRight).append(',').append(v.paddingBottom)
                                if (isBubble) bsb.append(" TAGGED")
                                if (v is TextView) bsb.append(" color=#").append(Integer.toHexString(v.currentTextColor))
                                if (v is TextView && !v.text.isNullOrBlank()) bsb.append(" text=\"").append(v.text.take(10)).append('"')
                                bsb.append('\n')
                            }
                            if (v is ViewGroup && d < 8) {
                                for (i in 0 until v.childCount) walkB(v.getChildAt(i) ?: continue, d + 1)
                            }
                        }
                        walkB(row, 0)
                    }
                    if (bsb.isNotEmpty()) Log.i(TAG, "BUBBLE_TREE: ${bsb.toString().take(3500)}")
                    // 全量行树：首 1 行 + 末 3 行（含语音/图片/卡片等非文本气泡），所有节点输出
                    val idxs = LinkedHashSet<Int>()
                    idxs.add(0)
                    for (k in maxOf(0, bg.childCount - 3) until bg.childCount) idxs.add(k)
                    for (ri in idxs) {
                        val row = bg.getChildAt(ri) ?: continue
                        val rsb = StringBuilder()
                        fun walkR(v: View, d: Int) {
                            if (d > 9 || rsb.length > 6000) return
                            val bgd = v.background
                            val bgName = when (bgd) {
                                null -> "-"
                                else -> bgd.javaClass.name
                            }
                            val src = if (v is android.widget.ImageView && v.drawable != null) " src=" + v.drawable.javaClass.name else ""
                            rsb.append("  ".repeat(d + 1)).append(v.javaClass.name)
                                .append('[').append(v.width).append('x').append(v.height).append("]/").append(bgName).append(src)
                            if (v.visibility != View.VISIBLE) rsb.append(" vis=").append(v.visibility)
                            if (v.paddingLeft != 0 || v.paddingTop != 0) rsb.append(" pad=").append(v.paddingLeft).append(',').append(v.paddingTop)
                            if (v is TextView) {
                                rsb.append(" tc=#").append(Integer.toHexString(v.currentTextColor))
                                if (!v.text.isNullOrBlank()) rsb.append(" text=\"").append(v.text.take(12)).append('"')
                                val cds = v.compoundDrawables
                                if (cds != null && cds.any { it != null }) {
                                    rsb.append(" cds=").append(cds.joinToString(",") { it?.javaClass?.simpleName ?: "-" })
                                    rsb.append(" cdp=").append(v.compoundDrawablePadding)
                                }
                            }
                            val desc = v.contentDescription
                            if (!desc.isNullOrBlank()) rsb.append(" desc=\"").append(desc.take(12)).append('"')
                            val idn = runCatching { v.resources.getResourceEntryName(v.id) }.getOrNull()
                            if (!idn.isNullOrBlank()) rsb.append(" id=").append(idn)
                            rsb.append('\n')
                            if (v is ViewGroup && d < 9) {
                                for (i in 0 until v.childCount) walkR(v.getChildAt(i) ?: continue, d + 1)
                            }
                        }
                        rsb.append("ROW[$ri] ").append(row.javaClass.name).append(' ').append(row.width).append('x').append(row.height).append('\n')
                        walkR(row, 0)
                        val rt = rsb.toString()
                        var rp = 0
                        while (rp < rt.length) {
                            val re = (rp + 3000).coerceAtMost(rt.length)
                            Log.i(TAG, "ROW_TREE[$ri#${rp / 3000 + 1}]:\n" + rt.substring(rp, re))
                            rp = re
                        }
                    }
                }
                // 加号面板（AppPanel）专门导出：类名/尺寸/背景/图标/文字，方便真机验收与类名排查
                val panels = ArrayList<View>(2)
                PageScope.collectByClassName(decor, "AppPanel", panels, maxDepth = 26)
                for (pn in panels) {
                    val psb = StringBuilder()
                    fun walkP(v: View, d: Int) {
                        if (d > 12 || psb.length > 12000) return
                        val bgd = v.background
                        val bgName = when (bgd) {
                            null -> "-"
                            else -> bgd.javaClass.name
                        }
                        val srcName = if (v is android.widget.ImageView && v.drawable != null) {
                            " src=" + v.drawable.javaClass.name
                        } else ""
                        psb.append("  ".repeat(d)).append(v.javaClass.name)
                            .append('[').append(v.width).append('x').append(v.height).append("]/").append(bgName).append(srcName)
                        if (v.visibility != View.VISIBLE) psb.append(" vis=").append(v.visibility)
                        if (v is TextView) {
                            psb.append(" tc=#").append(Integer.toHexString(v.currentTextColor))
                            if (!v.text.isNullOrBlank()) psb.append("=\"").append(v.text.take(10)).append('"')
                        }
                        psb.append('\n')
                        if (v is ViewGroup) {
                            for (i in 0 until v.childCount) walkP(v.getChildAt(i) ?: continue, d + 1)
                        }
                    }
                    walkP(pn, 0)
                    val pt = psb.toString()
                    var pi = 0
                    while (pi < pt.length) {
                        val pe = (pi + 3200).coerceAtMost(pt.length)
                        Log.i(TAG, "APP_PANEL_TREE[${pi / 3200 + 1}]:\n" + pt.substring(pi, pe))
                        pi = pe
                    }
                }
                // 可见节点树：只看当前可见页面（通讯录/发现/我 等），排查列表行图标控件结构
                val vsb = StringBuilder()
                fun walkVis(v: View, depth: Int) {
                    if (depth > 34 || vsb.length > 200000) return
                    if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) return
                    val bgd = v.background
                    val bgName = when (bgd) {
                        null -> "-"
                        is TransparentSentinelDrawable -> "Sentinel#"
                        is ColorDrawable -> "Color#" + Integer.toHexString(bgd.color)
                        else -> bgd.javaClass.simpleName
                    }
                    val src = if (v is android.widget.ImageView && v.drawable != null) " src=" + v.drawable.javaClass.simpleName else ""
                    val loc = IntArray(2)
                    runCatching { v.getLocationOnScreen(loc) }
                    vsb.append("  ".repeat(depth)).append(v.javaClass.simpleName)
                        .append('[').append(v.width).append('x').append(v.height).append("@").append(loc[0]).append(',').append(loc[1]).append("]/").append(bgName).append(src)
                    if (v is TextView && !v.text.isNullOrBlank()) vsb.append("=\"").append(v.text.take(14)).append('"')
                    if (!v.contentDescription.isNullOrBlank()) vsb.append(" desc=\"").append(v.contentDescription.take(14)).append('"')
                    vsb.append('\n')
                    if (v is ViewGroup) {
                        for (i in 0 until v.childCount) walkVis(v.getChildAt(i) ?: continue, depth + 1)
                    }
                }
                walkVis(decor, 0)
                val vt = vsb.toString()
                var vi = 0
                while (vi < vt.length) {
                    val ve = (vi + 3200).coerceAtMost(vt.length)
                    Log.i(TAG, "VTREE ${act.javaClass.simpleName}[${vi / 3200 + 1}]:\n" + vt.substring(vi, ve))
                    vi = ve
                }
            }
        }
    }
}
