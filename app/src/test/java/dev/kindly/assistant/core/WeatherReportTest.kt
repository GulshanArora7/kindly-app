package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherReportTest {
    @Test
    fun todayIsSaidInOneSentence() {
        assertEquals(
            "In Delhi it's 24 degrees and rain. Today's high is 27 and the low is 18, with a 60 percent chance of rain.",
            WeatherReport.today("Delhi", 23.6, 61, 27.2, 18.4, 60),
        )
    }

    @Test
    fun tomorrowWithoutARainFigure() {
        assertEquals("Tomorrow in London: cloudy, with a high of 9 and a low of 4.", WeatherReport.tomorrow("London", 3, 9.1, 3.8, null))
    }

    @Test
    fun anUnknownCodeIsNotCalledSunny() {
        assertEquals("mixed weather", WeatherReport.sky(1234))
        assertEquals("clear", WeatherReport.sky(0))
        assertEquals("thunderstorms", WeatherReport.sky(95))
    }
}
