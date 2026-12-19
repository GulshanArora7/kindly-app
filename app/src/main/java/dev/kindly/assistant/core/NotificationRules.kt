package dev.kindly.assistant.core

/**
 * One notification as Kindly sees it while it is being worked with. Kept in memory only: it is
 * never written to disk, and the handles below are rebuilt every time the owner asks to see them.
 */
data class Heard(
    /** The system's own key for it, used to reply to it or clear it. Never shown to the model. */
    val key: String,
    val pkg: String,
    /** The app's name as the owner knows it. */
    val app: String,
    /** The sender, or the chat's name. */
    val from: String,
    /** Everyone named in it, so "from Sam" also finds a group chat where Sam wrote last. */
    val people: List<String>,
    /** The messages, oldest first. A chat with several new messages has several lines. */
    val lines: List<String>,
    /** When it arrived, in milliseconds since 1970. */
    val at: Long,
    /** Whether it carries its own inline reply box. */
    val canReply: Boolean,
)

/**
 * What may be done with a notification. Notifications are other apps' words arriving unasked, so
 * these rules are as strict as the ones for an app's screen, and they are plain functions so the
 * phone and the tests use the same ones.
 */
object NotificationRules {
    /**
     * A notification may be read only if its app is allowed and may be read, and is an ordinary
     * app. Banking, wallet, authenticator, payment and system apps are never read, even if the
     * owner allowed them: one-time codes arrive this way, and masking is only the second defence.
     */
    fun mayRead(pkg: String, policies: List<AppPolicy>): Boolean =
        AppRules.risk(pkg) == AppRisk.NORMAL && SafetyGate.policyFor(pkg, policies)?.canRead == true

    /**
     * Whether a notification is worth keeping at all: not Kindly's own, not from a protected or
     * high-risk app, not one that is only there while something runs (music, a download), not
     * a group's summary line (its children say it better), and with something written in it.
     */
    fun worthKeeping(pkg: String, ongoing: Boolean, groupSummary: Boolean, hasText: Boolean): Boolean =
        AppRules.risk(pkg) == AppRisk.NORMAL && !ongoing && !groupSummary && hasText

    /** Whether a reply to a notification from [pkg] may go ahead at all. It still always asks. */
    fun replyVerdict(pkg: String, policies: List<AppPolicy>): Verdict {
        val policy = SafetyGate.policyFor(pkg, policies)
        return when {
            !mayRead(pkg, policies) || policy == null -> Verdict.Deny("that notification's app is not one Kindly may read")
            policy.blockSensitive -> Verdict.Deny("sending, paying and deleting are blocked for ${policy.label}")
            !policy.canType -> Verdict.Deny("typing is turned off for ${policy.label}", "Set ${policy.label} to Full help in the Apps tab to allow replies")
            else -> Verdict.Allow
        }
    }

    /** Clearing notifications asks when any of their apps is set to ask before every step. */
    fun dismissAsks(pkgs: Collection<String>, policies: List<AppPolicy>): Boolean =
        pkgs.any { SafetyGate.policyFor(it, policies)?.confirmEveryStep == true }
}

/** Choosing, numbering and wording the notifications shown to the planner. */
object NotificationList {
    const val MAX = 20
    private const val MAX_LINES = 5
    private const val MAX_LINE = 200

    /** What a listing was built from: the text for the planner, and which handle means which notification. */
    class Listing(val text: String, val handles: Map<String, String>)

    /** Newest first, only what may be read, narrowed by app and by person when asked. */
    fun select(all: List<Heard>, policies: List<AppPolicy>, app: String?, from: String?): List<Heard> {
        val wantedApp = app?.let(Names::plain).orEmpty()
        val wantedFrom = from?.let(Names::plain).orEmpty()
        return all.asSequence()
            .filter { NotificationRules.mayRead(it.pkg, policies) }
            .filter { wantedApp.isEmpty() || Names.plain(it.app).contains(wantedApp) || Names.plain(it.pkg).contains(wantedApp) }
            .filter { wantedFrom.isEmpty() || it.people.any { person -> Names.plain(person).contains(wantedFrom) } }
            .sortedByDescending { it.at }
            .take(MAX)
            .toList()
    }

    fun list(all: List<Heard>, policies: List<AppPolicy>, app: String?, from: String?, now: Long): Listing {
        val chosen = select(all, policies, app, from)
        if (chosen.isEmpty()) return Listing("ok, there are no notifications to show", emptyMap())
        val handles = chosen.mapIndexed { i, it -> "n${i + 1}" to it.key }.toMap()
        val text = buildString {
            append("ok, ${chosen.size} notification${if (chosen.size == 1) "" else "s"}, newest first:")
            chosen.forEachIndexed { i, it ->
                append("\nn${i + 1} | ${it.app} | ${it.from} | ${ago(now - it.at)} | ")
                append(it.lines.takeLast(MAX_LINES).joinToString(" / ") { line -> line.take(MAX_LINE) })
                if (it.canReply) append(" | can reply")
            }
        }
        return Listing(text, handles)
    }

    fun ago(millis: Long): String {
        val minutes = millis / 60_000
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 60 * 24 -> "${minutes / 60} hour${if (minutes / 60 == 1L) "" else "s"} ago"
            else -> "${minutes / (60 * 24)} day${if (minutes / (60 * 24) == 1L) "" else "s"} ago"
        }
    }

    /** The handle [which] names ("n3", "N3" or "3"), or null if there is no such handle in this listing. */
    fun resolve(which: String?, handles: Map<String, String>): String? {
        val wanted = which?.trim()?.lowercase().orEmpty().let { if (it.all(Char::isDigit) && it.isNotEmpty()) "n$it" else it }
        return handles[wanted]
    }
}
