package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kindly must be allowed to finish a long answer before the microphone opens, which stops the speech. */
class SpeechWaitTest {
    /** Feeds one look every step; returns how long it waited before saying it is safe to listen. */
    private fun waited(expecting: Boolean, speakingAt: (Long) -> Boolean): Long {
        val wait = SpeechWait(expecting)
        var at = 0L
        while (true) {
            at += SpeechWait.STEP_MILLIS
            if (wait.look(speakingAt(at))) return at
            assertTrue("never finished", at < SpeechWait.LONGEST_MILLIS + 1000)
        }
    }

    @Test
    fun `a long answer is heard to the end, not cut at fifteen seconds`() {
        // Speech starts after 300 ms and lasts 40 seconds.
        val done = waited(expecting = true) { it in 300..40_300 }
        assertTrue("stopped waiting at $done ms", done > 40_300)
        assertTrue(done <= 40_300 + SpeechWait.GAP_MILLIS + SpeechWait.STEP_MILLIS)
    }

    @Test
    fun `speech that is slow to begin is still waited for`() {
        // The engine is quiet for the first second, then speaks for five.
        val done = waited(expecting = true) { it in 1000..6000 }
        assertTrue("stopped waiting at $done ms", done > 6000)
    }

    @Test
    fun `the instant between two sentences does not count as the end`() {
        // Two sentences with a 200 ms gap between them.
        val done = waited(expecting = true) { it in 200..3000 || it in 3200..6000 }
        assertTrue("stopped waiting at $done ms", done > 6000)
    }

    @Test
    fun `with nothing to say the microphone opens almost at once`() {
        assertEquals(SpeechWait.GAP_MILLIS, waited(expecting = false) { false })
    }

    @Test
    fun `speech that never begins does not hold things up for long`() {
        assertEquals(SpeechWait.START_MILLIS, waited(expecting = true) { false })
    }

    @Test
    fun `a stuck engine cannot keep Kindly deaf for ever`() {
        assertEquals(SpeechWait.LONGEST_MILLIS, waited(expecting = true) { true })
    }
}
