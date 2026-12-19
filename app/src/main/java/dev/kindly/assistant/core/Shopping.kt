package dev.kindly.assistant.core

/**
 * A shopping session: while an app the owner marked as a shopping app is in front, Kindly waits
 * longer for the next thing to be said, and the plainest requests ("scroll down", "go back") are
 * done at once without asking the model. Every step still passes the [SafetyGate], and the final
 * Pay is never pressed (see [Errands]).
 */
object Shopping {
    /** How long Kindly waits for the next request in a shopping app before the session ends. */
    const val WAIT_MILLIS = 20_000

    /** The wait everywhere else. */
    const val USUAL_WAIT_MILLIS = 5_000

    const val PROMPT = "Shopping: say what next, or \"done\" to finish."

    /** Apps that start out marked as shopping apps when they are added. The owner can change it on the app's page. */
    private val KNOWN = setOf(
        "in.amazon.mShop.android.shopping", "com.amazon.mShop.android.shopping", "com.flipkart.android",
        "com.myntra.android", "com.meesho.supply", "com.ril.ajio", "com.fsn.nykaa", "com.ebay.mobile",
        "com.walmart.android", "com.alibaba.aliexpresshd", "com.contextlogic.wish", "com.etsy.android",
        "in.swiggy.android", "com.application.zomato", "com.grofers.customerapp", "com.zeptoconsumerapp",
        "com.bigbasket.mobileapp", "com.tul.tatacliq", "com.snapdeal.main", "com.jio.jiomart",
    )

    fun isKnown(pkg: String): Boolean = pkg in KNOWN

    /** Whether the app in front is one the owner allowed and marked as a shopping app. */
    fun inSession(frontPkg: String?, policies: List<AppPolicy>): Boolean =
        frontPkg != null && policies.any { it.pkg == frontPkg && it.shopping && it.canRead && it.canTap }

    private val FILLER = Regex("\\b(kindly|please|can you|could you|now|a bit|a little|the page|page|the screen|screen)\\b")
    private val DOWN = setOf("scroll down", "scroll", "down", "go down", "move down", "next", "more", "show more", "scroll more", "keep scrolling", "further down")
    private val UP = setOf("scroll up", "up", "go up", "move up", "scroll back up", "back up")
    private val BACK = setOf("go back", "back", "previous screen", "go to previous screen")

    /**
     * A request plain enough to do at once: scrolling and going back. Only when the whole of what
     * was said is that and nothing more; anything longer goes to the model as usual.
     */
    fun quick(said: String): Command? {
        val text = FILLER.replace(said.lowercase().replace(Regex("[^a-z ]"), " "), " ").replace(Regex("\\s+"), " ").trim()
        return when (text) {
            in DOWN -> Command.Scroll(Direction.DOWN)
            in UP -> Command.Scroll(Direction.UP)
            in BACK -> Command.Back
            else -> null
        }
    }

    private val ADD_TO_CART = Regex("^(add|put) (it|this|this one|that|that one)?\\s*(to|in|into) (the |my )?(cart|bag|basket|trolley)$")
    // Shops name it differently: Amazon says "Add to Basket" in some countries and "Add to Cart" in others.
    private val CART_BUTTON = Regex("^add to (shopping )?(cart|bag|basket|trolley)$")

    /** "Add it to cart" and nothing more: the item meant is the one on screen. */
    fun asksAddToCart(said: String): Boolean {
        val text = FILLER.replace(said.lowercase().replace(Regex("[^a-z ]"), " "), " ").replace(Regex("\\s+"), " ").trim()
        return ADD_TO_CART.matches(text)
    }

    /**
     * The one "Add to cart" button on screen, if there is exactly one. On a list of results each
     * item has its own, and which was meant cannot be known here, so that is left to the model.
     */
    fun cartButton(screen: Screen): UiElement? {
        val found = screen.elements.filter { CART_BUTTON.matches(it.label.lowercase().replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim()) }
        // A button and the words inside it are often listed separately; the one that can be pressed is the button.
        val pressable = found.filter { it.clickable }
        return (pressable.ifEmpty { found }).singleOrNull()
    }

    /** Told to the model for a request made during a shopping session, so "it" is the item on screen and later comparing works. */
    const val NUDGE = "\n(The owner is shopping in this app and is talking to you turn by turn. \"It\", \"this\" and \"this one\" mean the " +
        "product showing on screen now. Do not search again unless asked to. When you finish a turn that opened or looked at a product, " +
        "say its name, price and rating in your answer, so it can be compared later. The button for the cart may say \"Add to Basket\", " +
        "\"Add to Bag\" or \"Add to Trolley\": \"cart\" means any of these, so press the one this app shows, scrolling down if it is not in view. To compare, use what you reported earlier and what " +
        "is on screen. Never place the order or pay.)"
}
