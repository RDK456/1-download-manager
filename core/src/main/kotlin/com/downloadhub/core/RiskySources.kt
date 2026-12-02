package com.downloadhub.core

/**
 * Sources whose public uploads are often fakes or malware.
 *
 * A result is risky only when every source behind it is on the list: the same file also
 * listed by a vetted index is not a gamble. This is a warning, not a block; the user is
 * asked before adding, and the list is short on purpose so the warning keeps its meaning.
 */
object RiskySources {
    val ids: Set<String> = setOf("thepiratebay")

    fun isRisky(sourceIds: Collection<String>): Boolean =
        sourceIds.isNotEmpty() && sourceIds.all { it in ids }

    fun isRisky(result: SearchResult): Boolean = isRisky(listOf(result.source))
}
