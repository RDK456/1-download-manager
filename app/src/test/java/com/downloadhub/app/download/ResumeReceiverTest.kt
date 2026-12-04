package com.downloadhub.app.download

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeReceiverTest {
    @Test
    fun bootOnlyRequeuesFromAndroid15() {
        assertTrue(startsServiceAfter(Intent.ACTION_BOOT_COMPLETED, 34))
        assertFalse(startsServiceAfter(Intent.ACTION_BOOT_COMPLETED, 35))
        assertTrue(startsServiceAfter(Intent.ACTION_MY_PACKAGE_REPLACED, 37))
    }
}
