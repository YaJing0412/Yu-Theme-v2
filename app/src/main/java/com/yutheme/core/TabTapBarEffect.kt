package com.yutheme.core

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.sin

/**
 * 底栏切页「Tap Bar」胶囊动效（对标 Dribbble: Tap Bar animation by Anton Zaderaka）：
 *  1. 点击新 Tab 时，图标外扩散一圈细描边圆环并淡出；
 *  2. 旧选中胶囊收缩、文字逐字收起，新选中胶囊展开、文字逐字展开（交叉过渡）；
 *  3. 新图标轻微弹性放大后回落。
 *
 * 全部自绘（Paint + 时间函数），不依赖属性动画框架；颜色、时长、幅度均由 ThemeSession token 派生，
 * 由宿主视图每帧 `postOnAnimation` 驱动重绘。
 */
class TabTapBarEffect(
    private val pillBaseColor: Int,
    private val ringColor: Int,
    private val density: Float,
    private val startAt: Long = SystemClock.uptimeMillis(),
    /** 点击反馈到胶囊开始收缩/展开的延迟（ms，已除以 animationSpeed）。 */
    private val delayMs: Float = 340f,
    /** 胶囊交叉与文字逐字展开时长（ms，已除以 animationSpeed）。 */
    private val switchMs: Float = 460f,
    /** 图标外圆环扩散时长（ms，已除以 animationSpeed）。 */
    private val ringMs: Float = 324f,
    /** 图标弹性时长（ms，已除以 animationSpeed）。 */
    private val bounceMs: Float = 540f,
    private val bounceAmplitude: Float = 0.09f
) {
    companion object {
        private const val RING_ALPHA = 0.82f
        private const val RING_STROKE_DP = 1.7f

        private fun blend(base: Int, over: Int, amount: Float): Int {
            val a = amount.coerceIn(0f, 1f)
            val r = (Color.red(base) * (1f - a) + Color.red(over) * a).toInt()
            val g = (Color.green(base) * (1f - a) + Color.green(over) * a).toInt()
            val b = (Color.blue(base) * (1f - a) + Color.blue(over) * a).toInt()
            return (Color.alpha(base) shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun fade(color: Int, factor: Float): Int {
            val alpha = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
            return (alpha shl 24) or (color and 0x00FFFFFF)
        }

        private fun easeInOutCubic(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            if (x < 0.5f) return 4f * x * x * x
            val u = -2f * x + 2f
            return 1f - u * u * u / 2f
        }

        /** 选中胶囊底色：主题色向白色提亮，形成视频中的浅粉彩底。 */
        fun pillFillFrom(accent: Int): Int = blend(accent, Color.WHITE, 0.72f)

        /** 点击圆环描边：主题色压暗，与白色底栏形成清晰细环。 */
        fun ringStrokeFrom(accent: Int): Int = blend(accent, Color.BLACK, 0.30f)
    }

    private val totalMs = maxOf(delayMs + switchMs, maxOf(ringMs, bounceMs))
    private val amp = bounceAmplitude.coerceIn(0f, 0.3f)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ringColor
    }

    fun isDone(now: Long): Boolean = now - startAt >= totalMs

    fun durationMs(): Float = totalMs

    /** 旧胶囊收缩 / 新胶囊展开进度（0→1，easeInOutCubic）。 */
    fun pillProgress(now: Long): Float {
        val elapsed = (now - startAt).toFloat()
        if (elapsed <= delayMs) return 0f
        if (switchMs <= 0f) return 1f
        return easeInOutCubic((elapsed - delayMs) / switchMs)
    }

    /** 文字逐字露出/收起进度（与胶囊同步）。 */
    fun textProgress(now: Long): Float = pillProgress(now)

    /** 新图标弹性缩放：先轻弹放大，再阻尼回落至 1。 */
    fun iconScale(now: Long, entering: Boolean): Float {
        if (!entering || amp <= 0f || bounceMs <= 0f) return 1f
        val t = ((now - startAt).toFloat() / bounceMs).coerceIn(0f, 1f)
        if (t >= 1f) return 1f
        val damp = (1f - t) * (1f - t)
        return 1f + amp * sin(t * PI.toFloat() * 1.6f) * damp
    }

    /** 绘制点击反馈细圆环：从图标外沿扩散并淡出。 */
    fun drawRing(canvas: Canvas, cx: Float, cy: Float, iconHalf: Float, now: Long) {
        val elapsed = (now - startAt).toFloat()
        if (elapsed < 0f || elapsed >= ringMs || ringMs <= 0f) return
        val t = (elapsed / ringMs).coerceIn(0f, 1f)
        val e = 1f - (1f - t) * (1f - t) * (1f - t) // ease-out
        val radius = iconHalf * (0.96f + 0.58f * e)
        val alpha = when {
            t < 0.18f -> RING_ALPHA * (t / 0.18f)
            else -> RING_ALPHA * (1f - (t - 0.18f) / 0.82f)
        }
        ringPaint.strokeWidth = RING_STROKE_DP * density * (1f - 0.35f * e)
        ringPaint.color = fade(ringColor, alpha)
        canvas.drawCircle(cx, cy, radius, ringPaint)
    }

    /** 选中胶囊底色（带透明度，供交叉过渡淡入淡出）。 */
    fun pillColor(alpha: Float): Int = fade(pillBaseColor, alpha)
}
