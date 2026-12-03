package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowsingTest {
    @Test
    fun foundFilesKeepTheOriginalTitleAndAnExtension() {
        assertEquals("My clip_ part 1.mp4", Browsing.foundName("video", "https://c.test/videoplayback?x=1", null, "My clip: part 1", false))
        assertEquals("Song.m4a", Browsing.foundName("audio", "https://c.test/a1.m4a", "Song", "Page", false))
        assertEquals("Talk", Browsing.foundName("stream", "https://c.test/i.m3u8", null, "Talk", false))
        assertEquals(null, Browsing.foundName("video", "https://c.test/original.mp4", "Download", "Page", true))
        assertEquals(null, Browsing.foundName("image", "https://c.test/cat.jpg", null, "Page", false))
    }

    @Test
    fun addressesAndSearches() {
        assertEquals("https://example.com/a", Browsing.addressToUrl(" example.com/a "))
        assertEquals("http://x.org", Browsing.addressToUrl("http://x.org"))
        assertEquals("https://192.168.1.2:8080", Browsing.addressToUrl("192.168.1.2:8080"))
        assertEquals(Browsing.DEFAULT_SEARCH + "big+buck+bunny", Browsing.addressToUrl("big buck bunny"))
        assertEquals(Browsing.DEFAULT_SEARCH + "javascript%3Aalert%281%29", Browsing.addressToUrl("javascript:alert(1)"))
    }

    @Test
    fun foundFilesAndBlocking() {
        assertEquals("stream", Browsing.foundKind("https://a.b/live/x.m3u8?t=1"))
        assertEquals("video", Browsing.foundKind("https://a.b/v.MP4"))
        assertNull(Browsing.foundKind("https://a.b/page.html"))
        val blocked = Browsing.parseHosts("# c\n0.0.0.0 ads.example.com\n127.0.0.1 localhost\n0.0.0.0 0.0.0.0")
        assertEquals(setOf("ads.example.com"), blocked)
        assertTrue(Browsing.isBlocked("cdn.ads.example.com", blocked))
        assertFalse(Browsing.isBlocked("example.com", blocked))
    }

    @Test
    fun popupsSitesAndSuggestions() {
        val none = emptySet<String>()
        assertEquals(PopupDecision.ASK, BrowserRules.popup("ask", "a.com", none, none))
        assertEquals(PopupDecision.OPEN, BrowserRules.popup("block", "x.a.com", setOf("a.com"), none))
        assertEquals(PopupDecision.BLOCK, BrowserRules.popup("allow", "a.com", setOf("a.com"), setOf("a.com")))
        assertEquals("bbc.co.uk", BrowserRules.site("news.bbc.co.uk"))
        assertEquals("example.com", BrowserRules.site("a.b.Example.com"))
        assertTrue(BrowserRules.isSmall("image", 100))
        assertFalse(BrowserRules.isSmall("file", 100))
        assertEquals(1, BrowserRules.suggest("exa", listOf("https://example.com" to "E"), listOf("https://example.com" to "E")).size)
    }
}
