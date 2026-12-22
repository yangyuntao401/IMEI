package com.immersion.learn

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** 极简圆角进度条（悬浮窗顶部 2dp 进度条 + 解析微胶囊进度条共用）。 */
class ProgressBarView(
    context: Context,
    private val bgColor: Int,
    private val fillColor: Int
) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var fraction: Float = 0f

    fun setFraction(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (clamped != fraction) {
            fraction = clamped
            invalidate()
        }
    }

    fun setFillColor(color: Int) {
        if (fillColor != color) {
            paint.color = color
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = h / 2f
        rect.set(0f, 0f, w, h)
        paint.color = bgColor
        canvas.drawRoundRect(rect, r, r, paint)
        val fw = w * fraction
        if (fw > 0f) {
            rect.set(0f, 0f, fw.coerceAtLeast(h), h)
            paint.color = fillColor
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}