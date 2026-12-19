package dev.kindly.assistant.core

/**
 * Choosing the right person or item by name. The rule throughout: what the owner actually said
 * wins. A name means the entry called exactly that, never a longer entry that starts with it, and when nothing
 * matches exactly and several partly match, the owner is asked instead of a guess being made.
 */
object Names {
    /** Words that say what to do, and the usual names of controls. Never somebody's name on a list. */
    private val NOT_NAMES = setOf(
        "search", "find", "look", "open", "close", "send", "message", "text", "reply", "call", "ring", "dial", "play", "pause", "stop",
        "order", "buy", "book", "pay", "add", "remove", "delete", "share", "post", "type", "write", "read", "check", "show", "go",
        "set", "start", "compare", "scroll", "tap", "select", "choose", "ask", "tell", "new", "more", "all", "menu", "home", "back",
        "settings", "cart", "account", "profile", "help", "ok", "yes", "no", "done", "next", "cancel", "save", "edit", "filter", "sort",
    )

    /** Lower case, with emoji, punctuation and extra spaces removed, so a name with a heart after it still compares equal to the bare name. */
    fun plain(text: String): String =
        text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** Of several candidates whose names contain what was said, keep the exact ones if there are any. */
    fun <T> narrow(said: String, candidates: List<T>, name: (T) -> String): List<T> {
        val wanted = plain(said)
        val exact = candidates.filter { plain(name(it)) == wanted }
        return exact.ifEmpty { candidates }
    }

    /**
     * Guards a tap on a list of names. If the item about to be tapped is a longer name while
     * another item on screen is exactly a name the owner said, and the owner did not say the
     * longer one, that other item is returned so it can be used instead.
     */
    fun exactInstead(request: String, screen: Screen, target: UiElement): UiElement? {
        val chosen = plain(target.label)
        if (chosen.isBlank()) return null
        val said = " ${plain(request)} "
        if (said.contains(" $chosen ")) return null
        return screen.elements
            .filter { other ->
                val name = plain(other.label)
                // "Search for shoes" names nobody called Search. A word the owner used to say what to
                // do, or the plain name of a control every app has, is not a name on a list, so a box
                // labelled "Search or ask a question" is not a wrong, longer "Search".
                name.isNotBlank() && name != chosen && chosen.startsWith("$name ") && said.contains(" $name ") && name !in NOT_NAMES
            }
            .maxByOrNull { plain(it.label).length }
    }
}
