package com.downloadhub.app.ui

import com.downloadhub.app.download.toCoreItem
import android.app.Application
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.downloadhub.app.DownloadHubApplication
import com.downloadhub.app.data.DownloadSettings
import com.downloadhub.app.data.local.DownloadEntity
import com.downloadhub.app.data.model.AppTheme
import com.downloadhub.app.data.model.AudioFormat
import com.downloadhub.app.data.model.DownloadCategory
import com.downloadhub.app.data.model.DownloadCreateRequest
import com.downloadhub.app.data.model.DownloadSource
import com.downloadhub.app.data.model.DownloadStatus
import com.downloadhub.app.data.model.MediaQuality
import com.downloadhub.app.data.model.ThemeMode
import com.downloadhub.app.download.DownloadService
import com.downloadhub.app.download.LinkParser
import com.downloadhub.app.download.MediaCandidate
import com.downloadhub.app.download.MediaKind
import com.downloadhub.app.download.PageScanState
import com.downloadhub.app.download.PageScanner
import com.downloadhub.app.download.AppPlaylistFetch
import com.downloadhub.app.download.YouTubeFormatListing
import com.downloadhub.app.download.youTubeVideoId
import com.downloadhub.core.LibraryKind
import com.downloadhub.core.YouTubeEntry
import com.downloadhub.app.update.YtDlpUpdateState
import com.downloadhub.app.update.compareVersions
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DownloadFilter {
    ALL,
    ACTIVE,
    COMPLETED
}

/** Per-tab counters shown in the summary band. */
data class TabSummary(
    val active: Int = 0,
    val paused: Int = 0,
    val completed: Int = 0,
    val total: Int = 0,
    val queued: Int = 0,
    /** Bytes per second across everything running, for the speed card. */
    val speed: Long = 0L
)

data class EditorSeed(
    val link: String,
    val source: DownloadSource,
    val fileName: String? = null,
    val category: DownloadCategory? = null,
    val userAgent: String? = null,
    val contentDisposition: String? = null,
    val quality: MediaQuality = MediaQuality.BEST,
    val audioFormat: AudioFormat = AudioFormat.M4A
)

sealed interface DownloadEvent {
    data class Message(val text: String) : DownloadEvent

    /** Rows were hidden for a delete that can still be undone; [ids] go back with undoDelete. */
    data class Deleted(val ids: List<String>, val text: String) : DownloadEvent

    /** A finished video or song was handed to the built-in player; show it. */
    data object OpenPlayer : DownloadEvent

    /** A pasted web page: open it in the built-in browser with its files listed. */
    data class Browse(val url: String) : DownloadEvent
}

/**
 * [saved] is the system's saved-state record for this screen. It survives the process being
 * killed in the background, so what the person was looking at (the open download, the add
 * sheet and what was in it, the search and filters) is still there when the app comes back.
 */
class DownloadViewModel(application: Application, private val saved: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(application) {
    private val app = application as DownloadHubApplication
    private val repository = app.container.repository
    private val settings = app.container.settings

    /** Shared artwork cache handed to the download cards. */
    val thumbnailCache = app.container.thumbnailCache

    // SharingStarted.Lazily, and this is the whole fix for a download list that
    // would appear and then vanish.
    //
    // WhileSubscribed(5_000) stops collecting the moment the last screen watching
    // the list goes away, and restarts it later with the *initial* value it was
    // given. For a list that initial value is empty, so navigating to another tab
    // and coming back after five seconds put an empty list on screen and left every
    // list derived from it - the torrent list, both tab summaries, the category
    // counts - showing nothing but their defaults until the database happened to
    // re-emit. The list came and went on its own, and only a restart cleared it.
    //
    // Lazily starts the collection on the first subscription and then keeps it, so
    // the last real list is held for as long as the screen exists. It costs nothing
    // to keep alive: Room's flow is an invalidation tracker that only re-queries
    // when the table actually changes.
    // Deletes waiting out their undo window. Their rows are hidden here, at the source of
    // every list, so nothing downstream shows a row that is about to go.
    private val pendingDeletes = com.downloadhub.app.ui.expressive.model.PendingDeletes()
    private val pausedForDelete = mutableSetOf<String>()
    private val _pendingIds = MutableStateFlow<Set<String>>(emptySet())

    // False until the database has answered once, so a list that is still loading can be
    // told apart from one that is empty.
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    val allDownloads: StateFlow<List<DownloadEntity>> = kotlinx.coroutines.flow.combine(
        repository.observeAll().onEach { _loaded.value = true },
        _pendingIds
    ) { list, pending -> if (pending.isEmpty()) list else list.filter { it.id !in pending } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val themeMode: StateFlow<ThemeMode> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.Lazily, ThemeMode.SYSTEM)
    val appTheme: StateFlow<AppTheme> = settings.appTheme
        .stateIn(viewModelScope, SharingStarted.Lazily, AppTheme.SIGNAL)
    val uiScale: StateFlow<Float> = settings.uiScale
        .stateIn(viewModelScope, SharingStarted.Lazily, 1f)
    fun setUiScale(scale: Float) {
        viewModelScope.launch { settings.setUiScale(scale) }
    }
    val downloadSettings: StateFlow<DownloadSettings> = settings.downloadSettings
        .stateIn(viewModelScope, SharingStarted.Lazily, DownloadSettings())
    val destinationTreeUri: StateFlow<String?> = settings.destinationTreeUri
        .stateIn(viewModelScope, SharingStarted.Lazily, null)
    private val _downloaderVersion = MutableStateFlow(
        app.container.youtubeDownloader.currentVersion() ?: "Bundled"
    )
    val downloaderVersion: StateFlow<String> = _downloaderVersion

    private val _ytdlpUpdate = MutableStateFlow<YtDlpUpdateState>(YtDlpUpdateState.Idle)
    val ytdlpUpdate: StateFlow<YtDlpUpdateState> = _ytdlpUpdate.asStateFlow()

    /**
     * Checks the yt-dlp release feed and installs a newer build without asking.
     *
     * This used to be a "Check for update" button followed by a second tap to
     * install, and the checking state flickered because both steps rewrote the
     * status row. One pass now owns the whole thing, so the row can only move
     * Idle -> Checking -> a settled result.
     *
     * It is throttled per day: yt-dlp releases often, and a network round trip on
     * every launch would be wasteful.
     */
    fun syncYtDlpInBackground() {
        if (_ytdlpUpdate.value is YtDlpUpdateState.Checking) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val last = settings.lastYtDlpCheck()
            if (now - last < YTDLP_CHECK_INTERVAL_MILLIS) return@launch

            _ytdlpUpdate.value = YtDlpUpdateState.Checking
            val installed = app.container.youtubeDownloader.currentVersion()
            val latest = runCatching {
                app.container.youtubeDownloader.latestStableVersion()
            }.getOrNull()

            if (latest.isNullOrBlank()) {
                // Do not mark the day as checked: a network blip should be retried
                // on the next launch rather than silently waiting a full day.
                _ytdlpUpdate.value = YtDlpUpdateState.Failed("Could not reach the yt-dlp release feed")
                return@launch
            }
            settings.markYtDlpCheck()

            if (compareVersions(latest, installed) <= 0) {
                _ytdlpUpdate.value = YtDlpUpdateState.UpToDate(installed)
                return@launch
            }

            // A newer release exists, so install it rather than asking.
            _ytdlpUpdate.value = YtDlpUpdateState.Updating(installed, latest)
            runCatching {
                app.container.youtubeDownloader.updateYtDlpIfNeeded(force = true)
            }.onSuccess { version ->
                val now2 = version ?: app.container.youtubeDownloader.currentVersion()
                _downloaderVersion.value = now2
                if (compareVersions(latest, now2) > 0) {
                    // The install did not take. Leave the target visible so the
                    // next launch retries instead of claiming success.
                    _ytdlpUpdate.value = YtDlpUpdateState.Available(now2, latest)
                } else {
                    _ytdlpUpdate.value = YtDlpUpdateState.UpToDate(now2)
                    _events.emit(DownloadEvent.Message("yt-dlp updated to $now2"))
                }
            }.onFailure { error ->
                _ytdlpUpdate.value = YtDlpUpdateState.Failed(
                    error.message ?: "yt-dlp update failed"
                )
            }
        }
    }

    /** Retries a failed check immediately; only offered when something went wrong. */
    fun retryYtDlpSync() {
        viewModelScope.launch { settings.markYtDlpCheck(0L) }
        _ytdlpUpdate.value = YtDlpUpdateState.Idle
        syncYtDlpInBackground()
    }

    private val query = MutableStateFlow(saved.get<String>(SAVED_QUERY).orEmpty())
    private val filter = MutableStateFlow(saved.get<String>(SAVED_FILTER).toEnum(DownloadFilter.ALL))
    private val categoryFilter = MutableStateFlow(saved.get<String>(SAVED_CATEGORY).toEnumOrNull<DownloadCategory>())
    private val kindFilter = MutableStateFlow(saved.get<String>(SAVED_KIND).toEnum(LibraryKind.ALL))
    private val _selectedId = MutableStateFlow(saved.get<String>(SAVED_SELECTED))
    private val _editorSeed = MutableStateFlow(
        if (saved.get<Boolean>(SAVED_EDITOR_OPEN) == true) {
            EditorSeed(
                link = saved.get<String>(SAVED_EDITOR_LINK).orEmpty(),
                source = saved.get<String>(SAVED_EDITOR_SOURCE).toEnum(DownloadSource.HTTP)
            )
        } else null
    )

    // Everything above is written to the saved-state record as it changes.
    init {
        viewModelScope.launch { query.collect { saved[SAVED_QUERY] = it } }
        viewModelScope.launch { filter.collect { saved[SAVED_FILTER] = it.name } }
        viewModelScope.launch { categoryFilter.collect { saved[SAVED_CATEGORY] = it?.name } }
        viewModelScope.launch { kindFilter.collect { saved[SAVED_KIND] = it.name } }
        viewModelScope.launch { _selectedId.collect { saved[SAVED_SELECTED] = it } }
        viewModelScope.launch {
            _editorSeed.collect { seed ->
                // A link that carries a login or a signed token is not written to the record.
                val keep = seed != null && com.downloadhub.app.ui.expressive.model.linkSafeToSave(seed.link)
                saved[SAVED_EDITOR_OPEN] = keep
                saved[SAVED_EDITOR_LINK] = if (keep) seed?.link else null
                saved[SAVED_EDITOR_SOURCE] = seed?.source?.name
            }
        }
    }
    private val _pageScan = MutableStateFlow<PageScanState>(PageScanState.Idle)
    private val _events = MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    val selectedId: StateFlow<String?> = _selectedId
    val editorSeed: StateFlow<EditorSeed?> = _editorSeed
    val pageScan: StateFlow<PageScanState> = _pageScan.asStateFlow()
    private val _torrentPreview = MutableStateFlow<TorrentPreview?>(null)
    /** The torrent waiting in the pre-download sheet, with its file list once known. */
    val torrentPreview: StateFlow<TorrentPreview?> = _torrentPreview.asStateFlow()
    val currentFilter: StateFlow<DownloadFilter> = filter
    val currentCategory: StateFlow<DownloadCategory?> = categoryFilter
    val currentKind: StateFlow<LibraryKind> = kindFilter
    val searchQuery: StateFlow<String> = query

    /**
     * The Downloads tab, narrowed to one kind of download.
     *
     * It used to draw a line through the whole list and show only what was not a
     * torrent, which left YouTube downloads and ordinary links in one list of
     * unrelated things. The kinds are now a filter with All as the default, so All
     * still means the entire queue - torrents included - and the Torrents tab beside
     * it is a shortcut rather than the only way to see one.
     */
    val visibleDownloads: StateFlow<List<DownloadEntity>> = combine(
        allDownloads,
        query,
        filter,
        categoryFilter,
        kindFilter
    ) { items, search, selectedFilter, selectedCategory, selectedKind ->
        val normalized = search.trim().lowercase()
        items.filter { item ->
            selectedKind.matches(item.source.name) &&
                matchesSearch(item, normalized) &&
                matchesStatus(item, selectedFilter) &&
                matchesCategory(item, selectedCategory)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val visibleTorrents: StateFlow<List<DownloadEntity>> = combine(
        allDownloads,
        query,
        filter,
        categoryFilter
    ) { items, search, selectedFilter, selectedCategory ->
        val normalized = search.trim().lowercase()
        items.filter { item ->
            item.source == DownloadSource.TORRENT &&
                matchesSearch(item, normalized) &&
                matchesStatus(item, selectedFilter) &&
                matchesCategory(item, selectedCategory)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val mainSummary: StateFlow<TabSummary> = combine(allDownloads, kindFilter) { list, kind ->
        list.filter { kind.matches(it.source.name) }.toSummary()
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, TabSummary())

    val torrentSummary: StateFlow<TabSummary> = allDownloads
        .map { list -> list.filter { it.source == DownloadSource.TORRENT }.toSummary() }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, TabSummary())

    /** Category counts for the filter sheet; torrents and files are counted apart. */
    val categoryCounts: StateFlow<Map<DownloadCategory, Int>> = allDownloads
        .map { list -> list.countCategories { it.source != DownloadSource.TORRENT } }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    /**
     * How many of each kind there are, for the row of kind chips.
     *
     * Counted over the whole queue rather than over the narrowed list, so a chip does
     * not read zero merely because it is not the one being shown - a zero beside
     * Torrents means there are no torrents, and a count has to be able to say that.
     */
    val kindCounts: StateFlow<Map<LibraryKind, Int>> = allDownloads
        .map { list ->
            LibraryKind.entries.associateWith { kind ->
                list.count { kind.matches(it.source.name) }
            }
        }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    /** Counts for the Torrents tab, whose categories are derived from the payload. */
    val torrentCategoryCounts: StateFlow<Map<DownloadCategory, Int>> = allDownloads
        .map { list -> list.countCategories { it.source == DownloadSource.TORRENT } }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    val selectedDownload: StateFlow<DownloadEntity?> = combine(allDownloads, _selectedId) { items, id ->
        items.firstOrNull { it.id == id }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, null)

    fun setFilter(value: DownloadFilter) {
        filter.value = value
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setCategoryFilter(value: DownloadCategory?) {
        categoryFilter.value = value
    }

    fun setKindFilter(value: LibraryKind) {
        kindFilter.value = value
    }

    fun resetFilters() {
        filter.value = DownloadFilter.ALL
        categoryFilter.value = null
        kindFilter.value = LibraryKind.ALL
    }

    /**
     * Whether anything is narrowing the list.
     *
     * Says yes for a kind that is not All, so choosing one and then hitting reset
     * still looks like there is something to clear.
     */
    val hasActiveFilter: StateFlow<Boolean> = combine(filter, categoryFilter, kindFilter) {
            status, category, kind ->
        status != DownloadFilter.ALL || category != null || kind != LibraryKind.ALL
    }.stateIn(viewModelScope, SharingStarted.Lazily, false)

    fun select(id: String?) {
        _selectedId.value = id
    }

    fun openEditor(seed: EditorSeed? = null) {
        _editorSeed.value = seed ?: EditorSeed(
            link = "",
            source = DownloadSource.HTTP
        )
    }

    fun closeEditor() {
        _editorSeed.value = null
    }

    /**
     * Opens the add sheet on a magnet the search found.
     *
     * The same seed a pasted magnet produces, so the sheet is the sheet: the file list, the
     * folder picker and the stop condition are all already there and none of them had to be
     * written a second time for search results. Returns to the list afterwards, because the
     * sheet is a sheet over the list and a sheet over a search box would be a sheet over a
     * screen the user came to leave.
     */
    fun prepareSearchResult(magnet: String) {
        if (magnet.startsWith("magnet:", ignoreCase = true)) {
            previewMagnet(magnet)
            return
        }
        openEditor(
            EditorSeed(
                link = magnet,
                source = DownloadSource.TORRENT
            )
        )
    }

    /**
     * Looks for video, audio and downloadable files on a pasted page. Links that
     * are already media files skip the scan and queue straight away.
     */
    fun scanPageForMedia(url: String) {
        if (_pageScan.value is PageScanState.Scanning) return
        val target = LinkParser.extractFirstLink(url) ?: url.trim()
        viewModelScope.launch {
            _pageScan.value = PageScanState.Scanning
            when (val result = PageScanner().scan(target)) {
                is PageScanState.AlreadyMedia -> {
                    _pageScan.value = PageScanState.Idle
                    _events.emit(DownloadEvent.Message("That link is already a media file"))
                    addLink(target)
                }
                is PageScanState.Failed -> {
                    _pageScan.value = PageScanState.Failed(result.message)
                }
                is PageScanState.Found -> _pageScan.value = result
                else -> _pageScan.value = PageScanState.Idle
            }
        }
    }

    fun dismissPageScan() {
        _pageScan.value = PageScanState.Idle
    }

    /** Queues one item discovered by the page scan. */
    fun addScannedMedia(candidate: MediaCandidate) {
        viewModelScope.launch {
            val category = when (candidate.kind) {
                MediaKind.VIDEO -> DownloadCategory.VIDEO
                MediaKind.AUDIO -> DownloadCategory.AUDIO
                MediaKind.PLAYER -> DownloadCategory.VIDEO
                MediaKind.FILE -> LinkParser.categoryFor(
                    DownloadSource.HTTP,
                    candidate.label.ifBlank { "download.${candidate.extension}" },
                    null
                )
            }
            val request = DownloadCreateRequest(
                source = if (candidate.kind == MediaKind.PLAYER) {
                    DownloadSource.YOUTUBE
                } else {
                    DownloadSource.HTTP
                },
                url = candidate.url,
                fileName = LinkParser.sanitizeFileName(candidate.label),
                category = category,
                referer = (_pageScan.value as? PageScanState.Found)?.pageUrl
            )
            runCatching { repository.create(request) }
                .onSuccess {
                    DownloadService.start(getApplication(), listOf(it.id))
                    _events.emit(DownloadEvent.Message("Added \"${it.fileName}\" to the queue"))
                }
                .onFailure { _events.emit(DownloadEvent.Message(it.message ?: "Could not add download")) }
        }
    }

    /** Queues every item the scan found. */
    fun addAllScannedMedia() {
        val scan = _pageScan.value as? PageScanState.Found ?: return
        val items = scan.items
        if (items.isEmpty()) return
        viewModelScope.launch {
            val ids = mutableListOf<String>()
            items.forEach { candidate ->
                runCatching {
                    repository.create(
                        DownloadCreateRequest(
                            source = if (candidate.kind == MediaKind.PLAYER) {
                                DownloadSource.YOUTUBE
                            } else {
                                DownloadSource.HTTP
                            },
                            url = candidate.url,
                            referer = scan.pageUrl,
                            fileName = LinkParser.sanitizeFileName(candidate.label),
                            category = when (candidate.kind) {
                                MediaKind.VIDEO -> DownloadCategory.VIDEO
                                MediaKind.AUDIO -> DownloadCategory.AUDIO
                                MediaKind.PLAYER -> DownloadCategory.VIDEO
                                MediaKind.FILE -> null
                            }
                        )
                    )
                }.onSuccess { ids += it.id }
            }
            if (ids.isNotEmpty()) {
                DownloadService.start(getApplication(), ids)
                _events.emit(DownloadEvent.Message("Added ${ids.size} item(s) to the queue"))
            }
            _pageScan.value = PageScanState.Idle
        }
    }

    /**
     * Queues every link of a batch paste at once, each under the name its link gives.
     * YouTube links take the defaults a single add uses: best quality, M4A for audio.
     */
    fun addBatch(links: List<String>, startPaused: Boolean = false, queueId: String? = null) {
        if (links.isEmpty()) return
        viewModelScope.launch {
            val queue = resolveQueue(queueId)
            val ids = links.mapNotNull { link ->
                val source = LinkParser.sourceFor(link)
                val youTube = source == DownloadSource.YOUTUBE
                runCatching {
                    repository.create(
                        DownloadCreateRequest(
                            source = source,
                            url = link,
                            fileName = null,
                            category = null,
                            quality = if (youTube) MediaQuality.BEST.value else null,
                            audioFormat = if (youTube) AudioFormat.M4A.value else null
                        )
                    )
                }.getOrNull()?.id
            }
            closeEditor()
            if (ids.isNotEmpty()) {
                val now = System.currentTimeMillis()
                if (queue != null) {
                    ids.forEach { app.container.database.downloadDao().updateQueue(it, queue, now) }
                }
                if (startPaused) {
                    ids.forEach { repository.setStatus(it, DownloadStatus.PAUSED) }
                    _events.emit(DownloadEvent.Message("Added ${ids.size} of ${links.size} links, paused"))
                } else {
                    DownloadService.start(getApplication(), ids)
                    _events.emit(DownloadEvent.Message("Added ${ids.size} of ${links.size} links to the queue"))
                }
            } else {
                _events.emit(DownloadEvent.Message("Could not add the links"))
            }
        }
    }

    /** Queues Internet Archive files, one or a whole item, filed by their names. */
    fun addArchiveFiles(files: List<com.downloadhub.core.ArchiveFile>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            val names = com.downloadhub.core.ArchiveOrg.saveNames(files)
            val ids = files.mapIndexedNotNull { i, file ->
                runCatching {
                    repository.create(
                        DownloadCreateRequest(
                            source = DownloadSource.HTTP,
                            url = file.url,
                            fileName = names[i],
                            category = null
                        )
                    )
                }.getOrNull()?.id
            }
            if (ids.isNotEmpty()) {
                DownloadService.start(getApplication(), ids)
                _events.emit(DownloadEvent.Message("Added ${ids.size} item(s) to the queue"))
            } else {
                _events.emit(DownloadEvent.Message("Could not add the files"))
            }
        }
    }

    /**
     * A YouTube link the add sheet handed over, loaded once by the YouTube tab.
     *
     * One-shot: the tab consumes it on arrival, so later recompositions do not
     * re-fetch it over what the user typed since.
     */
    private val _youTubePrefill = MutableStateFlow<String?>(null)
    val youTubePrefill: StateFlow<String?> = _youTubePrefill.asStateFlow()

    fun setYouTubePrefill(link: String) {
        _youTubePrefill.value = link.trim().takeIf { it.isNotEmpty() }
    }

    fun consumeYouTubePrefill() {
        _youTubePrefill.value = null
    }

    /**
     * What one video offers, with every format ungrouped, for the YouTube tab.
     *
     * The raw list - every height, frame rate and codec - because collapsing
     * one row per height is what once hid a 4K option behind a 1080p row.
     */
    suspend fun listYouTubeFormats(url: String): YouTubeFormatListing =
        app.container.youtubeDownloader.listFormats(url)

    /**
     * What a pasted link holds, for the YouTube section.
     *
     * A playlist, an album, a channel, or one video - the section lists whatever
     * it was and queues the checked rows.
     */
    suspend fun fetchYouTubeListing(url: String): AppPlaylistFetch =
        app.container.youtubeDownloader.fetchPlaylist(url)

    /**
     * Queues several videos at one quality, skipping what is already queued.
     *
     * The id is the dedup key, never the title or the URL shape. Reports what
     * happened - "Queued 12, 3 already in the queue" - because a batch that just
     * closes leaves no way to tell a success from a skip.
     */
    fun queueYouTubeEntries(
        entries: List<YouTubeEntry>,
        audioOnly: Boolean,
        maxHeight: Int?,
        onDone: (queued: Int, skipped: Int) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            val known = allDownloads.value
                .asSequence()
                .filter { it.source == DownloadSource.YOUTUBE }
                .mapNotNull { youTubeVideoId(it.url) }
                .toHashSet()
            val quality = if (audioOnly) {
                MediaQuality.AUDIO
            } else {
                MediaQuality.entries.firstOrNull { it.maxHeight == maxHeight }
                    ?: MediaQuality.BEST
            }
            val ids = ArrayList<String>()
            var skipped = 0
            entries.forEach { entry ->
                if (!known.add(entry.id)) {
                    skipped++
                    return@forEach
                }
                runCatching {
                    repository.create(
                        DownloadCreateRequest(
                            source = DownloadSource.YOUTUBE,
                            url = entry.url,
                            fileName = entry.title,
                            category = if (audioOnly) {
                                DownloadCategory.AUDIO
                            } else {
                                DownloadCategory.VIDEO
                            },
                            quality = quality.value,
                            audioFormat = AudioFormat.M4A.value
                        )
                    )
                }.onSuccess { ids += it.id }.onFailure { skipped++ }
            }
            if (ids.isNotEmpty()) {
                DownloadService.start(getApplication(), ids)
            }
            onDone(ids.size, skipped)
            _events.emit(
                DownloadEvent.Message(
                    if (ids.isEmpty() && skipped > 0) {
                        "Everything selected is already in the queue"
                    } else if (skipped > 0) {
                        "Queued ${ids.size}, $skipped already in the queue"
                    } else {
                        "Queued ${ids.size}"
                    }
                )
            )
        }
    }

    fun addLink(
        rawLink: String,
        fileName: String? = null,
        category: DownloadCategory? = null,
        sourceOverride: DownloadSource? = null,
        userAgent: String? = null,
        contentDisposition: String? = null,
        quality: MediaQuality? = null,
        audioFormat: AudioFormat? = null,
        /**
         * Exact streams the picker named, as yt-dlp format ids.
         *
         * Null keeps the height ceiling, which is what every row queued before the
         * picker existed - and what a row added without it still uses.
         */
        streamFormatId: String? = null,
        streamAudioFormatId: String? = null,
        /** Add it but do not start it: it waits in the list, paused, until resumed. */
        startPaused: Boolean = false,
        /** Which queue it joins; null is the main one. */
        queueId: String? = null
    ) {
        viewModelScope.launch {
            val link = LinkParser.extractFirstLink(rawLink) ?: rawLink.trim()
            val detectedSource = LinkParser.sourceFor(link)
            val source = if (sourceOverride == null ||
                (sourceOverride == DownloadSource.HTTP && detectedSource != DownloadSource.HTTP)
            ) {
                detectedSource
            } else {
                sourceOverride
            }
            val chosenQuality = quality ?: MediaQuality.BEST
            val audioOnly = source == DownloadSource.YOUTUBE && chosenQuality.isAudioOnly
            val effectiveCategory = category ?: when {
                source == DownloadSource.YOUTUBE && audioOnly -> DownloadCategory.AUDIO
                source == DownloadSource.YOUTUBE -> DownloadCategory.VIDEO
                else -> null
            }
            if (source == DownloadSource.TORRENT && !link.startsWith("magnet:", ignoreCase = true)) {
                if (!link.startsWith("http", ignoreCase = true)) {
                    _events.emit(DownloadEvent.Message("Paste a magnet link or choose a .torrent file"))
                    return@launch
                }
            }
            // A magnet is looked at before it is queued, as on the desktop.
            if (source == DownloadSource.TORRENT && link.startsWith("magnet:", ignoreCase = true)) {
                closeEditor()
                previewMagnet(link)
                return@launch
            }
            if (source != DownloadSource.TORRENT && !link.startsWith("http", ignoreCase = true)) {
                _events.emit(DownloadEvent.Message("Enter a valid http or https link"))
                return@launch
            }
            // A web page typed into the add sheet is not the file wanted: list what is on it.
            if (_editorSeed.value != null && source == DownloadSource.HTTP && fileName == null &&
                contentDisposition == null && pendingRequest == null
            ) {
                if (_pageScan.value is PageScanState.Scanning) return@launch
                _pageScan.value = PageScanState.Scanning
                val page = com.downloadhub.core.PageScanner().isPage(link)
                _pageScan.value = PageScanState.Idle
                if (_editorSeed.value == null) return@launch
                if (page) {
                    closeEditor()
                    _events.emit(DownloadEvent.Browse(link))
                    return@launch
                }
            }
            val request = DownloadCreateRequest(
                source = source,
                url = link,
                fileName = fileName,
                category = effectiveCategory,
                userAgent = userAgent,
                contentDisposition = contentDisposition,
                quality = if (source == DownloadSource.YOUTUBE) chosenQuality.value else null,
                audioFormat = if (source == DownloadSource.YOUTUBE) {
                    (audioFormat ?: AudioFormat.M4A).value
                } else {
                    null
                },
                streamFormatId = streamFormatId?.takeIf { source == DownloadSource.YOUTUBE },
                streamAudioFormatId = streamAudioFormatId?.takeIf { source == DownloadSource.YOUTUBE }
            )
            runCatching { repository.create(request) }
                .onSuccess {
                    closeEditor()
                    // Saved before the service is started, so the very first request
                    // already carries the headers, cookies and login.
                    pendingRequest?.let { options ->
                        app.container.database.downloadDao().updateRequest(
                            it.id,
                            com.downloadhub.core.HttpRequestOptions.formatHeaders(options.headers).ifBlank { null },
                            options.cookies.ifBlank { null },
                            options.username.ifBlank { null },
                            options.password.ifBlank { null },
                            System.currentTimeMillis()
                        )
                    }
                    pendingRequest = null
                    // The queue is set before anything starts, so the first run already obeys it.
                    val queue = resolveQueue(queueId)
                    if (queue != null) {
                        app.container.database.downloadDao().updateQueue(it.id, queue, System.currentTimeMillis())
                    }
                    if (startPaused) {
                        repository.setStatus(it.id, DownloadStatus.PAUSED)
                        _events.emit(DownloadEvent.Message("Added, paused"))
                    } else {
                        DownloadService.start(getApplication(), listOf(it.id))
                        _events.emit(DownloadEvent.Message("Added to the download queue"))
                    }
                }
                .onFailure { _events.emit(DownloadEvent.Message(it.message ?: "Could not add download")) }
        }
    }

    /**
     * Copies a picked .torrent file into app-private storage (so the download can
     * be resumed later without holding onto a transient content grant) and queues it.
     */
    fun addTorrentFile(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val name = app.contentResolver.displayName(uri)
                        ?: uri.lastPathSegment
                        ?: "download.torrent"
                    if (!LinkParser.looksLikeTorrent(name, app.contentResolver.getType(uri))) {
                        error("Select a .torrent file")
                    }
                    val inputDir = File(app.filesDir, "torrent-inputs")
                    inputDir.mkdirs()
                    val target = File(inputDir, "${UUID.randomUUID()}.torrent")
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("Could not read the selected torrent")
                    if (target.length() <= 0L) error("The selected .torrent file is empty")
                    val meta = com.downloadhub.core.TorrentParser.parse(target)
                    TorrentPreview(
                        link = target.absolutePath,
                        torrentFile = target.absolutePath,
                        name = meta.name.ifBlank { name.removeSuffix(".torrent") },
                        metainfo = meta,
                        loading = false
                    )
                }
            }.onSuccess { preview ->
                closeEditor()
                _torrentPreview.value = preview
            }.onFailure {
                _events.emit(DownloadEvent.Message(it.message ?: "Could not read the torrent"))
            }
        }
    }

    fun pause(id: String) = sendAction(DownloadService.ACTION_PAUSE, id)
    /**
     * Resumes a download, unless it is already finished.
     *
     * Resume handed the row straight to the service, which started the transfer again -
     * so resuming something that had just finished re-fetched it from the beginning,
     * which is not what anyone pressing Resume on a finished download means and is an
     * expensive way to find out. A finished download says so instead.
     */
    fun resume(id: String) {
        viewModelScope.launch {
            val item = repository.get(id) ?: return@launch
            if (item.status == DownloadStatus.COMPLETED) {
                _events.emit(
                    DownloadEvent.Message(
                        if (item.outputPath.isNullOrBlank()) {
                            "That one is already finished."
                        } else {
                            "That one is already finished. Its file is at ${item.outputPath}."
                        }
                    )
                )
                return@launch
            }
            sendAction(DownloadService.ACTION_RESUME, id)
        }
    }

    fun retry(id: String) = sendAction(DownloadService.ACTION_RETRY, id)

    fun delete(id: String) {
        viewModelScope.launch {
            repository.get(id)?.let { item ->
                if (item.status.isActiveCompat) {
                    DownloadService.action(getApplication(), DownloadService.ACTION_CANCEL, id)
                }
                repository.delete(item)
                if (_selectedId.value == id) _selectedId.value = null
                _events.emit(DownloadEvent.Message("Download removed"))
            }
        }
    }

    /**
     * Hides the rows now and removes their files when the undo window runs out. Anything
     * still moving is paused straight away so it stops using the network while it waits.
     */
    fun deleteWithUndo(ids: List<String>) {
        val items = allDownloads.value.filter { it.id in ids }
        if (items.isEmpty()) return
        items.filter { it.status.isActiveCompat }.forEach {
            pausedForDelete.add(it.id)
            sendAction(DownloadService.ACTION_PAUSE, it.id)
        }
        savePausedForDelete()
        pendingDeletes.add(items.map { it.id })
        _pendingIds.value = pendingDeletes.ids()
        if (_selectedId.value in ids) _selectedId.value = null
        val text = if (items.size == 1) "Deleted ${items.first().fileName}" else "Deleted ${items.size} downloads"
        viewModelScope.launch { _events.emit(DownloadEvent.Deleted(items.map { it.id }, text)) }
        viewModelScope.launch {
            kotlinx.coroutines.delay(com.downloadhub.app.ui.expressive.model.PendingDeletes.WINDOW_MS + 100)
            commitPendingDeletes()
        }
    }

    fun undoDelete(ids: List<String>) {
        pendingDeletes.undo(ids)
        _pendingIds.value = pendingDeletes.ids()
        // What was running when the delete was asked for runs again, rather than being left paused.
        ids.filter { pausedForDelete.remove(it) }.forEach { resume(it) }
        savePausedForDelete()
    }

    /**
     * Kept in the saved-state record so a process that dies inside the undo window does not leave
     * those downloads paused for good: the next start resumes them (see the init block).
     */
    private fun savePausedForDelete() {
        saved[SAVED_PAUSED_FOR_DELETE] = ArrayList(pausedForDelete)
    }

    private suspend fun commitPendingDeletes() {
        val due = pendingDeletes.takeDue()
        _pendingIds.value = pendingDeletes.ids()
        due.forEach { id ->
            pausedForDelete.remove(id)
            savePausedForDelete()
            repository.get(id)?.let { item ->
                if (item.status.isActiveCompat) DownloadService.action(getApplication(), DownloadService.ACTION_CANCEL, id)
                repository.delete(item)
            }
        }
    }

    /** Free bytes where downloads are saved, or -1 when it cannot be read. */
    fun freeStorageBytes(): Long = app.container.storage.freeBytes()

    fun notify(text: String) {
        viewModelScope.launch { _events.emit(DownloadEvent.Message(text)) }
    }

    fun setAppTheme(theme: AppTheme) {
        viewModelScope.launch { settings.setAppTheme(theme) }
    }

    fun setMaxConcurrent(value: Int) {
        viewModelScope.launch {
            settings.setMaxConcurrent(value)
            // Apply immediately without waiting for a restart.
            DownloadService.start(getApplication(), emptyList())
        }
    }

    fun setSpeedLimit(bytesPerSecond: Long) {
        viewModelScope.launch {
            settings.setSpeedLimit(bytesPerSecond)
            app.container.speedLimiter.setLimit(bytesPerSecond)
        }
    }

    fun setAutoQueueIncoming(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoQueueIncoming(enabled) }
    }

    fun setVpnOnly(enabled: Boolean) {
        viewModelScope.launch { settings.setVpnOnly(enabled) }
    }

    fun setChargingOnly(enabled: Boolean) {
        viewModelScope.launch { settings.setChargingOnly(enabled) }
    }

    fun setMinBattery(percent: Int) {
        viewModelScope.launch { settings.setMinBattery(percent) }
    }

    val watches = settings.watchesFlow.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun toggleWatch(query: String) {
        viewModelScope.launch { settings.toggleWatch(query) }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch { settings.setWifiOnly(enabled) }
    }

    // qBittorrent's per-torrent extras, read by the details sheet. Empty / false when the
    // torrent is not in the running session.
    fun torrentTrackers(item: com.downloadhub.app.data.local.DownloadEntity): List<com.downloadhub.core.TrackerRow> =
        runCatching { app.container.torrentEngine.trackers(item.toCoreItem()) }.getOrDefault(emptyList())

    /**
     * Seeds and peers for the torrents that are moving or sharing, refreshed every few seconds
     * while a list is on screen. The torrent engine is only touched when there is such a
     * torrent, so a phone with none never starts one.
     */
    val torrentSwarm: StateFlow<Map<String, com.downloadhub.app.ui.expressive.model.Swarm>> = kotlinx.coroutines.flow.flow {
        while (true) {
            val live = allDownloads.value.filter {
                it.source == DownloadSource.TORRENT &&
                    (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.RESOLVING ||
                        (it.status == DownloadStatus.COMPLETED && it.seedingSinceEpochMillis > 0 && it.seedingStoppedAtEpochMillis == 0L))
            }
            emit(
                if (live.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
                    live.mapNotNull { item ->
                        runCatching { app.container.torrentEngine.swarm(item.toCoreItem()) }.getOrNull()
                            ?.let { (seeds, peers) -> item.id to com.downloadhub.app.ui.expressive.model.Swarm(seeds, peers) }
                    }.toMap()
                }
            )
            kotlinx.coroutines.delay(3_000)
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())

    fun torrentPeers(item: com.downloadhub.app.data.local.DownloadEntity): List<com.downloadhub.core.PeerRow> =
        runCatching { app.container.torrentEngine.peers(item.toCoreItem()) }.getOrDefault(emptyList())

    /**
     * A torrent's files with bytes done and which are skipped, for the Content tab.
     *
     * From the engine while the torrent is loaded; otherwise read from its saved .torrent,
     * counted as fully done once the download has finished. Null for a magnet that has not
     * yet got its file list.
     */
    fun torrentContent(item: DownloadEntity): TorrentContentView? {
        val selected = com.downloadhub.core.FileChoiceCodec.decodeSelected(item.torrentSelectedFiles)
        val chosen = com.downloadhub.core.FileChoiceCodec.decodePriorities(item.torrentFilePriorities)
        val (meta, done) = runCatching { app.container.torrentEngine.content(item.toCoreItem()) }.getOrNull()
            ?: item.torrentFilePath?.let(::File)?.takeIf { it.isFile }
                ?.let { runCatching { com.downloadhub.core.TorrentParser.parse(it) }.getOrNull() }
                ?.let { meta ->
                    meta to LongArray(meta.files.size) { i ->
                        if (item.status == DownloadStatus.COMPLETED) meta.files[i].size else 0L
                    }
                }
            ?: return null
        val skipped = meta.files.map { it.index }.filter {
            com.downloadhub.core.effectiveFilePriority(selected, chosen, it) == com.downloadhub.core.FilePriority.SKIP
        }.toSet()
        return TorrentContentView(meta, done, skipped)
    }

    /** Downloads or skips the given files of a torrent; a folder passes all of its files. */
    fun setTorrentFilesWanted(id: String, indices: List<Int>, wanted: Boolean) {
        val priority = if (wanted) com.downloadhub.core.FilePriority.NORMAL else com.downloadhub.core.FilePriority.SKIP
        indices.forEach { DownloadService.requestFilePriority(getApplication(), id, it, priority) }
    }

    fun forceRecheck(item: com.downloadhub.app.data.local.DownloadEntity): Boolean =
        runCatching { app.container.torrentEngine.forceRecheck(item.toCoreItem()) }.getOrDefault(false)

    fun forceReannounce(item: com.downloadhub.app.data.local.DownloadEntity): Boolean =
        runCatching { app.container.torrentEngine.forceReannounce(item.toCoreItem()) }.getOrDefault(false)

    // --- categories, proxy, speed and BitTorrent settings, IP filter ----------------

    val advanced: StateFlow<com.downloadhub.app.data.AdvancedSettings> = settings.advanced
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.downloadhub.app.data.AdvancedSettings())

    fun saveAdvanced(value: com.downloadhub.app.data.AdvancedSettings) {
        viewModelScope.launch {
            settings.saveAdvanced(value)
            _events.emit(DownloadEvent.Message("Saved"))
        }
    }

    /** Writes the settings backup to the file the user chose. */
    fun exportBackup(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching {
                app.contentResolver.openOutputStream(uri, "w")!!.use { it.write(settings.exportBackup().toByteArray()) }
            }.isSuccess
            _events.emit(DownloadEvent.Message(if (ok) "Backup saved" else "Could not save the backup"))
        }
    }

    /** Restores settings from a backup file the user chose. */
    fun importBackup(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val text = runCatching {
                app.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) }
            }.getOrNull()
            val ok = text != null && settings.importBackup(text)
            _events.emit(DownloadEvent.Message(if (ok) "Settings restored" else "That is not a settings backup"))
        }
    }

    /** Copies a chosen blocklist into the app's own files and switches the filter on. */
    fun importIpFilter(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val target = java.io.File(app.filesDir, "ipfilter.dat")
            val copied = runCatching {
                app.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } } != null
            }.getOrDefault(false)
            if (!copied) {
                _events.emit(DownloadEvent.Message("Could not read that file"))
                return@launch
            }
            val count = runCatching { com.downloadhub.core.IpFilterParser.parse(target).size }.getOrDefault(0)
            settings.saveAdvanced(settings.currentAdvanced().copy(ipFilterEnabled = true, ipFilterPath = target.absolutePath))
            _events.emit(DownloadEvent.Message("IP filter loaded: $count ranges"))
        }
    }

    // --- RSS --------------------------------------------------------------------

    val rssFeeds: StateFlow<List<com.downloadhub.app.download.RssFeed>> = settings.rssFeedsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val rssRules: StateFlow<List<com.downloadhub.core.RssRule>> = settings.rssRulesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _rssItems = kotlinx.coroutines.flow.MutableStateFlow<Map<String, List<com.downloadhub.core.RssItem>>>(emptyMap())
    val rssItems: StateFlow<Map<String, List<com.downloadhub.core.RssItem>>> = _rssItems
    private val _rssRefreshing = kotlinx.coroutines.flow.MutableStateFlow(false)
    val rssRefreshing: StateFlow<Boolean> = _rssRefreshing

    fun refreshRss() {
        if (_rssRefreshing.value) return
        _rssRefreshing.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                _rssItems.value = com.downloadhub.app.download.RssSync.refresh(app, app.container)
            } finally {
                _rssRefreshing.value = false
            }
        }
    }

    fun subscribeRss(url: String) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http")) {
            viewModelScope.launch { _events.emit(DownloadEvent.Message("That does not look like a feed address")) }
            return
        }
        viewModelScope.launch {
            val feeds = settings.rssFeeds()
            if (feeds.none { it.url == trimmed }) {
                settings.saveRssFeeds(feeds + com.downloadhub.app.download.RssFeed(trimmed, runCatching { java.net.URL(trimmed).host }.getOrDefault(trimmed)))
            }
            refreshRss()
        }
    }

    fun removeRssFeed(url: String) {
        viewModelScope.launch {
            settings.saveRssFeeds(settings.rssFeeds().filter { it.url != url })
            _rssItems.value = _rssItems.value - url
        }
    }

    fun saveRssRules(rules: List<com.downloadhub.core.RssRule>) {
        viewModelScope.launch { settings.saveRssRules(rules) }
    }

    fun downloadRssItem(item: com.downloadhub.core.RssItem) {
        viewModelScope.launch {
            runCatching { com.downloadhub.app.download.RssSync.download(app, app.container, item) }
                .onSuccess { _events.emit(DownloadEvent.Message("Added to the download queue")) }
                .onFailure { _events.emit(DownloadEvent.Message(it.message ?: "Could not add it")) }
        }
    }

    // --- named queues -----------------------------------------------------------

    val queues: StateFlow<List<com.downloadhub.app.data.AppQueue>> = settings.queues
        .stateIn(viewModelScope, SharingStarted.Eagerly, listOf(com.downloadhub.app.data.AppQueue.main()))

    fun saveQueue(queue: com.downloadhub.app.data.AppQueue) {
        viewModelScope.launch {
            val list = settings.currentQueues()
            val cleaned = queue.copy(name = queue.name.trim().ifBlank { "Queue" }, maxConcurrent = queue.maxConcurrent.coerceIn(0, 16))
            settings.saveQueues(if (list.any { it.id == cleaned.id }) list.map { if (it.id == cleaned.id) cleaned else it } else list + cleaned)
            if (cleaned.started) com.downloadhub.app.download.DownloadService.action(app, com.downloadhub.app.download.DownloadService.ACTION_RECOVER)
        }
    }

    fun deleteQueue(id: String) {
        if (id == com.downloadhub.core.QueueRules.MAIN) return
        viewModelScope.launch {
            app.container.database.downloadDao().returnToMainQueue(id)
            settings.saveQueues(settings.currentQueues().filter { it.id != id })
        }
    }

    fun setQueueStarted(id: String, started: Boolean) {
        viewModelScope.launch { com.downloadhub.app.download.QueueControl.setStarted(app, app.container, id, started) }
    }

    fun moveToQueue(itemId: String, queueId: String) {
        viewModelScope.launch {
            app.container.database.downloadDao().updateQueue(itemId, queueId, System.currentTimeMillis())
            com.downloadhub.app.download.DownloadService.action(app, com.downloadhub.app.download.DownloadService.ACTION_RECOVER)
        }
    }

    fun setItemRequest(itemId: String, request: com.downloadhub.core.HttpRequestOptions) {
        viewModelScope.launch {
            app.container.database.downloadDao().updateRequest(
                itemId,
                com.downloadhub.core.HttpRequestOptions.formatHeaders(request.headers).ifBlank { null },
                request.cookies.ifBlank { null },
                request.username.ifBlank { null },
                request.password.ifBlank { null },
                System.currentTimeMillis()
            )
        }
    }

    /** Request options typed in the add sheet, applied to the download it adds next. */
    private var pendingRequest: com.downloadhub.core.HttpRequestOptions? = null

    fun setPendingRequest(options: com.downloadhub.core.HttpRequestOptions) {
        pendingRequest = options
    }

    fun setConnectionsPerDownload(value: Int) {
        viewModelScope.launch { settings.setConnectionsPerDownload(value) }
    }

    fun setMaxRetries(value: Int) {
        viewModelScope.launch { settings.setMaxRetries(value) }
    }

    /** True when Android will not throttle this app for battery use. */
    fun isBatteryExempt(): Boolean = app.container.batteryOptimisation.isExempt()

    /** Sends the user to the system prompt that exempts the app from throttling. */
    fun requestBatteryExemption() {
        val context = getApplication<Application>()
        val intent = app.container.batteryOptimisation.requestIntent()
            ?: app.container.batteryOptimisation.settingsIntent()
        runCatching { context.startActivity(intent) }
            .onFailure { notify("Open Settings > Apps > ODM > Battery > Unrestricted") }
    }

    fun setAutoRemoveCompleted(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoRemoveCompleted(enabled) }
    }
    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { settings.setThemeMode(mode) }
    }

    fun setDestinationTreeUri(uri: String?) {
        viewModelScope.launch { settings.setDestinationTreeUri(uri) }
    }

    fun pauseAll() = DownloadService.action(getApplication(), DownloadService.ACTION_PAUSE_ALL)
    fun resumeAll() = DownloadService.action(getApplication(), DownloadService.ACTION_RESUME_ALL)

    /** Result of trying to hand a finished download to another app. */
    sealed interface OpenResult {
        data class Ready(val intent: Intent) : OpenResult
        data class Unavailable(val reason: String) : OpenResult
    }

    /**
     * Builds a VIEW intent for a finished download, verifying that some app can
     * actually handle it. Torrent output is a folder, so a single file inside it
     * is opened when possible and the folder itself otherwise.
     */
    fun openFor(item: DownloadEntity): OpenResult {
        if (item.status != DownloadStatus.COMPLETED) {
            return OpenResult.Unavailable("This download has not finished yet")
        }
        val path = item.outputPath
        if (path.isNullOrBlank()) return OpenResult.Unavailable("This download has no saved file")

        val context = getApplication<Application>()
        if (path.startsWith("content:")) {
            val uri = Uri.parse(path)
            val document = runCatching { DocumentFile.fromSingleUri(context, uri) }.getOrNull()
            val isDirectory = document?.isDirectory == true
            val name = document?.name ?: item.fileName
            val mime = document?.type ?: mimeGuess(name)
            return resolveView(context, uri, if (isDirectory) FOLDER_MIME else mime, name, isDirectory)
        }

        val file = File(path)
        if (!file.exists()) return OpenResult.Unavailable("The saved file is no longer on this device")
        if (file.isDirectory) {
            val playable = largestPlayableFile(file)
            if (playable != null) {
                return resolveView(
                    context,
                    fileUri(playable),
                    mimeGuess(playable.name),
                    playable.name,
                    isDirectory = false
                )
            }
            return resolveView(context, fileUri(file), FOLDER_MIME, file.name, isDirectory = true)
        }
        return resolveView(context, fileUri(file), mimeGuess(file.name), file.name, isDirectory = false)
    }

    /** Wraps [openFor] in a system chooser so the user can pick "Open with". */
    fun openWithFor(item: DownloadEntity): OpenResult = when (val open = openFor(item)) {
        is OpenResult.Unavailable -> open
        is OpenResult.Ready -> OpenResult.Ready(
            Intent.createChooser(open.intent, "Open with").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    fun shareFor(item: DownloadEntity): OpenResult {
        if (item.status != DownloadStatus.COMPLETED) {
            return OpenResult.Unavailable("This download has not finished yet")
        }
        val path = item.outputPath
            ?: return OpenResult.Unavailable("This download has no saved file")
        val context = getApplication<Application>()
        val uri: Uri
        val isDirectory: Boolean
        if (path.startsWith("content:")) {
            uri = Uri.parse(path)
            isDirectory = runCatching {
                DocumentFile.fromSingleUri(context, uri)?.isDirectory == true
            }.getOrDefault(item.source == DownloadSource.TORRENT)
        } else {
            val file = File(path)
            if (!file.exists()) return OpenResult.Unavailable("The saved file is no longer on this device")
            isDirectory = file.isDirectory
            uri = fileUri(file) ?: return OpenResult.Unavailable("This file cannot be shared")
        }
        val mime = if (isDirectory) FOLDER_MIME else (item.mimeType ?: mimeGuess(item.fileName))
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return OpenResult.Ready(Intent.createChooser(intent, "Share").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    private fun resolveView(
        context: android.content.Context,
        uri: Uri?,
        mime: String,
        displayName: String,
        isDirectory: Boolean
    ): OpenResult {
        if (uri == null) return OpenResult.Unavailable("This file could not be shared")
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val resolvable = runCatching {
            if (intent.resolveActivity(context.packageManager) != null) {
                true
            } else {
                // Some file managers only respond without an explicit MIME type.
                val relaxed = Intent(Intent.ACTION_VIEW).apply {
                    setData(uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                relaxed.resolveActivity(context.packageManager) != null
            }
        }.getOrDefault(false)
        if (resolvable) return OpenResult.Ready(intent)
        return OpenResult.Unavailable(
            if (isDirectory) {
                "No app can open this folder"
            } else {
                "No app on this device can open $displayName"
            }
        )
    }

    private fun fileUri(file: File): Uri? = runCatching {
        FileProvider.getUriForFile(
            getApplication(),
            "${getApplication<Application>().packageName}.files",
            file
        )
    }.getOrNull()

    private fun mimeGuess(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        return when (extension) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "ts" -> "video/mp2t"
            "3gp" -> "video/3gpp"
            "flv" -> "video/x-flv"
            "wmv" -> "video/x-ms-wmv"
            "mp3" -> "audio/mpeg"
            "m4a", "m4b" -> "audio/mp4"
            "aac" -> "audio/aac"
            "opus" -> "audio/opus"
            "ogg", "oga" -> "audio/ogg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "wma" -> "audio/x-ms-wma"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "bmp" -> "image/bmp"
            "pdf" -> "application/pdf"
            "epub" -> "application/epub+zip"
            "txt" -> "text/plain"
            "srt", "vtt" -> "text/plain"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "apk" -> "application/vnd.android.package-archive"
            "torrent" -> "application/x-bittorrent"
            else -> "application/octet-stream"
        }
    }

    /** Largest video/audio file in a torrent payload, used for open and preview. */
    private fun largestPlayableFile(directory: File): File? =
        directory.walkTopDown()
            .filter { it.isFile }
            .filter { file ->
                val extension = file.extension.lowercase()
                extension in PLAYABLE_EXTENSIONS
            }
            .maxByOrNull { it.length() }
    /** Starts the resolved open/open-with intent, or explains why it cannot. */
    fun launchOpen(item: DownloadEntity, open: Boolean) {
        // A finished video or song plays in the app's own player: it reads the file directly, so
        // it does not depend on another app being installed or accepting a shared link.
        if (open && playInApp(item)) return
        val result = if (open) openFor(item) else openWithFor(item)
        startOrExplain(result)
    }

    /** True when [item] is a finished single video/audio file that now plays in the built-in player. */
    private fun playInApp(item: DownloadEntity): Boolean {
        if (item.status != DownloadStatus.COMPLETED) return false
        val path = item.outputPath?.takeIf { it.isNotBlank() } ?: return false
        // By file extension, not by the row's category: a video saved under another category
        // (a stream, a torrent, a renamed file) still plays instead of "no supported app".
        if (path.startsWith("content:")) {
            if (item.category != DownloadCategory.VIDEO && item.category != DownloadCategory.AUDIO) return false
        } else if (!File(path).exists()) return false
        val media = AppPlayer.libraryItems(listOf(item)).takeIf { it.isNotEmpty() } ?: return false
        runCatching { AppPlayer.play(getApplication<Application>(), media, 0) }.onFailure { return false }
        viewModelScope.launch { _events.emit(DownloadEvent.OpenPlayer) }
        return true
    }

    fun launchShare(item: DownloadEntity) {
        startOrExplain(shareFor(item))
    }

    private fun startOrExplain(result: OpenResult) {
        when (result) {
            is OpenResult.Ready -> runCatching {
                getApplication<Application>().startActivity(result.intent)
            }.onFailure {
                viewModelScope.launch {
                    _events.emit(DownloadEvent.Message("Could not open that file"))
                }
            }
            is OpenResult.Unavailable -> viewModelScope.launch {
                _events.emit(DownloadEvent.Message(result.reason))
            }
        }
    }
    private fun sendAction(action: String, id: String) {
        DownloadService.action(getApplication(), action, id)
    }

    /** Opens the pre-download sheet on a magnet and asks the swarm for its file list. */
    private fun previewMagnet(link: String) {
        val guess = Regex("[?&]dn=([^&]+)").find(link)?.groupValues?.get(1)
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        _torrentPreview.value = TorrentPreview(link, null, guess ?: "Magnet link", null, loading = true)
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) {
                com.downloadhub.core.TorrentMetadataReader.read(link).getOrNull()
            }
            _torrentPreview.value = _torrentPreview.value?.takeIf { it.link == link }?.let {
                it.copy(metainfo = meta, loading = false, name = meta?.name?.ifBlank { null } ?: it.name)
            }
        }
    }

    /**
     * A link from outside the app: shared or opened from a browser, or picked up from the
     * clipboard. With "Add links from the browser straight away" on it goes into the queue
     * without a sheet - a magnet included; otherwise, and always for YouTube (which needs a
     * quality chosen), the add sheet opens on it.
     */
    fun handleIncoming(link: String) {
        viewModelScope.launch {
            val source = LinkParser.sourceFor(link)
            val auto = settings.downloadSettings.first().autoQueueIncoming
            if (!auto || source == DownloadSource.YOUTUBE) {
                openEditor(EditorSeed(link = link, source = source))
                return@launch
            }
            if (link.startsWith("magnet:", ignoreCase = true)) {
                val name = com.downloadhub.core.LinkParser.magnetDisplayName(link)
                runCatching { repository.create(DownloadCreateRequest(source = DownloadSource.TORRENT, url = link, fileName = name)) }
                    .onSuccess {
                        DownloadService.start(getApplication(), listOf(it.id))
                        _events.emit(DownloadEvent.Message("Added to the queue: ${name ?: "magnet link"}"))
                    }
                    .onFailure { _events.emit(DownloadEvent.Message(it.message ?: "Could not add the magnet")) }
            } else {
                addLink(link, sourceOverride = source)
            }
        }
    }

    /** Asks the swarm again for a magnet whose file list did not arrive in time. */
    fun retryTorrentPreview() {
        _torrentPreview.value?.takeIf { it.torrentFile == null }?.let { previewMagnet(it.link) }
    }

    fun dismissTorrentPreview() {
        _torrentPreview.value = null
    }

    /**
     * Queues the previewed torrent with only [selected] files. The choice is written
     * before the service starts, so the engine sees it on the first pass.
     */
    fun confirmTorrentPreview(selected: Set<Int>, startPaused: Boolean = false, queueId: String? = null) {
        val preview = _torrentPreview.value ?: return
        _torrentPreview.value = null
        viewModelScope.launch {
            val request = preview.torrentFile?.let { requestFromTorrent(preview.name, it) }
                ?: DownloadCreateRequest(source = DownloadSource.TORRENT, url = preview.link, fileName = preview.name)
            runCatching { repository.create(request) }
                .onSuccess { created ->
                    val all = preview.metainfo?.files?.size ?: 0
                    if (selected.isNotEmpty() && selected.size < all) {
                        app.container.database.downloadDao().updateTorrentFileChoices(
                            created.id,
                            com.downloadhub.core.FileChoiceCodec.encodeSelected(selected),
                            null,
                            System.currentTimeMillis()
                        )
                    }
                    val queue = resolveQueue(queueId)
                    if (queue != null) {
                        app.container.database.downloadDao().updateQueue(created.id, queue, System.currentTimeMillis())
                    }
                    if (startPaused) {
                        repository.setStatus(created.id, DownloadStatus.PAUSED)
                        _events.emit(DownloadEvent.Message("Torrent added, paused"))
                    } else {
                        DownloadService.start(getApplication(), listOf(created.id))
                        _events.emit(DownloadEvent.Message("Torrent added to the queue"))
                    }
                }
                .onFailure { _events.emit(DownloadEvent.Message(it.message ?: "Could not add the torrent")) }
        }
    }

    // Last in the class so everything it touches is built before it runs.
    init {
        // The torrent sheet. What was open is read first, then the writer starts, so the empty
        // value it begins with cannot overwrite what is about to be restored.
        val previewLink = saved.get<String>(SAVED_PREVIEW_LINK)
        val previewFile = saved.get<String>(SAVED_PREVIEW_FILE)
        viewModelScope.launch {
            _torrentPreview.collect { p ->
                // A magnet that names a private tracker's passkey is not kept.
                val keep = p != null && (p.torrentFile != null || com.downloadhub.app.ui.expressive.model.linkSafeToSave(p.link))
                saved[SAVED_PREVIEW_LINK] = if (keep) p?.link else null
                saved[SAVED_PREVIEW_FILE] = if (keep) p?.torrentFile else null
            }
        }
        when (val plan = com.downloadhub.app.ui.expressive.model.previewRestorePlan(previewLink, previewFile, previewFile?.let { java.io.File(it).exists() } == true)) {
            is com.downloadhub.app.ui.expressive.model.PreviewRestore.Magnet -> previewMagnet(plan.link)
            is com.downloadhub.app.ui.expressive.model.PreviewRestore.TorrentFile -> viewModelScope.launch {
                val meta = runCatching { withContext(Dispatchers.IO) { com.downloadhub.core.TorrentParser.parse(java.io.File(plan.path)) } }.getOrNull()
                if (meta != null && _torrentPreview.value == null) {
                    _torrentPreview.value = TorrentPreview(plan.path, plan.path, meta.name.ifBlank { "Torrent" }, meta, loading = false)
                }
            }
            com.downloadhub.app.ui.expressive.model.PreviewRestore.None -> Unit
        }
        // Only a process that died between "Delete" and the end of the undo window gets here with
        // anything. Nothing was removed, so what was running runs again.
        saved.get<ArrayList<String>>(SAVED_PAUSED_FOR_DELETE)?.takeIf { it.isNotEmpty() }?.let { ids ->
            saved[SAVED_PAUSED_FOR_DELETE] = null
            ids.forEach { resume(it) }
        }
    }

    /**
     * The queue an add should join, or null for the main one. A queue deleted while the sheet was
     * open is dropped with a message instead of leaving the download pointing at nothing.
     */
    private suspend fun resolveQueue(requested: String?): String? {
        val resolved = com.downloadhub.app.ui.expressive.model.resolveQueueId(requested, queues.value.map { it.id })
        if (resolved.fellBack) _events.emit(DownloadEvent.Message("That queue no longer exists. Added to Main."))
        return resolved.id
    }

    private fun requestFromTorrent(name: String, path: String): DownloadCreateRequest =
        DownloadCreateRequest(
            source = DownloadSource.TORRENT,
            url = path,
            fileName = name,
            category = null,
            torrentFilePath = path
        )
}

private fun matchesSearch(item: DownloadEntity, normalized: String): Boolean =
    normalized.isBlank() ||
        item.fileName.lowercase().contains(normalized) ||
        item.url.lowercase().contains(normalized)

private fun matchesStatus(item: DownloadEntity, filter: DownloadFilter): Boolean = when (filter) {
    DownloadFilter.ALL -> true
    DownloadFilter.ACTIVE -> item.status.isActiveCompat
    DownloadFilter.COMPLETED -> item.status == DownloadStatus.COMPLETED
}

private fun matchesCategory(item: DownloadEntity, category: DownloadCategory?): Boolean =
    category == null || item.category.matchesFilter(category)

fun List<DownloadEntity>.countCategories(
    predicate: (DownloadEntity) -> Boolean
): Map<DownloadCategory, Int> = filter(predicate)
    .groupingBy { it.category }
    .eachCount()

/**
 * A torrent arrives as one row whose type is unknown until it lands, so the
 * category is refined from the published payload (or the torrent name) once known.
 */
fun classifyTorrent(item: DownloadEntity): DownloadCategory {
    val output = item.outputPath
    if (!output.isNullOrBlank() && !output.startsWith("content:")) {
        val file = File(output)
        val payload = if (file.isDirectory) largestFileIn(file) else file.takeIf { it.isFile }
        if (payload != null) {
            val byExtension = LinkParser.categoryFor(DownloadSource.HTTP, payload.name, null)
            if (byExtension.isSpecific()) return byExtension
        }
    }
    val byName = LinkParser.categoryFor(DownloadSource.HTTP, item.fileName, item.mimeType)
    if (byName.isSpecific()) return byName
    return DownloadCategory.FILE
}

private fun DownloadCategory.isSpecific(): Boolean =
    this != DownloadCategory.FILE && this != DownloadCategory.OTHER

fun largestFileIn(directory: File): File? = runCatching {
    directory.walkTopDown().filter { it.isFile }.maxByOrNull { it.length() }
}.getOrNull()

private fun List<DownloadEntity>.toSummary() = TabSummary(
    active = count { it.status.isActiveCompat },
    paused = count { it.status == DownloadStatus.PAUSED },
    completed = count { it.status == DownloadStatus.COMPLETED },
    total = size,
    queued = count { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PAUSED },
    speed = filter { it.status == DownloadStatus.RUNNING }.sumOf { it.speedBytesPerSecond }
)

/** A "Compressed" chip should also catch rows that were stored as ARCHIVE. */
private fun DownloadCategory.matchesFilter(filter: DownloadCategory): Boolean = when (filter) {
    DownloadCategory.COMPRESSED -> this == DownloadCategory.COMPRESSED || this == DownloadCategory.ARCHIVE
    DownloadCategory.ARCHIVE -> this == DownloadCategory.ARCHIVE || this == DownloadCategory.COMPRESSED
    else -> this == filter
}

private val PLAYABLE_EXTENSIONS = setOf("mp4", "m4v", "mkv", "webm", "avi", "mov", "flv", "3gp", "ts", "mp3", "m4a", "aac", "opus", "ogg", "flac", "wav")
private const val FOLDER_MIME = "resource/folder"

/**
 * yt-dlp publishes releases often, so the automatic check runs at most once a day.
 * A failed check is deliberately not recorded, so a network blip retries on the
 * next launch instead of being remembered for a whole day.
 */
private const val YTDLP_CHECK_INTERVAL_MILLIS = 24L * 60L * 60L * 1000L

private val DownloadStatus.isActiveCompat: Boolean
    get() = this == com.downloadhub.app.data.model.DownloadStatus.QUEUED ||
        this == com.downloadhub.app.data.model.DownloadStatus.RESOLVING ||
        this == com.downloadhub.app.data.model.DownloadStatus.RUNNING

private fun android.content.ContentResolver.displayName(uri: Uri): String? {
    val cursor: Cursor? = query(uri, null, null, null, null)
    return cursor?.use {
        val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && it.moveToFirst()) it.getString(index) else null
    }
}

private const val SAVED_PAUSED_FOR_DELETE = "paused_for_delete"
private const val SAVED_PREVIEW_LINK = "preview_link"
private const val SAVED_PREVIEW_FILE = "preview_file"
private const val SAVED_QUERY = "query"
private const val SAVED_FILTER = "filter"
private const val SAVED_CATEGORY = "category"
private const val SAVED_KIND = "kind"
private const val SAVED_SELECTED = "selected"
private const val SAVED_EDITOR_OPEN = "editor_open"
private const val SAVED_EDITOR_LINK = "editor_link"
private const val SAVED_EDITOR_SOURCE = "editor_source"

/** A stored enum name back to the enum, or [default] when it is missing or no longer exists. */
private inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
    this?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

private inline fun <reified E : Enum<E>> String?.toEnumOrNull(): E? =
    this?.let { name -> enumValues<E>().firstOrNull { it.name == name } }
