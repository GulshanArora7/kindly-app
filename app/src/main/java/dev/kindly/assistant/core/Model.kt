package dev.kindly.assistant.core

/*
 * The core package is plain Kotlin with no Android imports. Everything the assistant decides
 * happens here, so it can be unit tested on a laptop; Android only supplies the adapters in
 * the device, llm, data and ui packages.
 */

/**
 * What the assistant may do inside one app. An app with no policy is off limits:
 * its screen is never read and nothing is tapped or typed in it.
 */
data class AppPolicy(
    val pkg: String,
    val label: String,
    val canRead: Boolean = true,
    val canTap: Boolean = true,
    val canType: Boolean = false,
    /** true: sending, paying, deleting and similar are refused. false: they ask you first. */
    val blockSensitive: Boolean = false,
    /** true: every tap and every piece of typing asks you first, not only the sensitive ones. */
    val confirmEveryStep: Boolean = false,
    /** true: a picture of this app's screen is sent with each step, for apps that show little readable text. */
    val canSee: Boolean = false,
    /**
     * Blank: the assistant works this app through its screen. Otherwise the id of the direct
     * connection it uses instead (see [Catalog]), falling back to the screen for what that cannot do.
     */
    val connection: String = "",
    /** true: the owner marked this as a shopping app, so Kindly waits longer for the next request while it is in front (see [Shopping]). */
    val shopping: Boolean = false,
) {
    /** Whether this policy permits anything that [old] did not. Loosening is what needs your screen lock. */
    fun loosens(old: AppPolicy): Boolean =
        (canRead && !old.canRead) || (canTap && !old.canTap) || (canType && !old.canType) ||
            (!blockSensitive && old.blockSensitive) || (!confirmEveryStep && old.confirmEveryStep) ||
            (canSee && !old.canSee) || (connection.isNotBlank() && connection != old.connection)
}

enum class AppRisk { NORMAL, HIGH, BLOCKED }

/** Apps that are never open to the assistant, and apps that start with the strictest settings. */
object AppRules {
    const val OWN_PACKAGE = "dev.kindly.assistant"

    // Letting the assistant into these would let it widen its own permissions or install software.
    private val BLOCKED = setOf(
        OWN_PACKAGE,
        "com.android.systemui",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )
    private val HIGH = setOf("com.android.settings", "com.android.vending")
    private val HIGH_WORDS = listOf("bank", "wallet", "authenticator", "password", "pay", "upi", "broker", "trading")

    fun risk(pkg: String): AppRisk = when {
        pkg in BLOCKED -> AppRisk.BLOCKED
        pkg in HIGH || HIGH_WORDS.any { pkg.contains(it, ignoreCase = true) } -> AppRisk.HIGH
        else -> AppRisk.NORMAL
    }
}

/** One thing on screen the assistant can see or act on. Password values are never put in [text]. */
data class UiElement(
    val index: Int,
    val role: String,
    val text: String,
    val hint: String = "",
    /** The app's own internal name for this item, such as "send_button". Used by the safety gate, never sent to the model. */
    val id: String = "",
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val password: Boolean = false,
    val focused: Boolean = false,
    /** Where the item is on screen, each edge from 0 to 1000. All zero when unknown. */
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
) {
    val label: String get() = text.ifBlank { hint }

    fun render(): String {
        val flags = buildList {
            if (clickable) add("tap")
            if (longClickable) add("long-press")
            if (editable) add("edit")
            if (scrollable) add("scroll")
            if (checkable) add(if (checked) "checked" else "unchecked")
            if (password) add("password")
            if (focused) add("focused")
        }
        return buildString {
            append('[').append(index).append("] ").append(role)
            if (text.isNotBlank()) append(" \"").append(text).append('"')
            if (hint.isNotBlank()) append(" hint=\"").append(hint).append('"')
            if (flags.isNotEmpty()) append(" (").append(flags.joinToString(", ")).append(')')
        }
    }
}

/** What was on screen at one moment: the app in front and its elements. */
data class Screen(val pkg: String, val elements: List<UiElement>) {
    fun element(index: Int): UiElement? = elements.getOrNull(index)

    /** The smallest item covering a point given in 0 to 1000 across and down, or null if nothing is known there. */
    fun elementAt(x: Int, y: Int): UiElement? =
        elements.filter { it.right > it.left && it.bottom > it.top && x in it.left..it.right && y in it.top..it.bottom }
            .minByOrNull { (it.right - it.left).toLong() * (it.bottom - it.top) }

    fun render(): String =
        if (elements.isEmpty()) "(nothing readable on screen)" else elements.joinToString("\n") { it.render() }
}

/** An error whose message is written for the user and can be shown or spoken as is. */
open class UserFacingException(message: String) : Exception(message)

/** Finds an allowed app by package name or by the name the user or model used for it. */
fun resolveApp(name: String, policies: List<AppPolicy>): AppPolicy? {
    val wanted = name.trim()
    if (wanted.isEmpty()) return null
    return policies.firstOrNull { it.pkg == wanted }
        ?: policies.firstOrNull { it.label.equals(wanted, ignoreCase = true) }
        ?: policies.firstOrNull { it.label.contains(wanted, ignoreCase = true) }
}
