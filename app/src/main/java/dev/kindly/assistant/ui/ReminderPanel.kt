package dev.kindly.assistant.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.kindly.assistant.core.Reminders
import dev.kindly.assistant.data.ReminderStore
import dev.kindly.assistant.device.ReminderScheduler
import java.time.LocalDateTime

/** Where the panel gets what is kept. Only the screen tests change this, to show the panel without the phone's key store. */
internal var reminderStoreFor: (android.content.Context) -> ReminderStore = { ReminderStore(it) }

/**
 * The extra rows under the Reminders and notes tool: the permission to show notifications, and
 * what is kept, with a delete button each. Deleting by hand needs no confirmation: the owner is
 * the one doing it.
 */
@Composable
internal fun ReminderExtras() {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val store = remember { reminderStoreFor(context) }
    var keep by remember { mutableStateOf(store.load()) }
    var may by remember { mutableStateOf(ReminderScheduler.mayNotify(context)) }
    var exact by remember { mutableStateOf(ReminderScheduler.mayScheduleExact(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        may = ReminderScheduler.mayNotify(context)
        // A reminder that came due while this was not allowed is shown now.
        if (may) ReminderScheduler.sync(context)
        keep = store.load()
    }
    // The owner may come back from the system's page for exact alarms, or from the notification
    // settings, so both are looked at again whenever this screen is shown.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                may = ReminderScheduler.mayNotify(context)
                exact = ReminderScheduler.mayScheduleExact(context)
                ReminderScheduler.sync(context)
                keep = store.load()
            }
        }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch) }
    }

    // Asked for as soon as the tool is switched on, not left for the owner to find: a reminder that
    // cannot show a notification is silent. Android shows its question at most twice, then the row below remains.
    LaunchedEffect(Unit) {
        if (!may && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    if (!may && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "It still needs permission to show notifications, or a reminder cannot tell you it is due.",
                modifier = Modifier.weight(1f).padding(end = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.tertiary,
            )
            Button(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow") }
        }
    }

    if (!exact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Reminders may arrive a few minutes late until you allow exact alarms.",
                modifier = Modifier.weight(1f).padding(end = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.tertiary,
            )
            Button(onClick = { runCatching { context.startActivity(ReminderScheduler.exactAlarmSettings(context)) } }) { Text("Allow") }
        }
    }

    val now = LocalDateTime.now()
    val reminders = Reminders.ordered(keep.reminders, now)
    val notes = keep.notes.sortedByDescending { it.made }
    if (reminders.isEmpty() && notes.isEmpty()) {
        Text("Nothing kept yet.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
        if (reminders.isNotEmpty()) Text("Reminders", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        reminders.forEach { r ->
            val state = if (r.done) " (done)" else if (r.at.isBefore(now)) " (overdue)" else ""
            KeptRow("${Reminders.show(r.at)}$state\n${r.text}") {
                ReminderScheduler.cancel(context, r.id)
                store.update { Reminders.remove(it, r.id) to Unit }
                keep = store.load()
            }
        }
        if (notes.isNotEmpty()) Text("Notes", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        notes.forEach { n ->
            KeptRow(n.text) {
                store.update { Reminders.removeNote(it, n.id) to Unit }
                keep = store.load()
            }
        }
    }
}

@Composable
private fun KeptRow(text: String, onDelete: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(text, modifier = Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onDelete) { Text("Delete") }
    }
}
