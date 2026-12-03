package com.downloadhub.desktop

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class AppFolderTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `old data is moved once by the app and left alone by a dev run`() {
        val base = temp.root
        File(base, "1DownloadManager").mkdirs()
        File(base, "1DownloadManager/settings.json").writeText("kept")
        File(base, "ODM/cache").mkdirs()

        assertEquals("1DownloadManager", appFolder(base, "settings.json", move = false).name)

        val moved = appFolder(base, "settings.json", move = true)
        assertEquals("ODM", moved.name)
        assertEquals("kept", File(moved, "settings.json").readText())
        // The real junction: paths saved under the old name still open the same files.
        assertEquals("kept", File(base, "1DownloadManager/settings.json").readText())
        assertEquals(moved, appFolder(base, "settings.json", move = true))
    }

    @Test
    fun `a new setup uses the new name`() {
        assertEquals("ODM", appFolder(temp.root, "settings.json", move = true).name)
    }
}
