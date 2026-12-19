package dev.kindly.assistant.core

/**
 * Which way a request was answered, worked out from the lines the Activity tab already keeps, so
 * it is plain why one request took a blink and another several seconds.
 */
object Lane {
    const val INSTANT_STEP = "answered on the phone, no model used"
    const val SHOPPING_STEP = "done at once while shopping, no model used"
    const val FAST_STEP = "started on the fast model"
    const val HANDED_STEP = "handed to the task model"

    const val INSTANT = "Instant"
    const val FAST = "Fast model"
    const val FAST_THEN_TASK = "Fast, then task model"
    const val TASK = "Task model"

    /** The label for a request with these step lines, or null when nothing was done at all. */
    fun of(steps: List<String>): String? = when {
        steps.isEmpty() -> null
        steps.any { it == INSTANT_STEP || it == SHOPPING_STEP } -> INSTANT
        steps.any { it.startsWith(FAST_STEP) } -> if (steps.any { it == HANDED_STEP }) FAST_THEN_TASK else FAST
        else -> TASK
    }
}
