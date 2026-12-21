package com.immersion.learn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.ViewGroup
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

data class FloatingState(
    val running: Boolean = false,
    val expanded: Boolean = false,
    val learning: Boolean = false,
    val capturing: Boolean = false,
    val bilingual: Boolean = false,
    val autoPause: Boolean = false,
    val youtubeCaptions: Boolean = false,
    val status: String? = null,
    val error: String? = null
)

object FloatingSession {
    private val mutable = MutableStateFlow(FloatingState())
    val state = mutable.asStateFlow()
    internal fun update(change: (FloatingState) -> FloatingState) = mutable.update(change)
    internal fun reset(error: String? = null) { mutable.value = FloatingState(error = error) }
}

data class FloatingCaption(val english: String = "", val chinese: String = "", val preparing: Boolean = false,
    val message: String? = null, val provisional: Boolean = false)

/** Caption producers can publish here while a user-started learning session is active. */
object FloatingCaptions {
    private val mutable = MutableStateFlow(FloatingCaption())
    val state = mutable.asStateFlow()
    fun publish(caption: FloatingCaption) {
        if (mutable.value == caption) return
        CaptionTrace.event("display.publish", "english" to caption.english, "chinese" to caption.chinese,
            "preparing" to caption.preparing, "message" to caption.message, "provisional" to caption.provisional)
        mutable.value = caption
    }
    fun clear() { publish(FloatingCaption()) }
}

class FloatingStudyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windows: WindowManager
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var englishView: TextView? = null
    private var chineseView: TextView? = null
    private var ballX = 0
    private var ballY = 0
    private var rendered: FloatingState? = null
    private var lastRenderedCaption: String? = null
    private var lookupWord: String? = null
    private var lookupSentence = ""
    private var lookupEntry: DictionaryWord? = null
    private var lookupStatus = ""
    private var lookupJob: Job? = null
    private var heldNative: String? = null
    private val prefs by lazy { getSharedPreferences("floating", MODE_PRIVATE) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windows = getSystemService(WindowManager::class.java)
        scope.launch {
            FloatingSession.state.collect { state ->
                if (state.running && root != null) {
                    if (rendered?.copy(error = null) != state.copy(error = null)) render(state)
                    rendered = state
                }
            }
        }
        scope.launch {
            FloatingCaptions.state.collect { renderCaption() }
        }
        scope.launch(Dispatchers.IO) {
            val translator = Translation.getClient(TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.CHINESE).build())
            var ready = false
            val cache = linkedMapOf<String, String>()
            try {
                combine(FloatingSession.state.map { it.youtubeCaptions to it.bilingual }.distinctUntilChanged(),
                    YouTubeCaptions.state) { mode, text -> Triple(mode.first, mode.second, text) }
                    .collectLatest { (native, bilingual, text) ->
                        if (!native || text.isNullOrBlank()) return@collectLatest
                        val displayText = withContext(Dispatchers.Main.immediate) {
                            if (FloatingSession.state.value.youtubeCaptions) {
                                val pausedCaption = MediaBridge.onNativeCaption(text)
                                if (pausedCaption != null) heldNative = pausedCaption
                                val shown = heldNative ?: text
                                FloatingCaptions.publish(FloatingCaption(english = shown, preparing = bilingual))
                                shown
                            } else null
                        } ?: return@collectLatest
                        if (!bilingual) return@collectLatest
                        try {
                            if (!ready) {
                                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                                ready = true
                            }
                            val chinese = cache[displayText] ?: translator.translate(displayText).await().also {
                                if (cache.size >= 128) cache.clear()
                                cache[displayText] = it
                            }
                            withContext(Dispatchers.Main.immediate) {
                                if (FloatingSession.state.value.youtubeCaptions && YouTubeCaptions.state.value == text)
                                    FloatingCaptions.publish(FloatingCaption(displayText, chinese))
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) {
                            withContext(Dispatchers.Main.immediate) {
                                FloatingCaptions.publish(FloatingCaption(english = displayText, message = null))
                            }
                        }
                    }
            } finally { translator.close() }
        }
        scope.launch {
            MediaBridge.state.collect {
                if (it.playing || !FloatingSession.state.value.youtubeCaptions) heldNative = null
                if (FloatingSession.state.value.expanded) render(FloatingSession.state.value)
            }
        }
        scope.launch {
            while (isActive) {
                if (FloatingSession.state.value.running && StudyMediaListener.enabled(this@FloatingStudyService)) {
                    MediaBridge.refreshSessions(this@FloatingStudyService)
                }
                delay(1000)
            }
        }
        scope.launch {
            var mediaPermission = StudyMediaListener.enabled(this@FloatingStudyService)
            while (isActive) {
                delay(2000)
                if (!Settings.canDrawOverlays(this@FloatingStudyService)) {
                    FloatingSession.reset("悬浮窗权限已关闭")
                    stopSelf()
                }
                val enabled = StudyMediaListener.enabled(this@FloatingStudyService)
                if (enabled != mediaPermission) {
                    mediaPermission = enabled
                    if (FloatingSession.state.value.expanded) render(FloatingSession.state.value)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            FloatingSession.reset("请先授予悬浮窗权限")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification())
            if (root == null) {
                ballX = prefs.getInt("x", screenWidth() - dp(56))
                ballY = prefs.getInt("y", screenHeight() / 3)
                val view = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val layout = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = ballX.coerceIn(0, (screenWidth() - dp(56)).coerceAtLeast(0))
                    y = ballY.coerceIn(0, (screenHeight() - dp(56)).coerceAtLeast(0))
                }
                root = view
                params = layout
                render(FloatingState(running = true))
                windows.addView(view, layout)
                val auto = prefs.getBoolean("autoPause", false)
                MediaBridge.setAutoPause(auto)
                FloatingSession.update { FloatingState(running = true, autoPause = auto, bilingual = auto) }
            }
        } catch (e: Exception) {
            FloatingSession.reset("悬浮窗启动失败，请检查权限")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "悬浮学习", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, FloatingStudyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("英语精听悬浮窗")
            .setContentText("悬浮窗运行中，可随时停止")
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build()).build()
    }

    private fun render(state: FloatingState) {
        val view = root ?: return
        val layout = params ?: return
        view.removeAllViews()
        englishView = null
        chineseView = null
        if (!state.expanded) {
            layout.width = WindowManager.LayoutParams.WRAP_CONTENT
            view.background = background(0xff087f70.toInt(), 28)
            val ball = label("听", 22, Color.WHITE).apply {
                gravity = Gravity.CENTER
                contentDescription = "英语精听悬浮球"
            }
            view.addView(ball, dp(56), dp(56))
            layout.x = ballX
            layout.y = ballY
            drag(ball, true)
            ball.setOnClickListener { FloatingSession.update { it.copy(expanded = true) } }
        } else {
            view.background = background(0xff173b34.toInt(), 16)
            view.setPadding(dp(12), dp(8), dp(12), dp(10))
            val panelWidth = minOf(dp(300), (screenWidth() - dp(16)).coerceAtLeast(dp(160)))
            layout.width = panelWidth
            val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val title = label("英语精听", 16, Color.WHITE).apply { setTypeface(typeface, Typeface.BOLD) }
            header.addView(title, LinearLayout.LayoutParams(0, dp(40), 1f))
            header.setOnTouchListener(dragListener(false))
            val collapse = label("收起", 14, 0xff8ad7c3.toInt()).apply {
                gravity = Gravity.CENTER
                setOnClickListener { FloatingSession.update { it.copy(expanded = false) } }
            }
            header.addView(collapse, dp(52), dp(40))
            header.addView(label("×", 22, 0xff8ad7c3.toInt()).apply {
                gravity = Gravity.CENTER
                contentDescription = "关闭悬浮窗"
                setOnClickListener { stopSelf() }
            }, dp(36), dp(40))
            view.addView(header, LinearLayout.LayoutParams(-1, -2))
            englishView = label("", 17, Color.WHITE).apply { setPadding(0, dp(5), 0, dp(3)) }
            chineseView = label("", 15, 0xffb9d3cb.toInt())
            view.addView(englishView, LinearLayout.LayoutParams(-1, -2))
            view.addView(chineseView, LinearLayout.LayoutParams(-1, -2))
            val learn = action(if (state.learning) "停止学习" else "开始学习") {
                if (state.learning) {
                    PlaybackCaptureService.stop(this)
                    YouTubeCaptions.update(null)
                    FloatingCaptions.clear()
                    FloatingSession.update { it.copy(learning = false, capturing = false, youtubeCaptions = false, status = null) }
                } else {
                    FloatingSession.update { it.copy(learning = true, status = "等待系统授权") }
                    try {
                        startActivity(Intent(this, CapturePermissionActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
                    } catch (_: Exception) {
                        FloatingSession.update { it.copy(learning = false, status = "无法打开授权页面，请从主界面重试") }
                    }
                }
            }
            if (!state.learning || state.youtubeCaptions) {
                view.addView(action(if (state.youtubeCaptions) "来源 · YouTube 字幕" else "使用 YouTube 原生字幕") {
                    if (!YouTubeCaptionAccessibility.enabled(this)) {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    } else {
                        YouTubeCaptions.update(null)
                        MediaBridge.beginNativeCaptions()
                        FloatingSession.update { it.copy(learning = true, youtubeCaptions = true,
                            status = "等待 YouTube 显示字幕") }
                        YouTubeCaptionAccessibility.refreshCurrent()
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
            val media = MediaBridge.state.value
            if (!StudyMediaListener.enabled(this)) {
                view.addView(action("授权媒体控制") {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            } else {
                val mediaTitle = label(if (media.available) media.title else "等待媒体播放器", 13, 0xffb9d3cb.toInt())
                mediaTitle.maxLines = 1
                mediaTitle.ellipsize = android.text.TextUtils.TruncateAt.END
                view.addView(mediaTitle, LinearLayout.LayoutParams(-1, -2))
                val transport = LinearLayout(this).apply { gravity = Gravity.CENTER }
                fun control(icon: String, description: String, enabled: Boolean, click: () -> Unit) {
                    val button = action(icon, click).apply {
                        textSize = 21f
                        contentDescription = description
                        isEnabled = enabled
                        alpha = if (enabled) 1f else .35f
                    }
                    transport.addView(button, LinearLayout.LayoutParams(0, dp(44), 1f))
                }
                fun navigate(direction: Int) {
                    if (!MediaBridge.navigate(direction)) {
                        lookupStatus = "暂无可跳转的句子"
                        FloatingCaptions.publish(FloatingCaption(message = lookupStatus))
                    }
                }
                control("⏮", "上一句", media.canSeek) { navigate(-1) }
                control("↺", "重听", media.canSeek) { navigate(0) }
                control(if (media.playing) "Ⅱ" else "▶", if (media.playing) "暂停" else "继续播放",
                    media.available && media.canPlay) { MediaBridge.toggle() }
                control("⏭", "下一句", media.canSeek) { navigate(1) }
                view.addView(transport, LinearLayout.LayoutParams(-1, -2))
                if (state.autoPause && (!media.available || !media.canPlay)) {
                    view.addView(label("逐句暂停需要可控制的媒体会话，请先播放视频并确认媒体控制已授权。",
                        13, 0xffffcc80.toInt()), LinearLayout.LayoutParams(-1, -2))
                }
            }
            val footer = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            footer.addView(learn, LinearLayout.LayoutParams(0, -2, 1f))
            footer.addView(action(if (state.autoPause) "✓ 逐句精听" else "逐句精听：关") {
                    val enabled = !FloatingSession.state.value.autoPause
                    prefs.edit().putBoolean("autoPause", enabled).apply()
                    MediaBridge.setAutoPause(enabled)
                    FloatingSession.update { it.copy(autoPause = enabled, bilingual = enabled) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            view.addView(footer, LinearLayout.LayoutParams(-1, -2))
            lookupWord?.let { renderLookup(view, it) }
            layout.x = ballX.coerceAtMost((screenWidth() - panelWidth).coerceAtLeast(0)).coerceAtLeast(0)
            layout.y = ballY
            view.minimumWidth = panelWidth
            renderCaption()
        }
        if (!state.expanded) {
            view.setPadding(0, 0, 0, 0)
            view.minimumWidth = 0
        }
        view.post { clampAndUpdate() }
    }

    private fun renderCaption() {
        val state = FloatingSession.state.value
        val caption = FloatingCaptions.state.value
        val english = when {
            !state.learning -> "点击开始学习"
            caption.message != null -> caption.message
            caption.preparing -> caption.english.ifBlank { "正在生成字幕…" }
            caption.english.isBlank() && state.status != null -> state.status
            caption.english.isBlank() -> "等待音频接入"
            else -> caption.english
        }
        englishView?.apply {
            val textValue = english.orEmpty()
            if (state.learning && caption.english.isNotBlank() && caption.message == null) {
                val spans = SpannableString(textValue)
                Regex("[A-Za-z]+(?:['’][A-Za-z]+)?").findAll(textValue).forEach { match ->
                    spans.setSpan(object : ClickableSpan() {
                        override fun onClick(widget: View) { openLookup(match.value, textValue) }
                        override fun updateDrawState(ds: android.text.TextPaint) {
                            ds.color = Color.WHITE
                            ds.isUnderlineText = false
                        }
                    }, match.range.first, match.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                text = spans
                movementMethod = LinkMovementMethod.getInstance()
                highlightColor = Color.TRANSPARENT
            } else {
                movementMethod = null
                text = textValue
            }
        }
        chineseView?.apply {
            text = when {
                caption.preparing -> "中文生成中…"
                caption.provisional -> "${caption.chinese} …"
                else -> caption.chinese
            }
            visibility = if (state.learning && state.bilingual && (caption.chinese.isNotBlank() ||
                (caption.preparing && caption.english.isNotBlank()))) View.VISIBLE else View.GONE
        }
        if (englishView != null) {
            val key = "${englishView?.text}|${chineseView?.text}|${chineseView?.visibility}"
            if (key != lastRenderedCaption) {
                lastRenderedCaption = key
                CaptionTrace.event("overlay.render", "english" to englishView?.text?.toString(),
                    "chinese" to chineseView?.text?.toString(), "chinese_visibility" to chineseView?.visibility,
                    "provisional" to caption.provisional)
            }
        }
    }

    private fun openLookup(word: String, sentence: String) {
        lookupJob?.cancel()
        lookupWord = word
        lookupSentence = sentence
        lookupEntry = null
        lookupStatus = "正在查词…"
        render(FloatingSession.state.value)
        lookupJob = scope.launch {
            try {
                val entry = LocalDictionary(this@FloatingStudyService).lookup(word)
                lookupEntry = entry
                val saved = entry != null && StudyDatabase.get(this@FloatingStudyService)
                    .studyDao().findWord(entry.word) != null
                lookupStatus = if (saved) "已收藏" else if (entry == null) "本地词典未收录" else ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { lookupStatus = "查词失败" }
            if (FloatingSession.state.value.expanded) render(FloatingSession.state.value)
        }
    }

    private fun renderLookup(view: LinearLayout, word: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = background(0xff244c43.toInt(), 10)
        }
        box.addView(label(word, 18, Color.WHITE))
        lookupEntry?.let { entry ->
            val details = listOf(entry.word, entry.phonetic, entry.partOfSpeech, entry.definition)
                .filter { it.isNotBlank() }.joinToString("  ")
            box.addView(label(details, 14, 0xffd4e5de.toInt()).apply { maxLines = 5 })
        }
        if (lookupStatus.isNotBlank()) box.addView(label(lookupStatus, 13, 0xff8ad7c3.toInt()))
        val row = LinearLayout(this)
        row.addView(action(if (lookupStatus == "已收藏") "已收藏" else "收藏生词") {
            val entry = lookupEntry ?: return@action
            val sentence = lookupSentence
            scope.launch {
                try {
                    val now = System.currentTimeMillis()
                    StudyDatabase.get(this@FloatingStudyService).studyDao().insertWord(
                        VocabularyEntry(entry.word, entry.phonetic, entry.partOfSpeech, entry.definition,
                            sentence, "", sentence, now))
                    if (lookupWord == word) lookupStatus = "已收藏"
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { lookupStatus = "收藏失败" }
                if (FloatingSession.state.value.expanded) render(FloatingSession.state.value)
            }
        })
        row.addView(action("收起查词") {
            lookupJob?.cancel()
            lookupWord = null
            render(FloatingSession.state.value)
        })
        box.addView(row)
        view.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    private fun action(text: String, click: () -> Unit) = label(text, 14, 0xff8ad7c3.toInt()).apply {
        gravity = Gravity.CENTER
        setPadding(dp(8), 0, dp(8), 0)
        minHeight = dp(44)
        setOnClickListener { click() }
    }

    private fun drag(view: View, isBall: Boolean) { view.setOnTouchListener(dragListener(isBall)) }
    private fun dragListener(isBall: Boolean): View.OnTouchListener {
        var downX = 0f
        var downY = 0f
        var originX = 0
        var originY = 0
        var moved = false
        return View.OnTouchListener { view, event ->
            val layout = params ?: return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    originX = layout.x
                    originY = layout.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(6)) moved = true
                    if (moved) {
                        layout.x = originX + dx.toInt()
                        layout.y = originY + dy.toInt()
                        clampAndUpdate()
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        ballX = layout.x
                        ballY = layout.y
                        prefs.edit().putInt("x", ballX).putInt("y", ballY).apply()
                    } else if (isBall && event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun clampAndUpdate() {
        val view = root ?: return
        val layout = params ?: return
        layout.x = layout.x.coerceIn(0, (screenWidth() - view.width).coerceAtLeast(0))
        layout.y = layout.y.coerceIn(0, (screenHeight() - view.height).coerceAtLeast(0))
        if (view.isAttachedToWindow) runCatching { windows.updateViewLayout(view, layout) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        root?.post { clampAndUpdate() }
    }

    override fun onDestroy() {
        PlaybackCaptureService.stop(this)
        scope.cancel()
        root?.let { if (it.isAttachedToWindow) runCatching { windows.removeView(it) } }
        root = null
        FloatingCaptions.clear()
        if (FloatingSession.state.value.error == null) FloatingSession.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun label(value: String, size: Int, color: Int) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
    }
    private fun background(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private fun screenWidth() = resources.displayMetrics.widthPixels
    private fun screenHeight() = resources.displayMetrics.heightPixels

    companion object {
        private const val CHANNEL = "floating_study"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "com.immersion.learn.STOP_FLOATING"
        fun start(context: Context) {
            context.startForegroundService(Intent(context, FloatingStudyService::class.java))
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingStudyService::class.java))
        }
    }
}
