package com.downloadhub.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.downloadhub.app.R
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.downloadhub.app.DownloadHubApplication
import com.downloadhub.app.data.model.DownloadStatus
import java.time.LocalDate

/** Bytes downloaded and top speed, day by day. */
@Composable
fun UsageSection() {
    val app = LocalContext.current.applicationContext as? DownloadHubApplication ?: return
    val today = remember { LocalDate.now().toEpochDay() }
    val month = remember { app.container.usageHistory.recent(today, 30) }
    val shown = month.take(14)
    val largest = shown.maxOf { it.bytes }.coerceAtLeast(1)
    val downloads by remember { app.container.repository.observeAll() }.collectAsState(emptyList())
    SettingsSection(stringResource(R.string.history_title)) {
        Text(
            stringResource(
                R.string.history_totals,
                formatBytes(month.first().bytes),
                formatBytes(month.take(7).sumOf { it.bytes }),
                formatBytes(month.sumOf { it.bytes })
            ),
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            stringResource(R.string.history_fastest, formatBytes(month.maxOf { it.peakSpeed }) + "/s"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val done = downloads.filter { it.status == DownloadStatus.COMPLETED }
        val failed = downloads.count { it.status == DownloadStatus.FAILED }
        val best = month.maxByOrNull { it.bytes }?.takeIf { it.bytes > 0 }
        val lines = listOfNotNull(
            "In the list: ${done.size} finished, $failed failed, ${downloads.size - done.size - failed} unfinished",
            done.takeIf { it.isNotEmpty() }?.let { list ->
                val total = list.sumOf { maxOf(it.totalBytes, it.bytesDownloaded) }
                "Finished files: ${formatBytes(total)}, ${formatBytes(total / list.size)} on average"
            },
            (done.size + failed).takeIf { it > 0 }?.let { "Success rate: ${done.size * 100 / it}%" },
            "Active days this month: ${month.count { it.bytes > 0 }}",
            best?.let { "Biggest day: ${LocalDate.ofEpochDay(it.epochDay)} (${formatBytes(it.bytes)})" }
        )
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        downloads.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }.take(5).forEach { (category, count) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    category.name.lowercase().replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.width(88.dp)
                )
                Box(Modifier.weight(1f).height(8.dp)) {
                    Box(
                        Modifier.fillMaxHeight().fillMaxWidth(count.toFloat() / downloads.size)
                            .background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(4.dp))
                    )
                }
                Text("$count", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
            }
        }
        Column {
            shown.forEach { day ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        LocalDate.ofEpochDay(day.epochDay).toString().substring(5),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.width(48.dp)
                    )
                    Box(Modifier.weight(1f).height(8.dp)) {
                        Box(
                            Modifier.fillMaxHeight().fillMaxWidth(day.bytes.toFloat() / largest)
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        )
                    }
                    Text(
                        formatBytes(day.bytes),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(72.dp)
                    )
                }
            }
        }
    }
}
