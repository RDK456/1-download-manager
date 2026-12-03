package com.downloadhub.core

/**
 * A settings backup as plain text: a header line, then one `type|key|value` line per setting.
 *
 * Types are `s` string, `i` int, `l` long, `b` boolean, `f` float, `m` string set. Values
 * escape backslash and newline, so a multi-line setting survives. Keys that look like
 * secrets never enter the file, so a backup is safe to keep in cloud storage.
 */
object SettingsBackup {
    const val HEADER = "1dm-backup v1"
    private val SECRET_MARKERS = listOf("password", "token", "secret", "cookie", "apikey", "api_key")

    data class Entry(val type: Char, val key: String, val value: String)

    fun isSecret(key: String): Boolean = SECRET_MARKERS.any { key.contains(it, ignoreCase = true) }

    private val KEY_PARAM = Regex("""(?i)([?&])(apikey|api_key|passkey|token)=[^&\s|]*&?""")

    /** The indexer list (`Name | URL | key` lines) with every key taken out, for a backup. */
    fun stripIndexerKeys(text: String): String = text.lines().joinToString("\n") { line ->
        val parts = line.split('|').map { it.trim() }
        if (parts.size < 2) line.trim()
        else parts[0] + " | " + parts[1].replace(KEY_PARAM, "$1").trimEnd('?', '&')
    }

    /** A restored list gets its keys back from [current] wherever the same indexer is already set up. */
    fun restoreIndexerKeys(restored: String, current: String): String {
        val known = current.lines().associateBy { stripIndexerKeys(it) }
        return restored.lines().joinToString("\n") { known[stripIndexerKeys(it)] ?: it }
    }

    private fun esc(v: String) = v.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "")

    private fun unesc(v: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < v.length) {
            val c = v[i]
            if (c == '\\' && i + 1 < v.length) {
                out.append(if (v[i + 1] == 'n') '\n' else v[i + 1])
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    fun encode(entries: List<Entry>): String =
        (listOf(HEADER) + entries.filter { !isSecret(it.key) }.map { "${it.type}|${it.key}|${esc(it.value)}" })
            .joinToString("\n")

    /** The entries in [text], or null when it is not a backup this version understands. */
    fun decode(text: String): List<Entry>? {
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != HEADER) return null
        return lines.drop(1).mapNotNull { line ->
            val a = line.indexOf('|')
            val b = line.indexOf('|', a + 1)
            if (a != 1 || b < 0) return@mapNotNull null
            val key = line.substring(a + 1, b)
            if (isSecret(key)) return@mapNotNull null
            line[0].takeIf { it in "silbfm" }?.let { Entry(it, key, unesc(line.substring(b + 1))) }
        }
    }
}
