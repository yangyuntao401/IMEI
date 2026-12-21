package com.immersion.learn

import kotlin.math.abs

/** Keeps the last readable caption until a newer result is ready. */
class CaptionStability {
    var displayed: Sentence? = null
        private set
    private var shownAt = 0L

    fun accept(next: Sentence, now: Long, paused: Boolean): Boolean {
        if (next.text.isBlank()) return false
        val old = displayed
        if (old != null) {
            val same = abs(next.start - old.start) <= 250
            if (next.start < old.start && !same) return false
            if (!next.finalized) {
                if (paused || (same && old.finalized)) return false
                if (now - shownAt < 1200) return false
                if (next.text.split(' ').size < 3) return false
                if (same &&
                    !next.text.startsWith(old.text, ignoreCase = true)) return false
            }
            if (next == old) return false
        } else if (!next.finalized && (paused || next.text.split(' ').size < 3)) return false
        displayed = next
        shownAt = now
        return true
    }

    fun reset() { displayed = null; shownAt = 0 }
}
