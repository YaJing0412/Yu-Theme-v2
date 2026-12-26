package com.yutheme.core

import android.app.WallpaperManager
import android.graphics.Color
import android.os.Build
import android.content.Context

/**
 * 莫奈取色：读取系统动态壁纸主色（API 31+ 的 Material You 色板），
 * 关闭时返回 null，主题按自身 token 走。
 */
object MonetColors {
    data class Result(val accent: Int, val bubbleOut: Int)

    fun read(ctx: Context): Result? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val wm = WallpaperManager.getInstance(ctx)
            val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return null
            val p = colors.primaryColor.toArgb()
            val s = colors.secondaryColor?.toArgb() ?: p
            val t = colors.tertiaryColor?.toArgb() ?: s
            val accent = opacify(blend(p, s, 0.25f))
            val bubble = opacify(blend(p, t, 0.45f))
            Result(accent, bubble)
        }.getOrNull()
    }

    private fun opacify(c: Int): Int = Color.argb(0xFF, Color.red(c), Color.green(c), Color.blue(c))

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        fun ch(x: Int, y: Int) = (x + (y - x) * r).toInt().coerceIn(0, 255)
        return Color.argb(0xFF, ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }
}
