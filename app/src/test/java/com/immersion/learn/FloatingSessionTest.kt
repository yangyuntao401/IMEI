package com.immersion.learn

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class FloatingSessionTest {
    @After fun reset() {
        FloatingSession.reset()
        FloatingCaptions.clear()
    }

    @Test fun learningAndLanguageCanBeToggledIndependently() {
        FloatingSession.update { FloatingState(running = true, expanded = true) }
        FloatingSession.update { it.copy(learning = true, bilingual = true) }
        assertTrue(FloatingSession.state.value.learning)
        assertTrue(FloatingSession.state.value.bilingual)
        FloatingSession.update { it.copy(expanded = false, learning = false) }
        assertTrue(FloatingSession.state.value.running)
        assertTrue(FloatingSession.state.value.bilingual)
        assertFalse(FloatingSession.state.value.learning)
        FloatingSession.reset()
        assertFalse(FloatingSession.state.value.running)
    }

    @Test fun clearsCaptionWhenSessionEnds() {
        FloatingCaptions.publish(FloatingCaption("Hello.", "你好。"))
        assertEquals("你好。", FloatingCaptions.state.value.chinese)
        FloatingCaptions.clear()
        assertEquals(FloatingCaption(), FloatingCaptions.state.value)
    }
}
