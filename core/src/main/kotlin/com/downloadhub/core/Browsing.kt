package com.downloadhub.core

import java.net.URLEncoder

/** The decisions behind the phone's built-in browser, free of Android so they can be tested. */
object Browsing {
    /** What typing [text] in the address bar opens: the address itself, or a search for it. */
    fun addressToUrl(text: String, searchUrl: String = DEFAULT_SEARCH): String {
        val t = text.trim()
        return when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            !t.contains(' ') && Regex("""^(localhost|[^/\s:]+\.[a-zA-Z]{2,}|\d{1,3}(\.\d{1,3}){3})(:\d+)?(/.*)?$""")
                .matches(t) -> "https://$t"
            else -> searchUrl + URLEncoder.encode(t, "UTF-8")
        }
    }

    const val DEFAULT_SEARCH = "https://duckduckgo.com/?q="

    private val VIDEO = setOf("mp4", "mkv", "webm", "mov", "avi")
    private val AUDIO = setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus")
    private val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp")
    private val FILES = setOf("torrent", "zip", "rar", "7z", "apk", "iso", "pdf", "epub", "exe")
    private val STREAMS = setOf("m3u8", "mpd")

    /** "stream", "video", "audio", "image" or "file" for a request worth offering as a download, else null. */
    fun foundKind(url: String): String? {
        if (!url.startsWith("http", true)) return null
        val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
            .substringAfterLast('.', "").lowercase()
        return when (ext) {
            in STREAMS -> "stream"
            in VIDEO -> "video"
            in AUDIO -> "audio"
            in IMAGE -> "image"
            in FILES -> "file"
            else -> null
        }
    }

    /**
     * The name a found file is listed and saved under: the title the page gives it, so a
     * video is not "videoplayback.mp4". Null keeps the link's own name, which is the original
     * one for linked files and for pictures with no alt text.
     */
    fun foundName(kind: String, url: String, label: String?, pageTitle: String, linked: Boolean): String? {
        if (linked || kind == "file") return null
        val title = label?.takeIf { it.isNotBlank() }
            ?: pageTitle.takeIf { kind != "image" && it.isNotBlank() } ?: return null
        val base = LinkParser.sanitizeFileName(title.take(150))
        if (kind == "stream") return base
        val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "")
            .lowercase().takeIf { it in VIDEO + AUDIO + IMAGE }
            ?: when (kind) { "video" -> "mp4"; "audio" -> "mp3"; else -> "jpg" }
        return if (base.endsWith(".$ext", true)) base else "$base.$ext"
    }

    /** A short built-in list of ad and tracker domains; a downloaded hosts list adds to it. */
    val BUILT_IN_BLOCKED: Set<String> = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com", "adnxs.com",
        "adsystem.com", "amazon-adsystem.com", "adform.net", "adsrvr.org", "advertising.com",
        "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "pubmatic.com", "rubiconproject.com",
        "openx.net", "casalemedia.com", "scorecardresearch.com", "quantserve.com", "moatads.com",
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com", "juicyads.com",
        "trafficjunky.net", "adsterra.com", "mgid.com", "revcontent.com", "hotjar.com",
        "mixpanel.com", "facebook.net", "ads-twitter.com", "yandexadexchange.net", "smartadserver.com"
    )

    /** True when [host] or any parent domain of it is in [blocked]. */
    fun isBlocked(host: String, blocked: Set<String>): Boolean {
        var h = host.lowercase()
        while (h.contains('.')) {
            if (h in blocked) return true
            h = h.substringAfter('.')
        }
        return false
    }

    /** The domains of a hosts file (`0.0.0.0 ads.example.com` lines). */
    fun parseHosts(text: String): Set<String> = text.lineSequence().mapNotNull { line ->
        val parts = line.substringBefore('#').trim().split(Regex("""\s+"""))
        parts.getOrNull(1)?.lowercase()?.takeIf { (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1") && it.contains('.') && it != "0.0.0.0" }
    }.toHashSet()
}

/** What to do with a pop-up, a redirect the page made by itself, or a link to another app. */
enum class PopupDecision { OPEN, BLOCK, ASK }

object BrowserRules {
    val SEARCH_ENGINES: Map<String, String> = linkedMapOf(
        "DuckDuckGo" to Browsing.DEFAULT_SEARCH,
        "Google" to "https://www.google.com/search?q=",
        "Bing" to "https://www.bing.com/search?q=",
        "Brave" to "https://search.brave.com/search?q="
    )

    /** A site the user blocked wins over one they allowed; both win over the general policy. */
    fun popup(policy: String, host: String, allowed: Set<String>, blocked: Set<String>): PopupDecision = when {
        Browsing.isBlocked(host, blocked) -> PopupDecision.BLOCK
        Browsing.isBlocked(host, allowed) -> PopupDecision.OPEN
        policy == "block" -> PopupDecision.BLOCK
        policy == "allow" -> PopupDecision.OPEN
        else -> PopupDecision.ASK
    }

    /** The last two labels, or three for `example.co.uk`: close enough to tell sites apart. */
    fun site(host: String): String {
        val parts = host.lowercase().split('.')
        if (parts.size <= 2 || parts.all { it.toIntOrNull() != null }) return host.lowercase()
        val take = if (parts[parts.size - 2].length <= 3 && parts.last().length == 2) 3 else 2
        return parts.takeLast(take).joinToString(".")
    }

    /** Video and audio under 1 MB and pictures under 50 KB are rarely what anyone wants. */
    fun isSmall(kind: String, bytes: Long): Boolean =
        bytes > 0 && if (kind == "image") bytes < 50_000 else (kind == "video" || kind == "audio") && bytes < 1_000_000

    /** Bookmarks first, then history, matching address or title; one row per address. */
    fun suggest(typed: String, bookmarks: List<Pair<String, String>>, history: List<Pair<String, String>>, limit: Int = 5): List<Pair<String, String>> {
        val q = typed.trim()
        if (q.length < 2) return emptyList()
        return (bookmarks + history).filter { it.first.contains(q, true) || it.second.contains(q, true) }
            .distinctBy { it.first }.take(limit)
    }
}

/** The browser's settings; the same on the phone and the PC. */
data class BrowserPrefs(
    val searchEngine: String = "DuckDuckGo",
    val textZoom: Int = 100,
    val darkPages: Boolean = true,
    val desktopSite: Boolean = false,
    val showFrequent: Boolean = true,
    val showBookmarks: Boolean = true,
    /** Open the browser in the incognito window every time. */
    val alwaysIncognito: Boolean = false,
    val saveHistory: Boolean = true,
    val suggestFromHistory: Boolean = true,
    val clearHistoryOnClose: Boolean = false,
    val blockThirdPartyCookies: Boolean = true,
    val adBlock: Boolean = true,
    val popupPolicy: String = "ask",
    val hideSmallFiles: Boolean = true,
    /** "best", "1080", "720" or "ask". */
    val streamQuality: String = "best",
    val httpsFirst: Boolean = true,
    val blocklistUrls: String = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
)

/** A visited or saved page. */
data class Page(val url: String, val title: String, val at: Long = 0, val visits: Int = 1)

/** One pop-up, redirect or app link that was stopped. */
data class Blocked(val site: String, val url: String, val kind: String)
