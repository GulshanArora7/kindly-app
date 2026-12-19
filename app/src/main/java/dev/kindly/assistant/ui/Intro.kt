package dev.kindly.assistant.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.material.icons.filled.Star
import dev.kindly.assistant.device.BubbleMode
import dev.kindly.assistant.device.OrbPainter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private class IntroPage(val icon: ImageVector?, val eyebrow: String, val title: String, val body: String)

private val Pages = listOf(
    IntroPage(
        icon = null,
        eyebrow = "Welcome to Kindly",
        title = "Say it.\nIt gets done.",
        body = "Kindly works your phone for you. Say \"Kindly\" or tap the orb, ask out loud, and it opens the app, taps, scrolls and types.",
    ),
    IntroPage(
        icon = KindlyIcons.Lock,
        eyebrow = "Your rules",
        title = "Only where\nyou allow.",
        body = "It can see and touch only the apps you add, and only as much as you choose for each one. Everything else stays private.",
    ),
    IntroPage(
        icon = KindlyIcons.CheckCircle,
        eyebrow = "You stay in charge",
        title = "It asks before\nanything big.",
        body = "Sending, paying, deleting and calling wait for your OK. It starts in dry run, where it only tells you what it would do.",
    ),
    IntroPage(
        icon = KindlyIcons.Spark,
        eyebrow = "Quick where it can be",
        title = "Shortcuts for\neveryday things.",
        body = "For your calendar, clock, maps, music, messages and more, Kindly can skip the tapping: an event added, an alarm set, a chat opened with the message written. You switch this on app by app.",
    ),
    IntroPage(
        icon = KindlyIcons.Lock,
        eyebrow = "Private by design",
        title = "What it hides\nbefore sending.",
        body = "Card numbers, codes, bank and ID numbers, passwords and keys are masked on your phone before anything goes to the AI model. Giving Kindly more room always needs your fingerprint or PIN.",
    ),
    IntroPage(
        icon = KindlyIcons.Person,
        eyebrow = "Make it yours",
        title = "What should\nI call you?",
        body = "Kindly greets you by name and learns who you mean by \"my wife\" or \"home\". This stays on your phone, and only what a request needs is ever shared.",
    ),
)

/** The welcome pages shown once, before the app itself: what Kindly is, and why it is safe to switch on. */
@Composable
fun Intro(onDone: (String) -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    val page = Pages[index]
    val last = index == Pages.lastIndex

    Box(Modifier.fillMaxSize()) {
        Backdrop()
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Kindly", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Chalk, modifier = Modifier.weight(1f))
                if (!last) TextButton(onClick = { onDone("") }) { Text("Skip", color = Mist) }
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Emblem(page.icon) }

            Text(page.eyebrow, style = MaterialTheme.typography.labelLarge, color = Ember, fontWeight = FontWeight.SemiBold)
            Text(
                page.title,
                color = Chalk,
                fontSize = 44.sp,
                lineHeight = 48.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-1).sp,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(page.body, style = MaterialTheme.typography.bodyLarge, color = Mist, modifier = Modifier.padding(top = 14.dp))
            if (last) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Your name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                )
            }

            Row(Modifier.padding(top = 28.dp, bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pages.indices.forEach { i ->
                    Box(
                        Modifier
                            .height(6.dp)
                            .width(if (i == index) 26.dp else 6.dp)
                            .clip(CircleShape)
                            .background(if (i == index) Ember else Veil(0.22f))
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brand)
                    .clickable { if (last) onDone(name) else index++ }
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (last) "Get started" else "Continue",
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                listOf(0.35f, 0.65f, 1f).forEach { alpha ->
                    Icon(
                        KindlyIcons.ChevronRight,
                        contentDescription = null,
                        tint = androidx.compose.ui.graphics.Color.White.copy(alpha = alpha),
                        modifier = Modifier.width(13.dp).size(22.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** The orb itself on the first page; on the others, the page's symbol on the orb's warm sweep. */
@Composable
private fun Emblem(icon: ImageVector?) {
    Box(Modifier.size(220.dp).clip(CircleShape).background(Veil(0.05f)), contentAlignment = Alignment.Center) {
        Box(Modifier.size(168.dp).clip(CircleShape).background(Veil(0.07f)), contentAlignment = Alignment.Center) {
            if (icon == null) {
                val painter = remember { OrbPainter() }
                val look = Shown
                Canvas(Modifier.size(160.dp)) {
                    look.hashCode() // redraw when the look changes
                    drawIntoCanvas { painter.draw(it.nativeCanvas, center.x, center.y, size.minDimension / 2, BubbleMode.MESSAGE, 0.18f, 0f, density) }
                }
            } else {
                Box(Modifier.size(116.dp).clip(CircleShape).background(Brand), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                }
            }
        }
    }
}
