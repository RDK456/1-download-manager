package com.downloadhub.app.ui.browser

import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.items as gridItems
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowRight
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.File
import com.composables.icons.lucide.Film
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.LockOpen
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Music
import com.composables.icons.lucide.Play
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.Tv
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
    var typed by remember(tab, tab.url) { mutableStateOf(TextFieldValue(shownAddress(tab.url))) }
    var editing by remember(tab, tab.url) { mutableStateOf(false) }
    // The tap that focuses the bar also places a cursor; the full address, all selected,
    // replaces it a moment later, so typing starts a new address like any browser.
    LaunchedEffect(editing) {
        typed = if (editing) {
            kotlinx.coroutines.delay(120)
            TextFieldValue(tab.url, TextRange(0, tab.url.length))
        } else {
            TextFieldValue(shownAddress(tab.url))
        }
    }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var streamFile by remember { mutableStateOf<FoundFile?>(null) }
    var menu by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var finding by remember(tab) { mutableStateOf(false) }
    var query by remember(tab) { mutableStateOf("") }
    var quality by remember { mutableStateOf<List<FoundFile>?>(null) }
    val loading = tab.progress < 100
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    LaunchedEffect(dark) { browser.darkTheme = dark }
    LaunchedEffect(browser.wantFiles) {
        if (browser.wantFiles) { panel = Panel.FOUND; browser.wantFiles = false }
    }

    fun start(files: List<FoundFile>) {
        if (prefs.streamQuality == "ask" && files.any { it.kind == "stream" }) quality = files
        else browser.download(files, prefs.streamQuality.takeIf { it != "ask" })
    }

    BackHandler(enabled = editing || browser.fullScreen != null || panel != null || tab.canBack || browser.tabs.size > 1 || finding) {
        when {
            browser.fullScreen != null -> browser.leaveFullScreen()
            editing -> { editing = false; focus.clearFocus() }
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
        Panel.TABS -> return TabsScreen(browser) { panel = null }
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
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                    // A sideways swipe on the address bar moves to the neighbouring tab.
                    .pointerInput(browser.current, browser.tabs.size) {
                        var dragged = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = {
                                if (kotlin.math.abs(dragged) > 120) browser.select(browser.current + if (dragged < 0) 1 else -1)
                            }
                        ) { _, amount -> dragged += amount }
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = typed,
                    onValueChange = { typed = it },
                    placeholder = { Text("Search or type an address") },
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { editing = false; focus.clearFocus(); browser.go(typed.text) }),
                    leadingIcon = {
                        val secure = tab.url.startsWith("https://")
                        IconButton(onClick = { if (tab.url.startsWith("http")) panel = Panel.SITE }) {
                            Icon(
                                when {
                                    !tab.url.startsWith("http") -> Lucide.Globe
                                    secure -> Lucide.Lock
                                    else -> Lucide.LockOpen
                                },
                                contentDescription = if (secure) "Site settings, connection encrypted" else "Site settings, connection not encrypted",
                                tint = if (tab.url.startsWith("http://")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    trailingIcon = {
                        when {
                            editing && typed.text.isNotEmpty() ->
                                IconButton(onClick = { typed = TextFieldValue("") }) { Icon(Lucide.X, contentDescription = "Clear address") }
                            !editing && tab.url.isNotEmpty() ->
                                IconButton(onClick = { if (loading) tab.web?.stopLoading() else tab.web?.reload() }) {
                                    Icon(if (loading) Lucide.X else Lucide.RotateCw, contentDescription = if (loading) "Stop" else "Reload", modifier = Modifier.size(18.dp))
                                }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).onFocusChanged { editing = it.isFocused }
                )
            }
            if (editing && prefs.suggestFromHistory && !browser.incognito) {
                val bookmarks = remember { browser.store.bookmarks().map { it.url to it.title } }
                val history = remember { browser.store.history().map { it.url to it.title } }
                BrowserRules.suggest(typed.text, bookmarks, history).forEach { (url, title) ->
                    Column(Modifier.fillMaxWidth().clickable { editing = false; focus.clearFocus(); browser.go(url) }.padding(horizontal = 20.dp, vertical = 6.dp)) {
                        Text(title.ifBlank { url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(url, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (loading) LinearProgressIndicator(progress = { tab.progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp))
            else Spacer(Modifier.height(2.dp))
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
                val shown = tab.found.count { !(prefs.hideSmallFiles && BrowserRules.isSmall(it.kind, it.size)) }
                // A social post plays its video in ways the scan can miss; yt-dlp reads the page.
                val videoPage = com.downloadhub.core.VideoSites.isVideoPage(tab.url)
                FilesPill(tab, shown, (shown > 0 || videoPage) && !editing, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) {
                    browser.measure(tab); browser.scan(tab); panel = Panel.FOUND
                }
            }

            HorizontalDivider()
            Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { tab.web?.goBack() }, enabled = tab.canBack) { Icon(Lucide.ArrowLeft, contentDescription = "Back") }
                IconButton(onClick = { tab.web?.goForward() }, enabled = tab.canForward) { Icon(Lucide.ArrowRight, contentDescription = "Forward") }
                IconButton(onClick = { browser.goHome(tab) }) { Icon(Lucide.House, contentDescription = "Home") }
                IconButton(onClick = { browser.newTab(null) }) { Icon(Lucide.Plus, contentDescription = "New tab") }
                IconButton(onClick = { browser.snapshot(tab); panel = Panel.TABS }) { TabCount(browser.tabs.size, browser.incognito) }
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
                        item("Files on this page (${tab.found.size})") { browser.measure(tab); browser.scan(tab); panel = Panel.FOUND }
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
        Panel.FOUND -> FoundSheet(
            browser, tab,
            onClose = { panel = null },
            onStart = { panel = null; start(it) },
            onStream = { streamFile = it }
        )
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

    streamFile?.let { file ->
        StreamSheet(browser, tab, file, close = { streamFile = null }) { name, choice ->
            streamFile = null
            panel = null
            browser.download(listOf(FoundFile(file.url, "stream", name, referer = file.referer)), choice)
        }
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

/** The address as a person reads it: no scheme, no trailing slash. */
private fun shownAddress(url: String) =
    url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

private fun kindIcon(kind: String): ImageVector = when (kind) {
    "stream" -> Lucide.Tv
    "video" -> Lucide.Film
    "audio" -> Lucide.Music
    "image" -> Lucide.Image
    else -> Lucide.File
}

private fun clock(seconds: Double): String {
    val s = seconds.toLong()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** One line under a found file: what it is, how big, how sharp, where from. */
private fun details(file: FoundFile, pageHost: String): String {
    val host = android.net.Uri.parse(file.url).host.orEmpty().removePrefix("www.")
    return listOfNotNull(
        when (file.kind) { "stream" -> "Stream"; else -> file.kind.replaceFirstChar { it.uppercase() } },
        file.size.takeIf { it > 0 }?.let { formatBytes(it) },
        file.height.takeIf { it > 0 }?.let { "${it}p" },
        file.variants.size.takeIf { it > 1 }?.let { "$it qualities" },
        file.seconds.takeIf { it > 0 }?.let { clock(it) },
        host.takeIf { it.isNotEmpty() && it != pageHost.removePrefix("www.") }
    ).joinToString(" · ")
}

@Composable
private fun TabCount(count: Int, incognito: Boolean) {
    Box(
        Modifier.size(22.dp).border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(5.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (incognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
        )
    }
}

/** The floating button over the page that opens the list of found files. */
@Composable
private fun FilesPill(tab: Tab, count: Int, visible: Boolean, modifier: Modifier, open: () -> Unit) {
    val best = tab.found.maxOfOrNull { it.height } ?: 0
    AnimatedVisibility(visible, modifier, slideInVertically { it } + fadeIn(), slideOutVertically { it } + fadeOut()) {
    Surface(
        onClick = open,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Lucide.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Files · $count" + if (best > 0) " · up to ${best}p" else "",
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}
}

/** A found file's picture, or its kind's icon while there is none. */
@Composable
private fun Preview(browser: BrowserActivity, tab: Tab, file: FoundFile, size: Dp) {
    val image = file.thumb ?: if (file.kind == "stream") tab.poster else null
    val video = file.url.takeIf { image == null && file.kind == "video" }
    val picture by produceState<ImageBitmap?>(null, image, video) {
        value = browser.previews.load(image, video, file.referer ?: tab.url, browser.agent)
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        picture?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            ?: Icon(kindIcon(file.kind), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (picture != null && file.kind in setOf("video", "stream")) {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Lucide.Play, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(12.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun FoundSheet(
    browser: BrowserActivity,
    tab: Tab,
    onClose: () -> Unit,
    onStart: (List<FoundFile>) -> Unit,
    onStream: (FoundFile) -> Unit
) {
    var filter by remember { mutableStateOf("all") }
    var showSmall by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<String>() }
    val selecting = picked.isNotEmpty()
    LaunchedEffect(tab.found.size) { browser.measure(tab) }

    val ofKind = tab.found.filter { filter == "all" || it.kind == filter }
    val hidden = if (browser.prefs.hideSmallFiles && !showSmall) ofKind.count { BrowserRules.isSmall(it.kind, it.size) } else 0
    // Biggest first; the sharper one wins when the size is the same or unknown.
    val rows = (if (hidden == 0) ofKind else ofKind.filterNot { BrowserRules.isSmall(it.kind, it.size) })
        .sortedWith(compareByDescending<FoundFile> { it.size }.thenByDescending { it.height })
    val hasVideo = tab.found.any { it.kind == "video" || it.kind == "stream" } ||
        com.downloadhub.core.VideoSites.isVideoPage(tab.url)

    fun toggle(file: FoundFile) {
        if (file.url in picked) picked.remove(file.url)
        else if (picked.size < MAX_BATCH) picked.add(file.url)
        else browser.toast("Up to $MAX_BATCH files at once")
    }

    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (selecting) "${picked.size} selected" else "Files on this page", style = MaterialTheme.typography.titleLarge)
                    Text(shownAddress(tab.url).substringBefore('/'), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { browser.scan(tab); browser.measure(tab); browser.toast("Looking again") }) {
                    Icon(Lucide.RefreshCw, contentDescription = "Look for files again")
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("all") + tab.found.map { it.kind }.distinct()).forEach { kind ->
                    val count = if (kind == "all") tab.found.size else tab.found.count { it.kind == kind }
                    val label = if (kind == "all") "All" else kind.replaceFirstChar { it.uppercase() }
                    FilterChip(selected = filter == kind, onClick = { filter = kind }, label = { Text("$label $count") })
                }
            }
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                if (hasVideo && tab.url.startsWith("http") && !selecting) {
                    item(key = "page") {
                        Surface(
                            onClick = { onStart(listOf(FoundFile(tab.url, "stream", referer = tab.url))) },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Preview(browser, tab, FoundFile(tab.url, "stream"), 56.dp)
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text("Best quality from this page", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        tab.title.ifBlank { shownAddress(tab.url) },
                                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text("The downloader reads the page and picks its sharpest video", style = MaterialTheme.typography.labelSmall)
                                }
                                Icon(Lucide.Download, contentDescription = null)
                            }
                        }
                    }
                }
                if (rows.isEmpty()) {
                    item(key = "empty") {
                        Text("Nothing here yet. Play the video, then look again.", Modifier.padding(vertical = 24.dp))
                    }
                }
                items(rows, key = { it.url }) { file ->
                    var more by remember { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = {
                                    when {
                                        selecting -> toggle(file)
                                        file.kind == "stream" -> onStream(file)
                                        else -> onStart(listOf(file))
                                    }
                                },
                                onLongClick = { toggle(file) }
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selecting) Checkbox(checked = file.url in picked, onCheckedChange = { toggle(file) })
                        Preview(browser, tab, file, 56.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(
                                file.name ?: Browsing.foundName(file.kind, file.url, file.title, tab.title, file.linked) ?: file.title.takeIf { !file.linked } ?: nameOf(file.url),
                                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium
                            )
                            Text(details(file, tab.pageHost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box {
                            IconButton(onClick = { more = true }) { Icon(Lucide.EllipsisVertical, contentDescription = "More for this file") }
                            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                DropdownMenuItem(text = { Text("Download") }, onClick = { more = false; if (file.kind == "stream") onStream(file) else onStart(listOf(file)) })
                                DropdownMenuItem(text = { Text("Select") }, onClick = { more = false; toggle(file) })
                                DropdownMenuItem(text = { Text("Copy link") }, onClick = { more = false; browser.copy(file.url) })
                                DropdownMenuItem(text = { Text("Open in new tab") }, onClick = { more = false; onClose(); browser.newTab(file.url) })
                                DropdownMenuItem(text = { Text("Remove from list") }, onClick = { more = false; picked.remove(file.url); tab.found.remove(file) })
                            }
                        }
                    }
                }
            }
            if (hidden > 0 || showSmall) {
                TextButton(onClick = { showSmall = !showSmall }) {
                    Text(if (showSmall) "Hide small files again" else "Show $hidden small files")
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selecting) {
                    TextButton(onClick = { picked.clear() }) { Text("Cancel") }
                    TextButton(onClick = { picked.clear(); rows.take(MAX_BATCH).forEach { picked.add(it.url) } }) { Text("All") }
                    Spacer(Modifier.weight(1f))
                    val chosen = tab.found.filter { it.url in picked }
                    val total = chosen.sumOf { it.size }
                    Button(onClick = { onStart(chosen) }) {
                        Text("Download ${picked.size}" + if (total > 0) " · ${formatBytes(total)}" else "")
                    }
                } else {
                    TextButton(onClick = { tab.found.clear(); tab.children.clear() }) { Text("Clear list") }
                    Spacer(Modifier.weight(1f))
                    Text("Hold a file to pick several", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * A stream before it is saved: the qualities its playlist offers with their bit rates, a name
 * for the file, and the link. The download takes the chosen quality as a ceiling, so the
 * separate audio track of the playlist comes along.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StreamSheet(browser: BrowserActivity, tab: Tab, file: FoundFile, close: () -> Unit, start: (String, String) -> Unit) {
    var name by remember { mutableStateOf(tab.title.ifBlank { nameOf(file.url).substringBeforeLast('.') }) }
    val options = buildList {
        val best = file.variants.firstOrNull()
        fun rate(bandwidth: Long) = if (bandwidth > 0) " · %.1f Mbps".format(bandwidth / 1_000_000.0) else ""
        add("best" to ("Best available" + (best?.let { b -> b.height.takeIf { it > 0 }?.let { " · ${it}p" }.orEmpty() + rate(b.bandwidth) } ?: "")))
        if (file.variants.isNotEmpty()) {
            file.variants.drop(1).filter { it.height > 0 }.distinctBy { it.height }.forEach { v ->
                add(v.height.toString() to "${v.height}p${rate(v.bandwidth)}")
            }
        } else {
            listOf("1080", "720", "480").forEach { add(it to "Up to ${it}p") }
        }
        add("audio" to "Audio only")
    }
    var choice by remember { mutableStateOf("best") }
    ModalBottomSheet(onDismissRequest = close) {
        Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Preview(browser, tab, file, 72.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Save stream", style = MaterialTheme.typography.titleLarge)
                    Text(details(file, tab.pageHost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("File name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
            )
            Text("Quality", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            options.forEach { (value, label) ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { choice = value }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = choice == value, onClick = { choice = value })
                    Text(label)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { browser.copy(file.url) }) {
                    Icon(Lucide.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy link")
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { start(name.trim().ifBlank { "video" }, choice) }) { Text("Download") }
            }
        }
    }
}

/** Every open tab as a card with a picture of its page. */
@Composable
private fun TabsScreen(browser: BrowserActivity, close: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = close) { Icon(Lucide.ArrowLeft, contentDescription = "Back to the page") }
                Text(
                    (if (browser.incognito) "Incognito tabs" else "Tabs") + " · ${browser.tabs.size}",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                if (browser.closed.isNotEmpty()) TextButton(onClick = { browser.reopenClosed(); close() }) { Text("Reopen") }
                TextButton(onClick = { browser.closeAll(); close() }) { Text("Close all") }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                gridItems(browser.tabs.toList(), key = { System.identityHashCode(it) }) { each ->
                    val chosen = each === browser.tab
                    Surface(
                        onClick = { browser.select(browser.tabs.indexOf(each)); close() },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.border(
                            if (chosen) 2.dp else 0.dp,
                            if (chosen) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                            RoundedCornerShape(14.dp)
                        )
                    ) {
                        Column {
                            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    each.title.ifBlank { shownAddress(each.url).ifBlank { "New tab" } },
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { browser.closeTab(browser.tabs.indexOf(each)) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Lucide.X, contentDescription = "Close tab", modifier = Modifier.size(16.dp))
                                }
                            }
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(0.75f).background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center
                            ) {
                                each.shot?.let {
                                    Image(it, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
                                } ?: Icon(Lucide.Globe, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (each.found.isNotEmpty()) {
                                    Text(
                                        "${each.found.size} files",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                                            .clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primaryContainer)
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = { browser.newTab(null); close() }) {
                    Icon(Lucide.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New tab")
                }
            }
        }
    }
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
