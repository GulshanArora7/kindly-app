package dev.kindly.assistant.device

import dev.kindly.assistant.core.Patience
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one-breath capture driven with made-up sound and a stand-in for the name model, so only the rule for
 * when a request has finished is exercised. (The real model is covered by the clip tests in WakeWordTest.)
 */
class WakeCaptureTest {
    /** Says "Kindly" has been heard once [hitAfter] samples have been fed since the last reset. */
    private class NameAfter(private val hitAfter: Long) : NameSpotter {
        private var seen = 0L
        private var done = false
        override fun reset() { seen = 0; done = false }
        override fun accept(pcm: ShortArray, length: Int): KeywordSpotter.Hit? {
            seen += length
            if (done || seen < hitAfter) return null
            done = true
            return KeywordSpotter.Hit("kindly", hitAfter - 8000, hitAfter, 0.9f)
        }
    }

    private val slice = WakeCapture.SLICE
    private val quiet = ShortArray(slice) { if (it % 2 == 0) 40 else -40 }
    private val loud = ShortArray(slice) { if (it % 2 == 0) 6000 else -6000 }

    private class Run(val capture: WakeCapture) {
        val events = mutableListOf<WakeCapture.Event>()
        fun feed(frame: ShortArray, millis: Int) = repeat(millis / 20) { events += capture.feed(frame) }
        val request get() = events.filterIsInstance<WakeCapture.Event.Request>()
        val named get() = events.filterIsInstance<WakeCapture.Event.Named>()
    }

    /** A quiet room, then "Kindly" (one second of sound with the name heard at its end). */
    private fun named(patience: Patience): Run {
        val run = Run(WakeCapture(NameAfter(16_000), oneBreath = true, patience = patience))
        run.capture.reset()
        run.feed(quiet, 1000)
        run.feed(loud, 1000)
        assertEquals(1, run.named.size)
        return run
    }

    private fun seconds(samples: ShortArray) = samples.size / 16000.0

    @Test
    fun `a request with a pause of one and a half seconds in the middle is one request on normal`() {
        val run = named(Patience.NORMAL)
        run.feed(loud, 5000)
        run.feed(quiet, 1500)
        assertTrue("ended during the pause", run.request.isEmpty())
        run.feed(loud, 3000)
        run.feed(quiet, 2500)
        assertEquals(1, run.request.size)
        assertTrue(seconds(run.request.single().request) > 8.0)
        assertFalse(run.request.single().ranLong)
    }

    @Test
    fun `the same pause splits the request on quick`() {
        val run = named(Patience.QUICK)
        run.feed(loud, 5000)
        run.feed(quiet, 1500)
        assertEquals(1, run.request.size)
        assertTrue(seconds(run.request.single().request) < 6.5)
    }

    @Test
    fun `a short command still ends about a second after it, on normal`() {
        val run = named(Patience.NORMAL)
        run.feed(loud, 800)
        run.feed(quiet, 1000)
        assertTrue(run.request.isEmpty())
        run.feed(quiet, 200)
        assertEquals(1, run.request.size)
    }

    @Test
    fun `patient waits longer than normal for a sentence`() {
        val normal = named(Patience.NORMAL)
        normal.feed(loud, 3000)
        normal.feed(quiet, 1800)
        assertEquals(1, normal.request.size)
        val patient = named(Patience.PATIENT)
        patient.feed(loud, 3000)
        patient.feed(quiet, 1800)
        assertTrue(patient.request.isEmpty())
        patient.feed(quiet, 700)
        assertEquals(1, patient.request.size)
    }

    @Test
    fun `speech that goes on past 45 seconds is cut there and marked`() {
        val run = named(Patience.NORMAL)
        run.feed(loud, 44_000)
        assertTrue(run.request.isEmpty())
        run.feed(loud, 2000)
        assertEquals(1, run.request.size)
        assertTrue(run.request.single().ranLong)
        assertTrue(seconds(run.request.single().request) in 44.0..46.0)
    }

    @Test
    fun `quick keeps its twenty seconds`() {
        val run = named(Patience.QUICK)
        run.feed(loud, 22_000)
        assertEquals(1, run.request.size)
        assertTrue(run.request.single().ranLong)
    }

    @Test
    fun `steady speech is not mistaken for the room going loud and cut off part-way`() {
        // Sound with no dips in it used to raise the measured background until the speaker stopped counting as speaking.
        val run = named(Patience.NORMAL)
        run.feed(loud, 9000)
        assertTrue("cut during steady speech", run.request.isEmpty())
        run.feed(quiet, 2600)
        assertEquals(1, run.request.size)
        assertTrue(seconds(run.request.single().request) > 8.5)
    }

    @Test
    fun `a name with nothing after it is still reported as the name alone`() {
        val run = Run(WakeCapture(NameAfter(16_000), oneBreath = true, patience = Patience.NORMAL))
        run.capture.reset()
        run.feed(quiet, 1000)
        run.feed(loud, 600) // the name, and nothing after it
        run.feed(quiet, 2500)
        assertTrue(run.events.any { it is WakeCapture.Event.NameOnly })
        assertTrue(run.request.isEmpty())
    }
}
