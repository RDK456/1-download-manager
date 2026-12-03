package com.downloadhub.core

import java.net.URI
import java.util.Locale

/**
 * Sites whose links are pages with a video in them, not files: yt-dlp reads them.
 *
 * Without this an Instagram, TikTok, Reddit or X link went down the plain-file path and
 * saved the page's HTML.
 */
object VideoSites {
    /** Social and video sites yt-dlp reads. A subdomain counts (m.tiktok.com, old.reddit.com). */
    val HOSTS: Set<String> = setOf(
        "youtube.com", "youtu.be", "youtube-nocookie.com",
        "instagram.com", "tiktok.com", "reddit.com", "redd.it", "x.com", "twitter.com",
        "facebook.com", "fb.watch", "threads.net", "threads.com", "bsky.app", "pinterest.com", "pin.it",
        "snapchat.com", "tumblr.com", "linkedin.com", "vimeo.com", "dailymotion.com", "dai.ly",
        "twitch.tv", "kick.com", "streamable.com", "rumble.com", "odysee.com", "bilibili.com",
        "b23.tv", "nicovideo.jp", "soundcloud.com", "bandcamp.com", "mixcloud.com", "vk.com",
        "ok.ru", "rutube.ru", "coub.com", "imgur.com", "9gag.com", "ted.com", "archive.org",
        "bitchute.com", "weibo.com", "douyin.com", "kuaishou.com", "likee.video", "triller.co",
        "loom.com", "vidio.com", "bbc.co.uk", "cnn.com", "pbs.org", "arte.tv"
    )

    /** A path ending in a file type is the file itself (i.redd.it/x.jpg), not a page. */
    private val FILE_PATH = Regex("""\.[a-z0-9]{2,8}$""")

    /** Paths that are one post or video, not a feed or a profile. */
    private val POST_PATHS: Map<String, Regex> = mapOf(
        "youtube.com" to Regex("""^/(watch\b|shorts/[\w-]+|live/[\w-]+|embed/[\w-]+)"""),
        "youtu.be" to Regex("""^/[\w-]{6,}"""),
        "x.com" to Regex("""^/[^/]+/status/\d+"""),
        "twitter.com" to Regex("""^/[^/]+/status/\d+"""),
        "instagram.com" to Regex("""^/(?:[^/]+/)?(reels?|p|tv)/[\w-]+"""),
        "reddit.com" to Regex("""^/r/[^/]+/(comments|s)/\w+"""),
        "redd.it" to Regex("""^/\w+"""),
        "vimeo.com" to Regex("""^/(?:[^/]+/)*\d{5,}"""),
        "tiktok.com" to Regex("""^/(@[^/]+/(video|photo)/\d+|t/\w+|\w{6,}/?$)"""),
        "facebook.com" to Regex("""^/(watch|reel|share/[rv]|[^/]+/videos)/?"""),
        "fb.watch" to Regex("""^/\w+"""),
        "threads.net" to Regex("""^/@[^/]+/post/[\w-]+"""),
        "threads.com" to Regex("""^/@[^/]+/post/[\w-]+"""),
        "bsky.app" to Regex("""^/profile/[^/]+/post/\w+"""),
        "pinterest.com" to Regex("""^/pin/\d+"""),
        "pin.it" to Regex("""^/\w+"""),
        "dailymotion.com" to Regex("""^/video/\w+"""),
        "twitch.tv" to Regex("""^/(videos/\d+|[^/]+/clip/[\w-]+)"""),
        "streamable.com" to Regex("""^/\w+"""),
    )

    /**
     * yt-dlp's refusal, said the way a person would want it. Unknown text passes through,
     * since the extractor's own words beat a vague guess.
     */
    fun explain(reason: String): String {
        val r = reason.lowercase(Locale.US)
        return when {
            "unsupported url" in r ->
                "This site isn't one the downloader can read. Open it in the browser to find the video."
            // Before the login check: "No video could be found in this tweet" is a text post, not a locked one.
            listOf("no video could be found", "no video in this", "no video formats found", "no media found", "there is no video")
                .any { it in r } ->
                "This post has no video in it."
            listOf("login", "log in", "sign in", "cookies", "authentication", "private", "members-only",
                "confirm your age", "age-restricted", "rate-limit").any { it in r } ->
                "This site shows the video only to signed-in people. Open it in the browser, sign in and play it, then download from there."
            "requested format is not available" in r ->
                "No saveable video on this page. Open it in the browser to find it."
            else -> reason
        }
    }

    fun hostOf(link: String): String? {
        val host = runCatching { URI(link.trim()).host?.lowercase(Locale.US) }.getOrNull() ?: return null
        return HOSTS.firstOrNull { host == it || host.endsWith(".$it") }
    }

    /** A link yt-dlp should read rather than save as a file. */
    fun isVideoSite(link: String): Boolean {
        if (hostOf(link) == null) return false
        val path = runCatching { URI(link.trim()).rawPath }.getOrNull().orEmpty().lowercase(Locale.US)
        return !FILE_PATH.containsMatchIn(path)
    }

    /**
     * The page of one video or post, so the browser can offer it even when the site plays
     * it in a way the page scan cannot see.
     */
    fun isVideoPage(link: String): Boolean {
        val host = hostOf(link) ?: return false
        val path = runCatching { URI(link.trim()).rawPath }.getOrNull().orEmpty().ifEmpty { "/" }
        // Sites without a known post shape: any page deeper than the home page.
        return POST_PATHS[host]?.containsMatchIn(path) ?: (path.length > 1)
    }
}
