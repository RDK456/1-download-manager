package com.downloadhub.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Bookmark
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.History
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.X
import com.downloadhub.core.BrowserRules
import com.downloadhub.core.Page

/** A new tab: search, often visited sites and bookmarks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StartPage(tab: PageTab) = with(BrowserSession) {
    val palette = AppTheme.Palette
    var text by remember(tab) { mutableStateOf("") }
    val history = remember(listsChanged) { store.history() }
    val bookmarks = remember(listsChanged) { store.bookmarks() }
    val frequent = history.sortedByDescending { it.visits }.distinctBy { pageHostOf(it.url) }.take(8)
    Column(
        Modifier.fillMaxSize().background(palette.surface).verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(32.dp))
        Text(if (tab.incognito) "Incognito tab" else "Where to?", fontSize = 26.sp, color = palette.onSurface)
        if (tab.incognito) {
            Text("Pages you open here leave no history, cookies or cache behind.", fontSize = 12.sp, color = palette.muted,
                modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().height(46.dp).clip(RoundedCornerShape(23.dp)).background(palette.band)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Lucide.Search, contentDescription = null, tint = palette.muted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (text.isEmpty()) Text("Search ${prefs.searchEngine} or type an address", fontSize = 14.sp, color = palette.faint)
                BasicTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    textStyle = TextStyle(color = palette.onSurface, fontSize = 14.sp), cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { go(text); true } else false
                    }
                )
            }
        }
        if (prefs.showFrequent && frequent.isNotEmpty() && !tab.incognito) {
            Section("Often visited")
            FlowRow(Modifier.widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                frequent.forEach { SiteTile(it) { load(tab, it.url) } }
            }
        }
        if (prefs.showBookmarks && bookmarks.isNotEmpty()) {
            Section("Bookmarks")
            FlowRow(Modifier.widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                bookmarks.take(16).forEach { SiteTile(it) { load(tab, it.url) } }
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(text, fontSize = 13.sp, color = AppTheme.Palette.muted, modifier = Modifier.padding(top = 28.dp, bottom = 10.dp))
}

@Composable
private fun SiteTile(page: Page, open: () -> Unit) {
    val palette = AppTheme.Palette
    val host = pageHostOf(page.url).removePrefix("www.")
    Column(
        Modifier.width(160.dp).clip(RoundedCornerShape(12.dp)).background(palette.raised).clickable(onClick = open).padding(12.dp)
    ) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(palette.accentContainer), contentAlignment = Alignment.Center) {
            Text(host.take(1).uppercase(), fontSize = 13.sp, color = palette.onAccentContainer)
        }
        Spacer(Modifier.height(8.dp))
        Text(page.title.ifBlank { host }, fontSize = 12.sp, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(host, fontSize = 11.sp, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Matches from bookmarks and history while an address is typed. */
@Composable
internal fun Suggestions(typed: String) = with(BrowserSession) {
    val palette = AppTheme.Palette
    val t = tab ?: return@with
    val bookmarks = remember(listsChanged) { store.bookmarks().map { it.url to it.title } }
    val history = remember(listsChanged) { store.history().map { it.url to it.title } }
    val rows = if (prefs.suggestFromHistory && !t.incognito) BrowserRules.suggest(typed, bookmarks, history, 8) else emptyList()
    Column(Modifier.fillMaxSize().background(palette.surface).padding(vertical = 8.dp)) {
        SuggestionRow(Lucide.Search, "Search ${prefs.searchEngine} for “$typed”", null) { go(typed) }
        rows.forEach { (url, title) ->
            val saved = bookmarks.any { it.first == url }
            SuggestionRow(if (saved) Lucide.Bookmark else Lucide.History, title.ifBlank { shownAddress(url) }, shownAddress(url)) { load(t, url) }
        }
    }
}

@Composable
private fun SuggestionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String?, open: () -> Unit) {
    val palette = AppTheme.Palette
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = palette.muted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, fontSize = 11.sp, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** History or bookmarks: search, open, remove. */
@Composable
internal fun PagesScreen(key: String) = with(BrowserSession) {
    val palette = AppTheme.Palette
    val isHistory = key == DesktopBrowserStore.HISTORY
    var search by remember(key) { mutableStateOf("") }
    var clearing by remember(key) { mutableStateOf(false) }
    val pages = remember(key, listsChanged) { store.pages(key) }
    fun save(next: List<Page>) { store.savePages(key, next); listsChanged++ }
    val rows = pages.filter { search.isBlank() || it.url.contains(search, true) || it.title.contains(search, true) }
    Column(Modifier.fillMaxSize().background(palette.surface).padding(horizontal = 24.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (isHistory) "History" else "Bookmarks", fontSize = 20.sp, color = palette.onSurface, modifier = Modifier.weight(1f))
            if (isHistory && pages.isNotEmpty()) {
                if (clearing) {
                    listOf("Last hour" to 3_600_000L, "Last day" to 86_400_000L, "Everything" to null).forEach { (label, millis) ->
                        Chip(label, false) { store.clearHistory(millis); listsChanged++; clearing = false }
                    }
                    Chip("Cancel", false) { clearing = false }
                } else Chip("Clear history", false) { clearing = true }
            }
            IconButton(onClick = { screen = BrowserScreen.PAGE }) {
                Icon(Lucide.X, contentDescription = "Close", tint = palette.muted, modifier = Modifier.size(16.dp))
            }
        }
        SearchField(search, "Search ${if (isHistory) "history" else "bookmarks"}") { search = it }
        if (rows.isEmpty()) {
            Text(if (search.isNotBlank()) "Nothing matches." else if (isHistory) "No history yet." else "No bookmarks yet. Press the star in the address bar to add one.",
                fontSize = 13.sp, color = palette.muted, modifier = Modifier.padding(vertical = 16.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.url }) { page ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { tab?.let { load(it, page.url) } }.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Lucide.Globe, contentDescription = null, tint = palette.muted, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(page.title.ifBlank { shownAddress(page.url) }, fontSize = 13.sp, color = palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            (if (isHistory && page.at > 0) ago(page.at) + " · " else "") + shownAddress(page.url),
                            fontSize = 11.sp, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text("New tab", fontSize = 11.sp, color = palette.muted,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { newTab(page.url) }.padding(horizontal = 8.dp, vertical = 4.dp))
                    IconButton(onClick = { save(pages - page) }, modifier = Modifier.size(28.dp)) {
                        Icon(Lucide.Trash2, contentDescription = "Remove", tint = palette.muted, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

private fun ago(at: Long): String {
    val minutes = (System.currentTimeMillis() - at) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}

@Composable
private fun SearchField(value: String, hint: String, change: (String) -> Unit) {
    val palette = AppTheme.Palette
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(38.dp).clip(RoundedCornerShape(19.dp)).background(palette.band).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Lucide.Search, contentDescription = null, tint = palette.muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, fontSize = 13.sp, color = palette.faint)
            BasicTextField(value, change, singleLine = true, textStyle = TextStyle(color = palette.onSurface, fontSize = 13.sp),
                cursorBrush = SolidColor(palette.accent), modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Toggle(title: String, subtitle: String, checked: Boolean, change: (Boolean) -> Unit) {
    val palette = AppTheme.Palette
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { change(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = palette.onSurface)
            Text(subtitle, fontSize = 11.sp, color = palette.muted)
        }
        Switch(checked = checked, onCheckedChange = change, colors = SwitchDefaults.colors(
            checkedTrackColor = palette.accent, checkedThumbColor = palette.onAccent,
            uncheckedTrackColor = palette.band, uncheckedThumbColor = palette.muted, uncheckedBorderColor = palette.outline
        ))
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, fontSize = 13.sp, color = AppTheme.Palette.accent, modifier = Modifier.padding(top = 22.dp, bottom = 4.dp))

@Composable
private fun Choices(options: List<Pair<String, String>>, selected: String, pick: (String) -> Unit) {
    Row(Modifier.padding(vertical = 4.dp)) { options.forEach { (value, label) -> Chip(label, value == selected) { pick(value) } } }
}

@Composable
private fun Action(label: String, onClick: () -> Unit) {
    val palette = AppTheme.Palette
    Text(label, fontSize = 13.sp, color = palette.accent,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 2.dp))
}

/** The same settings as the phone's browser, minus what only a phone has. */
@Composable
internal fun BrowserSettingsScreen() = with(BrowserSession) {
    val palette = AppTheme.Palette
    val p = prefs
    var sites by remember { mutableStateOf<Pair<String, String>?>(null) }
    var log by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var lists by remember { mutableStateOf(p.blocklistUrls) }

    Box(Modifier.fillMaxSize().background(palette.surface)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Browser settings", fontSize = 20.sp, color = palette.onSurface, modifier = Modifier.weight(1f))
                IconButton(onClick = { screen = BrowserScreen.PAGE }) {
                    Icon(Lucide.X, contentDescription = "Close", tint = palette.muted, modifier = Modifier.size(16.dp))
                }
            }
            Column(Modifier.widthIn(max = 720.dp)) {
                Heading("Search engine")
                Choices(BrowserRules.SEARCH_ENGINES.keys.map { it to it }, p.searchEngine) { update(p.copy(searchEngine = it)) }

                Heading("Page zoom")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Chip("Smaller", false) { update(p.copy(textZoom = (p.textZoom - 10).coerceAtLeast(50))) }
                    Text("  ${p.textZoom}%  ", fontSize = 13.sp, color = palette.onSurface)
                    Chip("Larger", false) { update(p.copy(textZoom = (p.textZoom + 10).coerceAtMost(200))) }
                    Chip("Reset", false) { update(p.copy(textZoom = 100)) }
                }

                Heading("Pages")
                Toggle("Try https first", "Opens the secure version of a site when there is one", p.httpsFirst) { update(p.copy(httpsFirst = it)) }

                Heading("Start page")
                Toggle("Often visited sites", "From your history", p.showFrequent) { update(p.copy(showFrequent = it)) }
                Toggle("Bookmarks", "Your saved pages", p.showBookmarks) { update(p.copy(showBookmarks = it)) }

                Heading("Privacy")
                Toggle("Always browse incognito", "New tabs leave no history, cookies or cache", p.alwaysIncognito) { update(p.copy(alwaysIncognito = it)) }
                Toggle("Save history", "Pages you visit", p.saveHistory) { update(p.copy(saveHistory = it)) }
                Toggle("Suggest from history", "Matches while you type", p.suggestFromHistory) { update(p.copy(suggestFromHistory = it)) }
                Toggle("Clear history on close", "Each time the app closes", p.clearHistoryOnClose) { update(p.copy(clearHistoryOnClose = it)) }
                Toggle("Block cookies from other sites", "Stops them following you across pages", p.blockThirdPartyCookies) { update(p.copy(blockThirdPartyCookies = it)) }
                Action(if (confirm) "Click again to clear history and cookies" else "Clear browsing data") {
                    if (confirm) clearBrowsingData()
                    confirm = !confirm
                }

                Heading("Ads")
                Toggle("Ad blocking", "Blocks ads and trackers on the pages you open", p.adBlock) { update(p.copy(adBlock = it)) }
                Action("Sites allowed to show ads") { sites = DesktopBrowserStore.AD_SITES to "Sites allowed to show ads" }
                Text("Block list addresses, one per line (https)", fontSize = 11.sp, color = palette.muted, modifier = Modifier.padding(top = 8.dp))
                BasicTextField(
                    value = lists, onValueChange = { lists = it; update(p.copy(blocklistUrls = it)) },
                    textStyle = TextStyle(color = palette.onSurface, fontSize = 12.sp), cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(8.dp)).background(palette.band).padding(10.dp)
                )
                val at = remember(listsChanged) { store.blocklistUpdatedAt }
                Text(if (at == 0L) "Using the short built-in list." else "Updated ${ago(at)}", fontSize = 11.sp, color = palette.muted)
                Action("Update now") { updateBlockList() }

                Heading("Pop-ups and redirects")
                Choices(listOf("ask" to "Ask", "block" to "Block", "allow" to "Allow"), p.popupPolicy) { update(p.copy(popupPolicy = it)) }
                Action("Allowed sites") { sites = DesktopBrowserStore.POPUP_ALLOW to "Sites allowed to open pop-ups" }
                Action("Blocked sites") { sites = DesktopBrowserStore.POPUP_BLOCK to "Sites always blocked" }
                Action("Blocked pop-ups") { log = true }

                Heading("Downloads and media")
                Toggle("Hide small files", "Video and audio under 1 MB, pictures under 50 KB", p.hideSmallFiles) { update(p.copy(hideSmallFiles = it)) }
                Text("Video quality for streams", fontSize = 13.sp, color = palette.onSurface, modifier = Modifier.padding(top = 6.dp))
                Choices(listOf("best" to "Best", "1080" to "1080p", "720" to "720p", "ask" to "Ask"), p.streamQuality) { update(p.copy(streamQuality = it)) }

                Heading("Keyboard")
                Text("Ctrl+T new tab · Ctrl+Shift+N incognito tab · Ctrl+W close tab · Ctrl+F find · Ctrl+D bookmark · Ctrl+H history · Ctrl+R reload",
                    fontSize = 12.sp, color = palette.muted)
                Spacer(Modifier.height(32.dp))
            }
        }

        // The site lists and the log take the whole screen, like the phone's dialogs.
        sites?.let { (key, title) ->
            val all = remember(key, listsChanged) { store.sites(key).sorted() }
            ListOverlay(title, onClose = { sites = null }) {
                if (all.isEmpty()) Text("No sites yet.", fontSize = 13.sp, color = palette.muted)
                all.forEach { site ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(site, fontSize = 13.sp, color = palette.onSurface, modifier = Modifier.weight(1f))
                        Action("Remove") {
                            if (key == DesktopBrowserStore.AD_SITES) setAdsAllowed(site, false) else store.setSite(key, site, false)
                            listsChanged++
                        }
                    }
                }
            }
        }
        if (log) {
            val entries = remember(listsChanged) { store.blockedLog() }
            ListOverlay("Blocked pop-ups", onClose = { log = false }, extra = { Chip("Clear log", false) { store.clearBlockedLog(); listsChanged++ } }) {
                if (entries.isEmpty()) Text("Nothing blocked yet.", fontSize = 13.sp, color = palette.muted)
                entries.forEach { entry ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { newTab(entry.url) }.padding(vertical = 6.dp)) {
                        Text("${entry.site} · ${entry.kind}", fontSize = 13.sp, color = palette.onSurface)
                        Text(entry.url, fontSize = 11.sp, color = palette.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListOverlay(title: String, onClose: () -> Unit, extra: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val palette = AppTheme.Palette
    Column(Modifier.fillMaxSize().background(palette.surface).padding(horizontal = 32.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 20.sp, color = palette.onSurface, modifier = Modifier.weight(1f))
            extra()
            IconButton(onClick = onClose) { Icon(Lucide.X, contentDescription = "Close", tint = palette.muted, modifier = Modifier.size(16.dp)) }
        }
        Column(Modifier.widthIn(max = 720.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp)) { content() }
    }
}
