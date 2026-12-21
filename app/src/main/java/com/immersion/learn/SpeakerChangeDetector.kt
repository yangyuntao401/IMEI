package com.immersion.learn

import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import kotlin.math.sqrt

/** Compares adjacent speech windows. A change is only a hint for the text segmenter. */
class SpeakerChangeDetector(private val extractor: SpeakerEmbeddingExtractor) {
    private val window = FloatArray(24_000)
    private var count = 0
    private var windowStart = 0L
    private var previous: FloatArray? = null
    private var beforePrevious: FloatArray? = null
    private var previousEnd = -1L
    private val changes = ArrayDeque<Long>()

    fun accept(offset: Long, samples: FloatArray) {
        if (count == 0) windowStart = offset
        for (sample in samples) {
            window[count++] = sample
            if (count != window.size) continue
            val energy = sqrt(window.sumOf { it.toDouble() * it } / window.size)
            val embedding = if (energy >= 0.008) runCatching {
                val stream = extractor.createStream()
                try {
                    stream.acceptWaveform(window, 16_000)
                    stream.inputFinished()
                    if (extractor.isReady(stream)) extractor.compute(stream) else null
                } finally { stream.release() }
            }.getOrNull() else null
            val old = beforePrevious
            val recent = previous
            if (old != null && recent != null && embedding != null &&
                kotlin.math.abs(windowStart - previousEnd) <= 150) {
                // Require two successive windows from the new voice before using a boundary.
                if (isChange(cosine(old, recent), cosine(recent, embedding), cosine(old, embedding)))
                    changes.addLast(windowStart - 1500)
            }
            beforePrevious = if (kotlin.math.abs(windowStart - previousEnd) <= 150) previous else null
            previous = embedding
            previousEnd = windowStart + 1500
            count = 0
            windowStart += 1500
            while (changes.size > 20) changes.removeFirst()
        }
    }

    fun boundary(start: Long, end: Long, wordTimes: List<Long>): Int {
        if (wordTimes.size < 6) return 0
        for (change in changes) {
            if (change <= start + 1200 || change >= end - 500) continue
            val index = (2..wordTimes.size - 2).minByOrNull {
                kotlin.math.abs(wordTimes[it] - change)
            } ?: continue
            if (index >= 3 && kotlin.math.abs(wordTimes[index] - change) <= 350) return index
        }
        return 0
    }

    companion object {
        fun isChange(oldRecent: Double, recentNext: Double, oldNext: Double) =
            oldRecent < 0.30 && recentNext > 0.30 && oldNext < 0.25

        fun cosine(a: FloatArray, b: FloatArray): Double {
            if (a.size != b.size || a.isEmpty()) return 1.0
            var dot = 0.0
            var aa = 0.0
            var bb = 0.0
            for (i in a.indices) {
                dot += a[i].toDouble() * b[i]
                aa += a[i].toDouble() * a[i]
                bb += b[i].toDouble() * b[i]
            }
            return if (aa == 0.0 || bb == 0.0) 1.0 else dot / sqrt(aa * bb)
        }
    }
}
