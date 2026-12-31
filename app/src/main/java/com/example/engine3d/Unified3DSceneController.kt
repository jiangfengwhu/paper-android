package com.example.engine3d

import android.opengl.Matrix
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.SeedContentFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class SceneMode {
    SHELF,
    GRID,
    FAN_SPREAD,
    CANVAS_HANDOFF
}

enum class FanBoundaryAction {
    NONE,
    CLOSE_TO_SHELF,
    CREATE_NEW_PAGE
}

data class CrossJournalDropRequest(
    val token: Long,
    val sourceJournalId: String,
    val pageIds: List<String>,
    val targetJournalId: String
)

data class SceneHudSnapshot(
    val mode: SceneMode = SceneMode.SHELF,
    val focusedJournalIndex: Int = 0,
    val focusedJournalId: String? = null,
    val currentPageIndex: Int = 0,
    val openProgress: Float = 0f,
    val gridFanBlend: Float = 0f, // 1f = Grid, 0f = Accordion Spread
    val canvasZoomProgress: Float = 0f,
    val isMultiSelectMode: Boolean = false,
    val selectedPageIds: Set<String> = emptySet(),
    val focusedCoverBadgeNormX: Float = 0.68f,
    val focusedCoverBadgeNormY: Float = 0.28f,
    val fanBoundaryAction: FanBoundaryAction = FanBoundaryAction.NONE,
    val fanBoundaryPullProgress: Float = 0f,
    val fanBoundaryThresholdReached: Boolean = false,
    val draggingPageCount: Int = 0,
    val dragCardNormX: Float = 0.5f,
    val dragCardNormY: Float = 0.5f,
    val topCrossJournalHotzoneEligible: Boolean = false,
    val topCrossJournalHotzoneHover: Boolean = false,
    val topCrossJournalHotzoneProgress: Float = 0f,
    val isCrossJournalShelfDrag: Boolean = false,
    val crossJournalSourceJournalId: String? = null,
    val crossJournalHoveredJournalId: String? = null,
    val crossJournalDropRequest: CrossJournalDropRequest? = null
)

/**
 * Unified 3D World Coordinate System, Camera & Continuous State Machine.
 * Manages Shelf desk perspective books, zero-jitter 3D badge raycasting, 3-stage stand-up book opening,
 * origin-anchored accordion flip, 3D Grid drag-and-drop card reordering, and 1:1 3D <-> 2D Canvas handoff.
 */
class Unified3DSceneController(
    private val onHudSnapshotChanged: (SceneHudSnapshot) -> Unit,
    private val onJournalOpened: (String) -> Unit,
    private val onReturnedToShelf: () -> Unit,
    private val onCanvasAligned: (journalId: String, pageId: String) -> Unit,
    private val onHapticTick: () -> Unit,
    private val onRequestFrame: () -> Unit,
    private val onFocusedCoverBadgeTapped: (journalId: String) -> Unit = {},
    private val onGridPageReordered: (journalId: String, pageId: String, targetIndex: Int) -> Unit = { _, _, _ -> },
    private val onGridPagesOrderCommitted: (journalId: String, orderedPageIds: List<String>) -> Unit = { _, _ -> },
    private val onShelfJournalReordered: (journalId: String, targetIndex: Int) -> Unit = { _, _ -> },
    private val onRequestCreateNewPage: (journalId: String, insertAfterIndex: Int?) -> Unit = { _, _ -> },
    private val onJournalLastPageChanged: (journalId: String, pageIndex: Int) -> Unit = { _, _ -> },
    private val onCrossJournalPagesDropped: (sourceJournalId: String, pageIds: List<String>, targetJournalId: String) -> Unit = { _, _, _ -> },
    private val onCanvasZoomOutSettled: () -> Unit = {}
) {
    // Scene datasets (mutated safely via synchronized lock from UI thread, read on GL thread)
    private val lock = Any()
    @Volatile var journals: List<JournalEntity> = emptyList()
        private set
    @Volatile var pages: List<PageEntity> = emptyList()
        private set
    @Volatile var activeJournalId: String? = null
        private set
    @Volatile var journalPageCounts: Map<String, Int> = emptyMap()
        private set

    // Viewport, Safe-Zone HUD Insets & Camera state
    var viewportW: Int = 1080
    var viewportH: Int = 1920
    var safeTopRatio: Float = 0.13f
        private set
    var safeBottomRatio: Float = 0.14f
        private set
    private var shelfSafeTopRatio: Float = 0.13f
    private var shelfSafeBottomRatio: Float = 0.14f
    private var pagesSafeTopRatio: Float = 0.13f
    private var pagesSafeBottomRatio: Float = 0.14f
    val fovYDeg: Float = 18f
    val baseCameraZ: Float = 17.8f

    /** Immutable per-frame physics snapshot captured atomically under `lock` for tear-free GL rendering. */
    data class RenderSnapshot(
        val mode: SceneMode,
        val openP: Float,
        val gridFan: Float,
        val fanPage: Float,
        val canvasZoom: Float,
        val dragLift: Float,
        val shelfScroll: Float,
        val gridScroll: Float,
        val activeJournalId: String?,
        val zoomingPageId: String?,
        val draggingPageId: String?,
        val dragCardWorldX: Float,
        val dragCardWorldY: Float,
        val dragCardVelX: Float,
        val dragCardVelY: Float,
        val isDraggingFan: Boolean,
        val isFastFlippingFan: Boolean = false,
        val draggingJournalId: String? = null,
        val settlingDragPageId: String? = null,
        val settlingDragJournalId: String? = null,
        val pages: List<PageEntity> = emptyList(),
        val journals: List<JournalEntity> = emptyList(),
        val isMultiSelectMode: Boolean = false,
        val selectedPageIds: Set<String> = emptySet(),
        val draggingPageIds: List<String> = emptyList(),
        val settlingDragPageIds: List<String> = emptyList(),
        val isCrossJournalShelfDrag: Boolean = false,
        val crossJournalHoveredJournalId: String? = null,
        val dragStackPages: List<PageEntity> = emptyList(),
        val gridReorderOffsetX: Map<String, Float> = emptyMap(),
        val gridReorderOffsetY: Map<String, Float> = emptyMap()
    )

    // Reusable matrices (GL thread)
    val projMatrix = FloatArray(16)
    val viewMatrix = FloatArray(16)
    val viewProjMatrix = FloatArray(16)
    val invViewProjMatrix = FloatArray(16)

    // Core Continuous State Machine Springs (semi-fixed 1/240s step)
    var mode: SceneMode = SceneMode.SHELF
        private set
    val shelfScroll = SpringScalar(0f, stiffness = 230f, damping = 28.5f)
    val bookOpenSpring = SpringScalar(0f, stiffness = 62f, damping = 16.5f) // 0 = Shelf, 1 = Open (smooth weighted 3-stage open/close)
    val gridFanSpring = SpringScalar(0f, stiffness = 165f, damping = 24.5f)  // 1 = Grid, 0 = Accordion Spread
    val fanPageSpring = SpringScalar(0f, stiffness = 185f, damping = 25.5f)  // Continuous page index in Accordion mode
    val gridScrollSpring = SpringScalar(0f, stiffness = 210f, damping = 27f) // World Y offset in Grid mode
    val canvasZoomSpring = SpringScalar(0f, stiffness = 230f, damping = 30.0f) // Critically damped: 0 = Pages, 1 = Exact Full-Screen Canvas
    val touchCurlBiasY = SpringScalar(0f, stiffness = 180f, damping = 24f)

    // 3D Grid & Shelf Drag-and-Drop Reorder State
    @Volatile var draggingPageId: String? = null
        private set
    @Volatile var draggingPageIds: List<String> = emptyList()
        private set
    val isDraggingGridCard: Boolean
        get() = draggingPageId != null
    @Volatile var draggingJournalId: String? = null
        private set
    val isDraggingShelfBook: Boolean
        get() = draggingJournalId != null
    val isDraggingReorderItem: Boolean
        get() = draggingPageId != null || draggingJournalId != null
    @Volatile var settlingDragPageId: String? = null
        private set
    @Volatile var settlingDragPageIds: List<String> = emptyList()
        private set
    @Volatile var settlingDragJournalId: String? = null
        private set
    @Volatile var isCrossJournalShelfDrag: Boolean = false
        private set
    @Volatile var crossJournalHoveredJournalId: String? = null
        private set
    var dragCardWorldX: Float = 0f
        private set
    var dragCardWorldY: Float = 0f
        private set
    var dragCardVelX: Float = 0f
        private set
    var dragCardVelY: Float = 0f
        private set
    val dragLiftSpring = SpringScalar(0f, stiffness = 250f, damping = 24f)
    private var dragTargetIndex: Int = -1
    private var dragEdgeScrollDir: Float = 0f
    private var dragSourceJournalId: String? = null
    private var dragInitialPageOrder: List<PageEntity> = emptyList()
    private var dragStackPages: List<PageEntity> = emptyList()
    private var dragPageIdSet: Set<String> = emptySet()
    private var dragNonDraggedPages: List<PageEntity> = emptyList()
    private var dragCurrentInsertIndex: Int = -1
    private var dragShelfCurrentIndex: Int = -1
    private var dragInitialJournalOrder: List<JournalEntity> = emptyList()
    private var dragInitialShelfScrollTarget: Float? = null
    private var dragStartedInMultiSelect: Boolean = false
    private var dragStartedFromFanSpread: Boolean = false
    private var lastDragScreenX: Float = 0f
    private var lastDragScreenY: Float = 0f
    private var inTopCrossJournalHotzone: Boolean = false
    private var topHotzoneDwellSec: Float = 0f
    private var nextCrossJournalDropToken: Long = 1L
    private var lastCrossJournalDropRequest: CrossJournalDropRequest? = null
    private val gridReorderOffsetX = HashMap<String, Float>()
    private val gridReorderOffsetY = HashMap<String, Float>()
    private val shelfReorderOffsetX = HashMap<String, Float>()

    // Target page when zooming into Canvas
    var zoomingPageId: String? = null
        private set
    private var pendingReturnPageId: String? = null
    private var awaitingCanvasZoomOutSettle: Boolean = false
    private var pendingRestoreJournalId: String? = null
    private val rememberedPageIndexByJournal = HashMap<String, Int>()
    private var canvasAlignedNotified = false
    private var didInitialFocus = false
    private var lastHapticPageIndex = -1
    private var lastHapticBookIndex = -1

    // Multi-select state for 3D Grid mode
    var isMultiSelectMode: Boolean = false
        private set
    var selectedPageIds: Set<String> = emptySet()
        private set

    // Live interactive gesture flags & Accordion ballistic curve state
    private var isDragging = false
    private var isDraggingFan = false
    private var dragStartScreenX = 0f
    private var dragStartFanPos = 0f
    private var fanDragTargetPage = 0f
    private var smoothedDragOmega = 0f
    private var accordionFlipActive = false
    private var accordionFlipStart = 0f
    private var accordionFlipTarget = 0f
    private var accordionFlipElapsed = 0f
    private var accordionFlipDuration = 0.44f
    private var accordionFlipInitSlope = 0f
    private var boundaryThresholdHapticFired = false
    private var pendingFocusPageId: String? = null
    private var pendingAutoZoomJournalId: String? = null
    private var pendingAutoZoomPageId: String? = null
    private var pendingAutoFlipNewPageFromCount: Int = -1
    private var lastBadgeNormX = 0.68f
    private var lastBadgeNormY = 0.28f
    private var bookOpenAnimActive = false
    private var bookOpenAnimStart = 0f
    private var bookOpenAnimTarget = 0f
    private var bookOpenAnimElapsed = 0f
    private var bookOpenAnimDuration = BOOK_OPEN_DURATION_SEC
    private var isPinching = false
    internal var isLiveCanvasPinchExiting: Boolean = false
        private set
    private var pinchStartMode: SceneMode = SceneMode.SHELF
    private var pinchStartOpen = 0f
    private var pinchStartGridFan = 1f
    private var pinchStartZoom = 0f
    private var pinchTargetJournalId: String? = null
    private var pinchTargetPageId: String? = null
    private var pinchStartShelfScrollTarget: Float? = null
    private var pinchStartActiveJournalId: String? = null
    private var pinchAccumScale = 1f

    // Per-frame OBB tables rebuilt during render/update for accurate 3D raycast picking
    private val shelfObbList = ArrayList<Obb3D>(16)
    private var focusedCoverBadgeObb: Obb3D? = null
    private val gridObbList = ArrayList<Obb3D>(64)
    private var fanSpreadObb: Obb3D? = null

    // Lightweight internal counters for unit-test verification of O(1) layout/OBB/lock paths
    @Volatile internal var debugFanLayoutComputeCount: Int = 0
        private set
    @Volatile internal var debugShelfObbUpdateCount: Int = 0
        private set
    @Volatile internal var debugGridObbUpdateCount: Int = 0
        private set
    @Volatile internal var debugFanObbUpdateCount: Int = 0
        private set
    @Volatile internal var debugGridReorderOffsetLockCount: Int = 0
        private set
    @Volatile internal var debugGridCardSlotComputeCount: Int = 0
        private set
    @Volatile internal var debugShelfSlotComputeCount: Int = 0
        private set

    internal fun resetDebugPerfCounters() {
        debugFanLayoutComputeCount = 0
        debugShelfObbUpdateCount = 0
        debugGridObbUpdateCount = 0
        debugFanObbUpdateCount = 0
        debugGridReorderOffsetLockCount = 0
        debugGridCardSlotComputeCount = 0
        debugShelfSlotComputeCount = 0
    }

    internal fun debugGridObbCount(): Int = synchronized(lock) { gridObbList.size }

    private var lastEmittedHud: SceneHudSnapshot? = null

    fun setViewport(w: Int, h: Int) {
        synchronized(lock) {
            viewportW = w.coerceAtLeast(1)
            viewportH = h.coerceAtLeast(1)
            recomputeCameraMatrices()
            emitHudIfChanged(force = true)
        }
    }

    /**
     * Synchronizes actual top/bottom Compose HUD heights (normalized 0..0.40) into BOTH shelf & pages
     * safe areas (retained for compatibility with existing callers/tests).
     */
    fun setSafeAreaRatios(topRatio: Float, bottomRatio: Float) {
        synchronized(lock) {
            val nextTop = topRatio.coerceIn(0.06f, 0.34f)
            val nextBot = bottomRatio.coerceIn(0.08f, 0.30f)
            val changed = abs(nextTop - safeTopRatio) > 0.004f ||
                abs(nextBot - safeBottomRatio) > 0.004f ||
                abs(nextTop - shelfSafeTopRatio) > 0.004f ||
                abs(nextBot - shelfSafeBottomRatio) > 0.004f ||
                abs(nextTop - pagesSafeTopRatio) > 0.004f ||
                abs(nextBot - pagesSafeBottomRatio) > 0.004f
            if (changed) {
                safeTopRatio = nextTop
                safeBottomRatio = nextBot
                shelfSafeTopRatio = nextTop
                shelfSafeBottomRatio = nextBot
                pagesSafeTopRatio = nextTop
                pagesSafeBottomRatio = nextBot
                clampGridScroll(snap = false)
                emitHudIfChanged(force = true)
                onRequestFrame()
            }
        }
    }

    /** Updates ONLY Shelf HUD safe-area insets so switching between Shelf and Pages never jumps 3D layout mid-open. */
    fun setShelfSafeAreaRatios(topRatio: Float, bottomRatio: Float) {
        synchronized(lock) {
            val nextTop = topRatio.coerceIn(0.06f, 0.34f)
            val nextBot = bottomRatio.coerceIn(0.08f, 0.30f)
            if (abs(nextTop - shelfSafeTopRatio) > 0.004f || abs(nextBot - shelfSafeBottomRatio) > 0.004f) {
                shelfSafeTopRatio = nextTop
                shelfSafeBottomRatio = nextBot
                if (mode == SceneMode.SHELF) {
                    safeTopRatio = nextTop
                    safeBottomRatio = nextBot
                }
                emitHudIfChanged(force = true)
                onRequestFrame()
            }
        }
    }

    /** Updates ONLY Pages (Fan/Grid) HUD safe-area insets without disturbing Shelf book geometry. */
    fun setPagesSafeAreaRatios(topRatio: Float, bottomRatio: Float) {
        synchronized(lock) {
            val nextTop = topRatio.coerceIn(0.06f, 0.34f)
            val nextBot = bottomRatio.coerceIn(0.08f, 0.30f)
            if (abs(nextTop - pagesSafeTopRatio) > 0.004f || abs(nextBot - pagesSafeBottomRatio) > 0.004f) {
                pagesSafeTopRatio = nextTop
                pagesSafeBottomRatio = nextBot
                if (mode != SceneMode.SHELF) {
                    safeTopRatio = nextTop
                    safeBottomRatio = nextBot
                }
                clampGridScroll(snap = false)
                emitHudIfChanged(force = true)
                onRequestFrame()
            }
        }
    }

    /**
     * Seeds persisted per-journal remembered page indices into memory without overwriting
     * indices already updated during the active session.
     */
    fun seedRememberedPageIndices(indices: Map<String, Int>) {
        if (indices.isEmpty()) return
        synchronized(lock) {
            indices.forEach { (journalId, pageIdx) ->
                if (journalId.isNotBlank() && pageIdx >= 0 && !rememberedPageIndexByJournal.containsKey(journalId)) {
                    rememberedPageIndexByJournal[journalId] = pageIdx
                }
            }
        }
    }

    fun getRememberedPageIndex(journalId: String): Int = synchronized(lock) {
        rememberedPageIndexByJournal[journalId] ?: 0
    }

    private fun recordRememberedPageIndexLocked(
        journalId: String?,
        pageIndex: Int,
        notifyOut: MutableList<Pair<String, Int>>? = null
    ) {
        if (journalId.isNullOrBlank()) return
        val safeIdx = pageIndex.coerceAtLeast(0)
        val prev = rememberedPageIndexByJournal[journalId]
        if (prev != safeIdx) {
            rememberedPageIndexByJournal[journalId] = safeIdx
            if (notifyOut != null) {
                notifyOut.add(journalId to safeIdx)
            } else {
                onJournalLastPageChanged(journalId, safeIdx)
            }
        }
    }

    fun updateData(
        newJournals: List<JournalEntity>,
        newPages: List<PageEntity>,
        currentJournalId: String?,
        pageCounts: Map<String, Int> = emptyMap(),
        requestFrame: Boolean = true
    ) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        var didSettleCanvasZoomOut = false
        synchronized(lock) {
            val previousPagesBelongedToActiveJournal = pages.isNotEmpty() &&
                (activeJournalId == null || pages.first().journalId == activeJournalId)
            if (draggingJournalId == null) {
                journals = newJournals.toList()
                dragShelfCurrentIndex = -1
            }
            if (draggingPageId == null) {
                pages = newPages.toList()
                dragPageIdSet = emptySet()
                dragNonDraggedPages = emptyList()
                dragCurrentInsertIndex = -1
            }
            if (mode != SceneMode.SHELF || isCrossJournalShelfDrag) {
                activeJournalId = currentJournalId
            }
            if (pageCounts.isNotEmpty()) {
                journalPageCounts = pageCounts
            }

            if (draggingJournalId == null) {
                if (!didInitialFocus && newJournals.isNotEmpty()) {
                    val activeIdx = if (mode != SceneMode.SHELF) {
                        currentJournalId?.let { targetId ->
                            newJournals.indexOfFirst { it.id == targetId }
                        } ?: -1
                    } else {
                        -1
                    }
                    val idx2025 = newJournals.indexOfFirst { it.id == SeedContentFactory.FEATURED_2025_JOURNAL_ID }
                    val startIdx = when {
                        activeIdx >= 0 -> activeIdx
                        idx2025 >= 0 -> idx2025
                        else -> (newJournals.size / 2)
                    }
                    shelfScroll.snapTo(startIdx.toFloat())
                    lastHapticBookIndex = startIdx
                    didInitialFocus = true
                } else if (newJournals.isNotEmpty()) {
                    val clamped = shelfScroll.target.coerceIn(0f, (newJournals.size - 1).toFloat())
                    shelfScroll.target = clamped
                }
            }

            if (newPages.isNotEmpty()) {
                val pagesBelongToActiveJournal = activeJournalId == null || newPages.first().journalId == activeJournalId
                val pendingId = pendingReturnPageId
                if (pendingId != null) {
                    val matchIdx = newPages.indexOfFirst { it.id == pendingId }
                    if (matchIdx >= 0) {
                        accordionFlipActive = false
                        fanPageSpring.snapTo(matchIdx.toFloat())
                        gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(matchIdx))
                        lastHapticPageIndex = matchIdx
                        recordRememberedPageIndexLocked(currentJournalId, matchIdx, pageChangesToNotify)
                        pendingReturnPageId = null
                        pendingRestoreJournalId = null
                    } else if (pagesBelongToActiveJournal && mode != SceneMode.CANVAS_HANDOFF) {
                        pendingReturnPageId = null
                        if (zoomingPageId == pendingId) {
                            zoomingPageId = null
                            canvasZoomSpring.snapTo(0f)
                            isLiveCanvasPinchExiting = false
                            if (awaitingCanvasZoomOutSettle) {
                                awaitingCanvasZoomOutSettle = false
                                didSettleCanvasZoomOut = true
                            }
                        }
                    }
                }

                val activeZoomId = zoomingPageId
                if (activeZoomId != null &&
                    pagesBelongToActiveJournal &&
                    mode != SceneMode.CANVAS_HANDOFF &&
                    newPages.none { it.id == activeZoomId }
                ) {
                    zoomingPageId = null
                    if (pendingReturnPageId == activeZoomId) {
                        pendingReturnPageId = null
                    }
                    canvasZoomSpring.snapTo(0f)
                    isLiveCanvasPinchExiting = false
                    if (awaitingCanvasZoomOutSettle) {
                        awaitingCanvasZoomOutSettle = false
                        didSettleCanvasZoomOut = true
                    }
                }

                val restoreJournalId = pendingRestoreJournalId
                if (restoreJournalId != null && newPages.firstOrNull()?.journalId == restoreJournalId) {
                    val remembered = (rememberedPageIndexByJournal[restoreJournalId] ?: 0)
                        .coerceIn(0, newPages.lastIndex)
                    accordionFlipActive = false
                    fanPageSpring.snapTo(remembered.toFloat())
                    gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(remembered))
                    lastHapticPageIndex = remembered
                    pendingRestoreJournalId = null
                }

                val focusId = pendingFocusPageId
                if (focusId != null) {
                    val focusIdx = newPages.indexOfFirst { it.id == focusId }
                    if (focusIdx >= 0) {
                        pendingFocusPageId = null
                        pendingAutoFlipNewPageFromCount = -1
                        applyFocusToPageIndexLocked(focusIdx, pageChangesToNotify)
                    }
                } else if (pendingAutoFlipNewPageFromCount >= 0 && newPages.size > pendingAutoFlipNewPageFromCount) {
                    pendingAutoFlipNewPageFromCount = -1
                    applyFocusToPageIndexLocked(newPages.lastIndex, pageChangesToNotify)
                }

                val autoZoomJId = pendingAutoZoomJournalId
                val autoZoomPId = pendingAutoZoomPageId
                if (autoZoomJId != null && autoZoomPId != null && newPages.firstOrNull()?.journalId == autoZoomJId) {
                    val zoomIdx = newPages.indexOfFirst { it.id == autoZoomPId }
                    if (zoomIdx >= 0) {
                        accordionFlipActive = false
                        fanPageSpring.snapTo(zoomIdx.toFloat())
                        gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(zoomIdx))
                        lastHapticPageIndex = zoomIdx
                        recordRememberedPageIndexLocked(autoZoomJId, zoomIdx, pageChangesToNotify)
                        pendingRestoreJournalId = null
                        if (bookOpenSpring.value >= 0.88f) {
                            startAutoZoomIntoPageLocked(autoZoomJId, autoZoomPId, zoomIdx)
                        }
                    } else {
                        pendingAutoZoomJournalId = null
                        pendingAutoZoomPageId = null
                    }
                }
                if (!(isDragging && isDraggingFan)) {
                    fanPageSpring.target = fanPageSpring.target.coerceIn(0f, (newPages.size - 1).toFloat())
                    fanPageSpring.value = fanPageSpring.value.coerceIn(0f, (newPages.size - 1).toFloat())
                }
                if (accordionFlipActive) {
                    accordionFlipTarget = accordionFlipTarget.coerceIn(0f, (newPages.size - 1).toFloat())
                }
            } else {
                val autoZoomJId = pendingAutoZoomJournalId
                if (autoZoomJId != null &&
                    currentJournalId == autoZoomJId &&
                    (journalPageCounts[autoZoomJId] ?: -1) == 0
                ) {
                    pendingAutoZoomJournalId = null
                    pendingAutoZoomPageId = null
                }
                val isSameJournalEmpty = currentJournalId == null || activeJournalId == null || currentJournalId == activeJournalId
                val knownCount = activeJournalId?.let { journalPageCounts[it] }
                val journalConfirmedEmpty = previousPagesBelongedToActiveJournal || knownCount == null || knownCount <= 0
                if (mode != SceneMode.CANVAS_HANDOFF && isSameJournalEmpty && journalConfirmedEmpty) {
                    if (zoomingPageId != null || pendingReturnPageId != null || canvasZoomSpring.value > 0.001f || canvasZoomSpring.target > 0.001f) {
                        zoomingPageId = null
                        pendingReturnPageId = null
                        canvasZoomSpring.snapTo(0f)
                        isLiveCanvasPinchExiting = false
                    }
                    if (awaitingCanvasZoomOutSettle) {
                        awaitingCanvasZoomOutSettle = false
                        didSettleCanvasZoomOut = true
                    }
                }
                accordionFlipActive = false
                fanPageSpring.snapTo(0f)
                gridScrollSpring.snapTo(0f)
            }
            clampGridScroll(snap = false)
            emitHudIfChanged(force = true)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        if (didSettleCanvasZoomOut) {
            onCanvasZoomOutSettled()
        }
        if (requestFrame) {
            onRequestFrame()
        }
    }

    private fun applyFocusToPageIndexLocked(
        targetIdx: Int,
        notifyOut: MutableList<Pair<String, Int>>? = null
    ) {
        if (pages.isEmpty()) return
        val clampedIdx = targetIdx.coerceIn(0, pages.lastIndex)
        recordRememberedPageIndexLocked(activeJournalId, clampedIdx, notifyOut)
        when (mode) {
            SceneMode.FAN_SPREAD -> {
                launchAccordionFlipTo(clampedIdx.toFloat(), initialSpeed = 0f)
                gridScrollSpring.target = computeGridScrollToCenterPageLocked(clampedIdx)
            }
            SceneMode.GRID -> {
                accordionFlipActive = false
                fanPageSpring.snapTo(clampedIdx.toFloat())
                gridScrollSpring.target = computeGridScrollToCenterPageLocked(clampedIdx)
            }
            else -> {
                accordionFlipActive = false
                fanPageSpring.snapTo(clampedIdx.toFloat())
                gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(clampedIdx))
            }
        }
    }

    // region Programmatic Commands from Compose HUD Buttons

    fun scrollToJournalIndex(index: Int) {
        synchronized(lock) {
            if (journals.isEmpty()) return
            shelfScroll.target = index.coerceIn(0, journals.lastIndex).toFloat()
        }
        onRequestFrame()
    }

    fun openJournal(journalId: String, preferGrid: Boolean = false) {
        var didSettleCanvasZoomOut = false
        synchronized(lock) {
            val idx = journals.indexOfFirst { it.id == journalId }
            if (idx >= 0) {
                shelfScroll.target = idx.toFloat()
            }
            activeJournalId = journalId
            isMultiSelectMode = false
            selectedPageIds = emptySet()
            canvasAlignedNotified = false
            zoomingPageId = null
            pendingReturnPageId = null
            if (awaitingCanvasZoomOutSettle) {
                awaitingCanvasZoomOutSettle = false
                didSettleCanvasZoomOut = true
            }
            canvasZoomSpring.snapTo(0f)
            accordionFlipActive = false
            accordionFlipInitSlope = 0f
            boundaryThresholdHapticFired = false
            pendingFocusPageId = null
            pendingAutoZoomJournalId = null
            pendingAutoZoomPageId = null
            pendingAutoFlipNewPageFromCount = -1

            val rememberedRaw = rememberedPageIndexByJournal[journalId] ?: 0
            val pagesMatchJournal = pages.isNotEmpty() && pages.first().journalId == journalId
            if (pagesMatchJournal) {
                val restoredIdx = rememberedRaw.coerceIn(0, pages.lastIndex)
                fanPageSpring.snapTo(restoredIdx.toFloat())
                gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(restoredIdx))
                lastHapticPageIndex = restoredIdx
                pendingRestoreJournalId = null
            } else {
                fanPageSpring.snapTo(0f)
                gridScrollSpring.snapTo(0f)
                lastHapticPageIndex = 0
                pendingRestoreJournalId = journalId
            }

            mode = if (preferGrid) SceneMode.GRID else SceneMode.FAN_SPREAD
            gridFanSpring.snapTo(if (preferGrid) 1f else 0f)
            launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
            emitHudIfChanged(force = true)
        }
        if (didSettleCanvasZoomOut) {
            onCanvasZoomOutSettled()
        }
        onJournalOpened(journalId)
        onRequestFrame()
    }

    fun backToShelf() {
        var pageChangeToNotify: Pair<String, Int>? = null
        var didSettleCanvasZoomOut = false
        synchronized(lock) {
            if (awaitingCanvasZoomOutSettle) {
                awaitingCanvasZoomOutSettle = false
                didSettleCanvasZoomOut = true
            }
            pageChangeToNotify = backToShelfLocked()
        }
        pageChangeToNotify?.let { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        if (didSettleCanvasZoomOut) {
            onCanvasZoomOutSettled()
        }
        onReturnedToShelf()
        onRequestFrame()
    }

    private fun backToShelfLocked(): Pair<String, Int>? {
        val prevMode = mode
        val jId = activeJournalId
        var notified: Pair<String, Int>? = null
        if (!jId.isNullOrBlank() && pages.isNotEmpty()) {
            val saveIdx = if (prevMode == SceneMode.GRID) {
                computeGridVisibleCenterPageIndexLocked()
            } else {
                fanPageSpring.target.roundToInt().coerceIn(0, pages.lastIndex)
            }
            if (rememberedPageIndexByJournal[jId] != saveIdx) {
                rememberedPageIndexByJournal[jId] = saveIdx
                notified = jId to saveIdx
            }
        }
        isMultiSelectMode = false
        selectedPageIds = emptySet()
        clearPageDragStateLocked(restoreInitialOrder = true)
        zoomingPageId = null
        pendingReturnPageId = null
        awaitingCanvasZoomOutSettle = false
        canvasAlignedNotified = false
        isLiveCanvasPinchExiting = false
        accordionFlipActive = false
        accordionFlipInitSlope = 0f
        boundaryThresholdHapticFired = false
        pendingFocusPageId = null
        pendingAutoZoomJournalId = null
        pendingAutoZoomPageId = null
        pendingAutoFlipNewPageFromCount = -1
        pendingRestoreJournalId = null
        fanDragTargetPage = fanPageSpring.value.coerceIn(0f, (pages.size - 1).coerceAtLeast(0).toFloat())
        fanPageSpring.target = fanDragTargetPage
        canvasZoomSpring.target = 0f
        mode = SceneMode.SHELF
        launchBookOpenTransition(target = 0f, baseDurationSec = BOOK_CLOSE_DURATION_SEC)
        emitHudIfChanged(force = true)
        return notified
    }

    /**
     * Registers [pageId] as the pending focus target for both 3D Fan Spread and 3D Grid views.
     * If [pageId] is already present in [pages], focuses it immediately; otherwise arms
     * [pendingFocusPageId] so [updateData] smoothly flips or scrolls to it as soon as Room emits it.
     */
    fun requestFocusPageWhenAvailable(pageId: String) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            val matchIdx = pages.indexOfFirst { it.id == pageId }
            if (matchIdx >= 0) {
                pendingFocusPageId = null
                pendingAutoFlipNewPageFromCount = -1
                applyFocusToPageIndexLocked(matchIdx, pageChangesToNotify)
                emitHudIfChanged(force = true)
            } else {
                pendingFocusPageId = pageId
            }
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    /**
     * Called once the ViewModel finishes creating a new page requested via last-page overscroll pull.
     * Delegates to [requestFocusPageWhenAvailable] while keeping compatibility with existing callers.
     */
    fun onNewPageCreatedForFan(pageId: String) {
        requestFocusPageWhenAvailable(pageId)
    }

    private fun launchBookOpenTransition(target: Float, baseDurationSec: Float) {
        val clampedTarget = target.coerceIn(0f, 1f)
        val start = bookOpenSpring.value.coerceIn(0f, 1f)
        val dist = abs(clampedTarget - start)
        if (dist < 0.002f) {
            bookOpenAnimActive = false
            bookOpenSpring.snapTo(clampedTarget)
            return
        }
        bookOpenAnimStart = start
        bookOpenAnimTarget = clampedTarget
        bookOpenAnimElapsed = 0f
        // Full shelf <-> open transition runs 0.72s..0.76s; partial pinch release scales proportionally
        bookOpenAnimDuration = (baseDurationSec * (0.42f + 0.58f * dist)).coerceIn(0.30f, baseDurationSec)
        bookOpenAnimActive = true
        bookOpenSpring.target = clampedTarget
    }

    fun toggleGridAndFanMode() {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            if (mode == SceneMode.SHELF || mode == SceneMode.CANVAS_HANDOFF) return
            isMultiSelectMode = false
            selectedPageIds = emptySet()
            if (mode == SceneMode.GRID) {
                val centerIdx = computeGridVisibleCenterPageIndexLocked()
                mode = SceneMode.FAN_SPREAD
                gridFanSpring.target = 0f
                if (pages.isNotEmpty()) {
                    accordionFlipActive = false
                    fanPageSpring.snapTo(centerIdx.toFloat())
                    lastHapticPageIndex = centerIdx
                    recordRememberedPageIndexLocked(activeJournalId, centerIdx, pageChangesToNotify)
                }
            } else {
                val focusedIdx = if (pages.isNotEmpty()) {
                    fanPageSpring.target.roundToInt().coerceIn(0, pages.lastIndex)
                } else {
                    0
                }
                mode = SceneMode.GRID
                gridFanSpring.target = 1f
                if (pages.isNotEmpty()) {
                    gridScrollSpring.target = computeGridScrollToCenterPageLocked(focusedIdx)
                    recordRememberedPageIndexLocked(activeJournalId, focusedIdx, pageChangesToNotify)
                } else {
                    clampGridScroll(snap = false)
                }
            }
            emitHudIfChanged(force = true)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    fun setMultiSelectEnabled(enabled: Boolean) {
        synchronized(lock) {
            isMultiSelectMode = enabled
            if (!enabled) selectedPageIds = emptySet()
            emitHudIfChanged(force = true)
        }
        onRequestFrame()
    }

    fun scrollToFanPage(index: Int) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            if (pages.isEmpty()) return
            val clampedIdx = index.coerceIn(0, pages.lastIndex)
            recordRememberedPageIndexLocked(activeJournalId, clampedIdx, pageChangesToNotify)
            launchAccordionFlipTo(clampedIdx.toFloat(), initialSpeed = 0f)
            emitHudIfChanged(force = true)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    private fun launchAccordionFlipTo(targetPage: Float, initialSpeed: Float) {
        val start = fanPageSpring.value
        val signedDist = targetPage - start
        val dist = abs(signedDist)
        if (dist < 0.002f) {
            accordionFlipActive = false
            accordionFlipInitSlope = 0f
            fanPageSpring.snapTo(targetPage)
            return
        }
        accordionFlipStart = start
        accordionFlipTarget = targetPage
        accordionFlipElapsed = 0f
        // Fast decisive flip for single-page step, or smooth cascading deceleration for multi-page inertia fling
        accordionFlipDuration = if (dist <= 1.05f) {
            val speedBoost = (abs(initialSpeed) * 0.032f).coerceIn(0f, 0.14f)
            (0.30f + dist * 0.20f - speedBoost).coerceIn(0.24f, 0.54f)
        } else {
            val extraDist = (dist - 1f).coerceAtMost(FAN_MAX_MULTI_PAGE_SPAN.toFloat())
            val speedBoost = (abs(initialSpeed) * 0.014f).coerceIn(0f, 0.12f)
            (0.44f + extraDist * 0.175f - speedBoost).coerceIn(0.46f, 1.35f)
        }
        // Compute normalized C1 initial slope du/dt = (initialSpeed * duration) / signedDist when moving toward target
        val rawSlope = (initialSpeed * accordionFlipDuration) / signedDist
        accordionFlipInitSlope = if (rawSlope > 0.05f) rawSlope.coerceIn(0f, 2.80f) else 0f
        accordionFlipActive = true
        fanPageSpring.target = targetPage
    }

    private fun startAutoZoomIntoPageLocked(journalId: String, pageId: String, pageIdx: Int) {
        pendingAutoZoomJournalId = null
        pendingAutoZoomPageId = null
        activeJournalId = journalId
        isMultiSelectMode = false
        selectedPageIds = emptySet()
        settlingDragPageId = null
        settlingDragPageIds = emptyList()
        zoomingPageId = pageId
        canvasAlignedNotified = false
        isLiveCanvasPinchExiting = false
        accordionFlipActive = false
        if (pageIdx >= 0) {
            fanPageSpring.snapTo(pageIdx.toFloat())
            gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(pageIdx))
            lastHapticPageIndex = pageIdx
        }
        mode = SceneMode.CANVAS_HANDOFF
        bookOpenAnimActive = false
        bookOpenSpring.target = 1f
        canvasZoomSpring.target = 1f
    }

    /**
     * Opens [journalId] (if not already open) and smoothly chains a 3D zoom into [pageId]
     * so global search jumps transition through the unified 3D space before handing off to Canvas.
     */
    fun openJournalAndZoomToPage(journalId: String, pageId: String) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        var shouldNotifyJournalOpened = false
        synchronized(lock) {
            val idx = journals.indexOfFirst { it.id == journalId }
            if (idx >= 0) {
                shelfScroll.target = idx.toFloat()
            }
            val alreadyOpenSameJournal =
                (mode == SceneMode.GRID || mode == SceneMode.FAN_SPREAD) &&
                    activeJournalId == journalId
            val pagesMatchJournal = pages.isNotEmpty() && pages.first().journalId == journalId

            if (alreadyOpenSameJournal) {
                pendingFocusPageId = null
                pendingAutoFlipNewPageFromCount = -1
                if (pagesMatchJournal) {
                    val pIdx = pages.indexOfFirst { it.id == pageId }
                    if (pIdx >= 0) {
                        recordRememberedPageIndexLocked(journalId, pIdx, pageChangesToNotify)
                        startAutoZoomIntoPageLocked(journalId, pageId, pIdx)
                    } else {
                        pendingAutoZoomJournalId = null
                        pendingAutoZoomPageId = null
                    }
                } else {
                    pendingAutoZoomJournalId = journalId
                    pendingAutoZoomPageId = pageId
                }
                emitHudIfChanged(force = true)
            } else {
                activeJournalId = journalId
                isMultiSelectMode = false
                selectedPageIds = emptySet()
                canvasAlignedNotified = false
                isLiveCanvasPinchExiting = false
                zoomingPageId = null
                canvasZoomSpring.snapTo(0f)
                accordionFlipActive = false
                accordionFlipInitSlope = 0f
                boundaryThresholdHapticFired = false
                pendingFocusPageId = null
                pendingAutoFlipNewPageFromCount = -1
                mode = SceneMode.FAN_SPREAD
                gridFanSpring.snapTo(0f)
                launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
                shouldNotifyJournalOpened = true

                if (pagesMatchJournal) {
                    val pIdx = pages.indexOfFirst { it.id == pageId }
                    if (pIdx >= 0) {
                        fanPageSpring.snapTo(pIdx.toFloat())
                        gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(pIdx))
                        lastHapticPageIndex = pIdx
                        recordRememberedPageIndexLocked(journalId, pIdx, pageChangesToNotify)
                        pendingRestoreJournalId = null
                        if (bookOpenSpring.value >= 0.88f) {
                            startAutoZoomIntoPageLocked(journalId, pageId, pIdx)
                        } else {
                            pendingAutoZoomJournalId = journalId
                            pendingAutoZoomPageId = pageId
                        }
                    } else {
                        val restoredIdx = (rememberedPageIndexByJournal[journalId] ?: 0).coerceIn(0, pages.lastIndex)
                        fanPageSpring.snapTo(restoredIdx.toFloat())
                        gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(restoredIdx))
                        lastHapticPageIndex = restoredIdx
                        pendingRestoreJournalId = null
                        pendingAutoZoomJournalId = null
                        pendingAutoZoomPageId = null
                    }
                } else {
                    fanPageSpring.snapTo(0f)
                    gridScrollSpring.snapTo(0f)
                    lastHapticPageIndex = 0
                    pendingRestoreJournalId = journalId
                    if ((journalPageCounts[journalId] ?: -1) == 0) {
                        pendingAutoZoomJournalId = null
                        pendingAutoZoomPageId = null
                    } else {
                        pendingAutoZoomJournalId = journalId
                        pendingAutoZoomPageId = pageId
                    }
                }
                emitHudIfChanged(force = true)
            }
        }
        if (shouldNotifyJournalOpened) {
            onJournalOpened(journalId)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    private fun commitShelfPinchToCanvas(journalId: String, pageId: String) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            val idx = journals.indexOfFirst { it.id == journalId }
            if (idx >= 0) {
                shelfScroll.target = idx.toFloat()
            }
            activeJournalId = journalId
            isMultiSelectMode = false
            selectedPageIds = emptySet()
            pendingAutoZoomJournalId = null
            pendingAutoZoomPageId = null
            settlingDragPageId = null
            settlingDragPageIds = emptyList()
            zoomingPageId = pageId
            canvasAlignedNotified = false
            isLiveCanvasPinchExiting = false
            val pIdx = pages.indexOfFirst { it.id == pageId }
            if (pIdx >= 0) {
                recordRememberedPageIndexLocked(journalId, pIdx, pageChangesToNotify)
                accordionFlipActive = false
                fanPageSpring.snapTo(pIdx.toFloat())
                lastHapticPageIndex = pIdx
            }
            mode = SceneMode.CANVAS_HANDOFF
            bookOpenAnimActive = false
            bookOpenSpring.target = 1f
            gridFanSpring.target = 0f
            canvasZoomSpring.target = 1f
            emitHudIfChanged(force = true)
        }
        onJournalOpened(journalId)
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    fun zoomIntoPage(pageId: String) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        var didInterruptOtherZoomOut = false
        synchronized(lock) {
            val jId = activeJournalId ?: focusedJournal()?.id ?: return
            activeJournalId = jId
            isMultiSelectMode = false
            selectedPageIds = emptySet()
            pendingAutoZoomJournalId = null
            pendingAutoZoomPageId = null
            settlingDragPageId = null
            settlingDragPageIds = emptyList()
            if (awaitingCanvasZoomOutSettle) {
                awaitingCanvasZoomOutSettle = false
                if (zoomingPageId != pageId) {
                    didInterruptOtherZoomOut = true
                }
            }
            zoomingPageId = pageId
            pendingReturnPageId = null
            canvasAlignedNotified = false
            isLiveCanvasPinchExiting = false
            val pIdx = pages.indexOfFirst { it.id == pageId }
            if (pIdx >= 0) {
                recordRememberedPageIndexLocked(jId, pIdx, pageChangesToNotify)
                if (mode == SceneMode.FAN_SPREAD) {
                    accordionFlipActive = false
                    fanPageSpring.target = pIdx.toFloat()
                }
            }
            mode = SceneMode.CANVAS_HANDOFF
            bookOpenAnimActive = false
            bookOpenSpring.target = 1f
            canvasZoomSpring.target = 1f
            emitHudIfChanged(force = true)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        if (didInterruptOtherZoomOut) {
            onCanvasZoomOutSettled()
        }
        onRequestFrame()
    }

    /**
     * Synchronizes controller state to a programmatically opened Canvas session (such as cold-start
     * resume or global search jump) WITHOUT requesting an EGL render frame so Paper3DTextureView
     * remains paused in AppTier.Canvas.
     */
    fun syncToCanvasSession(journalId: String, pageId: String) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            activeJournalId = journalId
            val jIdx = journals.indexOfFirst { it.id == journalId }
            if (jIdx >= 0) {
                shelfScroll.snapTo(jIdx.toFloat())
                lastHapticBookIndex = jIdx
                didInitialFocus = true
            }
            zoomingPageId = pageId
            awaitingCanvasZoomOutSettle = false
            settlingDragPageId = null
            settlingDragPageIds = emptyList()
            pendingAutoZoomJournalId = null
            pendingAutoZoomPageId = null
            canvasAlignedNotified = true
            isLiveCanvasPinchExiting = false
            bookOpenAnimActive = false
            bookOpenSpring.snapTo(1f)
            canvasZoomSpring.snapTo(1f)
            mode = SceneMode.CANVAS_HANDOFF
            val pIdx = pages.indexOfFirst { it.id == pageId }
            if (pIdx >= 0) {
                accordionFlipActive = false
                fanPageSpring.snapTo(pIdx.toFloat())
                gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(pIdx))
                lastHapticPageIndex = pIdx
                recordRememberedPageIndexLocked(journalId, pIdx, pageChangesToNotify)
                pendingReturnPageId = null
            } else {
                pendingReturnPageId = pageId
            }
            emitHudIfChanged(force = false)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
    }

    /**
     * Synchronizes `fanPageSpring` (and `zoomingPageId` if in Canvas) to [pageId] when flipping pages
     * inside `CanvasScreen`, so exiting back to Fan mode always zooms out of the active page.
     */
    fun syncFanPageToPageId(pageId: String?) {
        if (pageId == null) return
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            zoomingPageId = pageId
            val pIdx = pages.indexOfFirst { it.id == pageId }
            if (pIdx >= 0) {
                accordionFlipActive = false
                fanPageSpring.snapTo(pIdx.toFloat())
                gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(pIdx))
                lastHapticPageIndex = pIdx
                recordRememberedPageIndexLocked(activeJournalId, pIdx, pageChangesToNotify)
                pendingReturnPageId = null
            } else {
                pendingReturnPageId = pageId
            }
            emitHudIfChanged(force = false)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
    }

    /**
     * Returns true when the controller is already synchronized to [journalId]'s Pages view
     * (e.g. after [returnFromCanvas] prepared a smooth `1f -> 0f` zoom-out), so `MainActivity`
     * must skip calling `openJournal` and avoid interrupting `canvasZoomSpring`.
     */
    fun shouldSkipOpenJournalForPages(journalId: String): Boolean = synchronized(lock) {
        mode != SceneMode.SHELF && activeJournalId == journalId
    }

    /**
     * Called when user exits 2D Canvas back to Pages (via `×` or 2-finger pinch-exit):
     * updates [activeJournalId], aligns [fanPageSpring] to [pageId], snaps camera at exact aligned zoom=1,
     * and springs smoothly back out to Grid or Fan Spread!
     */
    fun returnFromCanvas(pageId: String?) {
        returnFromCanvas(activeJournalId, pageId)
    }

    fun returnFromCanvas(journalId: String?, pageId: String?) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            if (journalId != null) {
                activeJournalId = journalId
                val jIdx = journals.indexOfFirst { it.id == journalId }
                if (jIdx >= 0) {
                    shelfScroll.snapTo(jIdx.toFloat())
                }
            }
            if (pageId != null) {
                zoomingPageId = pageId
                val pIdx = pages.indexOfFirst { it.id == pageId }
                if (pIdx >= 0) {
                    accordionFlipActive = false
                    fanPageSpring.snapTo(pIdx.toFloat())
                    gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(pIdx))
                    lastHapticPageIndex = pIdx
                    recordRememberedPageIndexLocked(journalId ?: activeJournalId, pIdx, pageChangesToNotify)
                    pendingReturnPageId = null
                } else {
                    pendingReturnPageId = pageId
                }
            }
            canvasAlignedNotified = false
            pendingAutoZoomJournalId = null
            pendingAutoZoomPageId = null
            isLiveCanvasPinchExiting = false
            awaitingCanvasZoomOutSettle = true
            mode = if (gridFanSpring.target >= 0.5f) SceneMode.GRID else SceneMode.FAN_SPREAD
            bookOpenAnimActive = false
            bookOpenSpring.snapTo(1f)
            canvasZoomSpring.snapTo(1f)
            canvasZoomSpring.target = 0f
            emitHudIfChanged(force = true)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    /**
     * Wakes the 3D scene the instant the user starts pinching below `1.0x` inside the 2D Canvas,
     * aligning the target page and locking `canvasZoomSpring` under live 2D gesture control.
     */
    fun beginLiveCanvasPinchExit(journalId: String?, pageId: String?) {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            if (journalId != null) {
                activeJournalId = journalId
                val jIdx = journals.indexOfFirst { it.id == journalId }
                if (jIdx >= 0) {
                    shelfScroll.snapTo(jIdx.toFloat())
                }
            }
            if (pageId != null) {
                zoomingPageId = pageId
                val pIdx = pages.indexOfFirst { it.id == pageId }
                if (pIdx >= 0) {
                    accordionFlipActive = false
                    fanPageSpring.snapTo(pIdx.toFloat())
                    gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(pIdx))
                    lastHapticPageIndex = pIdx
                    recordRememberedPageIndexLocked(journalId ?: activeJournalId, pIdx, pageChangesToNotify)
                    pendingReturnPageId = null
                } else {
                    pendingReturnPageId = pageId
                }
            }
            isLiveCanvasPinchExiting = true
            awaitingCanvasZoomOutSettle = false
            canvasAlignedNotified = true
            mode = if (gridFanSpring.target >= 0.5f) SceneMode.GRID else SceneMode.FAN_SPREAD
            bookOpenAnimActive = false
            bookOpenSpring.snapTo(1f)
            canvasZoomSpring.snapTo(1f)
            emitHudIfChanged(force = false)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    /**
     * Continuously drives `canvasZoomSpring` in `[0f..1f]` in lockstep with the 2D Canvas pinch scale.
     */
    fun updateLiveCanvasPinchExit(canvasZoomProgress: Float) {
        val updated = synchronized(lock) {
            if (!isLiveCanvasPinchExiting) {
                false
            } else {
                canvasZoomSpring.snapTo(canvasZoomProgress.coerceIn(0f, 1f))
                emitHudIfChanged(force = false)
                true
            }
        }
        if (updated) {
            onRequestFrame()
        }
    }

    /**
     * Settles an active live 2D -> 3D Canvas pinch-exit handoff:
     * - When [committed] is true: keeps the CURRENT `canvasZoomSpring.value` (NO `snapTo(1f)` replay),
     *   injects the release velocity, and springs smoothly down to `0f` in the target 3D view.
     * - When [committed] is false: restores `CANVAS_HANDOFF` at `canvasZoomSpring = 1f` so the caller
     *   can re-pause 3D rendering with zero GPU overhead.
     */
    fun finishLiveCanvasPinchExit(committed: Boolean, releaseZoomVelocity: Float = 0f) {
        synchronized(lock) {
            isLiveCanvasPinchExiting = false
            if (committed) {
                canvasAlignedNotified = false
                awaitingCanvasZoomOutSettle = true
                mode = if (gridFanSpring.target >= 0.5f) SceneMode.GRID else SceneMode.FAN_SPREAD
                bookOpenAnimActive = false
                bookOpenSpring.snapTo(1f)
                val safeVel = if (releaseZoomVelocity.isFinite()) {
                    releaseZoomVelocity.coerceIn(-8f, 0f)
                } else {
                    0f
                }
                canvasZoomSpring.velocity = safeVel
                canvasZoomSpring.target = 0f
                emitHudIfChanged(force = true)
            } else {
                awaitingCanvasZoomOutSettle = false
                mode = SceneMode.CANVAS_HANDOFF
                canvasAlignedNotified = true
                bookOpenAnimActive = false
                bookOpenSpring.snapTo(1f)
                canvasZoomSpring.snapTo(1f)
                emitHudIfChanged(force = false)
            }
        }
        if (committed) {
            onRequestFrame()
        }
    }

    // endregion

    // region Continuous Physics Step & Camera Computation

    /**
     * Advances all semi-fixed 1/240s springs and returns both `keepAnimating` and an atomic [RenderSnapshot]
     * captured under the same lock so the GL thread renders a 100% tear-free, jitter-free frame.
     */
    fun stepPhysicsAndCaptureSnapshot(dtSec: Float): Pair<Boolean, RenderSnapshot> {
        var keepAnimating = false
        var notifyCanvasPair: Pair<String, String>? = null
        var didEnterCrossJournalShelf = false
        var didSettleCanvasZoomOut = false
        val snapshot: RenderSnapshot

        synchronized(lock) {
            if (!isDragging && !isPinching) {
                keepAnimating = shelfScroll.step(dtSec) or keepAnimating
                keepAnimating = stepBookOpenTransitionLocked(dtSec) or keepAnimating
                keepAnimating = gridFanSpring.step(dtSec) or keepAnimating
                if (accordionFlipActive) {
                    val clampedDt = dtSec.coerceIn(0f, 0.032f)
                    accordionFlipElapsed += clampedDt
                    val rawT = (accordionFlipElapsed / accordionFlipDuration.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
                    val easedT = if (accordionFlipInitSlope > 0.01f) {
                        Math3D.monotoneHermiteProgress(rawT, accordionFlipInitSlope)
                    } else {
                        Math3D.accordionFlipCurve(rawT)
                    }
                    val prevVal = fanPageSpring.value
                    val nextVal = Math3D.lerp(accordionFlipStart, accordionFlipTarget, easedT)
                    fanPageSpring.value = nextVal
                    fanPageSpring.target = accordionFlipTarget
                    fanPageSpring.velocity = if (clampedDt > 0.0005f) (nextVal - prevVal) / clampedDt else 0f
                    if (rawT >= 1f) {
                        accordionFlipActive = false
                        accordionFlipInitSlope = 0f
                        fanPageSpring.snapTo(accordionFlipTarget)
                    } else {
                        keepAnimating = true
                    }
                } else {
                    keepAnimating = fanPageSpring.step(dtSec) or keepAnimating
                }
                keepAnimating = gridScrollSpring.step(dtSec) or keepAnimating
                if (!isLiveCanvasPinchExiting) {
                    keepAnimating = canvasZoomSpring.step(dtSec) or keepAnimating
                }
                keepAnimating = touchCurlBiasY.step(dtSec) or keepAnimating
            } else {
                // While pinching/dragging, still smoothly run non-driven springs and VSYNC-aligned fan tracking
                if (!isPinching) {
                    keepAnimating = stepBookOpenTransitionLocked(dtSec) or keepAnimating
                    keepAnimating = gridFanSpring.step(dtSec) or keepAnimating
                    keepAnimating = canvasZoomSpring.step(dtSec) or keepAnimating
                    keepAnimating = touchCurlBiasY.step(dtSec) or keepAnimating
                    if (isDragging && isDraggingFan) {
                        val clampedDt = dtSec.coerceIn(0f, 0.032f)
                        val followAlpha = (1f - exp(-clampedDt * 42f)).coerceIn(0.25f, 1f)
                        val prevVal = fanPageSpring.value
                        val nextVal = Math3D.lerp(prevVal, fanDragTargetPage, followAlpha)
                        fanPageSpring.value = nextVal
                        fanPageSpring.target = fanDragTargetPage
                        fanPageSpring.velocity = if (clampedDt > 0.0005f) (nextVal - prevVal) / clampedDt else 0f
                        if (abs(fanDragTargetPage - nextVal) > 0.0004f) {
                            keepAnimating = true
                        }
                    }
                }
            }

            // 3D Grid drag-and-drop card lift spring, displaced card glide offsets, & edge auto-scroll
            keepAnimating = dragLiftSpring.step(dtSec) or keepAnimating
            if (mode == SceneMode.SHELF &&
                !isCrossJournalShelfDrag &&
                !isPinching &&
                !bookOpenAnimActive &&
                bookOpenSpring.target <= 0.001f &&
                bookOpenSpring.value <= 0.001f &&
                abs(bookOpenSpring.velocity) <= 0.001f &&
                activeJournalId != null
            ) {
                activeJournalId = null
            }
            if (mode != SceneMode.SHELF) settlingDragJournalId = null
            if (mode != SceneMode.GRID && mode != SceneMode.FAN_SPREAD) {
                settlingDragPageId = null
                settlingDragPageIds = emptyList()
            }
            if (draggingJournalId == null && draggingPageId == null &&
                (settlingDragJournalId != null || settlingDragPageId != null) &&
                dragLiftSpring.target == 0f &&
                dragLiftSpring.value < DRAG_SETTLE_CLEAR_THRESHOLD
            ) {
                settlingDragJournalId = null
                settlingDragPageId = null
                settlingDragPageIds = emptyList()
            }
            val velDecay = exp(-14f * dtSec)
            dragCardVelX *= velDecay
            dragCardVelY *= velDecay

            // Top-edge cross-journal hotzone dwell timer (only when >= 2 journals exist)
            if (draggingPageId != null && !isCrossJournalShelfDrag && inTopCrossJournalHotzone && isCrossJournalHotzoneEligibleLocked()) {
                val clampedDt = dtSec.coerceIn(0f, 0.032f)
                topHotzoneDwellSec += clampedDt
                keepAnimating = true
                if (topHotzoneDwellSec >= CROSS_JOURNAL_HOTZONE_DWELL_SEC) {
                    enterCrossJournalShelfDragLocked()
                    didEnterCrossJournalShelf = true
                }
            } else if (!inTopCrossJournalHotzone && topHotzoneDwellSec > 0f) {
                topHotzoneDwellSec = 0f
            }

            if (gridReorderOffsetX.isNotEmpty() || gridReorderOffsetY.isNotEmpty()) {
                val offsetDecay = exp(-17f * dtSec)
                val xIter = gridReorderOffsetX.entries.iterator()
                while (xIter.hasNext()) {
                    val e = xIter.next()
                    val v = e.value * offsetDecay
                    if (abs(v) < 0.0005f) xIter.remove() else e.setValue(v)
                }
                val yIter = gridReorderOffsetY.entries.iterator()
                while (yIter.hasNext()) {
                    val e = yIter.next()
                    val v = e.value * offsetDecay
                    if (abs(v) < 0.0005f) yIter.remove() else e.setValue(v)
                }
                if (gridReorderOffsetX.isNotEmpty() || gridReorderOffsetY.isNotEmpty()) {
                    keepAnimating = true
                }
            }

            if (shelfReorderOffsetX.isNotEmpty()) {
                val offsetDecay = exp(-17f * dtSec)
                val sIter = shelfReorderOffsetX.entries.iterator()
                while (sIter.hasNext()) {
                    val e = sIter.next()
                    val v = e.value * offsetDecay
                    if (abs(v) < 0.0005f) sIter.remove() else e.setValue(v)
                }
                if (shelfReorderOffsetX.isNotEmpty()) {
                    keepAnimating = true
                }
            }

            if (draggingPageId != null && !isCrossJournalShelfDrag && abs(dragEdgeScrollDir) > 0.01f) {
                val maxScroll = computeMaxGridScroll()
                val nextScroll = (gridScrollSpring.value + dragEdgeScrollDir * 3.8f * dtSec).coerceIn(0f, maxScroll)
                if (abs(nextScroll - gridScrollSpring.value) > 0.0001f) {
                    gridScrollSpring.snapTo(nextScroll)
                    evaluateHoveredReorderSlotLocked()
                    keepAnimating = true
                }
            }

            if (draggingPageId != null && isCrossJournalShelfDrag && abs(dragEdgeScrollDir) > 0.01f && journals.size >= 2) {
                val maxIdx = (journals.size - 1).toFloat()
                val nextScroll = (shelfScroll.value + dragEdgeScrollDir * 2.4f * dtSec).coerceIn(0f, maxIdx)
                if (abs(nextScroll - shelfScroll.value) > 0.0001f) {
                    shelfScroll.snapTo(nextScroll)
                    evaluateCrossJournalShelfHoverLocked(lastDragScreenX, lastDragScreenY)
                    keepAnimating = true
                }
            }

            if (draggingJournalId != null && abs(dragEdgeScrollDir) > 0.01f && journals.size >= 2) {
                val maxIdx = (journals.size - 1).toFloat()
                val nextScroll = (shelfScroll.value + dragEdgeScrollDir * 2.4f * dtSec).coerceIn(0f, maxIdx)
                if (abs(nextScroll - shelfScroll.value) > 0.0001f) {
                    shelfScroll.snapTo(nextScroll)
                    evaluateHoveredShelfReorderSlotLocked()
                    keepAnimating = true
                }
            }

            // Haptic feedback on integer page / book detent crossing
            val bookIdx = shelfScroll.value.roundToInt().coerceIn(0, (journals.size - 1).coerceAtLeast(0))
            if (mode == SceneMode.SHELF && bookIdx != lastHapticBookIndex && journals.isNotEmpty()) {
                lastHapticBookIndex = bookIdx
                onHapticTick()
            }
            val pageIdx = fanPageSpring.value.roundToInt().coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            if (mode == SceneMode.FAN_SPREAD && pageIdx != lastHapticPageIndex && pages.isNotEmpty()) {
                lastHapticPageIndex = pageIdx
                onHapticTick()
            }

            // Auto-chain book-open into 3D page zoom for global search direct handoff
            val autoZoomJId = pendingAutoZoomJournalId
            val autoZoomPId = pendingAutoZoomPageId
            if (autoZoomJId != null &&
                autoZoomPId != null &&
                !isPinching &&
                activeJournalId == autoZoomJId &&
                bookOpenSpring.value >= 0.88f
            ) {
                if (pages.isNotEmpty() && pages.first().journalId == autoZoomJId) {
                    val zoomIdx = pages.indexOfFirst { it.id == autoZoomPId }
                    if (zoomIdx >= 0) {
                        startAutoZoomIntoPageLocked(autoZoomJId, autoZoomPId, zoomIdx)
                        keepAnimating = true
                    } else {
                        pendingAutoZoomJournalId = null
                        pendingAutoZoomPageId = null
                    }
                } else if (pages.isEmpty() && !bookOpenAnimActive && (journalPageCounts[autoZoomJId] ?: -1) == 0) {
                    pendingAutoZoomJournalId = null
                    pendingAutoZoomPageId = null
                }
            }

            // Check 1:1 pixel alignment convergence for 3D -> 2D Canvas handoff (crisp, zero frozen tail)
            if (mode == SceneMode.CANVAS_HANDOFF && !canvasAlignedNotified && !isPinching && !isLiveCanvasPinchExiting) {
                val remaining = abs(1f - canvasZoomSpring.value)
                val speed = abs(canvasZoomSpring.velocity)
                if (remaining < 0.012f && speed < 0.25f) {
                    canvasZoomSpring.snapTo(1f)
                    canvasAlignedNotified = true
                    val jId = activeJournalId ?: focusedJournal()?.id
                    val pId = zoomingPageId ?: pages.getOrNull(pageIdx)?.id
                    if (jId != null && pId != null) {
                        notifyCanvasPair = jId to pId
                    }
                }
            }

            // Check convergence of 2D -> 3D Canvas zoom-out so deferred blank quick-note drafts can be
            // silently cleaned up only AFTER the zoom-out spring settles to 0f.
            if (awaitingCanvasZoomOutSettle &&
                mode != SceneMode.CANVAS_HANDOFF &&
                !isPinching &&
                !isLiveCanvasPinchExiting &&
                canvasZoomSpring.target <= 0.001f
            ) {
                if (canvasZoomSpring.value <= 0.005f && abs(canvasZoomSpring.velocity) < 0.08f) {
                    canvasZoomSpring.snapTo(0f)
                    zoomingPageId = null
                    pendingReturnPageId = null
                    awaitingCanvasZoomOutSettle = false
                    didSettleCanvasZoomOut = true
                }
            }

            recomputeCameraMatrices()
            emitHudIfChanged(force = false)

            snapshot = RenderSnapshot(
                mode = mode,
                openP = bookOpenSpring.value.coerceIn(0f, 1f),
                gridFan = gridFanSpring.value.coerceIn(0f, 1f),
                fanPage = fanPageSpring.value,
                canvasZoom = canvasZoomSpring.value.coerceIn(0f, 1f),
                dragLift = dragLiftSpring.value.coerceIn(0f, 1f),
                shelfScroll = shelfScroll.value,
                gridScroll = gridScrollSpring.value,
                activeJournalId = activeJournalId,
                zoomingPageId = zoomingPageId,
                draggingPageId = draggingPageId,
                dragCardWorldX = dragCardWorldX,
                dragCardWorldY = dragCardWorldY,
                dragCardVelX = dragCardVelX,
                dragCardVelY = dragCardVelY,
                isDraggingFan = isDragging && isDraggingFan,
                isFastFlippingFan = accordionFlipActive && abs(fanPageSpring.velocity) > 2.2f,
                draggingJournalId = draggingJournalId,
                settlingDragPageId = settlingDragPageId,
                settlingDragJournalId = settlingDragJournalId,
                pages = pages,
                journals = journals,
                isMultiSelectMode = isMultiSelectMode,
                selectedPageIds = selectedPageIds,
                draggingPageIds = draggingPageIds,
                settlingDragPageIds = settlingDragPageIds,
                isCrossJournalShelfDrag = isCrossJournalShelfDrag,
                crossJournalHoveredJournalId = crossJournalHoveredJournalId,
                dragStackPages = dragStackPages,
                gridReorderOffsetX = if (gridReorderOffsetX.isEmpty()) emptyMap() else HashMap(gridReorderOffsetX),
                gridReorderOffsetY = if (gridReorderOffsetY.isEmpty()) emptyMap() else HashMap(gridReorderOffsetY)
            )
        }

        if (didEnterCrossJournalShelf) {
            onReturnedToShelf()
        }
        if (didSettleCanvasZoomOut) {
            onCanvasZoomOutSettled()
        }
        notifyCanvasPair?.let { (jId, pId) ->
            onCanvasAligned(jId, pId)
        }

        val active = keepAnimating || isDragging || isPinching || isDraggingReorderItem
        return active to snapshot
    }

    /**
     * Advances all semi-fixed 1/240s springs and updates camera matrices.
     * Returns true if animation is still active and another frame is needed.
     */
    fun stepPhysics(dtSec: Float): Boolean = stepPhysicsAndCaptureSnapshot(dtSec).first

    private fun stepBookOpenTransitionLocked(dtSec: Float): Boolean {
        if (!bookOpenAnimActive) {
            return bookOpenSpring.step(dtSec)
        }
        val clampedDt = dtSec.coerceIn(0f, 0.032f)
        bookOpenAnimElapsed += clampedDt
        val rawT = (bookOpenAnimElapsed / bookOpenAnimDuration.coerceAtLeast(0.08f)).coerceIn(0f, 1f)
        val easedT = Math3D.bookOpenCurve(rawT)
        val prevVal = bookOpenSpring.value
        val nextVal = Math3D.lerp(bookOpenAnimStart, bookOpenAnimTarget, easedT)
        bookOpenSpring.value = nextVal
        bookOpenSpring.target = bookOpenAnimTarget
        bookOpenSpring.velocity = if (clampedDt > 0.0005f) (nextVal - prevVal) / clampedDt else 0f
        if (rawT >= 1f) {
            bookOpenAnimActive = false
            bookOpenSpring.snapTo(bookOpenAnimTarget)
            return false
        }
        return true
    }

    fun getGridReorderOffset(pageId: String): Pair<Float, Float> {
        synchronized(lock) {
            debugGridReorderOffsetLockCount++
            return (gridReorderOffsetX[pageId] ?: 0f) to (gridReorderOffsetY[pageId] ?: 0f)
        }
    }

    fun getShelfReorderOffsetX(journalId: String): Float {
        synchronized(lock) {
            return shelfReorderOffsetX[journalId] ?: 0f
        }
    }

    private fun recomputeCameraMatrices() {
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(projMatrix, 0, fovYDeg, aspect, 0.2f, 50f)

        // Keep perspective camera steady at baseCameraZ so zoomed pages morph 1:1 edge-to-edge
        // to the exact full-screen viewport rect (zero over-zoom overshoot or snap-back into CanvasScreen!)
        Matrix.setLookAtM(
            viewMatrix, 0,
            0f, 0f, baseCameraZ,
            0f, 0f, 0f,
            0f, 1f, 0f
        )
        Matrix.multiplyMM(viewProjMatrix, 0, projMatrix, 0, viewMatrix, 0)
        Matrix.invertM(invViewProjMatrix, 0, viewProjMatrix, 0)
    }

    /** Exact visible world width & height on plane `zPlane` matching 100% of the device screen corners. */
    fun visibleWorldSizeAtZ(zPlane: Float): Pair<Float, Float> {
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        val dist = (baseCameraZ - zPlane).coerceAtLeast(0.5f)
        val visH = Math3D.exactVisibleHeightAtDistance(dist, fovYDeg)
        return (visH * aspect) to visH
    }

    // endregion

    // region Unified 3D World Spatial Metrics (Shared by Renderer + Raycaster)

    data class ShelfBookSlot(
        val index: Int,
        val centerX: Float,
        val bottomY: Float,
        val z: Float,
        val width: Float,
        val height: Float,
        val depth: Float,
        val scale: Float,
        val focusAmount: Float,
        val pitchXDeg: Float,
        val yawYDeg: Float
    )

    data class GridCardSlot(
        val index: Int,
        val cx: Float,
        val cy: Float,
        val cz: Float,
        val w: Float,
        val h: Float
    )

    data class FanSpreadMetrics(
        val spreadW: Float,
        val spreadH: Float,
        val leafW: Float,
        val centerY: Float
    )

    /**
     * Exact world-space pose of one rigid cardstock half-panel (Left or Right half of a spread)
     * in the true iOS Paper Moving-Spine Concertina / Z-Fold Accordion:
     * - Left panel (`isRightPanel = false`, `leftThickCard`, x in [-1, 0]): hinged at `(hingeX, hingeZ)`,
     *   elevated by `elevationDeg` toward +Z (`rotYDeg = +elevationDeg`), extending to `(tipX, tipZ)`.
     * - Right panel (`isRightPanel = true`, `rightThickCard`, x in [0, +1]): hinged at `(hingeX, hingeZ)`,
     *   elevated by `elevationDeg` toward +Z (`rotYDeg = -elevationDeg`), extending to `(tipX, tipZ)`.
     */
    data class AccordionPanelPose(
        val spreadIndex: Int,
        val isRightPanel: Boolean,
        val elevationDeg: Float,
        val rotYDeg: Float,
        val outwardYawDeg: Float,
        val hingeX: Float,
        val hingeZ: Float,
        val tipX: Float,
        val tipZ: Float,
        val centerX: Float,
        val centerZ: Float,
        val scale: Float,
        val stackDepth: Float,
        val wingSide: Int,
        val isTurningPanel: Boolean,
        val visible: Boolean,
        val drawSideRim: Boolean
    )

    /**
     * Exact world-space pose of spread `spreadIndex` (`0 .. N-1`), owning its own moving valley crease
     * `(spineX, spineZ)` and its rigid `leftPanel` + `rightPanel` half-pages.
     */
    data class AccordionSpreadPose(
        val spreadIndex: Int,
        val spineX: Float,
        val spineZ: Float,
        val stackDepth: Float,
        val wingSide: Int,
        val leftPanel: AccordionPanelPose,
        val rightPanel: AccordionPanelPose
    )

    data class SteppedFanLayout(
        val leafW: Float,
        val leafH: Float,
        val centerY: Float,
        val deskZ: Float,
        val fanCenterX: Float,
        val activeInteriorAngleDeg: Float,
        val baseIdx: Int,
        val nextIdx: Int,
        val frac: Float,
        val mountainRidgeX: Float,
        val mountainRidgeZ: Float,
        val spreads: List<AccordionSpreadPose>,
        val activeSpreadMinX: Float,
        val activeSpreadMaxX: Float,
        val bookMinX: Float,
        val bookMaxX: Float,
        val windowStartIdx: Int = 0
    ) {
        val windowEndIdx: Int
            get() = if (spreads.isEmpty()) -1 else windowStartIdx + spreads.size - 1

        fun spreadAt(spreadIndex: Int): AccordionSpreadPose? {
            val localIdx = spreadIndex - windowStartIdx
            return if (localIdx in spreads.indices) spreads[localIdx] else null
        }
    }

    fun visibleWorldSizeAtZ0(): Pair<Float, Float> {
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        val visH = Math3D.exactVisibleHeightAtDistance(baseCameraZ, fovYDeg)
        return (visH * aspect) to visH
    }

    fun computeShelfMetrics(): Triple<Float, Float, Float> {
        val (visW, visH) = visibleWorldSizeAtZ0()
        val isWide = visW >= visH * 0.92f
        val safeH = visH * (1f - shelfSafeTopRatio - shelfSafeBottomRatio).coerceIn(0.45f, 0.85f)
        val bookW = if (isWide) (visW * 0.22f).coerceIn(1.10f, 1.85f) else (visW * 0.50f).coerceIn(1.25f, 1.85f)
        val maxBookH = if (isWide) safeH * 0.86f else safeH * 0.78f
        val bookH = (bookW / 0.72f).coerceAtMost(maxBookH)
        val finalW = bookH * 0.72f
        val spacing = finalW * 1.19f
        return Triple(finalW, bookH, spacing)
    }

    fun computeShelfSlot(index: Int): ShelfBookSlot {
        debugShelfSlotComputeCount++
        val (_, visH) = visibleWorldSizeAtZ0()
        val (bookW, bookH, spacing) = computeShelfMetrics()
        val offset = index - shelfScroll.value
        val focusAmount = (1f - abs(offset)).coerceIn(0f, 1f)
        val focusEase = Math3D.smoothStep(0f, 1f, focusAmount)
        val scale = Math3D.lerp(0.88f, 1.12f, focusEase)

        val journalId = journals.getOrNull(index)?.id
        val pageCount = if (journalId != null) (journalPageCounts[journalId] ?: 12) else 12
        // Lush realistic hardbound thickness scaled by page count (matches angled 3D book thick cream paper block)
        val dynamicDepth = 0.25f + (pageCount.coerceIn(2, 32) / 32f) * 0.16f

        // Authentic iOS Paper shelf stance: unfocused books recline back onto the studio desk surface
        // (bottom edge resting along a shared desk baseline), while the focused book smoothly hinges up
        // to stand upright (pitchXDeg: -32° -> 0°) and lifts forward toward the camera!
        val z = Math3D.lerp(SHELF_UNFOCUSED_Z, SHELF_FOCUSED_Z, focusEase)
        val pitchXDeg = Math3D.lerp(SHELF_UNFOCUSED_PITCH_X_DEG, SHELF_FOCUSED_PITCH_X_DEG, focusEase)
        val yawYDeg = (-offset.coerceIn(-2.2f, 2.2f) * 6.5f) * (1f - focusEase)

        // Anchor unfocused reclined books' bottom edge on the shared desk baseline while focused book
        // rises upright and lifts subtly off the desk (+0.04f) with deeper studio drop shadow.
        val topSafeY = visH * (0.5f - shelfSafeTopRatio)
        val bottomSafeY = visH * (-0.5f + shelfSafeBottomRatio)
        val safeCenterY = (topSafeY + bottomSafeY) * 0.5f
        val deskBaseY = safeCenterY - (bookH * 1.12f) * 0.5f
        val pitchCos = kotlin.math.cos(Math.toRadians(pitchXDeg.toDouble())).toFloat()
        val bottomY = deskBaseY - (bookH * scale) * 0.5f * (1f - pitchCos) + focusEase * 0.04f

        return ShelfBookSlot(
            index = index,
            centerX = offset * spacing,
            bottomY = bottomY,
            z = z,
            width = bookW,
            height = bookH,
            depth = dynamicDepth,
            scale = scale,
            focusAmount = focusEase,
            pitchXDeg = pitchXDeg,
            yawYDeg = yawYDeg
        )
    }

    fun computeGridColumns(): Int {
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        return when {
            aspect >= 1.25f -> 4
            aspect >= 0.85f -> 3
            else -> 2
        }
    }

    fun computeGridCardSlot(index: Int): GridCardSlot {
        debugGridCardSlotComputeCount++
        val (visW, visH) = visibleWorldSizeAtZ0()
        val cols = computeGridColumns()
        val marginX = visW * 0.045f
        val gap = visW * 0.028f
        val cardW = (visW - marginX * 2f - gap * (cols - 1)) / cols
        val cardH = cardW / 1.33f
        val col = index % cols
        val row = index / cols

        val startX = -visW * 0.5f + marginX + cardW * 0.5f
        val topSafeY = visH * (0.5f - (pagesSafeTopRatio + 0.025f))
        val topStartY = topSafeY - cardH * 0.5f
        val cx = startX + col * (cardW + gap)
        val cy = topStartY - row * (cardH + gap) + gridScrollSpring.value
        return GridCardSlot(index = index, cx = cx, cy = cy, cz = 0f, w = cardW, h = cardH)
    }

    /**
     * Analytically computes the inclusive grid row range `[firstVisibleRow, lastVisibleRow]` whose
     * card center Y satisfies `abs(cy) <= visH * cullHalfHeightMultiplier`, avoiding O(N) full-grid
     * slot iteration prior to frustum culling.
     */
    internal fun computeVisibleGridRowRange(
        pageCount: Int = this.pages.size,
        gridScroll: Float = gridScrollSpring.value,
        cullHalfHeightMultiplier: Float = 0.85f
    ): IntRange {
        if (pageCount <= 0) return IntRange.EMPTY
        val (visW, visH) = visibleWorldSizeAtZ0()
        val cols = computeGridColumns()
        val marginX = visW * 0.045f
        val gap = visW * 0.028f
        val cardW = (visW - marginX * 2f - gap * (cols - 1)) / cols
        val cardH = cardW / 1.33f
        val rowStride = (cardH + gap).coerceAtLeast(1e-4f)
        val topSafeY = visH * (0.5f - (pagesSafeTopRatio + 0.025f))
        val topStartY = topSafeY - cardH * 0.5f
        val halfBandY = visH * cullHalfHeightMultiplier
        val maxRow = (pageCount - 1) / cols

        val rawFirstRow = floor((topStartY + gridScroll - halfBandY) / rowStride).toInt()
        val rawLastRow = ceil((topStartY + gridScroll + halfBandY) / rowStride).toInt()
        if (rawLastRow < 0 || rawFirstRow > maxRow) return IntRange.EMPTY
        return rawFirstRow.coerceIn(0, maxRow)..rawLastRow.coerceIn(0, maxRow)
    }

    internal fun computeVisibleGridIndexRange(
        pageCount: Int = this.pages.size,
        gridScroll: Float = gridScrollSpring.value,
        cullHalfHeightMultiplier: Float = 0.85f
    ): IntRange {
        val rowRange = computeVisibleGridRowRange(pageCount, gridScroll, cullHalfHeightMultiplier)
        if (rowRange.isEmpty()) return IntRange.EMPTY
        val cols = computeGridColumns()
        val firstIdx = (rowRange.first * cols).coerceIn(0, pageCount - 1)
        val lastIdx = ((rowRange.last + 1) * cols - 1).coerceIn(firstIdx, pageCount - 1)
        return firstIdx..lastIdx
    }

    private fun computeShelfSpacingScalar(): Float {
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        val visH = Math3D.exactVisibleHeightAtDistance(baseCameraZ, fovYDeg)
        val visW = visH * aspect
        val isWide = visW >= visH * 0.92f
        val safeH = visH * (1f - shelfSafeTopRatio - shelfSafeBottomRatio).coerceIn(0.45f, 0.85f)
        val bookW = if (isWide) (visW * 0.22f).coerceIn(1.10f, 1.85f) else (visW * 0.50f).coerceIn(1.25f, 1.85f)
        val maxBookH = if (isWide) safeH * 0.86f else safeH * 0.78f
        val bookH = (bookW / 0.72f).coerceAtMost(maxBookH)
        val finalW = bookH * 0.72f
        return finalW * 1.19f
    }

    /**
     * Analytically computes the closest 3D Shelf slot index in O(1) time with zero allocations,
     * matching the exact distance and strict-`<` tie-breaking of a full linear scan over `computeShelfSlot`.
     */
    internal fun findClosestShelfSlotIndexAnalytic(
        worldX: Float,
        journalCount: Int = this.journals.size,
        shelfScrollValue: Float = shelfScroll.value,
        spacing: Float = computeShelfSpacingScalar(),
        fallbackIndex: Int = dragTargetIndex
    ): Int {
        if (journalCount <= 0) return -1
        val lastIdx = journalCount - 1
        if (!worldX.isFinite() || !shelfScrollValue.isFinite() || spacing <= 1e-6f) {
            return fallbackIndex.coerceIn(0, lastIdx)
        }
        val rawIdx = worldX / spacing + shelfScrollValue
        val i0 = floor(rawIdx).toInt().coerceIn(0, lastIdx)
        val i1 = (i0 + 1).coerceAtMost(lastIdx)
        val d0 = abs(worldX - (i0 - shelfScrollValue) * spacing)
        val d1 = abs(worldX - (i1 - shelfScrollValue) * spacing)
        return if (d1 < d0) i1 else i0
    }

    /**
     * Analytically computes the closest 3D Grid card slot index in O(1) time with zero allocations,
     * including partial last-row boundary comparison and strict-`<` tie-breaking to match a full
     * linear scan over `computeGridCardSlot`.
     */
    internal fun findClosestGridSlotIndexAnalytic(
        worldX: Float,
        worldY: Float,
        pageCount: Int = this.pages.size,
        gridScroll: Float = gridScrollSpring.value,
        fallbackIndex: Int = dragTargetIndex
    ): Int {
        if (pageCount <= 0) return -1
        val lastIdx = pageCount - 1
        if (!worldX.isFinite() || !worldY.isFinite() || !gridScroll.isFinite()) {
            return fallbackIndex.coerceIn(0, lastIdx)
        }
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        val visH = Math3D.exactVisibleHeightAtDistance(baseCameraZ, fovYDeg)
        val visW = visH * aspect
        val cols = computeGridColumns()
        val marginX = visW * 0.045f
        val gap = visW * 0.028f
        val cardW = (visW - marginX * 2f - gap * (cols - 1)) / cols
        val cardH = cardW / 1.33f
        val startX = -visW * 0.5f + marginX + cardW * 0.5f
        val topSafeY = visH * (0.5f - (pagesSafeTopRatio + 0.025f))
        val topStartY = topSafeY - cardH * 0.5f
        val colStride = cardW + gap
        val rowStride = cardH + gap
        if (colStride <= 1e-6f || rowStride <= 1e-6f) {
            return fallbackIndex.coerceIn(0, lastIdx)
        }

        val maxRow = lastIdx / cols
        val lastRowCols = pageCount - maxRow * cols
        val rawCol = (worldX - startX) / colStride
        val rawRow = (topStartY + gridScroll - worldY) / rowStride

        // Best candidate on the last row (which may have fewer than `cols` cards)
        val lastRowMaxCol = lastRowCols - 1
        val lc0 = floor(rawCol).toInt().coerceIn(0, lastRowMaxCol)
        val lc1 = (lc0 + 1).coerceAtMost(lastRowMaxCol)
        val ldx0 = worldX - (startX + lc0 * colStride)
        val ldx1 = worldX - (startX + lc1 * colStride)
        val bestLastCol = if (ldx1 * ldx1 < ldx0 * ldx0) lc1 else lc0
        val bestLastDx = if (bestLastCol == lc1) ldx1 else ldx0
        val bestLastDy = worldY - (topStartY - maxRow * rowStride + gridScroll)
        val bestLastDistSq = bestLastDx * bestLastDx + bestLastDy * bestLastDy
        val bestLastIdx = maxRow * cols + bestLastCol

        if (maxRow == 0) {
            return bestLastIdx
        }

        // Best candidate across all full rows [0 .. maxRow - 1]
        val fullMaxCol = cols - 1
        val fc0 = floor(rawCol).toInt().coerceIn(0, fullMaxCol)
        val fc1 = (fc0 + 1).coerceAtMost(fullMaxCol)
        val fdx0 = worldX - (startX + fc0 * colStride)
        val fdx1 = worldX - (startX + fc1 * colStride)
        val bestFullCol = if (fdx1 * fdx1 < fdx0 * fdx0) fc1 else fc0
        val bestFullDx = if (bestFullCol == fc1) fdx1 else fdx0

        val fullMaxRow = maxRow - 1
        val fr0 = floor(rawRow).toInt().coerceIn(0, fullMaxRow)
        val fr1 = (fr0 + 1).coerceAtMost(fullMaxRow)
        val fdy0 = worldY - (topStartY - fr0 * rowStride + gridScroll)
        val fdy1 = worldY - (topStartY - fr1 * rowStride + gridScroll)
        val bestFullRow = if (fdy1 * fdy1 < fdy0 * fdy0) fr1 else fr0
        val bestFullDy = if (bestFullRow == fr1) fdy1 else fdy0

        val bestFullDistSq = bestFullDx * bestFullDx + bestFullDy * bestFullDy
        val bestFullIdx = bestFullRow * cols + bestFullCol

        // bestFullIdx < bestLastIdx always; strict `<` preserves original linear-scan tie-breaking
        return if (bestLastDistSq < bestFullDistSq) bestLastIdx else bestFullIdx
    }

    fun isLandscapeViewport(): Boolean = viewportW.toFloat() > viewportH.coerceAtLeast(1).toFloat() * 1.05f

    /**
     * Computes exact Accordion / Concertina Dual-Page Spread size & center strictly inside the unobstructed
     * safe area between top HUD and bottom dock — using strict 4:3 geometry aspect matching 4:3 L1 page
     * textures 1:1 for 0% stretch across portrait, landscape, and tablet!
     */
    fun computeFanSpreadMetrics(): FanSpreadMetrics {
        val (visW, visH) = visibleWorldSizeAtZ0()
        val isLandscape = isLandscapeViewport()
        val topSafeY = visH * (0.5f - pagesSafeTopRatio)
        val bottomSafeY = visH * (-0.5f + pagesSafeBottomRatio)
        val safeH = (topSafeY - bottomSafeY).coerceAtLeast(visH * 0.42f)
        val centerY = (topSafeY + bottomSafeY) * 0.5f

        val aspect = 4f / 3f
        // Reserve generous horizontal breathing room for the 6-layer stepped concertina wing stack while keeping
        // the Landscape spread commanding inside the safe band with headroom for the 90° turning leaf!
        val maxW = if (isLandscape) visW * 0.58f else visW * 0.65f
        val maxH = if (isLandscape) safeH * 0.92f else safeH * 0.78f
        val spreadW = min(maxW, maxH * aspect)
        val spreadH = spreadW / aspect
        return FanSpreadMetrics(
            spreadW = spreadW,
            spreadH = spreadH,
            leafW = spreadW * 0.5f,
            centerY = centerY
        )
    }

    /**
     * Horizontal advance per stepped wing layer in the 3D Stepped Concertina Fan.
     */
    fun computeFanWingStepX(leafW: Float): Float {
        val ratio = if (isLandscapeViewport()) {
            FAN_WING_STEP_LANDSCAPE_RATIO
        } else {
            FAN_WING_STEP_PORTRAIT_RATIO
        }
        return leafW * ratio
    }

    private fun computeWingScale(wingDepth: Float): Float {
        val d = wingDepth.coerceIn(0f, 7.2f)
        return (1f - d * FAN_WING_SCALE_DECAY).coerceAtLeast(0.85f)
    }

    /**
     * Elevation angle (degrees from outward X axis toward +Z) for an outer wing panel at `wingDepth >= 0`:
     * - At `wingDepth = 0`: `+FAN_ACTIVE_HALF_V_DEG` (shallow inward V-fold on active spread).
     * - Transitions smoothly to `-FAN_WING_MIN_OUTWARD_YAW_DEG` at `wingDepth = 1`, and gently to
     *   `-FAN_WING_MAX_OUTWARD_YAW_DEG` at `wingDepth = 6` so wings face mostly toward the camera.
     */
    private fun computeOuterPanelElevationDeg(wingDepth: Float): Float {
        if (wingDepth <= 0f) return FAN_ACTIVE_HALF_V_DEG
        if (wingDepth <= 1f) {
            return Math3D.lerp(
                FAN_ACTIVE_HALF_V_DEG,
                -FAN_WING_MIN_OUTWARD_YAW_DEG,
                Math3D.smoothStep(0f, 1f, wingDepth)
            )
        }
        val outerT = ((wingDepth - 1f) / 5.0f).coerceIn(0f, 1f)
        return Math3D.lerp(-FAN_WING_MIN_OUTWARD_YAW_DEG, -FAN_WING_MAX_OUTWARD_YAW_DEG, outerT)
    }

    /**
     * Exact analytical 1st-wing Z recession `dz0` so that at rest (`frac = 0`), the 2-bar rigid linkage
     * between `V[baseIdx] = (0, 0)` and `V[nextIdx] = (+dx0, -dz0)` places the mountain ridge `M`
     * at the exact resting outer edge `(leafW * cos(halfV), leafW * sin(halfV))`.
     */
    private fun computeFirstWingRecessZ(leafW: Float, dx0: Float): Float {
        val halfVRad = Math.toRadians(FAN_ACTIVE_HALF_V_DEG.toDouble())
        val m0x = leafW * kotlin.math.cos(halfVRad)
        val m0z = leafW * kotlin.math.sin(halfVRad)
        val remX = (m0x - dx0).coerceIn(-leafW * 0.99, leafW * 0.99)
        val spanZ = kotlin.math.sqrt((leafW * leafW - remX * remX).coerceAtLeast(0.0))
        return (spanZ - m0z).toFloat().coerceAtLeast(leafW * 0.12f)
    }

    /**
     * Smooth, odd-symmetric horizontal & even-symmetric depth trajectory of spread `i`'s valley crease
     * `V[i] = (spineX - fanCenterX, spineZ)` as a function of signed distance `d = i - fanPos`:
     * - For `|d| <= 1`: glides smoothly from `(0, 0)` through the mid-turn separated spine position
     *   `(±spineMidX, -spineMidZ)` to the 1st wing position `(±dx0, -dz0)`.
     * - For `|d| > 1`: steps smoothly outward in X and back in -Z with C0/C1 continuity at `|d| = 1`.
     */
    private fun computeSpreadSpineOffset(d: Float, leafW: Float, dx0: Float, dz0: Float): Pair<Float, Float> {
        val sgn = if (d >= 0f) 1f else -1f
        val a = abs(d)
        if (a <= 1f) {
            // Strictly monotonic ease-out in X (derivative 1 + k*(1 - 2a) > 0 for all a in [0, 1]):
            // separates V[baseIdx] & V[nextIdx] cleanly at midpoint without EVER overshooting dx0
            // or colliding with already-turned wing layers!
            val gx = a + FAN_SPINE_MID_EASE_K * a * (1f - a)
            val s = Math3D.smoothStep(0f, 1f, a)
            val arc = kotlin.math.sin(a * PI.toFloat()).coerceIn(0f, 1f)
            val midRecessZ = leafW * FAN_SPINE_MID_RECESS_Z_RATIO
            val ox = sgn * (dx0 * gx)
            val oz = -(dz0 * s + midRecessZ * arc)
            return ox to oz
        }
        val extra = (a - 1f).coerceAtMost(6.5f)
        val outerStepX = dx0 * FAN_OUTER_WING_STEP_X_MULT
        val outerStepZ = leafW * FAN_WING_STEP_Z_RATIO
        val ox = sgn * (dx0 + outerStepX * (extra - FAN_WING_QUAD_TAPER * extra * extra))
        val oz = -(dz0 + outerStepZ * extra)
        return ox to oz
    }

    /**
     * Exact 2-bar rigid linkage solver in the X-Z plane: finds the unique mountain ridge `M = (mx, mz)`
     * in the `+Z` half-plane at exact rigid distance `leafW` from both `V_left = (vLx, vLz)` and
     * `V_right = (vRx, vRz)`.
     */
    private fun solveMountainRidge(
        vLx: Float,
        vLz: Float,
        vRx: Float,
        vRz: Float,
        leafW: Float
    ): Pair<Float, Float> {
        val dx = (vRx - vLx).toDouble()
        val dz = (vRz - vLz).toDouble()
        val dist = kotlin.math.hypot(dx, dz)
        if (dist < 1e-5) {
            return vLx to (vLz + leafW)
        }
        val midX = 0.5 * (vLx + vRx)
        val midZ = 0.5 * (vLz + vRz)
        val w = leafW.toDouble()
        val h = kotlin.math.sqrt((w * w - 0.25 * dist * dist).coerceAtLeast(0.0))
        // Rotate chord (dx, dz) by +90° toward +Z camera: (-dz, +dx) / dist
        val nx = -dz / dist
        val nz = dx / dist
        return (midX + nx * h).toFloat() to (midZ + nz * h).toFloat()
    }

    private fun buildPanelFromAngle(
        spreadIndex: Int,
        isRightPanel: Boolean,
        hingeX: Float,
        hingeZ: Float,
        elevationDeg: Float,
        scale: Float,
        leafW: Float,
        stackDepth: Float,
        wingSide: Int,
        isTurningPanel: Boolean,
        visible: Boolean,
        drawSideRim: Boolean
    ): AccordionPanelPose {
        val scaledW = leafW * scale
        val rad = Math.toRadians(elevationDeg.toDouble())
        val dirX = if (isRightPanel) 1f else -1f
        val dx = dirX * (scaledW * kotlin.math.cos(rad)).toFloat()
        val dz = (scaledW * kotlin.math.sin(rad)).toFloat()
        val rotYDeg = if (isRightPanel) -elevationDeg else elevationDeg
        return AccordionPanelPose(
            spreadIndex = spreadIndex,
            isRightPanel = isRightPanel,
            elevationDeg = elevationDeg,
            rotYDeg = rotYDeg,
            outwardYawDeg = (-elevationDeg).coerceAtLeast(0f),
            hingeX = hingeX,
            hingeZ = hingeZ,
            tipX = hingeX + dx,
            tipZ = hingeZ + dz,
            centerX = hingeX + dx * 0.5f,
            centerZ = hingeZ + dz * 0.5f,
            scale = scale,
            stackDepth = stackDepth,
            wingSide = wingSide,
            isTurningPanel = isTurningPanel,
            visible = visible,
            drawSideRim = drawSideRim
        )
    }

    private fun buildPanelToTarget(
        spreadIndex: Int,
        isRightPanel: Boolean,
        hingeX: Float,
        hingeZ: Float,
        tipX: Float,
        tipZ: Float,
        stackDepth: Float,
        wingSide: Int,
        isTurningPanel: Boolean,
        visible: Boolean,
        drawSideRim: Boolean
    ): AccordionPanelPose {
        val dx = tipX - hingeX
        val dz = tipZ - hingeZ
        val signedDx = if (isRightPanel) dx else -dx
        val elevationDeg = Math.toDegrees(kotlin.math.atan2(dz.toDouble(), signedDx.toDouble())).toFloat()
        val rotYDeg = if (isRightPanel) -elevationDeg else elevationDeg
        return AccordionPanelPose(
            spreadIndex = spreadIndex,
            isRightPanel = isRightPanel,
            elevationDeg = elevationDeg,
            rotYDeg = rotYDeg,
            outwardYawDeg = (-elevationDeg).coerceAtLeast(0f),
            hingeX = hingeX,
            hingeZ = hingeZ,
            tipX = tipX,
            tipZ = tipZ,
            centerX = (hingeX + tipX) * 0.5f,
            centerZ = (hingeZ + tipZ) * 0.5f,
            scale = 1f,
            stackDepth = stackDepth,
            wingSide = wingSide,
            isTurningPanel = isTurningPanel,
            visible = visible,
            drawSideRim = drawSideRim
        )
    }

    /**
     * Computes the exact, mathematically continuous iOS Paper Moving-Spine Accordion / Concertina layout
     * for all `N` spreads at continuous `fanPos` in `[0, N - 1]`.
     *
     * Key kinematics verified against 30fps original iOS Paper video:
     * - Each spread `i` owns its own moving valley crease `V[i] = (spineX, spineZ)`.
     * - During a turn (`baseIdx -> nextIdx`, `frac: 0 -> 1`), `V[baseIdx]` translates left & back while
     *   `V[nextIdx]` translates left & forward, and `RightPanel[baseIdx]` + `LeftPanel[nextIdx]` form
     *   an exact 2-bar rigid linkage meeting watertight at the shared protruding mountain ridge `M`.
     * - At `frac = 0.50`, `V[baseIdx]` and `V[nextIdx]` sit symmetrically on either side of `fanCenterX`
     *   while `M` protrudes dead-center toward the camera, showing both faces of the turning fold simultaneously.
     */
    /**
     * Maps continuous book-open progress `openP in [0, 1]` to the direct accordion unfold factor `[0, 1]`
     * starting right after Stage 1's 86° edge-on stand-up (`openP = BOOK_OPEN_UNFOLD_START`) and reaching
     * exact steady-state `1f` at `openP = 1f` with zero end-of-transition stall or branch switch pop.
     */
    fun computeBookOpenUnfoldProgress(openP: Float): Float {
        val raw = ((openP - BOOK_OPEN_UNFOLD_START) / (1f - BOOK_OPEN_UNFOLD_START)).coerceIn(0f, 1f)
        return Math3D.easeOutCubic(raw)
    }

    fun computeSteppedFanLayout(
        fanPos: Float = fanPageSpring.value,
        unfoldProgress: Float = 1f,
        pageCount: Int = this.pages.size
    ): SteppedFanLayout = computeSteppedFanLayoutInternal(
        fanPos = fanPos,
        unfoldProgress = unfoldProgress,
        pageCount = pageCount,
        windowRadius = null
    )

    /**
     * Computes the Moving-Spine Accordion / Concertina layout restricted to the visible window
     * `[baseIdx - windowRadius, nextIdx + windowRadius]` (at most 18 spreads for default radius 8).
     * Because `computeSpreadSpineOffset` saturates at `abs(d) >= 7.5f`, radius 8 preserves exact
     * `deskZ`, `bookMinX`, `bookMaxX`, active spread bounds, and adjacent wing spacing while reducing
     * per-frame complexity from O(N) to O(1).
     */
    fun computeVisibleSteppedFanLayout(
        fanPos: Float = fanPageSpring.value,
        unfoldProgress: Float = 1f,
        pageCount: Int = this.pages.size,
        windowRadius: Int = DEFAULT_FAN_LAYOUT_WINDOW_RADIUS
    ): SteppedFanLayout = computeSteppedFanLayoutInternal(
        fanPos = fanPos,
        unfoldProgress = unfoldProgress,
        pageCount = pageCount,
        windowRadius = windowRadius.coerceAtLeast(0)
    )

    private fun computeSteppedFanLayoutInternal(
        fanPos: Float,
        unfoldProgress: Float,
        pageCount: Int,
        windowRadius: Int?
    ): SteppedFanLayout {
        debugFanLayoutComputeCount++
        val fm = computeFanSpreadMetrics()
        val count = pageCount.coerceAtLeast(0)
        val unfold = unfoldProgress.coerceIn(0f, 1f)
        val interiorAngle = 180f - 2f * FAN_ACTIVE_HALF_V_DEG
        if (count == 0) {
            return SteppedFanLayout(
                leafW = fm.leafW,
                leafH = fm.spreadH,
                centerY = fm.centerY,
                deskZ = 0f,
                fanCenterX = 0f,
                activeInteriorAngleDeg = interiorAngle,
                baseIdx = 0,
                nextIdx = 0,
                frac = 0f,
                mountainRidgeX = 0f,
                mountainRidgeZ = 0f,
                spreads = emptyList(),
                activeSpreadMinX = -fm.leafW,
                activeSpreadMaxX = fm.leafW,
                bookMinX = -fm.leafW,
                bookMaxX = fm.leafW,
                windowStartIdx = 0
            )
        }

        val leafW = fm.leafW
        val maxPageIdx = (count - 1).toFloat()
        val clampedPos = fanPos.coerceIn(0f, maxPageIdx)
        val boundaryOverscroll = (fanPos - clampedPos).coerceIn(-FAN_BOUNDARY_MAX_OVERSCROLL, FAN_BOUNDARY_MAX_OVERSCROLL)
        val baseIdx = floor(clampedPos).toInt().coerceIn(0, count - 1)
        val nextIdx = (baseIdx + 1).coerceAtMost(count - 1)
        val frac = (clampedPos - baseIdx).coerceIn(0f, 1f)
        val hasTurnPair = baseIdx != nextIdx

        val startIdx = if (windowRadius != null) (baseIdx - windowRadius).coerceAtLeast(0) else 0
        val endIdx = if (windowRadius != null) (nextIdx + windowRadius).coerceAtMost(count - 1) else (count - 1)

        val overscrollShiftX = -boundaryOverscroll * leafW * 0.55f * unfold
        val fanCenterX = computeFanSpreadCenterX(clampedPos, pageCount = count) * unfold + overscrollShiftX
        val dx0 = computeFanWingStepX(leafW)
        val dz0 = computeFirstWingRecessZ(leafW, dx0)
        // During direct cover-to-fan unfold (unfold < 1), hand off cleanly from the opened hardcover spread
        // (matching BOOK_OPEN_HANDOFF_ELEV_DEG V-fold) with side wings tucked neatly behind in -Z so wings fan out with ZERO clipping!
        val unfoldSpineScale = Math3D.lerp(0.28f, 1f, unfold)
        val unfoldClosedElevDeg = BOOK_OPEN_HANDOFF_ELEV_DEG
        val closePullFoldBoostDeg = if (boundaryOverscroll < 0f) {
            (abs(boundaryOverscroll) / FAN_BOUNDARY_MAX_OVERSCROLL).coerceIn(0f, 1f) * 14f * unfold
        } else 0f
        val activeHalfV = Math3D.lerp(unfoldClosedElevDeg, FAN_ACTIVE_HALF_V_DEG, unfold) + closePullFoldBoostDeg

        // Precompute active pair's moving valley spines and exact 2-bar shared mountain ridge M
        val (rawBaseOffX, rawBaseOffZ) = computeSpreadSpineOffset(baseIdx - clampedPos, leafW, dx0, dz0)
        val baseSpineX = fanCenterX + rawBaseOffX * unfoldSpineScale
        val baseSpineZ = rawBaseOffZ * unfoldSpineScale

        val mountainX: Float
        val mountainZ: Float
        if (hasTurnPair && unfold >= 0.999f) {
            val (nextOffX, nextOffZ) = computeSpreadSpineOffset(nextIdx - clampedPos, leafW, dx0, dz0)
            val nextSpineX = fanCenterX + nextOffX
            val nextSpineZ = nextOffZ
            val m = solveMountainRidge(baseSpineX, baseSpineZ, nextSpineX, nextSpineZ, leafW)
            mountainX = m.first
            mountainZ = m.second
        } else {
            val halfVRad = Math.toRadians(activeHalfV.toDouble())
            mountainX = baseSpineX + (leafW * kotlin.math.cos(halfVRad)).toFloat()
            mountainZ = baseSpineZ + (leafW * kotlin.math.sin(halfVRad)).toFloat()
        }

        val spreads = ArrayList<AccordionSpreadPose>(endIdx - startIdx + 1)
        var minSpineZ = baseSpineZ

        for (i in startIdx..endIdx) {
            val d = i.toFloat() - clampedPos
            val absD = abs(d)
            val (rawOffX, rawOffZ) = computeSpreadSpineOffset(d, leafW, dx0, dz0)
            val spineX = fanCenterX + rawOffX * unfoldSpineScale
            val unfoldWingBackZ = if (unfold < 0.999f && absD > 0.01f) {
                -(1f - unfold) * leafW * 0.22f * absD.coerceAtMost(3f)
            } else 0f
            val spineZ = rawOffZ * unfoldSpineScale + unfoldWingBackZ
            if (spineZ < minSpineZ) minSpineZ = spineZ

            val wingSide = when {
                hasTurnPair && (i == baseIdx || i == nextIdx) -> 0
                !hasTurnPair && i == baseIdx -> 0
                d < 0f -> -1
                else -> 1
            }

            val leftPanel: AccordionPanelPose
            val rightPanel: AccordionPanelPose

            when {
                (!hasTurnPair || unfold < 0.999f) && i == baseIdx -> {
                    // Single-page journal, exact final spread resting open, or cover-to-fan unfolding spread 0
                    leftPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = false,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = activeHalfV,
                        scale = 1f,
                        leafW = leafW,
                        stackDepth = 0f,
                        wingSide = 0,
                        isTurningPanel = false,
                        visible = true,
                        drawSideRim = true
                    )
                    rightPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = true,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = activeHalfV,
                        scale = 1f,
                        leafW = leafW,
                        stackDepth = 0f,
                        wingSide = 0,
                        isTurningPanel = false,
                        visible = true,
                        drawSideRim = true
                    )
                }
                hasTurnPair && unfold >= 0.999f && i == baseIdx -> {
                    // Outgoing spread: L_base glides smoothly toward 1st left wing; R_base drives 2-bar linkage to M
                    val lScale = computeWingScale(frac)
                    val lElev = computeOuterPanelElevationDeg(frac)
                    leftPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = false,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = lElev,
                        scale = lScale,
                        leafW = leafW,
                        stackDepth = frac,
                        wingSide = if (frac > 0.5f) -1 else 0,
                        isTurningPanel = false,
                        visible = true,
                        drawSideRim = true
                    )
                    rightPanel = buildPanelToTarget(
                        spreadIndex = i,
                        isRightPanel = true,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        tipX = mountainX,
                        tipZ = mountainZ,
                        stackDepth = frac,
                        wingSide = 0,
                        isTurningPanel = frac > 0.002f && frac < 0.998f,
                        visible = frac < 0.998f,
                        drawSideRim = frac <= 0.50f
                    )
                }
                hasTurnPair && unfold >= 0.999f && i == nextIdx -> {
                    // Incoming spread: L_next drives 2-bar linkage from M to V[nextIdx]; R_next glides from 1st right wing
                    val rDepth = 1f - frac
                    val rScale = computeWingScale(rDepth)
                    val rElev = computeOuterPanelElevationDeg(rDepth)
                    leftPanel = buildPanelToTarget(
                        spreadIndex = i,
                        isRightPanel = false,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        tipX = mountainX,
                        tipZ = mountainZ,
                        stackDepth = rDepth,
                        wingSide = 0,
                        isTurningPanel = frac > 0.002f && frac < 0.998f,
                        visible = frac > 0.002f,
                        drawSideRim = frac > 0.50f
                    )
                    rightPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = true,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = rElev,
                        scale = rScale,
                        leafW = leafW,
                        stackDepth = rDepth,
                        wingSide = if (frac < 0.5f) 1 else 0,
                        isTurningPanel = false,
                        visible = true,
                        drawSideRim = true
                    )
                }
                d < 0f -> {
                    // Left stepped wing spread: Left panel visible facing camera; Right panel folded shut & hidden
                    val sc = computeWingScale(absD)
                    val restElev = computeOuterPanelElevationDeg(absD)
                    val elev = Math3D.lerp(unfoldClosedElevDeg, restElev, unfold)
                    leftPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = false,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = elev,
                        scale = sc,
                        leafW = leafW,
                        stackDepth = absD,
                        wingSide = -1,
                        isTurningPanel = false,
                        visible = true,
                        drawSideRim = true
                    )
                    rightPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = true,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = 180f - FAN_ACTIVE_HALF_V_DEG,
                        scale = sc,
                        leafW = leafW,
                        stackDepth = absD,
                        wingSide = -1,
                        isTurningPanel = false,
                        visible = false,
                        drawSideRim = false
                    )
                }
                else -> {
                    // Right stepped wing spread: Right panel visible facing camera; Left panel folded shut & hidden
                    val sc = computeWingScale(absD)
                    val restElev = computeOuterPanelElevationDeg(absD)
                    val elev = Math3D.lerp(unfoldClosedElevDeg, restElev, unfold)
                    leftPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = false,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = 180f - FAN_ACTIVE_HALF_V_DEG,
                        scale = sc,
                        leafW = leafW,
                        stackDepth = absD,
                        wingSide = 1,
                        isTurningPanel = false,
                        visible = false,
                        drawSideRim = false
                    )
                    rightPanel = buildPanelFromAngle(
                        spreadIndex = i,
                        isRightPanel = true,
                        hingeX = spineX,
                        hingeZ = spineZ,
                        elevationDeg = elev,
                        scale = sc,
                        leafW = leafW,
                        stackDepth = absD,
                        wingSide = 1,
                        isTurningPanel = false,
                        visible = true,
                        drawSideRim = true
                    )
                }
            }

            spreads.add(
                AccordionSpreadPose(
                    spreadIndex = i,
                    spineX = spineX,
                    spineZ = spineZ,
                    stackDepth = absD,
                    wingSide = wingSide,
                    leftPanel = leftPanel,
                    rightPanel = rightPanel
                )
            )
        }

        val nearestIdx = clampedPos.roundToInt().coerceIn(startIdx, endIdx)
        val activeSpread = spreads[nearestIdx - startIdx]
        val activeMinX = min(activeSpread.leftPanel.tipX, activeSpread.spineX)
        val activeMaxX = max(activeSpread.rightPanel.tipX, activeSpread.spineX)

        val visStart = (nearestIdx - 6).coerceAtLeast(startIdx)
        val visEnd = (nearestIdx + 6).coerceAtMost(endIdx)
        var bookMinX = activeMinX
        var bookMaxX = activeMaxX
        for (i in visStart..visEnd) {
            val sp = spreads[i - startIdx]
            if (sp.leftPanel.visible) {
                bookMinX = min(bookMinX, min(sp.leftPanel.hingeX, sp.leftPanel.tipX))
                bookMaxX = max(bookMaxX, max(sp.leftPanel.hingeX, sp.leftPanel.tipX))
            }
            if (sp.rightPanel.visible) {
                bookMinX = min(bookMinX, min(sp.rightPanel.hingeX, sp.rightPanel.tipX))
                bookMaxX = max(bookMaxX, max(sp.rightPanel.hingeX, sp.rightPanel.tipX))
            }
        }

        return SteppedFanLayout(
            leafW = leafW,
            leafH = fm.spreadH,
            centerY = fm.centerY,
            deskZ = minSpineZ,
            fanCenterX = fanCenterX,
            activeInteriorAngleDeg = interiorAngle,
            baseIdx = baseIdx,
            nextIdx = nextIdx,
            frac = frac,
            mountainRidgeX = mountainX,
            mountainRidgeZ = mountainZ,
            spreads = spreads,
            activeSpreadMinX = activeMinX,
            activeSpreadMaxX = activeMaxX,
            bookMinX = bookMinX,
            bookMaxX = bookMaxX,
            windowStartIdx = startIdx
        )
    }

    /**
     * Strictly unique, non-colliding Z depth for every card during Grid <-> Concertina morph.
     * Focused card (delta == 0) always glides highest; alternating right/left wings receive strictly
     * distinct Z planes so crossing cards in Landscape 4-column Grid never clip diagonally!
     */
    fun computeGridFanLayerZ(
        deltaFromFocus: Int,
        fanTargetZ: Float,
        gridZ: Float,
        gfEase: Float
    ): Float {
        val layerRank = if (deltaFromFocus == 0) {
            0
        } else {
            val d = abs(deltaFromFocus).coerceAtMost(10)
            d * 2 - (if (deltaFromFocus > 0) 1 else 0)
        }
        val ctrlZ = if (deltaFromFocus == 0) {
            max(fanTargetZ, gridZ) + 0.44f
        } else {
            max(fanTargetZ, gridZ) + (0.34f - layerRank * 0.036f)
        }
        return Math3D.quadBezier(fanTargetZ, ctrlZ, gridZ, gfEase)
    }

    /**
     * Strictly monotonic Z depth for sequential Card Dealing during Shelf <-> Grid/Book transition.
     * Guarantees earlier cards always travel cleanly above later cards with zero Z-plane collision.
     */
    fun computeDealLayerZ(
        index: Int,
        bookOriginZ: Float,
        targetZ: Float,
        dealPosT: Float
    ): Float {
        val stackRank = index.coerceAtMost(16)
        val stackZ = bookOriginZ - stackRank * 0.028f
        val ctrlZ = max(stackZ, targetZ) + (0.48f - stackRank * 0.030f)
        return Math3D.quadBezier(stackZ, ctrlZ, targetZ, dealPosT)
    }

    /**
     * Computes a smooth horizontal centering offset so the entire concertina silhouette
     * (active spread + visible left & right wings) stays visually balanced on page 0,
     * intermediate spreads (offset == 0 when wings are symmetric), and the final page.
     */
    fun computeFanSpreadCenterX(
        fanPos: Float = fanPageSpring.value,
        pageCount: Int = this.pages.size
    ): Float {
        if (pageCount <= 1) return 0f
        val lastIdx = pageCount - 1
        val clampedPos = fanPos.coerceIn(0f, lastIdx.toFloat())
        val fm = computeFanSpreadMetrics()
        val wingStepX = computeFanWingStepX(fm.leafW)
        val leftWings = min(clampedPos, 6f)
        val rightWings = min((lastIdx - clampedPos).coerceAtLeast(0f), 6f)
        // Mild perspective taper matches the rendered wing stack extent while keeping the active spread
        // nearly centered like original iOS Paper (avoiding asymmetric left/right perspective foreshortening).
        fun wingExtent(count: Float): Float = wingStepX * (count - 0.044f * count * count)
        val rawShift = (wingExtent(leftWings) - wingExtent(rightWings)) * FAN_CENTER_BALANCE_WEIGHT
        return rawShift.coerceIn(-fm.leafW * 0.48f, fm.leafW * 0.48f)
    }

    internal fun computeMaxGridScroll(): Float {
        if (pages.isEmpty()) return 0f
        val cols = computeGridColumns()
        val totalRows = ceil(pages.size / cols.toFloat()).toInt().coerceAtLeast(1)
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        val visH = Math3D.exactVisibleHeightAtDistance(baseCameraZ, fovYDeg)
        val visW = visH * aspect
        val marginX = visW * 0.045f
        val gap = visW * 0.028f
        val cardW = (visW - marginX * 2f - gap * (cols - 1)) / cols
        val cardH = cardW / 1.33f
        val topSafeY = visH * (0.5f - (pagesSafeTopRatio + 0.025f))
        // Reserve generous bottom clearance above the floating white Dock buttons + bottom gradient scrim
        val bottomSafeY = visH * (-0.5f + (pagesSafeBottomRatio + 0.055f))
        val visibleBandH = (topSafeY - bottomSafeY).coerceAtLeast(0.01f)
        val contentH = totalRows * cardH + (totalRows - 1).coerceAtLeast(0) * gap
        val extraBottomClearance = cardH * 0.24f + gap
        return max(0f, contentH + extraBottomClearance - visibleBandH)
    }

    private fun applyGridOverscrollDamping(
        cur: Float,
        delta: Float,
        maxScroll: Float,
        maxOverscroll: Float
    ): Float {
        val rawNext = cur + delta
        val minBound = -maxOverscroll
        val maxBound = maxScroll + maxOverscroll
        return when {
            cur < 0f && delta < 0f -> {
                val ratio = (-cur / maxOverscroll).coerceIn(0f, 1f)
                val resistance = GRID_OVERSCROLL_BASE_RESISTANCE * (1f - ratio * 0.75f)
                (cur + delta * resistance).coerceIn(minBound, maxBound)
            }
            cur > maxScroll && delta > 0f -> {
                val ratio = ((cur - maxScroll) / maxOverscroll).coerceIn(0f, 1f)
                val resistance = GRID_OVERSCROLL_BASE_RESISTANCE * (1f - ratio * 0.75f)
                (cur + delta * resistance).coerceIn(minBound, maxBound)
            }
            cur >= 0f && rawNext < 0f -> {
                (rawNext * GRID_OVERSCROLL_BASE_RESISTANCE).coerceAtLeast(minBound)
            }
            cur <= maxScroll && rawNext > maxScroll -> {
                val excess = rawNext - maxScroll
                (maxScroll + excess * GRID_OVERSCROLL_BASE_RESISTANCE).coerceAtMost(maxBound)
            }
            else -> rawNext.coerceIn(minBound, maxBound)
        }
    }

    private fun settleFanPageToNearestLocked() {
        if (pages.isEmpty()) {
            accordionFlipActive = false
            fanPageSpring.snapTo(0f)
            return
        }
        val nearest = fanPageSpring.value.roundToInt().coerceIn(0, pages.lastIndex).toFloat()
        launchAccordionFlipTo(nearest, initialSpeed = 0f)
    }

    internal fun computeGridScrollToCenterPage(pageIndex: Int): Float = synchronized(lock) {
        computeGridScrollToCenterPageLocked(pageIndex)
    }

    private fun computeGridScrollToCenterPageLocked(pageIndex: Int): Float {
        if (pages.isEmpty()) return 0f
        val clampedIdx = pageIndex.coerceIn(0, pages.lastIndex)
        val cols = computeGridColumns()
        val row = clampedIdx / cols
        val (visW, visH) = visibleWorldSizeAtZ0()
        val marginX = visW * 0.045f
        val gap = visW * 0.028f
        val cardW = (visW - marginX * 2f - gap * (cols - 1)) / cols
        val cardH = cardW / 1.33f
        val topSafeY = visH * (0.5f - (pagesSafeTopRatio + 0.025f))
        val bottomSafeY = visH * (-0.5f + (pagesSafeBottomRatio + 0.055f))
        val visibleCenterY = (topSafeY + bottomSafeY) * 0.5f
        val topStartY = topSafeY - cardH * 0.5f
        val unScrolledCy = topStartY - row * (cardH + gap)
        val desiredScroll = visibleCenterY - unScrolledCy
        return desiredScroll.coerceIn(0f, computeMaxGridScroll())
    }

    internal fun computeGridVisibleCenterPageIndex(): Int = synchronized(lock) {
        computeGridVisibleCenterPageIndexLocked()
    }

    private fun computeGridVisibleCenterPageIndexLocked(): Int {
        if (pages.isEmpty()) return 0
        val (_, visH) = visibleWorldSizeAtZ0()
        val topSafeY = visH * (0.5f - (pagesSafeTopRatio + 0.025f))
        val bottomSafeY = visH * (-0.5f + (pagesSafeBottomRatio + 0.055f))
        val visibleCenterY = (topSafeY + bottomSafeY) * 0.5f

        var bestIdx = 0
        var bestScore = Float.POSITIVE_INFINITY
        for (i in pages.indices) {
            val slot = computeGridCardSlot(i)
            val dy = abs(slot.cy - visibleCenterY)
            // Primary metric: closest row vertically to viewport center; tie-break: closer to horizontal center
            val score = dy * 10f + abs(slot.cx)
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx.coerceIn(0, pages.lastIndex)
    }

    private fun clampGridScroll(snap: Boolean) {
        val maxScroll = computeMaxGridScroll()
        val clamped = gridScrollSpring.target.coerceIn(0f, maxScroll)
        if (snap) gridScrollSpring.snapTo(clamped) else gridScrollSpring.target = clamped
    }

    fun updateRaycastObbTables() {
        synchronized(lock) {
            updateShelfRaycastObbsLocked()
            updateGridRaycastObbsLocked(visibleOnly = true)
            updateFanRaycastObbLocked()
        }
    }

    internal fun updateShelfRaycastObbsLocked() {
        debugShelfObbUpdateCount++
        shelfObbList.clear()
        focusedCoverBadgeObb = null
        val focusedIdx = shelfScroll.value.roundToInt().coerceIn(0, (journals.size - 1).coerceAtLeast(0))

        for (i in journals.indices) {
            val s = computeShelfSlot(i)
            val sw = s.width * s.scale
            val sh = s.height * s.scale
            shelfObbList.add(
                Obb3D(
                    id = journals[i].id,
                    index = i,
                    center = Float3(s.centerX, s.bottomY + sh * 0.5f, s.z),
                    halfExtents = Float3(sw * 0.52f, sh * 0.52f, 0.30f)
                )
            )
            if (i == focusedIdx && s.focusAmount > 0.55f && bookOpenSpring.value < 0.12f) {
                val badgeHitHalf = max(sw * 0.125f, 0.17f)
                focusedCoverBadgeObb = Obb3D(
                    id = journals[i].id,
                    index = i,
                    center = Float3(
                        s.centerX + sw * 0.362f,
                        s.bottomY + sh * 0.892f,
                        s.z + s.depth * s.scale * 0.52f
                    ),
                    halfExtents = Float3(badgeHitHalf, badgeHitHalf, 0.20f)
                )
            }
        }
    }

    internal fun updateGridRaycastObbsLocked(visibleOnly: Boolean = true) {
        debugGridObbUpdateCount++
        gridObbList.clear()
        if (pages.isEmpty()) return
        val indexRange = if (visibleOnly) {
            computeVisibleGridIndexRange(pageCount = pages.size, gridScroll = gridScrollSpring.value)
        } else {
            pages.indices
        }
        for (i in indexRange) {
            val g = computeGridCardSlot(i)
            gridObbList.add(
                Obb3D(
                    id = pages[i].id,
                    index = i,
                    center = Float3(g.cx, g.cy, g.cz),
                    halfExtents = Float3(g.w * 0.52f, g.h * 0.52f, 0.20f)
                )
            )
        }
    }

    internal fun updateFanRaycastObbLocked(): SteppedFanLayout {
        debugFanObbUpdateCount++
        val fanLayout = computeVisibleSteppedFanLayout(fanPageSpring.value)
        val curIdx = fanPageSpring.value.roundToInt().coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val curId = pages.getOrNull(curIdx)?.id
        val activeSpread = fanLayout.spreadAt(curIdx)
        fanSpreadObb = if (curId != null && activeSpread != null) {
            val activeCenterX = (fanLayout.activeSpreadMinX + fanLayout.activeSpreadMaxX) * 0.5f
            val activeHalfW = ((fanLayout.activeSpreadMaxX - fanLayout.activeSpreadMinX) * 0.5f)
                .coerceAtLeast(fanLayout.leafW * 0.45f)
            val activeZ = (activeSpread.leftPanel.centerZ + activeSpread.rightPanel.centerZ) * 0.5f
            Obb3D(
                id = curId,
                index = curIdx,
                center = Float3(activeCenterX, fanLayout.centerY, activeZ),
                halfExtents = Float3(activeHalfW * 1.02f, fanLayout.leafH * 0.52f, 0.55f)
            )
        } else null
        return fanLayout
    }

    // endregion

    // region Touch Input, 3D Raycast Picking, 3D Grid Drag Reorder & Continuous Pinch Interruption

    fun onSingleTap(screenX: Float, screenY: Float) {
        var badgeTappedJournalId: String? = null
        synchronized(lock) {
            if (isDraggingReorderItem) return
            val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)

            when (mode) {
                SceneMode.SHELF -> {
                    updateShelfRaycastObbsLocked()
                    val badgeBox = focusedCoverBadgeObb
                    if (badgeBox != null && Math3D.rayIntersectsBox(ray, badgeBox) != null) {
                        badgeTappedJournalId = badgeBox.id
                        onHapticTick()
                    } else {
                        val hit = pickClosest(ray, shelfObbList) ?: return
                        val focusedIdx = shelfScroll.target.roundToInt().coerceIn(0, (journals.size - 1).coerceAtLeast(0))
                        if (hit.index == focusedIdx) {
                            openJournal(hit.id, preferGrid = false)
                        } else {
                            shelfScroll.target = hit.index.toFloat()
                        }
                    }
                }
                SceneMode.GRID -> {
                    updateGridRaycastObbsLocked(visibleOnly = true)
                    val hit = pickClosest(ray, gridObbList) ?: return
                    if (isMultiSelectMode) {
                        selectedPageIds = if (hit.id in selectedPageIds) {
                            selectedPageIds - hit.id
                        } else {
                            selectedPageIds + hit.id
                        }
                        emitHudIfChanged(force = true)
                    } else {
                        zoomIntoPage(hit.id)
                    }
                }
                SceneMode.FAN_SPREAD -> {
                    val fanLayout = updateFanRaycastObbLocked()
                    val box = fanSpreadObb ?: return
                    if (Math3D.rayIntersectsBox(ray, box) != null) {
                        zoomIntoPage(box.id)
                    } else if (pages.size > 1 && abs(ray.dir.z) > 1e-5f) {
                        // Tapping the stepped left or right wing stack smoothly flips to the adjacent spread
                        val tPlane = -ray.origin.z / ray.dir.z
                        if (tPlane > 0f) {
                            val wx = ray.origin.x + ray.dir.x * tPlane
                            val wy = ray.origin.y + ray.dir.y * tPlane
                            val wingPad = fanLayout.leafW * 0.55f
                            if (abs(wy - fanLayout.centerY) <= fanLayout.leafH * 0.56f &&
                                wx >= fanLayout.bookMinX - wingPad &&
                                wx <= fanLayout.bookMaxX + wingPad
                            ) {
                                val curIdx = fanPageSpring.target.roundToInt().coerceIn(0, pages.lastIndex)
                                val nextIdx = when {
                                    wx < fanLayout.activeSpreadMinX -> (curIdx - 1).coerceAtLeast(0)
                                    wx > fanLayout.activeSpreadMaxX -> (curIdx + 1).coerceAtMost(pages.lastIndex)
                                    else -> curIdx
                                }
                                if (nextIdx != curIdx) {
                                    launchAccordionFlipTo(nextIdx.toFloat(), initialSpeed = 0f)
                                    recordRememberedPageIndexLocked(activeJournalId, nextIdx)
                                    onHapticTick()
                                    emitHudIfChanged(force = true)
                                }
                            }
                        }
                    }
                }
                SceneMode.CANVAS_HANDOFF -> Unit
            }
        }
        badgeTappedJournalId?.let { onFocusedCoverBadgeTapped(it) }
        onRequestFrame()
    }

    private fun isCrossJournalHotzoneEligibleLocked(): Boolean =
        journals.size >= 2 && draggingPageId != null && !isCrossJournalShelfDrag && dragSourceJournalId != null

    internal fun resolveRestoredShelfJournalOrderLocked(
        currentJournals: List<JournalEntity>,
        initialOrder: List<JournalEntity>
    ): List<JournalEntity> {
        if (initialOrder.isEmpty() || initialOrder.size != currentJournals.size) return currentJournals
        val currentById = HashMap<String, JournalEntity>(currentJournals.size)
        for (journal in currentJournals) {
            currentById[journal.id] = journal
        }
        if (currentById.size != initialOrder.size) return currentJournals
        val restored = ArrayList<JournalEntity>(initialOrder.size)
        for (initial in initialOrder) {
            val current = currentById[initial.id] ?: return currentJournals
            restored.add(current)
        }
        return restored
    }

    private fun clearPageDragStateLocked(restoreInitialOrder: Boolean) {
        if (restoreInitialOrder && dragInitialPageOrder.isNotEmpty()) {
            pages = dragInitialPageOrder
        }
        draggingPageId = null
        draggingPageIds = emptyList()
        settlingDragPageId = null
        settlingDragPageIds = emptyList()
        dragTargetIndex = -1
        dragEdgeScrollDir = 0f
        dragSourceJournalId = null
        dragInitialPageOrder = emptyList()
        dragStackPages = emptyList()
        dragPageIdSet = emptySet()
        dragNonDraggedPages = emptyList()
        dragCurrentInsertIndex = -1
        dragStartedInMultiSelect = false
        dragStartedFromFanSpread = false
        isCrossJournalShelfDrag = false
        crossJournalHoveredJournalId = null
        inTopCrossJournalHotzone = false
        topHotzoneDwellSec = 0f
        dragLiftSpring.target = 0f
    }

    private fun enterCrossJournalShelfDragLocked() {
        val sourceId = dragSourceJournalId ?: activeJournalId ?: focusedJournal()?.id
        if (sourceId == null || journals.size < 2 || draggingPageIds.isEmpty()) return

        // Restore any uncommitted intra-grid reorder so returning to source journal leaves data untouched.
        if (dragInitialPageOrder.isNotEmpty()) {
            pages = dragInitialPageOrder
            gridReorderOffsetX.clear()
            gridReorderOffsetY.clear()
        }
        dragPageIdSet = emptySet()
        dragNonDraggedPages = emptyList()
        dragCurrentInsertIndex = -1

        val sourceIdx = journals.indexOfFirst { it.id == sourceId }
        if (sourceIdx >= 0) {
            shelfScroll.target = sourceIdx.toFloat()
        }
        isCrossJournalShelfDrag = true
        inTopCrossJournalHotzone = false
        topHotzoneDwellSec = 0f
        dragEdgeScrollDir = 0f
        crossJournalHoveredJournalId = null
        mode = SceneMode.SHELF
        launchBookOpenTransition(target = 0f, baseDurationSec = BOOK_CLOSE_DURATION_SEC)
        dragLiftSpring.target = 1f
        onHapticTick()
        evaluateCrossJournalShelfHoverLocked(lastDragScreenX, lastDragScreenY)
        emitHudIfChanged(force = true)
    }

    private fun evaluateCrossJournalShelfHoverLocked(screenX: Float, screenY: Float) {
        if (!isCrossJournalShelfDrag || journals.isEmpty()) {
            crossJournalHoveredJournalId = null
            return
        }
        updateShelfRaycastObbsLocked()
        val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)
        var hitId = pickClosest(ray, shelfObbList)?.id

        // Fallback to nearest shelf slot within generous cover bounds while bookOpenSpring is still closing
        if (hitId == null) {
            var bestDist = Float.POSITIVE_INFINITY
            var bestId: String? = null
            for (i in journals.indices) {
                val slot = computeShelfSlot(i)
                val sw = slot.width * slot.scale
                val sh = slot.height * slot.scale
                val centerY = slot.bottomY + sh * 0.5f
                val dx = abs(dragCardWorldX - slot.centerX)
                val dy = abs(dragCardWorldY - centerY)
                if (dx <= sw * 0.62f && dy <= sh * 0.62f) {
                    val d = dx * dx + dy * dy
                    if (d < bestDist) {
                        bestDist = d
                        bestId = journals[i].id
                    }
                }
            }
            hitId = bestId
        }

        if (hitId != crossJournalHoveredJournalId) {
            crossJournalHoveredJournalId = hitId
            if (hitId != null && hitId != dragSourceJournalId) {
                onHapticTick()
            }
            emitHudIfChanged(force = true)
        }
    }

    private fun startGridOrFanPageDragLocked(
        leadPageId: String,
        orderedDragIds: List<String>,
        leadIndex: Int,
        worldX: Float,
        worldY: Float,
        screenX: Float,
        screenY: Float,
        fromMultiSelect: Boolean,
        fromFanSpread: Boolean
    ) {
        val dragIdSet = HashSet<String>(orderedDragIds.size)
        for (id in orderedDragIds) dragIdSet.add(id)
        val nonDragged = ArrayList<PageEntity>((pages.size - dragIdSet.size).coerceAtLeast(0))
        val stackPages = ArrayList<PageEntity>(dragIdSet.size)
        var firstDraggedIdx = -1
        var lastDraggedIdx = -1
        for (i in pages.indices) {
            val page = pages[i]
            if (page.id in dragIdSet) {
                stackPages.add(page)
                if (firstDraggedIdx < 0) firstDraggedIdx = i
                lastDraggedIdx = i
            } else {
                nonDragged.add(page)
            }
        }
        isDragging = false
        isDraggingFan = false
        accordionFlipActive = false
        accordionFlipInitSlope = 0f
        draggingJournalId = null
        dragShelfCurrentIndex = -1
        dragInitialJournalOrder = emptyList()
        dragInitialShelfScrollTarget = null
        draggingPageId = leadPageId
        draggingPageIds = orderedDragIds
        settlingDragPageId = null
        settlingDragPageIds = emptyList()
        settlingDragJournalId = null
        dragInitialPageOrder = pages.toList()
        dragStackPages = stackPages
        dragPageIdSet = dragIdSet
        dragNonDraggedPages = nonDragged
        dragCurrentInsertIndex = if (stackPages.isNotEmpty() && lastDraggedIdx - firstDraggedIdx + 1 == stackPages.size) {
            firstDraggedIdx
        } else {
            -1
        }
        dragSourceJournalId = activeJournalId ?: focusedJournal()?.id
        dragStartedInMultiSelect = fromMultiSelect
        dragStartedFromFanSpread = fromFanSpread
        isCrossJournalShelfDrag = false
        crossJournalHoveredJournalId = null
        inTopCrossJournalHotzone = false
        topHotzoneDwellSec = 0f
        dragTargetIndex = leadIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        dragCardWorldX = worldX
        dragCardWorldY = worldY
        dragCardVelX = 0f
        dragCardVelY = 0f
        lastDragScreenX = screenX
        lastDragScreenY = screenY
        dragEdgeScrollDir = 0f
        dragLiftSpring.snapTo(0f)
        dragLiftSpring.target = 1f
        onHapticTick()
        emitHudIfChanged(force = true)
    }

    /**
     * Long-press any notebook on the 3D Shelf, any card in normal 3D Grid mode, any selected card in
     * Grid multi-select mode (gathering all selected pages into a 3D physical stack), or the focused
     * spread in Fan Spread mode (smoothly transitioning into Grid reorder) to lift and drag-reorder!
     */
    fun onLongPress(screenX: Float, screenY: Float) {
        synchronized(lock) {
            when (mode) {
                SceneMode.SHELF -> {
                    if (journals.size < 2 || bookOpenSpring.value >= 0.08f) return
                    updateShelfRaycastObbsLocked()
                    val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)
                    val hit = pickClosest(ray, shelfObbList) ?: return

                    val slot = computeShelfSlot(hit.index)
                    isDragging = false
                    clearPageDragStateLocked(restoreInitialOrder = false)
                    dragInitialJournalOrder = journals.toList()
                    dragInitialShelfScrollTarget = shelfScroll.target
                    draggingJournalId = hit.id
                    settlingDragJournalId = null
                    dragTargetIndex = hit.index
                    dragShelfCurrentIndex = hit.index
                    dragCardWorldX = slot.centerX
                    dragCardWorldY = slot.bottomY + slot.height * slot.scale * 0.5f
                    dragCardVelX = 0f
                    dragCardVelY = 0f
                    dragEdgeScrollDir = 0f
                    dragLiftSpring.snapTo(0f)
                    dragLiftSpring.target = 1f
                    onHapticTick()
                }
                SceneMode.GRID -> {
                    if (pages.isEmpty()) return
                    if (bookOpenSpring.value < 0.92f || gridFanSpring.value < 0.92f) return
                    updateGridRaycastObbsLocked(visibleOnly = true)
                    val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)
                    val hit = pickClosest(ray, gridObbList) ?: return
                    val slot = computeGridCardSlot(hit.index)

                    if (isMultiSelectMode) {
                        // In multi-select mode, long-pressing any selected page gathers all selected pages
                        // in their original relative order into a physical 3D stack.
                        if (hit.id !in selectedPageIds) return
                        val orderedSelected = pages.filter { it.id in selectedPageIds }.map { it.id }
                        if (orderedSelected.isEmpty()) return
                        if (pages.size < 2 && journals.size < 2) return
                        startGridOrFanPageDragLocked(
                            leadPageId = hit.id,
                            orderedDragIds = orderedSelected,
                            leadIndex = hit.index,
                            worldX = slot.cx,
                            worldY = slot.cy,
                            screenX = screenX,
                            screenY = screenY,
                            fromMultiSelect = true,
                            fromFanSpread = false
                        )
                    } else {
                        if (pages.size < 2 && journals.size < 2) return
                        startGridOrFanPageDragLocked(
                            leadPageId = hit.id,
                            orderedDragIds = listOf(hit.id),
                            leadIndex = hit.index,
                            worldX = slot.cx,
                            worldY = slot.cy,
                            screenX = screenX,
                            screenY = screenY,
                            fromMultiSelect = false,
                            fromFanSpread = false
                        )
                    }
                }
                SceneMode.FAN_SPREAD -> {
                    if (pages.isEmpty() || isDragging || isPinching) return
                    if (pages.size < 2 && journals.size < 2) return
                    if (bookOpenSpring.value < 0.92f || gridFanSpring.value > 0.08f) return
                    updateFanRaycastObbLocked()
                    val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)
                    val box = fanSpreadObb ?: return
                    if (Math3D.rayIntersectsBox(ray, box) == null) return

                    val focusIdx = box.index.coerceIn(0, pages.lastIndex)
                    val focusId = pages[focusIdx].id
                    val planeZ = 0.36f
                    val denom = if (abs(ray.dir.z) > 1e-5f) ray.dir.z else -1f
                    val t = (planeZ - ray.origin.z) / denom
                    val wx = ray.origin.x + ray.dir.x * t
                    val wy = ray.origin.y + ray.dir.y * t

                    mode = SceneMode.GRID
                    gridFanSpring.target = 1f
                    gridScrollSpring.snapTo(computeGridScrollToCenterPageLocked(focusIdx))
                    startGridOrFanPageDragLocked(
                        leadPageId = focusId,
                        orderedDragIds = listOf(focusId),
                        leadIndex = focusIdx,
                        worldX = wx,
                        worldY = wy,
                        screenX = screenX,
                        screenY = screenY,
                        fromMultiSelect = false,
                        fromFanSpread = true
                    )
                }
                else -> return
            }
        }
        onRequestFrame()
    }

    fun onReorderDragMove(screenX: Float, screenY: Float) {
        synchronized(lock) {
            when {
                draggingJournalId != null -> {
                    val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)
                    val planeZ = SHELF_FOCUSED_Z + 0.34f
                    val denom = if (abs(ray.dir.z) > 1e-5f) ray.dir.z else -1f
                    val t = (planeZ - ray.origin.z) / denom
                    val wx = ray.origin.x + ray.dir.x * t
                    val wy = ray.origin.y + ray.dir.y * t

                    dragCardVelX = (dragCardVelX * 0.55f + (wx - dragCardWorldX) * 42f * 0.45f).coerceIn(-12f, 12f)
                    dragCardVelY = (dragCardVelY * 0.55f + (wy - dragCardWorldY) * 42f * 0.45f).coerceIn(-12f, 12f)
                    dragCardWorldX = wx
                    dragCardWorldY = wy

                    // Smooth horizontal edge auto-scroll when dragging near left or right edge of Shelf viewport
                    val leftZone = viewportW * 0.14f
                    val rightZone = viewportW * 0.86f
                    dragEdgeScrollDir = when {
                        screenX < leftZone -> -1f
                        screenX > rightZone -> 1f
                        else -> 0f
                    }

                    evaluateHoveredShelfReorderSlotLocked()
                }
                draggingPageId != null && isCrossJournalShelfDrag -> {
                    lastDragScreenX = screenX
                    lastDragScreenY = screenY
                    val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)
                    val planeZ = SHELF_FOCUSED_Z + 0.42f
                    val denom = if (abs(ray.dir.z) > 1e-5f) ray.dir.z else -1f
                    val t = (planeZ - ray.origin.z) / denom
                    val wx = ray.origin.x + ray.dir.x * t
                    val wy = ray.origin.y + ray.dir.y * t

                    dragCardVelX = (dragCardVelX * 0.55f + (wx - dragCardWorldX) * 42f * 0.45f).coerceIn(-12f, 12f)
                    dragCardVelY = (dragCardVelY * 0.55f + (wy - dragCardWorldY) * 42f * 0.45f).coerceIn(-12f, 12f)
                    dragCardWorldX = wx
                    dragCardWorldY = wy

                    // Smooth horizontal edge auto-scroll when dragging a page stack near Shelf edges
                    val leftZone = viewportW * 0.14f
                    val rightZone = viewportW * 0.86f
                    dragEdgeScrollDir = when {
                        screenX < leftZone -> -1f
                        screenX > rightZone -> 1f
                        else -> 0f
                    }

                    evaluateCrossJournalShelfHoverLocked(screenX, screenY)
                    emitHudIfChanged(force = false)
                }
                draggingPageId != null -> {
                    lastDragScreenX = screenX
                    lastDragScreenY = screenY
                    val ray = Math3D.screenPointToRay(screenX, screenY, viewportW, viewportH, invViewProjMatrix)
                    val planeZ = 0.36f
                    val denom = if (abs(ray.dir.z) > 1e-5f) ray.dir.z else -1f
                    val t = (planeZ - ray.origin.z) / denom
                    val wx = ray.origin.x + ray.dir.x * t
                    val wy = ray.origin.y + ray.dir.y * t

                    dragCardVelX = (dragCardVelX * 0.55f + (wx - dragCardWorldX) * 42f * 0.45f).coerceIn(-12f, 12f)
                    dragCardVelY = (dragCardVelY * 0.55f + (wy - dragCardWorldY) * 42f * 0.45f).coerceIn(-12f, 12f)
                    dragCardWorldX = wx
                    dragCardWorldY = wy

                    // Top-edge cross-journal hotzone (active only when >= 2 journals exist)
                    val hotzoneBottomY = viewportH * (pagesSafeTopRatio + CROSS_JOURNAL_HOTZONE_EXTRA_RATIO).coerceIn(0.14f, 0.28f)
                    if (isCrossJournalHotzoneEligibleLocked() && screenY <= hotzoneBottomY) {
                        inTopCrossJournalHotzone = true
                        dragEdgeScrollDir = 0f
                    } else {
                        inTopCrossJournalHotzone = false
                        topHotzoneDwellSec = 0f

                        // Smooth edge auto-scroll when dragging near top or bottom of Grid viewport
                        val topZone = viewportH * (pagesSafeTopRatio + 0.08f)
                        val botZone = viewportH * (1f - pagesSafeBottomRatio - 0.08f)
                        dragEdgeScrollDir = when {
                            screenY < topZone -> -1f
                            screenY > botZone -> 1f
                            else -> 0f
                        }

                        evaluateHoveredReorderSlotLocked()
                    }
                    emitHudIfChanged(force = false)
                }
                else -> return
            }
        }
        onRequestFrame()
    }

    private fun evaluateHoveredShelfReorderSlotLocked() {
        val dragId = draggingJournalId ?: return
        val count = journals.size
        if (count < 2) return

        val spacing = computeShelfSpacingScalar()
        val scrollVal = shelfScroll.value
        val closestIdx = findClosestShelfSlotIndexAnalytic(
            worldX = dragCardWorldX,
            journalCount = count,
            shelfScrollValue = scrollVal,
            spacing = spacing,
            fallbackIndex = dragTargetIndex
        )

        var currentIdx = dragShelfCurrentIndex
        if (currentIdx !in journals.indices || journals[currentIdx].id != dragId) {
            currentIdx = journals.indexOfFirst { it.id == dragId }
            dragShelfCurrentIndex = currentIdx
        }
        if (currentIdx < 0 || closestIdx == currentIdx || closestIdx !in journals.indices) return

        val reordered = ArrayList<JournalEntity>(count)
        reordered.addAll(journals)
        val moved = reordered.removeAt(currentIdx)
        reordered.add(closestIdx, moved)
        journals = reordered
        dragTargetIndex = closestIdx
        dragShelfCurrentIndex = closestIdx

        // Only update visual X offset for books whose slot index actually changed.
        if (closestIdx > currentIdx) {
            for (newIdx in currentIdx until closestIdx) {
                val oldIdx = newIdx + 1
                val jId = reordered[newIdx].id
                val oldCenterX = (oldIdx - scrollVal) * spacing
                val newCenterX = (newIdx - scrollVal) * spacing
                val oldOx = shelfReorderOffsetX[jId] ?: 0f
                shelfReorderOffsetX[jId] = (oldCenterX + oldOx) - newCenterX
            }
        } else {
            for (newIdx in (closestIdx + 1)..currentIdx) {
                val oldIdx = newIdx - 1
                val jId = reordered[newIdx].id
                val oldCenterX = (oldIdx - scrollVal) * spacing
                val newCenterX = (newIdx - scrollVal) * spacing
                val oldOx = shelfReorderOffsetX[jId] ?: 0f
                shelfReorderOffsetX[jId] = (oldCenterX + oldOx) - newCenterX
            }
        }
        onHapticTick()
        emitHudIfChanged(force = true)
    }

    private fun evaluateHoveredReorderSlotLocked() {
        val dragId = draggingPageId ?: return
        val pageCount = pages.size
        if (pageCount < 2) return

        // Defensive sync in case session cache was cleared or pages changed unexpectedly
        var dragSet = dragPageIdSet
        var nonDragged = dragNonDraggedPages
        var draggedEntities = dragStackPages
        if (dragSet.isEmpty() || nonDragged.size + draggedEntities.size != pageCount) {
            val stackIds = if (draggingPageIds.isNotEmpty()) draggingPageIds else listOf(dragId)
            val rebuiltSet = HashSet<String>(stackIds.size)
            for (id in stackIds) rebuiltSet.add(id)
            val rebuiltNonDragged = ArrayList<PageEntity>((pageCount - rebuiltSet.size).coerceAtLeast(0))
            val rebuiltStack = ArrayList<PageEntity>(rebuiltSet.size)
            var firstDraggedIdx = -1
            var lastDraggedIdx = -1
            for (i in pages.indices) {
                val page = pages[i]
                if (page.id in rebuiltSet) {
                    rebuiltStack.add(page)
                    if (firstDraggedIdx < 0) firstDraggedIdx = i
                    lastDraggedIdx = i
                } else {
                    rebuiltNonDragged.add(page)
                }
            }
            dragSet = rebuiltSet
            nonDragged = rebuiltNonDragged
            draggedEntities = rebuiltStack
            dragPageIdSet = rebuiltSet
            dragNonDraggedPages = rebuiltNonDragged
            dragStackPages = rebuiltStack
            dragCurrentInsertIndex = if (rebuiltStack.isNotEmpty() && lastDraggedIdx - firstDraggedIdx + 1 == rebuiltStack.size) {
                firstDraggedIdx
            } else {
                -1
            }
        }

        val stackSize = draggedEntities.size
        if (stackSize == 0 || stackSize >= pageCount) return

        val gridScroll = gridScrollSpring.value
        val closestIdx = findClosestGridSlotIndexAnalytic(
            worldX = dragCardWorldX,
            worldY = dragCardWorldY,
            pageCount = pageCount,
            gridScroll = gridScroll,
            fallbackIndex = dragTargetIndex
        )
        val insertIdx = closestIdx.coerceIn(0, nonDragged.size)
        val oldInsert = dragCurrentInsertIndex
        if (insertIdx == oldInsert) return

        // Scalar grid geometry for zero-allocation affected-range offset computation
        val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
        val visH = Math3D.exactVisibleHeightAtDistance(baseCameraZ, fovYDeg)
        val visW = visH * aspect
        val cols = computeGridColumns()
        val marginX = visW * 0.045f
        val gap = visW * 0.028f
        val cardW = (visW - marginX * 2f - gap * (cols - 1)) / cols
        val cardH = cardW / 1.33f
        val startX = -visW * 0.5f + marginX + cardW * 0.5f
        val topSafeY = visH * (0.5f - (pagesSafeTopRatio + 0.025f))
        val topStartY = topSafeY - cardH * 0.5f
        val colStride = cardW + gap
        val rowStride = cardH + gap

        if (oldInsert >= 0) {
            val startAffected = minOf(oldInsert, insertIdx)
            val endAffected = maxOf(oldInsert, insertIdx)
            val movedForward = insertIdx > oldInsert
            for (j in startAffected until endAffected) {
                val oldIdx = if (movedForward) j + stackSize else j
                val newIdx = if (movedForward) j else j + stackSize
                val pId = nonDragged[j].id
                val oldCx = startX + (oldIdx % cols) * colStride
                val oldCy = topStartY - (oldIdx / cols) * rowStride + gridScroll
                val newCx = startX + (newIdx % cols) * colStride
                val newCy = topStartY - (newIdx / cols) * rowStride + gridScroll
                val oldOx = gridReorderOffsetX[pId] ?: 0f
                val oldOy = gridReorderOffsetY[pId] ?: 0f
                gridReorderOffsetX[pId] = (oldCx + oldOx) - newCx
                gridReorderOffsetY[pId] = (oldCy + oldOy) - newCy
            }
        } else {
            var nonDragIdx = 0
            for (oldIdx in pages.indices) {
                val page = pages[oldIdx]
                val pId = page.id
                if (pId in dragSet) continue
                val newIdx = if (nonDragIdx < insertIdx) nonDragIdx else nonDragIdx + stackSize
                nonDragIdx++
                if (newIdx != oldIdx) {
                    val oldCx = startX + (oldIdx % cols) * colStride
                    val oldCy = topStartY - (oldIdx / cols) * rowStride + gridScroll
                    val newCx = startX + (newIdx % cols) * colStride
                    val newCy = topStartY - (newIdx / cols) * rowStride + gridScroll
                    val oldOx = gridReorderOffsetX[pId] ?: 0f
                    val oldOy = gridReorderOffsetY[pId] ?: 0f
                    gridReorderOffsetX[pId] = (oldCx + oldOx) - newCx
                    gridReorderOffsetY[pId] = (oldCy + oldOy) - newCy
                }
            }
        }

        val reordered = ArrayList<PageEntity>(pageCount)
        for (i in 0 until insertIdx) {
            reordered.add(nonDragged[i])
        }
        reordered.addAll(draggedEntities)
        for (i in insertIdx until nonDragged.size) {
            reordered.add(nonDragged[i])
        }
        pages = reordered
        dragTargetIndex = insertIdx
        dragCurrentInsertIndex = insertIdx
        onHapticTick()
    }

    fun onReorderDragCancel() {
        onReorderDragEnd(cancelled = true)
    }

    fun onReorderDragEnd(cancelled: Boolean = false) {
        val commitGridTriples = mutableListOf<Triple<String, String, Int>>()
        var commitGridOrder: Pair<String, List<String>>? = null
        var commitShelfPair: Pair<String, Int>? = null
        var commitCrossJournalDrop: Triple<String, List<String>, String>? = null
        var reopenSourceJournalId: String? = null
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            val dragJournalId = draggingJournalId
            val dragPageId = draggingPageId
            when {
                dragJournalId != null -> {
                    if (cancelled) {
                        journals = resolveRestoredShelfJournalOrderLocked(journals, dragInitialJournalOrder)
                        val maxIdx = (journals.size - 1).coerceAtLeast(0)
                        val restoredTarget = (dragInitialShelfScrollTarget ?: shelfScroll.target)
                            .coerceIn(0f, maxIdx.toFloat())
                        shelfScroll.target = restoredTarget
                        lastHapticBookIndex = restoredTarget.roundToInt().coerceIn(0, maxIdx)
                        shelfReorderOffsetX.clear()
                        settlingDragJournalId = null
                        draggingJournalId = null
                        dragTargetIndex = -1
                        dragShelfCurrentIndex = -1
                        dragEdgeScrollDir = 0f
                        dragInitialJournalOrder = emptyList()
                        dragInitialShelfScrollTarget = null
                        dragLiftSpring.target = 0f
                        emitHudIfChanged(force = true)
                    } else {
                        val finalIdx = journals.indexOfFirst { it.id == dragJournalId }
                            .coerceIn(0, (journals.size - 1).coerceAtLeast(0))
                        val keepSettling = dragLiftSpring.value >= DRAG_SETTLE_CLEAR_THRESHOLD
                        if (keepSettling) {
                            // Visual pose (X/Y/Z lift, scale, tilt, shadow) settles smoothly via dragLiftSpring -> 0.
                            shelfReorderOffsetX.remove(dragJournalId)
                            settlingDragJournalId = dragJournalId
                            settlingDragPageId = null
                            settlingDragPageIds = emptyList()
                        } else {
                            val targetSlot = computeShelfSlot(finalIdx)
                            shelfReorderOffsetX[dragJournalId] = dragCardWorldX - targetSlot.centerX
                            settlingDragJournalId = null
                        }
                        shelfScroll.target = finalIdx.toFloat()
                        lastHapticBookIndex = finalIdx
                        draggingJournalId = null
                        dragTargetIndex = -1
                        dragShelfCurrentIndex = -1
                        dragEdgeScrollDir = 0f
                        dragInitialJournalOrder = emptyList()
                        dragInitialShelfScrollTarget = null
                        dragLiftSpring.target = 0f
                        commitShelfPair = dragJournalId to finalIdx
                        emitHudIfChanged(force = true)
                    }
                }
                dragPageId != null && isCrossJournalShelfDrag -> {
                    val sourceId = dragSourceJournalId
                    val targetId = crossJournalHoveredJournalId
                    val stackIds = if (draggingPageIds.isNotEmpty()) draggingPageIds.toList() else listOf(dragPageId)
                    val restoreMultiSelect = dragStartedInMultiSelect
                    val restoreFanSpread = dragStartedFromFanSpread
                    val shouldCommitDrop = !cancelled &&
                        sourceId != null &&
                        targetId != null &&
                        targetId != sourceId &&
                        stackIds.isNotEmpty()

                    if (shouldCommitDrop) {
                        val targetIdx = journals.indexOfFirst { it.id == targetId }
                        if (targetIdx >= 0) {
                            shelfScroll.target = targetIdx.toFloat()
                        }
                        val token = nextCrossJournalDropToken++
                        lastCrossJournalDropRequest = CrossJournalDropRequest(
                            token = token,
                            sourceJournalId = sourceId,
                            pageIds = stackIds,
                            targetJournalId = targetId
                        )
                        isMultiSelectMode = false
                        selectedPageIds = emptySet()
                        clearPageDragStateLocked(restoreInitialOrder = false)
                        commitCrossJournalDrop = Triple(sourceId, stackIds, targetId)
                        onHapticTick()
                        emitHudIfChanged(force = true)
                    } else {
                        // Dropped on source journal, empty shelf area, or cancelled -> fly back smoothly with zero data changes.
                        clearPageDragStateLocked(restoreInitialOrder = true)
                        if (sourceId != null) {
                            activeJournalId = sourceId
                            val srcIdx = journals.indexOfFirst { it.id == sourceId }
                            if (srcIdx >= 0) {
                                shelfScroll.target = srcIdx.toFloat()
                            }
                            if (restoreFanSpread) {
                                isMultiSelectMode = false
                                mode = SceneMode.FAN_SPREAD
                                gridFanSpring.snapTo(0f)
                                if (pages.isNotEmpty()) {
                                    val restoredIdx = pages.indexOfFirst { it.id == dragPageId }
                                        .let { if (it >= 0) it else fanPageSpring.value.roundToInt() }
                                        .coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                                    accordionFlipActive = false
                                    fanPageSpring.snapTo(restoredIdx.toFloat())
                                    lastHapticPageIndex = restoredIdx
                                    recordRememberedPageIndexLocked(sourceId, restoredIdx, pageChangesToNotify)
                                }
                            } else {
                                isMultiSelectMode = restoreMultiSelect
                                mode = SceneMode.GRID
                                gridFanSpring.snapTo(1f)
                            }
                            launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
                            reopenSourceJournalId = sourceId
                        }
                        emitHudIfChanged(force = true)
                    }
                }
                dragPageId != null -> {
                    val stackIds = if (draggingPageIds.isNotEmpty()) draggingPageIds.toList() else listOf(dragPageId)
                    val initialIds = dragInitialPageOrder.map { it.id }
                    val restoreFanSpread = dragStartedFromFanSpread
                    val jId = activeJournalId ?: dragSourceJournalId
                    if (cancelled) {
                        clearPageDragStateLocked(restoreInitialOrder = true)
                        gridReorderOffsetX.clear()
                        gridReorderOffsetY.clear()
                        if (restoreFanSpread) {
                            mode = SceneMode.FAN_SPREAD
                            gridFanSpring.target = 0f
                            if (pages.isNotEmpty()) {
                                val restoredIdx = pages.indexOfFirst { it.id == dragPageId }
                                    .let { if (it >= 0) it else fanPageSpring.value.roundToInt() }
                                    .coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                                accordionFlipActive = false
                                fanPageSpring.snapTo(restoredIdx.toFloat())
                                lastHapticPageIndex = restoredIdx
                                recordRememberedPageIndexLocked(jId, restoredIdx, pageChangesToNotify)
                            }
                        }
                        emitHudIfChanged(force = true)
                    } else {
                        val finalIdx = pages.indexOfFirst { it.id == dragPageId }
                            .coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                        val keepSettling = dragLiftSpring.value >= DRAG_SETTLE_CLEAR_THRESHOLD
                        if (keepSettling) {
                            // Visual pose (X/Y/Z lift, scale, tilt, shadow) settles smoothly via dragLiftSpring -> 0.
                            stackIds.forEach { id ->
                                gridReorderOffsetX.remove(id)
                                gridReorderOffsetY.remove(id)
                            }
                            settlingDragPageId = dragPageId
                            settlingDragPageIds = stackIds
                            settlingDragJournalId = null
                        } else {
                            val targetSlot = computeGridCardSlot(finalIdx)
                            gridReorderOffsetX[dragPageId] = dragCardWorldX - targetSlot.cx
                            gridReorderOffsetY[dragPageId] = dragCardWorldY - targetSlot.cy
                            settlingDragPageId = null
                            settlingDragPageIds = emptyList()
                        }

                        val finalIds = pages.map { it.id }
                        if (jId != null) {
                            if (stackIds.size <= 1) {
                                commitGridTriples.add(Triple(jId, dragPageId, finalIdx))
                            } else if (initialIds.size == finalIds.size && initialIds != finalIds) {
                                commitGridOrder = jId to finalIds
                            }
                        }

                        draggingPageId = null
                        draggingPageIds = emptyList()
                        dragTargetIndex = -1
                        dragEdgeScrollDir = 0f
                        dragSourceJournalId = null
                        dragInitialPageOrder = emptyList()
                        dragStackPages = emptyList()
                        dragPageIdSet = emptySet()
                        dragNonDraggedPages = emptyList()
                        dragCurrentInsertIndex = -1
                        dragStartedInMultiSelect = false
                        dragStartedFromFanSpread = false
                        isCrossJournalShelfDrag = false
                        crossJournalHoveredJournalId = null
                        inTopCrossJournalHotzone = false
                        topHotzoneDwellSec = 0f
                        dragLiftSpring.target = 0f
                        if (restoreFanSpread) {
                            mode = SceneMode.FAN_SPREAD
                            gridFanSpring.target = 0f
                            if (pages.isNotEmpty()) {
                                accordionFlipActive = false
                                fanPageSpring.snapTo(finalIdx.toFloat())
                                lastHapticPageIndex = finalIdx
                                recordRememberedPageIndexLocked(jId, finalIdx, pageChangesToNotify)
                            }
                        }
                        emitHudIfChanged(force = true)
                    }
                }
                else -> return
            }
        }
        commitShelfPair?.let { (jId, idx) ->
            onShelfJournalReordered(jId, idx)
        }
        commitGridTriples.forEach { (jId, pId, idx) ->
            onGridPageReordered(jId, pId, idx)
        }
        commitGridOrder?.let { (jId, orderedPageIds) ->
            onGridPagesOrderCommitted(jId, orderedPageIds)
        }
        commitCrossJournalDrop?.let { (srcId, pageIds, targetId) ->
            onCrossJournalPagesDropped(srcId, pageIds, targetId)
        }
        reopenSourceJournalId?.let { srcId ->
            onJournalOpened(srcId)
        }
        pageChangesToNotify.forEach { (jId, idx) ->
            onJournalLastPageChanged(jId, idx)
        }
        onRequestFrame()
    }

    /**
     * Immediately interrupts any in-progress accordion inertia flip on finger touchdown so the user can
     * brake a fast multi-page fling at any instant with zero jump or continued coasting.
     * Returns true if an active flip was interrupted.
     */
    fun interruptActiveFanFlip(): Boolean {
        val interrupted = synchronized(lock) {
            if (mode == SceneMode.FAN_SPREAD && (accordionFlipActive || abs(fanPageSpring.velocity) > 0.35f)) {
                accordionFlipActive = false
                accordionFlipInitSlope = 0f
                fanPageSpring.snapTo(fanPageSpring.value)
                fanDragTargetPage = fanPageSpring.value
                dragStartFanPos = fanPageSpring.value
                smoothedDragOmega = 0f
                emitHudIfChanged(force = false)
                true
            } else {
                false
            }
        }
        if (interrupted) onRequestFrame()
        return interrupted
    }

    /** Settles the accordion cleanly to the nearest legal integer page (e.g. after a touch-down brake without drag). */
    fun settleFanPageToNearest() {
        synchronized(lock) {
            if (mode == SceneMode.FAN_SPREAD) {
                settleFanPageToNearestLocked()
                emitHudIfChanged(force = true)
            }
        }
        onRequestFrame()
    }

    fun onDragStart(startScreenX: Float, startScreenY: Float) {
        synchronized(lock) {
            isDragging = true
            isDraggingFan = (mode == SceneMode.FAN_SPREAD)
            accordionFlipActive = false
            accordionFlipInitSlope = 0f
            fanPageSpring.velocity = 0f
            fanPageSpring.target = fanPageSpring.value
            dragStartScreenX = startScreenX
            dragStartFanPos = fanPageSpring.value
            fanDragTargetPage = fanPageSpring.value
            smoothedDragOmega = 0f
            boundaryThresholdHapticFired = false
            updateTouchCurlBiasY(startScreenY)
        }
    }

    fun onDragMove(curScreenX: Float, curScreenY: Float, dxPx: Float, dyPx: Float) {
        synchronized(lock) {
            if (isPinching || mode == SceneMode.CANVAS_HANDOFF) return
            val aspect = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
            val visH = Math3D.exactVisibleHeightAtDistance(baseCameraZ, fovYDeg)
            val visW = visH * aspect
            val worldDx = (dxPx / viewportW.coerceAtLeast(1)) * visW
            val worldDy = (dyPx / viewportH.coerceAtLeast(1)) * visH

            when (mode) {
                SceneMode.SHELF -> {
                    val (_, _, spacing) = computeShelfMetrics()
                    val deltaBooks = -worldDx / spacing.coerceAtLeast(0.5f)
                    val maxIdx = (journals.size - 1).coerceAtLeast(0).toFloat()
                    val next = applyShelfOverscrollDamping(
                        cur = shelfScroll.value,
                        delta = deltaBooks,
                        maxIdx = maxIdx
                    )
                    shelfScroll.snapTo(next)
                }
                SceneMode.GRID -> {
                    val maxScroll = computeMaxGridScroll()
                    val maxOverscroll = (visH * GRID_OVERSCROLL_LIMIT_RATIO).coerceAtLeast(0.25f)
                    val next = applyGridOverscrollDamping(
                        cur = gridScrollSpring.value,
                        delta = -worldDy,
                        maxScroll = maxScroll,
                        maxOverscroll = maxOverscroll
                    )
                    gridScrollSpring.snapTo(next)
                }
                SceneMode.FAN_SPREAD -> {
                    val fm = computeFanSpreadMetrics()
                    val maxPage = (pages.size - 1).coerceAtLeast(0).toFloat()
                    // 1:1 Direct horizontal Z-fold strip tracking inside [0, maxPage], with progressive
                    // rubber-band elastic damping beyond first/last page boundaries.
                    val spreadSpanPx = (fm.spreadW / visW.coerceAtLeast(0.1f)) * viewportW * 0.82f
                    val totalDeltaPages = -(curScreenX - dragStartScreenX) / spreadSpanPx.coerceAtLeast(120f)
                    val rawNext = dragStartFanPos + totalDeltaPages
                    val next = applyFanBoundaryDamping(rawNext, maxPage)
                    val stepDelta = next - fanDragTargetPage
                    smoothedDragOmega = smoothedDragOmega * 0.65f + (stepDelta * 55f) * 0.35f

                    fanDragTargetPage = next
                    fanPageSpring.target = next

                    val overscrollMag = when {
                        next < 0f -> -next
                        next > maxPage -> next - maxPage
                        else -> 0f
                    }
                    val reachedThreshold = overscrollMag >= FAN_BOUNDARY_TRIGGER_THRESHOLD
                    if (reachedThreshold && !boundaryThresholdHapticFired) {
                        boundaryThresholdHapticFired = true
                        onHapticTick()
                    } else if (!reachedThreshold) {
                        boundaryThresholdHapticFired = false
                    }
                    updateTouchCurlBiasY(curScreenY)
                }
                SceneMode.CANVAS_HANDOFF -> Unit
            }
            emitHudIfChanged(force = false)
        }
        onRequestFrame()
    }

    private fun updateTouchCurlBiasY(screenY: Float) {
        val normY = ((screenY / viewportH.coerceAtLeast(1)) - 0.5f) * 2.4f
        touchCurlBiasY.target = normY.coerceIn(-1f, 1f)
    }

    fun onDragEnd(velXPxPerSec: Float, velYPxPerSec: Float) {
        var didReturnToShelf = false
        var createNewPageRequest: Pair<String, Int?>? = null
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        synchronized(lock) {
            isDragging = false
            isDraggingFan = false
            boundaryThresholdHapticFired = false
            touchCurlBiasY.target = 0f
            val (visW, visH) = visibleWorldSizeAtZ0()
            when (mode) {
                SceneMode.SHELF -> {
                    val (_, _, spacing) = computeShelfMetrics()
                    val maxIdx = (journals.size - 1).coerceAtLeast(0).toFloat()
                    val worldVelX = (velXPxPerSec / viewportW.coerceAtLeast(1)) * visW
                    var bookVel = -worldVelX / spacing.coerceAtLeast(0.5f)
                    if ((shelfScroll.value < 0f && bookVel < 0f) ||
                        (shelfScroll.value > maxIdx && bookVel > 0f)
                    ) {
                        bookVel *= 0.25f
                    }
                    val projected = shelfScroll.value + bookVel * 0.18f
                    val snapped = projected.roundToInt().coerceIn(0, (journals.size - 1).coerceAtLeast(0))
                    shelfScroll.velocity = bookVel
                    shelfScroll.target = snapped.toFloat()
                }
                SceneMode.GRID -> {
                    val maxScroll = computeMaxGridScroll()
                    val worldVelY = (velYPxPerSec / viewportH.coerceAtLeast(1)) * visH
                    var scrollVel = -worldVelY
                    if ((gridScrollSpring.value < 0f && scrollVel < 0f) ||
                        (gridScrollSpring.value > maxScroll && scrollVel > 0f)
                    ) {
                        scrollVel *= 0.25f
                    }
                    gridScrollSpring.velocity = scrollVel
                    gridScrollSpring.target = gridScrollSpring.value + scrollVel * 0.22f
                    clampGridScroll(snap = false)
                }
                SceneMode.FAN_SPREAD -> {
                    val maxPage = (pages.size - 1).coerceAtLeast(0).toFloat()
                    val cur = fanPageSpring.value
                    val boundaryPos = if (fanDragTargetPage < 0f || fanDragTargetPage > maxPage) {
                        fanDragTargetPage
                    } else {
                        cur
                    }
                    when {
                        boundaryPos <= -FAN_BOUNDARY_TRIGGER_THRESHOLD -> {
                            backToShelfLocked()?.let { pageChangesToNotify.add(it) }
                            didReturnToShelf = true
                        }
                        boundaryPos < 0f -> {
                            fanDragTargetPage = 0f
                            launchAccordionFlipTo(0f, initialSpeed = 0f)
                            recordRememberedPageIndexLocked(activeJournalId, 0, pageChangesToNotify)
                        }
                        boundaryPos >= maxPage + FAN_BOUNDARY_TRIGGER_THRESHOLD -> {
                            fanDragTargetPage = maxPage
                            launchAccordionFlipTo(maxPage, initialSpeed = 0f)
                            val jId = activeJournalId ?: focusedJournal()?.id
                            if (jId != null) {
                                pendingFocusPageId = null
                                pendingAutoFlipNewPageFromCount = pages.size
                                createNewPageRequest = jId to pages.lastIndex.takeIf { it >= 0 }
                            }
                        }
                        boundaryPos > maxPage -> {
                            fanDragTargetPage = maxPage
                            launchAccordionFlipTo(maxPage, initialSpeed = 0f)
                            recordRememberedPageIndexLocked(activeJournalId, maxPage.toInt(), pageChangesToNotify)
                        }
                        else -> {
                            val fm = computeFanSpreadMetrics()
                            val worldVelX = (velXPxPerSec / viewportW.coerceAtLeast(1)) * visW
                            val rawPageVel = -worldVelX / (fm.spreadW * 0.85f).coerceAtLeast(0.5f)
                            val pageVel = (if (abs(rawPageVel) > 0.08f) rawPageVel else smoothedDragOmega)
                                .coerceIn(-14f, 14f)
                            val targetIdx = computeFanInertiaTargetPage(
                                currentPos = cur,
                                pageVel = pageVel,
                                pageCount = pages.size
                            )
                            val signedDist = targetIdx.toFloat() - cur
                            val visualVel = fanPageSpring.velocity
                            val releaseSpeed = if (abs(visualVel) > 0.05f && visualVel * signedDist > 0f) {
                                val minBound = min(abs(visualVel) * 0.65f, abs(visualVel) * 1.35f)
                                val maxBound = max(abs(visualVel) * 0.65f, abs(visualVel) * 1.35f)
                                val blended = visualVel * 0.65f + pageVel * 0.35f
                                val sign = if (signedDist >= 0f) 1f else -1f
                                sign * abs(blended).coerceIn(minBound, maxBound)
                            } else {
                                pageVel
                            }
                            recordRememberedPageIndexLocked(activeJournalId, targetIdx, pageChangesToNotify)
                            launchAccordionFlipTo(targetIdx.toFloat(), initialSpeed = releaseSpeed)
                        }
                    }
                }
                SceneMode.CANVAS_HANDOFF -> Unit
            }
            emitHudIfChanged(force = false)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        if (didReturnToShelf) {
            onReturnedToShelf()
        }
        createNewPageRequest?.let { (journalId, insertAfterIdx) ->
            onRequestCreateNewPage(journalId, insertAfterIdx)
        }
        onRequestFrame()
    }

    private fun syncFanPageToRememberedLocked(journalId: String) {
        if (pages.isEmpty() || pages.first().journalId != journalId) return
        val restoredIdx = (rememberedPageIndexByJournal[journalId] ?: 0).coerceIn(0, pages.lastIndex)
        accordionFlipActive = false
        fanPageSpring.snapTo(restoredIdx.toFloat())
        lastHapticPageIndex = restoredIdx
    }

    private fun isPointInFocusedShelfPinchRegionLocked(focusX: Float, focusY: Float, ray: Ray3D): Boolean {
        if (journals.isEmpty()) return false
        val topPx = viewportH * shelfSafeTopRatio
        val bottomPx = viewportH * (1f - shelfSafeBottomRatio)
        if (focusY < topPx || focusY > bottomPx) return false
        val focusedIdx = shelfScroll.value.roundToInt().coerceIn(0, journals.lastIndex)
        val slot = computeShelfSlot(focusedIdx)
        if (abs(ray.dir.z) < 1e-5f) return false
        val t = (slot.z - ray.origin.z) / ray.dir.z
        if (t <= 0f) return false
        val wx = ray.origin.x + ray.dir.x * t
        val wy = ray.origin.y + ray.dir.y * t
        val sw = slot.width * slot.scale
        val sh = slot.height * slot.scale
        val centerY = slot.bottomY + sh * 0.5f
        return abs(wx - slot.centerX) <= sw * 0.65f && abs(wy - centerY) <= sh * 0.60f
    }

    fun onPinchBegin(focusX: Float, focusY: Float) {
        if (isDraggingReorderItem) {
            onReorderDragEnd()
        }
        synchronized(lock) {
            if (mode == SceneMode.GRID && isMultiSelectMode) {
                isPinching = false
                pinchTargetJournalId = null
                pinchTargetPageId = null
                pinchStartShelfScrollTarget = null
                pinchStartActiveJournalId = null
                return
            }
            settlingDragPageId = null
            settlingDragPageIds = emptyList()
            settlingDragJournalId = null
            isPinching = true
            isDragging = false
            isDraggingFan = false
            bookOpenAnimActive = false
            if (mode == SceneMode.FAN_SPREAD) {
                accordionFlipActive = false
                if (pages.isNotEmpty()) {
                    fanPageSpring.target = fanPageSpring.value.roundToInt().coerceIn(0, pages.lastIndex).toFloat()
                }
            }
            pinchStartMode = mode
            pinchStartOpen = bookOpenSpring.value
            pinchStartGridFan = gridFanSpring.value
            pinchStartZoom = canvasZoomSpring.value
            pinchAccumScale = 1f
            pinchTargetJournalId = null
            pinchStartShelfScrollTarget = if (mode == SceneMode.SHELF) shelfScroll.target else null
            pinchStartActiveJournalId = if (mode == SceneMode.SHELF) activeJournalId else null

            val ray = Math3D.screenPointToRay(focusX, focusY, viewportW, viewportH, invViewProjMatrix)
            pinchTargetPageId = when (mode) {
                SceneMode.SHELF -> {
                    updateShelfRaycastObbsLocked()
                    val hit = pickClosest(ray, shelfObbList)
                    if (hit != null) {
                        pinchTargetJournalId = hit.id
                        activeJournalId = hit.id
                        val hitIdx = journals.indexOfFirst { it.id == hit.id }
                        if (hitIdx >= 0) {
                            shelfScroll.target = hitIdx.toFloat()
                        }
                        syncFanPageToRememberedLocked(hit.id)
                        emitHudIfChanged(force = true)
                    } else {
                        val focused = focusedJournal()
                        if (focused != null && isPointInFocusedShelfPinchRegionLocked(focusX, focusY, ray)) {
                            pinchTargetJournalId = focused.id
                            syncFanPageToRememberedLocked(focused.id)
                        }
                    }
                    null
                }
                SceneMode.GRID -> {
                    updateGridRaycastObbsLocked(visibleOnly = true)
                    pickClosest(ray, gridObbList)?.id ?: pages.firstOrNull()?.id
                }
                SceneMode.FAN_SPREAD -> {
                    updateFanRaycastObbLocked()
                    fanSpreadObb?.id ?: pages.firstOrNull()?.id
                }
                else -> null
            }
        }
        onRequestFrame()
    }

    fun onPinchScale(scaleFactor: Float) {
        synchronized(lock) {
            if (!isPinching) return
            pinchAccumScale = (pinchAccumScale * scaleFactor).coerceIn(0.10f, 3.2f)
            val delta = pinchAccumScale - 1f
            val gridFanGain = 1.65f
            val fanToShelfBookCloseGain = 2.2f

            when (pinchStartMode) {
                SceneMode.SHELF -> {
                    val targetJournalId = pinchTargetJournalId
                    if (targetJournalId != null) {
                        val shelfBookOpenGain = 1.1f
                        val shelfCanvasZoomGain = 1.15f
                        if (delta > 0f) {
                            gridFanSpring.snapTo(0f)
                            activeJournalId = targetJournalId
                            syncFanPageToRememberedLocked(targetJournalId)
                            val rawOpen = pinchStartOpen + delta * shelfBookOpenGain
                            if (rawOpen <= 1f) {
                                bookOpenSpring.snapTo(rawOpen.coerceIn(0f, 1f))
                                canvasZoomSpring.snapTo(0f)
                                zoomingPageId = null
                            } else {
                                bookOpenSpring.snapTo(1f)
                                val targetPagesLoaded = pages.isNotEmpty() && pages.first().journalId == targetJournalId
                                if (targetPagesLoaded) {
                                    val deltaToReachOpen = (1f - pinchStartOpen).coerceIn(0f, 1f) / shelfBookOpenGain
                                    val remainingPosDelta = (delta - deltaToReachOpen).coerceAtLeast(0f)
                                    val pageIdx = fanPageSpring.value.roundToInt().coerceIn(0, pages.lastIndex)
                                    zoomingPageId = pages[pageIdx].id
                                    val z = (pinchStartZoom + remainingPosDelta * shelfCanvasZoomGain).coerceIn(0f, 1f)
                                    canvasZoomSpring.snapTo(z)
                                } else {
                                    canvasZoomSpring.snapTo(0f)
                                    zoomingPageId = null
                                }
                            }
                        } else {
                            canvasZoomSpring.snapTo(0f)
                            zoomingPageId = null
                            bookOpenSpring.snapTo(0f)
                        }
                    }
                }
                SceneMode.GRID -> {
                    if (isMultiSelectMode) return
                    if (delta < 0f) {
                        // Pinch in -> keep grid layout and fold book back to Shelf; zero conflicting canvas zoom spring
                        canvasZoomSpring.snapTo(0f)
                        zoomingPageId = null
                        gridFanSpring.snapTo(pinchStartGridFan.coerceIn(0f, 1f))
                        val p = (pinchStartOpen + delta * 1.4f).coerceIn(0f, 1f)
                        bookOpenSpring.snapTo(p)
                    } else if (delta > 0f) {
                        // Pinch out -> Stage 1: drive gridFanSpring 1f -> 0f into FAN_SPREAD;
                        // Stage 2: once gridFanSpring reaches 0f, continue outward delta into canvasZoomSpring 0f -> 1f.
                        bookOpenSpring.snapTo(1f)
                        val targetPageIdx = pinchTargetPageId?.let { targetId ->
                            pages.indexOfFirst { it.id == targetId }.takeIf { it >= 0 }
                        }
                        if (targetPageIdx != null) {
                            accordionFlipActive = false
                            fanPageSpring.snapTo(targetPageIdx.toFloat())
                        }
                        val rawGridFan = pinchStartGridFan - delta * gridFanGain
                        if (rawGridFan > 0f) {
                            gridFanSpring.snapTo(rawGridFan.coerceIn(0f, 1f))
                            canvasZoomSpring.snapTo(0f)
                            zoomingPageId = null
                        } else {
                            gridFanSpring.snapTo(0f)
                            val deltaToReachFan = pinchStartGridFan.coerceIn(0f, 1f) / gridFanGain
                            val remainingPosDelta = (delta - deltaToReachFan).coerceAtLeast(0f)
                            if (pinchTargetPageId != null) {
                                zoomingPageId = pinchTargetPageId
                                val z = (pinchStartZoom + remainingPosDelta * 1.15f).coerceIn(0f, 1f)
                                canvasZoomSpring.snapTo(z)
                            } else {
                                canvasZoomSpring.snapTo(0f)
                                zoomingPageId = null
                            }
                        }
                    }
                }
                SceneMode.FAN_SPREAD -> {
                    if (delta < 0f) {
                        // Pinch in -> Stage 1: scatter Fan Spread into 3D Grid (gridFanSpring 0f -> 1f);
                        // Stage 2: once gridFanSpring reaches 1f, seamlessly continue remaining negative delta
                        // into bookOpenSpring (1f -> 0f) toward SHELF.
                        canvasZoomSpring.snapTo(0f)
                        zoomingPageId = null
                        val rawGridFan = pinchStartGridFan - delta * gridFanGain
                        if (rawGridFan <= 1f) {
                            gridFanSpring.snapTo(rawGridFan.coerceIn(0f, 1f))
                            bookOpenSpring.snapTo(pinchStartOpen.coerceIn(0f, 1f))
                        } else {
                            gridFanSpring.snapTo(1f)
                            val deltaToReachGrid = (1f - pinchStartGridFan).coerceIn(0f, 1f) / gridFanGain
                            val remainingNegDelta = ((-delta) - deltaToReachGrid).coerceAtLeast(0f)
                            val p = (pinchStartOpen - remainingNegDelta * fanToShelfBookCloseGain).coerceIn(0f, 1f)
                            bookOpenSpring.snapTo(p)
                        }
                    } else if (delta > 0f) {
                        // Pinch out -> restore fully open Fan Spread and zoom into Canvas
                        bookOpenSpring.snapTo(1f)
                        gridFanSpring.snapTo(0f)
                        if (pinchTargetPageId != null) {
                            zoomingPageId = pinchTargetPageId
                            val z = (pinchStartZoom + delta * 1.15f).coerceIn(0f, 1f)
                            canvasZoomSpring.snapTo(z)
                        }
                    }
                }
                SceneMode.CANVAS_HANDOFF -> Unit
            }
            emitHudIfChanged(force = false)
        }
        onRequestFrame()
    }

    fun onPinchEnd() {
        val pageChangesToNotify = mutableListOf<Pair<String, Int>>()
        var pendingOpenJournalId: String? = null
        var pendingShelfZoomPair: Pair<String, String>? = null
        var shouldBackToShelf = false
        var pendingZoomPageId: String? = null
        synchronized(lock) {
            if (!isPinching) return
            isPinching = false
            val targetShelfJournalId = pinchTargetJournalId
            pinchTargetJournalId = null
            val savedShelfScrollTarget = pinchStartShelfScrollTarget
            val savedActiveJournalId = pinchStartActiveJournalId
            pinchStartShelfScrollTarget = null
            pinchStartActiveJournalId = null

            when (pinchStartMode) {
                SceneMode.SHELF -> {
                    val zoomPageId = zoomingPageId
                    if (canvasZoomSpring.value > 0.34f && targetShelfJournalId != null && zoomPageId != null) {
                        pendingShelfZoomPair = targetShelfJournalId to zoomPageId
                    } else if (bookOpenSpring.value > 0.34f && targetShelfJournalId != null) {
                        canvasZoomSpring.target = 0f
                        zoomingPageId = null
                        pendingOpenJournalId = targetShelfJournalId
                    } else {
                        canvasZoomSpring.target = 0f
                        zoomingPageId = null
                        if (savedShelfScrollTarget != null) {
                            val maxIdx = (journals.size - 1).coerceAtLeast(0).toFloat()
                            shelfScroll.target = savedShelfScrollTarget.coerceIn(0f, maxIdx)
                        }
                        if (bookOpenSpring.value > 0.001f) {
                            launchBookOpenTransition(target = 0f, baseDurationSec = BOOK_CLOSE_DURATION_SEC)
                        } else {
                            activeJournalId = savedActiveJournalId?.takeIf { savedId ->
                                journals.any { it.id == savedId }
                            }
                        }
                    }
                }
                SceneMode.GRID -> {
                    if (isMultiSelectMode) {
                        launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
                        gridFanSpring.target = 1f
                        canvasZoomSpring.target = 0f
                        zoomingPageId = null
                    } else {
                        when {
                            bookOpenSpring.value < 0.66f -> {
                                shouldBackToShelf = true
                            }
                            canvasZoomSpring.value > 0.34f && zoomingPageId != null -> {
                                gridFanSpring.target = 0f
                                pendingZoomPageId = zoomingPageId
                            }
                            gridFanSpring.value < 0.62f -> {
                                mode = SceneMode.FAN_SPREAD
                                launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
                                gridFanSpring.target = 0f
                                canvasZoomSpring.target = 0f
                                zoomingPageId = null
                                if (pages.isNotEmpty()) {
                                    val targetIdx = pinchTargetPageId?.let { targetId ->
                                        pages.indexOfFirst { it.id == targetId }.takeIf { it >= 0 }
                                    } ?: computeGridVisibleCenterPageIndexLocked()
                                    accordionFlipActive = false
                                    fanPageSpring.snapTo(targetIdx.toFloat())
                                    lastHapticPageIndex = targetIdx
                                    recordRememberedPageIndexLocked(activeJournalId, targetIdx, pageChangesToNotify)
                                }
                            }
                            else -> {
                                launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
                                gridFanSpring.target = 1f
                                canvasZoomSpring.target = 0f
                                zoomingPageId = null
                            }
                        }
                    }
                }
                SceneMode.FAN_SPREAD -> {
                    when {
                        bookOpenSpring.value < 0.66f -> {
                            shouldBackToShelf = true
                        }
                        gridFanSpring.value > 0.38f -> {
                            mode = SceneMode.GRID
                            launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
                            gridFanSpring.target = 1f
                            canvasZoomSpring.target = 0f
                            zoomingPageId = null
                            settleFanPageToNearestLocked()
                            if (pages.isNotEmpty()) {
                                val focusedIdx = fanPageSpring.target.roundToInt().coerceIn(0, pages.lastIndex)
                                gridScrollSpring.target = computeGridScrollToCenterPageLocked(focusedIdx)
                                recordRememberedPageIndexLocked(activeJournalId, focusedIdx, pageChangesToNotify)
                            } else {
                                clampGridScroll(snap = false)
                            }
                        }
                        canvasZoomSpring.value > 0.34f && zoomingPageId != null -> {
                            gridFanSpring.target = 0f
                            pendingZoomPageId = zoomingPageId
                        }
                        else -> {
                            launchBookOpenTransition(target = 1f, baseDurationSec = BOOK_OPEN_DURATION_SEC)
                            gridFanSpring.target = 0f
                            canvasZoomSpring.target = 0f
                            zoomingPageId = null
                            settleFanPageToNearestLocked()
                        }
                    }
                }
                SceneMode.CANVAS_HANDOFF -> Unit
            }
            if (pendingShelfZoomPair == null && pendingOpenJournalId == null && !shouldBackToShelf && pendingZoomPageId == null) {
                emitHudIfChanged(force = true)
            }
        }
        when {
            pendingShelfZoomPair != null -> commitShelfPinchToCanvas(pendingShelfZoomPair.first, pendingShelfZoomPair.second)
            pendingOpenJournalId != null -> openJournal(pendingOpenJournalId, preferGrid = false)
            shouldBackToShelf -> backToShelf()
            pendingZoomPageId != null -> zoomIntoPage(pendingZoomPageId)
        }
        pageChangesToNotify.forEach { (jId, idx) -> onJournalLastPageChanged(jId, idx) }
        onRequestFrame()
    }

    private fun pickClosest(ray: Ray3D, boxes: List<Obb3D>): Obb3D? {
        var best: Obb3D? = null
        var bestT = Float.POSITIVE_INFINITY
        for (box in boxes) {
            val t = Math3D.rayIntersectsBox(ray, box)
            if (t != null && t < bestT) {
                bestT = t
                best = box
            }
        }
        return best
    }

    // endregion

    fun focusedJournal(): JournalEntity? {
        if (journals.isEmpty()) return null
        val idx = shelfScroll.value.roundToInt().coerceIn(0, journals.lastIndex)
        return journals[idx]
    }

    private fun projectWorldToScreenNorm(wx: Float, wy: Float, wz: Float): Pair<Float, Float> {
        val inVec = floatArrayOf(wx, wy, wz, 1f)
        val outVec = FloatArray(4)
        Matrix.multiplyMV(outVec, 0, viewProjMatrix, 0, inVec, 0)
        val w = if (abs(outVec[3]) > 1e-5f) outVec[3] else 1f
        val ndcX = outVec[0] / w
        val ndcY = outVec[1] / w
        return ((ndcX + 1f) * 0.5f).coerceIn(0.05f, 0.95f) to ((1f - ndcY) * 0.5f).coerceIn(0.05f, 0.95f)
    }

    private fun emitHudIfChanged(force: Boolean) {
        val pinchTargetIdx = if (mode == SceneMode.SHELF && isPinching && pinchTargetJournalId != null) {
            journals.indexOfFirst { it.id == pinchTargetJournalId }.takeIf { it >= 0 }
        } else {
            null
        }
        val jIdx = pinchTargetIdx
            ?: shelfScroll.value.roundToInt().coerceIn(0, (journals.size - 1).coerceAtLeast(0))
        val pIdx = fanPageSpring.value.roundToInt().coerceIn(0, (pages.size - 1).coerceAtLeast(0))

        // Project top-right corner of the focused 3D shelf book ONLY while in/near Shelf mode
        // (avoids redundant matrix projections & HUD churn during Fan Spread page flips).
        var badgeNx = lastBadgeNormX
        var badgeNy = lastBadgeNormY
        if (journals.isNotEmpty() && bookOpenSpring.value < 0.20f) {
            val slot = computeShelfSlot(jIdx)
            val sw = slot.width * slot.scale
            val sh = slot.height * slot.scale
            val cornerWx = slot.centerX + sw * 0.362f
            val cornerWy = slot.bottomY + sh * 0.892f
            val cornerWz = slot.z + slot.depth * slot.scale * 0.52f
            val projected = projectWorldToScreenNorm(cornerWx, cornerWy, cornerWz)
            badgeNx = (projected.first * 200f).roundToInt() / 200f
            badgeNy = (projected.second * 200f).roundToInt() / 200f
            lastBadgeNormX = badgeNx
            lastBadgeNormY = badgeNy
        }

        var boundaryAction = FanBoundaryAction.NONE
        var boundaryProgress = 0f
        var boundaryReached = false
        if (mode == SceneMode.FAN_SPREAD && isDragging && isDraggingFan) {
            val maxPage = (pages.size - 1).coerceAtLeast(0).toFloat()
            val pos = fanDragTargetPage
            when {
                pos < -0.015f -> {
                    boundaryAction = FanBoundaryAction.CLOSE_TO_SHELF
                    val rawRatio = (-pos / FAN_BOUNDARY_TRIGGER_THRESHOLD).coerceIn(0f, 1f)
                    boundaryProgress = (rawRatio * 20f).roundToInt() / 20f
                    boundaryReached = -pos >= FAN_BOUNDARY_TRIGGER_THRESHOLD
                }
                pos > maxPage + 0.015f -> {
                    boundaryAction = FanBoundaryAction.CREATE_NEW_PAGE
                    val rawRatio = ((pos - maxPage) / FAN_BOUNDARY_TRIGGER_THRESHOLD).coerceIn(0f, 1f)
                    boundaryProgress = (rawRatio * 20f).roundToInt() / 20f
                    boundaryReached = (pos - maxPage) >= FAN_BOUNDARY_TRIGGER_THRESHOLD
                }
            }
        }

        val draggingCount = if (draggingPageId != null) draggingPageIds.size.coerceAtLeast(1) else 0
        val dragNormX = if (draggingCount > 0) {
            ((lastDragScreenX / viewportW.coerceAtLeast(1)) * 100f).roundToInt() / 100f
        } else {
            0.5f
        }
        val dragNormY = if (draggingCount > 0) {
            ((lastDragScreenY / viewportH.coerceAtLeast(1)) * 100f).roundToInt() / 100f
        } else {
            0.5f
        }
        val hotzoneEligible = isCrossJournalHotzoneEligibleLocked()
        val hotzoneHover = hotzoneEligible && inTopCrossJournalHotzone
        val hotzoneProgress = if (hotzoneHover) {
            ((topHotzoneDwellSec / CROSS_JOURNAL_HOTZONE_DWELL_SEC).coerceIn(0f, 1f) * 20f).roundToInt() / 20f
        } else {
            0f
        }

        val snap = SceneHudSnapshot(
            mode = mode,
            focusedJournalIndex = jIdx,
            focusedJournalId = journals.getOrNull(jIdx)?.id,
            currentPageIndex = pIdx,
            openProgress = (bookOpenSpring.value * 20f).roundToInt() / 20f,
            gridFanBlend = (gridFanSpring.value * 20f).roundToInt() / 20f,
            canvasZoomProgress = (canvasZoomSpring.value * 20f).roundToInt() / 20f,
            isMultiSelectMode = isMultiSelectMode,
            selectedPageIds = selectedPageIds,
            focusedCoverBadgeNormX = badgeNx,
            focusedCoverBadgeNormY = badgeNy,
            fanBoundaryAction = boundaryAction,
            fanBoundaryPullProgress = boundaryProgress,
            fanBoundaryThresholdReached = boundaryReached,
            draggingPageCount = draggingCount,
            dragCardNormX = dragNormX.coerceIn(0.05f, 0.95f),
            dragCardNormY = dragNormY.coerceIn(0.05f, 0.95f),
            topCrossJournalHotzoneEligible = hotzoneEligible,
            topCrossJournalHotzoneHover = hotzoneHover,
            topCrossJournalHotzoneProgress = hotzoneProgress,
            isCrossJournalShelfDrag = isCrossJournalShelfDrag,
            crossJournalSourceJournalId = if (isCrossJournalShelfDrag) dragSourceJournalId else null,
            crossJournalHoveredJournalId = if (isCrossJournalShelfDrag) crossJournalHoveredJournalId else null,
            crossJournalDropRequest = lastCrossJournalDropRequest
        )
        if (force || snap != lastEmittedHud) {
            lastEmittedHud = snap
            onHudSnapshotChanged(snap)
        }
    }

    companion object {
        const val BOOK_OPEN_DURATION_SEC: Float = 0.96f
        const val BOOK_CLOSE_DURATION_SEC: Float = 0.82f
        const val BOOK_OPEN_UNFOLD_START: Float = 0.50f
        const val BOOK_OPEN_HANDOFF_END: Float = 0.55f
        const val BOOK_OPEN_HANDOFF_ELEV_DEG: Float = 20.0f
        const val SHELF_UNFOCUSED_PITCH_X_DEG: Float = -32.0f
        const val SHELF_FOCUSED_PITCH_X_DEG: Float = 0.0f
        const val SHELF_UNFOCUSED_Z: Float = -0.34f
        const val SHELF_FOCUSED_Z: Float = 0.32f
        const val FAN_ACTIVE_HALF_V_DEG: Float = 8.4f
        const val FAN_WING_MIN_OUTWARD_YAW_DEG: Float = 4.1f
        const val FAN_WING_MAX_OUTWARD_YAW_DEG: Float = 11.0f
        const val FAN_WING_STEP_LANDSCAPE_RATIO: Float = 0.198f
        const val FAN_WING_STEP_PORTRAIT_RATIO: Float = 0.175f
        const val FAN_OUTER_WING_STEP_X_MULT: Float = 0.78f
        const val FAN_WING_STEP_Z_RATIO: Float = 0.190f
        const val FAN_WING_SCALE_DECAY: Float = 0.010f
        const val FAN_WING_QUAD_TAPER: Float = 0.008f
        const val FAN_CENTER_BALANCE_WEIGHT: Float = 0.16f
        const val FAN_SPINE_MID_EASE_K: Float = 0.68f
        const val FAN_SPINE_MID_RECESS_Z_RATIO: Float = 0.14f
        const val GRID_OVERSCROLL_LIMIT_RATIO: Float = 0.14f
        const val GRID_OVERSCROLL_BASE_RESISTANCE: Float = 0.35f
        const val SHELF_MAX_OVERSCROLL: Float = 0.42f
        const val SHELF_OVERSCROLL_BASE_RESISTANCE: Float = 0.45f
        const val DRAG_SETTLE_CLEAR_THRESHOLD: Float = 0.01f
        const val CROSS_JOURNAL_HOTZONE_DWELL_SEC: Float = 0.42f
        const val CROSS_JOURNAL_HOTZONE_EXTRA_RATIO: Float = 0.06f
        const val FAN_SINGLE_FLICK_MIN_VEL: Float = 0.55f

        /**
         * Computes a minimal sequence of `(pageId, targetIndex)` moves that transforms [initialOrder]
         * into [targetOrder] when applied sequentially.
         */
        internal fun computeSequentialMoveOperations(
            initialOrder: List<String>,
            targetOrder: List<String>
        ): List<Pair<String, Int>> {
            if (initialOrder.size != targetOrder.size || initialOrder == targetOrder) return emptyList()
            val sim = initialOrder.toMutableList()
            val moves = mutableListOf<Pair<String, Int>>()
            for (idx in targetOrder.indices) {
                val id = targetOrder[idx]
                val cur = sim.indexOf(id)
                if (cur >= 0 && cur != idx) {
                    sim.removeAt(cur)
                    sim.add(idx, id)
                    moves.add(id to idx)
                }
            }
            return moves
        }
        const val DEFAULT_FAN_LAYOUT_WINDOW_RADIUS: Int = 8
        const val FAN_MULTI_PAGE_FLING_MIN_VEL: Float = 3.20f
        const val FAN_MULTI_PAGE_VEL_STEP: Float = 1.65f
        const val FAN_MAX_MULTI_PAGE_SPAN: Int = 6
        const val FAN_BOUNDARY_MAX_OVERSCROLL: Float = 0.42f
        const val FAN_BOUNDARY_TRIGGER_THRESHOLD: Float = 0.24f
        const val FAN_BOUNDARY_BASE_RESISTANCE: Float = 0.45f

        /**
         * Maps horizontal page fling velocity (pages/sec) in `FAN_SPREAD` to a target integer page index:
         * - Below [FAN_SINGLE_FLICK_MIN_VEL]: snaps to nearest integer page.
         * - Between [FAN_SINGLE_FLICK_MIN_VEL] and [FAN_MULTI_PAGE_FLING_MIN_VEL]: single-page step.
         * - At or above [FAN_MULTI_PAGE_FLING_MIN_VEL]: multi-page cascading inertia capped at [FAN_MAX_MULTI_PAGE_SPAN].
         */
        internal fun computeFanInertiaTargetPage(
            currentPos: Float,
            pageVel: Float,
            pageCount: Int
        ): Int {
            if (pageCount <= 1) return 0
            val maxIdx = pageCount - 1
            val absVel = abs(pageVel)
            if (absVel < FAN_SINGLE_FLICK_MIN_VEL) {
                return currentPos.roundToInt().coerceIn(0, maxIdx)
            }
            val forward = pageVel > 0f
            val baseTarget = if (forward) {
                if (currentPos - floor(currentPos) < 0.02f) {
                    floor(currentPos).toInt() + 1
                } else {
                    ceil(currentPos).toInt()
                }
            } else {
                if (ceil(currentPos) - currentPos < 0.02f) {
                    ceil(currentPos).toInt() - 1
                } else {
                    floor(currentPos).toInt()
                }
            }
            if (absVel < FAN_MULTI_PAGE_FLING_MIN_VEL) {
                return baseTarget.coerceIn(0, maxIdx)
            }
            val extraPages = ((absVel - FAN_MULTI_PAGE_FLING_MIN_VEL) / FAN_MULTI_PAGE_VEL_STEP).toInt() + 1
            val rawTarget = if (forward) {
                (baseTarget + extraPages).coerceAtMost(floor(currentPos).toInt() + FAN_MAX_MULTI_PAGE_SPAN)
            } else {
                (baseTarget - extraPages).coerceAtLeast(ceil(currentPos).toInt() - FAN_MAX_MULTI_PAGE_SPAN)
            }
            return rawTarget.coerceIn(0, maxIdx)
        }

        /**
         * Applies progressive asymptotic rubber-band damping beyond `[0, maxIdx]` in `SHELF`,
         * strictly monotonic with diminishing marginal displacement as overscroll grows and
         * strictly bounded within `[-maxOverscroll, maxIdx + maxOverscroll]`.
         */
        internal fun applyShelfOverscrollDamping(
            cur: Float,
            delta: Float,
            maxIdx: Float,
            maxOverscroll: Float = SHELF_MAX_OVERSCROLL
        ): Float {
            val safeMaxIdx = maxIdx.coerceAtLeast(0f)
            if (maxOverscroll <= 0f) {
                return (cur + delta).coerceIn(0f, safeMaxIdx)
            }
            val minBound = -maxOverscroll
            val maxBound = safeMaxIdx + maxOverscroll
            if (delta == 0f) {
                return cur.coerceIn(minBound, maxBound)
            }
            val k = SHELF_OVERSCROLL_BASE_RESISTANCE
            val rawNext = cur + delta
            return when {
                // Pulling further left past first book
                cur < 0f && delta < 0f -> {
                    val over = (-cur).coerceIn(0f, maxOverscroll)
                    val excess = -delta
                    val nextOver = maxOverscroll - (maxOverscroll - over) * exp(-k * excess / maxOverscroll)
                    (-nextOver).coerceIn(minBound, 0f)
                }
                // Pulling further right past last book
                cur > safeMaxIdx && delta > 0f -> {
                    val over = (cur - safeMaxIdx).coerceIn(0f, maxOverscroll)
                    val excess = delta
                    val nextOver = maxOverscroll - (maxOverscroll - over) * exp(-k * excess / maxOverscroll)
                    (safeMaxIdx + nextOver).coerceIn(safeMaxIdx, maxBound)
                }
                // Crossing below 0 from inside [0, safeMaxIdx] (or overshooting from right)
                rawNext < 0f -> {
                    val excess = -rawNext
                    val nextOver = maxOverscroll * (1f - exp(-k * excess / maxOverscroll))
                    (-nextOver).coerceIn(minBound, 0f)
                }
                // Crossing above safeMaxIdx from inside [0, safeMaxIdx] (or overshooting from left)
                rawNext > safeMaxIdx -> {
                    val excess = rawNext - safeMaxIdx
                    val nextOver = maxOverscroll * (1f - exp(-k * excess / maxOverscroll))
                    (safeMaxIdx + nextOver).coerceIn(safeMaxIdx, maxBound)
                }
                // Inside valid shelf range or returning smoothly back toward [0, safeMaxIdx]
                else -> rawNext.coerceIn(minBound, maxBound)
            }
        }

        /**
         * Applies progressive asymptotic rubber-band damping beyond `[0, maxPage]` in `FAN_SPREAD`,
         * bounded strictly within `[-FAN_BOUNDARY_MAX_OVERSCROLL, maxPage + FAN_BOUNDARY_MAX_OVERSCROLL]`.
         */
        internal fun applyFanBoundaryDamping(rawPos: Float, maxPage: Float): Float {
            if (rawPos in 0f..maxPage) return rawPos
            val maxOver = FAN_BOUNDARY_MAX_OVERSCROLL
            return if (rawPos < 0f) {
                val excess = -rawPos
                val damped = maxOver * (1f - exp(-excess * FAN_BOUNDARY_BASE_RESISTANCE / maxOver))
                -damped
            } else {
                val excess = rawPos - maxPage
                val damped = maxOver * (1f - exp(-excess * FAN_BOUNDARY_BASE_RESISTANCE / maxOver))
                maxPage + damped
            }
        }
    }
}
