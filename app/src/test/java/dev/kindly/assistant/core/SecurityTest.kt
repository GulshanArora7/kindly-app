package dev.kindly.assistant.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val chat = AppPolicy(pkg = "com.chat", label = "Chat", canRead = true, canTap = true, canType = true)
private val notes = AppPolicy(pkg = "com.notes", label = "Notes", canRead = true, canTap = true, canType = true)
private val careful = chat.copy(pkg = "com.careful", label = "Careful", confirmEveryStep = true)
private val policies = listOf(chat, notes, careful)

private fun screen(pkg: String, vararg elements: UiElement) = Screen(pkg, elements.toList())

class GateHardeningTest {
    @Test
    fun `a wordless send arrow is caught by its internal name`() {
        val arrow = UiElement(0, "ImageButton", "", id = "btn_sendMessage", clickable = true)
        assertTrue(SafetyGate.check(Command.Tap(0), screen("com.chat", arrow), policies) is Verdict.Confirm)
    }

    @Test
    fun `typing into an app after reading a different one asks first`() {
        val field = UiElement(0, "EditText", "", editable = true)
        val sameApp = SafetyGate.check(Command.Type(0, "hi"), screen("com.chat", field), policies, readApps = setOf("com.chat"))
        val carried = SafetyGate.check(Command.Type(0, "hi"), screen("com.chat", field), policies, readApps = setOf("com.notes", "com.chat"))
        assertEquals(Verdict.Allow, sameApp)
        assertTrue(carried is Verdict.Confirm)
    }

    @Test
    fun `ask before every step turns an ordinary tap into a question`() {
        val button = UiElement(0, "Button", "Next", clickable = true)
        assertTrue(SafetyGate.check(Command.Tap(0), screen("com.careful", button), policies) is Verdict.Confirm)
    }

    @Test
    fun `protected system screens are refused even if a policy for them exists`() {
        val forged = AppPolicy(pkg = "com.android.permissioncontroller", label = "Permissions", canType = true)
        val button = UiElement(0, "Button", "Allow", clickable = true)
        val all = policies + forged
        assertTrue(SafetyGate.check(Command.Tap(0), screen(forged.pkg, button), all) is Verdict.Deny)
        assertTrue(SafetyGate.check(Command.OpenApp("Permissions"), screen(""), all) is Verdict.Deny)
        assertFalse(SafetyGate.canRead(forged.pkg, all))
        assertFalse(SafetyGate.canRead(AppRules.OWN_PACKAGE, all + AppPolicy(AppRules.OWN_PACKAGE, "Self")))
    }

    @Test
    fun `money and system apps are treated as high risk`() {
        assertEquals(AppRisk.HIGH, AppRules.risk("com.examplebank.mobile"))
        assertEquals(AppRisk.HIGH, AppRules.risk("com.android.settings"))
        assertEquals(AppRisk.NORMAL, AppRules.risk("com.chat"))
    }

    @Test
    fun `only changes that give more room count as loosening`() {
        val strict = chat.copy(canType = false, blockSensitive = true, confirmEveryStep = true)
        assertTrue(strict.copy(canType = true).loosens(strict))
        assertTrue(strict.copy(blockSensitive = false).loosens(strict))
        assertTrue(strict.copy(confirmEveryStep = false).loosens(strict))
        assertFalse(strict.copy(canTap = false).loosens(strict))
        assertFalse(strict.loosens(strict))
    }
}

class RedactorTest {
    @Test
    fun `card numbers are masked`() {
        assertEquals("Card [card number hidden] saved", Redactor.text("Card 4111 1111 1111 1111 saved"))
        assertEquals("[card number hidden]", Redactor.text("4111111111111111"))
    }

    @Test
    fun `one-time codes are masked when the text says what they are`() {
        assertEquals("Your OTP is [code hidden]. Do not share it.", Redactor.text("Your OTP is 482913. Do not share it."))
        assertEquals("Verification code: [code hidden]", Redactor.text("Verification code: 7741"))
    }

    @Test
    fun `ordinary numbers are left alone`() {
        assertEquals("Order 1234567890123456 shipped", Redactor.text("Order 1234567890123456 shipped"))
        assertEquals("3 new messages at 10:45", Redactor.text("3 new messages at 10:45"))
        assertEquals("Call 9876543210", Redactor.text("Call 9876543210"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LoopHardeningTest {
    private class FakeDevice(val current: Screen, var locked: Boolean = false) : Device {
        val executed = mutableListOf<Command>()
        override fun observe() = current
        override fun isLocked() = locked
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            return "ok"
        }
    }

    private class FakeUser : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    private val button = UiElement(0, "Button", "Next", clickable = true)

    @Test
    fun `nothing runs on a locked phone`() = runTest {
        val device = FakeDevice(screen("com.chat", button), locked = true)
        val user = FakeUser()
        val loop = AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { Planner { Plan.Next(Command.Tap(0)) } })

        loop.submit("tap next")
        advanceUntilIdle()

        assertTrue(device.executed.isEmpty())
        assertTrue(user.said.single().startsWith("Unlock"))
    }

    @Test
    fun `the run stops when the daily limit is used up`() = runTest {
        val device = FakeDevice(screen("com.chat", button))
        val user = FakeUser()
        var left = 2
        val loop = AgentLoop(
            this, device, user,
            config = { RunConfig(policies, dryRun = false) },
            plannerFactory = { Planner { Plan.Next(Command.Tap(0)) } },
            meter = Meter { left-- > 0 },
        )

        loop.submit("keep tapping")
        advanceUntilIdle()

        assertEquals(2, device.executed.size)
        assertTrue(user.said.single().contains("limit"))
    }

    @Test
    fun `the planner is shown the masked screen, never the code`() = runTest {
        val sms = UiElement(0, "TextView", "Your OTP is 482913")
        val device = FakeDevice(screen("com.chat", sms))
        var shown = ""
        val planner = Planner { request ->
            shown = request.screen!!.render()
            Plan.Next(Command.Done("Done."))
        }
        val loop = AgentLoop(this, device, FakeUser(), { RunConfig(policies, dryRun = false) }, { planner })

        loop.submit("read my messages")
        advanceUntilIdle()

        assertFalse(shown.contains("482913"))
        assertTrue(shown.contains("[code hidden]"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LoopRecoveryTest {
    /** Shows [screens] one after another on each look, then stays on the last. */
    private class ScriptedDevice(private val screens: List<Screen>) : Device {
        val executed = mutableListOf<Command>()
        private var looks = 0
        override fun observe(): Screen = screens[minOf(looks++, screens.size - 1)]
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            return "ok"
        }
    }

    private class FakeUser : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    private val chooser = screen("android", UiElement(0, "Button", "Chat (clone)", clickable = true))
    private val chat = screen("com.chat", UiElement(0, "Button", "Search", clickable = true))

    @Test
    fun `when the phone asks which copy to open, it waits for the owner instead of reopening`() = runTest {
        // The system chooser stays up for a while, then the owner picks and the app appears.
        val device = ScriptedDevice(List(20) { chooser } + chat)
        val user = FakeUser()
        var plans = 0
        val planner = Planner {
            plans++
            if (plans == 1) Plan.Next(Command.OpenApp("Chat")) else Plan.Next(Command.Done("Opened."))
        }
        val loop = AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { planner })

        loop.submit("open chat and look for the search box")
        advanceUntilIdle()

        assertEquals(listOf<Command>(Command.OpenApp("Chat")), device.executed)
        assertTrue(user.said.first().contains("choose on screen"))
        assertEquals("Opened.", user.said.last())
    }

    @Test
    fun `repeating the same step on the same screen stops the run`() = runTest {
        val device = ScriptedDevice(listOf(chat))
        val user = FakeUser()
        val planner = Planner { Plan.Next(Command.Tap(0)) }
        val loop = AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { planner })

        loop.submit("tap search")
        advanceUntilIdle()

        assertEquals(2, device.executed.size)
        assertTrue(user.said.single().startsWith("I kept trying"))
    }
}

class YesNoTest {
    @Test
    fun `clear answers are understood`() {
        assertEquals(true, YesNo.parse("yes"))
        assertEquals(true, YesNo.parse("Okay go ahead"))
        assertEquals(true, YesNo.parse("haan"))
        assertEquals(false, YesNo.parse("no"))
        assertEquals(false, YesNo.parse("cancel that"))
        assertEquals(false, YesNo.parse("nahi"))
    }

    @Test
    fun `a no anywhere wins over a yes`() {
        assertEquals(false, YesNo.parse("yes no wait don't send it"))
        assertEquals(false, YesNo.parse("okay stop"))
    }

    @Test
    fun `everyday and Hindi answers are understood`() {
        assertEquals(true, YesNo.parse("ya"))
        assertEquals(true, YesNo.parse("correct"))
        assertEquals(true, YesNo.parse("send"))
        assertEquals(true, YesNo.parse("हाँ"))
        assertEquals(true, YesNo.parse("ठीक है"))
        assertEquals(false, YesNo.parse("नहीं"))
        assertEquals(false, YesNo.parse("not now"))
        assertEquals(false, YesNo.parse("मत भेजो"))
    }

    @Test
    fun `anything unclear is not an answer`() {
        assertEquals(null, YesNo.parse(""))
        assertEquals(null, YesNo.parse("what time is it"))
        assertEquals(null, YesNo.parse("yesterday was nice"))
    }

    @Test
    fun `talk in the background is never taken for an answer`() {
        // Each of these contains a word that used to count on its own.
        assertEquals(null, YesNo.parse("that's right, and then we went to the market to send the parcel"))
        assertEquals(null, YesNo.parse("I think you should call him tomorrow morning okay"))
        assertEquals(null, YesNo.parse("wait for me at the station, I will not be long today"))
        assertEquals(null, YesNo.parse("the right one"))
        assertEquals(null, YesNo.parse("send it to the office"))
        assertEquals(null, YesNo.parse("call me later"))
        assertEquals(null, YesNo.parse("okay so what happened next"))
    }

    @Test
    fun `short clear answers still work, with the usual extra words`() {
        assertEquals(true, YesNo.parse("Yes, please."))
        assertEquals(true, YesNo.parse("yes go ahead"))
        assertEquals(true, YesNo.parse("Okay, do it"))
        assertEquals(true, YesNo.parse("go ahead"))
        assertEquals(true, YesNo.parse("haan kar do"))
        assertEquals(false, YesNo.parse("No thanks"))
        assertEquals(false, YesNo.parse("no, don’t"))
        assertEquals(false, YesNo.parse("nahi mat karo"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryAndVerdictTest {
    private class StillDevice(val screen: Screen) : Device {
        override fun observe() = screen
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    private class Yes : UserChannel {
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {}
    }

    private class Recorder : RunListener {
        val steps = mutableListOf<Pair<String, String>>()
        override fun onStep(what: String, result: String, verdict: String) {
            steps += what to verdict
        }
    }

    @Test
    fun `each step records what the safety gate decided`() = runTest {
        val send = UiElement(0, "Button", "Send", clickable = true)
        val next = UiElement(1, "Button", "Next", clickable = true)
        val recorder = Recorder()
        var turn = 0
        val planner = Planner {
            when (turn++) {
                0 -> Plan.Next(Command.Tap(1))
                1 -> Plan.Next(Command.Tap(0))
                else -> Plan.Next(Command.Done("Sent."))
            }
        }
        val loop = AgentLoop(
            this, StillDevice(screen("com.chat", send, next)), Yes(), { RunConfig(policies, dryRun = false) }, { planner },
            listener = recorder,
        )

        loop.submit("send it now please")
        advanceUntilIdle()

        assertEquals(listOf("Allowed", "You approved"), recorder.steps.map { it.second })
    }

    @Test
    fun `a send button labelled in Hindi asks first`() {
        val bhejen = UiElement(0, "Button", "भेजें", clickable = true)
        assertTrue(SafetyGate.check(Command.Tap(0), screen("com.chat", bhejen), policies) is Verdict.Confirm)
    }

    @Test
    fun `remember is read from the model's reply`() {
        assertEquals(Command.Remember("wife", "Priya Sharma"), CommandParser.parse("""{"action":"remember","label":"Wife","text":"Priya Sharma"}"""))
        assertEquals(Command.Lookup("home"), CommandParser.parse("""{"action":"lookup","text":"home"}"""))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationTest {
    private class StillDevice(val screen: Screen) : Device {
        override fun observe() = screen
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    private class Quiet : UserChannel {
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {}
    }

    @Test
    fun `a follow-up is told what came before, a fresh request is not`() = runTest {
        val tasks = mutableListOf<String>()
        val planner = Planner { request ->
            tasks += request.task
            Plan.Next(Command.Done("Sent hi to Priya."))
        }
        val loop = AgentLoop(this, StillDevice(screen("com.chat")), Quiet(), { RunConfig(policies, dryRun = false) }, { planner })

        loop.submit("send hi to Priya on the chat app")
        advanceUntilIdle()
        loop.submit("now tell her I will be late", continuing = true)
        advanceUntilIdle()
        loop.submit("what is on this screen right now")
        advanceUntilIdle()

        assertEquals("send hi to Priya on the chat app", tasks[0])
        assertTrue(tasks[1].contains("Sent hi to Priya."))
        assertTrue(tasks[1].endsWith("now tell her I will be late"))
        assertEquals("what is on this screen right now", tasks[2])
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PermissionAdviceTest {
    private class StillDevice(val screen: Screen) : Device {
        val executed = mutableListOf<Command>()
        override fun observe() = screen
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            return "ok"
        }
    }

    private class Listener : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    @Test
    fun `when typing is not allowed it stops at once and says which setting to change`() = runTest {
        val shop = AppPolicy(pkg = "com.shop", label = "Shop", canRead = true, canTap = true, canType = false)
        val field = UiElement(0, "EditText", "", hint = "Search", editable = true)
        val device = StillDevice(screen("com.shop", field))
        val user = Listener()
        var asked = 0
        val planner = Planner {
            asked++
            Plan.Next(Command.Type(0, "milk"))
        }
        val loop = AgentLoop(this, device, user, { RunConfig(listOf(shop), dryRun = false) }, { planner })

        loop.submit("search for milk in the shop app")
        advanceUntilIdle()

        assertEquals(1, asked)
        assertTrue(device.executed.isEmpty())
        assertTrue(user.said.single().contains("Full help"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FindingsTest {
    /** Shows a different app each time it is looked at, like moving from one shop to another. */
    private class TwoShops : Device {
        var inSecond = false
        override fun observe(): Screen =
            if (inSecond) Screen("com.notes", listOf(UiElement(0, "TextView", "Milk ₹31")))
            else Screen("com.chat", listOf(UiElement(0, "TextView", "Milk ₹28")))

        override suspend fun execute(command: Command, screen: Screen): String {
            if (command is Command.OpenApp) inSecond = true
            return "ok"
        }
    }

    private class Quiet : UserChannel {
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {}
    }

    @Test
    fun `what was read in the first app is still known in the second`() = runTest {
        val seen = mutableListOf<List<String>>()
        var turn = 0
        val planner = Planner { request ->
            seen += request.findings
            when (turn++) {
                0 -> Plan.Next(Command.Note("Chat shop: milk is ₹28"))
                1 -> Plan.Next(Command.OpenApp("Notes"))
                else -> Plan.Next(Command.Done("Chat ₹28, Notes ₹31."))
            }
        }
        val loop = AgentLoop(this, TwoShops(), Quiet(), { RunConfig(policies, dryRun = false) }, { planner })

        loop.submit("compare the milk price in both shops")
        advanceUntilIdle()

        assertTrue(seen.first().isEmpty())
        assertEquals(listOf("Chat shop: milk is ₹28"), seen.last())
    }

    @Test
    fun `note is read from the model's reply`() {
        assertEquals(Command.Note("Milk ₹28 on Blinkit"), CommandParser.parse("""{"action":"note","text":"Milk ₹28 on Blinkit"}"""))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CallTest {
    private class Phone(val screen: Screen) : Device {
        var calling = false
        val executed = mutableListOf<Command>()
        override fun observe() = screen
        override fun inCall() = calling
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            calling = true
            return "ok"
        }
    }

    private class Quiet : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    @Test
    fun `once a call starts the task ends and nothing more is done`() = runTest {
        val callButton = UiElement(0, "ImageButton", "Voice call", clickable = true)
        val phone = Phone(screen("com.chat", callButton))
        val user = Quiet()
        var asked = 0
        val planner = Planner {
            asked++
            Plan.Next(Command.Tap(0))
        }
        val loop = AgentLoop(this, phone, user, { RunConfig(policies, dryRun = false) }, { planner })

        loop.submit("call Priya on the chat app")
        advanceUntilIdle()

        assertEquals(1, asked)
        assertEquals(1, phone.executed.size)
        assertEquals("The call has started.", user.said.single())
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneCallTest {
    private class Phone(private val book: List<Contact>) : Device {
        val dialled = mutableListOf<String>()
        override fun observe() = Screen("com.chat", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
        override fun contacts(name: String) = book.filter { it.name.contains(name, ignoreCase = true) }
        override suspend fun placeCall(number: String): String {
            dialled += number
            return "ok"
        }
    }

    private class Owner(private val answer: Boolean) : UserChannel {
        val asked = mutableListOf<String>()
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            asked += question
            return answer
        }

        override fun say(message: String) {
            said += message
        }
    }

    private val callPriya = Planner { Plan.Next(Command.Call("Priya")) }
    private fun config(calls: Boolean = true, dryRun: Boolean = false) = { RunConfig(policies, dryRun, allowCalls = calls) }

    @Test
    fun `a call is placed only after the owner agrees, and the question shows only the end of the number`() = runTest {
        val phone = Phone(listOf(Contact("Priya Sharma", "+919876543210")))
        val owner = Owner(answer = true)
        AgentLoop(this, phone, owner, config(), { callPriya }).submit("ring Priya for me please")
        advanceUntilIdle()

        assertEquals(listOf("+919876543210"), phone.dialled)
        assertTrue(owner.asked.single().contains("Priya Sharma"))
        assertTrue(owner.asked.single().contains("210"))
        assertFalse(owner.asked.single().contains("9876543"))
    }

    @Test
    fun `saying no means no call`() = runTest {
        val phone = Phone(listOf(Contact("Priya Sharma", "+919876543210")))
        AgentLoop(this, phone, Owner(answer = false), config(), { callPriya }).submit("ring Priya for me please")
        advanceUntilIdle()

        assertTrue(phone.dialled.isEmpty())
    }

    @Test
    fun `with two matching contacts it asks which one instead of guessing`() = runTest {
        val phone = Phone(listOf(Contact("Priya Sharma", "+911111111111"), Contact("Priya Verma", "+912222222222")))
        val owner = Owner(answer = true)
        AgentLoop(this, phone, owner, config(), { callPriya }).submit("ring Priya for me please")
        advanceUntilIdle()

        assertTrue(phone.dialled.isEmpty())
        assertTrue(owner.said.single().contains("Which one"))
    }

    @Test
    fun `calls are refused until the owner switches them on`() = runTest {
        val phone = Phone(listOf(Contact("Priya Sharma", "+919876543210")))
        val owner = Owner(answer = true)
        AgentLoop(this, phone, owner, config(calls = false), { callPriya }).submit("ring Priya for me please")
        advanceUntilIdle()

        assertTrue(phone.dialled.isEmpty())
        assertTrue(owner.said.single().contains("Settings"))
    }

    @Test
    fun `a dry run never dials`() = runTest {
        val phone = Phone(listOf(Contact("Priya Sharma", "+919876543210")))
        AgentLoop(this, phone, Owner(answer = true), config(dryRun = true), { callPriya }).submit("ring Priya for me please")
        advanceUntilIdle()

        assertTrue(phone.dialled.isEmpty())
    }

    @Test
    fun `call is read from the model's reply`() {
        assertEquals(Command.Call("Priya"), CommandParser.parse("""{"action":"call","name":"Priya"}"""))
    }
}

class SpeechGateTest {
    private fun quiet() = ShortArray(320) { if (it % 2 == 0) 40 else -40 }
    private fun loud() = ShortArray(320) { if (it % 2 == 0) 6000 else -6000 }
    private fun SpeechGate.feedFor(millis: Int, frame: ShortArray): SpeechGate.State {
        var state = this.state
        repeat(millis / 20) { state = feed(frame) }
        return state
    }

    @Test
    fun `it finishes a little after the speaker goes quiet`() {
        val gate = SpeechGate()
        assertEquals(SpeechGate.State.WAITING, gate.feedFor(600, quiet()))
        assertEquals(SpeechGate.State.SPEAKING, gate.feedFor(800, loud()))
        assertEquals(SpeechGate.State.SPEAKING, gate.feedFor(600, quiet()))
        assertEquals(SpeechGate.State.FINISHED, gate.feedFor(600, quiet()))
    }

    @Test
    fun `a short pause in the middle does not end it`() {
        val gate = SpeechGate()
        gate.feedFor(400, quiet())
        gate.feedFor(500, loud())
        gate.feedFor(700, quiet())
        assertEquals(SpeechGate.State.SPEAKING, gate.feedFor(500, loud()))
    }

    @Test
    fun `it gives up when nobody speaks`() {
        assertEquals(SpeechGate.State.NOTHING_HEARD, SpeechGate().feedFor(7200, quiet()))
    }

    @Test
    fun `the clip is a valid WAV file`() {
        val wav = Wav.wrap(ByteArray(3200), 16000)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals(44 + 3200, wav.size)
    }
}

class VoiceprintTest {
    @Test
    fun `identical voices score one and opposite ones score minus one`() {
        val a = floatArrayOf(1f, 2f, 3f)
        assertEquals(1f, Voiceprint.similarity(a, a), 0.0001f)
        assertEquals(-1f, Voiceprint.similarity(a, floatArrayOf(-1f, -2f, -3f)), 0.0001f)
    }

    @Test
    fun `a voiceprint survives being saved and loaded`() {
        val print = floatArrayOf(0.25f, -0.5f, 0.125f, 3.5f)
        assertTrue(print.contentEquals(Voiceprint.decode(Voiceprint.encode(print))!!))
        assertEquals(null, Voiceprint.decode("not a voiceprint!"))
    }

    @Test
    fun `the average of several recordings is closer to each than they are to a stranger`() {
        val mine = listOf(floatArrayOf(1f, 0.1f, 0f), floatArrayOf(0.9f, 0f, 0.1f))
        val owner = Voiceprint.average(mine)
        val stranger = floatArrayOf(0f, 1f, 0.2f)
        assertTrue(Voiceprint.similarity(owner, mine[0]) > Voiceprint.similarity(owner, stranger))
    }

    @Test
    fun `stricter settings demand a closer match`() {
        assertTrue(VoiceStrictness.RELAXED.threshold < VoiceStrictness.BALANCED.threshold)
        assertTrue(VoiceStrictness.BALANCED.threshold < VoiceStrictness.STRICT.threshold)
    }

    @Test
    fun `audio features have 80 values per 10 ms and no loudness offset`() {
        val tone = ShortArray(16000) { (3000 * kotlin.math.sin(it * 0.2)).toInt().toShort() }
        val features = Fbank.compute(tone)
        assertEquals(98, features.size)
        assertEquals(80, features[0].size)
        val louder = Fbank.compute(ShortArray(16000) { (tone[it] * 3).toShort() })
        assertEquals(features[40][20], louder[40][20], 0.02f)
        assertEquals(0, Fbank.compute(ShortArray(100)).size)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileDisclosureTest {
    private val me = Profile(
        name = "Asha Rao", callMe = "Asha",
        entries = listOf(
            ProfileEntry("wife", "Priya Sharma", EntryKind.PERSON),
            ProfileEntry("mother", "Sunita", EntryKind.PERSON),
            ProfileEntry("home", "14 Lake Road, Pune"),
            ProfileEntry("doctor", "Dr Mehta, cardiology", private = true),
            ProfileEntry("sister", "Anita", EntryKind.PERSON, private = true),
        ),
    )

    private class Store(var current: Profile) : ProfileSource {
        override fun profile() = current
        override fun add(entry: ProfileEntry) {
            current = current.copy(entries = current.entries + entry)
        }
    }

    private class StillDevice : Device {
        val dialled = mutableListOf<String>()
        val searched = mutableListOf<String>()
        override fun observe() = Screen("com.chat", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
        override fun contacts(name: String): List<Contact> {
            searched += name
            return listOf(Contact(name, "+910000000000"))
        }
        override suspend fun placeCall(number: String): String {
            dialled += number
            return "ok"
        }
    }

    private class Owner(private val answer: Boolean = true) : UserChannel {
        val asked = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            asked += question
            return answer
        }
        override fun say(message: String) {}
    }

    @Test
    fun `only the entries a request mentions are picked`() {
        assertEquals(listOf("wife"), Disclosure.relevant(me, "send a message to my wife").map { it.label })
        assertEquals(listOf("mother"), Disclosure.relevant(me, "call mom").map { it.label })
        assertEquals(listOf("wife"), Disclosure.relevant(me, "what did Priya say").map { it.label })
        assertEquals(listOf("home"), Disclosure.relevant(me, "how long to get to my ghar").map { it.label })
        assertTrue(Disclosure.relevant(me, "open the video app and search for music").isEmpty())
    }

    @Test
    fun `private entries are never picked, listed or returned`() {
        assertTrue(Disclosure.relevant(me, "book an appointment with my doctor").isEmpty())
        assertTrue(Disclosure.lookup(me, "doctor").isEmpty())
        assertFalse(Disclosure.labels(me).contains("doctor"))
        assertFalse(Disclosure.labels(me).contains("sister"))
    }

    @Test
    fun `the name is shared only when the request needs it`() {
        assertFalse(Disclosure.needsName("open the chat app"))
        assertTrue(Disclosure.needsName("write an email and sign it from me"))
    }

    @Test
    fun `the planner receives what the request needs and nothing else`() = runTest {
        var seen: PlanRequest? = null
        val planner = Planner { request ->
            seen = request
            Plan.Next(Command.Done("Done."))
        }
        val loop = AgentLoop(this, StillDevice(), Owner(), { RunConfig(policies, dryRun = false) }, { planner }, profile = Store(me))

        loop.submit("send a hello message to my wife on the chat app")
        advanceUntilIdle()

        val request = seen!!
        assertEquals(listOf("wife: Priya Sharma"), request.about)
        val everything = request.about.joinToString() + request.task
        assertFalse(everything.contains("Lake Road"))
        assertFalse(everything.contains("Sunita"))
        assertFalse(everything.contains("Asha"))
        assertFalse(everything.contains("Mehta"))
        assertEquals(setOf("mother", "home"), request.lookups.toSet())
    }

    @Test
    fun `another detail is shared only when the planner asks for it by name`() = runTest {
        val requests = mutableListOf<PlanRequest>()
        var turn = 0
        val planner = Planner { request ->
            requests += request
            if (turn++ == 0) Plan.Next(Command.Lookup("home")) else Plan.Next(Command.Done("Done."))
        }
        val loop = AgentLoop(this, StillDevice(), Owner(), { RunConfig(policies, dryRun = false) }, { planner }, profile = Store(me))

        loop.submit("book a ride for me in the chat app please")
        advanceUntilIdle()

        assertTrue(requests.first().about.isEmpty())
        assertEquals(listOf("home: 14 Lake Road, Pune"), requests.last().about)
    }

    @Test
    fun `a new fact is kept only if the owner agrees`() = runTest {
        var turn = 0
        val offer = { Planner { if (turn++ == 0) Plan.Next(Command.Remember("boss", "Arjun Rao")) else Plan.Next(Command.Done("Ok.")) } }

        val agreed = Store(me)
        AgentLoop(this, StillDevice(), Owner(answer = true), { RunConfig(policies, dryRun = false) }, offer, profile = agreed)
            .submit("my boss is Arjun Rao, keep that in mind")
        advanceUntilIdle()
        assertTrue(agreed.current.entries.any { it.label == "boss" && it.value == "Arjun Rao" && it.kind == EntryKind.PERSON })

        turn = 0
        val declined = Store(me)
        AgentLoop(this, StillDevice(), Owner(answer = false), { RunConfig(policies, dryRun = false) }, offer, profile = declined)
            .submit("my boss is Arjun Rao, keep that in mind")
        advanceUntilIdle()
        assertFalse(declined.current.entries.any { it.label == "boss" })
    }

    @Test
    fun `calling a private contact by relation works on the phone without telling the model`() = runTest {
        val device = StillDevice()
        var seen: PlanRequest? = null
        val planner = Planner { request ->
            seen = request
            Plan.Next(Command.Call("sister"))
        }
        val loop = AgentLoop(this, device, Owner(), { RunConfig(policies, dryRun = false, allowCalls = true) }, { planner }, profile = Store(me))

        loop.submit("ring my sister now please")
        advanceUntilIdle()

        assertEquals(listOf("Anita"), device.searched)
        assertEquals(1, device.dialled.size)
        assertTrue(seen!!.about.isEmpty())
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BatchTest {
    /** A search screen; after typing, the box holds the text and has focus. */
    private class SearchApp(private val hint: String) : Device {
        val executed = mutableListOf<Command>()
        private var typed = false
        override fun observe() = Screen(
            "com.chat",
            listOf(
                UiElement(0, "EditText", if (typed) "hello" else "", hint = hint, editable = true, focused = typed),
                UiElement(1, "Button", "Next", clickable = true),
            ),
        )
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            if (command is Command.Type) typed = true
            return "ok"
        }
    }

    private class Owner(private val answer: Boolean) : UserChannel {
        val asked = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            asked += question
            return answer
        }
        override fun say(message: String) {}
    }

    private fun script(vararg replies: List<Command>): Pair<Planner, () -> Int> {
        var calls = 0
        val queue = ArrayDeque(replies.toList())
        return Planner {
            calls++
            Plan.Next(queue.removeFirstOrNull() ?: listOf(Command.Done("Done.")))
        } to { calls }
    }

    @Test
    fun `type then enter runs from one reply`() = runTest {
        val app = SearchApp(hint = "Search")
        val (planner, calls) = script(listOf(Command.Type(0, "hello"), Command.PressEnter()))
        AgentLoop(this, app, Owner(true), { RunConfig(policies, dryRun = false) }, { planner }).submit("search for hello in chat please")
        advanceUntilIdle()

        assertEquals(listOf<Command>(Command.Type(0, "hello"), Command.PressEnter()), app.executed)
        assertEquals(2, calls())
    }

    @Test
    fun `a batched enter in a message box still asks first`() = runTest {
        val app = SearchApp(hint = "Message")
        val owner = Owner(false)
        val (planner, _) = script(listOf(Command.Type(0, "hello"), Command.PressEnter()))
        AgentLoop(this, app, owner, { RunConfig(policies, dryRun = false) }, { planner }).submit("write hello in the chat box now")
        advanceUntilIdle()

        assertEquals(listOf<Command>(Command.Type(0, "hello")), app.executed)
        assertEquals(1, owner.asked.size)
    }

    @Test
    fun `a step naming an item is not run after the screen has been acted on`() = runTest {
        val app = SearchApp(hint = "Search")
        val (planner, _) = script(listOf(Command.Tap(1), Command.Tap(1)))
        AgentLoop(this, app, Owner(true), { RunConfig(policies, dryRun = false) }, { planner }).submit("tap next twice in the chat app")
        advanceUntilIdle()

        assertEquals(1, app.executed.size)
    }

    @Test
    fun `several actions are read from one reply, and an unreadable one ends the list`() {
        val reply = """{"actions":[{"action":"type","target":0,"text":"hi"},{"action":"press_enter"},{"action":"fly"},{"action":"back"}]}"""
        assertEquals(listOf(Command.Type(0, "hi"), Command.PressEnter()), CommandParser.parseAll(reply))
        assertEquals(listOf<Command>(Command.Back), CommandParser.parseAll("""{"action":"back"}"""))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PictureTest {
    private val shop = AppPolicy(pkg = "com.shop", label = "Shop", canRead = true, canTap = true, canType = true, canSee = true)
    private val blind = shop.copy(pkg = "com.chat", label = "Chat", canSee = false)
    private val bank = shop.copy(pkg = "com.examplebank.mobile", label = "Bank")
    private val apps = listOf(shop, blind, bank)

    private class Camera(private val pkg: String) : Device {
        var pictures = 0
        val executed = mutableListOf<Command>()
        override fun observe() = Screen(
            pkg,
            listOf(
                UiElement(0, "Button", "Pay now", clickable = true, left = 100, top = 800, right = 900, bottom = 900),
                UiElement(1, "ImageView", "", left = 0, top = 0, right = 1000, bottom = 500),
            ),
        )
        override suspend fun picture(): ByteArray {
            pictures++
            return byteArrayOf(1, 2, 3)
        }
        override suspend fun execute(command: Command, screen: Screen): String {
            executed += command
            return "ok"
        }
    }

    private class Quiet : UserChannel {
        override suspend fun confirm(question: String) = false
        override fun say(message: String) {}
    }

    private fun run(pkg: String, command: Command = Command.Done("Done."), block: (Camera, PlanRequest) -> Unit) = runTest {
        val camera = Camera(pkg)
        var seen: PlanRequest? = null
        var turn = 0
        val planner = Planner { request ->
            seen = request
            if (turn++ == 0) Plan.Next(command) else Plan.Next(Command.Done("Done."))
        }
        AgentLoop(this, camera, Quiet(), { RunConfig(apps, dryRun = false) }, { planner }).submit("look at this screen for me please")
        advanceUntilIdle()
        block(camera, seen!!)
    }

    @Test
    fun `a picture is sent only for an app where it is switched on`() {
        run("com.shop") { camera, request -> assertTrue(camera.pictures > 0); assertTrue(request.picture != null) }
        run("com.chat") { camera, request -> assertEquals(0, camera.pictures); assertEquals(null, request.picture) }
    }

    @Test
    fun `no picture is ever taken of a money app, even with the switch on`() {
        run("com.examplebank.mobile") { camera, request -> assertEquals(0, camera.pictures); assertEquals(null, request.picture) }
    }

    @Test
    fun `tapping a spot is judged by what is under it`() {
        val screen = Screen("com.shop", listOf(UiElement(0, "Button", "Pay now", clickable = true, left = 100, top = 800, right = 900, bottom = 900)))
        // Paying is the owner's to press, so a tap on the Pay button is handed back and not asked (it used to ask).
        assertEquals(Verdict.HandBack("\"Pay now\""), SafetyGate.check(Command.TapAt(500, 850), screen, apps))
        assertEquals(Verdict.Allow, SafetyGate.check(Command.TapAt(500, 200), screen, apps))
        assertTrue(SafetyGate.check(Command.TapAt(500, 200, risky = true), screen, apps) is Verdict.Confirm)
    }

    @Test
    fun `tapping a spot is refused where pictures are off`() {
        val screen = Screen("com.chat", emptyList())
        assertTrue(SafetyGate.check(Command.TapAt(500, 500), screen, apps) is Verdict.Deny)
    }

    @Test
    fun `switching pictures on counts as giving more room`() {
        assertTrue(shop.loosens(shop.copy(canSee = false)))
        assertFalse(shop.copy(canSee = false).loosens(shop))
        assertEquals(Command.TapAt(500, 300), CommandParser.parse("""{"action":"tap_at","x":500,"y":300}"""))
    }
}

class RoutineTest {
    private val monday8 = java.time.LocalDateTime.of(2026, 12, 14, 8, 0) // a Monday
    private val routine = Routine(1, "read my messages", hour = 9, minute = 30)

    @Test
    fun `the next run is later today if the time has not passed, otherwise tomorrow`() {
        assertEquals(monday8.withHour(9).withMinute(30), Routines.next(routine, monday8))
        assertEquals(monday8.plusDays(1).withHour(9).withMinute(30), Routines.next(routine, monday8.withHour(10)))
    }

    @Test
    fun `days are respected`() {
        val friday10 = java.time.LocalDateTime.of(2026, 12, 18, 10, 0)
        val weekdays = routine.copy(days = Routines.WEEKDAYS)
        assertEquals(java.time.DayOfWeek.MONDAY, Routines.next(weekdays, friday10)!!.dayOfWeek)
        assertEquals(java.time.DayOfWeek.SATURDAY, Routines.next(routine.copy(days = Routines.WEEKENDS), friday10)!!.dayOfWeek)
    }

    @Test
    fun `a routine that is off, or has no days, never runs`() {
        assertEquals(null, Routines.next(routine.copy(enabled = false), monday8))
        assertEquals(null, Routines.next(routine.copy(days = emptySet()), monday8))
    }

    @Test
    fun `times are read in the ways people type them`() {
        assertEquals(8 to 30, Routines.parseTime("8:30"))
        assertEquals(18 to 0, Routines.parseTime("18"))
        assertEquals(7 to 5, Routines.parseTime("07.05"))
        assertEquals(null, Routines.parseTime("25:00"))
        assertEquals(null, Routines.parseTime("morning"))
        assertEquals("9:30 on weekdays", Routines.describe(routine.copy(days = Routines.WEEKDAYS)))
    }
}

class WakeWordTest {
    @Test
    fun `speech that starts with the name is for Kindly`() {
        assertEquals("open my messages", WakeWord.match("Kindly, open my messages."))
        assertEquals("call priya", WakeWord.match("Hey Kindly call Priya"))
        assertEquals("", WakeWord.match("Kindly"))
        assertEquals("go back", WakeWord.match("Kindley go back"))
    }

    @Test
    fun `other speech is ignored, even when it mentions the name later`() {
        assertEquals(null, WakeWord.match("open my messages"))
        assertEquals(null, WakeWord.match("would you kindly pass the salt"))
        assertEquals(null, WakeWord.match(""))
        assertEquals(null, WakeWord.match("hey there"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LatestFixesTest {
    private class StillDevice : Device {
        override fun observe() = Screen("com.chat", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    private class Quiet : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    private class Store(val current: Profile) : ProfileSource {
        override fun profile() = current
        override fun add(entry: ProfileEntry) {}
    }

    @Test
    fun `a call that names an app is sent into that app, not refused`() = runTest {
        val requests = mutableListOf<PlanRequest>()
        var turn = 0
        val planner = Planner { request ->
            requests += request
            if (turn++ == 0) Plan.Next(Command.Call("Priya")) else Plan.Next(Command.Done("Calling in Chat."))
        }
        val user = Quiet()
        AgentLoop(this, StillDevice(), user, { RunConfig(policies, dryRun = false, allowCalls = false) }, { planner }).submit("call Priya on chat")
        advanceUntilIdle()

        assertEquals("Calling in Chat.", user.said.single())
        assertTrue(requests.last().history.single().contains("inside Chat"))
    }

    @Test
    fun `the owner is addressed by name only while that is switched on`() = runTest {
        suspend fun styleFor(profile: Profile): String {
            var style = ""
            val planner = Planner { request ->
                style = request.style
                Plan.Next(Command.Done("Done."))
            }
            AgentLoop(this, StillDevice(), Quiet(), { RunConfig(policies, dryRun = false) }, { planner }, profile = Store(profile)).submit("what is on this screen right now")
            advanceUntilIdle()
            return style
        }
        assertTrue(styleFor(Profile(name = "Asha Rao", callMe = "Asha")).contains("Address the owner as Asha"))
        assertFalse(styleFor(Profile(name = "Asha Rao", callMe = "Asha", useName = false)).contains("Asha"))
        assertFalse(styleFor(Profile()).contains("Address"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ExactNameTest {
    private val chats = Screen(
        "com.chat",
        listOf(
            UiElement(0, "TextView", "Riya Germany", clickable = true),
            UiElement(1, "TextView", "Riya ❤️", clickable = true),
            UiElement(2, "TextView", "Mum", clickable = true),
        ),
    )

    @Test
    fun `saying the exact name never selects a longer one`() {
        val better = Names.exactInstead("call riya on chat", chats, chats.element(0)!!)
        assertEquals(1, better?.index)
    }

    @Test
    fun `saying the longer name is respected`() {
        assertEquals(null, Names.exactInstead("call riya germany on chat", chats, chats.element(0)!!))
        assertEquals(null, Names.exactInstead("call riya on chat", chats, chats.element(1)!!))
        assertEquals(null, Names.exactInstead("message mum", chats, chats.element(2)!!))
    }

    @Test
    fun `contacts are narrowed to the exact name, ignoring emoji and case`() {
        val contacts = listOf(Contact("Riya Germany", "+4911"), Contact("Riya ❤️", "+9122"))
        assertEquals(listOf("+9122"), Names.narrow("riya", contacts) { it.name }.map { it.number })
        assertEquals(listOf("+4911"), Names.narrow("Riya Germany", contacts) { it.name }.map { it.number })
        assertEquals(2, Names.narrow("wife", contacts) { it.name }.size)
    }

    @Test
    fun `a wrong pick by the planner is caught and the exact chat is used`() = runTest {
        val tapped = mutableListOf<Int>()
        val device = object : Device {
            override fun observe() = chats
            override suspend fun execute(command: Command, screen: Screen): String {
                if (command is Command.Tap) tapped += command.target
                return "ok"
            }
        }
        val user = object : UserChannel {
            override suspend fun confirm(question: String) = true
            override fun say(message: String) {}
        }
        val seen = mutableListOf<List<String>>()
        var turn = 0
        val planner = Planner { request ->
            seen += request.history
            when (turn++) {
                0 -> Plan.Next(Command.Tap(0)) // the planner wrongly goes for "Riya Germany"
                1 -> Plan.Next(Command.Tap(1))
                else -> Plan.Next(Command.Done("Opened Riya."))
            }
        }
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { planner }).submit("open my chat with riya")
        advanceUntilIdle()

        assertEquals(listOf(1), tapped)
        assertTrue(seen[1].single().contains("item [1]"))
    }

    @Test
    fun `with two partial matches and no exact one, a phone call asks which`() = runTest {
        val device = object : Device {
            val dialled = mutableListOf<String>()
            override fun observe() = Screen("com.chat", emptyList())
            override suspend fun execute(command: Command, screen: Screen) = "ok"
            override fun contacts(name: String) =
                Names.narrow(name, listOf(Contact("Riya Germany", "+4911"), Contact("Riya", "+9122")).filter { it.name.contains(name, ignoreCase = true) }) { it.name }
            override suspend fun placeCall(number: String): String {
                dialled += number
                return "ok"
            }
        }
        val said = mutableListOf<String>()
        val user = object : UserChannel {
            override suspend fun confirm(question: String) = true
            override fun say(message: String) {
                said += message
            }
        }
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false, allowCalls = true) }, { Planner { Plan.Next(Command.Call("Riya")) } })
            .submit("ring riya for me please")
        advanceUntilIdle()
        assertEquals(listOf("+9122"), device.dialled)

        device.dialled.clear()
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false, allowCalls = true) }, { Planner { Plan.Next(Command.Call("Riy")) } })
            .submit("ring my better half for me please")
        advanceUntilIdle()
        assertTrue(device.dialled.isEmpty())
        assertTrue(said.last().contains("Which one"))
    }
}

/** The exact-name rule knows no names of its own. These run it over many different ones. */
class ExactNameIsGeneralTest {
    private fun list(vararg names: String) = Screen("com.chat", names.mapIndexed { i, n -> UiElement(i, "TextView", n, clickable = true) })

    // Each row: the short name, and a longer entry that starts with it.
    private val pairs = listOf(
        "Dev" to "Dev other",
        "Rahul" to "Rahul Office",
        "Mum" to "Mum New Number",
        "Dr Mehta" to "Dr Mehta Clinic",
        "राहुल" to "राहुल ऑफिस",
        "Sam 2" to "Sam 2 Work",
        "A" to "A B",
    )

    @Test
    fun `whatever the names are, saying the short one never selects the longer one`() {
        for ((short, long) in pairs) {
            // Order on screen must not matter either.
            for (screen in listOf(list(long, short, "Someone Else"), list("Someone Else", short, long))) {
                val wrong = screen.elements.first { it.label == long }
                val right = screen.elements.first { it.label == short }
                assertEquals("said \"$short\"", right.index, Names.exactInstead("please call $short on chat", screen, wrong)?.index)
                assertEquals("said \"$long\"", null, Names.exactInstead("please call $long on chat", screen, wrong))
                assertEquals("tapping \"$short\" itself", null, Names.exactInstead("please call $short on chat", screen, right))
            }
        }
    }

    @Test
    fun `contacts follow the same rule for any names`() {
        for ((short, long) in pairs) {
            val book = listOf(Contact(long, "2"), Contact(short, "1"))
            assertEquals("said \"$short\"", listOf("1"), Names.narrow(short, book) { it.name }.map { it.number })
            assertEquals("said \"$long\"", listOf("2"), Names.narrow(long, book) { it.name }.map { it.number })
            assertEquals("upper case", listOf("1"), Names.narrow(short.uppercase(), book) { it.name }.map { it.number })
        }
    }

    @Test
    fun `when neither entry is exactly what was said, both stay as candidates so the owner is asked`() {
        val book = listOf(Contact("Dev other", "2"), Contact("Dev home", "1"))
        assertEquals(2, Names.narrow("Dev", book) { it.name }.size)
    }

    @Test
    fun `a name that only appears inside another word is not treated as said`() {
        val screen = list("Ann Marie", "Ann")
        assertEquals(null, Names.exactInstead("open my chat with joanne about the annual plan", screen, screen.element(0)!!))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UnknownPersonTest {
    private class Book(var current: Profile = Profile()) : ProfileSource {
        override fun profile() = current
        override fun add(entry: ProfileEntry) {
            current = current.copy(entries = current.entries + entry)
        }
    }

    private class Quiet : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    private val still = object : Device {
        override fun observe() = Screen("com.chat", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    @Test
    fun `a relation nobody has named is spotted, in several ways of saying it`() {
        val empty = Profile()
        assertEquals("wife", Disclosure.unknownPerson(empty, "call my wife on chat"))
        assertEquals("mom", Disclosure.unknownPerson(empty, "Message mom that I'm late"))
        assertEquals("bhai", Disclosure.unknownPerson(empty, "mere bhai ko call karo"))
        assertEquals(null, Disclosure.unknownPerson(empty, "call Dev on chat"))
        assertEquals(null, Disclosure.unknownPerson(empty, "find a present for a wife"))
        val known = Profile(entries = listOf(ProfileEntry("wife", "Asha", EntryKind.PERSON)))
        assertEquals(null, Disclosure.unknownPerson(known, "call my wife"))
        assertEquals(null, Disclosure.unknownPerson(known, "call my biwi"))
    }

    @Test
    fun `with nobody saved it does not ask or give up, it is told to search for the word as a name`() = runTest {
        val user = Quiet()
        val tasks = mutableListOf<PlanRequest>()
        val planner = Planner { request ->
            tasks += request
            Plan.Next(Command.Done("Opened the chat."))
        }
        AgentLoop(this, still, user, { RunConfig(policies, dryRun = false) }, { planner }, profile = Book()).submit("call my wife on chat")
        advanceUntilIdle()
        assertEquals("Opened the chat.", user.said.single())
        assertTrue(tasks.single().task.startsWith("call my wife on chat"))
        assertTrue(tasks.single().task.contains("Search for \"wife\""))
    }

    @Test
    fun `a saved person is used and no search hint is added`() = runTest {
        val tasks = mutableListOf<PlanRequest>()
        val planner = Planner { request ->
            tasks += request
            Plan.Next(Command.Done("ok"))
        }
        val book = Book(Profile(entries = listOf(ProfileEntry("wife", "Asha", EntryKind.PERSON))))
        AgentLoop(this, still, Quiet(), { RunConfig(policies, dryRun = false) }, { planner }, profile = book).submit("call my wife on chat")
        advanceUntilIdle()
        assertEquals("call my wife on chat", tasks.single().task)
        assertTrue(tasks.single().about.any { it.contains("Asha") })
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FreshStartTest {
    private val still = object : Device {
        override fun observe() = Screen("com.chat", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }
    private val quiet = object : UserChannel {
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {}
    }

    @Test
    fun `instructions and follow-ups are told apart`() {
        assertTrue(FreshStart.isNewRequest("call Dev on WhatsApp"))
        assertTrue(FreshStart.isNewRequest("Kindly, open Blinkit and search for milk"))
        assertFalse(FreshStart.isNewRequest("Riya Germany"))
        assertFalse(FreshStart.isNewRequest("call her again"))
        assertFalse(FreshStart.isNewRequest("yes"))
        assertTrue(FreshStart.refersBack("call her again"))
        assertTrue(FreshStart.refersBack("the other one"))
        assertFalse(FreshStart.refersBack("call Dev on WhatsApp"))
    }

    @Test
    fun `a request for someone else carries nothing over from the one before`() = runTest {
        val tasks = mutableListOf<String>()
        var turn = 0
        val planner = Planner { request ->
            tasks += request.task
            if (turn++ == 0) Plan.Next(Command.AskUser("I can't find your wife. What is her exact name?")) else Plan.Next(Command.Done("Done."))
        }
        val loop = AgentLoop(this, still, quiet, { RunConfig(policies, dryRun = false) }, { planner })
        loop.submit("call my wife on chat")
        advanceUntilIdle()
        loop.submit("call Dev on chat", continuing = true)
        advanceUntilIdle()
        assertEquals("call Dev on chat", tasks.last())
        assertFalse(tasks.last().contains("wife"))
    }

    @Test
    fun `an answer to a question still reaches the question, and a follow-up still gets its context`() = runTest {
        val tasks = mutableListOf<String>()
        var turn = 0
        val planner = Planner { request ->
            tasks += request.task
            if (turn++ == 0) Plan.Next(Command.AskUser("Which one, Dev or Dev other?")) else Plan.Next(Command.Done("Called Dev other."))
        }
        val loop = AgentLoop(this, still, quiet, { RunConfig(policies, dryRun = false) }, { planner })
        loop.submit("call Dev on chat")
        advanceUntilIdle()
        loop.submit("Dev other", continuing = true)
        advanceUntilIdle()
        assertTrue(tasks[1].contains("Which one, Dev or Dev other?") && tasks[1].contains("The user answered: Dev other"))

        loop.submit("call him again", continuing = true)
        advanceUntilIdle()
        assertTrue(tasks[2].contains("Called Dev other."))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FetchedDetailTest {
    private val form = Screen("com.chat", listOf(UiElement(0, "EditText", "", hint = "Message", clickable = true, editable = true)))

    private class Typing : Device {
        val typed = mutableListOf<String>()
        override fun observe() = Screen("com.chat", listOf(UiElement(0, "EditText", "", hint = "Message", clickable = true, editable = true)))
        override suspend fun execute(command: Command, screen: Screen): String {
            if (command is Command.Type) typed += command.text
            return "ok"
        }
    }

    private class Asked(private val answer: Boolean) : UserChannel {
        val questions = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            questions += question
            return answer
        }
        override fun say(message: String) {}
    }

    private val book = object : ProfileSource {
        override fun profile() = Profile(entries = listOf(ProfileEntry("home", "14 Lake Road, Pune"), ProfileEntry("wife", "Asha", EntryKind.PERSON)))
        override fun add(entry: ProfileEntry) {}
    }

    private fun planner(vararg steps: Command): Planner {
        var turn = 0
        return Planner { Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") }) }
    }

    @Test
    fun `a detail the model fetched by itself is not typed without the owner's yes`() = runTest {
        val device = Typing()
        val user = Asked(answer = false)
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { planner(Command.Lookup("home"), Command.Type(0, "14 Lake Road, Pune")) }, profile = book)
            .submit("reply to this chat with a thumbs up")
        advanceUntilIdle()
        assertTrue(user.questions.any { it.contains("saved \"home\"") })
        assertTrue(device.typed.isEmpty())
    }

    @Test
    fun `with the owner's yes it is typed`() = runTest {
        val device = Typing()
        val user = Asked(answer = true)
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { planner(Command.Lookup("home"), Command.Type(0, "I live at 14 Lake Road, Pune")) }, profile = book)
            .submit("reply to this chat with a thumbs up")
        advanceUntilIdle()
        assertEquals(listOf("I live at 14 Lake Road, Pune"), device.typed)
    }

    @Test
    fun `rewording or splitting the detail does not get it past the question`() = runTest {
        val device = Typing()
        val user = Asked(answer = false)
        val steps = planner(Command.Lookup("home"), Command.Type(0, "14-Lake-Road"), Command.Type(0, "pune, lake rd fourteen"))
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { steps }, profile = book)
            .submit("reply to this chat with a thumbs up")
        advanceUntilIdle()
        assertEquals(2, user.questions.count { it.contains("saved \"home\"") })
        assertTrue(device.typed.isEmpty())
    }

    @Test
    fun `a detail the owner's own request mentions needs no extra question`() = runTest {
        val device = Typing()
        val user = Asked(answer = true)
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { planner(Command.Type(0, "14 Lake Road, Pune")) }, profile = book)
            .submit("type my home address in this chat")
        advanceUntilIdle()
        assertTrue(user.questions.none { it.contains("looked up") })
        assertEquals(listOf("14 Lake Road, Pune"), device.typed)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionsTest {
    private val field = Screen("com.chat", listOf(UiElement(0, "EditText", "", hint = "Message", clickable = true, editable = true)))

    private class Recording : Connections {
        val used = mutableListOf<String>()
        var reply = "ok, 1 events on Wed 17 Dec:\nWed 17 Dec 15:00 to 16:00: Dentist"
        var handedTo = ""
        override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
            handedTo = app
            used += "$connection.$action ${args.toSortedMap()}"
            return reply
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

    private val phone = object : Device {
        val typed = mutableListOf<String>()
        override fun observe() = field
        override suspend fun execute(command: Command, screen: Screen): String {
            if (command is Command.Type) typed += command.text
            return "ok"
        }
    }

    private fun planner(vararg steps: Command): Pair<Planner, MutableList<PlanRequest>> {
        val seen = mutableListOf<PlanRequest>()
        var turn = 0
        return Planner { request ->
            seen += request
            Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") })
        } to seen
    }

    private val listEvents = Command.Use("calendar", "list_events", mapOf("from" to "2026-12-17"))
    private val addEvent = Command.Use("calendar", "create_event", mapOf("title" to "Dentist", "start" to "2026-12-17T15:00"))
    private val alarm = Command.Use("clock", "set_alarm", mapOf("time" to "07:30"))

    @Test
    fun `the model's reply for a connection is read, with its arguments`() {
        val parsed = CommandParser.parse("""{"action":"use","connection":"calendar","do":"create_event","args":{"title":"Dentist","start":"2026-12-17T15:00"}}""")
        assertEquals(addEvent, parsed)
        assertEquals(null, CommandParser.parse("""{"action":"use","connection":"calendar"}"""))
    }

    @Test
    fun `a connection that is off is refused, whatever is asked of it`() {
        assertTrue(SafetyGate.checkUse(listEvents, emptyMap()) is Verdict.Deny)
        assertTrue(SafetyGate.checkUse(addEvent, mapOf("calendar" to Reach.OFF)) is Verdict.Deny)
        assertTrue(SafetyGate.checkUse(alarm, mapOf("calendar" to Reach.ACT)) is Verdict.Deny)
    }

    @Test
    fun `look only reads and never changes`() {
        val look = mapOf("calendar" to Reach.LOOK)
        assertEquals(Verdict.Allow, SafetyGate.checkUse(listEvents, look))
        assertTrue(SafetyGate.checkUse(addEvent, look) is Verdict.Deny)
    }

    @Test
    fun `adding to the calendar asks first, an alarm does not, and neither exists unless named`() {
        val act = mapOf("calendar" to Reach.ACT, "clock" to Reach.ACT)
        assertTrue(SafetyGate.checkUse(addEvent, act) is Verdict.Confirm)
        assertEquals(Verdict.Allow, SafetyGate.checkUse(alarm, act))
        assertTrue(SafetyGate.checkUse(Command.Use("calendar", "delete_everything"), act) is Verdict.Deny)
        assertTrue(SafetyGate.checkUse(Command.Use("bank", "pay"), act) is Verdict.Deny)
        // The ordinary gate never lets one through by accident.
        assertTrue(SafetyGate.check(addEvent, field, policies) is Verdict.Deny)
    }

    @Test
    fun `a connection goes exactly as far as the app it belongs to`() {
        val calendar = AppPolicy("com.cal", "Calendar", canRead = true, canTap = true, canType = true)
        assertEquals(emptyMap<String, Reach>(), Reaches.from(listOf(calendar)))
        assertEquals(mapOf("calendar" to Reach.ACT), Reaches.from(listOf(calendar.copy(connection = "calendar"))))
        // Look only, or "never allow" changes, means the connection only reads.
        assertEquals(Reach.LOOK, Reaches.of(calendar.copy(connection = "calendar", canTap = false, canType = false)))
        assertEquals(Reach.LOOK, Reaches.of(calendar.copy(connection = "calendar", blockSensitive = true)))
        assertEquals(Reach.OFF, Reaches.of(calendar.copy(connection = "calendar", canRead = false)))
    }

    @Test
    fun `choosing a direct connection counts as giving more room, going back to the screen does not`() {
        val screen = AppPolicy("com.cal", "Calendar")
        assertTrue(screen.copy(connection = "calendar").loosens(screen))
        assertFalse(screen.loosens(screen.copy(connection = "calendar")))
    }

    @Test
    fun `an app set to ask before every step asks even for an alarm`() {
        val clock = AppPolicy("com.clock", "Clock", connection = "clock", confirmEveryStep = true)
        val config = RunConfig(listOf(clock), dryRun = false)
        assertTrue(SafetyGate.checkUse(alarm, config.connections, config.askAlways) is Verdict.Confirm)
        assertEquals(Verdict.Allow, SafetyGate.checkUse(alarm, RunConfig(listOf(clock.copy(confirmEveryStep = false)), dryRun = false).connections))
    }

    @Test
    fun `a job is handed to the allowed app the connection belongs to, and to no other`() = runTest {
        val connections = Recording().apply { reply = "ok, directions are on screen" }
        val maps = AppPolicy("com.maps.mine", "Maps", canRead = true, canTap = true, connection = "maps")
        val (plan, _) = planner(Command.Use("maps", "navigate", mapOf("to" to "the airport")))
        AgentLoop(this, phone, Asked(true), { RunConfig(policies + maps, dryRun = false) }, { plan }, connections = connections).submit("take me to the airport")
        advanceUntilIdle()
        assertEquals("com.maps.mine", connections.handedTo)
    }

    @Test
    fun `a web address is always shown to the owner before it is opened`() {
        val browser = AppPolicy("com.browser", "Browser", canRead = true, canTap = true, connection = "web")
        val open = Command.Use("web", "open", mapOf("url" to "https://example.com/?q=secret"))
        assertTrue(SafetyGate.checkUse(open, Reaches.from(listOf(browser))) is Verdict.Confirm)
    }

    @Test
    fun `after reading the calendar, a search or a route asks first, and a no sends nothing`() = runTest {
        val connections = Recording()
        val user = Asked(false)
        val apps = listOf(
            AppPolicy("com.cal", "Calendar", canRead = true, canTap = true, connection = "calendar"),
            AppPolicy("com.browser", "Browser", canRead = true, canTap = true, connection = "web"),
        )
        val (plan, _) = planner(listEvents, Command.Use("web", "search", mapOf("query" to "Dentist at 15:00 with Dr Rao")))
        AgentLoop(this, phone, user, { RunConfig(apps, dryRun = false) }, { plan }, connections = connections).submit("what's on tomorrow")
        advanceUntilIdle()
        assertEquals(1, connections.used.size) // only the calendar was read; the search never went out
        assertTrue(user.questions.single().contains("search the web"))
    }

    @Test
    fun `with nothing read beforehand, a route starts without a question`() = runTest {
        val connections = Recording().apply { reply = "ok, directions are on screen" }
        val user = Asked(true)
        val home = object : Device {
            override fun observe() = Screen("com.launcher", emptyList())
            override suspend fun execute(command: Command, screen: Screen) = "ok"
        }
        val maps = listOf(AppPolicy("com.maps.mine", "Maps", canRead = true, canTap = true, connection = "maps"))
        val (plan, _) = planner(Command.Use("maps", "navigate", mapOf("to" to "the airport")))
        AgentLoop(this, home, user, { RunConfig(maps, dryRun = false) }, { plan }, connections = connections).submit("take me to the airport")
        advanceUntilIdle()
        assertTrue(user.questions.isEmpty())
        assertEquals(1, connections.used.size)
    }

    @Test
    fun `every connection can be described, and look only never opens or changes anything`() {
        for (connection in Catalog.ALL.filterNot { it.standalone }) { // tools are switched on in Settings, not through an app: ToolsTest covers them
            val app = AppPolicy("pkg.${connection.id}", connection.label, canRead = true, canTap = false, connection = connection.id)
            for (action in connection.actions) {
                val verdict = SafetyGate.checkUse(Command.Use(connection.id, action.name), Reaches.from(listOf(app)))
                assertEquals("${connection.id}.${action.name}", action.changes, verdict is Verdict.Deny)
            }
            assertTrue(connection.what.isNotBlank() && connection.actions.all { it.label.isNotBlank() })
        }
    }

    @Test
    fun `the planner is told only about connections that are on, and only what each may do`() {
        assertTrue(Catalog.describe(emptyMap()).isEmpty())
        val look = Catalog.describe(mapOf("calendar" to Reach.LOOK)).single()
        assertTrue(look.startsWith("calendar:") && look.contains("list_events") && !look.contains("create_event"))
        assertEquals(2, Catalog.describe(mapOf("calendar" to Reach.ACT, "clock" to Reach.ACT)).size)
    }

    @Test
    fun `reading the calendar runs straight away and the result reaches the planner`() = runTest {
        val connections = Recording()
        val user = Asked(true)
        val (plan, seen) = planner(listEvents, Command.Done("You have the dentist at three."))
        AgentLoop(this, phone, user, { RunConfig(policies, dryRun = false, connections = mapOf("calendar" to Reach.LOOK)) }, { plan }, connections = connections, clock = { "Wednesday" })
            .submit("what's on tomorrow")
        advanceUntilIdle()
        assertEquals(1, connections.used.size)
        assertTrue(user.questions.isEmpty())
        assertTrue(seen[1].history.single().contains("Dentist"))
        assertEquals("Wednesday", seen.first().now)
        assertEquals("You have the dentist at three.", user.said.single())
    }

    @Test
    fun `adding an event waits for a yes, and a no means nothing is added`() = runTest {
        for (answer in listOf(true, false)) {
            val connections = Recording()
            val user = Asked(answer)
            val (plan, _) = planner(addEvent)
            AgentLoop(this, phone, user, { RunConfig(policies, dryRun = false, connections = mapOf("calendar" to Reach.ACT)) }, { plan }, connections = connections)
                .submit("add the dentist tomorrow at three")
            advanceUntilIdle()
            assertTrue(user.questions.single().contains("Dentist"))
            assertEquals(if (answer) 1 else 0, connections.used.size)
        }
    }

    @Test
    fun `with the connection off nothing runs and the planner is told to find another way`() = runTest {
        val connections = Recording()
        val (plan, seen) = planner(addEvent)
        AgentLoop(this, phone, Asked(true), { RunConfig(policies, dryRun = false) }, { plan }, connections = connections).submit("add the dentist tomorrow at three")
        advanceUntilIdle()
        assertTrue(connections.used.isEmpty())
        assertTrue(seen[1].history.single().contains("refused"))
    }

    @Test
    fun `in dry run a connection is described and not used`() = runTest {
        val connections = Recording()
        val user = Asked(true)
        val (plan, _) = planner(alarm)
        AgentLoop(this, phone, user, { RunConfig(policies, dryRun = true, connections = mapOf("clock" to Reach.ACT)) }, { plan }, connections = connections).submit("wake me at half seven")
        advanceUntilIdle()
        assertTrue(connections.used.isEmpty())
        assertTrue(user.said.single().startsWith("Dry run"))
    }

    @Test
    fun `what was read from the calendar is not typed into an app without asking`() = runTest {
        val user = Asked(false)
        val (plan, _) = planner(listEvents, Command.Type(0, "Dentist at 15:00"))
        AgentLoop(this, phone, user, { RunConfig(policies, dryRun = false, connections = mapOf("calendar" to Reach.LOOK)) }, { plan }, connections = Recording())
            .submit("tell the chat what I have on tomorrow")
        advanceUntilIdle()
        assertEquals(1, user.questions.size)
        assertTrue(phone.typed.isEmpty())
    }

    @Test
    fun `a card number in what a connection returns is masked before the planner sees it`() = runTest {
        val connections = Recording().apply { reply = "ok, 1 events:\nPay with card 4111 1111 1111 1111" }
        val (plan, seen) = planner(listEvents)
        AgentLoop(this, phone, Asked(true), { RunConfig(policies, dryRun = false, connections = mapOf("calendar" to Reach.LOOK)) }, { plan }, connections = connections).submit("what's on tomorrow")
        advanceUntilIdle()
        assertFalse(seen[1].history.single().contains("4111 1111 1111 1111"))
    }
}

class MaskingTest {
    private fun hidden(text: String, secret: String, strict: Boolean = false) {
        val out = Redactor.text(text, strict)
        assertFalse("still shows \"$secret\" in: $out", out.contains(secret))
    }

    private fun kept(text: String, strict: Boolean = false) = assertEquals(text, Redactor.text(text, strict))

    @Test
    fun `money and identity numbers are hidden`() {
        hidden("Card 4111 1111 1111 1111 exp 12/29", "4111 1111 1111 1111")
        hidden("A/c no 123456789012 IFSC HDFC0001234", "123456789012")
        hidden("Account number: 00112233445566", "00112233445566")
        hidden("IBAN DE89 3704 0044 0532 0130 00", "3704 0044")
        hidden("Aadhaar 2345 6789 0123", "2345 6789 0123")
        hidden("PAN: ABCDE1234F", "ABCDE1234F")
        hidden("Pay to asha@okhdfcbank", "asha@okhdfcbank")
        hidden("Passport no. Z1234567", "Z1234567")
    }

    @Test
    fun `codes, passwords and keys are hidden`() {
        hidden("Your OTP is 482913. Do not share it.", "482913")
        hidden("UPI PIN 4821", "4821")
        hidden("CVV 123", "123")
        hidden("Wifi password: Sunflower#2024", "Sunflower#2024")
        hidden("api_key = abcd1234efgh5678", "abcd1234efgh5678")
        hidden("Use sk-proj-AbCdEf0123456789AbCdEf0123456789", "AbCdEf0123456789")
        hidden("token eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcDEF123456", "eyJzdWIiOiIxMjM0NTY3ODkwIn0")
    }

    @Test
    fun `ordinary text and ordinary numbers are left alone`() {
        kept("Milk 1 L, ₹68")
        kept("Meeting at 15:00 in room 204")
        kept("Order 78451236 arrives Friday")
        kept("Call Sam on 98765 43210")
        kept("Write to sam@example.com")
        kept("The password field is empty")
        kept("12 unread messages")
    }

    @Test
    fun `strict mode also hides phone numbers and email addresses`() {
        hidden("Call Sam on +91 98765 43210", "98765 43210", strict = true)
        hidden("Write to sam@example.com", "sam@example.com", strict = true)
        kept("Meeting at 15:00 in room 204", strict = true)
        kept("Milk 1 L, ₹68", strict = true)
    }

    @Test
    fun `the hint inside a field is masked as well as its text`() {
        val screen = Screen("com.chat", listOf(UiElement(0, "EditText", "", hint = "OTP 482913", clickable = true, editable = true)))
        assertFalse(Redactor.screen(screen).elements.single().hint.contains("482913"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RequestMaskingTest {
    @Test
    fun `a card number said aloud in a request never reaches the model`() = runTest {
        var sent = ""
        val device = object : Device {
            override fun observe() = Screen("com.chat", emptyList())
            override suspend fun execute(command: Command, screen: Screen) = "ok"
        }
        val user = object : UserChannel {
            override suspend fun confirm(question: String) = true
            override fun say(message: String) {}
        }
        val planner = Planner { request ->
            sent = request.task
            Plan.Next(Command.Done("ok"))
        }
        AgentLoop(this, device, user, { RunConfig(policies, dryRun = false) }, { planner }).submit("fill in my card 4111 1111 1111 1111 on this page")
        advanceUntilIdle()
        assertFalse(sent.contains("4111 1111 1111 1111"))
        assertTrue(sent.contains("[card number hidden]"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TwoCopiesTest {
    /** A phone with two copies of the chat app: opening it shows a "which one?" question until one is picked. */
    private class DualPhone(private val picks: Boolean) : Device {
        var front = "com.launcher"
        var chooserShown = false
        var picked = 0
        val tapped = mutableListOf<String>()
        override fun observe(): Screen = when (front) {
            "com.chat" -> Screen("com.chat", listOf(UiElement(0, "ImageButton", "Send", clickable = true), UiElement(1, "ImageButton", "Voice call", clickable = true)))
            else -> Screen(front, emptyList())
        }
        override suspend fun execute(command: Command, screen: Screen): String {
            if (command is Command.OpenApp) {
                front = "android"
                chooserShown = true
            }
            if (command is Command.Tap) tapped += screen.element(command.target)?.label.orEmpty()
            return "ok"
        }
        override suspend fun chooseCopy(label: String): Boolean {
            if (!chooserShown || !picks) return false
            picked++
            chooserShown = false
            front = "com.chat"
            return true
        }
    }

    private class Hands(private val phone: DualPhone) : Connections {
        var used = 0
        override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
            used++
            phone.front = "android"
            phone.chooserShown = true
            return "ok, the chat is open with the message already typed. It is NOT sent yet: tap the Send button on the screen now to send it"
        }
    }

    private val user = object : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    private val chat = listOf(AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true, connection = "whatsapp"))

    @Test
    fun `when the phone asks which copy, the one with the app's name is picked and the message goes on to be sent`() = runTest {
        val phone = DualPhone(picks = true)
        val hands = Hands(phone)
        var turn = 0
        val planner = Planner {
            when (turn++) {
                0 -> Plan.Next(Command.Use("whatsapp", "chat", mapOf("to" to "+911234567890", "text" to "On my way")))
                1 -> Plan.Next(Command.Tap(0, risky = true))
                else -> Plan.Next(Command.Done("Sent."))
            }
        }
        AgentLoop(this, phone, user, { RunConfig(chat, dryRun = false) }, { planner }, connections = hands).submit("message Sam on chat that I'm on my way")
        advanceUntilIdle()
        assertEquals(1, phone.picked)
        assertEquals(1, hands.used)
        assertEquals(listOf("Send"), phone.tapped)
        assertEquals("Sent.", user.said.last())
    }

    @Test
    fun `opening the app by name gets past the same question`() = runTest {
        val phone = DualPhone(picks = true)
        var turn = 0
        val planner = Planner {
            if (turn++ == 0) Plan.Next(Command.OpenApp("Chat")) else Plan.Next(Command.Tap(1, risky = true))
        }
        val loop = AgentLoop(this, phone, user, { RunConfig(chat, dryRun = false) }, { planner }, maxSteps = 2)
        loop.submit("call Sam on chat")
        advanceUntilIdle()
        assertEquals(1, phone.picked)
        assertEquals(listOf("Voice call"), phone.tapped)
    }

    @Test
    fun `a shortcut that gets nowhere is not tried a third time`() = runTest {
        val phone = DualPhone(picks = false)
        val hands = Hands(phone)
        val asked = mutableListOf<List<String>>()
        val same = Command.Use("whatsapp", "chat", mapOf("to" to "+911234567890"))
        var turn = 0
        val planner = Planner { request ->
            asked += request.history
            if (turn++ < 4) Plan.Next(same) else Plan.Next(Command.Done("I could not open the chat."))
        }
        AgentLoop(this, phone, user, { RunConfig(chat, dryRun = false) }, { planner }, connections = hands).submit("message Sam on chat")
        advanceUntilIdle()
        assertEquals(2, hands.used)
        assertTrue(asked.last().any { it.contains("already been tried twice") })
    }
}

class AskingTest {
    @Test
    fun `the question before adding an event reads like a sentence`() {
        val question = Asking.about(Command.Use("calendar", "create_event", mapOf("title" to "Dentist", "start" to "2026-12-17T15:00")), "Should I add an event?")
        assertEquals("Should I add \"Dentist\" to your calendar at 2026-12-17 15:00?", question)
    }

    @Test
    fun `a web address is shown in full before it is opened`() {
        val question = Asking.about(Command.Use("web", "open", mapOf("url" to "https://example.com/a?b=c")), "Should I open a web page?")
        assertTrue(question.contains("https://example.com/a?b=c"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NoUnaskedCallTest {
    private val phone = object : Device {
        val dialled = mutableListOf<String>()
        override fun observe() = Screen("com.video", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
        override fun contacts(name: String) = listOf(Contact("Sam", "+911234567890"))
        override suspend fun placeCall(number: String): String {
            dialled += number
            return "ok"
        }
    }

    private class Said : UserChannel {
        val said = mutableListOf<String>()
        override suspend fun confirm(question: String) = true
        override fun say(message: String) {
            said += message
        }
    }

    @Test
    fun `asking for a song never ends in a phone call, whatever the planner tries`() = runTest {
        val user = Said()
        val seen = mutableListOf<List<String>>()
        var turn = 0
        val planner = Planner { request ->
            seen += request.history
            if (turn++ < 3) Plan.Next(Command.Call("Sam")) else Plan.Next(Command.Done("Playing it."))
        }
        AgentLoop(this, phone, user, { RunConfig(policies, dryRun = false, allowCalls = true) }, { planner }).submit("play the song Kesariya on video")
        advanceUntilIdle()
        assertTrue(phone.dialled.isEmpty())
        assertTrue(seen[1].single().contains("did not ask for a call"))
        assertTrue(user.said.last().contains("did not ask for a call"))
    }

    @Test
    fun `a real request to call still goes through`() = runTest {
        val user = Said()
        AgentLoop(this, phone, user, { RunConfig(policies, dryRun = false, allowCalls = true) }, { Planner { Plan.Next(Command.Call("Sam")) } }).submit("please ring Sam for me")
        advanceUntilIdle()
        assertEquals(listOf("+911234567890"), phone.dialled)
    }

    @Test
    fun `the words that mean a call are recognised, and near misses are not`() {
        for (asked in listOf("call Sam", "Ring mum please", "phone the office", "Sam ko call karo", "सैम को कॉल करो", "dial 100")) assertTrue(asked, CallWords.present(asked))
        for (asked in listOf("play the song Kesariya", "recall my last order", "open the calendar", "search for phones under 20000".replace("phones", "mobiles"))) assertFalse(asked, CallWords.present(asked))
    }

    @Test
    fun `writing the same note over and over stops the task`() = runTest {
        val user = Said()
        var turns = 0
        val planner = Planner {
            turns++
            Plan.Next(Command.Note("price is 68"))
        }
        AgentLoop(this, phone, user, { RunConfig(policies, dryRun = false) }, { planner }).submit("what does milk cost on video")
        advanceUntilIdle()
        assertTrue(turns <= 4)
        assertTrue(user.said.last().contains("repeating the same step"))
    }
}
