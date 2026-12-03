package com.downloadhub.core

/** A watch is a saved search that is asked again in the background and reports new releases. */
object Watches {
    /**
     * The results of [query] to tell the user about, given the `query<TAB>hash` lines already
     * seen. Nothing on a watch's first read, and never a risky source: nobody is there to
     * be asked about it.
     */
    fun fresh(seen: Set<String>, query: String, results: List<SearchResult>): List<SearchResult> {
        if (seen.none { it.startsWith("$query\t") }) return emptyList()
        return results.filter { key(query, it) !in seen && !RiskySources.isRisky(it) }
    }

    fun key(query: String, result: SearchResult): String = "$query\t${result.infoHash}"
}
