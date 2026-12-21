package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class TranslationPhrasesTest {
    @Test fun recognizesAddressAtBeginning() {
        val address = TranslationPhrases.extract("And so my fellow Americans, ask not what you know.")
        assertEquals("因此，美国同胞们", address?.prefix)
        assertEquals("ask not what you know.", address?.remainder)
    }

    @Test fun leavesUnrelatedTextAlone() {
        assertNull(TranslationPhrases.extract("I met my friends yesterday."))
        assertNull(TranslationPhrases.extract("My friendship matters."))
    }
}
