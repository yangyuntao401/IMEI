package com.immersion.learn

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object YouTubeCaptions {
    private val mutable = MutableStateFlow<String?>(null)
    val state = mutable.asStateFlow()
    internal fun update(text: String?) { mutable.value = text }
}

/** Reads only the visible YouTube subtitle nodes while the user has enabled this mode. */
class YouTubeCaptionAccessibility : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var scheduled = false
    private val read = Runnable {
        scheduled = false
        if (FloatingSession.state.value.youtubeCaptions) runCatching { readCaptions() }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() == PACKAGE && FloatingSession.state.value.youtubeCaptions) refresh()
    }

    private fun refresh() {
        if (!scheduled) {
            scheduled = true
            handler.postDelayed(read, 100)
        }
    }

    private fun readCaptions() {
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != PACKAGE) return
        val nodes = root.findAccessibilityNodeInfosByViewId(SUBTITLE_ID).orEmpty().ifEmpty {
            val found = mutableListOf<AccessibilityNodeInfo>()
            val pending = ArrayDeque<AccessibilityNodeInfo>()
            pending.add(root)
            var visited = 0
            while (pending.isNotEmpty() && visited++ < 1500) {
                val node = pending.removeFirst()
                if (node.viewIdResourceName == SUBTITLE_ID) found.add(node)
                else for (i in 0 until node.childCount) node.getChild(i)?.let(pending::addLast)
            }
            found
        }
        val lines = nodes.mapNotNull { node ->
            if (!node.isVisibleToUser || node.viewIdResourceName != SUBTITLE_ID) return@mapNotNull null
            val text = node.text?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.isEmpty) null else Triple(bounds.top, bounds.left, text)
        }.sortedWith(compareBy<Triple<Int, Int, String>> { it.first }.thenBy { it.second })
            .map { it.third }.distinct()
        if (lines.isNotEmpty()) {
            val text = lines.joinToString(" ")
            if (text != YouTubeCaptions.state.value) {
                CaptionTrace.event("youtube.caption", "text" to text)
                YouTubeCaptions.update(text)
            }
        }
    }

    override fun onInterrupt() = Unit
    override fun onDestroy() {
        handler.removeCallbacks(read)
        if (instance === this) instance = null
        YouTubeCaptions.update(null)
        super.onDestroy()
    }

    companion object {
        private const val PACKAGE = "com.google.android.youtube"
        private const val SUBTITLE_ID = "$PACKAGE:id/subtitle_window_identifier"
        private var instance: YouTubeCaptionAccessibility? = null
        fun refreshCurrent() { instance?.refresh() }
        fun enabled(context: Context): Boolean {
            val target = ComponentName(context, YouTubeCaptionAccessibility::class.java)
            val manager = context.getSystemService(AccessibilityManager::class.java)
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val service = it.resolveInfo.serviceInfo
                ComponentName(service.packageName, service.name) == target
            }
        }
    }
}
