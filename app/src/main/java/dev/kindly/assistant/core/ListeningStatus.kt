package dev.kindly.assistant.core

/**
 * What the screen says while Kindly is listening and working out words. These are for the eyes
 * only: they are shown, never acted on, and never passed to the agent or read as an answer.
 */
object ListeningStatus {
    /** Shown after the owner stops speaking, while the voice is compared with theirs. */
    const val CHECKING = "Checking it's you…"

    /** Shown once the voice is accepted, while the words are worked out. */
    const val WORKING = "Working out what you said…"

    /**
     * What Kindly says when a request ran to the longest it listens for in one go. The words so far are
     * acted on (every step is still checked and asked about), and the owner is told where it stopped, so the
     * tail is never dropped without a word. The follow-up listening after the task takes the rest.
     */
    fun cutShort(words: String): String {
        val last = words.trim().split(Regex("\\s+")).takeLast(8).joinToString(" ")
        val shown = if (last.length < words.trim().length) "…$last" else last
        return "I heard up to \"$shown\" and had to stop listening there. I'll do that now. If there was more, say it when I ask."
    }

    /** What to show for the final words, the moment they come back. */
    fun heard(words: String): String = "Heard: $words"
}
