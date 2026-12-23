package com.immersion.learn

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

data class OverlayModelOption(
    val engine: EngineType,
    val ready: Boolean,
    val selected: Boolean
)

data class OverlayUiState(
    val mode: ReadingMode = ReadingMode.INTENSIVE,
    val english: String = "",
    val translation: String? = null,
    val translationLoading: Boolean = false,
    val cueIndex: Int = -1,
    val loadedCueCount: Int = 0,
    val totalCueCount: Int = 0,
    val progress: Float = 0f,
    val showZh: Boolean = true,
    val opacity: Int = 88,
    val offsetMs: Int = 0,
    val engineBadge: String = "ML Kit",
    val savedWords: Set<String> = emptySet(),
    val models: List<OverlayModelOption> = emptyList()
)

/**
 * 1:1 还原 immersionlearn.html 的悬浮窗：
 * 深蓝半透明圆角卡片 + 顶栏拖动 + 引擎徽标/句子计数/译文开关/模式药丸/齿轮设置
 * + 2dp 进度条 + 英文逐词可点击（已收藏绿色底纹+下划线） + 中文译文
 * + 上一句/↻ 重听本句/下一句 + 右下角缩放角标 + 折叠设置面板（透明度、下次分享生效的模型预约）。
 */
@SuppressLint("ViewConstructor")
class FloatingOverlayView(
    context: Context,
    private val callbacks: Callbacks
) : FrameLayout(context) {

    interface Callbacks {
        fun onToggleMode()
        fun onToggleZh()
        fun onPrevious()
        fun onReplay()
        fun onNext()
        fun onEndSession()
        fun onWordClick(word: String)
        fun onSettingsOpened()
        fun onSelectModelNextShare(engine: EngineType)
        fun onOpacityChanged(opacity: Int)
        fun onOffsetChanged(offsetMs: Int)
        fun onDragStart()
        fun onDragMove(dx: Float, dy: Float)
        fun onDragEnd()
        fun onResizeStart()
        fun onResizeMove(dx: Float)
        fun onResizeEnd()
        fun onRequestClamp()
    }

    val root: View get() = this

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private val column: LinearLayout
    private val header: LinearLayout
    private val engineBadge: TextView
    private val counterText: TextView
    private val zhButton: TextView
    private val modeLabel: TextView
    private val settingsButton: TextView
    private val progressView: ProgressBarView
    private val body: LinearLayout
    private val enText: TextView
    private val zhText: TextView
    private val settingsPanel: LinearLayout
    private val opacityValue: TextView
    private val opacityBar: SeekBar
    private val offsetValue: TextView
    private val offsetBar: SeekBar
    private val modelsRow: LinearLayout
    private val resizeHandle: ResizeHandleView

    private var settingsOpen = false
    private var appliedOpacity = -1
    private var appliedOffsetMs = Int.MIN_VALUE
    private var lastEngineBadge: String? = null
    private var lastModeLabel: String? = null
    private var lastEnglish: String? = null
    private var lastSavedWords: Set<String> = emptySet()
    private var lastModelsSignature: String? = null
    private var updatingSeekBar = false

    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var resizeStartRawX = 0f

    init {
        clipToOutline = true
        setWillNotDraw(false)

        column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        addView(column)

        // -------- Header（可拖动区） --------
        header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(6f), dp(8f), dp(6f))
            background = GradientDrawable().apply {
                setColor(Color.argb(15, 255, 255, 255))
            }
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val grip = View(context).apply {
            background = rounded(Color.argb(64, 255, 255, 255), 999f, this@FloatingOverlayView.context)
            layoutParams = LinearLayout.LayoutParams(dp(3f), dp(14f))
        }
        header.addView(grip)

        engineBadge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#C7D2FE"))
            background = rounded(
                Color.argb(64, 79, 70, 229), 5f, context,
                strokeWidthDp = 1f, strokeColor = Color.argb(80, 129, 140, 248)
            )
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6f) }
        }
        header.addView(engineBadge)

        counterText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#CBD5E1"))
            includeFontPadding = false
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6f)
            }
        }
        header.addView(counterText)

        zhButton = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(Color.parseColor("#E2E8F0"))
            background = rounded(Color.argb(26, 255, 255, 255), 999f, context)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            includeFontPadding = false
            isClickable = true
            setOnClickListener { callbacks.onToggleZh() }
        }
        header.addView(zhButton)

        val modePill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.parseColor("#4F46E5"), 999f, context)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            isClickable = true
            setOnClickListener { callbacks.onToggleMode() }
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(5f) }
        }
        val dot = View(context).apply {
            background = rounded(Color.parseColor("#34D399"), 999f, context)
            layoutParams = LinearLayout.LayoutParams(dp(6f), dp(6f)).apply { marginEnd = dp(4f) }
        }
        modeLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            includeFontPadding = false
            text = context.getString(R.string.mode_intensive)
        }
        modePill.addView(dot)
        modePill.addView(modeLabel)
        header.addView(modePill)

        settingsButton = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            background = rounded(Color.argb(26, 255, 255, 255), 999f, context)
            text = "⚙"
            includeFontPadding = false
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(26f), dp(26f)).apply { marginStart = dp(5f) }
            setOnClickListener { toggleSettingsPanel() }
        }
        header.addView(settingsButton)

        val closeButton = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.parseColor("#FECACA"))
            gravity = Gravity.CENTER
            background = rounded(Color.argb(38, 220, 38, 38), 999f, context)
            text = "×"
            contentDescription = context.getString(R.string.end_session)
            includeFontPadding = false
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(26f), dp(26f)).apply { marginStart = dp(5f) }
            setOnClickListener { callbacks.onEndSession() }
        }
        header.addView(closeButton)
        column.addView(header)

        header.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartRawX = ev.rawX
                    dragStartRawY = ev.rawY
                    callbacks.onDragStart()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    callbacks.onDragMove(ev.rawX - dragStartRawX, ev.rawY - dragStartRawY)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    callbacks.onDragEnd()
                    true
                }
                else -> false
            }
        }

        column.addView(View(context).apply {
            setBackgroundColor(Color.argb(26, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 1)
        })

        progressView = ProgressBarView(
            context,
            Color.argb(26, 255, 255, 255),
            Color.parseColor("#818CF8")
        ).apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(2f))
        }
        column.addView(progressView)

        // -------- Body --------
        body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        enText = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            includeFontPadding = false
            setLineSpacing(dp(4f).toFloat(), 1f)
            setShadowLayer(6f, 0f, 2f, Color.argb(200, 0, 0, 0))
            setLinkTextColor(Color.WHITE)
            highlightColor = Color.TRANSPARENT
            textSize = 14f
        }
        body.addView(enText, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        zhText = TextView(context).apply {
            setTextColor(Color.parseColor("#E0E7FF"))
            includeFontPadding = false
            setLineSpacing(dp(3f).toFloat(), 1f)
            setShadowLayer(6f, 0f, 2f, Color.argb(180, 0, 0, 0))
            textSize = 12f
            visibility = GONE
        }
        body.addView(zhText, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
        })
        column.addView(body)

        // -------- Settings panel --------
        settingsPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(10f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 2, 6, 23))
                setStroke(1, Color.argb(26, 255, 255, 255))
            }
            visibility = GONE
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val opacityHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        opacityHeader.addView(TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            text = context.getString(R.string.bg_opacity)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        opacityValue = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#A5B4FC"))
            includeFontPadding = false
        }
        opacityHeader.addView(opacityValue)
        settingsPanel.addView(opacityHeader)

        opacityBar = SeekBar(context).apply {
            max = 75
            progress = 68
            progressTintList = ColorStateList.valueOf(Color.parseColor("#6366F1"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#818CF8"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#334155"))
            splitTrack = false
            setPadding(0, dp(4f), 0, dp(4f))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || updatingSeekBar) return
                    val value = (progress + 20).coerceIn(20, 95)
                    opacityValue.text = "$value%"
                    callbacks.onOpacityChanged(value)
                    applyOpacity(value)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        settingsPanel.addView(opacityBar)

        // Timeline offset below opacity; takes effect immediately.
        val offsetHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
            }
        }
        offsetHeader.addView(TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            text = context.getString(R.string.offset_title)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        offsetValue = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#A5B4FC"))
            includeFontPadding = false
        }
        offsetHeader.addView(offsetValue)
        settingsPanel.addView(offsetHeader)

        offsetBar = SeekBar(context).apply {
            max = 60
            progress = 30
            progressTintList = ColorStateList.valueOf(Color.parseColor("#6366F1"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#818CF8"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#334155"))
            splitTrack = false
            setPadding(0, dp(4f), 0, dp(4f))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || updatingSeekBar) return
                    val value = (progress * 10 - 300).coerceIn(-300, 300)
                    appliedOffsetMs = value
                    offsetValue.text = if (value > 0) "+$value ms" else "$value ms"
                    callbacks.onOffsetChanged(value)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        settingsPanel.addView(offsetBar)

        val offsetLabels = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        for (labelRes in listOf(R.string.offset_earlier, null, R.string.offset_later)) {
            offsetLabels.addView(TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = when (labelRes) {
                    R.string.offset_earlier -> Gravity.START
                    R.string.offset_later -> Gravity.END
                    else -> Gravity.CENTER
                }
                text = labelRes?.let { context.getString(it) } ?: "0ms"
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            })
        }
        settingsPanel.addView(offsetLabels)

        val modelHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
                bottomMargin = dp(6f)
            }
        }
        modelHeader.addView(TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            text = context.getString(R.string.translation_model)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        })
        modelHeader.addView(TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(Color.parseColor("#FCD34D"))
            text = context.getString(R.string.effective_next_share)
        })
        settingsPanel.addView(modelHeader)

        modelsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        settingsPanel.addView(modelsRow)
        column.addView(settingsPanel)

        // -------- Controls --------
        column.addView(View(context).apply {
            setBackgroundColor(Color.argb(26, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 1)
        })
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(6f), dp(24f), dp(6f))
            background = GradientDrawable().apply {
                setColor(Color.argb(77, 0, 0, 0))
            }
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        controls.addView(makeControlButton(context.getString(R.string.prev_sentence), 1f, false) { callbacks.onPrevious() })
        controls.addView(makeControlButton(context.getString(R.string.replay_sentence), 1.15f, true) { callbacks.onReplay() })
        controls.addView(makeControlButton(context.getString(R.string.next_sentence), 1f, false) { callbacks.onNext() })
        column.addView(controls)

        resizeHandle = ResizeHandleView(context)
        addView(resizeHandle, LayoutParams(dp(30f), dp(30f)).apply {
            gravity = Gravity.END or Gravity.BOTTOM
        })
        resizeHandle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resizeStartRawX = ev.rawX
                    callbacks.onResizeStart()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    callbacks.onResizeMove(ev.rawX - resizeStartRawX)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    callbacks.onResizeEnd()
                    true
                }
                else -> false
            }
        }

        applyOpacity(88)
        updateAutoFont(332f)
    }

    private fun makeControlButton(textValue: String, weight: Float, primary: Boolean, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = textValue
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = if (primary) {
                rounded(Color.parseColor("#4F46E5"), 12f, context)
            } else {
                rounded(Color.argb(26, 255, 255, 255), 12f, context)
            }
            setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
            isClickable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, weight).apply {
                marginStart = dp(3f)
                marginEnd = dp(3f)
            }
        }
    }

    private fun toggleSettingsPanel() {
        settingsOpen = !settingsOpen
        settingsPanel.visibility = if (settingsOpen) VISIBLE else GONE
        settingsButton.background = if (settingsOpen) {
            rounded(Color.parseColor("#4F46E5"), 999f, context)
        } else {
            rounded(Color.argb(26, 255, 255, 255), 999f, context)
        }
        settingsButton.setTextColor(if (settingsOpen) Color.WHITE else Color.parseColor("#E2E8F0"))
        if (settingsOpen && callbacks is Callbacks) callbacks.onSettingsOpened()
        callbacks.onRequestClamp()
    }

    fun isSettingsOpen(): Boolean = settingsOpen

    fun closeSettingsPanel() {
        if (!settingsOpen) return
        settingsOpen = false
        settingsPanel.visibility = GONE
        settingsButton.background = rounded(Color.argb(26, 255, 255, 255), 999f, context)
        settingsButton.setTextColor(Color.parseColor("#E2E8F0"))
    }

    // ---------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------

    fun render(state: OverlayUiState) {
        if (engineBadge.text?.toString() != state.engineBadge) engineBadge.text = state.engineBadge
        val total = if (state.loadedCueCount > 0) state.loadedCueCount else state.totalCueCount
        val countStr = if (state.cueIndex >= 0) "${state.cueIndex + 1}/$total" else "0/$total"
        if (counterText.text?.toString() != countStr) counterText.text = countStr

        val modeText = context.getString(state.mode.labelRes)
        if (modeLabel.text?.toString() != modeText) modeLabel.text = modeText
        val zhLabel = context.getString(if (state.showZh) R.string.translation_on else R.string.translation_off)
        if (zhButton.text?.toString() != zhLabel) zhButton.text = zhLabel

        progressView.setFraction(state.progress)
        applyOpacity(state.opacity)
        applyOffset(state.offsetMs)

        if (state.english != lastEnglish || state.savedWords != lastSavedWords) {
            lastEnglish = state.english
            lastSavedWords = state.savedWords
            enText.text = buildEnglishSpannable(state.english, state.savedWords)
            enText.movementMethod = LinkMovementMethod.getInstance()
        }

        val trans = when {
            !state.showZh -> ""
            !state.translation.isNullOrBlank() -> state.translation.trim()
            state.translationLoading -> context.getString(R.string.translating)
            else -> ""
        }
        if (trans.isEmpty()) {
            zhText.visibility = GONE
        } else {
            if (zhText.text?.toString() != trans) zhText.text = trans
            zhText.visibility = VISIBLE
        }

        val sig = state.models.joinToString("|") { "${it.engine.name}:${it.ready}:${it.selected}" }
        if (sig != lastModelsSignature && state.models.isNotEmpty()) {
            lastModelsSignature = sig
            rebuildModels(state.models)
        }
    }

    private fun rebuildModels(models: List<OverlayModelOption>) {
        modelsRow.removeAllViews()
        for (option in models) {
            val label = if (option.ready) option.engine.shortLabel else context.getString(R.string.not_downloaded_suffix, option.engine.shortLabel)
            val tv = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (option.engine == EngineType.ML_KIT) 9.5f else 9f)
                setLineSpacing(0f, 0.95f)
                setTypeface(if (option.selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                setPadding(dp(3f), dp(7f), dp(3f), dp(7f))
                setOnClickListener { callbacks.onSelectModelNextShare(option.engine) }
                when {
                    option.selected -> {
                        background = rounded(
                            Color.parseColor("#4F46E5"), 10f, context,
                            strokeWidthDp = 1f, strokeColor = Color.parseColor("#818CF8")
                        )
                        setTextColor(Color.WHITE)
                        isEnabled = true
                    }
                    option.ready -> {
                        background = rounded(
                            Color.argb(26, 255, 255, 255), 10f, context,
                            strokeWidthDp = 1f, strokeColor = Color.argb(26, 255, 255, 255)
                        )
                        setTextColor(Color.parseColor("#E2E8F0"))
                        isEnabled = true
                    }
                    else -> {
                        background = rounded(
                            Color.argb(12, 255, 255, 255), 10f, context,
                            strokeWidthDp = 1f, strokeColor = Color.argb(12, 255, 255, 255)
                        )
                        setTextColor(Color.parseColor("#64748B"))
                        isEnabled = false
                    }
                }
            }
            modelsRow.addView(tv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2f)
                marginEnd = dp(2f)
            })
        }
    }

    private fun buildEnglishSpannable(text: String, savedWords: Set<String>): CharSequence {
        if (text.isBlank()) return ""
        val spannable = SpannableString(text)
        val regex = Regex("[A-Za-z]+(?:['’][A-Za-z]+)*")
        for (match in regex.findAll(text)) {
            val raw = match.value
            val clean = raw.lowercase(Locale.US).replace('’', '\'')
            val saved = savedWords.contains(clean)
            spannable.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) {
                    callbacks.onWordClick(raw)
                }

                override fun updateDrawState(ds: TextPaint) {
                    ds.color = Color.WHITE
                    ds.bgColor = if (saved) Color.argb(0x3D, 16, 185, 129) else 0
                    ds.isUnderlineText = saved
                }
            }, match.range.first, match.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return spannable
    }

    fun updateAutoFont(widthDp: Float) {
        val enSp = (widthDp / 23.5f).coerceIn(11f, 20f)
        val zhSp = (enSp - 2f).coerceIn(10f, 18f)
        if (enText.textSize != spToPx(enSp)) {
            enText.setTextSize(TypedValue.COMPLEX_UNIT_SP, enSp)
        }
        if (zhText.textSize != spToPx(zhSp)) {
            zhText.setTextSize(TypedValue.COMPLEX_UNIT_SP, zhSp)
        }
    }

    private fun spToPx(sp: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics
    )

    fun applyOpacity(opacity: Int) {
        val value = opacity.coerceIn(20, 95)
        if (value == appliedOpacity) return
        appliedOpacity = value
        val alpha = ((value / 100f * 255f) + 0.5f).toInt()
        background = rounded(
            Color.argb(alpha, 15, 23, 42), 20f, context,
            strokeWidthDp = 1f, strokeColor = Color.argb(90, 129, 140, 248)
        )
        opacityValue.text = "$value%"
        val target = value - 20
        if (opacityBar.progress != target) {
            updatingSeekBar = true
            opacityBar.progress = target
            updatingSeekBar = false
        }
    }

    fun applyOffset(offsetMs: Int) {
        val value = offsetMs.coerceIn(-300, 300)
        if (value == appliedOffsetMs) return
        appliedOffsetMs = value
        offsetValue.text = if (value > 0) "+$value ms" else "$value ms"
        val target = (value + 300) / 10
        if (offsetBar.progress != target) {
            updatingSeekBar = true
            offsetBar.progress = target
            updatingSeekBar = false
        }
    }

    // ---------------------------------------------------------------------
    // Resize corner bracket
    // ---------------------------------------------------------------------

    private inner class ResizeHandleView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 199, 210, 254)
            style = Paint.Style.STROKE
            strokeWidth = dp(1.8f).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val right = width - dp(6f).toFloat()
            val bottom = height - dp(6f).toFloat()
            val size = dp(7f).toFloat()
            canvas.drawLine(right - size, bottom, right, bottom, paint)
            canvas.drawLine(right, bottom - size, right, bottom, paint)
        }
    }

    companion object {
        fun rounded(
            color: Int,
            radiusDp: Float,
            context: Context,
            strokeWidthDp: Float = 0f,
            strokeColor: Int = 0
        ): GradientDrawable {
            val density = context.resources.displayMetrics.density
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(color)
                cornerRadius = radiusDp * density
                if (strokeWidthDp > 0f) {
                    setStroke((strokeWidthDp * density + 0.5f).toInt(), strokeColor)
                }
            }
        }
    }
}