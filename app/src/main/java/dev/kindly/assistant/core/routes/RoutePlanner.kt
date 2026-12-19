package dev.kindly.assistant.core.routes

import dev.kindly.assistant.core.Command
import dev.kindly.assistant.core.Direction
import dev.kindly.assistant.core.Names
import dev.kindly.assistant.core.Plan
import dev.kindly.assistant.core.PlanRequest
import dev.kindly.assistant.core.Planner
import dev.kindly.assistant.core.Screen

/**
 * Answers a step from a saved route when it can, and from the model when it cannot.
 *
 * It only ever returns a command, exactly as a model would. The loop then runs that command through
 * the safety gate, the exact-name check and every other check, and asks the owner where it asks.
 * Nothing here carries out a step, and nothing here can skip a question: an approval given when the
 * route was learned is not kept.
 */
class RoutePlanner(private val inner: Planner, private val book: RouteBook) : Planner {

    private sealed interface Move {
        data class Replay(val command: Command) : Move
        /** The screen is not the expected one yet: wait once and look again. */
        data object Grace : Move
        data class Abandon(val why: String, val failed: Boolean) : Move
        /** The model's turn. [step] is the route step it stands in for, when there is one. */
        data class Hand(val step: RouteStep? = null) : Move
    }

    override fun needsModel(request: PlanRequest): Boolean = decide(request).let { it !is Move.Replay && it !is Move.Grace }

    override suspend fun next(request: PlanRequest): Plan {
        val state = book.run
        val route = state?.chosen
        return when (val move = decide(request)) {
            is Move.Replay -> {
                state!!.cursor++
                state.graced = false
                Plan.Next(listOf(move.command), replayed = true)
            }
            Move.Grace -> {
                state!!.graced = true
                Plan.Next(listOf(Command.Wait), replayed = true)
            }
            is Move.Abandon -> {
                state!!.abandoned = true
                if (move.failed && route != null) book.discard(route, move.why) else book.note("Saved route left for this task: ${move.why}")
                inner.next(request)
            }
            is Move.Hand -> {
                val plan = inner.next(request)
                val step = move.step
                if (step != null && state != null) {
                    // The model stands in for exactly one step. If it did anything else, the route has lost its place.
                    val one = (plan as? Plan.Next)?.commands?.singleOrNull()
                    if (one != null && kindOf(one) == step.kind) {
                        state.cursor++
                        state.graced = false
                    } else if (plan !is Plan.Invalid) {
                        state.abandoned = true
                        book.note("Saved route left for this task: the model did something different")
                    }
                }
                plan
            }
        }
    }

    private fun decide(request: PlanRequest): Move {
        val state = book.run ?: return Move.Hand()
        if (state.abandoned || !book.canReplay(state)) return Move.Hand()
        if (!state.looked) choose(state)
        val route = state.chosen ?: return Move.Hand()
        val step = route.steps.getOrNull(state.cursor) ?: return Move.Hand()

        if (step.fingerprint.isNotEmpty() && !Fingerprint.matches(step.fingerprint, request.screen, step.pkg)) {
            // The screen may still be arriving. Wait once, then look again before giving the route up.
            return if (!state.graced) Move.Grace else Move.Abandon("the screen was not the one it learned", failed = true)
        }
        if (step.ask) return Move.Hand(step)
        val command = build(step, request.screen, state.blanks) ?: return Move.Abandon("a control it needed was not there", failed = true)
        return Move.Replay(command)
    }

    /** Picks the route for this request, once, and drops it at once if an app it uses has been updated. */
    private fun choose(state: RunState) {
        state.looked = true
        val (route, blanks) = book.find(state.info.request) ?: return
        val changed = route.versions.any { (pkg, version) -> state.info.appVersion(pkg) != version }
        if (changed) {
            book.discard(route, "an app it uses has been updated")
            return
        }
        state.chosen = route
        state.blanks = blanks
        book.note("Using a saved route: ${route.readable}")
    }

    private fun build(step: RouteStep, screen: Screen?, blanks: List<String>): Command? {
        fun value(name: String): String? = step.args[name]?.let { a -> a.fixed ?: a.slot?.let { blanks.getOrNull(it - 1) } }
        fun find(): Int? = screen?.let { locate(step.control, it, blanks) }

        return when (step.kind) {
            Kind.TAP -> find()?.let { Command.Tap(it, step.risky) }
            Kind.LONG_PRESS -> find()?.let { Command.LongPress(it, step.risky) }
            Kind.TYPE -> find()?.let { target -> value("text")?.let { Command.Type(target, it, step.risky) } }
            Kind.ENTER -> Command.PressEnter(step.risky)
            Kind.SCROLL -> {
                val direction = value("direction")?.let { d -> Direction.entries.firstOrNull { it.name == d } } ?: return null
                if (step.control == null) Command.Scroll(direction) else find()?.let { Command.Scroll(direction, it) }
            }
            Kind.OPEN_APP -> value("app")?.let { Command.OpenApp(it) }
            Kind.BACK -> Command.Back
            Kind.HOME -> Command.Home
            Kind.WAIT -> Command.Wait
            Kind.USE -> {
                val args = HashMap<String, String>()
                for (name in step.args.keys) args[name] = value(name) ?: return null
                Command.Use(step.connection, step.action, args)
            }
            Kind.DONE -> Command.Done("Done.")
        }
    }

    /**
     * The one control on screen that is meant. By its internal name when that is unique. In a list, the row whose
     * label is exactly the owner's word, using the same comparison as everywhere else: "Sam" is never "Sam Office".
     * Zero or several candidates means it is not found.
     */
    private fun locate(control: Control?, screen: Screen, blanks: List<String>): Int? {
        control ?: return null
        val same = screen.elements.filter { it.id == control.id && it.role == control.role }
        val picked = if (control.slot == null) same else {
            val wanted = Names.plain(blanks.getOrNull(control.slot - 1) ?: return null)
            same.filter { Names.plain(it.label) == wanted }
        }
        return picked.singleOrNull()?.index
    }

    private fun kindOf(command: Command): Kind? = when (command) {
        is Command.Tap -> Kind.TAP
        is Command.LongPress -> Kind.LONG_PRESS
        is Command.Type -> Kind.TYPE
        is Command.PressEnter -> Kind.ENTER
        is Command.Scroll -> Kind.SCROLL
        is Command.OpenApp -> Kind.OPEN_APP
        Command.Back -> Kind.BACK
        Command.Home -> Kind.HOME
        Command.Wait -> Kind.WAIT
        is Command.Use -> Kind.USE
        is Command.Done -> Kind.DONE
        else -> null
    }
}
