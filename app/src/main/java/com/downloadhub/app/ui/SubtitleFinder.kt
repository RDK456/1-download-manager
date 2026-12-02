package com.downloadhub.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.downloadhub.app.DownloadHubApplication
import com.downloadhub.core.Subtitles
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "wmv", "flv", "ts")

/**
 * Finds a subtitle for a finished movie and saves it beside the video, so any player picks
 * it up. Picks the best match for the phone's language, English when that has none. Both
 * details views use it.
 */
@Composable
fun SubtitleFinder(fileName: String, outputPath: String) {
    if (fileName.substringAfterLast('.', "").lowercase() !in VIDEO_EXTENSIONS) return
    val query = remember(fileName) { Subtitles.queryFor(fileName) } ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(outputPath) { mutableStateOf(false) }
    var status by remember(outputPath) { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth()) {
        TextButton(
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                busy = true
                status = "Searching…"
                scope.launch {
                    status = withContext(Dispatchers.IO) {
                        runCatching {
                            val all = Subtitles.search(query)
                            val wanted = Locale.getDefault().getDisplayLanguage(Locale.ENGLISH)
                            val language = listOf(wanted, "English")
                                .firstOrNull { l -> all.any { it.language.equals(l, ignoreCase = true) } }
                                ?: return@runCatching "No subtitles found for this movie"
                            val best = Subtitles.rank(all, language, fileName).first()
                            val (bytes, ext) = Subtitles.download(best)
                            val app = context.applicationContext as DownloadHubApplication
                            val tag = (Locale.getAvailableLocales().firstOrNull {
                                it.getDisplayLanguage(Locale.ENGLISH).equals(language, ignoreCase = true)
                            }?.language ?: language.lowercase())
                            val stem = fileName.substringBeforeLast('.')
                            app.container.storage.saveBeside(
                                outputPath, "$stem.$tag.$ext", bytes,
                                app.container.settings.currentDestinationTreeUri()
                            )
                            "Saved $language subtitles next to the video"
                        }.getOrElse { "Could not get subtitles: ${it.message ?: "unreachable"}" }
                    }
                    busy = false
                }
            }
        ) { Text("Find subtitles") }
        status?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
