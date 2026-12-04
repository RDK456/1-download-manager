package com.downloadhub.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowRight
import com.composables.icons.lucide.Bookmark
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.EyeOff
import com.composables.icons.lucide.File
import com.composables.icons.lucide.Film
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.History
import com.composables.icons.lucide.House
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.LockOpen
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Music
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Shield
import com.composables.icons.lucide.ShieldOff
import com.composables.icons.lucide.Star
import com.composables.icons.lucide.Tv
import com.composables.icons.lucide.X
import com.downloadhub.core.Blocked
import com.downloadhub.core.BrowserPrefs
import com.downloadhub.core.BrowserRules
import com.downloadhub.core.Browsing
import com.downloadhub.core.Hls
import com.downloadhub.core.PopupDecision
import com.downloadhub.core.VideoSites
import dev.datlag.kcef.KCEF
import java.io.File as JFile
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.swing.SwingUtilities
import kotlin.math.ln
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
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefMessageRouter
import org.cef.browser.CefRendering
import org.cef.browser.CefRequestContext
import org.cef.callback.CefBeforeDownloadCallback
import org.cef.callback.CefCookieVisitor
import org.cef.callback.CefDownloadItem
import org.cef.callback.CefDownloadItemCallback
import org.cef.callback.CefQueryCallback
import org.cef.handler.CefCookieAccessFilter
import org.cef.handler.CefCookieAccessFilterAdapter
import org.cef.handler.CefDisplayHandlerAdapter
import org.cef.handler.CefDownloadHandler
import org.cef.handler.CefLifeSpanHandlerAdapter
import org.cef.handler.CefLoadHandler
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.handler.CefMessageRouterHandlerAdapter
import org.cef.handler.CefRequestContextHandlerAdapter
import org.cef.handler.CefRequestHandlerAdapter
import org.cef.handler.CefResourceRequestHandler
import org.cef.handler.CefResourceRequestHandlerAdapter
import org.cef.misc.BoolRef
import org.cef.network.CefCookie
import org.cef.network.CefCookieManager
import org.cef.network.CefRequest
import org.cef.network.CefResponse
import org.cef.network.CefURLRequest

object DesktopBrowserState {
    /** Dev runs pass -Ddlm.browser=<url> to open straight onto a page with its files shown. */
    internal val devStart: String? = System.getProperty("dlm.browser")
}

private const val MAX_TABS = 30
private const val MAX_FOUND = 150
private const val WEEK = 7L * 24 * 60 * 60 * 1000

/** One file the page loaded or shows. */
internal class PageFile(val url: String, val kind: String, val referer: String?) {
    var title by mutableStateOf<String?>(null)
    var size by mutableStateOf(0L)
    var height by mutableIntStateOf(0)
    var thumb by mutableStateOf<String?>(null)
    var variants by mutableStateOf<List<Hls.Variant>>(emptyList())
    var asked = false
    /** A plain link on the page: it keeps the file name in its address. */
    var linked = false
}

/** A pop-up or redirect waiting for an answer. */
internal data class PopupAsk(val site: String, val url: String)

internal class PageTab(val browser: CefBrowser, val incognito: Boolean) {
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var loading by mutableStateOf(false)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var poster by mutableStateOf<String?>(null)
    var adsBlocked by mutableIntStateOf(0)
    var ask by mutableStateOf<PopupAsk?>(null)
    val found = mutableStateListOf<PageFile>()
    val children = mutableSetOf<String>()
    /** The host typed without a scheme and tried over https first; http is the fallback. */
    var httpsTry: String? = null
    /** No page yet: the start page shows instead. */
    val home get() = url.isBlank() || url == "about:blank"
}

internal enum class BrowserScreen { PAGE, SETTINGS, HISTORY, BOOKMARKS }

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
 * A browser inside the app, like the phone's: tabs, a start page, history, bookmarks, ad
 * blocking, pop-up rules, and the files each page loads listed at the bottom with pictures,
 * sizes and stream qualities. Built on the same embedded Chromium the file-host check uses.
 */
@Composable
fun DesktopBrowserPanel(queue: (CaptureRequest, Boolean) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ChromiumRuntime.start() } }
    BrowserSession.sink = queue
    Box(modifier.background(AppTheme.Palette.surface)) {
        val failed = ChromiumRuntime.ready && !BrowserSession.start()
        if (!ChromiumRuntime.ready || failed) {
            Text(
                if (failed) "The browser component could not be created."
                else ChromiumRuntime.error
                    ?: if (ChromiumRuntime.downloaded >= 0f) "Getting the browser component… ${ChromiumRuntime.downloaded.toInt()}%"
                    else "Starting the browser…",
                color = AppTheme.Palette.muted,
                fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center)
            )
        } else {
            BrowserBody()
        }
    }
}

/**
 * The browser's tabs live here rather than in the panel, so switching to the download list
 * and back keeps every open page, as a browser would.
 */
internal object BrowserSession {
    var sink: (CaptureRequest, Boolean) -> Unit = { _, _ -> }
    val store = DesktopBrowserStore()
    var prefs by mutableStateOf(store.load())
        private set
    private var client: dev.datlag.kcef.KCEFClient? = null
    val tabs = mutableStateListOf<PageTab>()
    var current by mutableIntStateOf(0)
    var showFiles by mutableStateOf(DesktopBrowserState.devStart != null)
    var screen by mutableStateOf(BrowserScreen.PAGE)
    /** A web page pasted into New download, waiting for the browser to open it. */
    var pasted by mutableStateOf<String?>(null)
    /** What is being typed in the address bar, for suggestions; null when not editing. */
    var typing by mutableStateOf<String?>(null)
    var finding by mutableStateOf(false)
    /** Bumped when history or bookmarks change, so the screens reread them. */
    var listsChanged by mutableIntStateOf(0)
    var notice by mutableStateOf<String?>(null)
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    private val router by lazy { CefMessageRouter.create(CefMessageRouter.CefMessageRouterConfig("dlmScan", "dlmScanCancel")) }
    /** Incognito tabs share one in-memory profile: nothing they store reaches the disk. */
    private val incognitoContext by lazy { CefRequestContext.createContext(object : CefRequestContextHandlerAdapter() {}) }

    // Read on Chromium's network thread, so plain thread-safe copies rather than Compose state.
    @Volatile private var blocked: Set<String> = Browsing.BUILT_IN_BLOCKED
    @Volatile private var adSites: Set<String> = store.sites(DesktopBrowserStore.AD_SITES)
    private val pageHosts = ConcurrentHashMap<Int, String>()
    private val hostsFile = JFile(AppPaths.home, "blocked-hosts.txt")

    val tab: PageTab? get() = tabs.getOrNull(current)

    // Handlers get the native browser, not the wrapper createBrowser returned, so match by id.
    fun tabOf(browser: CefBrowser?) = browser?.let { b -> tabs.firstOrNull { it.browser.identifier == b.identifier } }
    private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

    fun update(next: BrowserPrefs) {
        val zoomChanged = next.textZoom != prefs.textZoom
        prefs = next
        store.save(next)
        if (zoomChanged) tabs.forEach { applyZoom(it.browser) }
    }

    private fun applyZoom(browser: CefBrowser) {
        // Chromium's zoom is a power of 1.2: 0 is 100%, 1 is 120%.
        runCatching { browser.zoomLevel = ln(prefs.textZoom / 100.0) / ln(1.2) }
    }

    fun searchUrl() = store.searchUrl(prefs)

    fun newTab(url: String = "", incognito: Boolean = prefs.alwaysIncognito) {
        if (tabs.size >= MAX_TABS) return
        val client = client ?: return
        val browser = if (incognito) client.createBrowser(url.ifBlank { "about:blank" }, CefRendering.DEFAULT, false, incognitoContext)
        else client.createBrowser(url.ifBlank { "about:blank" }, CefRendering.DEFAULT, false)
        tabs.add(PageTab(browser, incognito).also { it.url = url })
        current = tabs.lastIndex
        screen = BrowserScreen.PAGE
        saveTabs()
    }

    fun closeTab(index: Int) {
        val gone = tabs.getOrNull(index) ?: return
        tabs.removeAt(index)
        pageHosts.remove(gone.browser.identifier)
        gone.browser.close(true)
        if (tabs.isEmpty()) newTab()
        current = current.coerceAtMost(tabs.lastIndex)
        saveTabs()
    }

    private fun saveTabs() {
        store.tabs = tabs.filter { !it.incognito && it.url.startsWith("http") }.map { it.url }
    }

    /** Opens what was typed: an address (https first, http if that fails) or a search. */
    fun go(text: String) {
        val t = tab ?: return
        if (text.isBlank()) return
        var url = Browsing.addressToUrl(text, searchUrl())
        val bare = !text.trim().startsWith("http", true) && url.startsWith("https://") && !url.startsWith(searchUrl())
        if (bare && !prefs.httpsFirst) url = "http://" + url.removePrefix("https://")
        t.httpsTry = if (bare && prefs.httpsFirst) pageHostOf(url) else null
        load(t, url)
    }

    fun load(t: PageTab, url: String) {
        screen = BrowserScreen.PAGE
        typing = null
        t.url = url
        t.browser.loadURL(url)
    }

    fun goHome(t: PageTab) {
        t.browser.loadURL("about:blank")
        t.url = ""
        t.found.clear()
    }

    fun clearBrowsingData() {
        runCatching { CefCookieManager.getGlobalManager().deleteCookies("", "") }
        store.clearHistory()
        listsChanged++
        notice = "Browsing data cleared"
    }

    fun setAdsAllowed(site: String, allowed: Boolean) {
        store.setSite(DesktopBrowserStore.AD_SITES, site, allowed)
        adSites = store.sites(DesktopBrowserStore.AD_SITES)
        tab?.browser?.reload()
    }

    fun adsAllowedHere(t: PageTab) = BrowserRules.site(pageHostOf(t.url)) in adSites

    // --- block lists ---------------------------------------------------------

    private fun loadHosts() {
        val extra = runCatching { Browsing.parseHosts(hostsFile.readText()) }.getOrDefault(emptySet())
        if (extra.isNotEmpty()) blocked = Browsing.BUILT_IN_BLOCKED + extra
    }

    fun updateBlockList(quiet: Boolean = false) {
        val urls = prefs.blocklistUrls.lines().map { it.trim() }.filter { it.startsWith("https://") }
        if (urls.isEmpty()) { if (!quiet) notice = "Add an https block list address first"; return }
        if (!quiet) notice = "Updating block lists…"
        scope.launch {
            val count = withContext(Dispatchers.IO) {
                runCatching {
                    val text = urls.joinToString("\n") { fetchAll(it) }
                    val hosts = Browsing.parseHosts(text)
                    // A truncated or wrong reply must not replace a good list.
                    check(hosts.size > 1_000)
                    hostsFile.writeText(text)
                    blocked = Browsing.BUILT_IN_BLOCKED + hosts
                    hosts.size
                }.getOrNull()
            }
            if (count != null) store.blocklistUpdatedAt = System.currentTimeMillis()
            listsChanged++
            if (!quiet) notice = if (count != null) "Blocking %,d more sites".format(count) else "Could not update the block lists"
        }
    }

    // --- pop-ups ---------------------------------------------------------------

    private fun decide(t: PageTab, url: String) {
        val site = BrowserRules.site(pageHostOf(t.url))
        when (BrowserRules.popup(prefs.popupPolicy, site, store.sites(DesktopBrowserStore.POPUP_ALLOW), store.sites(DesktopBrowserStore.POPUP_BLOCK))) {
            PopupDecision.OPEN -> newTab(url, t.incognito)
            PopupDecision.BLOCK -> { t.adsBlocked++; store.logBlocked(Blocked(site, url, "pop-up")) }
            PopupDecision.ASK -> t.ask = PopupAsk(site, url)
        }
    }

    fun answer(t: PageTab, open: Boolean, always: Boolean) {
        val ask = t.ask ?: return
        t.ask = null
        if (always) {
            store.setSite(if (open) DesktopBrowserStore.POPUP_ALLOW else DesktopBrowserStore.POPUP_BLOCK, ask.site, true)
            store.setSite(if (open) DesktopBrowserStore.POPUP_BLOCK else DesktopBrowserStore.POPUP_ALLOW, ask.site, false)
        }
        if (open) newTab(ask.url, t.incognito) else store.logBlocked(Blocked(ask.site, ask.url, "pop-up"))
    }

    // --- found files -----------------------------------------------------------

    private fun add(tab: PageTab, file: PageFile) {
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

    fun scan(t: PageTab) {
        if (!t.home) t.browser.executeJavaScript(SCAN_SCRIPT, t.browser.url, 0)
    }

    private fun handleScan(tab: PageTab, json: String) {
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
                it.linked = item["k"]?.jsonPrimitive?.content == "link"
                it.thumb = thumb
                it.height = runCatching { item["h"]?.jsonPrimitive?.int ?: 0 }.getOrDefault(0)
            })
        }
        measure(tab)
    }

    fun queue(tab: PageTab, file: PageFile, height: Int?, audioOnly: Boolean = false, review: Boolean = false) {
        scope.launch {
            // Incognito cookies live in memory only, out of reach of the cookie reader.
            val cookies = if (tab.incognito) "" else cookiesFor(file.url)
            val name = Browsing.foundName(file.kind, file.url, file.title, tab.title, file.linked)
            sink(
                CaptureRequest(
                    url = file.url,
                    referer = (file.referer ?: tab.url).takeIf { it.startsWith("http") },
                    fileName = name,
                    cookies = cookies,
                    review = review,
                    audioOnly = audioOnly,
                    height = height
                ),
                !review
            )
            notice = if (review) "Opening the download window…" else "Added to downloads"
        }
    }

    /** Creates the client and its handlers once; false when Chromium cannot make one. */
    fun start(): Boolean {
        if (client != null) return true
        val client = KCEF.newClientOrNullBlocking() ?: return false
        this.client = client
        scope.launch(Dispatchers.IO) {
            loadHosts()
            if (prefs.adBlock && System.currentTimeMillis() - store.blocklistUpdatedAt > WEEK) {
                withContext(Dispatchers.Main) { updateBlockList(quiet = true) }
            }
        }
        Runtime.getRuntime().addShutdownHook(Thread { if (prefs.clearHistoryOnClose) store.clearHistory() })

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
                if (!frame.isMain) return
                pageHosts[browser.identifier] = pageHostOf(url)
                ui {
                    val t = tabOf(browser) ?: return@ui
                    t.url = if (url == "about:blank") "" else url
                    saveTabs()
                }
            }
            override fun onTitleChange(browser: CefBrowser, title: String?) {
                ui {
                    val t = tabOf(browser) ?: return@ui
                    t.title = title.orEmpty().takeIf { it != "about:blank" }.orEmpty()
                    if (!t.incognito && prefs.saveHistory && t.url.startsWith("http")) {
                        store.retitle(t.url, t.title)
                        listsChanged++
                    }
                }
            }
        })
        client.addLoadHandler(object : CefLoadHandlerAdapter() {
            override fun onLoadingStateChange(browser: CefBrowser, isLoading: Boolean, canGoBack: Boolean, canGoForward: Boolean) {
                ui { tabOf(browser)?.let { it.loading = isLoading; it.canBack = canGoBack; it.canForward = canGoForward } }
            }
            override fun onLoadStart(browser: CefBrowser, frame: CefFrame, transitionType: CefRequest.TransitionType) {
                if (frame.isMain) ui { tabOf(browser)?.let { it.found.clear(); it.children.clear(); it.poster = null; it.adsBlocked = 0; it.ask = null } }
            }
            override fun onLoadEnd(browser: CefBrowser, frame: CefFrame, httpStatusCode: Int) {
                if (!frame.isMain) return
                val url = frame.url.orEmpty()
                applyZoom(browser)
                if (!url.startsWith("http")) return
                browser.executeJavaScript(SCAN_SCRIPT, url, 0)
                ui {
                    val t = tabOf(browser) ?: return@ui
                    t.httpsTry = null
                    if (!t.incognito && prefs.saveHistory) {
                        store.visit(url, t.title)
                        listsChanged++
                    }
                }
                // Players often set their source a moment after the page loads.
                scope.launch {
                    kotlinx.coroutines.delay(3_000)
                    browser.executeJavaScript(SCAN_SCRIPT, browser.url, 0)
                }
            }
            override fun onLoadError(browser: CefBrowser, frame: CefFrame, errorCode: CefLoadHandler.ErrorCode, errorText: String?, failedUrl: String?) {
                if (!frame.isMain || errorCode == CefLoadHandler.ErrorCode.ERR_ABORTED) return
                ui {
                    val t = tabOf(browser) ?: return@ui
                    val failed = failedUrl.orEmpty()
                    // Typed without a scheme and the secure version is not there: fall back to http.
                    if (t.httpsTry != null && failed.startsWith("https://") && pageHostOf(failed) == t.httpsTry) {
                        t.httpsTry = null
                        load(t, "http://" + failed.removePrefix("https://"))
                    }
                }
            }
        })
        client.addLifeSpanHandler(object : CefLifeSpanHandlerAdapter() {
            // A pop-up becomes a tab, after the pop-up rules say yes; never a bare native window.
            override fun onBeforePopup(browser: CefBrowser, frame: CefFrame?, targetUrl: String?, targetFrameName: String?): Boolean {
                targetUrl?.takeIf { it.startsWith("http") }?.let { url -> ui { tabOf(browser)?.let { decide(it, url) } } }
                return true
            }
        })
        client.addRequestHandler(object : CefRequestHandlerAdapter() {
            override fun getResourceRequestHandler(
                browser: CefBrowser?, frame: CefFrame?, request: CefRequest, isNavigation: Boolean, isDownload: Boolean,
                requestInitiator: String?, disableDefaultHandling: BoolRef?
            ): CefResourceRequestHandler = sniffer

            /** Cookies from another site than the page's are neither sent nor kept. */
            private val thirdParty = object : CefCookieAccessFilterAdapter() {
                private fun same(browser: CefBrowser?, request: CefRequest): Boolean {
                    val page = browser?.let { pageHosts[it.identifier] } ?: return true
                    return BrowserRules.site(pageHostOf(request.url.orEmpty())) == BrowserRules.site(page)
                }
                override fun canSendCookie(browser: CefBrowser?, frame: CefFrame?, request: CefRequest, cookie: CefCookie?) = same(browser, request)
                override fun canSaveCookie(browser: CefBrowser?, frame: CefFrame?, request: CefRequest, response: CefResponse?, cookie: CefCookie?) = same(browser, request)
            }

            private val sniffer = object : CefResourceRequestHandlerAdapter() {
                override fun getCookieAccessFilter(browser: CefBrowser?, frame: CefFrame?, request: CefRequest): CefCookieAccessFilter? =
                    if (prefs.blockThirdPartyCookies) thirdParty else null

                // Ads and trackers: a request to a listed host from another site's page is refused.
                override fun onBeforeResourceLoad(browser: CefBrowser?, frame: CefFrame?, request: CefRequest): Boolean {
                    if (!prefs.adBlock || request.resourceType == CefRequest.ResourceType.RT_MAIN_FRAME) return false
                    val page = browser?.let { pageHosts[it.identifier] } ?: return false
                    val host = pageHostOf(request.url.orEmpty())
                    if (host == page || BrowserRules.site(page) in adSites || !Browsing.isBlocked(host, blocked)) return false
                    ui { tabOf(browser)?.let { it.adsBlocked++ } }
                    return true
                }

                override fun onResourceLoadComplete(
                    browser: CefBrowser?, frame: CefFrame?, request: CefRequest, response: CefResponse,
                    status: CefURLRequest.Status?, receivedContentLength: Long
                ) {
                    val url = request.url ?: return
                    if (!url.startsWith("http") || pageHostOf(url).endsWith("googlevideo.com")) return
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
                    add(tab, PageFile(url, "file", tab.url).also { it.title = name })
                    scope.launch {
                        sink(
                            CaptureRequest(url = url, referer = tab.url.takeIf { it.startsWith("http") }, fileName = name,
                                cookies = if (tab.incognito) "" else cookiesFor(url), review = true),
                            false
                        )
                    }
                }
            }
            override fun onDownloadUpdated(b: CefBrowser, item: CefDownloadItem, cb: CefDownloadItemCallback) = cb.cancel()
        })

        val restore = DesktopBrowserState.devStart?.let { listOf(it) } ?: store.tabs.takeLast(MAX_TABS)
        if (restore.isEmpty()) newTab() else restore.forEach { newTab(it, incognito = false) }
        return true
    }
}

internal fun pageHostOf(url: String): String =
    runCatching { URI.create(url.substringBefore('#').replace(" ", "%20")).host.orEmpty().lowercase() }.getOrDefault("")

@Composable
private fun BrowserBody() = with(BrowserSession) {
    val tab = tab ?: return@with
    val palette = AppTheme.Palette
    LaunchedEffect(pasted) {
        val url = pasted ?: return@LaunchedEffect
        pasted = null
        if (tabs.size < MAX_TABS) newTab(url) else BrowserSession.tab?.let { load(it, url) }
        showFiles = true
    }
    LaunchedEffect(notice) {
        if (notice != null) { kotlinx.coroutines.delay(2_500); notice = null }
    }

    Column(
        Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return@onPreviewKeyEvent false
            when (e.key) {
                Key.T -> { newTab(incognito = e.isShiftPressed || prefs.alwaysIncognito); true }
                Key.N -> if (e.isShiftPressed) { newTab(incognito = true); true } else false
                Key.W -> { closeTab(current); true }
                Key.F -> { finding = true; true }
                Key.D -> { if (tab.url.startsWith("http")) { store.toggleBookmark(tab.url, tab.title); listsChanged++ }; true }
                Key.H -> { screen = BrowserScreen.HISTORY; true }
                Key.R -> { tab.browser.reload(); true }
                else -> false
            }
        }
    ) {
        TabStrip()
        Toolbar(tab)
        if (tab.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = palette.accent, trackColor = palette.band)
        else Spacer(Modifier.height(2.dp))
        if (finding) FindBar(tab)
        tab.ask?.let { ask -> PopupBar(tab, ask) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val typed = typing
            // Chromium draws in a native window that covers anything Compose puts over it, so
            // the other screens take the page's place instead of floating on it.
            when {
                screen == BrowserScreen.SETTINGS -> BrowserSettingsScreen()
                screen == BrowserScreen.HISTORY -> PagesScreen(DesktopBrowserStore.HISTORY)
                screen == BrowserScreen.BOOKMARKS -> PagesScreen(DesktopBrowserStore.BOOKMARKS)
                typed != null && typed.isNotBlank() && typed != tab.url -> Suggestions(typed)
                tab.home -> StartPage(tab)
                else -> key(tab) { SwingPanel(factory = { tab.browser.uiComponent }, modifier = Modifier.fillMaxSize()) }
            }
        }
        AnimatedVisibility(showFiles && screen == BrowserScreen.PAGE && !tab.home, enter = expandVertically(), exit = shrinkVertically()) {
            FilesPanel(tab, onDownload = { file, height, audio, review -> queue(tab, file, height, audio, review) }, onClose = { showFiles = false })
        }
        FilesBar(tab, showFiles) { showFiles = !showFiles; if (showFiles) { scan(tab); measure(tab) } }
    }
}

@Composable
private fun TabStrip() = with(BrowserSession) {
    val palette = AppTheme.Palette
    var plus by remember { mutableStateOf(false) }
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
                    .clickable { current = index; screen = BrowserScreen.PAGE }
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (each.incognito) {
                    Icon(Lucide.EyeOff, contentDescription = "Incognito", tint = palette.muted, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    each.title.ifBlank { shownAddress(each.url).ifBlank { "New tab" } },
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (chosen) palette.onSurface else palette.muted,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (each.found.isNotEmpty()) Text(" ${each.found.size}", fontSize = 11.sp, color = palette.accent)
                IconButton(onClick = { closeTab(index) }, modifier = Modifier.size(24.dp)) {
                    Icon(Lucide.X, contentDescription = "Close tab", tint = palette.muted, modifier = Modifier.size(12.dp))
                }
            }
            Spacer(Modifier.width(2.dp))
        }
        IconButton(onClick = { newTab() }, modifier = Modifier.size(30.dp)) {
            Icon(Lucide.Plus, contentDescription = "New tab (Ctrl+T)", tint = palette.muted, modifier = Modifier.size(16.dp))
        }
        IconButton(onClick = { newTab(incognito = true) }, modifier = Modifier.size(30.dp)) {
            Icon(Lucide.EyeOff, contentDescription = "New incognito tab (Ctrl+Shift+N)", tint = palette.muted, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun Toolbar(tab: PageTab) = with(BrowserSession) {
    val palette = AppTheme.Palette
    var editing by remember(tab) { mutableStateOf(false) }
    var typed by remember(tab, tab.url) { mutableStateOf(TextFieldValue(shownAddress(tab.url))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(editing) {
        typed = if (editing) {
            kotlinx.coroutines.delay(60)
            TextFieldValue(tab.url, TextRange(0, tab.url.length))
        } else TextFieldValue(shownAddress(tab.url))
        typing = if (editing) tab.url else null
    }
    val bookmarked = remember(tab.url, listsChanged) { tab.url.startsWith("http") && store.isBookmarked(tab.url) }
    Row(
        Modifier.fillMaxWidth().background(palette.surface).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tool(Lucide.ArrowLeft, "Back", tab.canBack) { screen = BrowserScreen.PAGE; tab.browser.goBack() }
        tool(Lucide.ArrowRight, "Forward", tab.canForward) { screen = BrowserScreen.PAGE; tab.browser.goForward() }
        tool(if (tab.loading) Lucide.X else Lucide.RotateCw, if (tab.loading) "Stop" else "Reload") {
            if (tab.loading) tab.browser.stopLoad() else tab.browser.reload()
        }
        tool(Lucide.House, "Start page") { screen = BrowserScreen.PAGE; goHome(tab) }
        Spacer(Modifier.width(6.dp))
        Row(
            Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(18.dp)).background(palette.band).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val secure = tab.url.startsWith("https://")
            Icon(
                if (tab.incognito) Lucide.EyeOff else if (!tab.url.startsWith("http")) Lucide.Search else if (secure) Lucide.Lock else Lucide.LockOpen,
                contentDescription = if (secure) "Connection encrypted" else "Connection not encrypted",
                tint = if (tab.url.startsWith("http://")) palette.error else palette.muted,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (typed.text.isEmpty() && !editing) {
                    Text("Search ${prefs.searchEngine} or type an address", fontSize = 13.sp, color = palette.faint)
                }
                BasicTextField(
                    value = typed,
                    onValueChange = { typed = it; typing = it.text },
                    singleLine = true,
                    textStyle = TextStyle(color = palette.onSurface, fontSize = 13.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { editing = it.isFocused }
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.Enter, Key.NumPadEnter -> { go(typed.text); editing = false; tab.browser.uiComponent.requestFocus(); true }
                                Key.Escape -> { editing = false; typing = null; tab.browser.uiComponent.requestFocus(); true }
                                else -> false
                            }
                        }
                )
            }
            if (tab.url.startsWith("http")) {
                IconButton(onClick = { store.toggleBookmark(tab.url, tab.title); listsChanged++ }, modifier = Modifier.size(28.dp)) {
                    Icon(Lucide.Star, contentDescription = if (bookmarked) "Remove bookmark" else "Bookmark this page (Ctrl+D)",
                        tint = if (bookmarked) palette.accent else palette.muted, modifier = Modifier.size(15.dp))
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        if (prefs.adBlock && tab.url.startsWith("http")) {
            val allowed = adsAllowedHere(tab)
            Row(
                Modifier.clip(RoundedCornerShape(50)).clickable { setAdsAllowed(BrowserRules.site(pageHostOf(tab.url)), !allowed) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (allowed) Lucide.ShieldOff else Lucide.Shield,
                    contentDescription = if (allowed) "Ads allowed on this site; click to block" else "Ads blocked; click to allow on this site",
                    tint = if (allowed) palette.muted else palette.accent, modifier = Modifier.size(16.dp))
                if (!allowed && tab.adsBlocked > 0) Text(" ${tab.adsBlocked}", fontSize = 11.sp, color = palette.accent)
            }
        }
        tool(Lucide.Search, "Find in page (Ctrl+F)") { finding = !finding }
        tool(Lucide.Bookmark, "Bookmarks") { screen = if (screen == BrowserScreen.BOOKMARKS) BrowserScreen.PAGE else BrowserScreen.BOOKMARKS }
        tool(Lucide.History, "History (Ctrl+H)") { screen = if (screen == BrowserScreen.HISTORY) BrowserScreen.PAGE else BrowserScreen.HISTORY }
        tool(Lucide.Settings, "Browser settings") { screen = if (screen == BrowserScreen.SETTINGS) BrowserScreen.PAGE else BrowserScreen.SETTINGS }
    }
}

@Composable
private fun tool(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) {
    val palette = AppTheme.Palette
    IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(34.dp)) {
        Icon(icon, contentDescription = label, tint = if (enabled) palette.onSurface else palette.faint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun FindBar(tab: PageTab) = with(BrowserSession) {
    val palette = AppTheme.Palette
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun close() { tab.browser.stopFinding(true); finding = false }
    Row(Modifier.fillMaxWidth().background(palette.raised).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Lucide.Search, contentDescription = null, tint = palette.muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = text,
            onValueChange = { text = it; if (it.isBlank()) tab.browser.stopFinding(true) else tab.browser.find(it, true, false, false) },
            singleLine = true,
            textStyle = TextStyle(color = palette.onSurface, fontSize = 13.sp),
            cursorBrush = SolidColor(palette.accent),
            modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Enter, Key.NumPadEnter -> { if (text.isNotBlank()) tab.browser.find(text, !e.isShiftPressed, false, true); true }
                    Key.Escape -> { close(); true }
                    else -> false
                }
            }
        )
        Text("Enter: next · Shift+Enter: previous", fontSize = 11.sp, color = palette.faint)
        IconButton(onClick = ::close, modifier = Modifier.size(28.dp)) {
            Icon(Lucide.X, contentDescription = "Close find", tint = palette.muted, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun PopupBar(tab: PageTab, ask: PopupAsk) = with(BrowserSession) {
    val palette = AppTheme.Palette
    Row(Modifier.fillMaxWidth().background(palette.accentContainer).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${ask.site} wants to open a pop-up: ${shownAddress(ask.url)}", fontSize = 12.sp, color = palette.onAccentContainer,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        listOf("Open" to { answer(tab, true, false) }, "Always allow" to { answer(tab, true, true) },
            "Block" to { answer(tab, false, false) }, "Always block" to { answer(tab, false, true) }).forEach { (label, act) ->
            Text(label, fontSize = 12.sp, color = palette.onAccentContainer,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = act).padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

/** The strip under the page: how many files the page has and the sharpest one. */
@Composable
private fun FilesBar(tab: PageTab, open: Boolean, toggle: () -> Unit) {
    val palette = AppTheme.Palette
    val best = tab.found.maxOfOrNull { it.height } ?: 0
    val notice = BrowserSession.notice
    val videoPage = VideoSites.isVideoPage(tab.url)
    val lit = tab.found.isNotEmpty() || videoPage
    Row(
        Modifier.fillMaxWidth().background(palette.surface).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = toggle,
            shape = RoundedCornerShape(50),
            color = if (!lit) palette.band else palette.accentContainer,
            contentColor = if (!lit) palette.muted else palette.onAccentContainer
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        open -> "Hide files"
                        tab.found.isEmpty() && videoPage -> "Download this video"
                        else -> "Files · ${tab.found.size}" + if (best > 0) " · up to ${best}p" else ""
                    },
                    fontSize = 13.sp
                )
            }
        }
        if (notice != null) {
            Spacer(Modifier.width(12.dp))
            Text(notice, fontSize = 12.sp, color = palette.muted)
        }
    }
}

internal fun kindIcon(kind: String): ImageVector = when (kind) {
    "stream" -> Lucide.Tv
    "video" -> Lucide.Film
    "audio" -> Lucide.Music
    "image" -> Lucide.Image
    else -> Lucide.File
}

internal fun shownAddress(url: String) =
    url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

private fun nameOf(url: String) = url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { url }

@Composable
private fun FilesPanel(tab: PageTab, onDownload: (PageFile, Int?, Boolean, Boolean) -> Unit, onClose: () -> Unit) {
    val palette = AppTheme.Palette
    val prefs = BrowserSession.prefs
    var filter by remember { mutableStateOf("all") }
    var showSmall by remember(tab) { mutableStateOf(false) }
    val order = listOf("stream", "video", "audio", "file", "image")
    val small = tab.found.count { BrowserRules.isSmall(it.kind, it.size) }
    val rows = tab.found.filter { filter == "all" || it.kind == filter }
        .filter { showSmall || !prefs.hideSmallFiles || !BrowserRules.isSmall(it.kind, it.size) }
        // Biggest first; the sharper one wins when the size is the same or unknown.
        .sortedWith(compareByDescending<PageFile> { it.size }.thenByDescending { it.height })
    // Social posts play video in ways the scan can miss; the app reads the page itself.
    val hasVideo = tab.found.any { it.kind == "video" || it.kind == "stream" } || VideoSites.isVideoPage(tab.url)
    Column(Modifier.fillMaxWidth().height(340.dp).background(palette.raised).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Files on this page", fontSize = 15.sp, color = palette.onSurface, modifier = Modifier.weight(1f))
            (listOf("all") + order.filter { k -> tab.found.any { it.kind == k } }).forEach { kind ->
                val count = if (kind == "all") tab.found.size else tab.found.count { it.kind == kind }
                Chip("${kind.replaceFirstChar { it.uppercase() }} $count", filter == kind) { filter = kind }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(Lucide.X, contentDescription = "Hide files", tint = palette.muted, modifier = Modifier.size(16.dp))
            }
        }
        if (prefs.hideSmallFiles && small > 0) {
            Text(
                if (showSmall) "Hide $small small files" else "$small small files hidden · show",
                fontSize = 11.sp, color = palette.muted,
                modifier = Modifier.padding(top = 4.dp).clickable { showSmall = !showSmall }
            )
        }
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Only a video site's page can be read for qualities; any other page would be saved as HTML.
            if (VideoSites.isVideoPage(tab.url) && filter == "all") {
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
            if (rows.isEmpty() && !hasVideo) item(key = "empty") {
                Text("Nothing here yet. Play the video, then look again.", color = palette.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
            }
            items(rows, key = { it.url }) { file ->
                val parts = listOfNotNull(
                    if (file.kind == "stream") "Stream" else file.kind.replaceFirstChar { it.uppercase() },
                    file.size.takeIf { it > 0 }?.let { formatBytes(it) },
                    file.height.takeIf { it > 0 }?.let { "${it}p" },
                    file.variants.size.takeIf { it > 1 }?.let { "$it qualities" },
                    pageHostOf(file.url).removePrefix("www.").ifBlank { null }
                )
                FileRow(
                    file = file.also { if (it.kind == "stream" && it.thumb == null) it.thumb = tab.poster },
                    title = Browsing.foundName(file.kind, file.url, file.title, tab.title, file.linked) ?: file.title.takeIf { !file.linked } ?: nameOf(file.url),
                    detail = parts.joinToString(" · "),
                    highlight = false,
                    onDownload = { height, audio -> onDownload(file, height, audio, false) }
                )
            }
        }
    }
}

@Composable
internal fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = AppTheme.Palette
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) palette.accent else palette.band,
        contentColor = if (selected) palette.onAccent else palette.muted,
        modifier = Modifier.padding(start = 6.dp)
    ) { Text(label, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) }
}

/** The height the stream-quality setting asks for: null is the best there is. */
private fun preferredHeight(file: PageFile): Int? {
    val cap = BrowserSession.prefs.streamQuality.toIntOrNull() ?: return null
    return file.variants.map { it.height }.filter { it in 1..cap }.maxOrNull() ?: cap
}

@Composable
private fun FileRow(file: PageFile, title: String, detail: String, highlight: Boolean, onDownload: (Int?, Boolean) -> Unit) {
    val palette = AppTheme.Palette
    var menu by remember { mutableStateOf(false) }
    val picture = rememberRemoteImage(file.thumb)
    val choices = file.variants.size > 1 && !highlight
    val ask = choices && BrowserSession.prefs.streamQuality == "ask"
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
            Row(Modifier.clip(RoundedCornerShape(50)).background(palette.accent), verticalAlignment = Alignment.CenterVertically) {
                Text("Download", fontSize = 12.sp, color = palette.onAccent,
                    modifier = Modifier.clickable { if (ask) menu = true else onDownload(if (choices) preferredHeight(file) else null, false) }
                        .padding(horizontal = 14.dp, vertical = 6.dp))
                if (choices) {
                    Icon(Lucide.ChevronDown, contentDescription = "Choose quality", tint = palette.onAccent,
                        modifier = Modifier.clickable { menu = true }.padding(end = 10.dp, top = 6.dp, bottom = 6.dp).size(14.dp))
                }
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

private fun open(url: String, method: String, referer: String?, timeout: Int = 8_000): HttpURLConnection =
    (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = timeout
        readTimeout = timeout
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

/** A whole block list, which runs to a few megabytes. */
private fun fetchAll(url: String): String {
    val connection = open(url, "GET", null, 30_000)
    try {
        check(connection.responseCode == 200)
        return connection.inputStream.use { String(it.readNBytes(64 * 1024 * 1024), Charsets.UTF_8) }
    } finally {
        connection.disconnect()
    }
}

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
