package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class CaptionStabilityTest {
    private fun sentence(text: String, start: Long = 0, final: Boolean = false) =
        Sentence(text, start, start + 2000, 0.0, final)

    @Test fun holdsCaptionDuringPauseAndRejectsLatePartials() {
        val display = CaptionStability()
        val final = sentence("This is a sentence.", final = true)
        assertTrue(display.accept(final, 1000, false))
        assertFalse(display.accept(sentence("This is a"), 5000, true))
        assertFalse(display.accept(sentence("Another short fragment", 2500), 6000, true))
        assertEquals(final, display.displayed)
        assertTrue(display.accept(sentence("Next complete sentence.", 2500, true), 7000, true))
        assertFalse(display.accept(final, 8000, false))
    }

    @Test fun throttlesRevisionsAndAllowsFinalCorrection() {
        val display = CaptionStability()
        assertTrue(display.accept(sentence("We are going"), 1000, false))
        assertFalse(display.accept(sentence("We are going home"), 1200, false))
        assertFalse(display.accept(sentence("We were going home"), 2500, false))
        assertTrue(display.accept(sentence("We were going home.", final = true), 2600, true))
        display.reset()
        assertNull(display.displayed)
    }

    @Test fun comparesSpeakerEmbeddingsSafely() {
        assertEquals(1.0, SpeakerChangeDetector.cosine(floatArrayOf(1f, 0f), floatArrayOf(2f, 0f)), 0.001)
        assertEquals(0.0, SpeakerChangeDetector.cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 0.001)
        assertEquals(1.0, SpeakerChangeDetector.cosine(floatArrayOf(0f), floatArrayOf(0f)), 0.001)
        assertTrue(SpeakerChangeDetector.isChange(.19, .36, .01))
        assertFalse(SpeakerChangeDetector.isChange(.49, .57, .35))
    }
}
