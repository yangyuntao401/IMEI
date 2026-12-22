package com.immersion.learn

import android.content.Context
import android.content.SharedPreferences

/**
 * 悬浮窗外观参数（与原型 localStorage appearance 对齐）：
 * 透明度 20~95%，竖屏/横屏分别存储 x/y/width（单位 dp）。
 */
class OverlayAppearancePrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE)

    var opacity: Int
        get() = prefs.getInt(KEY_OPACITY, DEFAULT_OPACITY).coerceIn(MIN_OPACITY, MAX_OPACITY)
        set(value) = prefs.edit().putInt(KEY_OPACITY, value.coerceIn(MIN_OPACITY, MAX_OPACITY)).apply()

    /** 读取对应方向保存的坐标与宽度；任一缺失返回 null 以使用默认布局。 */
    fun loadBox(landscape: Boolean): SavedBox? {
        val prefix = if (landscape) "landscape" else "portrait"
        if (!prefs.contains("${prefix}_width")) return null
        val width = prefs.getFloat("${prefix}_width", -1f)
        val x = prefs.getFloat("${prefix}_x", -1f)
        val y = prefs.getFloat("${prefix}_y", -1f)
        if (width <= 0f || x < 0f || y < 0f) return null
        return SavedBox(x, y, width)
    }

    fun saveBox(landscape: Boolean, xDp: Float, yDp: Float, widthDp: Float) {
        val prefix = if (landscape) "landscape" else "portrait"
        prefs.edit()
            .putFloat("${prefix}_x", xDp)
            .putFloat("${prefix}_y", yDp)
            .putFloat("${prefix}_width", widthDp)
            .apply()
    }

    data class SavedBox(val xDp: Float, val yDp: Float, val widthDp: Float)

    companion object {
        private const val KEY_OPACITY = "overlay_opacity"
        const val DEFAULT_OPACITY = 88
        const val MIN_OPACITY = 20
        const val MAX_OPACITY = 95

        const val DEFAULT_PORTRAIT_WIDTH_DP = 332f
        const val DEFAULT_PORTRAIT_BOTTOM_DP = 24f
        const val DEFAULT_PORTRAIT_X_DP = 22f

        const val DEFAULT_LANDSCAPE_WIDTH_DP = 420f
        const val DEFAULT_LANDSCAPE_BOTTOM_DP = 18f
        const val DEFAULT_LANDSCAPE_X_DP = 160f

        const val MIN_WIDTH_DP = 200f
    }
}