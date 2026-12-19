package dev.kindly.assistant.device

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import dev.kindly.assistant.R
import dev.kindly.assistant.core.Reminders
import dev.kindly.assistant.data.ReminderStore
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Wakes the phone when a reminder is due and shows it as a notification, even when Kindly is
 * not open. One alarm per waiting reminder, set again after a restart. It is exact where the
 * phone allows exact alarms, and "around that time" where it does not.
 *
 * The notification holds the owner's own words from the phone's storage. Nothing here passes
 * them to the assistant, so a reminder can never start a task.
 */
object ReminderScheduler {
    private const val DUE = "dev.kindly.assistant.REMINDER_DUE"
    private const val DONE = "dev.kindly.assistant.REMINDER_DONE"
    private const val LATER = "dev.kindly.assistant.REMINDER_LATER"
    private const val EXTRA_ID = "reminder_id"
    private const val CHANNEL = "reminders"

    private fun broadcast(context: Context, action: String, id: Long): PendingIntent = PendingIntent.getBroadcast(
        context, action.hashCode() * 31 + id.toInt(),
        Intent(context, ReminderReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * Sets an alarm for every reminder still to come, and shows at once any that came due while the
     * phone was off. Safe to call at any time, and after every change.
     */
    fun sync(context: Context) {
        val app = context.applicationContext
        val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val store = ReminderStore(app)
        val now = LocalDateTime.now()
        val keep = store.load()
        Reminders.dueNow(keep, now).forEach { show(app, store, it.id) }
        Reminders.waiting(keep, now).forEach { r ->
            val pending = broadcast(app, DUE, r.id)
            val millis = r.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
        }
    }

    /** Takes back the alarm and the notification of a reminder that was done or deleted. */
    fun cancel(context: Context, id: Long) {
        val app = context.applicationContext
        (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(broadcast(app, DUE, id))
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notificationId(id))
    }

    private fun notificationId(id: Long) = 7000 + id.toInt()

    /** True when the phone will let Kindly show notifications (always, before Android 13). */
    fun mayNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** True when exact alarms are allowed (always, before Android 12). Without it a reminder can arrive minutes late. */
    fun mayScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    /** Opens the system page where the owner allows exact alarms for Kindly (Android 12 and later). */
    fun exactAlarmSettings(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))

    private fun show(app: Context, store: ReminderStore, id: Long) {
        val may = mayNotify(app)
        val due = store.load().reminders.firstOrNull { it.id == id && !it.done } ?: return
        // Without permission to show a notification, the reminder is still said aloud and shown over
        // the screen if the assistant is running. A reminder that tells nobody is worse than none.
        val told = !may && AssistantService.instance.value?.reminderDue(due.text) == true
        val reminder = store.update { keep ->
            val found = keep.reminders.firstOrNull { it.id == id && !it.done }
            // If nobody could be told, it stays due and is not marked shown; see Reminders.afterDue.
            (if (found != null) Reminders.afterDue(keep, id, may || told) else keep) to found
        } ?: return
        if (!may) return
        run {
            val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH))
            }
            val open = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
                PendingIntent.getActivity(app, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
            val notification = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_mark)
                .setContentTitle("Reminder")
                .setContentText(reminder.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(reminder.text))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(open)
                .addAction(0, "Done", broadcast(app, DONE, id))
                .addAction(0, "In ${Reminders.SNOOZE_MINUTES} minutes", broadcast(app, LATER, id))
                .build()
            manager.notify(notificationId(id), notification)
        }
        // Said aloud only when the assistant is running and the phone is unlocked; the notification alone is enough otherwise.
        AssistantService.instance.value?.reminderDue(reminder.text)
    }

    internal fun handle(context: Context, intent: Intent) {
        val app = context.applicationContext
        val id = intent.getLongExtra(EXTRA_ID, -1).takeIf { it >= 0 } ?: return
        val store = ReminderStore(app)
        when (intent.action) {
            DUE -> show(app, store, id)
            DONE -> {
                store.update { Reminders.markDone(it, id) to Unit }
                cancel(app, id)
            }
            LATER -> {
                store.update { Reminders.snooze(it, id, LocalDateTime.now()) to Unit }
                (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notificationId(id))
                sync(app)
            }
        }
    }
}

/**
 * The clock or time zone was changed, or exact alarms were just allowed. Alarms are set for a
 * moment in time worked out from the old clock, so they are all set again, as after a restart.
 * Open to the system's broadcasts, which only the system can send; it does nothing but set alarms.
 */
class ReminderClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                ReminderScheduler.sync(context)
        }
    }
}

/** Receives Kindly's own alarm and the buttons on the reminder notification. Closed to other apps. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = ReminderScheduler.handle(context, intent)
}
