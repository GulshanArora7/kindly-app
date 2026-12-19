package dev.kindly.assistant.core

/**
 * What Kindly may do when it is called on a locked phone. Whoever is holding a locked phone may
 * not be its owner, so the answer is: nothing that touches an app, a message, a contact or the
 * owner's profile. It may take a reminder or a note and look something up on the web. Reading the
 * owner's reminders and notes back is allowed only when the voice was checked as the owner's.
 *
 * Off unless the owner switches it on. Everything else waits for the phone to be unlocked.
 */
object Locked {
    const val MESSAGE = "I can only do that once the phone is unlocked. While it is locked I can take a reminder or a note, and look things up."
    const val NOTHING_ON = "While the phone is locked I can only take reminders and notes and look things up, and those are switched off in Settings, under Tools. Unlock the phone and ask again."

    /** The tools that stay usable, each no further than the owner set it. Everything tied to an app is gone. */
    fun reach(all: Map<String, Reach>): Map<String, Reach> =
        all.filterKeys { it == Catalog.REMINDERS.id || it == Catalog.ANSWERS.id }.filterValues { it != Reach.OFF }

    /** The run's settings for a locked phone: no apps, no calls, only the tools above. */
    fun config(cfg: RunConfig): RunConfig = cfg.copy(policies = emptyList(), allowCalls = false, connections = reach(cfg.connections), askAlways = emptySet())

    /**
     * Why [command] may not run on a locked phone, or null when it may. [voiceChecked] is true when
     * "only my voice" is on, so the request is known to have come from the owner.
     */
    fun refusal(command: Command, voiceChecked: Boolean): String? = when (command) {
        is Command.Done, is Command.AskUser, is Command.Note, Command.Wait -> null
        is Command.Use -> when (Catalog.find(command.connection)?.id) {
            Catalog.ANSWERS.id -> null
            Catalog.REMINDERS.id -> when (command.action.trim().lowercase()) {
                // Adding is harmless whoever asks. Marking one done needs its number, which only a listing gives.
                "add_reminder", "add_note" -> null
                "list_reminders", "find_notes", "done" -> if (voiceChecked) null else "reading your reminders and notes back needs the phone unlocked, or \"only my voice\" switched on"
                else -> "that needs the phone unlocked"
            }
            else -> "that needs the phone unlocked"
        }
        else -> "that needs the phone unlocked"
    }
}
