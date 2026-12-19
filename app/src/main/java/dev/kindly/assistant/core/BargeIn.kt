package dev.kindly.assistant.core

/**
 * Interrupting Kindly by voice, as plain rules. The microphone, the keyword model and the speech
 * engine live in `device`; every decision about them is made here, so it can be tested without a
 * phone.
 *
 * Only two words can interrupt: "Kindly" and "stop". Nothing else Kindly hears while it is
 * talking is looked at, and nothing is ever taken as an answer to a question.
 *
 * The danger is Kindly hearing itself. Four guards, each one a rule below:
 * a stricter threshold than when it is quiet, deafness to a sentence that itself contains one of
 * the words (and a moment after it), a short guard just after speech starts, and, when "only my
 * voice" is on, the owner's voice must be matched before anything is interrupted.
 */
object BargeIn {
    enum class Keyword { STOP, KINDLY }

    /** What the on-phone keyword model is asked to listen for while Kindly is talking. */
    val PHRASES = listOf("stop", "Kindly stop", "Kindly")

    /** Which word a phrase from the keyword model is, or null if it is neither. */
    fun keywordOf(phrase: String): Keyword? = when (phrase.trim().lowercase()) {
        "stop", "kindly stop" -> Keyword.STOP
        "kindly" -> Keyword.KINDLY
        else -> null
    }

    /** How sure the model must be of "stop" while it is quiet. This is today's value, unchanged. */
    const val QUIET_THRESHOLD = 0.2f

    /**
     * How sure it must be while Kindly is talking. Higher, because the loudspeaker is a few
     * centimetres from the microphone and a near miss is far more likely to be Kindly's own voice.
     * A starting point to tune on real phones.
     */
    const val SPEAKING_THRESHOLD = 0.35f

    /** A hit this soon after Kindly starts to speak is ignored: the start is when echo is worst. */
    const val GUARD_MS = 600L

    /** How long after a sentence containing a keyword has ended a hit is still put down to it (the model lags the sound). */
    const val TAIL_MS = 700L

    /** What the microphone should be doing right now. */
    enum class Listen {
        /** Closed. */
        NONE,

        /** Kindly is working and quiet: only "stop" counts. This is how it has always been. */
        STOP_ONLY,

        /** Kindly is talking: "Kindly" and "stop" count, under the stricter rules. */
        BARGE,
    }

    class Situation(
        /** "Interrupt Kindly by voice" is switched on. */
        val interruptOn: Boolean,
        /** "Say Kindly to start" is on: this is what lets "stop" be heard during a task. */
        val handsFree: Boolean,
        val micAllowed: Boolean,
        /** The app has the microphone to itself (recording the owner's voice). */
        val micReserved: Boolean,
        /** Kindly is already listening to the owner, with the phone's recogniser or Whisper. */
        val listeningToOwner: Boolean,
        val speaking: Boolean,
        val taskRunning: Boolean,
        val questionPending: Boolean,
        val inCall: Boolean,
        val locked: Boolean,
    )

    /** Whether to listen, and for what. Never during a call, on a locked phone, or when the microphone is taken. */
    fun listen(s: Situation): Listen = when {
        !s.micAllowed || s.micReserved || s.listeningToOwner || s.inCall || s.locked -> Listen.NONE
        // While talking, today's behaviour is silence; only the setting changes that.
        s.speaking -> if (s.interruptOn) Listen.BARGE else Listen.NONE
        s.handsFree && s.taskRunning && !s.questionPending -> Listen.STOP_ONLY
        else -> Listen.NONE
    }

    fun threshold(listen: Listen): Float = when (listen) {
        Listen.STOP_ONLY -> QUIET_THRESHOLD
        Listen.BARGE -> SPEAKING_THRESHOLD
        Listen.NONE -> Float.MAX_VALUE
    }

    /** True when speaking this text could trigger the keyword model: it has the name (or a way it is misheard) or "stop". */
    fun containsKeyword(sentence: String): Boolean =
        words(sentence).any { it in WakeWord.NAMES || it.startsWith("stop") }

    private fun words(text: String) =
        text.lowercase().replace('’', '\'').split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotBlank() }

    /**
     * Cuts what Kindly is about to say into sentences, so it is known which sentence is being
     * spoken at any moment.
     */
    fun sentences(text: String): List<String> =
        text.split(Regex("(?<=[.!?…])\\s+|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** What is being spoken at one instant. */
    class Moment(
        /** Milliseconds since this stretch of speech began. Zero when that is not known, which is the cautious answer. */
        val sinceStartMs: Long,
        /** The sentence now being spoken has a keyword in it, or one that did has only just ended. */
        val inKeywordShadow: Boolean,
    )

    /**
     * Follows what is being spoken, from the speech engine's progress calls. [now] is the clock in
     * milliseconds; it is a parameter so the rules can be tested without waiting.
     */
    class SpeechTrack(private val now: () -> Long) {
        private var runStartedAt: Long? = null
        private var sentenceHasKeyword = false
        private var speakingNow = false
        private var keywordEndedAt: Long? = null

        /** A sentence has begun. [first] is true for the first of a new piece of speech. */
        @Synchronized
        fun started(sentence: String, first: Boolean) {
            if (first || runStartedAt == null) {
                runStartedAt = now()
                keywordEndedAt = null
            }
            speakingNow = true
            sentenceHasKeyword = containsKeyword(sentence)
        }

        /** The sentence ended, or was cut off. */
        @Synchronized
        fun ended() {
            if (speakingNow && sentenceHasKeyword) keywordEndedAt = now()
            speakingNow = false
            sentenceHasKeyword = false
        }

        /** Speech is over, or was stopped; forgets the run, but keeps the shadow of a last keyword sentence. */
        @Synchronized
        fun finished() {
            ended()
            runStartedAt = null
        }

        @Synchronized
        fun moment(): Moment {
            val t = now()
            val shadow = sentenceHasKeyword || keywordEndedAt?.let { t - it < TAIL_MS } == true
            return Moment(runStartedAt?.let { t - it } ?: 0L, shadow)
        }
    }

    /** A hit by the keyword model: which word, and how sure it was. */
    class Hit(val keyword: Keyword, val confidence: Float)

    /**
     * Whether a hit counts at all, before any voice check. While talking it must clear the
     * stricter threshold, must not fall in the guard just after speech starts, and must not fall
     * in a sentence of Kindly's own that contains one of the words.
     */
    fun counts(listen: Listen, hit: Hit, moment: Moment): Boolean {
        if (listen == Listen.NONE) return false
        if (hit.confidence < threshold(listen)) return false
        if (listen == Listen.BARGE) {
            if (moment.sinceStartMs < GUARD_MS) return false
            if (moment.inKeywordShadow) return false
        }
        return true
    }

    /** What a hit that counts does. */
    enum class Action {
        IGNORE,

        /** Stop talking and nothing else. Anything waiting to listen (an answer, "anything else?") carries on by itself. */
        STOP_SPEECH,

        /** Stop talking and start listening for a new request. */
        STOP_SPEECH_AND_LISTEN,

        /** Stop talking, stop the task, and end the conversation. */
        STOP_EVERYTHING,
    }

    fun action(
        listen: Listen, keyword: Keyword, taskRunning: Boolean, questionPending: Boolean,
        /** Something is already about to listen: the answer to a question, or "anything else?" after a task. */
        listenFollows: Boolean,
    ): Action = when (listen) {
        Listen.NONE -> Action.IGNORE
        Listen.STOP_ONLY -> if (keyword == Keyword.STOP) Action.STOP_EVERYTHING else Action.IGNORE
        Listen.BARGE -> when {
            // Interrupting a question only silences it. It is never an answer, and "stop" does not
            // cancel the task here: the owner says it again as the answer, and that is read as a no.
            questionPending -> Action.STOP_SPEECH
            keyword == Keyword.STOP -> Action.STOP_EVERYTHING
            // A task has the screen; a second request cannot start until it ends.
            taskRunning || listenFollows -> Action.STOP_SPEECH
            else -> Action.STOP_SPEECH_AND_LISTEN
        }
    }

    /** The result of comparing the sound around a hit with the owner's voiceprint. */
    enum class Speaker { OWNER, STRANGER, TOO_SHORT, NOT_READY }

    /**
     * Whether the voice must be checked before this hit interrupts. Only while Kindly is talking:
     * stopping a task during silence is as it always was. That keeps "stop" dependable when it
     * matters, at the cost that a television could still stop a task between sentences.
     */
    fun needsVoiceCheck(listen: Listen, voiceLockOn: Boolean): Boolean = voiceLockOn && listen == Listen.BARGE

    /**
     * A hit too short to check is not accepted, the same rule as a spoken yes: only a clear match
     * with the owner lets it through.
     */
    fun voiceAllows(needed: Boolean, speaker: Speaker?): Boolean = !needed || speaker == Speaker.OWNER
}
