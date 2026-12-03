package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsBackupTest {
    @Test
    fun roundTripsMultilineValuesAndDropsSecrets() {
        val entries = listOf(
            SettingsBackup.Entry('s', "advanced", "a=1\nb=2\\x"),
            SettingsBackup.Entry('i', "max", "3"),
            SettingsBackup.Entry('s', "assistant_api_key", "sk-123"),
            SettingsBackup.Entry('s', "site_cookie", "c")
        )
        val back = SettingsBackup.decode(SettingsBackup.encode(entries))!!
        assertEquals(listOf(entries[0], entries[1]), back)
    }

    @Test
    fun indexerKeysStayOutAndComeBackFromThisInstall() {
        val mine = "J | http://h/api?apikey=SECRET1&x=1\nP | http://p/api | SECRET2"
        val saved = SettingsBackup.stripIndexerKeys(mine)
        assertEquals("J | http://h/api?x=1\nP | http://p/api", saved)
        assertEquals(mine, SettingsBackup.restoreIndexerKeys(saved, mine))
        assertEquals(saved, SettingsBackup.restoreIndexerKeys(saved, ""))
    }

    @Test
    fun refusesOtherFilesAndSkipsBrokenLines() {
        assertNull(SettingsBackup.decode("hello"))
        assertEquals(1, SettingsBackup.decode("1dm-backup v1\nbroken\nb|x|true")!!.size)
        assertEquals(0, SettingsBackup.decode("1dm-backup v1\nz|x|1")!!.size)
    }
}
