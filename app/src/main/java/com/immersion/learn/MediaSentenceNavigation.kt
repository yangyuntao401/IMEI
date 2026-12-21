package com.immersion.learn

/** Resolves transport commands against sentences observed in the current media session. */
object MediaSentenceNavigation {
    fun target(sentences: List<MediaSentence>, position: Long, direction: Int): Long? {
        val current = sentences.lastOrNull { it.start <= position + 250 }
        return when (direction) {
            -1 -> sentences.lastOrNull { it.start < (current?.start ?: position) - 250 }?.start
            0 -> current?.start
            else -> sentences.firstOrNull { it.start > (current?.start ?: position) + 250 }?.start
                ?: current?.takeIf { position <= it.end + 1200 }?.end
        }
    }
}
