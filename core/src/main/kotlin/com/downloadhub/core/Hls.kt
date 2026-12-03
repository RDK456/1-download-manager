package com.downloadhub.core

import java.net.URI

/** Reads an HLS playlist far enough to tell its qualities apart. */
object Hls {
    data class Variant(val url: String, val height: Int, val bandwidth: Long)

    /**
     * The qualities a master playlist offers, best first, or null when [text] is not a master
     * playlist (a media playlist of parts, or not a playlist at all).
     */
    fun variants(text: String, base: String): List<Variant>? {
        if (!text.trimStart().startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" !in text) return null
        val lines = text.lines().map { it.trim() }
        val out = mutableListOf<Variant>()
        lines.forEachIndexed { i, line ->
            if (!line.startsWith("#EXT-X-STREAM-INF:")) return@forEachIndexed
            val next = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@forEachIndexed
            val height = Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val bandwidth = Regex("""(?<![A-Z-])BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val url = runCatching { URI(base).resolve(next).toString() }.getOrDefault(next)
            out += Variant(url, height, bandwidth)
        }
        return out.distinctBy { it.url }.sortedWith(compareByDescending<Variant> { it.height }.thenByDescending { it.bandwidth })
    }

    /** Seconds a media playlist plays for, or 0 when it is not one. */
    fun duration(text: String): Double =
        Regex("""#EXTINF:([\d.]+)""").findAll(text).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
}
