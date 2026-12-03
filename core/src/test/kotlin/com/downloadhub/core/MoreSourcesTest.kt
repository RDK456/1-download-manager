package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Test

class MoreSourcesTest {
    @Test
    fun hashesAndFeeds() {
        // 20 bytes of 0xFF is 32 sevens in base32.
        assertEquals("f".repeat(40), hexHash("7".repeat(32)))
        val hash = "a".repeat(40)
        val knaben = parseKnabenFeed("""{"hits":[{"hash":"$hash","title":"T","bytes":5,"seeders":3,"peers":1}]}""")
        assertEquals(3, knaben.single().seeders)
        val csv = parseTorrentsCsvFeed("""{"torrents":[{"infohash":"$hash","name":"N","size_bytes":9,"seeders":2}]}""")
        assertEquals(9L, csv.single().sizeBytes)
        val archive = parseArchiveTorrents("""{"response":{"docs":[{"btih":"$hash","title":"A","item_size":7}]}}""")
        assertEquals("archive", archive.single().source)
        val rss = parseAnimeRss(
            """<rss><channel><item><title>E1</title><description>magnet:?xt=urn:btih:$hash Size: 2MB</description></item></channel></rss>""",
            "tokyotosho"
        )
        assertEquals("E1", rss.single().name)
    }
}
