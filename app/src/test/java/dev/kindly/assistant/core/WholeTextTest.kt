package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every question that asks before words are typed, sent or opened shows all of those words, not a cut of them. */
class WholeTextTest {
    private val app = AppPolicy(pkg = "com.chat", label = "Chat", canRead = true, canTap = true, canType = true)
    private val field = UiElement(0, "EditText", "", editable = true)
    private val long = "I am on my way. " + "The door code is in the tail of this long message. ".repeat(8) + "THE VERY END"

    private fun question(command: Command, readApps: Set<String> = setOf("com.notes")): String =
        (SafetyGate.check(command, Screen("com.chat", listOf(field)), listOf(app), readApps = readApps) as Verdict.Confirm).question

    @Test
    fun `typing after reading in another app shows the whole text`() {
        assertTrue(long.length > 400)
        assertTrue(question(Command.Type(0, long)).contains(long))
    }

    @Test
    fun `a risky type step shows the whole text`() {
        assertTrue(question(Command.Type(0, long, risky = true), readApps = emptySet()).contains(long))
    }

    @Test
    fun `a short text is shown as it is`() {
        assertEquals("Should I type \"hi\" in Chat? It may include something read in another app.", question(Command.Type(0, "hi")))
    }

    @Test
    fun `the calendar question shows the whole title and place`() {
        val q = Asking.about(Command.Use("calendar", "create_event", mapOf("title" to long, "start" to "2026-12-17T15:00", "location" to long)), "Should I add an event?")
        assertEquals(2, q.split(long).size - 1)
    }

    @Test
    fun `a web page address is never cut`() {
        val url = "https://example.com/" + "a".repeat(300) + "?token=THE-END"
        assertTrue(Asking.about(Command.Use("web", "open", mapOf("url" to url)), "Should I open it?").contains(url))
    }

    @Test
    fun `any other shortcut shows every detail it will carry out`() {
        val q = Asking.about(Command.Use("messages", "send", mapOf("to" to "Mum", "text" to long)), "Should I send a message?")
        assertTrue(q.contains("text: $long"))
    }
}
