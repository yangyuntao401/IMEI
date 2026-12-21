package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class SentenceSegmenterTest {
    @Test fun splitsAtPunctuationUsingWordTimes() {
        val parts = SentenceSegmenter.split("Are you ready? Yes, I am.", 100, 3000,
            listOf(100, 400, 700, 1500, 1800, 2100))
        assertEquals(listOf("Are you ready?", "Yes, I am."), parts.map { it.text })
        assertEquals(1500L, parts[1].start)
        assertTrue(parts[0].end < parts[1].start)
    }

    @Test fun keepsAbbreviationsTogether() {
        val parts = SentenceSegmenter.split("Dr. Smith is here.", 0, 2000, emptyList())
        assertEquals(1, parts.size)
        assertEquals("Dr. Smith is here.", parts.single().text)
    }

    @Test fun handlesMissingWordTimes() {
        val parts = SentenceSegmenter.split("Hello. Goodbye.", 0, 2000, emptyList())
        assertEquals(1000L, parts[1].start)
        assertTrue(SentenceSegmenter.split("", 0, 1, emptyList()).isEmpty())
    }

    @Test fun detectsShortDependentFragments() {
        assertTrue(SentenceSegmenter.isUnfinished("Ask not."))
        assertTrue(SentenceSegmenter.isUnfinished("Because."))
        assertTrue(SentenceSegmenter.isUnfinished("And so my fellow Americans."))
        assertTrue(SentenceSegmenter.isUnfinished("And so my fellow Americans, ask not."))
        assertFalse(SentenceSegmenter.isUnfinished("No."))
        assertFalse(SentenceSegmenter.isUnfinished("Are you ready?"))
    }

    @Test fun separatesLongCoordinatedClauses() {
        val parts = SentenceSegmenter.split(
            "And so my fellow Americans, ask not what your country can do for you, ask what you can do for your country.",
            0, 10000, emptyList())
        assertEquals(2, parts.size)
        assertTrue(parts[1].text.startsWith("Ask what"))
    }

    @Test fun cutsContinuousSpeechAtClauseBoundary() {
        val words = "I wanted to leave but we had to stay and finish the work".split(' ')
        val times = words.indices.map { it * 450L }
        val cut = SentenceSegmenter.streamingCut(emptyList(), times, words, 0, 5500)
        assertTrue(cut in 3..words.size - 2)
        assertTrue(words[cut].lowercase() in setOf("but", "we", "and"))
    }

    @Test fun waitsForContextBeforeCommitting() {
        val words = "I wanted to leave but we".split(' ')
        val parts = listOf(Sentence("I wanted to leave.", 0, 900, 0.0),
            Sentence("But we", 950, 1300, 0.0, false))
        assertEquals(4, SentenceSegmenter.streamingCut(parts, emptyList(), words, 0, 1300))
        assertEquals(0, SentenceSegmenter.streamingCut(emptyList(), emptyList(), words, 0, 1300))
    }

    @Test fun alignsRevisedRecognitionBeforeTheNextCaption() {
        val committed = "we went to the store".split(' ')
        assertEquals(6, SentenceSegmenter.alignedPrefix(committed, "we all went to the store today".split(' ')))
        assertEquals(4, SentenceSegmenter.alignedPrefix(committed, "we went to store today".split(' ')))
        assertEquals(5, SentenceSegmenter.alignedPrefix(committed, "we went to a store today".split(' ')))
    }
}
