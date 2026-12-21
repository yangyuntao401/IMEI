package com.immersion.learn

import kotlin.math.abs

data class CaptionPacket(val sentence: Sentence, val chinese: String = "")

/** Presents captions in order, each only at its playback due time, without building a backlog. */
class CaptionDeliveryQueue {
    private val queue = ArrayDeque<CaptionPacket>()
    var displayed: Sentence? = null
        private set
    private var displayedChinese = ""
    private var displayedAt = -1L

    /**
     * Wall-clock time at which the next queued caption may be shown: the moment the currently
     * displayed sentence has been playing for its full duration. Recognition is ahead of the
     * audio, so the next caption must wait for its own sentence to start being spoken rather
     * than flashing in the instant it was recognized.
     */
    val nextAt: Long
        get() {
            val old = displayed ?: return 0L
            val next = queue.firstOrNull()?.sentence ?: return 0L
            if (abs(next.start - old.start) <= 250) return 0L
            return displayedAt + old.end
        }

    fun offer(packet: CaptionPacket) {
        val old = displayed
        val next = packet.sentence
        if (next.text.isBlank() || (old != null && next.start < old.start - 250)) return
        val same = old != null && abs(next.start - old.start) <= 250
        if (same && old != null) {
            if (old.finalized && !next.finalized) return
            if (!next.finalized && !next.text.startsWith(old.text, ignoreCase = true)) return
            if (next.text == old.text && packet.chinese == displayedChinese && next.finalized == old.finalized) return
        }
        val waiting = queue.lastOrNull()
        if (waiting != null) {
            if (next.start < waiting.sentence.start - 250) return
            if (abs(next.start - waiting.sentence.start) <= 250 &&
                waiting.sentence.finalized && !next.finalized) return
            if (abs(next.start - waiting.sentence.start) <= 250) {
                queue.removeLast()
            }
        }
        queue.addLast(packet)
        if (queue.size > 8) queue.removeFirst()
    }

    /**
     * Releases the next caption only when it is due to be spoken. While paused, finalized
     * captions may still be released when [allowFinalWhilePaused] is set; provisional ones
     * are held back.
     */
    fun poll(now: Long, paused: Boolean, allowFinalWhilePaused: Boolean = false): CaptionPacket? {
        val packet = queue.firstOrNull() ?: return null
        if (now < nextAt) return null
        if (paused && !(allowFinalWhilePaused && packet.sentence.finalized)) return null
        queue.removeFirst()
        displayed = packet.sentence
        displayedChinese = packet.chinese
        displayedAt = now
        return packet
    }

    fun reset() {
        queue.clear()
        displayed = null
        displayedChinese = ""
        displayedAt = -1L
    }
}
