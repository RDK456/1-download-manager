package com.downloadhub.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchesTest {
    private fun result(hash: String, source: String = "nyaa") =
        SearchResult(hash, "Name $hash", 1, 1, 0, source, "magnet:?xt=urn:btih:$hash")

    @Test
    fun firstReadIsSilentThenOnlyNewSafeResults() {
        val old = result("a")
        assertEquals(emptyList<SearchResult>(), Watches.fresh(emptySet(), "dune", listOf(old)))
        val seen = setOf(Watches.key("dune", old))
        val new = result("b")
        val risky = result("c", "thepiratebay")
        assertEquals(listOf(new), Watches.fresh(seen, "dune", listOf(old, new, risky)))
    }
}
