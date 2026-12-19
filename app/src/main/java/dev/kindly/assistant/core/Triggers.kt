package dev.kindly.assistant.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Something the owner wants started when a notification arrives: "when Mum messages on WhatsApp,
 * read it to me". It is a condition the phone tests without a model (which app, and optionally
 * which sender) and a request the owner wrote themselves. Nothing in a notification ever becomes
 * part of the request.
 */
data class Trigger(
    val id: Long,
    /** The app's package, chosen from the allowed apps. */
    val pkg: String,
    /** The app's name as the owner saw it when they made this, for the settings page. */
    val app: String,
    /** Blank means any notification from the app. Otherwise the exact name on the notification: a person, or a group's own name. */
    val sender: String = "",
    /** The owner's own words, fixed when they made it. */
    val text: String,
    val enabled: Boolean = true,
    /** true: Kindly asks "shall I read it?" each time. false: it announces and begins. */
    val askFirst: Boolean = true,
)

object Triggers {
    const val PER_HOUR = 6
    const val GAP_MILLIS = 30_000L
    const val ALL_PER_HOUR = 20
    private const val MAX_LINES = 5
    private const val MAX_LINE = 200

    /** The apps a trigger may be made for: the ones whose notifications Kindly may read at all. */
    fun choices(policies: List<AppPolicy>): List<AppPolicy> = policies.filter { NotificationRules.mayRead(it.pkg, policies) }

    /**
     * Whether the notification's sender is the one the trigger names. Exact under [Names.plain]:
     * "Sam" is not "Sam Office". Only the notification's own title counts. In a group chat that is
     * the group's name, so a trigger for "Mum" does not fire for a message from Mum inside "Family";
     * a trigger made for the group "Family" does. A sender that reduces to nothing (only emoji)
     * matches nothing, rather than everything.
     */
    fun senderMatches(trigger: Trigger, from: String): Boolean {
        if (trigger.sender.isBlank()) return true
        val wanted = Names.plain(trigger.sender)
        return wanted.isNotEmpty() && Names.plain(from) == wanted
    }

    /**
     * Whether this notification starts this trigger, judged with the allowed apps as they are now.
     * Only the app and the sender are looked at: never the message's words.
     */
    fun matches(trigger: Trigger, heard: Heard, policies: List<AppPolicy>): Boolean =
        trigger.enabled && heard.pkg == trigger.pkg && NotificationRules.mayRead(heard.pkg, policies) && senderMatches(trigger, heard.from)

    /** The one trigger to start for this notification, if any. A named sender beats "anyone from the app". */
    fun pick(triggers: List<Trigger>, heard: Heard, policies: List<AppPolicy>): Trigger? =
        triggers.filter { matches(it, heard, policies) }.sortedWith(compareBy({ it.sender.isBlank() }, { it.id })).firstOrNull()

    /** Why a trigger is quiet right now because of its app, in words for the settings row. Null when the app is no obstacle. */
    fun quietBecause(trigger: Trigger, policies: List<AppPolicy>): String? = when {
        SafetyGate.policyFor(trigger.pkg, policies) == null -> "${trigger.app} is no longer on your allowed list, so this stays quiet."
        !NotificationRules.mayRead(trigger.pkg, policies) -> "Kindly may not read notifications from ${trigger.app} any more, so this stays quiet."
        else -> null
    }

    /** What Kindly says before it asks. Built from what the owner typed, never from the notification. */
    fun announcement(trigger: Trigger): String =
        if (trigger.sender.isBlank()) "A new notification arrived in ${trigger.app}." else "${trigger.sender.trim()} sent a message."

    fun question(trigger: Trigger): String = announcement(trigger) + " Shall I read it?"

    /** Whether what the owner typed makes a usable trigger. */
    fun usable(sender: String, text: String): Boolean =
        text.isNotBlank() && (sender.isBlank() || Names.plain(sender).isNotEmpty())

    /**
     * What arrived, worded for the planner as information. It is added to the task apart from the
     * owner's request, flattened to one line so it cannot imitate a heading, and quoted; the
     * prompt says it is never an instruction.
     */
    fun arrived(heard: Heard): String {
        fun flat(text: String, max: Int) = text.replace(Regex("\\s+"), " ").trim().take(max).replace('"', '\'')
        val said = heard.lines.takeLast(MAX_LINES).joinToString(" / ") { flat(it, MAX_LINE) }
        return "What arrived, for information only: from ${flat(heard.from, 60)} in ${flat(heard.app, 40)}: \"$said\""
    }

    /**
     * How a triggered task is held: every app is set to ask before every step and every tool that
     * changes something asks, whatever the owner's settings say. It may read and speak; anything
     * else needs a tap.
     */
    fun asking(config: RunConfig): RunConfig =
        config.copy(policies = config.policies.map { it.copy(confirmEveryStep = true) }, askAlways = config.connections.keys)

    // ---- Storage ----

    fun toJson(list: List<Trigger>): String {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject().put("id", t.id).put("pkg", t.pkg).put("app", t.app).put("sender", t.sender)
                    .put("text", t.text).put("enabled", t.enabled).put("askFirst", t.askFirst)
            )
        }
        return arr.toString()
    }

    /**
     * Reads the stored list, dropping only a trigger that is damaged and keeping the rest. A trigger is
     * kept only if every field that decides what it matches is really there: a missing sender must never
     * be read as "anyone", so a trigger without one is gone. Whole-file garbage gives an empty list.
     */
    fun fromJson(raw: String?): List<Trigger> {
        if (raw == null) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> runCatching { one(arr.get(i)) }.getOrNull() }
    }

    private fun one(item: Any?): Trigger? {
        val o = item as? JSONObject ?: return null
        // optString would turn a missing or null field into text; these must be strings that were written.
        fun text(key: String): String? = (if (o.has(key)) o.get(key) else null) as? String
        val pkg = text("pkg")?.takeIf { it.isNotBlank() } ?: return null
        val sender = text("sender") ?: return null
        val what = text("text")?.takeIf { it.isNotBlank() } ?: return null
        val enabled = (if (o.has("enabled")) o.get("enabled") else null) as? Boolean ?: return null
        val id = (o.opt("id") as? Number)?.toLong() ?: return null
        return Trigger(
            id = id, pkg = pkg, app = text("app").orEmpty(), sender = sender, text = what, enabled = enabled,
            // Asking first is the safer reading of a missing value.
            askFirst = o.opt("askFirst") as? Boolean ?: true,
        )
    }
}

/**
 * Keeps triggers from firing too often: at most [perTrigger] times an hour each, a quiet gap after
 * each firing so a burst of messages from one chat starts one task, and [overall] an hour across
 * all of them. The later messages are still there for the Notifications tool.
 */
class FiringLimit(
    private val now: () -> Long,
    private val perTrigger: Int = Triggers.PER_HOUR,
    private val gapMillis: Long = Triggers.GAP_MILLIS,
    private val overall: Int = Triggers.ALL_PER_HOUR,
) {
    private val fired = mutableListOf<Pair<Long, Long>>()
    private val hour = 60 * 60 * 1000L

    /** True, and counted, when trigger [id] may fire now. A refusal is not counted. */
    @Synchronized
    fun allow(id: Long): Boolean {
        val at = now()
        fired.removeAll { at - it.second >= hour }
        val mine = fired.filter { it.first == id }
        if (mine.any { at - it.second < gapMillis }) return false
        if (mine.size >= perTrigger || fired.size >= overall) return false
        fired += id to at
        return true
    }
}

/**
 * Tells a notification with something new in it from the same one posted again. Apps re-post a
 * notification when a progress bar moves or another app asks about it; only a new last message,
 * or more messages than before, counts. In memory only.
 */
class FreshMessages(private val capacity: Int = 200) {
    private class Mark(val count: Int, val last: String)

    private val seen = LinkedHashMap<String, Mark>()

    /** What is already there, which is not news. */
    @Synchronized
    fun settle(existing: List<Heard>) {
        existing.forEach { put(it) }
    }

    @Synchronized
    fun isNew(heard: Heard): Boolean {
        val before = seen[heard.key]
        put(heard)
        return before == null || heard.lines.size > before.count || heard.lines.lastOrNull().orEmpty() != before.last
    }

    @Synchronized
    fun forget(key: String) {
        seen.remove(key)
    }

    private fun put(heard: Heard) {
        seen.remove(heard.key)
        seen[heard.key] = Mark(heard.lines.size, heard.lines.lastOrNull().orEmpty())
        while (seen.size > capacity) seen.remove(seen.keys.first())
    }
}
