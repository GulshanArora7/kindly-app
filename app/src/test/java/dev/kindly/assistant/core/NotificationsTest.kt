package dev.kindly.assistant.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val chatApp = AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true)

private fun heard(key: String, pkg: String = "com.chat", app: String = "Chat", from: String = "Sam", at: Long = 0, vararg lines: String, canReply: Boolean = true) =
    Heard(key, pkg, app, from, listOf(from), lines.toList().ifEmpty { listOf("hello") }, at, canReply)

class NotificationRulesTest {
    @Test
    fun `the tool is a phone tool, listed with the others`() {
        assertTrue(Catalog.TOOLS.any { it.id == "notifications" })
        val reply = Catalog.NOTIFICATIONS.action("reply")!!
        assertTrue(reply.changes && reply.asks && reply.sendsOut)
        assertFalse(Catalog.NOTIFICATIONS.action("dismiss")!!.asks)
        assertFalse(Catalog.NOTIFICATIONS.action("list")!!.changes)
    }

    @Test
    fun `only an allowed, readable, ordinary app is read`() {
        assertTrue(NotificationRules.mayRead("com.chat", listOf(chatApp)))
        assertFalse(NotificationRules.mayRead("com.chat", emptyList()))
        assertFalse(NotificationRules.mayRead("com.chat", listOf(chatApp.copy(canRead = false))))
    }

    @Test
    fun `banking, wallet, authenticator, payment and system apps are never read, even if allowed`() {
        listOf("com.mybank.app", "com.google.android.apps.walletnfcrel", "com.google.android.apps.authenticator2", "net.one97.paytm.upi", "com.android.settings", "com.android.systemui", AppRules.OWN_PACKAGE).forEach { pkg ->
            val allowed = listOf(AppPolicy(pkg, "Any", canRead = true, canType = true))
            assertFalse(pkg, NotificationRules.mayRead(pkg, allowed))
            assertTrue(pkg, NotificationRules.replyVerdict(pkg, allowed) is Verdict.Deny)
            assertTrue(pkg, NotificationList.select(listOf(heard("k", pkg = pkg)), allowed, null, null).isEmpty())
        }
    }

    @Test
    fun `a reply needs typing allowed and is refused where sending is blocked, in the gate's words`() {
        assertEquals(Verdict.Allow, NotificationRules.replyVerdict("com.chat", listOf(chatApp)))
        val typingOff = NotificationRules.replyVerdict("com.chat", listOf(chatApp.copy(canType = false)))
        assertTrue(typingOff is Verdict.Deny)
        val blocked = NotificationRules.replyVerdict("com.chat", listOf(chatApp.copy(blockSensitive = true)))
        assertEquals(Verdict.Deny("sending, paying and deleting are blocked for Chat"), blocked)
        assertTrue(NotificationRules.replyVerdict("com.other", listOf(chatApp)) is Verdict.Deny)
    }

    @Test
    fun `clearing asks only where the app is set to ask every step`() {
        assertFalse(NotificationRules.dismissAsks(listOf("com.chat"), listOf(chatApp)))
        assertTrue(NotificationRules.dismissAsks(listOf("com.chat"), listOf(chatApp.copy(confirmEveryStep = true))))
        assertTrue(NotificationRules.dismissAsks(listOf("com.a", "com.chat"), listOf(chatApp.copy(confirmEveryStep = true))))
    }

    @Test
    fun `ongoing, summary, own, protected and empty notifications are not kept`() {
        assertTrue(NotificationRules.worthKeeping("com.chat", ongoing = false, groupSummary = false, hasText = true))
        assertFalse(NotificationRules.worthKeeping("com.chat", ongoing = true, groupSummary = false, hasText = true))
        assertFalse(NotificationRules.worthKeeping("com.chat", ongoing = false, groupSummary = true, hasText = true))
        assertFalse(NotificationRules.worthKeeping("com.chat", ongoing = false, groupSummary = false, hasText = false))
        assertFalse(NotificationRules.worthKeeping(AppRules.OWN_PACKAGE, ongoing = false, groupSummary = false, hasText = true))
        assertFalse(NotificationRules.worthKeeping("com.mybank.app", ongoing = false, groupSummary = false, hasText = true))
    }
}

class NotificationListTest {
    private val apps = listOf(chatApp, AppPolicy("com.mail", "Mail"))
    private val now = 10_000_000L

    @Test
    fun `newest first, numbered, with who, where, what and how long ago`() {
        val all = listOf(
            heard("a", at = now - 3_600_000 * 2, from = "Ravi", lines = arrayOf("lunch?")),
            heard("b", pkg = "com.mail", app = "Mail", from = "Bank Alerts Team", at = now - 5 * 60_000, lines = arrayOf("Your statement")),
        )
        val listing = NotificationList.list(all, apps, null, null, now)
        val rows = listing.text.lines()
        assertTrue(rows[1].startsWith("n1 | Mail | Bank Alerts Team | 5 min ago | Your statement"))
        assertTrue(rows[2].startsWith("n2 | Chat | Ravi | 2 hours ago | lunch?"))
        assertEquals(mapOf("n1" to "b", "n2" to "a"), listing.handles)
    }

    @Test
    fun `an app that is not allowed does not appear, and nothing says it exists`() {
        val listing = NotificationList.list(listOf(heard("a", pkg = "com.secret", app = "Secret")), apps, null, null, now)
        assertEquals("ok, there are no notifications to show", listing.text)
        assertTrue(listing.handles.isEmpty())
    }

    @Test
    fun `filtered by app and by person, including someone in a group chat`() {
        val group = heard("g", from = "Family", lines = arrayOf("Mum: dinner at 8")).copy(people = listOf("Family", "Mum"))
        val all = listOf(heard("a", from = "Sam"), heard("b", pkg = "com.mail", app = "Mail", from = "Sam"), group)
        assertEquals(listOf("a", "g"), NotificationList.select(all, apps, "chat", null).map { it.key }.sorted())
        assertEquals(listOf("g"), NotificationList.select(all, apps, null, "mum").map { it.key })
        assertEquals(listOf("b"), NotificationList.select(all, apps, "Mail", "sam").map { it.key })
    }

    @Test
    fun `no more than twenty, and a long message is cut`() {
        val many = (1..30).map { heard("k$it", at = it.toLong()) }
        assertEquals(20, NotificationList.select(many, apps, null, null).size)
        assertEquals("k30", NotificationList.select(many, apps, null, null).first().key)
        val long = NotificationList.list(listOf(heard("x", lines = arrayOf("a".repeat(500)))), apps, null, null, now).text
        assertTrue(long.length < 300)
    }

    @Test
    fun `a handle means the same however it is written, and a wrong one means nothing`() {
        val handles = mapOf("n1" to "key1", "n2" to "key2")
        assertEquals("key2", NotificationList.resolve("n2", handles))
        assertEquals("key2", NotificationList.resolve(" N2 ", handles))
        assertEquals("key1", NotificationList.resolve("1", handles))
        assertNull(NotificationList.resolve("n9", handles))
        assertNull(NotificationList.resolve("", handles))
        assertNull(NotificationList.resolve(null, handles))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationLoopTest {
    private val replyText = "I'm on my way, about twenty minutes. Please don't wait for me, start without me and I will catch up as soon as I can."

    /** Stands in for the phone: one notification from Sam in Chat. Records what was really run. */
    private class FakePhone(val pkg: String = "com.chat", val problem: String = "") : Connections {
        val used = mutableListOf<String>()
        override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
            used += "$connection.$action ${args.toSortedMap()}"
            return if (action == "list") "ok, 1 notification, newest first:\nn1 | Chat | Sam | 2 min ago | where are you? | can reply" else "ok"
        }
        override suspend fun describe(connection: String, action: String, args: Map<String, String>) =
            CallDetail("Sam", "Chat", listOf(pkg), problem)
    }

    private class Asked(private val answer: Boolean) : UserChannel {
        val questions = mutableListOf<String>()
        override suspend fun confirm(question: String): Boolean {
            questions += question
            return answer
        }
        override fun say(message: String) {}
    }

    private val screen = object : Device {
        override fun observe() = Screen("com.launcher", emptyList())
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    private val list = Command.Use("notifications", "list")
    private val reply get() = Command.Use("notifications", "reply", mapOf("to" to "n1", "text" to replyText))

    private fun planner(vararg steps: Command): Planner {
        var turn = 0
        return Planner { Plan.Next(steps.getOrElse(turn++) { Command.Done("Done.") }) }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.go(phone: FakePhone, user: Asked, policies: List<AppPolicy>, reach: Reach, vararg steps: Command, said: String = "reply to Sam") {
        val plan = planner(*steps)
        AgentLoop(this, screen, user, { RunConfig(policies, dryRun = false, tools = mapOf("notifications" to reach)) }, { plan }, connections = phone).submit(said)
        advanceUntilIdle()
    }

    @Test
    fun `a reply is asked about with who, where and every word, and goes when the owner says yes`() = runTest {
        val phone = FakePhone()
        val user = Asked(true)
        go(phone, user, listOf(chatApp), Reach.ACT, list, reply)
        val question = user.questions.single()
        assertTrue(question, question.contains("Sam") && question.contains("Chat") && question.contains(replyText))
        assertEquals(2, phone.used.size)
        assertTrue(phone.used.last().startsWith("notifications.reply"))
    }

    @Test
    fun `when the owner says no, the reply text is never sent`() = runTest {
        val phone = FakePhone()
        val user = Asked(false)
        go(phone, user, listOf(chatApp), Reach.ACT, list, reply)
        assertEquals(1, user.questions.size)
        assertEquals(listOf("notifications.list {}"), phone.used)
        assertFalse(phone.used.any { it.contains(replyText) })
    }

    @Test
    fun `a reply after reading asks once, and a reply without reading first asks too`() = runTest {
        val phone = FakePhone()
        val user = Asked(true)
        go(phone, user, listOf(chatApp), Reach.ACT, reply)
        assertEquals(1, user.questions.size)
    }

    @Test
    fun `where sending is blocked, or typing is off, or the app is protected, the owner is not even asked and nothing is sent`() = runTest {
        listOf(
            chatApp.copy(blockSensitive = true) to "sending, paying and deleting are blocked for Chat",
            chatApp.copy(canType = false) to "typing is turned off",
        ).forEach { (policy, why) ->
            val phone = FakePhone()
            val user = Asked(true)
            go(phone, user, listOf(policy), Reach.ACT, list, reply)
            assertTrue(user.questions.isEmpty())
            assertEquals(listOf("notifications.list {}"), phone.used)
            assertTrue(why, why.isNotBlank())
        }
        val bank = FakePhone(pkg = "com.mybank.app")
        val user = Asked(true)
        go(bank, user, listOf(AppPolicy("com.mybank.app", "MyBank", canType = true)), Reach.ACT, reply)
        assertTrue(user.questions.isEmpty() && bank.used.isEmpty())
    }

    @Test
    fun `look only can list but can neither reply nor clear`() = runTest {
        val phone = FakePhone()
        val user = Asked(true)
        go(phone, user, listOf(chatApp), Reach.LOOK, list, reply, Command.Use("notifications", "dismiss", mapOf("which" to "all")))
        assertEquals(listOf("notifications.list {}"), phone.used)
        assertTrue(user.questions.isEmpty())
    }

    @Test
    fun `a notification that cannot be found is reported to the planner and nothing is asked or sent`() = runTest {
        val phone = FakePhone(problem = "failed: there is no notification with that handle; use list again")
        val user = Asked(true)
        go(phone, user, listOf(chatApp), Reach.ACT, reply)
        assertTrue(user.questions.isEmpty() && phone.used.isEmpty())
    }

    @Test
    fun `clearing does not ask, unless the app is set to ask before every step`() = runTest {
        val dismiss = Command.Use("notifications", "dismiss", mapOf("which" to "n1"))
        val plain = FakePhone()
        val quiet = Asked(true)
        go(plain, quiet, listOf(chatApp), Reach.ACT, dismiss)
        assertTrue(quiet.questions.isEmpty())
        assertEquals(1, plain.used.size)

        val careful = FakePhone()
        val no = Asked(false)
        go(careful, no, listOf(chatApp.copy(confirmEveryStep = true)), Reach.ACT, dismiss)
        assertEquals(1, no.questions.size)
        assertTrue(careful.used.isEmpty())
    }

    @Test
    fun `the question reads as a sentence`() {
        val detail = CallDetail("Sam", "Chat", listOf("com.chat"))
        assertEquals("Should I reply to Sam in Chat with: \"on my way\"?", Asking.about(Command.Use("notifications", "reply", mapOf("to" to "n1", "text" to "on my way")), "", detail))
        assertEquals("Should I clear Sam?", Asking.about(Command.Use("notifications", "dismiss", mapOf("which" to "n1")), "", detail))
    }
}
