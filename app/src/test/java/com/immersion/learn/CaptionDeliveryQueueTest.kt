package com.immersion.learn

import org.junit.Assert.*
import org.junit.Test

class CaptionDeliveryQueueTest {
    private fun packet(start: Long, text: String, final: Boolean = true) =
        CaptionPacket(Sentence(text, start, start + 1000, 0.0, final))

    @Test fun consecutiveConfirmedCutsCannotFlashPast() {
        val queue = CaptionDeliveryQueue()
        queue.offer(packet(0, "First complete sentence."))
        assertEquals("First complete sentence.", queue.poll(1000, false)?.sentence?.text)
        queue.offer(packet(1000, "Second complete sentence."))
        queue.offer(packet(2000, "Third complete sentence."))
        assertNull(queue.poll(1001, false))
        val firstDue = queue.nextAt
        assertNull(queue.poll(firstDue - 1, false))
        assertEquals("Second complete sentence.", queue.poll(firstDue, false)?.sentence?.text)
        assertNull(queue.poll(firstDue + 1, false))
        assertEquals("Third complete sentence.", queue.poll(queue.nextAt, false)?.sentence?.text)
    }

    @Test fun pauseHoldsTheCurrentCaptionAndResumeDrains() {
        val queue = CaptionDeliveryQueue()
        queue.offer(packet(0, "First complete sentence."))
        queue.poll(1000, false)
        queue.offer(packet(1000, "Second complete sentence."))
        assertNull(queue.poll(9000, true))
        assertEquals("First complete sentence.", queue.displayed?.text)
        assertEquals("Second complete sentence.", queue.poll(9001, false)?.sentence?.text)
    }

    @Test fun finalCanCorrectItsOwnPartialImmediately() {
        val queue = CaptionDeliveryQueue()
        queue.offer(packet(0, "We are going", false))
        queue.poll(1000, false)
        queue.offer(packet(0, "We were going home."))
        assertEquals("We were going home.", queue.poll(1100, false)?.sentence?.text)
    }
}
