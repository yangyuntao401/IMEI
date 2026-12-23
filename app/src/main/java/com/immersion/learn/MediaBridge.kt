package com.immersion.learn

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MediaBridgeState(
    val sessionActive: Boolean = false,
    val mode: ReadingMode = ReadingMode.INTENSIVE,
    val playing: Boolean = false,
    val paused: Boolean = false,
    val cueIndex: Int = -1,
    val positionMs: Long = 0L,
    val overlayVisible: Boolean = false,
    val replayOnlyCurrent: Boolean = false,
    val offsetMs: Int = 0
)

/**
 * 高保真对齐 immersionlearn.html 的双模式 MediaSession 状态机：
 * - 模式 A 逐句精听：只要会话在就显示悬浮窗；播放到 (cue.endMs - 50 + offsetMs) 自动 pause。
 * - 模式 B 静默伴读：正常播放隐藏（0 遮挡）；暂停瞬间弹出当前句；
 *   点「重听本句」置 replayOnlyCurrent=true，播放期间临时保持显示并在句末自动 pause 后复位。
 * - 会话 STOPPED/NONE/丢失时立即结束：悬浮窗马上消失，并清理会话、释放引擎，不保留恢复宽限期。
 */
class MediaBridge(
    context: Context,
    cues: List<SubtitleCue>,
    private val title: String,
    private val videoId: String,
    initialMode: ReadingMode,
    initialOffsetMs: Int,
    private val listener: Listener
) : MediaSessionTracker.Listener {

    interface Listener {
        fun onSessionEnded(reason: String)
    }

    /** Replaced in place when semantic segmentation refines the track. */
    private var cues: List<SubtitleCue> = cues

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val mutable = MutableStateFlow(MediaBridgeState())
    val state: StateFlow<MediaBridgeState> = mutable.asStateFlow()

    private var tracker: MediaSessionTracker? = null
    private var controller: MediaController? = null
    private var mode: ReadingMode = initialMode
    private var offsetMs: Int = initialOffsetMs.coerceIn(-300, 300)

    @Volatile private var sessionState: Int = PlaybackState.STATE_NONE
    private var sessionActive = false
    private var initialHandled = false
    private var currentCueIndex = -1
    private var realPosMs = 0L
    private var replayOnlyCurrent = false
    private var autoPauseIssued = false
    private var internalPlayPending = false
    private var ticksRunning = false
    @Volatile private var ended = false
    private var lastVerifyAtMs = 0L
    private var baselineMediaId: String? = null
    private var baselineTitle: String? = null
    private var baselineDurationMs: Long = -1L
    private var baselineEstablished = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!ticksRunning) return
            tick()
            if (ticksRunning) handler.postDelayed(this, TICK_MS)
        }
    }

    fun start() {
        if (tracker != null) return
        tracker = MediaSessionTracker(appContext, this)
        ticksRunning = true
        handler.post(ticker)
        tracker?.start()
        publish()
    }

    fun stop() {
        ended = true
        ticksRunning = false
        handler.removeCallbacks(ticker)
        tracker?.stop()
        tracker = null
        controller = null
        sessionActive = false
        sessionState = PlaybackState.STATE_NONE
        replayOnlyCurrent = false
        publish()
    }

    // ---------------------------------------------------------------------
    // MediaSessionTracker.Listener
    // ---------------------------------------------------------------------

    override fun onControllerAttached(controller: MediaController) {
        if (ended) return
        this.controller = controller
        initialHandled = false
        if (!ticksRunning) {
            ticksRunning = true
            handler.post(ticker)
        }
    }

    override fun onControllerStateChanged(controller: MediaController, state: PlaybackState) {
        if (ended) return
        if (this.controller == null) this.controller = controller
        handlePlaybackState(state)
    }

    override fun onControllerMetadataChanged(controller: MediaController, metadata: MediaMetadata?) {
        processMetadata(metadata, "callback")
    }

    /**
     * The study session is bound to the shared video. While the YouTube
     * mini-player remains alive, switching to another video usually keeps the
     * same MediaSession, so session loss alone cannot detect it. Treat a
     * media-id, title, or duration change as a video change and end the old
     * study session immediately. This is also polled from tick(), because
     * metadata callbacks are not equally reliable on every ROM.
     */
    private fun processMetadata(metadata: MediaMetadata?, source: String) {
        if (ended) return
        if (metadata == null) {
            if (baselineEstablished) {
                endSessionImmediately("metadata cleared ($source)")
            }
            return
        }

        val mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
            ?.trim()?.takeIf { it.isNotEmpty() }
        val rawTitle = metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
        val title = rawTitle?.trim()?.removeSuffix(" - YouTube")?.trim()
            ?.takeIf { it.isNotEmpty() }
        val durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)

        if (!baselineEstablished) {
            baselineEstablished = true
            baselineMediaId = mediaId
            baselineTitle = title
            baselineDurationMs = durationMs
            Log.d(TAG, "metadata baseline ($source) title=$title duration=$durationMs mediaId=$mediaId")

            // If the user already switched videos while subtitles were being
            // parsed, the first metadata we see belongs to another video.
            val cueDurationMs = cues.maxOfOrNull { it.endMs } ?: -1L
            if (title != null && this.title.isNotBlank() &&
                !titlesEquivalent(title, this.title) &&
                durationMs > 0L && cueDurationMs > 0L &&
                kotlin.math.abs(durationMs - cueDurationMs) > 3_000L
            ) {
                endSessionImmediately(
                    "already on another video title=$title duration=$durationMs expected=${this.title}"
                )
            }
            return
        }

        val mediaIdChanged = baselineMediaId != null && mediaId != null && baselineMediaId != mediaId
        val titleChanged = baselineTitle != null && title != null &&
            !titlesEquivalent(baselineTitle!!, title)
        val durationChanged = baselineDurationMs > 0L && durationMs > 0L &&
            kotlin.math.abs(baselineDurationMs - durationMs) > 1_500L

        if (mediaIdChanged || titleChanged || durationChanged) {
            endSessionImmediately(
                "video changed ($source) title=$title duration=$durationMs mediaId=$mediaId " +
                    "baselineTitle=$baselineTitle baselineDuration=$baselineDurationMs baselineMediaId=$baselineMediaId"
            )
            return
        }

        // Fill in fields YouTube may only publish after playback starts.
        if (baselineMediaId == null) baselineMediaId = mediaId
        if (baselineTitle == null) baselineTitle = title
        if (baselineDurationMs <= 0L && durationMs > 0L) baselineDurationMs = durationMs
    }

    private fun titlesEquivalent(first: String, second: String): Boolean {
        fun normalize(value: String): String = value
            .trim()
            .removeSuffix(" - YouTube")
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim(' ', '.', '…')
        val a = normalize(first)
        val b = normalize(second)
        if (a.isEmpty() || b.isEmpty()) return true
        // Metadata titles are sometimes truncated on one surface.
        return a == b || a.startsWith(b) || b.startsWith(a)
    }

    override fun onControllerLost() {
        if (ended) return
        controller = null
        sessionState = PlaybackState.STATE_NONE
        replayOnlyCurrent = false
        autoPauseIssued = false
        internalPlayPending = false
        endSessionImmediately("controller lost")
    }

    // ---------------------------------------------------------------------
    // Controls
    // ---------------------------------------------------------------------

    fun switchMode(): ReadingMode {
        val next = if (mode == ReadingMode.INTENSIVE) ReadingMode.SILENT else ReadingMode.INTENSIVE
        setMode(next)
        return next
    }

    fun setMode(newMode: ReadingMode) {
        if (mode == newMode) {
            publish()
            return
        }
        mode = newMode
        autoPauseIssued = false
        internalPlayPending = false
        publish()
    }

    fun setOffsetMs(value: Int) {
        offsetMs = value.coerceIn(-300, 300)
        publish()
    }

    /** 重听本句：置 replayOnlyCurrent=true，播完当前句自动暂停并复位。 */
    fun replay(): Boolean = navigate(0, replay = true)

    fun previous(): Boolean = navigate(-1, replay = false)

    fun next(): Boolean = navigate(+1, replay = false)

    /**
     * Swaps in refined cues mid-session. The current sentence is relocated
     * by playback position so studying continues on the same spoken line.
     * Returns the new current cue index.
     */
    fun updateCues(newCues: List<SubtitleCue>): Int {
        if (newCues.isEmpty() || ended) return currentCueIndex
        cues = newCues
        currentCueIndex = cueAt(realPosMs)
        autoPauseIssued = false
        publish()
        return currentCueIndex
    }

    fun currentMode(): ReadingMode = mode

    fun currentCueIndex(): Int = state.value.cueIndex

    fun currentController(): MediaController? = controller

    // ---------------------------------------------------------------------
    // Playback state handling
    // ---------------------------------------------------------------------

    private fun handlePlaybackState(state: PlaybackState?) {
        val newState = state?.state ?: PlaybackState.STATE_NONE
        val oldState = sessionState
        sessionState = newState

        if (!isActiveState(newState)) {
            replayOnlyCurrent = false
            autoPauseIssued = false
            internalPlayPending = false
            realPosMs = state?.position?.coerceAtLeast(0L) ?: realPosMs
            if (newState == PlaybackState.STATE_CONNECTING) {
                // The player is still detectable while connecting; keep the
                // overlay hidden until it reaches a playable state.
                sessionActive = false
                publish()
            } else {
                // STOPPED/NONE/ERROR means the player is gone: hide and clean up now.
                endSessionImmediately("playback state=$newState")
            }
            return
        }

        sessionActive = true
        val pos = getRealTimePositionMs(state!!).coerceAtLeast(0L)
        realPosMs = pos

        if (!initialHandled) {
            initialHandled = true
            currentCueIndex = cueAt(pos)
            if (newState == PlaybackState.STATE_PAUSED && mode == ReadingMode.INTENSIVE) {
                // 分享回来时 YouTube 通常停在暂停态：模式 A 自动唤醒并停在本句句末。
                autoPauseIssued = false
                internalPlayPending = true
                controller?.transportControls?.play()
            }
            publish()
            return
        }

        when (newState) {
            PlaybackState.STATE_PLAYING -> {
                val wasInternal = internalPlayPending
                internalPlayPending = false
                autoPauseIssued = false
                if (oldState != PlaybackState.STATE_PLAYING) {
                    if (!wasInternal) {
                        // 用户手动点播放：保持当前句索引，从当前位置继续。
                        if (currentCueIndex !in cues.indices) currentCueIndex = cueAt(pos)
                    }
                }
            }
            PlaybackState.STATE_PAUSED -> {
                if (oldState != PlaybackState.STATE_PAUSED && !autoPauseIssued) {
                    currentCueIndex = cueAt(pos)
                }
                autoPauseIssued = false
            }
            PlaybackState.STATE_BUFFERING -> {
                // 缓冲不改变当前句，也不触发暂停。
            }
        }
        publish()
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastVerifyAtMs >= VERIFY_INTERVAL_MS) {
            lastVerifyAtMs = now
            tracker?.verifyStillActive()
            if (ended) return
            controller?.let { processMetadata(it.metadata, "poll") }
            if (ended) return
        }
        val c = controller ?: return
        val ps = c.playbackState ?: return
        val newState = ps.state
        if (newState != sessionState) {
            handlePlaybackState(ps)
            return
        }
        if (!isActiveState(newState)) return

        when (newState) {
            PlaybackState.STATE_PLAYING -> {
                val pos = getRealTimePositionMs(ps).coerceAtLeast(0L)
                realPosMs = pos
                val idx = cueAt(pos)
                if (idx in cues.indices && idx != currentCueIndex) {
                    currentCueIndex = idx
                }
                val shouldPause = mode == ReadingMode.INTENSIVE || replayOnlyCurrent
                if (shouldPause && !autoPauseIssued) {
                    val cue = cues.getOrNull(currentCueIndex)
                    if (cue != null) {
                        val triggerMs = cue.endMs - 50L + offsetMs
                        if (pos >= triggerMs) {
                            triggerAutoPause(cue)
                            return
                        }
                    }
                }
                publish()
            }
            PlaybackState.STATE_PAUSED -> {
                if (!autoPauseIssued) {
                    realPosMs = ps.position.coerceAtLeast(0L)
                }
                publish()
            }
            PlaybackState.STATE_BUFFERING -> publish()
        }
    }

    private fun triggerAutoPause(cue: SubtitleCue) {
        if (autoPauseIssued) return
        autoPauseIssued = true
        replayOnlyCurrent = false
        realPosMs = cue.endMs.coerceAtLeast(0L)
        controller?.transportControls?.pause()
        publish()
    }

    private fun navigate(delta: Int, replay: Boolean): Boolean {
        val c = controller ?: return false
        if (cues.isEmpty()) return false
        val base = if (currentCueIndex in cues.indices) currentCueIndex else cueAt(realPosMs).coerceAtLeast(0)
        val target = (base + delta).coerceIn(0, cues.lastIndex)
        currentCueIndex = target
        if (replay) replayOnlyCurrent = true
        autoPauseIssued = false
        internalPlayPending = true
        val start = startOf(cues[target])
        realPosMs = start
        c.transportControls.seekTo(start)
        c.transportControls.play()
        publish()
        return true
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun isActiveState(state: Int): Boolean =
        state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_PAUSED ||
            state == PlaybackState.STATE_BUFFERING

    private fun cueAt(positionMs: Long): Int {
        if (cues.isEmpty()) return -1
        return CueLocator.findCueIndex(cues, positionMs - offsetMs).coerceIn(0, cues.lastIndex)
    }

    private fun startOf(cue: SubtitleCue): Long = maxOf(0L, cue.startMs + offsetMs)

    private fun endSessionImmediately(reason: String) {
        if (ended) return
        Log.d(TAG, "ending study session immediately: $reason")
        ended = true
        ticksRunning = false
        handler.removeCallbacks(ticker)
        sessionActive = false
        publish()
        listener.onSessionEnded(reason)
    }

    private fun isOverlayVisible(): Boolean {
        if (ended || !sessionActive || !isActiveState(sessionState) || cues.isEmpty()) return false
        return when (mode) {
            ReadingMode.INTENSIVE -> true
            ReadingMode.SILENT -> when {
                replayOnlyCurrent -> true
                sessionState == PlaybackState.STATE_PAUSED -> true
                sessionState == PlaybackState.STATE_PLAYING -> false
                sessionState == PlaybackState.STATE_BUFFERING -> false
                else -> true
            }
        }
    }

    private fun publish() {
        mutable.value = MediaBridgeState(
            sessionActive = sessionActive,
            mode = mode,
            playing = sessionState == PlaybackState.STATE_PLAYING,
            paused = sessionState == PlaybackState.STATE_PAUSED,
            cueIndex = if (currentCueIndex in cues.indices) currentCueIndex else -1,
            positionMs = realPosMs,
            overlayVisible = isOverlayVisible(),
            replayOnlyCurrent = replayOnlyCurrent,
            offsetMs = offsetMs
        )
    }

    companion object {
        private const val TAG = "IMEI"
        private const val TICK_MS = 50L
        private const val VERIFY_INTERVAL_MS = 500L

        @JvmStatic
        fun getRealTimePositionMs(state: PlaybackState): Long {
            if (state.state != PlaybackState.STATE_PLAYING) return state.position.coerceAtLeast(0L)
            val delta = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
            if (delta <= 0L) return state.position.coerceAtLeast(0L)
            return (state.position + (delta * state.playbackSpeed).toLong()).coerceAtLeast(0L)
        }
    }
}