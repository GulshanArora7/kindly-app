package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** What is answered on the phone at once, and, just as much, what is not. */
class InstantTest {
    private val now = LocalDateTime.of(2026, 12, 19, 18, 42)
    private fun parse(said: String) = Instant.parse(said, now)

    @Test
    fun theTimeAndDateComeFromThePhone() {
        assertEquals(Instant.Say("It's 6:42 PM."), parse("What time is it?"))
        assertEquals(Instant.Say("It's 6:42 PM."), parse("Kindly, what's the time"))
        assertEquals(Instant.Say("It's Saturday, 19 December 2026."), parse("what's the date today"))
        assertEquals(Instant.Say("It's Saturday, 19 December 2026."), parse("What day is it?"))
    }

    @Test
    fun sumsAreWorkedOut() {
        assertEquals(Instant.Say("15% of 2,400 is 360."), parse("What's 15% of 2,400?"))
        assertEquals(Instant.Say("15% of 2,400 is 360."), parse("15 percent of 2400"))
        assertEquals(Instant.Say("12 plus 30 is 42."), parse("what is 12 plus 30"))
        assertEquals(Instant.Say("7 times 8 is 56."), parse("7 x 8"))
        assertEquals(Instant.Say("10 divided by 4 is 2.5."), parse("calculate 10 divided by 4"))
        assertEquals(Instant.Say("100 minus 1 is 99."), parse("100 - 1"))
    }

    @Test
    fun dividingByZeroIsLeftAlone() {
        assertNull(parse("what is 5 divided by 0"))
    }

    @Test
    fun theTorchVolumeBatteryAndMusic() {
        assertEquals(Instant.Torch(on = true), parse("turn on the torch"))
        assertEquals(Instant.Torch(on = true), parse("Flashlight on"))
        assertEquals(Instant.Torch(on = false), parse("switch off the flashlight"))
        assertEquals(Instant.Torch(on = false), parse("torch off please"))
        assertEquals(Instant.Volume(up = true), parse("volume up"))
        assertEquals(Instant.Volume(up = true), parse("turn it up"))
        assertEquals(Instant.Volume(up = false), parse("lower the volume"))
        assertEquals(Instant.Battery, parse("how much battery is left"))
        assertEquals(Instant.Battery, parse("battery level"))
        assertEquals(Instant.Media(Instant.Media.Key.PAUSE), parse("pause the music"))
        assertEquals(Instant.Media(Instant.Media.Key.PLAY), parse("resume"))
        assertEquals(Instant.Media(Instant.Media.Key.NEXT), parse("next song"))
        assertEquals(Instant.Media(Instant.Media.Key.PREVIOUS), parse("previous track"))
    }

    @Test
    fun aBareUpOrDownIsNotTheVolume() {
        assertNull(parse("up"))
        assertNull(parse("down"))
        assertNull(parse("go down"))
        assertNull(parse("next"))
    }

    @Test
    fun timers() {
        assertEquals(Instant.Clock("set_timer", mapOf("seconds" to "600")), parse("Set a timer for 10 minutes"))
        assertEquals(Instant.Clock("set_timer", mapOf("seconds" to "30")), parse("start a timer for thirty seconds"))
        assertEquals(Instant.Clock("set_timer", mapOf("seconds" to "5400")), parse("set a timer for 1 hour and 30 minutes"))
        assertEquals(Instant.Clock("set_timer", mapOf("seconds" to "300")), parse("5 minute timer"))
        assertNull(parse("set a timer for when the pasta is done"))
        assertNull(parse("set a timer for 0 minutes"))
        assertNull(parse("set a timer for 100 hours"))
    }

    @Test
    fun alarmsOnlyWhenTheHourIsNotInDoubt() {
        assertEquals(Instant.Clock("set_alarm", mapOf("time" to "07:00")), parse("set an alarm for 7 am"))
        assertEquals(Instant.Clock("set_alarm", mapOf("time" to "19:30")), parse("wake me up at 7:30 pm"))
        assertEquals(Instant.Clock("set_alarm", mapOf("time" to "00:15")), parse("set alarm for 12:15 am"))
        assertEquals(Instant.Clock("set_alarm", mapOf("time" to "18:45")), parse("set an alarm for 18:45"))
        // Morning or evening? Not guessed.
        assertNull(parse("set an alarm for 7"))
        assertNull(parse("set an alarm for 7:30"))
        assertNull(parse("set an alarm for 25 pm"))
        assertNull(parse("set an alarm for tomorrow morning"))
    }

    @Test
    fun weatherForANamedPlace() {
        assertEquals(Instant.Weather("delhi", tomorrow = false), parse("What's the weather in Delhi?"))
        assertEquals(Instant.Weather("new york", tomorrow = true), parse("weather in New York tomorrow"))
        assertEquals(Instant.Weather("mumbai", tomorrow = true), parse("will it rain tomorrow in Mumbai"))
        assertEquals(Instant.Weather("london", tomorrow = false), parse("how's the weather like in London today"))
    }

    @Test
    fun weatherWithoutANamedPlaceIsNotGuessed() {
        assertNull(parse("what's the weather"))
        assertNull(parse("weather in my city"))
        assertNull(parse("what's the weather here"))
    }

    @Test
    fun anythingThatTouchesAnAppIsNeverInstant() {
        for (said in listOf(
            "search for running shoes on Amazon", "add it to cart", "open the second one", "order my usual from Domino's",
            "open YouTube", "message Ravi I'm late", "call mum", "what did I miss", "read my notifications",
            "remind me at 6 to call mum", "play Shape of You on YouTube", "compare with the last one", "buy it", "pay now",
            "what's the price of this", "turn on the torch and set a timer for 5 minutes", "why is the sky blue",
        )) assertNull(said, parse(said))
    }

    @Test
    fun nothingAndNonsenseAreNotInstant() {
        assertNull(parse(""))
        assertNull(parse("   "))
        assertNull(parse("x".repeat(200)))
    }

    @Test
    fun numbersAreSaidPlainly() {
        assertEquals("360", Instant.plain(360.0))
        assertEquals("2.5", Instant.plain(2.5))
        assertEquals("0.3333", Instant.plain(1.0 / 3))
        assertEquals("1,000,000", Instant.plain(1_000_000.0))
        assertTrue(Instant.plain(-4.0) == "-4")
    }
}
