package dev.kindly.assistant.ui

import dev.kindly.assistant.device.LastHeard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.width
import dev.kindly.assistant.device.VoiceLevel
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import dev.kindly.assistant.core.Command
import dev.kindly.assistant.core.Connection
import dev.kindly.assistant.core.ConnectionAction
import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.core.Reach
import dev.kindly.assistant.core.Reaches
import dev.kindly.assistant.core.SafetyGate
import dev.kindly.assistant.core.Verdict
import dev.kindly.assistant.device.Look
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import dev.kindly.assistant.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.AppRisk
import dev.kindly.assistant.core.AppRules
import dev.kindly.assistant.core.EntryKind
import dev.kindly.assistant.core.ProfileEntry
import dev.kindly.assistant.core.ReplyLanguage
import dev.kindly.assistant.core.Routines
import dev.kindly.assistant.core.Lane
import dev.kindly.assistant.core.Shopping
import dev.kindly.assistant.core.Triggers
import dev.kindly.assistant.core.Tone
import dev.kindly.assistant.core.Patience
import dev.kindly.assistant.core.VoiceStrictness
import dev.kindly.assistant.data.Provider
import dev.kindly.assistant.llm.LlmFactory
import dev.kindly.assistant.data.RunRecord
import dev.kindly.assistant.device.SttEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

// ---------------------------------------------------------------- Apps

/** The three ways to let the assistant into an app, from least to most. */
private enum class Level(val title: String, val detail: String) {
    LOOK("Look only", "Reads the screen to answer your questions. Touches nothing."),
    NAVIGATE("Navigate", "Also taps and scrolls to get around."),
    FULL("Full help", "Also types text, such as searches and messages."),
}

private val AppPolicy.level: Level
    get() = when {
        canType -> Level.FULL
        canTap -> Level.NAVIGATE
        else -> Level.LOOK
    }

private fun AppPolicy.at(level: Level) =
    copy(canRead = true, canTap = level != Level.LOOK, canType = level == Level.FULL)

private fun AppPolicy.caution(): String = when {
    level == Level.LOOK -> "Changes nothing"
    confirmEveryStep -> "Asks every step"
    blockSensitive -> "Never sends or pays"
    else -> "Asks before sending"
}

private val Level.icon
    get() = when (this) {
        Level.LOOK -> KindlyIcons.Eye
        Level.NAVIGATE -> KindlyIcons.Pointer
        Level.FULL -> KindlyIcons.Pen
    }

/**
 * The access level as a tag with its own symbol: an eye for looking, a pointer for navigating, a
 * pen for full help. Quiet for the cautious levels, the selection colour once it may do everything.
 */
@Composable
private fun LevelBadge(level: Level) {
    val full = level == Level.FULL
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape)
            .background(if (full) Ember.copy(alpha = 0.20f) else Veil(if (level == Level.NAVIGATE) 0.14f else 0.09f))
            .border(1.dp, if (full) Ember.copy(alpha = 0.55f) else Veil(0.14f), shape)
            .padding(start = 7.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(level.icon, contentDescription = null, tint = if (full) Chosen else Chalk, modifier = Modifier.size(14.dp))
        Text(
            level.title,
            modifier = Modifier.padding(start = 5.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (full) OnTint else Chalk,
            maxLines = 1,
        )
    }
}

/** Three bars that fill as the access grows: one for looking, two for navigating, three for full help. */
@Composable
private fun LevelMeter(level: Level) {
    val filled = level.ordinal + 1
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        repeat(3) { i ->
            Box(
                Modifier.size(width = 4.dp, height = (7 + i * 4).dp).clip(RoundedCornerShape(50))
                    .background(if (i < filled) Chosen else Veil(0.18f)),
            )
        }
    }
}

/** A dashed outline with a plus in it: the place the next app goes. */
@Composable
private fun AddAnotherTile(onClick: () -> Unit) {
    val line = Veil(0.28f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).press(onClick = onClick)
            .drawBehind {
                drawRoundRect(
                    line, cornerRadius = CornerRadius(20.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
                )
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Chosen.copy(alpha = 0.16f)).border(1.dp, Chosen.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(KindlyIcons.Plus, contentDescription = null, tint = Chosen, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text("Add another app", style = MaterialTheme.typography.titleSmall, color = Chalk)
        }
    }
}


/** The lit card under the title: the apps' icons, how many, and how they split by level. */
@Composable
private fun AllowedSummary(policies: List<AppPolicy>) {
    Row(
        Modifier.fillMaxWidth().glass(radius = 26.dp, tint = Color(Shown.glow[0])).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (policies.isNotEmpty()) {
            Row(Modifier.padding(end = 14.dp), horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                policies.take(3).forEach { AppIcon(it.pkg, it.label, 38.dp) }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                when (policies.size) {
                    0 -> "No apps yet"
                    1 -> "1 app allowed"
                    else -> "${policies.size} apps allowed"
                },
                style = MaterialTheme.typography.titleMedium, color = Chalk,
            )
        }
    }
}

/** What a newly added app starts with: the least that is useful, and the strictest for sensitive apps. */
private fun starterPolicy(app: InstalledApp): AppPolicy {
    val sensitive = AppRules.risk(app.pkg) == AppRisk.HIGH
    return AppPolicy(
        pkg = app.pkg,
        label = app.label,
        canRead = true,
        canTap = !sensitive,
        canType = false,
        blockSensitive = sensitive,
        confirmEveryStep = sensitive,
        shopping = Shopping.isKnown(app.pkg),
    )
}

@Composable
fun AppsScreen(vm: MainViewModel, initiallyOpen: String? = null, onAskFor: (String) -> Unit = {}) {
    var picking by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<AppPolicy?>(null) }
    val wide = LocalWide.current

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "title") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Hero("Permissions", "Allowed apps", "", compact = false, modifier = Modifier.weight(1f))
                        GlossButton("Add app", { picking = true }, Modifier.padding(start = 12.dp, bottom = 6.dp), icon = KindlyIcons.Plus, height = 48.dp)
                    }
                    AllowedSummary(vm.policies)
                }
            }
            if (vm.policies.isEmpty()) {
                item(key = "empty") {
                    SectionCard("Nothing allowed yet") {
                        Text(
                            "Add the apps you want help with.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (wide) {
                // Two cards to a row; an opened card grows downwards and its neighbour keeps its place at the top.
                items(vm.policies.chunked(2), key = { pair -> pair.joinToString("|") { it.pkg } }) { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        pair.forEach { policy ->
                            Box(Modifier.weight(1f)) {
                                PolicyCard(
                                    policy, startOpen = policy.pkg == initiallyOpen, offers = remember(policy.pkg) { vm.connectionFor(policy.pkg) },
                                    onAskFor = onAskFor, onChange = vm::updatePolicy, onRemove = { vm.removeApp(policy.pkg) },
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else
            items(vm.policies, key = { it.pkg }) { policy ->
                PolicyCard(
                    policy, startOpen = policy.pkg == initiallyOpen, offers = remember(policy.pkg) { vm.connectionFor(policy.pkg) },
                    onAskFor = onAskFor, onChange = vm::updatePolicy, onRemove = { vm.removeApp(policy.pkg) },
                )
            }
            item(key = "add-another") { AddAnotherTile { picking = true } }
        }
    }

    if (picking) {
        AppPicker(
            apps = remember { vm.installedApps() },
            onPick = {
                picking = false
                draft = starterPolicy(it)
            },
            onClose = { picking = false },
        )
    }
    draft?.let { current ->
        AlertDialog(
            onDismissRequest = { draft = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(current.pkg, current.label, 36.dp)
                    Text("Allow ${current.label}", modifier = Modifier.padding(start = 12.dp))
                }
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { PolicyEditor(current, vm.connectionFor(current.pkg), onAskFor) { draft = it } }
            },
            confirmButton = {
                Button(onClick = {
                    vm.addApp(current)
                    draft = null
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { draft = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PolicyCard(
    policy: AppPolicy, startOpen: Boolean, offers: Connection?, onAskFor: (String) -> Unit, onChange: (AppPolicy) -> Unit, onRemove: () -> Unit,
) {
    var open by rememberSaveable(policy.pkg) { mutableStateOf(startOpen) }
    var removing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val direct = offers != null && policy.connection == offers.id

    // Removing an app is never done on a single tap, and it says plainly what goes and what stays.
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("Remove ${policy.label}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Kindly will stop reading and touching ${policy.label} straight away, and its settings here are deleted.")
                    Text(
                        "What stays: past requests in Activity, until you clear it there. Anything already sent to your model provider " +
                            "while Kindly worked in ${policy.label} cannot be taken back.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    removing = false
                    onRemove()
                }) { Text("Remove", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("Keep") } },
        )
    }

    Column(Modifier.fillMaxWidth().glass(radius = 26.dp, tint = if (open) Color(Shown.glow[0]) else Color.Unspecified).animateContentSize(spring(dampingRatio = 0.85f, stiffness = 320f))) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 72.dp).press { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(policy.pkg, policy.label, 46.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(policy.label, style = MaterialTheme.typography.titleMedium, color = Chalk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // On a narrow phone the note moves under the chip rather than being cut to "Asks…".
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (direct) ModeTag(direct = true) else LevelBadge(policy.level)
                    Text(
                        if (direct) summary(policy, offers!!) else policy.caution(),
                        modifier = Modifier.align(Alignment.CenterVertically),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            LevelMeter(policy.level)
            Box(
                Modifier.padding(start = 10.dp).size(30.dp).clip(CircleShape).background(Veil(if (open) 0.16f else 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    KindlyIcons.ChevronDown,
                    contentDescription = if (open) "Hide options" else "Show options",
                    tint = if (open) Chosen else Mist,
                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (open) 180f else 0f },
                )
            }
        }
        if (open) {
            Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(Veil(0.10f)))
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PolicyEditor(policy, offers, onAskFor, onChange)
                Text(
                    "Remove ${policy.label}",
                    color = colors.error,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(50)).press { removing = true }.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/** One line for a closed card: what the connection lets Kindly do in this app. */
private fun summary(policy: AppPolicy, connection: Connection): String {
    val verdicts = connection.actions.map { it to verdict(policy, connection, it) }
    val allowed = verdicts.filter { it.second != Verdict.Deny::class }.map { it.first.label.replaceFirstChar { c -> c.lowercase() } }
    val asks = verdicts.any { it.second == Verdict.Confirm::class }
    return when {
        allowed.isEmpty() -> "Nothing allowed yet"
        else -> allowed.joinToString(", ").replaceFirstChar { it.uppercase() } + if (asks) " · asks first" else ""
    }
}

/** What the safety gate would say to one action, given this app's settings. The screen shows exactly what the gate enforces. */
private fun verdict(policy: AppPolicy, connection: Connection, action: ConnectionAction) =
    SafetyGate.checkUse(Command.Use(connection.id, action.name), Reaches.from(listOf(policy)), Reaches.askAlways(listOf(policy)))::class

/** A small tag saying which way Kindly works an app. */
@Composable
private fun ModeTag(direct: Boolean) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (direct) Ember.copy(alpha = 0.20f) else Veil(0.12f))
            .border(1.dp, if (direct) Ember.copy(alpha = 0.55f) else Veil(0.14f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(direct, if (direct) OnTint else Chalk, 12.dp)
        Text(
            if (direct) "Shortcuts" else "Screen",
            modifier = Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (direct) OnTint else Chalk,
        )
    }
}

/** A lightning bolt for "direct", a phone outline for "through the screen". */
@Composable
private fun Glyph(direct: Boolean, tint: Color, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (direct) {
            val bolt = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.58f, 0f); lineTo(w * 0.14f, h * 0.58f); lineTo(w * 0.46f, h * 0.58f)
                lineTo(w * 0.38f, h); lineTo(w * 0.86f, h * 0.40f); lineTo(w * 0.54f, h * 0.40f); close()
            }
            drawPath(bolt, tint)
        } else {
            val line = w * 0.11f
            drawRoundRect(
                tint, topLeft = androidx.compose.ui.geometry.Offset(w * 0.22f, line / 2), size = androidx.compose.ui.geometry.Size(w * 0.56f, h - line),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.14f), style = androidx.compose.ui.graphics.drawscope.Stroke(line),
            )
            drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.80f), androidx.compose.ui.geometry.Offset(w * 0.58f, h * 0.80f), line, androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

/** A tappable panel that lights up in the accent colour when it is the chosen one. */
@Composable
private fun Pick(selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val edge by animateColorAsState(if (selected) Chosen.copy(alpha = 0.85f) else Veil(0.10f), label = "pick edge")
    val top by animateColorAsState(if (selected) Chosen.copy(alpha = 0.20f) else Veil(0.08f), label = "pick top")
    val bottom by animateColorAsState(if (selected) Chosen.copy(alpha = 0.07f) else Veil(0.03f), label = "pick bottom")
    Box(
        modifier.clip(shape).background(Brush.verticalGradient(listOf(top, bottom)))
            .border(if (selected) 1.5.dp else 1.dp, edge, shape).press(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) { content() }
}

/** The dot of a chosen option: a lit disc in the selection colour with a tick, or an empty ring. */
@Composable
private fun PickMark(selected: Boolean) {
    Box(
        Modifier.size(22.dp).clip(CircleShape).background(if (selected) Chosen else Color.Transparent)
            .border(1.5.dp, if (selected) Chosen else Veil(0.35f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(KindlyIcons.Check, contentDescription = "Chosen", tint = OnChosen, modifier = Modifier.size(14.dp))
    }
}

/** A small heading inside a card: the selection colour's tick, then the words. */
@Composable
private fun Heading(text: String) {
    Row(Modifier.padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 3.dp, height = 12.dp).clip(RoundedCornerShape(50)).background(Chosen))
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Chalk, modifier = Modifier.padding(start = 8.dp))
    }
}

/** The permission choices for one app. Used both when adding an app and when editing it later. */
@Composable
private fun PolicyEditor(policy: AppPolicy, offers: Connection?, onAskFor: (String) -> Unit, onChange: (AppPolicy) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val direct = offers != null && policy.connection == offers.id
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (AppRules.risk(policy.pkg) == AppRisk.HIGH) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.tertiary.copy(alpha = 0.14f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(KindlyIcons.Warning, contentDescription = null, tint = colors.tertiary, modifier = Modifier.size(20.dp))
                Text(
                    "Sensitive app: starts on the strictest settings.",
                    modifier = Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Chalk,
                )
            }
        }

        // Offered only for the kinds of app Kindly can also reach directly.
        if (offers != null) {
            Heading("How Kindly works here")
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ModeTile(direct = false, selected = !direct, title = "Screen only", detail = "", note = "Works for everything", Modifier.weight(1f).fillMaxHeight()) {
                    onChange(policy.copy(connection = ""))
                }
                ModeTile(direct = true, selected = direct, title = "Screen + shortcuts", detail = "", note = "Faster", Modifier.weight(1f).fillMaxHeight()) {
                    // A connection that only makes changes is no use on "look only", so choosing it allows them.
                    val ready = if (offers.onlyActs) policy.copy(canTap = true, blockSensitive = false) else policy
                    onChange(ready.copy(connection = offers.id))
                    onAskFor(offers.id)
                }
            }
        }

        if (direct) DirectOptions(policy, offers!!, onChange)
        ScreenOptions(policy, onChange)
    }
}

@Composable
private fun ModeTile(direct: Boolean, selected: Boolean, title: String, detail: String, note: String, modifier: Modifier, onClick: () -> Unit) {
    Pick(selected, modifier, onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(if (selected) Chosen else Veil(0.10f)), contentAlignment = Alignment.Center) {
                    Glyph(direct, if (selected) OnChosen else Chalk, 16.dp)
                }
                Spacer(Modifier.weight(1f))
                PickMark(selected)
            }
            Text(title, style = MaterialTheme.typography.titleMedium, color = Chalk)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = Mist)
            Text(note, style = MaterialTheme.typography.labelMedium, color = if (selected) OnTint else Mist)
        }
    }
}

/**
 * With a direct connection the choices are about that connection, in its own words: what it can
 * do, and what waits for a yes. Each line shows what the safety gate will actually decide.
 */
@Composable
private fun DirectOptions(policy: AppPolicy, connection: Connection, onChange: (AppPolicy) -> Unit) {
    Heading("Shortcuts for this app")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Veil(0.05f)).border(1.dp, Veil(0.10f), RoundedCornerShape(20.dp))) {
        connection.actions.forEachIndexed { index, action ->
            if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Veil(0.08f)))
            val decided = verdict(policy, connection, action)
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(action.label, style = MaterialTheme.typography.bodyLarge, color = if (decided == Verdict.Deny::class) Mist else Chalk, modifier = Modifier.weight(1f))
                val (words, back, front) = when (decided) {
                    Verdict.Deny::class -> Triple("Off", Veil(0.08f), Mist)
                    Verdict.Confirm::class -> Triple("Asks first", Ember.copy(alpha = 0.24f), OnTint)
                    else -> Triple("Allowed", Color(0xFF22C55E).copy(alpha = 0.20f), if (Shown.dark) Color(0xFFBBF7D0) else Color(0xFF166534))
                }
                Text(
                    words, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = front,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(back).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }

    val changes = policy.canTap && !policy.blockSensitive
    // Only where there is something to read as well: otherwise switching changes off would leave nothing.
    // What each shortcut is allowed follows from the level chosen below, so there is one set of limits, not two.
    if (!changes && connection.actions.any { it.changes }) {
        Note("Some are off at this level.")
    }
}

/** Working through the screen: how far in it may go, and what happens before anything costly. */
@Composable
private fun ScreenOptions(policy: AppPolicy, onChange: (AppPolicy) -> Unit) {
    Heading("How much Kindly may do in this app")
    Level.entries.forEach { level ->
        val selected = policy.level == level
        Pick(selected, Modifier.fillMaxWidth(), onClick = { onChange(policy.at(level)) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PickMark(selected)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(level.title, style = MaterialTheme.typography.titleSmall, color = Chalk)
                    Text(level.detail, style = MaterialTheme.typography.bodySmall, color = Mist)
                }
            }
        }
    }

    if (policy.level != Level.LOOK) {
        Heading("Before it sends, pays or deletes")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pick(!policy.blockSensitive, Modifier.weight(1f), onClick = { onChange(policy.copy(blockSensitive = false)) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PickMark(!policy.blockSensitive)
                    Text("Ask me", style = MaterialTheme.typography.titleSmall, color = Chalk, modifier = Modifier.padding(start = 10.dp))
                }
            }
            Pick(policy.blockSensitive, Modifier.weight(1f), onClick = { onChange(policy.copy(blockSensitive = true)) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PickMark(policy.blockSensitive)
                    Text("Never allow", style = MaterialTheme.typography.titleSmall, color = Chalk, modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
        SwitchRow(
            "Ask before every step",
            "",
            policy.confirmEveryStep,
        ) { onChange(policy.copy(confirmEveryStep = it)) }
    }
    SwitchRow(
        "This is a shopping app",
        "Kindly keeps listening for 20 seconds after each answer here, until you say \"done\". It never pays for you.",
        policy.shopping,
    ) { onChange(policy.copy(shopping = it)) }
    if (AppRules.risk(policy.pkg) == AppRisk.NORMAL) {
        SwitchRow(
            "See the screen as a picture",
            "A picture of this app's screen is sent to your model with each step. Pictures cannot be masked.",
            policy.canSee,
        ) { onChange(policy.copy(canSee = it)) }
    }
}

/**
 * A group of choices that wraps onto more lines when they do not fit across. On a narrow phone,
 * or with large text, a plain row squeezes the last choice until its letters stack one per line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** A choice among a few, as a pill: in the accent colour when it is the one chosen. */
@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    // The chosen one is filled solid; the rest are quiet. Never broken across lines: a choice that does not fit moves down whole.
    val fill by animateColorAsState(if (selected) Chosen else Veil(0.08f), label = "choice")
    val shape = RoundedCornerShape(50)
    // The chosen one carries a tick as well as the colour.
    Row(
        Modifier.minimumInteractiveComponentSize().clip(shape).background(fill)
            .then(if (selected) Modifier.drawBehind { drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0f)), endY = size.height * 0.6f)) } else Modifier)
            .border(1.dp, if (selected) Color.White.copy(alpha = 0.40f) else Veil(0.12f), shape)
            .press(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) Icon(KindlyIcons.Check, contentDescription = "Chosen", tint = OnChosen, modifier = Modifier.padding(end = 6.dp).size(14.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) OnChosen else Chalk, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun AppPicker(apps: List<InstalledApp>, onPick: (InstalledApp) -> Unit, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = if (query.isBlank()) apps else apps.filter { it.label.contains(query.trim(), ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Add an app") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search") },
                    leadingIcon = { Icon(KindlyIcons.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    items(shown, key = { it.pkg }) { app ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(app) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(app.pkg, app.label, 36.dp)
                            Text(app.label, modifier = Modifier.padding(start = 14.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------- Activity

@Composable
fun ActivityScreen(vm: MainViewModel) {
    val runs by vm.runs.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    val wide = LocalWide.current

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "title") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Hero("History", "Activity", "", Modifier.weight(1f))
                    if (runs.isNotEmpty()) {
                        Text(
                            "Clear",
                            modifier = Modifier.padding(start = 8.dp).minimumInteractiveComponentSize().glass(radius = 50.dp, lifted = true).press { confirmClear = true }.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Chalk,
                        )
                    }
                }
                if (runs.isNotEmpty()) {
                    val stopped = runs.count { r -> r.steps.any { !it.result.startsWith("ok") && it.result != "dry run" } }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Stat("${runs.size}", if (runs.size == 1) "request" else "requests", Modifier.weight(1f))
                        Stat("${runs.sumOf { it.steps.size }}", "steps", Modifier.weight(1f))
                        Stat("$stopped", "stopped", Modifier.weight(1f), warn = stopped > 0)
                    }
                }
            }
        }
        if (runs.isEmpty()) {
            item(key = "empty") {
                SectionCard("Nothing yet") {
                    Text("Requests and the steps taken for them will show up here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (wide) {
            items(runs.asReversed().chunked(2), key = { pair -> pair.joinToString("|") { it.id.toString() } }) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    pair.forEach { run -> Box(Modifier.weight(1f)) { RunCard(run) } }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        } else
        items(runs.asReversed(), key = { it.id }) { run -> RunCard(run) }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all activity?") },
            text = { Text("This removes the history from this phone. It cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearHistory()
                    confirmClear = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

/** One figure and its caption on a lit tile. */
@Composable
private fun Stat(value: String, label: String, modifier: Modifier, warn: Boolean = false) {
    Column(modifier.glass(radius = 22.dp, tint = if (warn) MaterialTheme.colorScheme.tertiary else Color.Unspecified).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(value, color = Chalk, fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 26.sp, lineHeight = 32.sp)
        Text(label, style = MaterialTheme.typography.labelMedium, color = Mist, maxLines = 1)
    }
}

@Composable
private fun RunCard(run: RunRecord) {
    var open by rememberSaveable(run.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().glass(radius = 24.dp).animateContentSize(spring(dampingRatio = 0.85f, stiffness = 320f))
            .press(enabled = run.steps.isNotEmpty()) { open = !open },
    ) {
        val refused = run.steps.any { !it.result.startsWith("ok") && it.result != "dry run" }
        Row(Modifier.padding(16.dp)) {
          Box(
              Modifier.padding(end = 14.dp).size(38.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.18f))
                  .border(1.5.dp, (if (refused) colors.tertiary else Chosen).copy(alpha = 0.8f), CircleShape),
              contentAlignment = Alignment.Center,
          ) {
              Icon(
                  if (refused) KindlyIcons.Warning else KindlyIcons.Check,
                  contentDescription = if (refused) "Something was refused or failed" else "Went through",
                  tint = if (refused) colors.tertiary else Chosen,
                  modifier = Modifier.size(19.dp),
              )
          }
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                buildString {
                    append(DateUtils.getRelativeTimeSpanString(run.startedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS))
                    if (run.dryRun) append(" · dry run")
                    Lane.of(run.steps.map { it.what })?.let { append(" · $it") }
                    if (run.steps.isNotEmpty()) append(" · ${run.steps.size} ${if (run.steps.size == 1) "step" else "steps"}")
                    if (run.totalMillis >= 1000) {
                        append(" · took ${run.totalMillis / 1000}s")
                        if (run.modelMillis >= 1000) append(", ${run.modelMillis / 1000}s waiting for the model")
                    }
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
            Text(run.request, style = MaterialTheme.typography.titleLarge, color = Chalk)
            Text(run.outcome ?: "In progress…", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (open) {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    run.steps.forEach { StepLine(it) }
                }
            } else if (run.steps.isNotEmpty()) {
                Text("Show steps", style = MaterialTheme.typography.labelLarge, color = colors.primary)
            }
          }
        }
    }
}

// ---------------------------------------------------------------- Settings

/** Walks the owner through recording their voice. */
@Composable
private fun EnrolmentDialog(vm: MainViewModel) {
    val state = vm.enrolment
    if (state == Enrolment.Idle) return
    AlertDialog(
        onDismissRequest = {},
        title = {
            Text(
                when (state) {
                    is Enrolment.Downloading -> "Getting the voice model"
                    is Enrolment.Speak -> "Teach Kindly your voice"
                    Enrolment.Done -> "Your voice is set up"
                    is Enrolment.Failed -> "That didn't work"
                    Enrolment.Idle -> ""
                },
            )
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (state) {
                    is Enrolment.Downloading -> Text("Downloading, ${state.percent}%. This happens once.")
                    is Enrolment.Speak -> SpeakStep(state)
                    Enrolment.Done -> Text("Other voices are now ignored.")
                    is Enrolment.Failed -> Text(state.message)
                    Enrolment.Idle -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(onClick = vm::closeEnrolment) {
                Text(if (state == Enrolment.Done || state is Enrolment.Failed) "Close" else "Cancel")
            }
        },
    )
}

/**
 * One phrase of the voice set-up. It always says what is happening: which phrase out of how
 * many, whether the microphone is open, and what became of the last try. While it listens, the
 * bars move with the speaker's voice, so there is no doubt it can hear.
 */
@Composable
private fun SpeakStep(state: Enrolment.Speak) {
    val listening = state.stage == Enrolment.Stage.LISTENING
    // Which phrase this is, as a row of marks: done, current, still to come.
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(state.total) { i ->
            val done = i < state.number - 1 || (i == state.number - 1 && state.stage == Enrolment.Stage.GOT_IT)
            Box(
                Modifier.size(width = if (i == state.number - 1) 26.dp else 10.dp, height = 10.dp).clip(RoundedCornerShape(50))
                    .background(if (done) Color(0xFF22C55E) else if (i == state.number - 1) Ember else Veil(0.2f)),
            )
        }
        Text("Phrase ${state.number} of ${state.total}", style = MaterialTheme.typography.labelLarge, color = Mist, modifier = Modifier.padding(start = 6.dp))
    }
    Text("“${state.phrase}”", style = MaterialTheme.typography.titleMedium, color = Chalk)
    VoiceBars(active = listening)
    val (words, colour) = when (state.stage) {
        Enrolment.Stage.GET_READY -> (if (state.retry) "Let's try that one again. Get ready…" else "Get ready…") to Mist
        Enrolment.Stage.LISTENING -> "Listening now. Say the phrase out loud." to Ember
        Enrolment.Stage.GOT_IT -> "Got it." to Color(0xFF22C55E)
        Enrolment.Stage.MISSED -> "I didn't hear that. A little louder, please." to MaterialTheme.colorScheme.tertiary
    }
    Text(words, style = MaterialTheme.typography.titleSmall, color = colour)
}

/** Bars that rise and fall with the voice while the microphone is open, and lie flat while it is not. */
@Composable
private fun VoiceBars(active: Boolean) {
    val still = LocalStill.current
    val level by produceState(0f, active) {
        if (!active || still) {
            value = if (active) 0.6f else 0f
            return@produceState
        }
        while (true) {
            withFrameNanos { }
            value += (VoiceLevel.now() - value) * 0.3f
        }
    }
    val shape = listOf(0.45f, 0.75f, 1f, 0.75f, 0.45f)
    Row(Modifier.height(44.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        shape.forEach { part ->
            Box(
                Modifier.width(8.dp).height((6 + 38 * level * part).dp).clip(RoundedCornerShape(50))
                    .background(if (active) Ember else Veil(0.25f)),
            )
        }
    }
}

private enum class SettingsPage(val title: String, val blurb: String) {
    PROFILE("Profile", "Who you are to Kindly"),
    MODEL("Model", "Which AI does the thinking"),
    VOICE("Voice and speech", "How it hears you and speaks"),
    HANDS_FREE("Hands-free", "When it listens, and to whom"),
    SAFETY("Safety", "Limits and locks"),
    CALLS("Phone calls", "Calling your contacts"),
    TOOLS("Tools", "What Kindly can do without opening an app"),
    ROUTINES("Routines and triggers", "Things it does at set times, or when a message arrives"),
    PRIVACY("Privacy", "What is sent, and what never is"),
    SETUP("Copy setup to another phone", "Share all your settings, or use a code you were sent"),
}

/**
 * Settings is a hub of categories, each opening into its own page, so a new feature gets a
 * home without making one endless scroll.
 */
@Composable
fun SettingsScreen(vm: MainViewModel, onAskForCalls: () -> Unit = {}, initialPage: String? = null) {
    var open by rememberSaveable { mutableStateOf(initialPage) }
    val page = SettingsPage.entries.firstOrNull { it.name == open }
    // On a phone, back returns from a page to the list. On a wide screen the list is always showing, so back simply leaves.
    BackHandler(enabled = page != null && !LocalWide.current) { open = null }

    // Most settings take effect the moment they are changed. This shows that it happened.
    val stored = listOf(
        vm.provider, vm.dryRun, vm.protectSettings, vm.dailyLimit, vm.speakReplies, vm.voiceConfirm, vm.conversation,
        vm.floatingButton, vm.allowCalls, vm.tools, vm.wakeWord, vm.wakeWhileLocked, vm.useFastModel, vm.instantCommands, vm.weatherDirect, vm.interruptByVoice, vm.voiceLock, vm.voiceStrictness, vm.patience, vm.sttEngine,
        vm.profile, vm.routines, vm.triggers, vm.policies, vm.modelNote == "Saved.", vm.sttUnsaved,
    ).hashCode()
    var justSaved by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(stored) }
    LaunchedEffect(stored) {
        if (stored != seen) {
            seen = stored
            justSaved = true
            delay(2500)
            justSaved = false
        }
    }

    val wide = LocalWide.current
    // On a wide screen the list of pages stays on the left and the page in use sits beside it.
    val shownPage = page ?: if (wide) SettingsPage.PROFILE else null
    val hub: @Composable () -> Unit = {
        val protections = 3 + (if (vm.dryRun) 1 else 0) + (if (vm.protectSettings && vm.deviceSecure) 1 else 0)
        Hero(
            "Settings",
            "$protections of 5 protections on",
            if (protections == 5) "Everything is locked down." else "Open Privacy or Safety to see what to tighten.",
        )
        SavedLine(justSaved)
        LookPicker(vm)
        SettingsPage.entries.forEach { item -> HubRow(item, status(item, vm), chosen = wide && item == shownPage) { open = item.name } }
        BuildLine()
    }
    val detail: @Composable (SettingsPage) -> Unit = { page ->
        if (!wide) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                GlassDot(size = 48.dp, modifier = Modifier.clip(CircleShape).clickable { open = null }) {
                    Icon(KindlyIcons.Back, contentDescription = "Back to settings", tint = Chalk, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.padding(start = 14.dp)) {
                    Text("Settings", style = MaterialTheme.typography.labelLarge, color = Mist)
                    Text(page.title, color = Chalk, fontSize = 26.sp, lineHeight = 32.sp)
                }
            }
        } else {
            Text(page.title, color = Chalk, fontSize = 26.sp, lineHeight = 32.sp, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
        }
        SavedLine(justSaved)
        // On these pages every card carries a "Saved" or "Not saved" tag in its corner.
        CompositionLocalProvider(LocalShowSaved provides true) {
            when (page) {
                SettingsPage.MODEL -> ModelSettings(vm, onAskForCalls)
                SettingsPage.VOICE -> VoiceSettings(vm, onAskForCalls)
                SettingsPage.HANDS_FREE -> HandsFreeSettings(vm)
                SettingsPage.SAFETY -> SafetySettings(vm, onAskForCalls)
                SettingsPage.CALLS -> CallSettings(vm, onAskForCalls)
                SettingsPage.TOOLS -> ToolSettings(vm)
                SettingsPage.ROUTINES -> RoutineSettings(vm, onOpenTools = { open = SettingsPage.TOOLS.name })
                SettingsPage.PROFILE -> ProfileSettings(vm, onAskForCalls)
                SettingsPage.PRIVACY -> PrivacySettings(vm, onAskForCalls)
                SettingsPage.SETUP -> SetupSettings(vm)
            }
        }
        // One button at the foot of every page: it saves what is typed, or confirms nothing is left to save.
        val typed = when (page) {
            SettingsPage.MODEL -> vm.modelUnsaved
            SettingsPage.VOICE -> vm.sttUnsaved
            else -> false
        }
        PageFooter(
            unsaved = typed,
            onSave = { if (page == SettingsPage.MODEL) vm.saveModel() else vm.saveStt() },
            onDone = if (wide) null else ({ open = null }),
        )
    }
    if (wide) {
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(360.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { hub() }
            // Each page keeps its own place when another is opened.
            androidx.compose.runtime.key(shownPage) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    shownPage?.let { detail(it) }
                }
            }
        }
    } else {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (shownPage == null) hub() else detail(shownPage)
        }
    }
}

/** Light or dark. Tapping one repaints the app at once. */
@Composable
private fun LookPicker(vm: MainViewModel) {
    SectionCard("Appearance") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Look.entries.forEach { look ->
                val chosen = vm.look == look
                // The picture above the name, so three fit side by side on a narrow phone.
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .background(if (chosen) Chosen.copy(alpha = 0.14f) else Veil(0.05f))
                        .border(if (chosen) 1.5.dp else 1.dp, if (chosen) Chosen else Veil(0.08f), RoundedCornerShape(16.dp))
                        .press { vm.updateLook(look) }.padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp))
                            .background(androidx.compose.ui.graphics.Brush.verticalGradient(look.room.map { Color(it) }))
                            .border(1.dp, Veil(0.16f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(20.dp).clip(CircleShape).background(
                                androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Color(look.orb[0]), Color(look.orb[1]), Color(look.orb[2]), Color(look.orb[0]))),
                            ),
                            contentAlignment = Alignment.Center,
                        ) { Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White)) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // The lit border marks the chosen one; a tick beside the name left no room for the name itself.
                        Text(look.title, style = MaterialTheme.typography.labelLarge, fontWeight = if (chosen) FontWeight.Bold else FontWeight.SemiBold, color = Chalk, maxLines = 1)
                    }
                }
            }
        }
        Heading("Size of everything")
        Choices {
            Scale.entries.forEach { option -> Choice(option.title, vm.displaySize == option) { vm.updateDisplaySize(option) } }
        }
    }
}

/**
 * The foot of a settings page. With typing still unsaved it is the Save button; otherwise it says
 * everything is saved and takes the owner back. Where the list is beside the page there is nowhere
 * to go back to: [onDone] is null, and the line only says all is saved.
 */
@Composable
private fun PageFooter(unsaved: Boolean, onSave: () -> Unit, onDone: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (unsaved) {
            GlossButton("Save changes", onSave, Modifier.fillMaxWidth(), height = 54.dp)
            Text("Not saved yet", style = MaterialTheme.typography.bodySmall, color = Mist, modifier = Modifier.align(Alignment.CenterHorizontally))
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).glass(radius = 50.dp, lifted = onDone != null)
                    .then(if (onDone != null) Modifier.press(onClick = onDone) else Modifier).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(22.dp).clip(CircleShape).background(Brand), contentAlignment = Alignment.Center) {
                    Icon(KindlyIcons.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
                Text(if (onDone != null) "Everything is saved · Done" else "Everything is saved", style = MaterialTheme.typography.titleSmall, color = Chalk, modifier = Modifier.padding(start = 10.dp))
            }
        }
    }
}

/**
 * How anything typed gets saved, the same on every page. While there are changes it is a wide,
 * unmissable button; once they are kept it turns into a quiet line saying so. It is never a
 * greyed-out button, which looks broken.
 */
@Composable
private fun SaveBar(dirty: Boolean, saved: String, onSave: () -> Unit, beside: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().animateContentSize(spring(dampingRatio = 0.85f, stiffness = 320f)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (dirty) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiary))
                Text("You have changes that are not saved yet.", style = MaterialTheme.typography.bodySmall, color = Chalk, modifier = Modifier.padding(start = 8.dp))
            }
            GlossButton("Save changes", onSave, Modifier.fillMaxWidth(), height = 52.dp)
        } else {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Veil(0.06f)).border(1.dp, Veil(0.08f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(KindlyIcons.Check, contentDescription = null, tint = Chosen, modifier = Modifier.size(18.dp))
                Text(saved, style = MaterialTheme.typography.bodyMedium, color = Chalk, modifier = Modifier.padding(start = 10.dp).weight(1f))
            }
        }
        beside?.invoke()
    }
}

/**
 * Switches and choices are kept the moment they change. This slides in for a moment to say so,
 * and is otherwise not there at all.
 */
/** Which version this is, and for a test build when it was built. */
@Composable
private fun BuildLine() {
    val context = LocalContext.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    val built = stringResource(R.string.build_stamp)
    Text(
        "Kindly $version" + if (built.isBlank()) "" else " · built $built",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun SavedLine(justSaved: Boolean) {
    AnimatedVisibility(visible = justSaved) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Ember.copy(alpha = 0.16f)).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(KindlyIcons.Check, contentDescription = null, tint = Chosen, modifier = Modifier.size(18.dp))
            Text("Saved", style = MaterialTheme.typography.titleSmall, color = Chalk, modifier = Modifier.padding(start = 10.dp))
        }
    }
}

/** One line under each category on the hub: its current state in a few words. */
private fun status(page: SettingsPage, vm: MainViewModel): String = when (page) {
    SettingsPage.MODEL -> when {
        !vm.modelReady -> "Needs a model and a key"
        else -> "${vm.provider.label} · ${vm.model}"
    }
    SettingsPage.VOICE -> vm.sttEngine.label + " · waits: ${vm.patience.label.lowercase()}"
    SettingsPage.HANDS_FREE -> listOfNotNull(
        if (vm.wakeWord) "Say \"Kindly\"" else null,
        if (vm.floatingButton) "button on screen" else null,
        if (vm.voiceLock) "only your voice" else null,
    ).joinToString(" · ").ifBlank { "Off" }
    SettingsPage.SAFETY -> (if (vm.dryRun) "Dry run on" else "Acting for real") + " · ${vm.usedToday} of ${vm.dailyLimit} requests today"
    SettingsPage.CALLS -> when {
        !vm.allowCalls -> "Off"
        !vm.callPermissions -> "Needs permissions"
        else -> "On · asks before every call"
    }
    SettingsPage.TOOLS -> when (val on = vm.tools.size) {
        0 -> "All off"
        else -> Catalog.TOOLS.filter { it.id in vm.tools }.joinToString(", ") { it.label }.ifBlank { "$on on" }
    }
    SettingsPage.PROFILE -> when {
        vm.profile.displayName.isBlank() && vm.profile.entries.isEmpty() -> "Tell Kindly who you are"
        vm.profile.entries.isEmpty() -> vm.profile.displayName
        else -> listOf(vm.profile.displayName, "${vm.profile.entries.size} things known").filter { it.isNotBlank() }.joinToString(" · ")
    }
    SettingsPage.ROUTINES -> when (val on = vm.routines.count { it.enabled } + vm.triggers.count { it.enabled }) {
        0 -> if (vm.routines.isEmpty() && vm.triggers.isEmpty()) "None yet" else "All switched off"
        1 -> "1 on"
        else -> "$on on"
    }
    SettingsPage.PRIVACY -> page.blurb
    SettingsPage.SETUP -> page.blurb
}

@Composable
private fun HubRow(page: SettingsPage, status: String, chosen: Boolean = false, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).glass(radius = 24.dp, lifted = chosen)
            .then(if (chosen) Modifier.border(1.5.dp, Chosen.copy(alpha = if (Shown.dark) 0.9f else 1f), RoundedCornerShape(24.dp * 0.86f)) else Modifier)
            .press(onClick = onOpen).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The icon sits in a small lit tile in the orb's violet and pink.
        val tile = RoundedCornerShape(13.dp)
        Box(
            Modifier.size(42.dp).clip(tile)
                .background(Brush.linearGradient(listOf(Color(Shown.brandFrom).copy(alpha = if (Shown.dark) 0.55f else 0.14f), Color(Shown.brandTo).copy(alpha = if (Shown.dark) 0.35f else 0.10f))))
                .border(1.dp, Color(Shown.sheen).copy(alpha = if (Shown.dark) 0.14f else 0f), tile),
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (Shown.dark) Color.White else Ember
            when (page) {
                SettingsPage.MODEL -> Icon(KindlyIcons.Spark, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.VOICE -> Icon(KindlyIcons.Mic, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.HANDS_FREE -> Icon(KindlyIcons.Waves, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.SAFETY -> Icon(KindlyIcons.Shield(false), contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.CALLS -> Icon(KindlyIcons.Phone, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.TOOLS -> Icon(KindlyIcons.Tiles, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.PROFILE -> Icon(KindlyIcons.Person, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.ROUTINES -> Icon(KindlyIcons.Clock, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.PRIVACY -> Icon(KindlyIcons.EyeOff, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                SettingsPage.SETUP -> Icon(KindlyIcons.Copy, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(page.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Chalk)
            Text(status, style = MaterialTheme.typography.bodySmall, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(KindlyIcons.ChevronRight, contentDescription = null, tint = Mist, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ModelSettings(vm: MainViewModel, onAskForCalls: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var showKey by remember { mutableStateOf(false) }
        SectionCard("Model", unsaved = vm.modelUnsaved) {
            Column {
                Provider.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.selectProvider(option) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = vm.provider == option, onClick = { vm.selectProvider(option) })
                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            if (vm.provider == Provider.CUSTOM) {
                OutlinedTextField(
                    value = vm.customBaseUrl,
                    onValueChange = vm::updateCustomBaseUrl,
                    label = { Text("Server address") },
                    placeholder = { Text("https://my-server.example/v1") },
                    supportingText = {
                        Text(
                            if (LlmFactory.isPlainHttp(vm.customBaseUrl)) {
                                "Plain http is only for a computer on your own home network (such as http://192.168.1.20:11434/v1)."
                            } else {
                                "Start with https://, or http:// for a computer on your home network."
                            },
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (LlmFactory.isPlainHttp(vm.customBaseUrl)) {
                    // Warnings, not explanations: shown always, not hidden behind the card's "i".
                    Text(
                        "This connection is not encrypted. Use it only on a network you trust: anyone on the same network could see what " +
                            "is sent. It will not work away from home.",
                        style = MaterialTheme.typography.bodySmall, color = colors.tertiary,
                    )
                    if (vm.apiKey.isNotBlank()) {
                        Text("Your key would also travel unencrypted. Leave the key empty if the model does not need one.", style = MaterialTheme.typography.bodySmall, color = colors.tertiary)
                    }
                }
            }
            OutlinedTextField(
                value = vm.model,
                onValueChange = vm::updateModel,
                label = { Text("Model") },
                placeholder = { Text(vm.provider.modelHint) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = vm.fastModel,
                onValueChange = vm::updateFastModel,
                label = { Text("Fast model (optional)") },
                placeholder = { Text("A quicker model from the same account") },
                supportingText = { Text("For plain questions only. Work in your apps always uses the model above. Leave empty for one model.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(
                "Use the fast model for plain questions",
                "",
                vm.useFastModel,
                vm::updateUseFastModel,
            )
            OutlinedTextField(
                value = vm.apiKey,
                onValueChange = vm::updateApiKey,
                label = { Text(if (vm.provider == Provider.CUSTOM) "Key (optional)" else "API key") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    TextButton(onClick = {
                        if (showKey) showKey = false else vm.withUnlock("Show your API key") { showKey = true }
                    }) { Text(if (showKey) "Hide" else "Show") }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            SaveBar(dirty = vm.modelUnsaved, saved = "Your model and key are saved.", onSave = { vm.saveModel() }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = vm::testModel, enabled = !vm.modelTesting) { Text("Test connection") }
                    Text(
                        vm.modelNote?.takeIf { it != "Saved." } ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
}

/** Its own page in Settings: the code carries the whole setup, not only the model. */
@Composable
private fun SetupSettings(vm: MainViewModel) {
    val colors = MaterialTheme.colorScheme
    SectionCard("Share my setup") {
        Text(
            "Makes one code with Kindly's whole setup on this phone: the model, speech, hands-free, safety choices, tools, routines and the look. " +
                "You choose whether your key goes with it. Never included: your apps, your profile, your voice check and your triggers.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
        )
        if (!vm.modelReady || vm.modelUnsaved) {
            Text("Save a model and a key on the Model page first.", style = MaterialTheme.typography.bodySmall, color = colors.tertiary)
        }
        SetupCodeRow(vm, share = true)
    }
    SectionCard("I have a setup code") {
        Text(
            "Paste a code you were sent to set this phone up the same way. You still add your own apps, turn on the assistant and allow the microphone.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
        )
        SetupCodeRow(vm, share = false)
    }
}

/** One of the two buttons, with its dialog: hand this phone's setup to someone, or take one that was sent. */
@Composable
private fun SetupCodeRow(vm: MainViewModel, share: Boolean) {
    val context = LocalContext.current
    var sharing by remember { mutableStateOf(false) }
    var using by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!share) OutlinedButton(onClick = { using = true }) { Text("Paste a code") }
        if (share) OutlinedButton(onClick = { sharing = true }, enabled = vm.modelReady && !vm.modelUnsaved) { Text("Make a code") }
    }
    if (sharing) {
        var password by remember { mutableStateOf("") }
        var includeKey by remember { mutableStateOf(true) }
        var code by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { sharing = false },
            confirmButton = {
                val made = code
                if (made == null) TextButton(onClick = { vm.makeSetupCode(password, includeKey) { code = it } }) { Text("Make the code") }
                else TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, made)
                    context.startActivity(Intent.createChooser(send, "Send the setup code"))
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { sharing = false }) { Text("Close") } },
            title = { Text("Share my setup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (code == null) {
                        Text("The code holds Kindly's whole setup on this phone, except your apps and profile.")
                        SwitchRow(
                            "Include my model key",
                            "On: they can start at once, and anyone with the code can use your key. Off: they add their own key.",
                            includeKey,
                        ) { includeKey = it }
                        OutlinedTextField(
                            value = password, onValueChange = { password = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            label = { Text(if (includeKey) "Password (recommended)" else "Password (optional)") },
                            supportingText = { Text("Tell them the password another way, not in the same message.") },
                        )
                    } else {
                        Text(
                            when {
                                !includeKey -> "Made, without your key."
                                password.isBlank() -> "Made. No password was set, so the message alone is enough to use your key."
                                else -> "Made. They will need the password you chose."
                            },
                        )
                        Text(code.orEmpty().take(60) + "…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
        )
    }
    if (using) {
        var code by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        var done by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { using = false },
            confirmButton = {
                if (done) TextButton(onClick = { using = false }) { Text("Close") }
                else TextButton(onClick = { vm.useSetupCode(code, password) { said, ok -> note = said; done = ok } }, enabled = code.isNotBlank()) { Text("Use it") }
            },
            dismissButton = { if (!done) TextButton(onClick = { using = false }) { Text("Cancel") } },
            title = { Text("I have a setup code") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!done) {
                        Text("Paste the code you were sent. It sets the model and key Kindly uses, so only use one from someone you trust.")
                        OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Setup code") }, maxLines = 4, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            value = password, onValueChange = { password = it }, label = { Text("Password, if it has one") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (note.isNotBlank()) Text(note, color = if (done) Chosen else MaterialTheme.colorScheme.tertiary)
                }
            },
        )
    }
}

@Composable
private fun VoiceSettings(vm: MainViewModel, onAskForCalls: () -> Unit) {
    val colors = MaterialTheme.colorScheme
        SectionCard("Speech recognition", unsaved = vm.sttUnsaved) {
            Heading("What turns your voice into words")
            SttEngine.entries.forEach { engine ->
                val chosen = vm.sttEngine == engine
                Pick(chosen, Modifier.fillMaxWidth(), onClick = { vm.selectSttEngine(engine) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PickMark(chosen)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(engine.label, style = MaterialTheme.typography.titleSmall, color = Chalk)
                            Text(engine.detail, style = MaterialTheme.typography.bodySmall, color = Mist)
                        }
                    }
                }
            }
            vm.sttNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.tertiary) }
            if (vm.sttEngine == SttEngine.WHISPER) {
                OutlinedTextField(
                    value = vm.sttBaseUrl,
                    onValueChange = { vm.editStt(baseUrl = it) },
                    label = { Text("Service address") },
                    supportingText = { Text("OpenAI: https://api.openai.com/v1 · Groq: https://api.groq.com/openai/v1") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = vm.sttModel,
                    onValueChange = { vm.editStt(model = it) },
                    label = { Text("Transcription model") },
                    placeholder = { Text("whisper-1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = vm.sttKey,
                    onValueChange = { vm.editStt(key = it) },
                    label = { Text("Key for that service") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = vm.sttLanguage,
                onValueChange = { vm.editStt(language = it) },
                label = { Text("Language (optional)") },
                supportingText = { Text("Such as hi or en. Empty detects it.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SaveBar(dirty = vm.sttUnsaved, saved = "Your speech service settings are saved.", onSave = vm::saveStt)
        }
        SectionCard("How long Kindly waits while you speak") {
            Choices {
                Patience.entries.forEach { level -> Choice(level.label, vm.patience == level) { vm.updatePatience(level) } }
            }
            Note(
                vm.patience.blurb + " Answers to a yes-or-no question are not affected. " +
                    "If Kindly stops listening before you finish, choose Patient.",
            )
        }
        SectionCard("Voice") {
            SwitchRow("Speak replies", "", vm.speakReplies, vm::updateSpeakReplies)
            SwitchRow(
                "Keep the conversation going",
                "",
                vm.conversation,
                vm::updateConversation,
            )
            SwitchRow(
                "Answer prompts by voice",
                "Any voice nearby can answer. Turn this off in public.",
                vm.voiceConfirm,
                vm::updateVoiceConfirm,
            )
        }
        SectionCard("Storage") {
            val models = vm.stored()
            if (models.isEmpty()) {
                Text("No speech or voice models are stored on this phone.", style = MaterialTheme.typography.bodyMedium, color = Mist)
            } else {
                models.forEach { model ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Veil(0.05f)).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(model.title, style = MaterialTheme.typography.titleSmall, color = Chalk)
                            Note("${model.bytes / 1_000_000} MB" + if (model.inUse) " · in use" else " · not in use")
                        }
                        if (model.inUse) {
                            Text("In use", style = MaterialTheme.typography.labelMedium, color = Mist)
                        } else {
                            Text(
                                "Remove", style = MaterialTheme.typography.labelLarge, color = colors.error,
                                modifier = Modifier.clip(RoundedCornerShape(50)).press(onClick = model.remove).padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                if (models.any { it.inUse }) {
                    Note("To remove a model that is in use, first switch to another speech engine above, or turn off \"Only respond to my voice\" on the Hands-free page.")
                }
            }
        }
}

/** When Kindly listens without being touched, and whose voice it answers to. */
@Composable
private fun HandsFreeSettings(vm: MainViewModel) {
    val colors = MaterialTheme.colorScheme
        SectionCard("Hands-free") {
            SwitchRow(
                "Say \"Kindly\" to start",
                "Listens only while the phone is unlocked and the screen is on. What it hears stays on the phone.",
                vm.wakeWord,
                vm::updateWakeWord,
            )
            SwitchRow(
                "Keep a button on screen",
                "A small round button over your other apps, to tap and talk without saying the name.",
                vm.floatingButton,
                vm::updateFloatingButton,
            )
            SwitchRow(
                "Answer on the lock screen",
                "With the screen on but locked, Kindly still answers to its name, only to take a reminder or a note and to look something up. " +
                    "It opens no app and reads no messages until you unlock. Reading your reminders back needs \"only my voice\" on.",
                vm.wakeWhileLocked,
                vm::updateWakeWhileLocked,
            )
            SwitchRow(
                "Interrupt Kindly by voice",
                "Say \"Kindly\" or \"stop\" while Kindly is talking to cut it short. It listens while Kindly speaks, so it uses more battery. With \"only my voice\" on, it must be your voice.",
                vm.interruptByVoice,
                vm::updateInterruptByVoice,
            )
            if (vm.wakeWord) {
                val running by vm.service.collectAsState()
                val heard by (running?.handsFreeStatus ?: remember { MutableStateFlow("Turn on Kindly assistant in Accessibility settings.") }).collectAsState()
                Column(Modifier.fillMaxWidth().glass(radius = 14.dp, lifted = true).padding(12.dp)) {
                    Text("What it last heard", style = MaterialTheme.typography.labelLarge, color = Ember)
                    Text(heard, style = MaterialTheme.typography.bodyMedium, color = Chalk)
                }
            }
        }

        SectionCard("Only respond to my voice") {
            if (vm.voiceEnrolled) {
                SwitchRow(
                    "Only respond to my voice",
                    "",
                    if (vm.sttEngine.canCheckVoice) "" else "Needs Whisper through a service on this Android version",
                    vm.voiceLock,
                    vm::updateVoiceLock,
                )
                Heading("How sure it must be")
                Choices {
                    VoiceStrictness.entries.forEach { level ->
                        Choice(level.label, vm.voiceStrictness == level) { vm.updateVoiceStrictness(level) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = vm::startEnrolment) { Text("Record again") }
                    TextButton(onClick = vm::forgetVoice) { Text("Delete my voiceprint", color = colors.error) }
                }
            } else {
                Button(onClick = vm::startEnrolment) { Text("Set up my voice") }
            }
            Note("It is not a lock: a recording of your voice could pass.")
        }
        // For looking into "it misheard me": what the microphone captured last, and what was made of it.
        val recording by LastHeard.latest.collectAsState()
        recording?.let { last ->
            SectionCard("Last recording") {
                Text("\"${last.words.ifBlank { "nothing" }}\"", style = MaterialTheme.typography.bodyLarge, color = Chalk)
                Text("${"%.1f".format(last.seconds)} s · ${last.from}", style = MaterialTheme.typography.bodySmall, color = Mist)
                val context = LocalContext.current
                OutlinedButton(onClick = { LastHeard.share(context.applicationContext) }) { Text("Share recording") }
                Note("Kept in memory only, and replaced by the next one. It leaves the phone only if you share it.")
            }
        }

    EnrolmentDialog(vm)
}

@Composable
private fun SafetySettings(vm: MainViewModel, onAskForCalls: () -> Unit) {
    val colors = MaterialTheme.colorScheme
        SectionCard("Safety controls") {
            SwitchRow(
                "Dry run",
                "Says what it would do and touches nothing.",
                vm.dryRun,
                vm::updateDryRun,
            )
            SwitchRow(
                "Lock settings",
                "",
                vm.protectSettings,
                vm::updateProtectSettings,
            )
            Column {
                Text("Daily request limit", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Used today: ${vm.usedToday} of ${vm.dailyLimit}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Choices(Modifier.padding(top = 4.dp)) {
                    listOf(100, 300, 1000).forEach { limit ->
                        Choice(limit.toString(), vm.dailyLimit == limit) { vm.updateDailyLimit(limit) }
                    }
                }
            }
        }
}

@Composable
private fun CallSettings(vm: MainViewModel, onAskForCalls: () -> Unit) {
    val colors = MaterialTheme.colorScheme
        SectionCard("Phone calls") {
            SwitchRow(
                "Let Kindly place phone calls",
                "Asks before every call. The number is never sent to the model.",
                vm.allowCalls,
            ) { on -> vm.updateAllowCalls(on) { if (on && !vm.callPermissions) onAskForCalls() } }
            if (vm.allowCalls && !vm.callPermissions) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "It still needs the Contacts and Phone permissions.",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.tertiary,
                    )
                    Button(onClick = onAskForCalls) { Text("Allow") }
                }
            }
        }
}

/**
 * The phone tools: one card each, with how far it may go. A tool that needs something more from
 * the owner (a permission, a key) adds its own rows through [ToolExtras].
 */
@Composable
private fun ToolSettings(vm: MainViewModel) {
    val colors = MaterialTheme.colorScheme
    if (Catalog.TOOLS.isEmpty()) {
        SectionCard("Tools") { Text("None yet.", color = colors.onSurfaceVariant) }
        return
    }
    SectionCard("Instant answers") {
        SwitchRow(
            "Answer simple things at once",
            "Time, date, sums, battery, torch, volume, play and pause, timers and alarms. Done on the phone, with no model.",
            vm.instantCommands,
            vm::updateInstantCommands,
        )
        SwitchRow(
            "Weather, straight from a weather service",
            "Asks Open-Meteo directly. Only the place name you say is sent.",
            vm.weatherDirect,
            vm::updateWeatherDirect,
        )
    }
    Catalog.TOOLS.forEach { tool ->
        val reach = vm.tools[tool.id] ?: Reach.OFF
        SectionCard(tool.label) {
            Text(tool.what, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Choices(Modifier.padding(top = 4.dp)) {
                Choice("Off", reach == Reach.OFF) { vm.updateTool(tool.id, Reach.OFF) }
                // A tool with nothing to read has no "look only".
                if (!tool.onlyActs) Choice("Look only", reach == Reach.LOOK) { vm.updateTool(tool.id, Reach.LOOK) }
                if (tool.actions.any { it.changes }) Choice("Look and act", reach == Reach.ACT) { vm.updateTool(tool.id, Reach.ACT) }
            }
            if (reach != Reach.OFF) ToolExtras(tool.id, vm)
        }
    }
}

/** Extra rows for one tool, shown while it is on. Each tool adds its own branch here. */
@Composable
private fun ToolExtras(id: String, vm: MainViewModel) {
    when (id) {
        "notifications" -> {
            val context = LocalContext.current
            val colors = MaterialTheme.colorScheme
            Text(
                if (vm.notificationAccess) "Notification access is on." else "Notification access is not given yet. Android asks for this separately.",
                style = MaterialTheme.typography.bodySmall,
                color = if (vm.notificationAccess) colors.onSurfaceVariant else colors.error,
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) {
                Text(if (vm.notificationAccess) "Open notification access" else "Give notification access")
            }
            if (!vm.notificationAccess) {
                // Android blocks this permission for an app installed from a downloaded file until the owner
                // lifts the block, and says only "restricted setting". This is where to lift it.
                Text(
                    "If Android says this is restricted for your security: open Kindly's App info, tap the three dots at the top right, " +
                        "choose \"Allow restricted settings\", then come back and tap the button above again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }) { Text("Open Kindly's App info") }
            }
        }
        "reminders" -> ReminderExtras()
        "answers" -> AnswersExtras(vm)
        else -> Unit
    }
}

/** Web answers: which service finds the pages, and the key for the one that needs it. */
@Composable
private fun AnswersExtras(vm: MainViewModel) {
    val colors = MaterialTheme.colorScheme
    Heading("Which search to use")
    Choices {
        Choice("DuckDuckGo, no key", !vm.searchUsesBrave) { vm.updateSearchService(false) }
        Choice("Brave, with your key", vm.searchUsesBrave) { vm.updateSearchService(true) }
    }
    if (!vm.searchUsesBrave) {
        Text("DuckDuckGo needs nothing from you, but it is not made for this and may stop working without notice. If it does, Kindly says so.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    } else {
        Text("Brave Search gives steadier results. Its free plan needs a key from brave.com/search/api.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        OutlinedTextField(
            value = vm.searchKey,
            onValueChange = vm::editSearchKey,
            label = { Text("Brave Search key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedButton(onClick = vm::testSearch, enabled = !vm.searchTesting) { Text(if (vm.searchTesting) "Testing…" else "Save and test") }
    vm.searchNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.tertiary) }
    Text("A search goes to the service you chose, and a page address goes to that site. Page text goes to your model.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

/** Things Kindly does at set times, and when a chosen notification arrives. */
@Composable
private fun RoutineSettings(vm: MainViewModel, onOpenTools: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var text by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    var days by remember { mutableStateOf(Routines.EVERY_DAY) }
    val parsed = Routines.parseTime(time)

    SectionCard("Your routines") {
        if (vm.routines.isEmpty()) Text("None yet.", color = colors.onSurfaceVariant)
        vm.routines.forEach { routine ->
            Column(Modifier.fillMaxWidth().glass(radius = 16.dp, lifted = true).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Routines.describe(routine).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelLarge, color = Ember)
                        Text(routine.text, style = MaterialTheme.typography.bodyLarge, color = Chalk)
                    }
                    TextButton(onClick = { vm.removeRoutine(routine) }) { Text("Delete", color = colors.error) }
                }
                SwitchRow("On", "", routine.enabled) { vm.setRoutineEnabled(routine, it) }
                SwitchRow("Ask before starting", "", routine.askFirst) { vm.setRoutineAskFirst(routine, it) }
            }
        }
    }

    SectionCard("Add a routine") {
        OutlinedTextField(
            value = text, onValueChange = { text = it }, label = { Text("What should it do?") },
            placeholder = { Text("Read my unread messages in WhatsApp") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = time, onValueChange = { time = it }, label = { Text("At what time?") },
            placeholder = { Text("8:30") },
            supportingText = { Text(if (time.isBlank() || parsed != null) "24-hour clock, for example 8:30 or 18:00. It starts around that time." else "That isn't a time. Try 8:30 or 18:00.") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Choices {
            Choice("Every day", days == Routines.EVERY_DAY) { days = Routines.EVERY_DAY }
            Choice("Weekdays", days == Routines.WEEKDAYS) { days = Routines.WEEKDAYS }
            Choice("Weekends", days == Routines.WEEKENDS) { days = Routines.WEEKENDS }
        }
        Button(
            onClick = {
                parsed?.let { (hour, minute) -> vm.addRoutine(text, hour, minute, days) }
                text = ""
                time = ""
            },
            enabled = text.isNotBlank() && parsed != null,
        ) { Text("Add routine") }
    }

    TriggerCards(vm, onOpenTools)
}

/** Things Kindly does when a notification arrives from a chosen app, and optionally a chosen person. */
@Composable
private fun TriggerCards(vm: MainViewModel, onOpenTools: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val toolOn = (vm.tools["notifications"] ?: Reach.OFF) != Reach.OFF
    val apps = Triggers.choices(vm.policies)
    var app by remember { mutableStateOf<String?>(null) }
    var sender by remember { mutableStateOf("") }
    var request by remember { mutableStateOf("") }
    val chosen = apps.firstOrNull { it.pkg == app }
    val usable = Triggers.usable(sender, request)

    SectionCard("Your triggers") {
        Text(
            "A trigger starts when a notification arrives from the app (and person) you chose. It looks only at who it is from, never at the words, and it only ever does what you wrote here. " +
                "It reads and speaks; anything else asks for your tap, and a spoken yes is not taken. If your phone is locked, you are on a call, or Kindly is busy, nothing happens and it is not saved for later; the notification is still there. " +
                "At most ${Triggers.PER_HOUR} an hour for each, and ${Triggers.ALL_PER_HOUR} an hour in all, with a short gap after each.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
        )
        if (!toolOn) {
            Text("Triggers need the Notifications tool, which is off. Kindly will not switch it on for you.", style = MaterialTheme.typography.bodySmall, color = colors.error)
            TextButton(onClick = onOpenTools) { Text("Open Tools") }
        }
        if (!vm.notificationAccess) {
            Text("Triggers need notification access, which is not given yet. Android asks for this separately.", style = MaterialTheme.typography.bodySmall, color = colors.error)
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("Give notification access") }
        }
        if (vm.triggers.isEmpty()) Text("None yet.", color = colors.onSurfaceVariant)
        vm.triggers.forEach { trigger ->
            Column(Modifier.fillMaxWidth().glass(radius = 16.dp, lifted = true).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (trigger.sender.isBlank()) "Anything from ${trigger.app}" else "${trigger.sender} on ${trigger.app}",
                            style = MaterialTheme.typography.labelLarge, color = Ember,
                        )
                        Text(trigger.text, style = MaterialTheme.typography.bodyLarge, color = Chalk)
                    }
                    TextButton(onClick = { vm.removeTrigger(trigger) }) { Text("Delete", color = colors.error) }
                }
                SwitchRow("On", "", Triggers.quietBecause(trigger, vm.policies).orEmpty(), trigger.enabled) { vm.setTriggerEnabled(trigger, it) }
                SwitchRow("Ask before starting", "", trigger.askFirst) { vm.setTriggerAskFirst(trigger, it) }
            }
        }
    }

    SectionCard("Add a trigger") {
        if (apps.isEmpty()) {
            Text("Allow an app that Kindly may read in the Apps tab first. Banking, payment and system apps are never offered.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        } else {
            Text("Which app?", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            Choices { apps.forEach { Choice(it.label, it.pkg == app) { app = it.pkg } } }
        }
        OutlinedTextField(
            value = sender, onValueChange = { sender = it }, label = { Text("From whom? (optional)") },
            placeholder = { Text("Mum") },
            supportingText = { Text("The name exactly as it appears on the notification. For a group chat, the group's name. Leave empty for anyone in the app.") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = request, onValueChange = { request = it }, label = { Text("What should it do?") },
            placeholder = { Text("Read me the new message") }, modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                chosen?.let { vm.addTrigger(it, sender, request) }
                sender = ""
                request = ""
            },
            enabled = chosen != null && usable,
        ) { Text("Add trigger") }
    }
}

/** Who you are to Kindly: what to call you, how to speak, and the people and things it should know. */
@Composable
private fun ProfileSettings(vm: MainViewModel, onAskForCalls: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val me = vm.profile
    var name by remember(me.name) { mutableStateOf(me.name) }
    var callMe by remember(me.callMe) { mutableStateOf(me.callMe) }

    SectionCard("You") {
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            value = callMe, onValueChange = { callMe = it }, label = { Text("What should Kindly call you?") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        SaveBar(
            dirty = name != me.name || callMe != me.callMe,
            saved = if (me.displayName.isBlank()) "Type your name above." else "Saved. Kindly will call you ${me.displayName}.",
            onSave = { vm.saveIdentity(name, callMe) },
        )
        SwitchRow(
            "Let Kindly call me by name",
            "Your first name is sent with each request.",
            me.useName,
            vm::updateUseName,
        )
    }

    SectionCard("How Kindly speaks to you") {
        Choices {
            Tone.entries.forEach { tone -> Choice(tone.label, me.tone == tone) { vm.updateTone(tone) } }
        }
        Text("Answers in", style = MaterialTheme.typography.bodyLarge)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ReplyLanguage.entries.chunked(2).forEach { pair ->
                Choices {
                    pair.forEach { language -> Choice(language.label, me.language == language) { vm.updateReplyLanguage(language) } }
                }
            }
        }
    }

    EntryList(
        vm, title = "People", kind = EntryKind.PERSON,
        intro = "Use the name exactly as saved in your contacts.",
        labelHint = "Who (wife, mum, boss)", valueHint = "Their name",
    )
    EntryList(
        vm, title = "Things to know", kind = EntryKind.THING,
        intro = "",
        labelHint = "What (home, work)", valueHint = "The detail",
    )

    SectionCard("How this is shared") {
        Note("Stored encrypted on this phone. Only the entries a request mentions are sent. Private entries are never sent.")
    }
}

@Composable
private fun EntryList(vm: MainViewModel, title: String, kind: EntryKind, intro: String, labelHint: String, valueHint: String) {
    val colors = MaterialTheme.colorScheme
    var label by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    val entries = vm.profile.entries.filter { it.kind == kind }

    SectionCard(title) {
        if (intro.isNotBlank()) Text(intro, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (entries.isEmpty()) Text("Nothing yet.", color = colors.onSurfaceVariant)
        entries.forEach { entry ->
            Column(Modifier.fillMaxWidth().glass(radius = 16.dp, lifted = true).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (entry.label != "note") Text(entry.label.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelLarge, color = Ember)
                        Text(entry.value, style = MaterialTheme.typography.bodyLarge, color = Chalk)
                    }
                    TextButton(onClick = { vm.removeProfileEntry(entry) }) { Text("Delete", color = colors.error) }
                }
                Choices {
                    Choice("Share when needed", !entry.private) { vm.setEntryPrivate(entry, false) }
                    Choice("Private", entry.private) { vm.setEntryPrivate(entry, true) }
                }
            }
        }
        OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text(labelHint) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text(valueHint) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(
            onClick = {
                vm.addProfileEntry(ProfileEntry(label.trim().lowercase().ifBlank { "note" }, value.trim(), kind))
                label = ""
                value = ""
            },
            enabled = value.isNotBlank(),
        ) { Text("Add") }
    }
}

@Composable
private fun PrivacySettings(vm: MainViewModel, onAskForCalls: () -> Unit) {
    val colors = MaterialTheme.colorScheme
        SectionCard("Protection") {
            Shield(
                ok = vm.dryRun,
                title = if (vm.dryRun) "Dry run is on" else "Acting for real",
                detail = if (vm.dryRun) "It only says what it would do." else "It taps and types in your allowed apps.",
            )
            Shield(
                ok = vm.protectSettings && vm.deviceSecure,
                title = when {
                    !vm.deviceSecure -> "No screen lock on this phone"
                    vm.protectSettings -> "Settings are locked"
                    else -> "Settings are not locked"
                },
                detail = when {
                    !vm.deviceSecure -> "Set a PIN or fingerprint so nobody else can widen what it may do."
                    vm.protectSettings -> "Giving it more room needs your fingerprint or PIN."
                    else -> "Anyone holding the unlocked phone can widen what it may do."
                },
            )
            Shield(
                true, "Private details are masked",
                "Hidden on this phone before anything is sent: card numbers, one-time codes and PINs, bank and ID numbers, passwords written in text, and keys or tokens. Password fields are never read.",
            )
            SwitchRow(
                "Hide phone numbers and emails too",
                "The model sees a placeholder instead. Some tasks may need more questions.",
                vm.strictPrivacy,
                vm::updateStrictPrivacy,
            )
            Shield(true, "Stops when the phone locks", "It never acts behind the lock screen.")
            Shield(true, "Hidden from screenshots", "This app does not appear in screenshots, recordings or the recent-apps view.")
        }
        SavedRoutesSection(vm)
        SectionCard("What leaves this phone") {
            Note("Sent to your model provider, only while a task runs: your request, the masked text of allowed apps, and the steps so far. Never sent: other apps, password fields, your contacts list, your keys, your voiceprint.")
        }
}

/** What Kindly has kept from tasks that worked: the shape of the request, never what was on screen. */
@Composable
private fun SavedRoutesSection(vm: MainViewModel) {
    val colors = MaterialTheme.colorScheme
    val routes by vm.savedRoutes.collectAsState()
    SectionCard("Saved routes") {
        SwitchRow(
            "Reuse steps that worked",
            "After a task works, Kindly keeps the steps, with your own words left blank. Once the same steps have worked twice, it does them again without asking the model. Every step is still checked, and anything that sends or pays still asks you. Kept on this phone only; no screen text is kept.",
            vm.savedRoutesOn,
            vm::updateSavedRoutes,
        )
        if (routes.isEmpty()) Text("Nothing saved yet.", color = colors.onSurfaceVariant)
        routes.forEach { route ->
            val app = vm.policies.firstOrNull { it.pkg == route.app }?.label ?: route.app
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(route.readable, style = MaterialTheme.typography.bodyLarge)
                    Text(app, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Text(
                        if (route.trusted) "Ready: replays from now on" else "Learning: seen once",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { vm.deleteRoute(route.key) }) { Text("Delete", color = colors.error) }
            }
        }
        if (routes.isNotEmpty()) TextButton(onClick = vm::clearRoutes) { Text("Delete all", color = colors.error) }
    }
}

/** One line of the protection overview: a green tick when the protection is in force, a warning when it is not. */
@Composable
private fun Shield(ok: Boolean, title: String, detail: String) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            if (ok) KindlyIcons.CheckCircle else KindlyIcons.Warning,
            contentDescription = if (ok) "On" else "Needs attention",
            tint = if (ok) colors.secondary else colors.tertiary,
            modifier = Modifier.padding(top = 2.dp, end = 12.dp).size(20.dp),
        )
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Note(detail)
        }
    }
}
