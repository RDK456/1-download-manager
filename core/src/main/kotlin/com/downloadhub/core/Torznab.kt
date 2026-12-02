package com.downloadhub.core

import java.net.URLEncoder

/**
 * Torznab: the search API Jackett and Prowlarr put in front of hundreds of indexers.
 *
 * Pointing one source at it gives the user every index they have configured there, so the
 * built-in list never has to chase a site that moves. Only results with an info hash or a
 * magnet are kept: a bare `.torrent` link would need a second download before it could be
 * started, and a row that cannot be added is worse than a row that is missing.
 */
fun parseTorznabFeed(xml: String, source: String): List<SearchResult> {
    val out = ArrayList<SearchResult>()
    for (item in rssItems(xml)) {
        val attrs = torznabAttrs(item)
        val magnet = attrs["magneturl"]?.takeIf { it.startsWith("magnet:", ignoreCase = true) }
            ?: rssTag(item, "link").takeIf { it.startsWith("magnet:", ignoreCase = true) }
        val hash = (attrs["infohash"]?.takeIf { it.length == 40 || it.length == 32 }
            ?: magnet?.let { magnetHashFrom(it) })?.lowercase() ?: continue
        val name = rssTag(item, "title").takeIf { it.isNotBlank() } ?: continue
        val size = attrs["size"]?.toLongOrNull()
            ?: rssTag(item, "size").toLongOrNull()
            ?: Regex("""length="(\d+)"""").find(item)?.groupValues?.get(1)?.toLongOrNull()
            ?: 0L
        val seeders = attrs["seeders"]?.toIntOrNull()
        val peers = attrs["peers"]?.toIntOrNull()
        out += SearchResult(
            infoHash = hash,
            name = name,
            sizeBytes = size,
            seeders = seeders ?: 0,
            leechers = if (peers != null && seeders != null) (peers - seeders).coerceAtLeast(0) else 0,
            source = source,
            magnet = magnetFor(hash, name),
            addedAtEpochMillis = parseRssDate(rssTag(item, "pubDate"))
        ).also { it.reportsHealth = seeders != null }
    }
    return out
}

private val TORZNAB_ATTR = Regex("""<[\w]+:attr\s+name="([^"]+)"\s+value="([^"]*)"\s*/?>""")

private fun torznabAttrs(item: String): Map<String, String> =
    TORZNAB_ATTR.findAll(item).associate { it.groupValues[1] to unescapeXmlEntities(it.groupValues[2]) }

/**
 * One Jackett or Prowlarr endpoint the user added.
 *
 * [endpoint] is the Torznab URL as those apps show it (it may already hold `apikey=`);
 * [apiKey] is appended only when it is not there. [id] is kept stable so a filter chip
 * survives a restart.
 */
class TorznabSearchSource(
    override val id: String,
    override val label: String,
    private val endpoint: String,
    private val apiKey: String = ""
) : SearchSource {
    override suspend fun search(query: String): List<SearchResult> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val joiner = if ('?' in endpoint) '&' else '?'
        val key = if (apiKey.isBlank() || "apikey=" in endpoint) "" else "&apikey=${URLEncoder.encode(apiKey, "UTF-8")}"
        return parseTorznabFeed(fetchText("$endpoint${joiner}t=search&q=$encoded$key"), id)
    }
}

/**
 * The user's indexer list as typed: one per line, `Name | Torznab URL | API key`.
 * The key is optional (Jackett and Prowlarr URLs often carry it). Lines that are not an
 * http(s) address are dropped rather than failing every search.
 */
object TorznabIndexers {
    fun parse(text: String): List<SearchSource> = text.lines().mapNotNull { line ->
        val parts = line.split('|').map { it.trim() }
        val url = parts.getOrNull(1)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: return@mapNotNull null
        val name = parts[0].ifBlank { url.substringAfter("//").substringBefore('/') }
        TorznabSearchSource("torznab:$name", name, url, parts.getOrNull(2).orEmpty())
    }
}
