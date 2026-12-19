package dev.kindly.assistant.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// ---- Ports: what the loop needs from the outside world. Android implements these. ----

/** The phone: look at the screen, carry out one command. */
interface Device {
    fun observe(): Screen

    /** Runs [command] against the [screen] it was planned on. Returns a short outcome such as "ok" or "failed: …". */
    suspend fun execute(command: Command, screen: Screen): String

    /** True while the lock screen is up. The assistant never acts on a locked phone. */
    fun isLocked(): Boolean = false

    /** True while a phone or internet call is ringing or connected. */
    fun inCall(): Boolean = false

    /** People in the phone's contacts whose name matches. Looked up on the phone; never sent anywhere. */
    fun contacts(name: String): List<Contact> = emptyList()

    /** A small picture of the screen as it is now, or null when one cannot be taken. */
    suspend fun picture(): ByteArray? = null

    /**
     * Some phones keep two copies of an app and ask which to open. If that question is on screen,
     * picks the copy named exactly [label] and returns true. It touches nothing else.
     */
    suspend fun chooseCopy(label: String): Boolean = false

    /** Places an ordinary phone call. */
    suspend fun placeCall(number: String): String = "failed: calling is not available"

    /** The installed version of an app, so a saved route is dropped when the app changes. 0 when unknown. */
    fun appVersion(pkg: String): Long = 0
}

data class Contact(val name: String, val number: String)

/** Rations model requests. Returns false once today's allowance is used up. */
fun interface Meter {
    fun tryTake(): Boolean
}

/** What the planner is told each step. [screen] is null when the app in front may not be read. */
data class PlanRequest(
    val task: String,
    val policies: List<AppPolicy>,
    val history: List<String>,
    val foregroundPkg: String,
    val screen: Screen?,
    /** The profile details this request needs, chosen on the phone. Everything else stays behind. */
    val about: List<String> = emptyList(),
    /** What the planner has noted down so far in this task: things it read and will need later. */
    val findings: List<String> = emptyList(),
    /** Whether the owner has switched on ordinary phone calls. */
    val callsEnabled: Boolean = false,
    /** Labels of other profile details the planner may ask for by name. No values. */
    val lookups: List<String> = emptyList(),
    /** How to speak to the owner. */
    val style: String = "",
    /** The connections that are switched on, each with what it may do. */
    val connections: List<String> = emptyList(),
    /** The date and time on the phone, which a request such as "tomorrow at three" is worked out from. */
    val now: String = "",
    /** A JPEG of the screen, only for apps where the owner has switched pictures on. */
    val picture: ByteArray? = null,
    /**
     * For a task a notification started: what arrived, already masked and worded as information only.
     * It is kept apart from [task], which stays the owner's own words.
     */
    val arrived: String = "",
    /** Short advice for a recognised errand (see [Errands]). Blank for any other task. Advice only: the gate is what holds. */
    val guidance: String = "",
    /** True when the phone is locked: only the connections listed may be used, and no app at all. */
    val locked: Boolean = false,
)

sealed interface Plan {
    /** One to three steps. Later ones run only if they do not depend on a screen the planner has not seen. */
    data class Next(val commands: List<Command>, val replayed: Boolean = false) : Plan {
        constructor(command: Command) : this(listOf(command))
    }
    data object Invalid : Plan
}

/** Chooses the next command. The shipped implementation asks an AI model; tests use a script. */
fun interface Planner {
    suspend fun next(request: PlanRequest): Plan

    /**
     * Whether [next] will ask an AI model for this request. Only then is a model request counted against the
     * daily limit. A planner that replays a saved route answers false for the steps it can do alone.
     */
    fun needsModel(request: PlanRequest): Boolean = true
}

/** How the loop reaches the person: ask before a sensitive step, and report the outcome. */
interface UserChannel {
    suspend fun confirm(question: String): Boolean

    /** Like [confirm], but only the on-screen Allow counts: a spoken yes is not accepted. */
    suspend fun confirmByTap(question: String): Boolean = confirm(question)
    fun say(message: String)
}

/** Told what happens during a run, so it can be recorded and shown. Never consulted for decisions. */
interface RunListener {
    fun onStarted(request: String, dryRun: Boolean) {}
    /** [verdict] is what the safety gate decided for this step: "Allowed", "You approved" or "Refused". */
    fun onStep(what: String, result: String, verdict: String) {}
    fun onFinished(message: String) {}

    /** How long one request to the model took, so slowness can be traced to its cause. */
    fun onModelTime(millis: Long) {}

    object None : RunListener
}

/** What the route layer needs to know about a run when it starts. */
class RunInfo(
    /** The owner's words exactly as they were given. */
    val request: String,
    /** False when the request leans on something earlier (an answer to a question, "again", "her"). */
    val standalone: Boolean,
    val fromRoutine: Boolean,
    val policies: List<AppPolicy>,
    val appVersion: (String) -> Long,
)

/**
 * Told how a run goes, so a task that worked can be kept as a saved route. It decides nothing:
 * the loop never asks it whether to do a step.
 */
interface RouteObserver {
    fun begin(info: RunInfo) {}

    /** A step was carried out on [screen] (the one it was planned on). [ok] is false when the phone did not accept it. */
    fun acted(command: Command, screen: Screen, replayed: Boolean, ok: Boolean) {}

    /** The run can no longer teach a route: something was refused or declined, or the model went off the rails. */
    fun spoil(why: String) {}

    /** The run is over. [done] is true only when the model reported the task finished; [summary] is what it said then. */
    fun end(done: Boolean, summary: String = "") {}

    /** Things worth showing in the activity record (a route was used, saved, or set aside). Cleared when read. */
    fun notes(): List<String> = emptyList()

    object None : RouteObserver
}

data class RunConfig(
    val policies: List<AppPolicy>,
    val dryRun: Boolean,
    val allowCalls: Boolean = false,
    /** The phone tools the owner switched on in Settings, each with how far it may go. */
    val tools: Map<String, Reach> = emptyMap(),
    /** How far each connection may go, which follows from the allowed apps set to work through one, and from the tools. */
    val connections: Map<String, Reach> = Reaches.from(policies, tools),
    val askAlways: Set<String> = Reaches.askAlways(policies),
    /** Also hide phone numbers and email addresses from the model. */
    val strictPrivacy: Boolean = false,
    /** The owner lets Kindly answer on a locked phone, for the few things [Locked] allows. Off unless switched on. */
    val whileLocked: Boolean = false,
    /** "Only my voice" is on, so a spoken request is known to be the owner's. */
    val voiceChecked: Boolean = false,
)

sealed interface AgentState {
    data object Idle : AgentState
    data object Thinking : AgentState
    data class Acting(val what: String) : AgentState
    data class AwaitingConfirmation(val question: String) : AgentState
    data class Finished(val message: String) : AgentState
}

/**
 * The pipeline: observe the screen, ask the planner for one
 * command, pass it through the safety gate, execute it, observe again.
 *
 * Runs on the scope it is given (the main thread on a phone) and exposes its progress as [state].
 */
class AgentLoop(
    private val scope: CoroutineScope,
    private val device: Device,
    private val user: UserChannel,
    private val config: () -> RunConfig,
    /** Built per run so a changed model or key takes effect at once. May throw [UserFacingException]. */
    private val plannerFactory: () -> Planner,
    private val listener: RunListener = RunListener.None,
    private val meter: Meter = Meter { true },
    private val profile: ProfileSource = ProfileSource.None,
    private val connections: Connections = Connections.None,
    /** The phone's date and time, in words a planner can work from. */
    private val clock: () -> String = { "" },
    private val maxSteps: Int = 25,
    private val settleMillis: Long = 700,
    private val routes: RouteObserver = RouteObserver.None,
) {
    private val _state = MutableStateFlow<AgentState>(AgentState.Idle)
    val state: StateFlow<AgentState> = _state.asStateFlow()

    private var job: Job? = null

    /** Set when the planner asked the user something, so the next thing they say is read as the answer. */
    private var pendingQuestion: String? = null

    /** Kindly asked the owner something and the next thing said may be the answer. */
    val awaitingAnswer: Boolean get() = pendingQuestion != null
    private var callRefusals = 0
    /** True for a run that began on a locked phone; see [Locked]. */
    private var lockedRun = false
    private var lastUse: Command.Use? = null
    private var lastIdle: Command? = null
    private var idleRepeats = 0
    private var useRepeats = 0

    /** True while the steps being carried out came from a saved route and not from the model. */
    private var replaying = false
    private var fromRoutine = false

    /** The notification that started this task, or null for any other. Such a task is held tightly: see [Triggers.asking]. */
    private var arrival: Heard? = null
    private var stepOk = true

    /** The last few requests and how they ended, for follow-ups. Kept in memory only. */
    private val recent = ArrayDeque<String>()

    /** This request was made during a shopping session (see [Shopping]). */
    private var shoppingTurn = false
    private var current: String? = null

    val isRunning: Boolean get() = job?.isActive == true

    /**
     * Starts a request. With [continuing] the last few exchanges are passed along, so a follow-up
     * such as "now tell her I'll be late" is understood. [arrived] is the notification that started
     * this task, if one did. Such a task, like a routine, is never learned from or replayed as a saved
     * route, and everything in it that is not reading or speaking asks for a tap.
     */
    fun submit(text: String, continuing: Boolean = false, routine: Boolean = false, arrived: Heard? = null, shopping: Boolean = false) {
        if (isRunning || text.isBlank()) return
        job = scope.launch {
            try {
                current = text.trim()
                shoppingTurn = shopping
                fromRoutine = routine || arrived != null
                arrival = arrived
                run(text.trim(), continuing)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UserFacingException) {
                finish(e.message ?: "Something went wrong.")
            } catch (e: Exception) {
                finish("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** The stop button. Safe to call at any time. */
    fun stop() {
        if (isRunning) listener.onFinished("Stopped.")
        routes.end(false)
        job?.cancel()
        job = null
        pendingQuestion = null
        _state.value = AgentState.Idle
    }

    private suspend fun run(text: String, continuing: Boolean) {
        val base = config().let { if (arrival != null) Triggers.asking(it) else it }
        // Called on a locked phone: refused as always, unless the owner allowed the few harmless things.
        lockedRun = device.isLocked()
        if (lockedRun && (!base.whileLocked || arrival != null)) {
            listener.onStarted(text, base.dryRun)
            return finish("Unlock your phone first, then ask again.")
        }
        val cfg = if (lockedRun) Locked.config(base) else base
        listener.onStarted(text, cfg.dryRun)
        callRefusals = 0
        replaying = false
        lastUse = null
        useRepeats = 0
        lastIdle = null
        idleRepeats = 0
        // A fresh instruction is not an answer: an unanswered question from before is dropped, not glued on.
        if (pendingQuestion != null && FreshStart.isNewRequest(text)) pendingQuestion = null
        // Nothing carries over onto a locked phone: not an unanswered question, not an earlier answer.
        if (lockedRun) {
            pendingQuestion = null
            if (cfg.connections.isEmpty()) return finish(Locked.NOTHING_ON)
            if (Missed.asks(text, emptyList())) return finish(Locked.MESSAGE)
        }
        if (cfg.policies.isEmpty() && cfg.connections.values.none { it != Reach.OFF }) return finish("Add at least one allowed app in Kindly first.")
        // "What did I miss?" with the Notifications tool off would send the planner through every app
        // and every chat. Say what is needed instead.
        if (pendingQuestion == null && Missed.asks(text, cfg.policies) && (cfg.connections[Catalog.NOTIFICATIONS.id] ?: Reach.OFF) == Reach.OFF) {
            return finish("I can tell you what you missed once Notifications is switched on in Settings, under Tools. Or name an app and I'll look in it.")
        }
        val history = mutableListOf<String>()
        // Apps whose screens the planner has been shown in this run. Typing into a different app asks first.
        val readApps = mutableSetOf<String>()
        // What a notification brought is other people's words, already in front of the model. It counts as read,
        // so a search, an address or typing made from it asks, exactly as if the model had listed the notification.
        if (arrival != null) readApps += "notification:arrived"
        // The planner sees only the current screen each step, so anything it must carry across
        // screens or apps (a price, a name, a time) goes here.
        val findings = mutableListOf<String>()
        // Apps whose screens have been sent as pictures in this run, so it is logged once per app.
        val pictured = mutableSetOf<String>()
        // What the web tool has offered and how often it has been used in this run; see WebRule.
        val web = WebTrail()

        // Simple requests ("go back", "scroll down", "open Maps") need no model and no network.
        if (pendingQuestion == null && !lockedRun) {
            InstantCommands.match(text, cfg.policies)?.let { command ->
                val raw = device.observe()
                when (val outcome = step(command, raw, Redactor.screen(raw, cfg.strictPrivacy), cfg, history, readApps, false)) {
                    Outcome.Continue -> finish("Done.")
                    is Outcome.HandedBack -> handBack(outcome.what, emptyList())
                    is Outcome.Refused -> finish("I can't do that: ${outcome.reason}." + (outcome.advice?.let { " $it." } ?: ""))
                    Outcome.Stop -> Unit
                }
                return
            }
        }

        val planner = plannerFactory()
        // Only the profile details this request mentions go with it; the rest must be asked for by name.
        // On a locked phone the profile stays out of it altogether.
        var me = if (lockedRun) Profile() else profile.profile()
        val shared = LinkedHashSet(Disclosure.relevant(me, text + "\n" + (pendingQuestion ?: "")))
        if (shared.isNotEmpty()) {
            listener.onStep("shared from your profile: ${shared.joinToString(", ") { it.label }}", "ok", "Allowed")
        }
        // Profile details the model asked for by itself during this run, which the owner's request did not mention.
        val fetched = mutableListOf<ProfileEntry>()
        val shareName = me.displayName.isNotBlank() && Disclosure.needsName(text)
        // Earlier requests go along only when this one points back at them ("call her again", "that one").
        val earlier = if (continuing && !lockedRun && recent.isNotEmpty() && FreshStart.refersBack(text)) {
            "Earlier in this conversation, already finished and for reference only:\n${recent.joinToString("\n")}\nNow the owner says: "
        } else ""
        // The profile is a shortcut, never a requirement: with nobody saved, the word is searched for as it was said.
        val unnamed = if (pendingQuestion == null) Disclosure.unknownPerson(me, text) else null
        val nudge = unnamed?.let {
            "\n(Nobody is saved as \"$it\" in the owner's profile, so do not look it up. The owner may have said a contact's name that " +
                "was heard as \"$it\". Search for \"$it\" in the app or contacts as a name. If one result fits, use it; if several come close, ask which; " +
                "only if nothing is found, ask who they mean.)"
        } ?: ""
        routes.begin(RunInfo(text, standalone = pendingQuestion == null && earlier.isEmpty(), fromRoutine = fromRoutine, policies = cfg.policies, appVersion = device::appVersion))
        // "What have I missed?" is put many ways. Said plainly, so it is always answered from the list.
        val missedNudge = if (pendingQuestion == null && !lockedRun && Missed.asks(text, cfg.policies) && (cfg.connections[Catalog.NOTIFICATIONS.id] ?: Reach.OFF) != Reach.OFF) {
            "\n(The owner is asking what came in while they were away. Use the notifications connection's list and answer from it. Do not open any app.)"
        } else ""
        // A turn in a shopping session: "it" is the product on screen. Never on a locked phone.
        val shopNudge = if (shoppingTurn && !lockedRun) Shopping.NUDGE else ""
        val task = Redactor.text(pendingQuestion?.let { "$it\nThe user answered: $text\n(If that is a different request and not an answer, do only that.)" } ?: (earlier + text + nudge + missedNudge + shopNudge), cfg.strictPrivacy)
        val arrived = arrival?.let { Redactor.text(Triggers.arrived(it), cfg.strictPrivacy) }.orEmpty()
        // What kind of errand this is, from the owner's own words (and the request an answer belongs to), never from screen text.
        val kinds = Errands.classify(
            (pendingQuestion?.substringAfter("Earlier request: ", "")?.substringBefore("\nYou asked").orEmpty()) + " " + text,
            cfg.policies.map { it.label },
        )
        val errand = kinds.isNotEmpty()
        val guidance = Errands.guidance(kinds)
        // Each nudge is given once per task, so the model can never be held in a loop by it.
        var noteNudged = false
        var leaveNudged = false
        var appSeen: String? = null
        var notesOnArrival = 0
        pendingQuestion = null
        var strikes = 0
        var lastAttempt: Any? = null
        var repeats = 0

        if (lockedRun) routes.spoil("the phone was locked")
        for (i in 1..maxSteps) {
            if (!lockedRun && device.isLocked()) return finish("I stopped because the phone was locked.")
            var raw = device.observe()
            // Card numbers and one-time codes are masked before anything is planned, logged or sent.
            var screen = Redactor.screen(raw, cfg.strictPrivacy)
            _state.value = AgentState.Thinking
            val visible = screen.takeIf { SafetyGate.canRead(it.pkg, cfg.policies) }
            if (visible != null) readApps += screen.pkg
            if (visible != null && screen.pkg != appSeen) {
                appSeen = screen.pkg
                notesOnArrival = findings.size
            }
            val about = shared.map { Disclosure.line(it) } + (if (shareName) listOf("the owner's name: ${me.name.ifBlank { me.displayName }}") else emptyList())
            var request = PlanRequest(
                task, cfg.policies, history.toList(), screen.pkg, visible, about, findings.toList(), cfg.allowCalls,
                Disclosure.labels(me, shared),
                "${me.tone.instruction}, in ${me.language.instruction}" +
                    if (me.useName && me.displayName.isNotBlank()) ". Address the owner as ${me.displayName}" else "",
                connections = Catalog.describe(cfg.connections),
                now = clock(),
                arrived = arrived,
                guidance = guidance,
                locked = lockedRun,
            )
            // A step replayed from a saved route makes no model request, so it is neither counted nor given a picture.
            val usesModel = planner.needsModel(request)
            if (usesModel) {
                if (!meter.tryTake()) return finish("Today's limit of model requests is used up. You can raise it in Settings.")
                // A picture goes only for apps where the owner switched it on. It cannot be masked the way text is.
                val seeing = visible != null && SafetyGate.policyFor(screen.pkg, cfg.policies)?.let { SafetyGate.seesPictures(it) } == true
                val picture = if (seeing) device.picture() else null
                if (picture != null && pictured.add(screen.pkg)) {
                    listener.onStep("shared pictures of ${SafetyGate.policyFor(screen.pkg, cfg.policies)?.label}'s screen", "ok", "Allowed")
                }
                request = request.copy(picture = picture)
            }

            val asked = System.currentTimeMillis()
            val plan = planner.next(request)
            if (usesModel) listener.onModelTime(System.currentTimeMillis() - asked)
            routes.notes().forEach { listener.onStep("saved route", it, "Allowed") }
            replaying = plan is Plan.Next && plan.replayed
            var acted = false
            when (plan) {
                Plan.Invalid -> {
                    routes.spoil("the model's reply was not a valid action")
                    if (++strikes >= MAX_STRIKES) return finish("I could not understand the model's replies, so I stopped.")
                    history += "Your last reply was not a valid action. Reply with exactly one JSON object."
                }

                is Plan.Next -> batch@ for ((position, command) in plan.commands.take(MAX_BATCH).withIndex()) {
                  if (position > 0) {
                      // Later steps in the same reply are checked against the screen as it is now, never a stale one.
                      if (!lockedRun && device.isLocked()) return finish("I stopped because the phone was locked.")
                      raw = device.observe()
                      screen = Redactor.screen(raw, cfg.strictPrivacy)
                      if (SafetyGate.canRead(screen.pkg, cfg.policies)) readApps += screen.pkg
                      // A step that points at an item was planned on the old screen; after anything has been
                      // done, those item numbers no longer mean the same thing, so it is not run.
                      if (acted && command.pointsAtScreen) {
                          history += "${command.describe(screen)} -> skipped: plan it again now that the screen has changed"
                          break@batch
                      }
                  }
                  // A step that looks nothing up and changes nothing, repeated, is the planner going in circles.
                  if (command is Command.Note || command is Command.Lookup || command is Command.Remember) {
                      if (command == lastIdle && ++idleRepeats >= MAX_REPEATS) return finish("I kept repeating the same step without getting anywhere, so I stopped.")
                      if (command != lastIdle) idleRepeats = 0
                      lastIdle = command
                  }
                  // On a locked phone only the few harmless things go ahead. The first step outside them ends the task.
                  if (lockedRun) Locked.refusal(command, cfg.voiceChecked)?.let { why ->
                      listener.onStep(command.describe(screen), "refused: $why", "Refused")
                      return finish(if (why.startsWith("that needs")) Locked.MESSAGE else "I can't do that yet: $why.")
                  }
                  // These depend on the owner's profile, a question, or a spot in a picture: not a route.
                  if (command is Command.TapAt || command is Command.Remember || command is Command.Lookup || command is Command.Note ||
                      command is Command.Call || command is Command.AskUser) routes.spoil("it used a step that cannot be saved")
                  when (command) {
                    is Command.Done -> {
                        // A comparison or a price search that reports numbers it never wrote down is reported from memory.
                        if (!noteNudged && (Errand.COMPARE in kinds || Errand.TRAVEL in kinds) && findings.isEmpty() && command.summary.any { it.isDigit() }) {
                            noteNudged = true
                            history += "finish -> not yet: your summary has prices but you have not noted anything in this task. Go back to each screen, " +
                                "note what you read there (the item, the price, any fees, and which app), and report only from your notes."
                            listener.onStep(command.describe(screen), "held back once: note what you read first", "Allowed")
                            break@batch
                        }
                        routes.acted(command, screen, replaying, true)
                        routes.end(true, command.summary)
                        routes.notes().forEach { listener.onStep("saved route", it, "Allowed") }
                        return finish(command.summary)
                    }
                    is Command.Remember -> {
                        // Masked like everything else, so a code or card number is never kept. The owner decides what is kept.
                        val entry = ProfileEntry(
                            command.label, Redactor.text(command.note, cfg.strictPrivacy),
                            if (Disclosure.isRelation(command.label)) EntryKind.PERSON else EntryKind.THING,
                        )
                        _state.value = AgentState.AwaitingConfirmation("Remember this?")
                        if (ask("Should I remember this about you? ${Disclosure.line(entry)}")) {
                            profile.add(entry)
                            me = profile.profile()
                            shared += entry
                            history += "${command.describe(screen)} -> ok, saved"
                            listener.onStep(command.describe(screen), "ok", "You approved")
                        } else {
                            history += "${command.describe(screen)} -> the owner said not to keep it"
                            listener.onStep(command.describe(screen), "you said no", "You declined")
                        }
                    }

                    is Command.Lookup -> {
                        val found = Disclosure.lookup(me, command.what)
                        // Details the owner's own words did not bring up are remembered, so typing them anywhere asks first.
                        fetched += found.filter { it !in shared }
                        shared += found
                        history += if (found.isEmpty()) "${command.describe(screen)} -> nothing is saved under that. Do not stop: search for it as a name in the app or contacts instead, and ask the owner only if that finds nothing."
                        else "${command.describe(screen)} -> ${found.joinToString("; ") { Disclosure.line(it) }}"
                        listener.onStep(
                            if (found.isEmpty()) command.describe(screen) else "shared from your profile: ${found.joinToString(", ") { it.label }}",
                            if (found.isEmpty()) "not in your profile, so searching by name instead" else "ok", "Allowed",
                        )
                    }

                    is Command.Note -> {
                        findings += Redactor.text(command.text, cfg.strictPrivacy)
                        history += "${command.describe(screen)} -> ok"
                        listener.onStep(command.describe(screen), "ok", "Allowed")
                    }

                    is Command.Call -> if (call(command, task, cfg, history)) return

                    is Command.Use -> if (use(command, text, cfg, history, readApps, web, fetched.isNotEmpty())) return

                    is Command.AskUser -> {
                        pendingQuestion = "Earlier request: $task\nYou asked the user: ${command.question}"
                        return finish(command.question)
                    }

                    else -> {
                        // Leaving an app in a comparison with nothing noted since arriving there: say so, once.
                        val leaving = command is Command.Home || (command is Command.OpenApp && resolveApp(command.app, cfg.policies)?.pkg != screen.pkg)
                        if (!leaveNudged && Errand.COMPARE in kinds && leaving && appSeen != null && findings.size == notesOnArrival) {
                            leaveNudged = true
                            val here = SafetyGate.policyFor(appSeen, cfg.policies)?.label ?: "this app"
                            history += "${command.describe(screen)} -> not done yet: you are leaving $here and have noted nothing since you arrived. " +
                                "Note what you read here (the item, the price, any fees, and which app), then go on."
                            listener.onStep(command.describe(screen), "held back once: note what you read first", "Allowed")
                            break@batch
                        }
                        // Text on a screen could talk the model into fetching a saved detail and typing it
                        // somewhere. Once the model has fetched details the owner did not mention, every piece
                        // of typing for the rest of this task is shown to the owner first. Matching the typed
                        // text against the detail would miss one that was reworded or split across fields.
                        if (command is Command.Type && fetched.isNotEmpty()) {
                            _state.value = AgentState.AwaitingConfirmation("Type this?")
                            val where = SafetyGate.policyFor(screen.pkg, cfg.policies)?.label ?: "this app"
                            val labels = fetched.map { "\"${it.label}\"" }.distinct().joinToString(", ")
                            val question = "Should I type \"${command.text}\" into $where? I looked up your saved $labels, which you didn't mention in your request."
                            if (!ask(question)) {
                                history += "${command.describe(screen)} -> the owner said no. Do not type saved details."
                                listener.onStep(command.describe(screen), "you said no", "You declined")
                                break@batch
                            }
                            listener.onStep("type after looking up your saved $labels", "ok", "You approved")
                        }
                        // Never settle for a longer name when the exact one the owner said is right there.
                        if (command is Command.Tap) {
                            val exact = screen.element(command.target)?.let { Names.exactInstead(text, screen, it) }
                            if (exact != null) {
                                routes.spoil("the exact name was not the one chosen")
                                history += "${command.describe(screen)} -> not done: the owner said \"${exact.label}\", and item [${exact.index}] is exactly that. Tap item [${exact.index}] instead."
                                listener.onStep(command.describe(screen), "the exact name \"${exact.label}\" is on screen; using that", "Refused")
                                break@batch
                            }
                        }
                        // The same step on the same screen, again and again, is a loop. Stop instead of burning requests.
                        val attempt = Triple(command, screen.pkg, screen.elements)
                        if (attempt == lastAttempt && repeats >= MAX_REPEATS) {
                            return finish("I kept trying the same step without getting anywhere, so I stopped.")
                        }
                        when (val outcome = step(command, raw, screen, cfg, history, readApps, errand)) {
                            Outcome.Stop -> return
                            is Outcome.HandedBack -> return handBack(outcome.what, findings)
                            is Outcome.Refused -> {
                                // A permission level is in the way: trying again cannot help, so say what to change.
                                outcome.advice?.let { return finish("I can't go on: ${outcome.reason}. $it.") }
                                if (++strikes >= MAX_STRIKES) return finish("I stopped: ${outcome.reason}.")
                                break@batch
                            }
                            Outcome.Continue -> {
                                // A step replayed from a saved route is not the model going in circles. If the route
                                // is then set aside, the model must be free to do that same step itself.
                                if (replaying) {
                                    repeats = 0
                                    lastAttempt = null
                                } else {
                                    repeats = if (attempt == lastAttempt) repeats + 1 else 1
                                    lastAttempt = attempt
                                }
                                routes.acted(command, screen, replaying, stepOk)
                                settle(raw, fast = replaying)
                                // Once a call is going, the job is done: carrying on would mean acting, talking
                                // and listening over the owner's conversation.
                                if (device.inCall()) return finish("The call has started.")
                                acted = true
                            }
                        }
                    }
                  }
                }
            }
        }
        finish("I stopped after $maxSteps steps without finishing.")
    }

    /** Asks the owner. In a task a notification started, a spoken yes is not accepted: only the tap is. */
    private suspend fun ask(question: String): Boolean =
        if (arrival != null) user.confirmByTap(question) else user.confirm(question)

    private sealed interface Outcome {
        data object Continue : Outcome
        data object Stop : Outcome
        data class Refused(val reason: String, val advice: String? = null) : Outcome

        /** The step would commit money or a booking. The task is over; [what] is the control the owner presses. */
        data class HandedBack(val what: String) : Outcome
    }

    /**
     * Ends the task at a control that commits money or a booking. Nothing was pressed. What was noted on the
     * way (the item and the total) goes in the message, so the owner can check it against the screen.
     */
    private fun handBack(what: String, findings: List<String>) {
        val noted = findings.takeLast(4).joinToString("; ").take(300).trim()
        finish(
            if (noted.isEmpty()) "It's ready: the total is on screen. Press $what yourself when you're happy."
            else "It's ready. What I noted: $noted. Press $what yourself when you're happy.",
        )
    }

    /** Gate, then execute. Every command, from the model or instant, goes through here. */
    /**
     * Uses a connection, after the gate has had its say. Returns true when the run has ended.
     * What comes back is masked like screen text and is information for the planner, never an
     * instruction. Having read from a connection counts like having read another app: typing
     * afterwards asks first, so nothing is carried somewhere unnoticed.
     */
    private suspend fun use(
        command: Command.Use,
        task: String,
        cfg: RunConfig,
        history: MutableList<String>,
        readApps: MutableSet<String>,
        web: WebTrail,
        /** True when the model fetched saved profile details the owner's request did not mention. */
        fetchedDetails: Boolean,
    ): Boolean {
        val label = command.describe(Screen("", emptyList()))
        var decided = "Allowed"
        var verdict = SafetyGate.checkUse(command, cfg.connections, cfg.askAlways)
        // A job handed to an app carries words out of Kindly: a search, an address, a message. If
        // anything has been read elsewhere in this task (another app's screen, the calendar, the
        // contacts), those words could be it, so the owner sees them first. The same rule as typing
        // into one app after reading another.
        val target = Catalog.find(command.connection)
        val going = target?.action(command.action)
        val into = cfg.policies.firstOrNull { it.connection == target?.id }?.pkg
        // Words the owner said themselves are theirs to send; only words that came from elsewhere need a look.
        val said = Names.plain(task)
        // A search the model only reworded from the owner's request ("pharmacy opening hours") is theirs too.
        val ownWords = command.args.filterValues { it.isNotBlank() }.all { (key, value) ->
            said.contains(Names.plain(value)) || (key == "query" && WebRule.ownQuery(value, task))
        }
        // A reply, a clear or a delete goes to one particular item. Ask the phone which one, so the app's
        // own rules apply to the real target and the question can say what it is, in the phone's words.
        var detail: CallDetail? = null
        if (verdict !is Verdict.Deny && target != null && going?.describes == true) {
            detail = connections.describe(target.id, going.name, command.args)
            if (detail == null || detail.problem.isNotBlank()) {
                val why = detail?.problem?.ifBlank { null } ?: "failed: that could not be found; list them again"
                history += "$label -> $why"
                listener.onStep(label, why.take(80), "Refused")
                return false
            }
            if (going.name == "reply") {
                verdict = when (val allowed = NotificationRules.replyVerdict(detail.pkgs.singleOrNull().orEmpty(), cfg.policies)) {
                    is Verdict.Deny -> allowed
                    else -> Verdict.Confirm("Should I reply to ${detail.who} in ${detail.app}?")
                }
            } else if (going.name == "dismiss" && verdict == Verdict.Allow && NotificationRules.dismissAsks(detail.pkgs, cfg.policies)) {
                verdict = Verdict.Confirm("Should I clear ${detail.who}?")
            }
        }
        val carries = going?.carries ?: Carries.OTHER
        if (verdict == Verdict.Allow && target?.standalone == true && carries != Carries.OTHER) {
            // A web search or address is outgoing data. What the tool itself returned is not "private", or
            // reading a result of a search would start asking; anything else read in this task is.
            if (web.fetches >= WebRule.MAX_FETCHES) {
                history += "$label -> not done: this task has already used the web ${WebRule.MAX_FETCHES} times. Do not search or read again; answer from what you have, or say what you could not find."
                listener.onStep(label, "web limit for this task reached", "Refused")
                return false
            }
            val value = command.args[if (carries == Carries.WEB_QUERY) "query" else "url"].orEmpty()
            val privateRead = fetchedDetails || readApps.any { it != "connection:${target.id}" }
            (WebRule.decide(carries, value, task, web, privateRead) as? WebRule.Decision.Ask)?.let { verdict = Verdict.Confirm(it.question) }
        } else if (verdict == Verdict.Allow && (going?.opens == true || going?.sendsOut == true) && command.args.values.any { it.isNotBlank() } && !ownWords && readApps.any { it != into }) {
            verdict = Verdict.Confirm("Should I ${going!!.does}${if (target!!.standalone) "" else " in ${target.label}"}? I have read other things during this task")
        }
        when (verdict) {
            // A shortcut is never judged a final button; if one ever were, it is refused like any other refusal.
            is Verdict.HandBack -> {
                routes.spoil("a shortcut was refused")
                history += "$label -> refused: that is the owner's to press"
                record(label, "refused: that is the owner's to press", "Refused")
                return false
            }

            is Verdict.Deny -> {
                routes.spoil("a shortcut was refused")
                history += "$label -> refused: ${verdict.reason}. Do it through an allowed app's screen instead, or say that you cannot."
                record(label, "refused: ${verdict.reason}", "Refused")
                return false
            }

            is Verdict.Confirm -> if (!cfg.dryRun) {
                // A yes on a locked phone could be anybody's, so nothing that needs one goes ahead.
                if (lockedRun) {
                    record(label, "refused: that needs the phone unlocked", "Refused")
                    finish(Locked.MESSAGE)
                    return true
                }
                val question = Asking.about(command, verdict.question, detail)
                _state.value = AgentState.AwaitingConfirmation(question)
                if (!ask(question)) {
                    routes.spoil("the owner said no")
                    record(label, "you said no", "You declined")
                    finish("Okay, I did not do that.")
                    return true
                }
                decided = "You approved"
            }

            Verdict.Allow -> Unit
        }
        if (cfg.dryRun) {
            record(label, "dry run", decided)
            finish("Dry run: I would use $label. Nothing was touched.")
            return true
        }
        _state.value = AgentState.Acting(label)
        val known = Catalog.find(command.connection)!!
        val action = known.action(command.action)!!
        // The job goes to the allowed app this connection belongs to, and to no other.
        val app = cfg.policies.firstOrNull { it.connection == known.id }?.pkg.orEmpty()
        // The same shortcut again and again gets nowhere. After two tries the planner is sent to the screen.
        if (command == lastUse && ++useRepeats >= MAX_REPEATS) {
            routes.spoil("a shortcut was repeated")
            history += "$label -> not done: this shortcut has already been tried twice. Do not use it again; carry on with what is on the app's screen."
            record(label, "already tried twice; using the screen instead", "Refused")
            return false
        }
        if (command != lastUse) useRepeats = 0
        lastUse = command
        val before = device.observe()
        if (action.carries != Carries.OTHER) web.fetches++
        val limit = if (action.carries != Carries.OTHER) WebLimits.RESULT else MAX_RESULT
        val whole = Redactor.text(connections.run(known.id, action.name, command.args, app), cfg.strictPrivacy)
        // A result that does not fit is cut, and the planner is told, so it does not take a short list for the whole one.
        var result = if (whole.length > limit) whole.take(limit) + "\n(cut off: the result was longer than can be shown)" else whole
        if (!action.changes) readApps += "connection:${known.id}"
        // The addresses in what came back, as the model sees them, are what it may use next without a question.
        if (result.startsWith("ok")) when (action.carries) {
            Carries.WEB_QUERY -> web.offer(result)
            Carries.WEB_ADDRESS -> web.linkedFrom(result)
            Carries.OTHER -> Unit
        }
        // If it opened an app, wait until that app really is in front (answering "which copy?" on
        // the way), so the next step is planned on the right screen and not on a chooser.
        if (action.opens && result.startsWith("ok")) {
            val arrived = cfg.policies.firstOrNull { it.pkg == app }?.let { awaitFront(it, askOwner = false) } ?: "ok"
            if (arrived.contains("has not come to the front")) result += ". The app has not appeared yet; look at the screen before the next step"
            settle(before)
        }
        history += "$label -> $result"
        record(label, result.lineSequence().firstOrNull().orEmpty().take(80).ifBlank { "ok" }, decided)
        routes.acted(command, Screen("", emptyList()), replaying, result.startsWith("ok"))
        return false
    }

    private suspend fun step(
        command: Command,
        raw: Screen,
        screen: Screen,
        cfg: RunConfig,
        history: MutableList<String>,
        readApps: Set<String>,
        errand: Boolean,
    ): Outcome {
        val label = command.describe(screen)
        var decided = "Allowed"
        when (val verdict = SafetyGate.check(command, screen, cfg.policies, readApps, errand)) {
            is Verdict.HandBack -> {
                // Not run, not asked, not saved as a route: the step that would have been last never happened.
                routes.spoil("the last step is the owner's to press")
                history += "$label -> not done: this commits money or a booking, so it is the owner's to press"
                record(label, "handed back: you press it", "Handed back")
                return Outcome.HandedBack(verdict.what)
            }

            is Verdict.Deny -> {
                routes.spoil("a step was refused")
                history += "$label -> refused: ${verdict.reason}"
                record(label, "refused: ${verdict.reason}", "Refused")
                return Outcome.Refused(verdict.reason, verdict.advice)
            }

            is Verdict.Confirm -> if (!cfg.dryRun) {
                _state.value = AgentState.AwaitingConfirmation(verdict.question)
                if (!ask(verdict.question)) {
                    routes.spoil("the owner said no")
                    record(label, "you said no", "You declined")
                    finish("Okay, I did not do that.")
                    return Outcome.Stop
                }
                decided = "You approved"
            }

            Verdict.Allow -> Unit
        }

        if (cfg.dryRun) {
            record(label, "dry run", decided)
            finish("Dry run: I would $label. Nothing was touched.")
            return Outcome.Stop
        }

        _state.value = AgentState.Acting(label)
        var result = device.execute(command, raw)
        if (command is Command.OpenApp && result == "ok") result = awaitApp(command, cfg)
        stepOk = !result.startsWith("failed")
        history += "$label -> $result"
        record(label, result, decided)
        return Outcome.Continue
    }

    /** Writes a step into the activity record, saying so when it came from a saved route and not from the model. */
    private fun record(what: String, result: String, verdict: String) =
        listener.onStep(if (replaying) "$what (replayed)" else what, result, verdict)

    /**
     * After launching an app, waits until it is really in front. Some phones first ask something
     * (for example which copy of a cloned app to open); that is a system screen the assistant may
     * not touch, so it asks the owner to choose and waits for them.
     */
    private suspend fun awaitApp(command: Command.OpenApp, cfg: RunConfig): String {
        val target = resolveApp(command.app, cfg.policies) ?: return "ok"
        return awaitFront(target)
    }

    /**
     * Waits for an app Kindly has just opened to come to the front. If the phone asks which of two
     * copies to open, the one with the app's own name is picked; if something else is in the way,
     * the owner is asked to deal with it.
     */
    private suspend fun awaitFront(target: AppPolicy, askOwner: Boolean = true): String {
        var pickedCopy = false
        suspend fun arrives(withinMillis: Long): Boolean {
            var waited = 0L
            while (waited < withinMillis) {
                if (device.observe().pkg == target.pkg) return true
                // Give the app a moment first; then, if the phone is asking which copy, answer once.
                if (!pickedCopy && waited >= COPY_CHECK_MILLIS && device.chooseCopy(target.label)) pickedCopy = true
                delay(POLL_MILLIS)
                waited += POLL_MILLIS
            }
            return device.observe().pkg == target.pkg
        }
        if (arrives(APP_START_MILLIS)) return "ok, ${target.label} is now in front"
        // After a shortcut the app may simply not need to appear; the owner is not bothered about it.
        if (!askOwner) return "ok, but ${target.label} has not come to the front"
        _state.value = AgentState.Acting("Waiting for you to choose on screen")
        user.say("Your phone is asking something before it opens ${target.label}. Please choose on screen.")
        return if (arrives(OWNER_CHOICE_MILLIS)) "ok, ${target.label} is now in front"
        else "failed: ${target.label} did not come to the front"
    }

    /**
     * An ordinary phone call. The contact is looked up on the phone, the owner is always asked
     * with the name and the end of the number, and only then is the call placed.
     * Returns true when the run is over.
     */
    private suspend fun call(command: Command.Call, task: String, cfg: RunConfig, history: MutableList<String>): Boolean {
        // A call is only ever placed when the owner asked for one. If the planner reaches for it
        // on its own (a misheard word, a confused step), it is refused and told what was asked.
        if (!CallWords.present(task)) {
            if (++callRefusals > 1) {
                finish("I got confused and stopped. You did not ask for a call, so I did not make one.")
                return true
            }
            history += "call ${command.who} -> refused: the owner did not ask for a call. Do not call anyone. Do what they asked instead."
            listener.onStep("call ${command.who}", "refused: you did not ask for a call", "Refused")
            return false
        }
        // If the owner named an app, the call belongs inside that app, whatever the planner chose.
        cfg.policies.firstOrNull { task.contains(it.label, ignoreCase = true) }?.let { app ->
            history += "call ${command.who} -> not done: the owner asked for a call inside ${app.label}. Get to that person's chat in ${app.label} (with its chat shortcut if one is listed under Connections, otherwise by opening the app) and tap its voice call button."
            listener.onStep("call ${command.who}", "redirected to ${app.label}", "Allowed")
            return false
        }
        if (!cfg.allowCalls) {
            // Without a named app there may still be an allowed app that can place the call.
            if (++callRefusals > 1) {
                finish("I can't place ordinary phone calls yet. Turn on Phone calls in Settings, or name the app to call in.")
                return true
            }
            history += "call ${command.who} -> not available: ordinary phone calls are switched off. If an allowed app can call this person, open it and tap its call button; otherwise say so and finish."
            listener.onStep("call ${command.who}", "phone calls are off", "Refused")
            return false
        }
        val typed = command.who.filter { it.isDigit() || it == '+' }
        val isNumber = typed.length >= 5 && command.who.all { it.isDigit() || it in "+-() " }
        // "my wife" becomes the saved name here, on the phone; a private entry works too, since nothing is sent.
        val who = Disclosure.localName(profile.profile(), command.who) ?: command.who
        val matches = if (isNumber) listOf(Contact(command.who.trim(), typed)) else device.contacts(who)

        if (matches.isEmpty()) {
            history += "call ${command.who} -> failed: no contact with that name in the phone's contacts"
            listener.onStep("call ${command.who}", "no contact with that name", "Allowed")
            return false
        }
        if (matches.size > 1) {
            val names = matches.map { it.name }
            pendingQuestion = "Earlier request: $task\nYou asked the user which contact to call out of: ${names.joinToString(", ")}"
            finish("I found ${names.dropLast(1).joinToString(", ")} and ${names.last()}. Which one should I call?")
            return true
        }

        val contact = matches.single()
        val label = "call ${contact.name}"
        if (cfg.dryRun) {
            listener.onStep(label, "dry run", "Allowed")
            finish("Dry run: I would $label. Nothing was touched.")
            return true
        }
        val ending = contact.number.takeLast(3)
        _state.value = AgentState.AwaitingConfirmation("Should I call ${contact.name}?")
        if (!ask("Should I call ${contact.name}, on the number ending $ending?")) {
            listener.onStep(label, "you said no", "You declined")
            finish("Okay, I did not call.")
            return true
        }
        _state.value = AgentState.Acting(label)
        val result = device.placeCall(contact.number)
        listener.onStep(label, result, "You approved")
        finish(if (result == "ok") "Calling ${contact.name}." else "I could not place the call: ${result.removePrefix("failed: ")}.")
        return true
    }

    /** Waits for the screen to actually change after an action, up to a few seconds, before looking again. */
    private suspend fun settle(before: Screen, fast: Boolean = false) {
        if (fast) {
            // A replayed step is waiting on nothing but the screen, so a fixed 700 ms is the slowest part of it.
            // Carry on as soon as the screen has changed and then stood still for two looks in a row. The upper
            // bound is the same as below, and if the screen is still half-built the next step's check will say so.
            val limit = settleMillis + SETTLE_CHECKS * POLL_MILLIS
            var waited = 0L
            var changed: Screen? = null
            while (waited < limit) {
                delay(FAST_POLL_MILLIS)
                waited += FAST_POLL_MILLIS
                val now = device.observe()
                if (now == before) { changed = null; continue }
                if (now == changed) return
                changed = now
            }
            return
        }
        delay(settleMillis)
        repeat(SETTLE_CHECKS) {
            if (device.observe() != before) return
            delay(POLL_MILLIS)
        }
    }

    private fun finish(message: String) {
        current?.let { asked ->
            recent.addLast("- Asked: \"$asked\". You reported: \"$message\"")
            while (recent.size > MAX_RECENT) recent.removeFirst()
        }
        current = null
        routes.end(false)
        _state.value = AgentState.Finished(message)
        listener.onFinished(message)
        user.say(message)
    }

    private companion object {
        const val MAX_STRIKES = 3
        const val MAX_REPEATS = 2
        const val MAX_RESULT = 2000
        const val COPY_CHECK_MILLIS = 1200L
        const val MAX_BATCH = 3
        const val MAX_RECENT = 3
        const val SETTLE_CHECKS = 5
        const val POLL_MILLIS = 400L
        const val FAST_POLL_MILLIS = 150L
        const val APP_START_MILLIS = 5_000L
        const val OWNER_CHOICE_MILLIS = 30_000L
    }
}

/** Requests simple enough to run without a model. They still go through the safety gate. */
object InstantCommands {
    private val SCROLL = Regex("^scroll (up|down|left|right)$")
    private val OPEN = Regex("^(?:open|launch|start) (.+)$")

    fun match(text: String, policies: List<AppPolicy>): Command? {
        val said = text.lowercase().trim().trimEnd('.', '!', '?').removePrefix("please ").removeSuffix(" please").trim()
        return when {
            said == "back" || said == "go back" -> Command.Back
            said == "home" || said == "go home" || said == "go to home" || said == "go to the home screen" -> Command.Home
            SCROLL.matches(said) -> Command.Scroll(Direction.valueOf(SCROLL.find(said)!!.groupValues[1].uppercase()))
            // Only when the name is an allowed app; anything else is left for the model to work out.
            OPEN.matches(said) -> resolveApp(OPEN.find(said)!!.groupValues[1], policies)?.let { Command.OpenApp(it.pkg) }
            else -> null
        }
    }
}

/** Tells a new instruction apart from a follow-up, so one request does not bleed into the next. */
object FreshStart {
    private val VERBS = setOf(
        "call", "ring", "dial", "phone", "open", "launch", "start", "send", "message", "text", "reply", "search", "find", "look",
        "play", "order", "buy", "book", "go", "show", "tell", "check", "set", "compare", "read", "write", "type", "scroll", "close",
    )
    private val POLITE = setOf("please", "kindly", "hey", "ok", "okay", "now", "then", "and", "can", "could", "you")
    private val BACK = Regex(
        "\\b(it|that|this|them|those|these|her|him|same|again|also|too|instead|another|more|previous|last|other|one|wahi|usko|use|phir|dobara)\\b",
        RegexOption.IGNORE_CASE,
    )

    private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotBlank() }

    /** True when the text reads as an instruction of its own ("call Rahul on WhatsApp") and not as an answer. */
    fun isNewRequest(text: String): Boolean {
        val said = words(text).dropWhile { it in POLITE }
        return said.size >= 2 && said.first() in VERBS && !BACK.containsMatchIn(text)
    }

    /** True when the text leans on what came before ("call her again", "the other one", "yes"). */
    fun refersBack(text: String): Boolean = words(text).size <= 3 && !isNewRequest(text) || BACK.containsMatchIn(text)
}

/** Words the question the owner is asked before a shortcut runs, so it reads like a sentence and not like a form. */
object Asking {
    fun about(command: Command.Use, fallback: String, detail: CallDetail? = null): String {
        val args = command.args.filterValues { it.isNotBlank() }
        // Whole, never cut: what the question names is what will be written, opened or sent.
        fun said(key: String) = args[key]?.trim()
        return when ("${command.connection}.${command.action}".lowercase()) {
            "calendar.create_event" -> buildString {
                append("Should I add \"${said("title") ?: "an event"}\" to your calendar")
                said("start")?.let { append(" at ${it.replace('T', ' ')}") }
                said("end")?.let { append(", until ${it.replace('T', ' ')}") }
                said("location")?.let { append(", at $it") }
                append("?")
            }
            // The whole reply is shown, not a cut of it: this is the owner's last look before it reaches someone.
            "notifications.reply" -> "Should I reply to ${detail?.who ?: "that notification"}${detail?.app?.let { " in $it" } ?: ""} with: \"${command.args["text"]?.trim().orEmpty()}\"?"
            "notifications.dismiss" -> "Should I clear ${detail?.who ?: "those notifications"}?"
            // What is deleted is read from the phone's own storage, so the owner sees the item and not the model's word for it.
            "reminders.delete" -> if (detail != null) "Should I delete ${detail.who}?" else "Should I delete ${said("kind") ?: "that"} number ${said("which") ?: "?"}?"
            // A web query or address is shown whole: a shortened one could hide what is being carried out.
            "answers.search", "answers.read" -> fallback
            "web.open" -> "Should I open ${said("url") ?: "that page"} in your browser?"
            else -> {
                val details = args.entries.joinToString(", ") { "${it.key}: ${it.value}" }
                fallback.removeSuffix("?") + (if (details.isBlank()) "?" else " ($details)?")
            }
        }
    }
}

/**
 * Whether the owner is asking, in general, what came in while they were away. Only the general
 * question counts: once an app is named ("any new messages in WhatsApp?") it is an ordinary
 * request, answered in that app.
 */
object Missed {
    private val ASKS = Regex(
        "\\b(what (did|have) i miss(ed)?|what (all )?i (have |had |\'ve )?miss(ed)?|did i miss (anything|something)|have i missed (anything|something)|anything i missed|" +
            "what'?s new|what is new|catch me up|any(thing)? new|any (new )?(notifications?|messages?|alerts?)|" +
            "(read|show|check|tell me) (me )?(my )?(new )?notifications?)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun asks(text: String, policies: List<AppPolicy>): Boolean =
        ASKS.containsMatchIn(text) && policies.none { it.label.isNotBlank() && text.contains(it.label, ignoreCase = true) }
}

/** Whether what the owner said asks for a call. Used to stop a call nobody asked for. */
object CallWords {
    private val WORDS = Regex("\\b(call|calls|calling|ring|dial|phone|telephone|facetime)\\b|कॉल|फोन|फ़ोन|baat\\s+kara", RegexOption.IGNORE_CASE)

    fun present(text: String): Boolean = WORDS.containsMatchIn(text)
}
