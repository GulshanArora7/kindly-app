package dev.kindly.assistant.device

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.kindly.assistant.core.FreshMessages
import dev.kindly.assistant.core.Heard
import dev.kindly.assistant.core.NotificationRules
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Lets Kindly see the notifications on the phone, for the Notifications tool. It is declared
 * switched off in the manifest and only switched on while the owner has the tool on, so
 * Kindly is not listed under the system's notification access before they want it; the
 * owner also has to give the access in Android's own settings.
 *
 * Nothing is stored. The notifications are asked of the system when needed, and what is
 * held here lives only as long as the service does.
 */
class NotificationReader : NotificationListenerService() {

    override fun onListenerConnected() {
        live = this
        // Whatever is already in the shade when the listener connects is not news, however it was posted.
        connectedAt = System.currentTimeMillis()
        fresh.settle(current())
    }

    override fun onListenerDisconnected() {
        if (live === this) live = null
    }

    override fun onDestroy() {
        if (live === this) live = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // For triggers ("when a message from Mum arrives, read it to me"). Only something new is passed
        // on: not what was there before the listener connected, and not an update that adds no message.
        // Whoever listens must still apply NotificationRules.mayRead to what arrives.
        val heard = heardFrom(sbn) ?: return
        if (sbn.postTime >= connectedAt && fresh.isNew(heard)) _arrivals.tryEmit(heard)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        fresh.forget(sbn.key)
    }

    /** Every notification worth showing right now. */
    fun current(): List<Heard> = runCatching { activeNotifications }.getOrNull().orEmpty().mapNotNull(::heardFrom)

    /** Clears the notifications with these keys. */
    fun clear(keys: Collection<String>): Int {
        val here = runCatching { activeNotifications }.getOrNull().orEmpty().map { it.key }.toSet()
        val found = keys.filter { it in here }
        if (found.isNotEmpty()) cancelNotifications(found.toTypedArray())
        return found.size
    }

    /** Answers a notification through its own reply box, as if the owner had typed there. Returns "ok, …" or "failed: …". */
    fun reply(key: String, text: String): String {
        val sbn = runCatching { activeNotifications }.getOrNull().orEmpty().firstOrNull { it.key == key }
            ?: return "failed: that notification has gone; open the app and reply on its screen instead"
        val action = replyAction(sbn.notification)
            ?: return "failed: that notification has no reply box; open the app and reply on its screen instead"
        val input = action.remoteInputs.first { it.allowFreeFormInput }
        val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val answer = Bundle().apply { putCharSequence(input.resultKey, text) }
        RemoteInput.addResultsToIntent(action.remoteInputs, fill, answer)
        RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
        return try {
            action.actionIntent.send(applicationContext, 0, fill)
            "ok, the reply was sent through the notification"
        } catch (e: PendingIntent.CanceledException) {
            "failed: the app no longer takes replies from that notification; open the app and reply on its screen instead"
        }
    }

    private val fresh = FreshMessages()

    @Volatile
    private var connectedAt = Long.MAX_VALUE

    private fun heardFrom(sbn: StatusBarNotification): Heard? {
        val note = sbn.notification
        val grouped = note.flags and Notification.FLAG_GROUP_SUMMARY != 0
        val ongoing = sbn.isOngoing || note.flags and Notification.FLAG_FOREGROUND_SERVICE != 0
        val appInfo = note.extras.getParcelable<ApplicationInfo>("android.appInfo")
        val app = runCatching { (appInfo?.loadLabel(packageManager) ?: packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0))).toString() }
            .getOrDefault(sbn.packageName.substringAfterLast('.'))
        val read = readNotification(note.extras)
        if (!NotificationRules.worthKeeping(sbn.packageName, ongoing, grouped, read.lines.isNotEmpty())) return null
        return Heard(sbn.key, sbn.packageName, app, read.from, read.people, read.lines, sbn.postTime, replyAction(note) != null)
    }

    companion object {
        const val ID = "notifications"

        private val _arrivals = MutableSharedFlow<Heard>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        /** New messages as they arrive, for triggers. Not what was already there, and not updates that add nothing. */
        val arrivals: SharedFlow<Heard> = _arrivals.asSharedFlow()

        /** The running service, or null while the tool is off or Android has not been given access. */
        @Volatile
        var live: NotificationReader? = null
            private set

        /** Switches the listener on or off. Off means it is not in the system's list at all. */
        fun enable(context: Context, on: Boolean) {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, NotificationReader::class.java),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }

        /**
         * Asks Android to connect the listener again. After the app is updated, or when the system has
         * dropped the connection, access is still given but nothing is connected until this is asked for.
         */
        fun reconnect(context: Context) {
            enable(context, true)
            runCatching { requestRebind(ComponentName(context, NotificationReader::class.java)) }
        }

        /** Whether the owner has given Kindly notification access in Android's settings. */
        fun granted(context: Context): Boolean =
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** The notification's own inline reply box, if it has one. */
        fun replyAction(note: Notification): Notification.Action? {
            val withBox = note.actions.orEmpty().filter { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
            return withBox.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY } ?: withBox.firstOrNull()
        }

        /** What was written in a notification, as plain data. Kept apart from the service so it can be tested. */
        class Read(val from: String, val people: List<String>, val lines: List<String>)

        @Suppress("DEPRECATION")
        fun readNotification(extras: Bundle): Read {
            val title = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val chat = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }.orEmpty()
                .sortedBy { it.timestamp }
            if (chat.isNotEmpty()) {
                val names = chat.mapNotNull { (it.senderPerson?.name ?: it.sender)?.toString()?.takeIf { n -> n.isNotBlank() } }
                // In a group, each line says who wrote it; in a one-to-one chat the title already does.
                val group = names.distinct().size > 1 || extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
                val lines = chat.mapNotNull { m ->
                    val text = m.text?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val who = (m.senderPerson?.name ?: m.sender)?.toString()?.takeIf { it.isNotBlank() }
                    if (group && who != null) "$who: $text" else text
                }
                return Read(title.ifBlank { names.lastOrNull().orEmpty() }, (listOf(title) + names).filter { it.isNotBlank() }.distinct(), lines)
            }
            val inbox = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() }?.filter { it.isNotBlank() }.orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
            val lines = inbox.ifEmpty { listOfNotNull(text) }
            return Read(title, listOf(title).filter { it.isNotBlank() }, lines)
        }
    }
}
