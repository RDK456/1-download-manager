package com.downloadhub.core

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Subtitle lookup for a finished movie, from YIFY Subtitles (keyless, keyed by IMDb id).
 *
 * Movies only: the site does not carry episodes, and a guess at one would hand over the
 * wrong show's file. The parsers take text so they are tested without the site.
 */
data class SubtitleCandidate(
    val language: String,
    val releaseName: String,
    /** The subtitle page, relative to the site root. */
    val path: String,
    val rating: Int,
    val hearingImpaired: Boolean
)

/** A movie title and year read out of a file name. */
data class SubtitleQuery(val title: String, val year: Int?)

object Subtitles {
    private const val BASE = "https://yifysubtitles.ch"

    private val EPISODE = Regex("""(?i)\bs\d{1,2}[ ._-]?e\d{1,3}\b|\b\d{1,2}x\d{2}\b""")
    private val YEAR = Regex("""(?<![\d])((?:19|20)\d{2})(?![\d])""")
    private val NOISE = Regex(
        """(?i)\b(2160p|1080p|720p|480p|4k|uhd|bluray|blu-ray|brrip|bdrip|web-?dl|webrip|hdrip|dvdrip|hdtv|x26[45]|h\.?26[45]|hevc|aac|ac3|dts|remux|proper|extended|unrated|repack)\b.*"""
    )

    /** Title and year from a file name; null for an episode or an empty name. */
    fun queryFor(fileName: String): SubtitleQuery? {
        val stem = fileName.substringBeforeLast('.', fileName)
            .replace('.', ' ').replace('_', ' ').trim()
        if (stem.isBlank() || EPISODE.containsMatchIn(stem)) return null
        val year = YEAR.findAll(stem).lastOrNull()
        val head = if (year != null && year.range.first > 0) stem.substring(0, year.range.first) else stem
        val title = head.replace(NOISE, "").replace(Regex("""[\[\](){}]"""), " ")
            .replace(Regex("""\s+"""), " ").trim(' ', '-')
        return title.takeIf { it.isNotBlank() }?.let { SubtitleQuery(it, year?.groupValues?.get(1)?.toInt()) }
    }

    private fun words(text: String): List<String> =
        text.lowercase().split(Regex("""[^a-z0-9]+""")).filter { it.isNotEmpty() }

    /** The IMDb id in the site's title-search answer that best matches [query], or null. */
    fun pickImdb(json: String, query: SubtitleQuery): String? {
        val entry = Regex(""""movie"\s*:\s*"([^"]*)"\s*,\s*"imdb"\s*:\s*"(tt\d+)"""")
        val wanted = words(query.title)
        var loose: String? = null
        for (m in entry.findAll(json)) {
            val label = unescapeXmlEntities(m.groupValues[1])
            val year = YEAR.findAll(label).lastOrNull()?.groupValues?.get(1)?.toInt()
            val name = words(year?.let { label.substringBeforeLast(it.toString()) } ?: label)
            val yearOk = query.year == null || year == null || year == query.year
            if (name == wanted && yearOk) return m.groupValues[2]
            if (loose == null && yearOk && wanted.all { it in name }) loose = m.groupValues[2]
        }
        return loose
    }

    private val ROW = Regex("""<tr\b[^>]*\bdata-id="\d+"[^>]*>([\s\S]*?)</tr>""", RegexOption.IGNORE_CASE)
    private val LANG = Regex("""class=['"][^'"]*sub-lang[^'"]*['"][^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE)
    private val LINK = Regex("""<a\b[^>]*href="(/subtitles/[^"]+)"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
    private val RATING = Regex("""rating-cell[^>]*>[\s\S]*?>\s*(-?\d+)\s*<""", RegexOption.IGNORE_CASE)

    /** The subtitle rows of a movie page. */
    fun parseRows(html: String): List<SubtitleCandidate> = ROW.findAll(html).mapNotNull { row ->
        val body = row.groupValues[1]
        val language = LANG.find(body)?.groupValues?.get(1)?.let(::stripTags)?.takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
        val link = LINK.find(body) ?: return@mapNotNull null
        val release = link.groupValues[2]
            .replace(Regex("""<span\b[^>]*text-muted[^>]*>[\s\S]*?</span>""", RegexOption.IGNORE_CASE), "")
            .split(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE))
            .map(::stripTags).firstOrNull { it.isNotBlank() } ?: return@mapNotNull null
        SubtitleCandidate(
            language = language,
            releaseName = release,
            path = unescapeXmlEntities(link.groupValues[1]),
            rating = RATING.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            hearingImpaired = "hi-subtitle" in body || Regex("""(?i)\b(hi|sdh|hearing)\b""").containsMatchIn(release)
        )
    }.toList()

    private fun stripTags(text: String): String =
        unescapeXmlEntities(text.replace(Regex("""<[^>]*>"""), "")).trim()

    /** The zip link on a subtitle page. */
    fun parseDownloadPath(html: String): String? =
        Regex("""<a\b[^>]*download-subtitle[^>]*>""", RegexOption.IGNORE_CASE).find(html)?.value
            ?.let { Regex("""href=['"]([^'"]+)['"]""").find(it)?.groupValues?.get(1) }
            ?.let(::unescapeXmlEntities)

    /**
     * Orders [candidates] for [language] (case-insensitive name), best first: a release
     * name sharing more words with [videoName] wins, then rating, then non-HI.
     */
    fun rank(candidates: List<SubtitleCandidate>, language: String, videoName: String): List<SubtitleCandidate> {
        val video = words(videoName).toSet()
        return candidates.filter { it.language.equals(language, ignoreCase = true) }
            .sortedWith(
                compareByDescending<SubtitleCandidate> { c -> words(c.releaseName).count { it in video } }
                    .thenByDescending { it.rating }
                    .thenBy { it.hearingImpaired }
            )
    }

    /** The first `.srt`/`.ass`/`.vtt` inside a zip, with its extension, or null. */
    fun firstSubtitle(zip: ByteArray): Pair<ByteArray, String>? {
        ZipInputStream(zip.inputStream()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: return null
                val ext = entry.name.substringAfterLast('.', "").lowercase()
                if (!entry.isDirectory && ext in setOf("srt", "ass", "vtt")) {
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (out.size() <= 5_000_000) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                    return out.toByteArray() to ext
                }
            }
        }
    }

    suspend fun search(query: SubtitleQuery): List<SubtitleCandidate> {
        val found = fetchText("$BASE/ajax/search/?mov=${URLEncoder.encode(query.title, "UTF-8")}")
        val imdb = pickImdb(found, query) ?: return emptyList()
        return parseRows(fetchText("$BASE/movie-imdb/$imdb"))
    }

    /** Downloads [candidate]'s file: the subtitle bytes and their extension. */
    suspend fun download(candidate: SubtitleCandidate): Pair<ByteArray, String> {
        val page = BASE + candidate.path
        val zipPath = parseDownloadPath(fetchText(page)) ?: throw java.io.IOException("No download link")
        val url = if (zipPath.startsWith("http")) zipPath else BASE + zipPath
        val bytes = withContext(Dispatchers.IO) {
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", SEARCH_USER_AGENT)
                setRequestProperty("Referer", page)
            }
            try {
                if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
                c.inputStream.use { it.readBytes() }
            } finally {
                c.disconnect()
            }
        }
        return firstSubtitle(bytes) ?: throw java.io.IOException("No subtitle in the download")
    }
}
