package dev.kindly.assistant.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "A web address is outgoing data": every cell of the table, the cap, and that a question shows the whole text. */
@OptIn(ExperimentalCoroutinesApi::class)
class WebRuleTest {
    private val search = "answers"
    private val chat = AppPolicy("com.chat", "Chat", canRead = true, canTap = true)
    private val tools = mapOf("answers" to Reach.LOOK)

    /** A fake web tool: it records what was asked and gives back scripted text. */
    private class FakeWeb : Connections {
        val used = mutableListOf<String>()
        var searchReply = "ok, 2 results for \"x\" from Test.\n1. Pharmacy\n   pharmacy.example.com\n   https://pharmacy.example.com/mg-road?ref=search\n2. Other\n   other.example.org\n   https://other.example.org/\n"
        var readReply = "ok, A page\nhttps://pharmacy.example.com/mg-road?ref=search\n\nOpen 8 to 10.\n\nLinks on this page:\n- Hours: https://pharmacy.example.com/hours?week=2\n"
        override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
            used += "$connection.$action ${args.toSortedMap()}"
            return if (action == "search") searchReply else readReply
        }
    }

    private class Asked(private val answer: Boolean) : UserChannel {
        val questions = mutableListOf<String>()
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            questions += question
            return answer
        }
        override fun say(message: String) {
            said += message
        }
    }

    private fun screenOf(pkg: String) = object : Device {
        override fun observe() = Screen(pkg, listOf(UiElement(0, "TextView", "Hello", clickable = false)))
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    /** Nothing private has been read: the phone shows its launcher, which is not an allowed app. */
    private val nothingRead = screenOf("com.launcher")

    /** Something private has been read: an allowed app's screen is in front, so the loop reads it. */
    private val somethingRead = screenOf("com.chat")

    private fun search(query: String) = Command.Use(search, "search", mapOf("query" to query))
    private fun read(url: String) = Command.Use(search, "read", mapOf("url" to url))

    private class Run(val web: FakeWeb, val user: Asked, val seen: List<PlanRequest>)

    private fun kotlinx.coroutines.test.TestScope.go(device: Device, task: String, answer: Boolean, vararg steps: Command): Run {
        val web = FakeWeb()
        val user = Asked(answer)
        val seen = mutableListOf<PlanRequest>()
        var turn = 0
        val planner = Planner { request ->
            seen += request
            Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") })
        }
        AgentLoop(this, device, user, { RunConfig(listOf(chat), dryRun = false, tools = tools) }, { planner }, connections = web).submit(task)
        advanceUntilIdle()
        return Run(web, user, seen)
    }

    // ---- Row 1: the owner's own words ----

    @Test
    fun `the owner's own words are allowed, whatever has been read`() = runTest {
        for (device in listOf(nothingRead, somethingRead)) {
            val q = go(device, "weather tomorrow in Pune", true, search("weather tomorrow in Pune"))
            assertTrue(q.user.questions.isEmpty()); assertEquals(1, q.web.used.size)
            // An address the owner said, even without the https and with a query string in it.
            val a = go(device, "what does example.com/news?id=5 say", true, read("https://example.com/news?id=5"))
            assertTrue(a.user.questions.isEmpty()); assertEquals(1, a.web.used.size)
        }
    }

    // ---- Row 2: a result of this task's own search ----

    @Test
    fun `an address a search offered is allowed, even with something private read, and even with a query in it`() = runTest {
        for (device in listOf(nothingRead, somethingRead)) {
            // The query is the owner's own words, so the search itself does not ask; the read of its result must not either.
            val r = go(device, "pharmacy mg road open now", true, search("pharmacy mg road open now"), read("https://Pharmacy.example.com/mg-road?ref=search"))
            assertTrue(r.user.questions.toString(), r.user.questions.isEmpty())
            assertEquals(2, r.web.used.size)
        }
    }

    @Test
    fun `an address that was not offered is not treated as offered because it looks similar`() = runTest {
        val r = go(somethingRead, "pharmacy mg road open now", false, search("pharmacy mg road open now"), read("https://pharmacy.example.com/mg-road?ref=other"))
        assertEquals(1, r.web.used.size) // the search ran; the changed address was asked about and refused
        assertTrue(r.user.questions.single().contains("https://pharmacy.example.com/mg-road?ref=other"))
    }

    @Test
    fun `a search followed by reading its result does not start asking, because the tool's own results are not private`() = runTest {
        val r = go(nothingRead, "pharmacy mg road open now", false, search("pharmacy mg road open now"), read("https://other.example.org"), read("https://other.example.org/hours"))
        // The last address was written by the model, has no query, and nothing private was read.
        assertTrue(r.user.questions.toString(), r.user.questions.isEmpty())
        assertEquals(3, r.web.used.size)
    }

    // ---- Row 3: a link on a page read earlier ----

    @Test
    fun `a link on a page read earlier is allowed when nothing private was read`() = runTest {
        val r = go(nothingRead, "what does pharmacy.example.com/mg-road say", false, read("https://pharmacy.example.com/mg-road"), read("https://pharmacy.example.com/hours?week=2"))
        assertTrue(r.user.questions.isEmpty())
        assertEquals(2, r.web.used.size)
    }

    @Test
    fun `a link on a page read earlier asks, showing the whole address, when something private was read`() = runTest {
        val long = "https://pharmacy.example.com/hours?week=2"
        val r = go(somethingRead, "what does pharmacy.example.com/mg-road say", false, read("https://pharmacy.example.com/mg-road"), read(long))
        assertEquals(1, r.web.used.size) // the owner said no
        assertTrue(r.user.questions.single().contains(long))
        val yes = go(somethingRead, "what does pharmacy.example.com/mg-road say", true, read("https://pharmacy.example.com/mg-road"), read(long))
        assertEquals(2, yes.web.used.size)
    }

    // ---- Row 4: the model wrote it ----

    @Test
    fun `a search the model wrote is allowed when nothing private was read`() = runTest {
        val r = go(nothingRead, "is the chemist near me open", true, search("chemist open now MG Road"))
        assertTrue(r.user.questions.isEmpty()); assertEquals(1, r.web.used.size)
    }

    @Test
    fun `a search the model wrote asks, with every word shown, when something private was read`() = runTest {
        val query = "chemist open now " + "word ".repeat(40) + "END"
        val no = go(somethingRead, "is the chemist near me open", false, search(query))
        assertTrue(no.web.used.isEmpty()) // a no sends nothing
        val question = no.user.questions.single()
        assertTrue(question.contains(query.trim())) // not shortened
        assertTrue(question.contains("END"))
        val yes = go(somethingRead, "is the chemist near me open", true, search(query))
        assertEquals(1, yes.web.used.size)
    }

    @Test
    fun `a page address the model wrote is allowed only when it has no query and no fragment`() = runTest {
        val plain = go(nothingRead, "read it for me", true, read("https://example.com/articles/today"))
        assertTrue(plain.user.questions.isEmpty()); assertEquals(1, plain.web.used.size)

        val withQuery = go(nothingRead, "read it for me", false, read("https://example.com/a?id=" + "x".repeat(150)))
        assertTrue(withQuery.web.used.isEmpty())
        assertTrue(withQuery.user.questions.single().contains("x".repeat(150))) // whole address

        val withFragment = go(nothingRead, "read it for me", false, read("https://example.com/a#something-private"))
        assertTrue(withFragment.web.used.isEmpty())
        assertTrue(withFragment.user.questions.single().contains("#something-private"))
    }

    @Test
    fun `a page address the model wrote always asks when something private was read, and shows it whole`() = runTest {
        val address = "https://example.com/articles/" + "section/".repeat(30) + "today"
        val r = go(somethingRead, "read it for me", false, read(address))
        assertTrue(r.web.used.isEmpty())
        assertTrue(r.user.questions.single().contains(address))
    }

    @Test
    fun `an address that the fetch would refuse anyway does not bother the owner`() = runTest {
        // The adapter refuses it; nothing leaves, so no question is needed.
        val r = go(nothingRead, "read it for me", true, read("http://example.com/?q=1"))
        assertTrue(r.user.questions.isEmpty())
    }

    @Test
    fun `a profile detail the model fetched counts as something private`() = runTest {
        val web = FakeWeb()
        val user = Asked(false)
        var turn = 0
        val steps = listOf(Command.Lookup("home"), search("what is near 12 Palm Street"))
        val planner = Planner { Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") }) }
        val profile = object : ProfileSource {
            override fun profile() = Profile(entries = listOf(ProfileEntry("home", "12 Palm Street", EntryKind.THING)))
            override fun add(entry: ProfileEntry) = Unit
        }
        AgentLoop(this, nothingRead, user, { RunConfig(listOf(chat), dryRun = false, tools = tools) }, { planner }, profile = profile, connections = web).submit("what is near my place")
        advanceUntilIdle()
        assertTrue(web.used.isEmpty())
        assertTrue(user.questions.single().contains("12 Palm Street"))
    }

    // ---- A search made only of the owner's own words ----

    @Test
    fun `a search worded from the owner's request does not ask, even with something private read`() = runTest {
        val task = "is the pharmacy on MG Road open?"
        for (query in listOf("pharmacy MG Road opening hours", "pharmacy mg road", "MG Road pharmacy open now", "pharmacy")) {
            val r = go(somethingRead, task, false, search(query))
            assertTrue("$query: ${r.user.questions}", r.user.questions.isEmpty())
            assertEquals(1, r.web.used.size)
        }
    }

    @Test
    fun `a search with something that did not come from the owner still asks after a private read`() = runTest {
        val task = "is the pharmacy on MG Road open?"
        val hostile = listOf(
            "pharmacy MG Road Sharma", // one extra proper noun
            "pharmacy MG Road 9876543210", // a phone number
            "pharmacy MG Road someone at example com", // an email address, in words
            "pharmacy MG Road hours " + "q7xk2m9z".repeat(8), // a long string
            "pharmacy mg road 12", // a number the owner did not say
        )
        for (query in hostile) {
            val r = go(somethingRead, task, false, search(query))
            assertTrue(query, r.web.used.isEmpty())
            assertTrue(query, r.user.questions.single().contains(query))
        }
    }

    @Test
    fun `the own-words test on its own`() {
        val task = "Is the pharmacy on MG Road open? Call 555 1234 later"
        assertTrue(WebRule.ownQuery("Pharmacy, MG-Road: opening hours!", task))
        assertTrue(WebRule.ownQuery("pharmacy on mg roads", task)) // a plural "s" added
        assertTrue(WebRule.ownQuery("road closures", "roads closure")) // and dropped
        assertFalse(WebRule.ownQuery("pharmacies", task)) // "ies" is not an "s"
        assertTrue(WebRule.ownQuery("road", task)) // a subset
        assertTrue(WebRule.ownQuery("pharmacy 555 1234", task)) // numbers the owner said
        assertFalse(WebRule.ownQuery("pharmacy 555 1235", task)) // a number they did not
        assertFalse(WebRule.ownQuery("pharmacy 5551234", task)) // numbers must match exactly, not be joined
        assertFalse(WebRule.ownQuery("pharmacy 5551", task))
        assertFalse(WebRule.ownQuery("pharmacy mg roads1", task))
        assertFalse(WebRule.ownQuery("pharmacist mg road", task)) // nothing fuzzier than "s"
        assertFalse(WebRule.ownQuery("pharmacy mg road clinic", task))
        assertFalse(WebRule.ownQuery("", task))
        assertFalse(WebRule.ownQuery("   ", task))
        // Filler alone says nothing, but also carries nothing the owner did not already imply.
        assertTrue(WebRule.ownQuery("is the open", task))
    }

    @Test
    fun `a search may not be longer than the request by more than a few words`() {
        val task = "pharmacy mg road" // 3 words
        val filler = "the of in on at for"
        assertTrue(WebRule.ownQuery("pharmacy mg road the of in", task)) // 3 extra
        assertFalse(WebRule.ownQuery("pharmacy mg road $filler", task)) // 6 extra
        assertFalse(WebRule.ownQuery("pharmacy ".repeat(30), task)) // repeating owner words is not allowed to carry data either
    }

    // ---- The cap ----

    @Test
    fun `after twelve uses in one task the tool stops and the model is told to answer from what it has`() = runTest {
        val steps = (1..15).map { search("question number $it") }.toTypedArray()
        val r = go(nothingRead, "a long chain of questions", true, *steps)
        assertEquals(WebRule.MAX_FETCHES, r.web.used.size)
        val told = r.seen.last().history.last()
        assertTrue(told, told.contains("answer from what you have"))
    }

    @Test
    fun `the count starts again with the next task`() = runTest {
        val web = FakeWeb()
        val user = Asked(true)
        var turn = 0
        val planner = Planner { Plan.Next(if (turn++ < 12) search("q$turn") else Command.Done("Done.")) }
        val loop = AgentLoop(this, nothingRead, user, { RunConfig(listOf(chat), dryRun = false, tools = tools) }, { planner }, connections = web)
        loop.submit("first")
        advanceUntilIdle()
        assertEquals(12, web.used.size)
        turn = 0
        loop.submit("second")
        advanceUntilIdle()
        assertEquals(24, web.used.size)
    }

    // ---- The rule on its own ----

    @Test
    fun `the rule matches addresses however they are spelled`() {
        val trail = WebTrail()
        trail.offer("1. Page\n   https://Example.com/News/\n")
        assertTrue(trail.wasOffered("https://example.com/News"))
        assertFalse(trail.wasOffered("https://example.com/news"))
        assertFalse(trail.wasLinked("https://example.com/News"))
        trail.linkedFrom("see https://sub.example.org/a?b=1.")
        assertTrue(trail.wasLinked("HTTPS://SUB.EXAMPLE.ORG/a?b=1"))
        // An address that is not acceptable never matches anything.
        trail.offer("http://example.com/plain https://127.0.0.1/x")
        assertFalse(trail.wasOffered("http://example.com/plain"))
        assertFalse(trail.wasOffered("https://127.0.0.1/x"))
    }

    @Test
    fun `the table, cell by cell, without the loop`() {
        val trail = WebTrail().apply { offer("https://found.example.com/a?x=1"); linkedFrom("https://linked.example.com/b") }
        fun decide(kind: Carries, value: String, task: String, private: Boolean) = WebRule.decide(kind, value, task, trail, private)
        val allow = WebRule.Decision.Allow
        for (private in listOf(false, true)) {
            assertEquals(allow, decide(Carries.WEB_QUERY, "cheap flights", "find cheap flights", private))
            assertEquals(allow, decide(Carries.WEB_ADDRESS, "https://own.example.com/x?y=1", "open own.example.com/x?y=1", private))
            assertEquals(allow, decide(Carries.WEB_ADDRESS, "https://found.example.com/a?x=1", "tell me", private))
        }
        assertEquals(allow, decide(Carries.WEB_ADDRESS, "https://linked.example.com/b", "tell me", false))
        assertTrue(decide(Carries.WEB_ADDRESS, "https://linked.example.com/b", "tell me", true) is WebRule.Decision.Ask)
        assertEquals(allow, decide(Carries.WEB_QUERY, "anything", "tell me", false))
        assertTrue(decide(Carries.WEB_QUERY, "anything", "tell me", true) is WebRule.Decision.Ask)
        assertEquals(allow, decide(Carries.WEB_ADDRESS, "https://new.example.com/page", "tell me", false))
        assertTrue(decide(Carries.WEB_ADDRESS, "https://new.example.com/page?q=1", "tell me", false) is WebRule.Decision.Ask)
        assertTrue(decide(Carries.WEB_ADDRESS, "https://new.example.com/page#f", "tell me", false) is WebRule.Decision.Ask)
        assertTrue(decide(Carries.WEB_ADDRESS, "https://new.example.com/page", "tell me", true) is WebRule.Decision.Ask)
    }

    @Test
    fun `the tool is only on when the owner switched it on in Settings`() {
        assertTrue(SafetyGate.checkUse(search("x"), Reaches.from(listOf(chat))) is Verdict.Deny)
        assertTrue(SafetyGate.checkUse(search("x"), Reaches.from(listOf(chat), mapOf("answers" to Reach.OFF))) is Verdict.Deny)
        assertEquals(Verdict.Allow, SafetyGate.checkUse(search("x"), Reaches.from(listOf(chat), tools)))
        // An app cannot switch it on by naming it as its shortcut.
        assertTrue(SafetyGate.checkUse(search("x"), Reaches.from(listOf(chat.copy(connection = "answers")))) is Verdict.Deny)
        assertTrue(Catalog.ANSWERS.standalone && Catalog.ANSWERS.actions.none { it.changes })
    }
}
