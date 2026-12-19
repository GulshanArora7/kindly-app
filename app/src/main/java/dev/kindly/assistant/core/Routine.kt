package dev.kindly.assistant.core

import java.time.LocalDateTime

/**
 * Something the owner wants done at a set time: "at 8:00 on weekdays, read my unread messages".
 * A routine only ever starts a normal request; every step still goes through the safety gate.
 */
data class Routine(
    val id: Long,
    val text: String,
    val hour: Int,
    val minute: Int,
    /** 1 for Monday to 7 for Sunday. */
    val days: Set<Int> = (1..7).toSet(),
    val enabled: Boolean = true,
    /** true: Kindly asks "shall I start?" each time. false: it announces the routine and begins. */
    val askFirst: Boolean = true,
)

object Routines {
    val EVERY_DAY = (1..7).toSet()
    val WEEKDAYS = (1..5).toSet()
    val WEEKENDS = setOf(6, 7)

    /** The next moment this routine is due after [now], or null if it is switched off or has no days. */
    fun next(routine: Routine, now: LocalDateTime): LocalDateTime? {
        if (!routine.enabled || routine.days.isEmpty()) return null
        for (ahead in 0..7L) {
            val at = now.toLocalDate().plusDays(ahead).atTime(routine.hour, routine.minute)
            if (at.isAfter(now) && at.dayOfWeek.value in routine.days) return at
        }
        return null
    }

    /** Reads "8:30", "08.30", "8 30" or "8". Null when it is not a time of day. */
    fun parseTime(text: String): Pair<Int, Int>? {
        val parts = text.trim().split(Regex("[:. ]+")).filter { it.isNotBlank() }
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minute = if (parts.size > 1) parts[1].toIntOrNull() ?: return null else 0
        return if (parts.size <= 2 && hour in 0..23 && minute in 0..59) hour to minute else null
    }

    fun describe(routine: Routine): String {
        val time = "%d:%02d".format(routine.hour, routine.minute)
        val days = when (routine.days) {
            EVERY_DAY -> "every day"
            WEEKDAYS -> "on weekdays"
            WEEKENDS -> "at weekends"
            else -> "on " + routine.days.sorted().joinToString(", ") { listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[it - 1] }
        }
        return "$time $days"
    }
}

/**
 * Decides whether something heard was addressed to Kindly. Returns the request that followed
 * the name ("open the messages app"), an empty string when only the name was said, or null when
 * the speech was not for Kindly at all.
 */
object WakeWord {
    /** The name Kindly answers to. */
    const val NAME = "Kindly"

    // The name, and the ways speech recognition commonly mishears it.
    val NAMES = setOf("kindly", "kindley", "kindlee", "kindli", "kinley", "kinly", "kindle")
    private val OPENERS = setOf("hey", "ok", "okay", "hi", "hello")

    fun match(heard: String): String? {
        val words = heard.lowercase().replace(Regex("[^\\p{L}\\p{N}' ]"), " ").split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        val at = if (words[0] in OPENERS) 1 else 0
        if (words.getOrNull(at) !in NAMES) return null
        return words.drop(at + 1).joinToString(" ")
    }
}
