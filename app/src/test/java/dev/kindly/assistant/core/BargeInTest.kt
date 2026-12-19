package dev.kindly.assistant.core

import dev.kindly.assistant.core.BargeIn.Action
import dev.kindly.assistant.core.BargeIn.Keyword
import dev.kindly.assistant.core.BargeIn.Listen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules for interrupting Kindly by voice. No microphone: only the decisions. */
class BargeInTest {
    private fun situation(
        interruptOn: Boolean = true, handsFree: Boolean = true, micAllowed: Boolean = true, micReserved: Boolean = false,
        listeningToOwner: Boolean = false, speaking: Boolean = false, taskRunning: Boolean = false, questionPending: Boolean = false,
        inCall: Boolean = false, locked: Boolean = false,
    ) = BargeIn.Situation(interruptOn, handsFree, micAllowed, micReserved, listeningToOwner, speaking, taskRunning, questionPending, inCall, locked)

    // ---- Whether to listen ----

    @Test
    fun `while Kindly talks, it listens only when interrupting by voice is on`() {
        assertEquals(Listen.BARGE, BargeIn.listen(situation(speaking = true)))
        assertEquals(Listen.BARGE, BargeIn.listen(situation(speaking = true, taskRunning = true)))
        assertEquals(Listen.BARGE, BargeIn.listen(situation(speaking = true, questionPending = true)))
        // Hands-free off does not matter: it is its own switch.
        assertEquals(Listen.BARGE, BargeIn.listen(situation(speaking = true, handsFree = false)))
        assertEquals(Listen.NONE, BargeIn.listen(situation(speaking = true, interruptOn = false)))
        assertEquals(Listen.NONE, BargeIn.listen(situation(speaking = true, interruptOn = false, taskRunning = true)))
    }

    @Test
    fun `nothing listens in a call, on a locked phone, without the microphone, or when it is taken`() {
        for (speaking in listOf(true, false)) {
            val busy = situation(speaking = speaking, taskRunning = true)
            assertEquals(Listen.NONE, BargeIn.listen(situation(speaking = speaking, taskRunning = true, inCall = true)))
            assertEquals(Listen.NONE, BargeIn.listen(situation(speaking = speaking, taskRunning = true, locked = true)))
            assertEquals(Listen.NONE, BargeIn.listen(situation(speaking = speaking, taskRunning = true, micAllowed = false)))
            assertEquals(Listen.NONE, BargeIn.listen(situation(speaking = speaking, taskRunning = true, micReserved = true)))
            assertEquals(Listen.NONE, BargeIn.listen(situation(speaking = speaking, taskRunning = true, listeningToOwner = true)))
            assertTrue(BargeIn.listen(busy) != Listen.NONE)
        }
    }

    @Test
    fun `in silence it is today's behaviour exactly - stop is heard during a task under hands-free, nothing else`() {
        assertEquals(Listen.STOP_ONLY, BargeIn.listen(situation(taskRunning = true)))
        // The setting makes no difference in silence.
        assertEquals(Listen.STOP_ONLY, BargeIn.listen(situation(taskRunning = true, interruptOn = false)))
        assertEquals(Listen.NONE, BargeIn.listen(situation(taskRunning = true, handsFree = false)))
        assertEquals(Listen.NONE, BargeIn.listen(situation(taskRunning = false)))
        // A pending question is answered by voice or by tap, not by the stop listener.
        assertEquals(Listen.NONE, BargeIn.listen(situation(taskRunning = true, questionPending = true)))
    }

    @Test
    fun `the setting off and nothing speaking is the old stop listener, whatever else is true`() {
        for (hands in listOf(true, false)) for (task in listOf(true, false)) for (question in listOf(true, false)) {
            val old = hands && task && !question
            val now = BargeIn.listen(situation(interruptOn = false, handsFree = hands, taskRunning = task, questionPending = question))
            assertEquals(if (old) Listen.STOP_ONLY else Listen.NONE, now)
        }
    }

    // ---- Threshold ----

    @Test
    fun `while talking the model must be surer than while quiet, and quiet is today's value`() {
        assertEquals(0.2f, BargeIn.threshold(Listen.STOP_ONLY))
        assertTrue(BargeIn.threshold(Listen.BARGE) > BargeIn.threshold(Listen.STOP_ONLY))
        assertFalse(BargeIn.counts(Listen.NONE, BargeIn.Hit(Keyword.STOP, 1f), BargeIn.Moment(10_000, false)))
    }

    @Test
    fun `a hit between the two thresholds counts in silence but not while Kindly talks`() {
        val mid = (BargeIn.QUIET_THRESHOLD + BargeIn.SPEAKING_THRESHOLD) / 2
        val later = BargeIn.Moment(5_000, false)
        assertTrue(BargeIn.counts(Listen.STOP_ONLY, BargeIn.Hit(Keyword.STOP, mid), later))
        assertFalse(BargeIn.counts(Listen.BARGE, BargeIn.Hit(Keyword.STOP, mid), later))
        assertTrue(BargeIn.counts(Listen.BARGE, BargeIn.Hit(Keyword.STOP, BargeIn.SPEAKING_THRESHOLD), later))
        assertTrue(BargeIn.counts(Listen.BARGE, BargeIn.Hit(Keyword.KINDLY, 0.9f), later))
    }

    // ---- The guard after speech starts, and Kindly's own words ----

    @Test
    fun `a hit just after Kindly starts to speak is ignored`() {
        val hit = BargeIn.Hit(Keyword.STOP, 0.9f)
        assertFalse(BargeIn.counts(Listen.BARGE, hit, BargeIn.Moment(0, false)))
        assertFalse(BargeIn.counts(Listen.BARGE, hit, BargeIn.Moment(BargeIn.GUARD_MS - 1, false)))
        assertTrue(BargeIn.counts(Listen.BARGE, hit, BargeIn.Moment(BargeIn.GUARD_MS, false)))
        // The guard is only for talking time.
        assertTrue(BargeIn.counts(Listen.STOP_ONLY, hit, BargeIn.Moment(0, false)))
    }

    @Test
    fun `a sentence with the name, a way it is misheard, or stop in it is a keyword sentence`() {
        for (s in listOf(
            "I will stop the music.", "Kindly confirm this.", "Please say Kindley again", "Stopping now", "It stopped.",
            "Shall I STOP?", "Kindle is open", "Say it, Kindly, or stay quiet",
        )) assertTrue(s, BargeIn.containsKeyword(s))
        for (s in listOf(
            "Opening the messages app.", "Sent. Anything else?", "I found three results.", "That is a bus stand", "", "Done, it is a kind thing",
        )) assertFalse(s, BargeIn.containsKeyword(s))
    }

    private class Clock(var at: Long = 1_000) { fun now() = at }

    @Test
    fun `Kindly saying stop does not stop itself, while it says it and for a moment after`() {
        val clock = Clock()
        val track = BargeIn.SpeechTrack(clock::now)
        track.started("I will stop the music.", first = true)
        clock.at += 2_000
        // Well past the guard, but the sentence itself says stop.
        assertTrue(track.moment().inKeywordShadow)
        assertFalse(BargeIn.counts(Listen.BARGE, BargeIn.Hit(Keyword.STOP, 0.95f), track.moment()))
        track.ended()
        clock.at += BargeIn.TAIL_MS - 1
        assertTrue(track.moment().inKeywordShadow)
        clock.at += 1
        assertFalse(track.moment().inKeywordShadow)
        assertTrue(BargeIn.counts(Listen.BARGE, BargeIn.Hit(Keyword.STOP, 0.95f), track.moment()))
    }

    @Test
    fun `an ordinary sentence leaves no shadow, and the next sentence is judged on its own`() {
        val clock = Clock()
        val track = BargeIn.SpeechTrack(clock::now)
        track.started("Opening the messages.", first = true)
        clock.at += 1_500
        assertFalse(track.moment().inKeywordShadow)
        assertEquals(1_500L, track.moment().sinceStartMs)
        track.ended()
        // A second sentence continues the same piece of speech: the guard does not start over.
        clock.at += 100
        track.started("Say Kindly to stop me.", first = false)
        assertEquals(1_600L, track.moment().sinceStartMs)
        assertTrue(track.moment().inKeywordShadow)
        track.ended()
        clock.at += 100
        track.started("Done.", first = false)
        // The earlier sentence's keyword is still ringing in the room.
        assertTrue(track.moment().inKeywordShadow)
        clock.at += BargeIn.TAIL_MS
        assertFalse(track.moment().inKeywordShadow)
    }

    @Test
    fun `a new piece of speech starts the guard again and forgets the old shadow`() {
        val clock = Clock()
        val track = BargeIn.SpeechTrack(clock::now)
        track.started("Say stop.", first = true)
        track.ended()
        clock.at += 50
        track.started("Sent.", first = true)
        assertFalse(track.moment().inKeywordShadow)
        assertEquals(0L, track.moment().sinceStartMs)
    }

    @Test
    fun `when nothing is known about what is being spoken, the cautious answer is given`() {
        val track = BargeIn.SpeechTrack(Clock()::now)
        assertEquals(0L, track.moment().sinceStartMs)
        track.started("Hello.", first = true)
        track.finished()
        assertEquals(0L, track.moment().sinceStartMs)
        assertFalse(BargeIn.counts(Listen.BARGE, BargeIn.Hit(Keyword.STOP, 1f), track.moment()))
    }

    @Test
    fun `speech is cut into sentences the way it is spoken`() {
        assertEquals(listOf("Opening Messages.", "Who is it for?", "Sam!"), BargeIn.sentences("Opening Messages. Who is it for? Sam!"))
        assertEquals(listOf("One", "Two"), BargeIn.sentences("One\n\nTwo"))
        assertEquals(listOf("No full stop here"), BargeIn.sentences("  No full stop here "))
        assertEquals(listOf("Version 2.5 is out."), BargeIn.sentences("Version 2.5 is out."))
        assertTrue(BargeIn.sentences("   ").isEmpty())
    }

    // ---- The model's phrases ----

    @Test
    fun `the phrases map to the two words, and nothing else is a word`() {
        assertEquals(Keyword.STOP, BargeIn.keywordOf("stop"))
        assertEquals(Keyword.STOP, BargeIn.keywordOf("Kindly stop"))
        assertEquals(Keyword.KINDLY, BargeIn.keywordOf("Kindly"))
        assertEquals(Keyword.KINDLY, BargeIn.keywordOf(" kindly "))
        assertNull(BargeIn.keywordOf("go home"))
        assertEquals(setOf("stop", "Kindly stop", "Kindly"), BargeIn.PHRASES.toSet())
    }

    // ---- What a hit does ----

    private fun act(listen: Listen, keyword: Keyword, task: Boolean = false, question: Boolean = false, follows: Boolean = false) =
        BargeIn.action(listen, keyword, task, question, follows)

    @Test
    fun `stop while Kindly talks ends everything, a task included`() {
        assertEquals(Action.STOP_EVERYTHING, act(Listen.BARGE, Keyword.STOP))
        assertEquals(Action.STOP_EVERYTHING, act(Listen.BARGE, Keyword.STOP, task = true))
        assertEquals(Action.STOP_EVERYTHING, act(Listen.STOP_ONLY, Keyword.STOP, task = true))
    }

    @Test
    fun `Kindly while Kindly talks silences it and starts listening, unless something is already about to listen`() {
        assertEquals(Action.STOP_SPEECH_AND_LISTEN, act(Listen.BARGE, Keyword.KINDLY))
        // A task is under way: a new request cannot start until it ends.
        assertEquals(Action.STOP_SPEECH, act(Listen.BARGE, Keyword.KINDLY, task = true))
        // "Anything else?" is about to be listened for by itself; a second listener would clash with it.
        assertEquals(Action.STOP_SPEECH, act(Listen.BARGE, Keyword.KINDLY, follows = true))
    }

    @Test
    fun `interrupting a permission question only silences it, whichever word was said`() {
        assertEquals(Action.STOP_SPEECH, act(Listen.BARGE, Keyword.KINDLY, task = true, question = true))
        assertEquals(Action.STOP_SPEECH, act(Listen.BARGE, Keyword.STOP, task = true, question = true))
        assertEquals(Action.STOP_SPEECH, act(Listen.BARGE, Keyword.KINDLY, question = true))
        // None of the actions is an answer: there is no yes or no among them.
        assertTrue(Action.entries.none { it.name.contains("YES") || it.name.contains("ANSWER") })
    }

    @Test
    fun `a hit that is not for the current mode does nothing`() {
        assertEquals(Action.IGNORE, act(Listen.STOP_ONLY, Keyword.KINDLY, task = true))
        assertEquals(Action.IGNORE, act(Listen.NONE, Keyword.STOP))
        assertEquals(Action.IGNORE, act(Listen.NONE, Keyword.KINDLY))
    }

    @Test
    fun `a hit never makes a yes - the yes and no rules are untouched`() {
        // What a person says as an answer is still read by YesNo, and "stop" is still a no there.
        assertEquals(false, YesNo.parse("stop"))
        assertNull(YesNo.parse("kindly"))
        assertEquals(true, YesNo.parse("yes please go ahead"))
    }

    // ---- Only my voice ----

    @Test
    fun `with the voice check on, only a clear match with the owner lets an interruption through`() {
        val needed = BargeIn.needsVoiceCheck(Listen.BARGE, voiceLockOn = true)
        assertTrue(needed)
        assertTrue(BargeIn.voiceAllows(needed, BargeIn.Speaker.OWNER))
        // Someone else, a television, too short to tell, or no voiceprint set up: nothing is interrupted.
        assertFalse(BargeIn.voiceAllows(needed, BargeIn.Speaker.STRANGER))
        assertFalse(BargeIn.voiceAllows(needed, BargeIn.Speaker.TOO_SHORT))
        assertFalse(BargeIn.voiceAllows(needed, BargeIn.Speaker.NOT_READY))
        assertFalse(BargeIn.voiceAllows(needed, null))
    }

    @Test
    fun `with the voice check off, nothing is checked`() {
        val needed = BargeIn.needsVoiceCheck(Listen.BARGE, voiceLockOn = false)
        assertFalse(needed)
        for (speaker in listOf(null) + BargeIn.Speaker.entries) assertTrue(BargeIn.voiceAllows(needed, speaker))
    }

    @Test
    fun `stopping in silence is not voice checked, as it always was`() {
        assertFalse(BargeIn.needsVoiceCheck(Listen.STOP_ONLY, voiceLockOn = true))
        assertFalse(BargeIn.needsVoiceCheck(Listen.NONE, voiceLockOn = true))
    }

    // ---- The whole path, as the listener runs it ----

    /** What happens to a hit, start to end, with a failing voice. */
    private fun outcome(
        s: BargeIn.Situation, keyword: Keyword, confidence: Float, moment: BargeIn.Moment, lockOn: Boolean, speaker: BargeIn.Speaker?,
    ): Action {
        val listen = BargeIn.listen(s)
        if (!BargeIn.counts(listen, BargeIn.Hit(keyword, confidence), moment)) return Action.IGNORE
        if (!BargeIn.voiceAllows(BargeIn.needsVoiceCheck(listen, lockOn), speaker)) return Action.IGNORE
        return BargeIn.action(listen, keyword, s.taskRunning, s.questionPending, false)
    }

    @Test
    fun `with the voice check on and a failing voice nothing is interrupted, in every state`() {
        val later = BargeIn.Moment(5_000, false)
        for (task in listOf(true, false)) for (question in listOf(true, false)) for (word in Keyword.entries) {
            val s = situation(speaking = true, taskRunning = task, questionPending = question)
            assertEquals(Action.IGNORE, outcome(s, word, 0.9f, later, lockOn = true, speaker = BargeIn.Speaker.STRANGER))
            assertEquals(Action.IGNORE, outcome(s, word, 0.9f, later, lockOn = true, speaker = BargeIn.Speaker.TOO_SHORT))
            assertNotIgnored(outcome(s, word, 0.9f, later, lockOn = true, speaker = BargeIn.Speaker.OWNER))
        }
    }

    private fun assertNotIgnored(action: Action) = assertTrue(action != Action.IGNORE)

    @Test
    fun `a television saying stop during a spoken question does nothing, and neither does its own sentence`() {
        val s = situation(speaking = true, taskRunning = true, questionPending = true)
        assertEquals(Action.IGNORE, outcome(s, Keyword.STOP, 0.9f, BargeIn.Moment(5_000, false), lockOn = true, speaker = BargeIn.Speaker.STRANGER))
        // Kindly's own question says "stop": Do you want me to stop the alarm? Its own voice is never a hit.
        assertEquals(Action.IGNORE, outcome(s, Keyword.STOP, 0.99f, BargeIn.Moment(5_000, true), lockOn = false, speaker = null))
    }

    @Test
    fun `Kindly saying a sentence with stop in it cannot stop the task, even with a perfect score`() {
        val s = situation(speaking = true, taskRunning = true)
        assertEquals(Action.IGNORE, outcome(s, Keyword.STOP, 1f, BargeIn.Moment(3_000, true), lockOn = false, speaker = null))
        assertEquals(Action.STOP_EVERYTHING, outcome(s, Keyword.STOP, 1f, BargeIn.Moment(3_000, false), lockOn = false, speaker = null))
    }

    @Test
    fun `in a call or on a locked phone a hit is ignored`() {
        val later = BargeIn.Moment(5_000, false)
        assertEquals(Action.IGNORE, outcome(situation(speaking = true, inCall = true), Keyword.STOP, 1f, later, false, null))
        assertEquals(Action.IGNORE, outcome(situation(speaking = true, locked = true), Keyword.KINDLY, 1f, later, false, null))
    }

    @Test
    fun `with the setting off a hit while talking is ignored, so speech is never interrupted`() {
        val later = BargeIn.Moment(5_000, false)
        assertEquals(Action.IGNORE, outcome(situation(interruptOn = false, speaking = true, taskRunning = true), Keyword.STOP, 1f, later, false, null))
    }

    @Test
    fun `with the setting off, stop during a task in silence still stops it`() {
        val s = situation(interruptOn = false, taskRunning = true)
        assertEquals(Action.STOP_EVERYTHING, outcome(s, Keyword.STOP, 0.25f, BargeIn.Moment(0, false), lockOn = true, speaker = null))
    }
}

/** What the screen says while words are being worked out. */
class ListeningStatusTest {

    @Test
    fun `the final words are shown as heard`() {
        assertEquals("Heard: call Sam", ListeningStatus.heard("call Sam"))
    }

    @Test
    fun `a notice is never a yes, a no or a request`() {
        assertNull(YesNo.parse(ListeningStatus.CHECKING))
        assertNull(YesNo.parse(ListeningStatus.WORKING))
        assertNull(WakeWord.match(ListeningStatus.CHECKING))
    }
}
