package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class MediaSentenceNavigationTest {
    private val sentences = listOf(1000L, 4000L, 7000L).map {
        MediaSentence(Sentence("Example", it, it + 2500, 0.0), it, it + 2500)
    }

    @Test fun selectsPreviousReplayAndNext() {
        assertEquals(1000L, MediaSentenceNavigation.target(sentences, 4800, -1))
        assertEquals(4000L, MediaSentenceNavigation.target(sentences, 4800, 0))
        assertEquals(7000L, MediaSentenceNavigation.target(sentences, 4800, 1))
    }

    @Test fun nextCanContinueAtTheLastKnownBoundary() {
        assertEquals(9500L, MediaSentenceNavigation.target(sentences, 9500, 1))
        assertNull(MediaSentenceNavigation.target(sentences, 12000, 1))
        assertNull(MediaSentenceNavigation.target(emptyList(), 0, 0))
    }
}
