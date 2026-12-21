package com.immersion.learn

data class Sentence(val text: String, val start: Long, val end: Long, val confidence: Double,
    val finalized: Boolean = true)

class ListeningTimeline {
    var sentences: List<Sentence> = emptyList()
    var current: Int = -1
        private set
    private var armed = false

    fun indexAt(position: Long): Int {
        var low = 0
        var high = sentences.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val sentence = sentences[mid]
            when {
                position < sentence.start -> high = mid - 1
                position >= sentence.end -> low = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    fun navigationIndex(position: Long): Int {
        var low = 0
        var high = sentences.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sentences[mid].start <= position) {
                result = mid
                low = mid + 1
            } else high = mid - 1
        }
        return result
    }

    fun select(index: Int): Sentence? {
        val sentence = sentences.getOrNull(index) ?: return null
        current = index
        armed = true
        return sentence
    }

    fun armAt(position: Long) {
        val index = sentences.indexOfFirst { position < it.end }
        if (index >= 0) select(index) else { current = -1; armed = false }
    }

    fun shouldPause(position: Long): Boolean {
        val sentence = sentences.getOrNull(current) ?: return false
        if (armed && sentence.finalized && position >= sentence.end) {
            armed = false
            return true
        }
        return false
    }
}
