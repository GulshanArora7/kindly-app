package dev.kindly.assistant.core

/**
 * What the web tool has handed back during one task: the addresses its searches offered, and the
 * links on the pages it read. Kept in memory for that task only. It is what lets the loop tell an
 * address that came from the owner or from a search from one the model made up, which matters
 * because an address is outgoing data: a tricked model could put something it read into one.
 */
class WebTrail {
    private val offered = mutableSetOf<String>()
    private val linked = mutableSetOf<String>()

    /** How many searches and page reads have been made in this task. */
    var fetches = 0

    /** Notes the addresses in a search result as offered by the search itself. */
    fun offer(result: String) {
        WebAddress.addressesIn(result).mapNotNullTo(offered) { WebAddress.normalise(it) }
    }

    /** Notes the addresses in a page's text as links that page carried. */
    fun linkedFrom(page: String) {
        WebAddress.addressesIn(page).mapNotNullTo(linked) { WebAddress.normalise(it) }
    }

    fun wasOffered(address: String): Boolean = WebAddress.normalise(address)?.let { it in offered } == true
    fun wasLinked(address: String): Boolean = WebAddress.normalise(address)?.let { it in linked } == true
}

/**
 * The rule "a web address is outgoing data". A search and a page address both leave the phone, and
 * anything that came from the model rather than the owner might carry something it read.
 *
 * | where the words came from          | nothing private read yet            | something private read |
 * |------------------------------------|-------------------------------------|------------------------|
 * | the owner's own words              | allow                               | allow                  |
 * | a query made only of those words   | allow                               | allow                  |
 * | a result of this task's own search | allow                               | allow                  |
 * | a link on a page read earlier      | allow                               | ask                    |
 * | the model wrote it                 | a search: allow; a page: allow only | ask                    |
 * |                                    | with no query and no fragment       |                        |
 *
 * "Private" is anything read from the phone or another tool in this task. What this tool itself
 * returned does not count, or a search followed by reading one of its results would ask.
 */
object WebRule {
    /** Searches and page reads allowed in one task. Choosing among offered addresses is a slow way to carry data out; this ends it. */
    const val MAX_FETCHES = 12

    sealed interface Decision {
        data object Allow : Decision
        /** [question] is shown to the owner whole: the entire query or address, never shortened. */
        data class Ask(val question: String) : Decision
    }

    /** True when [value] is something the owner said themselves, in their own words. */
    fun ownWords(kind: Carries, value: String, task: String): Boolean {
        val said = Names.plain(task)
        val wanted = when (kind) {
            // "read example.com/news" is the owner's address even though they did not say https.
            Carries.WEB_ADDRESS -> Names.plain(value.trim().removePrefix("https://").removePrefix("HTTPS://").trimEnd('/'))
            else -> Names.plain(value)
        }
        return wanted.isNotEmpty() && said.contains(wanted)
    }

    /**
     * Words a model may add to or drop from the owner's own words when it turns a request into a
     * search ("is the pharmacy on MG Road open?" becomes "pharmacy MG Road opening hours").
     *
     * Every word added here is a word a hijacked model could send without a question. That is why
     * the list holds only small function words and the few that every "is it open" or "what is it
     * like" search carries, and no names, no numbers and no nouns of substance. Think twice before
     * adding to it.
     */
    private val FILLER = setOf(
        "a", "an", "the", "is", "are", "of", "in", "on", "at", "for", "to", "near", "me", "my", "now", "today", "tomorrow",
        "open", "opening", "hours", "time", "times", "price", "cost", "weather", "best", "what", "when", "where", "how",
    )

    /** How many words a query may have beyond the owner's request. A cap, so the filler allowance cannot be stretched into a message. */
    const val QUERY_EXTRA_WORDS = 3

    private fun words(text: String): List<String> = Names.plain(text).split(' ').filter { it.isNotEmpty() }

    /**
     * True when every meaningful word of [query] comes from the owner's [task]: the search is their
     * own request, only reworded. Both are compared plain (lower case, no punctuation), a few
     * filler words are ignored, and a word may differ from the request only by a plural "s". A word
     * with a digit in it must match exactly, since numbers are what a stolen code or phone number
     * looks like. The query may not be longer than the request by more than [QUERY_EXTRA_WORDS] words.
     */
    fun ownQuery(query: String, task: String): Boolean {
        val asked = words(query)
        if (asked.isEmpty()) return false
        val said = words(task)
        if (asked.size > said.size + QUERY_EXTRA_WORDS) return false
        val known = said.toSet()
        return asked.all { w ->
            w in FILLER || w in known || (
                w.none { it.isDigit() } && (
                    (w.length > 3 && w.endsWith("s") && w.dropLast(1) in known) ||
                        (w.length >= 3 && "${w}s" in known)
                    )
                )
        }
    }

    fun decide(kind: Carries, value: String, task: String, trail: WebTrail, privateRead: Boolean): Decision {
        val text = value.trim()
        if (text.isEmpty()) return Decision.Allow // nothing would leave
        if (ownWords(kind, text, task)) return Decision.Allow
        if (kind == Carries.WEB_QUERY) {
            return if (privateRead && !ownQuery(text, task)) Decision.Ask("Should I search the web for \"$text\"? I have read other things during this task, and these words did not come from you.")
            else Decision.Allow
        }
        if (trail.wasOffered(text)) return Decision.Allow
        if (trail.wasLinked(text)) {
            return if (privateRead) Decision.Ask("Should I read this page, which a page I read linked to? I have read other things during this task. The address is: $text")
            else Decision.Allow
        }
        // The model wrote the address itself.
        if (privateRead) return Decision.Ask("Should I read this page? I have read other things during this task, and this address did not come from you or from a search. The address is: $text")
        // An address that fails the fetch rules is refused there and sends nothing, so it needs no question.
        val plain = (WebAddress.check(text) as? WebAddress.Parsed.Ok)?.url ?: return Decision.Allow
        // A plain page name carries little; anything after it could carry what was read.
        return if (!plain.carriesExtra) Decision.Allow
        else Decision.Ask("Should I read this page? The address has extra details in it that did not come from you or from a search. The address is: $text")
    }
}

/** Sizes the web tool works to. A page needs more room than the 2000 characters other connections get. */
object WebLimits {
    /** The most of one result the planner is shown. The adapter keeps within it, so nothing it adds is cut off. */
    const val RESULT = 6000
}
