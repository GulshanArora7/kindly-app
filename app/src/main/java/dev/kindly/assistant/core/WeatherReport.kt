package dev.kindly.assistant.core

import kotlin.math.roundToInt

/** Turns the weather service's numbers into a sentence. Plain Kotlin, so the wording can be tested. */
object WeatherReport {
    /** What the service's weather code means, in a few words (the WMO codes it uses). */
    fun sky(code: Int): String = when (code) {
        0 -> "clear"
        1, 2 -> "partly cloudy"
        3 -> "cloudy"
        45, 48 -> "foggy"
        51, 53, 55, 56, 57 -> "drizzle"
        61, 63, 65, 66, 67, 80, 81, 82 -> "rain"
        71, 73, 75, 77, 85, 86 -> "snow"
        95, 96, 99 -> "thunderstorms"
        else -> "mixed weather"
    }

    fun today(place: String, now: Double, code: Int, high: Double, low: Double, rainChance: Int?): String =
        "In $place it's ${now.roundToInt()} degrees and ${sky(code)}. Today's high is ${high.roundToInt()} and the low is ${low.roundToInt()}" +
            (rainChance?.let { ", with a $it percent chance of rain" } ?: "") + "."

    fun tomorrow(place: String, code: Int, high: Double, low: Double, rainChance: Int?): String =
        "Tomorrow in $place: ${sky(code)}, with a high of ${high.roundToInt()} and a low of ${low.roundToInt()}" +
            (rainChance?.let { ", and a $it percent chance of rain" } ?: "") + "."
}
