package com.downloadhub.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitlesTest {
    @Test
    fun readsTitleAndYearAndRefusesEpisodes() {
        assertEquals(SubtitleQuery("Inception", 2010), Subtitles.queryFor("Inception.2010.1080p.BluRay.x264-GRP.mkv"))
        assertEquals(SubtitleQuery("The Matrix", null), Subtitles.queryFor("The Matrix 720p BRRip.mp4"))
        assertNull(Subtitles.queryFor("Show.Name.S02E05.720p.mkv"))
        assertNull(Subtitles.queryFor(".mkv"))
    }

    @Test
    fun picksTheMatchingTitleAndYear() {
        val json = """[{"movie":"Dune 1984","imdb":"tt0087182"},{"movie":"Dune 2021","imdb":"tt1160419"}]"""
        assertEquals("tt1160419", Subtitles.pickImdb(json, SubtitleQuery("Dune", 2021)))
        assertEquals("tt0087182", Subtitles.pickImdb(json, SubtitleQuery("Dune", 1984)))
        assertNull(Subtitles.pickImdb(json, SubtitleQuery("Arrival", null)))
    }

    private val page = """<table><tbody>
<tr data-id="1"><td class="rating-cell"><span class="label">44</span></td>
<td class="flag-cell"><span class="sub-lang">English</span></td>
<td><a href="/subtitles/inc-en-1"><span class="text-muted">subtitle</span> Inception.2010.720p.BluRay<br />Other.Name</a></td></tr>
<tr data-id="2"><td class="rating-cell"><span class="label">9</span></td>
<td class="flag-cell"><span class="sub-lang">English</span></td>
<td><a href="/subtitles/inc-en-2"><span class="text-muted">subtitle</span> Something.Else.SDH</a></td></tr>
<tr data-id="3"><td class="flag-cell"><span class="sub-lang">French</span></td>
<td><a href="/subtitles/inc-fr-3"><span class="text-muted">subtitle</span> Inception.2010</a></td></tr>
</tbody></table>"""

    @Test
    fun parsesAndRanksRows() {
        val rows = Subtitles.parseRows(page)
        assertEquals(3, rows.size)
        assertEquals("Inception.2010.720p.BluRay", rows[0].releaseName)
        assertEquals(44, rows[0].rating)
        val ranked = Subtitles.rank(rows, "english", "Inception.2010.720p.BluRay.mkv")
        assertEquals(listOf("/subtitles/inc-en-1", "/subtitles/inc-en-2"), ranked.map { it.path })
    }

    @Test
    fun findsTheDownloadLinkAndUnzipsTheSubtitle() {
        assertEquals("/d/x.zip", Subtitles.parseDownloadPath("""<a class="btn download-subtitle" href="/d/x.zip">"""))
        val zip = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { z ->
                z.putNextEntry(ZipEntry("readme.txt")); z.write(1); z.closeEntry()
                z.putNextEntry(ZipEntry("a.srt")); z.write("1\n".toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val found = Subtitles.firstSubtitle(zip)!!
        assertEquals("srt", found.second)
        assertEquals("1\n", String(found.first))
    }
}
