package com.downloadhub.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Every byte the HTTP, FTP and torrent engines took off the network since the app started.
 * Counted where it arrives, so the download history does not depend on how often it looks.
 */
object NetworkMeter {
    private val received = AtomicLong()
    private val sessions = ConcurrentHashMap<String, Long>()

    val bytes: Long get() = received.get()

    fun add(count: Long) {
        if (count > 0) received.addAndGet(count)
    }

    /** For an engine that keeps its own running total per [key]; one that went down began again. */
    fun addTotal(key: String, total: Long) {
        sessions.compute(key) { _, before ->
            add(if (before == null || total < before) total else total - before)
            total
        }
    }
}
