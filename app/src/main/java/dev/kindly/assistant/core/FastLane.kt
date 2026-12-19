package dev.kindly.assistant.core

import kotlinx.coroutines.CancellationException

/**
 * Which requests may start on the owner's fast model. Only a plain question about the world:
 * nothing that names one of the owner's apps, asks for something to be done, is about the
 * owner's own things, or points at the screen or at something said earlier. When in doubt the
 * answer is no, and the request goes to the usual model exactly as before.
 */
object FastLane {
    private val QUESTION = Regex(
        "^(what|what's|whats|who|who's|whos|when|when's|where|where's|why|how|which|is|are|was|were|does|do|did|can|could|will|would|should|" +
            "tell me about|tell me the|tell me who|tell me what|tell me when|tell me why|tell me how|define|explain|meaning of)\\b",
    )

    /** Words that mean something is to be done, or that the request is about the phone, an app, or the owner's own things. */
    private val NOT_A_PLAIN_QUESTION = Regex(
        "\\b(open|launch|send|message|text|reply|call|ring|dial|order|buy|purchase|book|pay|add|set|remind|reminder|note|play|search|find me|look in|" +
            "scroll|tap|press|type|delete|remove|install|post|share|email|mail|cart|checkout|compare|cheaper|cheapest|price on|" +
            "app|screen|notification|notifications|missed|inbox|chat|" +
            "i|i'm|i've|i'll|my|mine|me|we|our|us|" +
            "it|this|that|these|those|here|same|again|previous|last one|other one)\\b",
    )

    /** Whether [text] may start on the fast model. [appNames] are the labels of the owner's allowed apps. */
    fun fits(text: String, appNames: List<String>): Boolean {
        val said = text.lowercase().replace('’', '\'').replace(Regex("[^a-z0-9' ]"), " ").replace(Regex("\\s+"), " ").trim()
            .removePrefix("kindly ").removePrefix("hey kindly ")
        if (said.length !in 8..200) return false
        if (!QUESTION.containsMatchIn(said)) return false
        if (NOT_A_PLAIN_QUESTION.containsMatchIn(said)) return false
        if (appNames.any { name -> name.isNotBlank() && Regex("\\b${Regex.escape(name.lowercase())}\\b").containsMatchIn(said) }) return false
        return Errands.classify(text, appNames).isEmpty()
    }

    /** The only things the fast model may do by itself: answer, ask, or look something up on the web. */
    fun light(command: Command): Boolean =
        command is Command.Done || command is Command.AskUser || (command is Command.Use && command.connection == Catalog.ANSWERS.id)
}

/**
 * Starts a request on the fast model and hands it to the usual one the moment the fast model
 * wants to do anything other than answer, ask or search the web. The step the fast model
 * proposed is thrown away, never run: the usual model plans it afresh, and plans everything
 * after it. So the fast model never opens, taps or types in any app.
 */
class TieredPlanner(
    private val fast: Planner,
    private val usual: Planner,
    /** Told once, when the request is handed over. */
    private val onHandOver: () -> Unit = {},
) : Planner {
    private var handedOver = false

    override suspend fun next(request: PlanRequest): Plan {
        if (handedOver) return usual.next(request)
        val plan = try {
            fast.next(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A wrong fast model name or a refused key must never stop a request the usual model can do.
            null
        }
        if (plan is Plan.Next && plan.commands.isNotEmpty() && plan.commands.all(FastLane::light)) return plan
        handedOver = true
        onHandOver()
        return usual.next(request)
    }
}
