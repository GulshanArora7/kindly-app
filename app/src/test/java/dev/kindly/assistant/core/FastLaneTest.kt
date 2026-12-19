package dev.kindly.assistant.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fast model only ever gets plain questions, and can only answer, ask or search the web. */
class FastLaneTest {
    private val apps = listOf("Amazon", "Flipkart", "WhatsApp", "YouTube", "Chrome")

    @Test
    fun plainQuestionsAboutTheWorldMayStartFast() {
        for (said in listOf(
            "Who won the cricket match yesterday?", "What is the capital of Australia", "Why is the sky blue?",
            "How tall is Mount Everest", "When does the next World Cup start", "Explain how vaccines work",
        )) assertTrue(said, FastLane.fits(said, apps))
    }

    @Test
    fun shoppingNeverStartsFast() {
        for (said in listOf(
            "search for running shoes on Amazon", "what is the price of iPhone on Amazon", "add it to cart",
            "open the second one", "which is cheaper on Amazon or Flipkart", "order my usual", "buy this",
            "compare with the last one", "how much is this", "is this in stock", "scroll down", "what are the reviews of this one",
            "can you add two of these to the cart", "does Flipkart have it cheaper",
        )) assertFalse(said, FastLane.fits(said, apps))
    }

    @Test
    fun anythingToBeDoneNeverStartsFast() {
        for (said in listOf(
            "open YouTube", "send a message to Ravi", "can you call mum", "will you remind me at six", "play some music",
            "what did I miss", "what is on my calendar", "who messaged me", "where is my order", "can you book a cab",
            "how do I look in WhatsApp for old photos", "do it again", "what about that one",
        )) assertFalse(said, FastLane.fits(said, apps))
    }

    @Test
    fun aRequestThatIsNotAQuestionNeverStartsFast() {
        assertFalse(FastLane.fits("running shoes", apps))
        assertFalse(FastLane.fits("yes", apps))
        assertFalse(FastLane.fits("", apps))
    }

    @Test
    fun onlyAnsweringAskingAndWebSearchAreLight() {
        assertTrue(FastLane.light(Command.Done("Paris.")))
        assertTrue(FastLane.light(Command.AskUser("Which match?")))
        assertTrue(FastLane.light(Command.Use("answers", "search", mapOf("query" to "x"))))
        assertFalse(FastLane.light(Command.Use("notifications", "reply", mapOf("to" to "n1", "text" to "hi"))))
        assertFalse(FastLane.light(Command.Use("whatsapp", "send")))
        assertFalse(FastLane.light(Command.OpenApp("Amazon")))
        assertFalse(FastLane.light(Command.Tap(3)))
        assertFalse(FastLane.light(Command.Type(1, "shoes")))
        assertFalse(FastLane.light(Command.Scroll(Direction.DOWN)))
        assertFalse(FastLane.light(Command.Back))
    }

    private val request = PlanRequest("who won", emptyList(), emptyList(), "", null)

    private class Scripted(private vararg val plans: Plan) : Planner {
        var calls = 0
        override suspend fun next(request: PlanRequest): Plan = plans[minOf(calls++, plans.size - 1)]
    }

    @Test
    fun theFastModelAnswersAQuestionByItself() = runTest {
        val fast = Scripted(Plan.Next(Command.Use("answers", "search", mapOf("query" to "who won"))), Plan.Next(Command.Done("India won.")))
        val usual = Scripted(Plan.Next(Command.Done("unused")))
        val planner = TieredPlanner(fast, usual)
        assertEquals(Plan.Next(Command.Use("answers", "search", mapOf("query" to "who won"))), planner.next(request))
        assertEquals(Plan.Next(Command.Done("India won.")), planner.next(request))
        assertEquals(0, usual.calls)
    }

    @Test
    fun aTapFromTheFastModelIsThrownAwayAndTheUsualModelTakesOver() = runTest {
        val fast = Scripted(Plan.Next(Command.OpenApp("Amazon")), Plan.Next(Command.Tap(1)))
        val usual = Scripted(Plan.Next(Command.Done("from the usual model")))
        var handed = 0
        val planner = TieredPlanner(fast, usual) { handed++ }
        assertEquals(Plan.Next(Command.Done("from the usual model")), planner.next(request))
        // And it stays with the usual model for the rest of the request.
        assertEquals(Plan.Next(Command.Done("from the usual model")), planner.next(request))
        assertEquals(1, fast.calls)
        assertEquals(2, usual.calls)
        assertEquals(1, handed)
    }

    @Test
    fun oneHeavyStepAmongLightOnesHandsTheWholePlanOver() = runTest {
        val fast = Scripted(Plan.Next(listOf(Command.Use("answers", "search", mapOf("query" to "x")), Command.Tap(2))))
        val usual = Scripted(Plan.Next(Command.Done("usual")))
        assertEquals(Plan.Next(Command.Done("usual")), TieredPlanner(fast, usual).next(request))
    }

    @Test
    fun aFastModelThatFailsNeverStopsTheRequest() = runTest {
        val broken = Planner { throw IllegalStateException("no such model") }
        val usual = Scripted(Plan.Next(Command.Done("usual")))
        assertEquals(Plan.Next(Command.Done("usual")), TieredPlanner(broken, usual).next(request))
        val invalid = Scripted(Plan.Invalid)
        assertEquals(Plan.Next(Command.Done("usual")), TieredPlanner(invalid, usual).next(request))
    }
}
