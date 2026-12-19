package dev.kindly.assistant.device

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.kindly.assistant.core.Routines
import dev.kindly.assistant.data.Settings
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Wakes Kindly when a routine is due. One alarm per routine, set again each time it fires and
 * after the phone restarts. The alarms are not exact to the second; "around 8:00" is the promise.
 */
object RoutineScheduler {
    private const val ACTION = "dev.kindly.assistant.ROUTINE_DUE"
    private const val EXTRA_ID = "routine_id"

    private fun intent(context: Context, id: Long): PendingIntent = PendingIntent.getBroadcast(
        context, id.toInt(),
        Intent(context, RoutineReceiver::class.java).setAction(ACTION).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Sets or clears the alarm for every routine. Safe to call at any time. */
    fun sync(context: Context) {
        val app = context.applicationContext
        val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = LocalDateTime.now()
        Settings(app).routines().forEach { routine ->
            val pending = intent(app, routine.id)
            alarms.cancel(pending)
            Routines.next(routine, now)?.let { due ->
                val millis = due.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
            }
        }
    }

    fun cancel(context: Context, id: Long) {
        val app = context.applicationContext
        (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(intent(app, id))
    }

    internal fun routineId(intent: Intent): Long? = if (intent.action == ACTION) intent.getLongExtra(EXTRA_ID, -1).takeIf { it >= 0 } else null
}

/** After a restart every alarm is gone, so they are all set again. It never starts a routine itself. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            RoutineScheduler.sync(context)
            ReminderScheduler.sync(context)
        }
    }
}

/** Receives Kindly's own alarm for a due routine. Not reachable from other apps. */
class RoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RoutineScheduler.routineId(intent)?.let { id ->
            Settings(context).routines().firstOrNull { it.id == id && it.enabled }?.let { routine ->
                AssistantService.instance.value?.routineDue(routine)
            }
        }
        RoutineScheduler.sync(context)
    }
}
