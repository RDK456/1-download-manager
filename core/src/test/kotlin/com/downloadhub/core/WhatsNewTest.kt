package com.downloadhub.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WhatsNewTest {
    @Test
    fun showsOnceAfterAnUpdateAndNeverOnAFreshInstall() {
        val file = File.createTempFile("seen", ".txt").apply { delete() }
        assertFalse(WhatsNew.dueOnce(file, "2.2.30")) // fresh install
        assertFalse(WhatsNew.dueOnce(file, "2.2.30"))
        assertTrue(WhatsNew.dueOnce(file, "2.2.31")) // updated
        assertFalse(WhatsNew.dueOnce(file, "2.2.31")) // only once
        file.delete()
        assertTrue(WhatsNew.dueOnce(file, "2.2.31", upgraded = true)) // from before the marker
        file.delete()
    }
}
