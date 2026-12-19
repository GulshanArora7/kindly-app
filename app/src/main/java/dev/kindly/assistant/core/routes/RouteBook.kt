package dev.kindly.assistant.core.routes

import dev.kindly.assistant.core.Command
import dev.kindly.assistant.core.Names
import dev.kindly.assistant.core.RouteObserver
import dev.kindly.assistant.core.RunInfo
import dev.kindly.assistant.core.SafetyGate
import dev.kindly.assistant.core.Screen
import dev.kindly.assistant.core.UiElement
import dev.kindly.assistant.core.Verdict
import dev.kindly.assistant.core.resolveApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where routes are kept. Android supplies a file on the phone; tests use memory. */
interface RouteStore {
    fun load(): String?
    fun save(text: String)
}

/** One step as it happened, kept only until the run ends. */
internal class Recorded(val command: Command, val screen: Screen)

/** What the route layer knows about the run in progress. */
internal class RunState(val info: RunInfo) {
    val steps = mutableListOf<Recorded>()
    var spoiled: String? = null

    // Replay
    var looked = false
    var chosen: Route? = null
    var blanks: List<String> = emptyList()
    var cursor = 0
    var graced = false
    var abandoned = false
}

/**
 * The routes kept on the phone, and the learning of new ones. It sees what the loop does through
 * [RouteObserver] and replays through [RoutePlanner]; it never carries out anything itself.
 */
class RouteBook(
    private val store: RouteStore,
    private val enabled: () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) : RouteObserver {
    private val _routes = MutableStateFlow(RouteCodec.decode(store.load()))
    val routes: StateFlow<List<Route>> = _routes.asStateFlow()

    internal var run: RunState? = null
        private set
    private val pending = mutableListOf<String>()

    val isOn: Boolean get() = enabled()

    // ---- What the owner can do ----

    fun delete(key: String) = update { list -> list.filter { it.key != key } }

    fun clear() = update { emptyList() }

    // ---- Used by replay ----

    internal fun discard(route: Route, why: String) {
        update { list -> list.filter { it.key != route.key } }
        note("Saved route set aside: $why")
    }

    internal fun note(text: String) {
        pending += text
    }

    /**
     * The one trusted route that fits [request], with the owner's words for its blanks. Two that fit means none:
     * in doubt, ask the model. A route still on trial is never replayed.
     */
    internal fun find(request: String): Pair<Route, List<String>>? {
        val fits = _routes.value.filter { it.trusted }.mapNotNull { r -> Skeleton.match(r.skeleton, request)?.let { r to it } }
        return fits.singleOrNull()
    }

    internal fun canReplay(state: RunState): Boolean = enabled() && state.info.standalone && !state.info.fromRoutine

    // ---- RouteObserver: learning ----

    override fun begin(info: RunInfo) {
        run = RunState(info)
    }

    override fun acted(command: Command, screen: Screen, replayed: Boolean, ok: Boolean) {
        val state = run ?: return
        if (!ok) return spoil("a step did not go through")
        // The wait that replay adds while a screen settles is not part of any route.
        if (replayed && command is Command.Wait) return
        state.steps += Recorded(command, screen)
    }

    override fun spoil(why: String) {
        val state = run ?: return
        if (state.spoiled == null) state.spoiled = why
        // A refused or declined step must not be followed by more of the route as if it had gone through.
        state.abandoned = true
    }

    override fun end(done: Boolean, summary: String) {
        val state = run ?: return
        run = null
        if (!done || !enabled() || state.spoiled != null) return
        // A route that was replayed all the way is already kept; learning it again would only reset it.
        if (state.chosen != null && !state.abandoned) return
        val info = state.info
        if (!info.standalone || info.fromRoutine) return
        // Done can also mean "I could not". Nothing is learned from that, and a route already on trial stays as it is.
        if (!Trial.worked(summary)) return note("Not saved as a route: the task did not finish")
        when (val learned = Learner(info, state.steps, now()).learn()) {
            is Learner.Result.Saved -> prove(learned.route)
            is Learner.Result.Skipped -> if (learned.say) note("Not saved as a route: ${learned.why}")
        }
    }

    /** Sets a freshly learned route against the one already kept for the same request: seen again the same way, or not. */
    private fun prove(route: Route) {
        val kept = _routes.value.firstOrNull { it.key == route.key }
        val words = route.readable
        when {
            kept == null -> {
                add(route)
                note("Seen once, so this route is on trial and not replayed yet: $words")
            }
            kept.trusted && Trial.same(kept, route) -> Unit
            Trial.same(kept, route) -> {
                add(route.copy(trusted = true))
                note("Seen twice the same way, so this route is now trusted and replays from now on: $words")
            }
            else -> {
                add(route.copy(trusted = false))
                note("The second run went differently, so the newer way is kept on trial: $words")
            }
        }
    }

    override fun notes(): List<String> = pending.toList().also { pending.clear() }

    private fun add(route: Route) = update { list ->
        var all = list.filter { it.key != route.key } + route
        // Over the limit, the oldest route still on trial goes first, and a trusted one only when none is. The new one stays.
        fun dropOne(among: List<Route>): List<Route> {
            val others = among.filter { it !== route }
            val victim = others.firstOrNull { !it.trusted } ?: others.first()
            return all.filter { it !== victim }
        }
        while (all.count { it.app == route.app } > MAX_PER_APP) all = dropOne(all.filter { it.app == route.app })
        while (all.size > MAX_ROUTES) all = dropOne(all)
        all
    }

    private fun update(change: (List<Route>) -> List<Route>) {
        _routes.value = change(_routes.value)
        store.save(RouteCodec.encode(_routes.value))
    }

    companion object {
        const val MAX_PER_APP = 8
        const val MAX_ROUTES = 40
    }
}

/** Turns what happened in one successful run into a route, or says why it cannot. */
internal class Learner(private val info: RunInfo, private val steps: List<Recorded>, private val at: Long) {
    sealed interface Result {
        data class Saved(val route: Route) : Result

        /** [say] is true when the owner should be told, because it is about the app and not about the request. */
        data class Skipped(val why: String, val say: Boolean = false) : Result
    }

    private val words = Words.split(info.request)
    private val ranges = mutableListOf<IntRange>()

    private class Fail(val result: Result.Skipped) : Exception()

    private fun fail(why: String, say: Boolean = false): Nothing = throw Fail(Result.Skipped(why, say))

    private fun blank(text: String): Int? {
        val range = Words.find(words, Names.plain(text)) ?: return null
        val seen = ranges.indexOf(range)
        if (seen >= 0) return seen
        ranges += range
        return ranges.size - 1
    }

    fun learn(): Result = try {
        compile()
    } catch (e: Fail) {
        e.result
    }

    private fun compile(): Result {
        val drafts = ArrayList<RouteStep>()
        var changesSomething = false
        // The report that ends the task carries the last screen, which is what the route should end on.
        val tail = steps.lastOrNull()?.takeIf { it.command is Command.Done }
        val body = if (tail == null) steps else steps.dropLast(1)
        if (body.isEmpty()) fail("nothing was done")
        // Looking, waiting and going back leave nothing worth doing again.
        if (body.count { it.command.acts() } < 2) fail("it took fewer than two steps")
        for (recorded in body) {
            val verdict = SafetyGate.check(recorded.command, recorded.screen, info.policies)
            if (verdict is Verdict.Confirm) changesSomething = true
            drafts += draft(recorded.command, recorded.screen)
        }
        // A task that only read something ends with an answer the model has to write, so that last turn stays with it.
        val last = tail?.screen
        val finish = last?.let(Fingerprint::of).orEmpty()
        if (changesSomething && last != null && finish.isNotEmpty()) drafts += RouteStep(Kind.DONE, pkg = last.pkg, fingerprint = finish)
        if (drafts.all { it.ask }) fail("every step needs your own words or the model")

        // Number the blanks in the order they appear in the request, and check they cannot be confused with each other.
        val order = ranges.withIndex().sortedBy { it.value.first }
        for ((a, b) in order.zipWithNext()) if (b.value.first <= a.value.last + 1) fail("two of your words run together")
        val number = order.withIndex().associate { (n, old) -> old.index to n + 1 }
        fun renumber(a: Arg) = if (a.slot == null) a else a.copy(slot = number.getValue(a.slot))
        val numbered = drafts.map { s ->
            s.copy(
                control = s.control?.let { c -> if (c.slot == null) c else c.copy(slot = number.getValue(c.slot)) },
                args = s.args.mapValues { renumber(it.value) },
            )
        }
        val parts = ArrayList<Part>()
        var i = 0
        while (i < words.size) {
            val range = order.firstOrNull { it.value.first == i }
            if (range != null) {
                parts += Part.Blank(number.getValue(range.index))
                i = range.value.last + 1
            } else {
                parts += Part.Word(words[i].key)
                i++
            }
        }
        if (parts.count { it is Part.Word } < 2) fail("the request is too short to recognise")

        val pkgs = numbered.map { it.pkg }.filter { it.isNotEmpty() }.toSet() + numbered.filter { it.kind == Kind.OPEN_APP }.mapNotNull { it.args["app"]?.fixed }
        val first = numbered.first()
        val app = if (first.kind == Kind.OPEN_APP) first.args["app"]?.fixed.orEmpty() else first.pkg
        if (app.isEmpty()) fail("it could not tell which app the route is for")
        return Result.Saved(Route(app, parts, numbered, pkgs.associateWith { info.appVersion(it) }, at))
    }

    private fun Command.acts() = this is Command.Tap || this is Command.LongPress || this is Command.Type ||
        this is Command.PressEnter || this is Command.Scroll || this is Command.OpenApp || this is Command.Use

    private fun draft(command: Command, screen: Screen): RouteStep {
        val fp = Fingerprint.of(screen)
        // Apps that give their controls no internal names cannot be recognised again; that is said, not guessed around.
        fun checked(): Set<Long> = fp.ifEmpty { fail("this app does not name its controls, so its screens cannot be recognised again", say = true) }

        fun control(index: Int): UiElement {
            val el = screen.element(index) ?: fail("a step pointed at nothing")
            if (el.id.isBlank()) fail("this app does not name its controls, so they cannot be found again", say = true)
            return el
        }
        fun equals(el: UiElement) = screen.elements.count { it.id == el.id && it.role == el.role }
        fun ask(kind: Kind, risky: Boolean = false) = RouteStep(kind, screen.pkg, checked(), ask = true, risky = risky)

        return when (command) {
            is Command.Tap -> pointer(Kind.TAP, command.risky, control(command.target), screen, checked(), ::equals)
            is Command.LongPress -> pointer(Kind.LONG_PRESS, command.risky, control(command.target), screen, checked(), ::equals)
            is Command.Type -> {
                val el = control(command.target)
                val text = command.text
                // Only text that is the owner's own words can be typed again; anything the model wrote is its turn.
                val slot = if (text.isBlank() || equals(el) != 1) null else blank(text)
                when {
                    equals(el) != 1 || (text.isNotBlank() && slot == null) -> ask(Kind.TYPE, command.risky)
                    else -> RouteStep(
                        Kind.TYPE, screen.pkg, checked(), Control(el.id, el.role),
                        mapOf("text" to if (slot == null) Arg(fixed = "") else Arg(slot = slot)), risky = command.risky,
                    )
                }
            }
            is Command.PressEnter -> RouteStep(Kind.ENTER, screen.pkg, checked(), risky = command.risky)
            is Command.Scroll -> {
                val args = mapOf("direction" to Arg(fixed = command.direction.name))
                if (command.target == null) RouteStep(Kind.SCROLL, screen.pkg, checked(), args = args)
                else {
                    val el = control(command.target)
                    if (equals(el) == 1) RouteStep(Kind.SCROLL, screen.pkg, checked(), Control(el.id, el.role), args)
                    else ask(Kind.SCROLL)
                }
            }
            is Command.OpenApp -> {
                val pkg = resolveApp(command.app, info.policies)?.pkg ?: fail("it opened an app that is not on the allowed list")
                RouteStep(Kind.OPEN_APP, args = mapOf("app" to Arg(fixed = pkg)))
            }
            Command.Back -> RouteStep(Kind.BACK, screen.pkg, checked())
            Command.Home -> RouteStep(Kind.HOME, screen.pkg, checked())
            Command.Wait -> RouteStep(Kind.WAIT, screen.pkg, checked())
            is Command.Use -> use(command)
            else -> fail("it used a step that cannot be saved")
        }
    }

    private fun pointer(kind: Kind, risky: Boolean, el: UiElement, screen: Screen, fp: Set<Long>, equals: (UiElement) -> Int): RouteStep {
        // One control with that name on the screen: it is found by its name. Several (a list): the row the owner
        // named is found by its label at replay; a row picked for any other reason cannot be picked again.
        if (equals(el) == 1) return RouteStep(kind, screen.pkg, fp, Control(el.id, el.role), risky = risky)
        val slot = el.label.takeIf { it.isNotBlank() }?.let(::blank) ?: return RouteStep(kind, screen.pkg, fp, ask = true, risky = risky)
        return RouteStep(kind, screen.pkg, fp, Control(el.id, el.role, slot), risky = risky)
    }

    private fun use(command: Command.Use): RouteStep {
        val args = HashMap<String, Arg>()
        var ask = false
        for ((name, value) in command.args) {
            when {
                value.isBlank() -> args[name] = Arg(fixed = "")
                else -> blank(value)?.let { args[name] = Arg(slot = it) } ?: run { ask = true }
            }
        }
        return RouteStep(Kind.USE, connection = command.connection, action = command.action, args = if (ask) emptyMap() else args, ask = ask)
    }
}
