package com.immersion.learn

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * 中段分享 / 开头分享的底部解析微胶囊：
 * 深色半透明圆角药丸 + 旋转指示器 + 主文案 + 细进度条。
 * 文案示例：「定位 00:12 · 优先加载当前句…」「流式解析前 2 句…」「已就绪 2/6 句 · 正在同步进度」。
 */
@SuppressLint("ViewConstructor")
class ParsingCapsuleView(context: Context) : LinearLayout(context) {

    val root: View get() = this

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private val textView: TextView
    private val progressBar: ProgressBarView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.argb(238, 15, 23, 42))
            cornerRadius = dp(999f).toFloat()
            setStroke(dp(1f), Color.argb(110, 129, 140, 248))
        }
        elevation = dp(8f).toFloat()

        val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#818CF8"))
            layoutParams = LayoutParams(dp(14f), dp(14f))
        }
        addView(spinner)

        val content = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(9f)
            }
        }
        textView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            includeFontPadding = false
            maxLines = 1
        }
        content.addView(textView)

        progressBar = ProgressBarView(
            context,
            Color.argb(38, 255, 255, 255),
            Color.parseColor("#818CF8")
        ).apply {
            layoutParams = LayoutParams(dp(96f), dp(4f)).apply {
                topMargin = dp(3f)
            }
        }
        content.addView(progressBar)
        addView(content)
    }

    fun setText(text: String) {
        if (textView.text?.toString() != text) textView.text = text
    }

    fun setProgress(fraction: Float) {
        progressBar.setFraction(fraction)
    }
}