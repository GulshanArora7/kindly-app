package dev.kindly.assistant.core

/**
 * Shortcuts into an allowed app. Kindly can always work an allowed app through its screen, as
 * its owner would. Where the phone offers a quicker, exact route for that kind of app, a
 * connection adds it: an event added without opening the calendar, a chat opened with the
 * message already written. The screen is still used for everything the shortcut cannot do.
 *
 * A connection is never a separate permission. It belongs to an app the owner has allowed and
 * switched shortcuts on for, and it goes exactly as far as that app's own level allows.
 */
enum class Reach { OFF, LOOK, ACT }

/** Works out, from the owner's allowed apps, how far each connection may go. */
object Reaches {
    /** An app that may only be looked at gives a connection that only reads; "never allow" changes does the same. */
    fun of(policy: AppPolicy): Reach = when {
        policy.connection.isBlank() || !policy.canRead -> Reach.OFF
        policy.canTap && !policy.blockSensitive -> Reach.ACT
        else -> Reach.LOOK
    }

    /**
     * [tools] are the phone tools the owner switched on in Settings. A tool belongs to no app, so
     * no app's setting can switch it on, and an entry that is not a tool is ignored.
     */
    fun from(policies: List<AppPolicy>, tools: Map<String, Reach> = emptyMap()): Map<String, Reach> =
        policies.filter { it.connection.isNotBlank() && Catalog.find(it.connection)?.standalone != true }
            .groupBy { it.connection }.mapValues { (_, apps) -> apps.maxOf { of(it).ordinal }.let { Reach.entries[it] } } +
            tools.filter { (id, reach) -> reach != Reach.OFF && Catalog.TOOLS.any { it.id == id } }

    /** Connections whose app is set to ask before every step: there, every change asks, even a small one. */
    fun askAlways(policies: List<AppPolicy>): Set<String> =
        policies.filter { it.connection.isNotBlank() && it.confirmEveryStep }.map { it.connection }.toSet()
}

/**
 * One thing a connection can do. [changes] is true when it alters something; [asks] when the
 * owner is asked first every time.
 */
data class ConnectionAction(
    val name: String,
    val does: String,
    val args: String,
    val changes: Boolean,
    val asks: Boolean = changes,
    /** What it is called on the owner's screen. */
    val label: String = does.replaceFirstChar { it.uppercase() },
    /** True when it brings the app to the front, so the screen has to be looked at again afterwards. */
    val opens: Boolean = false,
    /**
     * True when its arguments leave the phone or reach another person: a web address, a search, a
     * reply. If anything has been read during the task, the owner sees those words first.
     */
    val sendsOut: Boolean = false,
    /** Set when the words that leave are a web search or a web address, which the loop judges by where they came from ([WebRule]). */
    val carries: Carries = Carries.OTHER,
    /**
     * True when the loop asks the phone what this call would touch before it decides whether to
     * ask: the notification to reply to, the reminder to delete. The question then shows what the
     * phone's own storage says, never the model's description of it, and a target that does not
     * exist is reported back to the planner without troubling the owner.
     */
    val describes: Boolean = false,
)

/** What an outgoing argument is, for an action that goes to the web. */
enum class Carries { OTHER, WEB_QUERY, WEB_ADDRESS }

data class Connection(
    val id: String,
    val label: String,
    val what: String,
    val actions: List<ConnectionAction>,
    /**
     * True for a phone tool: something Kindly can do that belongs to no single app, such as
     * reading notifications or keeping reminders. The owner switches it on in Settings, not on an app's card.
     */
    val standalone: Boolean = false,
) {
    fun action(name: String): ConnectionAction? = actions.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** True when it has nothing to read, so "look only" would be the same as off. */
    val onlyActs: Boolean get() = actions.all { it.changes }

}

/** The connections Kindly knows. Adding one here and in the phone adapter is all a new one needs. */
object Catalog {
    val CALENDAR = Connection(
        "calendar", "Calendar", "Read your events and add new ones, without opening the calendar app.",
        listOf(
            ConnectionAction("list_events", "list the events from a day onwards", "\"from\": \"2026-01-31\" (optional, today if left out), \"days\": \"1\" (optional, up to 14)", changes = false, label = "See your events"),
            ConnectionAction("create_event", "add an event", "\"title\", \"start\": \"2026-01-31T15:00\", \"end\" (optional, one hour if left out), \"location\" (optional)", changes = true, label = "Add events"),
        ),
    )
    val CLOCK = Connection(
        "clock", "Clock", "Set alarms and timers in your phone's clock app.",
        listOf(
            ConnectionAction("set_alarm", "set an alarm", "\"time\": \"07:30\" (24-hour), \"label\" (optional)", changes = true, asks = false, label = "Set alarms"),
            ConnectionAction("set_timer", "start a timer", "\"minutes\": \"10\", \"label\" (optional)", changes = true, asks = false, label = "Start timers"),
        ),
    )
    // The ones below hand the app a finished job: the place to go, the message already written.
    // Anything that then needs pressing, such as Send, is still done on the screen and still asks.
    val MAPS = Connection(
        "maps", "Maps", "Start a route or look a place up, without typing into the map.",
        listOf(
            ConnectionAction("navigate", "start directions to a place", "\"to\": \"an address or a place name\"", changes = true, asks = false, label = "Start directions", opens = true),
            ConnectionAction("find", "show a place or a kind of place on the map", "\"what\": \"a place, or something like: petrol station near me\"", changes = true, asks = false, label = "Find places", opens = true),
        ),
    )
    val MUSIC = Connection(
        "music", "Music", "Play something by name, and pause, resume or skip, without opening the player.",
        listOf(
            ConnectionAction("play", "play music by name", "\"what\": \"a song, artist, album or mood\"", changes = true, asks = false, label = "Play by name"),
            ConnectionAction("pause", "pause what is playing", "none", changes = true, asks = false, label = "Pause"),
            ConnectionAction("resume", "carry on playing", "none", changes = true, asks = false, label = "Resume"),
            ConnectionAction("next", "skip to the next track", "none", changes = true, asks = false, label = "Next track"),
            ConnectionAction("previous", "go back a track", "none", changes = true, asks = false, label = "Previous track"),
        ),
    )
    val CONTACTS = Connection(
        "contacts", "Contacts", "Look up someone's number in your contacts.",
        listOf(
            ConnectionAction("find", "look up a contact's number", "\"name\": \"who to look for\"", changes = false, label = "Look up numbers"),
        ),
    )
    val WEB = Connection(
        "web", "Browser", "Open a web page or search the web in one step.",
        listOf(
            // A web address can carry anything in it, so the owner always sees it first.
            ConnectionAction("open", "open a web page", "\"url\": \"https://…\"", changes = true, asks = true, label = "Open pages", opens = true),
            ConnectionAction("search", "search the web", "\"query\"", changes = true, asks = false, label = "Search the web", opens = true),
        ),
    )
    val EMAIL = Connection(
        "email", "Email", "Open a new email already filled in. You still see it, and sending still asks.",
        listOf(
            ConnectionAction("compose", "open a new email already written, ready to send", "\"to\": \"an email address\" (optional), \"subject\", \"body\"", changes = true, asks = false, label = "Write an email", opens = true),
        ),
    )
    val MESSAGES = Connection(
        "messages", "Messages", "Open a text message already written to the right person. Sending still asks.",
        listOf(
            ConnectionAction("compose", "open a text message already written, ready to send", "\"to\": \"a contact's name or a number\", \"text\"", changes = true, asks = false, label = "Write a text", opens = true),
        ),
    )
    val WHATSAPP = Connection(
        "whatsapp", "WhatsApp", "Jump straight to someone's chat with the message already written. Sending still asks.",
        listOf(
            ConnectionAction("chat", "open someone's chat, with a message already written if one is given", "\"to\": \"a contact's name or a number\", \"text\" (optional)", changes = true, asks = false, label = "Open a chat", opens = true),
        ),
    )
    val YOUTUBE = Connection(
        "youtube", "YouTube", "Show YouTube's results for a search, or open a YouTube link, without typing. Playing a video is then one tap on the screen.",
        listOf(
            ConnectionAction("search", "show YouTube's results for a search", "\"query\": \"what to look for\"", changes = true, asks = false, label = "Search YouTube", opens = true),
            // Only an address on YouTube's own names is taken; anything else is refused by the phone.
            ConnectionAction("open", "open a YouTube link the owner gave", "\"url\": \"https://www.youtube.com/watch?v=…\" or \"https://youtu.be/…\"", changes = true, asks = false, label = "Open YouTube links", opens = true),
        ),
    )
    val SEARCH = Connection(
        "search", "Search in the app", "Jump straight to this app's search results, without tapping the search box and typing.",
        listOf(
            ConnectionAction("find", "search inside the app", "\"query\": \"what to look for\"", changes = true, asks = false, label = "Search inside the app", opens = true),
        ),
    )
    /** A phone tool: it reads what the notifications say and can answer or clear them. Off until the owner switches it on. */
    val NOTIFICATIONS = Connection(
        "notifications", "Notifications", "See what you missed, answer a message from its notification, and clear them. Only from apps you allowed, and never from banking or payment apps.",
        listOf(
            ConnectionAction("list", "list recent notifications, newest first, each with a handle such as n1", "\"app\": \"an app's name\" (optional), \"from\": \"a person\" (optional)", changes = false, label = "See notifications"),
            // The reply goes to another person, so the owner always sees who, where and the full words first.
            ConnectionAction("reply", "reply to a notification", "\"to\": \"the handle from list\", \"text\": \"the reply\"", changes = true, asks = true, label = "Reply to messages", sendsOut = true, describes = true),
            ConnectionAction("dismiss", "clear a notification, or all of those listed", "\"which\": \"a handle from list, or all\"", changes = true, asks = false, label = "Clear notifications", describes = true),
        ),
        standalone = true,
    )
    val REMINDERS = Connection(
        "reminders", "Reminders and notes", "Keep reminders and notes inside Kindly, on this phone only. A reminder shows a notification when it is due.",
        listOf(
            // These only write inside Kindly, and are what the owner just asked for, so they do not ask. Deleting always does.
            ConnectionAction("add_reminder", "add a reminder", "\"text\": \"what to be reminded of\", \"at\": \"2026-01-31T18:00\"", changes = true, asks = false, label = "Add reminders"),
            ConnectionAction("list_reminders", "list the reminders, soonest first, with the overdue and done ones marked", "none", changes = false, label = "See your reminders"),
            ConnectionAction("done", "mark a reminder as done", "\"which\": \"the reminder's number from the list\"", changes = true, asks = false, label = "Mark reminders done"),
            ConnectionAction("add_note", "keep a note", "\"text\": \"what to note\"", changes = true, asks = false, label = "Add notes"),
            ConnectionAction("find_notes", "find notes", "\"about\": \"words to look for\" (optional, the recent notes if left out)", changes = false, label = "See your notes"),
            ConnectionAction("delete", "delete a reminder or a note", "\"kind\": \"reminder or note\", \"which\": \"its number from the list\"", changes = true, asks = true, label = "Delete reminders and notes", describes = true),
        ),
        standalone = true,
    )
    val ANSWERS = Connection(
        "answers", "Web answers", "Look something up on the web and read a page, without opening the browser.",
        listOf(
            // Both go out to the web, so the loop applies the rule for outgoing addresses to them. They only read.
            ConnectionAction("search", "search the web and get the first results", "\"query\"", changes = false, label = "Search the web", sendsOut = true, carries = Carries.WEB_QUERY),
            ConnectionAction("read", "read a web page", "\"url\": \"https://…\", \"from\": \"optional character offset for a long page\"", changes = false, label = "Read pages", sendsOut = true, carries = Carries.WEB_ADDRESS),
        ),
        standalone = true,
    )
    val ALL = listOf(CALENDAR, CLOCK, MAPS, MUSIC, CONTACTS, WEB, EMAIL, MESSAGES, WHATSAPP, YOUTUBE, SEARCH, NOTIFICATIONS, REMINDERS, ANSWERS)

    private const val BROWSER_SEARCH = "show search results in the browser app, only when the owner asks for the browser or to see the results; " +
        "to find something out, use answers search instead"

    /** The phone tools: switched on in Settings, each at its own level, and tied to no app. */
    val TOOLS: List<Connection> get() = ALL.filter { it.standalone }

    fun find(id: String): Connection? = ALL.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) || it.label.equals(id.trim(), ignoreCase = true) }

    /** What the planner is told: only the connections that are on, and only what each may do. */
    fun describe(reach: Map<String, Reach>): List<String> = ALL.mapNotNull { connection ->
        val level = reach[connection.id] ?: Reach.OFF
        // With Web answers on there are two ways to search the web. Offered both in the same words,
        // the planner picks either, and the browser one opens an app when only an answer was wanted.
        // So the browser's search says when it is the right one: the owner asked for the browser.
        val answersOn = (reach[ANSWERS.id] ?: Reach.OFF) != Reach.OFF
        val usable = connection.actions.filter { level == Reach.ACT || (level == Reach.LOOK && !it.changes) }
        if (usable.isEmpty()) null
        else "${connection.id}: " + usable.joinToString("; ") {
            val does = if (answersOn && connection.id == WEB.id && it.name == "search") BROWSER_SEARCH else it.does
            "${it.name} {${it.args}} to $does" + if (it.asks) " (the owner is asked first)" else ""
        }
    }
}

/**
 * The phone's side of the connections. [app] is the allowed app the connection belongs to, so a
 * job is always handed to that app and no other. Returns a short result for the planner, or "failed: …".
 */
fun interface Connections {
    suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String

    /**
     * Before a call that goes to someone else is asked about, the loop asks the phone what it
     * would touch: who, in which app. That is how the question can name them, and how the app's
     * own rules are applied to the real target and not to the model's word for it. Most
     * connections have nothing to say, hence null.
     */
    suspend fun describe(connection: String, action: String, args: Map<String, String>): CallDetail? = null

    companion object {
        val None = Connections { _, _, _, _ -> "failed: connections are not available" }
    }
}

/** What a pending call would touch. [problem] is set instead when it cannot go ahead, and is written for the planner. */
data class CallDetail(val who: String, val app: String, val pkgs: List<String>, val problem: String = "")
