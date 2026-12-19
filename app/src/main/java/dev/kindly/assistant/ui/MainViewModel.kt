package dev.kindly.assistant.ui

import dev.kindly.assistant.device.MicUse
import kotlinx.coroutines.delay
import android.os.Build
import dev.kindly.assistant.core.SetupCode
import dev.kindly.assistant.core.Catalog
import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.kindly.assistant.core.Connection
import dev.kindly.assistant.core.Patience
import dev.kindly.assistant.core.Reach
import dev.kindly.assistant.device.NotificationReader
import dev.kindly.assistant.web.WebAnswers
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.AppRisk
import dev.kindly.assistant.core.AppRules
import dev.kindly.assistant.core.Profile
import dev.kindly.assistant.core.ProfileEntry
import dev.kindly.assistant.core.ReplyLanguage
import dev.kindly.assistant.core.Routine
import dev.kindly.assistant.core.Trigger
import dev.kindly.assistant.core.Triggers
import dev.kindly.assistant.core.Tone
import dev.kindly.assistant.core.UserFacingException
import dev.kindly.assistant.core.VoiceStrictness
import dev.kindly.assistant.core.Voiceprint
import dev.kindly.assistant.data.ActivityLog
import dev.kindly.assistant.data.SavedRoutes
import dev.kindly.assistant.data.Provider
import dev.kindly.assistant.data.Settings
import dev.kindly.assistant.device.Look
import dev.kindly.assistant.device.connections.PhoneConnections
import dev.kindly.assistant.device.AssistantService
import dev.kindly.assistant.device.RoutineScheduler
import dev.kindly.assistant.device.SpeechCapture
import dev.kindly.assistant.device.SttEngine
import dev.kindly.assistant.device.VoiceGuard
import dev.kindly.assistant.llm.LlmFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledApp(val pkg: String, val label: String)

/** Where the "set up my voice" flow has got to. */
sealed interface Enrolment {
    data object Idle : Enrolment
    data class Downloading(val percent: Int) : Enrolment
    /** Where one recording has got to, so the screen can always say whether it is listening. */
    enum class Stage { GET_READY, LISTENING, GOT_IT, MISSED }

    data class Speak(val number: Int, val total: Int, val phrase: String, val stage: Stage = Stage.LISTENING, val retry: Boolean) : Enrolment
    data object Done : Enrolment
    data class Failed(val message: String) : Enrolment
}

private val ENROL_PHRASES = listOf(
    "Kindly, open my messages and read the latest one",
    "Call my family and tell them I am on the way",
    "What is on this screen right now",
    "Yes, go ahead and send it",
)

/** A change waiting for the screen lock. [action] runs only after the phone's owner has confirmed. */
class PendingAuth(val reason: String, val action: () -> Unit)

/** State for all four tabs. The screens only read these values and call these functions. */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)

    var provider by mutableStateOf(settings.provider)
        private set
    var model by mutableStateOf(settings.model(settings.provider))
        private set
    var apiKey by mutableStateOf(settings.apiKey(settings.provider))
        private set
    var customBaseUrl by mutableStateOf(settings.customBaseUrl)
        private set
    var dryRun by mutableStateOf(settings.dryRun)
        private set
    var speakReplies by mutableStateOf(settings.speakReplies)
        private set
    var voiceConfirm by mutableStateOf(settings.voiceConfirm)
        private set

    var floatingButton by mutableStateOf(settings.floatingButton)
        private set

    fun updateFloatingButton(value: Boolean) {
        floatingButton = value
        settings.floatingButton = value
        service.value?.refreshControls()
    }

    var conversation by mutableStateOf(settings.conversation)
        private set

    fun updateConversation(value: Boolean) {
        conversation = value
        settings.conversation = value
    }

    var allowCalls by mutableStateOf(settings.allowCalls)
        private set

    /** Whether Android has granted the Contacts and Phone permissions that phone calls need. */
    var callPermissions by mutableStateOf(false)
        private set

    fun updateAllowCalls(value: Boolean, then: () -> Unit = {}) {
        val apply = {
            allowCalls = value
            settings.allowCalls = value
            then()
        }
        if (value) guarded("Let Kindly place phone calls", apply) else apply()
    }

    // ---- Phone tools ----

    /** The phone tools that are switched on, each with how far it may go. */
    var tools by mutableStateOf(settings.toolReaches())
        private set

    /** Whether Android has been given notification access, for the Notifications tool. Checked when the screen resumes. */
    var notificationAccess by mutableStateOf(false)
        private set

    /** Switching a tool on, or letting it do more, needs the screen lock. Turning it down never does. */
    fun updateTool(id: String, reach: Reach, then: () -> Unit = {}) {
        val apply = {
            settings.setToolReach(id, reach)
            tools = settings.toolReaches()
            // The notification listener exists in the system's list only while its tool is on.
            if (id == NotificationReader.ID) NotificationReader.enable(getApplication(), reach != Reach.OFF)
            then()
        }
        val label = Catalog.find(id)?.label ?: id
        if (reach.ordinal > (tools[id] ?: Reach.OFF).ordinal) guarded("Let Kindly use $label", apply) else apply()
    }

    // ---- Web answers: which search service, and its key ----

    var searchUsesBrave by mutableStateOf(settings.searchUsesBrave)
        private set

    /** The key is typed as a draft and only used once saved, like the model key. */
    var searchKey by mutableStateOf(settings.searchKey)
        private set
    var searchKeyUnsaved by mutableStateOf(false)
        private set
    var searchNote by mutableStateOf<String?>(null)
        private set
    var searchTesting by mutableStateOf(false)
        private set

    /** Changes where the owner's searches are sent, so it needs the screen lock like changing the model does. */
    fun updateSearchService(brave: Boolean) = guarded("Change where web searches are sent") {
        settings.searchUsesBrave = brave
        searchUsesBrave = brave
        searchNote = null
    }

    fun editSearchKey(value: String) {
        searchKey = value
        searchKeyUnsaved = true
    }

    fun saveSearchKey(then: () -> Unit = {}) {
        val store = {
            settings.searchKey = searchKey
            searchKey = settings.searchKey
            searchKeyUnsaved = false
            searchNote = "Saved."
            then()
        }
        if (searchKey.trim() != settings.searchKey) guarded("Change the search key", store) else store()
    }

    /** Saves, then runs one real search to show whether the chosen service answers. */
    fun testSearch() = saveSearchKey {
        searchTesting = true
        searchNote = "Testing…"
        viewModelScope.launch {
            searchNote = withContext(Dispatchers.IO) {
                try {
                    WebAnswers.live { settings.searchChoice() }.test()
                } catch (e: Exception) {
                    "The test failed: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            searchTesting = false
        }
    }

    // ---- Routines and hands-free ----

    var routines by mutableStateOf(settings.routines())
        private set

    private fun storeRoutines(list: List<Routine>) {
        settings.saveRoutines(list)
        routines = list
        RoutineScheduler.sync(getApplication())
    }

    /** A new routine lets Kindly start on its own, so it needs the screen lock. */
    fun addRoutine(text: String, hour: Int, minute: Int, days: Set<Int>) = guarded("Let Kindly start this on its own") {
        storeRoutines(routines + Routine(System.currentTimeMillis(), text.trim(), hour, minute, days))
    }

    fun setRoutineEnabled(routine: Routine, enabled: Boolean) {
        val apply = { storeRoutines(routines.map { if (it.id == routine.id) it.copy(enabled = enabled) else it }) }
        if (enabled) guarded("Let Kindly start this on its own", apply) else apply()
    }

    fun setRoutineAskFirst(routine: Routine, askFirst: Boolean) {
        val apply = { storeRoutines(routines.map { if (it.id == routine.id) it.copy(askFirst = askFirst) else it }) }
        if (askFirst) apply() else guarded("Let this routine start without asking", apply)
    }

    fun removeRoutine(routine: Routine) {
        RoutineScheduler.cancel(getApplication(), routine.id)
        storeRoutines(routines.filterNot { it.id == routine.id })
    }

    // ---- Triggers: start a request when a notification arrives ----

    var triggers by mutableStateOf(settings.triggers())
        private set

    private fun storeTriggers(list: List<Trigger>) {
        settings.saveTriggers(list)
        triggers = list
    }

    /** A trigger lets Kindly start on its own, so making one needs the screen lock. */
    fun addTrigger(app: AppPolicy, sender: String, text: String) {
        if (!Triggers.usable(sender, text) || app !in Triggers.choices(policies)) return
        guarded("Let Kindly start this when a notification arrives") {
            storeTriggers(triggers + Trigger(System.currentTimeMillis(), app.pkg, app.label, sender.trim(), text.trim()))
        }
    }

    fun setTriggerEnabled(trigger: Trigger, enabled: Boolean) {
        val apply = { storeTriggers(triggers.map { if (it.id == trigger.id) it.copy(enabled = enabled) else it }) }
        if (enabled) guarded("Let Kindly start this when a notification arrives", apply) else apply()
    }

    fun setTriggerAskFirst(trigger: Trigger, askFirst: Boolean) {
        val apply = { storeTriggers(triggers.map { if (it.id == trigger.id) it.copy(askFirst = askFirst) else it }) }
        if (askFirst) apply() else guarded("Let this trigger start without asking", apply)
    }

    fun removeTrigger(trigger: Trigger) = storeTriggers(triggers.filterNot { it.id == trigger.id })

    var look by mutableStateOf(settings.look.also { show(it) })
        private set

    var displaySize by mutableStateOf((Scale.entries.firstOrNull { it.name == settings.displaySize } ?: Scale.REGULAR).also { rescale(it) })
        private set

    fun updateDisplaySize(value: Scale) {
        displaySize = value
        settings.displaySize = value.name
        rescale(value)
    }

    fun updateLook(value: Look) {
        look = value
        settings.look = value
        show(value)
    }

    /** The direct connection that could stand in for this app's screen, if Kindly has one for that kind of app. */
    fun connectionFor(pkg: String): Connection? = PhoneConnections.offeredBy(getApplication(), pkg)

    var wakeWord by mutableStateOf(settings.wakeWord)
        private set

    /** Hands-free listening. The model that hears the name ships inside the app, so there is nothing to download. */
    fun updateWakeWord(value: Boolean) {
        val apply = {
            wakeWord = value
            settings.wakeWord = value
            // Switching hands-free on offers interrupting by voice too, unless that was already decided either way.
            if (value && !settings.interruptChosen) {
                settings.interruptByVoice = true
                interruptByVoice = true
            }
            service.value?.refreshWake()
            Unit
        }
        if (value) guarded("Let Kindly listen for its name", apply) else apply()
    }

    var wakeWhileLocked by mutableStateOf(settings.wakeWhileLocked)
        private set

    /** Answering on a locked phone gives Kindly more room, however little it may do there, so turning it on needs the unlock. */
    fun updateWakeWhileLocked(value: Boolean) {
        val apply = {
            wakeWhileLocked = value
            settings.wakeWhileLocked = value
            service.value?.refreshWake()
            Unit
        }
        if (value) guarded("Let Kindly answer on a locked phone", apply) else apply()
    }

    var interruptByVoice by mutableStateOf(settings.interruptByVoice)
        private set

    /** Cut Kindly off by voice. Turning it on gives Kindly more listening time, so it needs the unlock, like hands-free. */
    fun updateInterruptByVoice(value: Boolean) {
        val apply = {
            interruptByVoice = value
            settings.interruptByVoice = value
            service.value?.refreshWake()
            Unit
        }
        if (value) guarded("Let Kindly listen while it is talking", apply) else apply()
    }

    // ---- Only respond to my voice ----

    var voiceLock by mutableStateOf(settings.voiceLock)
        private set
    var voiceEnrolled by mutableStateOf(settings.voiceprint != null)
        private set
    var voiceStrictness by mutableStateOf(settings.voiceStrictness)
        private set
    var enrolment by mutableStateOf<Enrolment>(Enrolment.Idle)
        private set
    private var enrolJob: Job? = null

    fun updateVoiceLock(value: Boolean) {
        val apply = {
            voiceLock = value
            settings.voiceLock = value
        }
        // Turning the check off lets any voice in, so that is the direction that needs the screen lock.
        if (value) apply() else guarded("Let any voice give requests", apply)
    }

    var patience by mutableStateOf(settings.patience)
        private set

    /** Takes effect on the next request. It gives the assistant no more room, only more time to hear, so it needs no unlock. */
    fun updatePatience(value: Patience) {
        patience = value
        settings.patience = value
    }

    fun updateVoiceStrictness(value: VoiceStrictness) {
        val apply = {
            voiceStrictness = value
            settings.voiceStrictness = value
        }
        if (value.threshold >= voiceStrictness.threshold) apply() else guarded("Make the voice check less strict", apply)
    }

    /** Records the owner saying a few phrases and saves the result as their voiceprint. */
    fun startEnrolment() = guarded("Set up whose voice Kindly listens to") {
        enrolJob?.cancel()
        enrolJob = viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                if (!micGranted) throw UserFacingException("Allow the microphone first, on the Assistant tab.")
                if (!VoiceGuard.isModelReady(app)) {
                    enrolment = Enrolment.Downloading(0)
                    withContext(Dispatchers.IO) { VoiceGuard.download(app) { percent -> enrolment = Enrolment.Downloading(percent) } }
                }
                // Hands-free listening steps aside: the phrases contain Kindly's name, and on some phones
                // two listeners cannot share the microphone.
                MicUse.reserved = true
                delay(600)
                val samples = mutableListOf<FloatArray>()
                ENROL_PHRASES.forEachIndexed { index, phrase ->
                    var print: FloatArray? = null
                    var tries = 0
                    while (print == null) {
                        if (++tries > 3) throw UserFacingException("I couldn't hear that clearly. Try again somewhere quieter, holding the phone as you normally would.")
                        fun show(stage: Enrolment.Stage) {
                            enrolment = Enrolment.Speak(index + 1, ENROL_PHRASES.size, phrase, stage, retry = tries > 1)
                        }
                        // A moment to read the phrase before the microphone opens.
                        show(Enrolment.Stage.GET_READY)
                        delay(1100)
                        show(Enrolment.Stage.LISTENING)
                        print = withContext(Dispatchers.IO) {
                            SpeechCapture.record(keepGoing = { isActive })?.let { VoiceGuard.voiceprint(app, it.pcm) }
                        }
                        show(if (print != null) Enrolment.Stage.GOT_IT else Enrolment.Stage.MISSED)
                        delay(if (print != null) 800 else 1400)
                    }
                    samples += print
                }
                val owner = Voiceprint.average(samples)
                // If the recordings don't resemble each other, something went wrong (noise, two people talking).
                if (samples.any { Voiceprint.similarity(owner, it) < 0.45f }) {
                    throw UserFacingException("Those recordings didn't sound alike. Try again somewhere quieter, in your normal voice.")
                }
                settings.voiceprint = owner
                voiceEnrolled = true
                settings.voiceLock = true
                voiceLock = true
                enrolment = Enrolment.Done
            } catch (e: CancellationException) {
                enrolment = Enrolment.Idle
                throw e
            } catch (e: UserFacingException) {
                enrolment = Enrolment.Failed(e.message ?: "That didn't work.")
            } catch (e: Exception) {
                enrolment = Enrolment.Failed("That didn't work: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                MicUse.reserved = false
            }
        }
    }

    fun closeEnrolment() {
        enrolJob?.cancel()
        enrolment = Enrolment.Idle
    }

    fun forgetVoice() = guarded("Delete your voiceprint") {
        settings.voiceprint = null
        settings.voiceLock = false
        voiceEnrolled = false
        voiceLock = false
    }

    // ---- Speech recognition ----
    var sttEngine by mutableStateOf(settings.sttEngine)
        private set
    var sttBaseUrl by mutableStateOf(settings.sttBaseUrl)
        private set
    var sttModel by mutableStateOf(settings.sttModel)
        private set
    var sttKey by mutableStateOf(settings.sttKey)
        private set
    var sttLanguage by mutableStateOf(settings.sttLanguage)
        private set
    var sttUnsaved by mutableStateOf(false)
        private set
    var sttNote by mutableStateOf<String?>(
        // Said once, after an update took on-phone Whisper away from a phone that had the voice check on.
        if (settings.voiceCheckDropped) "On-phone Whisper has been removed. \"Only respond to my voice\" is now off: on this Android version it needs Whisper through a service." else null,
    )
        private set

    /** Switching to Whisper sends your voice to a service, so it needs the screen lock. */
    fun selectSttEngine(value: SttEngine) {
        val apply = {
            sttEngine = value
            settings.sttEngine = value
            settings.voiceCheckDropped = false
            sttNote = null
        }
        when {
            // Before Android 13 the phone's recogniser cannot be given Kindly's own recording, which the voice check needs.
            voiceLock && !value.canCheckVoice -> sttNote = "On this Android version, \"Only respond to my voice\" needs Whisper through a service. Turn it off before choosing this engine."
            value == SttEngine.WHISPER -> guarded("Send your voice to a transcription service", apply)
            else -> apply()
        }
    }

    fun editStt(baseUrl: String = sttBaseUrl, model: String = sttModel, key: String = sttKey, language: String = sttLanguage) {
        sttBaseUrl = baseUrl
        sttModel = model
        sttKey = key
        sttLanguage = language
        sttUnsaved = true
    }

    fun saveStt() {
        val store = {
            settings.sttBaseUrl = sttBaseUrl
            settings.sttModel = sttModel
            settings.sttKey = sttKey
            settings.sttLanguage = sttLanguage
            sttBaseUrl = settings.sttBaseUrl
            sttUnsaved = false
        }
        if (sttBaseUrl.trim().trimEnd('/') != settings.sttBaseUrl) guarded("Change where your voice is sent", store) else store()
    }

    /** Letting a spoken "yes" approve things is a loosening: anyone in earshot could say it. */
    fun updateVoiceConfirm(value: Boolean) {
        val apply = {
            voiceConfirm = value
            settings.voiceConfirm = value
        }
        if (value) guarded("Let a spoken yes approve things", apply) else apply()
    }
    var protectSettings by mutableStateOf(settings.protectSettings)
        private set
    var dailyLimit by mutableStateOf(settings.dailyLimit)
        private set
    var usedToday by mutableStateOf(settings.usedToday)
        private set
    var policies by mutableStateOf(settings.policies())
        private set
    var micGranted by mutableStateOf(false)
        private set

    /** Who the owner is to Kindly. Shown and edited on the Profile page. */
    var profile by mutableStateOf(settings.profile)
        private set

    private fun store(value: Profile) {
        settings.profile = value
        profile = settings.profile
    }

    fun saveIdentity(name: String, callMe: String) = store(profile.copy(name = name, callMe = callMe))

    fun updateUseName(value: Boolean) = store(profile.copy(useName = value))

    fun updateTone(value: Tone) = store(profile.copy(tone = value))

    fun updateReplyLanguage(value: ReplyLanguage) = store(profile.copy(language = value))

    fun addProfileEntry(entry: ProfileEntry) {
        settings.addProfileEntry(entry)
        profile = settings.profile
    }

    fun removeProfileEntry(entry: ProfileEntry) = store(profile.copy(entries = profile.entries - entry))

    /** Making an entry shareable is the direction that needs the screen lock; hiding one never does. */
    fun setEntryPrivate(entry: ProfileEntry, private: Boolean) {
        val apply = { store(profile.copy(entries = profile.entries.map { if (it == entry) it.copy(private = private) else it })) }
        if (private) apply() else guarded("Let this be shared with your model when needed", apply)
    }

    /** Whether the phone has a PIN, pattern, password or biometric lock at all. */
    var deviceSecure by mutableStateOf(false)
        private set
    var pendingAuth by mutableStateOf<PendingAuth?>(null)
        private set

    /** False until the welcome pages have been seen once. */
    var introSeen by mutableStateOf(settings.introSeen)
        private set

    fun finishIntro(name: String = "") {
        if (name.isNotBlank()) store(profile.copy(name = name.trim(), callMe = name.trim().substringBefore(' ')))
        settings.introSeen = true
        introSeen = true
    }
    private var unlockedUntil = 0L

    val service = AssistantService.instance
    val runs = ActivityLog.runs

    /** A model is chosen and has what it needs to be called. */
    val modelReady: Boolean
        get() = model.isNotBlank() &&
            if (provider == Provider.CUSTOM) customBaseUrl.isNotBlank() else apiKey.isNotBlank()

    init {
        ActivityLog.init(app)
        SavedRoutes.init(app)
    }

    // ---- Saved routes ----
    // Turning them on gives the assistant no new permission, and deleting only takes things away,
    // so none of this goes through the screen lock.

    val savedRoutes = SavedRoutes.book.routes
    var savedRoutesOn by mutableStateOf(settings.savedRoutes)
        private set

    fun updateSavedRoutes(on: Boolean) {
        savedRoutesOn = on
        settings.savedRoutes = on
    }

    fun deleteRoute(key: String) = SavedRoutes.book.delete(key)
    fun clearRoutes() = SavedRoutes.book.clear()

    fun refresh() {
        val app = getApplication<Application>()
        micGranted = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        deviceSecure = (app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure
        callPermissions = app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
            app.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        notificationAccess = NotificationReader.granted(app)
        // After an update Android keeps the access but may not connect the listener again by itself.
        if (notificationAccess && NotificationReader.ID in tools && NotificationReader.live == null) NotificationReader.reconnect(app)
        usedToday = settings.usedToday
        profile = settings.profile
    }

    // ---- Screen-lock gate ----
    // Any change that gives the assistant more room, or changes where your screen text is sent,
    // goes through here. Tightening never asks.

    private fun guarded(reason: String, action: () -> Unit) {
        val open = !protectSettings || !deviceSecure || SystemClock.elapsedRealtime() < unlockedUntil
        if (open) action() else pendingAuth = PendingAuth(reason, action)
    }

    fun authSucceeded() {
        unlockedUntil = SystemClock.elapsedRealtime() + UNLOCK_WINDOW_MS
        val waiting = pendingAuth
        pendingAuth = null
        waiting?.action?.invoke()
    }

    fun authCancelled() {
        pendingAuth = null
    }

    /** For revealing the key on screen. */
    fun withUnlock(reason: String, action: () -> Unit) = guarded(reason, action)

    // ---- Model ----

    // The model, key and address are typed as drafts and only take effect on Save, so a half-typed
    // key is never used and it is clear when a change has been stored.

    /** True while the fields hold something that has not been saved yet. */
    var modelUnsaved by mutableStateOf(false)
        private set

    /** Feedback under the buttons: "Saved.", the result of a test, or what went wrong. */
    var modelNote by mutableStateOf<String?>(null)
        private set
    var modelTesting by mutableStateOf(false)
        private set

    fun selectProvider(value: Provider) = guarded("Change where screen text is sent") {
        settings.provider = value
        provider = value
        model = settings.model(value)
        fastModel = settings.fastModel(value)
        apiKey = settings.apiKey(value)
        modelUnsaved = false
        modelNote = null
    }

    // ---- Setup code ----

    /** Makes a code holding this phone's model, key and choices. It carries the key, so it needs the screen lock. */
    fun makeSetupCode(password: String, includeKey: Boolean, then: (String) -> Unit) {
        val make = { then(SetupCode.write(settings.exportSetup(includeKey), password.trim())) }
        if (includeKey) guarded("Share your setup, including your key", make) else make()
    }

    /** Applies a pasted code. [then] gets a sentence to show: what happened, or what is wrong with the code. */
    fun useSetupCode(code: String, password: String, then: (String, Boolean) -> Unit) {
        when (val read = SetupCode.read(code, password.trim())) {
            SetupCode.Read.NotACode -> then("That is not a Kindly setup code. Copy the whole of it and try again.", false)
            SetupCode.Read.NeedsPassword -> then("This code has a password. Enter it below.", false)
            SetupCode.Read.WrongPassword -> then("That password does not open this code.", false)
            is SetupCode.Read.Ok -> guarded("Use a setup code: it changes where screen text is sent and which key is used") {
                val pm = getApplication<Application>().packageManager
                val added = settings.importSetup(read.setup) { pkg -> pm.getLaunchIntentForPackage(pkg) != null }
                reloadAfterSetup()
                then(
                    "Done. Kindly is set up like the phone the code came from." +
                        (if (settings.apiKey(settings.provider).isBlank() && settings.provider != Provider.CUSTOM) " The code had no key, so add your own on the Model page." else "") +
                        (if (added > 0) " $added ${if (added == 1) "app was" else "apps were"} added." else " Next, add your apps in the Apps tab."),
                    true,
                )
            }
        }
    }

    private fun reloadAfterSetup() {
        provider = settings.provider
        model = settings.model(provider)
        fastModel = settings.fastModel(provider)
        useFastModel = settings.useFastModel
        apiKey = settings.apiKey(provider)
        customBaseUrl = settings.customBaseUrl
        modelUnsaved = false
        modelNote = null
        dailyLimit = settings.dailyLimit
        instantCommands = settings.instantCommands
        weatherDirect = settings.weatherDirect
        sttEngine = settings.sttEngine
        sttBaseUrl = settings.sttBaseUrl
        sttModel = settings.sttModel
        sttKey = settings.sttKey
        sttLanguage = settings.sttLanguage
        sttUnsaved = false
        searchUsesBrave = settings.searchUsesBrave
        searchKey = settings.searchKey
        tools = settings.toolReaches()
        policies = settings.policies()
        wakeWord = settings.wakeWord
        wakeWhileLocked = settings.wakeWhileLocked
        interruptByVoice = settings.interruptByVoice
        floatingButton = settings.floatingButton
        conversation = settings.conversation
        speakReplies = settings.speakReplies
        voiceConfirm = settings.voiceConfirm
        patience = settings.patience
        allowCalls = settings.allowCalls
        dryRun = settings.dryRun
        strictPrivacy = settings.strictPrivacy
        look = settings.look.also { show(it) }
        displaySize = (Scale.entries.firstOrNull { it.name == settings.displaySize } ?: Scale.REGULAR).also { rescale(it) }
        routines = settings.routines()
        RoutineScheduler.sync(getApplication())
        // The listeners and the floating button follow the new choices at once.
        service.value?.refreshWake()
        service.value?.refreshControls()
    }

    /** The quicker model plain questions start on. Empty means one model for everything. */
    var fastModel by mutableStateOf(settings.fastModel(settings.provider))
        private set

    fun updateFastModel(value: String) {
        fastModel = value
        modelUnsaved = true
    }

    var useFastModel by mutableStateOf(settings.useFastModel)
        private set

    fun updateUseFastModel(value: Boolean) {
        useFastModel = value
        settings.useFastModel = value
    }

    var instantCommands by mutableStateOf(settings.instantCommands)
        private set

    fun updateInstantCommands(value: Boolean) {
        instantCommands = value
        settings.instantCommands = value
    }

    var weatherDirect by mutableStateOf(settings.weatherDirect)
        private set

    fun updateWeatherDirect(value: Boolean) {
        weatherDirect = value
        settings.weatherDirect = value
    }

    fun updateModel(value: String) {
        model = value
        modelUnsaved = true
    }

    fun updateApiKey(value: String) {
        apiKey = value
        modelUnsaved = true
    }

    fun updateCustomBaseUrl(value: String) {
        customBaseUrl = value
        modelUnsaved = true
    }

    fun saveModel(then: () -> Unit = {}) {
        val store = {
            settings.setModel(provider, model)
            settings.setFastModel(provider, fastModel)
            fastModel = settings.fastModel(provider)
            settings.setApiKey(provider, apiKey)
            settings.customBaseUrl = customBaseUrl
            model = settings.model(provider)
            customBaseUrl = settings.customBaseUrl
            modelUnsaved = false
            modelNote = "Saved."
            then()
        }
        // A new server address or a new key changes where screen text goes and who pays for it, so it needs the screen lock.
        val moved = customBaseUrl.trim().trimEnd('/') != settings.customBaseUrl
        val rekeyed = apiKey.trim() != settings.apiKey(provider)
        if (moved || rekeyed) guarded(if (moved) "Change where screen text is sent" else "Change the model key", store) else store()
    }

    /** Saves, then sends one tiny request to check that the key and the model name are accepted. */
    fun testModel() = saveModel {
        modelTesting = true
        modelNote = "Testing…"
        viewModelScope.launch {
            modelNote = withContext(Dispatchers.IO) {
                try {
                    LlmFactory.create(settings).complete("Reply with the single word OK.", "Say OK.")
                    "It works. The model answered."
                } catch (e: UserFacingException) {
                    e.message ?: "The test failed."
                } catch (e: Exception) {
                    "The test failed: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            modelTesting = false
        }
    }

    // ---- Behaviour and limits ----

    fun updateDryRun(value: Boolean) {
        val apply = {
            dryRun = value
            settings.dryRun = value
        }
        if (value) apply() else guarded("Let the assistant act for real", apply)
    }

    var strictPrivacy by mutableStateOf(settings.strictPrivacy)
        private set

    /** Hiding more is always allowed; hiding less goes through the settings lock. */
    fun updateStrictPrivacy(value: Boolean) {
        val apply = {
            strictPrivacy = value
            settings.strictPrivacy = value
        }
        if (value) apply() else guarded("Send phone numbers and email addresses to the model again", apply)
    }

    fun updateProtectSettings(value: Boolean) {
        val apply = {
            protectSettings = value
            settings.protectSettings = value
        }
        if (value) apply() else guarded("Turn off the settings lock", apply)
    }

    fun updateDailyLimit(value: Int) {
        val apply = {
            dailyLimit = value
            settings.dailyLimit = value
        }
        if (value <= dailyLimit) apply() else guarded("Raise the daily request limit", apply)
    }

    fun updateSpeakReplies(value: Boolean) {
        speakReplies = value
        settings.speakReplies = value
    }

    // ---- Allowed apps ----

    /**
     * An app works through its screen unless Kindly really has a connection for that kind of app.
     * Anything else asked for here is dropped, so no app can end up on a connection it does not have.
     */
    private fun checked(policy: AppPolicy): AppPolicy =
        if (policy.connection.isNotBlank() && connectionFor(policy.pkg)?.id != policy.connection) policy.copy(connection = "") else policy

    fun addApp(asked: AppPolicy) {
        val policy = checked(asked)
        if (AppRules.risk(policy.pkg) == AppRisk.BLOCKED || policies.any { it.pkg == policy.pkg }) return
        guarded("Allow ${policy.label}") { save(policies + policy) }
    }

    fun updatePolicy(asked: AppPolicy) {
        val policy = checked(asked)
        val old = policies.firstOrNull { it.pkg == policy.pkg } ?: return
        val apply = {
            save(policies.map { if (it.pkg == policy.pkg) policy else it })
            // Switching an app back to "screen only" may leave a permission with nothing using it.
            if (policy.connection.isBlank() && old.connection.isNotBlank()) handBackPermissions()
        }
        if (policy.loosens(old)) guarded("Give the assistant more room in ${policy.label}", apply) else apply()
    }

    fun removeApp(pkg: String) {
        save(policies.filterNot { it.pkg == pkg })
        handBackPermissions()
    }

    /**
     * Gives phone permissions back once nothing needs them: the calendar when no allowed app uses
     * the calendar shortcut, the contacts when no shortcut and no calling needs them. Android
     * applies this the next time the app is closed (Android 13 and later).
     */
    private fun handBackPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val inUse = policies.map { it.connection }.toSet()
        val spare = buildList {
            if (Catalog.CALENDAR.id !in inUse) {
                add(Manifest.permission.READ_CALENDAR)
                add(Manifest.permission.WRITE_CALENDAR)
            }
            val needsContacts = allowCalls || inUse.any { it in setOf(Catalog.CONTACTS.id, Catalog.MESSAGES.id, Catalog.WHATSAPP.id) }
            if (!needsContacts) add(Manifest.permission.READ_CONTACTS)
        }
        val app = getApplication<Application>()
        val held = spare.filter { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (held.isNotEmpty()) runCatching { app.revokeSelfPermissionsOnKill(held) }
    }

    private fun save(list: List<AppPolicy>) {
        policies = list
        settings.savePolicies(list)
    }

    /** Apps with a launcher icon that can be allowed and are not on the list yet. */
    fun installedApps(): List<InstalledApp> {
        val pm = getApplication<Application>().packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val allowed = policies.map { it.pkg }.toSet()
        return pm.queryIntentActivities(launcher, 0)
            .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }
            .filter { AppRules.risk(it.pkg) != AppRisk.BLOCKED && it.pkg !in allowed }
            .sortedBy { it.label.lowercase() }
    }

    // ---- Assistant ----

    fun run(text: String) {
        service.value?.submit(text)
    }

    fun talk() {
        service.value?.talk()
    }

    fun stop() {
        service.value?.stopAll()
    }

    /** The record of what Kindly did is evidence, so wiping it needs the owner. */
    fun clearHistory() = guarded("Clear the activity history") { ActivityLog.clear() }

    // ---- Storage ----

    /** One downloaded model: what it is, how much room it takes, and whether it is the one in use. */
    class Stored(val title: String, val bytes: Long, val inUse: Boolean, val remove: () -> Unit)

    private var storageTick by mutableStateOf(0)

    /** The speech and voice models on this phone. Models in use cannot be removed from under the feature using them. */
    fun stored(): List<Stored> {
        storageTick // read, so the list is worked out again after a removal or a download
        val app = getApplication<Application>()
        val voice = VoiceGuard.sizeOnDisk(app).takeIf { it > 1_000_000 }?.let { bytes ->
            Stored("Voice check model", bytes, inUse = voiceEnrolled) {
                VoiceGuard.deleteModel(app)
                storageTick++
            }
        }
        return listOfNotNull(voice)
    }

    private companion object {
        /** After one successful check, further changes in the next two minutes do not ask again. */
        const val UNLOCK_WINDOW_MS = 2 * 60 * 1000L
    }
}
