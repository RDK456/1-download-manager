package com.downloadhub.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowRight
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.File
import com.composables.icons.lucide.Film
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.LockOpen
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Music
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.Tv
import com.composables.icons.lucide.X
import com.downloadhub.core.BrowserRules
import com.downloadhub.core.Browsing
import com.downloadhub.core.Hls
import dev.datlag.kcef.KCEF
import java.net.HttpURLConnection
import java.net.URI
import javax.swing.SwingUtilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.cef.CefClient
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefMessageRouter
import org.cef.browser.CefRendering
import org.cef.callback.CefBeforeDownloadCallback
import org.cef.callback.CefCookieVisitor
import org.cef.callback.CefDownloadItem
import org.cef.callback.CefDownloadItemCallback
import org.cef.callback.CefQueryCallback
import org.cef.handler.CefDisplayHandlerAdapter
import org.cef.handler.CefDownloadHandler
import org.cef.handler.CefLifeSpanHandlerAdapter
import org.cef.handler.CefLoadHandler
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.handler.CefMessageRouterHandlerAdapter
import org.cef.handler.CefRequestHandlerAdapter
import org.cef.handler.CefResourceRequestHandler
import org.cef.handler.CefResourceRequestHandlerAdapter
import org.cef.misc.BoolRef
import org.cef.network.CefCookieManager
import org.cef.network.CefRequest
import org.cef.network.CefResponse
import org.cef.network.CefURLRequest

/** Whether the built-in browser window is open. */
object DesktopBrowserState {
    /** Dev runs pass -Ddlm.browser=<url> to open straight onto a page with its files shown. */
    internal val devStart: String? = System.getProperty("dlm.browser")
    var open by mutableStateOf(devStart != null)
}

private val HOME = DesktopBrowserState.devStart ?: "https://duckduckgo.com/"
private const val MAX_TABS = 30
private const val MAX_FOUND = 150

/** One file the page loaded or shows. */
internal class PageFile(val url: String, val kind: String, val referer: String?) {
    var title by mutableStateOf<String?>(null)
    var size by mutableStateOf(0L)
    var height by mutableIntStateOf(0)
    var thumb by mutableStateOf<String?>(null)
    var variants by mutableStateOf<List<Hls.Variant>>(emptyList())
    var asked = false
}

internal class PageTab(val browser: CefBrowser) {
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var loading by mutableStateOf(false)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var poster by mutableStateOf<String?>(null)
    val found = mutableStateListOf<PageFile>()
    val children = mutableSetOf<String>()
}

/** Collects media, pictures and file links from the page and posts them back as JSON. */
private const val SCAN_SCRIPT = """
(function(){
var out=[],seen={};
function abs(u){try{return new URL(u,location.href).href}catch(e){return ''}}
function add(u,k,n,t,h){u=abs(u);if(!/^https?:/.test(u)||seen[u])return;seen[u]=1;out.push({u:u,k:k,n:(n||'').trim().slice(0,120),t:t?abs(t):'',h:h||0});}
function meta(p){var m=document.querySelector('meta[property="'+p+'"],meta[name="'+p+'"]');return m&&m.content||''}
function biggest(i){var b=i.currentSrc||i.src,bw=0;(i.srcset||'').split(',').forEach(function(p){var q=p.trim().split(/\s+/),w=parseInt(q[1])||0;if(q[0]&&w>bw){bw=w;b=q[0]}});return b}
var poster=meta('og:image')||meta('twitter:image');
document.querySelectorAll('video').forEach(function(v){var t=v.poster||poster,s=[v.currentSrc,v.src];
v.querySelectorAll('source').forEach(function(x){s.push(x.src)});
s.forEach(function(x){if(x&&x.indexOf('blob:')!==0)add(x,'video',document.title,t,v.videoHeight)})});
document.querySelectorAll('audio').forEach(function(a){[a.currentSrc,a.src].forEach(function(x){if(x&&x.indexOf('blob:')!==0)add(x,'audio',document.title,poster,0)})});
var ogv=meta('og:video:secure_url')||meta('og:video:url')||meta('og:video');if(ogv)add(ogv,'video',meta('og:title')||document.title,poster,0);
document.querySelectorAll('img').forEach(function(i){if(i.naturalWidth>=200&&i.naturalHeight>=200){var s=biggest(i);add(s,'image',i.alt,s,i.naturalHeight)}});
document.querySelectorAll('a[href]').forEach(function(a){var h=a.href.split(/[?#]/)[0].toLowerCase();
if(/\.(zip|rar|7z|apk|iso|pdf|epub|exe|msi|dmg|deb|torrent|mp4|mkv|webm|mov|m4v|mp3|m4a|flac|wav|ogg|opus|tar|gz)$/.test(h))add(a.href,'link',a.textContent,'',0)});
if(window.dlmScan)window.dlmScan({request:JSON.stringify({poster:poster?abs(poster):'',items:out.slice(0,150)}),onSuccess:function(){},onFailure:function(){}});
})();
"""

/**
 * A browser inside the app, like the Android one: tabs, an address bar, and the files each
 * page loads or shows listed at the bottom with pictures, sizes and stream qualities. Built
 * on the same embedded Chromium the file-host check uses.
 */
@Composable
fun DesktopBrowserWindow(controller: DesktopController, onClose: () -> Unit) {
    Window(
        onCloseRequest = onClose,
        title = "Browser - 1 download manager",
        state = rememberWindowState(size = DpSize(1280.dp, 860.dp))
    ) {
        LaunchedEffect(window) {
            window.iconImages = AppArtwork.windowIcons()
            window.minimumSize = java.awt.Dimension(720, 480)
        }
        LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ChromiumRuntime.start() } }
        Box(Modifier.fillMaxSize().background(AppTheme.Palette.background)) {
            if (!ChromiumRuntime.ready) {
                Text(
                    ChromiumRuntime.error
                        ?: if (ChromiumRuntime.downloaded >= 0f) "Getting the browser component… ${ChromiumRuntime.downloaded.toInt()}%"
                        else "Starting the browser…",
                    color = AppTheme.Palette.muted,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                BrowserBody(controller)
            }
        }
    }
}

@Composable
private fun BrowserBody(controller: DesktopController) {
    val client = remember { KCEF.newClientOrNullBlocking() }
    if (client == null) {
        Text("The browser component could not be created.", color = AppTheme.Palette.error, modifier = Modifier.padding(24.dp))
        return
    }
    val tabs = remember { mutableStateListOf<PageTab>() }
    var current by remember { mutableIntStateOf(0) }
    var showFiles by remember { mutableStateOf(DesktopBrowserState.devStart != null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val router = remember { CefMessageRouter.create(CefMessageRouter.CefMessageRouterConfig("dlmScan", "dlmScanCancel")) }

    // Handlers get the native browser, not the wrapper createBrowser returned, so match by id.
    fun tabOf(browser: CefBrowser?) = browser?.let { b -> tabs.firstOrNull { it.browser.identifier == b.identifier } }
    fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

    fun newTab(url: String) {
        if (tabs.size >= MAX_TABS) return
        tabs.add(PageTab(client.createBrowser(url, CefRendering.DEFAULT, false)).also { it.url = url })
        current = tabs.lastIndex
    }

    fun closeTab(index: Int) {
        val gone = tabs.getOrNull(index) ?: return
        tabs.removeAt(index)
        gone.browser.close(true)
        if (tabs.isEmpty()) newTab(HOME)
        current = current.coerceAtMost(tabs.lastIndex)
    }

    fun add(tab: PageTab, file: PageFile) {
        if (file.url in tab.children || tab.found.size >= MAX_FOUND || tab.found.any { it.url == file.url }) return
        tab.found.add(file)
    }

    /** Sizes for files, qualities for HLS playlists; the qualities' own playlists leave the list. */
    fun measure(tab: PageTab) {
        tab.found.filter { !it.asked }.forEach { file ->
            file.asked = true
            scope.launch {
                val referer = file.referer ?: tab.url
                if (file.kind == "stream" && file.url.substringBefore('?').endsWith(".m3u8", true)) {
                    val text = withContext(Dispatchers.IO) { fetchText(file.url, referer) } ?: return@launch
                    val variants = Hls.variants(text, file.url) ?: return@launch
                    file.variants = variants
                    file.height = variants.firstOrNull()?.height ?: 0
                    tab.children += variants.map { it.url }
                    tab.found.removeAll { it !== file && it.url in tab.children }
                } else if (file.kind != "stream" && file.size == 0L) {
                    file.size = withContext(Dispatchers.IO) { headSize(file.url, referer) }
                }
            }
        }
    }

    fun handleScan(tab: PageTab, json: String) {
        val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return
        root["poster"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http") }?.let { tab.poster = it }
        root["items"]?.jsonArray?.take(MAX_FOUND)?.forEach { element ->
            val item = runCatching { element.jsonObject }.getOrNull() ?: return@forEach
            val url = item["u"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http") && it.length < 4096 } ?: return@forEach
            val kind = when (val k = item["k"]?.jsonPrimitive?.content) {
                "link" -> Browsing.foundKind(url) ?: "file"
                "video", "audio", "image" -> k
                else -> return@forEach
            }
            val thumb = item["t"]?.jsonPrimitive?.content?.takeIf { it.startsWith("http") }
            val known = tab.found.firstOrNull { it.url == url }
            if (known != null) {
                if (known.thumb == null) known.thumb = thumb
                return@forEach
            }
            add(tab, PageFile(url, kind, tab.url).also {
                it.title = item["n"]?.jsonPrimitive?.content?.takeIf { n -> n.isNotBlank() }
                it.thumb = thumb
                it.height = runCatching { item["h"]?.jsonPrimitive?.int ?: 0 }.getOrDefault(0)
            })
        }
        measure(tab)
    }

    fun queue(tab: PageTab, file: PageFile, height: Int?, audioOnly: Boolean = false, review: Boolean = false) {
        scope.launch {
            val cookies = cookiesFor(file.url)
            val name = if (file.kind == "stream") tab.title.takeIf { it.isNotBlank() } else null
            controller.queueFromBrowser(
                CaptureRequest(
                    url = file.url,
                    referer = (file.referer ?: tab.url).takeIf { it.startsWith("http") },
                    fileName = name,
                    cookies = cookies,
                    review = review,
                    audioOnly = audioOnly,
                    height = height
                ),
                direct = !review
            )
        }
    }

    DisposableEffect(client) {
        router.addHandler(object : CefMessageRouterHandlerAdapter() {
            override fun onQuery(browser: CefBrowser, frame: CefFrame, queryId: Long, request: String, persistent: Boolean, callback: CefQueryCallback): Boolean {
                callback.success("")
                if (request.length > 512 * 1024) return true
                ui { tabOf(browser)?.let { handleScan(it, request) } }
                return true
            }
        }, true)
        client.addMessageRouter(router)
        client.addDisplayHandler(object : CefDisplayHandlerAdapter() {
            override fun onAddressChange(browser: CefBrowser, frame: CefFrame, url: String) {
                if (frame.isMain) ui { tabOf(browser)?.url = url }
            }
            override fun onTitleChange(browser: CefBrowser, title: String?) {
                ui { tabOf(browser)?.title = title.orEmpty() }
            }
        })
        client.addLoadHandler(object : CefLoadHandlerAdapter() {
            override fun onLoadingStateChange(browser: CefBrowser, isLoading: Boolean, canGoBack: Boolean, canGoForward: Boolean) {
                ui { tabOf(browser)?.let { it.loading = isLoading; it.canBack = canGoBack; it.canForward = canGoForward } }
            }
            override fun onLoadStart(browser: CefBrowser, frame: CefFrame, transitionType: CefRequest.TransitionType) {
                if (frame.isMain) ui { tabOf(browser)?.let { it.found.clear(); it.children.clear(); it.poster = null } }
            }
            override fun onLoadEnd(browser: CefBrowser, frame: CefFrame, httpStatusCode: Int) {
                if (!frame.isMain) return
                browser.executeJavaScript(SCAN_SCRIPT, frame.url, 0)
                // Players often set their source a moment after the page loads.
                scope.launch {
                    kotlinx.coroutines.delay(3_000)
                    browser.executeJavaScript(SCAN_SCRIPT, browser.url, 0)
                }
            }
            override fun onLoadError(browser: CefBrowser, frame: CefFrame, errorCode: CefLoadHandler.ErrorCode, errorText: String?, failedUrl: String?) = Unit
        })
        client.addLifeSpanHandler(object : CefLifeSpanHandlerAdapter() {
            // A pop-up becomes a tab of this window rather than a bare native window.
            override fun onBeforePopup(browser: CefBrowser, frame: CefFrame?, targetUrl: String?, targetFrameName: String?): Boolean {
                targetUrl?.takeIf { it.startsWith("http") }?.let { url -> ui { newTab(url) } }
                return true
            }
        })
        client.addRequestHandler(object : CefRequestHandlerAdapter() {
            override fun getResourceRequestHandler(
                browser: CefBrowser?, frame: CefFrame?, request: CefRequest, isNavigation: Boolean, isDownload: Boolean,
                requestInitiator: String?, disableDefaultHandling: BoolRef?
            ): CefResourceRequestHandler = sniffer
            private val sniffer = object : CefResourceRequestHandlerAdapter() {
                override fun onResourceLoadComplete(
                    browser: CefBrowser?, frame: CefFrame?, request: CefRequest, response: CefResponse,
                    status: CefURLRequest.Status?, receivedContentLength: Long
                ) {
                    val url = request.url ?: return
                    if (!url.startsWith("http") || URI.create(url.substringBefore('#').replace(" ", "%20")).host.orEmpty().endsWith("googlevideo.com")) return
                    val mime = response.mimeType.orEmpty().lowercase()
                    val kind = Browsing.foundKind(url)?.takeIf { it != "image" } ?: when {
                        "mpegurl" in mime || "dash+xml" in mime -> "stream"
                        mime.startsWith("video/") -> "video"
                        mime.startsWith("audio/") -> "audio"
                        else -> null
                    } ?: return
                    val referer = request.referrerURL?.takeIf { it.startsWith("http") }
                    val length = response.getHeaderByName("Content-Range")?.substringAfter('/')?.toLongOrNull()
                        ?: response.getHeaderByName("Content-Length")?.toLongOrNull() ?: 0L
                    ui {
                        val tab = tabOf(browser) ?: return@ui
                        // A playlist's own length says nothing about the video's size.
                        add(tab, PageFile(url, kind, referer).also { if (kind != "stream") it.size = length })
                        measure(tab)
                    }
                }
            }
        })
        client.addDownloadHandler(object : CefDownloadHandler {
            // The page's own downloads go to the app; the browser keeps no copy.
            override fun onBeforeDownload(b: CefBrowser, item: CefDownloadItem, name: String?, cb: CefBeforeDownloadCallback) {
                val url = item.url ?: return
                if (!url.startsWith("http")) return
                ui {
                    val tab = tabOf(b) ?: return@ui
                    val file = PageFile(url, "file", tab.url).also { it.title = name }
                    add(tab, file)
                    scope.launch {
                        controller.queueFromBrowser(
                            CaptureRequest(url = url, referer = tab.url.takeIf { it.startsWith("http") }, fileName = name, cookies = cookiesFor(url), review = true),
                            direct = false
                        )
                    }
                }
            }
            override fun onDownloadUpdated(b: CefBrowser, item: CefDownloadItem, cb: CefDownloadItemCallback) = cb.cancel()
        })
        newTab(HOME)
        onDispose {
            tabs.forEach { it.browser.close(true) }
            tabs.clear()
            client.dispose()
        }
    }

    val tab = tabs.getOrNull(current) ?: return
    val palette = AppTheme.Palette

    Column(Modifier.fillMaxSize()) {
        TabStrip(tabs, current, onSelect = { current = it }, onClose = ::closeTab, onNew = { newTab(HOME) })
        Toolbar(tab, onGo = { text ->
            val url = Browsing.addressToUrl(text, Browsing.DEFAULT_SEARCH)
            tab.browser.loadURL(url)
        })
        if (tab.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = palette.accent, trackColor = palette.band)
        else Spacer(Modifier.height(2.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(tab) { SwingPanel(factory = { tab.browser.uiComponent }, modifier = Modifier.fillMaxSize()) }
        }
        AnimatedVisibility(showFiles, enter = expandVertically(), exit = shrinkVertically()) {
            FilesPanel(tab, onDownload = { file, height, audio, review -> queue(tab, file, height, audio, review) }, onClose = { showFiles = false })
        }
        FilesBar(tab, showFiles) { showFiles = !showFiles; if (showFiles) tab.browser.executeJavaScript(SCAN_SCRIPT, tab.url, 0) }
    }
}

@Composable
private fun TabStrip(tabs: List<PageTab>, current: Int, onSelect: (Int) -> Unit, onClose: (Int) -> Unit, onNew: () -> Unit) {
    val palette = AppTheme.Palette
    Row(
        Modifier.fillMaxWidth().background(palette.band).padding(start = 8.dp, top = 6.dp, end = 8.dp).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.Bottom
    ) {
        tabs.forEachIndexed { index, each ->
            val chosen = index == current
            Row(
                Modifier.widthIn(min = 120.dp, max = 220.dp)
                    .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                    .background(if (chosen) palette.surface else palette.band)
                    .clickable { onSelect(index) }
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    each.title.ifBlank { shownAddress(each.url).ifBlank { "New tab" } },
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (chosen) palette.onSurface else palette.muted,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (each.found.isNotEmpty()) {
                    Text(" ${each.found.size}", fontSize = 11.sp, color = palette.accent)
                }
                IconButton(onClick = { onClose(index) }, modifier = Modifier.size(24.dp)) {
                    Icon(Lucide.X, contentDescription = "Close tab", tint = palette.muted, modifier = Modifier.size(12.dp))
                }
            }
            Spacer(Modifier.width(2.dp))
        }
        IconButton(onClick = onNew, modifier = Modifier.size(30.dp)) {
            Icon(Lucide.Plus, contentDescription = "New tab", tint = palette.muted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun Toolbar(tab: PageTab, onGo: (String) -> Unit) {
    val palette = AppTheme.Palette
    var editing by remember(tab) { mutableStateOf(false) }
    var typed by remember(tab, tab.url) { mutableStateOf(TextFieldValue(shownAddress(tab.url))) }
    LaunchedEffect(editing) {
        typed = if (editing) {
            kotlinx.coroutines.delay(60)
            TextFieldValue(tab.url, TextRange(0, tab.url.length))
        } else TextFieldValue(shownAddress(tab.url))
    }
    Row(
        Modifier.fillMaxWidth().background(palette.surface).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        @Composable
        fun tool(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) =
            IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(34.dp)) {
                Icon(icon, contentDescription = label, tint = if (enabled) palette.onSurface else palette.faint, modifier = Modifier.size(18.dp))
            }
        tool(Lucide.ArrowLeft, "Back", tab.canBack) { tab.browser.goBack() }
        tool(Lucide.ArrowRight, "Forward", tab.canForward) { tab.browser.goForward() }
        tool(if (tab.loading) Lucide.X else Lucide.RotateCw, if (tab.loading) "Stop" else "Reload") {
            if (tab.loading) tab.browser.stopLoad() else tab.browser.reload()
        }
        Spacer(Modifier.width(6.dp))
        Row(
            Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(18.dp)).background(palette.band).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val secure = tab.url.startsWith("https://")
            Icon(
                if (!tab.url.startsWith("http")) Lucide.Globe else if (secure) Lucide.Lock else Lucide.LockOpen,
                contentDescription = if (secure) "Connection encrypted" else "Connection not encrypted",
                tint = if (tab.url.startsWith("http://")) palette.error else palette.muted,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                textStyle = TextStyle(color = palette.onSurface, fontSize = 13.sp),
                cursorBrush = SolidColor(palette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onGo(typed.text); editing = false }),
                modifier = Modifier.weight(1f).onFocusChanged { editing = it.isFocused }
                    .onPreviewKeyEnter { onGo(typed.text); editing = false }
            )
        }
    }
}

/** Enter in the address field: desktop text fields do not always send the IME action. */
private fun Modifier.onPreviewKeyEnter(action: () -> Unit): Modifier =
    onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
            action(); true
        } else false
    }

/** The strip under the page, Maglev style: how many files the page has and the sharpest one. */
@Composable
private fun FilesBar(tab: PageTab, open: Boolean, toggle: () -> Unit) {
    val palette = AppTheme.Palette
    val best = tab.found.maxOfOrNull { it.height } ?: 0
    Row(
        Modifier.fillMaxWidth().background(palette.surface).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center
    ) {
        Surface(
            onClick = toggle,
            shape = RoundedCornerShape(50),
            color = if (tab.found.isEmpty()) palette.band else palette.accentContainer,
            contentColor = if (tab.found.isEmpty()) palette.muted else palette.onAccentContainer
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    (if (open) "Hide files" else "Files · ${tab.found.size}") + if (best > 0 && !open) " · up to ${best}p" else "",
                    fontSize = 13.sp
                )
            }
        }
    }
}

private fun kindIcon(kind: String): ImageVector = when (kind) {
    "stream" -> Lucide.Tv
    "video" -> Lucide.Film
    "audio" -> Lucide.Music
    "image" -> Lucide.Image
    else -> Lucide.File
}

private fun shownAddress(url: String) =
    url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

private fun nameOf(url: String) = url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { url }

@Composable
private fun FilesPanel(tab: PageTab, onDownload: (PageFile, Int?, Boolean, Boolean) -> Unit, onClose: () -> Unit) {
    val palette = AppTheme.Palette
    var filter by remember { mutableStateOf("all") }
    val order = listOf("stream", "video", "audio", "file", "image")
    val rows = tab.found.filter { filter == "all" || it.kind == filter }
        .sortedWith(compareBy<PageFile> { order.indexOf(it.kind).let { i -> if (i < 0) order.size else i } }.thenByDescending { it.height })
    val hasVideo = tab.found.any { it.kind == "video" || it.kind == "stream" }
    Column(Modifier.fillMaxWidth().height(340.dp).background(palette.raised).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Files on this page", fontSize = 15.sp, color = palette.onSurface, modifier = Modifier.weight(1f))
            (listOf("all") + order.filter { k -> tab.found.any { it.kind == k } }).forEach { kind ->
                val count = if (kind == "all") tab.found.size else tab.found.count { it.kind == kind }
                Surface(
                    onClick = { filter = kind },
                    shape = RoundedCornerShape(50),
                    color = if (filter == kind) palette.accent else palette.band,
                    contentColor = if (filter == kind) palette.onAccent else palette.muted,
                    modifier = Modifier.padding(start = 6.dp)
                ) { Text("${kind.replaceFirstChar { it.uppercase() }} $count", fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(Lucide.X, contentDescription = "Hide files", tint = palette.muted, modifier = Modifier.size(16.dp))
            }
        }
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (hasVideo && tab.url.startsWith("http") && filter == "all") {
                item(key = "page") {
                    FileRow(
                        file = PageFile(tab.url, "stream", tab.url).also { it.thumb = tab.poster },
                        title = "Best quality from this page",
                        detail = (tab.title.ifBlank { shownAddress(tab.url) }) + " · the app reads the page and offers every quality",
                        highlight = true,
                        onDownload = { _, _ -> onDownload(PageFile(tab.url, "stream", tab.url), null, false, true) }
                    )
                }
            }
            if (rows.isEmpty()) item(key = "empty") {
                Text("Nothing here yet. Play the video, then look again.", color = palette.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
            }
            items(rows, key = { it.url }) { file ->
                val parts = listOfNotNull(
                    if (file.kind == "stream") "Stream" else file.kind.replaceFirstChar { it.uppercase() },
                    file.size.takeIf { it > 0 }?.let { formatBytes(it) },
                    file.height.takeIf { it > 0 }?.let { "${it}p" },
                    file.variants.size.takeIf { it > 1 }?.let { "$it qualities" },
                    URI.create(file.url.substringBefore('#').replace(" ", "%20")).host?.removePrefix("www.")
                )
                FileRow(
                    file = file.also { if (it.kind == "stream" && it.thumb == null) it.thumb = tab.poster },
                    title = if (file.kind == "stream") tab.title.ifBlank { nameOf(file.url) } else file.title ?: nameOf(file.url),
                    detail = parts.joinToString(" · "),
                    highlight = false,
                    onDownload = { height, audio -> onDownload(file, height, audio, false) }
                )
            }
        }
    }
}

@Composable
private fun FileRow(file: PageFile, title: String, detail: String, highlight: Boolean, onDownload: (Int?, Boolean) -> Unit) {
    val palette = AppTheme.Palette
    var menu by remember { mutableStateOf(false) }
    val picture = rememberRemoteImage(file.thumb)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (highlight) palette.accentContainer else palette.surface)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(width = 72.dp, height = 46.dp).clip(RoundedCornerShape(8.dp)).background(palette.band), contentAlignment = Alignment.Center) {
            if (picture != null) Image(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(kindIcon(file.kind), contentDescription = null, tint = palette.muted, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (highlight) palette.onAccentContainer else palette.onSurface)
            Text(detail, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (highlight) palette.onAccentContainer else palette.muted)
        }
        Box {
            Surface(
                onClick = { if (file.variants.size > 1 && !highlight) menu = true else onDownload(null, false) },
                shape = RoundedCornerShape(50),
                color = palette.accent,
                contentColor = palette.onAccent,
                border = BorderStroke(0.dp, palette.accent)
            ) {
                Text(if (file.variants.size > 1 && !highlight) "Download ▾" else "Download", fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                file.variants.filter { it.height > 0 }.distinctBy { it.height }.forEachIndexed { i, v ->
                    val rate = if (v.bandwidth > 0) " · %.1f Mbps".format(v.bandwidth / 1_000_000.0) else ""
                    DropdownMenuItem(
                        text = { Text((if (i == 0) "Best · " else "") + "${v.height}p$rate", fontSize = 13.sp) },
                        onClick = { menu = false; onDownload(v.height, false) }
                    )
                }
                DropdownMenuItem(text = { Text("Audio only", fontSize = 13.sp) }, onClick = { menu = false; onDownload(null, true) })
            }
        }
    }
}

private fun open(url: String, method: String, referer: String?): HttpURLConnection =
    (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 8_000
        readTimeout = 8_000
        setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0 Safari/537.36")
        referer?.takeIf { it.startsWith("http") }?.let { setRequestProperty("Referer", it) }
    }

private fun fetchText(url: String, referer: String?): String? = runCatching {
    val connection = open(url, "GET", referer)
    try {
        if (connection.responseCode !in 200..299) null
        else connection.inputStream.use { String(it.readNBytes(512 * 1024), Charsets.UTF_8) }
    } finally {
        connection.disconnect()
    }
}.getOrNull()

private fun headSize(url: String, referer: String?): Long = runCatching {
    val connection = open(url, "HEAD", referer)
    try {
        if (connection.responseCode in 200..299) connection.contentLengthLong.coerceAtLeast(0L) else 0L
    } finally {
        connection.disconnect()
    }
}.getOrDefault(0L)

/** The browser's cookies for [url] as a Cookie header, or empty after a short wait. */
private suspend fun cookiesFor(url: String): String {
    val done = CompletableDeferred<String>()
    val parts = mutableListOf<String>()
    val started = runCatching {
        CefCookieManager.getGlobalManager().visitUrlCookies(url, true, CefCookieVisitor { cookie, count, total, _ ->
            synchronized(parts) { parts += "${cookie.name}=${cookie.value}" }
            if (count >= total - 1) done.complete(synchronized(parts) { parts.joinToString("; ") })
            true
        })
    }.getOrDefault(false)
    if (!started) return ""
    // A page with no cookies never calls the visitor at all.
    return withTimeoutOrNull(1_500) { done.await() } ?: synchronized(parts) { parts.joinToString("; ") }
}
