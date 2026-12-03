package com.downloadhub.app.ui.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.webkit.CookieManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Small pictures for the found-files list: an image itself, a video's poster, or a frame
 * from the video. Kept in memory only, so the incognito window leaves nothing on disk.
 */
internal class BrowserPreviews(private val browser: BrowserActivity) {
    private val memory = LruCache<String, ImageBitmap>(80)
    private val failed = mutableSetOf<String>()
    private val gate = Semaphore(3)

    /** [image] is a picture address; failing that, [video] gives a frame one second in. */
    suspend fun load(image: String?, video: String?, referer: String?, agent: String): ImageBitmap? {
        val key = image ?: video ?: return null
        memory.get(key)?.let { return it }
        if (key in failed) return null
        val bitmap = gate.withPermit {
            withContext(Dispatchers.IO) {
                runCatching { if (image != null) picture(image, referer, agent) else frame(video!!, referer, agent) }.getOrNull()
            }
        }
        if (bitmap == null) {
            failed += key
            return null
        }
        return bitmap.asImageBitmap().also { memory.put(key, it) }
    }

    private fun picture(url: String, referer: String?, agent: String): Bitmap? {
        val connection = browser.connect(url, "GET", agent, referer)
        try {
            if (connection.responseCode !in 200..299) return null
            if (connection.contentLengthLong > MAX_BYTES) return null
            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_BYTES) return null
                }
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally {
            connection.disconnect()
        }
    }

    private fun frame(url: String, referer: String?, agent: String): Bitmap? {
        val headers = buildMap {
            put("User-Agent", agent)
            referer?.takeIf { it.startsWith("http") }?.let { put("Referer", it) }
            CookieManager.getInstance().getCookie(url)?.let { put("Cookie", it) }
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(url, headers)
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val ratio = SIZE.toFloat() / maxOf(frame.width, frame.height)
            if (ratio >= 1f) frame
            else Bitmap.createScaledBitmap(frame, (frame.width * ratio).toInt().coerceAtLeast(1), (frame.height * ratio).toInt().coerceAtLeast(1), true)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private companion object {
        const val SIZE = 256
        const val MAX_BYTES = 12L * 1024 * 1024
    }
}
