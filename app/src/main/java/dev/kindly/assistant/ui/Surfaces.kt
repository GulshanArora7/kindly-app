package dev.kindly.assistant.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import dev.kindly.assistant.device.Look

// ---- The building blocks every tab is made from ----

/**
 * The room everything sits in: one deep, even colour for most of the screen, and the look's own
 * light rising from the very bottom, like a lamp behind the glass. Nothing else: the calm of the
 * upper two thirds is what makes the panels read as glass.
 */
@Composable
fun Backdrop(modifier: Modifier = Modifier) {
    val look = Shown
    Canvas(modifier.fillMaxSize().background(Color(look.room[0]))) {
        val w = size.width
        val h = size.height
        // The room deepens to its lower colour over the bottom third only.
        drawRect(Brush.verticalGradient(listOf(Color(look.room[0]), Color(look.room[2])), startY = h * 0.50f, endY = h))
        fun light(color: Color, alpha: Float, x: Float, y: Float, reachX: Float, reachY: Float) {
            // An oval of light, wider than it is tall, so it lies along the bottom edge.
            scale(1f, reachY / reachX, Offset(w * x, h * y)) {
                val at = Offset(w * x, h * y)
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)), at, w * reachX), w * reachX, at)
            }
        }
        val strength = if (look.dark) 1f else 0.8f
        light(Color(look.glow[1]), 0.90f * strength, 0.50f, 1.05f, 1.10f, 0.52f)
        light(Color(look.glow[2]), 0.60f * strength, 0.92f, 1.04f, 0.75f, 0.38f)
        light(Color(look.glow[0]), 0.60f * strength, 0.05f, 1.03f, 0.80f, 0.42f)
    }
}

/**
 * A pane of glass. On a dark room it is an even, faint wash of the look's pale light with a
 * hairline edge: no shadow underneath and no shine along the top, so what lies behind tints it,
 * as the glow from below tints the lowest panes. The light look is a white pane with the
 * faintest shadow. [lifted] is for a pane on another pane; [tint] colours the one pane that
 * should stand out.
 */
fun Modifier.glass(radius: Dp = 22.dp, lifted: Boolean = false, tint: Color = Color.Unspecified, base: Color = Color.Unspecified): Modifier {
    val dark = Shown.dark
    val pill = radius >= 40.dp
    @Suppress("NAME_SHADOWING") val radius = if (pill) radius else radius * 0.86f
    val shape = RoundedCornerShape(radius)
    val hi = Color(Shown.sheen)
    val fill = when {
        dark && lifted -> listOf(hi.copy(alpha = 0.15f), hi.copy(alpha = 0.12f))
        dark -> listOf(hi.copy(alpha = 0.105f), hi.copy(alpha = 0.085f))
        lifted -> listOf(Color.White, Color.White)
        else -> listOf(Color.White.copy(alpha = 0.92f), Color.White.copy(alpha = 0.82f))
    }
    val edge = if (dark) listOf(hi.copy(alpha = if (lifted) 0.16f else 0.10f), hi.copy(alpha = 0.03f))
    else listOf(Color.White, Color(Shown.pool).copy(alpha = 0.10f))
    return this
        .drawBehind {
            // Only the light look casts a shadow, and a slight one.
            if (!dark) {
                val r = radius.toPx()
                for (i in 1..3) {
                    val grow = i * 3.dp.toPx()
                    drawRoundRect(
                        Color(Shown.pool).copy(alpha = 0.035f), topLeft = Offset(-grow / 2, grow * 0.6f),
                        size = Size(size.width + grow, size.height + grow / 2), cornerRadius = CornerRadius(r + grow),
                    )
                }
            }
        }
        .clip(shape)
        .then(if (base.isSpecified) Modifier.background(base) else Modifier)
        .background(Brush.verticalGradient(fill))
        // A breath of the look's colour across the pane, strongest low on the right.
        .drawBehind {
            val reach = maxOf(size.width, size.height)
            if (tint.isSpecified) {
                drawRect(Brush.radialGradient(listOf(tint.copy(alpha = 0.30f), tint.copy(alpha = 0f)), Offset(size.width * 0.10f, 0f), reach * 0.9f))
            } else if (dark) {
                drawRect(Brush.radialGradient(listOf(Color(Shown.bloom).copy(alpha = 0.10f), Color(Shown.bloom).copy(alpha = 0f)), Offset(size.width, size.height), reach * 0.8f))
            }
        }
        .border(1.dp, Brush.verticalGradient(edge), shape)
}

/**
 * The main action: a pill in the look's own colour with one soft streak of light across it and a
 * faint edge. It casts no shadow and has no glow under it. One per screen at most.
 */
@Composable
fun GlossButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    height: Dp = 52.dp,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(50)
    val from = Color(Shown.brandFrom)
    val to = Color(Shown.brandTo)
    Row(
        modifier
            .heightIn(min = height)
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(from, to)))
            .drawWithContent {
                drawContent()
                val w = size.width
                val h = size.height
                // The upper half is lit, the lower a little deeper.
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0f)), endY = h * 0.62f), size = Size(w, h * 0.62f))
                drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0f), Color.Black.copy(alpha = 0.08f)), startY = h * 0.55f, endY = h), Offset(0f, h * 0.55f), Size(w, h * 0.45f))
                // A slanted sweep of light, left of centre.
                val sweep = Path().apply {
                    moveTo(w * 0.10f, 0f); lineTo(w * 0.36f, 0f); lineTo(w * 0.22f, h); lineTo(-w * 0.04f, h); close()
                }
                drawPath(sweep, Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0f)), startX = w * 0.02f, endX = w * 0.34f))
            }
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.04f))), shape)
            .press(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.padding(end = 8.dp).size(18.dp))
        Text(text, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** The top of a tab: a small label with the orb's tick before it, one display line, and room for chips below. */
@Composable
fun Hero(
    eyebrow: String,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 14.dp, height = 3.dp).clip(RoundedCornerShape(50)).background(Brand))
            Text(eyebrow, style = MaterialTheme.typography.labelMedium, color = Mist, modifier = Modifier.padding(start = 8.dp))
        }
        Text(
            title, color = Chalk, fontFamily = Display, fontWeight = FontWeight.SemiBold,
            fontSize = if (compact) 20.sp else 24.sp, lineHeight = if (compact) 26.sp else 31.sp,
        )
        content()
    }
}

/** Set on the settings pages, where every card shows whether what is in it has been saved. */
val LocalShowSaved = compositionLocalOf { false }

@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, unsaved: Boolean = false, content: @Composable () -> Unit) {
    val notes = remember { Notes() }
    Rise(modifier = modifier) {
        Column(Modifier.fillMaxWidth().glass().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 3.dp, height = 15.dp).clip(RoundedCornerShape(50)).background(Brush.verticalGradient(listOf(Color(Shown.brandFrom), Color(Shown.brandTo)))))
                Text(title, style = MaterialTheme.typography.titleMedium, color = Chalk, modifier = Modifier.weight(1f).padding(start = 10.dp))
                if (notes.count > 0) AboutButton(notes)
                if (LocalShowSaved.current) SavedTag(unsaved)
            }
            CompositionLocalProvider(LocalNotes provides notes) { content() }
        }
    }
}

// ---- Explanations on request ----
// A screen is labels and controls. The sentences that explain them are still there, one tap
// away behind the card's "i", so the screen stays short and nobody has to read to use it.

/** The explanations inside one card: whether they are showing, and how many there are. */
class Notes {
    var open by mutableStateOf(false)
    var count by mutableIntStateOf(0)
}

val LocalNotes = compositionLocalOf<Notes?> { null }

/** A sentence of explanation. Inside a card it stays hidden until the card's "i" is tapped; anywhere else it is simply shown. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    val notes = LocalNotes.current
    if (notes == null) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = Mist, modifier = modifier)
        return
    }
    DisposableEffect(notes) {
        notes.count++
        onDispose { notes.count-- }
    }
    AnimatedVisibility(notes.open) { Text(text, style = MaterialTheme.typography.bodySmall, color = Mist, modifier = modifier) }
}

/** The "i" in a card's corner. It lights up while the explanations are showing. */
@Composable
fun AboutButton(notes: Notes) {
    Box(
        Modifier.size(48.dp).press { notes.open = !notes.open }.semantics { contentDescription = if (notes.open) "Hide explanations" else "Explain these settings" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(if (notes.open) Chosen else Veil(0.08f)).border(1.dp, Veil(0.14f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("i", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = if (notes.open) OnChosen else Mist)
        }
    }
}

/** The small tag in a settings card's corner: a tick and "Saved", or a warning dot and "Not saved". */
@Composable
fun SavedTag(unsaved: Boolean) {
    val warn = MaterialTheme.colorScheme.tertiary
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (unsaved) warn.copy(alpha = 0.18f) else Veil(0.07f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (unsaved) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(warn))
        } else {
            Icon(KindlyIcons.Check, contentDescription = null, tint = Color(0xFF4ADE80).let { if (Shown.dark) it else Color(0xFF15803D) }, modifier = Modifier.size(12.dp))
        }
        Text(
            if (unsaved) "Not saved" else "Saved",
            style = MaterialTheme.typography.labelMedium, color = if (unsaved) Chalk else Mist, modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/** A switch in the house style: the track lights up in the selection colour, and the knob carries a tick when on. */
/** [status] is a fact about now ("needs a speech engine") and is always shown; [detail] is an explanation and waits behind the card's i. */
@Composable
fun SwitchRow(title: String, detail: String, status: String, checked: Boolean, onChange: (Boolean) -> Unit) = SwitchRow(title, detail, checked, onChange, status)

@Composable
fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) = SwitchRow(title, detail, checked, onChange, "")

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit, status: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = Chalk)
            // A status is a fact about now ("needs a speech engine") and is always shown; a detail is an explanation and waits behind the card's i.
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall, color = Mist)
            if (detail.isNotBlank()) Note(detail)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            thumbContent = if (checked) {
                { Icon(KindlyIcons.Check, contentDescription = null, tint = OnChosen, modifier = Modifier.size(SwitchDefaults.IconSize)) }
            } else null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedIconColor = OnChosen,
                checkedTrackColor = Chosen,
                checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color(0xFF9A93AB),
                uncheckedTrackColor = Veil(0.07f),
                uncheckedBorderColor = Veil(0.16f),
            ),
        )
    }
}

/** The colours a monogram can wear, each a pair drawn from the orb's own range. */
private val Monograms = listOf(
    0xFF7C3AED to 0xFFD62F7A, 0xFF4F46E5 to 0xFF8B5CF6, 0xFFE0338A to 0xFFFF8A3D, 0xFF2563EB to 0xFF7C3AED,
    0xFF0E9F8E to 0xFF2563EB, 0xFFD97706 to 0xFFE0338A,
)

/**
 * The launcher icon of an installed app. When it cannot be loaded, a lit gradient tile with the
 * app's initial stands in, its colours picked from the name so each app keeps its own.
 */
@Composable
fun AppIcon(pkg: String, label: String, size: Dp) {
    val context = LocalContext.current
    val bitmap = remember(pkg) {
        runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(120, 120).asImageBitmap() }.getOrNull()
    }
    val corner = size * 0.28f
    if (bitmap != null) {
        Image(
            bitmap = bitmap, contentDescription = null,
            modifier = Modifier.size(size).drawBehind {
                drawRoundRect(Color.Black.copy(alpha = 0.18f), Offset(0f, size.toPx() * 0.06f), this.size, CornerRadius(corner.toPx()))
            }.clip(RoundedCornerShape(corner)).border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(corner)),
        )
    } else {
        val (a, b) = Monograms[(label.lowercase().hashCode() and 0x7FFFFFFF) % Monograms.size]
        Box(
            Modifier.size(size)
                .drawBehind { drawRoundRect(Color(b).copy(alpha = 0.30f), Offset(0f, size.toPx() * 0.08f), this.size, CornerRadius(corner.toPx())) }
                .clip(RoundedCornerShape(corner))
                .background(Brush.linearGradient(listOf(Color(a), Color(b))))
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0f)), endY = this.size.height * 0.6f))
                }
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.05f))), RoundedCornerShape(corner)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label.trim().take(1).uppercase(), color = Color.White, fontFamily = Display, fontWeight = FontWeight.Medium,
                fontSize = (size.value * 0.42f).sp, lineHeight = (size.value * 0.5f).sp,
            )
        }
    }
}

/** A round lit button for secondary actions. */
@Composable
fun GlassDot(size: Dp = 44.dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.size(size).glass(radius = size, lifted = true), contentAlignment = Alignment.Center) { content() }
}

/** A small status light, with a glow when it is on. */
@Composable
fun Lamp(on: Boolean) {
    val colour = if (on) Ember else Color(0xFF8A8A8F)
    Box(
        Modifier.size(8.dp)
            .drawBehind { if (on) drawCircle(Brush.radialGradient(listOf(colour.copy(alpha = 0.55f), colour.copy(alpha = 0f)), center, size.minDimension * 1.3f), size.minDimension * 1.3f) }
            .clip(CircleShape).background(colour),
    )
}
