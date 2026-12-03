package com.downloadhub.app.ui.browser

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.downloadhub.app.DownloadHubApplication
import com.downloadhub.app.data.model.AppTheme
import com.downloadhub.app.data.model.ThemeMode
import com.downloadhub.app.ui.theme.DownloadHubTheme
import com.downloadhub.core.BrowserRules
import com.downloadhub.core.Browsing
import com.downloadhub.core.PopupDecision
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_TABS = 50

/** Pages kept loaded; older tabs sleep and reload when opened again. */
private const val MAX_AWAKE = 8
private const val MAX_FOUND = 100

internal class FoundFile(val url: String, val kind: String, val name: String? = null, val mime: String? = null) {
    var size by mutableStateOf(0L)
    var asked = false
}

internal class Tab {
    var web: WebView? = null
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var progress by mutableIntStateOf(100)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var desktop by mutableStateOf(false)
    val found = mutableStateListOf<FoundFile>()
    var blockedCount by mutableIntStateOf(0)
    var usedAt = 0L

    /** The http address being tried as https, to fall back to once if that fails. */
    var upgradedFrom: String? = null
    @Volatile var pageHost: String = ""

    /** The address that failed to load, so an error page is not written into history. */
    var failedUrl: String? = null
}

/** A pop-up, redirect or app link waiting for the user's answer. */
internal class Ask(val kind: String, val site: String, val url: String)

internal class LinkTarget(val link: String?, val image: String?)

/**
 * A browser for finding things to download.
 *
 * [IncognitoBrowserActivity] is the same screen in its own process with its own WebView data
 * directory, so it shares no cookies or storage with the app, and writes none of its settings
 * or lists.
 */
open class BrowserActivity : ComponentActivity() {
    internal open val incognito = false

    internal val tabs = mutableStateListOf<Tab>()
    internal var current by mutableIntStateOf(0)
    internal lateinit var store: BrowserStore
    internal var prefs by mutableStateOf(BrowserPrefs())
    internal var ask by mutableStateOf<Ask?>(null)
    internal var linkMenu by mutableStateOf<LinkTarget?>(null)

    /** A file the page itself tried to download, waiting for a yes. */
    internal var offered by mutableStateOf<FoundFile?>(null)
    internal var fullScreen by mutableStateOf<View?>(null)
    internal var findText by mutableStateOf("")

    /** Addresses of tabs closed this session, newest last. */
    internal val closed = mutableStateListOf<String>()

    /** Whether the app's own theme is dark; pages are only darkened then. */
    internal var darkTheme = false
        set(value) {
            field = value
            tabs.forEach { t -> t.web?.let { applySettings(it, t) } }
        }
    private var fullScreenDone: WebChromeClient.CustomViewCallback? = null

    @Volatile private var adBlock = true
    @Volatile private var adSites: Set<String> = emptySet()
    @Volatile private var blocked: Set<String> = Browsing.BUILT_IN_BLOCKED

    /** Choices made in the incognito window live only here. */
    private val sessionAllow = mutableSetOf<String>()
    private val sessionBlock = mutableSetOf<String>()

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        fileCallback = null
    }

    private val hostsFile get() = File(filesDir, "blocked-hosts.txt")

    internal val tab: Tab? get() = tabs.getOrNull(current)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = BrowserStore(this, readOnly = incognito)
        if (incognito) {
            // No screenshots and a blank card in recents.
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            wipeWebData()
        }
        reloadPrefs()
        lifecycleScope.launch(Dispatchers.IO) { loadHosts() }
        if (!incognito) store.tabs.takeLast(MAX_TABS).forEach { tabs.add(Tab().apply { url = it }) }
        current = tabs.lastIndex.coerceAtLeast(0)
        if (tabs.isEmpty()) newTab(null) else select(current)

        setContent {
            if (incognito) {
                DownloadHubTheme(ThemeMode.DARK) { BrowserScreen(this) }
            } else {
                val settings = (application as DownloadHubApplication).container.settings
                val mode by settings.themeMode.collectAsStateWithLifecycle(ThemeMode.SYSTEM)
                val theme by settings.appTheme.collectAsStateWithLifecycle(AppTheme.SIGNAL)
                DownloadHubTheme(mode, theme) { BrowserScreen(this) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from Browser settings.
        reloadPrefs()
        tabs.forEach { t -> t.web?.let { applySettings(it, t) } }
    }

    override fun onStop() {
        super.onStop()
        store.tabs = tabs.map { it.url }.filter { it.startsWith("http") }
    }

    override fun onDestroy() {
        tabs.forEach(::sleep)
        if (isFinishing) {
            if (incognito) wipeWebData() else if (prefs.clearHistoryOnClose) store.clearHistory()
        }
        super.onDestroy()
    }

    private fun reloadPrefs() {
        prefs = store.load()
        adBlock = prefs.adBlock
        adSites = store.sites(BrowserStore.AD_SITES)
    }

    internal fun update(next: BrowserPrefs) {
        prefs = next
        adBlock = next.adBlock
        store.save(next)
        tabs.forEach { t -> t.web?.let { applySettings(it, t) } }
    }

    internal fun wipeWebData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }

    // --- block lists ----------------------------------------------------------

    private fun loadHosts() {
        val extra = runCatching { Browsing.parseHosts(hostsFile.readText()) }.getOrDefault(emptySet())
        if (extra.isNotEmpty()) blocked = Browsing.BUILT_IN_BLOCKED + extra
    }

    internal fun updateBlockList(done: () -> Unit = {}) {
        val urls = prefs.blocklistUrls.lines().map { it.trim() }.filter { it.startsWith("https://") }
        if (urls.isEmpty()) return toast("Add an https block list address first")
        toast("Updating block lists...")
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                runCatching {
                    val text = urls.joinToString("\n") { fetch(it) }
                    val hosts = Browsing.parseHosts(text)
                    // A truncated or wrong reply must not replace a good list.
                    check(hosts.size > 1_000)
                    hostsFile.writeText(text)
                    blocked = Browsing.BUILT_IN_BLOCKED + hosts
                    hosts.size
                }.getOrNull()
            }
            if (count != null) store.blocklistUpdatedAt = System.currentTimeMillis()
            toast(if (count != null) "Blocking $count more sites" else "Could not update the block lists")
            done()
        }
    }

    private fun fetch(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        try {
            check(connection.responseCode == 200)
            return connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }

    // --- tabs -----------------------------------------------------------------

    internal fun newTab(url: String?, background: Boolean = false): Tab? {
        if (tabs.size >= MAX_TABS) {
            toast("You have $MAX_TABS tabs open. Close some to open more.")
            return null
        }
        val added = Tab().apply { desktop = prefs.desktopSite; usedAt = System.currentTimeMillis() }
        tabs.add(added)
        wake(added)
        if (!background) current = tabs.lastIndex
        if (url != null) load(added, url)
        return added
    }

    internal fun select(index: Int) {
        val chosen = tabs.getOrNull(index) ?: return
        current = index
        chosen.usedAt = System.currentTimeMillis()
        if (chosen.web == null) {
            val url = chosen.url
            wake(chosen)
            if (url.isNotEmpty()) load(chosen, url)
        }
    }

    internal fun closeTab(index: Int) {
        val gone = tabs.getOrNull(index) ?: return
        if (gone.url.startsWith("http")) closed.add(gone.url)
        sleep(gone)
        tabs.removeAt(index)
        if (current >= index && current > 0) current--
        if (tabs.isEmpty()) newTab(null) else select(current.coerceAtMost(tabs.lastIndex))
    }

    internal fun closeAll() {
        closed.addAll(tabs.map { it.url }.filter { it.startsWith("http") })
        tabs.forEach(::sleep)
        tabs.clear()
        current = 0
        newTab(null)
    }

    private fun sleep(tab: Tab) {
        tab.web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        tab.web = null
        tab.found.clear()
        tab.progress = 100
        tab.canBack = false
        tab.canForward = false
    }

    internal fun reopenClosed() {
        val url = closed.removeLastOrNull() ?: return
        newTab(url)
    }

    internal fun load(tab: Tab, address: String) {
        tab.upgradedFrom = null
        var url = address
        if (prefs.httpsFirst && url.startsWith("http://")) {
            tab.upgradedFrom = url
            url = "https" + url.substring(4)
        }
        tab.url = url
        tab.web?.loadUrl(url)
    }

    internal fun go(text: String) {
        val t = tab ?: return
        if (text.isBlank()) return
        load(t, Browsing.addressToUrl(text, store.searchUrl(prefs)))
        t.web?.requestFocus()
    }

    private fun applySettings(web: WebView, tab: Tab) {
        web.settings.textZoom = prefs.textZoom
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, !prefs.blockThirdPartyCookies)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            web.settings.isAlgorithmicDarkeningAllowed = prefs.darkPages && darkTheme
        }
        web.settings.userAgentString = if (tab.desktop) {
            WebSettings.getDefaultUserAgent(this)
                .replace(Regex("""\([^)]*Android[^)]*\)"""), "(X11; Linux x86_64)").replace(" Mobile", "")
        } else {
            null
        }
    }

    internal fun setDesktop(tab: Tab, on: Boolean) {
        tab.desktop = on
        tab.web?.let { applySettings(it, tab); it.reload() }
    }

    // --- pop-ups, redirects, app links ----------------------------------------

    private fun decide(kind: String, site: String, url: String, tab: Tab) {
        val allowed = store.sites(BrowserStore.POPUP_ALLOW) + sessionAllow
        val denied = store.sites(BrowserStore.POPUP_BLOCK) + sessionBlock
        // Another app is only ever opened after a question.
        val decision = BrowserRules.popup(prefs.popupPolicy, site, allowed, denied)
            .let { if (kind == "app" && it == PopupDecision.OPEN) PopupDecision.ASK else it }
        val request = Ask(kind, site, url)
        when (decision) {
            PopupDecision.OPEN -> open(request)
            PopupDecision.BLOCK -> {
                tab.blockedCount++
                store.logBlocked(Blocked(site, url, kind))
            }
            PopupDecision.ASK -> ask = request
        }
    }

    internal fun open(request: Ask) {
        when (request.kind) {
            "app" -> openApp(request.url)
            "redirect" -> tab?.let { load(it, request.url) }
            else -> newTab(request.url)
        }
    }

    internal fun alwaysAllow(site: String) {
        sessionAllow.add(site)
        store.setSite(BrowserStore.POPUP_ALLOW, site, true)
        store.setSite(BrowserStore.POPUP_BLOCK, site, false)
    }

    internal fun block(request: Ask) {
        tab?.let { it.blockedCount++ }
        store.logBlocked(Blocked(request.site, request.url, request.kind))
    }

    internal fun alwaysBlock(site: String) {
        sessionBlock.add(site)
        store.setSite(BrowserStore.POPUP_BLOCK, site, true)
        store.setSite(BrowserStore.POPUP_ALLOW, site, false)
    }

    private fun openApp(url: String) {
        val intent = runCatching {
            if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            else Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }.getOrNull() ?: return toast("No app can open this link")
        // A page does not get to name a screen inside an app.
        intent.addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.component = null
        intent.selector = null
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast("No app can open this link")
        } catch (_: SecurityException) {
            toast("No app can open this link")
        }
    }

    internal fun adsAllowedOn(site: String) = site in adSites

    internal fun setAdsAllowed(site: String, allowed: Boolean) {
        adSites = if (allowed) adSites + site else adSites - site
        store.setSite(BrowserStore.AD_SITES, site, allowed)
        tab?.web?.reload()
    }

    internal fun clearSite(tab: Tab) {
        val uri = Uri.parse(tab.url)
        val origin = "${uri.scheme}://${uri.authority}"
        val cookies = CookieManager.getInstance()
        val host = uri.host.orEmpty()
        cookies.getCookie(tab.url)?.split(';')?.forEach {
            val name = it.substringBefore('=').trim()
            cookies.setCookie(tab.url, "$name=; Max-Age=0; Path=/")
            cookies.setCookie(tab.url, "$name=; Max-Age=0; Path=/; Domain=.${BrowserRules.site(host)}")
        }
        cookies.flush()
        WebStorage.getInstance().deleteOrigin(origin)
        tab.web?.reload()
        toast("Cleared this site's data")
    }

    // --- found files and downloads --------------------------------------------

    private fun add(tab: Tab, file: FoundFile) {
        if (tab.found.size < MAX_FOUND && tab.found.none { it.url == file.url }) tab.found.add(file)
    }

    /** Asks the server how big each found file is, once, so small ones can be hidden. */
    internal fun measure(tab: Tab) {
        val agent = tab.web?.settings?.userAgentString ?: return
        tab.found.filter { !it.asked && it.kind != "stream" && it.url.startsWith("http") }.forEach { file ->
            file.asked = true
            val cookie = CookieManager.getInstance().getCookie(file.url)
            val referer = tab.url
            lifecycleScope.launch {
                file.size = withContext(Dispatchers.IO) {
                    runCatching {
                        val connection = URL(file.url).openConnection() as HttpURLConnection
                        connection.requestMethod = "HEAD"
                        connection.connectTimeout = 8_000
                        connection.readTimeout = 8_000
                        connection.setRequestProperty("User-Agent", agent)
                        connection.setRequestProperty("Referer", referer)
                        cookie?.let { connection.setRequestProperty("Cookie", it) }
                        try {
                            if (connection.responseCode in 200..299) connection.contentLengthLong else 0L
                        } finally {
                            connection.disconnect()
                        }
                    }.getOrDefault(0L).coerceAtLeast(0L)
                }
            }
        }
    }

    internal fun download(files: List<FoundFile>, quality: String?) {
        val t = tab ?: return
        BrowserAddReceiver.send(
            this,
            files.map {
                BrowserDownload(
                    url = it.url,
                    kind = it.kind,
                    name = it.name ?: t.title.takeIf { _ -> it.kind == "stream" },
                    mime = it.mime,
                    cookies = CookieManager.getInstance().getCookie(it.url)
                )
            },
            referer = t.url.takeIf { it.startsWith("http") },
            agent = t.web?.settings?.userAgentString ?: WebSettings.getDefaultUserAgent(this),
            quality = quality
        )
    }

    internal fun copy(text: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("link", text))
        toast("Link copied")
    }

    internal fun share(text: String) {
        startActivity(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
        )
    }

    internal fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    internal fun leaveFullScreen() {
        val view = fullScreen ?: return
        fullScreen = null
        (view.parent as? ViewGroup)?.removeView(view)
        fullScreenDone?.onCustomViewHidden()
        fullScreenDone = null
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun wake(tab: Tab) {
        // Put the longest unused tab to sleep before making another page.
        tabs.filter { it.web != null && it !== tab && it !== this.tab }.sortedBy { it.usedAt }
            .dropLast((MAX_AWAKE - 2).coerceAtLeast(0)).forEach(::sleep)
        val web = WebView(this)
        tab.web = web
        web.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            if (incognito) {
                cacheMode = WebSettings.LOAD_NO_CACHE
                @Suppress("DEPRECATION")
                saveFormData = false
            }
        }
        applySettings(web, tab)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url.toString()
                val host = request.url.host.orEmpty()
                return when (request.url.scheme?.lowercase()) {
                    "http", "https" -> {
                        // A page sending you to another site by itself is treated like a pop-up.
                        val away = request.isForMainFrame && !request.hasGesture() && !request.isRedirect &&
                            tab.progress == 100 && tab.pageHost.isNotEmpty() &&
                            BrowserRules.site(host) != BrowserRules.site(tab.pageHost)
                        when {
                            away -> { decide("redirect", BrowserRules.site(tab.pageHost), target, tab); true }
                            prefs.httpsFirst && request.isForMainFrame && target.startsWith("http://") &&
                                tab.upgradedFrom != target -> { load(tab, target); true }
                            else -> false
                        }
                    }
                    "magnet" -> {
                        if (request.hasGesture()) linkMenu = LinkTarget(target, null)
                        true
                    }
                    "about", "data", "blob", "javascript", "file", "content" -> true
                    else -> {
                        if (request.hasGesture()) decide("app", BrowserRules.site(tab.pageHost), target, tab)
                        true
                    }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val host = request.url.host.orEmpty()
                val page = tab.pageHost
                if (adBlock && !request.isForMainFrame && host != page && BrowserRules.site(page) !in adSites &&
                    Browsing.isBlocked(host, blocked)
                ) {
                    return WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
                }
                val address = request.url.toString()
                Browsing.foundKind(address)?.let { kind -> view.post { add(tab, FoundFile(address, kind)) } }
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                tab.url = url
                tab.pageHost = Uri.parse(url).host.orEmpty()
                tab.found.clear()
                tab.failedUrl = null
                tab.blockedCount = 0
                tab.progress = 0
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                tab.url = url
                tab.canBack = view.canGoBack()
                tab.canForward = view.canGoForward()
            }

            override fun onPageFinished(view: WebView, url: String) {
                tab.title = view.title.orEmpty()
                tab.progress = 100
                tab.canBack = view.canGoBack()
                tab.canForward = view.canGoForward()
                if (prefs.saveHistory && url.startsWith("http") && url != tab.failedUrl) store.visit(url, tab.title)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) tab.failedUrl = request.url.toString()
                val plain = tab.upgradedFrom ?: return
                // Only an address we upgraded ourselves goes back to http. Certificate errors
                // do not come here and stay blocked.
                if (request.isForMainFrame && request.url.toString() == "https" + plain.substring(4)) {
                    view.loadUrl(plain)
                }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                tab.progress = newProgress
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                // The address is only known once the new window starts loading, so a
                // throwaway view catches it and the rules decide what happens to it.
                val catcher = WebView(this@BrowserActivity)
                catcher.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        val site = BrowserRules.site(tab.pageHost)
                        // A link the user tapped that wants a new tab simply gets one.
                        if (url.startsWith("http")) {
                            if (isUserGesture && BrowserRules.site(request.url.host.orEmpty()) == site) newTab(url)
                            else decide("window", site, url, tab)
                        }
                        v.post { v.destroy() }
                        return true
                    }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = catcher
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullScreen != null) return callback.onCustomViewHidden()
                fullScreen = view
                fullScreenDone = callback
                WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
            }

            override fun onHideCustomView() = leaveFullScreen()

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return runCatching { pickFile.launch(params.createIntent()) }.isSuccess.also {
                    if (!it) fileCallback = null
                }
            }
        }
        web.setFindListener { active, count, _ -> findText = if (count == 0) "0/0" else "${active + 1}/$count" }
        web.setOnLongClickListener {
            val hit = web.hitTestResult
            val extra = hit.extra
            when {
                extra == null -> false
                hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE -> { linkMenu = LinkTarget(extra, null); true }
                hit.type == WebView.HitTestResult.IMAGE_TYPE -> { linkMenu = LinkTarget(null, extra); true }
                hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val message = android.os.Handler(mainLooper).obtainMessage()
                    message.target = object : android.os.Handler(mainLooper) {
                        override fun handleMessage(msg: android.os.Message) {
                            linkMenu = LinkTarget(msg.data.getString("url"), extra)
                        }
                    }
                    web.requestFocusNodeHref(message)
                    true
                }
                else -> false
            }
        }
        web.setDownloadListener { address, _, disposition, mime, _ ->
            if (address.startsWith("http")) {
                val file = FoundFile(address, "file", URLUtil.guessFileName(address, disposition, mime), mime)
                add(tab, file)
                offered = file
            } else {
                toast("This page builds the file itself; it cannot be downloaded here")
            }
        }
    }

    companion object {
        fun open(context: Context) {
            if (BrowserStore(context).load().alwaysIncognito && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return openIncognito(context)
            }
            context.startActivity(Intent(context, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        fun openIncognito(context: Context) {
            context.startActivity(Intent(context, IncognitoBrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

class IncognitoBrowserActivity : BrowserActivity() {
    override val incognito = true
}
