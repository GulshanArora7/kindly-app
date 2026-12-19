package dev.kindly.assistant.device

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import dev.kindly.assistant.core.AgentLoop
import dev.kindly.assistant.core.AgentState
import dev.kindly.assistant.core.FiringLimit
import dev.kindly.assistant.core.BargeIn
import dev.kindly.assistant.core.BatteryRule
import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.core.Heard
import dev.kindly.assistant.core.ListeningStatus
import dev.kindly.assistant.core.Meter
import dev.kindly.assistant.core.Profile
import dev.kindly.assistant.core.ProfileEntry
import dev.kindly.assistant.core.ProfileSource
import dev.kindly.assistant.core.Reach
import dev.kindly.assistant.core.Routine
import dev.kindly.assistant.core.RunConfig
import dev.kindly.assistant.core.FastLane
import dev.kindly.assistant.core.Instant
import dev.kindly.assistant.core.Lane
import dev.kindly.assistant.core.Planner
import dev.kindly.assistant.core.Reaches
import dev.kindly.assistant.core.TieredPlanner
import dev.kindly.assistant.web.Weather
import dev.kindly.assistant.core.SafetyGate
import dev.kindly.assistant.core.Shopping
import dev.kindly.assistant.core.Command
import dev.kindly.assistant.core.Verdict
import dev.kindly.assistant.core.Triggers
import dev.kindly.assistant.core.UserChannel
import dev.kindly.assistant.core.YesNo
import dev.kindly.assistant.device.connections.PhoneConnections
import dev.kindly.assistant.data.ActivityLog
import dev.kindly.assistant.data.SavedRoutes
import dev.kindly.assistant.data.Settings
import dev.kindly.assistant.llm.LlmFactory
import dev.kindly.assistant.core.routes.RoutePlanner
import dev.kindly.assistant.llm.ModelPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The accessibility service, and the app's composition root: it builds the agent loop and plugs
 * the Android adapters (screen and gestures, overlay, voice) into the loop's ports. It holds no
 * decision logic of its own.
 */
class AssistantService : AccessibilityService(), UserChannel {
    private val scope: CoroutineScope = MainScope()
    private lateinit var settings: Settings
    private lateinit var voice: VoiceIO
    private lateinit var overlay: Overlay
    private lateinit var loop: AgentLoop
    private lateinit var device: AccessibilityDevice
    private lateinit var connections: PhoneConnections
    private val instantPhone by lazy { InstantPhone(this) }
    private val weather by lazy { Weather.live() }
    private var instantJob: Job? = null

    /** The request about to start may begin on the fast model. Set afresh for every request. */
    @Volatile private var fastTurn = false
    private var clearStatus: Job? = null
    private var followUp: Job? = null
    private lateinit var wake: WakeListener
    private lateinit var stopWord: StopListener

    /** A spoken "stop" is listened for during a task only where the owner already chose hands-free. */
    private fun canSayStop() = settings.wakeWord && voice.hasMicPermission()

    /** A question is on its way to the owner, or on screen: from the loop, or from a routine or trigger asking first. */
    private fun questionPending() = loop.state.value is AgentState.AwaitingConfirmation || asking > 0
    @Volatile private var asking = 0

    /** Everything the rules for listening need to know, read afresh each time. */
    private fun bargeSituation(): BargeIn.Situation {
        val phone = phoneNow()
        return BargeIn.Situation(
            interruptOn = settings.interruptByVoice, handsFree = settings.wakeWord, micAllowed = phone.micAllowed,
            micReserved = MicUse.reserved, listeningToOwner = voice.isListening, speaking = voice.isSpeaking,
            taskRunning = loop.isRunning, questionPending = questionPending(), inCall = phone.inCall, locked = phone.locked,
        )
    }

    /** What the phone itself says: each of these is a question put to Android, which is slow next to reading a field. */
    private class PhoneNow(val micAllowed: Boolean, val locked: Boolean, val inCall: Boolean, val screenOn: Boolean, val saving: String?, val at: Long)

    @Volatile private var phoneSeen: PhoneNow? = null

    /**
     * The phone's state for the two listeners, which ask fifty times a second while the microphone is
     * open. Android is asked at most a few times a second and the answer reused in between, which
     * spares the battery. Only the listeners use this; every check that decides what Kindly may do asks afresh.
     */
    private fun phoneNow(): PhoneNow {
        val now = SystemClock.elapsedRealtime()
        phoneSeen?.let { if (now - it.at < PHONE_STATE_MS) return it }
        return PhoneNow(voice.hasMicPermission(), device.isLocked(), device.inCall(), screenOn(), savingWhy(), now).also { phoneSeen = it }
    }

    /**
     * Listening for the name is the one thing Kindly does all the time, so it is what gives way when the
     * battery matters most: in battery saver, or under 20 percent and not charging. The button still works.
     */
    private fun savingWhy(): String? {
        if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode) return BatteryRule.SAVER
        val battery = getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        return BatteryRule.pausedWhy(saver = false, percent = battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY), charging = battery.isCharging)
    }

    /** A word that counts was heard: do what the rules say. Interrupting is never an answer to a question. */
    private fun interrupted(keyword: BargeIn.Keyword, listen: BargeIn.Listen) {
        when (BargeIn.action(listen, keyword, loop.isRunning, questionPending(), followUp?.isActive == true)) {
            BargeIn.Action.IGNORE -> Unit
            BargeIn.Action.STOP_SPEECH -> voice.stopSpeaking()
            BargeIn.Action.STOP_SPEECH_AND_LISTEN -> {
                voice.stopSpeaking()
                talk()
            }
            BargeIn.Action.STOP_EVERYTHING -> {
                val wasRunning = loop.isRunning
                stopAll()
                if (wasRunning) flash("Stopped, because you said stop.")
            }
        }
    }

    /** Routines that came due while the phone was locked or Kindly was busy, with when they came due. */
    private val waiting = ArrayDeque<Pair<Routine, Long>>()
    private var startingRoutine: Job? = null
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = startWaitingRoutine()
    }

    private fun screenOn(): Boolean = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive


    /** What hands-free last heard, for the Settings page. */
    val handsFreeStatus: StateFlow<String> get() = wake.status

    /** Starts or stops hands-free listening to match the setting. */
    fun refreshWake() {
        if (!::wake.isInitialized) return
        if (settings.wakeWord) wake.start() else wake.stop()
        // "Stop" is heard during a task with hands-free; talking time is listened to when interrupting by voice is on.
        if (::stopWord.isInitialized) { if (settings.wakeWord || settings.interruptByVoice) stopWord.start() else stopWord.stop() }
    }

    /** A routine has come due. It starts now if it can; otherwise it waits for the phone to be unlocked and idle. */
    fun routineDue(routine: Routine) {
        waiting.addLast(routine to SystemClock.elapsedRealtime())
        startWaitingRoutine()
    }

    /**
     * A reminder is due. It is said aloud only if the phone is unlocked and nothing else is going
     * on; the notification is what the owner relies on, so this is a bonus. The words are only
     * spoken, never treated as a request.
     */
    /** Says a due reminder aloud and shows it over the screen. Returns false when it could not, so the caller knows nobody was told. */
    fun reminderDue(text: String): Boolean {
        // A reminder is the owner's own words coming back to them, not a task, so it is said on a locked
        // phone too, as an alarm would ring. It never talks over a call, a task or the owner speaking.
        if (loop.isRunning || voice.isListening || device.inCall()) return false
        flash("Reminder: $text")
        say("Reminder: $text")
        return true
    }

    private fun startWaitingRoutine() {
        // A routine that could not start within two hours is dropped; it will come round again.
        while (waiting.isNotEmpty() && SystemClock.elapsedRealtime() - waiting.first().second > ROUTINE_PATIENCE_MS) waiting.removeFirst()
        if (waiting.isEmpty() || startingRoutine?.isActive == true) return
        if (loop.isRunning || voice.isListening || device.isLocked() || device.inCall()) return
        val routine = waiting.removeFirst().first
        startingRoutine = scope.launch {
            followUp?.cancel()
            val go = announceAndAsk(
                routine.askFirst, "It's time for your routine: ${routine.text}. Shall I start?",
                "Starting your routine: ${routine.text}", "Starting your routine.", "Skipped your routine.",
            )
            if (go && !loop.isRunning && !device.isLocked()) {
                fastTurn = false
                loop.submit(routine.text, routine = true)
            }
        }
    }

    /**
     * What a routine and a trigger share before they start: either ask and wait for a yes, or say
     * what is about to happen and give a moment to stop it. False when the owner did not agree.
     */
    private suspend fun announceAndAsk(askFirst: Boolean, question: String, shown: String, spoken: String, skipped: String): Boolean {
        if (askFirst) {
            val agreed = withTimeoutOrNull(ROUTINE_ASK_MS) { confirm(question) }
            if (agreed != true) {
                flash(skipped)
                return false
            }
        } else {
            flash(shown)
            say(spoken)
            delay(4000)
        }
        return true
    }

    private val firing = FiringLimit({ SystemClock.elapsedRealtime() })

    /**
     * A notification arrived. If it fits a trigger and Kindly is free right now, the trigger starts;
     * otherwise nothing happens, and it is not kept for later (the notification itself is still
     * there for the owner). What the notification says is never looked at here: only which app and
     * who from. The Notifications tool must be on, and the app must still be one Kindly may read.
     */
    private fun notificationArrived(heard: Heard) {
        if ((settings.toolReaches()["notifications"] ?: Reach.OFF) == Reach.OFF) return
        val trigger = Triggers.pick(settings.triggers(), heard, settings.policies()) ?: return
        if (loop.isRunning || voice.isListening || device.isLocked() || device.inCall() || startingRoutine?.isActive == true) return
        // Counted only now, so a notification that could not start anything does not use up the allowance.
        if (!firing.allow(trigger.id)) return
        startingRoutine = scope.launch {
            followUp?.cancel()
            val go = announceAndAsk(
                trigger.askFirst, Triggers.question(trigger),
                Triggers.announcement(trigger), Triggers.announcement(trigger), "Skipped.",
            )
            // The owner may have changed things while Kindly was asking.
            val now = settings.triggers().firstOrNull { it.id == trigger.id }
            if (go && now != null && Triggers.matches(now, heard, settings.policies()) && !loop.isRunning && !device.isLocked() && !device.inCall()) {
                fastTurn = false
                loop.submit(now.text, arrived = heard)
            }
        }
    }

    private var lastFinishedAt = 0L

    /** How many requests in a row came from listening after a task, with nobody calling Kindly in between. */
    private var followUps = 0
    private val heard = MutableStateFlow<String?>(null)

    /** What the assistant is doing right now. */
    val state: StateFlow<AgentState> get() = loop.state

    /** Non-null while listening: the words heard so far (empty until the first word). */
    val hearing: StateFlow<String?> = heard

    override fun onServiceConnected() {
        super.onServiceConnected()
        settings = Settings(this)
        // The orb over other apps wears the colours the owner chose.
        Look.current = settings.look
        ActivityLog.init(this)
        SavedRoutes.init(this)
        voice = VoiceIO(
            this, stt = { settings.sttConfig() }, lock = { settings.voiceLockConfig() },
            splitSpeech = { settings.interruptByVoice && voice.hasMicPermission() },
            patience = { settings.patience },
        )
        overlay = Overlay(this, onTalk = ::talk, onStop = ::stopAll, showButton = { settings.floatingButton }, canSayStop = ::canSayStop)
        device = AccessibilityDevice(this) { settings.policies() }
        connections = PhoneConnections(this, people = { device.contacts(it) }, policies = { settings.policies() }, searchChoice = { settings.searchChoice() })
        loop = AgentLoop(
            scope = scope,
            device = device,
            user = this,
            config = { RunConfig(settings.policies(), settings.dryRun, settings.allowCalls, tools = settings.toolReaches(), strictPrivacy = settings.strictPrivacy,
                whileLocked = settings.wakeWhileLocked, voiceChecked = settings.voiceLock) },
            connections = connections,
            clock = { PhoneConnections.now() },
            plannerFactory = {
                val usual = ModelPlanner(LlmFactory.create(settings))
                // A plain question may start on the owner's fast model. It can only answer, ask or search the web;
                // anything else is handed to the usual model before it is done.
                val fastModel = if (fastTurn) settings.fastModelInUse() else null
                val base: Planner = if (fastModel == null) usual else {
                    ActivityLog.onStep("${Lane.FAST_STEP} ($fastModel)", "ok", "Allowed")
                    TieredPlanner(ModelPlanner(LlmFactory.create(settings, fastModel)), usual) {
                        ActivityLog.onStep(Lane.HANDED_STEP, "it needed more than an answer", "Allowed")
                    }
                }
                RoutePlanner(base, SavedRoutes.book)
            },
            routes = SavedRoutes.book,
            listener = ActivityLog,
            meter = Meter { settings.takeModelCall() },
            profile = object : ProfileSource {
                override fun profile(): Profile = settings.profile
                override fun add(entry: ProfileEntry) = settings.addProfileEntry(entry)
            },
        )
        overlay.show()
        scope.launch { loop.state.collect { render(it) } }
        scope.launch { NotificationReader.arrivals.collect { notificationArrived(it) } }
        stopWord = StopListener(
            context = this, scope = scope,
            // The rules decide: never during a call, on a locked phone, with the microphone taken, or
            // while Kindly is listening to the owner. With the setting off, nothing during speech, as before.
            listenFor = { BargeIn.listen(bargeSituation()) },
            lock = { settings.voiceLockConfig() },
            moment = { voice.speechMoment() },
            onHit = ::interrupted,
        )
        wake = WakeListener(
            context = this, scope = scope,
            mayListen = {
                // What Kindly itself is doing is read every time; what the phone says is reused for a moment (see phoneNow).
                settings.wakeWord && !MicUse.reserved && !loop.isRunning && !voice.isListening && !voice.isSpeaking &&
                    followUp?.isActive != true && instantJob?.isActive != true && startingRoutine?.isActive != true &&
                    phoneNow().let { it.micAllowed && (!it.locked || settings.wakeWhileLocked) && !it.inCall && it.screenOn && it.saving == null }
            },
            savingWhy = { phoneNow().saving },
            locked = { device.isLocked() },
            stt = { settings.sttConfig() }, lock = { settings.voiceLockConfig() },
            patience = { settings.patience },
            // A request that ran to the longest listened for in one breath is acted on, and the owner is told where it stopped.
            onRanLong = { request -> voice.speak(ListeningStatus.cutShort(request)) },
            onName = {
                // Show at once that the name was heard, while the rest of the sentence is still being said.
                clearStatus?.cancel()
                heard.value = ""
                overlay.shopping = false
                overlay.render(BubbleMode.LISTENING, "Yes? I'm listening…")
            },
            onCalled = { request ->
                if (request.isBlank()) {
                    // Only the name: listen for the request in the usual way.
                    if (!voice.isListening && !loop.isRunning) talk()
                } else if (!loop.isRunning) {
                    heard.value = null
                    voice.acknowledge()
                    overlay.render(BubbleMode.WORKING, "Heard: $request")
                    begin(request, continuing = inConversation())
                }
            },
            onDropped = { reason ->
                if (!voice.isListening && !loop.isRunning) {
                    heard.value = null
                    // Never vanish without a word: say that it was not caught, so it is clear to try again.
                    flash(reason.ifBlank { "I didn't catch that. Please say it again." })
                }
            },
        )
        refreshWake()
        registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT))
        RoutineScheduler.sync(this)
        connected.value = this
    }

    // The loop reads the screen itself; events are only used to tuck the floating button away
    // while Kindly's own screen is open.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!::overlay.isInitialized || !::device.isInitialized) return
        val front = device.frontPackage() ?: return
        overlay.setBubbleVisible(front != packageName)
    }

    override fun onInterrupt() {
        stopAll()
    }

    override fun onDestroy() {
        connected.value = null
        if (::wake.isInitialized) wake.stop()
        if (::stopWord.isInitialized) stopWord.stop()
        runCatching { unregisterReceiver(unlocked) }
        if (::loop.isInitialized) {
            loop.stop()
            overlay.remove()
            voice.release()
        }
        scope.cancel()
        super.onDestroy()
    }

    /** Applies a changed "floating button" setting straight away. */
    fun refreshControls() {
        if (::overlay.isInitialized) overlay.refresh()
    }

    /** Starts a typed request, from the app's own screen. */
    fun submit(text: String) {
        followUp?.cancel()
        followUps = 0
        voice.stopSpeaking()
        // A typed request is answered on Kindly's own screen, which shows what the loop reports, so it always goes that way.
        toModel(text, continuing = inConversation())
    }

    /** A request within a couple of minutes of the last one is treated as part of the same conversation. */
    private fun inConversation(): Boolean =
        lastFinishedAt != 0L && SystemClock.elapsedRealtime() - lastFinishedAt < CONVERSATION_WINDOW_MS

    /**
     * After a task ends, or when Kindly has asked something, listens for what comes next so there
     * is no need to open Kindly or tap anything. Silence ends the conversation quietly.
     */
    private fun listenForFollowUp(spoken: String) {
        followUp?.cancel()
        // During a call Kindly stays out of the way until the button is pressed again.
        if (!settings.conversation || !voice.hasMicPermission() || device.inCall()) return
        // In an app the owner marked as a shopping app, the session goes on for as long as they keep
        // talking, and the wait for each request is longer. It ends with silence, "done", or leaving the app.
        val shopping = shoppingNow()
        overlay.shopping = shopping
        // Everywhere else Kindly listens on after a task only so many times in a row. After that it goes quiet
        // until it is called again, so sound in the room cannot keep it working by itself.
        if (!shopping && followUps >= MAX_FOLLOW_UPS) {
            followUps = 0
            return
        }
        followUp = scope.launch {
            // Let the reply finish being read out first, or the microphone would hear Kindly itself.
            voice.awaitQuiet()
            if (loop.isRunning || voice.isListening || device.inCall()) return@launch
            clearStatus?.cancel()
            heard.value = ""
            overlay.render(BubbleMode.LISTENING, if (shopping) Shopping.PROMPT else "Anything else? Say it, or stay quiet to finish.")
            // Only a voice close to the phone counts here, and the wait is short (longer while shopping).
            val said = if (shopping) hearWhileShopping() else voice.listenOnce(near = true)
            heard.value = null
            when {
                said.isNullOrBlank() || DONE_WORDS.containsMatchIn(said) -> {
                    followUps = 0
                    overlay.render(BubbleMode.IDLE, null)
                }
                // Scrolling, going back and the one Add to cart button are done at once, then Kindly listens again.
                shopping && shoppingNow() && shoppingStep(said) -> {
                    lastFinishedAt = SystemClock.elapsedRealtime()
                    listenForFollowUp("")
                }
                else -> {
                    if (!shopping) followUps++
                    if (voice.ranLong) voice.speak(ListeningStatus.cutShort(said))
                    begin(said, continuing = true)
                }
            }
        }
    }

    /** The app in front is one the owner allowed and marked as a shopping app, and the phone is unlocked. */
    private fun shoppingNow(): Boolean = !device.isLocked() && Shopping.inSession(device.frontPackage(), settings.policies())

    /** Waits the longer shopping time for the next request. Some speech engines give up sooner, so it listens again until the time is up. */
    private suspend fun hearWhileShopping(): String? {
        val until = SystemClock.elapsedRealtime() + Shopping.WAIT_MILLIS
        voice.followUpWaitMillis = Shopping.WAIT_MILLIS
        try {
            while (true) {
                val said = voice.listenOnce(near = true)
                if (!said.isNullOrBlank() || SystemClock.elapsedRealtime() >= until || !shoppingNow()) return said
                delay(300)
            }
        } finally {
            voice.followUpWaitMillis = Shopping.USUAL_WAIT_MILLIS
        }
    }

    /**
     * Does a plain shopping request at once, without the model: scrolling, going back, or pressing the
     * one "Add to cart" button on screen. Each still passes the safety gate, and anything the gate
     * would not simply allow or ask about is left to the usual way. False when this was not such a request.
     */
    private suspend fun shoppingStep(said: String): Boolean {
        if (settings.dryRun) return false
        val quick = Shopping.quick(said)
        if (quick == null && !Shopping.asksAddToCart(said)) return false
        val screen = device.observe()
        val policies = settings.policies()
        val command = quick ?: Shopping.cartButton(screen)?.let { Command.Tap(it.index) } ?: return false
        when (val verdict = SafetyGate.check(command, screen, policies, errand = true)) {
            Verdict.Allow -> Unit
            is Verdict.Confirm -> if (!confirm(verdict.question)) {
                flash("Left it as it is.")
                return true
            }
            else -> return false
        }
        val result = device.execute(command, screen)
        if (result != "ok") flash("That did not work. Please try again.") else if (quick == null) flash("Tapped Add to cart.")
        // Kept in the Activity tab like any other request, marked as done without the model.
        ActivityLog.onStarted(said, false)
        ActivityLog.onStep(Lane.SHOPPING_STEP, result, "Allowed")
        ActivityLog.onFinished(when {
            result != "ok" -> "That did not work."
            quick == null -> "Tapped Add to cart."
            quick is Command.Back -> "Went back."
            else -> "Scrolled."
        })
        // Let the screen settle before listening again.
        delay(600)
        return true
    }

    /**
     * Where every request the owner makes starts. One that is plain enough is answered on the phone at
     * once (see [Instant]); the rest go to the model as before, a plain question starting on the fast model.
     */
    private fun begin(text: String, continuing: Boolean) {
        // In a shopping app, "scroll down", "go back" and "add it to cart" are done at once however Kindly was called.
        if (!loop.isRunning && !loop.awaitingAnswer && !device.inCall() && (Shopping.quick(text) != null || Shopping.asksAddToCart(text)) && shoppingNow()) {
            instantJob?.cancel()
            instantJob = scope.launch {
                if (shoppingStep(text)) {
                    lastFinishedAt = SystemClock.elapsedRealtime()
                    overlay.render(BubbleMode.IDLE, null)
                    listenForFollowUp("")
                } else toModel(text, continuing)
            }
            return
        }
        val instant = if (settings.instantCommands && !settings.dryRun && !loop.isRunning && !loop.awaitingAnswer && !device.isLocked() && !device.inCall()) {
            Instant.parse(text, java.time.LocalDateTime.now())
        } else null
        if (instant == null) {
            toModel(text, continuing)
            return
        }
        instantJob?.cancel()
        instantJob = scope.launch {
            val answer = answerAtOnce(instant)
            if (answer == null) {
                // Not possible just now (the clock app is not allowed, the weather is off or did not answer): the usual way.
                toModel(text, continuing)
                return@launch
            }
            ActivityLog.onStarted(text, false)
            ActivityLog.onStep(Lane.INSTANT_STEP, "ok", "Allowed")
            ActivityLog.onFinished(answer)
            lastFinishedAt = SystemClock.elapsedRealtime()
            flash(answer)
            say(answer)
            listenForFollowUp(answer)
        }
    }

    private fun toModel(text: String, continuing: Boolean) {
        val shopping = shoppingNow()
        // Never in a shopping app, on a locked phone, or when this may be the answer to a question Kindly asked.
        fastTurn = !shopping && !device.isLocked() && !loop.awaitingAnswer && settings.fastModelInUse() != null &&
            FastLane.fits(text, settings.policies().map { it.label })
        loop.submit(text, continuing = continuing, shopping = shopping)
    }

    /** Does an instant request and returns what to say, or null when it has to go to the model after all. */
    private suspend fun answerAtOnce(instant: Instant): String? = when (instant) {
        is Instant.Say -> instant.text
        is Instant.Torch -> instantPhone.torch(instant.on)
        is Instant.Volume -> instantPhone.volume(instant.up)
        Instant.Battery -> instantPhone.battery()
        is Instant.Media -> instantPhone.media(instant.key)
        is Instant.Clock -> {
            // Through the clock connection, and only if the owner's settings would allow the model the very same thing without asking.
            val policies = settings.policies()
            val use = Command.Use(Catalog.CLOCK.id, instant.action, instant.args)
            if (SafetyGate.checkUse(use, Reaches.from(policies, settings.toolReaches()), Reaches.askAlways(policies)) != Verdict.Allow) null
            else {
                val app = policies.firstOrNull { it.connection == Catalog.CLOCK.id }?.pkg.orEmpty()
                val result = connections.run(Catalog.CLOCK.id, instant.action, instant.args, app)
                if (result.startsWith("ok, ")) result.removePrefix("ok, ").replaceFirstChar { it.uppercase() } + "." else null
            }
        }
        is Instant.Weather -> if (!settings.weatherDirect) null else {
            overlay.render(BubbleMode.WORKING, "Checking the weather…")
            withContext(Dispatchers.IO) { weather.report(instant.place.split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }, instant.tomorrow) }
        }
    }

    fun stopAll() {
        instantJob?.cancel()
        followUp?.cancel()
        lastFinishedAt = 0L
        heard.value = null
        voice.cancelListening()
        voice.stopSpeaking()
        loop.stop()
    }

    /** Called from the quick-settings tile: closes the shade, then listens. */
    fun talkFromShade() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        scope.launch {
            delay(350)
            talk()
        }
    }

    /** Starts listening for one spoken request; a second call while listening cancels it. */
    fun talk() {
        if (loop.isRunning) return
        followUp?.cancel()
        followUps = 0
        if (voice.isListening) {
            voice.cancelListening()
            heard.value = null
            overlay.render(BubbleMode.IDLE, null)
            return
        }
        if (!voice.hasMicPermission()) {
            flash("Open Kindly and allow the microphone first.")
            return
        }
        clearStatus?.cancel()
        overlay.shopping = false
        overlay.render(BubbleMode.LISTENING, "Go ahead, I'm listening…")
        heard.value = ""
        voice.listen(
            onPartial = {
                heard.value = it
                overlay.render(BubbleMode.LISTENING, it)
            },
            onResult = {
                heard.value = null
                // The words are shown the moment they are known; they were only ever shown, not acted on, until now.
                overlay.render(BubbleMode.WORKING, ListeningStatus.heard(it))
                // Said before the task starts: the request is acted on as heard, and the owner knows it stopped there.
                if (voice.ranLong) voice.speak(ListeningStatus.cutShort(it))
                begin(it, continuing = inConversation())
            },
            onFailure = {
                heard.value = null
                flash(it)
            },
        )
    }

    private fun render(state: AgentState) {
        clearStatus?.cancel()
        when (state) {
            AgentState.Idle -> overlay.render(BubbleMode.IDLE, null)
            AgentState.Thinking -> overlay.render(BubbleMode.WORKING, "Thinking about the next step…")
            is AgentState.Acting -> overlay.render(BubbleMode.WORKING, state.what.replaceFirstChar { it.uppercase() })
            is AgentState.AwaitingConfirmation -> overlay.render(BubbleMode.WORKING, "Waiting for your OK below")
            is AgentState.Finished -> {
                startWaitingRoutine()
                lastFinishedAt = SystemClock.elapsedRealtime()
                flash(state.message)
                listenForFollowUp(state.message)
            }
        }
    }

    private fun flash(message: String) {
        clearStatus?.cancel()
        overlay.render(BubbleMode.MESSAGE, message)
        clearStatus = scope.launch {
            delay(7000)
            overlay.render(BubbleMode.IDLE, null)
        }
    }

    // ---- UserChannel ----

    /**
     * Asks before a sensitive step. The answer can be tapped or, if that is switched on, spoken:
     * whichever comes first wins and the other is called off.
     */
    override suspend fun confirm(question: String): Boolean = askOwner(question, voiceAllowed = true)

    /** For a task a notification started: only the on-screen Allow counts. A spoken yes is not listened for at all. */
    override suspend fun confirmByTap(question: String): Boolean = askOwner(question, voiceAllowed = false)

    private suspend fun askOwner(question: String, voiceAllowed: Boolean): Boolean {
        asking++
        try {
            return askOwnerNow(question, voiceAllowed)
        } finally {
            asking--
        }
    }

    private suspend fun askOwnerNow(question: String, voiceAllowed: Boolean): Boolean = coroutineScope {
        val byVoice = voiceAllowed && settings.voiceConfirm && voice.hasMicPermission()
        if (settings.speakReplies) voice.speak(question)
        val tapped = async { overlay.confirm(question, byVoice, longYes = settings.voiceLockConfig() != null) }
        val spoken = if (byVoice) async { hearYesNo(question) } else null
        val answer = select<Boolean> {
            tapped.onAwait { it }
            spoken?.onAwait { it }
        }
        tapped.cancel()
        spoken?.cancel()
        voice.cancelListening()
        answer
    }

    /** Listens until it hears a clear yes or no. Anything unclear is ignored, never taken as a yes. */
    private suspend fun hearYesNo(question: String): Boolean {
        // Wait for the question to finish being read out, or the microphone would hear Kindly itself.
        voice.awaitQuiet()
        // Keeps listening for as long as the prompt is on screen; tapping a button ends this.
        while (true) {
            val heard = voice.listenForAnswer()
            val said = heard?.words.orEmpty()
            if (heard?.voiceMismatch == true) {
                overlay.showHeard(said, mismatch = true)
                delay(400)
                continue
            }
            when (YesNo.parse(said)) {
                // A no is taken from anyone but a voice that is clearly somebody else's (those never get this far).
                false -> return false
                true -> if (heard?.ownerConfirmed == true) return true else overlay.showHeard(said, needLonger = true)
                null -> overlay.showHeard(said)
            }
            delay(400)
        }
        @Suppress("UNREACHABLE_CODE")
        awaitCancellation()
    }

    override fun say(message: String) {
        // Never talk over the owner's call.
        if (settings.speakReplies && !device.inCall()) voice.speak(message)
    }

    companion object {
        private const val CONVERSATION_WINDOW_MS = 2 * 60 * 1000L
        private const val MAX_FOLLOW_UPS = 2
        private const val PHONE_STATE_MS = 300L
        private const val ROUTINE_PATIENCE_MS = 2 * 60 * 60 * 1000L
        private const val ROUTINE_ASK_MS = 2 * 60 * 1000L
        private val DONE_WORDS = Regex(
            "^(no|nope|nothing|no thanks|no thank you|that'?s all|that is all|stop|done|bas|nahi|kuch nahi)[.!]?$",
            RegexOption.IGNORE_CASE,
        )
        private val connected = MutableStateFlow<AssistantService?>(null)

        /** The running service, or null while it is switched off in Accessibility settings. */
        val instance: StateFlow<AssistantService?> = connected
    }
}
