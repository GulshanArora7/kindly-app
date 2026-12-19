package dev.kindly.assistant.data

import android.content.Context
import dev.kindly.assistant.core.Keep
import dev.kindly.assistant.core.Note
import dev.kindly.assistant.core.Reminder
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

/**
 * Where reminders and notes are kept: on this phone only, encrypted the same way the profile is.
 * The alarm, the notification buttons, the assistant and the settings page can all change it, so
 * every change goes through [update], one at a time.
 *
 * [seal] and [unseal] default to the phone's key store; a test passes plain ones.
 */
class ReminderStore(
    context: Context,
    private val seal: (String) -> String = Crypto::encrypt,
    private val unseal: (String) -> String = Crypto::decrypt,
) {
    private val prefs = context.applicationContext.getSharedPreferences("keep", Context.MODE_PRIVATE)

    fun load(): Keep = synchronized(LOCK) { read() }

    /** Applies [change] to what is kept and stores the result, as one step nothing else can interrupt. */
    fun <T> update(change: (Keep) -> Pair<Keep, T>): T = synchronized(LOCK) {
        val (keep, result) = change(read())
        write(keep)
        result
    }

    private fun read(): Keep {
        val stored = prefs.getString(KEY, null) ?: return Keep()
        // Unreadable (the key was lost, say) is treated as empty rather than crashing every alarm.
        return runCatching { decode(JSONObject(unseal(stored))) }.getOrDefault(Keep())
    }

    private fun write(keep: Keep) {
        prefs.edit().putString(KEY, seal(encode(keep).toString())).apply()
    }

    private fun encode(keep: Keep): JSONObject = JSONObject()
        .put("next", keep.next)
        .put("reminders", JSONArray().also { arr ->
            keep.reminders.forEach { arr.put(JSONObject().put("id", it.id).put("text", it.text).put("at", it.at.toString()).put("done", it.done).put("shown", it.shown)) }
        })
        .put("notes", JSONArray().also { arr ->
            keep.notes.forEach { arr.put(JSONObject().put("id", it.id).put("text", it.text).put("made", it.made.toString())) }
        })

    private fun decode(o: JSONObject): Keep {
        val reminders = o.optJSONArray("reminders") ?: JSONArray()
        val notes = o.optJSONArray("notes") ?: JSONArray()
        return Keep(
            reminders = (0 until reminders.length()).mapNotNull { i ->
                // One damaged element (even one that is not an object) is skipped; the rest are kept.
                runCatching {
                    val r = reminders.getJSONObject(i)
                    Reminder(r.getLong("id"), r.getString("text"), LocalDateTime.parse(r.getString("at")), r.optBoolean("done"), r.optBoolean("shown"))
                }.getOrNull()
            },
            notes = (0 until notes.length()).mapNotNull { i ->
                runCatching {
                    val n = notes.getJSONObject(i)
                    Note(n.getLong("id"), n.getString("text"), LocalDateTime.parse(n.getString("made")))
                }.getOrNull()
            },
            next = o.optLong("next", 1).coerceAtLeast(1),
        )
    }

    private companion object {
        const val KEY = "keep"
        val LOCK = Any()
    }
}
