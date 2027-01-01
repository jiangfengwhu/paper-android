package com.example.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.local.CUSTOM_PALETTE_SLOTS_PER_PAGE
import com.example.data.local.CustomPaletteWriteResult
import com.example.data.local.DeletedPagesSnapshot
import com.example.data.local.PagePhotoPathExtractor
import com.example.data.local.InkPaperDatabase
import com.example.data.local.InkPaperRepository
import com.example.data.local.JournalBackgroundTintSnapshot
import com.example.data.local.JournalEntity
import com.example.data.local.JournalGrainSnapshot
import com.example.data.local.JournalTemplateSnapshot
import com.example.data.local.PageEntity
import com.example.data.local.PageSearchPage
import com.example.data.local.PageSearchResult
import com.example.data.local.PreferencesRepository
import com.example.data.local.RestoreConflictStrategy
import com.example.data.local.StagedBackupRestore
import com.example.data.local.StudioSettings
import com.example.data.local.WebDavPasswordReadResult
import com.example.data.local.WebDavUploadOutcome
import com.example.data.local.applyCustomPaletteSlotSwap
import com.example.data.model.BrushTool
import com.example.data.model.CanvasAspectRatioSpec
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NormalizedPoint
import com.example.data.model.EraserSoftness
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.CollagePhotoRenderer
import com.example.engine.ExportEngine
import com.example.engine.RollerPattern
import com.example.ui.canvas.LassoStrokeGeometry
import com.example.ui.canvas.RollerPatternSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

sealed class AppTier {
    data object Space : AppTier()
    data class Pages(val journalId: String) : AppTier()
    data class Canvas(
        val journalId: String,
        val pageId: String,
        val autoOpenNewNote: Boolean = false,
        val autoEditPhotoId: String? = null
    ) : AppTier()
}

@Immutable
data class ActivePageMetadata(
    val id: String,
    val journalId: String,
    val title: String,
    val paperTemplate: String = PaperTemplate.PURE_WHITE.name,
    val paperGrainEnabled: Boolean = true
)

fun PageEntity.toActivePageMetadata(): ActivePageMetadata = ActivePageMetadata(
    id = id,
    journalId = journalId,
    title = title,
    paperTemplate = paperTemplate,
    paperGrainEnabled = paperGrainEnabled
)

@Immutable
data class CanvasPageOrderSnapshot(
    val journalId: String = "",
    val pageIds: List<String> = emptyList(),
    val currentPageId: String? = null
) {
    val currentIndex: Int
        get() = currentPageId?.let { id -> pageIds.indexOf(id) }?.takeIf { it >= 0 } ?: 0

    val totalCount: Int
        get() = pageIds.size.coerceAtLeast(1)

    val pageIndexLabel: String
        get() = "${currentIndex + 1} / $totalCount"
}

data class CanvasToolState(
    val activeTool: BrushTool = BrushTool.FOUNTAIN_PEN,
    val activeColorArgb: Long = PaletteCatalog.curatedGroups[0].colors[0],
    val activePaletteIndex: Int = 0, // 0..5 curated, 6 = favorites
    val eraserSoftness: EraserSoftness = EraserSoftness.SOFT,
    val trayExpanded: Boolean = true,
    val spreadModeEnabled: Boolean = false,
    val isDrawingActive: Boolean = false,
    val showColorMixer: Boolean = false,
    val smartShapeBanner: String? = null,
    val rewindIndicatorDelta: Int = 0, // <0 rewinding, >0 forwarding, 0 hidden
    val selectedLassoStrokeIds: Set<String> = emptySet(),
    val selectedLassoPhotoIds: Set<String> = emptySet(),
    val selectedLassoNoteIds: Set<String> = emptySet(),
    val selectedLassoPolygon: List<NormalizedPoint> = emptyList()
) {
    val hasLassoSelection: Boolean
        get() = selectedLassoStrokeIds.isNotEmpty() ||
            selectedLassoPhotoIds.isNotEmpty() ||
            selectedLassoNoteIds.isNotEmpty()
}

enum class ExportAction {
    SHARE,
    SAVE_TO_GALLERY,
    COPY_TO_CLIPBOARD
}

data class ExportResultEvent(
    val file: File,
    val mimeType: String,
    val label: String,
    val failedPhotos: Int = 0,
    val action: ExportAction = ExportAction.SHARE
)

data class ExportProgressState(
    val stageMessage: String,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val cancellable: Boolean = true
)

data class SnackbarEvent(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

enum class SyncOperationType {
    BACKUP_EXPORT,
    BACKUP_IMPORT,
    WEBDAV_TEST,
    WEBDAV_UPLOAD,
    WEBDAV_DOWNLOAD,
    EXPORT_MEDIA
}

data class SyncOperationState(
    val type: SyncOperationType,
    val stageMessage: String,
    val cancellable: Boolean = true,
    val onCancel: (() -> Unit)? = null,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = -1L
)

data class PendingRestoreConfirmation(
    val staged: StagedBackupRestore,
    val webDavUrl: String? = null,
    val webDavUser: String? = null,
    val webDavPass: String? = null
)

data class PendingWebDavOverwrite(
    val url: String,
    val user: String,
    val pass: String,
    val targetUrl: String
)

data class BackupRestoreTextureInvalidationEvent(
    val version: Long,
    val affectedJournalIds: Set<String>,
    val affectedPageIds: Set<String>
)

@OptIn(ExperimentalCoroutinesApi::class)
class InkPaperViewModel internal constructor(
    application: Application,
    autoSeed: Boolean,
    httpClient: OkHttpClient = InkPaperRepository.defaultHttpClient(),
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val preferencesRepository: PreferencesRepository = PreferencesRepository(application)
) : AndroidViewModel(application) {

    constructor(application: Application) : this(application, autoSeed = true)

    private sealed interface PageWriteCommand {
        data class Save(val pageId: String, val content: PageContent, val token: Long) : PageWriteCommand
        data class Flush(val ack: CompletableDeferred<Unit>) : PageWriteCommand
    }

    private data class InFlightPageSave(
        val token: Long,
        val content: PageContent
    )

    private data class JournalTemplateHistoryChange(
        val journalId: String,
        val previousDefaultTemplate: PaperTemplate,
        val previousPageTemplates: Map<String, PaperTemplate>,
        val appliedTemplate: PaperTemplate
    )

    private data class JournalGrainHistoryChange(
        val journalId: String,
        val previousDefaultGrainEnabled: Boolean,
        val previousPageGrains: Map<String, Boolean>,
        val appliedGrainEnabled: Boolean
    )

    private data class JournalBackgroundTintHistoryChange(
        val journalId: String,
        val previousDefaultBackgroundArgb: Long?,
        val previousPageBackgrounds: Map<String, Long?>,
        val appliedBackgroundArgb: Long?
    )

    private data class PageHistorySnapshot(
        val content: PageContent,
        val paperTemplate: PaperTemplate,
        val paperGrainEnabled: Boolean,
        val journalTemplateChange: JournalTemplateHistoryChange? = null,
        val journalGrainChange: JournalGrainHistoryChange? = null,
        val journalBackgroundTintChange: JournalBackgroundTintHistoryChange? = null
    )

    private data class PendingQuickNoteDraft(
        val page: PageEntity
    ) {
        val pageId: String get() = page.id
        val initialTitle: String get() = page.title
        val initialPaperTemplate: String get() = page.paperTemplate
        val initialPaperGrainEnabled: Boolean get() = page.paperGrainEnabled
    }

    private val database = InkPaperDatabase.getInstance(application)
    val repository = InkPaperRepository(
        application,
        database.dao(),
        preferencesRepository,
        database,
        httpClient,
        parseDispatcher
    )

    private val _tier = MutableStateFlow<AppTier>(AppTier.Space)
    val tier: StateFlow<AppTier> = _tier.asStateFlow()

    private val isCanvasTier: Flow<Boolean> = _tier
        .map { it is AppTier.Canvas }
        .distinctUntilChanged()

    internal var journalPageCountsSource: () -> Flow<Map<String, Int>> = {
        repository.journalPageCounts.map { list -> list.associate { it.journalId to it.pageCount } }
    }
    internal var targetJournalPagesSource: (String) -> Flow<List<PageEntity>> = { journalId ->
        repository.observePages(journalId)
    }
    internal var activePageSource: (String) -> Flow<PageEntity?> = { pageId ->
        repository.observePage(pageId)
    }

    val activeJournals: StateFlow<List<JournalEntity>> = repository.activeJournals
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trashedJournals: StateFlow<List<JournalEntity>> = repository.trashedJournals
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val journalPageCounts: StateFlow<Map<String, Int>> = isCanvasTier
        .flatMapLatest { inCanvas ->
            if (inCanvas) emptyFlow() else journalPageCountsSource()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val settings: StateFlow<StudioSettings> = preferencesRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioSettings())

    private val _activeJournalId = MutableStateFlow<String?>(null)
    private val _focusedShelfJournalId = MutableStateFlow<String?>(null)

    val targetJournalId: StateFlow<String?> = combine(
        _tier,
        _activeJournalId,
        _focusedShelfJournalId
    ) { currentTier, activeId, focusedShelfId ->
        when (currentTier) {
            is AppTier.Pages -> currentTier.journalId
            is AppTier.Canvas -> currentTier.journalId
            is AppTier.Space -> focusedShelfId ?: activeId
        }
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val targetJournalPages: StateFlow<List<PageEntity>> = combine(
        targetJournalId,
        isCanvasTier
    ) { id, inCanvas -> id to inCanvas }
        .distinctUntilChanged()
        .flatMapLatest { (id, inCanvas) ->
            when {
                inCanvas -> emptyFlow()
                id == null -> flowOf(emptyList())
                else -> targetJournalPagesSource(id)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeJournalPages: StateFlow<List<PageEntity>>
        get() = targetJournalPages

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<PageSearchResult>>(emptyList())
    val searchResults: StateFlow<List<PageSearchResult>> = _searchResults.asStateFlow()

    private val _searchTotalCount = MutableStateFlow(0)
    val searchTotalCount: StateFlow<Int> = _searchTotalCount.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _resolvedSearchQuery = MutableStateFlow("")
    val resolvedSearchQuery: StateFlow<String> = _resolvedSearchQuery.asStateFlow()

    private val _isSearchLoadingMore = MutableStateFlow(false)
    val isSearchLoadingMore: StateFlow<Boolean> = _isSearchLoadingMore.asStateFlow()

    private val _searchError = MutableStateFlow(false)
    val searchError: StateFlow<Boolean> = _searchError.asStateFlow()

    private var activeSearchTrimmedQuery: String = ""
    private var searchGeneration: Long = 0L
    private var searchDebounceJob: Job? = null
    private var searchLoadMoreJob: Job? = null

    internal var searchDebounceMillis: Long = 180L
    internal var pageSearcher: suspend (query: String, limit: Int, offset: Int) -> PageSearchPage =
        { query, limit, offset ->
            repository.searchPagesPaged(query = query, limit = limit, offset = offset)
        }

    fun setFocusedShelfJournalId(journalId: String?) {
        _focusedShelfJournalId.value = journalId
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        val trimmed = query.trim()
        if (trimmed == activeSearchTrimmedQuery) {
            return
        }
        executeSearch(trimmed = trimmed, useDebounce = true)
    }

    fun retrySearch() {
        val trimmed = activeSearchTrimmedQuery
        repository.invalidateSearchCache()
        if (trimmed.isEmpty()) {
            _searchError.value = false
            return
        }
        executeSearch(trimmed = trimmed, useDebounce = false)
    }

    private fun executeSearch(trimmed: String, useDebounce: Boolean) {
        activeSearchTrimmedQuery = trimmed
        searchGeneration += 1L
        val generation = searchGeneration
        searchDebounceJob?.cancel()
        searchLoadMoreJob?.cancel()
        _isSearchLoadingMore.value = false
        _searchError.value = false
        repository.invalidateSearchCache()

        if (trimmed.isEmpty()) {
            _searchResults.value = emptyList()
            _searchTotalCount.value = 0
            _resolvedSearchQuery.value = ""
            _isSearching.value = false
            return
        }

        _isSearching.value = true
        searchDebounceJob = viewModelScope.launch {
            try {
                if (useDebounce && searchDebounceMillis > 0L) {
                    delay(searchDebounceMillis)
                }
                val firstPage = pageSearcher(trimmed, DEFAULT_SEARCH_PAGE_BATCH_SIZE, 0)
                if (generation == searchGeneration && activeSearchTrimmedQuery == trimmed) {
                    _searchResults.value = firstPage.items
                    _searchTotalCount.value = maxOf(firstPage.totalCount, firstPage.items.size)
                    _resolvedSearchQuery.value = trimmed
                    _searchError.value = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (generation == searchGeneration && activeSearchTrimmedQuery == trimmed) {
                    _searchResults.value = emptyList()
                    _searchTotalCount.value = 0
                    _resolvedSearchQuery.value = trimmed
                    _searchError.value = true
                }
            } finally {
                if (generation == searchGeneration) {
                    _isSearching.value = false
                }
            }
        }
    }

    fun loadMoreSearchResults() {
        val trimmed = activeSearchTrimmedQuery
        val currentItems = _searchResults.value
        val currentTotal = _searchTotalCount.value
        if (
            trimmed.isEmpty() ||
            _isSearching.value ||
            _resolvedSearchQuery.value != trimmed ||
            _isSearchLoadingMore.value ||
            currentItems.size >= currentTotal
        ) {
            return
        }
        val generation = searchGeneration
        val offset = currentItems.size
        _searchError.value = false
        _isSearchLoadingMore.value = true
        searchLoadMoreJob?.cancel()
        searchLoadMoreJob = viewModelScope.launch {
            try {
                val nextPage = pageSearcher(trimmed, DEFAULT_SEARCH_PAGE_BATCH_SIZE, offset)
                if (generation == searchGeneration && activeSearchTrimmedQuery == trimmed) {
                    val existing = _searchResults.value
                    val seenIds = existing.mapTo(HashSet(existing.size)) { it.id }
                    val merged = ArrayList<PageSearchResult>(existing.size + nextPage.items.size)
                    merged.addAll(existing)
                    for (item in nextPage.items) {
                        if (seenIds.add(item.id)) {
                            merged.add(item)
                        }
                    }
                    _searchResults.value = merged
                    _searchTotalCount.value = if (nextPage.items.isEmpty()) {
                        merged.size
                    } else {
                        maxOf(nextPage.totalCount, merged.size)
                    }
                    _searchError.value = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep already loaded results; expose error state so UI can prompt retry.
                if (generation == searchGeneration && activeSearchTrimmedQuery == trimmed) {
                    _searchError.value = true
                }
            } finally {
                if (generation == searchGeneration) {
                    _isSearchLoadingMore.value = false
                }
            }
        }
    }

    fun clearSearchQuery() {
        updateSearchQuery("")
    }

    private val _activePageId = MutableStateFlow<String?>(null)
    val activePageEntity: StateFlow<PageEntity?> = combine(
        _activePageId,
        isCanvasTier
    ) { id, inCanvas -> id to inCanvas }
        .distinctUntilChanged()
        .flatMapLatest { (id, inCanvas) ->
            when {
                inCanvas -> emptyFlow()
                id == null -> flowOf(null)
                else -> activePageSource(id)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Lightweight in-memory metadata & page order snapshot driving CanvasScreen without live Room observers
    private val _activePageMetadata = MutableStateFlow<ActivePageMetadata?>(null)
    val activePageMetadata: StateFlow<ActivePageMetadata?> = _activePageMetadata.asStateFlow()

    private val _canvasPageOrder = MutableStateFlow(CanvasPageOrderSnapshot())
    val canvasPageOrder: StateFlow<CanvasPageOrderSnapshot> = _canvasPageOrder.asStateFlow()

    // In-memory live PageContent for zero-latency drawing & lossless 60-step Undo/Redo
    private val _livePageContent = MutableStateFlow(PageContent())
    val livePageContent: StateFlow<PageContent> = _livePageContent.asStateFlow()

    @Volatile
    private var currentCanvasAspectRatio: Float? = null

    fun updateActiveCanvasAspectRatio(aspectRatio: Float) {
        val sanitized = CanvasAspectRatioSpec.sanitizeOrNull(aspectRatio) ?: return
        currentCanvasAspectRatio = sanitized
    }

    private val _loadedPageId = MutableStateFlow<String?>(null)
    internal val loadedPageId: StateFlow<String?> = _loadedPageId.asStateFlow()

    private val _isPageLoading = MutableStateFlow(false)
    val isPageLoading: StateFlow<Boolean> = _isPageLoading.asStateFlow()

    // In-memory cross-page lasso clipboard (survives page switches, preserves relative stroke geometry)
    private val _lassoClipboardStrokes = MutableStateFlow<List<CanvasStroke>>(emptyList())
    val lassoClipboardStrokes: StateFlow<List<CanvasStroke>> = _lassoClipboardStrokes.asStateFlow()
    private val _lassoClipboardPhotos = MutableStateFlow<List<CollagePhotoItem>>(emptyList())
    val lassoClipboardPhotos: StateFlow<List<CollagePhotoItem>> = _lassoClipboardPhotos.asStateFlow()
    private val _lassoClipboardNotes = MutableStateFlow<List<CanvasTextNote>>(emptyList())
    val lassoClipboardNotes: StateFlow<List<CanvasTextNote>> = _lassoClipboardNotes.asStateFlow()
    private var lassoClipboardSourcePageId: String? = null
    private var lassoClipboardPasteStepOnPage: Int = 0

    private data class PendingTransientLassoSplit(
        val pageId: String,
        val preSplitContent: PageContent,
        val splitContent: PageContent
    )
    private var pendingTransientLassoSplit: PendingTransientLassoSplit? = null

    private var currentPageTemplate: PaperTemplate = PaperTemplate.PURE_WHITE
    private var currentPageGrainEnabled: Boolean = true
    private var pendingQuickNoteDraft: PendingQuickNoteDraft? = null
    internal val pendingQuickNotePageId: String?
        get() = pendingQuickNoteDraft?.pageId
    private val deferredQuickNoteDraftLock = Any()
    private val deferredEmptyQuickNoteDrafts = LinkedHashMap<String, PendingQuickNoteDraft>()
    internal val deferredEmptyQuickNotePageIds: Set<String>
        get() = synchronized(deferredQuickNoteDraftLock) { deferredEmptyQuickNoteDrafts.keys.toSet() }
    private val discardingQuickNotePageIds = LinkedHashSet<String>()

    companion object {
        private const val TAG = "InkPaperViewModel"
        internal const val DEFAULT_SEARCH_PAGE_BATCH_SIZE = 12
        internal const val DEFAULT_PAGE_SAVE_DEBOUNCE_MILLIS = 350L
        internal const val DEFAULT_PAGE_SAVE_RETRY_DELAY_MILLIS = 250L
        internal const val DEFAULT_PAGE_SAVE_ERROR_COOLDOWN_MILLIS = 10_000L
        internal const val DEFAULT_DEFERRED_MEDIA_CLEANUP_DELAY_MILLIS = 3_000L
        internal const val DEFAULT_COLOR_PERSIST_DEBOUNCE_MILLIS = 250L
        internal const val PAGE_SAVE_FAILURE_MESSAGE = "画页自动保存失败，请检查设备存储空间并及时备份"
        internal const val BUSY_SYNC_OR_EXPORT_MESSAGE = "已有导出或同步任务正在进行，请稍候"
        internal const val LASSO_STAMP_OFFSET_X = 0.04f
        internal const val LASSO_STAMP_OFFSET_Y = 0.03f
        internal const val LASSO_PASTE_STEP_OFFSET_X = 0.03f
        internal const val LASSO_PASTE_STEP_OFFSET_Y = 0.025f
        private const val LASSO_BOUNDS_MIN = 0.02f
        private const val LASSO_BOUNDS_MAX = 0.98f
    }

    private var pageLoadJob: Job? = null
    private var lastLocationClearJob: Job? = null
    private var canvasPageOrderLoadJob: Job? = null
    private var deferredMediaCleanupJob: Job? = null
    private val colorPersistLock = Any()
    private var colorPersistJob: Job? = null
    private var pendingPersistedColorArgb: Long? = null
    private val pageWriteChannel = Channel<PageWriteCommand>(Channel.UNLIMITED)
    private val pendingSaveLock = Any()
    private val pendingPageSaves = LinkedHashMap<String, PageContent>()
    private val pendingDebounceJobs = LinkedHashMap<String, Job>()
    private var nextInFlightSaveToken: Long = 0L
    private val inFlightPageSaves = LinkedHashMap<String, InFlightPageSave>()

    internal var pageSaveDebounceMillis: Long = DEFAULT_PAGE_SAVE_DEBOUNCE_MILLIS
    internal var pageSaveRetryDelayMillis: Long = DEFAULT_PAGE_SAVE_RETRY_DELAY_MILLIS
    internal var pageSaveErrorAlertCooldownMillis: Long = DEFAULT_PAGE_SAVE_ERROR_COOLDOWN_MILLIS
    internal var currentTimeMillisProvider: () -> Long = { System.currentTimeMillis() }
    private var lastPageSaveErrorAlertAtMs: Long = Long.MIN_VALUE
    internal var flushFallbackDispatcher: CoroutineDispatcher = Dispatchers.IO

    internal var pageLoader: suspend (String) -> PageEntity? = { pageId ->
        repository.getPageOnce(pageId)
    }
    internal var canvasPageOrderLoader: suspend (String) -> List<String> = { journalId ->
        repository.getPageIdsOnce(journalId)
    }
    internal var pageCreator: suspend (String) -> PageEntity = { journalId ->
        repository.createPage(journalId)
    }
    internal var silentPageDeleter: suspend (PageEntity) -> Unit = { page ->
        repository.deletePage(page)
    }
    internal var pageContentSaver: suspend (String, PageContent) -> Unit = { pageId, content ->
        repository.savePageContent(pageId, content)
    }
    internal var pageTemplateSaver: suspend (String, PaperTemplate, String?) -> Unit =
        { pageId, template, applyToJournalId ->
            repository.setPageTemplate(pageId, template, applyToJournalId)
        }
    internal var journalTemplateSnapshotReader: suspend (String) -> JournalTemplateSnapshot? =
        { journalId ->
            repository.getJournalTemplateSnapshot(journalId)
        }
    internal var journalTemplateSnapshotRestorer: suspend (JournalTemplateSnapshot) -> Unit =
        { snapshot ->
            repository.restoreJournalTemplateSnapshot(snapshot)
        }
    internal var pageGrainSaver: suspend (String, Boolean) -> Unit = { pageId, enabled ->
        repository.setPageGrain(pageId, enabled)
    }
    internal var journalGrainSaver: suspend (String, Boolean) -> Unit = { journalId, enabled ->
        repository.setPageGrain("", enabled, applyToJournalId = journalId)
    }
    internal var journalGrainSnapshotReader: suspend (String) -> JournalGrainSnapshot? = { journalId ->
        repository.getJournalGrainSnapshot(journalId)
    }
    internal var journalGrainSnapshotRestorer: suspend (JournalGrainSnapshot) -> Unit = { snapshot ->
        repository.restoreJournalGrainSnapshot(snapshot)
    }
    internal var journalBackgroundTintSaver: suspend (String, Long?) -> Unit = { journalId, tintArgb ->
        repository.setJournalBackgroundTint(journalId, tintArgb)
    }
    internal var journalBackgroundTintSnapshotReader: suspend (String) -> JournalBackgroundTintSnapshot? =
        { journalId ->
            repository.getJournalBackgroundTintSnapshot(journalId)
        }
    internal var journalBackgroundTintSnapshotRestorer: suspend (JournalBackgroundTintSnapshot) -> Unit =
        { snapshot ->
            repository.restoreJournalBackgroundTintSnapshot(snapshot)
        }
    internal var photoImporter: suspend (Uri) -> Pair<String, Float>? = { uri ->
        repository.importPickedImage(uri, "collage")
    }
    internal var lastLocationSaver: suspend (String, String) -> Unit = { journalId, pageId ->
        preferencesRepository.saveLastLocation(journalId, pageId)
    }
    internal var lastLocationReader: suspend () -> Pair<String, String> = {
        preferencesRepository.getLastLocation()
    }
    internal var lastLocationClearer: suspend () -> Unit = {
        preferencesRepository.clearLastLocation()
    }
    internal var journalLastPageSaver: suspend (String, Int) -> Unit = { journalId, pageIndex ->
        preferencesRepository.saveJournalLastPageIndex(journalId, pageIndex)
    }
    internal var deferredMediaCleanupDelayMillis: Long = DEFAULT_DEFERRED_MEDIA_CLEANUP_DELAY_MILLIS
    internal var mediaCleanupDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var orphanMediaPruner: suspend () -> Int = {
        repository.pruneOrphanedMediaFiles()
    }
    internal var deletedPagesRestorer: suspend (DeletedPagesSnapshot) -> Unit = { snapshot ->
        repository.restoreDeletedPages(snapshot)
    }
    internal var pageCoverRenderer: suspend (PageEntity) -> File? = { page ->
        repository.renderPageAsCoverFile(page)
    }
    internal var enableColdStartRestore: Boolean = autoSeed
    private var coldStartRestoreAttempted: Boolean = false

    private val _undoStack = MutableStateFlow<List<PageHistorySnapshot>>(emptyList())
    private val _redoStack = MutableStateFlow<List<PageHistorySnapshot>>(emptyList())
    val canUndo: StateFlow<Boolean> = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = MutableStateFlow(false)

    private val _toolState = MutableStateFlow(CanvasToolState())
    val toolState: StateFlow<CanvasToolState> = _toolState.asStateFlow()

    @Volatile private var hasUserModifiedTool = false
    @Volatile private var hasUserModifiedColor = false
    @Volatile private var hasUserModifiedPaletteIndex = false
    @Volatile private var hasUserModifiedEraserSoftness = false
    @Volatile private var hasUserModifiedRollerPattern = false

    private val rollerPatternPersistListener: (RollerPattern) -> Unit = { pattern ->
        hasUserModifiedRollerPattern = true
        viewModelScope.launch {
            runCatching { preferencesRepository.setActiveRollerPatternId(pattern.id) }
        }
    }

    private val _snackbarEvent = MutableSharedFlow<SnackbarEvent>(extraBufferCapacity = 8)
    val snackbarEvent = _snackbarEvent.asSharedFlow()

    private val deletedPagesSnapshotLock = Any()
    @Volatile
    private var lastDeletedPagesSnapshot: DeletedPagesSnapshot? = null
    private val restoringDeletedPagesSnapshots = LinkedHashSet<DeletedPagesSnapshot>()

    private val _exportEvent = MutableSharedFlow<ExportResultEvent>(extraBufferCapacity = 4)
    val exportEvent = _exportEvent.asSharedFlow()

    private val _backupRestoreTextureInvalidation = MutableStateFlow<BackupRestoreTextureInvalidationEvent?>(null)
    val backupRestoreTextureInvalidation: StateFlow<BackupRestoreTextureInvalidationEvent?> =
        _backupRestoreTextureInvalidation.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _exportProgress = MutableStateFlow<ExportProgressState?>(null)
    val exportProgress: StateFlow<ExportProgressState?> = _exportProgress.asStateFlow()

    private val _shareFailureExport = MutableStateFlow<ExportResultEvent?>(null)
    val shareFailureExport: StateFlow<ExportResultEvent?> = _shareFailureExport.asStateFlow()

    private val _syncOperationState = MutableStateFlow<SyncOperationState?>(null)
    val syncOperationState: StateFlow<SyncOperationState?> = _syncOperationState.asStateFlow()

    private val _pendingRestore = MutableStateFlow<PendingRestoreConfirmation?>(null)
    val pendingRestore: StateFlow<PendingRestoreConfirmation?> = _pendingRestore.asStateFlow()

    private val _pendingWebDavOverwrite = MutableStateFlow<PendingWebDavOverwrite?>(null)
    val pendingWebDavOverwrite: StateFlow<PendingWebDavOverwrite?> = _pendingWebDavOverwrite.asStateFlow()

    private var activeSyncJob: Job? = null
    private var activeExportJob: Job? = null
    private val activeHttpCall = AtomicReference<Call?>(null)

    internal var singlePageExporter: suspend (
        fileName: String,
        content: PageContent,
        template: PaperTemplate,
        grainEnabled: Boolean,
        asPng: Boolean,
        transparentBackground: Boolean
    ) -> Result<ExportEngine.ExportFileResult> = { fileName, content, template, grainEnabled, asPng, transparentBackground ->
        ExportEngine.exportSinglePageImageWithReport(
            context = getApplication(),
            fileName = fileName,
            content = content,
            template = template,
            grainEnabled = grainEnabled,
            asPng = asPng,
            transparentBackground = transparentBackground
        )
    }

    internal var journalPdfExporter: suspend (
        journalTitle: String,
        pages: List<Pair<PageEntity, PageContent>>,
        twoPageSpread: Boolean,
        onProgress: ((Int, Int) -> Unit)?
    ) -> Result<ExportEngine.ExportFileResult> = { journalTitle, pages, twoPageSpread, onProgress ->
        ExportEngine.exportJournalPdfWithReport(
            context = getApplication(),
            journalTitle = journalTitle,
            pages = pages,
            twoPageSpread = twoPageSpread,
            onProgress = onProgress
        )
    }

    internal var journalPagesLoader: suspend (String) -> List<PageEntity> = { journalId ->
        repository.getPagesOnce(journalId)
    }

    private fun refreshBusyFlag() {
        _isBusy.value = _syncOperationState.value != null || _exportProgress.value != null
    }

    private fun updateSyncOperation(
        type: SyncOperationType,
        stageMessage: String,
        cancellable: Boolean = true,
        bytesTransferred: Long = 0L,
        totalBytes: Long = -1L
    ) {
        _syncOperationState.value = SyncOperationState(
            type = type,
            stageMessage = stageMessage,
            cancellable = cancellable,
            onCancel = if (cancellable) ({ cancelActiveSyncOperation() }) else null,
            bytesTransferred = bytesTransferred,
            totalBytes = totalBytes
        )
        refreshBusyFlag()
    }

    private fun updateSyncTransferProgress(
        type: SyncOperationType,
        stageMessage: String,
        bytesTransferred: Long,
        totalBytes: Long
    ) {
        val current = _syncOperationState.value
        if (current != null && current.type == type) {
            _syncOperationState.value = current.copy(
                stageMessage = stageMessage,
                bytesTransferred = bytesTransferred,
                totalBytes = totalBytes
            )
        }
    }

    private fun clearSyncOperation() {
        activeHttpCall.set(null)
        _syncOperationState.value = null
        refreshBusyFlag()
    }

    private fun updateExportProgress(
        stageMessage: String,
        currentPage: Int = 0,
        totalPages: Int = 0,
        cancellable: Boolean = true
    ) {
        _exportProgress.value = ExportProgressState(
            stageMessage = stageMessage,
            currentPage = currentPage,
            totalPages = totalPages,
            cancellable = cancellable
        )
        refreshBusyFlag()
    }

    private fun clearExportProgress() {
        _exportProgress.value = null
        refreshBusyFlag()
    }

    private fun launchExportJob(block: suspend CoroutineScope.() -> Unit) {
        val job = viewModelScope.launch(start = CoroutineStart.LAZY, block = block)
        activeExportJob = job
        if (!job.start() && activeExportJob === job) {
            activeExportJob = null
        }
    }

    private fun finishExportJobIfCurrent(job: Job?) {
        if (job != null && activeExportJob === job) {
            clearExportProgress()
            activeExportJob = null
        }
    }

    private fun launchSyncJob(block: suspend CoroutineScope.() -> Unit) {
        val job = viewModelScope.launch(start = CoroutineStart.LAZY, block = block)
        activeSyncJob = job
        if (!job.start() && activeSyncJob === job) {
            activeSyncJob = null
        }
    }

    private fun finishSyncJobIfCurrent(job: Job?) {
        if (job != null && activeSyncJob === job) {
            clearSyncOperation()
            activeSyncJob = null
        }
    }

    fun cancelActiveExport() {
        val hadActive = activeExportJob?.isActive == true || _exportProgress.value != null
        activeExportJob?.cancel(CancellationException("用户已取消导出"))
        activeExportJob = null
        clearExportProgress()
        if (hadActive) {
            showSnackbar("已取消导出")
        }
    }

    fun cancelActiveSyncOperation() {
        val hadActive = activeSyncJob?.isActive == true || _syncOperationState.value != null
        activeHttpCall.getAndSet(null)?.cancel()
        activeSyncJob?.cancel(CancellationException("用户已取消操作"))
        activeSyncJob = null
        _syncOperationState.value = null
        refreshBusyFlag()
        if (hadActive) {
            showSnackbar("已取消当前操作")
        }
    }

    override fun onCleared() {
        flushPendingPageSaveOnCleared()
        flushDeferredQuickNoteDraftCleanupOnCleared()
        RollerPatternSelection.clearOnPatternSelectedListener(rollerPatternPersistListener)
        synchronized(deletedPagesSnapshotLock) {
            lastDeletedPagesSnapshot = null
            restoringDeletedPagesSnapshots.clear()
        }
        pageLoadJob?.cancel()
        pageLoadJob = null
        lastLocationClearJob?.cancel()
        lastLocationClearJob = null
        deferredMediaCleanupJob?.cancel()
        deferredMediaCleanupJob = null
        val argbToFlush = synchronized(colorPersistLock) {
            colorPersistJob?.cancel()
            colorPersistJob = null
            val pending = pendingPersistedColorArgb
            pendingPersistedColorArgb = null
            pending
        }
        if (argbToFlush != null) {
            CoroutineScope(SupervisorJob() + flushFallbackDispatcher).launch {
                withContext(NonCancellable) {
                    runCatching { preferencesRepository.setActiveColorArgb(argbToFlush) }
                }
            }
        }
        activeHttpCall.getAndSet(null)?.cancel()
        activeSyncJob?.cancel()
        activeExportJob?.cancel()
        val pendingRestoreToDiscard = _pendingRestore.value
        _pendingRestore.value = null
        if (pendingRestoreToDiscard != null) {
            discardStagedBackupOnFallbackScope(pendingRestoreToDiscard.staged)
        }
        super.onCleared()
    }

    private val maxHistorySteps = 60

    init {
        repository.protectedMediaPathsProvider = { protectedUndoMediaPaths() }
        RollerPatternSelection.setOnPatternSelectedListener(rollerPatternPersistListener)
        viewModelScope.launch {
            restorePersistedToolState()
        }
        viewModelScope.launch {
            for (command in pageWriteChannel) {
                when (command) {
                    is PageWriteCommand.Save -> {
                        try {
                            persistPageWithRetry(command.pageId, command.content)
                        } finally {
                            synchronized(pendingSaveLock) {
                                if (inFlightPageSaves[command.pageId]?.token == command.token) {
                                    inFlightPageSaves.remove(command.pageId)
                                }
                            }
                        }
                    }
                    is PageWriteCommand.Flush -> {
                        command.ack.complete(Unit)
                    }
                }
            }
        }
        if (autoSeed) {
            viewModelScope.launch {
                repository.ensureSeededAndPurgeTrash()
                if (enableColdStartRestore) {
                    attemptColdStartRestoreIfNeeded()
                }
                scheduleDeferredOrphanMediaCleanup()
            }
        }
    }

    internal fun scheduleDeferredOrphanMediaCleanup() {
        deferredMediaCleanupJob?.cancel()
        deferredMediaCleanupJob = viewModelScope.launch {
            if (deferredMediaCleanupDelayMillis > 0L) {
                delay(deferredMediaCleanupDelayMillis)
            }
            withContext(mediaCleanupDispatcher) {
                runCatching { orphanMediaPruner() }
            }
        }
    }

    private fun clearLastLocationAsync() {
        lastLocationClearJob?.cancel()
        lastLocationClearJob = viewModelScope.launch {
            runCatching {
                if (_tier.value !is AppTier.Canvas) {
                    lastLocationClearer()
                }
            }
        }
    }

    internal suspend fun restorePersistedToolState() {
        val persisted = runCatching { preferencesRepository.getPersistedToolState() }.getOrNull()
        if (persisted != null) {
            _toolState.update { current ->
                current.copy(
                    activeTool = if (hasUserModifiedTool) current.activeTool else persisted.activeTool,
                    activeColorArgb = if (hasUserModifiedColor) current.activeColorArgb else persisted.activeColorArgb,
                    activePaletteIndex = if (hasUserModifiedPaletteIndex) current.activePaletteIndex else persisted.activePaletteIndex,
                    eraserSoftness = if (hasUserModifiedEraserSoftness) current.eraserSoftness else persisted.eraserSoftness
                )
            }
        }
        val persistedRollerPatternId = runCatching {
            preferencesRepository.getActiveRollerPatternId()
        }.getOrNull()
        if (persistedRollerPatternId != null && !hasUserModifiedRollerPattern) {
            RollerPatternSelection.restorePersisted(
                RollerPattern.fromIdOrDefault(persistedRollerPatternId)
            )
        }
    }

    /**
     * One-shot cold-start position restoration: reads persisted (lastOpenedJournalId, lastOpenedPageId),
     * verifies the journal is not soft-deleted and the page still exists, and opens the Canvas directly.
     * Falls back silently to AppTier.Space if missing/trashed or if the user already navigated away.
     */
    internal suspend fun attemptColdStartRestoreIfNeeded(): Boolean {
        if (coldStartRestoreAttempted) return false
        coldStartRestoreAttempted = true
        if (_tier.value !is AppTier.Space) return false

        val (journalId, pageId) = runCatching { lastLocationReader() }.getOrNull() ?: return false
        if (journalId.isBlank() || pageId.isBlank()) return false

        val journal = runCatching { repository.getJournalOnce(journalId) }.getOrNull() ?: return false
        if (journal.deletedAt != null) return false

        val page = runCatching { repository.getPageOnce(pageId) }.getOrNull() ?: return false
        if (page.journalId != journalId) return false
        if (_tier.value !is AppTier.Space) return false

        openPageCanvas(journalId, pageId)
        return true
    }

    fun rememberJournalLastPage(journalId: String, pageIndex: Int) {
        if (journalId.isBlank()) return
        val safeIdx = pageIndex.coerceAtLeast(0)
        viewModelScope.launch {
            runCatching { journalLastPageSaver(journalId, safeIdx) }
        }
    }

    private suspend fun persistPageWithRetry(pageId: String, content: PageContent) {
        try {
            withContext(NonCancellable) {
                pageContentSaver(pageId, content)
            }
            return
        } catch (e: CancellationException) {
            throw e
        } catch (firstErr: Throwable) {
            runCatching {
                Log.w(TAG, "Page save failed for $pageId; retrying once", firstErr)
            }
        }

        if (pageSaveRetryDelayMillis > 0L) {
            delay(pageSaveRetryDelayMillis)
        }

        try {
            withContext(NonCancellable) {
                pageContentSaver(pageId, content)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (retryErr: Throwable) {
            runCatching {
                Log.e(TAG, "Page save retry failed for $pageId", retryErr)
            }
            notifyPageSaveFailureDebounced()
        }
    }

    private fun notifyPageSaveFailureDebounced() {
        val now = currentTimeMillisProvider()
        val elapsed = if (lastPageSaveErrorAlertAtMs == Long.MIN_VALUE) {
            Long.MAX_VALUE
        } else {
            now - lastPageSaveErrorAlertAtMs
        }
        if (elapsed >= pageSaveErrorAlertCooldownMillis) {
            lastPageSaveErrorAlertAtMs = now
            showSnackbar(PAGE_SAVE_FAILURE_MESSAGE)
        }
    }

    fun showUserMessage(message: String) {
        if (message.isNotBlank()) {
            showSnackbar(message)
        }
    }

    private fun showSnackbar(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        _snackbarEvent.tryEmit(
            SnackbarEvent(
                message = message,
                actionLabel = actionLabel,
                onAction = onAction
            )
        )
    }

    private fun registerInFlightPageSaveLocked(pageId: String, content: PageContent): PageWriteCommand.Save {
        val token = ++nextInFlightSaveToken
        inFlightPageSaves[pageId] = InFlightPageSave(token, content)
        return PageWriteCommand.Save(pageId, content, token)
    }

    private fun sendPageWriteCommand(command: PageWriteCommand.Save) {
        if (!pageWriteChannel.trySend(command).isSuccess) {
            synchronized(pendingSaveLock) {
                if (inFlightPageSaves[command.pageId]?.token == command.token) {
                    inFlightPageSaves.remove(command.pageId)
                }
            }
        }
    }

    private fun enqueuePageSave(pageId: String, content: PageContent) {
        val command = synchronized(pendingSaveLock) {
            registerInFlightPageSaveLocked(pageId, content)
        }
        sendPageWriteCommand(command)
    }

    private fun scheduleDebouncedPageSave(pageId: String, content: PageContent) {
        val debounceMs = pageSaveDebounceMillis
        if (debounceMs <= 0L) {
            val command = synchronized(pendingSaveLock) {
                pendingDebounceJobs.remove(pageId)?.cancel()
                pendingPageSaves.remove(pageId)
                registerInFlightPageSaveLocked(pageId, content)
            }
            sendPageWriteCommand(command)
            return
        }

        synchronized(pendingSaveLock) {
            pendingPageSaves[pageId] = content
            pendingDebounceJobs.remove(pageId)?.cancel()
            val job = viewModelScope.launch {
                delay(debounceMs)
                dispatchDebouncedPageSave(pageId, expectedJob = coroutineContext[Job])
            }
            pendingDebounceJobs[pageId] = job
        }
    }

    private fun dispatchDebouncedPageSave(pageId: String, expectedJob: Job?) {
        val command = synchronized(pendingSaveLock) {
            if (expectedJob != null && pendingDebounceJobs[pageId] !== expectedJob) {
                return@synchronized null
            }
            pendingDebounceJobs.remove(pageId)
            val contentToSave = pendingPageSaves.remove(pageId) ?: return@synchronized null
            registerInFlightPageSaveLocked(pageId, contentToSave)
        } ?: return
        sendPageWriteCommand(command)
    }

    private fun drainPendingDebouncedSaves(): List<Pair<String, PageContent>> {
        return synchronized(pendingSaveLock) {
            if (pendingPageSaves.isEmpty() && pendingDebounceJobs.isEmpty()) {
                emptyList()
            } else {
                pendingDebounceJobs.values.forEach { it.cancel() }
                pendingDebounceJobs.clear()
                val snapshot = pendingPageSaves.entries.map { it.key to it.value }
                pendingPageSaves.clear()
                snapshot
            }
        }
    }

    private fun peekPendingOrLiveContent(pageId: String): PageContent? {
        synchronized(pendingSaveLock) {
            pendingPageSaves[pageId]?.let { return it }
            inFlightPageSaves[pageId]?.content?.let { return it }
        }
        if (_loadedPageId.value == pageId && _activePageId.value == pageId) {
            return _livePageContent.value
        }
        return null
    }

    private fun persistDrainedSavesOnFallbackScope(saves: List<Pair<String, PageContent>>) {
        if (saves.isEmpty()) return
        CoroutineScope(SupervisorJob() + flushFallbackDispatcher).launch {
            withContext(NonCancellable) {
                saves.forEach { (pageId, content) ->
                    runCatching { pageContentSaver(pageId, content) }
                }
            }
        }
    }

    internal var stagedBackupDiscarder: suspend (StagedBackupRestore) -> Unit = { staged ->
        repository.discardStagedBackupAsync(staged)
    }

    private fun discardStagedBackupOnFallbackScope(staged: StagedBackupRestore) {
        CoroutineScope(SupervisorJob() + flushFallbackDispatcher).launch {
            withContext(NonCancellable) {
                runCatching { stagedBackupDiscarder(staged) }
            }
        }
    }

    private fun launchDiscardStagedBackup(staged: StagedBackupRestore) {
        if (viewModelScope.isActive) {
            viewModelScope.launch(Dispatchers.IO) {
                withContext(NonCancellable) {
                    runCatching { stagedBackupDiscarder(staged) }
                }
            }
        } else {
            discardStagedBackupOnFallbackScope(staged)
        }
    }

    private fun flushPendingPageSaveOnCleared() {
        val merged = LinkedHashMap<String, PageContent>()
        while (true) {
            val next = pageWriteChannel.tryReceive().getOrNull() ?: break
            when (next) {
                is PageWriteCommand.Save -> merged[next.pageId] = next.content
                is PageWriteCommand.Flush -> next.ack.complete(Unit)
            }
        }
        drainPendingDebouncedSaves().forEach { (pageId, content) ->
            merged[pageId] = content
        }
        synchronized(pendingSaveLock) {
            inFlightPageSaves.clear()
        }
        if (merged.isNotEmpty()) {
            persistDrainedSavesOnFallbackScope(merged.entries.map { it.key to it.value })
        }
    }

    /**
     * Non-blocking flush trigger for lifecycle/navigation callbacks (e.g., ON_PAUSE, backToPages).
     * Cancels active debounce timers and immediately dispatches all pending page saves.
     */
    fun flushPendingPageSave() {
        if (viewModelScope.isActive) {
            val commands = synchronized(pendingSaveLock) {
                if (pendingPageSaves.isEmpty() && pendingDebounceJobs.isEmpty()) {
                    emptyList()
                } else {
                    pendingDebounceJobs.values.forEach { it.cancel() }
                    pendingDebounceJobs.clear()
                    val snapshot = pendingPageSaves.entries.map { (pageId, content) ->
                        registerInFlightPageSaveLocked(pageId, content)
                    }
                    pendingPageSaves.clear()
                    snapshot
                }
            }
            commands.forEach(::sendPageWriteCommand)
        } else {
            val drained = drainPendingDebouncedSaves()
            if (drained.isNotEmpty()) {
                persistDrainedSavesOnFallbackScope(drained)
            }
        }
    }

    /**
     * Suspends until all pending debounced saves and in-flight page writes have been persisted.
     */
    suspend fun flushPendingPageSaveAndAwait() {
        flushPendingPageSave()
        awaitPendingPageWrites()
    }

    private suspend fun awaitPendingPageWrites() {
        val ack = CompletableDeferred<Unit>()
        pageWriteChannel.send(PageWriteCommand.Flush(ack))
        ack.await()
    }

    private fun cancelPendingPageSave(pageId: String) {
        synchronized(pendingSaveLock) {
            pendingDebounceJobs.remove(pageId)?.cancel()
            pendingPageSaves.remove(pageId)
        }
    }

    private fun clearPendingQuickNoteIfMatches(pageId: String) {
        if (pendingQuickNoteDraft?.pageId == pageId) {
            pendingQuickNoteDraft = null
        }
    }

    private fun isPendingQuickNotePageEmpty(draft: PendingQuickNoteDraft): Boolean {
        val liveContent = _livePageContent.value
        if (liveContent.hasVisualContent || liveContent.pageBackgroundArgb != null) {
            return false
        }
        val pendingOrInFlight = synchronized(pendingSaveLock) {
            pendingPageSaves[draft.pageId] ?: inFlightPageSaves[draft.pageId]?.content
        }
        if (pendingOrInFlight != null && (pendingOrInFlight.hasVisualContent || pendingOrInFlight.pageBackgroundArgb != null)) {
            return false
        }
        val metadata = _activePageMetadata.value?.takeIf { it.id == draft.pageId }
        if (metadata != null) {
            if (metadata.title != draft.initialTitle) return false
            if (metadata.paperTemplate != draft.initialPaperTemplate) return false
            if (metadata.paperGrainEnabled != draft.initialPaperGrainEnabled) return false
        }
        return true
    }

    private fun consumeDiscardablePendingQuickNoteDraft(leavingPageId: String?): PendingQuickNoteDraft? {
        if (leavingPageId == null) return null
        val draft = pendingQuickNoteDraft ?: return null
        if (draft.pageId != leavingPageId) return null
        pendingQuickNoteDraft = null
        if (!isPendingQuickNotePageEmpty(draft)) {
            return null
        }
        cancelPendingPageSave(draft.pageId)
        discardingQuickNotePageIds.add(draft.pageId)
        _canvasPageOrder.update { order ->
            if (draft.pageId !in order.pageIds) {
                order
            } else {
                val filteredIds = order.pageIds.filterNot { it == draft.pageId }
                order.copy(
                    pageIds = filteredIds,
                    currentPageId = if (order.currentPageId == draft.pageId) null else order.currentPageId
                )
            }
        }
        return draft
    }

    private fun stageDeferredEmptyQuickNoteDraft(leavingPageId: String?): Boolean {
        if (leavingPageId == null) return false
        val draft = pendingQuickNoteDraft ?: return false
        if (draft.pageId != leavingPageId) return false
        pendingQuickNoteDraft = null
        if (!isPendingQuickNotePageEmpty(draft)) {
            return false
        }
        cancelPendingPageSave(draft.pageId)
        val staleDrafts = synchronized(deferredQuickNoteDraftLock) {
            val stale = deferredEmptyQuickNoteDrafts.values
                .filter { it.pageId != draft.pageId }
                .toList()
            stale.forEach { deferredEmptyQuickNoteDrafts.remove(it.pageId) }
            deferredEmptyQuickNoteDrafts[draft.pageId] = draft
            stale
        }
        if (staleDrafts.isNotEmpty()) {
            launchSilentDraftDeletions(staleDrafts)
        }
        return true
    }

    private fun drainDeferredEmptyQuickNoteDrafts(excludePageId: String? = null): List<PendingQuickNoteDraft> {
        return synchronized(deferredQuickNoteDraftLock) {
            if (deferredEmptyQuickNoteDrafts.isEmpty()) {
                emptyList()
            } else {
                val drained = deferredEmptyQuickNoteDrafts.values
                    .filter { it.pageId != excludePageId }
                    .toList()
                drained.forEach { deferredEmptyQuickNoteDrafts.remove(it.pageId) }
                drained
            }
        }
    }

    private fun launchSilentDraftDeletions(drafts: List<PendingQuickNoteDraft>) {
        if (drafts.isEmpty()) return
        drafts.forEach { draft ->
            cancelPendingPageSave(draft.pageId)
            discardingQuickNotePageIds.add(draft.pageId)
            _canvasPageOrder.update { order ->
                if (draft.pageId !in order.pageIds) {
                    order
                } else {
                    val filteredIds = order.pageIds.filterNot { it == draft.pageId }
                    order.copy(
                        pageIds = filteredIds,
                        currentPageId = if (order.currentPageId == draft.pageId) null else order.currentPageId
                    )
                }
            }
        }
        viewModelScope.launch {
            drafts.forEach { draft ->
                try {
                    runCatching { silentPageDeleter(draft.page) }
                } finally {
                    discardingQuickNotePageIds.remove(draft.pageId)
                }
            }
        }
    }

    /**
     * Immediately commits any empty quick-note draft deletions that were deferred while waiting
     * for the 3D canvas zoom-out spring to settle. Safe to call repeatedly from animation settle
     * callbacks, navigation interruptions, or Activity lifecycle backgrounding.
     */
    fun flushDeferredQuickNoteDraftCleanup() {
        val drained = drainDeferredEmptyQuickNoteDrafts()
        if (drained.isNotEmpty()) {
            launchSilentDraftDeletions(drained)
        }
    }

    private fun flushDeferredQuickNoteDraftCleanupOnCleared() {
        val drained = drainDeferredEmptyQuickNoteDrafts()
        if (drained.isEmpty()) return
        CoroutineScope(SupervisorJob() + flushFallbackDispatcher).launch {
            withContext(NonCancellable) {
                drained.forEach { draft ->
                    runCatching { silentPageDeleter(draft.page) }
                }
            }
        }
    }

    private fun discardPendingQuickNotePageIfEmpty(leavingPageId: String?): Boolean {
        val draft = consumeDiscardablePendingQuickNoteDraft(leavingPageId) ?: return false
        viewModelScope.launch {
            try {
                runCatching { silentPageDeleter(draft.page) }
            } finally {
                discardingQuickNotePageIds.remove(draft.pageId)
            }
        }
        return true
    }

    // region Navigation across the 3 minimalist tiers

    private fun rollbackPendingTransientLassoSplitIfNeeded(): Boolean {
        val pending = pendingTransientLassoSplit ?: return false
        pendingTransientLassoSplit = null
        if (_loadedPageId.value == pending.pageId) {
            _livePageContent.value = pending.preSplitContent
            return true
        }
        return false
    }

    private fun resetTransientCanvasToolState() {
        rollbackPendingTransientLassoSplitIfNeeded()
        _toolState.update {
            it.copy(
                selectedLassoStrokeIds = emptySet(),
                selectedLassoPhotoIds = emptySet(),
                selectedLassoNoteIds = emptySet(),
                selectedLassoPolygon = emptyList(),
                isDrawingActive = false,
                showColorMixer = false,
                smartShapeBanner = null,
                rewindIndicatorDelta = 0
            )
        }
    }

    private fun seedCanvasPageOrder(journalId: String, pageId: String): Boolean {
        val existingOrder = _canvasPageOrder.value
        val existingFilteredIds = existingOrder.pageIds.filterNot { it in discardingQuickNotePageIds }
        if (existingOrder.journalId == journalId && pageId in existingFilteredIds) {
            if (existingOrder.currentPageId != pageId || existingFilteredIds.size != existingOrder.pageIds.size) {
                _canvasPageOrder.value = existingOrder.copy(
                    pageIds = existingFilteredIds,
                    currentPageId = pageId
                )
            }
            return true
        }
        val cachedPages = targetJournalPages.value
        if (cachedPages.isNotEmpty() && cachedPages.first().journalId == journalId) {
            val cachedIds = cachedPages.map { it.id }.filterNot { it in discardingQuickNotePageIds }
            if (pageId in cachedIds) {
                _canvasPageOrder.value = CanvasPageOrderSnapshot(
                    journalId = journalId,
                    pageIds = cachedIds,
                    currentPageId = pageId
                )
                return true
            }
        }
        _canvasPageOrder.value = CanvasPageOrderSnapshot(
            journalId = journalId,
            pageIds = listOf(pageId),
            currentPageId = pageId
        )
        return false
    }

    private fun updateActivePageMetadataIfMatches(
        pageId: String,
        transform: (ActivePageMetadata) -> ActivePageMetadata
    ) {
        _activePageMetadata.update { meta ->
            if (meta?.id == pageId) transform(meta) else meta
        }
    }

    fun openJournalPages(journalId: String) {
        val leavingPageId = (_tier.value as? AppTier.Canvas)?.pageId ?: _activePageId.value
        discardPendingQuickNotePageIfEmpty(leavingPageId)
        flushDeferredQuickNoteDraftCleanup()
        flushPendingPageSave()
        pageLoadJob?.cancel()
        pageLoadJob = null
        canvasPageOrderLoadJob?.cancel()
        canvasPageOrderLoadJob = null
        _loadedPageId.value = null
        _isPageLoading.value = false
        _activePageId.value = null
        _activePageMetadata.value = null
        _canvasPageOrder.value = CanvasPageOrderSnapshot()
        _livePageContent.value = PageContent()
        resetTransientCanvasToolState()
        _activeJournalId.value = journalId
        _tier.value = AppTier.Pages(journalId)
    }

    fun openPageCanvas(
        journalId: String,
        pageId: String,
        autoOpenNewNote: Boolean = false,
        autoEditPhotoId: String? = null
    ) {
        val leavingPageId = (_tier.value as? AppTier.Canvas)?.pageId ?: _activePageId.value
        if (leavingPageId != null && leavingPageId != pageId) {
            discardPendingQuickNotePageIfEmpty(leavingPageId)
        }
        // If user re-enters the still-deferred blank draft before zoom-out settles, restore its
        // pending draft status instead of deleting it; flush all other deferred drafts immediately.
        val restoredDraft = synchronized(deferredQuickNoteDraftLock) {
            deferredEmptyQuickNoteDrafts.remove(pageId)
        }
        if (restoredDraft != null) {
            pendingQuickNoteDraft = restoredDraft
        }
        val otherDeferred = drainDeferredEmptyQuickNoteDrafts(excludePageId = pageId)
        if (otherDeferred.isNotEmpty()) {
            launchSilentDraftDeletions(otherDeferred)
        }
        flushPendingPageSave()
        lastLocationClearJob?.cancel()
        lastLocationClearJob = null
        pageLoadJob?.cancel()
        canvasPageOrderLoadJob?.cancel()
        canvasPageOrderLoadJob = null
        _loadedPageId.value = null
        _isPageLoading.value = true
        _livePageContent.value = PageContent()
        _activeJournalId.value = journalId
        _activePageId.value = pageId
        val cachedPage = targetJournalPages.value.firstOrNull { it.id == pageId }
        if (cachedPage != null) {
            _activePageMetadata.value = cachedPage.toActivePageMetadata()
        } else if (_activePageMetadata.value?.id != pageId) {
            _activePageMetadata.value = ActivePageMetadata(
                id = pageId,
                journalId = journalId,
                title = "",
                paperTemplate = currentPageTemplate.name,
                paperGrainEnabled = currentPageGrainEnabled
            )
        }
        val hasCompletePageOrder = seedCanvasPageOrder(journalId, pageId)
        _tier.value = AppTier.Canvas(
            journalId = journalId,
            pageId = pageId,
            autoOpenNewNote = autoOpenNewNote,
            autoEditPhotoId = autoEditPhotoId
        )
        resetTransientCanvasToolState()
        lassoClipboardPasteStepOnPage = 0
        _undoStack.value = emptyList()
        _redoStack.value = emptyList()
        updateUndoRedoFlags()

        pageLoadJob = viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            val page = pageLoader(pageId)
            if (!isActive || _activePageId.value != pageId) return@launch
            val parsed = page?.let { repository.parsePageContentAsync(it.contentJson) } ?: PageContent()
            if (!isActive || _activePageId.value != pageId) return@launch
            currentPageTemplate = PaperTemplate.entries.firstOrNull { it.name == page?.paperTemplate }
                ?: PaperTemplate.PURE_WHITE
            currentPageGrainEnabled = page?.paperGrainEnabled ?: true
            _activePageMetadata.value = page?.toActivePageMetadata() ?: ActivePageMetadata(
                id = pageId,
                journalId = journalId,
                title = "",
                paperTemplate = currentPageTemplate.name,
                paperGrainEnabled = currentPageGrainEnabled
            )
            _livePageContent.value = parsed
            _loadedPageId.value = pageId
            _isPageLoading.value = false
            _undoStack.value = emptyList()
            _redoStack.value = emptyList()
            updateUndoRedoFlags()
            val currentTier = _tier.value
            if (isActive &&
                currentTier is AppTier.Canvas &&
                currentTier.journalId == journalId &&
                currentTier.pageId == pageId
            ) {
                lastLocationSaver(journalId, pageId)
            }
        }

        if (!hasCompletePageOrder) {
            canvasPageOrderLoadJob = viewModelScope.launch {
                val loadedIds = runCatching { canvasPageOrderLoader(journalId) }
                    .getOrDefault(emptyList())
                    .filterNot { it in discardingQuickNotePageIds }
                if (isActive && _activePageId.value == pageId && _activeJournalId.value == journalId) {
                    val resolvedIds = when {
                        loadedIds.isEmpty() -> listOf(pageId)
                        pageId in loadedIds -> loadedIds
                        else -> loadedIds + pageId
                    }
                    _canvasPageOrder.value = CanvasPageOrderSnapshot(
                        journalId = journalId,
                        pageIds = resolvedIds,
                        currentPageId = pageId
                    )
                }
            }
        }
    }

    fun backToPages(deferEmptyQuickNoteCleanup: Boolean = false) {
        val current = _tier.value
        if (current is AppTier.Canvas) {
            if (deferEmptyQuickNoteCleanup) {
                stageDeferredEmptyQuickNoteDraft(current.pageId)
            } else {
                discardPendingQuickNotePageIfEmpty(current.pageId)
                flushDeferredQuickNoteDraftCleanup()
            }
        } else if (!deferEmptyQuickNoteCleanup) {
            flushDeferredQuickNoteDraftCleanup()
        }
        flushPendingPageSave()
        if (current is AppTier.Canvas) {
            pageLoadJob?.cancel()
            pageLoadJob = null
            canvasPageOrderLoadJob?.cancel()
            canvasPageOrderLoadJob = null
            _loadedPageId.value = null
            _isPageLoading.value = false
            _activePageId.value = null
            _activePageMetadata.value = null
            _canvasPageOrder.value = CanvasPageOrderSnapshot()
            _livePageContent.value = PageContent()
            resetTransientCanvasToolState()
            _tier.value = AppTier.Pages(current.journalId)
            clearLastLocationAsync()
        }
    }

    fun backToSpace() {
        val leavingPageId = (_tier.value as? AppTier.Canvas)?.pageId ?: _activePageId.value
        discardPendingQuickNotePageIfEmpty(leavingPageId)
        flushDeferredQuickNoteDraftCleanup()
        flushPendingPageSave()
        pageLoadJob?.cancel()
        pageLoadJob = null
        canvasPageOrderLoadJob?.cancel()
        canvasPageOrderLoadJob = null
        _loadedPageId.value = null
        _isPageLoading.value = false
        _activePageId.value = null
        _activePageMetadata.value = null
        _canvasPageOrder.value = CanvasPageOrderSnapshot()
        _livePageContent.value = PageContent()
        resetTransientCanvasToolState()
        _tier.value = AppTier.Space
        clearLastLocationAsync()
    }

    fun navigateToAdjacentPage(delta: Int) {
        val current = _tier.value as? AppTier.Canvas ?: return
        val orderSnapshot = _canvasPageOrder.value
        val pageIds = if (orderSnapshot.journalId == current.journalId && orderSnapshot.pageIds.isNotEmpty()) {
            orderSnapshot.pageIds
        } else {
            activeJournalPages.value.map { it.id }
        }
        val idx = pageIds.indexOf(current.pageId)
        if (idx < 0) return
        val target = idx + delta
        if (target in pageIds.indices) {
            openPageCanvas(current.journalId, pageIds[target])
        } else if (delta > 0) {
            // Seamlessly add a new blank page when flipping past the last page
            val discardedDraft = consumeDiscardablePendingQuickNoteDraft(current.pageId)
            viewModelScope.launch {
                if (discardedDraft != null) {
                    try {
                        runCatching { silentPageDeleter(discardedDraft.page) }
                    } finally {
                        discardingQuickNotePageIds.remove(discardedDraft.pageId)
                    }
                }
                val created = pageCreator(current.journalId)
                _canvasPageOrder.update { order ->
                    val baseIds = (if (order.journalId == current.journalId && order.pageIds.isNotEmpty()) {
                        order.pageIds
                    } else {
                        pageIds
                    }).filterNot { it == discardedDraft?.pageId || it in discardingQuickNotePageIds }
                    val updatedIds = if (created.id in baseIds) baseIds else baseIds + created.id
                    CanvasPageOrderSnapshot(
                        journalId = current.journalId,
                        pageIds = updatedIds,
                        currentPageId = created.id
                    )
                }
                _activePageMetadata.value = created.toActivePageMetadata()
                openPageCanvas(current.journalId, created.id)
                showSnackbar("已新建第 ${created.pageIndex + 1} 页")
            }
        }
    }

    // endregion

    // region Journal Management (Tier 1)

    fun createJournal(
        title: String,
        coverType: String,
        coverValue: String,
        template: PaperTemplate,
        coverCropScale: Float = 1f,
        coverCropOffsetX: Float = 0f,
        coverCropOffsetY: Float = 0f,
        coverShowTitle: Boolean = false,
        coverSpineColorArgb: Long? = null
    ) {
        viewModelScope.launch {
            val created = repository.createJournal(
                title = title,
                coverType = coverType,
                coverValue = coverValue,
                defaultTemplate = template,
                coverCropScale = coverCropScale,
                coverCropOffsetX = coverCropOffsetX,
                coverCropOffsetY = coverCropOffsetY,
                coverShowTitle = coverShowTitle,
                coverSpineColorArgb = coverSpineColorArgb
            )
            showSnackbar("已创建笔记本《${created.title}》")
            openJournalPages(created.id)
        }
    }

    fun updateJournal(
        journal: JournalEntity,
        newTitle: String,
        newCoverType: String,
        newCoverValue: String,
        newTemplate: PaperTemplate? = null,
        newCoverCropScale: Float = journal.coverCropScale,
        newCoverCropOffsetX: Float = journal.coverCropOffsetX,
        newCoverCropOffsetY: Float = journal.coverCropOffsetY,
        newCoverShowTitle: Boolean = journal.coverShowTitle,
        newCoverSpineColorArgb: Long? = journal.coverSpineColorArgb
    ) {
        viewModelScope.launch {
            repository.updateJournalMeta(
                journal = journal,
                newTitle = newTitle,
                newCoverType = newCoverType,
                newCoverValue = newCoverValue,
                newTemplate = newTemplate,
                newCoverCropScale = newCoverCropScale,
                newCoverCropOffsetX = newCoverCropOffsetX,
                newCoverCropOffsetY = newCoverCropOffsetY,
                newCoverShowTitle = newCoverShowTitle,
                newCoverSpineColorArgb = newCoverSpineColorArgb
            )
            showSnackbar("已更新《$newTitle》")
        }
    }

    fun renameJournal(
        journal: JournalEntity,
        newTitle: String
    ) {
        viewModelScope.launch {
            repository.renameJournal(journal = journal, newTitle = newTitle)
        }
    }

    fun moveJournalOrder(journalId: String, delta: Int) {
        val current = activeJournals.value.toMutableList()
        val idx = current.indexOfFirst { it.id == journalId }
        val target = idx + delta
        if (idx < 0 || target !in current.indices) return
        val item = current.removeAt(idx)
        current.add(target, item)
        viewModelScope.launch {
            repository.reorderJournals(current.map { it.id })
        }
    }

    fun moveJournalToIndex(journalId: String, targetIndex: Int) {
        val current = activeJournals.value.toMutableList()
        val idx = current.indexOfFirst { it.id == journalId }
        if (idx < 0 || current.size < 2) return
        val clampedTarget = targetIndex.coerceIn(0, current.lastIndex)
        if (idx == clampedTarget) return
        val item = current.removeAt(idx)
        current.add(clampedTarget, item)
        viewModelScope.launch {
            repository.reorderJournals(current.map { it.id })
        }
    }

    fun moveJournalToTrash(journal: JournalEntity) {
        viewModelScope.launch {
            repository.softDeleteJournal(journal.id)
            showSnackbar("《${journal.title}》已移入回收站（保留 30 天）")
        }
    }

    fun restoreJournalFromTrash(journal: JournalEntity) {
        viewModelScope.launch {
            repository.restoreJournal(journal.id)
            showSnackbar("已恢复《${journal.title}》")
        }
    }

    fun permanentlyDeleteJournal(journal: JournalEntity) {
        viewModelScope.launch {
            repository.permanentlyDeleteJournal(journal.id)
            showSnackbar("已彻底删除《${journal.title}》")
        }
    }

    fun importCustomCoverPhoto(
        uri: Uri,
        onImported: (String) -> Unit,
        onImportFinished: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                val res = repository.importPickedImage(uri, "covers")
                if (res != null) {
                    onImported(res.first)
                } else {
                    showSnackbar("封面图片导入失败")
                }
            } finally {
                onImportFinished?.invoke()
            }
        }
    }

    fun loadPagesForJournalOnce(journalId: String, onLoaded: (List<PageEntity>) -> Unit) {
        viewModelScope.launch {
            val pages = repository.getPagesOnce(journalId)
            onLoaded(pages)
        }
    }

    fun renderPageAsCover(page: PageEntity, onRendered: (String?) -> Unit) {
        viewModelScope.launch {
            val file = try {
                pageCoverRenderer(page)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (file != null) {
                onRendered(file.absolutePath)
            } else {
                showSnackbar("画页封面生成失败")
                onRendered(null)
            }
        }
    }

    fun setPageAsJournalCover(
        journal: JournalEntity,
        page: PageEntity,
        onCompleted: ((String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val savedPath = repository.setPageAsJournalCover(journal, page)
            if (savedPath != null) {
                onCompleted?.invoke(savedPath)
                showSnackbar("已设为笔记本封面")
            } else {
                showSnackbar("设置笔记本封面失败")
            }
        }
    }

    fun duplicateJournal(journal: JournalEntity) {
        viewModelScope.launch {
            val copy = repository.duplicateJournal(journal)
            showSnackbar("已复制笔记本《${copy.title}》")
        }
    }

    // endregion

    // region Page Management (Tier 2)

    fun createNewPage(
        journalId: String,
        openImmediately: Boolean = false,
        insertAfterIndex: Int? = null,
        onCreated: ((PageEntity) -> Unit)? = null
    ) {
        flushDeferredQuickNoteDraftCleanup()
        viewModelScope.launch {
            val created = repository.createPage(
                journalId = journalId,
                insertAfterIndex = insertAfterIndex
            )
            if (_tier.value is AppTier.Canvas && _canvasPageOrder.value.journalId == journalId) {
                _canvasPageOrder.update { order ->
                    if (created.id in order.pageIds) {
                        order
                    } else {
                        val updated = order.pageIds.toMutableList()
                        val insertPos = insertAfterIndex?.let { (it + 1).coerceIn(0, updated.size) } ?: updated.size
                        updated.add(insertPos, created.id)
                        order.copy(pageIds = updated)
                    }
                }
            }
            onCreated?.invoke(created)
            if (openImmediately) {
                openPageCanvas(journalId, created.id)
            } else {
                showSnackbar("已新建画页")
            }
        }
    }

    fun createPageWithPhoto(
        journalId: String,
        uri: Uri,
        openImmediately: Boolean = true,
        onImportFinished: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                val imported = photoImporter(uri)
                if (imported == null) {
                    showSnackbar("照片导入失败")
                    return@launch
                }
                val (path, aspect) = imported
                val created = repository.createPage(journalId = journalId)
                val photoItem = CollagePhotoItem(
                    id = "ph_${UUID.randomUUID()}",
                    filePath = path,
                    centerX = 0.5f,
                    centerY = 0.48f,
                    widthNorm = 0.58f,
                    aspectRatio = aspect,
                    rotationDeg = 0f,
                    cropShape = "RECT",
                    borderStyle = com.example.engine.CollagePhotoRenderer.BORDER_STYLE_NONE
                )
                repository.savePageContent(created.id, PageContent(photos = listOf(photoItem)))
                if (openImmediately) {
                    openPageCanvas(journalId, created.id, autoEditPhotoId = photoItem.id)
                } else {
                    showSnackbar("已新建照片拼贴画页")
                }
            } finally {
                onImportFinished?.invoke()
            }
        }
    }

    fun consumeAutoEditPhotoId() {
        val current = _tier.value
        if (current is AppTier.Canvas && current.autoEditPhotoId != null) {
            _tier.value = current.copy(autoEditPhotoId = null)
        }
    }

    fun consumeAutoOpenNewNote() {
        val current = _tier.value
        if (current is AppTier.Canvas && current.autoOpenNewNote) {
            _tier.value = current.copy(autoOpenNewNote = false)
        }
    }

    fun createQuickNotePage(journalId: String) {
        val deferredToFlush = drainDeferredEmptyQuickNoteDrafts()
        deferredToFlush.forEach { draft ->
            cancelPendingPageSave(draft.pageId)
            discardingQuickNotePageIds.add(draft.pageId)
        }
        viewModelScope.launch {
            deferredToFlush.forEach { draft ->
                try {
                    runCatching { silentPageDeleter(draft.page) }
                } finally {
                    discardingQuickNotePageIds.remove(draft.pageId)
                }
            }
            val created = pageCreator(journalId)
            _activePageMetadata.value = created.toActivePageMetadata()
            openPageCanvas(journalId, created.id, autoOpenNewNote = true)
            pendingQuickNoteDraft = PendingQuickNoteDraft(created)
        }
    }

    fun createPageWithNote(
        journalId: String,
        text: String,
        fontStyle: NoteFontStyle,
        colorArgb: Long? = null,
        fontSizeSp: Float,
        backgroundTintArgb: Long,
        openImmediately: Boolean = true,
        pageBackgroundArgb: Long? = null
    ) {
        if (text.isBlank()) return
        viewModelScope.launch {
            val created = repository.createPage(journalId = journalId)
            val resolvedTemplate = PaperTemplate.entries.firstOrNull {
                it.name == created.paperTemplate
            } ?: PaperTemplate.PURE_WHITE
            val resolvedPaperColor = com.example.engine.PaperRenderer.getPaperBaseColor(resolvedTemplate, pageBackgroundArgb)
            val resolvedInkColor = colorArgb ?: com.example.ui.canvas.resolveHighContrastNoteInkColor(resolvedPaperColor)
            val noteItem = CanvasTextNote(
                id = "nt_${UUID.randomUUID()}",
                text = text,
                x = 0.14f,
                y = 0.24f,
                colorArgb = resolvedInkColor,
                fontStyle = fontStyle.name,
                fontSizeSp = fontSizeSp,
                backgroundTintArgb = backgroundTintArgb
            )
            repository.savePageContent(
                created.id,
                PageContent(
                    pageBackgroundArgb = pageBackgroundArgb,
                    notes = listOf(noteItem)
                )
            )
            if (openImmediately) {
                openPageCanvas(journalId, created.id)
            } else {
                showSnackbar("已新建文字便签画页")
            }
        }
    }

    fun duplicatePage(
        page: PageEntity,
        onCreated: ((PageEntity) -> Unit)? = null
    ) {
        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            val created = repository.duplicatePage(page)
            onCreated?.invoke(created)
            showSnackbar("已复制画页")
        }
    }

    fun duplicatePages(pages: List<PageEntity>) {
        if (pages.isEmpty()) return
        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            repository.duplicatePages(pages)
            showSnackbar("已复制 ${pages.size} 张画页")
        }
    }

    fun deletePage(page: PageEntity) {
        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            val snapshot = repository.deletePagesWithSnapshot(listOf(page))
            if (snapshot.deletedPages.isEmpty()) return@launch
            synchronized(deletedPagesSnapshotLock) {
                lastDeletedPagesSnapshot = snapshot
            }
            showSnackbar(
                message = "已删除画页",
                actionLabel = "撤销",
                onAction = { restoreLastDeletedPages(snapshot) }
            )
        }
    }

    fun deletePages(pages: List<PageEntity>) {
        if (pages.isEmpty()) return
        if (pages.size == 1) {
            deletePage(pages.first())
            return
        }
        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            val snapshot = repository.deletePagesWithSnapshot(pages)
            if (snapshot.deletedPages.isEmpty()) return@launch
            synchronized(deletedPagesSnapshotLock) {
                lastDeletedPagesSnapshot = snapshot
            }
            showSnackbar(
                message = "已删除 ${snapshot.deletedPages.size} 张画页",
                actionLabel = "撤销",
                onAction = { restoreLastDeletedPages(snapshot) }
            )
        }
    }

    private data class ProtectedMediaSnapshot(
        val deletedPageJsonList: List<String>,
        val liveContent: PageContent,
        val pendingContents: List<PageContent>,
        val inFlightContents: List<PageContent>,
        val undoContents: List<PageContent>,
        val redoContents: List<PageContent>,
        val clipboardPhotos: List<CollagePhotoItem>
    )

    private fun captureProtectedMediaSnapshot(): ProtectedMediaSnapshot {
        val (pendingContents, inFlightContents) = synchronized(pendingSaveLock) {
            pendingPageSaves.values.toList() to inFlightPageSaves.values.map { it.content }
        }
        val deletedPageJsonList = synchronized(deletedPagesSnapshotLock) {
            buildList {
                lastDeletedPagesSnapshot?.deletedPages?.forEach { add(it.contentJson) }
                restoringDeletedPagesSnapshots.forEach { snapshot ->
                    snapshot.deletedPages.forEach { add(it.contentJson) }
                }
            }
        }
        return ProtectedMediaSnapshot(
            deletedPageJsonList = deletedPageJsonList,
            liveContent = _livePageContent.value,
            pendingContents = pendingContents,
            inFlightContents = inFlightContents,
            undoContents = _undoStack.value.map { it.content },
            redoContents = _redoStack.value.map { it.content },
            clipboardPhotos = _lassoClipboardPhotos.value
        )
    }

    private fun extractProtectedMediaPaths(snapshot: ProtectedMediaSnapshot): Set<String> {
        return buildSet {
            fun addPhotoPaths(content: PageContent) {
                content.photos.forEach { photo ->
                    val path = photo.filePath.trim()
                    if (path.isNotEmpty()) {
                        add(path)
                    }
                }
            }

            snapshot.deletedPageJsonList.forEach { contentJson ->
                PagePhotoPathExtractor.extractPhotoFilePaths(contentJson).forEach { rawPath ->
                    val path = rawPath.trim()
                    if (path.isNotEmpty()) {
                        add(path)
                    }
                }
            }
            addPhotoPaths(snapshot.liveContent)
            snapshot.pendingContents.forEach(::addPhotoPaths)
            snapshot.inFlightContents.forEach(::addPhotoPaths)
            snapshot.undoContents.forEach(::addPhotoPaths)
            snapshot.redoContents.forEach(::addPhotoPaths)
            snapshot.clipboardPhotos.forEach { photo ->
                val path = photo.filePath.trim()
                if (path.isNotEmpty()) {
                    add(path)
                }
            }
        }
    }

    internal fun protectedUndoMediaPaths(): Set<String> {
        return extractProtectedMediaPaths(captureProtectedMediaSnapshot())
    }

    internal suspend fun protectedUndoMediaPathsAsync(): Set<String> {
        val snapshot = captureProtectedMediaSnapshot()
        return withContext(parseDispatcher) {
            extractProtectedMediaPaths(snapshot)
        }
    }

    private fun restoreLastDeletedPages(snapshot: DeletedPagesSnapshot) {
        val shouldRestore = synchronized(deletedPagesSnapshotLock) {
            if (lastDeletedPagesSnapshot !== snapshot) {
                false
            } else {
                lastDeletedPagesSnapshot = null
                restoringDeletedPagesSnapshots.add(snapshot)
                true
            }
        }
        if (!shouldRestore) return
        viewModelScope.launch {
            try {
                deletedPagesRestorer(snapshot)
                val count = snapshot.deletedPages.size
                showSnackbar(if (count == 1) "已恢复画页" else "已恢复 $count 张画页")
            } finally {
                synchronized(deletedPagesSnapshotLock) {
                    restoringDeletedPagesSnapshots.remove(snapshot)
                }
            }
        }
    }

    fun reorderPage(journalId: String, pageId: String, delta: Int) {
        val pages = activeJournalPages.value.toMutableList()
        val idx = pages.indexOfFirst { it.id == pageId }
        val target = idx + delta
        if (idx < 0 || target !in pages.indices) return
        val moved = pages.removeAt(idx)
        pages.add(target, moved)
        viewModelScope.launch {
            repository.reorderPages(journalId, pages.map { it.id })
        }
    }

    fun reorderPages(journalId: String, orderedPageIds: List<String>) {
        if (journalId.isBlank() || orderedPageIds.size < 2) return
        val distinctIds = orderedPageIds.distinct()
        if (distinctIds.size < 2) return
        viewModelScope.launch {
            repository.reorderPages(journalId, distinctIds)
        }
    }

    fun movePageToIndex(journalId: String, pageId: String, targetIndex: Int) {
        viewModelScope.launch {
            val pageIds = (targetJournalPages.value
                .takeIf { list -> list.any { it.id == pageId && it.journalId == journalId } }
                ?.map { it.id }
                ?: repository.getPageIdsOnce(journalId))
                .toMutableList()
            val currentIdx = pageIds.indexOf(pageId)
            if (currentIdx < 0 || pageIds.size < 2) return@launch
            val clampedTarget = targetIndex.coerceIn(0, pageIds.lastIndex)
            if (currentIdx == clampedTarget) return@launch
            val moved = pageIds.removeAt(currentIdx)
            pageIds.add(clampedTarget, moved)
            repository.reorderPages(journalId, pageIds)
        }
    }

    fun movePageToJournal(pageId: String, targetJournalId: String) {
        if (pageId.isBlank() || targetJournalId.isBlank()) {
            showSnackbar("移动画页失败：画页或目标画册无效")
            return
        }
        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            val targetJournal = repository.getJournalOnce(targetJournalId)?.takeIf { it.deletedAt == null }
            if (targetJournal == null) {
                showSnackbar("移动画页失败：目标画册不存在")
                return@launch
            }
            val sourcePage = repository.getPageOnce(pageId)
            if (sourcePage == null) {
                showSnackbar("移动画页失败：未找到对应画页")
                return@launch
            }
            if (sourcePage.journalId == targetJournalId) {
                showSnackbar("画页已在《${targetJournal.title}》中")
                return@launch
            }
            val moved = repository.movePageToJournal(pageId, targetJournalId)
            if (!moved) {
                showSnackbar("移动画页失败，请重试")
                return@launch
            }
            syncActivePageMovedToJournal(setOf(pageId), targetJournalId)
            showSnackbar("已移动至《${targetJournal.title}》")
        }
    }

    fun movePageToJournal(page: PageEntity, targetJournal: JournalEntity) {
        movePageToJournal(page.id, targetJournal.id)
    }

    fun movePagesToJournalByIds(pageIds: List<String>, targetJournalId: String) {
        val distinctIds = pageIds.filter { it.isNotBlank() }.distinct()
        if (distinctIds.isEmpty() || targetJournalId.isBlank()) {
            showSnackbar("移动画页失败：画页或目标画册无效")
            return
        }
        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            val targetJournal = repository.getJournalOnce(targetJournalId)?.takeIf { it.deletedAt == null }
            if (targetJournal == null) {
                showSnackbar("移动画页失败：目标画册不存在")
                return@launch
            }
            val resolvedPages = repository.getPageJournalProjectionsByIds(distinctIds)
            if (resolvedPages.isEmpty()) {
                showSnackbar("移动画页失败：未找到对应画页")
                return@launch
            }
            if (resolvedPages.all { it.journalId == targetJournalId }) {
                showSnackbar("画页已在《${targetJournal.title}》中")
                return@launch
            }
            val movedResult = repository.movePageProjectionsToJournalInternal(resolvedPages, targetJournalId)
            if (movedResult == null || movedResult.movedPageIds.isEmpty()) {
                showSnackbar("移动画页失败，请重试")
                return@launch
            }
            syncActivePageMovedToJournal(movedResult.movedPageIds.toSet(), targetJournalId)
            val count = movedResult.movedPageIds.size
            showSnackbar(
                if (count == 1) "已移动至《${targetJournal.title}》"
                else "已将 $count 张画页移动至《${targetJournal.title}》"
            )
        }
    }

    fun movePagesToJournal(pages: List<PageEntity>, targetJournal: JournalEntity) {
        if (pages.isEmpty()) {
            showSnackbar("移动画页失败：未选择画页")
            return
        }
        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            if (pages.all { it.journalId == targetJournal.id }) {
                showSnackbar("画页已在《${targetJournal.title}》中")
                return@launch
            }
            val movedResult = repository.movePagesToJournalInternal(pages, targetJournal.id)
            if (movedResult == null || movedResult.movedPageIds.isEmpty()) {
                showSnackbar("移动画页失败，请重试")
                return@launch
            }
            syncActivePageMovedToJournal(movedResult.movedPageIds.toSet(), targetJournal.id)
            val count = movedResult.movedPageIds.size
            showSnackbar(
                if (count == 1) "已移动至《${targetJournal.title}》"
                else "已将 $count 张画页移动至《${targetJournal.title}》"
            )
        }
    }

    private suspend fun syncActivePageMovedToJournal(movedPageIds: Set<String>, targetJournalId: String) {
        val activeId = _activePageId.value ?: return
        if (activeId !in movedPageIds) return
        clearPendingQuickNoteIfMatches(activeId)
        _activeJournalId.value = targetJournalId
        updateActivePageMetadataIfMatches(activeId) { it.copy(journalId = targetJournalId) }
        if (_tier.value is AppTier.Canvas) {
            val destIds = runCatching { canvasPageOrderLoader(targetJournalId) }
                .getOrDefault(emptyList())
                .let { ids -> if (activeId in ids) ids else ids + activeId }
            _canvasPageOrder.value = CanvasPageOrderSnapshot(
                journalId = targetJournalId,
                pageIds = destIds,
                currentPageId = activeId
            )
            _tier.value = AppTier.Canvas(targetJournalId, activeId)
        }
    }

    fun applyPaperTemplate(pageId: String, template: PaperTemplate, applyToWholeJournal: Boolean) {
        val journalId = if (applyToWholeJournal) _activeJournalId.value else null
        if (!applyToWholeJournal || journalId == null) {
            if (_loadedPageId.value == pageId && _activePageId.value == pageId && !_isPageLoading.value) {
                val previousTemplate = currentPageTemplate
                if (previousTemplate != template) {
                    pushPageHistorySnapshot(
                        PageHistorySnapshot(
                            content = _livePageContent.value,
                            paperTemplate = previousTemplate,
                            paperGrainEnabled = currentPageGrainEnabled
                        )
                    )
                    currentPageTemplate = template
                    updateActivePageMetadataIfMatches(pageId) { it.copy(paperTemplate = template.name) }
                    clearPendingQuickNoteIfMatches(pageId)
                }
            } else if (pendingQuickNoteDraft?.let { it.pageId == pageId && it.initialPaperTemplate != template.name } == true) {
                clearPendingQuickNoteIfMatches(pageId)
            }
            viewModelScope.launch {
                pageTemplateSaver(pageId, template, null)
                showSnackbar("已切换为「${template.label}」")
            }
            return
        }

        viewModelScope.launch {
            val snapshot = journalTemplateSnapshotReader(journalId)
            val isSameActiveLoadedPage = _loadedPageId.value == pageId &&
                _activePageId.value == pageId &&
                _activeJournalId.value == journalId &&
                !_isPageLoading.value
            if (isSameActiveLoadedPage) {
                val previousTemplate = currentPageTemplate
                val previousDefaultTemplate = snapshot?.defaultTemplate ?: previousTemplate
                val previousPageTemplates = snapshot?.pageTemplates ?: mapOf(pageId to previousTemplate)
                val hasJournalWideDifference = previousTemplate != template ||
                    previousDefaultTemplate != template ||
                    previousPageTemplates.values.any { it != template }
                if (hasJournalWideDifference) {
                    val journalChange = snapshot?.let {
                        JournalTemplateHistoryChange(
                            journalId = journalId,
                            previousDefaultTemplate = it.defaultTemplate,
                            previousPageTemplates = it.pageTemplates,
                            appliedTemplate = template
                        )
                    }
                    pushPageHistorySnapshot(
                        PageHistorySnapshot(
                            content = _livePageContent.value,
                            paperTemplate = previousTemplate,
                            paperGrainEnabled = currentPageGrainEnabled,
                            journalTemplateChange = journalChange
                        )
                    )
                    currentPageTemplate = template
                    updateActivePageMetadataIfMatches(pageId) { it.copy(paperTemplate = template.name) }
                    clearPendingQuickNoteIfMatches(pageId)
                }
            } else if (pendingQuickNoteDraft?.let { it.pageId == pageId && it.initialPaperTemplate != template.name } == true) {
                clearPendingQuickNoteIfMatches(pageId)
            }
            pageTemplateSaver(pageId, template, journalId)
            showSnackbar("已为整本应用「${template.label}」")
        }
    }

    fun togglePageGrain(pageId: String, enabled: Boolean, applyToWholeJournal: Boolean = false) {
        val journalId = if (applyToWholeJournal) _activeJournalId.value else null
        if (!applyToWholeJournal || journalId == null) {
            if (_loadedPageId.value == pageId && _activePageId.value == pageId && !_isPageLoading.value) {
                val previousGrain = currentPageGrainEnabled
                if (previousGrain != enabled) {
                    pushPageHistorySnapshot(
                        PageHistorySnapshot(
                            content = _livePageContent.value,
                            paperTemplate = currentPageTemplate,
                            paperGrainEnabled = previousGrain
                        )
                    )
                    currentPageGrainEnabled = enabled
                    updateActivePageMetadataIfMatches(pageId) { it.copy(paperGrainEnabled = enabled) }
                    clearPendingQuickNoteIfMatches(pageId)
                }
            } else if (pendingQuickNoteDraft?.let { it.pageId == pageId && it.initialPaperGrainEnabled != enabled } == true) {
                clearPendingQuickNoteIfMatches(pageId)
            }
            viewModelScope.launch {
                pageGrainSaver(pageId, enabled)
            }
            return
        }

        viewModelScope.launch {
            val snapshot = journalGrainSnapshotReader(journalId)
            val isSameActiveLoadedPage = _loadedPageId.value == pageId &&
                _activePageId.value == pageId &&
                _activeJournalId.value == journalId &&
                !_isPageLoading.value
            if (isSameActiveLoadedPage) {
                val previousGrain = currentPageGrainEnabled
                val previousDefaultGrain = snapshot?.defaultPaperGrainEnabled ?: previousGrain
                val previousPageGrains = snapshot?.pageGrains ?: mapOf(pageId to previousGrain)
                val hasJournalWideDifference = previousGrain != enabled ||
                    previousDefaultGrain != enabled ||
                    previousPageGrains.values.any { it != enabled }
                if (hasJournalWideDifference) {
                    val journalChange = snapshot?.let {
                        JournalGrainHistoryChange(
                            journalId = journalId,
                            previousDefaultGrainEnabled = it.defaultPaperGrainEnabled,
                            previousPageGrains = it.pageGrains,
                            appliedGrainEnabled = enabled
                        )
                    }
                    pushPageHistorySnapshot(
                        PageHistorySnapshot(
                            content = _livePageContent.value,
                            paperTemplate = currentPageTemplate,
                            paperGrainEnabled = previousGrain,
                            journalGrainChange = journalChange
                        )
                    )
                    currentPageGrainEnabled = enabled
                    updateActivePageMetadataIfMatches(pageId) { it.copy(paperGrainEnabled = enabled) }
                    clearPendingQuickNoteIfMatches(pageId)
                }
            } else if (pendingQuickNoteDraft?.let { it.pageId == pageId && it.initialPaperGrainEnabled != enabled } == true) {
                clearPendingQuickNoteIfMatches(pageId)
            }
            journalGrainSaver(journalId, enabled)
            val app = getApplication<Application>()
            showSnackbar(
                if (enabled) {
                    app.getString(R.string.snackbar_journal_grain_enabled)
                } else {
                    app.getString(R.string.snackbar_journal_grain_disabled)
                }
            )
        }
    }

    fun setPageBackgroundTint(pageId: String, tintArgb: Long?, applyToWholeJournal: Boolean = false) {
        val journalId = if (applyToWholeJournal) _activeJournalId.value else null
        if (!applyToWholeJournal || journalId == null) {
            if (_activePageId.value == pageId) {
                val current = _livePageContent.value
                commitContentMutation(current.copy(pageBackgroundArgb = tintArgb))
            } else {
                viewModelScope.launch {
                    flushPendingPageSaveAndAwait()
                    val page = pageLoader(pageId) ?: return@launch
                    val content = repository.parsePageContentAsync(page.contentJson)
                    if (content.pageBackgroundArgb != tintArgb) {
                        clearPendingQuickNoteIfMatches(pageId)
                    }
                    enqueuePageSave(pageId, content.copy(pageBackgroundArgb = tintArgb))
                }
            }
            return
        }

        viewModelScope.launch {
            flushPendingPageSaveAndAwait()
            val snapshot = journalBackgroundTintSnapshotReader(journalId)
            val isSameActiveLoadedPage = _loadedPageId.value == pageId &&
                _activePageId.value == pageId &&
                _activeJournalId.value == journalId &&
                !_isPageLoading.value
            if (isSameActiveLoadedPage) {
                val previousContent = _livePageContent.value
                val previousTint = previousContent.pageBackgroundArgb
                val previousDefaultTint = snapshot?.defaultPageBackgroundArgb
                val previousPageBackgrounds = snapshot?.pageBackgrounds ?: mapOf(pageId to previousTint)
                val hasJournalWideDifference = previousTint != tintArgb ||
                    previousDefaultTint != tintArgb ||
                    previousPageBackgrounds.values.any { it != tintArgb }
                if (hasJournalWideDifference) {
                    val journalChange = snapshot?.let {
                        JournalBackgroundTintHistoryChange(
                            journalId = journalId,
                            previousDefaultBackgroundArgb = it.defaultPageBackgroundArgb,
                            previousPageBackgrounds = it.pageBackgrounds,
                            appliedBackgroundArgb = tintArgb
                        )
                    }
                    pushPageHistorySnapshot(
                        PageHistorySnapshot(
                            content = previousContent,
                            paperTemplate = currentPageTemplate,
                            paperGrainEnabled = currentPageGrainEnabled,
                            journalBackgroundTintChange = journalChange
                        )
                    )
                    _livePageContent.value = previousContent.copy(pageBackgroundArgb = tintArgb)
                    clearPendingQuickNoteIfMatches(pageId)
                }
            } else if (pendingQuickNoteDraft?.pageId == pageId) {
                clearPendingQuickNoteIfMatches(pageId)
            }
            journalBackgroundTintSaver(journalId, tintArgb)
            val app = getApplication<Application>()
            showSnackbar(
                if (tintArgb == null) {
                    app.getString(R.string.snackbar_journal_tint_reset)
                } else {
                    app.getString(R.string.snackbar_journal_tint_applied)
                }
            )
        }
    }

    // endregion

    // region Canvas Tools, Undo/Redo, Collage, Text & Instant Async Persistence (Tier 3)

    private fun pushPageHistorySnapshot(snapshot: PageHistorySnapshot) {
        pushPageHistorySnapshots(listOf(snapshot))
    }

    private fun pushPageHistorySnapshots(snapshots: List<PageHistorySnapshot>) {
        if (snapshots.isEmpty()) return
        _undoStack.value = (_undoStack.value + snapshots).takeLast(maxHistorySteps)
        _redoStack.value = emptyList()
        updateUndoRedoFlags()
    }

    internal fun resolveCanvasAspectRatioForMutation(
        previous: PageContent,
        mutated: PageContent,
        activeCanvasAspectRatio: Float? = currentCanvasAspectRatio
    ): Float? {
        val previousValid = CanvasAspectRatioSpec.sanitizeOrNull(previous.canvasAspectRatio)
        if (previous.hasVisualContent && previousValid != null) {
            return previousValid
        }
        val activeValid = CanvasAspectRatioSpec.sanitizeOrNull(activeCanvasAspectRatio)
        val mutatedValid = CanvasAspectRatioSpec.sanitizeOrNull(mutated.canvasAspectRatio)
        return if (mutated.hasVisualContent) {
            activeValid ?: mutatedValid ?: previousValid
        } else {
            mutatedValid
        }
    }

    private fun commitContentMutation(
        newContent: PageContent,
        intermediateContent: PageContent? = null
    ): Boolean {
        val pageId = _loadedPageId.value
        if (pageId == null || pageId != _activePageId.value || _isPageLoading.value) return false

        val current = _livePageContent.value
        val pendingSplit = pendingTransientLassoSplit?.takeIf { it.pageId == pageId }
        val historyBaseContent = pendingSplit?.preSplitContent ?: current
        pendingTransientLassoSplit = null
        val resolvedAspectRatio = resolveCanvasAspectRatioForMutation(
            previous = historyBaseContent,
            mutated = newContent
        )
        val contentToCommit = if (newContent.canvasAspectRatio == resolvedAspectRatio) {
            newContent
        } else {
            newContent.copy(canvasAspectRatio = resolvedAspectRatio)
        }

        val previous = PageHistorySnapshot(
            content = historyBaseContent,
            paperTemplate = currentPageTemplate,
            paperGrainEnabled = currentPageGrainEnabled
        )
        val snapshotsToPush = if (intermediateContent != null) {
            val resolvedIntermediateAspectRatio = resolveCanvasAspectRatioForMutation(
                previous = historyBaseContent,
                mutated = intermediateContent
            )
            val intermediateToCommit = if (intermediateContent.canvasAspectRatio == resolvedIntermediateAspectRatio) {
                intermediateContent
            } else {
                intermediateContent.copy(canvasAspectRatio = resolvedIntermediateAspectRatio)
            }
            listOf(
                previous,
                PageHistorySnapshot(
                    content = intermediateToCommit,
                    paperTemplate = currentPageTemplate,
                    paperGrainEnabled = currentPageGrainEnabled
                )
            )
        } else {
            listOf(previous)
        }
        pushPageHistorySnapshots(snapshotsToPush)
        _livePageContent.value = contentToCommit
        if (contentToCommit.hasVisualContent || contentToCommit.pageBackgroundArgb != current.pageBackgroundArgb) {
            clearPendingQuickNoteIfMatches(pageId)
        }

        scheduleDebouncedPageSave(pageId, contentToCommit)
        return true
    }

    fun addStroke(stroke: CanvasStroke, preSnapRawStroke: CanvasStroke? = null) {
        val current = _livePageContent.value
        val intermediateContent = preSnapRawStroke?.let { raw ->
            current.copy(strokes = current.strokes + raw)
        }
        commitContentMutation(
            newContent = current.copy(strokes = current.strokes + stroke),
            intermediateContent = intermediateContent
        )
    }

    fun transformSelectedStrokes(
        selectedIds: Set<String>,
        dxNorm: Float,
        dyNorm: Float,
        scaleFactor: Float,
        rotationRad: Float,
        pivotX: Float,
        pivotY: Float,
        aspectRatio: Float = 1f
    ) {
        val selectedPhotoIds = _toolState.value.selectedLassoPhotoIds
        val selectedNoteIds = _toolState.value.selectedLassoNoteIds
        if (selectedIds.isEmpty() && selectedPhotoIds.isEmpty() && selectedNoteIds.isEmpty()) return
        val isNoOpTransform = kotlin.math.abs(dxNorm) < 1e-6f &&
            kotlin.math.abs(dyNorm) < 1e-6f &&
            kotlin.math.abs(scaleFactor - 1f) < 1e-5f &&
            kotlin.math.abs(rotationRad) < 1e-5f
        if (isNoOpTransform) return
        val current = _livePageContent.value
        val updatedStrokes = if (selectedIds.isEmpty()) {
            current.strokes
        } else {
            val lastEraserIndex = current.strokes.indexOfLast { it.tool == BrushTool.ERASER.name }
            val needsLiftAboveEraser = lastEraserIndex >= 0 && current.strokes.withIndex().any { (idx, s) ->
                idx < lastEraserIndex && s.id in selectedIds
            }
            if (needsLiftAboveEraser) {
                val kept = ArrayList<CanvasStroke>(current.strokes.size)
                val lifted = ArrayList<CanvasStroke>()
                for (stroke in current.strokes) {
                    if (stroke.id !in selectedIds) {
                        kept.add(stroke)
                    } else {
                        lifted.add(
                            LassoStrokeGeometry.transformStroke(
                                stroke = stroke,
                                dxNorm = dxNorm,
                                dyNorm = dyNorm,
                                scaleFactor = scaleFactor,
                                rotationRad = rotationRad,
                                pivotX = pivotX,
                                pivotY = pivotY,
                                aspectRatio = aspectRatio
                            )
                        )
                    }
                }
                kept.addAll(lifted)
                kept
            } else {
                current.strokes.map { stroke ->
                    if (stroke.id !in selectedIds) stroke
                    else LassoStrokeGeometry.transformStroke(
                        stroke = stroke,
                        dxNorm = dxNorm,
                        dyNorm = dyNorm,
                        scaleFactor = scaleFactor,
                        rotationRad = rotationRad,
                        pivotX = pivotX,
                        pivotY = pivotY,
                        aspectRatio = aspectRatio
                    )
                }
            }
        }
        val updatedPhotos = if (selectedPhotoIds.isEmpty()) {
            current.photos
        } else {
            current.photos.map { photo ->
                if (photo.id !in selectedPhotoIds) photo
                else LassoStrokeGeometry.transformPhoto(
                    photo = photo,
                    dxNorm = dxNorm,
                    dyNorm = dyNorm,
                    scaleFactor = scaleFactor,
                    rotationRad = rotationRad,
                    pivotX = pivotX,
                    pivotY = pivotY,
                    aspectRatio = aspectRatio
                )
            }
        }
        val updatedNotes = if (selectedNoteIds.isEmpty()) {
            current.notes
        } else {
            current.notes.map { note ->
                if (note.id !in selectedNoteIds) note
                else LassoStrokeGeometry.transformNote(
                    note = note,
                    dxNorm = dxNorm,
                    dyNorm = dyNorm,
                    scaleFactor = scaleFactor,
                    rotationRad = rotationRad,
                    pivotX = pivotX,
                    pivotY = pivotY,
                    aspectRatio = aspectRatio
                )
            }
        }
        if (commitContentMutation(current.copy(strokes = updatedStrokes, photos = updatedPhotos, notes = updatedNotes))) {
            val currentPoly = _toolState.value.selectedLassoPolygon
            if (currentPoly.size >= 3) {
                val transformedPoly = LassoStrokeGeometry.transformPolygon(
                    polygon = currentPoly,
                    dxNorm = dxNorm,
                    dyNorm = dyNorm,
                    scaleFactor = scaleFactor,
                    rotationRad = rotationRad,
                    pivotX = pivotX,
                    pivotY = pivotY,
                    aspectRatio = aspectRatio
                )
                _toolState.update { it.copy(selectedLassoPolygon = transformedPoly) }
            }
        }
    }

    /**
     * Selects visible stroke fragments, freehand-cropped collage photos, and text notes inside
     * [polygon], discarding stroke segments already covered by chronologically subsequent
     * [BrushTool.ERASER] strokes so erased marks never resurrect when moved or stamped.
     */
    fun selectStrokesByLassoPolygon(
        polygon: List<StrokePoint>,
        canvasWidth: Float,
        canvasHeight: Float,
        noteTopSafeOffsetsNormY: Map<String, Float> = emptyMap()
    ): Set<String> {
        rollbackPendingTransientLassoSplitIfNeeded()
        val current = _livePageContent.value
        val strokeClipResult = LassoStrokeGeometry.clipStrokesForLassoPolygon(
            strokes = current.strokes,
            lassoPolygon = polygon,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        val photoClipResult = LassoStrokeGeometry.clipPhotosForLassoPolygon(
            photos = current.photos,
            lassoPolygon = polygon,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        val selectedNoteIds = LassoStrokeGeometry.selectNotesForLassoPolygon(
            notes = current.notes,
            lassoPolygon = polygon,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            noteTopSafeOffsetsNormY = noteTopSafeOffsetsNormY
        )
        if (photoClipResult.didModifyPhotos) {
            val pageId = _loadedPageId.value
            if (pageId == null || pageId != _activePageId.value || _isPageLoading.value) {
                return emptySet()
            }
            val nextContent = current.copy(
                strokes = if (strokeClipResult.didModifyStrokes) strokeClipResult.updatedStrokes else current.strokes,
                photos = photoClipResult.updatedPhotos
            )
            pendingTransientLassoSplit = PendingTransientLassoSplit(
                pageId = pageId,
                preSplitContent = current,
                splitContent = nextContent
            )
            _livePageContent.value = nextContent
        } else if (strokeClipResult.didModifyStrokes) {
            val nextContent = current.copy(
                strokes = strokeClipResult.updatedStrokes
            )
            if (!commitContentMutation(nextContent)) {
                return emptySet()
            }
        }
        val hasSelection = strokeClipResult.selectedIds.isNotEmpty() ||
            photoClipResult.selectedPhotoIds.isNotEmpty() ||
            selectedNoteIds.isNotEmpty()
        val savedOutline = if (hasSelection) {
            LassoStrokeGeometry.normalizeLassoOutlinePolygon(polygon)
        } else {
            emptyList()
        }
        _toolState.update {
            it.copy(
                selectedLassoStrokeIds = strokeClipResult.selectedIds,
                selectedLassoPhotoIds = photoClipResult.selectedPhotoIds,
                selectedLassoNoteIds = selectedNoteIds,
                selectedLassoPolygon = savedOutline
            )
        }
        return strokeClipResult.selectedIds
    }

    private fun computeUniformSelectionGroupOffset(
        strokes: List<CanvasStroke>,
        photos: List<CollagePhotoItem>,
        desiredDx: Float,
        desiredDy: Float,
        notes: List<CanvasTextNote> = emptyList()
    ): Pair<Float, Float> {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (stroke in strokes) {
            for (pt in stroke.points) {
                if (pt.x < minX) minX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.x > maxX) maxX = pt.x
                if (pt.y > maxY) maxY = pt.y
            }
        }
        val aspect = CanvasAspectRatioSpec.resolveOrDefault(currentCanvasAspectRatio)
        for (photo in photos) {
            val halfW = (photo.widthNorm * 0.5f).coerceAtLeast(0.02f)
            val halfH = (halfW * aspect / CollagePhotoRenderer.effectiveAspectRatio(photo)).coerceAtLeast(0.02f)
            if (photo.centerX - halfW < minX) minX = photo.centerX - halfW
            if (photo.centerY - halfH < minY) minY = photo.centerY - halfH
            if (photo.centerX + halfW > maxX) maxX = photo.centerX + halfW
            if (photo.centerY + halfH > maxY) maxY = photo.centerY + halfH
        }
        val estW = 1000f
        val estH = (1000f / aspect).coerceAtLeast(100f)
        for (note in notes) {
            val b = LassoStrokeGeometry.estimateNoteNormalizedBounds(note, estW, estH)
            if (b[0] < minX) minX = b[0]
            if (b[1] < minY) minY = b[1]
            if (b[2] > maxX) maxX = b[2]
            if (b[3] > maxY) maxY = b[3]
        }
        if (minX > maxX || minY > maxY) return 0f to 0f

        val dx = when {
            desiredDx == 0f -> 0f
            maxX + desiredDx <= LASSO_BOUNDS_MAX && minX + desiredDx >= LASSO_BOUNDS_MIN -> desiredDx
            desiredDx > 0f && minX - desiredDx >= LASSO_BOUNDS_MIN && maxX - desiredDx <= LASSO_BOUNDS_MAX -> -desiredDx
            desiredDx < 0f && maxX - desiredDx <= LASSO_BOUNDS_MAX && minX - desiredDx >= LASSO_BOUNDS_MIN -> -desiredDx
            else -> {
                val maxAllowed = (LASSO_BOUNDS_MAX - maxX).coerceAtLeast(0f)
                val minAllowed = (LASSO_BOUNDS_MIN - minX).coerceAtMost(0f)
                desiredDx.coerceIn(minAllowed, maxAllowed)
            }
        }
        val dy = when {
            desiredDy == 0f -> 0f
            maxY + desiredDy <= LASSO_BOUNDS_MAX && minY + desiredDy >= LASSO_BOUNDS_MIN -> desiredDy
            desiredDy > 0f && minY - desiredDy >= LASSO_BOUNDS_MIN && maxY - desiredDy <= LASSO_BOUNDS_MAX -> -desiredDy
            desiredDy < 0f && maxY - desiredDy <= LASSO_BOUNDS_MAX && minY - desiredDy >= LASSO_BOUNDS_MIN -> -desiredDy
            else -> {
                val maxAllowed = (LASSO_BOUNDS_MAX - maxY).coerceAtLeast(0f)
                val minAllowed = (LASSO_BOUNDS_MIN - minY).coerceAtMost(0f)
                desiredDy.coerceIn(minAllowed, maxAllowed)
            }
        }
        return dx to dy
    }

    private fun cloneStrokesWithNewIds(
        source: List<CanvasStroke>,
        dx: Float,
        dy: Float
    ): List<CanvasStroke> {
        return source.map { stroke ->
            stroke.copy(
                id = "s_${UUID.randomUUID()}",
                points = stroke.points.map { pt ->
                    pt.copy(x = pt.x + dx, y = pt.y + dy)
                }
            )
        }
    }

    private fun clonePhotosWithNewIds(
        source: List<CollagePhotoItem>,
        dx: Float,
        dy: Float
    ): List<CollagePhotoItem> {
        return source.map { photo ->
            photo.copy(
                id = "ph_${UUID.randomUUID()}",
                centerX = photo.centerX + dx,
                centerY = photo.centerY + dy,
                cropPolygon = photo.cropPolygon?.map { it.copy() },
                cutoutHoles = photo.cutoutHoles.map { hole -> hole.map { it.copy() } }
            )
        }
    }

    private fun cloneNotesWithNewIds(
        source: List<CanvasTextNote>,
        dx: Float,
        dy: Float
    ): List<CanvasTextNote> {
        return source.map { note ->
            note.copy(
                id = "note_${UUID.randomUUID()}",
                x = (note.x + dx).coerceIn(0.01f, 0.94f),
                y = (note.y + dy).coerceIn(0.01f, 0.94f)
            )
        }
    }

    private fun formatMixedSelectionSummary(
        strokeCount: Int,
        photoCount: Int,
        noteCount: Int
    ): String {
        val parts = ArrayList<String>(3)
        if (strokeCount > 0) parts.add("$strokeCount 笔")
        if (photoCount > 0) parts.add("$photoCount 张照片")
        if (noteCount > 0) parts.add("$noteCount 条便签")
        return parts.joinToString("、")
    }

    fun stampSelectedStrokes(): Boolean {
        val ids = _toolState.value.selectedLassoStrokeIds
        val photoIds = _toolState.value.selectedLassoPhotoIds
        val noteIds = _toolState.value.selectedLassoNoteIds
        if (ids.isEmpty() && photoIds.isEmpty() && noteIds.isEmpty()) return false
        val current = _livePageContent.value
        val selectedStrokes = current.strokes.filter { it.id in ids }
        val selectedPhotos = current.photos.filter { it.id in photoIds }
        val selectedNotes = current.notes.filter { it.id in noteIds }
        if (selectedStrokes.isEmpty() && selectedPhotos.isEmpty() && selectedNotes.isEmpty()) return false
        val (dx, dy) = computeUniformSelectionGroupOffset(
            strokes = selectedStrokes,
            photos = selectedPhotos,
            desiredDx = LASSO_STAMP_OFFSET_X,
            desiredDy = LASSO_STAMP_OFFSET_Y,
            notes = selectedNotes
        )
        val strokeCopies = cloneStrokesWithNewIds(selectedStrokes, dx, dy)
        val photoCopies = clonePhotosWithNewIds(selectedPhotos, dx, dy)
        val noteCopies = cloneNotesWithNewIds(selectedNotes, dx, dy)
        val nextContent = current.copy(
            strokes = current.strokes + strokeCopies,
            photos = current.photos + photoCopies,
            notes = current.notes + noteCopies
        )
        if (commitContentMutation(nextContent)) {
            val shiftedOutline = _toolState.value.selectedLassoPolygon.map { pt ->
                NormalizedPoint(pt.x + dx, pt.y + dy)
            }
            _toolState.update {
                it.copy(
                    selectedLassoStrokeIds = strokeCopies.map { c -> c.id }.toSet(),
                    selectedLassoPhotoIds = photoCopies.map { c -> c.id }.toSet(),
                    selectedLassoNoteIds = noteCopies.map { c -> c.id }.toSet(),
                    selectedLassoPolygon = shiftedOutline
                )
            }
            val msg = when {
                noteCopies.isNotEmpty() ->
                    "已盖章复制 ${formatMixedSelectionSummary(strokeCopies.size, photoCopies.size, noteCopies.size)}"
                strokeCopies.isNotEmpty() && photoCopies.isNotEmpty() ->
                    "已盖章复制 ${strokeCopies.size} 笔与 ${photoCopies.size} 张照片"
                photoCopies.isNotEmpty() ->
                    "已盖章复制 ${photoCopies.size} 张剪裁照片"
                else ->
                    "已盖章复制 ${strokeCopies.size} 笔"
            }
            showSnackbar(msg)
            return true
        }
        return false
    }

    /**
     * Stamps an independent copy of the active lasso selection centered at
     * ([targetCenterXNorm], [targetCenterYNorm]) while keeping the original floating
     * selection active for rapid consecutive tap-stamping. Each stamp pushes its own
     * history snapshot so stamps can be undone/redone one by one.
     */
    fun stampSelectedStrokesAt(
        targetCenterXNorm: Float,
        targetCenterYNorm: Float,
        scaleFactor: Float = 1f,
        rotationRad: Float = 0f,
        pivotX: Float = Float.NaN,
        pivotY: Float = Float.NaN,
        aspectRatio: Float = CanvasAspectRatioSpec.resolveOrDefault(currentCanvasAspectRatio)
    ): Boolean {
        if (!targetCenterXNorm.isFinite() || !targetCenterYNorm.isFinite()) return false
        val ids = _toolState.value.selectedLassoStrokeIds
        val photoIds = _toolState.value.selectedLassoPhotoIds
        val noteIds = _toolState.value.selectedLassoNoteIds
        if (ids.isEmpty() && photoIds.isEmpty() && noteIds.isEmpty()) return false
        val current = _livePageContent.value
        val selectedStrokes = current.strokes.filter { it.id in ids }
        val selectedPhotos = current.photos.filter { it.id in photoIds }
        val selectedNotes = current.notes.filter { it.id in noteIds }
        if (selectedStrokes.isEmpty() && selectedPhotos.isEmpty() && selectedNotes.isEmpty()) return false

        val safeScale = if (scaleFactor.isFinite()) scaleFactor.coerceIn(0.2f, 5.0f) else 1f
        val safeRotationRad = if (rotationRad.isFinite()) rotationRad else 0f
        val safeAspect = if (aspectRatio.isFinite() && aspectRatio > 0f) {
            aspectRatio
        } else {
            CanvasAspectRatioSpec.resolveOrDefault(currentCanvasAspectRatio)
        }
        val estW = 1000f
        val estH = (1000f / safeAspect).coerceAtLeast(100f)

        var origMinX = Float.MAX_VALUE
        var origMinY = Float.MAX_VALUE
        var origMaxX = -Float.MAX_VALUE
        var origMaxY = -Float.MAX_VALUE
        for (stroke in selectedStrokes) {
            for (pt in stroke.points) {
                if (pt.x < origMinX) origMinX = pt.x
                if (pt.y < origMinY) origMinY = pt.y
                if (pt.x > origMaxX) origMaxX = pt.x
                if (pt.y > origMaxY) origMaxY = pt.y
            }
        }
        for (photo in selectedPhotos) {
            val halfW = (photo.widthNorm * 0.5f).coerceAtLeast(0.02f)
            val halfH = (halfW * safeAspect / CollagePhotoRenderer.effectiveAspectRatio(photo)).coerceAtLeast(0.02f)
            if (photo.centerX - halfW < origMinX) origMinX = photo.centerX - halfW
            if (photo.centerY - halfH < origMinY) origMinY = photo.centerY - halfH
            if (photo.centerX + halfW > origMaxX) origMaxX = photo.centerX + halfW
            if (photo.centerY + halfH > origMaxY) origMaxY = photo.centerY + halfH
        }
        for (note in selectedNotes) {
            val b = LassoStrokeGeometry.estimateNoteNormalizedBounds(note, estW, estH)
            if (b[0] < origMinX) origMinX = b[0]
            if (b[1] < origMinY) origMinY = b[1]
            if (b[2] > origMaxX) origMaxX = b[2]
            if (b[3] > origMaxY) origMaxY = b[3]
        }
        if (origMinX > origMaxX || origMinY > origMaxY) return false

        val origCenterX = (origMinX + origMaxX) * 0.5f
        val origCenterY = (origMinY + origMaxY) * 0.5f
        val safePivotX = if (pivotX.isFinite()) pivotX else origCenterX
        val safePivotY = if (pivotY.isFinite()) pivotY else origCenterY

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (stroke in selectedStrokes) {
            val transformed = LassoStrokeGeometry.transformStroke(
                stroke = stroke,
                dxNorm = 0f,
                dyNorm = 0f,
                scaleFactor = safeScale,
                rotationRad = safeRotationRad,
                pivotX = safePivotX,
                pivotY = safePivotY,
                aspectRatio = safeAspect
            )
            for (pt in transformed.points) {
                if (pt.x < minX) minX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.x > maxX) maxX = pt.x
                if (pt.y > maxY) maxY = pt.y
            }
        }
        for (photo in selectedPhotos) {
            val transformed = LassoStrokeGeometry.transformPhoto(
                photo = photo,
                dxNorm = 0f,
                dyNorm = 0f,
                scaleFactor = safeScale,
                rotationRad = safeRotationRad,
                pivotX = safePivotX,
                pivotY = safePivotY,
                aspectRatio = safeAspect
            )
            val baseHalfW = (transformed.widthNorm * 0.5f).coerceAtLeast(0.02f)
            val baseHalfH = (baseHalfW * safeAspect / CollagePhotoRenderer.effectiveAspectRatio(transformed)).coerceAtLeast(0.02f)
            val rotRad = Math.toRadians(transformed.rotationDeg.toDouble())
            val absCos = kotlin.math.abs(kotlin.math.cos(rotRad)).toFloat()
            val absSin = kotlin.math.abs(kotlin.math.sin(rotRad)).toFloat()
            val pxHalfW = baseHalfW * safeAspect
            val halfW = ((pxHalfW * absCos + baseHalfH * absSin) / safeAspect).coerceAtLeast(0.02f)
            val halfH = (pxHalfW * absSin + baseHalfH * absCos).coerceAtLeast(0.02f)
            if (transformed.centerX - halfW < minX) minX = transformed.centerX - halfW
            if (transformed.centerY - halfH < minY) minY = transformed.centerY - halfH
            if (transformed.centerX + halfW > maxX) maxX = transformed.centerX + halfW
            if (transformed.centerY + halfH > maxY) maxY = transformed.centerY + halfH
        }
        val cosA = kotlin.math.cos(safeRotationRad)
        val sinA = kotlin.math.sin(safeRotationRad)
        for (note in selectedNotes) {
            val b = LassoStrokeGeometry.estimateNoteNormalizedBounds(note, estW, estH)
            val halfW = (b[2] - b[0]) * 0.5f
            val halfH = (b[3] - b[1]) * 0.5f
            val cx = b[0] + halfW
            val cy = b[1] + halfH
            val rx = (cx - safePivotX) * safeAspect * safeScale
            val ry = (cy - safePivotY) * safeScale
            val nextCx = (rx * cosA - ry * sinA) / safeAspect + safePivotX
            val nextCy = rx * sinA + ry * cosA + safePivotY
            val nextFontSizeSp = (note.fontSizeSp * safeScale).coerceIn(12f, 64f)
            val effectiveFontScale = if (note.fontSizeSp > 0f) nextFontSizeSp / note.fontSizeSp else 1f
            val scaledHalfW = halfW * effectiveFontScale
            val scaledHalfH = halfH * effectiveFontScale
            if (nextCx - scaledHalfW < minX) minX = nextCx - scaledHalfW
            if (nextCy - scaledHalfH < minY) minY = nextCy - scaledHalfH
            if (nextCx + scaledHalfW > maxX) maxX = nextCx + scaledHalfW
            if (nextCy + scaledHalfH > maxY) maxY = nextCy + scaledHalfH
        }
        if (minX > maxX || minY > maxY) return false

        val currentCenterX = (minX + maxX) * 0.5f
        val currentCenterY = (minY + maxY) * 0.5f
        val rawDx = targetCenterXNorm.coerceIn(LASSO_BOUNDS_MIN, LASSO_BOUNDS_MAX) - currentCenterX
        val rawDy = targetCenterYNorm.coerceIn(LASSO_BOUNDS_MIN, LASSO_BOUNDS_MAX) - currentCenterY

        val dx = if (maxX - minX <= (LASSO_BOUNDS_MAX - LASSO_BOUNDS_MIN)) {
            rawDx.coerceIn(LASSO_BOUNDS_MIN - minX, LASSO_BOUNDS_MAX - maxX)
        } else {
            rawDx
        }
        val dy = if (maxY - minY <= (LASSO_BOUNDS_MAX - LASSO_BOUNDS_MIN)) {
            rawDy.coerceIn(LASSO_BOUNDS_MIN - minY, LASSO_BOUNDS_MAX - maxY)
        } else {
            rawDy
        }

        val strokeCopies = selectedStrokes.map { stroke ->
            LassoStrokeGeometry.transformStroke(
                stroke = stroke,
                dxNorm = dx,
                dyNorm = dy,
                scaleFactor = safeScale,
                rotationRad = safeRotationRad,
                pivotX = safePivotX,
                pivotY = safePivotY,
                aspectRatio = safeAspect
            ).copy(id = "s_${UUID.randomUUID()}")
        }
        val photoCopies = selectedPhotos.map { photo ->
            LassoStrokeGeometry.transformPhoto(
                photo = photo,
                dxNorm = dx,
                dyNorm = dy,
                scaleFactor = safeScale,
                rotationRad = safeRotationRad,
                pivotX = safePivotX,
                pivotY = safePivotY,
                aspectRatio = safeAspect
            ).copy(
                id = "ph_${UUID.randomUUID()}",
                cropPolygon = photo.cropPolygon?.map { it.copy() },
                cutoutHoles = photo.cutoutHoles.map { hole -> hole.map { it.copy() } }
            )
        }
        val noteCopies = selectedNotes.map { note ->
            LassoStrokeGeometry.transformNote(
                note = note,
                dxNorm = dx,
                dyNorm = dy,
                scaleFactor = safeScale,
                rotationRad = safeRotationRad,
                pivotX = safePivotX,
                pivotY = safePivotY,
                aspectRatio = safeAspect,
                canvasWidth = estW,
                canvasHeight = estH
            ).copy(id = "note_${UUID.randomUUID()}")
        }
        return commitContentMutation(
            current.copy(
                strokes = current.strokes + strokeCopies,
                photos = current.photos + photoCopies,
                notes = current.notes + noteCopies
            )
        )
    }

    fun duplicateSelectedStrokes() {
        stampSelectedStrokes()
    }

    fun copySelectedStrokesToClipboard(): Boolean {
        val ids = _toolState.value.selectedLassoStrokeIds
        val photoIds = _toolState.value.selectedLassoPhotoIds
        val noteIds = _toolState.value.selectedLassoNoteIds
        if (ids.isEmpty() && photoIds.isEmpty() && noteIds.isEmpty()) return false
        val current = _livePageContent.value
        val selectedStrokes = current.strokes
            .filter { it.id in ids }
            .map { stroke -> stroke.copy(points = stroke.points.map { it.copy() }) }
        val selectedPhotos = current.photos
            .filter { it.id in photoIds }
            .map { photo ->
                photo.copy(
                    cropPolygon = photo.cropPolygon?.map { it.copy() },
                    cutoutHoles = photo.cutoutHoles.map { hole -> hole.map { it.copy() } }
                )
            }
        val selectedNotes = current.notes
            .filter { it.id in noteIds }
            .map { note -> note.copy() }
        if (selectedStrokes.isEmpty() && selectedPhotos.isEmpty() && selectedNotes.isEmpty()) return false
        _lassoClipboardStrokes.value = selectedStrokes
        _lassoClipboardPhotos.value = selectedPhotos
        _lassoClipboardNotes.value = selectedNotes
        lassoClipboardSourcePageId = _activePageId.value
        lassoClipboardPasteStepOnPage = 0
        val msg = when {
            selectedNotes.isNotEmpty() ->
                "已复制 ${formatMixedSelectionSummary(selectedStrokes.size, selectedPhotos.size, selectedNotes.size)}到剪贴板，可跨页粘贴"
            selectedStrokes.isNotEmpty() && selectedPhotos.isNotEmpty() ->
                "已复制 ${selectedStrokes.size} 笔与 ${selectedPhotos.size} 张照片到剪贴板，可跨页粘贴"
            selectedPhotos.isNotEmpty() ->
                "已复制 ${selectedPhotos.size} 张剪裁照片到剪贴板，可跨页粘贴"
            else ->
                "已复制 ${selectedStrokes.size} 笔到剪贴板，可跨页粘贴"
        }
        showSnackbar(msg)
        return true
    }

    fun cutSelectedStrokesToClipboard(): Boolean {
        val ids = _toolState.value.selectedLassoStrokeIds
        val photoIds = _toolState.value.selectedLassoPhotoIds
        val noteIds = _toolState.value.selectedLassoNoteIds
        if (ids.isEmpty() && photoIds.isEmpty() && noteIds.isEmpty()) return false
        val current = _livePageContent.value
        val selectedStrokes = current.strokes
            .filter { it.id in ids }
            .map { stroke -> stroke.copy(points = stroke.points.map { it.copy() }) }
        val selectedPhotos = current.photos
            .filter { it.id in photoIds }
            .map { photo ->
                photo.copy(
                    cropPolygon = photo.cropPolygon?.map { it.copy() },
                    cutoutHoles = photo.cutoutHoles.map { hole -> hole.map { it.copy() } }
                )
            }
        val selectedNotes = current.notes
            .filter { it.id in noteIds }
            .map { note -> note.copy() }
        if (selectedStrokes.isEmpty() && selectedPhotos.isEmpty() && selectedNotes.isEmpty()) return false
        val nextContent = current.copy(
            strokes = current.strokes.filterNot { it.id in ids },
            photos = current.photos.filterNot { it.id in photoIds },
            notes = current.notes.filterNot { it.id in noteIds }
        )
        if (commitContentMutation(nextContent)) {
            _lassoClipboardStrokes.value = selectedStrokes
            _lassoClipboardPhotos.value = selectedPhotos
            _lassoClipboardNotes.value = selectedNotes
            lassoClipboardSourcePageId = _activePageId.value
            lassoClipboardPasteStepOnPage = 0
            _toolState.update {
                it.copy(
                    selectedLassoStrokeIds = emptySet(),
                    selectedLassoPhotoIds = emptySet(),
                    selectedLassoNoteIds = emptySet(),
                    selectedLassoPolygon = emptyList()
                )
            }
            val msg = when {
                selectedNotes.isNotEmpty() ->
                    "已剪切 ${formatMixedSelectionSummary(selectedStrokes.size, selectedPhotos.size, selectedNotes.size)}到剪贴板"
                selectedStrokes.isNotEmpty() && selectedPhotos.isNotEmpty() ->
                    "已剪切 ${selectedStrokes.size} 笔与 ${selectedPhotos.size} 张照片到剪贴板"
                selectedPhotos.isNotEmpty() ->
                    "已剪切 ${selectedPhotos.size} 张剪裁照片到剪贴板"
                else ->
                    "已剪切 ${selectedStrokes.size} 笔到剪贴板"
            }
            showSnackbar(msg)
            return true
        }
        return false
    }

    fun pasteLassoClipboardStrokes(): Boolean {
        val clipboardStrokes = _lassoClipboardStrokes.value
        val clipboardPhotos = _lassoClipboardPhotos.value
        val clipboardNotes = _lassoClipboardNotes.value
        if (clipboardStrokes.isEmpty() && clipboardPhotos.isEmpty() && clipboardNotes.isEmpty()) return false
        val pageId = _loadedPageId.value
        if (pageId == null || pageId != _activePageId.value || _isPageLoading.value) return false

        val isSamePageAsSource = lassoClipboardSourcePageId != null && lassoClipboardSourcePageId == pageId
        val effectiveStep = if (isSamePageAsSource) {
            lassoClipboardPasteStepOnPage + 1
        } else {
            lassoClipboardPasteStepOnPage
        }
        val desiredDx = LASSO_PASTE_STEP_OFFSET_X * effectiveStep
        val desiredDy = LASSO_PASTE_STEP_OFFSET_Y * effectiveStep
        val (dx, dy) = computeUniformSelectionGroupOffset(
            strokes = clipboardStrokes,
            photos = clipboardPhotos,
            desiredDx = desiredDx,
            desiredDy = desiredDy,
            notes = clipboardNotes
        )
        val pastedStrokes = cloneStrokesWithNewIds(clipboardStrokes, dx, dy)
        val pastedPhotos = clonePhotosWithNewIds(clipboardPhotos, dx, dy)
        val pastedNotes = cloneNotesWithNewIds(clipboardNotes, dx, dy)
        val current = _livePageContent.value
        val nextContent = current.copy(
            strokes = current.strokes + pastedStrokes,
            photos = current.photos + pastedPhotos,
            notes = current.notes + pastedNotes
        )
        if (commitContentMutation(nextContent)) {
            lassoClipboardPasteStepOnPage += 1
            _toolState.update {
                it.copy(
                    activeTool = BrushTool.CUT_LASSO,
                    selectedLassoStrokeIds = pastedStrokes.map { s -> s.id }.toSet(),
                    selectedLassoPhotoIds = pastedPhotos.map { p -> p.id }.toSet(),
                    selectedLassoNoteIds = pastedNotes.map { n -> n.id }.toSet(),
                    selectedLassoPolygon = emptyList()
                )
            }
            val msg = when {
                pastedNotes.isNotEmpty() ->
                    "已粘贴 ${formatMixedSelectionSummary(pastedStrokes.size, pastedPhotos.size, pastedNotes.size)}，拖动可调整位置"
                pastedStrokes.isNotEmpty() && pastedPhotos.isNotEmpty() ->
                    "已粘贴 ${pastedStrokes.size} 笔与 ${pastedPhotos.size} 张照片，拖动可调整位置"
                pastedPhotos.isNotEmpty() ->
                    "已粘贴 ${pastedPhotos.size} 张剪裁照片，拖动可调整位置"
                else ->
                    "已粘贴 ${pastedStrokes.size} 笔，拖动可调整位置"
            }
            showSnackbar(msg)
            return true
        }
        return false
    }

    fun clearLassoClipboard() {
        _lassoClipboardStrokes.value = emptyList()
        _lassoClipboardPhotos.value = emptyList()
        _lassoClipboardNotes.value = emptyList()
        lassoClipboardSourcePageId = null
        lassoClipboardPasteStepOnPage = 0
    }

    fun deleteSelectedStrokes() {
        val ids = _toolState.value.selectedLassoStrokeIds
        val photoIds = _toolState.value.selectedLassoPhotoIds
        val noteIds = _toolState.value.selectedLassoNoteIds
        if (ids.isEmpty() && photoIds.isEmpty() && noteIds.isEmpty()) return
        val current = _livePageContent.value
        val nextContent = current.copy(
            strokes = current.strokes.filterNot { it.id in ids },
            photos = current.photos.filterNot { it.id in photoIds },
            notes = current.notes.filterNot { it.id in noteIds }
        )
        if (commitContentMutation(nextContent)) {
            _toolState.update {
                it.copy(
                    selectedLassoStrokeIds = emptySet(),
                    selectedLassoPhotoIds = emptySet(),
                    selectedLassoNoteIds = emptySet(),
                    selectedLassoPolygon = emptyList()
                )
            }
        }
    }

    fun clearLassoSelection() {
        rollbackPendingTransientLassoSplitIfNeeded()
        _toolState.update { state ->
            state.copy(
                selectedLassoStrokeIds = emptySet(),
                selectedLassoPhotoIds = emptySet(),
                selectedLassoNoteIds = emptySet(),
                selectedLassoPolygon = emptyList()
            )
        }
    }

    fun setLassoSelection(ids: Set<String>) {
        if (ids.isEmpty()) {
            clearLassoSelection()
            return
        }
        _toolState.update { state ->
            state.copy(selectedLassoStrokeIds = ids)
        }
    }

    fun undo(): Boolean {
        val pageId = _loadedPageId.value
        if (pageId == null || pageId != _activePageId.value || _isPageLoading.value) return false
        if (rollbackPendingTransientLassoSplitIfNeeded()) {
            _toolState.update { state ->
                state.copy(
                    selectedLassoStrokeIds = emptySet(),
                    selectedLassoPhotoIds = emptySet(),
                    selectedLassoNoteIds = emptySet(),
                    selectedLassoPolygon = emptyList()
                )
            }
            return true
        }
        val stack = _undoStack.value
        if (stack.isEmpty()) return false
        val previous = stack.last()
        val current = PageHistorySnapshot(
            content = _livePageContent.value,
            paperTemplate = currentPageTemplate,
            paperGrainEnabled = currentPageGrainEnabled,
            journalTemplateChange = previous.journalTemplateChange,
            journalGrainChange = previous.journalGrainChange,
            journalBackgroundTintChange = previous.journalBackgroundTintChange
        )
        _undoStack.value = stack.dropLast(1)
        _redoStack.value = (_redoStack.value + current).takeLast(maxHistorySteps)
        applyHistorySnapshot(pageId, current, previous, isUndo = true)
        updateUndoRedoFlags()
        return true
    }

    fun redo(): Boolean {
        val pageId = _loadedPageId.value
        if (pageId == null || pageId != _activePageId.value || _isPageLoading.value) return false
        val stack = _redoStack.value
        if (stack.isEmpty()) return false
        rollbackPendingTransientLassoSplitIfNeeded()
        val next = stack.last()
        val current = PageHistorySnapshot(
            content = _livePageContent.value,
            paperTemplate = currentPageTemplate,
            paperGrainEnabled = currentPageGrainEnabled,
            journalTemplateChange = next.journalTemplateChange,
            journalGrainChange = next.journalGrainChange,
            journalBackgroundTintChange = next.journalBackgroundTintChange
        )
        _redoStack.value = stack.dropLast(1)
        _undoStack.value = (_undoStack.value + current).takeLast(maxHistorySteps)
        applyHistorySnapshot(pageId, current, next, isUndo = false)
        updateUndoRedoFlags()
        return true
    }

    private fun applyHistorySnapshot(
        pageId: String,
        from: PageHistorySnapshot,
        to: PageHistorySnapshot,
        isUndo: Boolean
    ) {
        if (to.content != from.content) {
            _livePageContent.value = to.content
            val currentStrokeSelection = _toolState.value.selectedLassoStrokeIds
            val currentPhotoSelection = _toolState.value.selectedLassoPhotoIds
            val currentNoteSelection = _toolState.value.selectedLassoNoteIds
            if (currentStrokeSelection.isNotEmpty() || currentPhotoSelection.isNotEmpty() || currentNoteSelection.isNotEmpty()) {
                val fromStrokesById = from.content.strokes.associateBy { it.id }
                val toStrokesById = to.content.strokes.associateBy { it.id }
                val fromPhotosById = from.content.photos.associateBy { it.id }
                val toPhotosById = to.content.photos.associateBy { it.id }
                val fromNotesById = from.content.notes.associateBy { it.id }
                val toNotesById = to.content.notes.associateBy { it.id }
                val validStrokes = currentStrokeSelection.filterTo(LinkedHashSet()) { it in toStrokesById }
                val validPhotos = currentPhotoSelection.filterTo(LinkedHashSet()) { it in toPhotosById }
                val validNotes = currentNoteSelection.filterTo(LinkedHashSet()) { it in toNotesById }
                val selectedContentChanged =
                    validStrokes.any { id -> fromStrokesById[id] != toStrokesById[id] } ||
                        validPhotos.any { id -> fromPhotosById[id] != toPhotosById[id] } ||
                        validNotes.any { id -> fromNotesById[id] != toNotesById[id] }
                val shouldClearPolygon = (validStrokes.isEmpty() && validPhotos.isEmpty() && validNotes.isEmpty()) ||
                    selectedContentChanged
                val selectionChanged = validStrokes.size != currentStrokeSelection.size ||
                    validPhotos.size != currentPhotoSelection.size ||
                    validNotes.size != currentNoteSelection.size
                val polygonNeedsClear = shouldClearPolygon && _toolState.value.selectedLassoPolygon.isNotEmpty()
                if (selectionChanged || polygonNeedsClear) {
                    _toolState.update {
                        it.copy(
                            selectedLassoStrokeIds = validStrokes,
                            selectedLassoPhotoIds = validPhotos,
                            selectedLassoNoteIds = validNotes,
                            selectedLassoPolygon = if (shouldClearPolygon) emptyList() else it.selectedLassoPolygon
                        )
                    }
                }
            }
            if (to.journalBackgroundTintChange == null) {
                persistLiveContentAsync(to.content)
            }
        }
        val journalTintChange = to.journalBackgroundTintChange
        if (journalTintChange != null) {
            if (isUndo) {
                viewModelScope.launch {
                    flushPendingPageSaveAndAwait()
                    journalBackgroundTintSnapshotRestorer(
                        JournalBackgroundTintSnapshot(
                            journalId = journalTintChange.journalId,
                            defaultPageBackgroundArgb = journalTintChange.previousDefaultBackgroundArgb,
                            pageBackgrounds = journalTintChange.previousPageBackgrounds
                        )
                    )
                }
            } else {
                viewModelScope.launch {
                    flushPendingPageSaveAndAwait()
                    journalBackgroundTintSaver(
                        journalTintChange.journalId,
                        journalTintChange.appliedBackgroundArgb
                    )
                }
            }
        }
        val journalTemplateChange = to.journalTemplateChange
        if (journalTemplateChange != null) {
            if (isUndo) {
                currentPageTemplate = to.paperTemplate
                updateActivePageMetadataIfMatches(pageId) { it.copy(paperTemplate = to.paperTemplate.name) }
                viewModelScope.launch {
                    journalTemplateSnapshotRestorer(
                        JournalTemplateSnapshot(
                            journalId = journalTemplateChange.journalId,
                            defaultTemplate = journalTemplateChange.previousDefaultTemplate,
                            pageTemplates = journalTemplateChange.previousPageTemplates
                        )
                    )
                }
            } else {
                currentPageTemplate = journalTemplateChange.appliedTemplate
                updateActivePageMetadataIfMatches(pageId) {
                    it.copy(paperTemplate = journalTemplateChange.appliedTemplate.name)
                }
                viewModelScope.launch {
                    pageTemplateSaver(
                        pageId,
                        journalTemplateChange.appliedTemplate,
                        journalTemplateChange.journalId
                    )
                }
            }
        } else if (to.paperTemplate != from.paperTemplate) {
            currentPageTemplate = to.paperTemplate
            updateActivePageMetadataIfMatches(pageId) { it.copy(paperTemplate = to.paperTemplate.name) }
            viewModelScope.launch {
                pageTemplateSaver(pageId, to.paperTemplate, null)
            }
        }
        val journalGrainChange = to.journalGrainChange
        if (journalGrainChange != null) {
            if (isUndo) {
                currentPageGrainEnabled = to.paperGrainEnabled
                updateActivePageMetadataIfMatches(pageId) { it.copy(paperGrainEnabled = to.paperGrainEnabled) }
                viewModelScope.launch {
                    journalGrainSnapshotRestorer(
                        JournalGrainSnapshot(
                            journalId = journalGrainChange.journalId,
                            defaultPaperGrainEnabled = journalGrainChange.previousDefaultGrainEnabled,
                            pageGrains = journalGrainChange.previousPageGrains
                        )
                    )
                }
            } else {
                currentPageGrainEnabled = journalGrainChange.appliedGrainEnabled
                updateActivePageMetadataIfMatches(pageId) {
                    it.copy(paperGrainEnabled = journalGrainChange.appliedGrainEnabled)
                }
                viewModelScope.launch {
                    journalGrainSaver(
                        journalGrainChange.journalId,
                        journalGrainChange.appliedGrainEnabled
                    )
                }
            }
        } else if (to.paperGrainEnabled != from.paperGrainEnabled) {
            currentPageGrainEnabled = to.paperGrainEnabled
            updateActivePageMetadataIfMatches(pageId) { it.copy(paperGrainEnabled = to.paperGrainEnabled) }
            viewModelScope.launch {
                pageGrainSaver(pageId, to.paperGrainEnabled)
            }
        }
    }

    fun clearPageStrokes() {
        val clearedPageId = _loadedPageId.value ?: return
        val current = _livePageContent.value
        if (current.strokes.isEmpty() && current.photos.isEmpty() && current.notes.isEmpty()) return
        if (commitContentMutation(
                current.copy(
                    strokes = emptyList(),
                    photos = emptyList(),
                    notes = emptyList()
                )
            )
        ) {
            showSnackbar(
                message = "已清空画布",
                actionLabel = "撤销",
                onAction = {
                    if (_activePageId.value == clearedPageId &&
                        _loadedPageId.value == clearedPageId &&
                        !_isPageLoading.value
                    ) {
                        undo()
                    }
                }
            )
        }
    }

    private fun persistLiveContentAsync(content: PageContent) {
        val pageId = _loadedPageId.value
        if (pageId == null || pageId != _activePageId.value) return
        scheduleDebouncedPageSave(pageId, content)
    }

    private fun updateUndoRedoFlags() {
        (canUndo as MutableStateFlow).value = _undoStack.value.isNotEmpty()
        (canRedo as MutableStateFlow).value = _redoStack.value.isNotEmpty()
    }

    // Collage Photos
    fun addCollagePhoto(uri: Uri, onImportFinished: (() -> Unit)? = null) {
        val targetPageId = _activePageId.value
        if (targetPageId == null) {
            onImportFinished?.invoke()
            return
        }
        viewModelScope.launch {
            try {
                val imported = photoImporter(uri)
                if (imported != null) {
                    val (path, aspect) = imported
                    val item = CollagePhotoItem(
                        id = "ph_${UUID.randomUUID()}",
                        filePath = path,
                        centerX = 0.5f,
                        centerY = 0.45f,
                        widthNorm = 0.44f,
                        aspectRatio = aspect,
                        rotationDeg = (-4..4).random().toFloat(),
                        cropShape = "RECT"
                    )
                    if (_activePageId.value == targetPageId &&
                        _loadedPageId.value == targetPageId &&
                        !_isPageLoading.value
                    ) {
                        val current = _livePageContent.value
                        if (commitContentMutation(current.copy(photos = current.photos + item))) {
                            showSnackbar("已添加拼贴照片，可双指缩放或拖动")
                        }
                    } else {
                        flushPendingPageSaveAndAwait()
                        val page = pageLoader(targetPageId) ?: return@launch
                        val targetContent = repository.parsePageContentAsync(page.contentJson)
                        if (_activePageId.value == targetPageId &&
                            _loadedPageId.value == targetPageId &&
                            !_isPageLoading.value
                        ) {
                            val current = _livePageContent.value
                            if (commitContentMutation(current.copy(photos = current.photos + item))) {
                                showSnackbar("已添加拼贴照片，可双指缩放或拖动")
                            }
                        } else {
                            val mutatedTarget = targetContent.copy(photos = targetContent.photos + item)
                            val updatedTarget = mutatedTarget.copy(
                                canvasAspectRatio = resolveCanvasAspectRatioForMutation(
                                    previous = targetContent,
                                    mutated = mutatedTarget
                                )
                            )
                            clearPendingQuickNoteIfMatches(targetPageId)
                            enqueuePageSave(targetPageId, updatedTarget)
                            showSnackbar("已添加拼贴照片，可双指缩放或拖动")
                        }
                    }
                } else {
                    showSnackbar("图片导入失败")
                }
            } finally {
                onImportFinished?.invoke()
            }
        }
    }

    fun updateCollagePhoto(updated: CollagePhotoItem) {
        val current = _livePageContent.value
        val existing = current.photos.firstOrNull { it.id == updated.id } ?: return
        if (existing == updated) return
        commitContentMutation(
            current.copy(photos = current.photos.map { if (it.id == updated.id) updated else it })
        )
    }

    fun deleteCollagePhoto(photoId: String) {
        val current = _livePageContent.value
        commitContentMutation(
            current.copy(photos = current.photos.filterNot { it.id == photoId })
        )
    }

    fun bringPhotoToFront(photoId: String) {
        val current = _livePageContent.value
        val photos = current.photos
        if (photos.size < 2) return
        val idx = photos.indexOfFirst { it.id == photoId }
        if (idx < 0 || idx == photos.lastIndex) return
        val reordered = buildList(photos.size) {
            photos.forEachIndexed { i, item ->
                if (i != idx) add(item)
            }
            add(photos[idx])
        }
        commitContentMutation(current.copy(photos = reordered))
    }

    fun sendPhotoToBack(photoId: String) {
        val current = _livePageContent.value
        val photos = current.photos
        if (photos.size < 2) return
        val idx = photos.indexOfFirst { it.id == photoId }
        if (idx <= 0) return
        val reordered = buildList(photos.size) {
            add(photos[idx])
            photos.forEachIndexed { i, item ->
                if (i != idx) add(item)
            }
        }
        commitContentMutation(current.copy(photos = reordered))
    }

    // Text Notes
    fun addOrUpdateTextNote(
        existingId: String?,
        text: String,
        fontStyle: NoteFontStyle,
        colorArgb: Long,
        fontSizeSp: Float,
        backgroundTintArgb: Long,
        blockStyle: NoteBlockStyle = NoteBlockStyle.BODY,
        anchorX: Float? = null,
        anchorY: Float? = null
    ) {
        if (text.isBlank()) {
            if (existingId != null) deleteTextNote(existingId)
            return
        }
        val hasExplicitPrefixes = PaperNoteFormatter.hasExplicitLinePrefix(text)
        val normalizedText = if (hasExplicitPrefixes) {
            text
        } else {
            PaperNoteFormatter.convertTextForBlockStyle(text, blockStyle)
        }
        val resolvedBlockStyle = PaperNoteFormatter.resolveNoteSummaryBlockStyle(
            text = normalizedText,
            fallbackBlockStyle = blockStyle
        )
        val current = _livePageContent.value
        val updatedNotes = if (existingId == null) {
            val (nextX, nextY) = if (anchorX != null && anchorY != null) {
                com.example.data.model.PaperNoteLayoutSpec.clampNoteAnchor(anchorX, anchorY)
            } else {
                com.example.data.model.PaperNoteLayoutSpec.computeNextNotePlacement(current.notes)
            }
            current.notes + CanvasTextNote(
                id = "nt_${UUID.randomUUID()}",
                text = normalizedText,
                x = nextX,
                y = nextY,
                colorArgb = colorArgb,
                fontStyle = fontStyle.name,
                fontSizeSp = fontSizeSp,
                backgroundTintArgb = backgroundTintArgb,
                blockStyle = resolvedBlockStyle.name
            )
        } else {
            val clampedAnchor = if (anchorX != null && anchorY != null) {
                com.example.data.model.PaperNoteLayoutSpec.clampNoteAnchor(anchorX, anchorY)
            } else {
                null
            }
            current.notes.map {
                if (it.id == existingId) {
                    it.copy(
                        text = normalizedText,
                        x = clampedAnchor?.first ?: it.x,
                        y = clampedAnchor?.second ?: it.y,
                        fontStyle = fontStyle.name,
                        colorArgb = colorArgb,
                        fontSizeSp = fontSizeSp,
                        backgroundTintArgb = backgroundTintArgb,
                        blockStyle = resolvedBlockStyle.name
                    )
                } else it
            }
        }
        commitContentMutation(current.copy(notes = updatedNotes))
    }

    fun toggleChecklistNoteItem(noteId: String, lineIndex: Int) {
        val current = _livePageContent.value
        var changed = false
        val updatedNotes = current.notes.map { note ->
            if (note.id == noteId) {
                val toggled = PaperNoteFormatter.toggleChecklistItem(note.text, lineIndex)
                if (toggled != note.text) {
                    changed = true
                    val existingFallback = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
                    val summaryStyle = PaperNoteFormatter.resolveNoteSummaryBlockStyle(
                        text = toggled,
                        fallbackBlockStyle = existingFallback
                    )
                    note.copy(text = toggled, blockStyle = summaryStyle.name)
                } else {
                    note
                }
            } else {
                note
            }
        }
        if (changed) {
            commitContentMutation(current.copy(notes = updatedNotes))
        }
    }

    fun moveTextNote(noteId: String, newX: Float, newY: Float) {
        val current = _livePageContent.value
        commitContentMutation(
            current.copy(
                notes = current.notes.map {
                    if (it.id == noteId) it.copy(x = newX.coerceIn(0.02f, 0.85f), y = newY.coerceIn(0.02f, 0.90f))
                    else it
                }
            )
        )
    }

    fun deleteTextNote(noteId: String) {
        val current = _livePageContent.value
        commitContentMutation(current.copy(notes = current.notes.filterNot { it.id == noteId }))
    }

    // Tool Tray & Color State
    fun selectTool(tool: BrushTool) {
        hasUserModifiedTool = true
        if (tool != BrushTool.CUT_LASSO) {
            rollbackPendingTransientLassoSplitIfNeeded()
        }
        _toolState.update { state ->
            if (tool != BrushTool.CUT_LASSO) {
                state.copy(
                    activeTool = tool,
                    selectedLassoStrokeIds = emptySet(),
                    selectedLassoPhotoIds = emptySet(),
                    selectedLassoNoteIds = emptySet(),
                    selectedLassoPolygon = emptyList()
                )
            } else {
                state.copy(activeTool = tool)
            }
        }
        viewModelScope.launch {
            runCatching { preferencesRepository.setActiveTool(tool) }
        }
    }

    fun toggleEraserSoftness() {
        hasUserModifiedEraserSoftness = true
        var nextSoftness = EraserSoftness.SOFT
        _toolState.update {
            nextSoftness = if (it.eraserSoftness == EraserSoftness.SOFT) EraserSoftness.HARD else EraserSoftness.SOFT
            it.copy(eraserSoftness = nextSoftness)
        }
        viewModelScope.launch {
            runCatching { preferencesRepository.setEraserSoftness(nextSoftness) }
        }
    }

    fun selectColor(argb: Long) {
        if (_toolState.value.activeColorArgb == argb) return
        hasUserModifiedColor = true
        _toolState.update { it.copy(activeColorArgb = argb) }
        synchronized(colorPersistLock) {
            pendingPersistedColorArgb = argb
            colorPersistJob?.cancel()
            colorPersistJob = viewModelScope.launch(flushFallbackDispatcher) {
                delay(DEFAULT_COLOR_PERSIST_DEBOUNCE_MILLIS)
                val argbToPersist = synchronized(colorPersistLock) {
                    pendingPersistedColorArgb
                } ?: return@launch
                runCatching { preferencesRepository.setActiveColorArgb(argbToPersist) }
                    .onSuccess {
                        synchronized(colorPersistLock) {
                            if (pendingPersistedColorArgb == argbToPersist) {
                                pendingPersistedColorArgb = null
                            }
                        }
                    }
            }
        }
    }

    fun selectPaletteGroup(index: Int) {
        hasUserModifiedPaletteIndex = true
        val customPageCount = maxOf(1, settings.value.customPalettePages.size)
        val maxIndex = PaletteCatalog.curatedGroups.size + customPageCount - 1
        val clamped = index.coerceIn(0, maxIndex)
        _toolState.update { it.copy(activePaletteIndex = clamped) }
        viewModelScope.launch {
            runCatching { preferencesRepository.setActivePaletteIndex(clamped) }
        }
    }

    fun setTrayExpanded(expanded: Boolean) {
        _toolState.update { it.copy(trayExpanded = expanded) }
    }

    fun toggleSpreadMode() {
        _toolState.update { it.copy(spreadModeEnabled = !it.spreadModeEnabled) }
    }

    fun setDrawingActive(active: Boolean) {
        _toolState.update { it.copy(isDrawingActive = active) }
    }

    fun setColorMixerVisible(visible: Boolean) {
        _toolState.update { it.copy(showColorMixer = visible) }
    }

    fun showSmartShapeFeedback(label: String?) {
        _toolState.update { it.copy(smartShapeBanner = label) }
    }

    fun updateRewindIndicator(delta: Int) {
        _toolState.update { it.copy(rewindIndicatorDelta = delta) }
    }

    // endregion

    // region Settings & Preferences

    fun setPalmRejection(enabled: Boolean) = viewModelScope.launch {
        preferencesRepository.setPalmRejection(enabled)
    }

    fun setRewindGesture(enabled: Boolean) = viewModelScope.launch {
        preferencesRepository.setRewindGesture(enabled)
    }

    fun setSmartShape(enabled: Boolean) = viewModelScope.launch {
        preferencesRepository.setSmartShape(enabled)
    }

    fun setStylusBarrelEraser(enabled: Boolean) = viewModelScope.launch {
        preferencesRepository.setStylusBarrelEraser(enabled)
    }

    fun setStylusPreset(preset: StylusPreset) = viewModelScope.launch {
        preferencesRepository.setStylusPreset(preset)
    }

    private fun customPaletteTitle(customPageIndex: Int, totalCustomPages: Int): String {
        return if (totalCustomPages <= 1) "自定义色卡" else "自定义色卡 ${customPageIndex + 1}"
    }

    fun addFavoriteColor(argb: Long) = viewModelScope.launch {
        preferencesRepository.addFavoriteColor(argb)
        showSnackbar("已添加到「自定义色卡」")
    }

    fun addColorToCustomPalettePage(customPageIndex: Int, argb: Long) = viewModelScope.launch {
        preferencesRepository.addColorToCustomPalettePage(customPageIndex, argb)
        val total = maxOf(1, settings.value.customPalettePages.size)
        val title = customPaletteTitle(customPageIndex.coerceIn(0, total - 1), total)
        showSnackbar("已添加到「$title」")
    }

    fun replaceCustomPaletteColor(customPageIndex: Int, slotIndex: Int, argb: Long) = viewModelScope.launch {
        preferencesRepository.replaceCustomPaletteColor(customPageIndex, slotIndex, argb)
        val total = maxOf(1, settings.value.customPalettePages.size)
        val title = customPaletteTitle(customPageIndex.coerceIn(0, total - 1), total)
        showSnackbar("已更新「$title」色球")
    }

    fun removeCustomPaletteColor(customPageIndex: Int, slotIndex: Int) = viewModelScope.launch {
        preferencesRepository.removeCustomPaletteColor(customPageIndex, slotIndex)
        val total = maxOf(1, settings.value.customPalettePages.size)
        val title = customPaletteTitle(customPageIndex.coerceIn(0, total - 1), total)
        showSnackbar("已从「$title」移除色球")
    }

    fun moveCustomPaletteSlotAcrossPages(
        fromPageIndex: Int,
        fromSlotIndex: Int,
        toPageIndex: Int,
        toSlotIndex: Int
    ): Boolean {
        val pages = settings.value.customPaletteSlotPages
        if (fromPageIndex !in pages.indices || toPageIndex !in pages.indices) return false
        if (fromSlotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE ||
            toSlotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE
        ) return false
        if (fromPageIndex == toPageIndex) {
            val (_, moved) = applyCustomPaletteSlotSwap(pages, fromPageIndex, fromSlotIndex, toSlotIndex)
            if (moved) {
                viewModelScope.launch {
                    preferencesRepository.reorderCustomPaletteColor(fromPageIndex, fromSlotIndex, toSlotIndex)
                }
            }
            return moved
        }
        val sourceColor = pages[fromPageIndex].getOrNull(fromSlotIndex) ?: return false
        val targetColor = pages[toPageIndex].getOrNull(toSlotIndex)
        val duplicateInTarget = pages[toPageIndex].withIndex().any { (idx, existing) ->
            idx != toSlotIndex && existing == sourceColor
        }
        val duplicateInSource = targetColor != null && pages[fromPageIndex].withIndex().any { (idx, existing) ->
            idx != fromSlotIndex && existing == targetColor
        }
        if (duplicateInTarget || duplicateInSource) return false

        viewModelScope.launch {
            if (targetColor == null) {
                val assignResult = preferencesRepository.assignCustomPaletteSlot(toPageIndex, toSlotIndex, sourceColor)
                if (assignResult is CustomPaletteWriteResult.SavedToSlot ||
                    assignResult is CustomPaletteWriteResult.ReplacedSlot
                ) {
                    preferencesRepository.removeCustomPaletteColor(fromPageIndex, fromSlotIndex)
                }
            } else {
                preferencesRepository.removeCustomPaletteColor(fromPageIndex, fromSlotIndex)
                val assignTarget = preferencesRepository.assignCustomPaletteSlot(toPageIndex, toSlotIndex, sourceColor)
                if (assignTarget is CustomPaletteWriteResult.SavedToSlot ||
                    assignTarget is CustomPaletteWriteResult.ReplacedSlot
                ) {
                    val assignSource = preferencesRepository.assignCustomPaletteSlot(fromPageIndex, fromSlotIndex, targetColor)
                    if (assignSource !is CustomPaletteWriteResult.SavedToSlot &&
                        assignSource !is CustomPaletteWriteResult.ReplacedSlot
                    ) {
                        preferencesRepository.assignCustomPaletteSlot(toPageIndex, toSlotIndex, targetColor)
                        preferencesRepository.assignCustomPaletteSlot(fromPageIndex, fromSlotIndex, sourceColor)
                    }
                } else {
                    preferencesRepository.assignCustomPaletteSlot(fromPageIndex, fromSlotIndex, sourceColor)
                }
            }
        }
        return true
    }

    fun createCustomPalettePage() = viewModelScope.launch {
        val newCustomIndex = preferencesRepository.createCustomPalettePage()
        val targetPaletteIndex = PaletteCatalog.curatedGroups.size + newCustomIndex
        hasUserModifiedPaletteIndex = true
        _toolState.update { it.copy(activePaletteIndex = targetPaletteIndex) }
        runCatching { preferencesRepository.setActivePaletteIndex(targetPaletteIndex) }
        showSnackbar("已新建「自定义色卡 ${newCustomIndex + 1}」")
    }

    fun deleteCustomPalettePage(customPageIndex: Int) = viewModelScope.launch {
        val hadMultiple = settings.value.customPalettePages.size > 1
        val remainingCount = preferencesRepository.deleteCustomPalettePage(customPageIndex)
        val maxIndex = PaletteCatalog.curatedGroups.size + maxOf(1, remainingCount) - 1
        hasUserModifiedPaletteIndex = true
        var clamped = 0
        _toolState.update {
            clamped = it.activePaletteIndex.coerceIn(0, maxIndex)
            it.copy(activePaletteIndex = clamped)
        }
        runCatching { preferencesRepository.setActivePaletteIndex(clamped) }
        showSnackbar(if (hadMultiple) "已删除自定义色卡页" else "已清空「自定义色卡」")
    }

    fun saveWebDavConfig(url: String, user: String, pass: String) = viewModelScope.launch {
        preferencesRepository.saveWebDavConfig(url, user, pass)
            .onSuccess {
                showSnackbar("已保存 WebDAV 配置")
            }
            .onFailure { err ->
                showSnackbar(err.message ?: PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR)
            }
    }

    // endregion

    // region Exports & Backups (PNG/JPG, PDF, .inkpaper ZIP, WebDAV)

    fun exportCurrentPage(
        asPng: Boolean,
        transparentBackground: Boolean,
        action: ExportAction = ExportAction.SHARE
    ) {
        val metadata = _activePageMetadata.value ?: activePageEntity.value?.toActivePageMetadata()
        if (metadata == null) {
            showSnackbar("当前没有可导出的画页")
            return
        }
        val content = _livePageContent.value
        exportPageMetadata(
            metadata = metadata,
            preloadedContent = content,
            fallbackContentJson = null,
            asPng = asPng,
            transparentBackground = transparentBackground,
            action = action
        )
    }

    fun exportPageEntity(
        page: PageEntity,
        asPng: Boolean = true,
        transparentBackground: Boolean = false,
        action: ExportAction = ExportAction.SHARE
    ) {
        val cachedContent = peekPendingOrLiveContent(page.id)
        exportPageMetadata(
            metadata = page.toActivePageMetadata(),
            preloadedContent = cachedContent,
            fallbackContentJson = page.contentJson,
            asPng = asPng,
            transparentBackground = transparentBackground,
            action = action
        )
    }

    private fun exportPageMetadata(
        metadata: ActivePageMetadata,
        preloadedContent: PageContent?,
        fallbackContentJson: String?,
        asPng: Boolean,
        transparentBackground: Boolean,
        action: ExportAction = ExportAction.SHARE
    ) {
        if (activeExportJob?.isActive == true || activeSyncJob?.isActive == true) {
            showSnackbar("当前已有任务正在进行，请稍候")
            return
        }
        val template = PaperTemplate.entries.firstOrNull { it.name == metadata.paperTemplate }
            ?: PaperTemplate.PURE_WHITE
        val label = if (asPng) "高清 PNG" else "高清 JPG"
        launchExportJob {
            try {
                updateExportProgress(
                    stageMessage = "正在生成$label…",
                    cancellable = true
                )
                flushPendingPageSaveAndAwait()
                val content = preloadedContent
                    ?: fallbackContentJson?.let { repository.parsePageContentAsync(it) }
                    ?: PageContent()
                val res = singlePageExporter(
                    "InkPaper_${metadata.title}_${System.currentTimeMillis() % 10000}",
                    content,
                    template,
                    metadata.paperGrainEnabled,
                    asPng,
                    transparentBackground
                )
                res.onSuccess { exportResult ->
                    if (exportResult.hasMissingPhotos) {
                        showSnackbar("导出完成，但有 ${exportResult.failedPhotos} 张拼贴照片原图缺失或损坏未能加载")
                    }
                    _exportEvent.tryEmit(
                        ExportResultEvent(
                            file = exportResult.file,
                            mimeType = if (asPng) "image/png" else "image/jpeg",
                            label = label,
                            failedPhotos = exportResult.failedPhotos,
                            action = action
                        )
                    )
                }.onFailure {
                    showSnackbar("导出失败：${it.message ?: "未知错误"}")
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishExportJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    fun exportJournalPdf(journal: JournalEntity, twoPageSpread: Boolean) {
        if (activeExportJob?.isActive == true || activeSyncJob?.isActive == true) {
            showSnackbar("当前已有任务正在进行，请稍候")
            return
        }
        launchExportJob {
            try {
                updateExportProgress(
                    stageMessage = "正在准备导出 PDF…",
                    cancellable = true
                )
                flushPendingPageSaveAndAwait()
                val rawPages = journalPagesLoader(journal.id)
                if (rawPages.isEmpty()) {
                    showSnackbar("当前笔记本暂无可导出的画页")
                    return@launchExportJob
                }
                val pages = repository.parsePagesContentAsync(rawPages)
                updateExportProgress(
                    stageMessage = "正在导出第 0 / ${pages.size} 页",
                    currentPage = 0,
                    totalPages = pages.size,
                    cancellable = true
                )
                val res = journalPdfExporter(
                    journal.title,
                    pages,
                    twoPageSpread
                ) { completed, total ->
                    updateExportProgress(
                        stageMessage = "正在导出第 $completed / $total 页",
                        currentPage = completed,
                        totalPages = total,
                        cancellable = true
                    )
                }
                res.onSuccess { exportResult ->
                    if (exportResult.hasMissingPhotos) {
                        showSnackbar("PDF 导出完成，但有 ${exportResult.failedPhotos} 张拼贴照片原图缺失或损坏未能加载")
                    }
                    _exportEvent.tryEmit(
                        ExportResultEvent(
                            file = exportResult.file,
                            mimeType = "application/pdf",
                            label = if (twoPageSpread) "双页装订 PDF" else "单页高清 PDF",
                            failedPhotos = exportResult.failedPhotos
                        )
                    )
                }.onFailure {
                    showSnackbar("PDF 导出失败：${it.message ?: "未知错误"}")
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishExportJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    fun onExportShareFailed(event: ExportResultEvent) {
        _shareFailureExport.value = event
    }

    fun dismissShareFailure() {
        _shareFailureExport.value = null
    }

    fun retryShareFailedExport() {
        val pending = _shareFailureExport.value ?: return
        _shareFailureExport.value = null
        _exportEvent.tryEmit(pending.copy(action = ExportAction.SHARE))
    }

    fun saveExportFileToStream(event: ExportResultEvent, outputStream: OutputStream) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (!event.file.exists()) {
                        throw IllegalStateException("导出文件已不存在，请重新导出")
                    }
                    outputStream.use { out ->
                        event.file.inputStream().use { input ->
                            input.copyTo(out)
                        }
                        out.flush()
                    }
                }
            }
            result.onSuccess {
                _shareFailureExport.value = null
                showSnackbar("已保存到本地：${event.file.name}")
            }.onFailure { err ->
                showSnackbar("保存到本地失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun exportInkPaperBackup(outputStream: OutputStream) {
        if (activeSyncJob?.isActive == true || activeExportJob?.isActive == true) {
            runCatching { outputStream.close() }
            showSnackbar(BUSY_SYNC_OR_EXPORT_MESSAGE)
            return
        }
        launchSyncJob {
            try {
                updateSyncOperation(SyncOperationType.BACKUP_EXPORT, "正在打包备份")
                flushPendingPageSaveAndAwait()
                val res = repository.exportBackupToStream(outputStream)
                res.onSuccess { count ->
                    showSnackbar("已导出 .inkpaper 整库备份（共 $count 本笔记本）")
                }.onFailure {
                    showSnackbar("备份导出失败：${InkPaperRepository.sanitizeSensitiveText(it.message)}")
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishSyncJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    fun importInkPaperBackup(inputStream: InputStream) {
        if (activeSyncJob?.isActive == true || activeExportJob?.isActive == true) {
            runCatching { inputStream.close() }
            showSnackbar(BUSY_SYNC_OR_EXPORT_MESSAGE)
            return
        }
        launchSyncJob {
            try {
                updateSyncOperation(SyncOperationType.BACKUP_IMPORT, "正在预检备份")
                val res = repository.stageBackupForRestore(inputStream, sourceLabel = "本地备份")
                res.onSuccess { staged ->
                    val previous = _pendingRestore.value
                    _pendingRestore.value = PendingRestoreConfirmation(staged = staged)
                    if (previous != null) {
                        withContext(NonCancellable) {
                            runCatching { stagedBackupDiscarder(previous.staged) }
                        }
                    }
                }.onFailure {
                    showSnackbar("备份预检失败：${InkPaperRepository.sanitizeSensitiveText(it.message)}")
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishSyncJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    fun confirmPendingRestore(strategy: RestoreConflictStrategy) {
        val pending = _pendingRestore.value ?: return
        _pendingRestore.value = null
        if (activeSyncJob?.isActive == true || activeExportJob?.isActive == true) {
            showSnackbar(BUSY_SYNC_OR_EXPORT_MESSAGE)
            launchDiscardStagedBackup(pending.staged)
            return
        }
        launchSyncJob {
            try {
                updateSyncOperation(SyncOperationType.BACKUP_IMPORT, "正在恢复数据", cancellable = false)
                flushPendingPageSaveAndAwait()
                val protectedMediaPaths = protectedUndoMediaPathsAsync()
                val res = repository.applyStagedBackup(
                    staged = pending.staged,
                    strategy = strategy,
                    protectedMediaPaths = protectedMediaPaths
                )
                res.onSuccess { applyResult ->
                    if (!pending.staged.remoteTargetUrl.isNullOrBlank()) {
                        preferencesRepository.saveWebDavSyncMetadata(
                            targetUrl = pending.staged.remoteTargetUrl,
                            syncToken = pending.staged.remoteSyncToken,
                            syncedAt = System.currentTimeMillis()
                        )
                    }
                    syncActiveStateAfterRestore()
                    emitBackupRestoreTextureInvalidation(applyResult)
                    showSnackbar(formatBackupRestoreMessage(applyResult))
                }.onFailure {
                    showSnackbar("备份恢复失败：${InkPaperRepository.sanitizeSensitiveText(it.message)}")
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishSyncJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    private suspend fun syncActiveStateAfterRestore() {
        _undoStack.value = emptyList()
        _redoStack.value = emptyList()
        updateUndoRedoFlags()
        synchronized(deletedPagesSnapshotLock) {
            lastDeletedPagesSnapshot = null
        }

        val currentTier = _tier.value
        val currentJournalId = _activeJournalId.value
            ?: (currentTier as? AppTier.Canvas)?.journalId
            ?: (currentTier as? AppTier.Pages)?.journalId
            ?: return

        val journal = runCatching { repository.getJournalOnce(currentJournalId) }.getOrNull()
        if (journal == null || journal.deletedAt != null) {
            backToSpace()
            _activeJournalId.value = null
            return
        }

        val currentPageId = _activePageId.value ?: (currentTier as? AppTier.Canvas)?.pageId
        if (currentPageId != null) {
            val refreshedPage = runCatching { pageLoader(currentPageId) }.getOrNull()
            if (refreshedPage == null || refreshedPage.journalId != currentJournalId) {
                if (currentTier is AppTier.Canvas) {
                    backToPages()
                } else {
                    _activePageId.value = null
                    _loadedPageId.value = null
                    _activePageMetadata.value = null
                    _livePageContent.value = PageContent()
                }
                return
            }
            val parsed = repository.parsePageContentAsync(refreshedPage.contentJson)
            currentPageTemplate = PaperTemplate.entries.firstOrNull { it.name == refreshedPage.paperTemplate }
                ?: PaperTemplate.PURE_WHITE
            currentPageGrainEnabled = refreshedPage.paperGrainEnabled
            _activePageMetadata.value = refreshedPage.toActivePageMetadata()
            _livePageContent.value = parsed
            _loadedPageId.value = refreshedPage.id
            _isPageLoading.value = false
            if (currentTier is AppTier.Canvas) {
                val refreshedOrder = runCatching { canvasPageOrderLoader(currentJournalId) }
                    .getOrDefault(emptyList())
                    .let { ids ->
                        when {
                            ids.isEmpty() -> listOf(refreshedPage.id)
                            refreshedPage.id in ids -> ids
                            else -> ids + refreshedPage.id
                        }
                    }
                _canvasPageOrder.value = CanvasPageOrderSnapshot(
                    journalId = currentJournalId,
                    pageIds = refreshedOrder,
                    currentPageId = refreshedPage.id
                )
            }
        }
    }

    private fun emitBackupRestoreTextureInvalidation(result: com.example.data.local.BackupApplyResult) {
        val nextVersion = (_backupRestoreTextureInvalidation.value?.version ?: 0L) + 1L
        _backupRestoreTextureInvalidation.value = BackupRestoreTextureInvalidationEvent(
            version = nextVersion,
            affectedJournalIds = result.affectedJournalIds,
            affectedPageIds = result.affectedPageIds
        )
    }

    private fun formatBackupRestoreMessage(result: com.example.data.local.BackupApplyResult): String {
        val base = when {
            result.appliedJournalCount > 0 && result.appliedPageCount > 0 ->
                "已恢复备份：更新 ${result.appliedJournalCount} 本笔记本、${result.appliedPageCount} 张画页"
            result.appliedJournalCount > 0 ->
                "已恢复备份：更新 ${result.appliedJournalCount} 本笔记本"
            result.appliedPageCount > 0 ->
                "已恢复备份：更新 ${result.appliedPageCount} 张画页"
            else ->
                "当前本地数据已是最新，无需更新"
        }
        return if (result.skippedOrphanPageCount > 0) {
            "$base（已跳过 ${result.skippedOrphanPageCount} 张缺失父级笔记本的孤立画页）"
        } else {
            base
        }
    }

    fun cancelPendingRestore() {
        val pending = _pendingRestore.value ?: return
        _pendingRestore.value = null
        showSnackbar("已取消恢复")
        launchDiscardStagedBackup(pending.staged)
    }

    private suspend fun shouldBlockForFailedWebDavCredential(pass: String): Boolean {
        if (pass.isNotEmpty()) return false
        if (preferencesRepository.credentialStore.readPasswordStateAsync() is WebDavPasswordReadResult.DecryptionFailed) {
            showSnackbar("已保存密码解密失败，请重新输入并测试连接")
            return true
        }
        return false
    }

    fun testWebDavConnection(url: String, user: String, pass: String) {
        if (activeSyncJob?.isActive == true || activeExportJob?.isActive == true) {
            showSnackbar(BUSY_SYNC_OR_EXPORT_MESSAGE)
            return
        }
        launchSyncJob {
            try {
                if (shouldBlockForFailedWebDavCredential(pass)) return@launchSyncJob
                updateSyncOperation(SyncOperationType.WEBDAV_TEST, "正在测试连接")
                val res = repository.testWebDavConnection(
                    url = url,
                    username = user,
                    password = pass,
                    onCallCreated = { call -> activeHttpCall.set(call) }
                )
                res.onSuccess {
                    val saveRes = preferencesRepository.saveWebDavConfig(url, user, pass)
                    if (saveRes.isSuccess) {
                        showSnackbar("WebDAV 连接成功，凭据已加密保存")
                    } else {
                        showSnackbar(
                            "WebDAV 连接成功，但${saveRes.exceptionOrNull()?.message ?: PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR}"
                        )
                    }
                }.onFailure { err ->
                    val safeMsg = InkPaperRepository.sanitizeSensitiveText(err.message, pass)
                    showSnackbar(safeMsg.ifBlank { "WebDAV 连接失败" })
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishSyncJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    fun syncUploadWebDav(
        url: String,
        user: String,
        pass: String,
        forceOverwrite: Boolean = false
    ) {
        if (activeSyncJob?.isActive == true || activeExportJob?.isActive == true) {
            showSnackbar(BUSY_SYNC_OR_EXPORT_MESSAGE)
            return
        }
        launchSyncJob {
            try {
                if (shouldBlockForFailedWebDavCredential(pass)) return@launchSyncJob
                updateSyncOperation(
                    SyncOperationType.WEBDAV_UPLOAD,
                    if (forceOverwrite) "正在打包" else "正在检查远端状态"
                )
                flushPendingPageSaveAndAwait()
                val res = repository.uploadBackupToWebDav(
                    url = url,
                    username = user,
                    password = pass,
                    forceOverwrite = forceOverwrite,
                    onStageChanged = { stage ->
                        updateSyncOperation(SyncOperationType.WEBDAV_UPLOAD, stage)
                    },
                    onProgress = { transferred, total ->
                        updateSyncTransferProgress(
                            type = SyncOperationType.WEBDAV_UPLOAD,
                            stageMessage = "正在上传",
                            bytesTransferred = transferred,
                            totalBytes = total
                        )
                    },
                    onCallCreated = { call -> activeHttpCall.set(call) }
                )
                res.onSuccess { outcome ->
                    when (outcome) {
                        is WebDavUploadOutcome.Success -> {
                            val saveRes = preferencesRepository.saveWebDavConfig(url, user, pass)
                            preferencesRepository.saveWebDavSyncMetadata(
                                targetUrl = outcome.targetUrl,
                                syncToken = outcome.remoteSyncToken,
                                syncedAt = outcome.syncedAt
                            )
                            showSnackbar(outcome.message)
                            if (saveRes.isFailure) {
                                showSnackbar(
                                    saveRes.exceptionOrNull()?.message ?: PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR
                                )
                            }
                        }
                        is WebDavUploadOutcome.RemoteConflict -> {
                            _pendingWebDavOverwrite.value = PendingWebDavOverwrite(
                                url = url,
                                user = user,
                                pass = pass,
                                targetUrl = outcome.targetUrl
                            )
                        }
                    }
                }.onFailure { err ->
                    val safeMsg = InkPaperRepository.sanitizeSensitiveText(err.message, pass)
                    showSnackbar(safeMsg.ifBlank { "WebDAV 上传失败" })
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishSyncJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    fun confirmWebDavOverwrite() {
        val pending = _pendingWebDavOverwrite.value ?: return
        _pendingWebDavOverwrite.value = null
        syncUploadWebDav(pending.url, pending.user, pending.pass, forceOverwrite = true)
    }

    fun cancelWebDavOverwrite() {
        if (_pendingWebDavOverwrite.value != null) {
            _pendingWebDavOverwrite.value = null
            showSnackbar("已取消覆盖上传")
        }
    }

    fun syncDownloadWebDav(url: String, user: String, pass: String) {
        if (activeSyncJob?.isActive == true || activeExportJob?.isActive == true) {
            showSnackbar(BUSY_SYNC_OR_EXPORT_MESSAGE)
            return
        }
        launchSyncJob {
            try {
                if (shouldBlockForFailedWebDavCredential(pass)) return@launchSyncJob
                updateSyncOperation(SyncOperationType.WEBDAV_DOWNLOAD, "正在下载")
                val res = repository.downloadBackupFromWebDavForStaging(
                    url = url,
                    username = user,
                    password = pass,
                    onStageChanged = { stage ->
                        updateSyncOperation(SyncOperationType.WEBDAV_DOWNLOAD, stage)
                    },
                    onProgress = { transferred, total ->
                        updateSyncTransferProgress(
                            type = SyncOperationType.WEBDAV_DOWNLOAD,
                            stageMessage = "正在下载",
                            bytesTransferred = transferred,
                            totalBytes = total
                        )
                    },
                    onCallCreated = { call -> activeHttpCall.set(call) }
                )
                res.onSuccess { staged ->
                    val saveRes = preferencesRepository.saveWebDavConfig(url, user, pass)
                    if (saveRes.isFailure) {
                        showSnackbar(
                            saveRes.exceptionOrNull()?.message ?: PreferencesRepository.KEYSTORE_PASSWORD_SAVE_ERROR
                        )
                    }
                    val previous = _pendingRestore.value
                    _pendingRestore.value = PendingRestoreConfirmation(
                        staged = staged,
                        webDavUrl = url,
                        webDavUser = user,
                        webDavPass = pass
                    )
                    if (previous != null) {
                        withContext(NonCancellable) {
                            runCatching { stagedBackupDiscarder(previous.staged) }
                        }
                    }
                }.onFailure { err ->
                    val safeMsg = InkPaperRepository.sanitizeSensitiveText(err.message, pass)
                    showSnackbar(safeMsg.ifBlank { "WebDAV 下载失败" })
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                finishSyncJobIfCurrent(coroutineContext[Job])
            }
        }
    }

    // endregion
}
