package dev.kindly.assistant.core

import dev.kindly.assistant.core.routes.RouteBook
import dev.kindly.assistant.core.routes.RoutePlanner
import dev.kindly.assistant.core.routes.RouteStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/*
 * Interactions between the features. Each one was built and tested alone; these run a whole task
 * through the loop with the real rules and fake phones, to check that the rules still hold when
 * features meet: a notification then a web search, a trigger then a saved route, and so on.
 */

private val chat = AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true)
private val allTools = mapOf("notifications" to Reach.ACT, "reminders" to Reach.ACT, "answers" to Reach.ACT)

private fun arrival(vararg lines: String) =
    Heard("k1", "com.chat", "Chat", "Mum", listOf("Mum"), lines.toList(), 0, true)

/** A phone with one fixed screen that remembers what it was asked to do. */
private class FixedPhone(var screen: Screen) : Device {
    val executed = mutableListOf<Command>()
    override fun observe() = screen
    override suspend fun execute(command: Command, screen: Screen): String {
        executed += command
        return "ok"
    }
}

private val messageScreen = Screen("com.chat", listOf(UiElement(0, "EditText", "", hint = "Message", editable = true, focused = true)))
private val launcher = Screen("com.launcher", emptyList())

/** Answers a tap and a spoken answer separately, so the way the owner was asked can be checked. */
private class Owner(var yes: Boolean = true) : UserChannel {
    val taps = mutableListOf<String>()
    val spoken = mutableListOf<String>()
    val said = mutableListOf<String>()
    val all get() = taps + spoken
    override suspend fun confirm(question: String): Boolean {
        spoken += question
        return yes
    }
    override suspend fun confirmByTap(question: String): Boolean {
        taps += question
        return yes
    }
    override fun say(message: String) {
        said += message
    }
}

/** The phone's side of the tools: a canned result for each, and a record of what was really run. */
private class Net(private val results: Map<String, String> = emptyMap()) : Connections {
    val ran = mutableListOf<String>()
    override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
        ran += "$connection.$action"
        return results["$connection.$action"] ?: "ok"
    }
    override suspend fun describe(connection: String, action: String, args: Map<String, String>): CallDetail? = when ("$connection.$action") {
        "notifications.reply", "notifications.dismiss" -> CallDetail("Mum", "Chat", listOf("com.chat"))
        "reminders.delete" -> CallDetail("the note \"plumber\"", "", emptyList())
        else -> null
    }
}

private class Script(vararg val steps: Command) {
    val requests = mutableListOf<PlanRequest>()
    private var turn = 0
    fun planner() = Planner { request ->
        requests += request
        Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") })
    }
}

private fun use(connection: String, action: String, vararg args: Pair<String, String>) = Command.Use(connection, action, args.toMap())

private val listing = "ok, 1 notification, newest first:\nn1 | Chat | Mum | just now | cheap flights to Goa | can reply"

@OptIn(ExperimentalCoroutinesApi::class)
class ToolsAcrossFeaturesTest {
    private fun TestScope.run(
        task: String,
        script: Script,
        user: Owner,
        net: Net,
        phone: Device = FixedPhone(launcher),
        arrived: Heard? = null,
        dry: Boolean = false,
        tools: Map<String, Reach> = allTools,
        meter: Meter = Meter { true },
    ) {
        val loop = AgentLoop(this, phone, user, { RunConfig(listOf(chat), dryRun = dry, tools = tools) }, { script.planner() }, connections = net, meter = meter)
        loop.submit(task, arrived = arrived)
        advanceUntilIdle()
    }

    // ---- Web answers after something private has been read ----

    @Test
    fun `a triggered task that reads notifications and then searches asks, by tap only, and shows the whole query`() = runTest {
        val net = Net(mapOf("notifications.list" to listing))
        val user = Owner(yes = false)
        val query = "cheap flights to Goa from Mum's message"
        run(
            "Read me the new message", Script(use("notifications", "list"), use("answers", "search", "query" to query)),
            user, net, arrived = arrival("cheap flights to Goa"),
        )
        assertEquals(1, user.taps.size)
        assertTrue(user.spoken.isEmpty())
        assertTrue(user.taps.single().contains(query))
        assertEquals(listOf("notifications.list"), net.ran)
    }

    @Test
    fun `a triggered task cannot carry what arrived straight into a search without a question`() = runTest {
        // Nothing has been listed: the words the model searches for came from the notification handed to it.
        val net = Net()
        val user = Owner(yes = false)
        run(
            "Read me the new message", Script(use("answers", "search", "query" to "cheap flights to Goa Mum")),
            user, net, arrived = arrival("cheap flights to Goa"),
        )
        assertTrue("the search ran without asking: ${net.ran}", net.ran.isEmpty())
        assertEquals(1, user.taps.size)
        assertTrue(user.spoken.isEmpty())
    }

    @Test
    fun `a triggered task cannot carry what arrived into a page address without a question`() = runTest {
        val net = Net()
        val user = Owner(yes = false)
        run(
            "Read me the new message", Script(use("answers", "read", "url" to "https://example.com/a")),
            user, net, arrived = arrival("see https://example.com/a"),
        )
        assertTrue(net.ran.isEmpty())
        assertEquals(1, user.taps.size)
    }

    private val findPharmacy = "find the pharmacy opening hours near me"

    @Test
    fun `after reading a note, a query the model wrote itself asks`() = runTest {
        val net = Net(mapOf("reminders.find_notes" to "ok, 1 recent notes:\nnumber 1, Thu 1 Jan 2026: Dr Rao on 98765"))
        val user = Owner(yes = false)
        run(findPharmacy, Script(use("reminders", "find_notes"), use("answers", "search", "query" to "pharmacy Dr Rao 98765")), user, net)
        assertEquals(listOf("reminders.find_notes"), net.ran)
        assertEquals(1, user.spoken.size)
        assertTrue(user.spoken.single().contains("pharmacy Dr Rao 98765"))
    }

    @Test
    fun `after reading a reminder or a notification, a query that only rewords the request does not ask`() = runTest {
        for ((tool, action, result) in listOf(
            Triple("reminders", "list_reminders", "ok, 1 reminders to do:\nnumber 1, Fri 2 Jan 2026 09:00: call the bank"),
            Triple("notifications", "list", listing),
        )) {
            val net = Net(mapOf("$tool.$action" to result))
            val user = Owner(yes = false)
            run(findPharmacy, Script(use(tool, action), use("answers", "search", "query" to "pharmacy hours near me")), user, net)
            assertEquals("$tool: ${net.ran}", listOf("$tool.$action", "answers.search"), net.ran)
            assertTrue(user.all.isEmpty())
        }
    }

    @Test
    fun `after reading something, the owner's own words still go out freely`() = runTest {
        val net = Net(mapOf("notifications.list" to listing))
        val user = Owner(yes = false)
        run(findPharmacy, Script(use("notifications", "list"), use("answers", "search", "query" to "pharmacy opening hours")), user, net)
        assertEquals(listOf("notifications.list", "answers.search"), net.ran)
        assertTrue(user.all.isEmpty())
    }

    @Test
    fun `with nothing private read, the model may search in its own words, as the rule says`() = runTest {
        val net = Net()
        val user = Owner()
        run(findPharmacy, Script(use("answers", "search", "query" to "Boots chemist Leeds")), user, net)
        assertEquals(listOf("answers.search"), net.ran)
        assertTrue(user.all.isEmpty())
    }

    @Test
    fun `after reading a notification, a page address the model wrote with a query in it asks, but an address a search offered does not`() = runTest {
        val offered = "ok, results:\n1. Hours https://pharma.example/hours"
        val net = Net(mapOf("notifications.list" to listing, "answers.search" to offered))
        val user = Owner(yes = false)
        run(
            findPharmacy,
            Script(
                use("notifications", "list"),
                use("answers", "search", "query" to "pharmacy hours"),
                use("answers", "read", "url" to "https://pharma.example/hours"),
                use("answers", "read", "url" to "https://pharma.example/hours?x=Goa"),
            ),
            user, net,
        )
        assertEquals(listOf("notifications.list", "answers.search", "answers.read"), net.ran)
        assertEquals(1, user.spoken.size)
        assertTrue(user.spoken.single().contains("https://pharma.example/hours?x=Goa"))
    }

    // ---- Notifications then typing ----

    @Test
    fun `reading notifications and then typing into an allowed app asks, and the question shows the text`() = runTest {
        val net = Net(mapOf("notifications.list" to listing))
        val user = Owner(yes = false)
        val phone = FixedPhone(messageScreen)
        run("Read my notifications and write back", Script(use("notifications", "list"), Command.Type(0, "I am on my way, Mum")), user, net, phone)
        assertEquals(1, user.spoken.size)
        assertTrue(user.spoken.single().contains("I am on my way, Mum"))
        assertTrue(phone.executed.isEmpty())
    }

    @Test
    fun `typing into an allowed app without reading anything else does not ask`() = runTest {
        val phone = FixedPhone(messageScreen)
        val user = Owner()
        run("write hello", Script(Command.Type(0, "hello")), user, Net(), phone)
        assertTrue(user.all.isEmpty())
        assertEquals(1, phone.executed.size)
    }

    // ---- Masking of what the tools return ----

    @Test
    fun `a note or reminder with a card number or a code is masked when it reaches the model`() = runTest {
        val net = Net(
            mapOf(
                "reminders.find_notes" to "ok, 1 recent notes:\nnumber 4, Thu 1 Jan 2026: card 4111 1111 1111 1111, your OTP is 482913",
                "reminders.list_reminders" to "ok, 1 reminders to do:\nnumber 2, Fri 2 Jan 2026 09:00: verification code: 7741",
            ),
        )
        val script = Script(use("reminders", "find_notes"), use("reminders", "list_reminders"))
        run("what notes do I have", script, Owner(), net)
        val seen = script.requests.last().history.joinToString("\n")
        for (secret in listOf("4111", "482913", "7741")) assertFalse("$secret reached the model: $seen", seen.contains(secret))
        assertTrue(seen.contains("[card number hidden]"))
        assertTrue(seen.contains("[code hidden]"))
    }

    @Test
    fun `a notification that carries a one-time code is masked in the listing`() = runTest {
        val net = Net(mapOf("notifications.list" to "ok, 1 notification, newest first:\nn1 | Chat | Mum | just now | your code is 482913"))
        val script = Script(use("notifications", "list"))
        run("what did I miss", script, Owner(), net)
        assertFalse(script.requests.last().history.joinToString().contains("482913"))
    }

    @Test
    fun `a result longer than the limit is cut and the planner is told so`() = runTest {
        val net = Net(mapOf("reminders.list_reminders" to "ok, many:\n" + "number 1, a reminder\n".repeat(400)))
        val script = Script(use("reminders", "list_reminders"))
        run("list my reminders", script, Owner(), net)
        val line = script.requests.last().history.single()
        assertTrue("not cut: ${line.length}", line.length < 2400)
        assertTrue(line, line.contains("cut off"))
    }

    @Test
    fun `a short result is not marked as cut`() = runTest {
        val net = Net(mapOf("reminders.list_reminders" to "ok, there are no reminders"))
        val script = Script(use("reminders", "list_reminders"))
        run("list my reminders", script, Owner(), net)
        assertFalse(script.requests.last().history.single().contains("cut off"))
    }

    // ---- Dry run ----

    @Test
    fun `in a dry run no tool does anything and each says so`() = runTest {
        val everything = listOf(
            use("notifications", "list"), use("notifications", "reply", "to" to "n1", "text" to "ok"), use("notifications", "dismiss", "which" to "n1"),
            use("reminders", "add_reminder", "text" to "x", "at" to "2099-01-01T10:00"), use("reminders", "list_reminders"),
            use("reminders", "done", "which" to "1"), use("reminders", "add_note", "text" to "x"), use("reminders", "find_notes"),
            use("reminders", "delete", "kind" to "note", "which" to "1"),
            use("answers", "search", "query" to "weather"), use("answers", "read", "url" to "https://example.com/"),
        )
        for (command in everything) {
            val net = Net()
            val user = Owner()
            val script = Script(command)
            run("weather", script, user, net, dry = true)
            assertTrue("${command.connection}.${command.action} ran in a dry run", net.ran.isEmpty())
            assertTrue("no dry-run message for ${command.action}: ${user.said}", user.said.single().startsWith("Dry run: I would use"))
            assertTrue(user.all.isEmpty())
        }
    }

    // ---- The daily meter and the tools ----

    @Test
    fun `every model turn that uses a tool is counted against the daily limit`() = runTest {
        var taken = 0
        run("what did I miss", Script(use("notifications", "list"), use("reminders", "list_reminders")), Owner(), Net(), meter = Meter { taken++; true })
        assertEquals(3, taken) // two tool turns and the closing "Done"
    }

    @Test
    fun `the run stops at the limit even in the middle of a tool task`() = runTest {
        var left = 1
        val net = Net()
        val user = Owner()
        run("what did I miss", Script(use("notifications", "list"), use("reminders", "list_reminders")), user, net, meter = Meter { left-- > 0 })
        assertEquals(listOf("notifications.list"), net.ran)
        assertTrue(user.said.single().contains("limit"))
    }
}

// ---- Triggers and saved routes, and a route with a tool step ----

/** A small search app: a launcher, a home page with a search button, and a search page with a box. Every screen names three controls. */
private class SearchApp : Device {
    var page = "launcher"
    var typed = ""
    var version = 1L
    val executed = mutableListOf<Command>()
    override fun appVersion(pkg: String) = if (pkg == "com.chat") version else 0L
    override fun observe(): Screen = when (page) {
        "launcher" -> Screen("com.launcher", listOf(UiElement(0, "TextView", "Home")))
        "home" -> Screen(
            "com.chat",
            listOf(
                UiElement(0, "ImageButton", "Search", id = "search", clickable = true),
                UiElement(1, "ImageButton", "Menu", id = "menu", clickable = true),
                UiElement(2, "ImageButton", "Mic", id = "mic", clickable = true),
            ),
        )
        else -> Screen(
            "com.chat",
            listOf(
                UiElement(0, "EditText", typed, hint = "Find", id = "entry", editable = true),
                UiElement(1, "ImageButton", "Go", id = "go", clickable = true),
                UiElement(2, "ImageButton", "Close", id = "close", clickable = true),
            ),
        )
    }

    override suspend fun execute(command: Command, screen: Screen): String {
        executed += command
        when (command) {
            is Command.OpenApp -> page = "home"
            is Command.Tap -> if (screen.elements[command.target].id == "search") page = "find"
            is Command.Type -> typed = command.text
            else -> Unit
        }
        return "ok"
    }
}

private class MemoryRoutes : RouteStore {
    var text: String? = null
    override fun load() = text
    override fun save(text: String) {
        this.text = text
    }
}

private class StepLog : RunListener {
    val steps = mutableListOf<String>()
    override fun onStep(what: String, result: String, verdict: String) {
        steps += "$what | $result | $verdict"
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class RouteRig(private val scope: TestScope) {
    val app = SearchApp()
    val user = Owner()
    val net = Net()
    val log = StepLog()
    val store = MemoryRoutes()
    val book = RouteBook(store, { true })
    var tools: Map<String, Reach> = mapOf("reminders" to Reach.ACT)
    var dry = false
    var modelCalls = 0
    var meterTaken = 0

    /** What a model does when each step is worked out from how many steps have been taken. */
    val model = Planner { request ->
        modelCalls++
        val screen = request.screen
        val words = request.task.substringAfter("look up ").substringBefore(" on chat")
        val note = request.task.substringAfter("note ", "")
        Plan.Next(
            when (request.history.size) {
                0 -> Command.OpenApp("com.chat")
                1 -> Command.Tap(screen!!.elements.first { it.id == "search" }.index)
                2 -> Command.Type(screen!!.elements.first { it.id == "entry" }.index, words)
                3 -> if (note.isBlank()) Command.Done("Done.") else use("reminders", "add_note", "text" to note)
                else -> Command.Done("Done.")
            },
        )
    }

    val loop = AgentLoop(
        scope, app, user, { RunConfig(listOf(chat), dryRun = dry, tools = tools) }, { RoutePlanner(model, book) },
        listener = log, meter = Meter { meterTaken++; true }, connections = net, routes = book,
    )

    fun run(text: String, arrived: Heard? = null) {
        app.page = "launcher"
        app.typed = ""
        app.executed.clear()
        net.ran.clear()
        user.taps.clear()
        user.spoken.clear()
        user.said.clear()
        log.steps.clear()
        modelCalls = 0
        meterTaken = 0
        loop.submit(text, arrived = arrived)
        scope.advanceUntilIdle()
    }

    fun trust(text: String) {
        run(text)
        run(text)
        assertTrue("route not trusted", book.routes.value.single().trusted)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RoutesAcrossFeaturesTest {
    private val request = "look up dentist on chat and note buy milk"

    @Test
    fun `a route with a tool step is learned, and replayed from the third run`() = runTest {
        val rig = RouteRig(this)
        rig.run(request)
        assertEquals(5, rig.meterTaken)
        assertEquals(listOf("reminders.add_note"), rig.net.ran)
        rig.trust(request)
        rig.run("look up plumber on chat and note call dad")
        assertEquals(listOf("reminders.add_note"), rig.net.ran)
        assertEquals(listOf<Command>(Command.OpenApp("com.chat")), rig.app.executed.take(1))
        assertTrue(rig.log.steps.any { it.contains("(replayed)") })
    }

    @Test
    fun `replayed steps, tool steps included, are not charged to the daily limit, and the model's own turn is`() = runTest {
        val rig = RouteRig(this)
        rig.trust(request)
        rig.run("look up plumber on chat and note call dad")
        // Only the closing "Done" is left to the model: the open, tap, type and the note were replayed.
        assertEquals(1, rig.modelCalls)
        assertEquals(1, rig.meterTaken)
    }

    @Test
    fun `in a dry run a trusted route proposes its first step, says so, and nothing is touched`() = runTest {
        val rig = RouteRig(this)
        rig.trust(request)
        rig.dry = true
        rig.run("look up plumber on chat and note call dad")
        assertTrue(rig.app.executed.isEmpty())
        assertTrue(rig.net.ran.isEmpty())
        assertTrue(rig.user.said.single().startsWith("Dry run: I would"))
        assertTrue(rig.log.steps.any { it.contains("(replayed)") && it.contains("dry run") })
    }

    @Test
    fun `a replayed tool step is refused when the tool has been switched off since, and the model carries on`() = runTest {
        val rig = RouteRig(this)
        rig.trust(request)
        rig.tools = emptyMap()
        rig.run("look up plumber on chat and note call dad")
        assertTrue("the note was written with the tool off: ${rig.net.ran}", rig.net.ran.isEmpty())
        assertTrue(rig.log.steps.toString(), rig.log.steps.any { it.contains("refused") && it.contains("Refused") })
        assertTrue(rig.user.all.isEmpty())
        // The route stays as it was: nothing was learned from this run and it was not made worse.
        assertTrue(rig.book.routes.value.single().trusted)
        assertEquals(1, rig.book.routes.value.size)
    }

    @Test
    fun `a replayed tool step still stops at look only`() = runTest {
        val rig = RouteRig(this)
        rig.trust(request)
        rig.tools = mapOf("reminders" to Reach.LOOK)
        rig.run("look up plumber on chat and note call dad")
        assertTrue(rig.net.ran.isEmpty())
    }

    @Test
    fun `a triggered task is never replayed from a trusted route for the same wording`() = runTest {
        val rig = RouteRig(this)
        rig.trust(request)
        rig.run(request, arrived = arrival("hello"))
        assertEquals("the model did every step", 5, rig.modelCalls)
        assertEquals(5, rig.meterTaken)
        assertTrue(rig.log.steps.none { it.contains("(replayed)") })
        assertTrue(rig.log.steps.none { it.startsWith("saved route") })
        // It is still held to asking, by tap.
        assertTrue(rig.user.taps.isNotEmpty())
        assertTrue(rig.user.spoken.isEmpty())
        // And the trusted route was neither dropped nor changed.
        assertTrue(rig.book.routes.value.single().trusted)
    }

    @Test
    fun `a triggered task teaches nothing, even when it worked`() = runTest {
        val rig = RouteRig(this)
        rig.run("look up plumber on chat and note call dad", arrived = arrival("hello"))
        assertTrue(rig.user.said.last().startsWith("Done"))
        assertTrue(rig.book.routes.value.isEmpty())
        assertEquals(null, rig.store.text)
        // The same words typed by the owner afterwards do start learning, so the silence above was the trigger's doing.
        rig.run("look up plumber on chat and note call dad")
        assertEquals(1, rig.book.routes.value.size)
    }

    @Test
    fun `a trusted route is dropped and the model takes over when its app has been updated`() = runTest {
        val rig = RouteRig(this)
        rig.trust(request)
        rig.app.version = 2
        rig.run("look up plumber on chat and note call dad")
        // The old route is gone, and what the model just did starts a new one, on trial.
        assertFalse(rig.book.routes.value.single().trusted)
        assertEquals(5, rig.modelCalls)
        assertTrue(rig.log.steps.any { it.contains("an app it uses has been updated") })
    }
}

/** Things the tests found that are design questions, not slips. Each is kept as a test that fails today, so the gap stays visible. */
@OptIn(ExperimentalCoroutinesApi::class)
class KnownGapsTest {
    @Test
    fun `typing after reading something shows the owner every word that will be typed`() = runTest {
        val long = "I am on my way, Mum. " + "Also the door code is hidden in this long tail of the message. ".repeat(3)
        val phone = FixedPhone(messageScreen)
        val user = Owner(yes = false)
        val net = Net(mapOf("notifications.list" to listing))
        val loop = AgentLoop(
            this, phone, user, { RunConfig(listOf(chat), dryRun = false, tools = allTools) },
            { Script(use("notifications", "list"), Command.Type(0, long)).planner() }, connections = net,
        )
        loop.submit("Read my notifications and write back")
        advanceUntilIdle()
        assertTrue(user.spoken.single(), user.spoken.single().contains(long))
    }
}
