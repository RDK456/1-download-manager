package com.downloadhub.app.ui.browser

import android.content.Context
import com.downloadhub.core.Browsing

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

/**
 * The browser's settings and lists, in one SharedPreferences file.
 *
 * The incognito window runs in another process and only ever reads it ([readOnly]).
 */
class BrowserStore(context: Context, private val readOnly: Boolean = false) {
    private val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)

    fun load(): BrowserPrefs {
        val d = BrowserPrefs()
        fun s(k: String, v: String) = prefs.getString(k, v) ?: v
        fun b(k: String, v: Boolean) = prefs.getBoolean(k, v)
        return BrowserPrefs(
            s("engine", d.searchEngine), prefs.getInt("zoom", d.textZoom).coerceIn(50, 200), b("dark_pages", d.darkPages),
            b("desktop", d.desktopSite), b("start_frequent", d.showFrequent), b("start_bookmarks", d.showBookmarks),
            b("always_incognito", d.alwaysIncognito), b("save_history", d.saveHistory), b("suggest", d.suggestFromHistory),
            b("clear_on_close", d.clearHistoryOnClose), b("block_3p", d.blockThirdPartyCookies), b("block_ads", d.adBlock),
            s("popups", d.popupPolicy), b("hide_small", d.hideSmallFiles), s("stream_quality", d.streamQuality),
            b("https_first", d.httpsFirst), s("blocklists", d.blocklistUrls)
        )
    }

    fun save(p: BrowserPrefs) = write {
        putString("engine", p.searchEngine).putInt("zoom", p.textZoom).putBoolean("dark_pages", p.darkPages)
        putBoolean("desktop", p.desktopSite).putBoolean("start_frequent", p.showFrequent)
        putBoolean("start_bookmarks", p.showBookmarks).putBoolean("always_incognito", p.alwaysIncognito)
        putBoolean("save_history", p.saveHistory).putBoolean("suggest", p.suggestFromHistory)
        putBoolean("clear_on_close", p.clearHistoryOnClose).putBoolean("block_3p", p.blockThirdPartyCookies)
        putBoolean("block_ads", p.adBlock).putString("popups", p.popupPolicy).putBoolean("hide_small", p.hideSmallFiles)
        putString("stream_quality", p.streamQuality).putBoolean("https_first", p.httpsFirst)
        putString("blocklists", p.blocklistUrls)
    }

    fun searchUrl(p: BrowserPrefs): String =
        com.downloadhub.core.BrowserRules.SEARCH_ENGINES[p.searchEngine] ?: Browsing.DEFAULT_SEARCH

    private fun write(edit: android.content.SharedPreferences.Editor.() -> Unit) {
        if (!readOnly) prefs.edit().apply(edit).apply()
    }

    private fun lines(key: String) = prefs.getString(key, "").orEmpty().lines().filter(String::isNotBlank)

    // --- history and bookmarks: `url TAB title TAB time TAB visits`, newest first ---

    fun pages(key: String): List<Page> = lines(key).map { line ->
        val f = line.split('\t')
        Page(f[0], f.getOrElse(1) { "" }, f.getOrNull(2)?.toLongOrNull() ?: 0, f.getOrNull(3)?.toIntOrNull() ?: 1)
    }

    fun savePages(key: String, pages: List<Page>) = write {
        putString(key, pages.joinToString("\n") {
            "${it.url}\t${it.title.replace('\t', ' ').replace('\n', ' ')}\t${it.at}\t${it.visits}"
        })
    }

    fun history() = pages(HISTORY)
    fun bookmarks() = pages(BOOKMARKS)

    fun visit(url: String, title: String) {
        val all = history()
        val seen = all.firstOrNull { it.url == url }
        val page = Page(url, title, System.currentTimeMillis(), (seen?.visits ?: 0) + 1)
        savePages(HISTORY, (listOf(page) + all.filter { it.url != url }).take(MAX_HISTORY))
    }

    fun bookmark(url: String, title: String) =
        savePages(BOOKMARKS, listOf(Page(url, title)) + bookmarks().filter { it.url != url })

    /** Drops history from the last [millis]; everything when null. */
    fun clearHistory(millis: Long? = null) {
        val since = millis?.let { System.currentTimeMillis() - it } ?: 0
        savePages(HISTORY, history().filter { millis != null && it.at < since })
    }

    // --- sites ---------------------------------------------------------------

    fun sites(key: String): Set<String> = lines(key).toSet()

    fun setSite(key: String, site: String, on: Boolean) = write {
        val next = if (on) sites(key) + site else sites(key) - site
        putString(key, next.joinToString("\n"))
    }

    fun blockedLog(): List<Blocked> = lines(LOG).mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 3) null else Blocked(f[0], f[1], f[2])
    }

    fun logBlocked(entry: Blocked) = write {
        val line = "${entry.site}\t${entry.url.take(500)}\t${entry.kind}"
        putString(LOG, (listOf(line) + lines(LOG)).take(100).joinToString("\n"))
    }

    fun clearBlockedLog() = write { remove(LOG) }

    var tabs: List<String>
        get() = lines("tabs")
        set(value) = write { putString("tabs", value.joinToString("\n")) }

    var blocklistUpdatedAt: Long
        get() = prefs.getLong("blocklist_at", 0)
        set(value) = write { putLong("blocklist_at", value) }

    companion object {
        const val HISTORY = "history"
        const val BOOKMARKS = "bookmarks"
        const val AD_SITES = "ad_sites"
        const val POPUP_ALLOW = "popup_allow"
        const val POPUP_BLOCK = "popup_block"
        private const val LOG = "blocked_log"
        private const val MAX_HISTORY = 500
    }
}
