package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A shopping session: where it applies, what is done at once, and what is left to the model. */
class ShoppingTest {
    private val amazon = AppPolicy("in.amazon.mShop.android.shopping", "Amazon", shopping = true)
    private val chat = AppPolicy("com.whatsapp", "WhatsApp")

    // ---- where a session applies ----

    @Test
    fun onlyAnAppMarkedForShoppingGetsASession() {
        assertTrue(Shopping.inSession(amazon.pkg, listOf(amazon, chat)))
        assertFalse(Shopping.inSession(chat.pkg, listOf(amazon, chat)))
        assertFalse(Shopping.inSession(null, listOf(amazon)))
    }

    @Test
    fun anAppThatIsNotAllowedNeverGetsASession() {
        assertFalse(Shopping.inSession("com.flipkart.android", listOf(amazon)))
        assertFalse(Shopping.inSession(amazon.pkg, emptyList()))
    }

    @Test
    fun anAppKindlyMayNotTapInGetsNoSession() {
        assertFalse(Shopping.inSession(amazon.pkg, listOf(amazon.copy(canTap = false))))
        assertFalse(Shopping.inSession(amazon.pkg, listOf(amazon.copy(canRead = false))))
    }

    @Test
    fun wellKnownShoppingAppsStartOutMarked() {
        assertTrue(Shopping.isKnown("in.amazon.mShop.android.shopping"))
        assertTrue(Shopping.isKnown("com.flipkart.android"))
        assertFalse(Shopping.isKnown("com.whatsapp"))
        assertFalse(Shopping.isKnown("com.google.android.apps.nbu.paisa.user"))
    }

    @Test
    fun theShoppingWaitIsLongerThanTheUsualOne() {
        assertEquals(20_000, Shopping.WAIT_MILLIS)
        assertEquals(5_000, Shopping.USUAL_WAIT_MILLIS)
    }

    // ---- done at once ----

    @Test
    fun scrollingAndGoingBackAreDoneAtOnce() {
        assertEquals(Command.Scroll(Direction.DOWN), Shopping.quick("scroll down"))
        assertEquals(Command.Scroll(Direction.DOWN), Shopping.quick("Scroll down a bit, please."))
        assertEquals(Command.Scroll(Direction.DOWN), Shopping.quick("show more"))
        assertEquals(Command.Scroll(Direction.DOWN), Shopping.quick("next"))
        assertEquals(Command.Scroll(Direction.UP), Shopping.quick("Scroll up"))
        assertEquals(Command.Scroll(Direction.UP), Shopping.quick("go up"))
        assertEquals(Command.Back, Shopping.quick("go back"))
        assertEquals(Command.Back, Shopping.quick("Kindly, go back"))
    }

    @Test
    fun anythingLongerGoesToTheModel() {
        assertNull(Shopping.quick("scroll down and open the red one"))
        assertNull(Shopping.quick("open the second one"))
        assertNull(Shopping.quick("go back to WhatsApp"))
        assertNull(Shopping.quick("compare with the last one"))
        assertNull(Shopping.quick("buy it"))
        assertNull(Shopping.quick(""))
    }

    // ---- add to cart ----

    @Test
    fun addToCartIsRecognisedOnlyOnItsOwn() {
        assertTrue(Shopping.asksAddToCart("add it to cart"))
        assertTrue(Shopping.asksAddToCart("Add to cart."))
        assertTrue(Shopping.asksAddToCart("please add this one to my cart"))
        assertTrue(Shopping.asksAddToCart("put it in the basket"))
        assertFalse(Shopping.asksAddToCart("add two of the blue ones to cart"))
        assertFalse(Shopping.asksAddToCart("add it to cart and check out"))
        assertFalse(Shopping.asksAddToCart("go to cart"))
        assertFalse(Shopping.asksAddToCart("buy it now"))
    }

    private fun screen(vararg labels: String) =
        Screen(amazon.pkg, labels.mapIndexed { i, l -> UiElement(index = i, role = "Button", text = l, clickable = true) })

    @Test
    fun theOneAddToCartButtonIsFound() {
        assertEquals(2, Shopping.cartButton(screen("Share", "Buy Now", "Add to Cart", "Wish List"))?.index)
        assertEquals(0, Shopping.cartButton(screen("ADD TO BAG"))?.index)
    }

    @Test
    fun onAListWithSeveralTheChoiceIsLeftToTheModel() {
        assertNull(Shopping.cartButton(screen("Add to cart", "Add to cart", "Add to cart")))
    }

    @Test
    fun buyAndPayButtonsAreNeverTakenForAddToCart() {
        assertNull(Shopping.cartButton(screen("Buy Now", "Place your order", "Pay", "Proceed to checkout", "Go to cart")))
    }

    @Test
    fun amazonsAddToBasketIsTheSameButton() {
        assertEquals(1, Shopping.cartButton(screen("Buy Now", "Add to Basket"))?.index)
        assertEquals(0, Shopping.cartButton(screen("Add to Trolley"))?.index)
        assertTrue(Shopping.asksAddToCart("add it to the basket"))
    }

    @Test
    fun theButtonIsChosenOverTheWordsInsideIt() {
        val both = Screen(amazon.pkg, listOf(
            UiElement(index = 0, role = "Button", text = "Add to Basket", clickable = true),
            UiElement(index = 1, role = "TextView", text = "Add to Basket", clickable = false),
        ))
        assertEquals(0, Shopping.cartButton(both)?.index)
        // Only the words are listed: they are pressed, and the phone finds the button around them.
        val words = Screen(amazon.pkg, listOf(UiElement(index = 0, role = "TextView", text = "Add to Basket", clickable = false)))
        assertEquals(0, Shopping.cartButton(words)?.index)
    }

    @Test
    fun aSentenceThatMentionsTheBasketIsNotTheButton() {
        assertNull(Shopping.cartButton(screen("Add to basket to see the delivery date", "Added to Basket", "Basket")))
    }

    // ---- the gate still decides ----

    @Test
    fun aQuickScrollStillNeedsTheAppToAllowTapping() {
        val locked = listOf(amazon.copy(canTap = false))
        assertTrue(SafetyGate.check(Command.Scroll(Direction.DOWN), screen("Result"), locked) is Verdict.Deny)
        assertEquals(Verdict.Allow, SafetyGate.check(Command.Scroll(Direction.DOWN), screen("Result"), listOf(amazon)))
    }

    @Test
    fun addToCartAsksFirstWhenTheAppAsksBeforeEveryStep() {
        val careful = listOf(amazon.copy(confirmEveryStep = true))
        val s = screen("Add to Cart")
        assertTrue(SafetyGate.check(Command.Tap(0), s, careful, errand = true) is Verdict.Confirm)
    }

    @Test
    fun aPayButtonIsNeverAllowedStraightThrough() {
        val s = screen("Place your order")
        assertFalse(SafetyGate.check(Command.Tap(0), s, listOf(amazon), errand = true) == Verdict.Allow)
    }
}
