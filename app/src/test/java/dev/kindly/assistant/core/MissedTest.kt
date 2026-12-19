package dev.kindly.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "What did I miss?" is answered from the notification list, never by going through every app. */
class MissedTest {
    private val apps = listOf(AppPolicy("com.whatsapp", "WhatsApp"), AppPolicy("com.mail", "Mail"))

    @Test
    fun `the general question is recognised however it is put`() {
        listOf(
            "what did I miss", "What have I missed?", "what I have missed", "tell me what I missed", "what all I missed", "did I miss anything", "Kindly what's new", "catch me up",
            "any new messages", "any notifications?", "read my notifications", "check my notifications please",
        ).forEach { assertTrue(it, Missed.asks(it, apps)) }
    }

    @Test
    fun `naming an app makes it an ordinary request for that app`() {
        assertFalse(Missed.asks("any new messages in WhatsApp", apps))
        assertFalse(Missed.asks("what did I miss in mail", apps))
    }

    @Test
    fun `other requests are left alone`() {
        listOf("message Sam that I miss him", "open maps", "what is the weather", "I missed the bus, book a cab", "send a new message to Mum")
            .forEach { assertFalse(it, Missed.asks(it, apps)) }
    }
}
