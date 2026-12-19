package dev.kindly.assistant.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** On a locked phone Kindly does nothing, unless the owner allowed the few things that touch no app. */
@OptIn(ExperimentalCoroutinesApi::class)
class LockedTest {
    private val chat = AppPolicy("com.chat", "Chat", canType = true, connection = "whatsapp")
    private val tools = mapOf("reminders" to Reach.ACT, "answers" to Reach.LOOK, "notifications" to Reach.ACT)

    private class LockedPhone : Device {
        val done = mutableListOf<Command>()
        override fun observe() = Screen("com.android.systemui", emptyList())
        override suspend fun execute(command: Command, screen: Screen): String { done += command; return "ok" }
        override fun isLocked() = true
    }

    private class Owner : UserChannel {
        val said = mutableListOf<String>()
        val asked = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean { asked += question; return true }
        override fun say(message: String) { said += message }
    }

    private class Net : Connections {
        val used = mutableListOf<String>()
        override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
            used += "$connection.$action"
            return "ok, done"
        }
    }

    private fun script(vararg steps: Command): Pair<Planner, MutableList<PlanRequest>> {
        val seen = mutableListOf<PlanRequest>()
        val left = steps.toMutableList()
        return Planner { request -> seen += request; Plan.Next(if (left.isEmpty()) Command.Done("Done.") else left.removeAt(0)) } to seen
    }

    private fun config(whileLocked: Boolean, voiceChecked: Boolean = false) =
        RunConfig(listOf(chat), dryRun = false, allowCalls = true, tools = tools, whileLocked = whileLocked, voiceChecked = voiceChecked)

    @Test
    fun `the rules name what may happen on a locked phone, and nothing else`() {
        assertNull(Locked.refusal(Command.Use("reminders", "add_reminder", mapOf("text" to "x")), voiceChecked = false))
        assertNull(Locked.refusal(Command.Use("reminders", "add_note", mapOf("text" to "x")), voiceChecked = false))
        assertNull(Locked.refusal(Command.Use("answers", "search", mapOf("query" to "weather")), voiceChecked = false))
        assertNull(Locked.refusal(Command.Done("ok"), voiceChecked = false))
        // Reading the owner's own things back only for the owner's own voice.
        assertNotNull(Locked.refusal(Command.Use("reminders", "list_reminders"), voiceChecked = false))
        assertNull(Locked.refusal(Command.Use("reminders", "list_reminders"), voiceChecked = true))
        // Deleting asks, and nothing that asks goes ahead on a locked phone.
        assertNotNull(Locked.refusal(Command.Use("reminders", "delete", mapOf("which" to "1")), voiceChecked = true))
        listOf(
            Command.Use("notifications", "list"), Command.Use("whatsapp", "chat", mapOf("to" to "Sam")), Command.Use("calendar", "list_events"),
            Command.OpenApp("Chat"), Command.Tap(0), Command.Type(0, "hi"), Command.Back, Command.Home, Command.Call("Sam"),
            Command.Lookup("home"), Command.Remember("wife", "Priya"), Command.Scroll(Direction.DOWN), Command.PressEnter(),
        ).forEach { assertNotNull(it.toString(), Locked.refusal(it, voiceChecked = true)) }
    }

    @Test
    fun `only the harmless tools are left, and no app`() {
        val locked = Locked.config(config(whileLocked = true))
        assertTrue(locked.policies.isEmpty())
        assertEquals(setOf("reminders", "answers"), locked.connections.keys)
        assertEquals(false, locked.allowCalls)
    }

    @Test
    fun `with the setting off a locked phone is refused as it always was`() = runTest {
        val phone = LockedPhone(); val owner = Owner(); val net = Net()
        val (plan, seen) = script(Command.Use("reminders", "add_reminder", mapOf("text" to "water", "at" to "2030-01-01T10:00")))
        AgentLoop(this, phone, owner, { config(whileLocked = false) }, { plan }, connections = net).submit("remind me to drink water")
        advanceUntilIdle()
        assertEquals("Unlock your phone first, then ask again.", owner.said.single())
        assertTrue(seen.isEmpty() && net.used.isEmpty())
    }

    @Test
    fun `with the setting on a reminder is taken and the web is searched, with no app and no profile shown to the model`() = runTest {
        val phone = LockedPhone(); val owner = Owner(); val net = Net()
        val (plan, seen) = script(
            Command.Use("reminders", "add_reminder", mapOf("text" to "water", "at" to "2030-01-01T10:00")),
            Command.Use("answers", "search", mapOf("query" to "weather tomorrow")),
        )
        AgentLoop(this, phone, owner, { config(whileLocked = true) }, { plan }, connections = net).submit("remind me to drink water and tell me the weather tomorrow")
        advanceUntilIdle()
        assertEquals(listOf("reminders.add_reminder", "answers.search"), net.used)
        assertTrue(owner.asked.isEmpty())
        val first = seen.first()
        assertTrue(first.locked && first.policies.isEmpty() && first.about.isEmpty() && first.lookups.isEmpty() && first.screen == null)
        assertTrue(first.connections.all { it.startsWith("reminders:") || it.startsWith("answers:") })
    }

    @Test
    fun `anything else ends the task with nothing done, whatever the model tries`() = runTest {
        for (attempt in listOf<Command>(
            Command.Use("notifications", "list"), Command.OpenApp("Chat"), Command.Back, Command.Call("Sam"),
            Command.Use("whatsapp", "chat", mapOf("to" to "Sam", "text" to "hi")), Command.Use("reminders", "delete", mapOf("kind" to "reminder", "which" to "1")),
        )) {
            val phone = LockedPhone(); val owner = Owner(); val net = Net()
            val (plan, _) = script(attempt)
            AgentLoop(this, phone, owner, { config(whileLocked = true, voiceChecked = true) }, { plan }, connections = net).submit("do it")
            advanceUntilIdle()
            assertTrue(attempt.toString(), phone.done.isEmpty() && net.used.isEmpty() && owner.asked.isEmpty())
            assertEquals(attempt.toString(), Locked.MESSAGE, owner.said.single())
        }
    }

    @Test
    fun `go back and open an app are not done on a locked phone, though they need no model`() = runTest {
        for (said in listOf("go back", "open Chat", "scroll down")) {
            val phone = LockedPhone(); val owner = Owner()
            val (plan, _) = script(Command.Done("That needs the phone unlocked."))
            AgentLoop(this, phone, owner, { config(whileLocked = true) }, { plan }, connections = Net()).submit(said)
            advanceUntilIdle()
            assertTrue(said, phone.done.isEmpty())
        }
    }

    @Test
    fun `reminders are read back only to the owner's checked voice`() = runTest {
        for (checked in listOf(false, true)) {
            val phone = LockedPhone(); val owner = Owner(); val net = Net()
            val (plan, _) = script(Command.Use("reminders", "list_reminders"))
            AgentLoop(this, phone, owner, { config(whileLocked = true, voiceChecked = checked) }, { plan }, connections = net).submit("what are my reminders")
            advanceUntilIdle()
            assertEquals(if (checked) listOf("reminders.list_reminders") else emptyList(), net.used)
        }
    }

    @Test
    fun `what did I miss is not answered on a locked phone`() = runTest {
        val phone = LockedPhone(); val owner = Owner(); val net = Net()
        val (plan, seen) = script(Command.Use("notifications", "list"))
        AgentLoop(this, phone, owner, { config(whileLocked = true, voiceChecked = true) }, { plan }, connections = net).submit("what did I miss")
        advanceUntilIdle()
        assertEquals(Locked.MESSAGE, owner.said.single())
        assertTrue(seen.isEmpty() && net.used.isEmpty())
    }

    @Test
    fun `with no harmless tool switched on it says so`() = runTest {
        val phone = LockedPhone(); val owner = Owner()
        val (plan, seen) = script()
        AgentLoop(this, phone, owner, { RunConfig(listOf(chat), dryRun = false, tools = mapOf("notifications" to Reach.ACT), whileLocked = true) }, { plan }, connections = Net())
            .submit("remind me to drink water")
        advanceUntilIdle()
        assertEquals(Locked.NOTHING_ON, owner.said.single())
        assertTrue(seen.isEmpty())
    }
}
