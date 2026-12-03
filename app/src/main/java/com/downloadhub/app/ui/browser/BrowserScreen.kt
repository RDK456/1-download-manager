package com.downloadhub.app.ui.browser

import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowRight
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.X
import com.downloadhub.app.ui.formatBytes
import com.downloadhub.core.BrowserRules
import com.downloadhub.core.Browsing

private const val MAX_BATCH = 20

private enum class Panel { FOUND, TABS, SITE, BOOKMARKS, HISTORY, SETTINGS }

private fun nameOf(url: String) = url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { url }

@Composable
internal fun BrowserScreen(browser: BrowserActivity) {
    val tab = browser.tab ?: return
    val prefs = browser.prefs
    var typed by remember(tab, tab.url) { mutableStateOf(tab.url) }
    var editing by remember(tab, tab.url) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var finding by remember(tab) { mutableStateOf(false) }
    var query by remember(tab) { mutableStateOf("") }
    var quality by remember { mutableStateOf<List<FoundFile>?>(null) }
    val loading = tab.progress < 100
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    LaunchedEffect(dark) { browser.darkTheme = dark }

    fun start(files: List<FoundFile>) {
        if (prefs.streamQuality == "ask" && files.any { it.kind == "stream" }) quality = files
        else browser.download(files, prefs.streamQuality.takeIf { it != "ask" })
    }

    BackHandler(enabled = browser.fullScreen != null || panel != null || tab.canBack || browser.tabs.size > 1 || finding) {
        when {
            browser.fullScreen != null -> browser.leaveFullScreen()
            panel != null -> panel = null
            finding -> { finding = false; tab.web?.clearMatches() }
            tab.canBack -> tab.web?.goBack()
            else -> browser.closeTab(browser.current)
        }
    }

    browser.fullScreen?.let { video ->
        AndroidView(factory = { video.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = Modifier.fillMaxSize())
        return
    }

    // The settings and list screens cover the page.
    when (panel) {
        Panel.SETTINGS -> return BrowserSettingsScreen(browser) { panel = null }
        Panel.BOOKMARKS -> return PagesScreen(browser, BrowserStore.BOOKMARKS) { panel = null }
        Panel.HISTORY -> return PagesScreen(browser, BrowserStore.HISTORY) { panel = null }
        else -> Unit
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            if (browser.incognito) {
                Text(
                    "Incognito: no history, separate cookies, wiped on close. Sites and your network still see you; downloads stay in your list.",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it; editing = true },
                placeholder = { Text("Search or type an address") },
                singleLine = true,
                supportingText = if (tab.url.startsWith("http://")) ({ Text("Not secure: this page is not encrypted") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { editing = false; browser.go(typed) }),
                trailingIcon = if (typed.isNotEmpty()) ({
                    IconButton(onClick = { typed = ""; editing = true }) { Icon(Lucide.X, contentDescription = "Clear address") }
                }) else null,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    // A sideways swipe on the address bar moves to the neighbouring tab.
                    .pointerInput(browser.current, browser.tabs.size) {
                        var dragged = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = {
                                if (kotlin.math.abs(dragged) > 120) browser.select(browser.current + if (dragged < 0) 1 else -1)
                            }
                        ) { _, amount -> dragged += amount }
                    }
            )
            if (editing && prefs.suggestFromHistory && !browser.incognito) {
                val bookmarks = remember { browser.store.bookmarks().map { it.url to it.title } }
                val history = remember { browser.store.history().map { it.url to it.title } }
                BrowserRules.suggest(typed, bookmarks, history).forEach { (url, title) ->
                    Column(Modifier.fillMaxWidth().clickable { editing = false; browser.go(url) }.padding(horizontal = 20.dp, vertical = 6.dp)) {
                        Text(title.ifBlank { url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(url, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (loading) LinearProgressIndicator(progress = { tab.progress / 100f }, modifier = Modifier.fillMaxWidth())
            if (finding) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it; tab.web?.findAllAsync(it) },
                        placeholder = { Text("Find in page") },
                        suffix = { if (query.isNotEmpty()) Text(browser.findText) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    TextButton(onClick = { tab.web?.findNext(false) }) { Text("Prev") }
                    TextButton(onClick = { tab.web?.findNext(true) }) { Text("Next") }
                    IconButton(onClick = { finding = false; tab.web?.clearMatches() }) { Icon(Lucide.X, contentDescription = "Close find") }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                tab.web?.let { web ->
                    key(web) {
                        AndroidView(
                            factory = { context ->
                                FrameLayout(context).apply {
                                    (web.parent as? ViewGroup)?.removeView(web)
                                    addView(web)
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                if (tab.url.isEmpty()) StartPage(browser)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { tab.web?.goBack() }, enabled = tab.canBack) { Icon(Lucide.ArrowLeft, contentDescription = "Back") }
                IconButton(onClick = { tab.web?.goForward() }, enabled = tab.canForward) { Icon(Lucide.ArrowRight, contentDescription = "Forward") }
                IconButton(onClick = { if (loading) tab.web?.stopLoading() else tab.web?.reload() }) {
                    Icon(if (loading) Lucide.X else Lucide.RotateCw, contentDescription = if (loading) "Stop" else "Reload")
                }
                IconButton(onClick = { browser.measure(tab); panel = Panel.FOUND }) {
                    BadgedBox(badge = { if (tab.found.isNotEmpty()) Badge { Text(tab.found.size.toString()) } }) {
                        Icon(Lucide.Download, contentDescription = "Found files: ${tab.found.size}")
                    }
                }
                TextButton(onClick = { panel = Panel.TABS }) { Text("Tabs ${browser.tabs.size}") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Lucide.EllipsisVertical, contentDescription = "Browser menu") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        @Composable
                        fun item(label: String, action: () -> Unit) =
                            DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                        item("New tab") { browser.newTab(null) }
                        if (browser.closed.isNotEmpty()) item("Reopen closed tab") { browser.reopenClosed() }
                        if (!browser.incognito && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            item("New incognito window") { BrowserActivity.openIncognito(browser) }
                        }
                        item("Home") { tab.url = ""; tab.title = ""; tab.web?.loadUrl("about:blank") }
                        if (tab.url.startsWith("http")) {
                            if (!browser.incognito) item("Bookmark") { browser.store.bookmark(tab.url, tab.title); browser.toast("Bookmarked") }
                            item("Share") { browser.share(tab.url) }
                            item("Site settings") { panel = Panel.SITE }
                        }
                        if (!browser.incognito) {
                            item("Bookmarks") { panel = Panel.BOOKMARKS }
                            item("History") { panel = Panel.HISTORY }
                        }
                        item("Find in page") { query = ""; finding = true }
                        item(if (tab.desktop) "Mobile site" else "Desktop site") { browser.setDesktop(tab, !tab.desktop) }
                        if (!browser.incognito) item("Browser settings") { panel = Panel.SETTINGS }
                        item(if (browser.incognito) "Close incognito" else "Close browser") { browser.finish() }
                    }
                }
            }
        }
    }

    when (panel) {
        Panel.FOUND -> FoundSheet(browser, tab, onClose = { panel = null }, onStart = { panel = null; start(it) })
        Panel.TABS -> TabsDialog(browser) { panel = null }
        Panel.SITE -> SiteDialog(browser, tab) { panel = null }
        else -> Unit
    }

    browser.offered?.let { file ->
        AlertDialog(
            onDismissRequest = { browser.offered = null },
            title = { Text("Download?") },
            text = { Text(file.name ?: nameOf(file.url), maxLines = 4, overflow = TextOverflow.Ellipsis) },
            confirmButton = { TextButton(onClick = { browser.offered = null; start(listOf(file)) }) { Text("Download") } },
            dismissButton = { TextButton(onClick = { browser.offered = null }) { Text("Cancel") } }
        )
    }

    browser.linkMenu?.let { target ->
        val close = { browser.linkMenu = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(target.link ?: target.image.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    @Composable
                    fun row(label: String, action: () -> Unit) =
                        Text(label, Modifier.fillMaxWidth().clickable { close(); action() }.padding(vertical = 12.dp))
                    target.link?.let { link ->
                        if (link.startsWith("magnet:")) {
                            row("Add torrent") { browser.download(listOf(FoundFile(link, "file")), null) }
                        } else {
                            row("Open in new tab") { browser.newTab(link) }
                            row("Open in background tab") { browser.newTab(link, background = true) }
                            row("Download link") {
                                val known = tab.found.firstOrNull { it.url == link }
                                start(listOf(known ?: FoundFile(link, Browsing.foundKind(link) ?: "file")))
                            }
                            row("Share link") { browser.share(link) }
                        }
                        row("Copy link") { browser.copy(link) }
                    }
                    target.image?.takeIf { it.startsWith("http") }?.let { image ->
                        row("Open image in new tab") { browser.newTab(image) }
                        row("Download image") { browser.download(listOf(FoundFile(image, "image")), null) }
                        row("Copy image link") { browser.copy(image) }
                        row("Share image link") { browser.share(image) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("Close") } }
        )
    }

    browser.ask?.let { ask ->
        val close = { browser.ask = null }
        AlertDialog(
            onDismissRequest = { close(); browser.block(ask) },
            title = {
                Text(
                    when (ask.kind) {
                        "redirect" -> "This page wants to take you to another site"
                        "app" -> "This link wants to open another app"
                        else -> "This page wants to open a pop-up"
                    }
                )
            },
            text = {
                Column {
                    Text(ask.url, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (ask.kind != "app") {
                        TextButton(onClick = { close(); browser.alwaysAllow(ask.site); browser.open(ask) }) {
                            Text("Always allow on ${ask.site}")
                        }
                    }
                    TextButton(onClick = { close(); browser.alwaysBlock(ask.site); browser.block(ask) }) {
                        Text("Always block on ${ask.site}")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { close(); browser.open(ask) }) { Text("Open") } },
            dismissButton = { TextButton(onClick = { close(); browser.block(ask) }) { Text("Block") } }
        )
    }

    quality?.let { files ->
        AlertDialog(
            onDismissRequest = { quality = null },
            title = { Text("Video quality") },
            text = {
                Column {
                    listOf("best" to "Best available", "1080" to "1080p", "720" to "720p", "480" to "480p", "audio" to "Audio only")
                        .forEach { (value, label) ->
                            Text(label, Modifier.fillMaxWidth().clickable { quality = null; browser.download(files, value) }.padding(vertical = 12.dp))
                        }
                }
            },
            confirmButton = { TextButton(onClick = { quality = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun StartPage(browser: BrowserActivity) {
    val prefs = browser.prefs
    val bookmarks = remember { if (browser.incognito || !prefs.showBookmarks) emptyList() else browser.store.bookmarks() }
    val history = remember { if (browser.incognito) emptyList() else browser.store.history() }
    val frequent = if (!prefs.showFrequent) emptyList() else history.filter { it.visits > 1 }.sortedByDescending { it.visits }.take(6)

    Surface(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            item {
                Text(if (browser.incognito) "Incognito" else "Browser", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
                Text(
                    "Files and videos a page loads show up under the download button.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            listOf("Often visited" to frequent, "Bookmarks" to bookmarks, "Recent" to history.take(8)).forEach { (heading, pages) ->
                if (pages.isNotEmpty()) {
                    item { Text(heading, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp)) }
                    items(pages) { page ->
                        Text(page.title.ifBlank { page.url }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable { browser.go(page.url) }.padding(vertical = 12.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FoundSheet(browser: BrowserActivity, tab: Tab, onClose: () -> Unit, onStart: (List<FoundFile>) -> Unit) {
    var filter by remember { mutableStateOf("all") }
    var showSmall by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<String>() }
    LaunchedEffect(tab.found.size) { browser.measure(tab) }

    val ofKind = tab.found.filter { filter == "all" || it.kind == filter }
    val hidden = if (browser.prefs.hideSmallFiles && !showSmall) ofKind.count { BrowserRules.isSmall(it.kind, it.size) } else 0
    val rows = if (hidden == 0) ofKind else ofKind.filterNot { BrowserRules.isSmall(it.kind, it.size) }

    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text("Files: ${tab.found.size} found on this page", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("all") + tab.found.map { it.kind }.distinct()).forEach { kind ->
                    val count = if (kind == "all") tab.found.size else tab.found.count { it.kind == kind }
                    FilterChip(selected = filter == kind, onClick = { filter = kind }, label = { Text("${kind.replaceFirstChar { it.uppercase() }} $count") })
                }
            }
            if (rows.isEmpty()) Text("Nothing here yet. Play the video, or scan again.", Modifier.padding(vertical = 24.dp))
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(rows, key = { it.url }) { file ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = file.url in picked,
                            onCheckedChange = { on ->
                                if (!on) picked.remove(file.url)
                                else if (picked.size < MAX_BATCH) picked.add(file.url)
                                else browser.toast("Up to $MAX_BATCH files at once")
                            }
                        )
                        Column(Modifier.weight(1f).clickable { onStart(listOf(file)) }.padding(vertical = 8.dp)) {
                            Text(file.name ?: nameOf(file.url), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                file.kind + if (file.size > 0) " · ${formatBytes(file.size)}" else "",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(onClick = { browser.copy(file.url) }) { Text("Copy") }
                        IconButton(onClick = { picked.remove(file.url); tab.found.remove(file) }) {
                            Icon(Lucide.X, contentDescription = "Remove from the list")
                        }
                    }
                }
            }
            if (hidden > 0 || showSmall) {
                TextButton(onClick = { showSmall = !showSmall }) {
                    Text(if (showSmall) "Hide small files again" else "Show $hidden hidden small files")
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { tab.found.clear(); picked.clear(); tab.web?.reload(); onClose() }) { Text("Scan again") }
                TextButton(onClick = { tab.found.clear(); picked.clear() }) { Text("Clear") }
                TextButton(onClick = { picked.clear(); rows.take(MAX_BATCH).forEach { picked.add(it.url) } }) { Text("Select all") }
                TextButton(
                    onClick = { onStart(tab.found.filter { it.url in picked }) },
                    enabled = picked.isNotEmpty()
                ) {
                    val total = tab.found.filter { it.url in picked }.sumOf { it.size }
                    Text("Download (${picked.size})" + if (total > 0) " ${formatBytes(total)}" else "")
                }
            }
        }
    }
}

@Composable
private fun TabsDialog(browser: BrowserActivity, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Tabs") },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(browser.tabs.toList()) { each ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier.weight(1f).clickable { browser.select(browser.tabs.indexOf(each)); close() }.padding(vertical = 8.dp)
                        ) {
                            Text(
                                each.title.ifBlank { each.url.ifBlank { "New tab" } },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (each === browser.tab) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            if (each.url.isNotEmpty()) Text(each.url, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { browser.closeTab(browser.tabs.indexOf(each)) }) { Icon(Lucide.X, contentDescription = "Close tab") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { browser.newTab(null); close() }) { Text("New tab") } },
        dismissButton = { TextButton(onClick = { browser.closeAll(); close() }) { Text("Close all") } }
    )
}

@Composable
private fun SiteDialog(browser: BrowserActivity, tab: Tab, close: () -> Unit) {
    val site = BrowserRules.site(tab.pageHost)
    var ads by remember { mutableStateOf(browser.adsAllowedOn(site)) }
    var popups by remember {
        mutableStateOf(
            when (site) {
                in browser.store.sites(BrowserStore.POPUP_BLOCK) -> "block"
                in browser.store.sites(BrowserStore.POPUP_ALLOW) -> "allow"
                else -> "ask"
            }
        )
    }
    var clearing by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(site) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (tab.url.startsWith("https://")) "Connection is encrypted" else "Connection is not encrypted")
                if (tab.blockedCount > 0) Text("${tab.blockedCount} pop-ups blocked on this page")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Allow ads on this site", Modifier.weight(1f))
                    Switch(checked = ads, onCheckedChange = { ads = it; browser.setAdsAllowed(site, it) })
                }
                Text("Pop-ups", Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ask", "allow", "block").forEach { choice ->
                        FilterChip(
                            selected = popups == choice,
                            onClick = {
                                popups = choice
                                when (choice) {
                                    "allow" -> browser.alwaysAllow(site)
                                    "block" -> browser.alwaysBlock(site)
                                    else -> {
                                        browser.store.setSite(BrowserStore.POPUP_ALLOW, site, false)
                                        browser.store.setSite(BrowserStore.POPUP_BLOCK, site, false)
                                    }
                                }
                            },
                            label = { Text(choice.replaceFirstChar { it.uppercase() }) }
                        )
                    }
                }
                TextButton(onClick = { if (clearing) { browser.clearSite(tab); close() } else clearing = true }) {
                    Text(if (clearing) "Tap again: you will be signed out" else "Clear this site's data")
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } }
    )
}
