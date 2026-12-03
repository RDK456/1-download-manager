package com.downloadhub.core

import java.io.File

/**
 * The few lines shown once after an update. Not after a fresh install: someone who just
 * installed has nothing to compare against.
 */
object WhatsNew {
    /** Edit with each release: plain sentences, the change a person would notice. */
    val HIGHLIGHTS = listOf(
        "The app is now called Open Download Manager (ODM), with a new icon.",
        "Files found in the browser list biggest first and keep their original titles.",
        "Paste an Instagram, TikTok, Reddit or X link: pick a video quality or audio only.",
        "Over 50 video sites read the same way, with plain reasons when one refuses.",
        "The PC browser now matches the phone: tabs, history, bookmarks, ad blocking and pop-up control.",
        "Search settings by typing what you're looking for."
    )

    /** Whether to show the sheet now; records [current] either way, so it shows once. */
    fun dueOnce(seenFile: File, current: String, upgraded: Boolean = false): Boolean {
        val seen = runCatching { seenFile.readText().trim() }.getOrNull()
        if (seen != current) runCatching { seenFile.parentFile?.mkdirs(); seenFile.writeText(current) }
        // [upgraded] covers installs from before the marker was written.
        return seen != current && (!seen.isNullOrBlank() || upgraded)
    }
}
