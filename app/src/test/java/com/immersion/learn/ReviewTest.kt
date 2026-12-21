package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class ReviewTest {
    private val word = VocabularyEntry("learn", "", "v", "学习", "", "", "", 1000)

    @Test fun rememberedWordsAdvanceAndForgottenWordsReset() {
        val first = word.reviewed(true, 1000)
        assertEquals(1, first.reviewStatus)
        assertEquals(86_401_000L, first.dueAt)
        val again = first.reviewed(false, 2000)
        assertEquals(0, again.reviewStatus)
        assertEquals(602_000L, again.dueAt)
    }
}
