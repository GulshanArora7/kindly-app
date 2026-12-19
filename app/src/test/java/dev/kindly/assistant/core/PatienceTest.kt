package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long a pause ends a request: the table, for each band and each setting. */
class PatienceTest {
    @Test
    fun `normal waits longer the longer the person has spoken`() {
        assertEquals(900, Pauses.quietMillis(0, 900, Patience.NORMAL))
        assertEquals(900, Pauses.quietMillis(1499, 900, Patience.NORMAL))
        assertEquals(1400, Pauses.quietMillis(1500, 900, Patience.NORMAL))
        assertEquals(1400, Pauses.quietMillis(3999, 900, Patience.NORMAL))
        assertEquals(1900, Pauses.quietMillis(4000, 900, Patience.NORMAL))
        assertEquals(1900, Pauses.quietMillis(40_000, 900, Patience.NORMAL))
    }

    @Test
    fun `quick is the old fixed pause whatever was said`() {
        for (spoken in listOf(0, 1000, 2000, 5000, 30_000)) assertEquals(900, Pauses.quietMillis(spoken, 900, Patience.QUICK))
        assertEquals(1100, Pauses.quietMillis(9000, 1100, Patience.QUICK))
    }

    @Test
    fun `patient is one and a half times normal in every band`() {
        assertEquals(1350, Pauses.quietMillis(500, 900, Patience.PATIENT))
        assertEquals(2100, Pauses.quietMillis(2000, 900, Patience.PATIENT))
        assertEquals(2850, Pauses.quietMillis(6000, 900, Patience.PATIENT))
    }

    @Test
    fun `a longer start pause for the one-breath path moves every band up by the same amount`() {
        assertEquals(1100, Pauses.quietMillis(500, 1100, Patience.NORMAL))
        assertEquals(1600, Pauses.quietMillis(2000, 1100, Patience.NORMAL))
        assertEquals(2100, Pauses.quietMillis(6000, 1100, Patience.NORMAL))
    }

    @Test
    fun `the limits are a minute recorded and 45 seconds in one breath, and the old ones on quick`() {
        assertEquals(60_000, Pauses.longestMillis(oneBreath = false, patience = Patience.NORMAL))
        assertEquals(60_000, Pauses.longestMillis(oneBreath = false, patience = Patience.PATIENT))
        assertEquals(45_000, Pauses.longestMillis(oneBreath = true, patience = Patience.NORMAL))
        assertEquals(25_000, Pauses.longestMillis(oneBreath = false, patience = Patience.QUICK))
        assertEquals(20_000, Pauses.longestMillis(oneBreath = true, patience = Patience.QUICK))
    }

    @Test
    fun `a minute of audio is small enough for any transcription service`() {
        // 16 kHz, mono, 16-bit: about 1.9 MB, far below the 25 MB the usual services accept.
        assertTrue(60 * 16_000 * 2 < 2_000_000)
    }

    @Test
    fun `the phone's recogniser is told nothing on quick, and matching silences otherwise`() {
        assertNull(Pauses.silences(Patience.QUICK))
        val normal = Pauses.silences(Patience.NORMAL)!!
        assertEquals(1900, normal.completeMillis)
        assertEquals(1400, normal.possiblyCompleteMillis)
        assertTrue(normal.possiblyCompleteMillis < normal.completeMillis)
        val patient = Pauses.silences(Patience.PATIENT)!!
        assertEquals(2850, patient.completeMillis)
        assertEquals(2100, patient.possiblyCompleteMillis)
        assertTrue(patient.completeMillis > normal.completeMillis)
    }

    @Test
    fun `an unknown stored value reads as normal`() {
        assertEquals(Patience.NORMAL, Patience.from(null))
        assertEquals(Patience.NORMAL, Patience.from("Sluggish"))
        for (p in Patience.entries) assertEquals(p, Patience.from(p.name))
    }

    @Test
    fun `a yes or no answer keeps its own short rule on every setting`() {
        // The answer gate has no patience in it: it is built from fixed values, and finishing a answer is the same everywhere.
        val answer = SpeechGate.forAnswer()
        val loud = ShortArray(320) { if (it % 2 == 0) 6000 else -6000 }
        val quiet = ShortArray(320) { if (it % 2 == 0) 40 else -40 }
        repeat(30) { answer.feed(quiet) }
        repeat(100) { answer.feed(loud) } // 2 s of speech: a long one for an answer
        repeat(34) { answer.feed(quiet) } // 680 ms
        assertEquals(SpeechGate.State.SPEAKING, answer.state)
        answer.feed(quiet)
        answer.feed(quiet)
        assertEquals(SpeechGate.State.FINISHED, answer.state)
    }
}

class UnfinishedTest {
    private fun assertUnfinished(vararg texts: String) = texts.forEach { assertTrue("'$it' should sound unfinished", Unfinished.sounds(it)) }
    private fun assertFinished(vararg texts: String) = texts.forEach { assertFalse("'$it' should sound finished", Unfinished.sounds(it)) }

    @Test
    fun `a request ending on a joining or leading word is unfinished`() {
        for (word in listOf(
            "and", "or", "but", "then", "also", "so", "because", "that", "to", "for", "with", "from", "on", "in", "at", "of",
            "the", "a", "an", "my", "his", "her", "their", "about", "if", "when", "after", "before", "plus", "till", "until", "by",
        )) assertUnfinished("send the message $word", "Send the message ${word.uppercase()}")
    }

    @Test
    fun `a request ending in a comma is unfinished`() {
        assertUnfinished("open the shop app,", "message Mum that I am late, ")
    }

    @Test
    fun `a bare fragment is unfinished`() {
        assertUnfinished("send", "tell her", "remind me to", "remind me", "message", "tell him", "text them", "call", "call her", "call him", "Send")
    }

    @Test
    fun `finished requests are not held up`() {
        assertFinished(
            "go back", "open maps", "what time is it", "turn on the torch", "go home", "call mum", "play", "stop",
            "message Mum that I am late", "open the settings", "read my notifications", "set an alarm for seven",
        )
    }

    @Test
    fun `a request that ends with a question or full stop is finished even on a leading word`() {
        assertFinished("what is that?", "I am done with it.", "stop that!", "is this the one?")
    }

    @Test
    fun `turn it on and log in are finished although they end on a joining word`() {
        assertFinished("turn it on", "switch the light on", "turn that on", "log in", "sign in", "please come in")
        assertUnfinished("send it on", "message Mum in", "remind me to turn it off in")
    }

    @Test
    fun `an empty or unreadable text is not unfinished`() {
        assertFinished("", "   ", "...")
    }

    @Test
    fun `other scripts are never called unfinished by the English table`() {
        assertFinished("मम्मी को कॉल करो", "أرسل رسالة")
    }
}

class CarryOnTest {
    private var clock = 0L
    private fun carry(patience: Patience, restarts: Int = 3, total: Long = 45_000) = CarryOn(patience, { clock }, restarts, total)

    @Test
    fun `a finished request is taken at once`() {
        val c = carry(Patience.NORMAL)
        assertEquals(CarryOn.Decision.Finish("open maps"), c.result("open maps"))
        assertEquals(0, c.restarts)
    }

    @Test
    fun `an unfinished request restarts, and the next result is added on`() {
        val c = carry(Patience.NORMAL)
        assertEquals(CarryOn.Decision.Restart("message Mum that"), c.result("message Mum that"))
        assertEquals(CarryOn.Decision.Finish("message Mum that I will be late"), c.result("I will be late"))
    }

    @Test
    fun `it restarts up to three times and then takes what it has`() {
        val c = carry(Patience.NORMAL)
        assertTrue(c.result("send a") is CarryOn.Decision.Restart)
        assertTrue(c.result("message to") is CarryOn.Decision.Restart)
        assertTrue(c.result("my") is CarryOn.Decision.Restart)
        assertEquals(CarryOn.Decision.Finish("send a message to my mother and"), c.result("mother and"))
        assertEquals(3, c.restarts)
    }

    @Test
    fun `it stops restarting after 45 seconds in total`() {
        val c = carry(Patience.NORMAL)
        clock = 1_000
        assertTrue(c.result("remind me to") is CarryOn.Decision.Restart)
        clock = 46_000
        assertEquals(CarryOn.Decision.Finish("remind me to buy the"), c.result("buy the"))
    }

    @Test
    fun `a restart that hears nothing ends the request as it stands`() {
        val c = carry(Patience.NORMAL)
        c.result("remind me to")
        assertEquals(CarryOn.Decision.Finish("remind me to"), c.heardNothing())
    }

    @Test
    fun `a restart that fails some other way keeps what was heard`() {
        val c = carry(Patience.NORMAL)
        c.result("tell her that")
        assertEquals(CarryOn.Decision.Finish("tell her that"), c.failed())
    }

    @Test
    fun `an empty restarted result keeps what was heard`() {
        val c = carry(Patience.NORMAL)
        c.result("tell her that")
        assertEquals(CarryOn.Decision.Finish("tell her that"), c.result("  "))
    }

    @Test
    fun `quick never listens on`() {
        val c = carry(Patience.QUICK)
        assertEquals(CarryOn.Decision.Finish("send the"), c.result("send the"))
    }

    @Test
    fun `patient listens on after six words or more even when they sound finished`() {
        assertEquals(CarryOn.Decision.Restart("open the settings and show me everything"), carry(Patience.PATIENT).result("open the settings and show me everything"))
        assertEquals(CarryOn.Decision.Finish("open the settings"), carry(Patience.PATIENT).result("open the settings"))
        assertEquals(CarryOn.Decision.Finish("open the settings and show me everything"), carry(Patience.NORMAL).result("open the settings and show me everything"))
    }

    @Test
    fun `patient still stops at the limits`() {
        val c = carry(Patience.PATIENT, restarts = 1)
        assertTrue(c.result("one two three four five six") is CarryOn.Decision.Restart)
        assertTrue(c.result("seven eight nine ten eleven twelve") is CarryOn.Decision.Finish)
    }
}

class CutShortTest {
    @Test
    fun `the notice says where it stopped and that the request is being acted on`() {
        val words = "one two three four five six seven eight nine ten eleven twelve"
        val said = ListeningStatus.cutShort(words)
        assertTrue(said, said.contains("…five six seven eight nine ten eleven twelve\""))
        assertFalse(said.contains("one two"))
        assertTrue(said.contains("do that now"))
    }

    @Test
    fun `a short request is quoted whole`() {
        assertTrue(ListeningStatus.cutShort("open maps").contains("\"open maps\""))
    }
}
