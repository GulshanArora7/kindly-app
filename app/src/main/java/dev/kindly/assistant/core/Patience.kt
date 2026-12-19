package dev.kindly.assistant.core

/**
 * How long Kindly waits while the owner speaks a request. People pause to think in the middle of a
 * long request for a second or more; a wait that suits "go back" cuts them off. The owner picks one
 * of three, in Voice settings. It never applies to a yes or no answer, which keeps its own short rule.
 */
enum class Patience(val label: String, val blurb: String) {
    /** The waits Kindly used before this setting existed, exactly. */
    QUICK("Quick", "Ends as soon as you pause. Best for short commands."),
    NORMAL("Normal", "Short commands end quickly; a long request gets more room to pause."),
    PATIENT("Patient", "Waits longer still, and listens on after most requests, so you can pause to think."),
    ;

    companion object {
        /** An unknown or missing stored value reads as the default. */
        fun from(name: String?): Patience = entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

/** The rules for how long a pause ends a request, and how long a request may run. Pure, so it is tested without a phone. */
object Pauses {
    /** Up to this much speech counts as a short command. */
    const val SHORT_SPEECH_MILLIS = 1500

    /** Up to this much counts as a sentence; more is a long request. */
    const val SENTENCE_MILLIS = 4000

    /**
     * How long a quiet stretch ends the request, given how long the person has been speaking ([spokenMillis],
     * from the first word to the last one heard) and the [base] pause for a short command on this listening path.
     * Normal adds half a second for a sentence and a full second for a long request; Patient is one and a half
     * times that; Quick is [base] whatever was said.
     */
    fun quietMillis(spokenMillis: Int, base: Int, patience: Patience): Int {
        val normal = base + when {
            spokenMillis < SHORT_SPEECH_MILLIS -> 0
            spokenMillis < SENTENCE_MILLIS -> 500
            else -> 1000
        }
        return when (patience) {
            Patience.QUICK -> base
            Patience.NORMAL -> normal
            Patience.PATIENT -> normal * 3 / 2
        }
    }

    /**
     * The longest one request may run. Quick keeps the old limits (25 s recorded, 20 s in one breath). The new
     * limits are far below what transcription accepts: 60 s of 16 kHz mono 16-bit audio is about 1.9 MB.
     */
    fun longestMillis(oneBreath: Boolean, patience: Patience): Int = when {
        patience == Patience.QUICK -> if (oneBreath) 20_000 else 25_000
        oneBreath -> 45_000
        else -> 60_000
    }

    /** What to tell the phone's own recogniser, which decides for itself when someone has finished. */
    data class Silences(val completeMillis: Int, val possiblyCompleteMillis: Int, val minimumMillis: Int)

    /** Null for Quick: the phone's own defaults apply, as before. Many phones ignore these, so stitching backs them up. */
    fun silences(patience: Patience): Silences? = when (patience) {
        Patience.QUICK -> null
        // The long-request value is used for "complete", the sentence one for "possibly complete".
        Patience.NORMAL -> Silences(quietMillis(SENTENCE_MILLIS, 900, patience), quietMillis(SHORT_SPEECH_MILLIS, 900, patience), 900)
        Patience.PATIENT -> Silences(quietMillis(SENTENCE_MILLIS, 900, patience), quietMillis(SHORT_SPEECH_MILLIS, 900, patience), 1350)
    }
}
