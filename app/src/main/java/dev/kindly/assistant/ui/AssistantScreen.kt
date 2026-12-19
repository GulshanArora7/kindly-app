package dev.kindly.assistant.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.BoxWithConstraints
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kindly.assistant.core.AgentState
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.data.RunRecord
import dev.kindly.assistant.data.StepRecord
import dev.kindly.assistant.device.BubbleMode
import dev.kindly.assistant.device.OrbPainter
import dev.kindly.assistant.device.VoiceLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val NoState: StateFlow<AgentState> = MutableStateFlow(AgentState.Idle)
private val NoHearing: StateFlow<String?> = MutableStateFlow(null)

private val Soft: Color get() = Mist

private data class SetupStep(val title: String, val detail: String, val done: Boolean, val action: String, val onAction: () -> Unit)

private enum class OrbMode { IDLE, LISTENING, WORKING }

@Composable
fun AssistantScreen(vm: MainViewModel, onOpenAccessibility: () -> Unit, onAskForMic: () -> Unit, onGoTo: (Tab) -> Unit) {
    val service by vm.service.collectAsState()
    val state by (service?.state ?: NoState).collectAsState()
    val hearing by (service?.hearing ?: NoHearing).collectAsState()
    val runs by vm.runs.collectAsState()

    AssistantContent(
        serviceOn = service != null,
        state = state,
        hearing = hearing,
        lastRun = runs.lastOrNull(),
        // The Assistant tab is the orb and nothing else. What was asked and done is on the session screen.
        runs = emptyList(),
        micGranted = vm.micGranted,
        modelReady = vm.modelReady,
        apps = vm.policies,
        dryRun = vm.dryRun,
        ownerName = vm.profile.displayName,
        onOpenAccessibility = onOpenAccessibility,
        onAskForMic = onAskForMic,
        onGoTo = onGoTo,
        onSend = vm::run,
        onTalk = vm::talk,
        onStop = vm::stop,
    )
}

/** True while Kindly is listening or working, so the app can show the session without being asked. */
@Composable
fun isBusy(vm: MainViewModel): Boolean {
    val service by vm.service.collectAsState()
    val state by (service?.state ?: NoState).collectAsState()
    val hearing by (service?.hearing ?: NoHearing).collectAsState()
    return hearing != null || state is AgentState.Thinking || state is AgentState.Acting || state is AgentState.AwaitingConfirmation
}

/**
 * The session: what has just been asked, the steps as they happen, and the answers, as a chat.
 * It opens from the round button beside the dock, and by itself when a request starts.
 */
@Composable
fun SessionScreen(vm: MainViewModel, onAskForMic: () -> Unit, onBack: () -> Unit) {
    val service by vm.service.collectAsState()
    val state by (service?.state ?: NoState).collectAsState()
    val hearing by (service?.hearing ?: NoHearing).collectAsState()
    val runs by vm.runs.collectAsState()
    AssistantContent(
        serviceOn = true, state = state, hearing = hearing, lastRun = runs.lastOrNull(), runs = runs.takeLast(12),
        micGranted = vm.micGranted, modelReady = true, apps = vm.policies, dryRun = vm.dryRun, ownerName = vm.profile.displayName,
        onOpenAccessibility = {}, onAskForMic = onAskForMic, onGoTo = {}, onSend = vm::run, onTalk = vm::talk, onStop = vm::stop,
        session = true, onBack = onBack,
    )
}

/** The round button beside the dock. It opens the session, and moves while Kindly is busy. */
@Composable
fun DockOrb(working: Boolean, listening: Boolean, onClick: () -> Unit) {
    // Never the stop mark here: this button opens the session, it does not stop anything.
    Orb(if (working || listening) OrbMode.LISTENING else OrbMode.IDLE, onClick = onClick, size = 62.dp, glyph = 17.dp, lens = true)
}

/**
 * The home screen. Everything it shows is passed in, so it can be previewed and screenshot-tested
 * without a running service. Before the first request the orb is the hero of the screen; once
 * there is a conversation, the orb moves up beside the greeting and the words take the room.
 */
@Composable
fun AssistantContent(
    serviceOn: Boolean,
    state: AgentState,
    hearing: String?,
    lastRun: RunRecord?,
    /** The recent requests, oldest first, shown as a conversation. */
    runs: List<RunRecord> = listOfNotNull(lastRun),
    micGranted: Boolean,
    modelReady: Boolean,
    apps: List<AppPolicy>,
    dryRun: Boolean,
    ownerName: String = "",
    onOpenAccessibility: () -> Unit,
    onAskForMic: () -> Unit,
    onGoTo: (Tab) -> Unit,
    onSend: (String) -> Unit,
    onTalk: () -> Unit,
    onStop: () -> Unit,
    /** True for the session screen: a chat of what was asked and done, with a way back, and no greeting. */
    session: Boolean = false,
    onBack: () -> Unit = {},
) {
    val working = state is AgentState.Thinking || state is AgentState.Acting || state is AgentState.AwaitingConfirmation
    val mode = when {
        working -> OrbMode.WORKING
        hearing != null -> OrbMode.LISTENING
        else -> OrbMode.IDLE
    }
    val setup = listOf(
        SetupStep(
            "Turn on the assistant",
            "Switch on \"Kindly assistant\" in Accessibility settings. If the switch is greyed out, open this app's " +
                "App info, tap the three-dot menu and choose \"Allow restricted settings\".",
            serviceOn, "Open settings", onOpenAccessibility,
        ),
        SetupStep("Allow the microphone", "So you can talk to it.", micGranted, "Allow", onAskForMic),
        SetupStep("Choose a model", "Pick a provider and add your key.", modelReady, "Settings") { onGoTo(Tab.SETTINGS) },
        SetupStep("Allow an app", "It only works inside apps you add.", apps.isNotEmpty(), "Add app") { onGoTo(Tab.APPS) },
    )
    val ready = session || setup.all { it.done }
    val talk = { if (micGranted) onTalk() else onAskForMic() }
    // Where the orb's light falls: the middle of the screen for the hero, the top left once it is a conversation.
    val fresh = ready && runs.isEmpty() && mode == OrbMode.IDLE

    Box(Modifier.fillMaxSize()) {
        when {
            !ready -> Aurora(Modifier.fillMaxSize(), lively = false, x = 0.5f, y = 0.74f, reach = 0.9f)
            fresh -> Aurora(Modifier.fillMaxSize(), lively = false, x = 0.5f, y = 0.40f, reach = 1.0f)
            mode != OrbMode.IDLE -> Aurora(Modifier.fillMaxSize(), lively = true, x = 0.5f, y = 0.45f, reach = 1.0f)
            else -> Aurora(Modifier.fillMaxSize(), lively = false, x = 0.5f, y = 0.20f, reach = 0.85f)
        }

        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (session) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).press(onClick = onBack).semantics { contentDescription = "Back" }, contentAlignment = Alignment.Center) {
                        Icon(KindlyIcons.Back, contentDescription = null, tint = Chalk, modifier = Modifier.size(22.dp))
                    }
                    Text("Session", fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 18.sp, color = Chalk, modifier = Modifier.weight(1f).padding(start = 4.dp))
                    Row(Modifier.glass(radius = 50.dp, lifted = true).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lamp(on = !dryRun)
                        Text(if (dryRun) "Dry run" else "Live", color = Chalk, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            } else Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Face(size = 34.dp)
                Text("Kindly", fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = Chalk, modifier = Modifier.weight(1f).padding(start = 10.dp))
                if (ready) {
                    Row(Modifier.glass(radius = 50.dp, lifted = true).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Lamp(on = !dryRun)
                        Text(if (dryRun) "Dry run" else "Live", color = Chalk, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }

            if (!ready) {
                Column {
                    Text("Almost there.", color = Chalk, fontFamily = Display, fontSize = 26.sp, lineHeight = 33.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
                    Text("Four quick steps and it is ready.", color = Soft, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
                }
                SetupCard(setup)
                // The orb waits below, so the screen has its hero even before there is anything to say.
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Orb(OrbMode.IDLE, onClick = talk, size = 200.dp, aura = true)
                }
                return@Column
            }

            if (mode == OrbMode.LISTENING) {
                // While it listens, everything else steps aside: the words as they arrive, and the orb moving with the voice.
                Session(mode, state, hearing, null, onOrb = talk)
            } else {
                Thread(
                    runs = runs, working = working, state = state, ownerName = ownerName, apps = apps,
                    onTalk = talk, onSend = onSend, onGoTo = onGoTo, modifier = Modifier.weight(1f), orbMode = mode, chat = session,
                )
            }
            // Before the first request the large orb is on screen, so the bar does not need a second one.
            Composer(
                working = working, listening = mode == OrbMode.LISTENING, mode = mode, withOrb = session,
                onSend = onSend, onTalk = talk, onStop = onStop,
            )
            Spacer(Modifier.height(0.dp))
        }
    }
}

private fun partOfDay(): String = when (java.time.LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Hello"
}

// ---------------------------------------------------------------- the canvas

/**
 * Slow drifting light behind everything, centred on where the orb is: a violet bloom with a
 * magenta heart and a touch of amber, so the orb seems to light the room around it. It speeds up
 * while the assistant is listening or working.
 */
@Composable
private fun Aurora(modifier: Modifier, lively: Boolean, x: Float, y: Float, reach: Float) {
    val drift = rememberInfiniteTransition(label = "aurora")
    val a by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(if (lively) 4000 else 9000, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(if (lively) 6000 else 13000, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    Canvas(modifier) {
        fun glow(color: Color, cx: Float, cy: Float, radius: Float) {
            val centre = Offset(cx, cy)
            drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), centre, radius), radius, centre)
        }
        val w = size.width
        val h = size.height
        val look = Shown
        // On a light room the same lights would shout, so they are turned down.
        val k = if (look.dark) 1f else 0.55f
        val cx = w * (x + 0.02f * (a - 0.5f))
        val cy = h * (y + 0.015f * (b - 0.5f))
        val r = w * reach
        glow(Color(look.glow[0]).copy(alpha = 0.48f * k), cx, cy, r * 0.95f)
        glow(Color(look.glow[1]).copy(alpha = 0.30f * k), cx + w * 0.05f * (b - 0.5f), cy + r * 0.10f, r * 0.62f)
        glow(Color(look.glow[2]).copy(alpha = 0.20f * k), cx - w * 0.04f * (a - 0.5f), cy + r * 0.22f, r * 0.34f)
    }
}

/**
 * The one control that matters: tap it to talk, tap it again to stop. It is the same orb that
 * appears over other apps: it drifts when idle, swells with your voice while listening, and is
 * circled by two arcs while working. [aura] adds the rings and the glow of the hero orb; [lens]
 * sets it in a dark glass disc with a lit rim, for the dock.
 */
@Composable
private fun Orb(mode: OrbMode, onClick: () -> Unit, size: Dp = 220.dp, glyph: Dp = 34.dp, aura: Boolean = false, lens: Boolean = false) {
    val still = LocalStill.current
    val painter = remember { OrbPainter() }
    val motion = rememberInfiniteTransition(label = "orb")
    val phase by motion.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "phase")
    // How loud the voice is, eased so the orb swells instead of flickering.
    val level by produceState(0f, mode) {
        if (mode != OrbMode.LISTENING || still) {
            value = if (still && mode == OrbMode.LISTENING) 0.6f else 0f
            return@produceState
        }
        while (true) {
            withFrameNanos { }
            value += (VoiceLevel.now() - value) * 0.22f
        }
    }
    val drawn = when (mode) {
        OrbMode.LISTENING -> BubbleMode.LISTENING
        OrbMode.WORKING -> BubbleMode.WORKING
        OrbMode.IDLE -> BubbleMode.MESSAGE
    }
    val scale by animateFloatAsState(if (mode == OrbMode.IDLE) 1f else 1.08f, spring(dampingRatio = 0.5f, stiffness = 180f), label = "orb size")
    val look = Shown
    val label = if (mode == OrbMode.WORKING) "Stop" else "Talk to Kindly"
    Box(
        Modifier.size(size).graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.drawBehind {
            val r = this.size.minDimension / 2
            if (aura) {
                // Rings of light spreading out from the orb, fainter the further they go.
                listOf(1.28f to 0.10f, 1.62f to 0.06f, 2.0f to 0.035f).forEach { (k, alpha) ->
                    drawCircle(Color.White.copy(alpha = alpha), r * k, center, style = Stroke(1.dp.toPx()))
                }
                drawCircle(Brush.radialGradient(listOf(Color(look.orb[1]).copy(alpha = 0.32f), Color(look.orb[0]).copy(alpha = 0.14f), Color(look.orb[0]).copy(alpha = 0f)), center, r * 1.7f), r * 1.7f, center)
            }
            if (lens) {
                drawCircle(Brush.radialGradient(listOf(Color(look.orb[1]).copy(alpha = 0.55f), Color(look.orb[0]).copy(alpha = 0.22f), Color(look.orb[0]).copy(alpha = 0f)), center, r * 1.55f), r * 1.55f, center)
            }
        }.clip(CircleShape)
            .then(
                if (lens) {
                    Modifier.background(Brush.radialGradient(listOf(Color(look.room[2]), Color(look.room[0]))))
                        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.06f))), CircleShape)
                } else Modifier,
            )
            .press(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawIntoCanvas {
                painter.draw(it.nativeCanvas, center.x, center.y, this.size.minDimension / 2, drawn, if (still) 0.18f else phase, level, density)
            }
        }
        // The K in the middle is part of the orb's own drawing. Only the stop sign is added here.
        if (mode == OrbMode.WORKING) {
            Icon(KindlyIcons.Close, contentDescription = null, tint = Ink, modifier = Modifier.size(glyph))
        }
    }
}

/** The orb at rest, small: Kindly's face beside what it says. */
@Composable
private fun Face(size: Dp = 30.dp) {
    val painter = remember { OrbPainter() }
    val look = Shown
    Canvas(Modifier.size(size)) {
        look.hashCode() // redraw when the look changes
        drawIntoCanvas { painter.draw(it.nativeCanvas, center.x, center.y, this.size.minDimension / 2, BubbleMode.MESSAGE, 0.18f, 0f, density) }
    }
}

// ---------------------------------------------------------------- the conversation

/**
 * The home screen as a conversation: what you asked on the right, what Kindly did and said on
 * the left, newest at the bottom. Before the first request it is a greeting with the orb and a
 * few things to try.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Thread(
    runs: List<RunRecord>,
    working: Boolean,
    state: AgentState,
    ownerName: String,
    apps: List<AppPolicy>,
    onTalk: () -> Unit,
    onSend: (String) -> Unit,
    onGoTo: (Tab) -> Unit,
    modifier: Modifier,
    orbMode: OrbMode = OrbMode.IDLE,
    /** The session screen: only the requests and answers. */
    chat: Boolean = false,
) {
    val list = rememberLazyListState()
    val newest = runs.lastOrNull()
    // Keep the newest words in view as they arrive.
    LaunchedEffect(runs.size, newest?.steps?.size, newest?.outcome) {
        if (runs.isNotEmpty()) list.animateScrollToItem(list.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1)
    }
    if (chat && runs.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("Nothing asked yet", color = Soft, style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    if (runs.isEmpty()) {
        // The orb comes first. What sits around it depends on how tall the screen is: a tall phone
        // shows everything, a shorter one keeps the suggestions to one row, a short one drops them.
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val tall = maxHeight >= 560.dp
            val short = maxHeight < 430.dp
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 14.dp)) {
                Rise {
                    // The greeting is made on the phone; the name is not sent anywhere for it.
                    Greeting(ownerName, big = tall)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val hint = maxHeight >= 220.dp
                    val orbSize = minOf(268.dp, maxWidth * 0.66f, (maxHeight - if (hint) 64.dp else 8.dp) * 0.92f).coerceAtLeast(88.dp)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Orb(orbMode, onClick = onTalk, size = orbSize, aura = true)
                        if (hint) {
                            Row(Modifier.glass(radius = 50.dp, lifted = true).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(KindlyIcons.Mic, contentDescription = null, tint = Chosen, modifier = Modifier.size(16.dp))
                                Text("Tap the orb, or say \"Kindly\"", color = Chalk, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
                Rise(order = 1) { Reach(apps, ownerName, onGoTo) }
                if (!short) {
                    Rise(order = 2) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (tall) Label("Try asking")
                            Ideas(apps, onSend, oneRow = !tall)
                        }
                    }
                }
            }
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        runs.forEachIndexed { index, run ->
            val live = working && index == runs.lastIndex
            item(key = "asked-${run.id}") { Asked(run) }
            item(key = "answer-${run.id}") { Answered(run, live, state) }
        }
    }
}

/** A small caption above a group: the orb's tick, then the words. */
@Composable
private fun Label(text: String) {
    Row(Modifier.padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 12.dp, height = 3.dp).clip(RoundedCornerShape(50)).background(Brand))
        Text(text, style = MaterialTheme.typography.labelMedium, color = Mist, modifier = Modifier.padding(start = 8.dp))
    }
}

/** "Good afternoon," small, and the name large in the orb's colours. */
@Composable
private fun Greeting(ownerName: String, big: Boolean) {
    val line = if (ownerName.isBlank()) "How can I help?" else "$ownerName."
    Column {
        Text(if (ownerName.isBlank()) "Hello" else partOfDay() + ",", color = Soft, style = MaterialTheme.typography.titleMedium, fontFamily = Reading)
        Text(
            line,
            style = TextStyle(
                brush = BrandText, fontFamily = Display, fontWeight = FontWeight.SemiBold,
                fontSize = if (big) 30.sp else 22.sp, lineHeight = if (big) 38.sp else 28.sp, letterSpacing = 0.sp,
            ),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (big) {
            Text(
                if (ownerName.isBlank()) "Ask for anything in your allowed apps." else "What shall we do?",
                color = Soft, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** What Kindly can reach: the apps' icons overlapping, how many, and how it works them. One tap opens Apps. */
@Composable
private fun Reach(apps: List<AppPolicy>, ownerName: String, onGoTo: (Tab) -> Unit) {
    val direct = apps.count { it.connection.isNotBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().glass(radius = 24.dp).press { onGoTo(Tab.APPS) }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy((-5).dp)) {
                apps.take(if (LocalConfiguration.current.screenWidthDp >= 380) 4 else 2).forEach { AppIcon(it.pkg, it.label, 34.dp) }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(
                    if (apps.size == 1) "1 app within reach" else "${apps.size} apps within reach",
                    style = MaterialTheme.typography.titleSmall, color = Chalk, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when (direct) {
                        0 -> "Works through the screen"
                        1 -> "1 with shortcuts, the rest through the screen"
                        else -> "$direct with shortcuts, the rest through the screen"
                    },
                    style = MaterialTheme.typography.bodySmall, color = Soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(KindlyIcons.ChevronRight, contentDescription = "Open allowed apps", tint = Mist, modifier = Modifier.size(20.dp))
        }
        if (ownerName.isBlank()) {
            Row(
                Modifier.fillMaxWidth().glass(radius = 24.dp).press { onGoTo(Tab.SETTINGS) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Tell Kindly your name", style = MaterialTheme.typography.titleSmall, color = Chalk)
                    Text("So it can speak to you by name.", style = MaterialTheme.typography.bodySmall, color = Soft)
                }
                Icon(KindlyIcons.ChevronRight, contentDescription = "Open settings", tint = Mist, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** What the owner asked: on the right, a glossy bubble in the orb's violet and pink. */
@Composable
private fun Asked(run: RunRecord) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp)
        val to = Color(Shown.brandTo)
        Box(
            Modifier.fillMaxWidth(0.84f).wrapContentWidth(Alignment.End)
                .drawBehind {
                    for (i in 1..4) {
                        val grow = i * 3.dp.toPx()
                        drawRoundRect(to.copy(alpha = 0.10f), Offset(-grow / 3, grow * 0.8f), androidx.compose.ui.geometry.Size(size.width + grow * 0.66f, size.height), CornerRadius(18.dp.toPx() + grow))
                    }
                }
                .clip(shape)
                .background(Brand)
                .drawBehind {
                    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0f)), endY = size.height * 0.55f))
                }
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.05f))), shape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(run.request, color = Color.White, style = MaterialTheme.typography.bodyLarge)
        }
        Text(
            DateUtils.getRelativeTimeSpanString(run.startedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() + if (run.dryRun) " · dry run" else "",
            color = Soft, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp, end = 4.dp),
        )
    }
}

/** What Kindly did and said: its face, its words, and the steps behind them for anyone who wants to look. */
@Composable
private fun Answered(run: RunRecord, live: Boolean, state: AgentState) {
    var open by rememberSaveable(run.id) { mutableStateOf(false) }
    val refused = run.steps.any { !it.result.startsWith("ok") && it.result != "dry run" }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 2.dp)) { Face(size = 34.dp) }
        Column(
            Modifier.padding(start = 8.dp).fillMaxWidth(0.92f)
                .glass(radius = 24.dp, tint = if (live) Color(Shown.orb[1]) else Color.Unspecified).animateContentSize(spring(dampingRatio = 0.85f, stiffness = 320f))
                .press(enabled = run.steps.isNotEmpty() && !live) { open = !open }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (live) {
                run.steps.takeLast(4).forEach { step -> key(step) { Rise { StepLine(step) } } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dots()
                    Text(
                        when (state) {
                            is AgentState.Acting -> state.what.replaceFirstChar { it.uppercase() }
                            is AgentState.AwaitingConfirmation -> "Waiting for your OK"
                            else -> "Thinking about the next step"
                        },
                        color = Chalk, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp),
                    )
                }
            } else {
                Text(run.outcome ?: "Stopped before it finished.", color = Chalk, style = MaterialTheme.typography.bodyLarge)
                if (run.steps.isNotEmpty()) {
                    if (open) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { run.steps.forEach { StepLine(it) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Veil(0.08f)).padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (refused) KindlyIcons.Warning else KindlyIcons.Check, contentDescription = if (refused) "Something was refused" else "Went through",
                                tint = if (refused) MaterialTheme.colorScheme.tertiary else Chosen, modifier = Modifier.size(14.dp),
                            )
                            Text(
                                buildString {
                                    append(if (run.steps.size == 1) "1 step" else "${run.steps.size} steps")
                                    if (run.totalMillis >= 1000) append(" · ${run.totalMillis / 1000}s")
                                },
                                color = Chalk, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 5.dp),
                            )
                            Icon(
                                if (open) KindlyIcons.ChevronDown else KindlyIcons.ChevronRight, contentDescription = if (open) "Hide steps" else "Show steps",
                                tint = Mist, modifier = Modifier.padding(start = 2.dp).size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Three dots that take turns lighting up while Kindly is busy. */
@Composable
private fun Dots() {
    val still = LocalStill.current
    val beat = rememberInfiniteTransition(label = "dots")
    val phase by beat.animateFloat(0f, 3f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "phase")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val lit = if (still) i == 1 else phase.toInt() == i
            Box(Modifier.size(if (lit) 8.dp else 7.dp).clip(CircleShape).background(if (lit) Ember else Veil(0.3f)))
        }
    }
}

// ---------------------------------------------------------------- while it listens

/**
 * One thing at a time: a label saying what is happening, the words in large type, the orb, and
 * a running list of what it has done. Shown instead of the home content, not on top of it.
 */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Session(
    mode: OrbMode,
    state: AgentState,
    hearing: String?,
    run: RunRecord?,
    onOrb: () -> Unit,
) {
    val needsOk = state is AgentState.AwaitingConfirmation
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.glass(radius = 50.dp, lifted = true).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Lamp(on = true)
            Text(
                when {
                    mode == OrbMode.LISTENING -> "Listening"
                    needsOk -> "Needs your OK"
                    else -> "Working"
                },
                color = Chosen,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        // The words change in place: the old line lifts away as the new one comes up.
        AnimatedContent(
            targetState = if (mode == OrbMode.LISTENING) hearing.orEmpty().ifBlank { "Go ahead, I'm listening." } else run?.request.orEmpty(),
            transitionSpec = { (fadeIn(tween(220)) + slideInVertically { it / 4 }) togetherWith (fadeOut(tween(140)) + slideOutVertically { -it / 4 }) },
            label = "words",
        ) { words ->
            Text(
                text = words,
                color = Chalk,
                fontFamily = Display,
                fontSize = 28.sp,
                lineHeight = 35.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Orb(mode, onClick = onOrb, size = 212.dp, aura = true) }

    if (mode == OrbMode.WORKING) {
        Column(Modifier.fillMaxWidth().glass(radius = 24.dp).animateContentSize(spring(dampingRatio = 0.8f, stiffness = 300f)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Steps")
            run?.steps?.takeLast(4)?.forEach { step -> key(step) { Rise { StepLine(step) } } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Lamp(on = true)
                Text(
                    when (state) {
                        is AgentState.Acting -> state.what.replaceFirstChar { it.uppercase() }
                        is AgentState.AwaitingConfirmation -> "Look for the Allow / Cancel prompt on screen"
                        else -> "Thinking about the next step…"
                    },
                    color = Chalk,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- steps

@Composable
fun StepLine(step: StepRecord) {
    val colors = MaterialTheme.colorScheme
    val ok = step.result.startsWith("ok")
    val planned = step.result == "dry run"
    val tone = when {
        ok -> if (Shown.dark) Color(0xFF6EE7A8) else Color(0xFF15803D)
        planned -> colors.tertiary
        else -> colors.error
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        // A small disc with a tick, an "i" or a cross: the state is in the shape as well as the colour.
        Box(Modifier.padding(end = 10.dp).size(20.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.22f)).border(1.dp, tone.copy(alpha = 0.55f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = when {
                    ok -> KindlyIcons.Check
                    planned -> KindlyIcons.Pointer
                    else -> KindlyIcons.Close
                },
                contentDescription = when {
                    ok -> "Done"
                    planned -> "Planned"
                    else -> "Not done"
                },
                tint = tone,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = step.what.replaceFirstChar { it.uppercase() } + if (ok || planned) "" else " · ${step.result}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (ok) colors.onSurfaceVariant else Chalk,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // What the safety gate decided for this step.
        if (step.verdict.isNotBlank()) {
            val (back, front) = when (step.verdict) {
                "Allowed" -> Veil(0.07f) to colors.onSurfaceVariant
                "You approved", "Handed back" -> Ember.copy(alpha = 0.22f) to OnTint
                else -> colors.error.copy(alpha = 0.18f) to colors.error
            }
            Text(
                step.verdict,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = front,
                modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(50)).background(back).padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- things to try

/** Ready-made requests built from the owner's own allowed apps. Tapping one runs it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ideas(apps: List<AppPolicy>, onSend: (String) -> Unit, oneRow: Boolean = false) {
    val ideas = apps.take(3).map { "Open ${it.label}" } + "What's on my screen?"
    // Wrapped onto lines where there is height for it; one row to swipe along where there is not.
    val chips: @Composable () -> Unit = {
        ideas.forEach { idea ->
            Row(
                Modifier.minimumInteractiveComponentSize().glass(radius = 50.dp, lifted = true).press { onSend(idea) }.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(KindlyIcons.Bolt, contentDescription = null, tint = Chosen, modifier = Modifier.size(15.dp))
                Text(idea, color = Chalk, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 7.dp), maxLines = 1)
            }
        }
    }
    if (oneRow) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    } else {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    }
}

// ---------------------------------------------------------------- the main action

/**
 * One bar at the bottom: type in it, or tap the orb to speak. The orb is the same one that
 * appears over other apps, so it is always clear what will listen. While Kindly works, the orb
 * is the stop button.
 */
@Composable
private fun Composer(
    working: Boolean, listening: Boolean, mode: OrbMode, withOrb: Boolean, onSend: (String) -> Unit, onTalk: () -> Unit, onStop: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val send = {
        if (text.isNotBlank()) {
            onSend(text.trim())
            text = ""
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).glass(radius = 50.dp, lifted = true).padding(start = 8.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Face(size = 30.dp) }
            Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) {
                    Text(
                        when {
                            working -> "Working… tap the orb to stop"
                            listening -> "Listening… tap the orb to cancel"
                            else -> "Ask Kindly anything"
                        },
                        color = Soft, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = !working,
                    singleLine = true,
                    textStyle = TextStyle(color = Chalk, fontSize = 16.sp, fontFamily = Reading),
                    cursorBrush = SolidColor(Ember),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (text.isNotBlank() && !working) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Brand)
                        .drawBehind { drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0f)), endY = size.height * 0.6f)) }
                        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.05f))), CircleShape)
                        .press(onClick = send),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(KindlyIcons.Send, contentDescription = "Send", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
        if (withOrb) {
            Box(Modifier.padding(start = 8.dp)) {
                Orb(mode, onClick = if (working) onStop else onTalk, size = 64.dp, glyph = 18.dp, lens = true)
            }
        }
    }
}

// ---------------------------------------------------------------- first run

@Composable
private fun SetupCard(steps: List<SetupStep>) {
    val done = steps.count { it.done }
    val next = steps.firstOrNull { !it.done }
    Column(Modifier.fillMaxWidth().glass(radius = 28.dp, tint = Color(Shown.glow[0])).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Get ready", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("$done of ${steps.size}", style = MaterialTheme.typography.labelLarge, color = Soft)
        }
        // One segment for each step, lit in the orb's colours as it is done.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            steps.forEachIndexed { index, _ ->
                Box(
                    Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(50))
                        .background(if (index < done) Brand else SolidColor(Veil(0.14f))),
                )
            }
        }
        steps.forEachIndexed { index, step ->
            val current = step === next
            Row(verticalAlignment = Alignment.Top) {
                // A numbered disc: filled with a tick when done, ringed in the selection colour when it is next.
                Box(
                    Modifier.padding(end = 12.dp).size(26.dp).clip(CircleShape)
                        .then(
                            when {
                                step.done -> Modifier.background(Brand)
                                current -> Modifier.background(Chosen.copy(alpha = 0.16f)).border(1.5.dp, Chosen, CircleShape)
                                else -> Modifier.border(1.dp, Veil(0.25f), CircleShape)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (step.done) {
                        Icon(KindlyIcons.Check, contentDescription = "Done", tint = Color.White, modifier = Modifier.size(15.dp))
                    } else {
                        Text("${index + 1}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = if (current) Chosen else Soft)
                    }
                }
                Column(Modifier.weight(1f).padding(top = 2.dp)) {
                    Text(
                        step.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (step.done) Soft else Chalk,
                    )
                    // Only the next step is spelled out, so there is one clear thing to do.
                    if (current) {
                        Text(step.detail, style = MaterialTheme.typography.bodySmall, color = Soft, modifier = Modifier.padding(top = 2.dp))
                        GlossButton(step.action, step.onAction, Modifier.padding(top = 12.dp), height = 48.dp)
                    }
                }
            }
        }
    }
}
