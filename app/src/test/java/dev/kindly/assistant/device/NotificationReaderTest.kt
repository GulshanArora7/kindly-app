package dev.kindly.assistant.device

import android.app.Notification
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How what a notification carries is read, without a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationReaderTest {
    private fun message(text: String, time: Long, sender: String): Bundle =
        // The same keys Android itself writes for a message in a chat notification.
        Bundle().apply {
            putCharSequence("text", text)
            putLong("time", time)
            putCharSequence("sender", sender)
        }

    @Test
    fun `every message in a chat is seen, oldest first, not only the last`() {
        val extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, "Sam")
            putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf(message("where are you?", 2, "Sam"), message("hello", 1, "Sam")))
        }
        val read = NotificationReader.readNotification(extras)
        assertEquals("Sam", read.from)
        assertEquals(listOf("hello", "where are you?"), read.lines)
    }

    @Test
    fun `in a group each line says who wrote it`() {
        val extras = Bundle().apply {
            putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, "Family")
            putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf(message("dinner at 8", 1, "Mum"), message("ok", 2, "Sam")))
        }
        val read = NotificationReader.readNotification(extras)
        assertEquals("Family", read.from)
        assertEquals(listOf("Mum: dinner at 8", "Sam: ok"), read.lines)
        assertTrue(read.people.containsAll(listOf("Family", "Mum", "Sam")))
    }

    @Test
    fun `a plain notification gives its title and text, and an empty one gives nothing`() {
        val plain = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE, "Parcel")
            putCharSequence(Notification.EXTRA_TEXT, "Out for delivery")
        }
        assertEquals(listOf("Out for delivery"), NotificationReader.readNotification(plain).lines)
        assertTrue(NotificationReader.readNotification(Bundle().apply { putCharSequence(Notification.EXTRA_TITLE, "Only a title") }).lines.isEmpty())
    }
}
