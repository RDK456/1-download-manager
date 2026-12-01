package com.downloadhub.desktop

import java.awt.GraphicsEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeFalse
import org.junit.Test

class HiddenFrameSpinTest {
    @Test
    fun aHiddenFrameIsNotLeftWaitingToBePainted() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val frame = java.awt.Frame().apply { addNotify() }
        try {
            Thread.sleep(500)
            // Empty on a Windows build without the fault, which passes just the same.
            HiddenFrameSpin.stuck().forEach(HiddenFrameSpin::cure)
            Thread.sleep(500)
            assertEquals(emptySet<Any>(), HiddenFrameSpin.stuck())
            assertFalse(frame.isVisible)
        } finally {
            frame.dispose()
        }
    }
}
