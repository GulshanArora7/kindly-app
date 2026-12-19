package dev.kindly.assistant.ui

import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.kindly.assistant.core.Catalog

enum class Tab(val label: String) { ASSISTANT("Assistant"), APPS("Apps"), ACTIVITY("Activity"), SETTINGS("Settings") }

class MainActivity : FragmentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refresh()
    }

    private val askForCalendar = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.refresh()
    }

    private val askForCalls = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keeps the key, the allowed list and the history out of screenshots, screen recordings
        // and the recent-apps preview.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            KindlyTheme {
                // Dark icons in the status and navigation bars on the light look, light ones on the dark.
                val dark = Shown.dark
                androidx.compose.runtime.SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                val pending = viewModel.pendingAuth
                LaunchedEffect(pending) { if (pending != null) askForScreenLock(pending.reason) }
                App(
                    vm = viewModel,
                    onOpenAccessibility = {
                        // NEW_TASK opens the phone's Settings as its own app, not stacked inside Kindly's screen.
                        startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    onAskForMic = { askForMic.launch(Manifest.permission.RECORD_AUDIO) },
                    onAskForCalls = { askForCalls.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)) },
                    // A connection asks only for the phone permission it needs, when it is chosen.
                    onAskFor = { connection ->
                        when (connection) {
                            Catalog.CALENDAR.id -> askForCalendar.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
                            Catalog.CONTACTS.id, Catalog.MESSAGES.id, Catalog.WHATSAPP.id -> askForCalendar.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    /** Fingerprint, face, or the phone's PIN, pattern or password. */
    private fun askForScreenLock(reason: String) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = viewModel.authSucceeded()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = viewModel.authCancelled()
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Confirm it's you")
            .setSubtitle(reason)
            .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
            .build()
        runCatching { BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(info) }
            .onFailure { viewModel.authCancelled() }
    }
}

@Composable
private fun App(
    vm: MainViewModel, onOpenAccessibility: () -> Unit, onAskForMic: () -> Unit, onAskForCalls: () -> Unit, onAskFor: (String) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.ASSISTANT) }
    // The session is a screen of its own, opened by the round button beside the dock.
    var session by rememberSaveable { mutableStateOf(false) }

    if (!vm.introSeen) {
        Intro(onDone = { vm.finishIntro(it) })
        return
    }
    // The screens themselves, the same whichever way the navigation is laid out around them.
    val screens: @Composable () -> Unit = {
        if (session) {
            BackHandler { session = false }
            SessionScreen(vm, onAskForMic, onBack = { session = false })
        } else
        // Moving right in the dock slides the next screen in from the right, and back again.
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                val forward = targetState.ordinal > initialState.ordinal
                (fadeIn(tween(240)) + slideInHorizontally(tween(320)) { if (forward) it / 6 else -it / 6 }) togetherWith
                    (fadeOut(tween(160)) + slideOutHorizontally(tween(320)) { if (forward) -it / 6 else it / 6 })
            },
            label = "tab",
        ) { shown ->
            when (shown) {
                Tab.ASSISTANT -> AssistantScreen(vm, onOpenAccessibility, onAskForMic, onGoTo = { tab = it })
                Tab.APPS -> AppsScreen(vm, onAskFor = onAskFor)
                Tab.ACTIVITY -> ActivityScreen(vm)
                Tab.SETTINGS -> SettingsScreen(vm, onAskForCalls)
            }
        }
    }
    val orb: @Composable () -> Unit = {
        val busy = isBusy(vm)
        // A request has started: show it, so nobody has to go looking for what Kindly is doing.
        LaunchedEffect(busy) { if (busy) session = true }
        DockOrb(working = busy, listening = false, onClick = { session = !session })
    }
    Box(Modifier.fillMaxSize()) {
        Backdrop()
        if (LocalConfiguration.current.screenWidthDp >= WIDE_FROM_DP) {
            // A tablet, an open foldable or a phone on its side: navigation down the left, screens beside it.
            WideShell(
                selected = if (session) null else tab, onSelect = { tab = it; session = false }, orb = orb,
                // The conversation reads best at a phone's width; the other screens spread out.
                narrow = session || tab == Tab.ASSISTANT, content = screens,
            )
        } else {
            Scaffold(
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = Color.Transparent,
                bottomBar = { Dock(if (session) null else tab, onSelect = { tab = it; session = false }, orb = orb) },
            ) { padding ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding(),
                ) { screens() }
            }
        }
    }
}

/**
 * The frame for a wide screen: the rail of tabs down the left edge with the orb at its foot, and
 * the screen beside it, centred and no wider than reads comfortably.
 */
@Composable
fun WideShell(selected: Tab?, onSelect: (Tab) -> Unit, orb: (@Composable () -> Unit)?, narrow: Boolean = false, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Rail(selected, onSelect, orb)
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = if (narrow) 640.dp else 1080.dp).fillMaxHeight()) {
                // Two columns need height as well as width: a phone on its side keeps one column beside the rail.
                CompositionLocalProvider(LocalWide provides (!narrow && LocalConfiguration.current.screenHeightDp >= 480)) { content() }
            }
        }
    }
}

/** The dock stood on its end: the same pill and the same icons, down the left edge, with the orb below. */
@Composable
private fun Rail(selected: Tab?, onSelect: (Tab) -> Unit, orb: (@Composable () -> Unit)?) {
    Column(
        Modifier.fillMaxHeight().padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Column(
            Modifier.glass(radius = 50.dp, lifted = true, base = androidx.compose.ui.graphics.lerp(Color(Shown.room[0]), Color(Shown.brandFrom), if (Shown.dark) 0.22f else 0.04f).copy(alpha = 0.94f))
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Tab.entries.forEach { item ->
                val active = item == selected
                val tint by animateColorAsState(if (active) (if (Shown.dark) Chosen else Ember) else Mist, tween(220), label = "rail tint")
                Box(
                    Modifier.size(52.dp).clip(CircleShape).press { onSelect(item) }.semantics { contentDescription = item.label },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        when (item) {
                            Tab.ASSISTANT -> KindlyIcons.Home(active)
                            Tab.APPS -> KindlyIcons.Shield(active)
                            Tab.ACTIVITY -> KindlyIcons.Pulse(active)
                            Tab.SETTINGS -> KindlyIcons.Sliders(active)
                        },
                        contentDescription = null, tint = tint, modifier = Modifier.size(23.dp),
                    )
                }
            }
        }
        if (orb != null) Box(Modifier.padding(top = 12.dp)) { orb() }
    }
}

/**
 * The dock: a small floating pill of icons, with the orb beside it. The current tab's icon is
 * lit; there are no labels to read, and the screen keeps its width.
 */
@Composable
fun Dock(selected: Tab?, onSelect: (Tab) -> Unit, orb: (@Composable () -> Unit)? = null) {
    // On a narrow phone there is no room for the name beside the icon of the tab in use; the filled
    // capsule and the filled icon still mark it, and each tab keeps its spoken name.
    val roomy = LocalConfiguration.current.screenWidthDp >= 380
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 8.dp, end = 8.dp, bottom = 10.dp, top = 6.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            // The pill is the room's own colour with a little of the brand in it, nearly solid, so the page does not show through the icons.
            Modifier.glass(radius = 50.dp, lifted = true, base = androidx.compose.ui.graphics.lerp(Color(Shown.room[0]), Color(Shown.brandFrom), if (Shown.dark) 0.22f else 0.04f).copy(alpha = 0.94f))
                .padding(horizontal = 6.dp, vertical = 6.dp).animateContentSize(),
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Tab.entries.forEach { item ->
                val active = item == selected
                // The tab in use is the one lit icon, filled in and in the look's "chosen" colour; the rest stay quiet.
                val tint by animateColorAsState(if (active) (if (Shown.dark) Chosen else Ember) else Mist, tween(220), label = "dock tint")
                Row(
                    Modifier.height(48.dp).widthIn(min = if (roomy) 54.dp else 48.dp).clip(RoundedCornerShape(50))
                        .press { onSelect(item) }.semantics { contentDescription = item.label },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        when (item) {
                            Tab.ASSISTANT -> KindlyIcons.Home(active)
                            Tab.APPS -> KindlyIcons.Shield(active)
                            Tab.ACTIVITY -> KindlyIcons.Pulse(active)
                            Tab.SETTINGS -> KindlyIcons.Sliders(active)
                        },
                        contentDescription = null, tint = tint, modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        if (orb != null) Box(Modifier.padding(start = if (roomy) 10.dp else 6.dp)) { orb() }
    }
}
