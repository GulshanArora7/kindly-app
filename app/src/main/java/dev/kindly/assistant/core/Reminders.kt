package dev.kindly.assistant.core

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reminders and notes kept inside Kindly. This file is only the rules: what a reminder is, what
 * is refused, what is due, how a list is ordered and numbered. The phone only stores the result,
 * sets the alarms and shows the notification.
 *
 * The number the owner (and the model) sees beside an item is its own permanent number, given
 * when it is made and never reused. So "number 3" means the same item in a list and in the
 * "done" or "delete" that follows, even if something was added or removed in between.
 */
data class Reminder(
    val id: Long,
    val text: String,
    val at: LocalDateTime,
    val done: Boolean = false,
    /** True once its notification has been shown, so it is shown once and not again after every restart. */
    val shown: Boolean = false,
)

data class Note(val id: Long, val text: String, val made: LocalDateTime)

/** Everything kept. [next] is the number the next item gets. */
data class Keep(val reminders: List<Reminder> = emptyList(), val notes: List<Note> = emptyList(), val next: Long = 1)

/** The new state after a change, and the short result for the model: "ok, …" or "failed: …". */
data class Edit(val keep: Keep, val message: String) {
    val ok: Boolean get() = message.startsWith("ok")
}

object Reminders {
    const val MAX_REMINDERS = 100
    const val MAX_NOTES = 200
    const val MAX_TEXT = 300
    const val SNOOZE_MINUTES = 10L
    private const val MAX_AHEAD_DAYS = 800L
    private const val LISTED_NOTES = 10
    private const val LISTED_DONE = 5

    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    fun show(at: LocalDateTime): String = "${at.format(DAY)} ${at.format(TIME)}"

    // ---- Reading what the model wrote ----

    /** A time that looks like "2026-01-31T18:00", or the reason it cannot be used. */
    sealed interface Time {
        data class Ok(val at: LocalDateTime) : Time
        data class Bad(val reason: String) : Time
    }

    /**
     * Reads [text] and checks it against [now]. A time in the past is refused with a result that
     * sends the model back to "Now", since a wrong year or day is the usual slip.
     */
    fun time(text: String?, now: LocalDateTime): Time {
        val at = text?.let(::dateTime) ?: return Time.Bad("failed: \"at\" must look like 2026-01-31T18:00")
        if (at.isBefore(now.minusMinutes(1))) {
            return Time.Bad("failed: that time is in the past (${show(at)}). Work the date out again from \"Now\".")
        }
        if (Duration.between(now, at).toDays() > MAX_AHEAD_DAYS) {
            return Time.Bad("failed: that is more than two years away (${show(at)}). Check the date against \"Now\".")
        }
        return Time.Ok(at)
    }

    /** "2026-01-31T18:00", "2026-01-31 18:00", or a date with a looser time such as "2026-01-31T6pm". */
    internal fun dateTime(text: String): LocalDateTime? {
        val clean = text.trim().replace(' ', 'T')
        runCatching { LocalDateTime.parse(clean) }.getOrNull()?.let { return it }
        runCatching { LocalDateTime.parse(clean.take(16)) }.getOrNull()?.let { return it }
        val date = runCatching { LocalDate.parse(clean.take(10)) }.getOrNull() ?: return null
        val time = clockTime(clean.drop(10).trimStart('T', ' ')) ?: return null
        return date.atTime(time)
    }

    /** Reads "18:00", "6:30", "1830", "6 pm" and "6:30 am". */
    internal fun clockTime(text: String): LocalTime? {
        val clean = text.trim().lowercase().replace(".", "")
        val pm = clean.endsWith("pm")
        val am = clean.endsWith("am")
        val digits = clean.removeSuffix("pm").removeSuffix("am").trim()
        val parts = when {
            ':' in digits -> digits.split(':')
            digits.length in 3..4 && digits.all { it.isDigit() } -> listOf(digits.dropLast(2), digits.takeLast(2))
            else -> listOf(digits, "0")
        }
        var hour = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        val minute = parts.getOrNull(1)?.trim()?.take(2)?.toIntOrNull() ?: return null
        if (pm && hour < 12) hour += 12
        if (am && hour == 12) hour = 0
        return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
    }

    /** "3" or "#3" or "number 3" or "reminder 3": the number, or null. */
    fun number(text: String?): Long? =
        text?.let { Regex("\\d{1,9}").find(it)?.value?.toLongOrNull() }

    /**
     * What is kept of the words the owner dictated. Anything the masking would hide (a card
     * number, a one-time code) is hidden here too, so it is never stored.
     */
    private fun clean(text: String?): String = Redactor.text(text.orEmpty().trim().replace(Regex("\\s+"), " "))

    // ---- Changes ----

    fun addReminder(keep: Keep, text: String?, at: String?, now: LocalDateTime): Edit {
        val said = text.orEmpty().trim()
        if (said.isEmpty()) return Edit(keep, "failed: a reminder needs its \"text\"")
        if (said.length > MAX_TEXT) return Edit(keep, "failed: that reminder is too long (over $MAX_TEXT characters). Make it shorter.")
        val due = when (val t = time(at, now)) {
            is Time.Bad -> return Edit(keep, t.reason)
            is Time.Ok -> t.at
        }
        // Finished reminders are the first to go to make room.
        var room = keep
        if (room.reminders.size >= MAX_REMINDERS) room = room.copy(reminders = room.reminders.filter { !it.done })
        if (room.reminders.size >= MAX_REMINDERS) return Edit(keep, "failed: $MAX_REMINDERS reminders are already kept. Delete some first.")
        val kept = clean(said)
        val item = Reminder(room.next, kept, due)
        val hidden = if (kept != said.replace(Regex("\\s+"), " ")) " (a number or code in it was hidden and not kept)" else ""
        return Edit(room.copy(reminders = room.reminders + item, next = room.next + 1), "ok, reminder number ${item.id} set for ${show(due)}: $kept$hidden")
    }

    fun done(keep: Keep, which: String?): Edit {
        val id = number(which) ?: return Edit(keep, "failed: \"which\" must be the reminder's number from the list")
        val found = keep.reminders.firstOrNull { it.id == id } ?: return Edit(keep, "failed: there is no reminder number $id. List the reminders again.")
        if (found.done) return Edit(keep, "ok, reminder number $id was already done")
        return Edit(keep.copy(reminders = keep.reminders.map { if (it.id == id) it.copy(done = true) else it }), "ok, marked reminder number $id as done: ${found.text}")
    }

    fun addNote(keep: Keep, text: String?, now: LocalDateTime): Edit {
        val said = text.orEmpty().trim()
        if (said.isEmpty()) return Edit(keep, "failed: a note needs its \"text\"")
        if (said.length > MAX_TEXT) return Edit(keep, "failed: that note is too long (over $MAX_TEXT characters). Make it shorter.")
        if (keep.notes.size >= MAX_NOTES) return Edit(keep, "failed: $MAX_NOTES notes are already kept. Delete some first.")
        val kept = clean(said)
        val item = Note(keep.next, kept, now)
        val hidden = if (kept != said.replace(Regex("\\s+"), " ")) " (a number or code in it was hidden and not kept)" else ""
        return Edit(keep.copy(notes = keep.notes + item, next = keep.next + 1), "ok, noted as number ${item.id}: $kept$hidden")
    }

    /** Removes one item. [kind] is "reminder" or "note"; asking the owner first is the loop's job, not this. */
    fun delete(keep: Keep, kind: String?, which: String?): Edit {
        val id = number(which) ?: return Edit(keep, "failed: \"which\" must be the item's number from the list")
        val isNote = when {
            kind.orEmpty().trim().startsWith("note", ignoreCase = true) -> true
            kind.orEmpty().trim().startsWith("remind", ignoreCase = true) -> false
            else -> return Edit(keep, "failed: \"kind\" must be reminder or note")
        }
        return if (isNote) {
            val found = keep.notes.firstOrNull { it.id == id } ?: return Edit(keep, "failed: there is no note number $id. Search the notes again.")
            Edit(keep.copy(notes = keep.notes - found), "ok, deleted note number $id: ${found.text}")
        } else {
            val found = keep.reminders.firstOrNull { it.id == id } ?: return Edit(keep, "failed: there is no reminder number $id. List the reminders again.")
            Edit(keep.copy(reminders = keep.reminders - found), "ok, deleted reminder number $id: ${found.text}")
        }
    }

    /** "today 18:00", "tomorrow 09:30", or the full day for anything further off, so a question reads the way people talk. */
    fun whenWords(at: LocalDateTime, now: LocalDateTime): String = when (at.toLocalDate()) {
        now.toLocalDate() -> "today ${at.format(TIME)}"
        now.toLocalDate().plusDays(1) -> "tomorrow ${at.format(TIME)}"
        else -> show(at)
    }

    /**
     * What [delete] would remove, read from what is kept, for the question the owner is asked first:
     * `the reminder "call the bank" (today 18:00)` or `the note "plumber comes Tuesday"`. The words
     * are the owner's own, from the phone's storage; the model only supplied the number. When there
     * is no such item the detail carries the reason instead, written for the planner.
     */
    fun describeDelete(keep: Keep, kind: String?, which: String?, now: LocalDateTime): CallDetail {
        val check = delete(keep, kind, which)
        if (!check.ok) return CallDetail("", "", emptyList(), check.message)
        val id = number(which)
        val who = if (kind.orEmpty().trim().startsWith("note", ignoreCase = true)) {
            "the note \"${keep.notes.first { it.id == id }.text}\""
        } else {
            val r = keep.reminders.first { it.id == id }
            "the reminder \"${r.text}\" (${whenWords(r.at, now)})"
        }
        return CallDetail(who, "", emptyList())
    }

    // ---- Due times ----

    /** Reminders whose time has come and that have not been shown yet. */
    fun dueNow(keep: Keep, now: LocalDateTime): List<Reminder> =
        keep.reminders.filter { !it.done && !it.shown && !it.at.isAfter(now) }.sortedBy { it.at }

    /** Reminders still to come, that need an alarm set, soonest first. */
    fun waiting(keep: Keep, now: LocalDateTime): List<Reminder> =
        keep.reminders.filter { !it.done && !it.shown && it.at.isAfter(now) }.sortedBy { it.at }

    /**
     * What is kept after reminder [id] came due. When the phone will show notifications it is marked
     * shown, so it is shown once. When it will not (the permission was not given), nothing changes:
     * the reminder stays due, so it is listed as overdue and is shown as soon as permission is given,
     * and not lost without the owner having been told.
     */
    fun afterDue(keep: Keep, id: Long, mayNotify: Boolean): Keep = if (mayNotify) shown(keep, id) else keep

    fun shown(keep: Keep, id: Long): Keep =
        keep.copy(reminders = keep.reminders.map { if (it.id == id) it.copy(shown = true) else it })

    /** "In 10 minutes": the same reminder, later, and due to be shown again. */
    fun snooze(keep: Keep, id: Long, now: LocalDateTime): Keep =
        keep.copy(reminders = keep.reminders.map { if (it.id == id && !it.done) it.copy(at = now.plusMinutes(SNOOZE_MINUTES), shown = false) else it })

    fun markDone(keep: Keep, id: Long): Keep =
        keep.copy(reminders = keep.reminders.map { if (it.id == id) it.copy(done = true) else it })

    fun remove(keep: Keep, id: Long): Keep = keep.copy(reminders = keep.reminders.filter { it.id != id })

    fun removeNote(keep: Keep, id: Long): Keep = keep.copy(notes = keep.notes.filter { it.id != id })

    // ---- Lists ----

    /** Still to come first, then overdue, then finished ones, newest first. */
    fun ordered(reminders: List<Reminder>, now: LocalDateTime): List<Reminder> {
        val open = reminders.filter { !it.done }
        return open.filter { !it.at.isBefore(now) }.sortedBy { it.at } +
            open.filter { it.at.isBefore(now) }.sortedBy { it.at } +
            reminders.filter { it.done }.sortedByDescending { it.at }
    }

    fun list(keep: Keep, now: LocalDateTime): String {
        val items = ordered(keep.reminders, now)
        if (items.isEmpty()) return "ok, there are no reminders"
        val shown = items.filter { !it.done } + items.filter { it.done }.take(LISTED_DONE)
        val lines = shown.map { r ->
            val state = when {
                r.done -> " (done)"
                r.at.isBefore(now) -> " (overdue)"
                else -> ""
            }
            "number ${r.id}, ${show(r.at)}$state: ${r.text}"
        }
        return "ok, ${items.count { !it.done }} reminders to do:\n" + lines.joinToString("\n")
    }

    // ---- Notes ----

    private val FILLER = setOf(
        "the", "a", "an", "my", "i", "me", "about", "of", "for", "to", "on", "in", "and", "is", "was", "did", "do", "what",
        "note", "notes", "noted", "that", "it", "with", "any", "have", "you",
    )

    private fun words(text: String): List<String> =
        Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase()).map { it.value }.filter { it.length >= 2 && it !in FILLER }.toList()

    /** Notes that mention the words in [about], best match first; the newest ones when nothing is asked. */
    fun findNotes(notes: List<Note>, about: String?): List<Note> {
        val wanted = words(about.orEmpty())
        if (wanted.isEmpty()) return notes.sortedByDescending { it.made }.take(LISTED_NOTES)
        return notes.map { n ->
            val text = n.text.lowercase()
            n to wanted.count { text.contains(it) }
        }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Note, Int>> { it.second }.thenByDescending { it.first.made }).map { it.first }.take(LISTED_NOTES)
    }

    fun notesResult(notes: List<Note>, about: String?): String {
        val found = findNotes(notes, about)
        val asked = words(about.orEmpty()).isNotEmpty()
        if (found.isEmpty()) return if (asked) "ok, no notes mention that" else "ok, there are no notes"
        val lines = found.map { "number ${it.id}, ${it.made.toLocalDate().format(DAY)}: ${it.text}" }
        return "ok, ${found.size} ${if (asked) "matching notes" else "recent notes"}:\n" + lines.joinToString("\n")
    }
}
