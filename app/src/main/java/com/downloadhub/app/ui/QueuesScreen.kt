package com.downloadhub.app.ui

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.composables.icons.lucide.Lucide

import com.composables.icons.lucide.List

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import com.downloadhub.app.ui.expressive.component.Button
import com.downloadhub.app.ui.expressive.component.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import com.downloadhub.app.ui.expressive.component.OutlinedButton
import com.downloadhub.app.ui.expressive.component.OutlinedTextField
import com.downloadhub.app.ui.expressive.component.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.downloadhub.app.R
import com.downloadhub.app.data.AppQueue
import com.downloadhub.app.data.DownloadSettings
import com.downloadhub.core.QueueRules
import com.downloadhub.core.QueueSchedule

private val DAYS = listOf("M", "T", "W", "T", "F", "S", "S")

/** Named queues, each with a Start/Stop switch and an optional schedule, as on the desktop. */
@Composable
fun QueuesScreen(
    queues: List<AppQueue>,
    onSave: (AppQueue) -> Unit,
    onDelete: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit
) {
    var editing by remember { mutableStateOf<Pair<AppQueue, Boolean>?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(if (com.downloadhub.app.ui.theme.UiGeneration.expressive) 2.dp else 10.dp)
    ) {
        item {
            val hint = stringResource(R.string.queues_hint)
            if (com.downloadhub.app.ui.theme.UiGeneration.expressive) com.downloadhub.app.ui.expressive.component.HintCard(hint, Modifier.padding(bottom = 8.dp)) else Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        itemsIndexed(queues, key = { _, it -> it.id }) { index, queue ->
            val runLabel = stringResource(R.string.queue_run, queue.name)
            if (com.downloadhub.app.ui.theme.UiGeneration.expressive) {
                com.downloadhub.app.ui.expressive.component.BadgeRow(
                    title = queue.name,
                    index = index,
                    count = queues.size,
                    icon = com.composables.icons.lucide.Lucide.List,
                    kind = if (queue.started) com.downloadhub.app.ui.expressive.model.StateShapeKind.COOKIE
                    else com.downloadhub.app.ui.expressive.model.StateShapeKind.SQUIRCLE,
                    supporting = summary(queue),
                    onClick = { editing = queue to false },
                    trailing = { Switch(checked = queue.started, onCheckedChange = { onToggle(queue.id, it) }, modifier = Modifier.semantics { contentDescription = runLabel }) }
                )
                return@itemsIndexed
            }
            Card(Modifier.fillMaxWidth().clickable { editing = queue to false }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(queue.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            summary(queue),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = queue.started, onCheckedChange = { onToggle(queue.id, it) }, modifier = Modifier.semantics { contentDescription = runLabel })
                }
            }
        }
        item {
            OutlinedButton(
                onClick = { editing = AppQueue("q" + System.currentTimeMillis().toString(36), "") to true },
                modifier = Modifier.fillMaxWidth().padding(top = if (com.downloadhub.app.ui.theme.UiGeneration.expressive) 8.dp else 0.dp)
            ) { Text(stringResource(R.string.queues_new)) }
        }
    }

    editing?.let { (queue, isNew) ->
        QueueEditor(
            queue = queue,
            isNew = isNew,
            onSave = { onSave(it); editing = null },
            onDelete = if (isNew || queue.id == QueueRules.MAIN) null else { { onDelete(queue.id); editing = null } },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun summary(queue: AppQueue): String {
    val state = stringResource(if (queue.started) R.string.queue_running else R.string.queue_stopped)
    val limit = if (queue.maxConcurrent > 0) " · " + stringResource(R.string.queue_at_once, queue.maxConcurrent) else ""
    if (!queue.scheduleEnabled) return state + limit
    val stop = if (queue.schedule.hasStop) "-" + QueueRules.formatTime(queue.stopMinute) else ""
    return "$state$limit · ${QueueRules.formatTime(queue.startMinute)}$stop"
}

@Composable
private fun QueueEditor(
    queue: AppQueue,
    isNew: Boolean,
    onSave: (AppQueue) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(queue.name) }
    var limit by remember { mutableStateOf(if (queue.maxConcurrent > 0) queue.maxConcurrent.toString() else "") }
    var scheduled by remember { mutableStateOf(queue.scheduleEnabled) }
    var start by remember { mutableStateOf(QueueRules.formatTime(queue.startMinute)) }
    var stop by remember { mutableStateOf(if (queue.schedule.hasStop) QueueRules.formatTime(queue.stopMinute) else "") }
    var days by remember { mutableStateOf(queue.days) }
    var retries by remember { mutableStateOf(if (queue.retries >= 0) queue.retries.toString() else "") }
    var notifyWhenDone by remember { mutableStateOf(queue.notifyWhenDone) }
    val startMinute = QueueRules.parseTime(start)
    val stopMinute = if (stop.isBlank()) QueueSchedule.NO_STOP else QueueRules.parseTime(stop)
    val valid = name.isNotBlank() && (!scheduled || (startMinute != null && stopMinute != null && days.isNotEmpty()))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.queues_new else R.string.queues_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.queue_name)) }, singleLine = true)
                OutlinedTextField(
                    limit,
                    { limit = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.queue_limit_field)) },
                    singleLine = true
                )
                OutlinedTextField(
                    retries,
                    { retries = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.queue_retries_field)) },
                    singleLine = true
                )
                Row(Modifier.toggleable(value = notifyWhenDone, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = { notifyWhenDone = it }), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.queue_notify), Modifier.weight(1f))
                    Switch(checked = notifyWhenDone, onCheckedChange = null)
                }
                Row(Modifier.toggleable(value = scheduled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = { scheduled = it }), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.queue_schedule), Modifier.weight(1f))
                    Switch(checked = scheduled, onCheckedChange = null)
                }
                if (scheduled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            start, { start = it.take(5) }, label = { Text(stringResource(R.string.queue_start_time)) },
                            singleLine = true, isError = startMinute == null, modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            stop, { stop = it.take(5) }, label = { Text(stringResource(R.string.queue_stop_time)) },
                            singleLine = true, isError = stopMinute == null, modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DAYS.forEachIndexed { index, label ->
                            val day = index + 1
                            // "T" and "S" are each two days: say the whole name aloud.
                            val dayName = java.time.DayOfWeek.of(day).getDisplayName(java.time.format.TextStyle.FULL, androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
                            FilterChip(
                                modifier = Modifier.semantics { contentDescription = dayName },
                                selected = day in days,
                                onClick = { days = if (day in days) days - day else days + day },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = valid, onClick = {
                onSave(
                    queue.copy(
                        name = name.trim(),
                        maxConcurrent = limit.toIntOrNull() ?: 0,
                        scheduleEnabled = scheduled,
                        days = days,
                        startMinute = startMinute ?: queue.startMinute,
                        stopMinute = stopMinute ?: QueueSchedule.NO_STOP,
                        retries = retries.toIntOrNull()?.coerceAtMost(DownloadSettings.MAX_RETRIES_LIMIT) ?: -1,
                        notifyWhenDone = notifyWhenDone
                    )
                )
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    )
}
