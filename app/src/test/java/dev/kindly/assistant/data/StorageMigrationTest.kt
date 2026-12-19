package dev.kindly.assistant.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.core.Keep
import dev.kindly.assistant.core.Reach
import dev.kindly.assistant.core.Trigger
import dev.kindly.assistant.core.Triggers
import dev.kindly.assistant.core.routes.RouteCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the new version finds on a phone that last ran the old one, or that holds damaged files.
 * The answer must always be "nothing" or "the safe value", never a crash and never more room.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StorageMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Before
    fun clean() {
        prefs.edit().clear().commit()
        context.getSharedPreferences("keep", Context.MODE_PRIVATE).edit().clear().commit()
    }

    // ---- Settings written before there were tools, triggers, web answers ----

    @Test
    fun `settings from the old version load with every tool off and no triggers`() {
        prefs.edit().putString("provider", "OPENAI").putBoolean("dry_run", false).commit()
        val settings = Settings(context)
        assertTrue(settings.toolReaches().isEmpty())
        Catalog.TOOLS.forEach { assertEquals(Reach.OFF, settings.toolReach(it.id)) }
        assertTrue(settings.triggers().isEmpty())
        assertFalse(settings.searchUsesBrave)
        assertEquals("", settings.searchKey)
    }

    @Test
    fun `a tool setting that is not a reach reads as off`() {
        prefs.edit().putString("tool_notifications", "GODMODE").putString("tool_reminders", "").putString("tool_answers", "act").commit()
        val settings = Settings(context)
        // Names are exact: lower case "act" is not "ACT". In doubt, off.
        assertTrue(settings.toolReaches().toString(), settings.toolReaches().isEmpty())
    }

    @Test
    fun `a stored setting for a tool that no longer exists is ignored`() {
        prefs.edit().putString("tool_telepathy", "ACT").putString("tool_reminders", "LOOK").commit()
        assertEquals(mapOf("reminders" to Reach.LOOK), Settings(context).toolReaches())
    }

    @Test
    fun `a switch for something that is not a tool cannot be raised through the stored settings`() {
        // A shortcut that belongs to an app (the calendar) must not be switched on as a tool, whatever is stored.
        prefs.edit().putString("tool_calendar", "ACT").commit()
        assertTrue(Settings(context).toolReaches().isEmpty())
    }

    // ---- Triggers ----

    @Test
    fun `damaged trigger storage gives no triggers and does not crash`() {
        for (junk in listOf("", "{oops", "[1,2,3]", "null", "[{\"id\":1}]", "[{\"id\":\"x\",\"pkg\":\"p\",\"text\":\"t\"}]", "\u0000\u0001")) {
            prefs.edit().putString("triggers", junk).commit()
            assertTrue("'$junk' gave ${Settings(context).triggers()}", Settings(context).triggers().isEmpty())
        }
    }

    @Test
    fun `a trigger stored without its optional parts keeps the cautious defaults`() {
        // The sender is written explicitly (blank means anyone, on purpose); the app name and askFirst may be absent.
        prefs.edit().putString("triggers", """[{"id":5,"pkg":"com.chat","sender":"","text":"Read me the message","enabled":true}]""").commit()
        val t = Settings(context).triggers().single()
        assertEquals("", t.sender)
        assertEquals("", t.app)
        // Asking first is the safer reading, and it is what a missing value means.
        assertTrue(t.askFirst)
    }

    private fun good(id: Int, sender: String = "Mum") =
        """{"id":$id,"pkg":"com.chat","app":"Chat","sender":"$sender","text":"Read it","enabled":true,"askFirst":true}"""

    @Test
    fun `one damaged trigger is dropped and the good ones beside it are kept`() {
        for (bad in listOf("7", "null", "\"x\"", "[]", "{}", """{"id":"x","pkg":"p","sender":"","text":"t","enabled":true}""",
            """{"id":9,"pkg":"com.chat","sender":"Mum","text":null,"enabled":true}""", """{"id":9,"pkg":"","sender":"Mum","text":"t","enabled":true}""")) {
            prefs.edit().putString("triggers", "[${good(1)},$bad,${good(3, "Dad")}]").commit()
            assertEquals("'$bad'", listOf(1L, 3L), Settings(context).triggers().map { it.id })
        }
    }

    @Test
    fun `a trigger missing its sender is dropped and never widened to anyone`() {
        for (broken in listOf(
            """{"id":2,"pkg":"com.chat","text":"Read it","enabled":true}""",
            """{"id":2,"pkg":"com.chat","sender":null,"text":"Read it","enabled":true}""",
            """{"id":2,"pkg":"com.chat","sender":5,"text":"Read it","enabled":true}""",
        )) {
            prefs.edit().putString("triggers", "[${good(1)},$broken]").commit()
            val kept = Settings(context).triggers()
            assertEquals("'$broken'", listOf(1L), kept.map { it.id })
            assertTrue(kept.none { it.sender.isBlank() })
        }
    }

    @Test
    fun `a trigger missing its on or off switch is dropped`() {
        prefs.edit().putString("triggers", """[{"id":2,"pkg":"com.chat","sender":"Mum","text":"Read it"}]""").commit()
        assertTrue(Settings(context).triggers().isEmpty())
    }

    @Test
    fun `triggers written and read back are the same, including right-to-left and accented names`() {
        val list = listOf(
            Trigger(1, "com.chat", "Chat", "أمي", "اقرأ لي الرسالة"),
            Trigger(2, "com.chat", "Chat", "José Núñez", "Lee el mensaje", enabled = false, askFirst = false),
        )
        Settings(context).saveTriggers(list)
        assertEquals(list, Settings(context).triggers())
        assertEquals(list, Triggers.fromJson(Triggers.toJson(list)))
    }

    // ---- Saved routes ----

    @Test
    fun `damaged route storage gives no routes and does not crash`() {
        for (junk in listOf(null, "", "   ", "{oops", "[", "{}", "[1,2]", "[{}]", "\u0000")) {
            assertTrue("'$junk'", RouteCodec.decode(junk).isEmpty())
        }
    }

    @Test
    fun `one damaged route is dropped and the good one beside it is kept`() {
        val good = """{"app":"com.chat","at":1,"skeleton":["w:message","b:1"],"versions":{"com.chat":3},"steps":[]}"""
        val routes = RouteCodec.decode("""[{"app":"x"}, $good, 7]""")
        assertEquals(1, routes.size)
        assertEquals("com.chat", routes.single().app)
    }

    @Test
    fun `a route saved before there was a trial state loads as on trial`() {
        val old = """[{"app":"com.chat","at":1,"skeleton":["w:message","b:1"],"versions":{},"steps":[]}]"""
        assertFalse(RouteCodec.decode(old).single().trusted)
    }

    @Test
    fun `a route with an unknown kind of step is dropped, not guessed at`() {
        val future = """[{"app":"com.chat","at":1,"skeleton":["w:a","b:1"],"versions":{},"steps":[{"kind":"TELEPORT","pkg":"","fp":[],"ask":false,"risky":false,"connection":"","action":"","args":{}}]}]"""
        assertTrue(RouteCodec.decode(future).isEmpty())
    }

    // ---- How long Kindly waits while the owner speaks ----

    @Test
    fun `the waiting setting is normal until chosen, and a damaged value reads as normal`() {
        assertEquals(dev.kindly.assistant.core.Patience.NORMAL, Settings(context).patience)
        prefs.edit().putString("patience", "forever").commit()
        assertEquals(dev.kindly.assistant.core.Patience.NORMAL, Settings(context).patience)
    }

    @Test
    fun `the waiting setting is kept`() {
        for (level in dev.kindly.assistant.core.Patience.entries) {
            Settings(context).patience = level
            assertEquals(level, Settings(context).patience)
        }
    }

    // ---- Reminders and notes ----

    private val sealed = { s: String -> "s:$s" }
    private val unsealed = { s: String -> s.removePrefix("s:") }

    private fun keep(raw: String) = context.getSharedPreferences("keep", Context.MODE_PRIVATE).edit().putString("keep", "s:$raw").commit()

    @Test
    fun `reminders with the wrong shape give nothing and do not crash`() {
        for (junk in listOf("[]", "{}", """{"reminders":"x"}""", """{"reminders":[1,2],"notes":[null]}""", "not json")) {
            keep(junk)
            assertEquals("'$junk'", Keep(), ReminderStore(context, sealed, unsealed).load())
        }
    }

    @Test
    fun `a reminder with a damaged time is dropped and the others are kept`() {
        keep("""{"next":4,"reminders":[{"id":1,"text":"bad","at":"tomorrow-ish"},{"id":2,"text":"good","at":"2030-01-01T10:00"}],"notes":[{"id":3,"text":"n","made":"???"}]}""")
        val back = ReminderStore(context, sealed, unsealed).load()
        assertEquals(listOf("good"), back.reminders.map { it.text })
        assertTrue(back.notes.isEmpty())
        assertEquals(4L, back.next)
    }

    @Test
    fun `one damaged reminder or note is skipped even when it is not an object`() {
        keep("""{"next":9,"reminders":[3,{"id":1,"text":"first","at":"2030-01-01T10:00"},"x",null,{"id":2,"text":"second","at":"2030-01-02T10:00"}],""" +
            """"notes":[[],{"id":5,"text":"kept","made":"2030-01-01T08:00"},7,{"id":6,"text":"no time"}]}""")
        val back = ReminderStore(context, sealed, unsealed).load()
        assertEquals(listOf("first", "second"), back.reminders.map { it.text })
        assertEquals(listOf("kept"), back.notes.map { it.text })
        assertEquals(9L, back.next)
    }

    @Test
    fun `a stored next number below one is lifted so a number is never zero or negative`() {
        keep("""{"next":-5,"reminders":[],"notes":[]}""")
        assertEquals(1L, ReminderStore(context, sealed, unsealed).load().next)
    }

    @Test
    fun `reminders in other scripts survive being stored`() {
        val store = ReminderStore(context, sealed, unsealed)
        val now = java.time.LocalDateTime.of(2030, 1, 1, 8, 0)
        store.update { k -> dev.kindly.assistant.core.Reminders.addReminder(k, "दवाई लेनी है 💊", "2030-01-01T09:00", now).let { it.keep to it } }
        assertEquals("दवाई लेनी है 💊", ReminderStore(context, sealed, unsealed).load().reminders.single().text)
    }
}
