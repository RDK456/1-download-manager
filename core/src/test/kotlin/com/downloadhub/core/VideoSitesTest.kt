package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSitesTest {
    @Test
    fun socialPostsAreReadByYtDlpAndProfilesAreNotPosts() {
        listOf(
            "https://www.instagram.com/reel/C8abcDEF/",
            "https://www.tiktok.com/@someone/video/7312345678901234567",
            "https://www.reddit.com/r/videos/comments/abc123/title/",
            "https://x.com/user/status/1790000000000000000",
            "https://twitter.com/user/status/1790000000000000000",
            "https://vm.tiktok.com/ZMabcdef/",
        ).forEach {
            assertTrue(it, VideoSites.isVideoSite(it))
            assertEquals(it, DownloadSource.YOUTUBE, LinkParser.sourceFor(it))
        }
        assertTrue(VideoSites.isVideoPage("https://www.instagram.com/p/C8abcDEF/"))
        assertFalse(VideoSites.isVideoPage("https://www.instagram.com/"))
        assertFalse(VideoSites.isVideoPage("https://x.com/user"))
        // A look-alike domain is someone else's site.
        assertFalse(VideoSites.isVideoSite("https://notinstagram.com/reel/x"))
        assertEquals(DownloadSource.TORRENT, LinkParser.sourceFor("https://archive.org/download/a/a_archive.torrent"))
        // A file on one of these hosts is still a plain download.
        assertEquals(DownloadSource.HTTP, LinkParser.sourceFor("https://i.redd.it/abc.jpg"))
        assertEquals(DownloadSource.HTTP, LinkParser.sourceFor("https://example.com/a.zip"))
    }

    @Test
    fun aSocialPostKeepsItsOwnPageNotAYouTubeOne() {
        val tiktok = parseYouTubeListing(
            """{"_type":"video","id":"7312345678901234567","title":"t","webpage_url":"https://www.tiktok.com/@a/video/7312345678901234567"}"""
        )!!.entries.single()
        assertEquals("https://www.tiktok.com/@a/video/7312345678901234567", tiktok.url)
        val yt = parseYouTubeListing("""{"_type":"video","id":"KPh2Efv66Aw","title":"t","webpage_url":"https://www.youtube.com/watch?v=KPh2Efv66Aw"}""")!!
        assertEquals("https://www.youtube.com/watch?v=KPh2Efv66Aw", yt.entries.single().url)
    }

    @Test
    fun codeclessPlainFilesAreOneFileWithSoundAndPortraitIsShortEdge() {
        // X's shape: plain mp4s with no codecs, a portrait picture, no size but a bitrate.
        val formats = parseStreamFormats(
            """{"duration":10,"formats":[
              {"format_id":"hls-1","ext":"mp4","protocol":"m3u8_native","width":720,"height":1280,"tbr":900},
              {"format_id":"http-1","ext":"mp4","protocol":"https","width":720,"height":1280,"tbr":800},
              {"format_id":"sb0","ext":"mhtml","protocol":"mhtml","vcodec":"none","acodec":"none"}]}"""
        )
        val file = formats.single()
        assertEquals("http-1", file.formatId)
        assertTrue(file.hasVideo && file.hasAudio)
        assertEquals(720, file.height)
        assertEquals(1_000_000L, file.sizeBytes)
        assertEquals(null, chooseStream(formats, 720, emptyList())!!.audio)
        assertTrue(VideoSites.explain("No video could be found in this tweet; log in").contains("no video"))
    }

    @Test
    fun refusalsArePlainAndUnknownOnesPassThrough() {
        assertTrue(VideoSites.explain("[Instagram] x: Requested content is not available, rate-limit reached or login required").contains("signed-in"))
        assertTrue(VideoSites.explain("Unsupported URL: https://a.b/c").contains("browser"))
        assertEquals("boom", VideoSites.explain("boom"))
    }
}
