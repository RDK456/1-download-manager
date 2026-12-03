package com.downloadhub.desktop

import com.downloadhub.core.Blocked
import com.downloadhub.core.BrowserPrefs
import com.downloadhub.core.BrowserRules
import com.downloadhub.core.Browsing
import com.downloadhub.core.Page
import java.io.File
import java.util.Properties

/**
 * The PC browser's settings and lists, in one properties file beside the app's other data.
 * Same keys and same shapes as the phone's, so the two behave alike.
 */
internal class DesktopBrowserStore(private val file: File = File(AppPaths.home, "browser.properties")) {
    private val props = Properties().apply {
        runCatching { file.inputStream().use { load(it.reader(Charsets.UTF_8)) } }
    }

    @Synchronized
    private fun write(edit: Properties.() -> Unit) {
        props.edit()
        // Through a temporary file, so a crash mid-write cannot leave half a file.
        runCatching {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writer(Charsets.UTF_8).use { props.store(it, null) }
            java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun s(k: String, v: String) = props.getProperty(k) ?: v
    private fun b(k: String, v: Boolean) = props.getProperty(k)?.toBooleanStrictOrNull() ?: v

    fun load(): BrowserPrefs {
        val d = BrowserPrefs()
        return BrowserPrefs(
            searchEngine = s("engine", d.searchEngine),
            textZoom = (s("zoom", "${d.textZoom}").toIntOrNull() ?: d.textZoom).coerceIn(50, 200),
            darkPages = b("dark_pages", d.darkPages),
            showFrequent = b("start_frequent", d.showFrequent),
            showBookmarks = b("start_bookmarks", d.showBookmarks),
            alwaysIncognito = b("always_incognito", d.alwaysIncognito),
            saveHistory = b("save_history", d.saveHistory),
            suggestFromHistory = b("suggest", d.suggestFromHistory),
            clearHistoryOnClose = b("clear_on_close", d.clearHistoryOnClose),
            blockThirdPartyCookies = b("block_3p", d.blockThirdPartyCookies),
            adBlock = b("block_ads", d.adBlock),
            popupPolicy = s("popups", d.popupPolicy),
            hideSmallFiles = b("hide_small", d.hideSmallFiles),
            streamQuality = s("stream_quality", d.streamQuality),
            httpsFirst = b("https_first", d.httpsFirst),
            blocklistUrls = s("blocklists", d.blocklistUrls)
        )
    }

    fun save(p: BrowserPrefs) = write {
        setProperty("engine", p.searchEngine); setProperty("zoom", "${p.textZoom}")
        setProperty("dark_pages", "${p.darkPages}"); setProperty("start_frequent", "${p.showFrequent}")
        setProperty("start_bookmarks", "${p.showBookmarks}"); setProperty("always_incognito", "${p.alwaysIncognito}")
        setProperty("save_history", "${p.saveHistory}"); setProperty("suggest", "${p.suggestFromHistory}")
        setProperty("clear_on_close", "${p.clearHistoryOnClose}"); setProperty("block_3p", "${p.blockThirdPartyCookies}")
        setProperty("block_ads", "${p.adBlock}"); setProperty("popups", p.popupPolicy)
        setProperty("hide_small", "${p.hideSmallFiles}"); setProperty("stream_quality", p.streamQuality)
        setProperty("https_first", "${p.httpsFirst}"); setProperty("blocklists", p.blocklistUrls)
    }

    fun searchUrl(p: BrowserPrefs): String = BrowserRules.SEARCH_ENGINES[p.searchEngine] ?: Browsing.DEFAULT_SEARCH

    private fun lines(key: String) = s(key, "").lines().filter(String::isNotBlank)

    // --- history and bookmarks: `url TAB title TAB time TAB visits`, newest first ---

    fun pages(key: String): List<Page> = lines(key).map { line ->
        val f = line.split('\t')
        Page(f[0], f.getOrElse(1) { "" }, f.getOrNull(2)?.toLongOrNull() ?: 0, f.getOrNull(3)?.toIntOrNull() ?: 1)
    }

    fun savePages(key: String, pages: List<Page>) = write {
        setProperty(key, pages.joinToString("\n") {
            "${it.url}\t${it.title.replace('\t', ' ').replace('\n', ' ')}\t${it.at}\t${it.visits}"
        })
    }

    fun history() = pages(HISTORY)
    fun bookmarks() = pages(BOOKMARKS)

    fun visit(url: String, title: String) {
        val all = history()
        val seen = all.firstOrNull { it.url == url }
        val page = Page(url, title.ifBlank { seen?.title.orEmpty() }, System.currentTimeMillis(), (seen?.visits ?: 0) + 1)
        savePages(HISTORY, (listOf(page) + all.filter { it.url != url }).take(MAX_HISTORY))
    }

    /** The title arrives after the page; fills it in without counting another visit. */
    fun retitle(url: String, title: String) {
        val all = history()
        if (title.isBlank() || all.none { it.url == url && it.title != title }) return
        savePages(HISTORY, all.map { if (it.url == url) it.copy(title = title) else it })
    }

    fun isBookmarked(url: String) = bookmarks().any { it.url == url }

    fun toggleBookmark(url: String, title: String) {
        val all = bookmarks()
        savePages(BOOKMARKS, if (all.any { it.url == url }) all.filter { it.url != url } else listOf(Page(url, title)) + all)
    }

    /** Drops history from the last [millis]; everything when null. */
    fun clearHistory(millis: Long? = null) {
        val since = millis?.let { System.currentTimeMillis() - it } ?: 0
        savePages(HISTORY, history().filter { millis != null && it.at < since })
    }

    // --- sites ---------------------------------------------------------------

    fun sites(key: String): Set<String> = lines(key).toSet()

    fun setSite(key: String, site: String, on: Boolean) = write {
        val next = if (on) sites(key) + site else sites(key) - site
        setProperty(key, next.joinToString("\n"))
    }

    fun blockedLog(): List<Blocked> = lines(LOG).mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 3) null else Blocked(f[0], f[1], f[2])
    }

    fun logBlocked(entry: Blocked) = write {
        val line = "${entry.site}\t${entry.url.take(500)}\t${entry.kind}"
        setProperty(LOG, (listOf(line) + lines(LOG)).take(100).joinToString("\n"))
    }

    fun clearBlockedLog() = write { remove(LOG) }

    var tabs: List<String>
        get() = lines("tabs")
        set(value) = write { setProperty("tabs", value.joinToString("\n")) }

    var blocklistUpdatedAt: Long
        get() = s("blocklist_at", "0").toLongOrNull() ?: 0
        set(value) = write { setProperty("blocklist_at", "$value") }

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
