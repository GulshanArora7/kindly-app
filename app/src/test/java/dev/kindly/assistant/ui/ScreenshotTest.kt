package dev.kindly.assistant.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.kindly.assistant.core.AgentState
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.data.ActivityLog
import dev.kindly.assistant.data.ReminderStore
import dev.kindly.assistant.data.RunRecord
import dev.kindly.assistant.data.StepRecord
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the real screens to PNG files under app/build/screenshots, so the interface can be
 * looked at and reviewed without a phone. Run with: ./gradlew testDebugUnitTest
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// The size most Android phones report (a 1080 x 2400 screen), so the pictures match what most people see.
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreenshotTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @get:Rule
    val compose = createComposeRule()

    /** [lit] is false for the Session, which belongs to no tab: the app highlights none while it is open. */
    private fun shoot(name: String, tab: Tab? = Tab.ASSISTANT, lit: Boolean = true, content: @Composable () -> Unit) {
        // Progress spinners animate forever; freezing the clock lets the picture be taken.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalStill provides true) { KindlyTheme {
                Box(Modifier.fillMaxSize()) {
                    Backdrop()
                    Column {
                        Box(Modifier.weight(1f)) { content() }
                        if (tab != null) Dock(if (lit) tab else null, onSelect = {}) { DockOrb(working = false, listening = false, onClick = {}) }
                    }
                }
            } }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    /** The same screens in the wide frame a tablet gets: the rail on the left, the screen beside it. */
    private fun shootWide(name: String, tab: Tab, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalStill provides true) { KindlyTheme {
                Box(Modifier.fillMaxSize()) {
                    Backdrop()
                    WideShell(tab, onSelect = {}, orb = { DockOrb(working = false, listening = false, onClick = {}) }, narrow = tab == Tab.ASSISTANT, content = content)
                }
            } }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h1280dp-xhdpi")
    fun tabletSettings() = shootWide("t1-tablet-settings", Tab.SETTINGS) { SettingsScreen(MainViewModel(app)) }

    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabletSettingsLandscape() = shootWide("t2-tablet-settings-landscape", Tab.SETTINGS) { SettingsScreen(MainViewModel(app), initialPage = "HANDS_FREE") }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h1280dp-xhdpi")
    fun tabletApps() {
        val vm = viewModelWithApps()
        shootWide("t3-tablet-apps", Tab.APPS) { AppsScreen(vm) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabletAssistantLandscape() = shootWide("t4-tablet-assistant-landscape", Tab.ASSISTANT) {
        AssistantContent(
            serviceOn = true, state = AgentState.Idle, hearing = null, lastRun = null, micGranted = true, modelReady = true,
            apps = sampleApps, dryRun = false, ownerName = "Gulshan",
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    /** A phone on its side is wide too: the rail must fit in its short height. */
    @Test
    @Config(sdk = [34], qualifiers = "w780dp-h360dp-land-xxhdpi")
    fun phoneOnItsSideSettings() = shootWide("t5-phone-landscape-settings", Tab.SETTINGS) { SettingsScreen(MainViewModel(app)) }

    private fun viewModelWithApps() = MainViewModel(app).apply {
        addApp(AppPolicy("com.video", "Video", canRead = true, canTap = true, canType = true))
        addApp(AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true, confirmEveryStep = true))
        addApp(AppPolicy("com.examplebank.mobile", "Example Bank", canRead = true, canTap = false, canType = false, blockSensitive = true, confirmEveryStep = true))
    }

    private val sampleApps = listOf(
        AppPolicy("com.video", "Video", canRead = true, canTap = true, canType = true),
        AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true, confirmEveryStep = true),
        AppPolicy("com.maps", "Maps", canRead = true, canTap = true, canType = false),
        AppPolicy("com.examplebank.mobile", "Bank", canRead = true, canTap = false, canType = false, blockSensitive = true),
    )

    private val sampleRuns = listOf(
        RunRecord(
            id = 1, startedAt = System.currentTimeMillis() - 5 * 60_000, request = "Open Video and search for lo-fi music", dryRun = false,
            steps = listOf(
                StepRecord("open Video", "ok"),
                StepRecord("tap \"Search\"", "ok"),
                StepRecord("type \"lo-fi music\" into \"Search\"", "ok"),
                StepRecord("press Enter", "ok"),
            ),
            outcome = "Here are the results for lo-fi music.",
        ),
        RunRecord(
            id = 2, startedAt = System.currentTimeMillis() - 60_000, request = "Tell Mum I'm running late", dryRun = false,
            steps = listOf(
                StepRecord("open Chat", "ok", "Allowed"),
                StepRecord("tap \"Mum\"", "ok", "Allowed"),
                StepRecord("type \"I'm running late\" into \"Message\"", "ok", "Allowed"),
            ),
            outcome = null,
        ),
    )

    @Test
    fun intro() = shoot("0-intro", tab = null) { Intro(onDone = {}) }

    @Test
    fun assistantListening() = shoot("2b-assistant-listening") {
        AssistantContent(
            serviceOn = true, state = AgentState.Idle, hearing = "Open Chat and send hi to", lastRun = sampleRuns.first(),
            micGranted = true, modelReady = true, apps = sampleApps, dryRun = false,
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    @Test
    fun assistantFirstRun() = shoot("1-assistant-first-run") {
        AssistantContent(
            serviceOn = false, state = AgentState.Idle, hearing = null, lastRun = null, micGranted = true,
            modelReady = false, apps = emptyList(), dryRun = true,
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    @Test
    fun assistantWorking() = shoot("2-assistant-working", lit = false) {
        AssistantContent(
            serviceOn = true, state = AgentState.AwaitingConfirmation("Should I tap \"Send\" in Chat?"), hearing = null,
            lastRun = sampleRuns.last(), runs = sampleRuns, micGranted = true, modelReady = true, apps = sampleApps, dryRun = false, session = true,
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    @Test
    fun assistantReady() = shoot("2a-assistant-ready") {
        AssistantContent(
            serviceOn = true, state = AgentState.Idle, hearing = null, lastRun = sampleRuns.first(), micGranted = true,
            modelReady = true, apps = sampleApps, dryRun = true, ownerName = "Gulshan",
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    @Test
    fun apps() {
        val vm = viewModelWithApps()
        shoot("3-apps", Tab.APPS) { AppsScreen(vm) }
    }

    @Test
    fun appPermissions() {
        val vm = viewModelWithApps()
        shoot("3b-app-permissions", Tab.APPS) { AppsScreen(vm, initiallyOpen = "com.chat") }
    }

    @Test
    fun bankPermissions() {
        val vm = viewModelWithApps()
        shoot("3c-sensitive-app", Tab.APPS) { AppsScreen(vm, initiallyOpen = "com.examplebank.mobile") }
    }

    @Test
    fun activity() {
        val vm = MainViewModel(app)
        ActivityLog.clear()
        ActivityLog.onStarted("Open Video and search for lo-fi music", dryRun = false)
        ActivityLog.onStep("open Video", "ok", "Allowed")
        ActivityLog.onStep("tap \"Search\"", "ok", "Allowed")
        ActivityLog.onFinished("Here are the results for lo-fi music.")
        Thread.sleep(5) // run ids are timestamps
        ActivityLog.onStarted("Pay the electricity bill", dryRun = true)
        ActivityLog.onStep("tap \"Pay now\"", "refused: sending, paying and deleting are blocked for Example Bank", "Refused")
        ActivityLog.onFinished("I stopped: sending, paying and deleting are blocked for Example Bank.")
        shoot("4-activity", Tab.ACTIVITY) { ActivityScreen(vm) }
    }

    @Test
    fun settings() {
        val vm = MainViewModel(app)
        shoot("5-settings", Tab.SETTINGS) { SettingsScreen(vm) }
    }

    @Test
    fun settingsVoicePage() {
        val vm = MainViewModel(app)
        shoot("5b-settings-voice", Tab.SETTINGS) { SettingsScreen(vm, initialPage = "VOICE") }
    }

    @Test
    fun settingsHandsFreePage() {
        val vm = MainViewModel(app)
        shoot("5b2-settings-hands-free", Tab.SETTINGS) { SettingsScreen(vm, initialPage = "HANDS_FREE") }
    }

    @Test
    fun settingsProfilePage() {
        val vm = MainViewModel(app)
        shoot("5a-settings-profile", Tab.SETTINGS) { SettingsScreen(vm, initialPage = "PROFILE") }
    }

    @Test
    fun settingsSafetyPage() {
        val vm = MainViewModel(app)
        shoot("5c-settings-safety", Tab.SETTINGS) { SettingsScreen(vm, initialPage = "SAFETY") }
    }

    /** Tells the test phone that a sample app is a calendar or clock app, so the direct choice is offered for it. */
    private fun pretend(pkg: String, intent: android.content.Intent) {
        val info = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = pkg
                name = "Main"
            }
        }
        org.robolectric.Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(intent.setPackage(pkg), info)
    }

    @Test
    fun calendarAppWorkedDirectly() {
        pretend("com.chat", android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_APP_CALENDAR))
        val vm = MainViewModel(app).apply {
            addApp(AppPolicy("com.video", "Video", canRead = true, canTap = true, canType = true))
            addApp(AppPolicy("com.chat", "Calendar", canRead = true, canTap = true, canType = true, connection = "calendar"))
        }
        shoot("3d-app-direct-calendar", Tab.APPS) { AppsScreen(vm, initiallyOpen = "com.chat") }
    }

    @Test
    fun clockAppWorkedDirectly() {
        pretend("com.video", android.content.Intent(android.provider.AlarmClock.ACTION_SET_ALARM))
        val vm = MainViewModel(app).apply {
            addApp(AppPolicy("com.video", "Clock", canRead = true, canTap = true, canType = false, connection = "clock"))
            addApp(AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true))
        }
        shoot("3e-app-direct-clock", Tab.APPS) { AppsScreen(vm, initiallyOpen = "com.video") }
    }

    @Test
    fun assistantBeforeAnyRequest() = shoot("2c-assistant-fresh") {
        AssistantContent(
            serviceOn = true, state = AgentState.Idle, hearing = null, lastRun = null, micGranted = true, modelReady = true,
            apps = sampleApps, dryRun = false, ownerName = "Gulshan",
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    /** The same conversation in one colour theme, so the themes can be compared side by side. */
    private fun inLook(look: dev.kindly.assistant.device.Look) {
        show(look)
        try {
            shoot("look-${look.name.lowercase()}") {
                AssistantContent(
                    serviceOn = true, state = AgentState.AwaitingConfirmation("Should I tap \"Send\" in Chat?"), hearing = null,
                    lastRun = sampleRuns.last(), runs = sampleRuns, micGranted = true, modelReady = true, apps = sampleApps, dryRun = false, session = true,
                    ownerName = "Gulshan",
                    onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
                )
            }
        } finally {
            show(dev.kindly.assistant.device.Look.KINDLY)
        }
    }

    @Test fun themeMidnight() = inLook(dev.kindly.assistant.device.Look.MIDNIGHT)

    @Test fun themeKindly() = inLook(dev.kindly.assistant.device.Look.KINDLY)

    /** Settings in one colour theme: cards, chips, the chosen marks and the dock. */
    private fun settingsInLook(look: dev.kindly.assistant.device.Look) {
        val vm = MainViewModel(app)
        vm.updateLook(look)
        try {
            shoot("look-${look.name.lowercase()}-settings", Tab.SETTINGS) { SettingsScreen(vm) }
        } finally {
            vm.updateLook(dev.kindly.assistant.device.Look.KINDLY)
        }
    }

    @Test fun themeKindlySettings() = settingsInLook(dev.kindly.assistant.device.Look.KINDLY)

    @Test fun themeMidnightSettings() = settingsInLook(dev.kindly.assistant.device.Look.MIDNIGHT)

    @Test fun themeLightSettings() = settingsInLook(dev.kindly.assistant.device.Look.LIGHT)

    @Test fun themeLight() = inLook(dev.kindly.assistant.device.Look.LIGHT)

    @Test
    fun lightSettings() {
        val vm = viewModelWithApps()
        vm.updateLook(dev.kindly.assistant.device.Look.LIGHT)
        try {
            shoot("light-settings", Tab.SETTINGS) { SettingsScreen(vm) }
        } finally {
            vm.updateLook(dev.kindly.assistant.device.Look.KINDLY)
        }
    }

    @Test
    fun lightApps() {
        val vm = viewModelWithApps()
        vm.updateLook(dev.kindly.assistant.device.Look.LIGHT)
        try {
            shoot("light-apps", Tab.APPS) { AppsScreen(vm, initiallyOpen = "com.chat") }
        } finally {
            vm.updateLook(dev.kindly.assistant.device.Look.KINDLY)
        }
    }

    /** The whole Voice page on a very tall screen, with Whisper through a service chosen, so every card can be seen at once. */
    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h3400dp-xxhdpi")
    fun voicePageInFull() {
        dev.kindly.assistant.data.Settings(app).sttEngine = dev.kindly.assistant.device.SttEngine.WHISPER
        try {
            val vm = viewModelWithApps()
            shoot("5d-voice-full", Tab.SETTINGS) { SettingsScreen(vm, initialPage = "VOICE") }
        } finally {
            dev.kindly.assistant.data.Settings(app).sttEngine = dev.kindly.assistant.device.SttEngine.PHONE
        }
    }

    /** A small phone with large text: the layout most likely to squeeze something until it breaks. */
    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h4200dp-xhdpi")
    fun voicePageOnASmallPhoneWithLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        dev.kindly.assistant.data.Settings(app).sttEngine = dev.kindly.assistant.device.SttEngine.WHISPER
        try {
            val vm = viewModelWithApps()
            shoot("5e-voice-small-large-text", Tab.SETTINGS) { SettingsScreen(vm, initialPage = "VOICE") }
        } finally {
            dev.kindly.assistant.data.Settings(app).sttEngine = dev.kindly.assistant.device.SttEngine.PHONE
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h2600dp-xhdpi")
    fun appCardOnASmallPhoneWithLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        pretend("com.chat", android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_APP_CALENDAR))
        try {
            val vm = MainViewModel(app).apply { addApp(AppPolicy("com.chat", "Calendar", canRead = true, canTap = true, canType = true, connection = "calendar")) }
            shoot("3f-app-small-large-text", Tab.APPS) { AppsScreen(vm, initiallyOpen = "com.chat") }
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    /** A small, short phone at the phone's own size: the Assistant tab must fit, with nothing cut off. */
    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h568dp-xhdpi")
    fun assistantOnASmallPhone() = shoot("2d-assistant-small-phone") {
        AssistantContent(
            serviceOn = true, state = AgentState.Idle, hearing = null, lastRun = null, runs = emptyList(), micGranted = true, modelReady = true,
            apps = sampleApps, dryRun = false, ownerName = "Gulshan",
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h568dp-xhdpi")
    fun appsOnASmallPhone() {
        val vm = viewModelWithApps()
        shoot("3g-apps-small-phone", Tab.APPS) { AppsScreen(vm) }
    }

    /** A common mid-size phone (360 wide), the size most Android phones report. */
    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
    fun assistantOnAMidPhone() = shoot("2e-assistant-mid-phone") {
        AssistantContent(
            serviceOn = true, state = AgentState.Idle, hearing = null, lastRun = null, runs = emptyList(), micGranted = true, modelReady = true,
            apps = sampleApps, dryRun = false, ownerName = "Gulshan",
            onOpenAccessibility = {}, onAskForMic = {}, onGoTo = {}, onSend = {}, onTalk = {}, onStop = {},
        )
    }

    // ---- The new pages: tools, routines and triggers, saved routes, and the model on your own computer ----

    @org.junit.Before
    fun cleanSlate() {
        for (name in listOf("settings", "keep")) app.getSharedPreferences(name, 0).edit().clear().commit()
        java.io.File(app.filesDir, "routes.json").delete()
        // Saved routes are one shared book per process; each picture starts from a fresh one.
        dev.kindly.assistant.data.SavedRoutes::class.java.getDeclaredField("kept").apply { isAccessible = true }.set(dev.kindly.assistant.data.SavedRoutes, null)
        reminderStoreFor = { ReminderStore(it) }
    }

    private val settings get() = dev.kindly.assistant.data.Settings(app)
    private val chatApp = AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true)

    private fun vmWithChat() = MainViewModel(app).apply { addApp(chatApp) }

    private fun settingsPage(name: String, page: String, light: Boolean = false, prepare: () -> MainViewModel = { MainViewModel(app) }) {
        val vm = prepare()
        if (light) vm.updateLook(dev.kindly.assistant.device.Look.LIGHT)
        try {
            shoot(name, Tab.SETTINGS) { SettingsScreen(vm, initialPage = page) }
        } finally {
            if (light) vm.updateLook(dev.kindly.assistant.device.Look.KINDLY)
        }
    }

    private fun tools(vararg on: Pair<String, dev.kindly.assistant.core.Reach>) = on.forEach { (id, reach) -> settings.setToolReach(id, reach) }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun toolsAllOff() = settingsPage("6a-tools-off", "TOOLS")

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun toolsNotificationsOnWithoutAccess() {
        tools("notifications" to dev.kindly.assistant.core.Reach.ACT)
        settingsPage("6b-tools-notifications-no-access", "TOOLS")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun toolsNotificationsOnWithAccess() {
        tools("notifications" to dev.kindly.assistant.core.Reach.LOOK)
        android.provider.Settings.Secure.putString(
            app.contentResolver, "enabled_notification_listeners",
            android.content.ComponentName(app, dev.kindly.assistant.device.NotificationReader::class.java).flattenToString(),
        )
        settingsPage("6c-tools-notifications-with-access", "TOOLS") { MainViewModel(app).also { it.refresh() } }
    }

    private fun keptThings() = ReminderStore(app, { "s:$it" }, { it.removePrefix("s:") }).also { store ->
        val now = java.time.LocalDateTime.now()
        store.update {
            dev.kindly.assistant.core.Keep(
                reminders = listOf(
                    dev.kindly.assistant.core.Reminder(1, "Call the bank about the card", now.plusHours(3)),
                    dev.kindly.assistant.core.Reminder(2, "Take the tablets", now.minusHours(2)),
                    dev.kindly.assistant.core.Reminder(3, "Pay the rent", now.minusDays(1), done = true),
                ),
                notes = listOf(
                    dev.kindly.assistant.core.Note(4, "The plumber comes on Tuesday morning, ring first", now.minusDays(1)),
                    dev.kindly.assistant.core.Note(5, "Mum's birthday present idea: the blue scarf from the market stall near the station, size medium, and a card", now),
                ),
                next = 6,
            ) to Unit
        }
        reminderStoreFor = { store }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun toolsRemindersOnWithThingsKeptAndPermissionRows() {
        tools("reminders" to dev.kindly.assistant.core.Reach.ACT)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false)
        keptThings()
        settingsPage("6d-tools-reminders-kept", "TOOLS")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun toolsRemindersOnNothingKept() {
        tools("reminders" to dev.kindly.assistant.core.Reach.LOOK)
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        settingsPage("6e-tools-reminders-empty-permitted", "TOOLS")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun toolsAnswersWithDuckDuckGo() {
        tools("answers" to dev.kindly.assistant.core.Reach.LOOK)
        settingsPage("6f-tools-answers-duckduckgo", "TOOLS")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun toolsAnswersWithBrave() {
        tools("answers" to dev.kindly.assistant.core.Reach.LOOK)
        settings.searchUsesBrave = true
        settingsPage("6g-tools-answers-brave", "TOOLS")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h3000dp-xxhdpi")
    fun toolsAllOnInTheLightTheme() {
        tools("notifications" to dev.kindly.assistant.core.Reach.ACT, "reminders" to dev.kindly.assistant.core.Reach.ACT, "answers" to dev.kindly.assistant.core.Reach.ACT)
        keptThings()
        settingsPage("6h-tools-all-on-light", "TOOLS", light = true)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h4000dp-xhdpi")
    fun toolsOnASmallPhoneWithLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        try {
            tools("notifications" to dev.kindly.assistant.core.Reach.ACT, "reminders" to dev.kindly.assistant.core.Reach.ACT, "answers" to dev.kindly.assistant.core.Reach.ACT)
            keptThings()
            settings.searchUsesBrave = true
            settingsPage("6i-tools-small-large-text", "TOOLS")
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun routinesAndTriggersEmpty() = settingsPage("7a-routines-empty", "ROUTINES")

    private fun routinesAndTriggers() {
        settings.saveRoutines(listOf(dev.kindly.assistant.core.Routine(1, "Read my unread messages in Chat", 8, 30, dev.kindly.assistant.core.Routines.WEEKDAYS)))
        settings.saveTriggers(
            listOf(
                dev.kindly.assistant.core.Trigger(1, "com.chat", "Chat", "Mum", "Read me the new message"),
                dev.kindly.assistant.core.Trigger(2, "com.gone", "Old Chat App", "", "Tell me who it is from", askFirst = false),
            ),
        )
        tools("notifications" to dev.kindly.assistant.core.Reach.ACT)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h3000dp-xxhdpi")
    fun routinesAndTriggersWithOneQuietBecauseItsAppWasRemoved() {
        routinesAndTriggers()
        settingsPage("7b-routines-and-triggers", "ROUTINES") { vmWithChat() }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h3000dp-xxhdpi")
    fun routinesAndTriggersInTheLightTheme() {
        routinesAndTriggers()
        settingsPage("7c-routines-and-triggers-light", "ROUTINES", light = true) { vmWithChat() }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun triggersWhenTheToolIsOffAndThereIsNoAppToChoose() {
        settings.saveTriggers(listOf(dev.kindly.assistant.core.Trigger(1, "com.chat", "Chat", "Mum", "Read me the new message")))
        settingsPage("7d-triggers-tool-off", "ROUTINES") { vmWithChat() }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h3600dp-xhdpi")
    fun routinesAndTriggersOnASmallPhoneWithLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        try {
            routinesAndTriggers()
            settingsPage("7e-routines-small-large-text", "ROUTINES") { vmWithChat() }
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    private fun route(words: List<dev.kindly.assistant.core.routes.Part>, trusted: Boolean) = dev.kindly.assistant.core.routes.Route(
        app = "com.chat", skeleton = words, steps = emptyList(), versions = mapOf("com.chat" to 1L), learnedAt = 1L, trusted = trusted,
    )

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun savedRoutesEmpty() = settingsPage("8a-saved-routes-empty", "PRIVACY")

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun savedRoutesOneLearningOneReady() {
        import_routes()
        settingsPage("8b-saved-routes", "PRIVACY") { vmWithChat() }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h2300dp-xxhdpi")
    fun savedRoutesInTheLightTheme() {
        import_routes()
        settingsPage("8c-saved-routes-light", "PRIVACY", light = true) { vmWithChat() }
    }

    private fun import_routes() {
        import(
            listOf(
                route(listOf(dev.kindly.assistant.core.routes.Part.Word("message"), dev.kindly.assistant.core.routes.Part.Blank(1), dev.kindly.assistant.core.routes.Part.Word("on"), dev.kindly.assistant.core.routes.Part.Word("chat")), trusted = true),
                route(listOf(dev.kindly.assistant.core.routes.Part.Word("search"), dev.kindly.assistant.core.routes.Part.Word("chat"), dev.kindly.assistant.core.routes.Part.Word("for"), dev.kindly.assistant.core.routes.Part.Blank(1), dev.kindly.assistant.core.routes.Part.Word("and"), dev.kindly.assistant.core.routes.Part.Word("tell"), dev.kindly.assistant.core.routes.Part.Word("me"), dev.kindly.assistant.core.routes.Part.Word("what"), dev.kindly.assistant.core.routes.Part.Word("it"), dev.kindly.assistant.core.routes.Part.Word("says"), dev.kindly.assistant.core.routes.Part.Word("about"), dev.kindly.assistant.core.routes.Part.Blank(2)), trusted = false),
            ),
        )
    }

    private fun import(routes: List<dev.kindly.assistant.core.routes.Route>) {
        java.io.File(app.filesDir, "routes.json").writeText(dev.kindly.assistant.core.routes.RouteCodec.encode(routes))
    }

    private fun customModel(address: String, key: String = "") = {
        settings.provider = dev.kindly.assistant.data.Provider.CUSTOM
        settings.customBaseUrl = address
        MainViewModel(app).also { if (key.isNotEmpty()) it.updateApiKey(key) }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1800dp-xxhdpi")
    fun customModelOnAHomeNetworkAddress() = settingsPage("9a-model-http-home", "MODEL", prepare = customModel("http://192.168.1.20:11434/v1"))

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1800dp-xxhdpi")
    fun customModelOnAHomeNetworkAddressWithAKey() = settingsPage("9b-model-http-key-warning", "MODEL", prepare = customModel("http://192.168.1.20:11434/v1", "sk-secret"))

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1800dp-xxhdpi")
    fun customModelOnAHomeNetworkAddressInTheLightTheme() = settingsPage("9c-model-http-key-light", "MODEL", light = true, prepare = customModel("http://192.168.1.20:11434/v1", "sk-secret"))

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1800dp-xxhdpi")
    fun customModelOnAnHttpsAddress() = settingsPage("9d-model-https", "MODEL", prepare = customModel("https://my-server.example/v1"))

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h2400dp-xhdpi")
    fun customModelHttpOnASmallPhoneWithLargeText() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        try {
            settingsPage("9e-model-http-small-large-text", "MODEL", prepare = customModel("http://192.168.1.20:11434/v1", "sk-secret"))
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1800dp-xxhdpi")
    fun theHttpAndKeyWarningsAreShownWithoutTappingTheInfoButton() {
        val vm = customModel("http://192.168.1.20:11434/v1", "sk-secret")()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalStill provides true) { KindlyTheme { SettingsScreen(vm, initialPage = "MODEL") } }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("This connection is not encrypted", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Your key would also travel unencrypted", substring = true).assertIsDisplayed()
    }
}
