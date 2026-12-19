package dev.kindly.assistant.core.routes

/*
 * A route must prove itself before it is replayed. The model reports Done even when it could not
 * do the task, so one clean run proves nothing. A new route is on trial; only when a second run
 * goes the same way is it trusted. These two pure functions decide the two questions that needs.
 */

object Trial {
    /**
     * Words that mean the model is saying it did not manage. It errs towards not learning: a task
     * that was done but mentions "sorry" is simply learned from next time, while a route learned
     * from a failure would be replayed. Lower case; apostrophes are straightened before looking.
     * This is the one place to add to the list. English only.
     */
    private val FAILED = listOf(
        "i could not", "could not", "couldn't", "i cannot", "i can't", "can't", "cannot",
        "unable to", "not able to", "wasn't able", "was not able",
        "did not find", "didn't find", "no results", "nothing found", "not found",
        "failed", "failure", "sorry", "not sure", "don't know", "do not know",
        "did not work", "didn't work", "not completed", "not complete", "incomplete",
    )

    /** True when the closing words of a Done read as the task having been done. Empty words say nothing, so they do not count. */
    fun worked(summary: String): Boolean {
        val text = summary.lowercase().replace('\u2019', '\'').replace('\u2018', '\'').trim()
        if (text.isEmpty()) return false
        return FAILED.none { text.contains(it) }
    }

    /**
     * Whether two routes for the same kind of request go through the same steps: the same apps, on screens that
     * look the same by the usual overlap rule, the same controls and actions in the same order, and the same
     * blanks in the same places. Anything else is different; in doubt, different.
     */
    fun same(a: Route, b: Route): Boolean {
        if (a.app != b.app || a.skeleton != b.skeleton || a.steps.size != b.steps.size) return false
        return a.steps.indices.all { same(a.steps[it], b.steps[it]) }
    }

    private fun same(a: RouteStep, b: RouteStep): Boolean =
        a.kind == b.kind && a.pkg == b.pkg && a.control == b.control && a.args == b.args &&
            a.ask == b.ask && a.risky == b.risky && a.connection == b.connection && a.action == b.action &&
            sameScreen(a.fingerprint, b.fingerprint)

    // No fingerprint means "nothing is checked" and only goes with another of the same.
    private fun sameScreen(a: Set<Long>, b: Set<Long>): Boolean =
        if (a.isEmpty() || b.isEmpty()) a.isEmpty() && b.isEmpty() else Fingerprint.similarity(a, b) >= Fingerprint.SAME
}
