package dev.kindly.assistant.core

import dev.kindly.assistant.core.routes.RouteBook
import dev.kindly.assistant.core.routes.RouteStore
import dev.kindly.assistant.llm.Prompt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val swiggy = AppPolicy(pkg = "com.swiggy", label = "Swiggy", canRead = true, canTap = true, canType = true, canSee = true)
private val zomato = AppPolicy(pkg = "com.zomato", label = "Zomato", canRead = true, canTap = true, canType = true, canSee = true)
private val shop = AppPolicy(pkg = "com.shop", label = "Shop", canRead = true, canTap = true, canType = true, canSee = true)
private val apps = listOf(swiggy, zomato, shop)

private fun button(label: String, id: String = "", index: Int = 0) = UiElement(index, "Button", label, id = id, clickable = true)
private fun label(text: String, index: Int = 1) = UiElement(index, "TextView", text)
private fun shopScreen(vararg elements: UiElement) = Screen("com.shop", elements.toList())

class ErrandClassifierTest {
    private val labels = listOf("Swiggy", "Zomato", "Amazon", "Flipkart", "Uber", "Ola Cabs", "Blinkit", "Zepto", "Notes")

    private fun kinds(request: String, withApps: Boolean = true) = Errands.classify(request, if (withApps) labels else emptyList())

    @Test
    fun `the everyday requests are recognised`() {
        val table = listOf(
            "cheapest pizza on Swiggy or Zomato?" to setOf(Errand.COMPARE),
            "this shoe on Amazon or Flipkart?" to setOf(Errand.COMPARE),
            "cab fare to the airport on Uber or Ola?" to setOf(Errand.COMPARE, Errand.TRAVEL),
            "flights Delhi to Mumbai on Friday" to setOf(Errand.TRAVEL),
            "trains to Jaipur tomorrow" to setOf(Errand.TRAVEL),
            "order my usual from Domino's" to setOf(Errand.ORDER),
            "book a table for two at 8" to setOf(Errand.BOOK),
            "compare the price of milk on Blinkit and Zepto" to setOf(Errand.COMPARE),
            "compare the price of milk on the two grocery apps" to setOf(Errand.COMPARE),
            "which is cheaper, a medium margherita or a large one?" to setOf(Errand.COMPARE),
            "buy the blue running shoes on Amazon" to setOf(Errand.ORDER),
            "can you please order a coffee" to setOf(Errand.ORDER),
            "get me a coffee from Starbucks" to setOf(Errand.ORDER),
            "add milk to my cart" to setOf(Errand.ORDER),
            "I want to place an order for groceries" to setOf(Errand.ORDER),
            "book a cab to the airport" to setOf(Errand.BOOK),
            "reserve a table at the Italian place" to setOf(Errand.BOOK),
            "tickets for the 9 pm movie" to setOf(Errand.BOOK),
            "book a flight to Goa on Friday" to setOf(Errand.BOOK, Errand.TRAVEL),
            "train tickets from Pune to Mumbai on Sunday" to setOf(Errand.TRAVEL),
            "bus to Agra next week" to setOf(Errand.TRAVEL),
            "compare flights to Goa on Friday" to setOf(Errand.COMPARE, Errand.TRAVEL),
        )
        for ((request, expected) in table) assertEquals(request, expected, kinds(request))
    }

    @Test
    fun `ordinary requests are not errands`() {
        val none = listOf(
            "order of the day in my notes",
            "open the book I was reading",
            "the book I was reading",
            "send mum a message on WhatsApp",
            "what is the weather like",
            "in order to save battery open settings",
            "sort my notes in alphabetical order",
            "where is my order",
            "train my dog to sit",
            "read my notes",
            "call Rahul",
            "go back",
            "",
        )
        for (request in none) assertEquals(request, emptySet<Errand>(), kinds(request))
    }

    @Test
    fun `two named apps joined by or count as a comparison only when both are allowed apps`() {
        assertEquals(setOf(Errand.COMPARE), kinds("pizza on Swiggy or Zomato"))
        // Only one of them is an allowed app, so nothing says this is a comparison.
        assertEquals(emptySet<Errand>(), Errands.classify("pizza on Swiggy or Dominos", listOf("Swiggy")))
        // Without any app names to go by the same words say nothing.
        assertEquals(emptySet<Errand>(), kinds("pizza on Swiggy or Zomato", withApps = false))
    }

    @Test
    fun `compare about something that is not shopping is still a comparison, which is harmless`() {
        // The advice for comparing (same item, note before leaving, never invent a number) helps for any comparison.
        assertEquals(setOf(Errand.COMPARE), kinds("compare the two photos"))
        assertEquals(setOf(Errand.COMPARE), kinds("compare my notes with my reminders"))
    }

    @Test
    fun `each kind of advice is short, and only recognised errands get any`() {
        for (kind in Errand.entries) {
            val words = Errands.guidance(setOf(kind)).split(Regex("\\s+")).size
            assertTrue("$kind has $words words", words in 20..120)
        }
        assertEquals("", Errands.guidance(emptySet()))
        val both = Errands.guidance(setOf(Errand.COMPARE, Errand.TRAVEL))
        assertTrue(both.contains("Comparing") && both.contains("Travel"))
    }

    @Test
    fun `the advice names the things that matter`() {
        assertTrue(Errands.guidance(setOf(Errand.COMPARE)).contains("note"))
        assertTrue(Errands.guidance(setOf(Errand.COMPARE)).contains("fee"))
        assertTrue(Errands.guidance(setOf(Errand.COMPARE)).contains("Never fill in a number"))
        assertTrue(Errands.guidance(setOf(Errand.ORDER)).contains("never presses"))
        assertTrue(Errands.guidance(setOf(Errand.ORDER)).contains("address"))
        assertTrue(Errands.guidance(setOf(Errand.BOOK)).contains("ask once"))
        assertTrue(Errands.guidance(setOf(Errand.TRAVEL)).contains("three cheapest"))
    }
}

class CommitControlTest {
    private val total = label("Total ₹329", 1)
    private val withTotal = { target: UiElement -> shopScreen(target, total) }
    private val withoutTotal = { target: UiElement -> shopScreen(target, label("Margherita x1", 1)) }

    /** Judged on a screen that shows a total, in an errand: the most generous setting for a commit. */
    private fun commits(text: String, id: String = ""): Boolean {
        val b = button(text, id)
        return CommitControl.commits(b, withTotal(b), errand = true)
    }

    private fun commitsAnywhere(text: String): Boolean {
        val b = button(text)
        // Commit phrases need neither an errand nor a total on screen.
        return CommitControl.commits(b, withoutTotal(b), errand = false)
    }

    @Test
    fun `the final money buttons commit, with no errand and no total needed`() {
        val phrases = listOf(
            "Pay", "Pay now", "PAY NOW", "Pay ₹499", "Pay Rs. 1,299", "Pay $12.50 now", "Pay securely", "Make payment",
            "Place order", "Place your order", "Place Order • ₹499", "Confirm order", "Confirm and pay", "Confirm & Pay ₹1,299",
            "Buy", "Buy now", "Buy it now", "Complete purchase", "Complete order", "Proceed to pay",
            "Book now", "Confirm booking", "Confirm ride", "Confirm cab", "Request ride", "Request a cab", "Book ride", "Book a cab",
            "Swipe to pay", "Slide to pay", "Slide to book", "Swipe to confirm", "Slide to pay ₹250",
        )
        for (phrase in phrases) assertTrue("\"$phrase\" should commit", commitsAnywhere(phrase))
    }

    @Test
    fun `the steps on the way never commit, even in an errand with a total on screen`() {
        val steps = listOf(
            "Add to cart", "Add", "View cart", "Go to cart", "Checkout", "Proceed to checkout", "Continue", "Next", "Select",
            "Apply", "Apply coupon", "Orders", "My orders", "Order history", "Order #1234", "Order 1234", "Track order", "Order again",
            "Booking details", "Bookings", "My bookings", "Paytm", "Payments", "Payment methods", "Pay bills", "Pay a friend",
            "Pay later", "Pay on delivery", "Pay with UPI", "Pay by card", "Pay using Paytm", "Cash on delivery", "Buy again",
            "Slide to unlock", "Search", "Home", "Back", "Send", "Add address",
        )
        for (step in steps) assertFalse("\"$step\" should not commit", commits(step))
    }

    @Test
    fun `a bare Book, Order or Confirm commits only in an errand and only with a total on screen`() {
        for (word in listOf("Book", "Order", "Confirm", "Order now", "Order ₹329")) {
            val b = button(word)
            assertTrue("$word, errand, total", CommitControl.commits(b, withTotal(b), errand = true))
            assertFalse("$word, errand, no total", CommitControl.commits(b, withoutTotal(b), errand = true))
            assertFalse("$word, no errand, total", CommitControl.commits(b, withTotal(b), errand = false))
            assertFalse("$word, no errand, no total", CommitControl.commits(b, withoutTotal(b), errand = false))
        }
    }

    @Test
    fun `a total needs both a word that says so and an amount with a currency`() {
        val book = button("Book")
        fun on(vararg others: UiElement) = CommitControl.commits(book, Screen("com.shop", listOf(book) + others), errand = true)
        assertTrue(on(label("Total"), label("₹329", 2)))
        assertTrue(on(label("Fare: Rs. 250")))
        assertTrue(on(label("Amount payable 1,200 rupees")))
        assertTrue(on(label("Total \$12.50")))
        assertTrue(on(label("To pay € 20")))
        assertFalse(on(label("Total")))                       // a word and no amount
        assertFalse(on(label("₹329")))                        // an amount and no word
        assertFalse(on(label("Total items 3")))               // a number that is not money
        assertFalse(on(label("Dinner for two ₹500")))         // an amount that is not a total
        assertFalse(on())
    }

    @Test
    fun `the control's own name counts, with button words dropped`() {
        fun blank(id: String, errand: Boolean = true, total: Boolean = true): Boolean {
            val b = button("", id)
            return CommitControl.commits(b, if (total) withTotal(b) else withoutTotal(b), errand)
        }
        assertTrue(blank("btn_place_order", errand = false, total = false))
        assertTrue(blank("payButton", errand = false, total = false))
        assertTrue(blank("com.shop:id/confirm_booking_button", errand = false, total = false))
        assertTrue(blank("btnPayNow", errand = false, total = false))
        assertTrue(blank("slide_to_pay", errand = false, total = false))
        assertFalse(blank("payment_method_row"))
        assertFalse(blank("order_history_tab"))
        assertFalse(blank("btn_add_to_cart"))
        assertFalse(blank("checkout_button"))
        // The bare ones follow the same rule as bare words.
        assertTrue(blank("btn_book"))
        assertFalse(blank("btn_book", errand = false))
        assertFalse(blank("btn_book", total = false))
        // A control with words of its own is judged by them: a "Continue" button is not made a commit by a vague name...
        val vague = button("Orders", "order")
        assertFalse(CommitControl.commits(vague, withTotal(vague), errand = true))
        // ...but a clear commit name makes any label a commit control, which is the cautious direction.
        val disguised = button("Continue", "place_order_button")
        assertTrue(CommitControl.commits(disguised, withTotal(disguised), errand = false))
    }

    @Test
    fun `choosing a way to pay is never the commit, even if the app names the row like a pay button`() {
        val row = button("Pay later", "pay_button")
        assertFalse(CommitControl.commits(row, withTotal(row), errand = true))
        val cod = button("Pay on delivery", "btn_pay")
        assertFalse(CommitControl.commits(cod, withTotal(cod), errand = true))
    }

    @Test
    fun `fields for card details, PINs and codes are recognised, and a postal pin code is not one`() {
        fun field(hint: String = "", id: String = "", text: String = "") = UiElement(0, "EditText", text, hint = hint, id = id, editable = true)
        assertTrue(CommitControl.isPaymentField(field(hint = "Card number")))
        assertTrue(CommitControl.isPaymentField(field(hint = "CVV")))
        assertTrue(CommitControl.isPaymentField(field(hint = "Enter UPI PIN")))
        assertTrue(CommitControl.isPaymentField(field(hint = "Enter PIN")))
        assertTrue(CommitControl.isPaymentField(field(hint = "OTP")))
        assertTrue(CommitControl.isPaymentField(field(id = "et_cvv")))
        assertTrue(CommitControl.isPaymentField(field(id = "cardNumber")))
        assertTrue(CommitControl.isPaymentField(field(id = "upi_pin")))
        assertTrue(CommitControl.isPaymentField(field(hint = "Expiry MM/YY")))
        assertFalse(CommitControl.isPaymentField(field(hint = "Pin code")))
        assertFalse(CommitControl.isPaymentField(field(hint = "Search for food")))
        assertFalse(CommitControl.isPaymentField(field(hint = "Delivery instructions")))
    }
}

class CommitVerdictTest {
    private val sellers = listOf(shop, shop.copy(pkg = "com.careful", label = "Careful", confirmEveryStep = true), shop.copy(pkg = "com.bank", label = "Bank", blockSensitive = true))
    private val total = label("Total ₹329", 1)

    private fun on(pkg: String, vararg elements: UiElement) = Screen(pkg, elements.toList())

    @Test
    fun `a tap on a final button is handed back, not asked`() {
        val screen = on("com.shop", button("Place order", "place_order"), total)
        assertEquals(Verdict.HandBack("\"Place order\""), SafetyGate.check(Command.Tap(0), screen, sellers))
        assertEquals(Verdict.HandBack("\"Place order\""), SafetyGate.check(Command.LongPress(0), screen, sellers))
        // Even a step the planner did not flag, and one it flagged.
        assertEquals(Verdict.HandBack("\"Place order\""), SafetyGate.check(Command.Tap(0, risky = true), screen, sellers))
    }

    @Test
    fun `handing back also applies where every step asks, and a wordless button is named by what it is called`() {
        val screen = on("com.careful", button("", "btn_pay"), total)
        val verdict = SafetyGate.check(Command.Tap(0), screen, sellers)
        assertTrue(verdict is Verdict.HandBack)
        assertEquals("\"pay\"", (verdict as Verdict.HandBack).what)
    }

    @Test
    fun `where sensitive steps are blocked the refusal stays as it was`() {
        val screen = on("com.bank", button("Pay now"), total)
        val verdict = SafetyGate.check(Command.Tap(0), screen, sellers)
        assertEquals(Verdict.Deny("sending, paying and deleting are blocked for Bank"), verdict)
        assertTrue(SafetyGate.check(Command.LongPress(0), screen, sellers) is Verdict.Deny)
    }

    @Test
    fun `a tap on a spot is judged by what is under it`() {
        val pay = UiElement(0, "Button", "Pay now", clickable = true, left = 100, top = 800, right = 900, bottom = 900)
        val screen = on("com.shop", pay)
        assertEquals(Verdict.HandBack("\"Pay now\""), SafetyGate.check(Command.TapAt(500, 850), screen, sellers))
        assertEquals(Verdict.Allow, SafetyGate.check(Command.TapAt(500, 200), screen, sellers))
    }

    @Test
    fun `a swipe cannot finish a slide-to-pay control`() {
        val slider = UiElement(1, "SeekBar", "Slide to pay", clickable = false, scrollable = true)
        val list = UiElement(0, "RecyclerView", "", scrollable = true)
        val screen = on("com.shop", list, slider)
        // Aimed at the slider, in any direction.
        for (direction in Direction.entries) assertTrue(direction.name, SafetyGate.check(Command.Scroll(direction, target = 1), screen, sellers) is Verdict.HandBack)
        // A sideways swipe anywhere on that screen could finish it too.
        assertTrue(SafetyGate.check(Command.Scroll(Direction.RIGHT), screen, sellers) is Verdict.HandBack)
        assertTrue(SafetyGate.check(Command.Scroll(Direction.LEFT, target = 0), screen, sellers) is Verdict.HandBack)
        // Scrolling the list up and down is still fine.
        assertEquals(Verdict.Allow, SafetyGate.check(Command.Scroll(Direction.DOWN), screen, sellers))
        assertEquals(Verdict.Allow, SafetyGate.check(Command.Scroll(Direction.UP, target = 0), screen, sellers))
        // And without a slider, sideways is as before.
        assertEquals(Verdict.Allow, SafetyGate.check(Command.Scroll(Direction.RIGHT), on("com.shop", list), sellers))
    }

    @Test
    fun `a swipe at a slider is refused where sensitive steps are blocked`() {
        val screen = on("com.bank", UiElement(0, "SeekBar", "Swipe to pay", scrollable = true))
        assertTrue(SafetyGate.check(Command.Scroll(Direction.RIGHT, target = 0), screen, sellers) is Verdict.Deny)
    }

    @Test
    fun `enter in a card or code field is handed back, never run`() {
        val card = UiElement(0, "EditText", "", hint = "Card number", editable = true, focused = true)
        val search = UiElement(0, "EditText", "", hint = "Search", editable = true, focused = true)
        assertTrue(SafetyGate.check(Command.PressEnter(), on("com.shop", card), sellers) is Verdict.HandBack)
        assertEquals(Verdict.Allow, SafetyGate.check(Command.PressEnter(), on("com.shop", search), sellers))
        assertTrue(SafetyGate.check(Command.PressEnter(), on("com.bank", card), sellers) is Verdict.Deny)
    }

    @Test
    fun `nothing is ever typed into a field for card details, PINs or codes`() {
        val hints = listOf("Card number", "CVV", "CVC", "Security code", "Enter UPI PIN", "UPI PIN", "PIN", "OTP", "Expiry date")
        for (hint in hints) {
            val field = UiElement(0, "EditText", "", hint = hint, editable = true)
            for (errand in listOf(true, false)) {
                assertTrue("$hint, errand=$errand", SafetyGate.check(Command.Type(0, "1234"), on("com.shop", field), sellers, errand = errand) is Verdict.Deny)
            }
        }
        for (id in listOf("et_cvv", "cardNumber", "upi_pin", "otp_field")) {
            val field = UiElement(0, "EditText", "", id = id, editable = true)
            assertTrue(id, SafetyGate.check(Command.Type(0, "1234"), on("com.shop", field), sellers, errand = true) is Verdict.Deny)
        }
        // An address or a search box is still typed into, and a postal pin code is an address.
        for (hint in listOf("Search", "Pin code", "Flat number", "Delivery instructions")) {
            val field = UiElement(0, "EditText", "", hint = hint, editable = true)
            assertEquals(hint, Verdict.Allow, SafetyGate.check(Command.Type(0, "x"), on("com.shop", field), sellers))
        }
    }

    @Test
    fun `the ordinary sensitive buttons ask as they always did`() {
        for (word in listOf("Send", "Delete", "Post", "Share", "Subscribe")) {
            val screen = on("com.shop", button(word))
            assertTrue(word, SafetyGate.check(Command.Tap(0), screen, sellers, errand = true) is Verdict.Confirm)
        }
        // Bare Book, Order and Confirm ask unless the errand and a total are both there.
        val book = on("com.shop", button("Book"), total)
        assertTrue(SafetyGate.check(Command.Tap(0), book, sellers, errand = false) is Verdict.Confirm)
        assertTrue(SafetyGate.check(Command.Tap(0), book, sellers, errand = true) is Verdict.HandBack)
        assertTrue(SafetyGate.check(Command.Tap(0), on("com.shop", button("Book")), sellers, errand = true) is Verdict.Confirm)
        // Steps on the way carry on as before.
        assertEquals(Verdict.Allow, SafetyGate.check(Command.Tap(0), on("com.shop", button("Add to cart")), sellers, errand = true))
        assertTrue(SafetyGate.check(Command.Tap(0), on("com.shop", button("Proceed to checkout")), sellers, errand = true) is Verdict.Confirm)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ErrandLoopTest {
    /** Each allowed app has its own screen. Opening an app brings it to the front, and Home leaves them all. */
    private class Phone(val screens: Map<String, Screen>, var front: String) : Device {
        val executed = mutableListOf<Command>()
        override fun observe(): Screen = screens[front] ?: Screen("launcher", emptyList())
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            when (command) {
                is Command.OpenApp -> front = resolveApp(command.app, apps)?.pkg ?: front
                Command.Home -> front = "launcher"
                else -> Unit
            }
            return "ok"
        }
    }

    private class Owner(private val answer: Boolean) : UserChannel {
        val asked = mutableListOf<String>()
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            asked += question
            return answer
        }

        override fun say(message: String) {
            said += message
        }
    }

    private class Record : RunListener {
        val steps = mutableListOf<Triple<String, String, String>>()
        override fun onStep(what: String, result: String, verdict: String) {
            steps += Triple(what, result, verdict)
        }
    }

    /** Plays [commands] one per turn, then finishes with "Done.". Keeps every request it was shown. */
    private class Script(vararg commands: Command) : Planner {
        private val queue = ArrayDeque(commands.toList())
        val requests = mutableListOf<PlanRequest>()
        override suspend fun next(request: PlanRequest): Plan {
            requests += request
            return Plan.Next(queue.removeFirstOrNull() ?: Command.Done("Done."))
        }
    }

    private val swiggyScreen = Screen("com.swiggy", listOf(UiElement(0, "TextView", "Margherita ₹299", id = "price")))
    private val zomatoScreen = Screen("com.zomato", listOf(UiElement(0, "TextView", "Margherita ₹319", id = "price")))
    private val phoneOf = { Phone(mapOf("com.swiggy" to swiggyScreen, "com.zomato" to zomatoScreen), "com.swiggy") }

    private val checkout = shopScreen(
        UiElement(0, "TextView", "Margherita x1", id = "item"),
        UiElement(1, "TextView", "Total ₹329", id = "total"),
        UiElement(2, "Button", "Place order", id = "place_order", clickable = true),
    )

    // ---- Comparing ----

    @Test
    fun `a comparison across two apps ends with both prices reported, and the notes travelled with it`() = runTest {
        val phone = phoneOf()
        val owner = Owner(true)
        val planner = Script(
            Command.Note("Swiggy: Margherita medium ₹299, delivery fee ₹30, total ₹329"),
            Command.OpenApp("Zomato"),
            Command.Note("Zomato: Margherita medium ₹319, delivery fee not shown, total not shown"),
            Command.Done("Swiggy is ₹329 with delivery, Zomato shows ₹319 before fees, so Swiggy's total is ₹10 above Zomato's item price."),
        )
        val loop = AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { planner })

        loop.submit("Which is cheaper for a margherita pizza, Swiggy or Zomato?")
        advanceUntilIdle()

        assertTrue(owner.said.single().contains("₹329") && owner.said.single().contains("₹319"))
        assertEquals(listOf<Command>(Command.OpenApp("Zomato")), phone.executed)
        // The notes from the first app were in front of the model in the second.
        assertTrue(planner.requests[2].findings.single().startsWith("Swiggy:"))
        // The model was told it was a comparison, from the first look.
        assertTrue(planner.requests.all { it.guidance.contains("Comparing") })
        // No nudge was needed: nothing says "not yet" in anything the model was shown.
        assertTrue(planner.requests.last().history.none { it.contains("not done yet") || it.contains("not yet") })
    }

    @Test
    fun `finishing a comparison with prices and no notes is held back once, then accepted`() = runTest {
        val phone = phoneOf()
        val owner = Owner(true)
        val planner = Script(Command.Done("Swiggy ₹299 and Zomato ₹319."), Command.Done("Swiggy ₹299 and Zomato ₹319."))
        val loop = AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { planner })

        loop.submit("compare a margherita on Swiggy or Zomato")
        advanceUntilIdle()

        assertEquals(2, planner.requests.size)
        assertTrue(planner.requests[1].history.single().contains("note"))
        assertEquals(listOf("Swiggy ₹299 and Zomato ₹319."), owner.said)
    }

    @Test
    fun `the same hold back applies to a travel search, and only to numbers`() = runTest {
        val flights = AppPolicy(pkg = "com.flights", label = "Flights", canType = true)
        val screen = Screen("com.flights", listOf(UiElement(0, "TextView", "Air One 06:10 ₹5,400")))
        val planner = Script(Command.Done("Air One at 06:10 for ₹5,400."), Command.Done("Air One at 06:10 for ₹5,400."))
        val owner = Owner(true)
        AgentLoop(this, Phone(mapOf("com.flights" to screen), "com.flights"), owner, { RunConfig(listOf(flights), dryRun = false) }, { planner })
            .submit("flights Delhi to Mumbai on Friday")
        advanceUntilIdle()
        assertEquals(2, planner.requests.size)

        // A summary with no numbers in it is not held back.
        val plain = Script(Command.Done("I could not find any flights."))
        AgentLoop(this, Phone(mapOf("com.flights" to screen), "com.flights"), Owner(true), { RunConfig(listOf(flights), dryRun = false) }, { plain })
            .submit("flights Delhi to Mumbai on Friday")
        advanceUntilIdle()
        assertEquals(1, plain.requests.size)
    }

    @Test
    fun `an ordinary task that ends with a number is never held back`() = runTest {
        val planner = Script(Command.Done("It is 10:45."))
        val owner = Owner(true)
        AgentLoop(this, phoneOf(), owner, { RunConfig(apps, dryRun = false) }, { planner }).submit("what time does the screen say")
        advanceUntilIdle()
        assertEquals(1, planner.requests.size)
        assertEquals("", planner.requests.single().guidance)
        assertEquals(listOf("It is 10:45."), owner.said)
    }

    @Test
    fun `an order is not held back for its numbers`() = runTest {
        // Only a comparison or a travel search is held back; an order's summary may have its total in it.
        val planner = Script(Command.Done("Total ₹329."))
        AgentLoop(this, phoneOf(), Owner(true), { RunConfig(apps, dryRun = false) }, { planner }).submit("order a margherita on Swiggy")
        advanceUntilIdle()
        assertEquals(1, planner.requests.size)
    }

    @Test
    fun `leaving an app in a comparison without a note is held back once`() = runTest {
        val phone = phoneOf()
        val record = Record()
        val planner = Script(
            Command.OpenApp("Zomato"),   // nothing noted in Swiggy: held back
            Command.OpenApp("Zomato"),   // the model carries on: goes through
            Command.Home,                // nothing noted in Zomato either, but one hold back is all there is
            Command.Done("Could not read prices."),
        )
        val loop = AgentLoop(this, phone, Owner(true), { RunConfig(apps, dryRun = false) }, { planner }, listener = record)

        loop.submit("compare a margherita on Swiggy or Zomato")
        advanceUntilIdle()

        assertEquals(listOf<Command>(Command.OpenApp("Zomato"), Command.Home), phone.executed)
        val held = planner.requests.flatMap { it.history }.filter { it.contains("not done yet") }.distinct()
        assertEquals(1, held.size)
        assertTrue(held.single().contains("leaving Swiggy"))
        assertEquals(1, record.steps.count { it.second.startsWith("held back once") })
    }

    @Test
    fun `a note before leaving is enough, and so is a note in the same reply`() = runTest {
        val phone = phoneOf()
        val planner = Script(Command.Note("Swiggy ₹299"), Command.OpenApp("Zomato"), Command.Note("Zomato ₹319"), Command.Home, Command.Done("Swiggy ₹299, Zomato ₹319."))
        AgentLoop(this, phone, Owner(true), { RunConfig(apps, dryRun = false) }, { planner }).submit("compare a margherita on Swiggy or Zomato")
        advanceUntilIdle()
        assertEquals(listOf<Command>(Command.OpenApp("Zomato"), Command.Home), phone.executed)
        assertTrue(planner.requests.flatMap { it.history }.none { it.contains("not done yet") })

        val batched = object : Planner {
            var turn = 0
            override suspend fun next(request: PlanRequest) =
                if (turn++ == 0) Plan.Next(listOf(Command.Note("Swiggy ₹299"), Command.OpenApp("Zomato")))
                else Plan.Next(Command.Done("Done."))
        }
        val second = phoneOf()
        AgentLoop(this, second, Owner(true), { RunConfig(apps, dryRun = false) }, { batched }).submit("compare a margherita on Swiggy or Zomato")
        advanceUntilIdle()
        assertEquals(listOf<Command>(Command.OpenApp("Zomato")), second.executed)
    }

    @Test
    fun `leaving is only watched in a comparison`() = runTest {
        val phone = phoneOf()
        val planner = Script(Command.OpenApp("Zomato"), Command.Done("Opened."))
        AgentLoop(this, phone, Owner(true), { RunConfig(apps, dryRun = false) }, { planner }).submit("look at what is on the screen and then show Zomato")
        advanceUntilIdle()
        assertEquals(listOf<Command>(Command.OpenApp("Zomato")), phone.executed)
        assertTrue(planner.requests.flatMap { it.history }.none { it.contains("not done yet") })
    }

    // ---- The final button ----

    @Test
    fun `an order that reaches Place order ends in a hand-back, whatever the owner would say`() = runTest {
        for (answer in listOf(true, false)) {
            val phone = Phone(mapOf("com.shop" to checkout), "com.shop")
            val owner = Owner(answer)
            val record = Record()
            val planner = Script(Command.Note("Margherita x1, total ₹329"), Command.Tap(2), Command.Done("should never get here"))
            val loop = AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { planner }, listener = record)

            loop.submit("order a margherita pizza from Shop")
            advanceUntilIdle()

            assertTrue("pressed", phone.executed.isEmpty())
            assertTrue("asked", owner.asked.isEmpty())
            val said = owner.said.single()
            assertTrue(said, said.contains("It's ready") && said.contains("\"Place order\"") && said.contains("yourself"))
            assertTrue(said, said.contains("total ₹329"))
            assertEquals(2, planner.requests.size)  // the note, then the tap; never asked again after it
            assertTrue(record.steps.last().let { it.third == "Handed back" && it.first.contains("Place order") })
            assertEquals(AgentState.Finished(said), loop.state.value)
        }
    }

    @Test
    fun `without notes the hand-back message is the plain one`() = runTest {
        val phone = Phone(mapOf("com.shop" to checkout), "com.shop")
        val owner = Owner(true)
        AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(2)) }).submit("order a margherita pizza from Shop")
        advanceUntilIdle()
        assertEquals("It's ready: the total is on screen. Press \"Place order\" yourself when you're happy.", owner.said.single())
    }

    @Test
    fun `a dry run hands back the same way and touches nothing`() = runTest {
        val phone = Phone(mapOf("com.shop" to checkout), "com.shop")
        val owner = Owner(true)
        AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = true) }, { Script(Command.Tap(2)) }).submit("order a margherita pizza from Shop")
        advanceUntilIdle()
        assertTrue(phone.executed.isEmpty())
        assertTrue(owner.said.single().startsWith("It's ready"))
    }

    @Test
    fun `where paying is blocked the refusal is as before`() = runTest {
        val blocked = shop.copy(blockSensitive = true)
        val phone = Phone(mapOf("com.shop" to checkout), "com.shop")
        val owner = Owner(true)
        val record = Record()
        AgentLoop(this, phone, owner, { RunConfig(listOf(blocked), dryRun = false) }, { Planner { Plan.Next(Command.Tap(2)) } }, listener = record)
            .submit("order a margherita pizza from Shop")
        advanceUntilIdle()
        assertTrue(phone.executed.isEmpty())
        assertTrue(owner.asked.isEmpty())
        assertEquals("I stopped: sending, paying and deleting are blocked for Shop.", owner.said.single())
        assertTrue(record.steps.all { it.third == "Refused" })
    }

    @Test
    fun `a task that is not an errand still hands back a Pay button`() = runTest {
        val screen = shopScreen(UiElement(0, "Button", "Pay now", clickable = true))
        val phone = Phone(mapOf("com.shop" to screen), "com.shop")
        val owner = Owner(true)
        AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(0)) }).submit("pay the electricity bill in the shop app")
        advanceUntilIdle()
        assertTrue(phone.executed.isEmpty())
        assertTrue(owner.asked.isEmpty())
        assertTrue(owner.said.single().contains("\"Pay now\""))
    }

    @Test
    fun `a Send button in a task that is not an errand still asks and runs on yes`() = runTest {
        val screen = shopScreen(UiElement(0, "Button", "Send", clickable = true))
        val phone = Phone(mapOf("com.shop" to screen), "com.shop")
        val owner = Owner(true)
        AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(0), Command.Done("Sent.")) }).submit("tell Mum I'm running late")
        advanceUntilIdle()
        assertEquals(listOf<Command>(Command.Tap(0)), phone.executed)
        assertEquals(1, owner.asked.size)
        assertEquals(listOf("Sent."), owner.said)
    }

    @Test
    fun `a bare Order button asks outside an errand and is handed back inside one`() = runTest {
        val screen = shopScreen(UiElement(0, "Button", "Order", clickable = true), UiElement(1, "TextView", "Total ₹329"))
        // Not an errand: it asks, and runs on yes, as every sensitive button did.
        val plainPhone = Phone(mapOf("com.shop" to screen), "com.shop")
        val plainOwner = Owner(true)
        AgentLoop(this, plainPhone, plainOwner, { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(0)) }).submit("press the button in the shop app")
        advanceUntilIdle()
        assertEquals(listOf<Command>(Command.Tap(0)), plainPhone.executed)
        assertEquals(1, plainOwner.asked.size)
        // An errand: handed back.
        val phone = Phone(mapOf("com.shop" to screen), "com.shop")
        val owner = Owner(true)
        AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(0)) }).submit("order a margherita pizza from Shop")
        advanceUntilIdle()
        assertTrue(phone.executed.isEmpty())
        assertTrue(owner.asked.isEmpty())
        assertTrue(owner.said.single().contains("\"Order\""))
    }

    @Test
    fun `an errand never types into a card, PIN or code field`() = runTest {
        for ((hint, id) in listOf("Card number" to "", "CVV" to "", "Enter UPI PIN" to "", "OTP" to "", "" to "et_cvv", "" to "upi_pin")) {
            val screen = shopScreen(UiElement(0, "EditText", "", hint = hint, id = id, editable = true))
            val phone = Phone(mapOf("com.shop" to screen), "com.shop")
            val owner = Owner(true)
            AgentLoop(this, phone, owner, { RunConfig(apps, dryRun = false) }, { Planner { Plan.Next(Command.Type(0, "4111111111111111")) } })
                .submit("order a margherita pizza from Shop")
            advanceUntilIdle()
            assertTrue("$hint$id", phone.executed.isEmpty())
            assertTrue("$hint$id", owner.asked.isEmpty())
            assertTrue("$hint$id", owner.said.single().startsWith("I stopped"))
        }
    }

    // ---- What the model is told ----

    @Test
    fun `the advice is printed under its own heading, and only for an errand`() {
        val base = PlanRequest("order a pizza", apps, emptyList(), "com.shop", checkout)
        assertFalse(Prompt.user(base).contains("Advice for this kind of errand"))
        val advised = Prompt.user(base.copy(guidance = Errands.guidance(setOf(Errand.ORDER))))
        assertTrue(advised.contains("Advice for this kind of errand:\nOrdering:"))
        // The system prompt does not grow with it: the advice is not in there.
        assertFalse(Prompt.SYSTEM.contains("Comparing: do the same search"))
        assertTrue(Prompt.SYSTEM.contains("finish with done"))
    }

    @Test
    fun `the allowed apps list says paying and booking are the owner's`() {
        val text = Prompt.user(PlanRequest("x", listOf(shop, shop.copy(pkg = "com.bank", label = "Bank", blockSensitive = true)), emptyList(), "com.shop", null))
        assertTrue(text.contains("paying and booking are left to the owner"))
        assertTrue(text.contains("sending, paying and deleting blocked"))
    }

    @Test
    fun `the loop gives the model the advice for what the owner asked`() = runTest {
        val cases = mapOf(
            "order a margherita pizza from Shop" to "Ordering:",
            "book a table for two at 8 at the Shop" to "Booking:",
            "flights Delhi to Mumbai on Friday" to "Travel prices:",
            "what is on the screen" to "",
        )
        for ((request, expected) in cases) {
            val planner = Script(Command.Done("Done."))
            AgentLoop(this, phoneOf(), Owner(true), { RunConfig(apps, dryRun = false) }, { planner }).submit(request)
            advanceUntilIdle()
            val guidance = planner.requests.first().guidance
            if (expected.isEmpty()) assertEquals(request, "", guidance) else assertTrue(request, guidance.contains(expected))
        }
    }

    // ---- Saved routes ----

    private class Memory : RouteStore {
        var text: String? = null
        override fun load() = text
        override fun save(text: String) {
            this.text = text
        }
    }

    /** A shop whose screens change as it is tapped, with names for every control so that a route could be learned. */
    private class Walk(val finalScreen: Screen) : Device {
        // A screen needs at least three named controls to be recognised again (see Fingerprint).
        private val chrome = arrayOf(UiElement(2, "Button", "Menu", id = "menu", clickable = true), UiElement(3, "Button", "Help", id = "help", clickable = true))
        private var at = 0
        val executed = mutableListOf<Command>()
        private val screens = listOf(
            shopScreen(UiElement(0, "Button", "Add to cart", id = "add", clickable = true), UiElement(1, "TextView", "Margherita", id = "name"), *chrome),
            shopScreen(UiElement(0, "Button", "Review cart", id = "review", clickable = true), UiElement(1, "TextView", "Cart", id = "title"), *chrome),
        )
        override fun observe(): Screen = screens.getOrNull(at) ?: finalScreen
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            at++
            return "ok"
        }
    }

    private val review = shopScreen(
        UiElement(0, "TextView", "Total ₹329", id = "total"),
        UiElement(1, "Button", "Place order", id = "place_order", clickable = true),
    )

    @Test
    fun `a task that ended in a hand-back is never learned as a route`() = runTest {
        val book = RouteBook(Memory(), { true })
        repeat(3) {
            val loop = AgentLoop(this, Walk(review), Owner(true), { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(0), Command.Tap(0), Command.Tap(1)) }, routes = book)
            loop.submit("order a margherita pizza from Shop")
            advanceUntilIdle()
            assertTrue((loop.state.value as AgentState.Finished).message.startsWith("It's ready"))
        }
        assertTrue(book.routes.value.isEmpty())
    }

    @Test
    fun `the same steps that ended with a finished task are learned, so the test above proves something`() = runTest {
        val book = RouteBook(Memory(), { true })
        val loop = AgentLoop(this, Walk(review), Owner(true), { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(0), Command.Tap(0), Command.Done("Added the pizza to the cart.")) }, routes = book)
        loop.submit("order a margherita pizza from Shop")
        advanceUntilIdle()
        assertEquals(1, book.routes.value.size)
        // And nothing in what was learned is the final button: the last step never ran, so it was never kept.
        assertTrue(book.routes.value.single().steps.none { it.control?.id == "place_order" })
    }

    @Test
    fun `a hand-back is not told to the owner as a failure and is told to the route book as not learned`() = runTest {
        val book = RouteBook(Memory(), { true })
        val record = Record()
        val loop = AgentLoop(this, Walk(review), Owner(true), { RunConfig(apps, dryRun = false) }, { Script(Command.Tap(0), Command.Tap(0), Command.Tap(1)) }, listener = record, routes = book)
        loop.submit("order a margherita pizza from Shop")
        advanceUntilIdle()
        // Steps before it ran and were allowed; the last is shown as handed back, not refused or failed.
        assertEquals(listOf("Allowed", "Allowed", "Handed back"), record.steps.map { it.third })
        // The route book was not given a finished task, so it says nothing about learning.
        assertTrue(book.notes().isEmpty())
    }
}
