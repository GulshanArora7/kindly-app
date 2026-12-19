package dev.kindly.assistant.core

import kotlin.math.sqrt

/**
 * Decides when someone has started and finished speaking, from the loudness of short slices of
 * microphone audio. It measures the room's background level first, so it works in a quiet room
 * and a noisy one, and it gives up if nobody speaks.
 *
 * Speech is judged against the room, not against a fixed loudness. Phones differ widely in how
 * loud their microphones record: a fixed bar that suited one phone left another deaf to a normal
 * voice, or caught only the loudest syllables and ended the recording in the middle of a sentence.
 */
class SpeechGate(
    private val frameMillis: Int = 20,
    /** The pause that ends a short command. With [patience] other than Quick, a longer request waits longer (see [Pauses]). */
    private val quietToFinishMillis: Int = 900,
    private val giveUpMillis: Int = 7000,
    private val longestMillis: Int = 25000,
    /** How far above the room's background a sound must be to count as speech. */
    private val aboveFloor: Double = 3.0,
    /** The quietest sound that can count as speech at all. */
    private val minLevel: Double = MIN_LEVEL,
    /** How patient to be with a long request. Quick, the default, is the fixed pause this class always had. */
    private val patience: Patience = Patience.QUICK,
    /** Whether [longestMillis] counts from the first word, so time spent waiting to begin is not taken off a long request. */
    private val longestFromSpeech: Boolean = false,
) {
    enum class State { WAITING, SPEAKING, FINISHED, NOTHING_HEARD }

    var state = State.WAITING
        private set

    /** When speech began and when it was last heard, in milliseconds from the start of the clip. */
    var speechStartMillis = 0
        private set
    var lastSpeechMillis = 0
        private set

    /** True when the speaker was still going at the time limit: more than was asked for. */
    var ranLong = false
        private set

    private var elapsed = 0
    private var quietRun = 0
    private var floor = 0.0
    private var floorFrames = 0
    private var loudRun = 0

    fun feed(frame: ShortArray, length: Int = frame.size): State {
        if (state == State.FINISHED || state == State.NOTHING_HEARD) return state
        elapsed += frameMillis
        val level = loudness(frame, length)

        // The first 300 ms set the background level.
        if (floorFrames * frameMillis < 300) {
            floor = (floor * floorFrames + level) / (floorFrames + 1)
            floorFrames++
            return state
        }
        // The background level can only have been overestimated (the start tone, or someone answering
        // at once, lands in those first 300 ms), so it follows any quieter moment straight down.
        if (state == State.WAITING && level < floor) floor = level
        // Once someone is speaking, the quieter parts of their words still count: the bar drops,
        // so a soft syllable or a short breath does not end the recording.
        val bar = maxOf(floor * aboveFloor, minLevel) * (if (state == State.SPEAKING) KEEP_GOING else 1.0)
        val speaking = level > bar
        loudRun = if (speaking) loudRun + 1 else 0

        when (state) {
            State.WAITING -> when {
                // A click or a knock is one slice long. Speech lasts, so it has to hold for a few.
                loudRun >= START_FRAMES -> {
                    state = State.SPEAKING
                    quietRun = 0
                    speechStartMillis = elapsed - (START_FRAMES - 1) * frameMillis
                    lastSpeechMillis = elapsed
                }
                elapsed >= giveUpMillis -> state = State.NOTHING_HEARD
            }

            State.SPEAKING -> {
                quietRun = if (speaking) 0 else quietRun + frameMillis
                if (speaking) lastSpeechMillis = elapsed
                // The longer someone has been speaking, the longer a pause has to be before it counts as the end.
                val enough = Pauses.quietMillis(lastSpeechMillis - speechStartMillis, quietToFinishMillis, patience)
                val spoken = if (longestFromSpeech) elapsed - speechStartMillis else elapsed
                if (quietRun >= enough) state = State.FINISHED
                else if (spoken >= longestMillis) {
                    ranLong = true
                    state = State.FINISHED
                }
            }

            else -> Unit
        }
        return state
    }

    private fun loudness(frame: ShortArray, length: Int): Double {
        if (length <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until length) sum += frame[i].toDouble() * frame[i]
        return sqrt(sum / length)
    }

    companion object {
        /** Just above the hiss of a silent microphone. The room's own level does the real work. */
        const val MIN_LEVEL = 110.0
        private const val KEEP_GOING = 0.6
        private const val START_FRAMES = 3

        /**
         * For a yes or no: only a voice close to the phone and clearly above the room counts, and
         * it has a few seconds to answer. Talk in the background is quieter and goes on longer.
         */
        /**
         * For "anything else?" after a task: a full request is welcome, but only from a voice close to
         * the phone, and the wait is short. A television in the room should not start a new task.
         */
        fun forFollowUp(patience: Patience = Patience.QUICK, giveUpMillis: Int = 5000) =
            SpeechGate(
                giveUpMillis = giveUpMillis, aboveFloor = 5.0, minLevel = 200.0, patience = patience,
                longestMillis = Pauses.longestMillis(oneBreath = false, patience = patience), longestFromSpeech = patience != Patience.QUICK,
            )

        /**
         * For a request: how long a pause ends it grows with how long the person has been speaking, and the
         * limit is a minute (25 seconds on Quick). The yes-or-no gate above never uses this.
         */
        fun forRequest(patience: Patience) = SpeechGate(
            longestMillis = Pauses.longestMillis(oneBreath = false, patience = patience), patience = patience, longestFromSpeech = patience != Patience.QUICK,
        )

        fun forAnswer() = SpeechGate(quietToFinishMillis = 700, longestMillis = 4500, aboveFloor = 3.5, minLevel = 150.0)
    }
}

/** Wraps raw 16-bit mono audio in a WAV file, the format transcription services accept. */
object Wav {
    fun wrap(pcm: ByteArray, sampleRate: Int): ByteArray {
        val header = ByteArray(44)
        fun text(at: Int, value: String) = value.forEachIndexed { i, c -> header[at + i] = c.code.toByte() }
        fun int(at: Int, value: Int) {
            for (i in 0..3) header[at + i] = (value shr (8 * i)).toByte()
        }
        fun short(at: Int, value: Int) {
            for (i in 0..1) header[at + i] = (value shr (8 * i)).toByte()
        }
        text(0, "RIFF"); int(4, 36 + pcm.size); text(8, "WAVE")
        text(12, "fmt "); int(16, 16); short(20, 1); short(22, 1)
        int(24, sampleRate); int(28, sampleRate * 2); short(32, 2); short(34, 16)
        text(36, "data"); int(40, pcm.size)
        return header + pcm
    }
}
