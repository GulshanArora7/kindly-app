package dev.kindly.assistant.device.connections

import dev.kindly.assistant.core.CallDetail
import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.core.Edit
import dev.kindly.assistant.core.Keep
import dev.kindly.assistant.core.Reminders
import dev.kindly.assistant.data.ReminderStore
import dev.kindly.assistant.device.ReminderScheduler
import java.time.LocalDateTime

/**
 * Reminders and notes kept inside Kindly. A phone tool: it belongs to no app, so it is never
 * offered for one. All the rules are in the core [Reminders]; this only stores, sets alarms and answers.
 */
internal object RemindersConnection : PhoneConnection {
    override val info = Catalog.REMINDERS

    override fun offeredBy(phone: Phone, pkg: String) = false

    /** Only a delete is looked at first: the question shows the item itself, read from storage, not the model's word for it. */
    override fun describe(phone: Phone, action: String, args: Map<String, String>): CallDetail? =
        if (action == "delete") Reminders.describeDelete(ReminderStore(phone.context).load(), args["kind"], args["which"], LocalDateTime.now()) else null

    override fun run(phone: Phone, action: String, args: Map<String, String>, app: String): String {
        val store = ReminderStore(phone.context)
        val now = LocalDateTime.now()
        return when (action) {
            "list_reminders" -> Reminders.list(store.load(), now)
            "find_notes" -> Reminders.notesResult(store.load().notes, args["about"])
            "add_reminder" -> change(phone, store) { Reminders.addReminder(it, args["text"], args["at"], now) }.let { added ->
                // The owner set this by voice and will not be looking at the settings page, so they are told here.
                if (!added.startsWith("ok")) added
                else added + when {
                    !ReminderScheduler.mayNotify(phone.context) -> NO_NOTIFICATIONS
                    !ReminderScheduler.mayScheduleExact(phone.context) -> NOT_EXACT
                    else -> ""
                }
            }
            "done" -> change(phone, store) { Reminders.done(it, args["which"]) }
            "add_note" -> change(phone, store) { Reminders.addNote(it, args["text"], now) }
            "delete" -> change(phone, store) { Reminders.delete(it, args["kind"], args["which"]) }
            else -> "failed: there is no such action"
        }
    }

    private const val NO_NOTIFICATIONS = ". But tell the owner this, in these words or close to them: Kindly is not allowed to show notifications yet, " +
        "so this reminder may not reach you. Allow it in Settings, under Tools, then Reminders and notes."
    private const val NOT_EXACT = ". Tell the owner it may arrive a few minutes late, until they allow exact alarms in Settings, under Tools, then Reminders and notes."

    /** Stores the change, then sets or takes back alarms to match. */
    private fun change(phone: Phone, store: ReminderStore, edit: (Keep) -> Edit): String {
        val before = store.load()
        val result = store.update { val e = edit(it); e.keep to e }
        if (result.ok) {
            // A reminder that was done or deleted no longer needs its alarm or notification.
            val kept = result.keep.reminders.filter { !it.done }.map { it.id }.toSet()
            before.reminders.filter { it.id !in kept }.forEach { ReminderScheduler.cancel(phone.context, it.id) }
            ReminderScheduler.sync(phone.context)
        }
        return result.message
    }
}
