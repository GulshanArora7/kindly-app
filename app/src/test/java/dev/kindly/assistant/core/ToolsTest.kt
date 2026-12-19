package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone tools are switched on in Settings and nowhere else. */
class ToolsTest {
    @Test
    fun `a shortcut that belongs to an app cannot be switched on as a tool`() {
        // The calendar shortcut exists only for an allowed calendar app. A stored tool setting must not open it.
        assertTrue(Reaches.from(emptyList(), mapOf("calendar" to Reach.ACT)).isEmpty())
        assertTrue(SafetyGate.checkUse(Command.Use("calendar", "list_events"), RunConfig(emptyList(), dryRun = false, tools = mapOf("calendar" to Reach.ACT)).connections) is Verdict.Deny)
    }

    @Test
    fun `an unknown tool or one that is off gives nothing`() {
        assertTrue(Reaches.from(emptyList(), mapOf("no_such_tool" to Reach.ACT)).isEmpty())
        Catalog.TOOLS.forEach { tool -> assertTrue(Reaches.from(emptyList(), mapOf(tool.id to Reach.OFF)).isEmpty()) }
    }

    @Test
    fun `an app cannot switch a tool on by naming it as its shortcut`() {
        Catalog.TOOLS.forEach { tool ->
            val app = AppPolicy("com.example", "Example", canType = true, connection = tool.id)
            assertEquals(emptyMap<String, Reach>(), Reaches.from(listOf(app)))
        }
    }

    @Test
    fun `tools sit beside the shortcuts of allowed apps`() {
        val calendar = AppPolicy("com.cal", "Calendar", connection = "calendar")
        val reach = Reaches.from(listOf(calendar), Catalog.TOOLS.associate { it.id to Reach.LOOK })
        assertEquals(Reach.ACT, reach["calendar"])
        Catalog.TOOLS.forEach { assertEquals(Reach.LOOK, reach[it.id]) }
    }

    @Test
    fun `with web answers on, the browser's search says it is only for when the owner asks for the browser`() {
        val browserOnly = Catalog.describe(mapOf("web" to Reach.ACT)).single()
        assertTrue(browserOnly.contains("search {") && !browserOnly.contains("only when the owner asks for the browser"))

        val both = Catalog.describe(mapOf("web" to Reach.ACT, "answers" to Reach.LOOK))
        val browser = both.single { it.startsWith("web:") }
        // Still there, so "search for it in Chrome" has its one-step route, but no longer in the same words.
        assertTrue(browser.contains("search {") && browser.contains("only when the owner asks for the browser"))
        assertTrue(both.single { it.startsWith("answers:") }.contains("search {"))
    }
}
