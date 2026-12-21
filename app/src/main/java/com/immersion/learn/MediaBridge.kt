package com.immersion.learn

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

class StudyMediaListener : NotificationListenerService() {
    private val manager by lazy { getSystemService(MediaSessionManager::class.java) }
    private val component get() = ComponentName(this, StudyMediaListener::class.java)
    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { MediaBridge.attach(it.orEmpty()) }
    override fun onListenerConnected() {
        super.onListenerConnected()
        runCatching {
            manager.addOnActiveSessionsChangedListener(sessions, component)
            MediaBridge.attach(manager.getActiveSessions(component))
        }
    }
    override fun onListenerDisconnected() {
        runCatching { manager.removeOnActiveSessionsChangedListener(sessions) }
        MediaBridge.attach(emptyList())
        super.onListenerDisconnected()
    }
    override fun onDestroy() {
        runCatching { manager.removeOnActiveSessionsChangedListener(sessions) }
        MediaBridge.attach(emptyList())
        super.onDestroy()
    }
    companion object {
        fun enabled(context: Context): Boolean {
            val component = ComponentName(context, StudyMediaListener::class.java)
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == component } == true
        }
    }
}

data class MediaInfo(val available: Boolean = false, val playing: Boolean = false,
    val title: String = "", val canPlay: Boolean = false, val canSeek: Boolean = false)

data class MediaSentence(val sentence: Sentence, val start: Long, val end: Long)

/** Maps captured audio time to the external player's reported position. */
object MediaBridge {
    private val mutable = MutableStateFlow(MediaInfo())
    val state = mutable.asStateFlow()
    @Volatile private var controller: MediaController? = null
    private var epoch = 0
    private data class Anchor(val audio: Long, val position: Long, val epoch: Int, val speed: Float)
    private val anchors = ArrayDeque<Anchor>()
    private val sentences = mutableListOf<MediaSentence>()
    private var lastAutoEnd = -1L
    private var capture = false
    private var autoPause = false
    private var nativeText: String? = null
    private val main = Handler(Looper.getMainLooper())
    private var pendingSeek: Pair<MediaController, Long>? = null
    private var pauseRetries = 0
    private val finishPause = Runnable { completePausedSeek() }
    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            refresh()
            if (state?.state == PlaybackState.STATE_PAUSED) completePausedSeek()
        }
        override fun onMetadataChanged(metadata: android.media.MediaMetadata?) { refresh() }
        override fun onSessionDestroyed() { attach(emptyList()) }
    }

    @Synchronized fun attach(list: List<MediaController>) {
        val players = list.filter {
            val s = it.playbackState
            it.packageName != "com.android.server.telecom" && s != null &&
                s.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO) != 0L
        }
        val selected = players.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: players.firstOrNull { it.sessionToken == controller?.sessionToken }
            ?: players.firstOrNull()
        if (controller?.sessionToken != selected?.sessionToken) {
            clearPendingSeek()
            controller?.unregisterCallback(callback)
            controller = selected
            selected?.registerCallback(callback)
            epoch++
            anchors.clear()
            sentences.clear()
            lastAutoEnd = -1
        }
        refresh()
    }

    /** Recover even when the notification listener is enabled but its service was disconnected. */
    fun refreshSessions(context: Context) {
        try {
            val manager = context.getSystemService(MediaSessionManager::class.java)
            attach(manager.getActiveSessions(ComponentName(context, StudyMediaListener::class.java)))
        } catch (_: SecurityException) {
            attach(emptyList())
        } catch (_: RuntimeException) {
            // Retain the last session on transient system service failures.
        }
    }

    private fun refresh() {
        val c = controller
        val s = c?.playbackState
        val actions = s?.actions ?: 0L
        mutable.value = MediaInfo(c != null && s != null, s?.state == PlaybackState.STATE_PLAYING,
            c?.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
                ?: c?.packageName.orEmpty(),
            actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE) != 0L,
            actions and PlaybackState.ACTION_SEEK_TO != 0L)
    }

    @Synchronized fun beginCapture(enabled: Boolean) {
        capture = enabled
        anchors.clear()
        sentences.clear()
        lastAutoEnd = -1
        epoch++
        nativeText = null
    }

    @Synchronized fun beginNativeCaptions() { beginCapture(false) }

    @Synchronized fun captureEpoch(): Int = epoch

    /** Returns the previous caption when a confirmed boundary caused a pause. */
    @Synchronized fun onNativeCaption(text: String): String? {
        val old = nativeText
        if (text == old) return null
        nativeText = text
        val c = controller ?: return null
        val pos = position()
        val extends = old != null && (text.startsWith(old) || old.startsWith(text))
        if (extends && sentences.isNotEmpty()) {
            val last = sentences.last()
            sentences[sentences.lastIndex] = last.copy(sentence = last.sentence.copy(text = text),
                end = maxOf(last.end, pos))
        } else {
            sentences.lastOrNull()?.let { last ->
                sentences[sentences.lastIndex] = last.copy(end = maxOf(last.start + 1, pos))
            }
            if (sentences.none { abs(it.start - pos) < 500 }) {
                sentences.add(MediaSentence(Sentence(text, pos, pos + 1000, 0.0), pos, pos + 1000))
                sentences.sortBy { it.start }
                if (sentences.size > 300) sentences.removeAt(0)
            }
            if (old != null && old.trimEnd().lastOrNull() in listOf('.', '!', '?') &&
                autoPause && mutable.value.playing && pos > lastAutoEnd + 700) {
                lastAutoEnd = pos
                pauseAt(c, (pos - 150).coerceAtLeast(0))
                return old
            }
        }
        return null
    }

    @Synchronized fun setAutoPause(enabled: Boolean) { autoPause = enabled }

    @Synchronized fun markAudio(audio: Long) {
        if (!capture) return
        val s = controller?.playbackState ?: return
        if (s.state != PlaybackState.STATE_PLAYING || s.position < 0) return
        val now = SystemClock.elapsedRealtime()
        val position = (s.position + (now - s.lastPositionUpdateTime).coerceAtLeast(0) * s.playbackSpeed).toLong()
        val last = anchors.lastOrNull()
        if (last != null && last.epoch == epoch &&
            abs((position - last.position) - (audio - last.audio) * s.playbackSpeed) > 1200) {
            epoch++
            lastAutoEnd = -1
        }
        anchors.addLast(Anchor(audio, position, epoch, s.playbackSpeed))
        while (anchors.size > 1800) anchors.removeFirst()
    }

    @Synchronized fun onSentence(sentence: Sentence): Boolean {
        if (!capture || !sentence.finalized || anchors.isEmpty()) return false
        fun nearest(time: Long) = anchors.minByOrNull { abs(it.audio - time) }
            ?.takeIf { abs(it.audio - time) <= 900 && it.epoch == epoch }
        val start = nearest(sentence.start) ?: return false
        val end = nearest(sentence.end) ?: return false
        if (abs((end.position - start.position).toDouble() -
            (sentence.end - sentence.start).toDouble() * start.speed) > 1200) return false
        val mapped = MediaSentence(sentence,
            (start.position + (sentence.start - start.audio) * start.speed).toLong().coerceAtLeast(0),
            (end.position + (sentence.end - end.audio) * end.speed).toLong().coerceAtLeast(0))
        if (mapped.end <= mapped.start) return false
        if (sentences.none { abs(it.start - mapped.start) < 500 }) {
            sentences.add(mapped)
            sentences.sortBy { it.start }
            if (sentences.size > 300) sentences.removeAt(0)
        }
        if (autoPause && mutable.value.playing && mapped.end > lastAutoEnd + 120) {
            lastAutoEnd = mapped.end
            val c = controller ?: return false
            // Pause at the anchored boundary. The sentence's captured-audio end is already
            // estimated to include the final word, so seeking there keeps the pause aligned
            // with the audio instead of trimming a fixed allowance.
            pauseAt(c, mapped.end.coerceAtLeast(mapped.start + 1))
            return true
        }
        return false
    }

    private fun clearPendingSeek() {
        pendingSeek = null
        main.removeCallbacks(finishPause)
    }

    private fun pauseAt(c: MediaController, target: Long) {
        clearPendingSeek()
        pauseRetries = 0
        CaptionTrace.event("media.pause_request", "position_ms" to position(), "target_ms" to target,
            "can_seek" to mutable.value.canSeek)
        if (mutable.value.canSeek) pendingSeek = c to target
        c.transportControls.pause()
        if (pendingSeek != null) main.postDelayed(finishPause, 250)
    }

    @Synchronized private fun completePausedSeek() {
        val (c, target) = pendingSeek ?: return
        if (controller?.sessionToken == c.sessionToken &&
            c.playbackState?.state == PlaybackState.STATE_PLAYING && pauseRetries < 4) {
            pauseRetries++
            main.removeCallbacks(finishPause)
            main.postDelayed(finishPause, 250)
            return
        }
        clearPendingSeek()
        if (controller?.sessionToken != c.sessionToken ||
            c.playbackState?.state != PlaybackState.STATE_PAUSED) return
        CaptionTrace.event("media.pause_seek", "paused_position_ms" to position(), "target_ms" to target)
        epoch++
        c.transportControls.seekTo(target)
    }

    private fun position(): Long {
        val s = controller?.playbackState ?: return 0
        return if (s.state == PlaybackState.STATE_PLAYING)
            (s.position + (SystemClock.elapsedRealtime() - s.lastPositionUpdateTime).coerceAtLeast(0) * s.playbackSpeed).toLong()
        else s.position.coerceAtLeast(0)
    }

    @Synchronized fun tracePosition(): Long? = if (controller != null) position() else null

    @Synchronized fun toggle() {
        val c = controller ?: return
        clearPendingSeek()
        if (mutable.value.playing) c.transportControls.pause() else c.transportControls.play()
    }

    @Synchronized fun navigate(direction: Int): Boolean {
        val c = controller ?: return false
        if (!mutable.value.canSeek) return false
        val pos = position()
        val target = MediaSentenceNavigation.target(sentences, pos, direction) ?: return false
        clearPendingSeek()
        epoch++
        lastAutoEnd = target - 1
        c.transportControls.seekTo(target)
        c.transportControls.play()
        return true
    }
}
