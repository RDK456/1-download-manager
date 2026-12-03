package com.downloadhub.core

import java.net.URLEncoder

// Five more indexes that answer a plain request: two that gather many sites, the Internet
// Archive, and two anime indexes. Parsers are separate from the network so they can be tested.

/** A 32-character base32 info hash as 40 hex characters; hex is returned as it is. */
internal fun hexHash(hash: String): String? {
    if (hash.length == 40) return hash.lowercase()
    if (hash.length != 32) return null
    var bits = 0
    var buffer = 0
    val out = StringBuilder()
    for (c in hash.uppercase()) {
        val value = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(c)
        if (value < 0) return null
        buffer = (buffer shl 5) or value
        bits += 5
        while (bits >= 4) {
            bits -= 4
            out.append("0123456789abcdef"[(buffer shr bits) and 15])
        }
        buffer = buffer and ((1 shl bits) - 1)
    }
    return out.toString()
}

fun parseKnabenFeed(json: String): List<SearchResult> {
    val root = runCatching { parseJson(json) }.getOrElse { return emptyList() }
    return root.array("hits").mapNotNull { row ->
        val hash = row.string("hash")?.let { hexHash(it) } ?: return@mapNotNull null
        val name = row.string("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        SearchResult(
            infoHash = hash,
            name = name,
            sizeBytes = row.number("bytes"),
            seeders = row.number("seeders").toInt(),
            leechers = row.number("peers").toInt(),
            source = "knaben",
            magnet = magnetFor(hash, name),
            addedAtEpochMillis = parseIsoDate(row.string("date"))
        )
    }
}

private fun parseIsoDate(text: String?): Long =
    runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrDefault(0L)

fun parseTorrentsCsvFeed(json: String): List<SearchResult> {
    val root = runCatching { parseJson(json) }.getOrElse { return emptyList() }
    return root.array("torrents").mapNotNull { row ->
        val hash = row.string("infohash")?.let { hexHash(it) } ?: return@mapNotNull null
        val name = row.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        SearchResult(
            infoHash = hash,
            name = name,
            sizeBytes = row.number("size_bytes"),
            seeders = row.number("seeders").toInt(),
            leechers = row.number("leechers").toInt(),
            source = "torrentscsv",
            magnet = magnetFor(hash, name),
            addedAtEpochMillis = row.number("created_unix") * 1000L
        )
    }
}

fun parseArchiveTorrents(json: String): List<SearchResult> {
    val root = runCatching { parseJson(json) }.getOrElse { return emptyList() }
    return root.array("response", "docs").mapNotNull { row ->
        val hash = row.string("btih")?.let { hexHash(it) } ?: return@mapNotNull null
        val name = row.string("title")?.takeIf { it.isNotBlank() } ?: row.string("identifier") ?: return@mapNotNull null
        SearchResult(
            infoHash = hash,
            name = name,
            sizeBytes = row.number("item_size"),
            seeders = 0,
            leechers = 0,
            source = "archive",
            magnet = magnetFor(hash, name)
        ).also { it.reportsHealth = false }
    }
}

/** RSS whose items carry a magnet somewhere, with the size written in the description. */
fun parseAnimeRss(xml: String, source: String): List<SearchResult> =
    rssItems(xml).mapNotNull { item ->
        val hash = Regex("urn:btih:([A-Za-z0-9]{32,40})").find(item)?.groupValues?.get(1)?.let { hexHash(it) }
            ?: return@mapNotNull null
        val name = rssTag(item, "title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val size = Regex("""Size:\s*([\d.]+\s*[KMGT]i?B)""").find(item)?.groupValues?.get(1)
        SearchResult(
            infoHash = hash,
            name = name,
            sizeBytes = size?.let { parseSize(it) } ?: 0L,
            seeders = 0,
            leechers = 0,
            source = source,
            magnet = magnetFor(hash, name),
            addedAtEpochMillis = parseRssDate(rssTag(item, "pubDate"))
        ).also { it.reportsHealth = false }
    }

private fun encoded(query: String) = URLEncoder.encode(query.trim(), "UTF-8")

private class SimpleSource(
    override val id: String,
    override val label: String,
    override val groups: Set<SearchGroup> = emptySet(),
    override val reportsHealth: Boolean = true,
    private val ask: suspend (String) -> List<SearchResult>
) : SearchSource {
    override suspend fun search(query: String): List<SearchResult> = ask(query)
}

/** The extra sources the phone searches beside [defaultSearchSources]. */
fun moreSearchSources(): List<SearchSource> = listOf(
    SimpleSource("knaben", "Knaben") { query ->
        val text = query.trim().replace("\\", " ").replace("\"", " ")
        parseKnabenFeed(
            fetchText(
                "https://api.knaben.org/v1",
                body = """{"query":"$text","size":60,"order_by":"seeders","order_direction":"desc","hide_unsafe":true,"hide_xxx":true}"""
            )
        )
    },
    SimpleSource("torrentscsv", "Torrents-CSV") { query ->
        parseTorrentsCsvFeed(fetchText("https://torrents-csv.com/service/search?q=${encoded(query)}&size=50"))
    },
    SimpleSource("archive", "Internet Archive", reportsHealth = false) { query ->
        val q = encoded("title:(${query.trim().replace(Regex("[():\"]"), " ")}) AND format:\"Archive BitTorrent\"")
        parseArchiveTorrents(
            fetchText(
                "https://archive.org/advancedsearch.php?q=$q&fl%5B%5D=identifier&fl%5B%5D=title" +
                    "&fl%5B%5D=btih&fl%5B%5D=item_size&sort%5B%5D=downloads+desc&rows=40&output=json"
            )
        )
    },
    SimpleSource("tokyotosho", "Tokyo Toshokan", setOf(SearchGroup.ANIME), false) { query ->
        parseAnimeRss(fetchText("https://www.tokyotosho.info/rss.php?terms=${encoded(query)}"), "tokyotosho")
    },
    SimpleSource("dmhy", "DMHY", setOf(SearchGroup.ANIME), false) { query ->
        parseAnimeRss(fetchText("https://share.dmhy.org/topics/rss/rss.xml?keyword=${encoded(query)}"), "dmhy").take(100)
    }
)
