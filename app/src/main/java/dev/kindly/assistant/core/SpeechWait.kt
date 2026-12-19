package dev.kindly.assistant.core

/**
 * Decides when Kindly has finished talking, so the microphone can open without hearing Kindly
 * itself, and without cutting it off. Opening the microphone stops the speech, so opening it
 * early ends a long answer in the middle.
 *
 * It is fed a look at the speech engine every [STEP_MILLIS]: is it speaking now?
 */
class SpeechWait(
    /** True when something was handed to the speech engine a moment ago, so speech is about to begin. */
    private val expecting: Boolean,
) {
    private var waited = 0L
    private var quiet = 0L
    private var begun = false

    /** Returns true once it is safe to listen. */
    fun look(speaking: Boolean): Boolean {
        waited += STEP_MILLIS
        if (speaking) {
            begun = true
            quiet = 0
        } else {
            quiet += STEP_MILLIS
        }
        return when {
            // Something has gone wrong with the engine. Better to listen than to wait for ever.
            waited >= LONGEST_MILLIS -> true
            // Speech takes a moment to start. Until it has, a quiet engine means "not yet", not "finished".
            expecting && !begun -> waited >= START_MILLIS
            // Between two sentences the engine is quiet for an instant; only a real gap counts as the end.
            else -> quiet >= GAP_MILLIS
        }
    }

    companion object {
        const val STEP_MILLIS = 100L
        /** How long speech may take to begin after it was asked for. */
        const val START_MILLIS = 1500L
        /** How long the engine must be quiet before the answer counts as finished. */
        const val GAP_MILLIS = 400L
        /** A long answer read aloud can take minutes. It used to be cut at fifteen seconds. */
        const val LONGEST_MILLIS = 5 * 60 * 1000L
    }
}
