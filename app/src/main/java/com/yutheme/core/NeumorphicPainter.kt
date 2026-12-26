package com.yutheme.core

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.LinearGradient
import android.graphics.Shader
import com.yutheme.theme.ThemeSession
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 拟物立体模式：由主题 token `depthMode` / `depthTargets` 决定。 */
enum class DepthMode { OFF, RAISED, INSET }

/**
 * 主题驱动的拟物光影绘制器（新拟态 / Soft Depth）。
 *
 * 不写死任何主题外观：颜色、强度、模糊、偏移、启用组件全部来自 [ThemeSession] 的 `depth*` token。
 * 只输出一层 RGBA 光影叠加（外柔影 + 内高光/内暗影 + 顶部亮边），不覆盖宿主原有的壁纸切片与填充，
 * 因此底栏胶囊、弹出菜单、加号面板磁贴、输入框、气泡都能保持与壁纸连续，同时获得真实厚度。
 *
 * 全部阴影在离屏软件 Canvas 上用 BlurMaskFilter 烘焙并按尺寸缓存，避免硬件加速下 blur 失效，
 * 每帧只需一次 drawBitmap。
 */
object NeumorphicPainter {

    private const val MAX_CACHE = 32
    private val cache = LinkedHashMap<String, Bitmap>(MAX_CACHE, 0.75f, true)

    /** 组件名，对应主题 token `depthTargets` 白名单。 */
    const val TARGET_CAPSULE = "capsule"
    const val TARGET_POPUP = "popup"
    const val TARGET_TILE = "tile"
    const val TARGET_PANEL = "panel"
    const val TARGET_INPUT = "input"
    const val TARGET_BUBBLE = "bubble"

    /**
     * 在 [bounds] 内叠加拟物光影。
     * @return true 表示已绘制拟物层（调用方应跳过原来的细描边），false 表示主题未启用该组件。
     */
    @Synchronized
    fun draw(
        canvas: Canvas,
        bounds: RectF,
        radius: Float,
        session: ThemeSession,
        target: String,
        topRoundedOnly: Boolean = false
    ): Boolean {
        val mode = session.depthModeFor(target)
        if (mode == DepthMode.OFF) return false
        val w = bounds.width().roundToInt()
        val h = bounds.height().roundToInt()
        if (w < 6 || h < 6) return false

        val blur = session.depthBlurPx
        val offset = session.depthOffsetPx
        // BlurMaskFilter 会把 alpha 摊开到更大面积，边缘实际强度显著低于设定值，统一补偿 1.8x
        val boost = session.depthIntensity * 1.8f
        val light = scaleAlpha(session.depthLightColor, boost)
        val shadow = scaleAlpha(session.depthShadowColor, boost)
        if (blur <= 0f && offset <= 0f) return false
        val rim = session.depthRim
        val key = buildKey(w, h, radius, mode, light, shadow, blur, offset, rim, topRoundedOnly, session.styleKey)
        val bmp = cache[key] ?: buildBitmap(w, h, radius, mode, light, shadow, blur, offset, rim, topRoundedOnly).also {
            cache[key] = it
            while (cache.size > MAX_CACHE) {
                val oldest = cache.keys.first()
                cache.remove(oldest)?.recycle()
            }
        }
        canvas.save()
        canvas.translate(bounds.left, bounds.top)
        canvas.drawBitmap(bmp, 0f, 0f, null)
        canvas.restore()
        return true
    }

    private fun scaleAlpha(color: Int, intensity: Float): Int {
        val a = (Color.alpha(color) * intensity).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun buildKey(
        w: Int, h: Int, radius: Float, mode: DepthMode,
        light: Int, shadow: Int, blur: Float, offset: Float,
        rim: Boolean, topOnly: Boolean, styleKey: String
    ): String = "$styleKey|$w|$h|${radius.roundToInt()}|$mode|$light|$shadow|${blur.roundToInt()}|${offset.roundToInt()}|$rim|$topOnly"

    private fun buildBitmap(
        w: Int, h: Int, radius: Float, mode: DepthMode,
        light: Int, shadow: Int, blur: Float, offset: Float,
        rim: Boolean, topRoundedOnly: Boolean
    ): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        // 阴影全部落在 bounds 内，不依赖父容器留白；pad 过大会把小磁贴压扁，限制在上限内
        val pad = (offset + blur * 0.5f).coerceIn(2f, min(w, h) / 5f)
        val body = RectF(pad, pad, w - pad, h - pad)
        val r = (radius - pad * 0.35f).coerceAtLeast(0f).coerceAtMost(min(body.width(), body.height()) / 2f)
        val path = roundedPath(body, r, topRoundedOnly)

        if (mode == DepthMode.RAISED) {
            // 对角软光照：左上亮、右下暗，还原参考视频的同色软面体积感
            val grad = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                scaleAlpha(light, 0.50f), scaleAlpha(shadow, 0.36f), Shader.TileMode.CLAMP
            )
            canvas.save()
            canvas.clipPath(path)
            canvas.drawRect(body, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = grad })
            canvas.restore()
            // 右下外柔影 + 左上外亮晕，形成离壁纸浮起的厚度
            outerGlow(canvas, w, h, path, shadow, blur, offset, offset)
            outerGlow(canvas, w, h, path, light, blur * 0.85f, -offset * 0.8f, -offset * 0.8f)
            // 内部左上高光 + 右下暗边：光源在左上角
            innerGlow(canvas, w, h, path, light, blur, offset * 0.85f, offset * 0.85f)
            innerGlow(canvas, w, h, path, shadow, blur, -offset * 0.85f, -offset * 0.85f)
        } else {
            // 内凹槽：左上内暗影 + 右下内亮边，视觉上向壁纸内压入
            innerGlow(canvas, w, h, path, shadow, blur, offset, offset)
            innerGlow(canvas, w, h, path, light, blur, -offset * 0.8f, -offset * 0.8f)
        }

        if (rim) {
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(1f, min(w, h) * 0.008f)
                color = if (mode == DepthMode.RAISED) light else scaleAlpha(shadow, 0.55f)
            }
            canvas.drawPath(path, rimPaint)
        }
        return out
    }

    private fun roundedPath(rect: RectF, radius: Float, topOnly: Boolean): Path = Path().apply {
        if (topOnly) {
            val radii = floatArrayOf(
                radius, radius, radius, radius,
                0f, 0f, 0f, 0f
            )
            addRoundRect(rect, radii, Path.Direction.CW)
        } else {
            addRoundRect(rect, radius, radius, Path.Direction.CW)
        }
    }

    /** 外发光/外阴影：先画偏移模糊的实心圆角，再挖掉本体区域，只保留轮廓外的柔影。 */
    private fun outerGlow(
        dst: Canvas, w: Int, h: Int, path: Path,
        color: Int, blur: Float, dx: Float, dy: Float
    ) {
        if (Color.alpha(color) == 0) return
        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(layer)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            if (blur > 0.5f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        c.save()
        c.translate(dx, dy)
        c.drawPath(path, glowPaint)
        c.restore()
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        })
        dst.drawBitmap(layer, 0f, 0f, null)
        layer.recycle()
    }

    /**
     * 内阴影/内高光：先铺满目标色，再用「偏移 + 模糊」的本体把中间挖空，
     * 剩下的就是贴在内侧边上的柔和渐变（dx,dy 为正 → 左上内侧；为负 → 右下内侧）。
     */
    private fun innerGlow(
        dst: Canvas, w: Int, h: Int, path: Path,
        color: Int, blur: Float, dx: Float, dy: Float
    ) {
        if (Color.alpha(color) == 0) return
        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(layer)
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            if (blur > 0.5f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        c.save()
        c.translate(dx, dy)
        c.drawPath(path, cut)
        c.restore()
        // 严格裁到本体轮廓内，避免模糊溢出到外阴影
        val masked = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val mc = Canvas(masked)
        mc.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE })
        mc.drawBitmap(layer, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        dst.drawBitmap(masked, 0f, 0f, null)
        layer.recycle()
        masked.recycle()
    }
}
