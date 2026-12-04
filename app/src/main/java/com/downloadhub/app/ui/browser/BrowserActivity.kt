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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject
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
import com.downloadhub.core.Hls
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
private const val MAX_FOUND = 150

/** Collects media, pictures and file links from the page; returns JSON. */
private val SCAN_SCRIPT = """
(function(){
var out=[],seen={};
function abs(u){try{return new URL(u,location.href).href}catch(e){return ''}}
function add(u,k,n,t,h){u=abs(u);if(!/^https?:/.test(u)||seen[u])return;seen[u]=1;out.push({u:u,k:k,n:n||'',t:t?abs(t):'',h:h||0});}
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
if(/\.(zip|rar|7z|apk|xapk|iso|pdf|epub|mobi|cbz|exe|msi|dmg|deb|torrent|mp4|mkv|webm|mov|m4v|mp3|m4a|flac|wav|ogg|opus|tar|gz)$/.test(h))add(a.href,'link',(a.textContent||'').trim().slice(0,120),'',0)});
return JSON.stringify({poster:poster?abs(poster):'',items:out.slice(0,150)});
})()
""".trimIndent()

internal class FoundFile(
    val url: String,
    val kind: String,
    val name: String? = null,
    val mime: String? = null,
    /** The Referer the page sent when it fetched this, which its server may insist on. */
    val referer: String? = null
) {
    var size by mutableStateOf(0L)
    var asked = false

    /** A plain link on the page: it keeps the file name in its address. */
    var linked = false

    /** What the page calls it (title, link text, alt text). */
    var title by mutableStateOf<String?>(null)

    /** A picture for the row: the image itself, or the video's poster. */
    var thumb by mutableStateOf<String?>(null)
    var height by mutableIntStateOf(0)

    /** The qualities a stream offers, best first, once its playlist has been read. */
    var variants by mutableStateOf<List<Hls.Variant>>(emptyList())
    var seconds by mutableStateOf(0.0)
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

    /** The page's own picture (og:image), used as the poster for its streams. */
    var poster by mutableStateOf<String?>(null)

    /** Single-quality playlists already offered through their master playlist. */
    val children = mutableSetOf<String>()

    /** A small picture of the page for the tab switcher. */
    var shot by mutableStateOf<ImageBitmap?>(null)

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

    /** Set when opened on a pasted page, so the screen shows its files list. */
    internal var wantFiles by mutableStateOf(false)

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
    internal val previews = BrowserPreviews(this)
    internal val agent: String get() = tab?.web?.settings?.userAgentString ?: WebSettings.getDefaultUserAgent(this)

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
        if (savedInstanceState != null || !openPasted(intent)) {
            if (tabs.isEmpty()) newTab(null) else select(current)
        }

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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openPasted(intent)
    }

    private fun openPasted(intent: Intent): Boolean {
        val url = intent.getStringExtra(OPEN_URL) ?: return false
        intent.removeExtra(OPEN_URL)
        if (newTab(url) == null) tab?.let { load(it, url) }
        wantFiles = true
        return true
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
        if (!background) tab?.let(::snapshot)
        val added = Tab().apply { desktop = prefs.desktopSite; usedAt = System.currentTimeMillis() }
        tabs.add(added)
        wake(added)
        if (!background) current = tabs.lastIndex
        if (url != null) load(added, url)
        return added
    }

    internal fun select(index: Int) {
        val chosen = tabs.getOrNull(index) ?: return
        tab?.let(::snapshot)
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

    /** Draws the visible part of the page small, for the tab switcher. */
    internal fun snapshot(tab: Tab) {
        val web = tab.web ?: return
        if (web.width <= 0 || web.height <= 0 || tab.url.isEmpty()) return
        runCatching {
            val scale = 0.3f
            val height = minOf(web.height, (web.width * 1.4f).toInt())
            val bitmap = Bitmap.createBitmap((web.width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.RGB_565)
            val canvas = android.graphics.Canvas(bitmap)
            canvas.scale(scale, scale)
            canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
            web.draw(canvas)
            tab.shot = bitmap.asImageBitmap()
        }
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

    /** The start page is about:blank underneath, and shows as an empty address. */
    private fun blankless(url: String) = if (url == "about:blank") "" else url

    internal fun goHome(tab: Tab) {
        tab.title = ""
        tab.found.clear()
        tab.web?.loadUrl("about:blank")
        tab.url = ""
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
        if (file.url in tab.children) return
        if (tab.found.size < MAX_FOUND && tab.found.none { it.url == file.url }) tab.found.add(file)
    }

    /** Opens [url] the way the page would: its agent, its Referer and the site's cookies. */
    internal fun connect(url: String, method: String, agent: String, referer: String?): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", agent)
        referer?.takeIf { it.startsWith("http") }?.let { connection.setRequestProperty("Referer", it) }
        CookieManager.getInstance().getCookie(url)?.let { connection.setRequestProperty("Cookie", it) }
        return connection
    }

    /**
     * Finds out what each found file is, once: its size, or for a stream the qualities its
     * playlist offers. The single-quality playlists a master lists are then dropped, so the
     * list shows one row per video and its download takes the best quality.
     */
    internal fun measure(tab: Tab) {
        val agent = tab.web?.settings?.userAgentString ?: return
        tab.found.filter { !it.asked && it.url.startsWith("http") }.forEach { file ->
            file.asked = true
            val referer = file.referer ?: tab.url
            val playlist = file.kind == "stream" && file.url.substringBefore('?').endsWith(".m3u8", true)
            if (file.kind == "stream" && !playlist) return@forEach
            lifecycleScope.launch {
                if (playlist) {
                    val text = withContext(Dispatchers.IO) {
                        runCatching {
                            val connection = connect(file.url, "GET", agent, referer)
                            try {
                                if (connection.responseCode !in 200..299) null
                                // Playlists are small; a long reply is not one.
                                else connection.inputStream.use { input ->
                                    val buffer = ByteArray(512 * 1024)
                                    var filled = 0
                                    while (filled < buffer.size) {
                                        val read = input.read(buffer, filled, buffer.size - filled)
                                        if (read < 0) break
                                        filled += read
                                    }
                                    String(buffer, 0, filled, Charsets.UTF_8)
                                }
                            } finally {
                                connection.disconnect()
                            }
                        }.getOrNull()
                    } ?: return@launch
                    val variants = Hls.variants(text, file.url)
                    if (variants == null) {
                        file.seconds = Hls.duration(text)
                    } else {
                        file.variants = variants
                        file.height = variants.firstOrNull()?.height ?: 0
                        tab.children += variants.map { it.url }
                        tab.found.removeAll { it !== file && it.url in tab.children }
                    }
                    return@launch
                }
                file.size = withContext(Dispatchers.IO) {
                    runCatching {
                        val connection = connect(file.url, "HEAD", agent, referer)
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

    /**
     * Reads the page itself for what the network alone misses: video and audio sources and
     * their posters, the page's own og:video and og:image, pictures at full size, and links
     * to files. Run when the page finishes, again a little later, and when the list opens.
     */
    internal fun scan(tab: Tab) {
        val web = tab.web ?: return
        if (!tab.url.startsWith("http")) return
        web.evaluateJavascript(SCAN_SCRIPT) { result ->
            if (tab.web !== web) return@evaluateJavascript
            val json = runCatching { JSONObject(JSONArray("[$result]").getString(0)) }.getOrNull() ?: return@evaluateJavascript
            json.optString("poster").takeIf { it.startsWith("http") }?.let { tab.poster = it }
            val items = json.optJSONArray("items") ?: return@evaluateJavascript
            for (i in 0 until minOf(items.length(), 150)) {
                val item = items.optJSONObject(i) ?: continue
                val url = item.optString("u").takeIf { it.startsWith("http") && it.length < 4096 } ?: continue
                val kind = when (val k = item.optString("k")) {
                    "link" -> Browsing.foundKind(url) ?: "file"
                    "video", "audio", "image" -> k
                    else -> continue
                }
                val thumb = item.optString("t").takeIf { it.startsWith("http") }
                val known = tab.found.firstOrNull { it.url == url }
                if (known != null) {
                    if (known.thumb == null) known.thumb = thumb
                    continue
                }
                add(tab, FoundFile(url, kind, referer = tab.url).also {
                    it.title = item.optString("n").trim().takeIf { n -> n.isNotEmpty() }?.take(120)
                    it.linked = item.optString("k") == "link"
                    it.thumb = thumb
                    it.height = item.optInt("h")
                })
            }
            measure(tab)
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
                    name = it.name ?: Browsing.foundName(it.kind, it.url, it.title, t.title, it.linked),
                    mime = it.mime,
                    cookies = CookieManager.getInstance().getCookie(it.url),
                    referer = it.referer?.takeIf { r -> r.startsWith("http") } ?: t.url.takeIf { u -> u.startsWith("http") }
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
                val headers = request.requestHeaders.orEmpty()
                fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
                // Pictures come from reading the page, where their size is known; the network
                // would offer every icon. A media element asks for a range of bytes, which
                // finds videos whose address has no extension.
                val kind = Browsing.foundKind(address)?.takeIf { it != "image" }
                    ?: if (!request.isForMainFrame && header("Range")?.startsWith("bytes=0-") == true &&
                        address.startsWith("http") && !host.endsWith("googlevideo.com") &&
                        header("Accept")?.startsWith("image") != true
                    ) "video" else null
                if (kind != null) {
                    val referer = header("Referer")
                    view.post { add(tab, FoundFile(address, kind, referer = referer)) }
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                tab.url = blankless(url)
                tab.pageHost = Uri.parse(url).host.orEmpty()
                tab.found.clear()
                tab.children.clear()
                tab.poster = null
                tab.failedUrl = null
                tab.blockedCount = 0
                tab.progress = 0
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                tab.url = blankless(url)
                tab.canBack = view.canGoBack()
                tab.canForward = view.canGoForward()
            }

            override fun onPageFinished(view: WebView, url: String) {
                tab.title = view.title.orEmpty()
                tab.progress = 100
                tab.canBack = view.canGoBack()
                tab.canForward = view.canGoForward()
                if (prefs.saveHistory && url.startsWith("http") && url != tab.failedUrl) store.visit(url, tab.title)
                scan(tab)
                // Players often set their source a moment after the page loads.
                view.postDelayed({ if (tab.web === view) scan(tab) }, 3_000)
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
                val file = FoundFile(address, "file", URLUtil.guessFileName(address, disposition, mime), mime, tab.url)
                add(tab, file)
                offered = file
            } else {
                toast("This page builds the file itself; it cannot be downloaded here")
            }
        }
    }

    companion object {
        private const val OPEN_URL = "open_url"

        fun open(context: Context, url: String? = null) {
            if (BrowserStore(context).load().alwaysIncognito && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return openIncognito(context, url)
            }
            start(context, BrowserActivity::class.java, url)
        }

        fun openIncognito(context: Context, url: String? = null) = start(context, IncognitoBrowserActivity::class.java, url)

        private fun start(context: Context, screen: Class<*>, url: String?) {
            context.startActivity(Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(OPEN_URL, url))
        }
    }
}

class IncognitoBrowserActivity : BrowserActivity() {
    override val incognito = true
}
