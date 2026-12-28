package com.yutheme.core

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.ListView
import android.widget.TextView
import com.yutheme.theme.ThemeSession
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import com.yutheme.contract.EffectFlags

/**
 * 附加美化效果模块（受 [EffectFlags] 位开关控制，关闭位时立即还原/不再介入）：
 *  - HIDE_DEVICE_BANNER：隐藏首页「其他设备已登录」横幅
 *  - HIDE_RECENTS      ：隐藏主页下滑「最近」页（拦截 TaskBar 头 + 下拉容器手势）
 *  - DIALOG_BLUR       ：对话框窗口级背景模糊（API 31+，FLAG_BLUR_BEHIND + blurBehindRadius）
 *  - ME_SLIM           ：我页精简（隐藏 朋友圈/视频号/卡包/表情 等标签行）
 *  - PROFILE_CENTER    ：我页资料卡居中
 *  - TAB_BG            ：四 Tab 独立背景（主题包 assets.tabBackgrounds）
 *  - UNREAD_HIGHLIGHT  ：会话列表未读行突出
 */
object EffectsModule {
    private const val TAG = "YuTheme"
    private const val BLUR_RADIUS = 20

    private val ME_SLIM_LABELS = setOf(
        "朋友圈", "视频号", "视频号和公众号", "作品", "卡包", "小店与卡包", "表情"
    )

    private val touchDown = ConcurrentHashMap<Int, FloatArray>()
    private val loggedOnce = Collections.synchronizedSet(HashSet<String>())
    private val slimRoots = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<ViewGroup, Boolean>()))
    /** 每个效果位改过的 View 集合：开关关闭时逐个还原原始状态。 */
    private val touchedByFlag = HashMap<Long, MutableSet<View>>()
    private val origGravity = WeakHashMap<View, Int>()

    private fun touch(flag: Long, v: View) {
        synchronized(touchedByFlag) {
            touchedByFlag.getOrPut(flag) { Collections.newSetFromMap(WeakHashMap()) }.add(v)
        }
    }

    private fun restoreFlag(flag: Long) {
        val set = synchronized(touchedByFlag) { touchedByFlag.remove(flag) } ?: return
        for (v in set) {
            runCatching {
                if (flag == EffectFlags.PROFILE_CENTER) {
                    val g = origGravity.remove(v) ?: return@runCatching
                    if (v is android.widget.LinearLayout) v.gravity = g
                } else {
                    ViewStateBackup.restoreView(v)
                }
            }
        }
    }

    // ── Hook 安装 ────────────────────────────────────────────────────────────

    fun install(classLoader: ClassLoader) {
        runCatching { hookDeviceBanner(classLoader) }
            .onFailure { Log.w(TAG, "hookDeviceBanner failed: ${it.message}") }
        runCatching { hookHideRecents(classLoader) }
            .onFailure { Log.w(TAG, "hookHideRecents failed: ${it.message}") }
        runCatching { hookDialogBlur() }
            .onFailure { Log.w(TAG, "hookDialogBlur failed: ${it.message}") }
        runCatching { hookMeTab(classLoader) }
            .onFailure { Log.w(TAG, "hookMeTab failed: ${it.message}") }
        Log.i(TAG, "EffectsModule hooks installed")
    }

    private fun logOnce(key: String, msg: String) {
        if (loggedOnce.add(key)) Log.i(TAG, msg)
    }

    /** 隐藏其他设备横幅：OtherOnlineBanner.setVisibility → 强制 GONE。 */
    private fun hookDeviceBanner(cl: ClassLoader) {
        val cls = XposedHelpers.findClassIfExists(
            "com.tencent.mm.ui.conversation.banner.OtherOnlineBanner", cl
        )
        if (cls == null) {
            logOnce("banner_cls", "OtherOnlineBanner class not found (skip banner hook)")
            return
        }
        XposedBridge.hookAllMethods(cls, "setVisibility", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!ThemeEngine.featuresEnabled()) return
                if (!EffectFlags.isOn(EffectFlags.HIDE_DEVICE_BANNER)) return
                if (param.args.isEmpty()) return
                param.args[0] = View.GONE
            }
        })
        logOnce("banner_hook", "hook OtherOnlineBanner.setVisibility ok")
    }

    /**
     * 隐藏主页下滑「最近」页：
     *  ① 拦截 ListView.addHeaderView 添加 TaskBar 容器（旧版兜底）；
     *  ② 拦截下拉容器 WeUIBounceViewV2 的下拉 MOVE 手势（新版主路径）。
     */
    private fun hookHideRecents(cl: ClassLoader) {
        // ① ListView.addHeaderView(View, Object, Boolean)
        runCatching {
            val add = ListView::class.java.getDeclaredMethod(
                "addHeaderView", View::class.java, Any::class.java, Boolean::class.javaPrimitiveType
            )
            XposedBridge.hookMethod(add, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!ThemeEngine.featuresEnabled()) return
                    if (!EffectFlags.isOn(EffectFlags.HIDE_RECENTS)) return
                    val v = param.args.getOrNull(0) as? View ?: return
                    if (!v.javaClass.name.contains("TaskBar")) return
                    val act = findActivity(v.context) ?: return
                    if (!PageScope.isLauncher(act)) return
                    param.result = null
                }
            })
        }.onFailure { logOnce("recents_addheader", "hook addHeaderView skipped: ${it.message}") }

        // ② 下拉容器手势拦截
        val bounceCls = XposedHelpers.findClassIfExists(
            "com.tencent.mm.ui.widget.pulldown.WeUIBounceViewV2", cl
        ) ?: XposedHelpers.findClassIfExists(
            "com.tencent.mm.ui.widget.pulldown.WeUIBounceView", cl
        )
        if (bounceCls == null) {
            logOnce("recents_bounce", "WeUIBounceView class not found (skip bounce hook)")
            return
        }
        XposedBridge.hookAllMethods(bounceCls, "dispatchTouchEvent", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!ThemeEngine.featuresEnabled()) return
                if (!EffectFlags.isOn(EffectFlags.HIDE_RECENTS)) return
                val v = param.thisObject as? View ?: return
                val ev = param.args.getOrNull(0) as? MotionEvent ?: return
                val id = System.identityHashCode(v)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> touchDown[id] = floatArrayOf(ev.rawY, ev.rawX)
                    MotionEvent.ACTION_MOVE -> {
                        val start = touchDown[id] ?: return
                        val dy = ev.rawY - start[0]
                        val dx = ev.rawX - start[1]
                        val slop = 6f * v.resources.displayMetrics.density
                        if (dy > slop && Math.abs(dx) <= dy * 1.2f) {
                            val act = findActivity(v.context) ?: return
                            if (PageScope.isLauncher(act)) param.result = true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touchDown.remove(id)
                }
            }
        })
        logOnce("recents_hook", "hook WeUIBounceView dispatchTouchEvent ok")
    }

    /** 对话框窗口级背景模糊：Dialog.show 时按开关位设置窗口模糊属性（API 31+）。 */
    private fun hookDialogBlur() {
        val hook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val dialog = param.thisObject as? Dialog ?: return
                val w = dialog.window ?: return
                applyDialogBlur(w)
            }
        }
        XposedBridge.hookAllMethods(Dialog::class.java, "show", hook)
    }

    fun applyDialogBlur(w: android.view.Window) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            val lp = w.attributes
            // 对话框模糊不依赖主题资产：引擎装了就按开关位生效
            if (ThemeEngine.featuresEnabled() && EffectFlags.isOn(EffectFlags.DIALOG_BLUR)) {
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                lp.blurBehindRadius = BLUR_RADIUS
            } else {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                lp.blurBehindRadius = 0
            }
            w.attributes = lp
        }
    }

    /** 我页（MoreTabUI）与资料卡（AccountInfoPreference）Hook。 */
    private fun hookMeTab(cl: ClassLoader) {
        val moreCls = XposedHelpers.findClassIfExists(
            "com.tencent.mm.ui.MoreTabUI", cl
        )
        if (moreCls != null) {
            XposedBridge.hookAllMethods(moreCls, "onViewCreated", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val root = param.args.getOrNull(0) as? ViewGroup ?: return
                    installSlimLayoutListener(root)
                    root.post { applyMeSlim(root) }
                }
            })
            logOnce("me_hook", "hook MoreTabUI.onViewCreated ok")
        } else {
            logOnce("me_cls", "MoreTabUI class not found (fallback to scan)")
        }

        val accCls = XposedHelpers.findClassIfExists(
            "com.tencent.mm.pluginsdk.ui.preference.AccountInfoPreference", cl
        )
        if (accCls != null) {
            XposedBridge.hookAllMethods(accCls, "bindAccountInfo", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val root = param.args.getOrNull(0) as? ViewGroup ?: return
                    root.post { centerProfileCard(root) }
                }
            })
            logOnce("profile_hook", "hook AccountInfoPreference.bindAccountInfo ok")
        } else {
            logOnce("profile_cls", "AccountInfoPreference class not found (skip profile center)")
        }
    }

    private fun installSlimLayoutListener(root: ViewGroup) {
        if (!slimRoots.add(root)) return
        root.viewTreeObserver.addOnGlobalLayoutListener {
            if (EffectFlags.isOn(EffectFlags.ME_SLIM)) applyMeSlim(root)
        }
    }

    // ── 每次刷新（ThemeEngine.applyToActivity 末尾调用）──────────────────────

    fun apply(activity: Activity, decor: ViewGroup?, session: ThemeSession?) {
        if (decor == null) return
        // 先处理已关闭的效果位：还原之前改过的控件
        if (!EffectFlags.isOn(EffectFlags.HIDE_DEVICE_BANNER)) restoreFlag(EffectFlags.HIDE_DEVICE_BANNER)
        if (!EffectFlags.isOn(EffectFlags.ME_SLIM)) restoreFlag(EffectFlags.ME_SLIM)
        if (!EffectFlags.isOn(EffectFlags.PROFILE_CENTER)) restoreFlag(EffectFlags.PROFILE_CENTER)
        if (!EffectFlags.isOn(EffectFlags.HIDE_RECENTS)) restoreFlag(EffectFlags.HIDE_RECENTS)
        if (!EffectFlags.isOn(EffectFlags.TAB_BG) || session == null) {
            restoreFlag(EffectFlags.TAB_BG)
            runCatching { restoreTabBackground(decor) }
        }
        if (!EffectFlags.isOn(EffectFlags.UNREAD_HIGHLIGHT)) restoreFlag(EffectFlags.UNREAD_HIGHLIGHT)

        if (PageScope.isLauncher(activity)) {
            if (EffectFlags.isOn(EffectFlags.HIDE_DEVICE_BANNER)) applyDeviceBannerFallback(decor)
            if (EffectFlags.isOn(EffectFlags.ME_SLIM)) applyMeSlim(decor)
            if (EffectFlags.isOn(EffectFlags.PROFILE_CENTER)) centerProfileCards(decor)
            if (EffectFlags.isOn(EffectFlags.HIDE_RECENTS)) hideRecentsHeader(decor, activity)
            if (session != null && EffectFlags.isOn(EffectFlags.TAB_BG)) applyTabBackground(activity, decor, session)
            if (EffectFlags.isOn(EffectFlags.UNREAD_HIGHLIGHT)) applyUnreadHighlight(activity, decor, session)
        }
    }

    /** 未应用主题时的行为功能维护：只跑不依赖主题资产的开关（我页精简/隐藏横幅/隐藏最近页/资料卡居中等）。 */
    fun applyBehaviorOnly(activity: Activity) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        if (!PageScope.isSupportedActivity(activity)) return
        apply(activity, decor, null)
    }

    fun restore(activity: Activity) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        restoreFlag(EffectFlags.HIDE_DEVICE_BANNER)
        restoreFlag(EffectFlags.ME_SLIM)
        restoreFlag(EffectFlags.PROFILE_CENTER)
        restoreFlag(EffectFlags.HIDE_RECENTS)
        restoreFlag(EffectFlags.TAB_BG)
        restoreFlag(EffectFlags.UNREAD_HIGHLIGHT)
        runCatching { restoreTabBackground(decor) }
        touchDown.clear()
    }

    // ── 各效果实现 ────────────────────────────────────────────────────────────

    private fun applyDeviceBannerFallback(decor: ViewGroup) {
        val out = ArrayList<View>(2)
        PageScope.collectByClassName(decor, "OtherOnlineBanner", out, maxDepth = 30)
        for (v in out) {
            if (v.visibility != View.GONE) {
                ViewStateBackup.captureVisibility(v, null)
                v.visibility = View.GONE
                touch(EffectFlags.HIDE_DEVICE_BANNER, v)
            }
        }
    }

    private fun hideRecentsHeader(decor: ViewGroup, activity: Activity) {
        val out = ArrayList<View>(2)
        PageScope.collectByClassName(decor, "TaskBarContainer", out, maxDepth = 24)
        for (v in out) {
            if (v.visibility != View.GONE) {
                ViewStateBackup.captureVisibility(v, activity)
                v.visibility = View.GONE
                touch(EffectFlags.HIDE_RECENTS, v)
            }
        }
    }

    private fun applyMeSlim(root: ViewGroup) {
        if (!EffectFlags.isOn(EffectFlags.ME_SLIM)) return
        val labels = ArrayList<TextView>(16)
        collectMatchingLabels(root, labels, 0)
        for (tv in labels) {
            val row = findRowContainer(tv) ?: continue
            if (row.visibility != View.GONE) {
                ViewStateBackup.captureVisibility(row, null)
                row.visibility = View.GONE
                if (row.layoutParams != null) {
                    row.layoutParams.height = 1
                    row.requestLayout()
                }
                touch(EffectFlags.ME_SLIM, row)
            }
        }
    }

    private fun collectMatchingLabels(v: View, out: MutableList<TextView>, depth: Int) {
        if (depth > 26 || out.size >= 64) return
        if (v.visibility != View.VISIBLE) return
        if (v is TextView) {
            val t = v.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && ME_SLIM_LABELS.contains(t)) out.add(v)
            return
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                v.getChildAt(i)?.let { collectMatchingLabels(it, out, depth + 1) }
            }
        }
    }

    private fun findRowContainer(view: View): View? {
        var cur = view
        var d = 0
        while (d < 8) {
            val p = cur.parent
            if (p !is ViewGroup) return null
            val pn = p.javaClass.name
            if (p is ListView || pn.contains("RecyclerView") || pn.contains("ListView")) return cur
            cur = p
            d++
        }
        return cur
    }

    private fun centerProfileCards(decor: ViewGroup) {
        val out = ArrayList<View>(2)
        PageScope.collectByClassName(decor, "AccountInfoPreference", out, maxDepth = 26)
        for (v in out) if (v is ViewGroup) centerProfileCard(v)
    }

    /**
     * 资料卡居中：尽量把卡片容器内子视图水平居中（LinearLayout 设 gravity；
     * 其他容器把直接子 View 的 layoutParams 改为水平居中——仅改 gravity 字段，不动尺寸）。
     */
    private fun centerProfileCard(root: ViewGroup) {
        if (!EffectFlags.isOn(EffectFlags.PROFILE_CENTER)) return
        runCatching {
            if (root is android.widget.LinearLayout) {
                val target = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                if (root.gravity != target) {
                    synchronized(origGravity) { if (!origGravity.containsKey(root)) origGravity[root] = root.gravity }
                    root.gravity = target
                    touch(EffectFlags.PROFILE_CENTER, root)
                }
                return
            }
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i) ?: continue
                val lp = c.layoutParams
                if (lp is android.widget.RelativeLayout.LayoutParams) {
                    lp.addRule(android.widget.RelativeLayout.CENTER_HORIZONTAL, android.widget.RelativeLayout.TRUE)
                    c.layoutParams = lp
                } else if (lp is android.widget.LinearLayout.LayoutParams) {
                    lp.gravity = Gravity.CENTER_HORIZONTAL
                    c.layoutParams = lp
                }
            }
        }.onFailure { logOnce("profile_center_fail", "centerProfileCard skipped: ${it.message}") }
    }

    // ── TAB_BG：四 Tab 独立背景 ───────────────────────────────────────────────

    private fun applyTabBackground(activity: Activity, decor: ViewGroup, session: ThemeSession) {
        val bgs = session.tabBackgrounds
        if (bgs.isEmpty() || bgs.all { it == null }) return
        val pager = findTabPager(decor) ?: return
        val idx = currentItemOf(pager).coerceIn(0, 3)
        val bmp = bgs.getOrNull(idx) ?: return
        val page: View = findPagerPage(pager, idx) ?: pager ?: return
        val key = session.styleKey + ":tabbg:" + idx
        if (page.getTag(Tags.STYLE_KEY) == key) return
        val d = activity.resources.displayMetrics.density
        // 背景层：壁纸铺满 + 主题底色半透明罩，避免页面纯白盖住壁纸
        val drawable = TabBgDrawable(bmp, session.fallbackColor, d)
        ViewStateBackup.setBackground(page, drawable, activity)
        page.setTag(Tags.STYLE_KEY, key)
        touch(EffectFlags.TAB_BG, page)
        logOnce("tabbg_$idx", "tab background applied idx=$idx ${bmp.width}x${bmp.height}")
    }

    private fun restoreTabBackground(decor: ViewGroup) {
        val pager = findTabPager(decor) as? ViewGroup ?: return
        for (i in 0 until pager.childCount) {
            val page = pager.getChildAt(i) ?: continue
            if (page.getTag(Tags.STYLE_KEY) is String && (page.getTag(Tags.STYLE_KEY) as String).contains(":tabbg:")) {
                ViewStateBackup.restoreView(page)
            }
        }
    }

    private fun findTabPager(decor: ViewGroup): View? {
        val clsNames = arrayOf("CustomViewPager", "WxViewPager", "ViewPager")
        for (n in clsNames) {
            val hit = PageScope.findFirstByClassName(decor, n, maxDepth = 24)
            if (hit != null) return hit
        }
        return null
    }

    private fun currentItemOf(pager: View): Int {
        return runCatching {
            pager.javaClass.getMethod("getCurrentItem").invoke(pager) as? Int ?: 0
        }.getOrDefault(0)
    }

    private fun findPagerPage(pager: View, index: Int): View? {
        if (pager !is ViewGroup) return null
        // ViewPager 的页面靠 LayoutParams.position 定位，不保证 child 下标等于 position
        for (i in 0 until pager.childCount) {
            val c = pager.getChildAt(i) ?: continue
            val pos = runCatching {
                val f = c.layoutParams?.javaClass?.getField("position")
                f?.get(c.layoutParams) as? Int
            }.getOrNull()
            if (pos == index) return c
        }
        return if (index < pager.childCount) pager.getChildAt(index) else null
    }

    private class TabBgDrawable(
        private val bitmap: Bitmap,
        private val scrim: Int,
        private val density: Float
    ) : Drawable() {
        private val bmpDrawable = BitmapDrawable(null, bitmap)

        override fun draw(canvas: android.graphics.Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val save = canvas.save()
            canvas.clipRect(b)
            val bw = bitmap.width.coerceAtLeast(1)
            val bh = bitmap.height.coerceAtLeast(1)
            val scale = maxOf(b.width().toFloat() / bw, b.height().toFloat() / bh)
            val dw = (bw * scale).toInt()
            val dh = (bh * scale).toInt()
            bmpDrawable.setBounds(
                b.left + (b.width() - dw) / 2,
                b.top + (b.height() - dh) / 2,
                b.left + (b.width() + dw) / 2,
                b.top + (b.height() + dh) / 2
            )
            bmpDrawable.draw(canvas)
            // 主题底色薄罩，保证文字对比度
            if (Color.alpha(scrim) > 0) {
                canvas.drawColor(withAlpha(scrim, 0x40))
            }
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) {
            bmpDrawable.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            bmpDrawable.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

        private fun withAlpha(c: Int, a: Int): Int = (a shl 24) or (c and 0x00FFFFFF)
    }

    // ── UNREAD_HIGHLIGHT：未读行突出 ─────────────────────────────────────────

    private fun applyUnreadHighlight(activity: Activity, decor: ViewGroup, session: ThemeSession?) {
        val rows = collectConversationRows(decor)
        if (rows.isEmpty()) return
        val d = activity.resources.displayMetrics.density
        // 未应用主题时降级中性红描边，功能照常可用
        val accent = session?.accentColor ?: 0xFFE4555F.toInt()
        val key = (session?.styleKey ?: "native") + ":unread"
        var changed = 0
        for (row in rows) {
            val unread = isUnreadRow(row)
            val curTag = row.getTag(Tags.STYLE_KEY) as? String
            if (unread) {
                if (curTag == key) continue
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * d
                    setColor(blendAlpha(accent, 0x1F))
                    setStroke((1f * d).toInt().coerceAtLeast(1), blendAlpha(accent, 0x55))
                }
                ViewStateBackup.setBackground(row, bg, activity)
                row.setTag(Tags.STYLE_KEY, key)
                touch(EffectFlags.UNREAD_HIGHLIGHT, row)
                changed++
            } else if (curTag == key) {
                ViewStateBackup.restoreView(row)
                changed++
            }
        }
        if (changed > 0) logOnce("unread_hl", "unread highlight rows updated=$changed")
    }

    private fun isUnreadRow(row: View): Boolean {
        var found = false
        fun walk(v: View, d: Int) {
            if (found || d > 8) return
            if (v.visibility != View.VISIBLE) return
            val desc = v.contentDescription?.toString().orEmpty()
            if (desc.contains("未读") || desc.contains("unread", ignoreCase = true)) {
                found = true; return
            }
            if (v is TextView) {
                val t = v.text?.toString()?.trim().orEmpty()
                if (t.contains("有人@我") || t == "[有人@我]") { found = true; return }
                if (t.matches(Regex("^[0-9]{1,3}\\+?$"))) { found = true; return }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) v.getChildAt(i)?.let { walk(it, d + 1) }
            }
        }
        walk(row, 0)
        return found
    }

    private fun blendAlpha(color: Int, alpha: Int): Int = (alpha shl 24) or (color and 0x00FFFFFF)

    private fun collectConversationRows(decor: ViewGroup): List<View> {
        val out = ArrayList<View>(16)
        val lists = ArrayList<View>(2)
        PageScope.collectByClassName(decor, "ConversationListView", lists, maxDepth = 22)
        if (lists.isEmpty()) PageScope.collectByClassName(decor, "ConversationRecyclerView", lists, maxDepth = 22)
        for (list in lists) {
            val vg = list as? ViewGroup ?: continue
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                if (c.visibility != View.VISIBLE || c.height <= 0) continue
                val cn = c.javaClass.name
                if (cn.contains("TaskBar") || cn.contains("Header")) continue
                out.add(c)
            }
        }
        return out
    }

    private fun findActivity(ctx: Context?): Activity? {
        var c = ctx
        while (c != null) {
            if (c is Activity) return c
            c = (c as? ContextWrapper)?.baseContext
        }
        return null
    }
}
