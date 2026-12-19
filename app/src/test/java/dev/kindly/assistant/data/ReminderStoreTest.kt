package dev.kindly.assistant.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.kindly.assistant.core.Keep
import dev.kindly.assistant.core.Reminders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * The phone's key store is not there under Robolectric, so these use a plain stand-in for the
 * encryption. That the stored text is not readable as it is written is checked with it too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReminderStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val now = LocalDateTime.of(2026, 12, 18, 10, 0)
    private val sealed = { s: String -> "sealed:" + s.reversed() }
    private val unsealed = { s: String -> s.removePrefix("sealed:").reversed() }

    @Test
    fun `what is kept comes back the same`() {
        val store = ReminderStore(context, sealed, unsealed)
        store.update { Reminders.addReminder(it, "call the bank", "2026-12-18T18:00", now).let { e -> e.keep to e } }
        store.update { Reminders.addNote(it, "wifi hint is the dog's name", now).let { e -> e.keep to e } }
        store.update { Reminders.markDone(it, 1) to Unit }
        val back = ReminderStore(context, sealed, unsealed).load()
        assertEquals("call the bank", back.reminders.single().text)
        assertEquals(LocalDateTime.of(2026, 12, 18, 18, 0), back.reminders.single().at)
        assertTrue(back.reminders.single().done)
        assertEquals("wifi hint is the dog's name", back.notes.single().text)
        assertEquals(3L, back.next)
    }

    @Test
    fun `the stored text is the sealed form, not the words`() {
        ReminderStore(context, sealed, unsealed).update { Reminders.addNote(it, "secret plumber", now).let { e -> e.keep to e } }
        val raw = context.getSharedPreferences("keep", Context.MODE_PRIVATE).getString("keep", "")!!
        assertTrue(raw.startsWith("sealed:"))
        assertFalse(raw.contains("secret plumber"))
    }

    @Test
    fun `unreadable storage is treated as empty and does not crash`() {
        context.getSharedPreferences("keep", Context.MODE_PRIVATE).edit().putString("keep", "garbage").apply()
        assertEquals(Keep(), ReminderStore(context, sealed, unsealed).load())
    }
}
