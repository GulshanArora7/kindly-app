package dev.kindly.assistant.device.connections

import android.content.Context
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.CallDetail
import dev.kindly.assistant.core.Connection
import dev.kindly.assistant.core.Connections
import dev.kindly.assistant.core.Contact
import dev.kindly.assistant.web.SearchChoice
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The phone's side of every connection. This file only routes: each connection's own code is in
 * its own file in this folder. Nothing here uses the network or an account of Kindly's own; it
 * is the phone talking to itself and to the apps the owner allowed.
 */
class PhoneConnections(
    context: Context,
    /** Looks a name up in the phone's contacts. */
    people: (String) -> List<Contact> = { emptyList() },
    /** The owner's allowed apps as they are now. */
    policies: () -> List<AppPolicy> = { emptyList() },
    /** Which search service Web answers uses, and its key. */
    searchChoice: () -> SearchChoice = { SearchChoice() },
) : Connections {
    private val phone = Phone(context.applicationContext, people, policies, searchChoice)

    override suspend fun run(connection: String, action: String, args: Map<String, String>, app: String): String = try {
        ALL.firstOrNull { it.info.id == connection }?.let { found ->
            if (found is SuspendingPhoneConnection) found.runSuspending(phone, action, args, app) else found.run(phone, action, args, app)
        } ?: "failed: there is no such connection"
    } catch (e: SecurityException) {
        "failed: Kindly has not been given that permission. The owner can grant it in Kindly's Apps tab."
    } catch (e: Exception) {
        "failed: ${e.message ?: e.javaClass.simpleName}"
    }

    override suspend fun describe(connection: String, action: String, args: Map<String, String>): CallDetail? = try {
        ALL.firstOrNull { it.info.id == connection }?.describe(phone, action, args)
    } catch (e: Exception) {
        CallDetail("", "", emptyList(), "failed: ${e.message ?: e.javaClass.simpleName}")
    }

    companion object {
        /** Every connection, in the order an app is checked against them. The most specific come first. */
        private val ALL: List<PhoneConnection> = listOf(
            RemindersConnection, WhatsAppConnection, ClockConnection, CalendarConnection, MapsConnection, EmailConnection,
            MessagesConnection, YouTubeConnection, MusicConnection, ContactsConnection, WebConnection,
            // A phone tool: offeredBy is always false, so it is never chosen as an app's shortcut.
            NotificationsConnection,
            AnswersConnection,
            // Last, because it fits many apps: anything more specific above is chosen first.
            SearchConnection,
        )

        /** The connection that can stand in for an installed app, if Kindly has one for that kind of app. */
        fun offeredBy(context: Context, pkg: String): Connection? {
            val phone = Phone(context.applicationContext, { emptyList() })
            return ALL.firstOrNull { it.offeredBy(phone, pkg) }?.info
        }

        /** The date and time now, for the planner to work out "tomorrow at three" from. */
        fun now(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH)) +
            " (${LocalDate.now()}), time zone ${ZoneId.systemDefault().id}"
    }
}
