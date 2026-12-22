package com.immersion.learn

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 悬浮窗查词弹窗：白色卡片、单词/音标/词性/中文释义 + ECDICT 元信息 + 收藏按钮。
 * 已收藏态显示绿色禁用按钮「✓ 已在生词本中 / ✓ 已收藏」。
 */
@SuppressLint("ViewConstructor")
class DictionaryPopupView(
    context: Context,
    private val callbacks: Callbacks
) : LinearLayout(context) {

    interface Callbacks {
        fun onClose()
        fun onSave()
    }

    val root: View get() = this

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private val wordText: TextView
    private val phoneticText: TextView
    private val posChip: TextView
    private val meaningText: TextView
    private val saveButton: TextView

    private var saveEnabled = false

    init {
        orientation = VERTICAL
        setPadding(dp(16f), dp(13f), dp(16f), dp(12f))
        background = FloatingOverlayView.rounded(
            Color.WHITE, 16f, context,
            strokeWidthDp = 1f, strokeColor = Color.parseColor("#E2E8F0")
        )
        elevation = dp(10f).toFloat()
        clipToOutline = false

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val wordRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        wordText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            includeFontPadding = false
            maxLines = 1
        }
        wordRow.addView(wordText)

        phoneticText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#4F46E5"))
            includeFontPadding = false
            maxLines = 1
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8f)
            }
            visibility = GONE
        }
        wordRow.addView(phoneticText)

        posChip = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#475569"))
            background = FloatingOverlayView.rounded(Color.parseColor("#F1F5F9"), 5f, context)
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            includeFontPadding = false
            maxLines = 1
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f)
            }
            visibility = GONE
        }
        wordRow.addView(posChip)
        header.addView(wordRow)

        val closeButton = TextView(context).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(4f), dp(2f), dp(2f), dp(4f))
            isClickable = true
            setOnClickListener { callbacks.onClose() }
        }
        header.addView(closeButton)
        addView(header)

        meaningText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#334155"))
            includeFontPadding = false
            setLineSpacing(dp(3f).toFloat(), 1f)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
        }
        addView(meaningText)

        addView(View(context).apply {
            setBackgroundColor(Color.parseColor("#F1F5F9"))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = dp(12f)
                bottomMargin = dp(10f)
            }
        })

        val footer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        footer.addView(TextView(context).apply {
            text = context.getString(R.string.dict_source)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(Color.parseColor("#94A3B8"))
            includeFontPadding = false
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        saveButton = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            includeFontPadding = false
            gravity = Gravity.CENTER
            setPadding(dp(13f), dp(7f), dp(13f), dp(7f))
            isClickable = true
            setOnClickListener {
                if (saveEnabled) callbacks.onSave()
            }
        }
        footer.addView(saveButton)
        addView(footer)
    }

    fun showLoading(word: String) {
        wordText.text = word
        phoneticText.visibility = GONE
        posChip.visibility = GONE
        meaningText.setTextColor(Color.parseColor("#64748B"))
        meaningText.text = context.getString(R.string.dict_searching)
        saveButton.visibility = GONE
        saveEnabled = false
    }

    fun showResult(word: String, data: DictionaryWord?, alreadySaved: Boolean) {
        if (data == null) {
            wordText.text = word
            phoneticText.visibility = GONE
            posChip.visibility = GONE
            meaningText.setTextColor(Color.parseColor("#94A3B8"))
            meaningText.text = context.getString(R.string.dict_not_found)
            saveButton.visibility = GONE
            saveEnabled = false
            return
        }
        wordText.text = data.word
        val ph = data.phonetic.trim()
        if (ph.isEmpty()) {
            phoneticText.visibility = GONE
        } else {
            phoneticText.text = if (ph.startsWith("/")) ph else "/$ph/"
            phoneticText.visibility = VISIBLE
        }
        val pos = data.partOfSpeech.trim()
        if (pos.isEmpty()) {
            posChip.visibility = GONE
        } else {
            posChip.text = pos.take(16)
            posChip.visibility = VISIBLE
        }
        meaningText.setTextColor(Color.parseColor("#334155"))
        meaningText.text = data.definition.trim().ifEmpty { context.getString(R.string.dict_no_definition) }
        saveButton.visibility = VISIBLE
        setSaveState(alreadySaved, alreadySaved)
    }

    fun markSaved() {
        setSaveState(true, false)
    }

    private fun setSaveState(saved: Boolean, existing: Boolean) {
        if (saved) {
            saveEnabled = false
            saveButton.text = context.getString(if (existing) R.string.dict_already_saved else R.string.dict_saved)
            saveButton.setTextColor(Color.parseColor("#047857"))
            saveButton.background = FloatingOverlayView.rounded(Color.parseColor("#D1FAE5"), 12f, context)
        } else {
            saveEnabled = true
            saveButton.text = context.getString(R.string.dict_save)
            saveButton.setTextColor(Color.WHITE)
            saveButton.background = FloatingOverlayView.rounded(Color.parseColor("#4F46E5"), 12f, context)
        }
    }
}