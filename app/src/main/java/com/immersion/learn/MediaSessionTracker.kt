package com.immersion.learn

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Tracks YouTube's MediaSession through notification-listener access (no accessibility).
 * Reports controller attach/state/loss to [MediaBridge].
 */
class MediaSessionTracker(
    context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onControllerAttached(controller: MediaController)
        fun onControllerStateChanged(controller: MediaController, state: PlaybackState)
        fun onControllerMetadataChanged(controller: MediaController, metadata: MediaMetadata?)
        fun onControllerLost()
    }

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val sessionManager =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val component = AppPermissions.notificationListenerComponent(appContext)
    private var controller: MediaController? = null
    private var started = false

    private val activeSessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            if (started) attachBest(controllers.orEmpty())
        }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val c = controller ?: return
            Log.d(TAG, "playbackState=${state?.state} position=${state?.position}")
            if (state != null) listener.onControllerStateChanged(c, state)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            val c = controller ?: return
            Log.d(
                TAG,
                "metadata title=${metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)} " +
                    "duration=${metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)}"
            )
            listener.onControllerMetadataChanged(c, metadata)
        }

        override fun onSessionDestroyed() {
            if (!started) return
            Log.d(TAG, "sessionDestroyed")
            detachCurrent()
            listener.onControllerLost()
            // Do not silently reattach to another YouTube session: the study
            // session was bound to the video the user shared, so it ends here.
        }
    }

    fun start() {
        if (started) return
        started = true
        try {
            sessionManager.addOnActiveSessionsChangedListener(activeSessionsListener, component, handler)
            attachBest(sessionManager.getActiveSessions(component))
        } catch (_: SecurityException) {
            listener.onControllerLost()
        }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { sessionManager.removeOnActiveSessionsChangedListener(activeSessionsListener) }
        detachCurrent()
    }

    /**
     * Active-session callbacks are not equally reliable on every ROM, and
     * YouTube can keep a stale controller object after leaving a video.
     * Poll the system's active-session list so a vanished player is noticed
     * even if onSessionDestroyed / onActiveSessionsChanged never arrives.
     */
    fun verifyStillActive() {
        if (!started) return
        try {
            val controllers = sessionManager.getActiveSessions(component)
            val usable = usableCandidates(controllers)
            val current = controller
            if (current == null) {
                attachBest(controllers)
                return
            }
            if (usable.none { it.sessionToken == current.sessionToken }) {
                Log.d(TAG, "verifyStillActive: current session no longer active/usable")
                detachCurrent()
                listener.onControllerLost()
            }
        } catch (_: SecurityException) {
            detachCurrent()
            listener.onControllerLost()
        }
    }

    fun refresh() = verifyStillActive()

    fun currentController(): MediaController? = controller

    private fun attachBest(controllers: List<MediaController>) {
        if (!started) return
        val candidates = usableCandidates(controllers)
        val best = candidates.maxByOrNull { score(it.playbackState) }
        if (best == null) {
            if (controller != null) {
                detachCurrent()
                listener.onControllerLost()
            } else if (started) {
                listener.onControllerLost()
            }
            return
        }
        val current = controller
        if (current != null && current.sessionToken == best.sessionToken) {
            // Same session; still notify latest metadata/state in case a callback was missed.
            listener.onControllerMetadataChanged(best, best.metadata)
            best.playbackState?.let { listener.onControllerStateChanged(best, it) }
            return
        }
        detachCurrent()
        controller = best
        best.registerCallback(controllerCallback, handler)
        Log.d(TAG, "attached state=${best.playbackState?.state}")
        listener.onControllerAttached(best)
        listener.onControllerMetadataChanged(best, best.metadata)
        best.playbackState?.let { listener.onControllerStateChanged(best, it) }
    }

    private fun detachCurrent() {
        controller?.let { c -> runCatching { c.unregisterCallback(controllerCallback) } }
        controller = null
    }

    private fun usableCandidates(controllers: List<MediaController>): List<MediaController> =
        controllers.filter { controller ->
            controller.packageName == YOUTUBE_PACKAGE && isUsableState(controller.playbackState?.state)
        }

    private fun isUsableState(state: Int?): Boolean =
        state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_PAUSED ||
            state == PlaybackState.STATE_BUFFERING ||
            state == PlaybackState.STATE_CONNECTING

    private fun score(state: PlaybackState?): Int = when (state?.state) {
        PlaybackState.STATE_PLAYING -> 4
        PlaybackState.STATE_BUFFERING -> 3
        PlaybackState.STATE_PAUSED -> 2
        PlaybackState.STATE_CONNECTING -> 1
        else -> 0
    }

    companion object {
        private const val TAG = "IMEI"
        const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    }
}