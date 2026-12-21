package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class SentenceTimelineTest {
    @Test fun pausesOnceAndRearmsOnRepeat() {
        val timeline = ListeningTimeline()
        timeline.sentences = listOf(Sentence("One.", 100, 1000, 1.0), Sentence("Two.", 1100, 2000, 1.0))
        timeline.armAt(100)
        assertFalse(timeline.shouldPause(999))
        assertTrue(timeline.shouldPause(1000))
        assertFalse(timeline.shouldPause(1001))
        timeline.select(0)
        assertTrue(timeline.shouldPause(1000))
        timeline.armAt(1000)
        assertEquals(1, timeline.current)
        assertTrue(timeline.shouldPause(2000))
    }

    @Test fun partialCaptionsNeverPausePlayback() {
        val timeline = ListeningTimeline()
        timeline.sentences = listOf(Sentence("Hello", 0, 500, 0.0, false))
        timeline.armAt(0)
        assertFalse(timeline.shouldPause(600))
        timeline.sentences = listOf(Sentence("Hello world.", 0, 900, 0.0))
        assertTrue(timeline.shouldPause(900))
    }

    @Test fun findsCaptionByPlaybackPosition() {
        val timeline = ListeningTimeline()
        timeline.sentences = listOf(Sentence("One.", 100, 1000, 0.0), Sentence("Two.", 1100, 2000, 0.0))
        assertEquals(0, timeline.indexAt(500))
        assertEquals(-1, timeline.indexAt(1050))
        assertEquals(1, timeline.indexAt(1500))
        assertEquals(0, timeline.navigationIndex(1050))
        assertEquals(1, timeline.navigationIndex(1500))
    }

    @Test fun resumeArmsNextWithoutRewinding() {
        val timeline = ListeningTimeline()
        timeline.sentences = listOf(Sentence("One.", 0, 1000, 0.0), Sentence("Two.", 1200, 2200, 0.0))
        timeline.armAt(0)
        assertTrue(timeline.shouldPause(1040))
        timeline.armAt(1040)
        assertEquals(1, timeline.current)
        assertFalse(timeline.shouldPause(1200))
        assertTrue(timeline.shouldPause(2200))
    }
}
