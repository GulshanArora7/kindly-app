package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The speech gate fed made-up audio: a pause in the middle of a long request, a short command, and the time limit. */
class SpeechGatePatienceTest {
    private fun quiet() = ShortArray(320) { if (it % 2 == 0) 40 else -40 }
    private fun loud() = ShortArray(320) { if (it % 2 == 0) 6000 else -6000 }
    private fun SpeechGate.feedFor(millis: Int, frame: ShortArray): SpeechGate.State {
        var state = this.state
        repeat(millis / 20) { state = feed(frame) }
        return state
    }

    private fun gate(patience: Patience) = SpeechGate.forRequest(patience).also { it.feedFor(600, quiet()) }

    @Test
    fun `a long request with a pause of one and a half seconds is one request on normal`() {
        val g = gate(Patience.NORMAL)
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(5000, loud()))
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(1500, quiet()))
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(3000, loud()))
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(2000, quiet()))
        // It ended after the second part, so both parts are in the one request.
        assertTrue(g.lastSpeechMillis - g.speechStartMillis >= 8000)
    }

    @Test
    fun `the same pause ends the request on quick, which is two requests`() {
        val g = gate(Patience.QUICK)
        g.feedFor(5000, loud())
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(1500, quiet()))
        assertTrue(g.lastSpeechMillis - g.speechStartMillis in 4500..5200)
    }

    @Test
    fun `the default gate is quick, as it always was`() {
        val g = SpeechGate()
        g.feedFor(600, quiet())
        g.feedFor(5000, loud())
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(1000, quiet()))
    }

    @Test
    fun `a short command still ends after nine hundred milliseconds on normal`() {
        val g = gate(Patience.NORMAL)
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(800, loud()))
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(860, quiet()))
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(60, quiet()))
    }

    @Test
    fun `a sentence of two or three seconds waits fourteen hundred milliseconds on normal`() {
        val g = gate(Patience.NORMAL)
        g.feedFor(2500, loud())
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(1360, quiet()))
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(60, quiet()))
    }

    @Test
    fun `patient waits one and a half times as long`() {
        val g = gate(Patience.PATIENT)
        g.feedFor(500, loud())
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(1300, quiet()))
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(100, quiet()))
        val long = gate(Patience.PATIENT)
        long.feedFor(6000, loud())
        assertEquals(SpeechGate.State.SPEAKING, long.feedFor(2800, quiet()))
        assertEquals(SpeechGate.State.FINISHED, long.feedFor(100, quiet()))
    }

    @Test
    fun `a request that runs past a minute is cut there and says so`() {
        val g = gate(Patience.NORMAL)
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(59_000, loud()))
        assertFalse(g.ranLong)
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(2000, loud()))
        assertTrue(g.ranLong)
    }

    @Test
    fun `the minute counts from the first word, not from when listening began`() {
        val g = SpeechGate.forRequest(Patience.NORMAL)
        g.feedFor(600, quiet())
        g.feedFor(5000, quiet()) // waiting to begin
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(57_000, loud()))
        assertFalse(g.ranLong)
    }

    @Test
    fun `quick keeps its twenty five seconds`() {
        val g = gate(Patience.QUICK)
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(24_000, loud()))
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(2000, loud()))
        assertTrue(g.ranLong)
    }

    @Test
    fun `finishing normally does not set ran long`() {
        val g = gate(Patience.NORMAL)
        g.feedFor(1000, loud())
        g.feedFor(1000, quiet())
        assertEquals(SpeechGate.State.FINISHED, g.state)
        assertFalse(g.ranLong)
    }

    @Test
    fun `the follow-up window waits for a long request on normal and keeps its short wait to begin`() {
        val g = SpeechGate.forFollowUp(Patience.NORMAL)
        g.feedFor(600, quiet())
        g.feedFor(5000, loud())
        assertEquals(SpeechGate.State.SPEAKING, g.feedFor(1500, quiet()))
        assertEquals(SpeechGate.State.NOTHING_HEARD, SpeechGate.forFollowUp(Patience.NORMAL).feedFor(5200, quiet()))
    }

    @Test
    fun `an answer gate is the same on every setting`() {
        val g = SpeechGate.forAnswer()
        g.feedFor(600, quiet())
        g.feedFor(700, loud())
        assertEquals(SpeechGate.State.FINISHED, g.feedFor(760, quiet()))
    }
}
