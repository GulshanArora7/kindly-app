package dev.kindly.assistant.core

/** The everyday jobs Kindly is given extra advice for. A request can be a comparison and one more kind. */
enum class Errand { COMPARE, ORDER, BOOK, TRAVEL }

/**
 * Tells what kind of errand a request is, from the owner's words alone, and holds the short advice the
 * model is given for each kind. English only, and cautious: a request that is not clearly an errand is none.
 *
 * Nothing here is a safety control. The advice only helps the model do the job well. The two places that
 * lean on the answer are both cautious ones: the loop nudges the model to write down what it read, and the
 * safety gate treats a bare "Book", "Order" or "Confirm" button as the final one (see [CommitControl]).
 * Being wrong in either direction costs a nudge or an early stop, never a payment.
 */
object Errands {
    // A word is read as a verb only after one of these (or at the start), so "the book I was reading",
    // "my order" and "in order to" are left alone while "please book", "I want to order" and "can you buy" count.
    private val BEFORE_VERB = setOf(
        "please", "kindly", "can", "could", "would", "will", "you", "to", "and", "then", "now", "hey", "ok", "okay",
        "just", "also", "go", "help", "me", "us", "let's", "lets", "want", "need", "like", "i", "we", "i'd", "i'll", "we'd", "should", "must",
    )

    // What may follow a verb. "order of the day", "book I was reading" and "order to" are not errands.
    private val AFTER_NOT_VERB = setOf(
        "of", "by", "to", "in", "history", "status", "details", "number", "id", "is", "was", "has", "i", "you", "he", "she", "that", "which",
        "mark", "marks", "shelf", "club", "report", "review",
    )

    private val VERBS_ORDER = setOf("order", "buy", "purchase")
    private val VERBS_BOOK = setOf("book", "reserve")

    private val COMPARE = Regex(
        "\\b(compare|comparison|cheapest|cheaper|which is better|which one is better|which is cheaper|better price|best price|" +
            "lowest price|lowest fare|price difference|versus|vs)\\b|\\b(both|the two|two|2) (apps|shops|stores|sites|services)\\b",
    )
    private val ADD_TO_CART = Regex("\\badd\\b.{0,60}\\bto (?:my |the |your )?(?:cart|basket|bag)\\b")
    private val GET_ME = Regex("\\bget (?:me|us) (?:a|an|the|some|my|one|two|three|\\d+)\\b")
    private val PLACE_ORDER = Regex("\\bplace (?:an|my|the|a) order\\b")
    private val BOOK_NOUNS = Regex(
        "\\btable for\\b|\\breservations? (?:at|for|in)\\b|\\b(?:a|an|me a|my) (?:cab|taxi|ride|rickshaw)\\b|\\b(?:cab|taxi|ride) to\\b|\\btickets? for\\b",
    )
    private val TRAVEL = Regex(
        "\\b(?:flights?|airfare|airfares|fares?)\\b|\\b(?:trains?|buses|bus) (?:to|from|for|between|tickets?|timings?|schedule)\\b|" +
            "\\btickets? from\\b.{1,60}\\bto\\b",
    )
    private val OR = Regex("\\b(or|vs|versus|and|v/s)\\b")

    /**
     * @param appLabels the names of the apps the owner has allowed, so that "on Swiggy or Zomato" reads as a comparison.
     */
    fun classify(request: String, appLabels: List<String> = emptyList()): Set<Errand> {
        val text = request.lowercase().replace('\u2019', '\'').trim()
        if (text.isBlank()) return emptySet()
        val words = text.split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }
        val found = linkedSetOf<Errand>()

        if (COMPARE.containsMatchIn(text) || namesTwoApps(text, appLabels)) found += Errand.COMPARE
        if (hasVerb(words, VERBS_ORDER) || ADD_TO_CART.containsMatchIn(text) || GET_ME.containsMatchIn(text) || PLACE_ORDER.containsMatchIn(text)) found += Errand.ORDER
        if (hasVerb(words, VERBS_BOOK) || BOOK_NOUNS.containsMatchIn(text)) found += Errand.BOOK
        if (TRAVEL.containsMatchIn(text)) found += Errand.TRAVEL
        return found
    }

    private fun hasVerb(words: List<String>, verbs: Set<String>): Boolean = words.withIndex().any { (i, word) ->
        word in verbs && (i == 0 || words[i - 1] in BEFORE_VERB) && words.getOrNull(i + 1) !in AFTER_NOT_VERB
    }

    // "Swiggy or Zomato": two different allowed apps named in one request, joined by a word like "or".
    private fun namesTwoApps(text: String, appLabels: List<String>): Boolean {
        if (!OR.containsMatchIn(text)) return false
        val named = appLabels.mapNotNull { label ->
            val full = label.lowercase().trim()
            val first = full.substringBefore(' ')
            listOf(full, first).firstOrNull { it.length >= 3 && Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(text) }
        }.distinct()
        return named.size >= 2
    }

    /** The short advice for the model, one block per kind, or blank when the request is not an errand. */
    fun guidance(kinds: Set<Errand>): String = kinds.joinToString("\n\n") { ADVICE.getValue(it) }

    private val ADVICE = mapOf(
        Errand.COMPARE to
            "Comparing: do the same search in each app, and make sure it is the same item, the same size or quantity and, " +
            "for food, the same restaurant or dish. Before you leave each app, save with note the item, its price, any " +
            "delivery or platform fee, tax and the final total if shown, and say which of these were not shown. Then " +
            "report a short side-by-side in words, and which is cheaper and by how much. Never fill in a number you did " +
            "not read. If only one app could be read, say so.",
        Errand.ORDER to
            "Ordering: if the item or quantity is unclear, ask the owner once (\"my usual\" with nothing saved means ask). " +
            "If results or a product are already on screen, do not search again: \"it\" means the item showing, or the " +
            "first result. Open it and tap Add to cart, scrolling down if needed. " +
            "Add it to the cart, go to the cart or checkout review screen, and read out the item, the quantity, the " +
            "address shown and the total. Then stop: the final Pay or Place order button is the owner's, and Kindly " +
            "never presses it. Never change the delivery address or the payment method unless you were asked to.",
        Errand.BOOK to
            "Booking: take what is needed from the request (place, date, time, number of people) and ask once for " +
            "anything that is missing. Go as far as the review screen, then read back the details and the price. Stop " +
            "at the final confirm or pay button: it is the owner's to press, and Kindly never presses it.",
        Errand.TRAVEL to
            "Travel prices: use the travel apps on the allowed list. Enter from, to and the date, working the date out " +
            "from \"Now\", and wait for the results to load. Note the three cheapest and the three earliest, each with the " +
            "airline or train name, departure and arrival times and the price, and say which date was searched. Do not " +
            "book unless asked, and then stop at the final button, which is the owner's to press.",
    )
}
