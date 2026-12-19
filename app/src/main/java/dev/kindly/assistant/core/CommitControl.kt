package dev.kindly.assistant.core

/**
 * Which controls commit money or a booking. Kindly prepares, the owner pays: a tap on one of these
 * never runs, whatever anyone says yes to (see [Verdict.HandBack]). This is the one place that decides,
 * by what the control says and by the app's own name for it, and it is the one place to tune.
 *
 * THE RULE, precisely. A control is a final commit control when, after the words below are cleaned up:
 *
 * 1. Its words are exactly one of [COMMIT]: pay, pay now, place order, confirm order, confirm and pay,
 *    buy, buy now, complete purchase, proceed to pay, book now, confirm booking, confirm ride, request ride,
 *    book ride and so on. "Cleaned up" means lower case, punctuation gone, amounts and currency words gone
 *    ("Pay ₹499" is "pay"), and filler gone (the, your, my, a, securely). Whole phrase only: "Paytm",
 *    "Payments", "Pay bills" and "Booking details" are not "pay" or "book".
 * 2. Or it is a slider that finishes with one of those: "Swipe to pay", "Slide to book", "Slide to confirm".
 * 3. Or it is one of the three words that depend on the screen, [AMBIGUOUS]: bare "Book", "Order", "Confirm"
 *    (also "Order now"). Those are steps on the way as often as the last one (a "Book" tab, a "Confirm" for an
 *    address), so they count only when the task is an errand ([Errands]) AND the same screen shows a total,
 *    amount or fare with a currency sign or word. Otherwise they ask, as every sensitive button does.
 *
 * It is never a commit control when its words say a payment method is being chosen: "Pay later", "Pay on
 * delivery", "Pay with UPI", "Pay by card", "Cash on delivery". That check comes first and also overrides the
 * internal name. Steps on the way are not in the table, so they stay as they were: add to cart, view cart,
 * checkout, proceed to checkout, continue, next, select, apply, the tabs "Book", "Orders", "My orders",
 * "Order history", and rows such as "Order #1234".
 *
 * The internal name is judged the same way, with button and similar words dropped ("btn_place_order" is
 * "place order"). It can make a control a commit control, never the opposite, except that an internal name
 * of just "book", "order" or "confirm" counts only when the control has no words of its own.
 *
 * Not decided here: a picture-only tap at a spot with nothing known under it, and a button whose words are
 * in another language than English. The model's own "risky" flag still makes those ask.
 */
object CommitControl {
    private val COMMIT = setOf(
        "pay", "pay now", "make payment", "make payment now", "complete payment", "confirm payment", "proceed to pay",
        "place order", "place order now", "submit order", "confirm order", "confirm and pay", "confirm and book", "confirm purchase",
        "buy", "buy now", "buy it now", "complete purchase", "complete order", "complete booking",
        "book now", "confirm booking", "confirm ride", "confirm cab", "confirm auto",
        "request ride", "request cab", "request auto", "book ride", "book cab", "book auto",
    )
    private val AMBIGUOUS = setOf("book", "order", "confirm", "order now")

    // Choosing how to pay is a step on the way. These words anywhere in the label rule the control out.
    private val METHOD_CHOICE = listOf(
        "pay later", "pay on delivery", "pay at", "pay by", "pay with", "pay using", "pay via", "pay in", "pay on", "pay cash",
        "cash on delivery", "pay after",
    )

    private val FILLER = setOf("the", "your", "my", "a", "an", "securely", "safely")
    private val CURRENCY_WORDS = setOf("rs", "inr", "usd", "eur", "gbp", "aed", "rupees", "rupee")
    private val GENERIC_ID_WORDS = setOf(
        "btn", "button", "cta", "view", "tv", "text", "id", "action", "primary", "secondary", "layout", "container",
        "label", "fab", "bottom", "sheet", "main", "final", "tap", "click",
    )
    private val CAMEL = Regex("([a-z])([A-Z])")

    private val AMOUNT = Regex("(₹|\\$|€|£|\\brs\\.?|\\binr|\\busd|\\beur|\\baed)\\s*\\d|\\d[\\d,.]*\\s*(₹|\\brs\\b|\\binr\\b|rupees|\\busd\\b|\\beur\\b)")
    private val PRICE = Regex("(₹|\\$|€|£|rs\\.?|inr|usd)\\s*\\d[\\d,.]*")
    private val TOTAL_WORD = Regex("\\b(total|amount|fare|payable|to pay|you pay|net amount)\\b")

    // Fields that take card details, PINs and codes. Typing in one is refused; Enter in one is handed back.
    private val PAYMENT_FIELD = Regex(
        "\\b(card number|card no|credit card|debit card|cvv|cvc|cvn|security code|expiry|expiration|upi pin|mpin|otp|" +
            "one time password|one time code|passcode|pin(?!\\s*code))\\b",
        RegexOption.IGNORE_CASE,
    )

    /** True when tapping [element] on [screen] would commit money or a booking. [errand] is whether the task is one (see [Errands]). */
    fun commits(element: UiElement, screen: Screen, errand: Boolean): Boolean {
        val words = phrase(element.label)
        val named = phrase(idWords(element.id))
        // Choosing a payment method is never the commit, whatever the control is called inside the app.
        if (METHOD_CHOICE.any { words.startsWith(it) || words.contains(" $it") }) return false
        if (words in COMMIT || named in COMMIT || slider(words) || slider(named)) return true
        // Book, Order and Confirm alone: the control's own words, or its name when it has none.
        val bare = if (words.isNotEmpty()) words in AMBIGUOUS && rawBare(element.label) else named in AMBIGUOUS
        return bare && errand && showsTotal(screen, element)
    }

    /** True for a slider-style control that commits ("Slide to pay"). Such a control is swiped, not tapped. */
    fun isSlider(element: UiElement): Boolean = slider(phrase(element.label)) || slider(phrase(idWords(element.id)))

    /** True when a field takes card details, a PIN or a code. */
    fun isPaymentField(element: UiElement): Boolean =
        PAYMENT_FIELD.containsMatchIn("${element.text} ${element.hint} ${idWords(element.id)}")

    /** The slider control on screen that would commit, if there is one: a sideways swipe could finish it. */
    fun sliderOn(screen: Screen): UiElement? = screen.elements.firstOrNull { isSlider(it) }

    /** A short name for the owner to read, such as "Place order". */
    fun nameOf(element: UiElement): String =
        element.label.ifBlank { idWords(element.id) }.trim().take(60).ifBlank { "the final button" }

    private fun slider(words: String): Boolean {
        val rest = when {
            words.startsWith("swipe to ") -> words.removePrefix("swipe to ")
            words.startsWith("slide to ") -> words.removePrefix("slide to ")
            else -> return false
        }
        return rest in COMMIT || rest in AMBIGUOUS
    }

    // "Order #1234" is a row, not the button. Whether a label is only the one bare word is judged before amounts are dropped.
    private fun rawBare(label: String): Boolean = PRICE.replace(label.lowercase(), "").filter { it.isLetterOrDigit() || it == '#' }
        .let { it == "book" || it == "order" || it == "confirm" || it == "ordernow" }

    /** Lower case words only, with amounts, currency words and filler removed. */
    private fun phrase(text: String): String = text.lowercase().replace('\u2019', '\'').replace("&", " and ")
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.isNotEmpty() && it !in FILLER && it !in CURRENCY_WORDS && !it.all { c -> c.isDigit() } }
        .joinToString(" ")

    /** "com.shop:id/btn_placeOrder" becomes "place Order": only the name, in separate words, with button-type words dropped. */
    private fun idWords(id: String): String = CAMEL.replace(id.substringAfterLast('/').substringAfterLast(':'), "$1 $2")
        .replace('_', ' ').replace('-', ' ').lowercase()
        .split(' ').filter { it.isNotEmpty() && it !in GENERIC_ID_WORDS }.joinToString(" ")

    // A total needs a word that says so and an amount with a currency, anywhere else on the same screen.
    private fun showsTotal(screen: Screen, except: UiElement): Boolean {
        val others = screen.elements.filter { it !== except }.map { "${it.text} ${it.hint}".lowercase() }
        return others.any { TOTAL_WORD.containsMatchIn(it) } && others.any { AMOUNT.containsMatchIn(it) }
    }
}
