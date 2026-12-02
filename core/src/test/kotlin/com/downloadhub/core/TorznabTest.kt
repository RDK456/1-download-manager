package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorznabTest {
    private val hash = "a".repeat(40)
    private val feed = """<rss xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel>
<item><title>Big Film 2160p</title><pubDate>Mon, 01 Jan 2024 10:00:00 +0000</pubDate>
<link>https://x/dl.torrent</link>
<torznab:attr name="infohash" value="$hash"/><torznab:attr name="size" value="5000"/>
<torznab:attr name="seeders" value="12"/><torznab:attr name="peers" value="15"/></item>
<item><title>No hash</title><link>https://x/y.torrent</link></item>
<item><title>Via magnet &amp; more</title><torznab:attr name="magneturl" value="magnet:?xt=urn:btih:${"b".repeat(40)}&amp;dn=x"/>
<size>77</size></item>
</channel></rss>"""

    @Test
    fun readsHealthSizeAndSkipsRowsThatCannotBeStarted() {
        val rows = parseTorznabFeed(feed, "torznab:test")
        assertEquals(2, rows.size)
        assertEquals(5000L, rows[0].sizeBytes)
        assertEquals(12, rows[0].seeders)
        assertEquals(3, rows[0].leechers)
        assertTrue(rows[0].reportsHealth)
        assertFalse(rows[1].reportsHealth)
        assertEquals("Via magnet & more", rows[1].name)
        assertEquals(77L, rows[1].sizeBytes)
    }

    @Test
    fun sizeRangeKeepsUnknownSizesAndFixesSwappedBounds() {
        fun r(size: Long) = SearchResult("h$size", "n", size, 1, 1, "s", "m")
        val all = listOf(r(0), r(10), r(500), r(5000))
        assertEquals(listOf(0L, 500L), SearchFilter.sizeRange(all, 100, 1000).map { it.sizeBytes })
        assertEquals(listOf(0L, 500L), SearchFilter.sizeRange(all, 1000, 100).map { it.sizeBytes })
        assertEquals(all, SearchFilter.sizeRange(all, 0, 0))
        assertEquals(listOf(0L, 500L, 5000L), SearchFilter.sizeRange(all, 100, 0).map { it.sizeBytes })
    }

    @Test
    fun riskyOnlyWhenEverySourceIsRisky() {
        assertTrue(RiskySources.isRisky(listOf("thepiratebay")))
        assertFalse(RiskySources.isRisky(listOf("thepiratebay", "yts")))
        assertFalse(RiskySources.isRisky(emptyList<String>()))
    }
}

class TorznabIndexersTest {
    @Test
    fun readsNameUrlAndKeyAndDropsJunk() {
        val list = TorznabIndexers.parse("Jackett | http://10.0.0.2:9117/api | k1\nnonsense\n | https://p.example/api")
        assertEquals(listOf("torznab:Jackett", "torznab:p.example"), list.map { it.id })
    }
}
