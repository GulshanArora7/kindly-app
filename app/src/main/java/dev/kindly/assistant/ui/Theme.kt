package dev.kindly.assistant.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Typography
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kindly.assistant.device.Look
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import dev.kindly.assistant.R
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The look: a deep navy room with violet light rising from below; frosted panels lit from within; one
// lime colour that means "chosen". Midnight and Light keep every shape and change only the colours.
// Every colour below follows the chosen look, so each screen is written once and works in all three.

/** The look on screen. Changing it repaints everything that reads the colours below. */
var Shown by mutableStateOf(Look.current)
    private set

fun show(look: Look) {
    Look.current = look
    Shown = look
}

/**
 * How large everything is drawn. Every size in the app is multiplied by this, so text, icons,
 * cards and spacing shrink or grow together and stay in proportion.
 */
enum class Scale(val title: String, val factor: Float) {
    // Regular is the phone's own size, the same as every other app on it. Drawing smaller than
    // that by default made text and icons tiny on phones whose display is already set small.
    COMPACT("Compact", 0.9f),
    REGULAR("Regular", 1.0f),
    LARGE("Large", 1.1f),
}

var Scaled by mutableStateOf(Scale.REGULAR)
    private set

fun rescale(value: Scale) {
    Scaled = value
}

/** What marks the chosen one of several, and what is written on it. */
val Chosen: Color get() = Color(Shown.select)
val OnChosen: Color get() = Color(Shown.onSelect)

/** The one accent colour. */
val Ember: Color get() = Color(Shown.accent)

/** Quieter text: captions and explanations. */
val Mist: Color get() = Color(Shown.mist)

/** The main text colour: chalk on a dark room, ink on a light one. */
val Chalk: Color get() = if (Shown.dark) Color.White else Color(0xFF15182E)

/** A faint wash for fills, hairlines and resting states: light on dark, dark on light. */
fun Veil(alpha: Float): Color = if (Shown.dark) Color.White.copy(alpha = alpha) else Color(0xFF15182E).copy(alpha = alpha * 0.85f)

/** Text sitting on a tint of the accent. */
val OnTint: Color get() = Color(Shown.onTint)

/** The symbol on the orb's bright core. */
val Ink: Color get() = Color(Shown.ink)

/** The sweep that runs through the orb, violet to pink. It marks what is yours and what is the main action. */
val Brand: Brush get() = Brush.linearGradient(listOf(Color(Shown.brandFrom), Color(Shown.brandTo)))

/** The same sweep for large words on a dark room: lightened, so it reads clearly. */
val BrandText: Brush
    get() = if (Shown.dark) {
        Brush.horizontalGradient(listOf(androidx.compose.ui.graphics.lerp(Color(Shown.brandFrom), Color.White, 0.62f), androidx.compose.ui.graphics.lerp(Color(Shown.brandTo), Color(Shown.sheen), 0.7f)))
    } else {
        Brush.horizontalGradient(listOf(Color(Shown.brandFrom), Color(Shown.brandTo)))
    }

/** The Material colours for a look, worked out from its own few colours so the three stay in step. */
private fun scheme(look: Look): androidx.compose.material3.ColorScheme {
    val room = Color(look.room[1])
    val sheen = Color(look.sheen)
    val mist = Color(look.mist)
    // A panel colour: the room with a little of the look's own light mixed in.
    fun lit(share: Float) = androidx.compose.ui.graphics.lerp(room, if (look.dark) sheen else Color(look.pool), share)
    return if (look.dark) {
        darkColorScheme(
            primary = Color(look.accent),
            onPrimary = Color(look.onSelect),
            primaryContainer = lit(0.22f),
            onPrimaryContainer = Color(look.onTint),
            secondary = androidx.compose.ui.graphics.lerp(Color.White, sheen, 0.4f),
            onSecondary = room,
            secondaryContainer = lit(0.16f),
            onSecondaryContainer = Color.White,
            tertiary = Color(0xFFFFB020),
            tertiaryContainer = Color(0xFF3A2E12),
            onTertiaryContainer = Color(0xFFFFE2A8),
            background = room,
            onBackground = Color(0xFFF4F6FF),
            surface = room,
            onSurface = Color(0xFFF4F6FF),
            surfaceVariant = lit(0.16f),
            onSurfaceVariant = mist,
            outline = androidx.compose.ui.graphics.lerp(room, mist, 0.7f),
            outlineVariant = lit(0.22f),
            error = Color(0xFFFF7A8A),
            surfaceContainerLowest = lit(0.03f),
            surfaceContainerLow = lit(0.06f),
            surfaceContainer = lit(0.09f),
            surfaceContainerHigh = lit(0.13f),
            surfaceContainerHighest = lit(0.18f),
        )
    } else {
        lightColorScheme(
            primary = Color(look.accent),
            onPrimary = Color.White,
            primaryContainer = lit(0.16f),
            onPrimaryContainer = Color(look.onTint),
            secondary = Color(0xFF262A45),
            onSecondary = Color.White,
            secondaryContainer = lit(0.10f),
            onSecondaryContainer = Color(0xFF15182E),
            tertiary = Color(0xFFB45309),
            tertiaryContainer = Color(0xFFFFEDD0),
            onTertiaryContainer = Color(0xFF5A3200),
            background = room,
            onBackground = Color(0xFF15182E),
            surface = room,
            onSurface = Color(0xFF15182E),
            surfaceVariant = lit(0.10f),
            onSurfaceVariant = mist,
            outline = androidx.compose.ui.graphics.lerp(room, mist, 0.6f),
            outlineVariant = lit(0.14f),
            error = Color(0xFFD92D20),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = androidx.compose.ui.graphics.lerp(Color.White, room, 0.4f),
            surfaceContainer = androidx.compose.ui.graphics.lerp(Color.White, room, 0.7f),
            surfaceContainerHigh = lit(0.05f),
            surfaceContainerHighest = lit(0.09f),
        )
    }
}

// Two typefaces. Unbounded, wide and calm, for the few lines that name a screen; Manrope for
// everything that is read, titles of cards and rows included, so lists stay dense and quiet.
@OptIn(ExperimentalTextApi::class)
private fun face(file: Int, weight: Int, drawn: Int = weight) = Font(file, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(drawn)))

// The display face is never drawn heavier than a shade over regular: at its width, bold shouts.
val Display = FontFamily(face(R.font.unbounded, 400), face(R.font.unbounded, 500, drawn = 430), face(R.font.unbounded, 600, drawn = 430), face(R.font.unbounded, 700, drawn = 430))
val Reading = FontFamily(face(R.font.manrope, 400), face(R.font.manrope, 500), face(R.font.manrope, 600), face(R.font.manrope, 700))

private val Type = Typography().let { base ->
    fun TextStyle.display(size: Int) = copy(fontFamily = Display, fontWeight = FontWeight(500), fontSize = size.sp, lineHeight = (size * 1.25).sp, letterSpacing = 0.sp)
    fun TextStyle.reading(weight: Int = 500) = copy(fontFamily = Reading, fontWeight = FontWeight(weight))
    Typography(
        displayLarge = base.displayLarge.display(34), displayMedium = base.displayMedium.display(30), displaySmall = base.displaySmall.display(26),
        headlineLarge = base.headlineLarge.display(24), headlineMedium = base.headlineMedium.display(22), headlineSmall = base.headlineSmall.display(20),
        // A tight scale: 17 / 15 / 14 for titles, 15 / 13 / 12 for reading, 13 / 12 / 11 for labels.
        titleLarge = base.titleLarge.reading(700).copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.1).sp),
        titleMedium = base.titleMedium.reading(700).copy(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        titleSmall = base.titleSmall.reading(700).copy(fontSize = 14.sp, lineHeight = 19.sp, letterSpacing = 0.sp),
        bodyLarge = base.bodyLarge.reading().copy(fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = 0.sp),
        bodyMedium = base.bodyMedium.reading().copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
        bodySmall = base.bodySmall.reading().copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
        labelLarge = base.labelLarge.reading(600).copy(fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp),
        labelMedium = base.labelMedium.reading(600).copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.1.sp),
        labelSmall = base.labelSmall.reading(600).copy(fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.1.sp),
    )
}

/** True when nothing should move: the phone's "remove animations" setting, or a still picture being taken in a test. */
val LocalStill = staticCompositionLocalOf { false }

/**
 * True on a tablet, an open foldable or a phone on its side: wide enough for two things side by
 * side. Screens read it and spread out; on a phone held upright it is false and nothing changes.
 */
val LocalWide = staticCompositionLocalOf { false }

/** From this width the navigation moves to the side and screens use two columns. */
const val WIDE_FROM_DP = 600

@Composable
fun KindlyTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val noMotion = remember {
        runCatching { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
    val phone = LocalDensity.current
    val drawn = remember(phone, Scaled) { Density(phone.density * Scaled.factor, phone.fontScale) }
    MaterialTheme(colorScheme = scheme(Shown), typography = Type) {
        // Screens sit on the backdrop, not on a Surface, so the default text colour is set here.
        CompositionLocalProvider(
            LocalDensity provides drawn,
            LocalContentColor provides Chalk,
            LocalStill provides (LocalStill.current || noMotion),
            LocalTextStyle provides Type.bodyLarge,
            content = content,
        )
    }
}

// ---- Motion ----

/** Tappable, and it shows it: the element dips under the finger with a small tick. */
fun Modifier.press(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.96f else 1f, spring(dampingRatio = 0.55f, stiffness = 600f), label = "press")
    val haptics = LocalHapticFeedback.current
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(source, indication = null, enabled = enabled) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
}

/** Content that arrives: it fades in while rising a little. [order] staggers neighbours so a screen assembles itself. */
@Composable
fun Rise(order: Int = 0, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (LocalStill.current) {
        Box(modifier) { content() }
        return
    }
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(order * 55L)
        shown.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 260f))
    }
    Box(
        modifier.graphicsLayer {
            alpha = shown.value.coerceIn(0f, 1f)
            translationY = (1f - shown.value) * 28.dp.toPx()
        },
    ) { content() }
}

// The surfaces, buttons and small parts every screen is built from are in Surfaces.kt.
