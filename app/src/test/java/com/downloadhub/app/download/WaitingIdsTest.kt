package com.downloadhub.app.download

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitingIdsTest {
    @Test
    fun aRetryAskedForWhileAWorkerHoldsTheDownloadIsNotLost() {
        val ids = WaitingIds()
        assertTrue(ids.offer("a"))
        assertFalse(ids.offer("a")) // the retry, from inside the worker
        assertTrue(ids.release("a"))
        assertTrue(ids.offer("a"))
        assertFalse(ids.release("a"))
        assertTrue(ids.isEmpty())
    }

    @Test
    fun aDroppedDownloadDoesNotComeBack() {
        val ids = WaitingIds()
        ids.offer("a")
        ids.offer("a")
        ids.drop("a")
        assertFalse(ids.release("a"))
        assertTrue(ids.isEmpty())
    }
}
