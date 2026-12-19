package dev.kindly.assistant.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Requests plain enough to answer on the phone at once, with no model: the time, a sum, a timer,
 * the torch. Only when the whole of what was said fits one of the shapes here; anything else, or
 * anything longer, is null and goes to the model exactly as before. Nothing here reads a screen
 * or touches another app's content.
 */
sealed interface Instant {
    /** The answer is already known: just say it. */
    data class Say(val text: String) : Instant
    data class Torch(val on: Boolean) : Instant
    data class Volume(val up: Boolean) : Instant
    data object Battery : Instant
    data class Media(val key: Key) : Instant { enum class Key { PLAY, PAUSE, NEXT, PREVIOUS } }
    /** An alarm or timer, through the clock connection and only if the owner allowed the clock app. */
    data class Clock(val action: String, val args: Map<String, String>) : Instant
    /** The weather for a named place, from the weather service, only if the owner switched that on. */
    data class Weather(val place: String, val tomorrow: Boolean) : Instant

    companion object {
        private val LEAD = Regex("^(hey |ok |okay )?(kindly )?(please )?(can you |could you |will you )?(please )?")
        private val TAIL = Regex("( please| for me| now| right now)+$")

        private fun clean(said: String): String {
            val text = said.lowercase().replace('’', '\'').replace(Regex("[^a-z0-9'.,:%+*/x÷×-]+"), " ")
                .replace(Regex("[.,?!]+(\\s|$)"), " ").replace(Regex("\\s+"), " ").trim()
            return TAIL.replace(LEAD.replace(text, ""), "").trim()
        }

        private val TIME = Regex("^(what'?s the time|what is the time|what time is it|tell me the time|the time|time)$")
        private val DATE = Regex("^(what'?s (the |today'?s )?date( today)?|what is (the |today'?s )?date( today)?|what day is it( today)?|what day is today|what'?s today|today'?s date)$")
        private val BATTERY = Regex("^(how much (battery|charge)( is| do i have)?( left)?|battery( level| percentage| status| left)?|what'?s (the |my )?battery( level| percentage)?|what is (the |my )?battery( level| percentage)?)$")
        private val TORCH = Regex("^(?:turn |switch |put )?(on |off )?(?:the |my )?(?:torch|flashlight|flash light)( on| off)?$")
        // "Up" and "down" alone could mean the page, so the volume has to be named, or "it" turned.
        private val VOLUME_UP = Regex("^((turn|make) (it|the volume|the sound) (up|louder)|volume up|(increase|raise) (the )?volume|louder)$")
        private val VOLUME_DOWN = Regex("^((turn|make) (it|the volume|the sound) (down|quieter|lower)|volume down|(decrease|lower|reduce) (the )?volume|quieter)$")
        private val PAUSE = Regex("^(pause|stop)( the)? (music|song|video|playback)$|^pause$")
        private val PLAY = Regex("^(play|resume)( the)? (music|song|video|playback)$|^resume$")
        private val NEXT = Regex("^(next|skip)( this| the)? (song|track)$|^skip$")
        private val PREVIOUS = Regex("^(previous|last)( song| track)$|^go back a (song|track)$")

        private const val NUMBER = "(\\d+|a|an|one|two|three|four|five|six|seven|eight|nine|ten|fifteen|twenty|thirty|forty five|sixty|ninety)"
        private const val UNIT = "(second|minute|hour)s?"
        private val TIMER = Regex("^(?:set|start|put) (?:a |the )?timer (?:for|of) $NUMBER $UNIT(?: and $NUMBER $UNIT)?$")
        private val TIMER_SHORT = Regex("^(?:set |start )?(?:a |an )?$NUMBER $UNIT timer$")
        private val ALARM = Regex("^(?:set (?:an |the |my )?alarm|wake me(?: up)?) (?:for|at) (\\d{1,2})(?::(\\d{2}))? ?(am|pm|a m|p m|a\\.m|p\\.m)?$")

        private const val NUM = "(\\d[\\d,]*(?:\\.\\d+)?)"
        private val ASK_SUM = Regex("^(?:what'?s |what is |calculate |how much is )?(.+)$")
        private val PERCENT = Regex("^$NUM ?(?:%|percent) of $NUM$")
        private val SUM = Regex("^$NUM ?(\\+|-|\\*|x|×|/|÷|plus|minus|times|multiplied by|divided by|over) ?$NUM$")

        private val WEATHER = Regex("^(?:what'?s |what is |how'?s |how is |tell me )?(?:the )?weather (?:like )?(?:(today|tomorrow) )?(?:in|at|for) ([a-z][a-z .'-]{1,40}?)(?: (today|tomorrow))?$")
        private val RAIN = Regex("^(?:will|is) it (?:going to )?(?:rain|raining) (?:(today|tomorrow) )?in ([a-z][a-z .'-]{1,40}?)(?: (today|tomorrow))?$")

        private val WORDS = mapOf(
            "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
            "nine" to 9, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty five" to 45, "sixty" to 60, "ninety" to 90,
        )

        /** What to do at once for [said], or null when it is not one of these. [now] is the phone's own clock. */
        fun parse(said: String, now: LocalDateTime): Instant? {
            val text = clean(said)
            if (text.isEmpty() || text.length > 80) return null
            return when {
                TIME.matches(text) -> Say("It's ${now.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))}.")
                DATE.matches(text) -> Say("It's ${now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH))}.")
                BATTERY.matches(text) -> Battery
                VOLUME_UP.matches(text) -> Volume(up = true)
                VOLUME_DOWN.matches(text) -> Volume(up = false)
                PAUSE.matches(text) -> Media(Media.Key.PAUSE)
                PLAY.matches(text) -> Media(Media.Key.PLAY)
                NEXT.matches(text) -> Media(Media.Key.NEXT)
                PREVIOUS.matches(text) -> Media(Media.Key.PREVIOUS)
                else -> torch(text) ?: timer(text) ?: alarm(text) ?: weather(text) ?: sum(text)
            }
        }

        private fun torch(text: String): Instant? {
            val m = TORCH.matchEntire(text) ?: return null
            val before = m.groupValues[1].trim()
            val after = m.groupValues[2].trim()
            // "Turn off the torch on" makes no sense; leave it to the model.
            if (before.isNotEmpty() && after.isNotEmpty() && before != after) return null
            return Torch(on = (before.ifEmpty { after }) != "off")
        }

        private fun number(word: String): Int? = word.toIntOrNull() ?: WORDS[word]

        private fun seconds(count: String, unit: String): Long? {
            val n = number(count) ?: return null
            return n.toLong() * when (unit) { "second" -> 1; "minute" -> 60; else -> 3600 }
        }

        private fun timer(text: String): Instant? {
            val m = TIMER.matchEntire(text) ?: TIMER_SHORT.matchEntire(text) ?: return null
            val g = m.groupValues
            var total = seconds(g[1], g[2]) ?: return null
            if (g.size > 4 && g[3].isNotEmpty()) total += seconds(g[3], g[4]) ?: return null
            if (total !in 1..86_400) return null
            return Clock("set_timer", mapOf("seconds" to total.toString()))
        }

        private fun alarm(text: String): Instant? {
            val m = ALARM.matchEntire(text) ?: return null
            var hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
            val half = m.groupValues[3].replace(" ", "").replace(".", "")
            if (minute > 59) return null
            when (half) {
                "am" -> { if (hour !in 1..12) return null; if (hour == 12) hour = 0 }
                "pm" -> { if (hour !in 1..12) return null; if (hour != 12) hour += 12 }
                // "Seven" alone could be morning or evening, so it is not guessed here: the model asks.
                else -> if (hour !in 13..23 && hour != 0) return null
            }
            return Clock("set_alarm", mapOf("time" to "%02d:%02d".format(hour, minute)))
        }

        private fun weather(text: String): Instant? {
            val m = WEATHER.matchEntire(text) ?: RAIN.matchEntire(text) ?: return null
            val place = m.groupValues[2].trim()
            // "Weather in my city" or "here" needs to know where the owner is, which is not known here.
            if (place.isEmpty() || Regex("\\b(my|here|this|our|me)\\b").containsMatchIn(place)) return null
            if (m.groupValues[1].isNotEmpty() && m.groupValues[3].isNotEmpty()) return null
            return Weather(place, tomorrow = m.groupValues[1] == "tomorrow" || m.groupValues[3] == "tomorrow")
        }

        private fun sum(text: String): Instant? {
            val body = ASK_SUM.matchEntire(text)?.groupValues?.get(1) ?: return null
            fun n(s: String) = s.replace(",", "").toDoubleOrNull()
            PERCENT.matchEntire(body)?.let { m ->
                val p = n(m.groupValues[1]) ?: return null
                val of = n(m.groupValues[2]) ?: return null
                return Say("${plain(p)}% of ${plain(of)} is ${plain(p * of / 100)}.")
            }
            val m = SUM.matchEntire(body) ?: return null
            val a = n(m.groupValues[1]) ?: return null
            val b = n(m.groupValues[3]) ?: return null
            val (sign, result) = when (m.groupValues[2]) {
                "+", "plus" -> "plus" to a + b
                "-", "minus" -> "minus" to a - b
                "*", "x", "×", "times", "multiplied by" -> "times" to a * b
                else -> "divided by" to (if (b == 0.0) return null else a / b)
            }
            if (result.isNaN() || result.isInfinite()) return null
            return Say("${plain(a)} $sign ${plain(b)} is ${plain(result)}.")
        }

        /** A number as a person would say it: no trailing zeros, at most four decimals. */
        internal fun plain(value: Double): String {
            val rounded = Math.round(value * 10_000) / 10_000.0
            return if (rounded == Math.floor(rounded) && Math.abs(rounded) < 1e15) "%,d".format(Locale.ENGLISH, rounded.toLong())
            else rounded.toBigDecimal().stripTrailingZeros().toPlainString()
        }
    }
}
