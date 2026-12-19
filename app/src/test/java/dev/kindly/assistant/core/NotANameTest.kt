package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The exact-name rule is for people and chats: "Sam" is not "Sam Office". It must not take a word
 * that says what to do for a name, or a search box cannot be tapped.
 */
class NotANameTest {
    private fun el(index: Int, text: String, editable: Boolean = false) = UiElement(index, "View", text, clickable = true, editable = editable)

    @Test
    fun `a search box may be tapped although a button called Search is also on screen`() {
        val box = el(1, "Search or ask a question", editable = true)
        val screen = Screen("com.shop", listOf(el(0, "Search"), box, el(2, "Cart")))
        assertNull(Names.exactInstead("search for running shoes on the shop", screen, box))
    }

    @Test
    fun `other words for what to do are not names either`() {
        val screen = Screen("com.shop", listOf(el(0, "Order"), el(1, "Order again from Pizza Place"), el(2, "Call"), el(3, "Call back later")))
        assertNull(Names.exactInstead("order a pizza", screen, screen.element(1)!!))
        assertNull(Names.exactInstead("call the shop", screen, screen.element(3)!!))
    }

    @Test
    fun `a person's name is still held to exactly`() {
        val screen = Screen("com.chat", listOf(el(0, "Sam"), el(1, "Sam Office")))
        assertEquals(0, Names.exactInstead("message Sam that I am late", screen, screen.element(1)!!)?.index)
    }
}
