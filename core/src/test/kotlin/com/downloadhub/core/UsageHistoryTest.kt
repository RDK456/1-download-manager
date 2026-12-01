package com.downloadhub.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageHistoryTest {
    private fun sample(bytes: Long, running: Boolean = true, speed: Long = 0) =
        UsageHistory.Sample("a", bytes, speed, running)

    @Test
    fun countsOnlyBytesThatArrivedWhileRunningAndSurvivesAReload() {
        val file = File.createTempFile("usage", ".txt").apply { delete(); deleteOnExit() }
        val usage = UsageHistory(file)
        usage.observe(listOf(sample(500, running = false)), 100, 0)   // already on disk
        usage.observe(listOf(sample(500, speed = 40)), 100, 1_000)    // resumed
        usage.observe(listOf(sample(800, speed = 90)), 100, 2_000)
        usage.observe(listOf(sample(100, speed = 10)), 100, 3_000)    // restarted from less
        usage.observe(listOf(sample(150, running = false)), 100, 4_000) // finished

        val reloaded = UsageHistory(file).recent(101, 3)
        assertEquals(listOf(101L, 100L, 99L), reloaded.map { it.epochDay })
        assertEquals(listOf(0L, 350L, 0L), reloaded.map { it.bytes })
        assertEquals(90L, reloaded[1].peakSpeed)
    }

    @Test
    fun meteredBytesCountOnceEvenForAFileNeverSeenRunning() {
        val file = File.createTempFile("usage", ".txt").apply { delete(); deleteOnExit() }
        val usage = UsageHistory(file)
        fun metered(bytes: Long, running: Boolean) = UsageHistory.Sample("a", bytes, 0, running, metered = true)
        usage.observe(listOf(metered(0, running = false)), 100, 0, meterTotal = 0)
        usage.observe(listOf(metered(900, running = false)), 100, 1_000, meterTotal = 900) // started and ended unseen
        usage.observe(listOf(metered(900, running = true)), 100, 2_000, meterTotal = 900)
        usage.observe(listOf(metered(5_000, running = true)), 100, 3_000, meterTotal = 1_000) // a re-check
        assertEquals(1_000L, usage.recent(100, 1).single().bytes)
    }

    @Test
    fun anEnginesOwnTotalIsAddedOnceAndStartsAgainWhenItDrops() {
        val before = NetworkMeter.bytes
        listOf(100L, 250L, 250L, 40L).forEach { NetworkMeter.addTotal("meter-test", it) }
        assertEquals(290L, NetworkMeter.bytes - before)
    }

    @Test
    fun oldDaysAreDropped() {
        val file = File.createTempFile("usage", ".txt").apply { deleteOnExit(); writeText("1 5 5\njunk line\n") }
        UsageHistory(file).observe(listOf(sample(0, speed = 1)), 500, 10_000)
        assertEquals("500 0 1", file.readText())
    }
}
