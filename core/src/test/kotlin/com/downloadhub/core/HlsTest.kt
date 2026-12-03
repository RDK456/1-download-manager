package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsTest {
    @Test
    fun masterVariantsBestFirst() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,AVERAGE-BANDWIDTH=700000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            https://cdn.example/hi.m3u8
        """.trimIndent()
        val v = Hls.variants(master, "https://site.example/video/master.m3u8")!!
        assertEquals(1080, v[0].height)
        assertEquals("https://site.example/video/low/index.m3u8", v[1].url)
        assertEquals(800000L, v[1].bandwidth)
        val media = "#EXTM3U\n#EXTINF:4.5,\na.ts\n#EXTINF:5.5,\nb.ts"
        assertNull(Hls.variants(media, "https://x/y.m3u8"))
        assertEquals(10.0, Hls.duration(media), 0.001)
    }
}
