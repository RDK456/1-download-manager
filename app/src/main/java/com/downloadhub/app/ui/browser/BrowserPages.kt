package com.downloadhub.app.ui.browser

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Lucide
import com.downloadhub.core.BrowserRules

@Composable
private fun Screen(title: String, back: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(Lucide.ArrowLeft, contentDescription = "Back") }
                Text(title, style = MaterialTheme.typography.titleLarge)
            }
            content()
        }
    }
}

/** Bookmarks or history: search, open, and per-row actions. */
@Composable
internal fun PagesScreen(browser: BrowserActivity, key: String, back: () -> Unit) {
    val history = key == BrowserStore.HISTORY
    var pages by remember { mutableStateOf(browser.store.pages(key)) }
    var search by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Page?>(null) }
    var clearing by remember { mutableStateOf(false) }

    fun save(next: List<Page>) {
        pages = next
        browser.store.savePages(key, next)
    }

    Screen(if (history) "History" else "Bookmarks", back) {
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Search") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        )
        if (history && pages.isNotEmpty()) {
            TextButton(onClick = { clearing = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Clear history") }
        }
        val rows = pages.filter { search.isBlank() || it.url.contains(search, true) || it.title.contains(search, true) }
        if (rows.isEmpty()) {
            Text(
                if (search.isNotBlank()) "Nothing matches." else if (history) "No history yet." else "No bookmarks yet.",
                Modifier.padding(16.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.url }) { page ->
                var menu by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { back(); browser.go(page.url) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(page.title.ifBlank { page.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (history && page.at > 0) "${DateUtils.getRelativeTimeSpanString(page.at)} · ${page.url}" else page.url,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { menu = true }) { Icon(Lucide.EllipsisVertical, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        @Composable
                        fun item(label: String, action: () -> Unit) =
                            DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                        item("Open in new tab") { back(); browser.newTab(page.url) }
                        item("Copy link") { browser.copy(page.url) }
                        item("Share") { browser.share(page.url) }
                        if (history) {
                            item("Remove") { save(pages - page) }
                            val host = android.net.Uri.parse(page.url).host.orEmpty()
                            item("Remove all from $host") { save(pages.filter { android.net.Uri.parse(it.url).host != host }) }
                        } else {
                            item("Move to top") { save(listOf(page) + (pages - page)) }
                            item("Rename") { renaming = page }
                            item("Remove") { save(pages - page) }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { page ->
        var name by remember(page) { mutableStateOf(page.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename bookmark") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { save(pages.map { if (it == page) it.copy(title = name) else it }); renaming = null }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } }
        )
    }

    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("Clear history") },
            text = {
                Column {
                    listOf("Last hour" to 3_600_000L, "Last day" to 86_400_000L, "Everything" to null).forEach { (label, millis) ->
                        Text(label, Modifier.fillMaxWidth().clickable {
                            browser.store.clearHistory(millis)
                            pages = browser.store.history()
                            clearing = false
                        }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = change)
    }
}

@Composable
private fun Choice(options: List<Pair<String, String>>, selected: String, pick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { pick(value) }, label = { Text(label) })
        }
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)
)

@Composable
internal fun BrowserSettingsScreen(browser: BrowserActivity, back: () -> Unit) {
    val p = browser.prefs
    fun set(next: BrowserPrefs) = browser.update(next)
    var sites by remember { mutableStateOf<Pair<String, String>?>(null) }
    var log by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(0) }
    var lists by remember { mutableStateOf(p.blocklistUrls) }

    Screen("Browser settings", back) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Heading("Search engine")
            Choice(BrowserRules.SEARCH_ENGINES.keys.take(2).map { it to it }, p.searchEngine) { set(p.copy(searchEngine = it)) }
            Choice(BrowserRules.SEARCH_ENGINES.keys.drop(2).map { it to it }, p.searchEngine) { set(p.copy(searchEngine = it)) }

            Heading("Text size")
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { set(p.copy(textZoom = (p.textZoom - 10).coerceAtLeast(50))) }) { Text("Smaller") }
                Text("${p.textZoom}%")
                TextButton(onClick = { set(p.copy(textZoom = (p.textZoom + 10).coerceAtMost(200))) }) { Text("Larger") }
                TextButton(onClick = { set(p.copy(textZoom = 100)) }) { Text("Reset") }
            }

            Heading("Pages")
            Toggle("Dark pages", "Darken pages that only have a light look, in dark mode (Android 13+)", p.darkPages) { set(p.copy(darkPages = it)) }
            Toggle("Desktop site by default", "Ask sites for their desktop version", p.desktopSite) { set(p.copy(desktopSite = it)) }
            Toggle("Try https first", "Opens the secure version of a site when there is one", p.httpsFirst) { set(p.copy(httpsFirst = it)) }

            Heading("Start page")
            Toggle("Often visited sites", "From your history", p.showFrequent) { set(p.copy(showFrequent = it)) }
            Toggle("Bookmarks", "Your saved pages", p.showBookmarks) { set(p.copy(showBookmarks = it)) }

            Heading("Privacy")
            Toggle("Always browse incognito", "The browser opens in the incognito window", p.alwaysIncognito) { set(p.copy(alwaysIncognito = it)) }
            Toggle("Save history", "Pages you visit", p.saveHistory) { set(p.copy(saveHistory = it)) }
            Toggle("Suggest from history", "Matches while you type", p.suggestFromHistory) { set(p.copy(suggestFromHistory = it)) }
            Toggle("Clear history on close", "Each time the browser closes", p.clearHistoryOnClose) { set(p.copy(clearHistoryOnClose = it)) }
            Toggle("Block cookies from other sites", "Stops them following you across pages", p.blockThirdPartyCookies) { set(p.copy(blockThirdPartyCookies = it)) }
            var confirm by remember { mutableStateOf(false) }
            TextButton(onClick = {
                if (confirm) {
                    browser.wipeWebData()
                    browser.tab?.web?.clearCache(true)
                    browser.store.clearHistory()
                    browser.toast("Browsing data cleared")
                }
                confirm = !confirm
            }) { Text(if (confirm) "Tap again to clear history, cookies and cache" else "Clear browsing data") }

            Heading("Ads")
            Toggle("Ad blocking", "Blocks ads and trackers on the pages you open", p.adBlock) { set(p.copy(adBlock = it)) }
            TextButton(onClick = { sites = BrowserStore.AD_SITES to "Sites allowed to show ads" }) { Text("Sites allowed to show ads") }
            OutlinedTextField(
                value = lists,
                onValueChange = { lists = it; set(p.copy(blocklistUrls = it)) },
                label = { Text("Block list addresses, one per line (https)") },
                modifier = Modifier.fillMaxWidth()
            )
            key(changed) {
                val at = browser.store.blocklistUpdatedAt
                Text(
                    if (at == 0L) "Using the short built-in list." else "Updated ${DateUtils.getRelativeTimeSpanString(at)}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            TextButton(onClick = { browser.updateBlockList { changed++ } }) { Text("Update now") }

            Heading("Pop-ups and redirects")
            Choice(listOf("ask" to "Ask", "block" to "Block", "allow" to "Allow"), p.popupPolicy) { set(p.copy(popupPolicy = it)) }
            TextButton(onClick = { sites = BrowserStore.POPUP_ALLOW to "Sites allowed to open pop-ups" }) { Text("Allowed sites") }
            TextButton(onClick = { sites = BrowserStore.POPUP_BLOCK to "Sites always blocked" }) { Text("Blocked sites") }
            TextButton(onClick = { log = true }) { Text("Blocked pop-ups") }

            Heading("Downloads and media")
            Toggle("Hide small files", "Video and audio under 1 MB, pictures under 50 KB", p.hideSmallFiles) { set(p.copy(hideSmallFiles = it)) }
            Text("Video quality for streams")
            Choice(listOf("best" to "Best", "1080" to "1080p", "720" to "720p", "ask" to "Ask"), p.streamQuality) { set(p.copy(streamQuality = it)) }
        }
    }

    sites?.let { (key, title) ->
        var all by remember(key) { mutableStateOf(browser.store.sites(key)) }
        AlertDialog(
            onDismissRequest = { sites = null },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (all.isEmpty()) Text("No sites yet.")
                    all.sorted().forEach { site ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(site, Modifier.weight(1f))
                            TextButton(onClick = {
                                browser.store.setSite(key, site, false)
                                all = browser.store.sites(key)
                                if (key == BrowserStore.AD_SITES) browser.setAdsAllowed(site, false)
                            }) { Text("Remove") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { sites = null }) { Text("Done") } }
        )
    }

    if (log) {
        var entries by remember { mutableStateOf(browser.store.blockedLog()) }
        AlertDialog(
            onDismissRequest = { log = false },
            title = { Text("Blocked pop-ups") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (entries.isEmpty()) Text("Nothing blocked yet.") else Text("Tap a link to copy it.", style = MaterialTheme.typography.bodySmall)
                    entries.forEach { entry ->
                        Column(Modifier.fillMaxWidth().clickable { browser.copy(entry.url) }.padding(vertical = 8.dp)) {
                            Text("${entry.site} · ${entry.kind}")
                            Text(entry.url, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { log = false }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { browser.store.clearBlockedLog(); entries = emptyList() }) { Text("Clear log") } }
        )
    }
}
