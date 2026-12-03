package com.downloadhub.app.download

import android.content.Context
import com.downloadhub.app.AppContainer
import com.downloadhub.core.TorznabIndexers
import com.downloadhub.core.Watches
import com.downloadhub.core.defaultSearchSources
import com.downloadhub.core.moreSearchSources
import com.downloadhub.core.searchSources
import java.io.File

/** Asks the watched searches again, at most every few hours, and notifies of new releases. */
object WatchSync {
    private const val EVERY_MILLIS = 6 * 60 * 60 * 1000L

    suspend fun refresh(context: Context, container: AppContainer) {
        val settings = container.settings
        val watches = settings.watches()
        val now = System.currentTimeMillis()
        if (watches.isEmpty() || now - settings.lastWatchCheck() < EVERY_MILLIS) return
        // The user's network and battery rules cover background searching too.
        if (container.networkMonitor.holdReason(settings.currentDownloadSettings()) != null) return
        val sources = defaultSearchSources() + moreSearchSources() + TorznabIndexers.parse(settings.currentAdvanced().indexers)
        val file = File(context.filesDir, "watch-seen.txt")
        val seen = runCatching { file.readLines().toMutableSet() }.getOrDefault(mutableSetOf())
        val newlySeen = mutableListOf<String>()
        watches.forEach { query ->
            val results = searchSources(sources, query).results
            val fresh = Watches.fresh(seen, query, results)
            results.forEach { if (seen.add(Watches.key(query, it))) newlySeen += Watches.key(query, it) }
            if (fresh.isNotEmpty()) DownloadNotifications.showWatch(context, query, fresh.map { it.name })
        }
        if (newlySeen.isNotEmpty()) runCatching { file.appendText(newlySeen.joinToString("\n", postfix = "\n")) }
        settings.setLastWatchCheck(now)
    }
}
