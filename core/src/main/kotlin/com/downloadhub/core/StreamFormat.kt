package com.downloadhub.core

/**
 * One downloadable stream, as the site actually offers it.
 *
 * This is a reading of what exists, not a menu of intentions. Every field comes from the
 * extractor's own description of a format, and the size is the real one it reported - so a
 * row in a list of these says what the user will get and what it will cost, which is the
 * only honest version of a quality chooser.
 */
data class StreamFormat(
    val formatId: String,
    val ext: String,
    /** Pixel height, or null for an audio-only format. */
    val height: Int?,
    val fps: Int?,
    val videoCodec: String?,
    val audioCodec: String?,
    /** Bytes, or null when the extractor did not know. Zero is not the same as unknown. */
    val sizeBytes: Long?,
    val totalBitrate: Int?,
    val note: String? = null,
    /** The file's own address, when it is one plain file rather than a manifest. */
    val url: String? = null
) {
    val hasVideo: Boolean get() = videoCodec != null && videoCodec != "none"
    val hasAudio: Boolean get() = audioCodec != null && audioCodec != "none"

    /**
     * True when this stream is video on its own and has to be muxed with an audio stream
     * before it is a watchable file.
     *
     * This is the normal case on YouTube today, not the exception. Four videos checked
     * offered 48, 24, 53 and 44 formats between them and **not one** had both an audio and
     * a video stream, so every quality is two downloads and a merge. A chooser that did not
     * say so would be offering a file the user cannot play.
     */
    val needsMerge: Boolean get() = hasVideo && !hasAudio

    /** "1080p" where there is a height, and whatever the extractor called it where not. */
    val qualityLabel: String
        get() = when {
            height != null -> "${height}p"
            hasVideo -> "Video"
            hasAudio -> note?.takeIf { it.isNotBlank() } ?: "Audio"
            else -> note?.takeIf { it.isNotBlank() } ?: ext
        }

    /** "1080p60" where the frame rate is worth saying, which is a real quality difference. */
    val fullLabel: String
        get() {
            val base = qualityLabel
            return if (hasVideo && fps != null && fps >= 50) "$base${fps}" else base
        }

    /**
     * The label people actually use: 4K, 2K, 1080p, 720p, 480p.
     *
     * A row reading "1772p" is the pixel height of a 3840-wide video, and it tells
     * nobody anything they can compare against another row. The real heights on
     * offer are 1772, 1182, 886, 590 and 394 on one video - all of them near a
     * familiar rung but none of them on it - because the site scales to the source
     * rather than to a menu. So each height is rounded to the rung it belongs to,
     * and the exact height stays available beside it.
     *
     * Nearest rung by threshold, not by nearest number: 1182 is 102 from 1080 and
     * 258 from 1440, but "1080p" is what a 1182-line video is called, and rounding
     * arithmetic would call it 2K.
     */
    val tierLabel: String
        get() {
            val h = height ?: return qualityLabel
            return when {
                h >= 1600 -> "4K"
                h >= 1200 -> "2K"
                h >= 1000 -> "1080p"
                h >= 700 -> "720p"
                h >= 450 -> "480p"
                h >= 300 -> "360p"
                h >= 200 -> "240p"
                else -> "144p"
            }
        }

    /** The tier, plus the exact height where it is not one people say out loud. */
    val displayLabel: String
        get() {
            val h = height ?: return tierLabel
            val tier = tierLabel
            val exact = "${h}p"
            return if (tier == exact || tier == "4K" || tier == "2K") tier else "$tier ($exact)"
        }

    /** True when the two streams are separately downloadable and must be joined. */
    val isAudioOnly: Boolean get() = hasAudio && !hasVideo
}

/**
 * Reads the extractor's format list.
 *
 * Takes the JSON it printed rather than the human-readable table, because the table rounds
 * the sizes - "120.53MiB" - and this exists so a user can be told the real number.
 *
 * A format with no size is kept, not dropped. It is shown with the size unknown, which is
 * true; dropping it would hide a 4K option because the extractor did not estimate, which is
 * not.
 */
fun parseStreamFormats(json: String): List<StreamFormat> {
    val root = runCatching { parseJson(json) }.getOrElse { return emptyList() }
    val duration = root.number("duration").takeIf { it > 0L }
    return tidyFormats(root.array("formats").mapNotNull { row ->
        readStreamFormat(
            formatId = row.string("format_id"),
            ext = row.string("ext"),
            width = row.number("width").toInt(),
            height = row.number("height").toInt(),
            fps = row.number("fps").toInt(),
            vcodec = row.string("vcodec"),
            acodec = row.string("acodec"),
            manifest = row.string("protocol").orEmpty().let { "m3u8" in it || "dash" in it || it == "mhtml" },
            size = row.number("filesize"),
            sizeApprox = row.number("filesize_approx"),
            kbps = row.number("tbr").toInt(),
            durationSec = duration,
            note = row.string("format_note"),
            url = row.string("url")
        )
    })
}

/**
 * Drops plain files of unknown size when the same post also lists sized ones: Instagram
 * lists its reel both ways, and an unlabelled row beside 1080p only confuses the choice.
 */
fun tidyFormats(all: List<StreamFormat>): List<StreamFormat> =
    if (all.any { it.hasVideo && it.height != null }) all.filterNot { it.hasVideo && it.height == null } else all

/**
 * One format, from either platform's reading of the extractor.
 *
 * Three things a plain reading gets wrong on social sites:
 * - X and Instagram's plain files report no codec at all, yet they are one file with picture
 *   and sound. Unknown codecs on a plain video container count as both, not as neither.
 * - A phone video is 720x1280; it is a 720p video, so the quality is the short edge.
 * - Most of them give no size, but a bitrate and a length do: their product is a fair estimate.
 *
 * Null for a storyboard, a manifest with no codecs, or anything with no id.
 */
fun readStreamFormat(
    formatId: String?,
    ext: String?,
    width: Int,
    height: Int,
    fps: Int,
    vcodec: String?,
    acodec: String?,
    manifest: Boolean,
    size: Long,
    sizeApprox: Long,
    kbps: Int,
    durationSec: Long?,
    note: String?,
    url: String? = null
): StreamFormat? {
    val id = formatId?.takeIf { it.isNotBlank() } ?: return null
    val container = ext.orEmpty()
    val unknown = vcodec.isNullOrBlank() && acodec.isNullOrBlank()
    val single = unknown && !manifest && container in PLAIN_VIDEO
    val video = if (single) "unknown" else vcodec?.takeIf { it.isNotBlank() && it != "none" }
    val audio = if (single) "unknown" else acodec?.takeIf { it.isNotBlank() && it != "none" }
    if (video == null && audio == null) return null
    val edge = if (width > 0 && height > 0) minOf(width, height) else height
    val estimate = if (kbps > 0 && durationSec != null) kbps * 1000L * durationSec / 8 else null
    return StreamFormat(
        formatId = id,
        ext = container,
        height = edge.takeIf { it > 0 && video != null },
        fps = fps.takeIf { it > 0 },
        videoCodec = video,
        audioCodec = audio,
        // The site's exact figure, then its estimate, then bitrate x length. Unknown stays null.
        sizeBytes = size.takeIf { it > 0L } ?: sizeApprox.takeIf { it > 0L } ?: estimate,
        totalBitrate = kbps.takeIf { it > 0 },
        note = note,
        url = url?.takeIf { !manifest && it.startsWith("https://") }
    )
}

/**
 * Asks the server how big each file is, for the formats the extractor gave no size.
 *
 * Instagram lists bitrates but no length, so neither a size nor an estimate exists until
 * someone asks: one HEAD request per row, all at once, a few seconds at most.
 */
fun fillUnknownSizes(formats: List<StreamFormat>, timeoutMs: Int = 5000): List<StreamFormat> {
    val wanted = formats.filter { it.sizeBytes == null && it.url != null }
    if (wanted.isEmpty()) return formats
    val pool = java.util.concurrent.Executors.newFixedThreadPool(minOf(8, wanted.size))
    try {
        val found = wanted.associate { f ->
            f.formatId to pool.submit<Long?> {
                runCatching {
                    val c = java.net.URI(f.url!!).toURL().openConnection() as java.net.HttpURLConnection
                    c.requestMethod = "HEAD"
                    c.connectTimeout = timeoutMs
                    c.readTimeout = timeoutMs
                    c.setRequestProperty("User-Agent", "Mozilla/5.0")
                    try { c.contentLengthLong.takeIf { c.responseCode in 200..299 && it > 0 } } finally { c.disconnect() }
                }.getOrNull()
            }
        }
        return formats.map { f ->
            val size = found[f.formatId]?.let { runCatching { it.get(timeoutMs * 2L, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull() }
            if (size != null) f.copy(sizeBytes = size) else f
        }
    } finally {
        pool.shutdownNow()
    }
}

private val PLAIN_VIDEO = setOf("mp4", "m4v", "webm", "mov")

/**
 * The video qualities worth offering, best first, one row per height.
 *
 * One row per height because a list of every container and codec is a list of forty rows
 * that differ in ways nobody choosing a download cares about. The best of each height is
 * kept - the highest frame rate, then the largest - so 1080p60 is the row and 1080p30 is not
 * a second row competing with it.
 */
fun offerVideoFormats(formats: List<StreamFormat>): List<StreamFormat> =
    formats.filter { it.hasVideo }
        .groupBy { it.height }
        .mapNotNull { (_, group) -> group.maxWithOrNull(compareBy({ it.fps ?: 0 }, { it.sizeBytes ?: 0L })) }
        .sortedByDescending { it.height ?: 0 }

/**
 * Every video row worth showing: exact duplicates dropped, artefacts removed.
 *
 * Listing the raw formats is what makes a 4K row visible at all - grouping to
 * one row per height is how a 4K option once hid behind a 1080p row. But a real
 * extraction also carries rows that are not streams: on one video, five rows at
 * five different heights all reported **3.34 MB**, which no video is. Those are
 * previews or duplicates sharing a height with the real stream.
 *
 * So exact duplicates go first (same id, container, height, frame rate and
 * codec is one format listed twice), then anything under [SHARE_FLOOR] of the
 * largest size at its own height. A row that small is not a worse version of
 * the same quality - at 3.34 MB against 334 MB it is a different thing wearing
 * that row's label.
 *
 * A floor rather than a cutoff because the sizes are the extractor's estimates
 * and some are absent: an unknown size is kept, since unknown is not small.
 */
fun offerVideoRows(all: List<StreamFormat>): List<StreamFormat> {
    val videos = all.filter { it.hasVideo }
    val distinct = videos.distinctBy {
        listOf(it.formatId, it.ext, it.height, it.fps, it.videoCodec)
    }
    val largestAtHeight = videos
        .filter { it.sizeBytes != null }
        .groupBy { it.height }
        .mapValues { (_, group) -> group.mapNotNull { it.sizeBytes }.max() }
    return distinct
        .filter { row ->
            val size = row.sizeBytes ?: return@filter true
            val largest = largestAtHeight[row.height] ?: return@filter true
            size >= (largest * SHARE_FLOOR).toLong()
        }
        .sortedWith(
            compareByDescending<StreamFormat> { it.height ?: 0 }
                .thenByDescending { it.sizeBytes ?: 0L }
        )
}

/**
 * Every audio-only row, best by bitrate first.
 *
 * Kept beside [offerVideoRows] because the single-video chooser lists both raw
 * and grouped at once, and the two must agree on what "raw but sane" means.
 */
fun offerAudioRows(all: List<StreamFormat>): List<StreamFormat> =
    all.filter { it.isAudioOnly }
        .distinctBy { listOf(it.formatId, it.ext) }
        .sortedWith(
            compareByDescending<StreamFormat> { it.totalBitrate ?: 0 }
                .thenByDescending { it.sizeBytes ?: 0L }
        )

/** A row below this share of the largest at its height is not the stream. */
private const val SHARE_FLOOR = 0.10

/**
 * The audio qualities worth offering, best first.
 *
 * By bitrate, because for audio that is the whole quality difference, and the bitrate is
 * reported. A lossy codec and an AAC one are the same thing to a listener if the numbers
 * are the same, and the numbers are not.
 */
fun offerAudioFormats(formats: List<StreamFormat>): List<StreamFormat> =
    formats.filter { it.isAudioOnly }
        .sortedWith(
            compareByDescending<StreamFormat> { it.totalBitrate ?: 0 }
                .thenByDescending { it.sizeBytes ?: 0L }
        )
        .distinctBy { it.ext }

/**
 * The format pair for a chosen video quality, or null when the height is not offered.
 *
 * A pair rather than a selector string, so the caller can see what it is committing to -
 * and can say so in the dialog - before asking the extractor for it.
 */
data class StreamChoice(
    val video: StreamFormat,
    val audio: StreamFormat?
) {
    /** The bytes actually transferred: both streams, because both are fetched. */
    val totalBytes: Long
        get() = (video.sizeBytes ?: 0L) + (audio?.sizeBytes ?: 0L)

    /** Whether the two have to be joined, which is the normal case. */
    val needsMerge: Boolean get() = audio != null
}

/**
 * Pairs a video quality with the best audio stream, which is what actually gets downloaded.
 *
 * The audio is chosen by bitrate and nothing else, because it is not a choice the user was
 * offered: nobody picks which audio stream goes with their 1080p video, and asking would be
 * a question about an implementation detail.
 */
fun chooseStream(
    formats: List<StreamFormat>,
    height: Int,
    audio: List<StreamFormat> = offerAudioFormats(formats)
): StreamChoice? {
    val video = formats.filter { it.hasVideo && it.height == height }
        .maxWithOrNull(compareBy({ it.fps ?: 0 }, { it.sizeBytes ?: 0L })) ?: return null
    // A file that already has sound needs nothing joined to it.
    return StreamChoice(video, if (video.hasAudio) null else audio.firstOrNull())
}

/** The best audio-only download on offer, or null when there is none. */
fun bestAudioOnly(formats: List<StreamFormat>): StreamFormat? = offerAudioFormats(formats).firstOrNull()

/**
 * Whether any format can be downloaded as one file.
 *
 * It exists to be asserted in a test, because it is a fact about YouTube that changes
 * silently and that several pieces of this code were written assuming was true. When it goes
 * back to being true, the fallback paths become worth having again; until then they are
 * dead code pretending to be a safety net.
 */
fun hasAnyProgressiveFormat(formats: List<StreamFormat>): Boolean =
    formats.any { it.hasVideo && it.hasAudio }
