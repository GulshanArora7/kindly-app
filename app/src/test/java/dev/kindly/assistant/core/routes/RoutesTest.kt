package dev.kindly.assistant.core.routes

import dev.kindly.assistant.core.AgentLoop
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.Command
import dev.kindly.assistant.core.Device
import dev.kindly.assistant.core.Meter
import dev.kindly.assistant.core.Names
import dev.kindly.assistant.core.Plan
import dev.kindly.assistant.core.PlanRequest
import dev.kindly.assistant.core.Planner
import dev.kindly.assistant.core.RunConfig
import dev.kindly.assistant.core.RunInfo
import dev.kindly.assistant.core.RunListener
import dev.kindly.assistant.core.Screen
import dev.kindly.assistant.core.UiElement
import dev.kindly.assistant.core.UserChannel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// A small chat app: a launcher, a list of people, and a chat with a message box and a send button.

private class ChatApp {
    var page = "launcher"
    var contact = ""
    var typed = ""
    var named = true
    var renamed = false
    var rows = listOf("Mum", "Dad", "Sam Office", "Sam")
    var version = 1L
    val executed = mutableListOf<Command>()
    val tapped = mutableListOf<String>()
    val typedLog = mutableListOf<String>()
    var sent = 0

    private fun id(name: String) = if (!named) "" else if (renamed) "${name}_v2" else name

    fun screen(): Screen = when (page) {
        "launcher" -> Screen("com.launcher", listOf(UiElement(0, "TextView", "Home")))
        "list" -> Screen(
            "com.chat",
            buildList {
                add(UiElement(0, "ImageButton", "Search", id = id("search"), clickable = true))
                add(UiElement(1, "ImageButton", "Menu", id = id("menu"), clickable = true))
                rows.forEach { add(UiElement(size, "TextView", it, id = id("contact_name"), clickable = true)) }
                add(UiElement(size, "ImageButton", "New chat", id = id("fab"), clickable = true))
            },
        )
        else -> Screen(
            "com.chat",
            listOf(
                UiElement(0, "ImageButton", "Back", id = id("back"), clickable = true),
                UiElement(1, "EditText", typed, hint = "Message", id = id("entry"), editable = true),
                UiElement(2, "ImageButton", "Attach", id = id("attach"), clickable = true),
                UiElement(3, "ImageButton", "Emoji", id = id("emoji"), clickable = true),
                UiElement(4, "ImageButton", "Send message", id = id("send_button"), clickable = true),
                UiElement(5, "TextView", "Chat with $contact"),
            ),
        )
    }
}

private class ChatDevice(val app: ChatApp) : Device {
    override fun observe() = app.screen()
    override fun appVersion(pkg: String) = if (pkg == "com.chat") app.version else 0L
    override suspend fun execute(command: Command, screen: Screen): String {
        app.executed += command
        when (command) {
            is Command.Tap -> {
                val el = screen.elements[command.target]
                app.tapped += el.text
                if (el.text.isNotEmpty() && el.role == "TextView" && el.clickable) {
                    app.contact = el.text
                    app.page = "chat"
                }
                if (el.text == "Send message") {
                    app.sent++
                    app.typed = ""
                }
            }
            is Command.Type -> {
                app.typed = command.text
                app.typedLog += command.text
            }
            is Command.OpenApp -> app.page = "list"
            else -> Unit
        }
        return "ok"
    }
}

private class Asker(var yes: Boolean = true) : UserChannel {
    val questions = mutableListOf<String>()
    val said = mutableListOf<String>()
    override suspend fun confirm(question: String): Boolean {
        questions += question
        return yes
    }

    override fun say(message: String) {
        said += message
    }
}

private class Recorder : RunListener {
    val steps = mutableListOf<String>()
    override fun onStep(what: String, result: String, verdict: String) {
        steps += "$what | $result | $verdict"
    }
}

private class MemoryStore : RouteStore {
    var text: String? = null
    override fun load() = text
    override fun save(text: String) {
        this.text = text
    }
}

private val chatPolicy = AppPolicy(pkg = "com.chat", label = "Chat", canRead = true, canTap = true, canType = true)

@OptIn(ExperimentalCoroutinesApi::class)
private class Harness(val scope: TestScope) {
    val app = ChatApp()
    val user = Asker()
    val log = Recorder()
    val store = MemoryStore()
    var on = true
    val book = RouteBook(store, { on })
    var policies = listOf(chatPolicy)
    var meterTaken = 0
    var modelCalls = 0

    // What the scripted model does: it works out the next step from the screen, as a real one would.
    var person = "Mum"
    var message = "Running a bit late, sorry!"
    var invalidOnce = false
    var doneSummary = "Sent."

    val model = Planner { request ->
        modelCalls++
        val screen = request.screen
        when {
            invalidOnce -> { invalidOnce = false; Plan.Invalid }
            request.foregroundPkg != "com.chat" -> Plan.Next(Command.OpenApp("com.chat"))
            screen == null -> Plan.Next(Command.AskUser("?"))
            request.history.any { it.contains("Send message") && it.endsWith("-> ok") } -> Plan.Next(Command.Done(doneSummary))
            screen.elements.any { it.role == "EditText" } -> {
                val field = screen.elements.first { it.role == "EditText" }
                if (field.text.isBlank()) Plan.Next(Command.Type(field.index, message))
                else Plan.Next(Command.Tap(screen.elements.first { it.text == "Send message" }.index))
            }
            else -> {
                val row = screen.elements.firstOrNull { it.role == "TextView" && Names.plain(it.text) == Names.plain(person) }
                if (row == null) Plan.Next(Command.AskUser("Who?")) else Plan.Next(Command.Tap(row.index))
            }
        }
    }

    val loop = AgentLoop(
        scope, ChatDevice(app), user,
        config = { RunConfig(policies, dryRun = false) },
        plannerFactory = { RoutePlanner(model, book) },
        listener = log,
        meter = Meter { meterTaken++; true },
        routes = book,
    )

    fun run(text: String, routine: Boolean = false) {
        app.page = "launcher"
        app.typed = ""
        app.executed.clear()
        app.tapped.clear()
        app.typedLog.clear()
        app.sent = 0
        modelCalls = 0
        meterTaken = 0
        log.steps.clear()
        user.questions.clear()
        loop.submit(text, routine = routine)
        scope.advanceUntilIdle()
    }

    /** Two runs of the same request, the way a route earns its trust. The model does both. */
    fun trust(text: String) {
        run(text)
        run(text)
        assertTrue("route was not trusted", book.routes.value.single().trusted)
    }

    val time get() = scope.currentTime
}

@OptIn(ExperimentalCoroutinesApi::class)
class RoutesTest {
    private val first = "message Mum on chat that I will be late"

    @Test
    fun `the activity note shows the route in plain words, not with numbered blanks`() = runTest {
        val h = Harness(this)
        h.run(first)
        val note = h.log.steps.first { it.startsWith("saved route | Seen once") }
        assertTrue(note, note.contains("on trial and not replayed yet: message someone on chat that i will be late"))
        assertFalse(note, note.contains("⟨"))
    }

    @Test
    fun `a route is replayed on the third run, after it has worked twice the same way`() = runTest {
        val h = Harness(this)
        h.run(first)
        assertEquals(5, h.modelCalls)
        assertEquals(5, h.meterTaken)
        assertEquals("message ⟨1⟩ on chat that i will be late", h.book.routes.value.single().skeletonText)
        assertFalse(h.book.routes.value.single().trusted)
        assertTrue(h.log.steps.any { it.startsWith("saved route | Seen once") })
        val learning = h.time

        // On trial: the model does the whole task again.
        h.run(first)
        assertEquals(5, h.modelCalls)
        assertEquals(5, h.meterTaken)
        assertEquals(0, h.app.executed.count { it == Command.Wait })
        assertTrue(h.log.steps.none { it.contains("(replayed)") })
        assertTrue(h.book.routes.value.single().trusted)
        assertTrue(h.log.steps.any { it.startsWith("saved route | Seen twice the same way") })

        h.person = "Dad"
        h.message = "Running late, back soon"
        val before = h.time
        h.run("message Dad on chat that I will be late")

        // The model is asked only for the words it has to write itself.
        assertEquals(1, h.modelCalls)
        assertEquals(1, h.meterTaken)
        assertEquals(listOf("Dad", "Send message"), h.app.tapped)
        assertEquals(listOf("Running late, back soon"), h.app.typedLog)
        assertEquals(1, h.app.sent)
        assertEquals("Done.", h.user.said.last())
        // Replayed steps are marked in the record. Every step now waits only until the screen is ready,
        // so a replay is no slower than the run it was learned from; its saving is the model calls.
        assertTrue(h.log.steps.any { it.startsWith("open com.chat (replayed)") })
        assertTrue(h.log.steps.any { it.contains("Dad") && it.contains("(replayed)") })
        assertTrue(h.log.steps.any { it.startsWith("saved route | Using a saved route") })
        assertTrue(h.time - before <= learning)
    }

    @Test
    fun `typed words that are the owners own become a blank and need no model`() = runTest {
        val h = Harness(this)
        h.message = "I will be late"
        h.trust("message Mum on chat that I will be late")
        assertEquals("message ⟨1⟩ on chat that ⟨2⟩", h.book.routes.value.single().skeletonText)

        h.run("message Dad on chat that dinner is ready, thanks.")
        assertEquals(0, h.modelCalls)
        assertEquals(0, h.meterTaken)
        assertEquals(listOf("dinner is ready, thanks"), h.app.typedLog)
        assertEquals(listOf("Dad", "Send message"), h.app.tapped)
        assertEquals(1, h.app.sent)
    }

    @Test
    fun `a replayed send still asks the owner every time`() = runTest {
        val h = Harness(this)
        h.trust(first)
        h.person = "Dad"
        h.run("message Dad on chat that I will be late")
        assertTrue(h.user.questions.single().contains("Send message"))
        assertEquals(1, h.app.sent)

        // A no stops the task and does not throw the route away.
        h.user.yes = false
        h.run("message Dad on chat that I will be late")
        assertEquals(0, h.app.sent)
        assertEquals(1, h.book.routes.value.size)
        assertEquals(1, h.user.questions.size)
    }

    @Test
    fun `a replayed send is refused where sending is blocked`() = runTest {
        val h = Harness(this)
        h.trust(first)
        h.policies = listOf(chatPolicy.copy(blockSensitive = true))
        h.person = "Dad"
        h.run("message Dad on chat that I will be late")
        assertEquals(0, h.app.sent)
        assertTrue(h.user.questions.isEmpty())
        assertTrue(h.log.steps.any { it.contains("Refused") })
    }

    @Test
    fun `a route learned with full help does nothing once the app is look only`() = runTest {
        val h = Harness(this)
        h.trust(first)
        h.policies = listOf(chatPolicy.copy(canTap = false, canType = false))
        h.person = "Dad"
        h.run("message Dad on chat that I will be late")
        assertTrue(h.app.executed.none { it is Command.Tap || it is Command.Type })
        assertEquals(0, h.app.sent)
        assertEquals(0, h.modelCalls)
    }

    @Test
    fun `a changed screen leaves the route, goes back to the model and drops the route`() = runTest {
        val h = Harness(this)
        h.trust(first)
        val old = h.book.routes.value.single().steps[1].fingerprint

        h.app.renamed = true
        h.person = "Dad"
        h.run("message Dad on chat that I will be late")
        // It waited once for the screen to arrive, then gave up and the model did the rest.
        assertTrue(h.app.executed.any { it == Command.Wait })
        assertEquals(4, h.modelCalls)
        assertTrue(h.log.steps.any { it.contains("Saved route set aside") })
        assertEquals(1, h.app.sent)
        // The task worked, so what the model did is now the route, on trial again.
        assertNotEquals(old, h.book.routes.value.single().steps[1].fingerprint)
        assertFalse(h.book.routes.value.single().trusted)
    }

    @Test
    fun `a dropped route is gone when the model could not finish either`() = runTest {
        val h = Harness(this)
        h.trust(first)
        h.app.renamed = true
        h.person = "Nobody"
        h.run("message Nobody on chat that I will be late")
        assertTrue(h.book.routes.value.isEmpty())
    }

    @Test
    fun `an updated app drops its routes`() = runTest {
        val h = Harness(this)
        h.trust(first)
        h.app.version = 2
        h.person = "Dad"
        h.run("message Dad on chat that I will be late")
        assertEquals(5, h.modelCalls)
        assertTrue(h.log.steps.any { it.contains("an app it uses has been updated") })
        assertEquals(2L, h.book.routes.value.single().versions["com.chat"])
        assertFalse(h.book.routes.value.single().trusted)
    }

    @Test
    fun `nothing is learned from a refusal, a no, a routine or an invalid reply`() = runTest {
        val refused = Harness(this)
        refused.policies = listOf(chatPolicy.copy(blockSensitive = true))
        refused.run(first)
        assertTrue(refused.book.routes.value.isEmpty())

        val declined = Harness(this)
        declined.user.yes = false
        declined.run(first)
        assertTrue(declined.book.routes.value.isEmpty())

        val routine = Harness(this)
        routine.run(first, routine = true)
        assertEquals(1, routine.app.sent)
        assertTrue(routine.book.routes.value.isEmpty())

        val invalid = Harness(this)
        invalid.invalidOnce = true
        invalid.run(first)
        assertEquals(1, invalid.app.sent)
        assertTrue(invalid.book.routes.value.isEmpty())
    }

    @Test
    fun `nothing from the screen is stored`() = runTest {
        val h = Harness(this)
        h.run(first)
        val saved = RouteCodec.encode(h.book.routes.value)
        for (secret in listOf("Dad", "Sam", "Running a bit late", "Mum", "Send message", "New chat", "Chat with", "Attach", "Search")) {
            assertFalse("$secret was stored", saved.contains(secret))
        }
        assertEquals(h.book.routes.value, RouteCodec.decode(saved))
        assertEquals(saved, h.store.text)
    }

    @Test
    fun `a screen with no named controls is not learned from and the record says so`() = runTest {
        val h = Harness(this)
        h.app.named = false
        h.run(first)
        assertTrue(h.book.routes.value.isEmpty())
        assertTrue(h.log.steps.any { it.startsWith("saved route | Not saved as a route") })
    }

    @Test
    fun `the exact name rule holds when a route is replayed`() = runTest {
        val h = Harness(this)
        h.trust(first)

        h.app.rows = listOf("Sam Office", "Sam")
        h.run("message Sam on chat that I will be late")
        assertEquals("Sam", h.app.tapped.first())

        // With only the longer name on screen the route cannot find "Sam", and does not settle for "Sam Office".
        h.app.rows = listOf("Sam Office")
        h.person = "Sam"
        h.run("message Sam on chat that I will be late")
        assertFalse(h.app.tapped.contains("Sam Office"))
        assertTrue(h.book.routes.value.isEmpty())
    }

    @Test
    fun `a request that does not fit exactly is not replayed`() = runTest {
        val h = Harness(this)
        h.run(first)
        // Different words where the route has fixed ones: the model does the whole task.
        h.person = "Dad"
        h.run("message Dad on chat that I will not be late")
        assertEquals(5, h.modelCalls)
        assertEquals(0, h.app.executed.count { it == Command.Wait })
        assertEquals(2, h.book.routes.value.size)
    }

    @Test
    fun `routes can be switched off and deleted`() = runTest {
        val h = Harness(this)
        h.trust(first)
        h.on = false
        h.person = "Dad"
        h.run("message Dad on chat that I will be late")
        assertEquals(5, h.modelCalls)

        h.on = true
        h.run(first)
        assertEquals(1, h.modelCalls)
        h.book.delete(h.book.routes.value.single().key)
        assertTrue(h.book.routes.value.isEmpty())
        assertEquals("[]", h.store.text)
    }

    @Test
    fun `the number of routes is capped`() {
        val book = RouteBook(MemoryStore(), { true })
        val app = ChatApp().apply { page = "chat"; contact = "A" }
        repeat(12) { n ->
            book.begin(RunInfo("open chat now $n times", true, false, listOf(chatPolicy)) { 1L })
            book.acted(Command.Tap(4), app.screen(), false, true)
            book.acted(Command.Tap(4), app.screen(), false, true)
            book.acted(Command.Done("ok"), app.screen(), false, true)
            book.end(true, "ok")
        }
        assertEquals(RouteBook.MAX_PER_APP, book.routes.value.size)
    }

    private fun learnOnce(book: RouteBook, request: String, summary: String = "ok") {
        val app = ChatApp().apply { page = "chat"; contact = "A" }
        book.begin(RunInfo(request, true, false, listOf(chatPolicy)) { 1L })
        book.acted(Command.Tap(4), app.screen(), false, true)
        book.acted(Command.Tap(4), app.screen(), false, true)
        book.acted(Command.Done(summary), app.screen(), false, true)
        book.end(true, summary)
    }

    @Test
    fun `when the cap is reached the oldest route on trial goes before any trusted one`() {
        val book = RouteBook(MemoryStore(), { true })
        // The oldest two are trusted, the rest are on trial.
        repeat(2) { n -> repeat(2) { learnOnce(book, "open chat now $n times") } }
        repeat(8) { n -> learnOnce(book, "open chat later $n times") }
        val kept = book.routes.value
        assertEquals(RouteBook.MAX_PER_APP, kept.size)
        assertEquals(2, kept.count { it.trusted })
        // The two oldest trials went; the newest stays.
        assertTrue(kept.any { it.skeletonText == "open chat later 7 times" })
        assertTrue(kept.none { it.skeletonText == "open chat later 0 times" })
        assertTrue(kept.none { it.skeletonText == "open chat later 1 times" })
    }

    @Test
    fun `a second run that differs replaces the trial route and does not promote it`() = runTest {
        val h = Harness(this)
        h.run(first)
        val old = h.book.routes.value.single()

        h.app.renamed = true
        h.run(first)
        val now = h.book.routes.value.single()
        assertEquals(5, h.modelCalls)
        assertNotEquals(old.steps[1].fingerprint, now.steps[1].fingerprint)
        assertFalse(now.trusted)
        assertTrue(h.log.steps.any { it.startsWith("saved route | The second run went differently") })

        // The newer way, seen again, is what earns the trust.
        h.run(first)
        assertEquals(5, h.modelCalls)
        assertTrue(h.book.routes.value.single().trusted)
    }

    @Test
    fun `a done that says it failed teaches nothing and leaves a trial route alone`() = runTest {
        val failed = Harness(this)
        failed.doneSummary = "Sorry, I could not send it."
        failed.run(first)
        assertTrue(failed.book.routes.value.isEmpty())
        assertTrue(failed.log.steps.any { it.startsWith("saved route | Not saved as a route: the task did not finish") })

        val h = Harness(this)
        h.run(first)
        val trial = h.book.routes.value
        h.doneSummary = "I was unable to confirm it went."
        h.run(first)
        // Neither promoted nor removed.
        assertEquals(trial, h.book.routes.value)
        assertFalse(h.book.routes.value.single().trusted)
    }

    @Test
    fun `a run with fewer than two acting steps is not learned from`() {
        val book = RouteBook(MemoryStore(), { true })
        val app = ChatApp().apply { page = "chat"; contact = "A" }
        book.begin(RunInfo("open chat now please", true, false, listOf(chatPolicy)) { 1L })
        book.acted(Command.Tap(4), app.screen(), false, true)
        book.acted(Command.Done("ok"), app.screen(), false, true)
        book.end(true, "ok")
        assertTrue(book.routes.value.isEmpty())
    }

    @Test
    fun `a run that ended with a question to the owner is not learned from`() = runTest {
        val h = Harness(this)
        h.person = "Nobody"
        h.run("message Nobody on chat that I will be late")
        assertTrue(h.book.routes.value.isEmpty())
    }

    @Test
    fun `routes saved before there was a state load as on trial and are not replayed`() = runTest {
        val h = Harness(this)
        h.trust(first)
        val old = org.json.JSONArray(h.store.text).also { all ->
            for (i in 0 until all.length()) all.getJSONObject(i).remove("trusted")
        }.toString()
        assertFalse(old.contains("trusted"))

        val loaded = RouteBook(MemoryStore().apply { text = old }, { true })
        assertFalse(loaded.routes.value.single().trusted)
        assertNull(loaded.find(first))
        // Unreadable data is not a crash.
        assertTrue(RouteCodec.decode("not json at all").isEmpty())
        assertTrue(RouteCodec.decode("[{\"app\":1}]").isEmpty())
    }

    @Test
    fun `the state is stored with the route`() = runTest {
        val h = Harness(this)
        h.run(first)
        assertFalse(RouteCodec.decode(h.store.text).single().trusted)
        h.run(first)
        assertTrue(RouteCodec.decode(h.store.text).single().trusted)
    }
}

class SkeletonTest {
    private val parts = listOf(Part.Word("message"), Part.Blank(1), Part.Word("on"), Part.Word("chat"), Part.Word("that"), Part.Blank(2))

    @Test
    fun `blanks take the owners own words and keep their case`() {
        assertEquals(listOf("Mum", "I'm late"), Skeleton.match(parts, "Message Mum on chat that I'm late."))
        assertEquals(listOf("Mum and Dad", "ok"), Skeleton.match(parts, "message Mum and Dad on chat that ok"))
    }

    @Test
    fun `anything that does not fit is not matched`() {
        assertNull(Skeleton.match(parts, "message Mum on chat"))
        assertNull(Skeleton.match(parts, "please message Mum on chat that hi"))
        assertNull(Skeleton.match(parts, "call Mum on chat that hi"))
        // Two ways to split it is one way too many.
        assertNull(Skeleton.match(listOf(Part.Word("a"), Part.Blank(1), Part.Word("b"), Part.Blank(2), Part.Word("c")), "a x b y b z c"))
    }

    @Test
    fun `a list of any length looks the same`() {
        fun list(n: Int) = Screen("com.chat", buildList {
            add(UiElement(0, "ImageButton", "", id = "search", clickable = true))
            add(UiElement(1, "ImageButton", "", id = "menu", clickable = true))
            repeat(n) { add(UiElement(size, "TextView", "Person $it", id = "row", clickable = true)) }
        })
        assertEquals(1.0, Fingerprint.similarity(Fingerprint.of(list(2)), Fingerprint.of(list(30))), 0.0)
        assertTrue(Fingerprint.matches(Fingerprint.of(list(3)), list(9), "com.chat"))
        assertFalse(Fingerprint.matches(Fingerprint.of(list(3)), list(9), "com.other"))
    }

    @Test
    fun `a screen that names too few controls has no fingerprint`() {
        val sparse = Screen("com.chat", listOf(UiElement(0, "Button", "Go", id = "go", clickable = true), UiElement(1, "Button", "No id", clickable = true)))
        assertTrue(Fingerprint.of(sparse).isEmpty())
    }
}

class TrialTest {
    private fun fp(vararg n: Long) = n.toSet()
    private val screenA = fp(1, 2, 3, 4, 5)
    private val screenB = fp(11, 12, 13, 14, 15)

    private val base = Route(
        app = "com.chat",
        skeleton = listOf(Part.Word("message"), Part.Blank(1), Part.Word("now")),
        steps = listOf(
            RouteStep(Kind.OPEN_APP, args = mapOf("app" to Arg(fixed = "com.chat"))),
            RouteStep(Kind.TAP, "com.chat", screenA, Control("contact_name", "TextView", 1)),
            RouteStep(Kind.TYPE, "com.chat", screenB, Control("entry", "EditText"), mapOf("text" to Arg(slot = 1))),
            RouteStep(Kind.TAP, "com.chat", screenB, Control("send_button", "ImageButton"), risky = true),
        ),
        versions = mapOf("com.chat" to 1L),
        learnedAt = 1,
    )

    private fun withStep(i: Int, change: (RouteStep) -> RouteStep) = base.copy(steps = base.steps.mapIndexed { n, s -> if (n == i) change(s) else s })

    @Test
    fun `the same route is the same, whatever the time or the version`() {
        assertTrue(Trial.same(base, base.copy(learnedAt = 99, versions = mapOf("com.chat" to 2L))))
    }

    @Test
    fun `screens that overlap by the usual rule are the same`() {
        assertTrue(Trial.same(base, withStep(1) { it.copy(fingerprint = fp(1, 2, 3, 4, 99)) }))
        assertFalse(Trial.same(base, withStep(1) { it.copy(fingerprint = fp(1, 2, 3, 98, 99)) }))
        assertFalse(Trial.same(base, withStep(1) { it.copy(fingerprint = emptySet()) }))
    }

    @Test
    fun `one extra step or one missing step is different`() {
        assertFalse(Trial.same(base, base.copy(steps = base.steps + RouteStep(Kind.BACK, "com.chat", screenB))))
        assertFalse(Trial.same(base, base.copy(steps = base.steps.dropLast(1))))
    }

    @Test
    fun `a different control on the same screen is different`() {
        assertFalse(Trial.same(base, withStep(3) { it.copy(control = Control("attach", "ImageButton")) }))
        assertFalse(Trial.same(base, withStep(3) { it.copy(control = Control("send_button", "Button")) }))
        assertFalse(Trial.same(base, withStep(1) { it.copy(control = Control("contact_name", "TextView")) }))
    }

    @Test
    fun `a different app is different`() {
        assertFalse(Trial.same(base, base.copy(app = "com.other")))
        assertFalse(Trial.same(base, withStep(2) { it.copy(pkg = "com.other") }))
    }

    @Test
    fun `the same steps in a different order are different`() {
        val swapped = base.steps.toMutableList().also { it[2] = base.steps[3]; it[3] = base.steps[2] }
        assertFalse(Trial.same(base, base.copy(steps = swapped)))
    }

    @Test
    fun `a blank in a different place is different`() {
        assertFalse(Trial.same(base, withStep(2) { it.copy(args = mapOf("text" to Arg(slot = 2))) }))
        assertFalse(Trial.same(base, withStep(2) { it.copy(args = mapOf("text" to Arg(fixed = ""))) }))
        assertFalse(Trial.same(base, base.copy(skeleton = listOf(Part.Word("message"), Part.Word("now"), Part.Blank(1)))))
    }

    @Test
    fun `a different action or a step that now needs the model is different`() {
        assertFalse(Trial.same(base, withStep(3) { it.copy(kind = Kind.LONG_PRESS) }))
        assertFalse(Trial.same(base, withStep(2) { it.copy(ask = true) }))
        assertFalse(Trial.same(base, withStep(3) { it.copy(risky = false) }))
    }

    @Test
    fun `a summary that says the task failed is not a success`() {
        for (bad in listOf(
            "I could not find Mum in the list.", "Couldn't send it", "I\u2019m unable to open that app", "Not able to log in",
            "I did not find any flights", "No results for that", "I can't do that", "The upload failed", "Sorry about that",
            "I'm not sure it went through", "I don't know which one you meant", "", "   ",
        )) assertFalse(bad, Trial.worked(bad))
        for (good in listOf("Sent.", "Done.", "I messaged Mum that you will be late.", "The alarm is set for 7 am.")) assertTrue(good, Trial.worked(good))
    }
}
