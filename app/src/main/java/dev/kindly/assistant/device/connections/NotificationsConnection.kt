package dev.kindly.assistant.device.connections

import dev.kindly.assistant.core.CallDetail
import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.core.NotificationList
import dev.kindly.assistant.core.NotificationRules
import dev.kindly.assistant.core.Verdict
import dev.kindly.assistant.device.NotificationReader

/**
 * Notifications: what was missed, answering one through its own reply box, and clearing them.
 * A phone tool, so no app is ever offered it. The handles the planner is given (n1, n2, …) point at
 * notifications by key, are rebuilt on every list and live in memory only.
 */
internal object NotificationsConnection : SuspendingPhoneConnection {
    override val info = Catalog.NOTIFICATIONS

    override fun offeredBy(phone: Phone, pkg: String) = false

    @Volatile
    private var handles: Map<String, String> = emptyMap()

    // Without the list, the planner's next idea is to open every app and read every chat, which takes
    // minutes and is not what was asked. Each result therefore says what to do with it.
    private const val NAMED = "If the owner named one app, open that app and read what is new on its screen instead, and end your answer by telling the owner, " +
        "in one sentence, that this is slow because Kindly cannot see notifications yet, and that it is fixed in Settings, under Tools, then Notifications. " +
        "Otherwise do not go through the apps: "
    private const val NO_ACCESS = "failed: Kindly has not been given notification access. " + NAMED +
        "tell the owner to give it in Settings, under Tools, then Notifications, and finish."
    private const val NOT_CONNECTED = "failed: notification access is given, but Android has not connected it to Kindly. " + NAMED +
        "tell the owner to switch Kindly's notification access off and on again in Android's settings, and finish."

    /**
     * The listener, waiting a moment for Android to connect it when access is given but nothing is
     * connected yet, which is how things stand just after the app is updated.
     */
    private suspend fun reader(phone: Phone): NotificationReader? {
        NotificationReader.live?.let { return it }
        if (!NotificationReader.granted(phone.context)) return null
        NotificationReader.reconnect(phone.context)
        repeat(20) {
            kotlinx.coroutines.delay(100)
            NotificationReader.live?.let { return it }
        }
        return null
    }

    override suspend fun runSuspending(phone: Phone, action: String, args: Map<String, String>, app: String): String {
        if (reader(phone) == null) return if (NotificationReader.granted(phone.context)) NOT_CONNECTED else NO_ACCESS
        return act(phone, action, args)
    }

    override fun run(phone: Phone, action: String, args: Map<String, String>, app: String): String = act(phone, action, args)
    private const val NOTHING = " from the apps the owner allowed. Do not open any app to check. Tell the owner there is nothing new" +
        " (for the app they named, if they named one). If they named an app, you may ask once, with ask_user, whether to open it and look inside."
    private const val FROM_THIS = "\nAnswer from this list. Do not open the apps to read more, unless the owner asks for that."

    override fun describe(phone: Phone, action: String, args: Map<String, String>): CallDetail? {
        if (action != "reply" && action != "dismiss") return null
        val reader = NotificationReader.live ?: return CallDetail("", "", emptyList(), NO_ACCESS)
        val now = reader.current()
        if (action == "dismiss" && args["which"]?.trim().equals("all", ignoreCase = true)) {
            val listed = now.filter { it.key in handles.values }
            return CallDetail("all ${listed.size} notifications listed", "", listed.map { it.pkg }.distinct())
        }
        val key = NotificationList.resolve(args[if (action == "reply") "to" else "which"], handles)
        val found = now.firstOrNull { it.key == key }
            ?: return CallDetail("", "", emptyList(), "failed: there is no notification with that handle; use list again")
        if (action == "reply" && args["text"].isNullOrBlank()) return CallDetail("", "", emptyList(), "failed: say what to reply")
        return CallDetail(found.from, found.app, listOf(found.pkg))
    }

    private fun act(phone: Phone, action: String, args: Map<String, String>): String {
        val reader = NotificationReader.live ?: return NO_ACCESS
        val policies = phone.allowed()
        return when (action) {
            "list" -> {
                val listing = NotificationList.list(reader.current(), policies, args["app"], args["from"], System.currentTimeMillis())
                handles = listing.handles
                listing.text + if (listing.handles.isEmpty()) NOTHING else FROM_THIS
            }
            "reply" -> {
                val key = NotificationList.resolve(args["to"], handles) ?: return "failed: there is no notification with that handle; use list again"
                val text = args["text"]?.trim().orEmpty()
                if (text.isEmpty()) return "failed: say what to reply"
                val found = reader.current().firstOrNull { it.key == key } ?: return "failed: that notification has gone; open the app and reply on its screen instead"
                // Checked again here, at the last moment, against the allowed list as it is now.
                val verdict = NotificationRules.replyVerdict(found.pkg, policies)
                if (verdict is Verdict.Deny) return "failed: ${verdict.reason}"
                reader.reply(key, text)
            }
            "dismiss" -> {
                val which = args["which"]?.trim().orEmpty()
                val keys = if (which.equals("all", ignoreCase = true)) handles.values.toList()
                else listOfNotNull(NotificationList.resolve(which, handles))
                if (keys.isEmpty()) return "failed: there is no notification with that handle; use list again"
                // Only what could be read can be cleared, even if an app was taken off the list since.
                val allowed = reader.current().filter { it.key in keys && NotificationRules.mayRead(it.pkg, policies) }.map { it.key }
                "ok, cleared ${reader.clear(allowed)}"
            }
            else -> "failed: there is no such action"
        }
    }
}
