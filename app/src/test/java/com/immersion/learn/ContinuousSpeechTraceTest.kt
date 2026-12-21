package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class ContinuousSpeechTraceTest {
    @Test fun commitsAStableClauseDuringContinuousRecognition() {
        val probe = StableSpeechCut()
        var committed = 0
        var prefix = emptyList<String>()
        val cuts = mutableListOf<Int>()
        val lines = checkNotNull(javaClass.getResourceAsStream("/continuous-speech.tsv")).bufferedReader().readLines()
        for (line in lines) {
            val fields = line.split('\t')
            val decoded = fields[0].toLong()
            val words = fields[1].split(' ')
            val restored = fields[2].split(' ')
            val times = fields[3].split(',').map(String::toLong)
            if (prefix.isNotEmpty()) {
                committed = SentenceSegmenter.alignedPrefix(prefix, words)
                prefix = words.take(committed)
            }
            val tail = words.drop(committed)
            if (!probe.shouldProbe(decoded, tail.size) || times.size != words.size) continue
            val tailTimes = times.drop(committed)
            val start = tailTimes.first()
            val end = tailTimes.last() + 350
            val parts = SentenceSegmenter.split(restored.drop(committed).joinToString(" "), start, end, tailTimes)
            val cut = SentenceSegmenter.streamingCut(parts, tailTimes, tail, start, end)
            val confirmed = probe.confirm(tail, cut, decoded)
            if (confirmed > 0) {
                committed += confirmed
                prefix = words.take(committed)
                cuts.add(committed)
            }
        }
        assertTrue("Expected an incremental cut, got $cuts", cuts.isNotEmpty())
        assertTrue("Cut should preserve the first clause, got $cuts", cuts.first() >= 12)
        assertTrue(cuts.first() < 22)
    }
}
