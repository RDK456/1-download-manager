package com.downloadhub.app.ui.browser

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.downloadhub.app.DownloadHubApplication
import com.downloadhub.app.data.model.DownloadCreateRequest
import com.downloadhub.app.data.model.DownloadSource
import com.downloadhub.app.download.DownloadService
import com.downloadhub.app.download.LinkParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** One file the browser asks the app to download. */
data class BrowserDownload(
    val url: String,
    val kind: String,
    val name: String? = null,
    val mime: String? = null,
    val cookies: String? = null,
    /** The page that asked for this file, which is the Referer its server checks. */
    val referer: String? = null
)

/**
 * Adds what the browser picked. Not exported, so only this app can reach it; it is how the
 * incognito process hands a download to the process that owns the database.
 */
class BrowserAddReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val urls = intent.getStringArrayListExtra(URLS) ?: return
        fun list(key: String) = intent.getStringArrayListExtra(key).orEmpty()
        val kinds = list(KINDS)
        val names = list(NAMES)
        val mimes = list(MIMES)
        val cookies = list(COOKIES)
        val referers = list(REFERERS)
        val referer = intent.getStringExtra(REFERER)
        val agent = intent.getStringExtra(AGENT)
        val quality = intent.getStringExtra(QUALITY)
        val app = context.applicationContext as DownloadHubApplication
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val added = urls.mapIndexedNotNull { i, url ->
                runCatching {
                    val stream = kinds.getOrNull(i) == "stream"
                    val created = app.container.repository.create(
                        DownloadCreateRequest(
                            // A stream is a playlist of parts; yt-dlp joins them.
                            source = if (stream) DownloadSource.YOUTUBE else LinkParser.sourceFor(url),
                            url = url,
                            fileName = names.getOrNull(i)?.ifBlank { null },
                            mimeType = mimes.getOrNull(i)?.ifBlank { null },
                            userAgent = agent,
                            quality = quality.takeIf { stream },
                            referer = referers.getOrNull(i)?.ifBlank { null } ?: referer
                        )
                    )
                    cookies.getOrNull(i)?.ifBlank { null }?.let {
                        app.container.database.downloadDao().updateRequest(
                            created.id, created.requestHeaders, it, null, null, System.currentTimeMillis()
                        )
                    }
                    created.id
                }.getOrNull()
            }
            if (added.isNotEmpty()) DownloadService.start(app, added)
            launch(Dispatchers.Main) {
                val text = if (added.size == urls.size) "Added to downloads" else "Added ${added.size} of ${urls.size}"
                Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
            }
            pending.finish()
        }
    }

    companion object {
        private const val URLS = "urls"
        private const val KINDS = "kinds"
        private const val NAMES = "names"
        private const val MIMES = "mimes"
        private const val COOKIES = "cookies"
        private const val REFERER = "referer"
        private const val REFERERS = "referers"
        private const val AGENT = "agent"
        private const val QUALITY = "quality"

        fun send(context: Context, files: List<BrowserDownload>, referer: String?, agent: String, quality: String?) {
            fun strings(pick: (BrowserDownload) -> String?) = ArrayList(files.map { pick(it).orEmpty() })
            context.sendBroadcast(
                Intent(context, BrowserAddReceiver::class.java)
                    .putStringArrayListExtra(URLS, strings { it.url })
                    .putStringArrayListExtra(KINDS, strings { it.kind })
                    .putStringArrayListExtra(NAMES, strings { it.name })
                    .putStringArrayListExtra(MIMES, strings { it.mime })
                    .putStringArrayListExtra(COOKIES, strings { it.cookies })
                    .putStringArrayListExtra(REFERERS, strings { it.referer })
                    .putExtra(REFERER, referer)
                    .putExtra(AGENT, agent)
                    .putExtra(QUALITY, quality)
            )
        }
    }
}
