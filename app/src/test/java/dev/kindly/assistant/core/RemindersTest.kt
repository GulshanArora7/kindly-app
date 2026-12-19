package dev.kindly.assistant.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class RemindersTest {
    private val now = LocalDateTime.of(2026, 12, 18, 10, 0)

    private fun added(keep: Keep, text: String, at: String?) = Reminders.addReminder(keep, text, at, now)

    @Test
    fun `a reminder is added with the time it was given`() {
        val edit = added(Keep(), "call the bank", "2026-12-18T18:00")
        assertTrue(edit.message, edit.ok)
        assertEquals(LocalDateTime.of(2026, 12, 18, 18, 0), edit.keep.reminders.single().at)
        assertEquals(2, edit.keep.next)
    }

    @Test
    fun `a looser time is read, and nonsense is refused`() {
        assertEquals(LocalDateTime.of(2026, 12, 18, 18, 0), Reminders.dateTime("2026-12-18T6pm"))
        assertEquals(LocalDateTime.of(2026, 12, 18, 18, 30), Reminders.dateTime("2026-12-18 18:30"))
        assertNull(Reminders.dateTime("tomorrow"))
        assertTrue(added(Keep(), "x", "tomorrow").message.startsWith("failed:"))
        assertTrue(added(Keep(), "x", null).message.startsWith("failed:"))
    }

    @Test
    fun `a time in the past sends the model back to Now`() {
        val edit = added(Keep(), "rent", "2025-12-19T09:00")
        assertFalse(edit.ok)
        assertTrue(edit.message.contains("Work the date out again from \"Now\""))
        assertTrue(edit.keep.reminders.isEmpty())
        // The minute it is now is fine; a reminder for this very minute is not "in the past".
        assertTrue(added(Keep(), "now", "2026-12-18T10:00").ok)
    }

    @Test
    fun `a date years away is refused`() {
        assertFalse(added(Keep(), "x", "2031-01-01T09:00").ok)
    }

    @Test
    fun `an empty or very long text is refused, with a plain failed result`() {
        assertTrue(added(Keep(), "  ", "2026-12-18T18:00").message.startsWith("failed:"))
        assertTrue(added(Keep(), "a".repeat(Reminders.MAX_TEXT + 1), "2026-12-18T18:00").message.startsWith("failed:"))
        assertTrue(Reminders.addNote(Keep(), "", now).message.startsWith("failed:"))
        assertTrue(Reminders.addNote(Keep(), "b".repeat(Reminders.MAX_TEXT + 1), now).message.startsWith("failed:"))
    }

    @Test
    fun `the cap on reminders drops finished ones first and then refuses`() {
        var keep = Keep()
        repeat(Reminders.MAX_REMINDERS) { keep = added(keep, "r$it", "2026-12-19T09:00").keep }
        assertEquals(Reminders.MAX_REMINDERS, keep.reminders.size)
        val full = added(keep, "one more", "2026-12-19T09:00")
        assertFalse(full.ok)
        assertTrue(full.message.startsWith("failed:"))
        val room = added(Reminders.markDone(keep, 1), "one more", "2026-12-19T09:00")
        assertTrue(room.ok)
        assertEquals(Reminders.MAX_REMINDERS, room.keep.reminders.size)
        assertFalse(room.keep.reminders.any { it.id == 1L })
    }

    @Test
    fun `the cap on notes refuses with a plain failed result`() {
        var keep = Keep()
        repeat(Reminders.MAX_NOTES) { keep = Reminders.addNote(keep, "n$it", now).keep }
        assertTrue(Reminders.addNote(keep, "one more", now).message.startsWith("failed:"))
    }

    @Test
    fun `what masking would hide is not kept`() {
        val note = Reminders.addNote(Keep(), "my card is 4111 1111 1111 1111", now)
        assertFalse(note.keep.notes.single().text.contains("4111"))
        assertTrue(note.message.contains("hidden"))
        val reminder = added(Keep(), "use code 482913 to log in", "2026-12-18T18:00")
        assertFalse(reminder.keep.reminders.single().text.contains("482913"))
    }

    @Test
    fun `numbers stay the same between a list and the done or delete that follows`() {
        var keep = added(Keep(), "later", "2026-12-20T09:00").keep      // 1
        keep = added(keep, "sooner", "2026-12-18T12:00").keep           // 2
        keep = Reminders.addNote(keep, "a note", now).keep               // 3
        val listed = Reminders.list(keep, now)
        assertTrue(listed.indexOf("number 2") < listed.indexOf("number 1"))
        // Something is added and removed in between; the numbers still mean the same items.
        keep = added(keep, "newest", "2026-12-18T11:00").keep           // 4
        keep = Reminders.remove(keep, 4)
        val marked = Reminders.done(keep, "2")
        assertTrue(marked.message, marked.message.contains("sooner"))
        assertTrue(marked.keep.reminders.first { it.id == 2L }.done)
        assertFalse(marked.keep.reminders.first { it.id == 1L }.done)
        // A number is never given twice.
        assertEquals(5, keep.next)
        assertEquals(5L, added(keep, "again", "2026-12-21T09:00").keep.reminders.last().id)
    }

    @Test
    fun `done and delete find the item by its number, in whatever form the model wrote it`() {
        val keep = added(Keep(), "rent", "2026-12-19T09:00").keep
        assertTrue(Reminders.done(keep, "#1").ok)
        assertTrue(Reminders.done(keep, "number 1").ok)
        assertFalse(Reminders.done(keep, "7").ok)
        assertFalse(Reminders.done(keep, "the rent one").ok)
        assertFalse(Reminders.delete(keep, "note", "1").ok)   // number 1 is a reminder, not a note
        assertFalse(Reminders.delete(keep, "something", "1").ok)
        val gone = Reminders.delete(keep, "reminder", "1")
        assertTrue(gone.ok)
        assertTrue(gone.keep.reminders.isEmpty())
    }

    @Test
    fun `the list puts what is coming first, then overdue, then done, and says which is which`() {
        val past = Reminder(1, "overdue one", now.minusHours(2))
        val soon = Reminder(2, "soon one", now.plusHours(1))
        val done = Reminder(3, "done one", now.minusDays(1), done = true)
        val text = Reminders.list(Keep(listOf(past, done, soon), next = 4), now)
        assertTrue(text.indexOf("soon one") < text.indexOf("overdue one"))
        assertTrue(text.indexOf("overdue one") < text.indexOf("done one"))
        assertTrue(text.contains("overdue one") && text.lines().first { it.contains("overdue one") }.contains("(overdue)"))
        assertTrue(text.lines().first { it.contains("done one") }.contains("(done)"))
        assertEquals("ok, there are no reminders", Reminders.list(Keep(), now))
    }

    @Test
    fun `what is due and what waits`() {
        val past = Reminder(1, "past", now.minusMinutes(5))
        val shown = Reminder(2, "shown", now.minusMinutes(5), shown = true)
        val finished = Reminder(3, "finished", now.minusMinutes(5), done = true)
        val soon = Reminder(4, "soon", now.plusMinutes(30))
        val later = Reminder(5, "later", now.plusHours(5))
        val keep = Keep(listOf(later, soon, finished, shown, past), next = 6)
        assertEquals(listOf(1L), Reminders.dueNow(keep, now).map { it.id })
        assertEquals(listOf(4L, 5L), Reminders.waiting(keep, now).map { it.id })
        assertEquals(now.plusMinutes(30), Reminders.waiting(keep, now).firstOrNull()?.at)
        assertNull(Reminders.waiting(Keep(listOf(finished, shown)), now).firstOrNull()?.at)
    }

    @Test
    fun `snoozing sets it ten minutes on and due again, and leaves a done one alone`() {
        val keep = Keep(listOf(Reminder(1, "x", now.minusMinutes(1), shown = true), Reminder(2, "y", now, done = true)), next = 3)
        val later = Reminders.snooze(keep, 1, now)
        assertEquals(now.plusMinutes(10), later.reminders.first { it.id == 1L }.at)
        assertFalse(later.reminders.first { it.id == 1L }.shown)
        assertEquals(keep.reminders.first { it.id == 2L }, Reminders.snooze(keep, 2, now).reminders.first { it.id == 2L })
    }

    @Test
    fun `notes are found by the words asked about, best match first, and the recent ones when nothing is asked`() {
        val notes = listOf(
            Note(1, "plumber is called Raj, phone in contacts", now.minusDays(3)),
            Note(2, "wifi password hint is the dog's name", now.minusDays(2)),
            Note(3, "ask the plumber about the boiler", now.minusDays(1)),
        )
        assertEquals(listOf(3L, 1L), Reminders.findNotes(notes, "what did I note about the plumber?").map { it.id })
        assertEquals(listOf(2L), Reminders.findNotes(notes, "wifi").map { it.id })
        assertEquals(listOf(3L, 2L, 1L), Reminders.findNotes(notes, null).map { it.id })
        assertTrue(Reminders.findNotes(notes, "electrician").isEmpty())
        assertEquals("ok, no notes mention that", Reminders.notesResult(notes, "electrician"))
    }

    // ---- The loop ----

    /** A fake phone holding what the real one would keep, so "delete" can be looked up before it is asked about. */
    private class Recording(val keep: Keep = Keep()) : Connections {
        val used = mutableListOf<String>()
        override suspend fun describe(connection: String, action: String, args: Map<String, String>): CallDetail? =
            if (connection == "reminders" && action == "delete") Reminders.describeDelete(keep, args["kind"], args["which"], LocalDateTime.of(2026, 12, 18, 10, 0)) else null
        override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
            used += "$connection.$action"
            return "ok"
        }
    }

    private class Asked(private val answer: Boolean) : UserChannel {
        val questions = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            questions += question
            return answer
        }
        override fun say(message: String) = Unit
    }

    private val home = object : Device {
        override fun observe() = Screen("com.launcher", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    private fun planner(vararg steps: Command): Planner {
        var turn = 0
        return Planner { Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") }) }
    }

    private fun loop(scope: kotlinx.coroutines.CoroutineScope, user: UserChannel, connections: Connections, vararg steps: Command) =
        AgentLoop(scope, home, user, { RunConfig(emptyList(), dryRun = false, tools = mapOf("reminders" to Reach.ACT)) }, { planner(*steps) }, connections = connections)

    private val kept = Keep(
        reminders = listOf(
            Reminder(3, "call the bank", LocalDateTime.of(2026, 12, 18, 18, 0)),
            Reminder(4, "dentist", LocalDateTime.of(2026, 12, 19, 9, 30)),
            Reminder(5, "pay rent", LocalDateTime.of(2027, 1, 2, 9, 0)),
        ),
        notes = listOf(Note(6, "plumber comes Tuesday", now.minusDays(1))),
        next = 7,
    )

    @Test
    fun `a reminder that came due while notifications were not allowed stays due, and is shown once they are`() {
        val keep = Keep(reminders = listOf(Reminder(1, "call the bank", now.minusMinutes(5))), next = 2)
        assertEquals(listOf(1L), Reminders.dueNow(keep, now).map { it.id })

        // Not permitted: nothing changes, so it is not lost, and it reads as overdue.
        val waiting = Reminders.afterDue(keep, 1, mayNotify = false)
        assertEquals(keep, waiting)
        assertFalse(waiting.reminders.single().shown)
        assertEquals(listOf(1L), Reminders.dueNow(waiting, now.plusMinutes(30)).map { it.id })
        assertTrue(Reminders.list(waiting, now).contains("(overdue)"))
        assertTrue(Reminders.waiting(waiting, now).isEmpty()) // no alarm to set for it either; it is due, not waiting

        // Once permission is given it is shown, and only once.
        val shown = Reminders.afterDue(waiting, 1, mayNotify = true)
        assertTrue(shown.reminders.single().shown)
        assertTrue(Reminders.dueNow(shown, now).isEmpty())
    }

    @Test
    fun `adding a reminder runs without a question`() = runTest {
        val connections = Recording()
        val user = Asked(true)
        loop(this, user, connections, Command.Use("reminders", "add_reminder", mapOf("text" to "call the bank", "at" to "2026-12-18T18:00")))
            .submit("remind me at 6 to call the bank")
        advanceUntilIdle()
        assertEquals(listOf("reminders.add_reminder"), connections.used)
        assertTrue(user.questions.isEmpty())
    }

    @Test
    fun `deleting asks first, and on a no nothing is deleted`() = runTest {
        val connections = Recording(kept)
        val user = Asked(false)
        loop(this, user, connections, Command.Use("reminders", "delete", mapOf("kind" to "reminder", "which" to "3")))
            .submit("delete that reminder")
        advanceUntilIdle()
        assertTrue(connections.used.isEmpty())
        assertEquals(1, user.questions.size)
        assertTrue(user.questions.single().contains("delete"))
    }

    @Test
    fun `deleting goes ahead on a yes`() = runTest {
        val connections = Recording(kept)
        loop(this, Asked(true), connections, Command.Use("reminders", "delete", mapOf("kind" to "reminder", "which" to "3")))
            .submit("delete that reminder")
        advanceUntilIdle()
        assertEquals(listOf("reminders.delete"), connections.used)
    }

    @Test
    fun `the delete question shows the reminder or note itself, read from storage`() = runTest {
        suspend fun asked(args: Map<String, String>): String {
            val user = Asked(false)
            loop(this, user, Recording(kept), Command.Use("reminders", "delete", args)).submit("delete it")
            advanceUntilIdle()
            return user.questions.single()
        }
        assertEquals("Should I delete the reminder \"call the bank\" (today 18:00)?", asked(mapOf("kind" to "reminder", "which" to "3")))
        assertEquals("Should I delete the reminder \"dentist\" (tomorrow 09:30)?", asked(mapOf("kind" to "reminder", "which" to "#4")))
        assertEquals("Should I delete the reminder \"pay rent\" (Sat 2 Jan 2027 09:00)?", asked(mapOf("kind" to "Reminder", "which" to "5")))
        assertEquals("Should I delete the note \"plumber comes Tuesday\"?", asked(mapOf("kind" to "note", "which" to "6")))
    }

    @Test
    fun `deleting a number that does not exist is reported to the planner without asking`() = runTest {
        val connections = Recording(kept)
        val user = Asked(true)
        val seen = mutableListOf<PlanRequest>()
        var turn = 0
        val steps = listOf<Command>(Command.Use("reminders", "delete", mapOf("kind" to "reminder", "which" to "99")))
        val planner = Planner { request -> seen += request; Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") }) }
        AgentLoop(this, home, user, { RunConfig(emptyList(), dryRun = false, tools = mapOf("reminders" to Reach.ACT)) }, { planner }, connections = connections).submit("delete number 99")
        advanceUntilIdle()
        assertTrue(user.questions.isEmpty())
        assertTrue(connections.used.isEmpty())
        assertTrue(seen.last().history.last(), seen.last().history.last().contains("there is no reminder number 99"))
        // A note number given as a reminder does not match either: the kinds are kept apart.
        assertTrue(Reminders.describeDelete(kept, "reminder", "6", now).problem.isNotBlank())
        assertTrue(Reminders.describeDelete(kept, "note", "3", now).problem.isNotBlank())
        assertTrue(Reminders.describeDelete(kept, "thing", "3", now).problem.isNotBlank())
    }

    @Test
    fun `look only can read reminders but not change them`() {
        val look = mapOf("reminders" to Reach.LOOK)
        assertEquals(Verdict.Allow, SafetyGate.checkUse(Command.Use("reminders", "list_reminders"), look))
        assertEquals(Verdict.Allow, SafetyGate.checkUse(Command.Use("reminders", "find_notes"), look))
        assertTrue(SafetyGate.checkUse(Command.Use("reminders", "add_note", mapOf("text" to "x")), look) is Verdict.Deny)
        assertTrue(SafetyGate.checkUse(Command.Use("reminders", "delete"), look) is Verdict.Deny)
        assertTrue(SafetyGate.checkUse(Command.Use("reminders", "list_reminders"), emptyMap()) is Verdict.Deny)
    }

    @Test
    fun `reminders are a phone tool in the catalogue`() {
        assertTrue(Catalog.TOOLS.any { it.id == "reminders" })
        val tool = Catalog.REMINDERS
        assertTrue(tool.standalone)
        assertEquals(setOf("add_reminder", "list_reminders", "done", "add_note", "find_notes", "delete"), tool.actions.map { it.name }.toSet())
        assertTrue(tool.action("delete")!!.asks)
        assertFalse(tool.action("add_reminder")!!.asks)
        assertFalse(tool.action("add_note")!!.asks)
        assertFalse(tool.action("done")!!.asks)
        assertFalse(tool.action("list_reminders")!!.changes)
        assertFalse(tool.action("find_notes")!!.changes)
    }
}
