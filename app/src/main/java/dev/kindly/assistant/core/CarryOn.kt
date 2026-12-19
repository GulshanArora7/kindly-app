package dev.kindly.assistant.core

/**
 * Whether a request sounds as if the speaker was about to say more. Phones' recognisers often end on a
 * short pause, so a request cut mid-sentence arrives as a final result. Conservative on purpose: a
 * finished request must never be held up, so only clear signs count.
 */
object Unfinished {
    /** Words a sentence cannot end on: they join or lead into what comes next. */
    private val LEADING = setOf(
        "and", "or", "but", "then", "also", "so", "because", "that", "to", "for", "with", "from", "on", "in", "at", "of",
        "the", "a", "an", "my", "his", "her", "their", "about", "if", "when", "after", "before", "plus", "till", "until", "by",
    )

    /** "turn it on", "switch the light on", "log in": these end on "on" or "in" and are finished. */
    private val PHRASAL_VERBS = setOf("turn", "switch", "log", "sign", "plug", "come", "go", "put", "hang")
    private val PHRASAL_ENDS = setOf("on", "in")

    /**
     * Verbs that need something after them. Said alone, or with only "me/him/her/them/us/you", the request is not
     * complete. Verbs that are whole
     * commands on their own, like "play" and "stop", are not here.
     */
    private val NEEDS_MORE = setOf(
        "send", "tell", "remind", "message", "text", "email", "ask", "write", "say", "find", "search", "look", "book", "order",
        "buy", "call", "show", "add", "set", "make", "reply", "forward", "share",
    )
    private val PRONOUNS = setOf("me", "him", "her", "them", "us", "you")

    private val WORD = Regex("[\\p{L}\\p{N}']+")

    fun sounds(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val last = trimmed.last()
        if (last == '?' || last == '!' || last == '.') return false
        if (last == ',') return true
        val words = WORD.findAll(trimmed.lowercase()).map { it.value.trim('\'') }.filter { it.isNotEmpty() }.toList()
        if (words.isEmpty()) return false
        val end = words.last()
        if (end in LEADING) {
            return !(end in PHRASAL_ENDS && words.take(3).any { it in PHRASAL_VERBS })
        }
        // A verb with nothing after it, or only a pronoun: "send", "tell her", "remind me".
        if (words.first() in NEEDS_MORE && (words.size == 1 || (words.size == 2 && words[1] in PRONOUNS))) return true
        return false
    }

    /** How many words the text has. */
    fun wordCount(text: String): Int = WORD.findAll(text).count()
}

/**
 * Joins several results of the phone's recogniser into one request, and decides after each whether to
 * listen on or take what has been said. Pure: results in, decision out. The restarted listen is quiet
 * (no tone) and the words so far stay on screen; that is the caller's part.
 *
 * Never applied to a yes or no answer. Quick never listens on: it is the old behaviour.
 */
class CarryOn(
    private val patience: Patience,
    private val now: () -> Long,
    private val maxRestarts: Int = MAX_RESTARTS,
    private val maxTotalMillis: Long = MAX_TOTAL_MILLIS,
) {
    sealed interface Decision {
        /** Listen again at once, without the start tone. [soFar] stays on screen. */
        data class Restart(val soFar: String) : Decision

        /** Take the request as it stands. */
        data class Finish(val text: String) : Decision
    }

    private val startedAt = now()
    var restarts = 0
        private set
    var soFar = ""
        private set

    /** A final result arrived. */
    fun result(text: String): Decision {
        val said = text.trim()
        if (said.isEmpty()) return Decision.Finish(soFar)
        soFar = if (soFar.isEmpty()) said else "$soFar $said"
        if (patience == Patience.QUICK) return Decision.Finish(soFar)
        if (restarts >= maxRestarts || now() - startedAt >= maxTotalMillis) return Decision.Finish(soFar)
        val more = Unfinished.sounds(soFar) || (patience == Patience.PATIENT && Unfinished.wordCount(soFar) >= PATIENT_WORDS)
        if (!more) return Decision.Finish(soFar)
        restarts++
        return Decision.Restart(soFar)
    }

    /** The restarted listen heard nothing (no match, or a timeout): the request stands as it is, with no error. */
    fun heardNothing(): Decision = Decision.Finish(soFar)

    /** The restarted listen failed some other way: keep what was heard rather than lose it. */
    fun failed(): Decision = Decision.Finish(soFar)

    companion object {
        const val MAX_RESTARTS = 3
        const val MAX_TOTAL_MILLIS = 45_000L

        /** With Patient, a request this long is listened on after even when it sounds finished. */
        const val PATIENT_WORDS = 6

        /** How long a restarted listen waits for more words before the request is taken as it stands. */
        const val RESTART_WAIT_MILLIS = 2_000L
    }
}
