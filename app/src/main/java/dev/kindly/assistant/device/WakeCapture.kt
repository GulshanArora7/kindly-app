package dev.kindly.assistant.device

import dev.kindly.assistant.core.Patience
import dev.kindly.assistant.core.Pauses
import kotlin.math.sqrt

/**
 * Hands-free, one slice of microphone audio at a time. It watches for the name with
 * [KeywordSpotter] and, once the name is heard, keeps collecting until the speaker stops, so
 * "Kindly, open my messages" said in one breath arrives as a single request.
 *
 * To spare the battery the spotter only runs while there is something to hear; in a silent room
 * this does little more than measure loudness. Not safe to share between threads.
 */
class WakeCapture(
    private val spotter: NameSpotter,
    /** False when the request will be heard by something else (the phone's own speech service). */
    private val oneBreath: Boolean,
    /** How long a pause ends the request. Quick, the default, is the fixed 1.1 s this always used. */
    private val patience: Patience = Patience.QUICK,
) {
    sealed interface Event {
        /** Nothing to report. */
        data object None : Event

        /** The name has just been heard; the request is still being said. */
        class Named(val confidence: Float) : Event

        /** The name was said and nothing followed it. */
        data object NameOnly : Event

        /** The name and a request. [request] is the sound after the name; [whole] includes the name. */
        class Request(val whole: ShortArray, val request: ShortArray, val ranLong: Boolean = false) : Event
    }

    private var kept = ShortArray(SAMPLE_RATE * 6)
    private var filled = 0

    /** How many samples have been dropped from the front of [kept] since the spotter was last reset. */
    private var dropped = 0L

    private var floor = -1.0
    private var quietFor = 0
    private var awake = false

    private var nameStart = -1
    private var nameEnd = -1
    private var heardAt = 0
    private var lastLoud = -1

    fun reset() {
        spotter.reset()
        filled = 0
        dropped = 0
        quietFor = 0
        awake = false
        nameStart = -1
        nameEnd = -1
        lastLoud = -1
    }

    fun feed(frame: ShortArray, length: Int = frame.size): Event {
        val level = loudness(frame, length)
        // The background level falls quickly and rises slowly, so speech does not drag it up. Once the name has
        // been heard it does not rise at all while the sound is speech: a long request with few dips in it would
        // otherwise lift the level until the speaker no longer counted as speaking, and be cut off part-way.
        val bar = maxOf(floor * 2.0, MIN_LEVEL)
        floor = when {
            floor < 0 || level < floor -> level
            nameEnd >= 0 && level > bar -> floor
            else -> floor + (level - floor) * 0.01
        }
        val loud = level > maxOf(floor * 2.0, MIN_LEVEL)
        return if (nameEnd < 0) watch(frame, length, loud) else collect(frame, length, loud)
    }

    private fun watch(frame: ShortArray, length: Int, loud: Boolean): Event {
        quietFor = if (loud) 0 else quietFor + length
        if (!awake) {
            // Asleep: keep only the last moment of sound, so the start of a word is not lost on waking.
            append(frame, length)
            trimTo(PREROLL)
            if (!loud) return Event.None
            awake = true
            spotter.reset()
            dropped = 0
            val hit = spotter.accept(kept, filled)
            return if (hit != null) named(hit) else Event.None
        }
        append(frame, length)
        val hit = spotter.accept(frame, length)
        if (hit != null) return named(hit)
        if (quietFor > SLEEP_AFTER) {
            awake = false
            trimTo(PREROLL)
        } else if (filled > SAMPLE_RATE * 8) {
            val cut = filled - SAMPLE_RATE * 3
            trimTo(SAMPLE_RATE * 3)
            dropped += cut
        }
        return Event.None
    }

    private fun named(hit: KeywordSpotter.Hit): Event {
        if (!oneBreath) {
            reset()
            return Event.NameOnly
        }
        nameStart = (hit.startSample - dropped).toInt().coerceIn(0, filled)
        nameEnd = (hit.endSample - dropped).toInt().coerceIn(nameStart, filled)
        heardAt = filled
        // Words that followed the name while it was being recognised count as the request starting.
        lastLoud = -1
        var at = nameEnd + GAP_AFTER_NAME
        while (at + SLICE <= filled) {
            if (loudness(kept, SLICE, at) > maxOf(floor * 2.0, MIN_LEVEL)) lastLoud = at + SLICE
            at += SLICE
        }
        return Event.Named(hit.confidence)
    }

    private fun collect(frame: ShortArray, length: Int, loud: Boolean): Event {
        append(frame, length)
        if (loud) lastLoud = filled
        // The longer the request has gone on, the longer a pause has to be before it counts as the end.
        val spokenMillis = if (lastLoud < 0) 0 else ((lastLoud - nameEnd).coerceAtLeast(0) * 1000L / SAMPLE_RATE).toInt()
        val quietNeeded = Pauses.quietMillis(spokenMillis, QUIET_TO_FINISH_MILLIS, patience) * (SAMPLE_RATE / 1000)
        val longest = Pauses.longestMillis(oneBreath = true, patience = patience) * (SAMPLE_RATE / 1000)
        val ranLong = lastLoud >= 0 && filled - lastLoud <= quietNeeded && filled - nameEnd > longest
        val done = when {
            lastLoud < 0 -> filled - heardAt > WAIT_FOR_REQUEST
            else -> filled - lastLoud > quietNeeded || filled - nameEnd > longest
        }
        if (!done) return Event.None
        val event = if (lastLoud < 0) {
            Event.NameOnly
        } else {
            val to = minOf(filled, lastLoud + TAIL)
            val from = minOf(nameEnd + CUT_AFTER_NAME, to)
            Event.Request(kept.copyOfRange(maxOf(0, nameStart - LEAD), to), kept.copyOfRange(from, to), ranLong)
        }
        reset()
        return event
    }

    private fun append(frame: ShortArray, length: Int) {
        if (filled + length > kept.size) kept = kept.copyOf(maxOf(kept.size * 2, filled + length))
        System.arraycopy(frame, 0, kept, filled, length)
        filled += length
    }

    private fun trimTo(samples: Int) {
        if (filled <= samples) return
        System.arraycopy(kept, filled - samples, kept, 0, samples)
        filled = samples
    }

    private fun loudness(frame: ShortArray, length: Int, from: Int = 0): Double {
        if (length <= 0) return 0.0
        var sum = 0.0
        for (i in from until from + length) sum += frame[i].toDouble() * frame[i]
        return sqrt(sum / length)
    }

    companion object {
        const val SAMPLE_RATE = 16000

        /** How much audio to hand over at a time: 20 ms. */
        const val SLICE = 320
        private const val MIN_LEVEL = 120.0
        private const val PREROLL = SAMPLE_RATE * 4 / 10
        private const val SLEEP_AFTER = SAMPLE_RATE * 12 / 10
        private const val GAP_AFTER_NAME = SAMPLE_RATE / 10
        // People pause after the name and in the middle of a sentence. Shorter waits cut requests in half.
        private const val WAIT_FOR_REQUEST = SAMPLE_RATE * 18 / 10
        private const val QUIET_TO_FINISH_MILLIS = 1100
        private const val TAIL = SAMPLE_RATE / 5
        private const val LEAD = SAMPLE_RATE / 5
        private const val CUT_AFTER_NAME = 0
    }
}
