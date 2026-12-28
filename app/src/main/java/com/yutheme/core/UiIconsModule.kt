package com.yutheme.core

import android.app.Activity
import android.graphics.PointF
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.yutheme.theme.ThemeSession
import com.yutheme.theme.UiIconKeys
import java.util.concurrent.ConcurrentHashMap

/**
 * 通用 UI 图标主题化（assets.uiIcons / assets/icons/ui_<key>.png）：
 *  - 首页右上角搜索、+号；已登录电脑横幅电脑图标；会话列表消息免打扰铃铛；
 *  - 服务页 16 项功能图标（按卡片可见标签匹配其上方图标）；
 *  - 全部按文案 / 无障碍描述 / 资源名 / 相对位置匹配，不依赖混淆类名和资源 id；
 *  - session.uiIcons 为空时直接退出，老主题零变化；换主题/还原由 GuardRegistry 统一守护。
 */
object UiIconsModule {
    private const val TAG = "YuTheme"
    private const val SCAN_INTERVAL_MS = 400L
    private val logged = ConcurrentHashMap<String, Boolean>()

    private var lastScanAt = 0L

    fun sync(act: Activity, decor: ViewGroup, session: ThemeSession, force: Boolean = false) {
        if (!ThemeEngine.isActive()) return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastScanAt < SCAN_INTERVAL_MS) return
        lastScanAt = now

        val dp = decor.resources.displayMetrics.density
        val icons = ArrayList<ImageView>(160)
        val labels = ArrayList<TextView>(120)
        try {
            collectViews(decor, icons, labels, 0)
            if (act.javaClass.name.contains("plugin.mall", ignoreCase = true)) {
                fixServiceCards(act, decor, dp)
            }
            if (session.uiIcons.isEmpty()) return

            val matched = HashMap<ImageView, String>()
            if (PageScope.isLauncher(act)) {
                matchTopBar(icons, decor, dp, matched)
                matchLoggedInPc(icons, labels, dp, matched)
                matchMuteBell(icons, dp, matched)
            }
            if (act.javaClass.name.contains("plugin.mall", ignoreCase = true)) {
                matchServiceLabels(icons, labels, dp, matched)
            }
            for ((iv, key) in matched) {
                val bmp = session.uiIcons[key] ?: continue
                runCatching { applyIcon(iv, bmp, key, act, decor, session) }
                    .onFailure { Log.w(TAG, "ui icon apply failed: $key ${it.message}") }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "ui icon scan failed: ${t.message}")
        }
    }

    fun ensureIcon(v: View, act: Activity?, session: ThemeSession) {
        val iv = v as? ImageView ?: return
        val key = iv.getTag(Tags.UI_ICON_KEY) as? String ?: return
        val bmp = session.uiIcons[key] ?: return
        val sk = session.styleKey + ":ui:" + key
        val cur = iv.drawable
        if (cur is AssetIconDrawable && cur.styleKey == sk && cur.key == key) {
            clearNativeIconBg(iv, act)
            return
        }
        runCatching {
            clearNativeIconBg(iv, act)
            iv.imageTintList = null
            iv.colorFilter = null
            iv.setImageDrawable(AssetIconDrawable(bmp, key, sk, ignoreTint = true))
            iv.invalidate()
        }
    }

    /**
     * 部分服务页 ImageView 把原生彩色图标放在 background 上，只替换 src 会让原生彩色
     * 从主题 PNG 的透明/镂空区漏出来（实机：信用卡还款绿磁条、微粒贷橙框、理财通蓝块）。
     * 图标类背景备份后清掉，还原交给 ViewStateBackup.restoreActivity；Ripple 点击态与纯色底不碰。
     */
    private fun clearNativeIconBg(iv: ImageView, act: Activity?) {
        val bg = iv.background ?: return
        if (bg is android.graphics.drawable.RippleDrawable) return
        if (bg is android.graphics.drawable.ColorDrawable) return
        ViewStateBackup.captureBg(iv, act)
        ViewStateBackup.setBackground(iv, null, act)
    }

    private fun applyIcon(
        iv: ImageView,
        bmp: android.graphics.Bitmap,
        key: String,
        act: Activity?,
        decor: ViewGroup,
        session: ThemeSession
    ) {
        val sk = session.styleKey + ":ui:" + key
        val cur = iv.drawable
        if (cur is AssetIconDrawable && cur.styleKey == sk && cur.key == key) {
            clearNativeIconBg(iv, act)
            iv.setTag(Tags.UI_ICON_KEY, key)
            GuardRegistry.register(decor, iv, GuardRegistry.KIND_UI_ICON)
            return
        }
        ViewStateBackup.captureImageView(iv, act)
        clearNativeIconBg(iv, act)
        iv.imageTintList = null
        iv.colorFilter = null
        iv.setImageDrawable(AssetIconDrawable(bmp, key, sk))
        iv.setTag(Tags.UI_ICON_KEY, key)
        GuardRegistry.register(decor, iv, GuardRegistry.KIND_UI_ICON)
        if (logged.put("applied:$key", true) == null) {
            Log.i(TAG, "ui icon themed: key=$key view=${iv.javaClass.simpleName} ${iv.width}x${iv.height} old=${cur?.javaClass?.simpleName}")
        }
    }

    private fun collectViews(v: View, icons: MutableList<ImageView>, labels: MutableList<TextView>, depth: Int) {
        if (depth > 34 || (icons.size + labels.size) >= 900) return
        if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) return
        if (v is ImageView) icons.add(v)
        if (v is TextView) {
            val t = v.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && t.length <= 16) labels.add(v)
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                collectViews(v.getChildAt(i) ?: continue, icons, labels, depth + 1)
            }
        }
    }

    private fun center(v: View): PointF? {
        val loc = IntArray(2)
        runCatching { v.getLocationInWindow(loc) }.onFailure { return null }
        return PointF(loc[0] + v.width / 2f, loc[1] + v.height / 2f)
    }

    private fun resName(v: View): String = runCatching {
        val id = v.id
        if (id != View.NO_ID && id > 0) v.resources.getResourceEntryName(id) else ""
    }.getOrDefault("")

    private fun desc(v: View): String = runCatching { v.contentDescription?.toString() ?: "" }.getOrDefault("")

    /** 首页右上角搜索与 + 号：按顶栏绝对坐标带锁定，避免异步候选数量变化导致错位。 */
    private fun matchTopBar(icons: List<ImageView>, decor: ViewGroup, dp: Float, out: MutableMap<ImageView, String>) {
        val screenW = decor.resources.displayMetrics.widthPixels
        val yMin = 40f * dp
        val yMax = 100f * dp
        val sizeMin = (18 * dp).toInt()
        val sizeMax = (48 * dp).toInt()
        for (iv in icons) {
            if (iv.width !in sizeMin..sizeMax || iv.height !in sizeMin..sizeMax) continue
            val c = center(iv) ?: continue
            if (c.y !in yMin..yMax) continue
            val hint = (desc(iv) + " " + resName(iv)).lowercase()
            if (hint.contains("plus") || hint.contains("add") || hint.contains("更多") ||
                (c.x > screenW * 0.89f && c.x < screenW * 0.99f)
            ) {
                out[iv] = UiIconKeys.TOP_PLUS
            } else if (hint.contains("search") || hint.contains("搜索") || hint.contains("magnif") ||
                (c.x > screenW * 0.78f && c.x <= screenW * 0.89f)
            ) {
                out[iv] = UiIconKeys.TOP_SEARCH
            }
        }
    }

    /** 已登录电脑横幅：文本左侧同行的小图标。 */
    private fun matchLoggedInPc(icons: List<ImageView>, labels: List<TextView>, dp: Float, out: MutableMap<ImageView, String>) {
        if (!out.values.contains(UiIconKeys.LOGGED_IN_PC)) {
            for (iv in icons) {
                val hint = (desc(iv) + " " + resName(iv)).lowercase()
                if (hint.contains("电脑") || hint.contains("pc") || hint.contains("computer")) {
                    if (iv.width <= (64 * dp).toInt() && iv.height <= (64 * dp).toInt()) {
                        out[iv] = UiIconKeys.LOGGED_IN_PC
                        return
                    }
                }
            }
        }
        for (tv in labels) {
            val t = tv.text?.toString() ?: continue
            if (!t.contains("已登录") && !t.contains("电脑")) continue
            val tc = center(tv) ?: continue
            val candidates = icons.filter { iv ->
                val c = center(iv) ?: return@filter false
                kotlin.math.abs(c.y - tc.y) < 24 * dp &&
                    c.x < tc.x && iv.width in (16 * dp).toInt()..(64 * dp).toInt() &&
                    iv.height in (16 * dp).toInt()..(64 * dp).toInt()
            }.sortedByDescending { center(it)?.x ?: 0f }
            val hit = candidates.firstOrNull() ?: continue
            out[hit] = UiIconKeys.LOGGED_IN_PC
            return
        }
    }

    /** 会话行消息免打扰：无障碍描述/资源名命中，或「右侧小图标 + 固定尺寸」特征命中。 */
    private fun matchMuteBell(icons: List<ImageView>, dp: Float, out: MutableMap<ImageView, String>) {
        for (iv in icons) {
            if (iv.width > (34 * dp).toInt() || iv.height > (34 * dp).toInt()) continue
            if (iv.width < (8 * dp).toInt() || iv.height < (8 * dp).toInt()) continue
            val hint = (desc(iv) + " " + resName(iv)).lowercase()
            val c = center(iv) ?: continue
            val screenW = iv.resources.displayMetrics.widthPixels
            val rightSmall = c.x > screenW * 0.92f && iv.width in (32..52) && iv.height in (32..52)
            if (hint.contains("免打扰") || hint.contains("勿扰") || hint.contains("mute") ||
                hint.contains("silent") || hint.contains("disturb") || hint.contains("bell") ||
                (rightSmall && resName(iv) == "h_5")
            ) {
                out[iv] = UiIconKeys.MUTE_BELL
            }
        }
    }

    /**
     * 服务页白色卡片兜底净化：功能项 RelativeLayout 宽约 84dp（低于通用 150dp 门槛），
     * 其白色 StateListDrawable 在异步渲染后才出现；按中性色判据清透并登记防回弹。
     * 绿色收付款/钱包卡因 chroma > 26 不受影响。
     */
    private fun fixServiceCards(act: Activity, decor: ViewGroup, dp: Float) {
        val list = PageScope.findFirstByClassName(decor, "ListView", 20) as? android.widget.AbsListView ?: return
        runCatching { list.cacheColorHint = android.graphics.Color.TRANSPARENT }
        fun walk(v: View, depth: Int) {
            if (depth > 16) return
            val bg = v.background
            if (bg != null && !ListSurfaceHelper.isOurDrawable(bg) &&
                v.width in (55 * dp).toInt()..(130 * dp).toInt() &&
                v.height in (55 * dp).toInt()..(130 * dp).toInt() &&
                ListSurfaceHelper.isNeutralDrawable(bg, allowComplex = true)
            ) {
                ViewStateBackup.setSentinelBg(v, android.graphics.Color.TRANSPARENT, act)
                GuardRegistry.register(decor, v, GuardRegistry.KIND_TRANSPARENT)
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i) ?: continue, depth + 1)
            }
        }
        for (i in 0 until list.childCount) walk(list.getChildAt(i) ?: continue, 0)
    }

    /** 服务页：按卡片内标签文案匹配其正上方图标。 */
    private fun matchServiceLabels(icons: List<ImageView>, labels: List<TextView>, dp: Float, out: MutableMap<ImageView, String>) {
        for (tv in labels) {
            val key = UiIconKeys.serviceKeyForLabel(tv.text?.toString() ?: "") ?: continue
            val tc = center(tv) ?: continue
            val candidates = icons.filter { iv ->
                val c = center(iv) ?: return@filter false
                c.y < tc.y && (tc.y - c.y) in (20 * dp)..(120 * dp) &&
                    kotlin.math.abs(c.x - tc.x) < (72 * dp) &&
                    iv.width in (20 * dp).toInt()..(90 * dp).toInt() &&
                    iv.height in (20 * dp).toInt()..(90 * dp).toInt()
            }.sortedBy { kotlin.math.abs((center(it)?.x ?: 0f) - tc.x) }
            val hit = candidates.firstOrNull() ?: continue
            out[hit] = key
        }
    }

}
