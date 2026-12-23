package com.immersion.learn

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.immersion.learn.StudyLanguage
import com.immersion.learn.data.DictionaryPack
import com.immersion.learn.data.LocalDictionary
import com.immersion.learn.data.StudyDatabase
import com.immersion.learn.data.VocabularyEntry
import com.immersion.learn.download.ModelCatalog
import com.immersion.learn.translation.TranslationManager
import com.immersion.learn.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 悬浮字幕精读服务（对齐 immersionlearn.html 的完整交互闭环）：
 * - 分享进入：定位锚点 → 中段分享先暂停并显示「定位 mm:ss · 优先加载当前句…」微胶囊
 * - 解析字幕：锚点句与下一句优先翻译，就绪后隐藏微胶囊、恢复播放/按模式展示悬浮窗
 * - 悬浮窗：双模式、拖动/缩放、竖横屏独立位置记忆、透明度、预约模型下次分享生效、逐词查词与收藏
 * - 会话退出：播放器丢失/STOPPED/NONE/换视频时立即销毁悬浮窗并释放模型
 */
class OverlayCaptionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var prefs: AppPreferences
    private lateinit var appearancePrefs: OverlayAppearancePrefs
    private lateinit var dictionary: LocalDictionary
    private lateinit var database: StudyDatabase
    private lateinit var windowManager: WindowManager

    private var manager: TranslationManager? = null
    private var bridge: MediaBridge? = null
    private var probe: MediaSessionTracker? = null
    private var probeController: MediaController? = null

    private var sessionJob: Job? = null
    private var bridgeCollectJob: Job? = null
    private var cacheCollectJob: Job? = null
    private var vocabCollectJob: Job? = null
    private var translationJob: Job? = null
    private var lookupJob: Job? = null
    private var segmentationJob: Job? = null

    /** Incremented per session; stale segmentation results are discarded. */
    private var sessionToken: Int = 0

    private var track: SubtitleTrack? = null
    private var activeEngine: EngineType = EngineType.ML_KIT
    private var currentCueIndex: Int = -1
    private var currentTranslation: String? = null
    private var translationLoading: Boolean = false
    private var loadedCueCount: Int = 0
    private var lastBridgeState: MediaBridgeState = MediaBridgeState()
    private var showZh: Boolean = true
    private var savedWords: Set<String> = emptySet()
    private var overlayModels: List<OverlayModelOption> = emptyList()

    // 中段分享锚点
    private var anchorKnown: Boolean = false
    private var anchorMs: Long = 0L
    private var pausedForMidShare: Boolean = false

    // 悬浮窗窗口
    private var overlayView: FloatingOverlayView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayAttached: Boolean = false
    private var orientationLandscape: Boolean = false
    private var currentWidthDp: Float = 332f
    private var dragStartX: Int = 0
    private var dragStartY: Int = 0
    private var resizeStartWidthPx: Int = 0

    // 微胶囊
    private var capsuleView: ParsingCapsuleView? = null
    private var capsuleParams: WindowManager.LayoutParams? = null
    private var capsuleAttached: Boolean = false

    // 查词弹窗
    private var dictView: DictionaryPopupView? = null
    private var dictParams: WindowManager.LayoutParams? = null
    private var dictAttached: Boolean = false
    private var lookupWord: String? = null
    private var lookupData: DictionaryWord? = null
    private var lookupSaved: Boolean = false

    private var foregroundStarted: Boolean = false
    private var listenerRegistered: Boolean = false

    private data class ScreenArea(
        val width: Int,
        val height: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    private val prefChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                AppPreferences.KEY_MODE -> {
                    val mode = prefs.mode
                    bridge?.setMode(mode)
                    lastBridgeState = lastBridgeState.copy(mode = mode)
                    renderOverlay()
                }
                AppPreferences.KEY_OFFSET_MS -> {
                    bridge?.setOffsetMs(prefs.offsetMs)
                    renderOverlay()
                }
                AppPreferences.KEY_ACTIVE_ENGINE -> onActiveEngineChangedFromPrefs()
                AppPreferences.KEY_PENDING_ENGINE -> {
                    refreshOverlayModels()
                    renderOverlay()
                }
            }
        }

    private val configurationCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            handleOrientationMaybeChanged()
        }

        override fun onLowMemory() {}
    }

    private val anchorListener = object : MediaSessionTracker.Listener {
        override fun onControllerAttached(controller: MediaController) {
            probeController = controller
        }

        override fun onControllerStateChanged(controller: MediaController, state: PlaybackState) {
            if (probeController == null) probeController = controller
            if (anchorKnown) return
            val st = state.state
            if (st != PlaybackState.STATE_PLAYING &&
                st != PlaybackState.STATE_PAUSED &&
                st != PlaybackState.STATE_BUFFERING
            ) return
            val pos = MediaBridge.getRealTimePositionMs(state).coerceAtLeast(0L)
            anchorMs = pos
            anchorKnown = true
            if (anchorMs > MID_ANCHOR_THRESHOLD_MS) {
                updateCapsule(getString(R.string.capsule_locating_priority, formatMmSs(anchorMs)), 0.28f)
                if (st == PlaybackState.STATE_PLAYING) {
                    controller.transportControls.pause()
                    pausedForMidShare = true
                }
            } else {
                updateCapsule(getString(R.string.capsule_streaming_first), 0.28f)
            }
        }

        override fun onControllerMetadataChanged(
            controller: MediaController,
            metadata: MediaMetadata?
        ) {
            if (probeController == null) probeController = controller
        }

        override fun onControllerLost() {
            probeController = null
        }
    }

    // ---------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        prefs = AppPreferences(this)
        appearancePrefs = OverlayAppearancePrefs(this)
        dictionary = LocalDictionary(this)
        database = StudyDatabase.get(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        application.registerComponentCallbacks(configurationCallbacks)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SESSION -> {
                teardownSession()
                stopForegroundNow()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_BEGIN -> {
                val videoId = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty()
                if (videoId.isBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                ensureForeground()
                beginSession(videoId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        application.unregisterComponentCallbacks(configurationCallbacks)
        teardownSession()
        stopForegroundNow()
        scope.cancel()
        super.onDestroy()
    }

    private fun stopForegroundNow() {
        if (!foregroundStarted) return
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
    }

    private fun ensureForeground() {
        if (foregroundStarted) return
        val notification = buildNotification(getString(R.string.notif_ready))
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        foregroundStarted = true
    }

    private fun updateNotification(text: String) {
        if (!foregroundStarted) return
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, OverlayCaptionService::class.java).apply {
            action = ACTION_STOP_SESSION
        }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, App.CHANNEL_OVERLAY)
            .setSmallIcon(R.drawable.ic_stat_caption)
            .setContentTitle("IMEI")
            .setContentText(text)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.end_session), stopPi)
            .build()
    }

    // ---------------------------------------------------------------------
    // Session begin / teardown
    // ---------------------------------------------------------------------

    private fun beginSession(videoId: String) {
        teardownSession()
        sessionToken++
        prefs.promotePendingEngine()
        activeEngine = prefs.activeEngine
        val tm = TranslationManager(this, prefs)
        manager = tm
        activeEngine = tm.activeEngine()

        prefs.registerListener(prefChangeListener)
        listenerRegistered = true

        observeVocabulary()
        observeTranslationCache()
        refreshOverlayModels()

        updateNotification(getString(R.string.notif_parsing_subtitles))
        ensureCapsuleAttached()
        updateCapsule(getString(R.string.capsule_locating_video), 0.12f)

        // 先挂一个轻量 MediaSession 探针，中段分享立即读锚点并暂停视频，避免解析期间错过句子。
        val tracker = MediaSessionTracker(this, anchorListener)
        probe = tracker
        tracker.start()

        sessionJob = scope.launch {
            try {
                val extracted = YouTubeSubtitleExtractor.extract(this@OverlayCaptionService, videoId, prefs.sourceLanguage)
                track = extracted
                val cues = extracted.cues
                if (cues.isEmpty()) throw IllegalStateException(getString(R.string.error_no_usable_subtitles))
                val idx = resolveAnchorIndex(cues)
                val anchorNext = (idx + 1).coerceAtMost(cues.lastIndex)
                currentCueIndex = idx
                loadedCueCount = 0
                updateCapsule(
                    if (anchorKnown && anchorMs > MID_ANCHOR_THRESHOLD_MS) {
                        getString(R.string.capsule_locating_translate, formatMmSs(anchorMs))
                    } else {
                        getString(R.string.capsule_streaming_first)
                    },
                    0.55f
                )
                updateNotification(getString(R.string.notif_parsed_translating))

                val m = manager ?: return@launch
                m.startPrefetch(activeEngine, cues, idx)
                coroutineScope {
                    val first = async {
                        runCatching { m.awaitAt(activeEngine, cues, idx, FIRST_BATCH_WAIT_MS) }
                    }
                    val second = async {
                        runCatching { m.awaitAt(activeEngine, cues, anchorNext, FIRST_BATCH_WAIT_MS) }
                    }
                    first.await()
                    second.await()
                }
                if (track !== extracted) return@launch
                val cached = m.cachedCount(activeEngine, cues)
                loadedCueCount = cached
                updateCapsule(
                    if (anchorKnown && anchorMs > MID_ANCHOR_THRESHOLD_MS) {
                        getString(R.string.status_ready_syncing, cached.coerceAtLeast(1), cues.size)
                    } else {
                        getString(R.string.status_preloaded, cached.coerceAtLeast(1))
                    },
                    0.94f
                )
                delay(220)
                if (track !== extracted) return@launch
                hideCapsule()
                runCatching { tracker.stop() }
                probe = null
                probeController = null
                setupBridge(extracted, idx)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                hideCapsule()
                runCatching { tracker.stop() }
                if (probe === tracker) probe = null
                Toast.makeText(
                    applicationContext,
                    getString(R.string.error_subtitle_parse_failed, t.message ?: getString(R.string.unknown_error)),
                    Toast.LENGTH_LONG
                ).show()
                teardownSession()
                stopSelf()
            }
        }
    }

    private fun resolveAnchorIndex(cues: List<SubtitleCue>): Int {
        if (cues.isEmpty()) return 0
        if (anchorKnown && anchorMs > 0L) {
            val exact = cues.indexOfFirst { anchorMs >= it.startMs && anchorMs < it.endMs }
            if (exact >= 0) return exact
        }
        return 0
    }

    private fun setupBridge(extracted: SubtitleTrack, anchorIdx: Int) {
        if (track !== extracted) return
        val t = extracted
        currentCueIndex = anchorIdx
        val m = manager
        currentTranslation = m?.cachedAt(activeEngine, t.cues, anchorIdx)
        translationLoading = currentTranslation == null
        loadedCueCount = m?.cachedCount(activeEngine, t.cues) ?: 0
        refreshOverlayModels()

        val b = MediaBridge(
            context = this,
            cues = t.cues,
            title = t.title,
            videoId = t.videoId,
            initialMode = prefs.mode,
            initialOffsetMs = prefs.offsetMs,
            listener = object : MediaBridge.Listener {
                override fun onSessionEnded(reason: String) {
                    handleSessionEnded(reason)
                }
            }
        )
        bridge = b
        lastBridgeState = MediaBridgeState(mode = prefs.mode, offsetMs = prefs.offsetMs)
        bridgeCollectJob = scope.launch {
            b.state.collect { state ->
                if (bridge === b) onBridgeState(state)
            }
        }
        b.start()
        if (m != null) {
            m.startPrefetch(activeEngine, t.cues, anchorIdx)
            if (currentTranslation == null) requestTranslation(anchorIdx)
        }
        updateNotification(getString(R.string.notif_studying, t.title))
        startSemanticSegmentation(t)
    }

    /**
     * Rule cues are already on screen; Qwen refines sentence boundaries in
     * the background (auto captions only) and the refined cues are swapped
     * in when ready. Delayed briefly so the current sentence translation
     * wins the shared model first.
     */
    private fun startSemanticSegmentation(extracted: SubtitleTrack) {
        if (!extracted.autoGenerated || extracted.fragments.size < 8) return
        if (SemanticSegmenter.availableEngine(this) == null) return
        val token = sessionToken
        segmentationJob?.cancel()
        segmentationJob = scope.launch {
            delay(SEGMENTATION_START_DELAY_MS)
            val refined = try {
                SemanticSegmenter.refine(this@OverlayCaptionService, extracted)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "semantic segmentation failed, keeping rule cues", t)
                null
            } ?: return@launch
            // Discard if the session ended or a new video took over.
            if (token != sessionToken) return@launch
            val current = track ?: return@launch
            if (current.videoId != extracted.videoId) return@launch
            val b = bridge ?: return@launch
            val newTrack = current.copy(cues = refined)
            track = newTrack
            val newIndex = b.updateCues(refined)
            currentCueIndex = newIndex
            Log.i(TAG, "semantic cues applied: ${refined.size} sentences, current index $newIndex")
            val m = manager
            if (m != null && newIndex in refined.indices) {
                val cached = m.cachedAt(activeEngine, refined, newIndex)
                currentTranslation = cached
                translationLoading = cached == null
                loadedCueCount = m.cachedCount(activeEngine, refined)
                m.startPrefetch(activeEngine, refined, newIndex)
                if (cached == null) requestTranslation(newIndex)
            }
            renderOverlay()
        }
    }

    private fun handleSessionEnded(reason: String) {
        Log.d(TAG, "handleSessionEnded: $reason")
        hideCapsule()
        removeOverlay()
        teardownSession()
        stopForegroundNow()
        stopSelf()
    }

    private fun teardownSession() {
        sessionJob?.cancel(); sessionJob = null
        bridgeCollectJob?.cancel(); bridgeCollectJob = null
        cacheCollectJob?.cancel(); cacheCollectJob = null
        vocabCollectJob?.cancel(); vocabCollectJob = null
        translationJob?.cancel(); translationJob = null
        lookupJob?.cancel(); lookupJob = null
        segmentationJob?.cancel(); segmentationJob = null
        sessionToken++

        runCatching { probe?.stop() }; probe = null; probeController = null
        bridge?.stop(); bridge = null

        hideCapsule()
        removeOverlay()

        if (listenerRegistered) {
            prefs.unregisterListener(prefChangeListener)
            listenerRegistered = false
        }
        manager?.release(); manager = null
        // Clear only transient cache/cookies. Vocabulary, preferences,
        // downloaded models and the offline dictionary are kept.
        runCatching { CacheCleaner.clearTransientCache(this) }

        track = null
        currentCueIndex = -1
        currentTranslation = null
        translationLoading = false
        loadedCueCount = 0
        anchorKnown = false
        anchorMs = 0L
        pausedForMidShare = false
        lastBridgeState = MediaBridgeState()
        lookupData = null
        lookupWord = null
        lookupSaved = false
        savedWords = emptySet()
        overlayModels = emptyList()
    }

    // ---------------------------------------------------------------------
    // Observations
    // ---------------------------------------------------------------------

    private fun observeVocabulary() {
        vocabCollectJob = scope.launch {
            database.vocabularyDao().observeAll().collect { entries ->
                savedWords = entries.map { normalizeKey(it.word) }.toSet()
                renderOverlay()
                syncDictSavedState()
            }
        }
    }

    private fun observeTranslationCache() {
        val m = manager ?: return
        cacheCollectJob = scope.launch {
            m.cacheVersion.collect {
                onCacheUpdated()
            }
        }
    }

    private fun onCacheUpdated() {
        val m = manager ?: return
        val t = track ?: return
        val count = m.cachedCount(activeEngine, t.cues)
        if (count != loadedCueCount) {
            loadedCueCount = count
            updateCapsuleProgressIfShown(count, t.cues.size)
            renderOverlay()
        }
        val cached = m.cachedAt(activeEngine, t.cues, currentCueIndex)
        if (cached != null && cached != currentTranslation) {
            currentTranslation = cached
            translationLoading = false
            renderOverlay()
        }
    }

    private fun updateCapsuleProgressIfShown(count: Int, total: Int) {
        if (!capsuleAttached) return
        val shown = count.coerceAtLeast(1)
        val text = if (anchorKnown && anchorMs > MID_ANCHOR_THRESHOLD_MS) {
            getString(R.string.status_ready_syncing, shown, total)
        } else {
            getString(R.string.status_preloaded, shown)
        }
        val progress = (0.55f + 0.35f * (shown.toFloat() / total.coerceAtLeast(1))).coerceAtMost(0.9f)
        updateCapsule(text, progress)
    }

    // ---------------------------------------------------------------------
    // Bridge state & translation
    // ---------------------------------------------------------------------

    private fun onBridgeState(state: MediaBridgeState) {
        lastBridgeState = state
        if (state.cueIndex >= 0 && state.cueIndex != currentCueIndex) {
            handleCueChanged(state.cueIndex)
        }
        if (state.overlayVisible) {
            ensureOverlayAttached()
        } else {
            removeOverlay()
        }
        renderOverlay()
    }

    private fun handleCueChanged(index: Int) {
        val t = track ?: return
        currentCueIndex = index
        hideDictPopup()
        if (index !in t.cues.indices) {
            currentTranslation = null
            translationLoading = false
            return
        }
        val m = manager
        val cached = m?.cachedAt(activeEngine, t.cues, index)
        if (cached != null) {
            currentTranslation = cached
            translationLoading = false
            loadedCueCount = maxOf(loadedCueCount, m.cachedCount(activeEngine, t.cues))
        } else {
            currentTranslation = null
            translationLoading = true
        }
        if (m != null) {
            m.startPrefetch(activeEngine, t.cues, index)
            if (cached == null) requestTranslation(index)
        }
    }

    private fun requestTranslation(index: Int) {
        val m = manager ?: return
        val t = track ?: return
        if (index !in t.cues.indices) return
        translationJob?.cancel()
        val cached = m.cachedAt(activeEngine, t.cues, index)
        if (cached != null) {
            currentTranslation = cached
            translationLoading = false
            renderOverlay()
            return
        }
        currentTranslation = null
        translationLoading = true
        renderOverlay()
        val engine = activeEngine
        translationJob = scope.launch {
            val result = try {
                m.requestAt(engine, t.cues, index).await()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                null
            }
            if (currentCueIndex == index && activeEngine == engine && result != null) {
                currentTranslation = result
                translationLoading = false
                renderOverlay()
            }
        }
    }

    private fun onActiveEngineChangedFromPrefs() {
        val m = manager ?: return
        val newEngine = m.activeEngine()
        if (newEngine == activeEngine) {
            refreshOverlayModels()
            renderOverlay()
            return
        }
        activeEngine = newEngine
        m.onEngineChanged()
        currentTranslation = null
        loadedCueCount = 0
        refreshOverlayModels()
        val t = track
        if (t != null && currentCueIndex in t.cues.indices) {
            translationLoading = true
            m.startPrefetch(activeEngine, t.cues, currentCueIndex)
            requestTranslation(currentCueIndex)
        } else {
            translationLoading = false
            renderOverlay()
        }
    }

    // ---------------------------------------------------------------------
    // Overlay rendering & callbacks
    // ---------------------------------------------------------------------

    private val overlayCallbacks = object : FloatingOverlayView.Callbacks {
        override fun onToggleMode() {
            val next = if (prefs.mode == ReadingMode.INTENSIVE) ReadingMode.SILENT else ReadingMode.INTENSIVE
            prefs.mode = next
            Toast.makeText(applicationContext, getString(R.string.toast_mode_switched, getString(next.labelRes)), Toast.LENGTH_SHORT).show()
        }

        override fun onToggleZh() {
            showZh = !showZh
            renderOverlay()
        }

        override fun onPrevious() {
            bridge?.previous()
        }

        override fun onReplay() {
            bridge?.replay()
        }

        override fun onNext() {
            bridge?.next()
        }

        override fun onEndSession() {
            Log.d(TAG, "user ended study session from overlay")
            hideCapsule()
            removeOverlay()
            teardownSession()
            stopForegroundNow()
            stopSelf()
        }

        override fun onWordClick(word: String) {
            lookupAndShow(word)
        }

        override fun onSettingsOpened() {
            refreshOverlayModels()
            renderOverlay()
        }

        override fun onSelectModelNextShare(engine: EngineType) {
            if (!ModelCatalog.isReady(this@OverlayCaptionService, engine)) return
            val pendingNow = prefs.pendingEngine
            val nextPending = if (engine == activeEngine || engine == pendingNow) null else engine
            prefs.pendingEngine = nextPending
            refreshOverlayModels()
            renderOverlay()
            val msg = if (nextPending != null) {
                getString(R.string.toast_engine_next_share, engine.shortLabel)
            } else {
                getString(R.string.toast_engine_keep, engine.shortLabel)
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }

        override fun onOpacityChanged(opacity: Int) {
            appearancePrefs.opacity = opacity
            overlayView?.applyOpacity(opacity)
        }

        override fun onOffsetChanged(offsetMs: Int) {
            prefs.offsetMs = offsetMs
            bridge?.setOffsetMs(offsetMs)
        }

        override fun onDragStart() {
            val p = overlayParams ?: return
            dragStartX = p.x
            dragStartY = p.y
        }

        override fun onDragMove(dx: Float, dy: Float) {
            val view = overlayView ?: return
            if (!overlayAttached) return
            val p = overlayParams ?: return
            val area = screenArea()
            val height = view.root.height.takeIf { it > 0 } ?: dp(140f)
            val minX = area.left + dp(4f)
            val maxX = (area.width - area.right - p.width - dp(4f)).coerceAtLeast(minX)
            val minY = area.top + dp(4f)
            val maxY = (area.height - area.bottom - height - dp(8f)).coerceAtLeast(minY)
            p.x = (dragStartX + dx.roundToInt()).coerceIn(minX, maxX)
            p.y = (dragStartY + dy.roundToInt()).coerceIn(minY, maxY)
            windowManager.updateViewLayout(view.root, p)
        }

        override fun onDragEnd() {
            persistCurrentBox()
        }

        override fun onResizeStart() {
            resizeStartWidthPx = overlayParams?.width ?: dp(332f)
        }

        override fun onResizeMove(dx: Float) {
            val view = overlayView ?: return
            if (!overlayAttached) return
            val p = overlayParams ?: return
            val area = screenArea()
            val minW = dp(OverlayAppearancePrefs.MIN_WIDTH_DP)
            val maxW = (area.width - area.right - p.x - dp(8f)).coerceAtLeast(minW)
            val newWidth = (resizeStartWidthPx + dx.roundToInt()).coerceIn(minW, maxW)
            if (newWidth == p.width) return
            p.width = newWidth
            windowManager.updateViewLayout(view.root, p)
            currentWidthDp = newWidth / density()
            view.updateAutoFont(currentWidthDp)
            view.root.post { clampWindow(false) }
        }

        override fun onResizeEnd() {
            persistCurrentBox()
        }

        override fun onRequestClamp() {
            overlayView?.root?.post { clampWindow(false) }
        }
    }

    private fun refreshOverlayModels() {
        val effectiveActive = if (ModelCatalog.isReady(this, activeEngine)) {
            activeEngine
        } else {
            EngineType.ML_KIT
        }
        val pending = prefs.pendingEngine?.takeIf { ModelCatalog.isReady(this, it) }
        val target = pending ?: effectiveActive
        overlayModels = EngineType.entries.map { type ->
            val ready = ModelCatalog.isReady(this, type)
            OverlayModelOption(type, ready, ready && type == target)
        }
    }

    private fun renderOverlay() {
        val view = overlayView ?: return
        if (!overlayAttached) return
        val t = track ?: return
        val cue = t.cues.getOrNull(currentCueIndex)
        val pos = lastBridgeState.positionMs
        val progress = if (cue != null) {
            ((pos - cue.startMs).toFloat() / (cue.endMs - cue.startMs).coerceAtLeast(1L)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val loaded = loadedCueCount.coerceAtLeast(if (currentCueIndex >= 0) 1 else 0)
        view.render(
            OverlayUiState(
                mode = lastBridgeState.mode,
                english = cue?.enText.orEmpty(),
                translation = currentTranslation,
                translationLoading = translationLoading,
                cueIndex = currentCueIndex,
                loadedCueCount = loaded,
                totalCueCount = t.cues.size,
                progress = progress,
                showZh = showZh,
                opacity = appearancePrefs.opacity,
                offsetMs = prefs.offsetMs,
                engineBadge = activeEngine.shortLabel,
                savedWords = savedWords,
                models = overlayModels
            )
        )
    }

    private fun ensureOverlayAttached() {
        if (overlayAttached) return
        if (!AppPermissions.hasOverlay(this)) return
        val view = FloatingOverlayView(this, overlayCallbacks)
        overlayView = view
        orientationLandscape = isLandscape()
        val area = screenArea()
        val saved = appearancePrefs.loadBox(orientationLandscape)
        val defaultWidth = if (orientationLandscape) {
            OverlayAppearancePrefs.DEFAULT_LANDSCAPE_WIDTH_DP
        } else {
            OverlayAppearancePrefs.DEFAULT_PORTRAIT_WIDTH_DP
        }
        val minW = dp(OverlayAppearancePrefs.MIN_WIDTH_DP)
        val availW = (area.width - area.left - area.right).coerceAtLeast(minW)
        val widthPx = dp(saved?.widthDp ?: defaultWidth).coerceIn(minW, (availW - dp(16f)).coerceAtLeast(minW))
        val defaultX = if (orientationLandscape) {
            OverlayAppearancePrefs.DEFAULT_LANDSCAPE_X_DP
        } else {
            OverlayAppearancePrefs.DEFAULT_PORTRAIT_X_DP
        }
        val minX = area.left + dp(4f)
        val maxX = (area.width - area.right - widthPx - dp(4f)).coerceAtLeast(minX)
        val initialX = if (saved != null) dp(saved.xDp).coerceIn(minX, maxX) else dp(defaultX).coerceIn(minX, maxX)
        val minY = area.top + dp(4f)
        val initialY = if (saved != null) dp(saved.yDp).coerceAtLeast(minY) else minY

        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }
        overlayParams = params
        currentWidthDp = widthPx / density()
        view.updateAutoFont(currentWidthDp)
        view.root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (overlayAttached && (bottom - top) != (oldBottom - oldTop)) {
                view.root.post { clampWindow(false) }
            }
        }
        windowManager.addView(view.root, params)
        overlayAttached = true
        view.root.post {
            clampWindow(applyDefaultBottom = saved == null)
            view.updateAutoFont(currentWidthDp)
        }
    }

    private fun removeOverlay() {
        hideDictPopup()
        if (overlayAttached) {
            overlayView?.let { runCatching { windowManager.removeViewImmediate(it.root) } }
            overlayAttached = false
        }
        overlayView = null
        overlayParams = null
    }

    private fun clampWindow(applyDefaultBottom: Boolean) {
        val view = overlayView ?: return
        if (!overlayAttached) return
        val p = overlayParams ?: return
        val area = screenArea()
        val height = view.root.height.takeIf { it > 0 }
            ?: view.root.measuredHeight.takeIf { it > 0 }
            ?: dp(150f)
        val minX = area.left + dp(4f)
        val maxX = (area.width - area.right - p.width - dp(4f)).coerceAtLeast(minX)
        val minY = area.top + dp(4f)
        val maxY = (area.height - area.bottom - height - dp(8f)).coerceAtLeast(minY)
        var changed = false
        val nx = p.x.coerceIn(minX, maxX)
        if (nx != p.x) {
            p.x = nx
            changed = true
        }
        val ny = if (applyDefaultBottom) {
            val bottomMarginDp = if (orientationLandscape) {
                OverlayAppearancePrefs.DEFAULT_LANDSCAPE_BOTTOM_DP
            } else {
                OverlayAppearancePrefs.DEFAULT_PORTRAIT_BOTTOM_DP
            }
            (area.height - area.bottom - dp(bottomMarginDp) - height).coerceIn(minY, maxY)
        } else {
            p.y.coerceIn(minY, maxY)
        }
        if (ny != p.y) {
            p.y = ny
            changed = true
        }
        if (changed) windowManager.updateViewLayout(view.root, p)
    }

    private fun persistCurrentBox() {
        val view = overlayView ?: return
        if (!overlayAttached) return
        val p = overlayParams ?: return
        val d = density()
        appearancePrefs.saveBox(
            orientationLandscape,
            p.x / d,
            p.y / d,
            p.width / d
        )
    }

    private fun handleOrientationMaybeChanged() {
        val landscape = isLandscape()
        if (landscape == orientationLandscape) return
        orientationLandscape = landscape
        if (overlayAttached) layoutOverlayForOrientation()
        if (dictAttached) positionDictionaryPopup()
        if (capsuleAttached) repositionCapsule()
    }

    private fun layoutOverlayForOrientation() {
        val view = overlayView ?: return
        val p = overlayParams ?: return
        val area = screenArea()
        val saved = appearancePrefs.loadBox(orientationLandscape)
        val defaultWidth = if (orientationLandscape) {
            OverlayAppearancePrefs.DEFAULT_LANDSCAPE_WIDTH_DP
        } else {
            OverlayAppearancePrefs.DEFAULT_PORTRAIT_WIDTH_DP
        }
        val minW = dp(OverlayAppearancePrefs.MIN_WIDTH_DP)
        val availW = (area.width - area.left - area.right).coerceAtLeast(minW)
        val widthPx = dp(saved?.widthDp ?: defaultWidth).coerceIn(minW, (availW - dp(16f)).coerceAtLeast(minW))
        val minX = area.left + dp(4f)
        val maxX = (area.width - area.right - widthPx - dp(4f)).coerceAtLeast(minX)
        val defaultX = if (orientationLandscape) {
            OverlayAppearancePrefs.DEFAULT_LANDSCAPE_X_DP
        } else {
            OverlayAppearancePrefs.DEFAULT_PORTRAIT_X_DP
        }
        val x = if (saved != null) dp(saved.xDp) else dp(defaultX)
        val height = view.root.height.takeIf { it > 0 } ?: dp(150f)
        val minY = area.top + dp(4f)
        val maxY = (area.height - area.bottom - height - dp(8f)).coerceAtLeast(minY)
        p.width = widthPx
        p.x = x.coerceIn(minX, maxX)
        p.y = if (saved != null) dp(saved.yDp).coerceIn(minY, maxY) else maxY
        currentWidthDp = widthPx / density()
        view.updateAutoFont(currentWidthDp)
        windowManager.updateViewLayout(view.root, p)
        view.root.post { clampWindow(applyDefaultBottom = saved == null) }
    }

    // ---------------------------------------------------------------------
    // Capsule
    // ---------------------------------------------------------------------

    private fun ensureCapsuleAttached() {
        if (capsuleAttached) return
        if (!AppPermissions.hasOverlay(this)) return
        val view = ParsingCapsuleView(this)
        capsuleView = view
        val area = screenArea()
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = area.bottom + dp(28f)
        }
        capsuleParams = p
        windowManager.addView(view.root, p)
        capsuleAttached = true
    }

    private fun updateCapsule(text: String, progress: Float) {
        ensureCapsuleAttached()
        val v = capsuleView ?: return
        v.setText(text)
        v.setProgress(progress)
    }

    private fun repositionCapsule() {
        val v = capsuleView ?: return
        val p = capsuleParams ?: return
        if (!capsuleAttached) return
        p.y = screenArea().bottom + dp(28f)
        windowManager.updateViewLayout(v.root, p)
    }

    private fun hideCapsule() {
        if (capsuleAttached) {
            capsuleView?.let { runCatching { windowManager.removeViewImmediate(it.root) } }
            capsuleAttached = false
        }
        capsuleView = null
        capsuleParams = null
    }

    // ---------------------------------------------------------------------
    // Dictionary popup
    // ---------------------------------------------------------------------

    private val dictCallbacks = object : DictionaryPopupView.Callbacks {
        override fun onClose() {
            hideDictPopup()
        }

        override fun onSave() {
            val data = lookupData ?: return
            if (lookupSaved) return
            val wordKey = normalizeKey(data.word)
            val sourceSentence = track?.cues?.getOrNull(currentCueIndex)?.enText.orEmpty()
            scope.launch {
                val ok = runCatching {
                    database.vocabularyDao().upsert(
                        VocabularyEntry(
                            word = wordKey,
                            phonetic = data.phonetic,
                            partOfSpeech = data.partOfSpeech,
                            definition = data.definition,
                            englishDefinition = data.english,
                            example = data.phrases.joinToString(" / "),
                            sourceSentence = sourceSentence
                        )
                    )
                }.isSuccess
                if (ok) {
                    lookupSaved = true
                    dictView?.markSaved()
                    savedWords = savedWords + wordKey
                    renderOverlay()
                    Toast.makeText(applicationContext, getString(R.string.toast_word_saved, wordKey), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(applicationContext, R.string.toast_save_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun lookupAndShow(raw: String) {
        val word = normalizeKey(raw)
        if (word.isEmpty()) return
        lookupWord = word
        lookupData = null
        lookupSaved = false
        ensureDictAttached()
        dictView?.showLoading(word)
        lookupJob?.cancel()
        lookupJob = scope.launch {
            val source = prefs.sourceLanguage
            val target = prefs.targetLanguage
            val isEnZh = source == StudyLanguage.ENGLISH &&
                target == StudyLanguage.CHINESE
            // 查词顺序：已下载词典包 → 英译中内置 ECDICT → 翻译引擎结合整句兜底。
            val packData = runCatching {
                DictionaryPack.lookup(this@OverlayCaptionService, source, target, word)
            }.getOrNull()
            val data = packData ?: if (isEnZh) {
                runCatching { dictionary.lookup(word) }.getOrNull()
            } else {
                val sentence = track?.cues?.getOrNull(currentCueIndex)?.enText.orEmpty()
                val translated = manager?.let { tm ->
                    runCatching {
                        tm.request(tm.activeEngine(), sentence, word, null).await()
                    }.getOrNull()
                }
                translated?.takeIf { it.isNotBlank() }?.let {
                    DictionaryWord(
                        word = word,
                        phonetic = "",
                        partOfSpeech = "",
                        definition = it,
                        english = ""
                    )
                }
            }
            if (lookupWord != word) return@launch
            lookupData = data
            val saved = data != null && (
                savedWords.contains(normalizeKey(data.word)) || savedWords.contains(word)
                )
            lookupSaved = saved
            dictView?.showResult(word, data, saved)
        }
    }

    private fun syncDictSavedState() {
        if (!dictAttached) return
        val data = lookupData ?: return
        val word = lookupWord ?: return
        val nowSaved = savedWords.contains(normalizeKey(data.word)) || savedWords.contains(word)
        if (nowSaved != lookupSaved) {
            lookupSaved = nowSaved
            dictView?.showResult(word, data, nowSaved)
        }
    }

    private fun ensureDictAttached() {
        if (dictAttached) return
        if (!AppPermissions.hasOverlay(this)) return
        val view = DictionaryPopupView(this, dictCallbacks)
        dictView = view
        val area = screenArea()
        val maxW = (area.width - area.left - area.right - dp(32f)).coerceAtLeast(dp(200f))
        val width = minOf(maxW, dp(520f))
        val p = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = area.left + dp(16f)
            y = area.top + dp(40f)
        }
        dictParams = p
        windowManager.addView(view.root, p)
        dictAttached = true
    }

    private fun positionDictionaryPopup() {
        val view = dictView ?: return
        val p = dictParams ?: return
        if (!dictAttached) return
        val area = screenArea()
        val maxW = (area.width - area.left - area.right - dp(32f)).coerceAtLeast(dp(200f))
        val width = minOf(maxW, dp(520f))
        p.width = width
        p.x = area.left + dp(16f)
        p.y = area.top + dp(40f)
        windowManager.updateViewLayout(view.root, p)
    }

    private fun hideDictPopup() {
        lookupJob?.cancel()
        lookupJob = null
        lookupWord = null
        lookupData = null
        lookupSaved = false
        if (dictAttached) {
            dictView?.let { runCatching { windowManager.removeViewImmediate(it.root) } }
            dictAttached = false
        }
        dictView = null
        dictParams = null
    }

    // ---------------------------------------------------------------------
    // Geometry helpers
    // ---------------------------------------------------------------------

    private fun density(): Float = resources.displayMetrics.density

    private fun dp(value: Float): Int = (value * density() + 0.5f).toInt()

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun screenArea(): ScreenArea {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout()
            )
            return ScreenArea(
                bounds.width(),
                bounds.height(),
                insets.left,
                insets.top,
                insets.right,
                insets.bottom
            )
        }
        val dm = resources.displayMetrics
        return ScreenArea(
            dm.widthPixels,
            dm.heightPixels,
            0,
            systemDimen("status_bar_height"),
            0,
            systemDimen("navigation_bar_height")
        )
    }

    private fun systemDimen(name: String): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24f)
    }

    private fun normalizeKey(word: String): String =
        word.trim().lowercase(Locale.US).replace('’', '\'')

    private fun formatMmSs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
    }

    companion object {
        private const val ACTION_BEGIN = "com.immersion.learn.action.BEGIN_SESSION"
        private const val TAG = "IMEI"
        private const val ACTION_STOP_SESSION = "com.immersion.learn.action.STOP_SESSION"
        private const val EXTRA_VIDEO_ID = "video_id"
        private const val NOTIFICATION_ID = 4101
        private const val MID_ANCHOR_THRESHOLD_MS = 3000L
        private const val FIRST_BATCH_WAIT_MS = 15_000L
        private const val SEGMENTATION_START_DELAY_MS = 1_500L

        fun begin(context: Context, videoId: String) {
            val intent = Intent(context, OverlayCaptionService::class.java).apply {
                action = ACTION_BEGIN
                putExtra(EXTRA_VIDEO_ID, videoId)
            }
            context.startForegroundService(intent)
        }

        fun stopSession(context: Context) {
            val intent = Intent(context, OverlayCaptionService::class.java).apply {
                action = ACTION_STOP_SESSION
            }
            runCatching { context.startService(intent) }
        }
    }
}