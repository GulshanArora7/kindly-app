package dev.kindly.assistant.core.routes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** How a route's skeleton reads to the owner. Display only: the stored skeleton does not change. */
class RouteWordsTest {
    private fun w(vararg words: String) = words.map { Part.Word(it) }
    private fun route(parts: List<Part>) = Route("com.chat", parts, emptyList(), emptyMap(), 1)

    @Test
    fun `a blank after message reads as someone and the last blank as something`() {
        val parts = listOf(Part.Word("message"), Part.Blank(1), Part.Word("on"), Part.Word("chat"), Part.Word("that"), Part.Blank(2))
        assertEquals("message someone on chat that something", Skeleton.plain(parts))
    }

    @Test
    fun `every person cue makes a blank someone`() {
        for (cue in listOf("message", "call", "text", "tell", "to", "reply", "email", "ask")) {
            assertEquals("$cue someone", Skeleton.plain(w(cue) + Part.Blank(1)))
        }
    }

    @Test
    fun `reply to reads as someone through the word to`() {
        assertEquals("reply to someone saying something", Skeleton.plain(w("reply", "to") + Part.Blank(1) + w("saying") + Part.Blank(2)))
    }

    @Test
    fun `other blanks read as something, including one at the start`() {
        assertEquals("something", Skeleton.plain(listOf(Part.Blank(1))))
        assertEquals("search for something on maps", Skeleton.plain(w("search", "for") + Part.Blank(1) + w("on", "maps")))
        assertEquals("open something", Skeleton.plain(w("open") + Part.Blank(1)))
    }

    @Test
    fun `two blanks in a row are each judged by the word before them`() {
        assertEquals("call someone something", Skeleton.plain(w("call") + Part.Blank(1) + Part.Blank(2)))
    }

    @Test
    fun `no blank number ever reaches the owner`() {
        val text = Skeleton.plain(listOf(Part.Word("message"), Part.Blank(1), Part.Blank(12)))
        assertFalse(text.contains("⟨"))
    }

    @Test
    fun `the route keeps its stored skeleton and key`() {
        val r = route(listOf(Part.Word("message"), Part.Blank(1), Part.Word("on"), Part.Word("chat")))
        assertEquals("message ⟨1⟩ on chat", r.skeletonText)
        assertEquals("com.chat|message ⟨1⟩ on chat", r.key)
        assertEquals("message someone on chat", r.readable)
    }
}
