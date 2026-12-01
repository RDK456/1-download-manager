package com.downloadhub.app.download

import java.util.concurrent.ConcurrentHashMap

/**
 * Which downloads are waiting for a worker or held by one, so none is handed out twice.
 *
 * A download often asks to go round again while its worker still holds it: an automatic
 * retry, a refreshed link, a start time not yet reached, a full queue. Such a request is
 * kept and honoured when the worker lets go. Dropping it left the row "Queued" for ever.
 */
class WaitingIds {
    private val held = ConcurrentHashMap.newKeySet<String>()
    private val again = ConcurrentHashMap.newKeySet<String>()

    /** True when [id] should be sent to the workers now. */
    @Synchronized
    fun offer(id: String): Boolean {
        if (held.add(id)) return true
        again.add(id)
        return false
    }

    /** The worker is done with [id]. True when it asked to go round again: offer it anew. */
    @Synchronized
    fun release(id: String): Boolean {
        held.remove(id)
        return again.remove(id)
    }

    /** Forgets [id] altogether: it was cancelled or deleted. */
    @Synchronized
    fun drop(id: String) {
        held.remove(id)
        again.remove(id)
    }

    fun isEmpty(): Boolean = held.isEmpty()
}
