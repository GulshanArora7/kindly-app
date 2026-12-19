package dev.kindly.assistant.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The YouTube shortcut carries words out of Kindly, so after something private was read the usual rule applies to it. */
@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeRuleTest {
    private val chat = AppPolicy("com.chat", "Chat", canRead = true, canTap = true)
    private val youtube = AppPolicy("com.google.android.youtube", "YouTube", canRead = true, canTap = true, connection = "youtube")

    private class Used : Connections {
        val used = mutableListOf<String>()
        override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String {
            used += "$connection.$action ${args.toSortedMap()} -> $app"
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

    private fun screenOf(pkg: String) = object : Device {
        override fun observe() = Screen(pkg, listOf(UiElement(0, "TextView", "Hello", clickable = false)))
        override suspend fun execute(command: Command, screen: Screen) = "ok"
    }

    private class Run(val used: Used, val user: Asked)

    private fun kotlinx.coroutines.test.TestScope.go(device: Device, task: String, answer: Boolean, step: Command): Run {
        val used = Used()
        val user = Asked(answer)
        var turn = 0
        val planner = Planner { Plan.Next(if (turn++ == 0) step else Command.Done("Done.")) }
        AgentLoop(this, device, user, { RunConfig(listOf(chat, youtube), dryRun = false) }, { planner }, connections = used).submit(task)
        advanceUntilIdle()
        return Run(used, user)
    }

    private fun search(query: String) = Command.Use("youtube", "search", mapOf("query" to query))

    @Test
    fun `the owner's own search or a rewording of it goes straight through, even with a chat open`() = runTest {
        for (query in listOf("lofi study music", "study music")) {
            val r = go(screenOf("com.chat"), "play lofi study music on youtube", false, search(query))
            assertTrue(r.user.questions.toString(), r.user.questions.isEmpty())
            assertEquals(1, r.used.used.size)
        }
    }

    @Test
    fun `words the model brought from what it read ask first, and a no sends nothing`() = runTest {
        val r = go(screenOf("com.chat"), "play lofi study music on youtube", false, search("lofi study music Sharma 9876543210"))
        assertTrue(r.used.used.isEmpty())
        val question = r.user.questions.single()
        assertTrue(question, question.contains("Sharma 9876543210")) // the words are shown
        // The same search with nothing read does not ask.
        val none = go(screenOf("com.launcher"), "play lofi study music on youtube", false, search("lofi study music Sharma"))
        assertTrue(none.user.questions.isEmpty()); assertEquals(1, none.used.used.size)
    }

    @Test
    fun `a link the owner gave is theirs, and another one asks after a private read`() = runTest {
        val link = "https://youtu.be/abc123?t=5"
        val own = go(screenOf("com.chat"), "open $link for me", false, Command.Use("youtube", "open", mapOf("url" to link)))
        assertTrue(own.user.questions.isEmpty()); assertEquals(1, own.used.used.size)
        val other = go(screenOf("com.chat"), "open $link for me", false, Command.Use("youtube", "open", mapOf("url" to "https://youtu.be/zzz999")))
        assertTrue(other.used.used.isEmpty()); assertEquals(1, other.user.questions.size)
    }

    @Test
    fun `it is a shortcut of an allowed app and needs the app set to use shortcuts and to tap`() {
        val yt = Catalog.YOUTUBE
        assertTrue(yt.actions.all { it.opens && it.changes && !it.asks })
        assertEquals(Reach.ACT, Reaches.from(listOf(youtube))["youtube"])
        assertEquals(Reach.LOOK, Reaches.from(listOf(youtube.copy(canTap = false)))["youtube"])
        assertTrue(Catalog.describe(mapOf("youtube" to Reach.ACT)).single().startsWith("youtube: search"))
    }
}
