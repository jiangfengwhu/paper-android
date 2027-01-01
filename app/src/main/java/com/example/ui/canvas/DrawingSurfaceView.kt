package com.example.ui.canvas

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.model.BrushTool
import com.example.data.model.CanvasAspectRatioSpec
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.EraserSoftness
import com.example.data.model.NormalizedPoint
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.NoteLayoutMetrics
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperNoteLayoutSpec
import com.example.data.model.PaperTemplate
import com.example.data.model.SpotlightMode
import com.example.data.model.StrokePoint
import com.example.data.model.StylusPreset
import com.example.engine.CollagePhotoRenderer
import com.example.engine.PaperRenderer
import com.example.engine.SmartShapeRecognizer
import com.example.engine.StrokeRenderer
import java.util.EnumMap
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hardware-accelerated two-stage Wet-Ink / Dry-Ink Android View providing 1:1 Paper interaction:
 * - Sub-frame responsive stroke drawing with MotionEvent pressure, tilt, orientation, hover, and stylus barrel button
 * - Vendor-calibrated pressure curves (Samsung S-Pen, Xiaomi, Huawei M-Pencil, OPPO/OnePlus/Vivo/Lenovo)
 * - Palm rejection (stylus draws, fingers pan/zoom/smudge cleanly)
 * - Two-finger tap undo, three-finger tap redo
 * - Two-finger circular Rewind gesture streaming exact dial angle + haptic ticks
 * - Live Canvas Eyedropper with Paper's floating magnified circular color loupe ring
 * - Pinch zoom up to 400%, pan, and pinch-out (< 0.72x) to exit seamlessly to Pages
 * - 0.4s Smart Shape hold recognition
 * - Freehand Lasso selection & live drag
 */
enum class RewindBoundaryState {
    NONE,
    AT_EARLIEST,
    AT_LATEST
}

class DrawingSurfaceView(context: Context) : View(context) {

    // Callbacks wired from Compose
    var onStrokeCompleted: ((CanvasStroke) -> Unit)? = null
    var onSmartShapeStrokeCompleted: ((rawStroke: CanvasStroke, snappedStroke: CanvasStroke) -> Unit)? = null
    var onUndoRequested: (() -> Boolean)? = null
    var onRedoRequested: (() -> Boolean)? = null
    var onPinchExitRequested: (() -> Unit)? = null
    var onPinchExitStart: (() -> Unit)? = null
    var onPinchExitUpdate: ((scale: Float, offsetX: Float, offsetY: Float) -> Unit)? = null
    var onPinchExitEnd: ((committed: Boolean, finalScale: Float, releaseZoomVelocity: Float) -> Unit)? = null
    var onDrawingActiveChanged: ((Boolean) -> Unit)? = null
    var onSmartShapeRecognized: ((String?) -> Unit)? = null
    var onRewindDeltaChanged: ((Int) -> Unit)? = null
    var onRewindAngleChanged: ((Float) -> Unit)? = null
    var onRewindActiveChanged: ((active: Boolean, isRewindingBack: Boolean) -> Unit)? = null
    var onRewindBoundaryChanged: ((RewindBoundaryState) -> Unit)? = null
    var onEyedropperColorPicked: ((Long) -> Unit)? = null
    var onQuickEyedropperActiveChanged: ((Boolean) -> Unit)? = null
    var onPhotoLongPressed: ((String) -> Unit)? = null
    var onLassoSelectionChanged: ((Set<String>) -> Unit)? = null
    var onLassoPolygonCommitted: ((List<StrokePoint>, Float, Float, Map<String, Float>) -> Unit)? = null
    var onLassoTapStampRequested: (
        (
            targetCenterXNorm: Float,
            targetCenterYNorm: Float,
            scaleFactor: Float,
            rotationRad: Float,
            pivotX: Float,
            pivotY: Float,
            aspectRatio: Float
        ) -> Unit
    )? = null
    var onLassoTransformCommitted: ((Set<String>, Float, Float, Float, Float, Float, Float, Float) -> Unit)? = null
    var onViewportChanged: ((scale: Float, offsetX: Float, offsetY: Float) -> Unit)? = null
    var onViewportTransformingChanged: ((Boolean) -> Unit)? = null
    var onLoupeMagnificationChanged: ((Float) -> Unit)? = null
    var onLoupeClosed: (() -> Unit)? = null
    var onLoupeGeometryChanged: ((active: Boolean, centerXNorm: Float, centerYNorm: Float, radiusPx: Float) -> Unit)? = null
    var onCanvasAspectRatioChanged: ((Float) -> Unit)? = null
    var onRequestExpandTray: (() -> Unit)? = null
    internal var onSpotlightOverlayInvalidated: (() -> Unit)? = null
    internal var onExternalOverlayDrawStageForTest: ((String) -> Unit)? = null
    internal var deferSpotlightOverlayToTopLayer: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
                notifySpotlightOverlayChangedIfNeeded()
            }
        }
    private var lastNotifiedSpotlightOverlayActive: Boolean = false

    // Render state synced from Compose
    private var strokes: List<CanvasStroke> = emptyList()
    private var strokesVersion: Int = 0
    private var hasSpotlightStrokes: Boolean = false
    private var spotlightOverlayStrokes: List<CanvasStroke> = emptyList()
    private var photos: List<CollagePhotoItem> = emptyList()
    private var livePreviewPhoto: CollagePhotoItem? = null
    private var cropGhostPhotoId: String? = null
    private var notes: List<CanvasTextNote> = emptyList()
    private var editingNoteId: String? = null
    private var noteTopSafeBottomPx: Float = 0f
    private var noteBottomSafeLimitPx: Float = 0f
    private var paperTemplate: PaperTemplate = PaperTemplate.PURE_WHITE
    private var paperGrainEnabled: Boolean = true
    private var isSpreadGutter: Boolean = false
    private var pageBackgroundArgb: Long? = null
    private var activeTool: BrushTool = BrushTool.FOUNTAIN_PEN
    private var activeColorArgb: Long = 0xFF1F1C19L
    private var eraserSoftness: EraserSoftness = EraserSoftness.SOFT
    private var palmRejectionEnabled: Boolean = false
    private var rewindGestureEnabled: Boolean = true
    private var canUndoHistory: Boolean = true
    private var canRedoHistory: Boolean = true
    private var smartShapeEnabled: Boolean = true
    private var stylusBarrelEraser: Boolean = true
    private var stylusPreset: StylusPreset = StylusPreset.STANDARD
    private var selectedLassoIds: Set<String> = emptySet()
    private var selectedLassoPhotoIds: Set<String> = emptySet()
    private var selectedLassoNoteIds: Set<String> = emptySet()
    private var selectedLassoPolygon: List<NormalizedPoint> = emptyList()
    private val hasLassoSelection: Boolean
        get() = selectedLassoIds.isNotEmpty() ||
            selectedLassoPhotoIds.isNotEmpty() ||
            selectedLassoNoteIds.isNotEmpty()
    private var isEyedropperActive: Boolean = false
    private var isPhotoEditMode: Boolean = false
    private var trayExpanded: Boolean = true
    private var bottomEdgeInsetPx: Float = 0f
    private var pendingBottomEdgeSwipeDownEvent: MotionEvent? = null
    private var pendingBottomEdgeDownPointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var pendingBottomEdgeDownX: Float = 0f
    private var pendingBottomEdgeDownY: Float = 0f

    // Offscreen Dry-Ink cache bitmap, double-buffered optical-multiply composite & bounded checkpoint snapshots
    private data class DryInkDoubleBufferSnapshot(
        val flattenedBitmap: Bitmap,
        val activeSegmentBitmap: Bitmap?,
        val activeSegmentIsOpticalMultiply: Boolean,
        val activeSegmentHasContent: Boolean,
        val flattenedHasCommittedSegments: Boolean,
        val byteSize: Long
    )

    private data class DryInkCheckpoint(
        val strokeCount: Int,
        val bitmap: Bitmap?,
        val byteSize: Long,
        var doubleBufferSnapshot: DryInkDoubleBufferSnapshot? = null
    )

    private data class LassoLiftedSnapshotKey(
        val strokesVersion: Int,
        val selectedLassoIds: Set<String>,
        val selectedLassoPolygon: List<NormalizedPoint>,
        val viewWidthPx: Int,
        val viewHeightPx: Int,
        val paperGrainEnabled: Boolean,
        val paperBaseColorArgb: Int,
        val smudgeDryInkVersion: Int,
        val hasSelectedLassoPhotos: Boolean = false
    )

    private data class LiftedStrokeSegment(
        val startIndex: Int,
        val endIndex: Int,
        val isOpticalMultiply: Boolean,
        val isEraser: Boolean = false
    )

    private data class LiftedSegmentSnapshot(
        val bitmap: Bitmap,
        val destRect: RectF,
        val isOpticalMultiply: Boolean
    )

    private data class SpotlightMaskCacheKey(
        val strokesVersion: Int,
        val bmpWidth: Int,
        val bmpHeight: Int,
        val excludedLassoSpotlightIds: Set<String>
    )

    private var dryInkBitmap: Bitmap? = null
    private var dryInkCanvas: Canvas? = null
    private var dryInkDirty: Boolean = true
    private var dryInkBitmapSyncedWithStrokes: Boolean = false
    private var dryInkContentVersion: Int = 0
    // On-demand offscreen cache for committed Spotlight mask (allocated only when hasSpotlightStrokes == true)
    private var spotlightMaskBitmap: Bitmap? = null
    private var spotlightMaskCanvas: Canvas? = null
    private var spotlightMaskCacheKey: SpotlightMaskCacheKey? = null
    private val spotlightMaskDrawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = StrokeRenderer.SPOTLIGHT_DIM_ALPHA
    }
    private val spotlightMaskOpaqueCopyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val spotlightMaskLayerPaint = Paint().apply {
        alpha = StrokeRenderer.SPOTLIGHT_DIM_ALPHA
    }
    private val spotlightMaskFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val spotlightMaskDestRect = RectF()
    internal var totalSpotlightMaskRebuildsForTest: Int = 0
        private set
    // Double-buffer optical-multiply dry-ink pipeline (bounded strictly to <= 2 resident bitmaps):
    // 1) flattenedCompositeBitmap: sequentially bakes paper, visible photos & all committed segments
    // 2) activeSegmentBitmap: single reusable buffer for the current contiguous blend-mode segment
    private var flattenedCompositeBitmap: Bitmap? = null
    private var flattenedCompositeCanvas: Canvas? = null
    private var activeSegmentBitmap: Bitmap? = null
    private var activeSegmentCanvas: Canvas? = null
    private var activeSegmentIsOpticalMultiply: Boolean = false
    private var activeSegmentHasContent: Boolean = false
    private var flattenedHasCommittedSegments: Boolean = false
    private var flattenedCompositeActive: Boolean = false
    private var flattenedCompositeDirty: Boolean = true
    private val dryInkWatercolorCompositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dryInkEraserRestoreSrcOutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_OUT)
    }
    internal var totalFlattenedCompositeRebuildsForTest: Int = 0
        private set
    private var lassoSmudgeSourceBitmap: Bitmap? = null
    private var lassoSmudgeSourceCanvas: Canvas? = null
    private var lassoLiftedSnapshotBitmap: Bitmap? = null
    private var lassoLiftedSnapshotCanvas: Canvas? = null
    private val lassoLiftedSegmentSnapshots = ArrayList<LiftedSegmentSnapshot>()
    private var lassoLiftedDirectStrokes: List<CanvasStroke> = emptyList()
    private var lassoLiftedDirectSegments: List<LiftedStrokeSegment> = emptyList()
    private val lassoLiftedDirectBoundsRect = RectF()
    private var lassoLiftedDirectStrokesVersion: Int = -1
    private var lassoLiftedDirectSelectedIds: Set<String> = emptySet()
    private var lassoLiftedSnapshotKey: LassoLiftedSnapshotKey? = null
    private val lassoLiftedSnapshotDestRect = RectF()
    private var lassoLiftedSnapshotBakeScale: Float = 1f
    private var lassoLiftedSnapshotHasInk: Boolean = false
    private var lassoLiftedSnapshotHasSmudge: Boolean = false
    private var lassoLiftedSnapshotIsOpticalMultiply: Boolean = false
    private var lassoLiftedSnapshotUsesDirectSegmentedDraw: Boolean = false
    private val lassoSnapshotBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val lassoSnapshotCompositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    internal var lastLassoLiftedOpticalMultiplySegmentCountForTest: Int = 0
        private set
    internal var lastLiftedDirectSaveLayerBoundsForTest: RectF? = null
        private set
    internal var totalLiftedDirectStrokeScansForTest: Int = 0
        private set
    internal var totalLiftedDirectDrawsForTest: Int = 0
        private set
    internal var totalLassoSnapshotBakesForTest: Int = 0
        private set
    internal var totalLassoSnapshotStrokesRenderedForTest: Int = 0
        private set
    internal var totalLassoSmudgeSourcePreparesForTest: Int = 0
        private set
    internal var totalLassoTransformStrokeCallsInDrawForTest: Int = 0
        private set

    // Offscreen Paper background cache bitmap
    private var paperBitmap: Bitmap? = null
    private var paperCanvas: Canvas? = null
    private var paperDirty: Boolean = true
    private val paperDestRect = RectF()
    internal var totalPaperBackgroundRebuildsForTest: Int = 0
        private set
    private var hasRenderedDryInk: Boolean = false
    private var renderedStrokes: List<CanvasStroke> = emptyList()
    private var renderedHiddenLassoIds: Set<String> = emptySet()
    private var renderedPaperGrainEnabled: Boolean = true
    private var renderedPaperDarkMode: Boolean = false
    private val dryInkCheckpoints = ArrayDeque<DryInkCheckpoint>()
    private var dryInkCheckpointTotalBytes: Long = 0L
    private var dryInkCheckpointDoubleBufferBytes: Long = 0L
    private val checkpointRestorePaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        isFilterBitmap = false
        isDither = false
    }
    internal var totalDryInkStrokesRenderedForTest: Int = 0
        private set
    internal var totalDryInkBitmapStrokesRenderedForTest: Int = 0
        private set
    internal var totalDoubleBufferStrokesRenderedForTest: Int = 0
        private set
    internal var updateStateCallCountForTest: Int = 0
        private set
    internal val isDryInkDirtyForTest: Boolean
        get() = dryInkDirty
    internal val isDryInkBitmapSyncedWithStrokesForTest: Boolean
        get() = dryInkBitmapSyncedWithStrokes
    internal var hapticObserverForTest: ((Int) -> Unit)? = null

    override fun performHapticFeedback(feedbackConstant: Int): Boolean {
        hapticObserverForTest?.invoke(feedbackConstant)
        return super.performHapticFeedback(feedbackConstant)
    }

    // Bounded in-memory collage photo bitmap cache & background async decoder
    private data class PhotoBitmapEntry(
        val bitmap: Bitmap,
        val byteSize: Long,
        val maxDimension: Int
    )

    private val photoBitmapCache = LinkedHashMap<String, PhotoBitmapEntry>(16, 0.75f, true)
    private var photoCacheTotalBytes: Long = 0L
    private val pendingPhotoDecodeFutures = HashMap<String, Future<*>>()
    private val pendingPhotoDecodeRunnables = HashSet<Runnable>()
    private var photoCacheGeneration: Int = 0
    private var photoBitmapCacheVersion: Int = 0
    private var isViewDetached: Boolean = false
    private val photoRenderScratch = CollagePhotoRenderer.RenderScratch()
    private var eyedropperSampleBitmap: Bitmap? = null
    private var eyedropperSampleCanvas: Canvas? = null

    internal var photoDecodeExecutor: ExecutorService = defaultPhotoDecodeExecutor
    internal var photoDecodeCallCountForTest: Int = 0
        private set
    internal var photoDecodeRanOnMainThreadForTest: Boolean = false
        private set
    internal var syncPhotoBitmapCacheCallCountForTest: Int = 0
        private set
    internal var invalidateDoubleBufferSnapshotsCallCountForTest: Int = 0
        private set

    private enum class LiveSmudgeTargetLayer {
        NONE,
        DRY_INK,
        ACTIVE_OPTICAL_MULTIPLY_SEGMENT,
        FLATTENED_COMPOSITE
    }

    // Offscreen Wet-Ink incremental cache bitmap & stateful live session
    private var wetInkBitmap: Bitmap? = null
    private var wetInkCanvas: Canvas? = null
    private var wetInkHasContent: Boolean = false
    private var liveSmudgeTargetLayer: LiveSmudgeTargetLayer = LiveSmudgeTargetLayer.NONE
    private var liveSmudgeWorkspaceSeeded: Boolean = false
    private var activeStrokeId: String? = null
    private val liveStrokeSession = StrokeRenderer.LiveStrokeSession()
    private val wetInkCompositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val smudgeWorkspaceCopyPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }
    private val instantDotPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val eraserDstOutPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
    private val bitmapDestRect = RectF()

    // Viewport pan & zoom transform
    private var viewScale: Float = 1.0f
    private var offsetX: Float = 0f
    private var offsetY: Float = 0f
    private var springBackAnimator: ValueAnimator? = null
    private var hasTriggeredPinchExitHaptic = false
    private var pinchCanExitBelowOne = true
    private var hasTriggeredSnapToOneHaptic = false
    private var isLivePinchExiting = false
    private var prevPinchExitEventTime = 0L
    private var smoothedPinchExitZoomVelocity = 0f
    private val sheetClipPath = Path()
    private val sheetRect = RectF()
    private val shadowRect = RectF()
    private val pinchBackdropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pinchShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // Connector snap targets cache keyed by strokesVersion & canvas aspect ratio
    private var cachedConnectorSnapTargets: SmartShapeRecognizer.ConnectorSnapTargets? = null
    private var cachedConnectorSnapTargetsVersion: Int = -1
    private var cachedConnectorSnapTargetsAspect: Float = Float.NaN
    internal var totalConnectorSnapTargetBuildsForTest: Int = 0
        private set

    // Circular Zoom Loupe precision drawing state (reuses wet/dry ink pipeline with zero extra full-page bitmaps)
    private data class StrokeNormBounds(
        val strokeRef: CanvasStroke,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float
    )

    private data class LoupeVisibleStrokesCacheKey(
        val strokesVersion: Int,
        val hiddenLassoIds: Set<String>,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val canvasWidth: Float,
        val canvasHeight: Float
    )

    private data class LoupeHdCacheKey(
        val bitmapSize: Int,
        val focusCanvasX: Float,
        val focusCanvasY: Float,
        val loupeRadius: Float,
        val effectiveScale: Float,
        val canvasWidth: Float,
        val canvasHeight: Float,
        val strokesVersion: Int,
        val hiddenLassoIds: Set<String>,
        val paperGrainEnabled: Boolean,
        val paperDarkMode: Boolean,
        val paperTemplate: PaperTemplate = PaperTemplate.PURE_WHITE,
        val pageBackgroundArgb: Long? = null,
        val isSpreadGutter: Boolean = false,
        val visiblePhotos: List<CollagePhotoItem> = emptyList(),
        val photoBitmapCacheVersion: Int = 0
    )

    private data class LoupeHdWetInkKey(
        val bitmapSize: Int,
        val focusCanvasX: Float,
        val focusCanvasY: Float,
        val loupeRadius: Float,
        val effectiveScale: Float,
        val canvasWidth: Float,
        val canvasHeight: Float,
        val tool: BrushTool,
        val colorArgb: Long,
        val isSoftEraser: Boolean,
        val isSmartShape: Boolean,
        val patternId: String?,
        val paperGrainEnabled: Boolean,
        val paperDarkMode: Boolean
    )

    private data class LoupeSmudgeBaseCacheKey(
        val bitmapWidth: Int,
        val bitmapHeight: Int,
        val strokesVersion: Int,
        val cutoffStrokeId: String,
        val cutoffIndex: Int,
        val compositeWatercolors: Boolean,
        val hiddenLassoIds: Set<String>,
        val paperGrainEnabled: Boolean,
        val paperDarkMode: Boolean,
        val paperTemplate: PaperTemplate = PaperTemplate.PURE_WHITE,
        val pageBackgroundArgb: Long? = null,
        val isSpreadGutter: Boolean = false,
        val visibleBasePhotos: List<CollagePhotoItem> = emptyList(),
        val photoBitmapCacheVersion: Int = 0
    )

    private data class LoupeNoteTextPaintKey(
        val color: Int,
        val textSizeBits: Int,
        val fontStyle: NoteFontStyle,
        val isBold: Boolean,
        val isFakeBold: Boolean,
        val isStrikeThru: Boolean,
        val letterSpacingBits: Int
    )

    private data class LoupeNoteLayoutKey(
        val noteId: String,
        val text: String,
        val blockStyle: NoteBlockStyle,
        val fontStyle: NoteFontStyle,
        val fontSizeSpBits: Int,
        val anchorNormXBits: Int,
        val colorArgb: Long,
        val resolvedInkColorArgb: Long,
        val backgroundTintArgb: Long,
        val paperBaseColorArgb: Int,
        val canvasWidthQuantized: Int,
        val renderScaleQuantized: Int
    )

    private data class CachedLoupeLineItem(
        val style: NoteBlockStyle,
        val checked: Boolean,
        val metrics: NoteLayoutMetrics,
        val layout: StaticLayout?,
        val heightPx: Float,
        val spacingAfterPx: Float
    )

    private sealed class CachedLoupeNoteLayout {
        abstract val contentWidth: Float
        abstract val totalHeight: Float
        abstract val resolvedInkColorInt: Int

        class Lines(
            val lines: List<CachedLoupeLineItem>,
            override val contentWidth: Float,
            override val totalHeight: Float,
            override val resolvedInkColorInt: Int
        ) : CachedLoupeNoteLayout()
    }

    private var loupeState = CanvasZoomMath.LoupeState()
    private var isDraggingLoupe = false
    private var isPinchingLoupe = false
    private var isPendingLoupeOrRewind = false
    private var loupeGestureStartState: CanvasZoomMath.LoupeState? = null
    private var loupeGestureAllowsOrbitRewind = false
    private var hasTriggeredLoupeCloseHaptic = false
    private var loupeDragGrabOffsetX = 0f
    private var loupeDragGrabOffsetY = 0f
    private var strokeStartedInLoupe = false
    private var loupeLastSampledScreenX = 0f
    private var loupeLastSampledScreenY = 0f
    private var hasLoupeLastSampledScreen = false
    private var loupeMovedSinceLastSample = false
    private val strokeNormBoundsCache = HashMap<String, StrokeNormBounds>()
    private var strokeNormBoundsSyncedVersion: Int = -1
    private val activeStrokeIdsScratch = HashSet<String>()
    private var cachedLoupeVisibleStrokesKey: LoupeVisibleStrokesCacheKey? = null
    private var cachedLoupeVisibleStrokes: List<CanvasStroke> = emptyList()
    private var loupeHdDryInkBitmap: Bitmap? = null
    private var loupeHdDryInkCanvas: Canvas? = null
    private var loupeHdCacheKey: LoupeHdCacheKey? = null
    // Constant-size reusable offscreen buffers for loupe HD segmented watercolor/marker pipeline (<= 3 bitmaps):
    // 1) loupeHdSegmentScratchBitmap: single reusable scratch buffer for current contiguous blend segment & eraser mask
    // 2) loupeHdCompositeBitmap: single merged composite cache (backdrop + sequentially flushed segments)
    // 3) loupeHdBackdropBitmap: on-demand clean backdrop buffer for exact SRC_OUT hard/soft eraser restore
    private var loupeHdSegmentScratchBitmap: Bitmap? = null
    private var loupeHdSegmentScratchCanvas: Canvas? = null
    private var loupeHdCompositeBitmap: Bitmap? = null
    private var loupeHdCompositeCanvas: Canvas? = null
    private var loupeHdCompositeCacheKey: LoupeHdCacheKey? = null
    private var loupeHdBackdropBitmap: Bitmap? = null
    private var loupeHdBackdropCanvas: Canvas? = null
    // On-demand truncated smudge base snapshot (allocated only on pages with smudge + post-smudge strokes)
    private var loupeSmudgeBaseBitmap: Bitmap? = null
    private var loupeSmudgeBaseCanvas: Canvas? = null
    private var loupeSmudgeBaseCacheKey: LoupeSmudgeBaseCacheKey? = null
    internal var totalLoupeSmudgeBaseRebuildsForTest: Int = 0
        private set
    internal var lastLoupeLiveSmudgeSourceBitmapForTest: Bitmap? = null
        private set
    internal var lastLiftedDirectSmudgeSourceBitmapForTest: Bitmap? = null
        private set
    internal var loupeHdSegmentedAllocatedBitmapsForTest: Int = 0
        private set
    internal var loupeHdSegmentedRecycledBitmapsForTest: Int = 0
        private set
    internal var loupeHdSegmentedPeakActiveBitmapsForTest: Int = 0
        private set
    private val loupeLiveStrokeSession = StrokeRenderer.LiveStrokeSession()
    private var loupeHdWetInkBitmap: Bitmap? = null
    private var loupeHdWetInkCanvas: Canvas? = null
    private var loupeHdWetInkKey: LoupeHdWetInkKey? = null
    private var loupeHdWetInkHasContent: Boolean = false
    private var loupeHdWetInkLastPointCount: Int = 0
    private var loupeHdWetInkLastPointsRef: List<StrokePoint>? = null
    private val loupeHdWetCompositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val loupeHdWatercolorLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val loupeHdLayerRect = RectF()
    private val loupeHdDestRect = RectF()
    private val loupeHdSmudgeSrcRect = Rect()
    private val loupeHdSmudgeDstRect = RectF()
    internal var lastLoupeRenderUsedHdVectorForTest: Boolean = false
        private set
    internal var lastLoupeHdVisibleStrokeCountForTest: Int = 0
        private set
    internal var lastLoupeHdUsedCacheBitmapForTest: Boolean = false
        private set
    internal var lastLoupeHdSmudgeReplayModeForTest: String = "NONE"
        private set
    internal var totalLoupeVectorPaperDrawsForTest: Int = 0
        private set
    internal var totalLoupeHdCacheRebuildsForTest: Int = 0
        private set
    internal var totalStrokeNormBoundsComputesForTest: Int = 0
        private set
    internal var totalLoupeVisibleFilterCallsForTest: Int = 0
        private set
    internal var totalLoupeLiveStrokeRebuildsForTest: Int = 0
        private set
    internal var totalLoupeLiveStrokeAppendsForTest: Int = 0
        private set
    internal var lastLoupeRenderedNoteCountForTest: Int = 0
        private set
    internal var totalLoupeNoteTypefaceResolvesForTest: Int = 0
        private set
    internal var totalLoupeNoteLayoutBuildsForTest: Int = 0
        private set
    private val noteTypefaceCache = HashMap<Pair<NoteFontStyle, Boolean>, Typeface>()
    private val loupeNoteTextPaintCache = LruCache<LoupeNoteTextPaintKey, TextPaint>(LOUPE_NOTE_LAYOUT_CACHE_MAX_SIZE)
    private val loupeNoteLayoutCache = LruCache<LoupeNoteLayoutKey, CachedLoupeNoteLayout>(LOUPE_NOTE_LAYOUT_CACHE_MAX_SIZE)
    private val loupeNoteBgRect = RectF()
    private val loupeNoteBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val loupeNoteUncheckedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val loupeNoteCheckedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C85D3E")
        style = Paint.Style.FILL
    }
    private val loupeNoteCheckMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val loupeNoteBulletDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val zoomLoupeClipPath = Path()
    private val zoomLoupeRect = RectF()
    private val zoomLoupeShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val zoomLoupeBackdropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(235, 234, 230)
        style = Paint.Style.FILL
    }
    private val zoomLoupeGlassOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(62, 24, 24, 28)
        style = Paint.Style.STROKE
    }
    private val zoomLoupeGlassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 255, 255, 255)
        style = Paint.Style.STROKE
    }
    private val zoomLoupeGlassInnerSpecPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(128, 255, 255, 255)
        style = Paint.Style.STROKE
    }
    private val zoomLoupeGripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 200, 93, 62)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val zoomLoupeReticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 44, 42, 41)
        style = Paint.Style.STROKE
    }

    // Physical translucent ruler overlay & edge-guided stroke projection state
    private var rulerState = CanvasRulerState()
    private var rulerInitializedForView = false
    private var isSingleFingerRulerDragging = false
    private var rulerDragStartedInLoupe = false
    private var rulerDragPointerId = MotionEvent.INVALID_POINTER_ID
    private var rulerDragLastX = 0f
    private var rulerDragLastY = 0f
    private var isTwoFingerRulerTransforming = false
    private var twoFingerRulerStartedInLoupe = false
    private var isStylusBlockedOnRulerBody = false
    private var rawRulerAngleDeg = 0f
    private var lastRulerSnapTargetDeg: Float? = null
    private var activeStrokeRulerEdge: CanvasRulerMath.RulerEdge? = null
    private val rulerBodyRect = RectF()
    private val rulerBadgeRect = RectF()
    private val rulerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rulerBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(214, 248, 246, 241)
        style = Paint.Style.FILL
    }
    private val rulerInnerHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(130, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val rulerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(145, 72, 68, 62)
        style = Paint.Style.STROKE
    }
    private val rulerLockedEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 200, 93, 62)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rulerBodyBlockedBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 200, 93, 62)
        style = Paint.Style.STROKE
    }
    private val rulerTickMinorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 58, 55, 50)
        style = Paint.Style.STROKE
    }
    private val rulerTickMajorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 44, 42, 39)
        style = Paint.Style.STROKE
    }
    private val rulerBadgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rulerBadgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rulerBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val rulerSelectionListener: () -> Unit = {
        syncRulerSelectionState(triggerInvalidate = true)
    }

    // Live Wet-Ink stroke state
    private val activePoints = mutableListOf<StrokePoint>()
    private var isDrawingStroke = false
    private var drawingActiveNotified = false
    private var activeStrokePointerId = MotionEvent.INVALID_POINTER_ID
    private var isActiveStrokeStylus = false
    private var gestureSawStylus = false
    private var activeDrawingTool: BrushTool = BrushTool.FOUNTAIN_PEN
    private var activeRollerPatternId: String? = null
    private var activeSpotlightEraseMask: Boolean = false
    private var smartShapeApplied = false
    private var smartShapePoints: List<StrokePoint>? = null
    private var smartShapeBaseResult: SmartShapeRecognizer.RecognitionResult? = null
    private var smartShapeAdjustBaseDist = 0f
    private var smartShapeAdjustBaseAngle = 0f
    private var smartShapeLastLabel: String? = null
    private var smartShapeSnapAnchors: List<StrokePoint> = emptyList()
    private var liveSnapPreviewAnchors: List<StrokePoint> = emptyList()
    private var lastMovementX = 0f
    private var lastMovementY = 0f

    // Eyedropper loupe state (explicit tool mode + single-finger stationary long-press quick mode)
    private var eyedropperPoint: PointF? = null
    private var eyedropperSampledColor: Int = Color.BLACK
    private var eyedropperTopSafeInsetPx: Float = 0f
    private var eyedropperBottomSafeInsetPx: Float = 0f
    private var isQuickEyedropperActive: Boolean = false
    private var quickEyedropperPending: Boolean = false
    private var quickEyedropperDownX: Float = 0f
    private var quickEyedropperDownY: Float = 0f
    private var quickEyedropperLastX: Float = 0f
    private var quickEyedropperLastY: Float = 0f
    private var quickEyedropperPointerId: Int = MotionEvent.INVALID_POINTER_ID

    // Non-edit-mode stationary long-press photo entry state (prioritized over quick eyedropper)
    private var photoLongPressPending: Boolean = false
    private var photoLongPressTargetId: String? = null
    private var photoLongPressDownX: Float = 0f
    private var photoLongPressDownY: Float = 0f
    private var photoLongPressLastX: Float = 0f
    private var photoLongPressLastY: Float = 0f
    private var photoLongPressPointerId: Int = MotionEvent.INVALID_POINTER_ID

    // Hover stylus cursor
    private var hoverPoint: PointF? = null

    // Multi-touch gesture tracking
    private var maxPointersInGesture = 0
    private var gestureStartTime = 0L
    private var gestureMoved = false
    private var prevSpan = 0f
    private var prevFocusX = 0f
    private var prevFocusY = 0f
    private var prevAngle = 0f
    private var gestureStartSpan = 0f
    private var gestureStartFocusX = 0f
    private var gestureStartFocusY = 0f
    private var gestureStartViewScale = 1f
    private var gestureStartOffsetX = 0f
    private var gestureStartOffsetY = 0f
    private var totalGestureAngle = 0f
    private var isPinchZoomLocked = false
    private var orbitAnchorX = 0f
    private var orbitAnchorY = 0f
    private var orbitPrevDirX = 0f
    private var orbitPrevDirY = 0f
    private var orbitHasPrevDir = false
    private var orbitArcLength = 0f
    private var orbitSignedTurnAngle = 0f
    private var orbitAbsTurnAngle = 0f
    private var orbitConsistentTurnAngle = 0f
    private var orbitConsistentArcLength = 0f
    private var orbitConsistentSegments = 0
    private var orbitDominantSign = 0
    private var orbitStraightRunPx = 0f
    private var rewindMode = REWIND_MODE_NONE
    private var cumulativeRewindAngle = 0f
    private var rewindBaseDialDeg = 0f
    private var rewindDampingOffsetDeg = 0f
    private var rewindOvertravelRad = 0f
    private var visualRewindDialDeg = 0f
    private var isRewinding = false
    private var rewindBoundaryState: RewindBoundaryState = RewindBoundaryState.NONE
    private var lastNotifiedRewindBoundary: RewindBoundaryState = RewindBoundaryState.NONE
    private var hasTriggeredBoundaryStopHaptic = false
    private var lastNotifiedRewindActive = false
    private var lastNotifiedRewindBack = true
    private var suppressRemainingPointersUntilUp = false
    private var isMultiTouchTransforming = false

    // Lasso dragging & transform state
    private var isDraggingLasso = false
    private var isTwoFingerLassoTransforming = false
    private var twoFingerLassoStartedInLoupe = false
    private var lassoDragDx = 0f
    private var lassoDragDy = 0f
    private var lassoScale = 1f
    private var lassoRotationRad = 0f
    private var lassoStartNormX = 0f
    private var lassoStartNormY = 0f
    private var lassoPivotX = 0.5f
    private var lassoPivotY = 0.5f
    private var lassoTapCandidate = false
    private var lassoTapDownScreenX = 0f
    private var lassoTapDownScreenY = 0f
    private var lassoTapMaxDisplacementPx = 0f
    private var lassoSecondaryStampCandidate = false
    private var lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID
    private var lassoSecondaryStampDownTime = 0L
    private var lassoSecondaryStampDownX = 0f
    private var lassoSecondaryStampDownY = 0f
    private var lassoSecondaryStampPrimaryDownX = 0f
    private var lassoSecondaryStampPrimaryDownY = 0f
    private var lassoSecondaryStampStartSpan = 0f
    private var lassoSecondaryStampStartAngle = 0f
    private var lassoHoldStampTriggeredInGesture = false

    private val handler = Handler(Looper.getMainLooper())
    private val quickEyedropperRunnable = Runnable {
        if (!quickEyedropperPending || !isDrawingStroke || smartShapeApplied) return@Runnable
        if (isEyedropperActive || isPhotoEditMode || CanvasRulerSelection.currentPhotoEditMode) return@Runnable
        if (loupeState.active && (
                !strokeStartedInLoupe ||
                    isPinchingLoupe ||
                    isPendingLoupeOrRewind ||
                    (width > 0 && height > 0 &&
                        hitTestCurrentLoupe(quickEyedropperLastX, quickEyedropperLastY) != CanvasZoomMath.LoupeHitZone.INSIDE_DRAW)
                )
        ) {
            quickEyedropperPending = false
            return@Runnable
        }
        if (activeDrawingTool == BrushTool.CUT_LASSO ||
            activeDrawingTool == BrushTool.ERASER ||
            activeDrawingTool == BrushTool.SPOTLIGHT ||
            activeDrawingTool == BrushTool.SMUDGE ||
            hasLassoSelection
        ) return@Runnable
        if (maxPointersInGesture != 1 || isMultiTouchTransforming || isSingleFingerRulerDragging ||
            isTwoFingerRulerTransforming || isTwoFingerLassoTransforming || isRewinding || isDraggingLoupe || isPinchingLoupe || isPendingLoupeOrRewind
        ) {
            return@Runnable
        }
        val movedDist = hypot(
            quickEyedropperLastX - quickEyedropperDownX,
            quickEyedropperLastY - quickEyedropperDownY
        )
        if (movedDist >= quickEyedropperMoveSlopPx()) {
            quickEyedropperPending = false
            return@Runnable
        }
        val targetX = quickEyedropperLastX
        val targetY = quickEyedropperLastY
        val pointerId = quickEyedropperPointerId
        quickEyedropperPending = false
        cancelActiveStroke()
        isQuickEyedropperActive = true
        quickEyedropperPointerId = pointerId
        eyedropperPoint = PointF(targetX, targetY)
        eyedropperSampledColor = sampleCompositedColorAt(targetX, targetY)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onQuickEyedropperActiveChanged?.invoke(true)
        invalidate()
    }

    private val photoLongPressRunnable = Runnable {
        val targetId = photoLongPressTargetId
        if (!photoLongPressPending || targetId == null || !isDrawingStroke || smartShapeApplied) {
            cancelPendingPhotoLongPress()
            return@Runnable
        }
        if (isEyedropperActive || isQuickEyedropperActive || isPhotoEditMode || CanvasRulerSelection.currentPhotoEditMode) {
            cancelPendingPhotoLongPress()
            return@Runnable
        }
        if (activeDrawingTool == BrushTool.CUT_LASSO || hasLassoSelection) {
            cancelPendingPhotoLongPress()
            return@Runnable
        }
        if (maxPointersInGesture != 1 || isMultiTouchTransforming || isSingleFingerRulerDragging ||
            isTwoFingerRulerTransforming || isTwoFingerLassoTransforming || isRewinding ||
            isDraggingLoupe || isPinchingLoupe || isPendingLoupeOrRewind || loupeState.active
        ) {
            cancelPendingPhotoLongPress()
            return@Runnable
        }
        val movedDist = hypot(
            photoLongPressLastX - photoLongPressDownX,
            photoLongPressLastY - photoLongPressDownY
        )
        if (movedDist >= quickEyedropperMoveSlopPx()) {
            cancelPendingPhotoLongPress()
            return@Runnable
        }
        if (photos.none { it.id == targetId }) {
            cancelPendingPhotoLongPress()
            return@Runnable
        }
        cancelPendingPhotoLongPress()
        cancelActiveStroke()
        suppressRemainingPointersUntilUp = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onPhotoLongPressed?.invoke(targetId)
        invalidate()
    }

    private fun isSmartShapeActiveForCurrentStroke(): Boolean {
        if (!smartShapeEnabled) return false
        if (activeDrawingTool !in SMART_SHAPE_TOOLS) return false
        if (activeDrawingTool == BrushTool.SPOTLIGHT && activeSpotlightEraseMask) return false
        return true
    }

    private val smartShapeRunnable = Runnable {
        if (!isDrawingStroke || quickEyedropperPending || photoLongPressPending || !isSmartShapeActiveForCurrentStroke() || smartShapeApplied) return@Runnable
        val aspect = if (height > 0) width.toFloat() / height.toFloat() else 0.75f
        val allowConnectorSnap = activeDrawingTool in SMART_SHAPE_CONNECTOR_TOOLS
        val precomputedTargets = if (allowConnectorSnap) {
            getOrBuildConnectorSnapTargets(aspect)
        } else {
            null
        }
        val recognized = SmartShapeRecognizer.recognize(
            raw = activePoints.toList(),
            canvasAspectRatio = aspect,
            existingStrokes = if (allowConnectorSnap) strokes else emptyList(),
            closedShapesOnly = activeDrawingTool == BrushTool.FILL,
            precomputedTargets = precomputedTargets
        )
        if (recognized != null) {
            smartShapeApplied = true
            smartShapeBaseResult = recognized
            smartShapePoints = recognized.points
            smartShapeSnapAnchors = recognized.snappedAnchorPoints
            liveSnapPreviewAnchors = emptyList()
            smartShapeLastLabel = recognized.shapeLabel
            val anchorPt = activePoints.lastOrNull()
            if (anchorPt != null && recognized.shapeKind == SmartShapeRecognizer.ShapeKind.CLOSED_SHAPE) {
                val dx = (anchorPt.x - recognized.centerX) * aspect
                val dy = anchorPt.y - recognized.centerY
                smartShapeAdjustBaseDist = hypot(dx, dy)
                smartShapeAdjustBaseAngle = atan2(dy.toDouble(), dx.toDouble()).toFloat()
            } else {
                smartShapeAdjustBaseDist = 0f
                smartShapeAdjustBaseAngle = 0f
            }
            rebuildWetInkLayer(recognized.points, isSmartShape = true)
            notifySpotlightOverlayChangedIfNeeded()
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onSmartShapeRecognized?.invoke(recognized.shapeLabel)
            invalidate()
        }
    }

    private val snapAnchorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 200, 93, 62)
        style = Paint.Style.FILL
    }

    private val snapAnchorHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 200, 93, 62)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val lassoOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C85D3E")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private val lassoSelectionClipPath = Path()
    private val lassoFallbackBoundsRect = RectF()
    private val lassoPaperShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val lassoPaperFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val lassoPaperEdgeHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val lassoPaperEdgeAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(145, 200, 93, 62)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val hoverCursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 44, 42, 41)
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
    }

    private val loupeOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 22f
        strokeCap = Paint.Cap.BUTT
    }

    private val eyedropperOldColorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 22f
        strokeCap = Paint.Cap.BUTT
    }

    private val loupeRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val eyedropperOuterHairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 24, 24, 28)
        style = Paint.Style.STROKE
    }

    private val eyedropperShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 18, 18, 22)
        style = Paint.Style.FILL
    }

    private val eyedropperBackdropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val eyedropperBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = false
    }

    private val eyedropperSplitDividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 255, 255, 255)
        style = Paint.Style.STROKE
    }

    private val eyedropperReticleOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val eyedropperReticleInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 28, 26, 24)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val eyedropperCenterDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val eyedropperLoupeClipPath = Path()
    private val eyedropperLoupeArcRect = RectF()
    private val eyedropperLoupeDstRect = RectF()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        isFocusable = true
        CanvasRulerSelection.addListener(rulerSelectionListener)
        syncRulerSelectionState(triggerInvalidate = false)
        scheduleProceduralGrainWarmUpIfNeeded()
    }

    fun updateState(
        strokes: List<CanvasStroke>,
        photos: List<CollagePhotoItem> = emptyList(),
        notes: List<CanvasTextNote> = emptyList(),
        editingNoteId: String? = null,
        noteTopSafeBottomPx: Float = 0f,
        noteBottomSafeLimitPx: Float = 0f,
        template: PaperTemplate,
        grainEnabled: Boolean,
        spreadGutter: Boolean,
        pageBackgroundArgb: Long?,
        tool: BrushTool,
        colorArgb: Long,
        eraserSoftness: EraserSoftness,
        palmRejection: Boolean,
        rewindEnabled: Boolean,
        smartShape: Boolean,
        barrelEraser: Boolean,
        preset: StylusPreset,
        selectedLassoIds: Set<String>,
        selectedLassoPhotoIds: Set<String> = emptySet(),
        selectedLassoNoteIds: Set<String> = emptySet(),
        selectedLassoPolygon: List<NormalizedPoint> = emptyList(),
        eyedropperActive: Boolean,
        loupeActive: Boolean = false,
        loupeMagnification: Float = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION,
        photoEditMode: Boolean = false,
        eyedropperTopSafeInsetPx: Float = 0f,
        eyedropperBottomSafeInsetPx: Float = 0f,
        trayExpanded: Boolean = true,
        bottomEdgeInsetPx: Float = 0f,
        canUndo: Boolean = canUndoHistory,
        canRedo: Boolean = canRedoHistory
    ) {
        updateStateCallCountForTest++
        val strokesChanged = strokes !== this.strokes
        if (strokesChanged) {
            this.strokes = strokes
            this.strokesVersion++
            clearConnectorSnapTargetsCache()
            clearLoupeVisibleStrokesCache()
            if (strokes.isEmpty() && liveSnapPreviewAnchors.isNotEmpty()) {
                liveSnapPreviewAnchors = emptyList()
            }
            val hasSpotlight = StrokeRenderer.hasSpotlightStrokes(strokes)
            this.hasSpotlightStrokes = hasSpotlight
            this.spotlightOverlayStrokes = if (hasSpotlight) {
                strokes.filter { it.tool == BrushTool.SPOTLIGHT.name }
            } else {
                emptyList()
            }
            if (!hasSpotlight) {
                releaseSpotlightMaskCache()
            }
            dryInkDirty = true
            if (strokes.none { it.tool == BrushTool.SMUDGE.name }) {
                clearLoupeSmudgeBaseCache()
            } else {
                invalidateLoupeSmudgeBaseCacheKey()
            }
        }
        val previousPhotos = this.photos
        val photosChanged = if (photos !== previousPhotos) {
            val changed = previousPhotos != photos
            this.photos = photos
            changed
        } else {
            false
        }
        val photoFilePathsChanged = photosChanged && havePhotoFilePathsChanged(previousPhotos, photos)
        val notesChanged = if (notes !== this.notes) {
            val changed = this.notes != notes
            this.notes = notes
            changed
        } else {
            false
        }
        if (notesChanged) {
            loupeNoteLayoutCache.evictAll()
        }
        val editingNoteChanged = this.editingNoteId != editingNoteId
        this.editingNoteId = editingNoteId
        val safeNoteTop = noteTopSafeBottomPx.coerceAtLeast(0f)
        val safeNoteBottom = noteBottomSafeLimitPx.coerceAtLeast(0f)
        val noteInsetsChanged = abs(this.noteTopSafeBottomPx - safeNoteTop) > 0.5f ||
            abs(this.noteBottomSafeLimitPx - safeNoteBottom) > 0.5f
        this.noteTopSafeBottomPx = safeNoteTop
        this.noteBottomSafeLimitPx = safeNoteBottom
        var livePreviewCleared = false
        if (photosChanged) {
            val currentPreview = livePreviewPhoto
            if (currentPreview != null && photos.none { it.id == currentPreview.id }) {
                livePreviewPhoto = null
                livePreviewCleared = true
            }
            val currentCropGhostId = cropGhostPhotoId
            if (currentCropGhostId != null && photos.none { it.id == currentCropGhostId }) {
                cropGhostPhotoId = null
                livePreviewCleared = true
            }
            if (photoFilePathsChanged) {
                syncPhotoBitmapCache()
            }
            flattenedCompositeDirty = true
            invalidateDoubleBufferSnapshotsInCheckpoints()
            invalidateLoupeSmudgeBaseCacheKey()
        }
        val prevPaperBaseColor = PaperRenderer.getPaperBaseColor(this.paperTemplate, this.pageBackgroundArgb)
        val nextPaperBaseColor = PaperRenderer.getPaperBaseColor(template, pageBackgroundArgb)
        val grainChanged = this.paperGrainEnabled != grainEnabled
        val paperDarkModeChanged = PaperRenderer.isDarkColor(prevPaperBaseColor) != PaperRenderer.isDarkColor(nextPaperBaseColor)
        val paperChanged = this.paperTemplate != template ||
            grainChanged ||
            this.isSpreadGutter != spreadGutter ||
            this.pageBackgroundArgb != pageBackgroundArgb
        if (paperChanged) {
            paperDirty = true
            flattenedCompositeDirty = true
            invalidateDoubleBufferSnapshotsInCheckpoints()
            invalidateLoupeSmudgeBaseCacheKey()
        }
        if (grainChanged || paperDarkModeChanged) {
            dryInkDirty = true
            clearDryInkCheckpoints()
            clearLoupeHdDryInkCache()
        }
        this.paperTemplate = template
        this.paperGrainEnabled = grainEnabled
        this.isSpreadGutter = spreadGutter
        this.pageBackgroundArgb = pageBackgroundArgb
        val toolChanged = this.activeTool != tool
        this.activeTool = tool
        this.activeColorArgb = colorArgb
        this.eraserSoftness = eraserSoftness
        this.palmRejectionEnabled = palmRejection
        this.rewindGestureEnabled = rewindEnabled
        this.canUndoHistory = canUndo
        this.canRedoHistory = canRedo
        this.smartShapeEnabled = smartShape
        this.stylusBarrelEraser = barrelEraser
        this.stylusPreset = preset
        this.isEyedropperActive = eyedropperActive
        this.isPhotoEditMode = photoEditMode
        if (!photoEditMode && (livePreviewPhoto != null || cropGhostPhotoId != null)) {
            livePreviewPhoto = null
            cropGhostPhotoId = null
            livePreviewCleared = true
            if (flattenedCompositeActive) {
                flattenedCompositeDirty = true
            }
        }
        val eyedropperSafeInsetsChanged =
            abs(this.eyedropperTopSafeInsetPx - eyedropperTopSafeInsetPx.coerceAtLeast(0f)) > 0.5f ||
                abs(this.eyedropperBottomSafeInsetPx - eyedropperBottomSafeInsetPx.coerceAtLeast(0f)) > 0.5f
        this.eyedropperTopSafeInsetPx = eyedropperTopSafeInsetPx.coerceAtLeast(0f)
        this.eyedropperBottomSafeInsetPx = eyedropperBottomSafeInsetPx.coerceAtLeast(0f)
        this.trayExpanded = trayExpanded
        this.bottomEdgeInsetPx = bottomEdgeInsetPx.coerceAtLeast(0f)
        if (trayExpanded) {
            clearPendingBottomEdgeSwipe()
        }
        if (photoEditMode) {
            cancelQuickEyedropper(notify = true)
            if (isDrawingStroke) {
                cancelActiveStroke()
            }
        }
        if (eyedropperActive && isMultiTouchTransforming) {
            isMultiTouchTransforming = false
            onViewportTransformingChanged?.invoke(false)
        }
        if (eyedropperActive || tool == BrushTool.CUT_LASSO) {
            cancelQuickEyedropper(notify = true)
        }
        if (!eyedropperActive && !isQuickEyedropperActive) eyedropperPoint = null

        val loupeActiveChanged = this.loupeState.active != loupeActive
        val shouldSyncLoupeMagnification = (!isPinchingLoupe && !isPendingLoupeOrRewind) || !loupeActive || loupeActiveChanged
        val loupeMagChanged = shouldSyncLoupeMagnification &&
            abs(this.loupeState.magnification - loupeMagnification) > 0.01f
        val loupeChanged = loupeActiveChanged || loupeMagChanged
        if (loupeChanged) {
            this.loupeState = if (!loupeActive) {
                isDraggingLoupe = false
                isPinchingLoupe = false
                isPendingLoupeOrRewind = false
                loupeGestureStartState = null
                loupeGestureAllowsOrbitRewind = false
                hasTriggeredLoupeCloseHaptic = false
                strokeStartedInLoupe = false
                twoFingerLassoStartedInLoupe = false
                resetLoupeStrokeFollowTracking()
                clearLoupeHdDryInkCache()
                this.loupeState.copy(active = false, magnification = loupeMagnification)
            } else {
                val targetMag = if (shouldSyncLoupeMagnification) loupeMagnification else this.loupeState.magnification
                this.loupeState.copy(active = true, magnification = targetMag)
            }
            if (loupeActiveChanged) {
                notifyLoupeGeometryChanged()
            }
        }

        val lassoIdsChanged = this.selectedLassoIds != selectedLassoIds
        val lassoPhotosChanged = this.selectedLassoPhotoIds != selectedLassoPhotoIds
        val lassoNotesChanged = this.selectedLassoNoteIds != selectedLassoNoteIds
        val lassoPolygonChanged = this.selectedLassoPolygon != selectedLassoPolygon
        val lassoChanged = lassoIdsChanged || lassoPhotosChanged || lassoNotesChanged || lassoPolygonChanged
        if (lassoPhotosChanged) {
            flattenedCompositeDirty = true
            invalidateDoubleBufferSnapshotsInCheckpoints()
            invalidateLoupeSmudgeBaseCacheKey()
        }
        this.selectedLassoIds = selectedLassoIds
        this.selectedLassoPhotoIds = selectedLassoPhotoIds
        this.selectedLassoNoteIds = selectedLassoNoteIds
        this.selectedLassoPolygon = if (selectedLassoIds.isEmpty() && selectedLassoPhotoIds.isEmpty() && selectedLassoNoteIds.isEmpty()) {
            emptyList()
        } else {
            selectedLassoPolygon
        }
        if (!hasLassoSelection) {
            if (lassoIdsChanged || isDraggingLasso || isTwoFingerLassoTransforming) {
                dryInkDirty = true
                invalidateLoupeSmudgeBaseCacheKey()
            }
            resetLassoTransformState()
            invalidateLassoLiftedSnapshot(recycleBitmap = true)
            releaseLassoSmudgeSourceBitmap()
        } else if (lassoIdsChanged) {
            dryInkDirty = true
            invalidateLoupeSmudgeBaseCacheKey()
        }

        val rulerChanged = syncRulerSelectionState(triggerInvalidate = false)

        if (dryInkDirty || paperChanged || lassoChanged || photosChanged || livePreviewCleared || loupeChanged || rulerChanged ||
            (toolChanged && hoverPoint != null) ||
            (this.selectedLassoNoteIds.isNotEmpty() && (notesChanged || editingNoteChanged || noteInsetsChanged)) ||
            (this.loupeState.active && (notesChanged || editingNoteChanged || noteInsetsChanged)) ||
            (eyedropperSafeInsetsChanged && eyedropperPoint != null)
        ) {
            invalidate()
        }
        if (strokesChanged || lassoChanged || (toolChanged && hoverPoint != null)) {
            notifySpotlightOverlayChangedIfNeeded()
        }
    }

    /**
     * Lightweight per-frame photo transform preview channel used during photo edit gestures.
     * Substitutes the target photo's geometry when rendering Layer 1.5 (under dry ink, preserving
     * optical watercolor multiply and spotlight blend order) and marks only the active composite
     * dirty when needed, without rescanning the photo bitmap cache or invalidating dry-ink
     * checkpoint double-buffer snapshots.
     */
    fun setLivePreviewPhoto(photo: CollagePhotoItem?) {
        if (livePreviewPhoto == photo) return
        livePreviewPhoto = photo
        if (flattenedCompositeActive) {
            flattenedCompositeDirty = true
        }
        invalidate()
    }

    fun setCropGhostPhotoId(photoId: String?) {
        if (cropGhostPhotoId == photoId) return
        cropGhostPhotoId = photoId
        if (flattenedCompositeActive) {
            flattenedCompositeDirty = true
        }
        invalidate()
    }

    fun resetViewport() {
        if (livePreviewPhoto != null || cropGhostPhotoId != null) {
            livePreviewPhoto = null
            cropGhostPhotoId = null
            if (flattenedCompositeActive) {
                flattenedCompositeDirty = true
            }
        }
        springBackAnimator?.cancel()
        springBackAnimator = null
        viewScale = 1f
        offsetX = 0f
        offsetY = 0f
        hasTriggeredPinchExitHaptic = false
        pinchCanExitBelowOne = true
        hasTriggeredSnapToOneHaptic = false
        cancelLivePinchExitIfActive()
        isDraggingLoupe = false
        isPinchingLoupe = false
        isPendingLoupeOrRewind = false
        loupeGestureStartState = null
        loupeGestureAllowsOrbitRewind = false
        hasTriggeredLoupeCloseHaptic = false
        strokeStartedInLoupe = false
        twoFingerLassoStartedInLoupe = false
        resetLoupeStrokeFollowTracking()
        resetSingleFingerRulerDrag()
        isTwoFingerRulerTransforming = false
        twoFingerRulerStartedInLoupe = false
        activeStrokeRulerEdge = null
        onViewportChanged?.invoke(viewScale, offsetX, offsetY)
        invalidate()
    }

    fun animateViewportBackToIdentity() {
        springBackAnimator?.cancel()
        val startScale = viewScale
        val startOffsetX = offsetX
        val startOffsetY = offsetY
        val reboundLivePinchExit = isLivePinchExiting
        springBackAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                viewScale = startScale + (1f - startScale) * t
                offsetX = startOffsetX + (0f - startOffsetX) * t
                offsetY = startOffsetY + (0f - startOffsetY) * t
                onViewportChanged?.invoke(viewScale, offsetX, offsetY)
                if (reboundLivePinchExit && isLivePinchExiting) {
                    onPinchExitUpdate?.invoke(viewScale, offsetX, offsetY)
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (reboundLivePinchExit && isLivePinchExiting) {
                        isLivePinchExiting = false
                        prevPinchExitEventTime = 0L
                        smoothedPinchExitZoomVelocity = 0f
                        onPinchExitUpdate?.invoke(CanvasZoomMath.IDENTITY_SCALE, offsetX, offsetY)
                        onPinchExitEnd?.invoke(false, CanvasZoomMath.IDENTITY_SCALE, 0f)
                    }
                }

                override fun onAnimationCancel(animation: Animator) {
                    if (reboundLivePinchExit && isLivePinchExiting) {
                        isLivePinchExiting = false
                        prevPinchExitEventTime = 0L
                        smoothedPinchExitZoomVelocity = 0f
                        onPinchExitEnd?.invoke(false, viewScale, 0f)
                    }
                }
            })
            start()
        }
    }

    private fun cancelLivePinchExitIfActive() {
        if (!isLivePinchExiting) return
        isLivePinchExiting = false
        prevPinchExitEventTime = 0L
        smoothedPinchExitZoomVelocity = 0f
        onPinchExitEnd?.invoke(false, CanvasZoomMath.IDENTITY_SCALE, 0f)
    }

    private fun abortLivePinchExitIfNeeded() {
        if (!isLivePinchExiting) return
        isLivePinchExiting = false
        prevPinchExitEventTime = 0L
        smoothedPinchExitZoomVelocity = 0f
        onPinchExitUpdate?.invoke(CanvasZoomMath.IDENTITY_SCALE, offsetX, offsetY)
        onPinchExitEnd?.invoke(false, viewScale, 0f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clearConnectorSnapTargetsCache()
        clearLoupeVisibleStrokesCache()
        releaseSpotlightMaskCache()
        if (w <= 0 || h <= 0) {
            liveSnapPreviewAnchors = emptyList()
            return
        }
        CanvasAspectRatioSpec.computeFromSize(w, h)?.let { aspectRatio ->
            onCanvasAspectRatioChanged?.invoke(aspectRatio)
        }
        clearDryInkCheckpoints()
        clearDryInkDoubleBuffer()
        clearLoupeHdDryInkCache()
        invalidateLassoLiftedSnapshot(recycleBitmap = true)
        releaseLassoSmudgeSourceBitmap()
        dryInkContentVersion++
        dryInkBitmap?.recycle()
        wetInkBitmap?.recycle()
        paperBitmap?.recycle()
        val maxDim = 2048
        val ratio = minOf(1f, maxDim.toFloat() / maxOf(w, h).toFloat())
        val bw = (w * ratio).toInt().coerceAtLeast(1)
        val bh = (h * ratio).toInt().coerceAtLeast(1)
        paperBitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        paperCanvas = Canvas(paperBitmap!!)
        paperDirty = true
        dryInkBitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        dryInkCanvas = Canvas(dryInkBitmap!!)
        dryInkDirty = true
        notifySpotlightOverlayChangedIfNeeded()
        dryInkBitmapSyncedWithStrokes = false
        wetInkBitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        wetInkCanvas = Canvas(wetInkBitmap!!)
        wetInkHasContent = false
        if (isDrawingStroke && activePoints.isNotEmpty() && usesWetInkBitmap(activeDrawingTool)) {
            val pts = smartShapePoints ?: activePoints
            rebuildWetInkLayer(pts, isSmartShape = smartShapeApplied)
        }
        if (photos.isNotEmpty()) {
            syncPhotoBitmapCache()
        }
        updateRulerGeometryForSize(w, h, oldw, oldh)
        if (loupeState.active) {
            notifyLoupeGeometryChanged()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isViewDetached = false
        CanvasRulerSelection.addListener(rulerSelectionListener)
        syncRulerSelectionState(triggerInvalidate = false)
        if (photos.isNotEmpty()) {
            syncPhotoBitmapCache()
        }
    }

    override fun onDetachedFromWindow() {
        isViewDetached = true
        CanvasRulerSelection.removeListener(rulerSelectionListener)
        handler.removeCallbacks(smartShapeRunnable)
        handler.removeCallbacks(quickEyedropperRunnable)
        handler.removeCallbacks(photoLongPressRunnable)
        clearPendingBottomEdgeSwipe()
        isQuickEyedropperActive = false
        quickEyedropperPending = false
        photoLongPressPending = false
        photoLongPressTargetId = null
        photoLongPressPointerId = MotionEvent.INVALID_POINTER_ID
        drawingActiveNotified = false
        livePreviewPhoto = null
        cropGhostPhotoId = null
        springBackAnimator?.cancel()
        springBackAnimator = null
        clearPhotoBitmapCache()
        eyedropperSampleBitmap?.recycle()
        eyedropperSampleBitmap = null
        eyedropperSampleCanvas = null
        clearDryInkCheckpoints()
        clearDryInkDoubleBuffer()
        clearConnectorSnapTargetsCache()
        clearLoupeHdDryInkCache()
        strokeNormBoundsCache.clear()
        strokeNormBoundsSyncedVersion = -1
        loupeNoteLayoutCache.evictAll()
        loupeNoteTextPaintCache.evictAll()
        paperBitmap?.recycle()
        paperBitmap = null
        paperCanvas = null
        paperDirty = true
        dryInkBitmap?.recycle()
        dryInkBitmap = null
        dryInkCanvas = null
        dryInkBitmapSyncedWithStrokes = false
        releaseSpotlightMaskCache()
        invalidateLassoLiftedSnapshot(recycleBitmap = true)
        releaseLassoSmudgeSourceBitmap()
        wetInkBitmap?.recycle()
        wetInkBitmap = null
        wetInkCanvas = null
        wetInkHasContent = false
        liveSmudgeTargetLayer = LiveSmudgeTargetLayer.NONE
        liveSmudgeWorkspaceSeeded = false
        liveStrokeSession.reset()
        super.onDetachedFromWindow()
    }

    internal fun getPaperBitmapForTest(): Bitmap? = paperBitmap

    internal fun getDryInkBitmapForTest(): Bitmap? = dryInkBitmap

    private fun notifySpotlightOverlayChangedIfNeeded() {
        if (!deferSpotlightOverlayToTopLayer) {
            lastNotifiedSpotlightOverlayActive = false
            return
        }
        val active = hasActiveSpotlightOverlay()
        if (active || lastNotifiedSpotlightOverlayActive) {
            lastNotifiedSpotlightOverlayActive = active
            onSpotlightOverlayInvalidated?.invoke()
        }
    }

    internal fun hasActiveSpotlightOverlay(): Boolean {
        if (hasSpotlightStrokes) return true
        return isDrawingStroke &&
            activeDrawingTool == BrushTool.SPOTLIGHT &&
            !activeSpotlightEraseMask &&
            activePoints.isNotEmpty()
    }

    private fun shouldDeferSpotlightAndAssistantOverlaysToTopLayer(): Boolean {
        return deferSpotlightOverlayToTopLayer && hasActiveSpotlightOverlay()
    }

    private fun drawStylusHoverCursor(canvas: Canvas, wF: Float) {
        hoverPoint?.let { hp ->
            val r = (activeTool.defaultSize * (wF / 1000f) * 0.45f).coerceIn(5f, 34f)
            canvas.drawCircle(hp.x, hp.y, r, hoverCursorPaint)
        }
    }

    internal fun drawSpotlightOverlayToExternalCanvas(canvas: Canvas, wF: Float, hF: Float) {
        if (!hasActiveSpotlightOverlay()) return
        onExternalOverlayDrawStageForTest?.invoke("spotlight")
        drawSpotlightOverlayLayer(canvas, wF, hF)
        onExternalOverlayDrawStageForTest?.invoke("assistant_huds")
        drawAssistantHudsLayer(canvas, wF, hF)
        onExternalOverlayDrawStageForTest?.invoke("hover_cursor")
        drawStylusHoverCursor(canvas, wF)
    }

    internal fun getSpotlightMaskBitmapForTest(): Bitmap? = spotlightMaskBitmap

    private fun releaseSpotlightMaskCache() {
        spotlightMaskBitmap?.recycle()
        spotlightMaskBitmap = null
        spotlightMaskCanvas = null
        spotlightMaskCacheKey = null
    }

    private fun rebuildSpotlightMaskIfNeeded(
        excludedLassoSpotlightIds: Set<String> = emptySet()
    ): Bitmap? {
        if (!hasSpotlightStrokes) {
            releaseSpotlightMaskCache()
            return null
        }
        val dryBmp = dryInkBitmap
        if (dryBmp == null || dryBmp.isRecycled) return null
        val bmpW = dryBmp.width
        val bmpH = dryBmp.height
        if (bmpW <= 0 || bmpH <= 0) return null

        val desiredExcluded = if (excludedLassoSpotlightIds.isEmpty()) emptySet() else excludedLassoSpotlightIds
        val currentBmp = spotlightMaskBitmap
        val currentKey = spotlightMaskCacheKey
        if (
            currentBmp != null &&
            !currentBmp.isRecycled &&
            currentKey != null &&
            currentKey.strokesVersion == strokesVersion &&
            currentKey.bmpWidth == bmpW &&
            currentKey.bmpHeight == bmpH &&
            currentKey.excludedLassoSpotlightIds == desiredExcluded
        ) {
            return currentBmp
        }

        val maskBmp = if (
            currentBmp != null &&
            !currentBmp.isRecycled &&
            currentBmp.width == bmpW &&
            currentBmp.height == bmpH
        ) {
            currentBmp
        } else {
            currentBmp?.recycle()
            Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888).also {
                spotlightMaskBitmap = it
                spotlightMaskCanvas = Canvas(it)
            }
        }
        val maskCanvas = spotlightMaskCanvas ?: Canvas(maskBmp).also {
            spotlightMaskCanvas = it
        }
        StrokeRenderer.renderSpotlightMaskBitmap(
            canvas = maskCanvas,
            spotlightStrokes = spotlightOverlayStrokes,
            width = bmpW.toFloat(),
            height = bmpH.toFloat(),
            excludedSpotlightIds = desiredExcluded
        )
        spotlightMaskCacheKey = SpotlightMaskCacheKey(
            strokesVersion = strokesVersion,
            bmpWidth = bmpW,
            bmpHeight = bmpH,
            excludedLassoSpotlightIds = if (desiredExcluded.isEmpty()) emptySet() else desiredExcluded.toSet()
        )
        totalSpotlightMaskRebuildsForTest++
        return maskBmp
    }

    internal fun getDryInkBlendSegmentCountForTest(): Int {
        if (!flattenedCompositeActive) return 0
        var count = 0
        if (flattenedCompositeBitmap?.let { !it.isRecycled } == true) count++
        if (activeSegmentBitmap?.let { !it.isRecycled } == true) count++
        return count
    }

    internal fun getResidentDryInkBlendBitmapCountForTest(): Int = getDryInkBlendSegmentCountForTest()

    internal fun getResidentDryInkBlendBitmapBytesForTest(): Long {
        if (!flattenedCompositeActive) return 0L
        var total = 0L
        flattenedCompositeBitmap?.takeIf { !it.isRecycled }?.let {
            total += it.width.toLong() * it.height.toLong() * 4L
        }
        activeSegmentBitmap?.takeIf { !it.isRecycled }?.let {
            total += it.width.toLong() * it.height.toLong() * 4L
        }
        return total
    }

    internal fun getActiveStrokeIdForTest(): String? = activeStrokeId

    internal fun getLassoSmudgeSourceBitmapForTest(): Bitmap? = lassoSmudgeSourceBitmap
    internal fun getLassoLiftedSnapshotBitmapForTest(): Bitmap? = lassoLiftedSnapshotBitmap
    internal fun getLassoLiftedSegmentSnapshotBitmapsForTest(): List<Bitmap> = lassoLiftedSegmentSnapshots.map { it.bitmap }
    internal fun getLassoLiftedSegmentSnapshotCountForTest(): Int = lassoLiftedSegmentSnapshots.size
    internal fun isLassoLiftedSnapshotUsingDirectSegmentedDrawForTest(): Boolean = lassoLiftedSnapshotUsesDirectSegmentedDraw
    internal fun getLassoLiftedSnapshotBakeScaleForTest(): Float = lassoLiftedSnapshotBakeScale
    internal fun getLassoLiftedSnapshotDestRectForTest(): RectF = RectF(lassoLiftedSnapshotDestRect)
    internal fun isLassoLiftedSnapshotValidForTest(): Boolean = lassoLiftedSnapshotKey != null
    internal fun hasSavedLassoPolygonForTest(): Boolean = selectedLassoPolygon.size >= 3
    internal fun getSavedLassoPolygonCountForTest(): Int = selectedLassoPolygon.size
    internal fun isLassoPaperLiftedForTest(): Boolean = hasLassoSelection

    internal fun getDryInkCheckpointStrokeCountsForTest(): List<Int> =
        dryInkCheckpoints.map { it.strokeCount }

    internal fun getDryInkCheckpointBitmapsForTest(): List<Bitmap> =
        dryInkCheckpoints.mapNotNull { it.bitmap }

    internal fun getDryInkCheckpointDoubleBufferCountForTest(): Int =
        dryInkCheckpoints.count { it.doubleBufferSnapshot != null }

    internal fun getDryInkCheckpointDoubleBufferBytesForTest(): Long = dryInkCheckpointDoubleBufferBytes

    internal fun getDryInkCheckpointTotalBytesForTest(): Long =
        dryInkCheckpointTotalBytes + dryInkCheckpointDoubleBufferBytes

    internal fun getWetInkBitmapForTest(): Bitmap? = wetInkBitmap

    internal fun getLiveStrokeSessionForTest(): StrokeRenderer.LiveStrokeSession = liveStrokeSession

    internal fun getLoupeLiveStrokeSessionForTest(): StrokeRenderer.LiveStrokeSession = loupeLiveStrokeSession

    internal fun getLoupeHdWetInkBitmapForTest(): Bitmap? = loupeHdWetInkBitmap

    internal fun getLoupeSmudgeBaseBitmapForTest(): Bitmap? = loupeSmudgeBaseBitmap

    internal fun isLoupeSmudgeBaseCacheValidForTest(): Boolean =
        loupeSmudgeBaseCacheKey != null && loupeSmudgeBaseBitmap?.let { !it.isRecycled } == true

    internal fun getCachedPhotoBitmapsForTest(): Map<String, Bitmap> =
        photoBitmapCache.mapValues { it.value.bitmap }

    internal fun getLivePreviewPhotoForTest(): CollagePhotoItem? = livePreviewPhoto

    internal fun getPhotoCacheTotalBytesForTest(): Long = photoCacheTotalBytes

    internal fun getPendingPhotoDecodeCountForTest(): Int = pendingPhotoDecodeFutures.size

    internal fun setViewportForTest(scale: Float, ox: Float, oy: Float) {
        viewScale = scale
        offsetX = ox
        offsetY = oy
    }

    internal fun getLoupeStateForTest(): CanvasZoomMath.LoupeState = loupeState

    internal fun setLoupeStateForTest(state: CanvasZoomMath.LoupeState) {
        loupeState = state
        notifyLoupeGeometryChanged()
        invalidate()
    }

    internal fun isPinchingLoupeForTest(): Boolean = isPinchingLoupe

    internal fun getNotesForTest(): List<CanvasTextNote> = notes

    internal fun getRulerStateForTest(): CanvasRulerState {
        syncRulerSelectionState(triggerInvalidate = false)
        return rulerState
    }

    internal fun getScreenRulerStateForTest(): CanvasRulerState {
        syncRulerSelectionState(triggerInvalidate = false)
        return currentScreenRulerState()
    }

    internal fun getLoupeScreenRulerStateForTest(): CanvasRulerState? {
        syncRulerSelectionState(triggerInvalidate = false)
        if (!loupeState.active || width <= 0 || height <= 0) return null
        return currentLoupeScreenRulerState(
            loupeCx = loupeState.centerXNorm * width.toFloat(),
            loupeCy = loupeState.centerYNorm * height.toFloat()
        )
    }

    internal fun isStylusBlockedOnRulerBodyForTest(): Boolean = isStylusBlockedOnRulerBody

    internal fun setRulerStateForTest(state: CanvasRulerState) {
        rulerState = state
        rulerInitializedForView = state.halfLengthPx > 0f && state.halfThicknessPx > 0f
        rawRulerAngleDeg = state.angleDeg
        lastRulerSnapTargetDeg = CanvasRulerMath.snapAngle(state.angleDeg).snappedTargetDeg
        CanvasRulerSelection.setActive(state.active)
        invalidate()
    }

    internal fun isSingleFingerRulerDraggingForTest(): Boolean = isSingleFingerRulerDragging

    internal fun isTwoFingerRulerTransformingForTest(): Boolean = isTwoFingerRulerTransforming

    internal fun isTwoFingerRulerStartedInLoupeForTest(): Boolean = twoFingerRulerStartedInLoupe

    internal fun getActiveStrokeRulerEdgeForTest(): CanvasRulerMath.RulerEdge? = activeStrokeRulerEdge

    internal fun triggerSmartShapeHoldForTest() {
        smartShapeRunnable.run()
    }

    internal fun getSmartShapeSnapAnchorsForTest(): List<StrokePoint> = smartShapeSnapAnchors

    internal fun getLiveSnapPreviewAnchorsForTest(): List<StrokePoint> = liveSnapPreviewAnchors

    internal fun isSmartShapeAppliedForTest(): Boolean = smartShapeApplied

    internal fun getSmartShapePointsForTest(): List<StrokePoint>? = smartShapePoints

    internal fun getSmartShapeHoldTolerancePxForTest(): Float = smartShapeHoldTolerancePx()

    internal fun isQuickEyedropperActiveForTest(): Boolean = isQuickEyedropperActive

    internal fun isQuickEyedropperPendingForTest(): Boolean = quickEyedropperPending

    internal fun triggerQuickEyedropperHoldForTest() {
        quickEyedropperRunnable.run()
    }

    internal fun isPhotoLongPressPendingForTest(): Boolean = photoLongPressPending

    internal fun getPhotoLongPressTargetIdForTest(): String? = photoLongPressTargetId

    internal fun triggerPhotoLongPressHoldForTest() {
        photoLongPressRunnable.run()
    }

    internal fun getEyedropperSampledColorForTest(): Int = eyedropperSampledColor

    internal fun getEyedropperPointForTest(): PointF? = eyedropperPoint?.let { PointF(it.x, it.y) }

    internal fun getQuickEyedropperMoveSlopPxForTest(): Float = quickEyedropperMoveSlopPx()

    internal fun isDrawingStrokeForTest(): Boolean = isDrawingStroke

    internal fun hasWetInkContentForTest(): Boolean = wetInkHasContent

    internal fun getEyedropperTopSafeInsetPxForTest(): Float = eyedropperTopSafeInsetPx

    internal fun getEyedropperBottomSafeInsetPxForTest(): Float = eyedropperBottomSafeInsetPx

    internal fun getActiveStrokePointerIdForTest(): Int = activeStrokePointerId

    private fun havePhotoFilePathsChanged(
        previous: List<CollagePhotoItem>,
        next: List<CollagePhotoItem>
    ): Boolean {
        if (previous.size == next.size) {
            var allPathsMatch = true
            for (i in previous.indices) {
                if (previous[i].filePath != next[i].filePath) {
                    allPathsMatch = false
                    break
                }
            }
            if (allPathsMatch) return false
        }
        val prevPaths = previous.asSequence()
            .map { it.filePath }
            .filter { it.isNotBlank() }
            .toSet()
        val nextPaths = next.asSequence()
            .map { it.filePath }
            .filter { it.isNotBlank() }
            .toSet()
        return prevPaths != nextPaths
    }

    private fun syncPhotoBitmapCache() {
        syncPhotoBitmapCacheCallCountForTest++
        if (isViewDetached) return
        val activePaths = photos.asSequence()
            .map { it.filePath }
            .filter { it.isNotBlank() }
            .toSet()

        // Cancel in-flight decode tasks for removed photos
        val staleFutures = pendingPhotoDecodeFutures.keys.filter { it !in activePaths }
        for (path in staleFutures) {
            pendingPhotoDecodeFutures.remove(path)?.cancel(true)
        }

        if (activePaths.isEmpty()) return

        val targetMaxDim = if (width > 0 && height > 0) {
            maxOf(width, height).coerceIn(512, MAX_PHOTO_DECODE_DIMENSION)
        } else {
            DEFAULT_PHOTO_DECODE_DIMENSION
        }
        val generation = photoCacheGeneration

        for (path in activePaths) {
            val cached = photoBitmapCache[path]
            if (cached != null && !cached.bitmap.isRecycled) continue
            if (cached != null && cached.bitmap.isRecycled) {
                photoBitmapCache.remove(path)
                photoCacheTotalBytes = (photoCacheTotalBytes - cached.byteSize).coerceAtLeast(0L)
            }
            if (pendingPhotoDecodeFutures.containsKey(path)) continue

            val future = photoDecodeExecutor.submit {
                if (Thread.currentThread().isInterrupted) return@submit
                if (Looper.getMainLooper().thread === Thread.currentThread()) {
                    photoDecodeRanOnMainThreadForTest = true
                }
                photoDecodeCallCountForTest++
                val decoded = CollagePhotoRenderer.decodeSampledBitmap(path, targetMaxDim)
                val deliverRunnable = object : Runnable {
                    override fun run() {
                        synchronized(pendingPhotoDecodeRunnables) {
                            pendingPhotoDecodeRunnables.remove(this)
                        }
                        pendingPhotoDecodeFutures.remove(path)
                        if (decoded == null || decoded.isRecycled) return
                        val stillNeeded = !isViewDetached &&
                            generation == photoCacheGeneration &&
                            photos.any { it.filePath == path }
                        if (!stillNeeded) {
                            decoded.recycle()
                            return
                        }
                        putPhotoBitmapInCache(path, decoded, targetMaxDim)
                        if (flattenedCompositeActive) {
                            flattenedCompositeDirty = true
                            invalidateDoubleBufferSnapshotsInCheckpoints()
                        }
                        invalidate()
                    }
                }
                var shouldPost = false
                synchronized(pendingPhotoDecodeRunnables) {
                    if (!isViewDetached && generation == photoCacheGeneration) {
                        pendingPhotoDecodeRunnables.add(deliverRunnable)
                        shouldPost = true
                    }
                }
                if (shouldPost) {
                    handler.post(deliverRunnable)
                } else if (decoded != null && !decoded.isRecycled) {
                    decoded.recycle()
                }
            }
            pendingPhotoDecodeFutures[path] = future
        }
    }

    private fun putPhotoBitmapInCache(path: String, bitmap: Bitmap, maxDimension: Int) {
        val byteSize = bitmap.allocationByteCount.toLong()
            .coerceAtLeast(bitmap.width.toLong() * bitmap.height.toLong() * 4L)
        photoBitmapCache.remove(path)?.let { existing ->
            photoCacheTotalBytes = (photoCacheTotalBytes - existing.byteSize).coerceAtLeast(0L)
            if (existing.bitmap !== bitmap && !existing.bitmap.isRecycled) {
                existing.bitmap.recycle()
            }
        }

        val activePaths = photos.asSequence().map { it.filePath }.toSet()
        // First evict inactive LRU entries, then oldest active entries if still over cap
        while (
            photoBitmapCache.isNotEmpty() &&
            (photoBitmapCache.size >= MAX_PHOTO_CACHE_COUNT ||
                photoCacheTotalBytes + byteSize > MAX_PHOTO_CACHE_BYTES)
        ) {
            val victimKey = photoBitmapCache.keys.firstOrNull { it !in activePaths }
                ?: photoBitmapCache.keys.firstOrNull()
                ?: break
            val removed = photoBitmapCache.remove(victimKey) ?: break
            photoCacheTotalBytes = (photoCacheTotalBytes - removed.byteSize).coerceAtLeast(0L)
            if (!removed.bitmap.isRecycled) {
                removed.bitmap.recycle()
            }
        }

        photoBitmapCache[path] = PhotoBitmapEntry(bitmap, byteSize, maxDimension)
        photoCacheTotalBytes += byteSize
        photoBitmapCacheVersion++
    }

    private fun clearPhotoBitmapCache() {
        photoCacheGeneration++
        photoBitmapCacheVersion++
        for (future in pendingPhotoDecodeFutures.values) {
            future.cancel(true)
        }
        pendingPhotoDecodeFutures.clear()
        synchronized(pendingPhotoDecodeRunnables) {
            for (runnable in pendingPhotoDecodeRunnables) {
                handler.removeCallbacks(runnable)
            }
            pendingPhotoDecodeRunnables.clear()
        }
        for (entry in photoBitmapCache.values) {
            if (!entry.bitmap.isRecycled) {
                entry.bitmap.recycle()
            }
        }
        photoBitmapCache.clear()
        photoCacheTotalBytes = 0L
    }

    private fun usesWetInkBitmap(tool: BrushTool): Boolean {
        return tool == BrushTool.FOUNTAIN_PEN ||
            tool == BrushTool.PENCIL ||
            tool == BrushTool.MARKER ||
            tool == BrushTool.WATERCOLOR ||
            tool == BrushTool.SMUDGE ||
            tool == BrushTool.ERASER ||
            tool == BrushTool.ROLLER ||
            tool == BrushTool.FILL
    }

    private fun clearWetInkLayer() {
        wetInkCanvas?.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        wetInkHasContent = false
        liveSmudgeTargetLayer = LiveSmudgeTargetLayer.NONE
        liveSmudgeWorkspaceSeeded = false
    }

    private fun prepareLiveSmudgeWorkspaceIfNeeded(forceReseed: Boolean = false): Bitmap? {
        if (activeDrawingTool != BrushTool.SMUDGE) return null
        val bmp = wetInkBitmap ?: return null
        val c = wetInkCanvas ?: return null
        if (bmp.isRecycled) return null
        if (liveSmudgeWorkspaceSeeded && !forceReseed) return bmp

        rebuildDryInkIfNeeded()
        val targetLayer: LiveSmudgeTargetLayer
        val sourceBmp: Bitmap?
        if (!flattenedCompositeActive) {
            targetLayer = LiveSmudgeTargetLayer.DRY_INK
            sourceBmp = dryInkBitmap
        } else {
            val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
            when (
                StrokeRenderer.resolveSegmentedSmudgeTargetMode(
                    hasCommittedSegments = flattenedHasCommittedSegments,
                    activeSegmentHasContent = activeSegmentHasContent,
                    activeSegmentIsOpticalMultiply = activeSegmentIsOpticalMultiply
                )
            ) {
                StrokeRenderer.SmudgeTargetMode.ACTIVE_OPTICAL_MULTIPLY_SEGMENT -> {
                    targetLayer = LiveSmudgeTargetLayer.ACTIVE_OPTICAL_MULTIPLY_SEGMENT
                    sourceBmp = activeSegmentBitmap?.takeIf { !it.isRecycled } ?: dryInkBitmap
                }
                StrokeRenderer.SmudgeTargetMode.FLUSH_AND_SMUDGE_FLATTENED_COMPOSITE -> {
                    flushActiveSegmentIntoFlattened(currentPaperBaseColor)
                    targetLayer = LiveSmudgeTargetLayer.FLATTENED_COMPOSITE
                    sourceBmp = flattenedCompositeBitmap?.takeIf { !it.isRecycled } ?: dryInkBitmap
                }
            }
        }

        if (sourceBmp != null && !sourceBmp.isRecycled) {
            if (sourceBmp.width == bmp.width && sourceBmp.height == bmp.height) {
                c.drawBitmap(sourceBmp, 0f, 0f, smudgeWorkspaceCopyPaint)
            } else {
                bitmapDestRect.set(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat())
                c.drawBitmap(sourceBmp, null, bitmapDestRect, smudgeWorkspaceCopyPaint)
            }
        } else {
            c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }
        liveSmudgeTargetLayer = targetLayer
        liveSmudgeWorkspaceSeeded = true
        wetInkHasContent = true
        return bmp
    }

    private fun beginWetInkStroke() {
        if (!usesWetInkBitmap(activeDrawingTool)) return
        val bmp = wetInkBitmap ?: return
        val c = wetInkCanvas ?: return
        if (bmp.isRecycled) return
        clearWetInkLayer()
        if (activeDrawingTool == BrushTool.SMUDGE) {
            prepareLiveSmudgeWorkspaceIfNeeded(forceReseed = true)
        }
        val strokeId = activeStrokeId ?: "s_${UUID.randomUUID()}".also { activeStrokeId = it }
        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        liveStrokeSession.begin(
            tool = activeDrawingTool,
            colorArgb = activeColorArgb,
            baseSize = activeDrawingTool.defaultSize,
            opacity = 1f,
            isSmartShape = smartShapeApplied,
            width = bmp.width.toFloat(),
            height = bmp.height.toFloat(),
            strokeSeed = strokeId.hashCode(),
            isSoftEraser = eraserSoftness == EraserSoftness.SOFT,
            patternId = if (activeDrawingTool == BrushTool.ROLLER) activeRollerPatternId else null,
            paperGrainEnabled = paperGrainEnabled,
            paperBaseColorArgb = currentPaperBaseColor
        )
        liveStrokeSession.enqueuePoints(activePoints)
        wetInkHasContent = true
    }

    private fun appendWetInkPoints() {
        if (!usesWetInkBitmap(activeDrawingTool)) return
        val bmp = wetInkBitmap ?: return
        if (bmp.isRecycled) return
        if (!liveStrokeSession.isActive) {
            beginWetInkStroke()
            return
        }
        liveStrokeSession.enqueuePoints(activePoints)
        wetInkHasContent = true
    }

    private fun resolveSmudgeSourceBitmapForWetInk(): Bitmap? {
        if (!flattenedCompositeActive) return dryInkBitmap
        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        return when (
            StrokeRenderer.resolveSegmentedSmudgeTargetMode(
                hasCommittedSegments = flattenedHasCommittedSegments,
                activeSegmentHasContent = activeSegmentHasContent,
                activeSegmentIsOpticalMultiply = activeSegmentIsOpticalMultiply
            )
        ) {
            StrokeRenderer.SmudgeTargetMode.ACTIVE_OPTICAL_MULTIPLY_SEGMENT -> {
                activeSegmentBitmap?.takeIf { !it.isRecycled } ?: dryInkBitmap
            }
            StrokeRenderer.SmudgeTargetMode.FLUSH_AND_SMUDGE_FLATTENED_COMPOSITE -> {
                flushActiveSegmentIntoFlattened(currentPaperBaseColor)
                flattenedCompositeBitmap?.takeIf { !it.isRecycled } ?: dryInkBitmap
            }
        }
    }

    private fun flushPendingWetInkIfNeeded() {
        if (!isDrawingStroke || !liveStrokeSession.isActive || !liveStrokeSession.hasPendingFlush()) return
        if (!usesWetInkBitmap(activeDrawingTool)) return
        val bmp = wetInkBitmap ?: return
        val c = wetInkCanvas ?: return
        if (bmp.isRecycled) return
        if (activeDrawingTool == BrushTool.SMUDGE) {
            val workspaceBmp = prepareLiveSmudgeWorkspaceIfNeeded() ?: return
            liveStrokeSession.flushPending(c, workspaceBmp, inPlaceWorkspaceBitmap = workspaceBmp)
            return
        }
        liveStrokeSession.flushPending(c, dryInkBitmap)
    }

    private fun rebuildWetInkLayer(points: List<StrokePoint>, isSmartShape: Boolean) {
        if (!usesWetInkBitmap(activeDrawingTool)) return
        val bmp = wetInkBitmap ?: return
        val c = wetInkCanvas ?: return
        if (bmp.isRecycled) return
        clearWetInkLayer()
        if (points.isEmpty()) {
            liveStrokeSession.reset()
            return
        }
        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        val smudgeWorkspaceBmp = if (activeDrawingTool == BrushTool.SMUDGE) {
            prepareLiveSmudgeWorkspaceIfNeeded(forceReseed = true)
        } else {
            null
        }
        val sourceBmp = smudgeWorkspaceBmp ?: dryInkBitmap
        liveStrokeSession.rebuildFull(
            wetCanvas = c,
            tool = activeDrawingTool,
            colorArgb = activeColorArgb,
            baseSize = activeDrawingTool.defaultSize,
            opacity = 1f,
            isSmartShape = isSmartShape,
            width = bmp.width.toFloat(),
            height = bmp.height.toFloat(),
            points = points,
            sourceInkBitmap = sourceBmp,
            strokeSeed = activeStrokeId?.hashCode() ?: "wet_live".hashCode(),
            isSoftEraser = eraserSoftness == EraserSoftness.SOFT,
            patternId = if (activeDrawingTool == BrushTool.ROLLER) activeRollerPatternId else null,
            paperGrainEnabled = paperGrainEnabled,
            paperBaseColorArgb = currentPaperBaseColor,
            inPlaceWorkspaceBitmap = smudgeWorkspaceBmp
        )
        wetInkHasContent = true
    }

    private fun findCommonPrefixLength(
        oldStrokes: List<CanvasStroke>,
        oldHidden: Set<String>,
        newStrokes: List<CanvasStroke>,
        newHidden: Set<String>
    ): Int {
        val minSize = minOf(oldStrokes.size, newStrokes.size)
        val oldHasHidden = oldHidden.isNotEmpty()
        val newHasHidden = newHidden.isNotEmpty()
        for (i in 0 until minSize) {
            val sOld = oldStrokes[i]
            val sNew = newStrokes[i]
            if (sOld !== sNew && sOld != sNew) return i
            val wasHidden = oldHasHidden && sOld.id in oldHidden
            val isHidden = newHasHidden && sNew.id in newHidden
            if (wasHidden != isHidden) return i
        }
        return minSize
    }

    private fun clearDryInkDoubleBuffer() {
        flattenedCompositeBitmap?.let { if (!it.isRecycled) it.recycle() }
        flattenedCompositeBitmap = null
        flattenedCompositeCanvas = null
        activeSegmentBitmap?.let { if (!it.isRecycled) it.recycle() }
        activeSegmentBitmap = null
        activeSegmentCanvas = null
        activeSegmentIsOpticalMultiply = false
        activeSegmentHasContent = false
        flattenedHasCommittedSegments = false
        flattenedCompositeActive = false
        flattenedCompositeDirty = true
    }

    private fun recycleDoubleBufferSnapshot(snap: DryInkDoubleBufferSnapshot?) {
        if (snap == null) return
        if (!snap.flattenedBitmap.isRecycled) snap.flattenedBitmap.recycle()
        snap.activeSegmentBitmap?.let { if (!it.isRecycled) it.recycle() }
        dryInkCheckpointDoubleBufferBytes = (dryInkCheckpointDoubleBufferBytes - snap.byteSize).coerceAtLeast(0L)
    }

    private fun invalidateDoubleBufferSnapshotsInCheckpoints() {
        invalidateDoubleBufferSnapshotsCallCountForTest++
        val iter = dryInkCheckpoints.iterator()
        while (iter.hasNext()) {
            val cp = iter.next()
            val snap = cp.doubleBufferSnapshot
            if (snap != null) {
                recycleDoubleBufferSnapshot(snap)
                cp.doubleBufferSnapshot = null
            }
            if (cp.bitmap == null) {
                dryInkCheckpointTotalBytes = (dryInkCheckpointTotalBytes - cp.byteSize).coerceAtLeast(0L)
                iter.remove()
            }
        }
    }

    private fun recycleCheckpoint(cp: DryInkCheckpoint) {
        cp.bitmap?.let { if (!it.isRecycled) it.recycle() }
        recycleDoubleBufferSnapshot(cp.doubleBufferSnapshot)
        cp.doubleBufferSnapshot = null
    }

    private fun captureCheckpointIfNeeded(strokeCount: Int, bmp: Bitmap) {
        if (strokeCount <= 0 || strokeCount % CHECKPOINT_INTERVAL != 0) return
        if (bmp.isRecycled) return
        val singleBitmapBytes = bmp.width.toLong() * bmp.height.toLong() * 4L
        if (singleBitmapBytes <= 0L || singleBitmapBytes > MAX_CHECKPOINT_BYTES) return

        if (flattenedCompositeActive) {
            val flatBmp = flattenedCompositeBitmap ?: return
            if (flatBmp.isRecycled) return
            val segBmp = activeSegmentBitmap?.takeIf { activeSegmentHasContent && !it.isRecycled }
            val neededBytes = singleBitmapBytes * (if (segBmp != null) 2L else 1L)
            // Keep combined double-buffer checkpoint snapshots strictly within the 32 MiB budget
            // (e.g., at 2048x2048 where 2 resident bitmaps already occupy 32 MiB, skip extra copies).
            if (singleBitmapBytes * 2L >= MAX_DRY_INK_BLEND_SEGMENT_BYTES) return
            if (neededBytes > MAX_DRY_INK_BLEND_SEGMENT_BYTES || neededBytes > MAX_CHECKPOINT_BYTES) return

            val existingIdx = dryInkCheckpoints.indexOfFirst { it.strokeCount == strokeCount }
            if (existingIdx >= 0) {
                val removed = dryInkCheckpoints.removeAt(existingIdx)
                dryInkCheckpointTotalBytes = (dryInkCheckpointTotalBytes - removed.byteSize).coerceAtLeast(0L)
                recycleCheckpoint(removed)
            }

            while (
                dryInkCheckpoints.isNotEmpty() &&
                (dryInkCheckpoints.size >= MAX_CHECKPOINT_COUNT ||
                    dryInkCheckpointDoubleBufferBytes + neededBytes > MAX_DRY_INK_BLEND_SEGMENT_BYTES ||
                    dryInkCheckpointTotalBytes + dryInkCheckpointDoubleBufferBytes + neededBytes > MAX_CHECKPOINT_BYTES)
            ) {
                val oldest = dryInkCheckpoints.removeFirst()
                dryInkCheckpointTotalBytes = (dryInkCheckpointTotalBytes - oldest.byteSize).coerceAtLeast(0L)
                recycleCheckpoint(oldest)
            }

            val dbSnapshot = captureDoubleBufferSnapshotIfWithinBudget(singleBitmapBytes) ?: return
            dryInkCheckpoints.addLast(
                DryInkCheckpoint(
                    strokeCount = strokeCount,
                    bitmap = null,
                    byteSize = 0L,
                    doubleBufferSnapshot = dbSnapshot
                )
            )
            return
        }

        // Replace existing checkpoint at the exact same strokeCount if present
        val existingIdx = dryInkCheckpoints.indexOfFirst { it.strokeCount == strokeCount }
        if (existingIdx >= 0) {
            val removed = dryInkCheckpoints.removeAt(existingIdx)
            dryInkCheckpointTotalBytes = (dryInkCheckpointTotalBytes - removed.byteSize).coerceAtLeast(0L)
            recycleCheckpoint(removed)
        }

        // Evict oldest checkpoints to enforce both snapshot count and memory caps
        while (
            dryInkCheckpoints.isNotEmpty() &&
            (dryInkCheckpoints.size >= MAX_CHECKPOINT_COUNT ||
                dryInkCheckpointTotalBytes + dryInkCheckpointDoubleBufferBytes + singleBitmapBytes > MAX_CHECKPOINT_BYTES)
        ) {
            val oldest = dryInkCheckpoints.removeFirst()
            dryInkCheckpointTotalBytes = (dryInkCheckpointTotalBytes - oldest.byteSize).coerceAtLeast(0L)
            recycleCheckpoint(oldest)
        }

        val snapshot = bmp.copy(Bitmap.Config.ARGB_8888, false) ?: return
        dryInkCheckpoints.addLast(DryInkCheckpoint(strokeCount, snapshot, singleBitmapBytes, null))
        dryInkCheckpointTotalBytes += singleBitmapBytes
    }

    private fun captureDoubleBufferSnapshotIfWithinBudget(singleBitmapBytes: Long): DryInkDoubleBufferSnapshot? {
        if (!flattenedCompositeActive) return null
        val flatBmp = flattenedCompositeBitmap ?: return null
        if (flatBmp.isRecycled) return null
        val segBmp = activeSegmentBitmap?.takeIf { activeSegmentHasContent && !it.isRecycled }
        val neededBytes = singleBitmapBytes * (if (segBmp != null) 2L else 1L)
        // Keep combined double-buffer checkpoint snapshots strictly within the 32 MiB budget
        // (e.g., at 2048x2048 where 2 resident bitmaps already occupy 32 MiB, skip extra copies).
        if (singleBitmapBytes * 2L >= MAX_DRY_INK_BLEND_SEGMENT_BYTES) return null
        if (dryInkCheckpointDoubleBufferBytes + neededBytes > MAX_DRY_INK_BLEND_SEGMENT_BYTES) return null

        val flatCopy = flatBmp.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val segCopy = if (segBmp != null) {
            val copied = segBmp.copy(Bitmap.Config.ARGB_8888, false)
            if (copied == null) {
                flatCopy.recycle()
                return null
            }
            copied
        } else {
            null
        }
        dryInkCheckpointDoubleBufferBytes += neededBytes
        return DryInkDoubleBufferSnapshot(
            flattenedBitmap = flatCopy,
            activeSegmentBitmap = segCopy,
            activeSegmentIsOpticalMultiply = activeSegmentIsOpticalMultiply,
            activeSegmentHasContent = activeSegmentHasContent && segCopy != null,
            flattenedHasCommittedSegments = flattenedHasCommittedSegments,
            byteSize = neededBytes
        )
    }

    private fun invalidateCheckpointsAfter(strokeCount: Int) {
        while (dryInkCheckpoints.isNotEmpty() && dryInkCheckpoints.last().strokeCount > strokeCount) {
            val removed = dryInkCheckpoints.removeLast()
            dryInkCheckpointTotalBytes = (dryInkCheckpointTotalBytes - removed.byteSize).coerceAtLeast(0L)
            recycleCheckpoint(removed)
        }
    }

    private fun findLatestCheckpointAtOrBefore(
        strokeCount: Int,
        targetBmp: Bitmap,
        useOpticalMultiplyDoubleBuffer: Boolean,
        desiredHiddenLassoIds: Set<String>
    ): DryInkCheckpoint? {
        if (useOpticalMultiplyDoubleBuffer) {
            if (flattenedCompositeDirty) return null
            var fallbackNonOptical: DryInkCheckpoint? = null
            for (i in dryInkCheckpoints.size - 1 downTo 0) {
                val cp = dryInkCheckpoints[i]
                if (cp.strokeCount > strokeCount) continue
                val dbSnap = cp.doubleBufferSnapshot
                if (dbSnap != null &&
                    !dbSnap.flattenedBitmap.isRecycled &&
                    dbSnap.flattenedBitmap.width == targetBmp.width &&
                    dbSnap.flattenedBitmap.height == targetBmp.height &&
                    (dbSnap.activeSegmentBitmap == null || !dbSnap.activeSegmentBitmap.isRecycled)
                ) {
                    return cp
                }
                if (fallbackNonOptical == null) {
                    val cpBmp = cp.bitmap
                    if (cpBmp != null &&
                        !cpBmp.isRecycled &&
                        cpBmp.width == targetBmp.width &&
                        cpBmp.height == targetBmp.height &&
                        cp.strokeCount > 0 &&
                        !strokesHaveOpticalMultiplyBefore(cp.strokeCount, desiredHiddenLassoIds)
                    ) {
                        fallbackNonOptical = cp
                    }
                }
            }
            return fallbackNonOptical
        }
        for (i in dryInkCheckpoints.size - 1 downTo 0) {
            val cp = dryInkCheckpoints[i]
            val cpBmp = cp.bitmap
            if (cp.strokeCount <= strokeCount &&
                cpBmp != null &&
                !cpBmp.isRecycled &&
                cpBmp.width == targetBmp.width &&
                cpBmp.height == targetBmp.height
            ) {
                return cp
            }
        }
        return null
    }

    private fun clearDryInkCheckpoints() {
        for (cp in dryInkCheckpoints) {
            recycleCheckpoint(cp)
        }
        dryInkCheckpoints.clear()
        dryInkCheckpointTotalBytes = 0L
        dryInkCheckpointDoubleBufferBytes = 0L
        renderedStrokes = emptyList()
        renderedHiddenLassoIds = emptySet()
        hasRenderedDryInk = false
        dryInkBitmapSyncedWithStrokes = false
    }

    private fun ensureDoubleBufferBitmaps(bmpWidth: Int, bmpHeight: Int): Boolean {
        if (bmpWidth <= 0 || bmpHeight <= 0) return false
        val existingFlat = flattenedCompositeBitmap
        if (existingFlat == null || existingFlat.isRecycled || existingFlat.width != bmpWidth || existingFlat.height != bmpHeight) {
            existingFlat?.let { if (!it.isRecycled) it.recycle() }
            val createdFlat = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
            flattenedCompositeBitmap = createdFlat
            flattenedCompositeCanvas = Canvas(createdFlat)
        }
        val existingSeg = activeSegmentBitmap
        if (existingSeg == null || existingSeg.isRecycled || existingSeg.width != bmpWidth || existingSeg.height != bmpHeight) {
            existingSeg?.let { if (!it.isRecycled) it.recycle() }
            val createdSeg = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
            activeSegmentBitmap = createdSeg
            activeSegmentCanvas = Canvas(createdSeg)
        }
        flattenedCompositeActive = true
        return true
    }

    private fun getVisibleBasePhotosForComposite(): List<CollagePhotoItem> {
        val preview = livePreviewPhoto
        if (selectedLassoPhotoIds.isEmpty()) {
            if (preview == null) return photos
            return photos.map { if (it.id == preview.id) preview else it }
        }
        return photos.mapNotNull { photo ->
            if (photo.id in selectedLassoPhotoIds) return@mapNotNull null
            if (preview != null && photo.id == preview.id) preview else photo
        }
    }

    private fun drawCleanBackdropOnto(targetCanvas: Canvas, wF: Float, hF: Float) {
        rebuildPaperBackgroundIfNeeded()
        val cachedPaper = paperBitmap
        if (cachedPaper != null && !cachedPaper.isRecycled && !paperDirty) {
            if (cachedPaper.width.toFloat() == wF && cachedPaper.height.toFloat() == hF) {
                targetCanvas.drawBitmap(cachedPaper, 0f, 0f, checkpointRestorePaint)
            } else {
                paperDestRect.set(0f, 0f, wF, hF)
                targetCanvas.drawBitmap(cachedPaper, null, paperDestRect, checkpointRestorePaint)
            }
        } else {
            PaperRenderer.drawPaperBackground(
                canvas = targetCanvas,
                width = wF,
                height = hF,
                template = paperTemplate,
                grainEnabled = paperGrainEnabled,
                isSpreadGutter = isSpreadGutter,
                customTintArgb = pageBackgroundArgb
            )
        }
        val basePhotos = getVisibleBasePhotosForComposite()
        if (basePhotos.isNotEmpty()) {
            drawPhotosLayer(targetCanvas, wF, hF, basePhotos, includeCropGhost = true)
        }
    }

    private fun seedFlattenedCompositeBackdrop(wF: Float, hF: Float) {
        val flatCvs = flattenedCompositeCanvas ?: return
        val segCvs = activeSegmentCanvas ?: return
        drawCleanBackdropOnto(flatCvs, wF, hF)
        segCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        activeSegmentIsOpticalMultiply = false
        activeSegmentHasContent = false
        flattenedHasCommittedSegments = false
    }

    private fun flushActiveSegmentIntoFlattened(currentPaperBaseColor: Int) {
        if (!activeSegmentHasContent) return
        val flatCvs = flattenedCompositeCanvas ?: return
        val segBmp = activeSegmentBitmap ?: return
        val segCvs = activeSegmentCanvas ?: return
        if (segBmp.isRecycled) return
        val paint = if (activeSegmentIsOpticalMultiply) {
            StrokeRenderer.configureOpticalMultiplyCompositePaint(
                paint = dryInkWatercolorCompositePaint,
                alpha = 255,
                paperBaseColorArgb = currentPaperBaseColor
            )
        } else {
            null
        }
        flatCvs.drawBitmap(segBmp, 0f, 0f, paint)
        segCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        activeSegmentHasContent = false
        flattenedHasCommittedSegments = true
    }

    private fun renderStrokeIntoDryInkDoubleBuffer(
        stroke: CanvasStroke,
        wF: Float,
        hF: Float,
        currentPaperBaseColor: Int
    ) {
        val tool = BrushTool.entries.firstOrNull { it.name == stroke.tool } ?: BrushTool.FOUNTAIN_PEN
        if (tool == BrushTool.SPOTLIGHT || tool == BrushTool.CUT_LASSO) return
        val flatBmp = flattenedCompositeBitmap ?: return
        val flatCvs = flattenedCompositeCanvas ?: return
        val segBmp = activeSegmentBitmap ?: return
        val segCvs = activeSegmentCanvas ?: return
        if (flatBmp.isRecycled || segBmp.isRecycled) return

        if (tool == BrushTool.ERASER) {
            if (!flattenedHasCommittedSegments && activeSegmentHasContent) {
                StrokeRenderer.renderStroke(
                    canvas = segCvs,
                    stroke = stroke,
                    width = wF,
                    height = hF,
                    sourceInkBitmap = segBmp,
                    paperGrainEnabled = paperGrainEnabled,
                    paperBaseColorArgb = currentPaperBaseColor
                )
            } else {
                flushActiveSegmentIntoFlattened(currentPaperBaseColor)
                if (flattenedHasCommittedSegments) {
                    // Reuse activeSegmentBitmap as an exact hard/soft eraser restore mask:
                    // 1. Fill opaque (Da = 1), 2. CLEAR with eraser stroke (Da = 1 - e),
                    // 3. SRC_OUT clean backdrop -> (C_bg * e, e), 4. SRC_OVER onto flattenedCompositeCanvas.
                    segCvs.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
                    StrokeRenderer.renderStroke(
                        canvas = segCvs,
                        stroke = stroke,
                        width = wF,
                        height = hF,
                        sourceInkBitmap = segBmp,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                    val basePhotos = getVisibleBasePhotosForComposite()
                    val cachedPaper = paperBitmap
                    if (basePhotos.isEmpty() &&
                        cachedPaper != null &&
                        !cachedPaper.isRecycled &&
                        !paperDirty &&
                        cachedPaper.width == segBmp.width &&
                        cachedPaper.height == segBmp.height
                    ) {
                        segCvs.drawBitmap(cachedPaper, 0f, 0f, dryInkEraserRestoreSrcOutPaint)
                    } else {
                        val saveCount = segCvs.saveLayer(0f, 0f, wF, hF, dryInkEraserRestoreSrcOutPaint)
                        drawCleanBackdropOnto(segCvs, wF, hF)
                        segCvs.restoreToCount(saveCount)
                    }
                    flatCvs.drawBitmap(segBmp, 0f, 0f, null)
                    segCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                }
            }
            return
        }

        if (tool == BrushTool.SMUDGE) {
            when (
                StrokeRenderer.resolveSegmentedSmudgeTargetMode(
                    hasCommittedSegments = flattenedHasCommittedSegments,
                    activeSegmentHasContent = activeSegmentHasContent,
                    activeSegmentIsOpticalMultiply = activeSegmentIsOpticalMultiply
                )
            ) {
                StrokeRenderer.SmudgeTargetMode.ACTIVE_OPTICAL_MULTIPLY_SEGMENT -> {
                    StrokeRenderer.renderStroke(
                        canvas = segCvs,
                        stroke = stroke,
                        width = wF,
                        height = hF,
                        sourceInkBitmap = segBmp,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                    activeSegmentHasContent = true
                }
                StrokeRenderer.SmudgeTargetMode.FLUSH_AND_SMUDGE_FLATTENED_COMPOSITE -> {
                    flushActiveSegmentIntoFlattened(currentPaperBaseColor)
                    StrokeRenderer.renderStroke(
                        canvas = flatCvs,
                        stroke = stroke,
                        width = wF,
                        height = hF,
                        sourceInkBitmap = flatBmp,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                    flattenedHasCommittedSegments = true
                }
            }
            return
        }

        val isOpticalMultiply = StrokeRenderer.usesOpticalMultiplyComposite(tool)
        if (activeSegmentHasContent && activeSegmentIsOpticalMultiply != isOpticalMultiply) {
            flushActiveSegmentIntoFlattened(currentPaperBaseColor)
        }
        activeSegmentIsOpticalMultiply = isOpticalMultiply
        StrokeRenderer.renderStroke(
            canvas = segCvs,
            stroke = stroke,
            width = wF,
            height = hF,
            sourceInkBitmap = segBmp,
            paperGrainEnabled = paperGrainEnabled,
            paperBaseColorArgb = currentPaperBaseColor
        )
        activeSegmentHasContent = true
    }

    private fun strokesHaveOpticalMultiplyBefore(limitExclusive: Int, hiddenStrokeIds: Set<String>): Boolean {
        val end = limitExclusive.coerceAtMost(strokes.size)
        for (i in 0 until end) {
            val s = strokes[i]
            if (hiddenStrokeIds.isNotEmpty() && s.id in hiddenStrokeIds) continue
            if (StrokeRenderer.usesOpticalMultiplyComposite(s.tool)) return true
        }
        return false
    }

    private fun rebuildFlattenedCompositeFromScratch(
        bmpWidth: Int,
        bmpHeight: Int,
        desiredHiddenLassoIds: Set<String>,
        currentPaperBaseColor: Int,
        limitExclusive: Int = strokes.size
    ) {
        if (!ensureDoubleBufferBitmaps(bmpWidth, bmpHeight)) return
        val wF = bmpWidth.toFloat()
        val hF = bmpHeight.toFloat()
        seedFlattenedCompositeBackdrop(wF, hF)
        val end = limitExclusive.coerceAtMost(strokes.size)
        for (i in 0 until end) {
            val stroke = strokes[i]
            if (desiredHiddenLassoIds.isNotEmpty() && stroke.id in desiredHiddenLassoIds) continue
            renderStrokeIntoDryInkDoubleBuffer(
                stroke = stroke,
                wF = wF,
                hF = hF,
                currentPaperBaseColor = currentPaperBaseColor
            )
        }
        totalFlattenedCompositeRebuildsForTest++
    }

    private fun rebuildDryInkIfNeeded() {
        val bmp = dryInkBitmap ?: return
        if (bmp.isRecycled) return
        val c = dryInkCanvas ?: return

        val desiredHiddenLassoIds = if (isDraggingLasso && selectedLassoIds.isNotEmpty()) {
            selectedLassoIds
        } else {
            emptySet()
        }
        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        val useOpticalMultiplyDoubleBuffer = StrokeRenderer.shouldUseOpticalMultiplySegments(
            strokes = strokes,
            paperBaseColorArgb = currentPaperBaseColor,
            hiddenStrokeIds = desiredHiddenLassoIds
        )
        val needsDryInkBitmapSync = !useOpticalMultiplyDoubleBuffer && !dryInkBitmapSyncedWithStrokes

        if (!dryInkDirty && !needsDryInkBitmapSync) {
            if (flattenedCompositeDirty) {
                if (useOpticalMultiplyDoubleBuffer) {
                    rebuildFlattenedCompositeFromScratch(
                        bmpWidth = bmp.width,
                        bmpHeight = bmp.height,
                        desiredHiddenLassoIds = desiredHiddenLassoIds,
                        currentPaperBaseColor = currentPaperBaseColor
                    )
                } else if (flattenedCompositeActive) {
                    clearDryInkDoubleBuffer()
                }
                flattenedCompositeDirty = false
            }
            return
        }

        val currentPaperDarkMode = PaperRenderer.isDarkColor(currentPaperBaseColor)
        val renderStyleChanged = !hasRenderedDryInk ||
            renderedPaperGrainEnabled != paperGrainEnabled ||
            renderedPaperDarkMode != currentPaperDarkMode
        val canCaptureCheckpoints = desiredHiddenLassoIds.isEmpty()

        if (!renderStyleChanged &&
            !needsDryInkBitmapSync &&
            renderedStrokes === strokes &&
            renderedHiddenLassoIds == desiredHiddenLassoIds
        ) {
            if (flattenedCompositeDirty) {
                if (useOpticalMultiplyDoubleBuffer) {
                    rebuildFlattenedCompositeFromScratch(
                        bmpWidth = bmp.width,
                        bmpHeight = bmp.height,
                        desiredHiddenLassoIds = desiredHiddenLassoIds,
                        currentPaperBaseColor = currentPaperBaseColor
                    )
                } else if (flattenedCompositeActive) {
                    clearDryInkDoubleBuffer()
                }
                flattenedCompositeDirty = false
            }
            dryInkDirty = false
            return
        }

        val isOnlyLassoHiddenToggle = !renderStyleChanged &&
            renderedStrokes === strokes &&
            renderedHiddenLassoIds != desiredHiddenLassoIds

        val wF = bmp.width.toFloat()
        val hF = bmp.height.toFloat()
        val commonPrefix = if (!renderStyleChanged) {
            findCommonPrefixLength(renderedStrokes, renderedHiddenLassoIds, strokes, desiredHiddenLassoIds)
        } else {
            0
        }

        // No-op if effective rendered prefix already matches target state completely
        if (!renderStyleChanged &&
            !needsDryInkBitmapSync &&
            commonPrefix == renderedStrokes.size &&
            commonPrefix == strokes.size
        ) {
            if (flattenedCompositeDirty) {
                if (useOpticalMultiplyDoubleBuffer) {
                    rebuildFlattenedCompositeFromScratch(
                        bmpWidth = bmp.width,
                        bmpHeight = bmp.height,
                        desiredHiddenLassoIds = desiredHiddenLassoIds,
                        currentPaperBaseColor = currentPaperBaseColor
                    )
                } else if (flattenedCompositeActive) {
                    clearDryInkDoubleBuffer()
                }
                flattenedCompositeDirty = false
            }
            renderedStrokes = strokes
            renderedHiddenLassoIds = if (desiredHiddenLassoIds.isEmpty()) emptySet() else desiredHiddenLassoIds.toSet()
            dryInkDirty = false
            return
        }

        val isPureAppend = !renderStyleChanged &&
            !needsDryInkBitmapSync &&
            commonPrefix == renderedStrokes.size &&
            strokes.size > renderedStrokes.size &&
            canCaptureCheckpoints &&
            renderedHiddenLassoIds.isEmpty()

        val startIndex: Int
        if (isPureAppend) {
            // Incremental append: keep existing rendered pixels and render only the new tail strokes
            startIndex = commonPrefix
            if (useOpticalMultiplyDoubleBuffer) {
                if (flattenedCompositeActive && !flattenedCompositeDirty) {
                    // Reuse current double-buffer state directly
                } else if (!flattenedCompositeActive && dryInkBitmapSyncedWithStrokes && commonPrefix > 0 && !strokesHaveOpticalMultiplyBefore(commonPrefix, desiredHiddenLassoIds)) {
                    // Transitioning from non-optical to optical page: seed activeSegment from existing regular dryInkBitmap
                    if (ensureDoubleBufferBitmaps(bmp.width, bmp.height)) {
                        seedFlattenedCompositeBackdrop(wF, hF)
                        activeSegmentCanvas?.drawBitmap(bmp, 0f, 0f, checkpointRestorePaint)
                        activeSegmentIsOpticalMultiply = false
                        activeSegmentHasContent = true
                    }
                } else {
                    rebuildFlattenedCompositeFromScratch(
                        bmpWidth = bmp.width,
                        bmpHeight = bmp.height,
                        desiredHiddenLassoIds = desiredHiddenLassoIds,
                        currentPaperBaseColor = currentPaperBaseColor,
                        limitExclusive = startIndex
                    )
                }
            } else if (flattenedCompositeActive) {
                clearDryInkDoubleBuffer()
            }
        } else {
            if (renderStyleChanged) {
                clearDryInkCheckpoints()
            } else {
                invalidateCheckpointsAfter(commonPrefix)
            }
            val checkpoint = if (!renderStyleChanged) {
                findLatestCheckpointAtOrBefore(
                    strokeCount = commonPrefix,
                    targetBmp = bmp,
                    useOpticalMultiplyDoubleBuffer = useOpticalMultiplyDoubleBuffer,
                    desiredHiddenLassoIds = desiredHiddenLassoIds
                )
            } else {
                null
            }
            if (checkpoint != null) {
                if (useOpticalMultiplyDoubleBuffer) {
                    val dbSnap = if (!flattenedCompositeDirty) checkpoint.doubleBufferSnapshot else null
                    val cpBmp = checkpoint.bitmap
                    if (dbSnap != null && !dbSnap.flattenedBitmap.isRecycled && ensureDoubleBufferBitmaps(bmp.width, bmp.height)) {
                        flattenedCompositeCanvas?.drawBitmap(dbSnap.flattenedBitmap, 0f, 0f, checkpointRestorePaint)
                        activeSegmentCanvas?.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                        val snapSeg = dbSnap.activeSegmentBitmap
                        if (snapSeg != null && !snapSeg.isRecycled && dbSnap.activeSegmentHasContent) {
                            activeSegmentCanvas?.drawBitmap(snapSeg, 0f, 0f, checkpointRestorePaint)
                            activeSegmentHasContent = true
                        } else {
                            activeSegmentHasContent = false
                        }
                        activeSegmentIsOpticalMultiply = dbSnap.activeSegmentIsOpticalMultiply
                        flattenedHasCommittedSegments = dbSnap.flattenedHasCommittedSegments
                        startIndex = checkpoint.strokeCount
                    } else if (!flattenedCompositeDirty && cpBmp != null && !cpBmp.isRecycled && checkpoint.strokeCount > 0 && !strokesHaveOpticalMultiplyBefore(checkpoint.strokeCount, desiredHiddenLassoIds)) {
                        if (ensureDoubleBufferBitmaps(bmp.width, bmp.height)) {
                            seedFlattenedCompositeBackdrop(wF, hF)
                            activeSegmentCanvas?.drawBitmap(cpBmp, 0f, 0f, checkpointRestorePaint)
                            activeSegmentIsOpticalMultiply = false
                            activeSegmentHasContent = true
                        }
                        startIndex = checkpoint.strokeCount
                    } else {
                        startIndex = 0
                        if (ensureDoubleBufferBitmaps(bmp.width, bmp.height)) {
                            seedFlattenedCompositeBackdrop(wF, hF)
                            totalFlattenedCompositeRebuildsForTest++
                        }
                    }
                } else {
                    val cpBmp = checkpoint.bitmap
                    if (cpBmp != null && !cpBmp.isRecycled) {
                        c.drawBitmap(cpBmp, 0f, 0f, checkpointRestorePaint)
                        startIndex = checkpoint.strokeCount
                    } else {
                        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                        startIndex = 0
                    }
                    if (flattenedCompositeActive) {
                        clearDryInkDoubleBuffer()
                    }
                }
            } else {
                startIndex = 0
                if (useOpticalMultiplyDoubleBuffer) {
                    if (ensureDoubleBufferBitmaps(bmp.width, bmp.height)) {
                        seedFlattenedCompositeBackdrop(wF, hF)
                        totalFlattenedCompositeRebuildsForTest++
                    }
                } else {
                    c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    if (flattenedCompositeActive) {
                        clearDryInkDoubleBuffer()
                    }
                }
            }
        }

        for (i in startIndex until strokes.size) {
            val stroke = strokes[i]
            if (desiredHiddenLassoIds.isNotEmpty() && stroke.id in desiredHiddenLassoIds) {
                continue
            }
            if (useOpticalMultiplyDoubleBuffer) {
                renderStrokeIntoDryInkDoubleBuffer(
                    stroke = stroke,
                    wF = wF,
                    hF = hF,
                    currentPaperBaseColor = currentPaperBaseColor
                )
                totalDoubleBufferStrokesRenderedForTest++
            } else {
                StrokeRenderer.renderStroke(
                    canvas = c,
                    stroke = stroke,
                    width = wF,
                    height = hF,
                    sourceInkBitmap = bmp,
                    paperGrainEnabled = paperGrainEnabled,
                    paperBaseColorArgb = currentPaperBaseColor
                )
                totalDryInkBitmapStrokesRenderedForTest++
            }
            totalDryInkStrokesRenderedForTest++
            if (canCaptureCheckpoints) {
                captureCheckpointIfNeeded(i + 1, bmp)
            }
        }

        dryInkBitmapSyncedWithStrokes = !useOpticalMultiplyDoubleBuffer
        if (!isOnlyLassoHiddenToggle) {
            dryInkContentVersion++
        }
        renderedStrokes = strokes
        renderedHiddenLassoIds = if (desiredHiddenLassoIds.isEmpty()) emptySet() else desiredHiddenLassoIds.toSet()
        renderedPaperGrainEnabled = paperGrainEnabled
        renderedPaperDarkMode = currentPaperDarkMode
        hasRenderedDryInk = true
        flattenedCompositeDirty = false
        dryInkDirty = false
    }

    private fun blendPixelOverOpaque(
        dstColor: Int,
        srcPixel: Int,
        useWatercolorMultiply: Boolean,
        wcBlendMode: StrokeRenderer.WatercolorBlendMode
    ): Int {
        val alphaInt = Color.alpha(srcPixel)
        if (alphaInt <= 2) return dstColor
        val a = alphaInt / 255f
        val inv = 1f - a
        val sr = Color.red(srcPixel) / 255f
        val sg = Color.green(srcPixel) / 255f
        val sb = Color.blue(srcPixel) / 255f
        val dr = Color.red(dstColor) / 255f
        val dg = Color.green(dstColor) / 255f
        val db = Color.blue(dstColor) / 255f
        val outR: Float
        val outG: Float
        val outB: Float
        if (useWatercolorMultiply && wcBlendMode == StrokeRenderer.WatercolorBlendMode.OPTICAL_MULTIPLY) {
            outR = dr * (inv + sr * a)
            outG = dg * (inv + sg * a)
            outB = db * (inv + sb * a)
        } else if (useWatercolorMultiply && wcBlendMode == StrokeRenderer.WatercolorBlendMode.API24_DARKEN_FALLBACK) {
            outR = minOf(sr * a + dr * inv, dr)
            outG = minOf(sg * a + dg * inv, dg)
            outB = minOf(sb * a + db * inv, db)
        } else {
            outR = sr * a + dr * inv
            outG = sg * a + dg * inv
            outB = sb * a + db * inv
        }
        return Color.rgb(
            (outR * 255f).toInt().coerceIn(0, 255),
            (outG * 255f).toInt().coerceIn(0, 255),
            (outB * 255f).toInt().coerceIn(0, 255)
        )
    }

    internal data class EyedropperPreviewMapping(
        val useLoupeMapping: Boolean,
        val sampleCanvasX: Float,
        val sampleCanvasY: Float,
        val effectiveViewScale: Float,
        val previewScale: Float
    )

    internal fun resolveEyedropperPreviewMapping(screenX: Float, screenY: Float): EyedropperPreviewMapping {
        val useLoupeMapping = loupeState.active && isScreenPointInsideLoupe(screenX, screenY)
        val (sampleCanvasX, sampleCanvasY) = screenToCanvasCoords(screenX, screenY, useLoupeMapping)
        val safeScale = viewScale.coerceAtLeast(0.01f)
        val effectiveViewScale = if (useLoupeMapping) {
            safeScale * loupeState.magnification
        } else {
            safeScale
        }
        val previewScale = EYEDROPPER_PREVIEW_MAGNIFICATION * effectiveViewScale
        return EyedropperPreviewMapping(
            useLoupeMapping = useLoupeMapping,
            sampleCanvasX = sampleCanvasX,
            sampleCanvasY = sampleCanvasY,
            effectiveViewScale = effectiveViewScale,
            previewScale = previewScale
        )
    }

    internal fun sampleCompositedColorAt(screenX: Float, screenY: Float): Int {
        rebuildDryInkIfNeeded()
        val basePaper = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        if (width <= 0 || height <= 0) return basePaper

        val mapping = resolveEyedropperPreviewMapping(screenX, screenY)
        val canvasX = mapping.sampleCanvasX
        val canvasY = mapping.sampleCanvasY
        val underInkColor = if (photos.isNotEmpty()) {
            samplePaperAndPhotosColorAt(canvasX, canvasY, basePaper)
        } else {
            basePaper
        }

        val nx = canvasX / width.toFloat()
        val ny = canvasY / height.toFloat()
        val wcBlendMode = StrokeRenderer.resolveWatercolorBlendMode(basePaper)
        val compositedBeforeNotes = if (flattenedCompositeActive) {
            var color = if (flattenedHasCommittedSegments) {
                val flatBmp = flattenedCompositeBitmap
                if (flatBmp != null && !flatBmp.isRecycled) {
                    val px = (nx * flatBmp.width).toInt().coerceIn(0, flatBmp.width - 1)
                    val py = (ny * flatBmp.height).toInt().coerceIn(0, flatBmp.height - 1)
                    flatBmp.getPixel(px, py)
                } else {
                    underInkColor
                }
            } else {
                underInkColor
            }
            if (activeSegmentHasContent) {
                val segBmp = activeSegmentBitmap
                if (segBmp != null && !segBmp.isRecycled) {
                    val px = (nx * segBmp.width).toInt().coerceIn(0, segBmp.width - 1)
                    val py = (ny * segBmp.height).toInt().coerceIn(0, segBmp.height - 1)
                    color = blendPixelOverOpaque(
                        dstColor = color,
                        srcPixel = segBmp.getPixel(px, py),
                        useWatercolorMultiply = activeSegmentIsOpticalMultiply,
                        wcBlendMode = wcBlendMode
                    )
                }
            }
            color
        } else {
            val bmp = dryInkBitmap
            if (bmp != null && !bmp.isRecycled) {
                val px = (nx * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                val py = (ny * bmp.height).toInt().coerceIn(0, bmp.height - 1)
                blendPixelOverOpaque(
                    dstColor = underInkColor,
                    srcPixel = bmp.getPixel(px, py),
                    useWatercolorMultiply = false,
                    wcBlendMode = wcBlendMode
                )
            } else {
                underInkColor
            }
        }

        val compositedBeforeSpotlight = if (notes.isNotEmpty() && notes.any { it.id != editingNoteId }) {
            sampleNotesOverColorAt(canvasX, canvasY, compositedBeforeNotes, mapping.effectiveViewScale)
        } else {
            compositedBeforeNotes
        }

        if (!hasSpotlightStrokes) return compositedBeforeSpotlight
        return applySpotlightOverlayToSampleColor(canvasX, canvasY, compositedBeforeSpotlight)
    }

    private fun isScreenPointInsideLoupe(screenX: Float, screenY: Float): Boolean {
        if (!loupeState.active || width <= 0 || height <= 0) return false
        val wF = width.toFloat()
        val hF = height.toFloat()
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val loupeRadius = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
        val loupeCx = loupeState.centerXNorm * wF
        val loupeCy = loupeState.centerYNorm * hF
        return hypot(screenX - loupeCx, screenY - loupeCy) <= loupeRadius
    }

    private fun sampleNotesOverColorAt(
        canvasX: Float,
        canvasY: Float,
        baseColor: Int,
        effectiveScale: Float
    ): Int {
        val sampleBmp = eyedropperSampleBitmap?.takeIf { !it.isRecycled }
            ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also {
                eyedropperSampleBitmap = it
                eyedropperSampleCanvas = Canvas(it)
            }
        val sampleCanvas = eyedropperSampleCanvas ?: Canvas(sampleBmp).also {
            eyedropperSampleCanvas = it
        }
        sampleCanvas.drawColor(baseColor)
        sampleCanvas.save()
        sampleCanvas.translate(-canvasX + 0.5f, -canvasY + 0.5f)
        drawLoupeTextNotesLayer(
            canvas = sampleCanvas,
            wF = width.toFloat(),
            hF = height.toFloat(),
            loupeViewportBounds = CanvasZoomMath.CanvasBounds(
                left = canvasX - 1f,
                top = canvasY - 1f,
                right = canvasX + 1f,
                bottom = canvasY + 1f
            ),
            effectiveScale = effectiveScale,
            recordRenderCount = false
        )
        sampleCanvas.restore()
        return sampleBmp.getPixel(0, 0)
    }

    private fun samplePaperAndPhotosColorAt(canvasX: Float, canvasY: Float, basePaper: Int): Int {
        val sampleBmp = eyedropperSampleBitmap?.takeIf { !it.isRecycled }
            ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also {
                eyedropperSampleBitmap = it
                eyedropperSampleCanvas = Canvas(it)
            }
        val sampleCanvas = eyedropperSampleCanvas ?: Canvas(sampleBmp).also {
            eyedropperSampleCanvas = it
        }
        sampleCanvas.drawColor(basePaper)
        sampleCanvas.save()
        sampleCanvas.translate(-canvasX + 0.5f, -canvasY + 0.5f)
        if (photos.isNotEmpty()) {
            CollagePhotoRenderer.drawCollagePhotos(
                canvas = sampleCanvas,
                photos = photos,
                width = width.toFloat(),
                height = height.toFloat(),
                drawShadow = false,
                recycleAfterDraw = false,
                scratch = photoRenderScratch
            ) { item ->
                val entry = photoBitmapCache[item.filePath]
                if (entry != null && !entry.bitmap.isRecycled) entry.bitmap else null
            }
        }
        sampleCanvas.restore()
        return sampleBmp.getPixel(0, 0)
    }

    private fun applySpotlightOverlayToSampleColor(canvasX: Float, canvasY: Float, baseColor: Int): Int {
        if (width <= 0 || height <= 0) return baseColor
        val maskBmp = rebuildSpotlightMaskIfNeeded(emptySet()) ?: return baseColor
        if (maskBmp.isRecycled) return baseColor
        val nx = canvasX / width.toFloat()
        val ny = canvasY / height.toFloat()
        val px = (nx * maskBmp.width).toInt().coerceIn(0, maskBmp.width - 1)
        val py = (ny * maskBmp.height).toInt().coerceIn(0, maskBmp.height - 1)
        val maskAlpha = Color.alpha(maskBmp.getPixel(px, py))
        if (maskAlpha <= 0) return baseColor
        val effectiveAlpha = (maskAlpha / 255f) * (StrokeRenderer.SPOTLIGHT_DIM_ALPHA / 255f)
        val inv = 1f - effectiveAlpha
        val r = (Color.red(baseColor) * inv).roundToInt().coerceIn(0, 255)
        val g = (Color.green(baseColor) * inv).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(baseColor) * inv).roundToInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun rebuildPaperBackgroundIfNeeded() {
        if (!paperDirty) return
        val bmp = paperBitmap ?: return
        if (bmp.isRecycled) return
        val c = paperCanvas ?: return
        PaperRenderer.drawPaperBackground(
            canvas = c,
            width = bmp.width.toFloat(),
            height = bmp.height.toFloat(),
            template = paperTemplate,
            grainEnabled = paperGrainEnabled,
            isSpreadGutter = isSpreadGutter,
            customTintArgb = pageBackgroundArgb
        )
        totalPaperBackgroundRebuildsForTest++
        paperDirty = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        rebuildPaperBackgroundIfNeeded()
        rebuildDryInkIfNeeded()

        val wF = width.toFloat()
        val hF = height.toFloat()
        val isPinchingOut = viewScale < 0.995f
        val isLive3DHandoffActive = isLivePinchExiting && onPinchExitStart != null
        val pinchProgress = if (isPinchingOut) {
            ((1f - viewScale) / 0.38f).coerceIn(0f, 1f)
        } else 0f

        val deferTopLevelOverlays = shouldDeferSpotlightAndAssistantOverlaysToTopLayer()

        if (isLive3DHandoffActive) {
            // The live 3D Paper3DTextureView underneath renders the real shrinking 3D page card & studio desk;
            // cross-fade the 2D sheet quickly across [0.97f..1.0f] so there is zero dark backdrop or double-card ghosting.
            val sheetAlpha = ((viewScale - 0.97f) / 0.03f).coerceIn(0f, 1f)
            if (sheetAlpha <= 0.01f) {
                return
            }
            val layerId = canvas.saveLayerAlpha(0f, 0f, wF, hF, (sheetAlpha * 255f).roundToInt().coerceIn(0, 255))
            canvas.save()
            canvas.translate(offsetX, offsetY)
            canvas.scale(viewScale, viewScale)
            drawCanvasContent(
                canvas,
                wF,
                hF,
                includeSpotlightOverlay = !deferTopLevelOverlays,
                includeAssistantHuds = !deferTopLevelOverlays
            )
            canvas.restore()
            canvas.restoreToCount(layerId)
            return
        }

        if (isPinchingOut) {
            // Subtle dark studio backdrop behind the shrinking paper sheet
            val backdropAlpha = (pinchProgress * 210f).toInt().coerceIn(0, 210)
            pinchBackdropPaint.color = Color.argb(backdropAlpha, 26, 27, 31)
            canvas.drawRect(0f, 0f, wF, hF, pinchBackdropPaint)
        }

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(viewScale, viewScale)

        if (isPinchingOut) {
            val density = resources.displayMetrics.density
            val cornerRadius = 18f * density * pinchProgress
            // Soft layered elevation shadow under the lifted paper sheet
            for (i in 3 downTo 1) {
                val spread = i * 6f * density * pinchProgress
                val yShift = i * 4f * density * pinchProgress
                val alpha = ((4 - i) * 18 * pinchProgress).toInt().coerceIn(0, 64)
                pinchShadowPaint.color = Color.argb(alpha, 0, 0, 0)
                shadowRect.set(-spread, -spread + yShift, wF + spread, hF + spread + yShift)
                canvas.drawRoundRect(shadowRect, cornerRadius + spread * 0.5f, cornerRadius + spread * 0.5f, pinchShadowPaint)
            }
            sheetRect.set(0f, 0f, wF, hF)
            sheetClipPath.reset()
            sheetClipPath.addRoundRect(sheetRect, cornerRadius, cornerRadius, Path.Direction.CW)
            canvas.clipPath(sheetClipPath)
        }

        drawCanvasContent(
            canvas,
            wF,
            hF,
            includeSpotlightOverlay = !deferTopLevelOverlays,
            includeAssistantHuds = !deferTopLevelOverlays
        )

        // Layer 5: Stylus Hover preview ring (deferred to TopLevelSpotlightOverlay when active so it stays above dimming)
        if (!deferTopLevelOverlays) {
            drawStylusHoverCursor(canvas, wF)
        }

        canvas.restore()

        // Layer 5.2: Physical Translucent Ruler Overlay (screen-space, never written to dryInk/export)
        if (isRulerEffective() && !isPinchingOut) {
            drawPhysicalRuler(canvas)
        }

        // Layer 5.5: Circular Zoom Loupe precision window (screen-space, reuses wet/dry ink pipeline)
        if (loupeState.active && !isPinchingOut) {
            drawCircularZoomLoupe(canvas, wF, hF)
        }

        // Layer 6: Paper's Iconic Floating Circular Eyedropper Loupe Ring (screen-space, density-scaled)
        eyedropperPoint?.let { ep ->
            drawEyedropperLoupe(canvas, ep, wF, hF)
        }
    }

    private fun drawEyedropperLoupe(canvas: Canvas, ep: PointF, wF: Float, hF: Float) {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val metrics = computeEyedropperLoupeMetrics(density)
        val placement = computeEyedropperLoupePlacement(
            touchX = ep.x,
            touchY = ep.y,
            viewWidth = wF,
            viewHeight = hF,
            metrics = metrics,
            topSafeInsetPx = eyedropperTopSafeInsetPx,
            bottomSafeInsetPx = eyedropperBottomSafeInsetPx
        )
        val cx = placement.centerX
        val cy = placement.centerY
        val ringR = metrics.ringRadiusPx
        val halfRingStroke = metrics.ringStrokeWidthPx * 0.5f
        val innerPreviewR = (ringR - halfRingStroke).coerceAtLeast(4f * density)
        val outerRimR = ringR + metrics.rimHalfGapPx

        // 1. Soft drop shadow beneath the floating loupe
        canvas.drawCircle(cx, cy + 2.5f * density, outerRimR + metrics.rimStrokeWidthPx, eyedropperShadowPaint)

        // 2. Magnified composited pixel preview inside the ring + center sampling crosshair
        val previewSave = canvas.save()
        eyedropperLoupeClipPath.reset()
        eyedropperLoupeClipPath.addCircle(cx, cy, innerPreviewR, Path.Direction.CW)
        canvas.clipPath(eyedropperLoupeClipPath)

        eyedropperBackdropPaint.color = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        canvas.drawCircle(cx, cy, innerPreviewR, eyedropperBackdropPaint)

        val mapping = resolveEyedropperPreviewMapping(ep.x, ep.y)
        val sampleCanvasX = mapping.sampleCanvasX
        val sampleCanvasY = mapping.sampleCanvasY
        val previewScale = mapping.previewScale
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(previewScale, previewScale)
        canvas.translate(-sampleCanvasX, -sampleCanvasY)

        val cachedPaper = paperBitmap
        if (cachedPaper != null && !cachedPaper.isRecycled && !paperDirty) {
            eyedropperLoupeDstRect.set(0f, 0f, wF, hF)
            canvas.drawBitmap(cachedPaper, null, eyedropperLoupeDstRect, eyedropperBitmapPaint)
        } else {
            PaperRenderer.drawPaperBackground(canvas, wF, hF, paperTemplate, paperGrainEnabled, isSpreadGutter, pageBackgroundArgb)
        }
        if (photos.isNotEmpty()) {
            drawPhotosLayer(canvas, wF, hF)
        }
        drawDryInkLayers(
            canvas = canvas,
            wF = wF,
            hF = hF,
            baseBitmapPaint = eyedropperBitmapPaint,
            applyLiveEraser = false
        )
        if (notes.isNotEmpty() && notes.any { it.id != editingNoteId }) {
            val previewViewportBounds = CanvasZoomMath.computeLoupeCanvasBounds(
                focusCanvasX = sampleCanvasX,
                focusCanvasY = sampleCanvasY,
                loupeRadiusPx = innerPreviewR,
                effectiveScale = previewScale,
                extraMarginPx = 2f
            )
            drawLoupeTextNotesLayer(
                canvas = canvas,
                wF = wF,
                hF = hF,
                loupeViewportBounds = previewViewportBounds,
                effectiveScale = mapping.effectiveViewScale,
                recordRenderCount = false
            )
        }
        if (hasSpotlightStrokes) {
            drawSpotlightOverlayLayer(canvas, wF, hF)
        }
        canvas.restore()

        // High-contrast center sampling crosshair inside the magnified preview
        val reticleInnerGap = 3.2f * density
        val reticleArmLen = 8.2f * density
        val reticleBoxHalf = 2.4f * density
        eyedropperReticleOuterPaint.strokeWidth = 2.4f * density
        eyedropperReticleInnerPaint.strokeWidth = 1.1f * density
        drawEyedropperCrosshair(canvas, cx, cy, reticleInnerGap, reticleArmLen, reticleBoxHalf, eyedropperReticleOuterPaint)
        drawEyedropperCrosshair(canvas, cx, cy, reticleInnerGap, reticleArmLen, reticleBoxHalf, eyedropperReticleInnerPaint)
        canvas.restoreToCount(previewSave)

        // 3. Split-color comparison outer ring: top half = newly sampled color, bottom half = current active color
        eyedropperLoupeArcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        loupeOuterPaint.color = eyedropperSampledColor
        loupeOuterPaint.strokeWidth = metrics.ringStrokeWidthPx
        canvas.drawArc(eyedropperLoupeArcRect, 180f, 180f, false, loupeOuterPaint)

        eyedropperOldColorPaint.color = activeColorArgb.toInt()
        eyedropperOldColorPaint.strokeWidth = metrics.ringStrokeWidthPx
        canvas.drawArc(eyedropperLoupeArcRect, 0f, 180f, false, eyedropperOldColorPaint)

        // Subtle horizontal seam dividers at 9 o'clock and 3 o'clock separating new vs. old color halves
        eyedropperSplitDividerPaint.strokeWidth = 1.25f * density
        canvas.drawLine(cx - ringR - halfRingStroke, cy, cx - ringR + halfRingStroke, cy, eyedropperSplitDividerPaint)
        canvas.drawLine(cx + ringR - halfRingStroke, cy, cx + ringR + halfRingStroke, cy, eyedropperSplitDividerPaint)

        // 4. Crisp white inner & outer rims + subtle dark outer hairline
        loupeRimPaint.strokeWidth = metrics.rimStrokeWidthPx
        canvas.drawCircle(cx, cy, ringR - metrics.rimHalfGapPx, loupeRimPaint)
        canvas.drawCircle(cx, cy, outerRimR, loupeRimPaint)
        eyedropperOuterHairlinePaint.strokeWidth = 1f * density
        canvas.drawCircle(cx, cy, outerRimR + metrics.rimStrokeWidthPx * 0.5f, eyedropperOuterHairlinePaint)

        // 5. Tiny sample crosshair dot right under finger
        canvas.drawCircle(ep.x, ep.y, metrics.crosshairOuterRadiusPx, loupeRimPaint)
        eyedropperCenterDotPaint.color = eyedropperSampledColor
        canvas.drawCircle(ep.x, ep.y, metrics.crosshairInnerRadiusPx, eyedropperCenterDotPaint)
    }

    private fun drawEyedropperCrosshair(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        innerGap: Float,
        armLen: Float,
        boxHalf: Float,
        paint: Paint
    ) {
        canvas.drawLine(cx - armLen, cy, cx - innerGap, cy, paint)
        canvas.drawLine(cx + innerGap, cy, cx + armLen, cy, paint)
        canvas.drawLine(cx, cy - armLen, cx, cy - innerGap, paint)
        canvas.drawLine(cx, cy + innerGap, cx, cy + armLen, paint)
        canvas.drawRect(cx - boxHalf, cy - boxHalf, cx + boxHalf, cy + boxHalf, paint)
    }

    private fun drawPaperBackgroundLayer(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        forceVector: Boolean = false
    ) {
        val cachedPaper = paperBitmap
        if (!forceVector && cachedPaper != null && !cachedPaper.isRecycled && !paperDirty) {
            paperDestRect.set(0f, 0f, wF, hF)
            canvas.drawBitmap(cachedPaper, null, paperDestRect, null)
        } else {
            if (forceVector) {
                totalLoupeVectorPaperDrawsForTest++
            }
            PaperRenderer.drawPaperBackground(canvas, wF, hF, paperTemplate, paperGrainEnabled, isSpreadGutter, pageBackgroundArgb)
        }
    }

    private fun drawDryInkLayers(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        baseBitmapPaint: Paint? = null,
        applyLiveEraser: Boolean = false,
        applyLiveSmudgeWorkspace: Boolean = false
    ) {
        bitmapDestRect.set(0f, 0f, wF, hF)
        if (flattenedCompositeActive) {
            val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
            val useWetForFlat = applyLiveSmudgeWorkspace &&
                liveSmudgeTargetLayer == LiveSmudgeTargetLayer.FLATTENED_COMPOSITE
            val flatBmp = if (useWetForFlat) wetInkBitmap else flattenedCompositeBitmap
            if ((flattenedHasCommittedSegments || useWetForFlat) && flatBmp != null && !flatBmp.isRecycled) {
                if (applyLiveEraser) {
                    // Clean paper + visible photos are already drawn on `canvas` underneath:
                    // DST_OUT punching flattenedCompositeBitmap inside saveLayer restores the
                    // crisp underlying paper & photo backdrop instead of black or transparent holes.
                    val saveCount = canvas.saveLayer(bitmapDestRect, baseBitmapPaint)
                    canvas.drawBitmap(flatBmp, null, bitmapDestRect, null)
                    wetInkBitmap?.let { wetBmp ->
                        if (!wetBmp.isRecycled) {
                            canvas.drawBitmap(wetBmp, null, bitmapDestRect, eraserDstOutPaint)
                        }
                    }
                    if (!smartShapeApplied) {
                        liveStrokeSession.drawLiveTailPreview(canvas, activePoints, wF, hF, dryInkBitmap)
                    }
                    canvas.restoreToCount(saveCount)
                } else {
                    canvas.drawBitmap(flatBmp, null, bitmapDestRect, baseBitmapPaint)
                }
            }
            val useWetForSeg = applyLiveSmudgeWorkspace &&
                liveSmudgeTargetLayer == LiveSmudgeTargetLayer.ACTIVE_OPTICAL_MULTIPLY_SEGMENT
            val segBmp = if (useWetForSeg) wetInkBitmap else activeSegmentBitmap
            if ((activeSegmentHasContent || useWetForSeg) && segBmp != null && !segBmp.isRecycled) {
                val compositePaint = if (activeSegmentIsOpticalMultiply) {
                    StrokeRenderer.configureOpticalMultiplyCompositePaint(
                        paint = dryInkWatercolorCompositePaint,
                        alpha = 255,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                } else {
                    baseBitmapPaint
                }
                if (applyLiveEraser) {
                    val saveCount = canvas.saveLayer(bitmapDestRect, compositePaint)
                    canvas.drawBitmap(segBmp, null, bitmapDestRect, null)
                    wetInkBitmap?.let { wetBmp ->
                        if (!wetBmp.isRecycled) {
                            canvas.drawBitmap(wetBmp, null, bitmapDestRect, eraserDstOutPaint)
                        }
                    }
                    if (!smartShapeApplied) {
                        liveStrokeSession.drawLiveTailPreview(canvas, activePoints, wF, hF, dryInkBitmap)
                    }
                    canvas.restoreToCount(saveCount)
                } else {
                    canvas.drawBitmap(segBmp, null, bitmapDestRect, compositePaint)
                }
            }
            return
        }
        val effectiveDryBmp = if (applyLiveSmudgeWorkspace && liveSmudgeTargetLayer == LiveSmudgeTargetLayer.DRY_INK) {
            wetInkBitmap
        } else {
            dryInkBitmap
        }
        effectiveDryBmp?.let { bmp ->
            if (!bmp.isRecycled) {
                if (applyLiveEraser) {
                    val saveCount = canvas.saveLayer(bitmapDestRect, baseBitmapPaint)
                    canvas.drawBitmap(bmp, null, bitmapDestRect, null)
                    wetInkBitmap?.let { wetBmp ->
                        if (!wetBmp.isRecycled) {
                            canvas.drawBitmap(wetBmp, null, bitmapDestRect, eraserDstOutPaint)
                        }
                    }
                    if (!smartShapeApplied) {
                        liveStrokeSession.drawLiveTailPreview(canvas, activePoints, wF, hF, dryInkBitmap)
                    }
                    canvas.restoreToCount(saveCount)
                } else {
                    canvas.drawBitmap(bmp, null, bitmapDestRect, baseBitmapPaint)
                }
            }
        }
    }

    private fun drawPhotosLayer(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        photosToDraw: List<CollagePhotoItem> = photos,
        drawShadow: Boolean = true,
        includeCropGhost: Boolean = false
    ) {
        if (photosToDraw.isNotEmpty()) {
            CollagePhotoRenderer.drawCollagePhotos(
                canvas = canvas,
                photos = photosToDraw,
                width = wF,
                height = hF,
                drawShadow = drawShadow,
                recycleAfterDraw = false,
                scratch = photoRenderScratch,
                cropGhostPhotoId = if (includeCropGhost) cropGhostPhotoId else null
            ) { item ->
                val entry = photoBitmapCache[item.filePath]
                if (entry != null && !entry.bitmap.isRecycled) entry.bitmap else null
            }
        }
    }

    private fun buildLassoCutoutPath(wF: Float, hF: Float): Boolean {
        lassoSelectionClipPath.reset()
        if (selectedLassoPolygon.size >= 3) {
            var started = false
            var count = 0
            for (pt in selectedLassoPolygon) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                val px = pt.x * wF
                val py = pt.y * hF
                if (!started) {
                    lassoSelectionClipPath.moveTo(px, py)
                    started = true
                } else {
                    lassoSelectionClipPath.lineTo(px, py)
                }
                count++
            }
            if (count >= 3) {
                lassoSelectionClipPath.close()
                return true
            }
            lassoSelectionClipPath.reset()
        }
        val bounds = computeSelectedLassoBounds() ?: return false
        val pad = 18f
        lassoFallbackBoundsRect.set(
            bounds.left * wF - pad,
            bounds.top * hF - pad,
            bounds.right * wF + pad,
            bounds.bottom * hF + pad
        )
        if (lassoFallbackBoundsRect.width() <= 1f || lassoFallbackBoundsRect.height() <= 1f) return false
        lassoSelectionClipPath.addRoundRect(lassoFallbackBoundsRect, 16f, 16f, Path.Direction.CW)
        return true
    }

    private fun recycleLassoLiftedSegmentSnapshots() {
        for (seg in lassoLiftedSegmentSnapshots) {
            if (!seg.bitmap.isRecycled) {
                seg.bitmap.recycle()
            }
        }
        lassoLiftedSegmentSnapshots.clear()
    }

    private fun clearLassoLiftedDirectDrawCache() {
        lassoLiftedDirectStrokes = emptyList()
        lassoLiftedDirectSegments = emptyList()
        lassoLiftedDirectBoundsRect.setEmpty()
        lassoLiftedDirectStrokesVersion = -1
        lassoLiftedDirectSelectedIds = emptySet()
    }

    private fun invalidateLassoLiftedSnapshot(recycleBitmap: Boolean = false) {
        lassoLiftedSnapshotKey = null
        lassoLiftedSnapshotHasInk = false
        lassoLiftedSnapshotHasSmudge = false
        lassoLiftedSnapshotIsOpticalMultiply = false
        lassoLiftedSnapshotUsesDirectSegmentedDraw = false
        lassoLiftedSnapshotBakeScale = 1f
        lassoLiftedSnapshotDestRect.setEmpty()
        clearLassoLiftedDirectDrawCache()
        recycleLassoLiftedSegmentSnapshots()
        if (recycleBitmap) {
            lassoLiftedSnapshotBitmap?.let { if (!it.isRecycled) it.recycle() }
            lassoLiftedSnapshotBitmap = null
            lassoLiftedSnapshotCanvas = null
        }
    }

    private fun computeStrokesTightBoundsRect(
        liftedStrokes: List<CanvasStroke>,
        startIndex: Int,
        endIndex: Int,
        includeLassoPolygon: Boolean,
        wF: Float,
        hF: Float,
        outRect: RectF
    ): Boolean {
        var minPxX = Float.MAX_VALUE
        var minPxY = Float.MAX_VALUE
        var maxPxX = -Float.MAX_VALUE
        var maxPxY = -Float.MAX_VALUE
        if (includeLassoPolygon && selectedLassoPolygon.size >= 3) {
            for (pt in selectedLassoPolygon) {
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    val px = pt.x * wF
                    val py = pt.y * hF
                    if (px < minPxX) minPxX = px
                    if (py < minPxY) minPxY = py
                    if (px > maxPxX) maxPxX = px
                    if (py > maxPxY) maxPxY = py
                }
            }
        }
        val strokeScale = (wF / 1000f).coerceAtLeast(0.001f)
        var maxStrokeRadiusPx = 0f
        for (k in startIndex until endIndex) {
            val stroke = liftedStrokes[k]
            val approxRadius = stroke.baseSize * strokeScale * 1.5f
            if (approxRadius > maxStrokeRadiusPx) {
                maxStrokeRadiusPx = approxRadius
            }
            for (pt in stroke.points) {
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    val px = pt.x * wF
                    val py = pt.y * hF
                    if (px < minPxX) minPxX = px
                    if (py < minPxY) minPxY = py
                    if (px > maxPxX) maxPxX = px
                    if (py > maxPxY) maxPxY = py
                }
            }
        }
        if (minPxX > maxPxX || minPxY > maxPxY) {
            outRect.setEmpty()
            return false
        }
        val padPx = maxOf(24f, maxStrokeRadiusPx + 8f)
        val rawLeft = if (minPxX >= 0f) maxOf(0f, minPxX - padPx) else (minPxX - padPx)
        val rawTop = if (minPxY >= 0f) maxOf(0f, minPxY - padPx) else (minPxY - padPx)
        val rawRight = if (maxPxX <= wF) minOf(wF, maxPxX + padPx) else (maxPxX + padPx)
        val rawBottom = if (maxPxY <= hF) minOf(hF, maxPxY + padPx) else (maxPxY + padPx)
        outRect.set(rawLeft, rawTop, rawRight, rawBottom)
        return true
    }

    private fun partitionLiftedStrokeSegments(liftedStrokes: List<CanvasStroke>): List<LiftedStrokeSegment> {
        if (liftedStrokes.isEmpty()) return emptyList()
        val segments = ArrayList<LiftedStrokeSegment>(4)
        var start = 0
        while (start < liftedStrokes.size) {
            val isEraser = liftedStrokes[start].tool == BrushTool.ERASER.name
            val isOpticalMultiply = !isEraser && StrokeRenderer.usesOpticalMultiplyComposite(liftedStrokes[start].tool)
            var end = start + 1
            while (end < liftedStrokes.size) {
                val nextTool = liftedStrokes[end].tool
                val nextIsEraser = nextTool == BrushTool.ERASER.name
                val nextIsOpticalMultiply = !nextIsEraser && StrokeRenderer.usesOpticalMultiplyComposite(nextTool)
                if (nextIsEraser != isEraser || nextIsOpticalMultiply != isOpticalMultiply) {
                    break
                }
                end++
            }
            segments.add(LiftedStrokeSegment(start, end, isOpticalMultiply, isEraser))
            start = end
        }
        return segments
    }

    private fun releaseLassoSmudgeSourceBitmap() {
        lassoSmudgeSourceBitmap?.let { if (!it.isRecycled) it.recycle() }
        lassoSmudgeSourceBitmap = null
        lassoSmudgeSourceCanvas = null
    }

    private fun ensureLassoLiftedSnapshot(wF: Float, hF: Float, currentPaperBaseColor: Int) {
        if (selectedLassoIds.isEmpty() || wF <= 0f || hF <= 0f) {
            lassoLiftedSnapshotHasInk = false
            return
        }
        val viewWInt = wF.roundToInt()
        val viewHInt = hF.roundToInt()
        val cachedKey = lassoLiftedSnapshotKey
        val expectedSmudgeVersion = if (lassoLiftedSnapshotHasSmudge) dryInkContentVersion else 0
        val hasSelectedPhotos = selectedLassoPhotoIds.isNotEmpty()
        val hasValidSegmentedSnapshots = lassoLiftedSegmentSnapshots.isNotEmpty() &&
            lassoLiftedSegmentSnapshots.all { !it.bitmap.isRecycled }
        if (cachedKey != null &&
            cachedKey.strokesVersion == strokesVersion &&
            cachedKey.viewWidthPx == viewWInt &&
            cachedKey.viewHeightPx == viewHInt &&
            cachedKey.paperGrainEnabled == paperGrainEnabled &&
            cachedKey.paperBaseColorArgb == currentPaperBaseColor &&
            cachedKey.smudgeDryInkVersion == expectedSmudgeVersion &&
            cachedKey.selectedLassoIds == selectedLassoIds &&
            cachedKey.selectedLassoPolygon == selectedLassoPolygon &&
            cachedKey.hasSelectedLassoPhotos == hasSelectedPhotos &&
            (!lassoLiftedSnapshotHasInk ||
                lassoLiftedSnapshotUsesDirectSegmentedDraw ||
                hasValidSegmentedSnapshots ||
                (lassoLiftedSnapshotBitmap != null && !lassoLiftedSnapshotBitmap!!.isRecycled))
        ) {
            return
        }

        val liftedStrokes = strokes.filter {
            it.id in selectedLassoIds && it.tool != BrushTool.SPOTLIGHT.name
        }
        if (liftedStrokes.isEmpty()) {
            lassoLiftedSnapshotBitmap?.let { if (!it.isRecycled) it.recycle() }
            lassoLiftedSnapshotBitmap = null
            lassoLiftedSnapshotCanvas = null
            recycleLassoLiftedSegmentSnapshots()
            clearLassoLiftedDirectDrawCache()
            releaseLassoSmudgeSourceBitmap()
            lassoLiftedSnapshotHasInk = false
            lassoLiftedSnapshotHasSmudge = false
            lassoLiftedSnapshotIsOpticalMultiply = false
            lassoLiftedSnapshotUsesDirectSegmentedDraw = false
            lassoLiftedSnapshotBakeScale = 1f
            lassoLiftedSnapshotDestRect.setEmpty()
            lassoLiftedSnapshotKey = LassoLiftedSnapshotKey(
                strokesVersion = strokesVersion,
                selectedLassoIds = selectedLassoIds.toSet(),
                selectedLassoPolygon = selectedLassoPolygon.toList(),
                viewWidthPx = viewWInt,
                viewHeightPx = viewHInt,
                paperGrainEnabled = paperGrainEnabled,
                paperBaseColorArgb = currentPaperBaseColor,
                smudgeDryInkVersion = 0,
                hasSelectedLassoPhotos = hasSelectedPhotos
            )
            return
        }

        val overallBounds = RectF()
        if (!computeStrokesTightBoundsRect(
                liftedStrokes = liftedStrokes,
                startIndex = 0,
                endIndex = liftedStrokes.size,
                includeLassoPolygon = true,
                wF = wF,
                hF = hF,
                outRect = overallBounds
            )
        ) {
            lassoLiftedSnapshotHasInk = false
            return
        }
        val hasSmudge = liftedStrokes.any { it.tool == BrushTool.SMUDGE.name }
        val segments = partitionLiftedStrokeSegments(liftedStrokes)
        val useSegmentedOpticalMultiply = !PaperRenderer.isDarkColor(currentPaperBaseColor) &&
            segments.any { it.isOpticalMultiply }
        val hasCrossSegmentEraser = useSegmentedOpticalMultiply &&
            segments.size > 1 &&
            segments.any { it.isEraser }
        lastLassoLiftedOpticalMultiplySegmentCountForTest = if (useSegmentedOpticalMultiply) {
            segments.count { it.isOpticalMultiply }
        } else {
            0
        }

        // Mixed normal + optical-multiply segments over lifted photos:
        // - Without cross-segment erasers: bake each contiguous segment into its own transparent
        //   tight-bounds snapshot bitmap (up to MAX_CACHED_LIFTED_SEGMENTS) to preserve exact
        //   per-segment optical multiply over photos.
        // - With cross-segment erasers and within budget: fall through to the unified transparent
        //   ink snapshot so PorterDuff.Mode.CLEAR erases all prior segments and reveals the photo.
        // - Over segment budget (with or without erasers): fall back to bounded direct draw.
        if (useSegmentedOpticalMultiply && segments.size > 1 && hasSelectedPhotos &&
            (!hasCrossSegmentEraser || segments.size > MAX_CACHED_LIFTED_SEGMENTS)
        ) {
            lassoLiftedSnapshotBitmap?.let { if (!it.isRecycled) it.recycle() }
            lassoLiftedSnapshotBitmap = null
            lassoLiftedSnapshotCanvas = null
            recycleLassoLiftedSegmentSnapshots()
            clearLassoLiftedDirectDrawCache()

            if (!hasCrossSegmentEraser && segments.size <= MAX_CACHED_LIFTED_SEGMENTS) {
                val builtSnapshots = ArrayList<LiftedSegmentSnapshot>(segments.size)
                val segBounds = RectF()
                var minBakeScale = 1f
                var bakeSucceeded = true
                try {
                    val smudgeSourceBmp = if (hasSmudge) {
                        prepareLassoSmudgeSourceBitmap(dryInkBitmap)
                    } else {
                        releaseLassoSmudgeSourceBitmap()
                        null
                    }
                    val smudgeSourceCvs = if (smudgeSourceBmp != null) lassoSmudgeSourceCanvas else null

                    for (seg in segments) {
                        if (!computeStrokesTightBoundsRect(
                                liftedStrokes = liftedStrokes,
                                startIndex = seg.startIndex,
                                endIndex = seg.endIndex,
                                includeLassoPolygon = false,
                                wF = wF,
                                hF = hF,
                                outRect = segBounds
                            )
                        ) {
                            continue
                        }
                        val segRawW = segBounds.width().coerceAtLeast(1f)
                        val segRawH = segBounds.height().coerceAtLeast(1f)
                        val segMaxSide = maxOf(segRawW, segRawH)
                        val segBakeScale = if (segMaxSide > LASSO_SNAPSHOT_MAX_DIM.toFloat()) {
                            LASSO_SNAPSHOT_MAX_DIM.toFloat() / segMaxSide
                        } else {
                            1f
                        }
                        if (segBakeScale < minBakeScale) {
                            minBakeScale = segBakeScale
                        }
                        val segBmpW = ceil((segRawW * segBakeScale).toDouble()).toInt().coerceIn(1, LASSO_SNAPSHOT_MAX_DIM)
                        val segBmpH = ceil((segRawH * segBakeScale).toDouble()).toInt().coerceIn(1, LASSO_SNAPSHOT_MAX_DIM)
                        val segBmp = Bitmap.createBitmap(segBmpW, segBmpH, Bitmap.Config.ARGB_8888)
                        val segCvs = Canvas(segBmp)
                        segCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                        val segSave = segCvs.save()
                        segCvs.scale(segBakeScale, segBakeScale)
                        segCvs.translate(-segBounds.left, -segBounds.top)
                        for (k in seg.startIndex until seg.endIndex) {
                            val stroke = liftedStrokes[k]
                            val sourceForStroke = smudgeSourceBmp ?: dryInkBitmap
                            StrokeRenderer.renderStroke(
                                canvas = segCvs,
                                stroke = stroke,
                                width = wF,
                                height = hF,
                                sourceInkBitmap = sourceForStroke,
                                paperGrainEnabled = paperGrainEnabled,
                                paperBaseColorArgb = currentPaperBaseColor,
                                mutateSourceInkInPlace = false
                            )
                            totalLassoSnapshotStrokesRenderedForTest++
                            if (smudgeSourceCvs != null && smudgeSourceBmp != null) {
                                StrokeRenderer.renderStroke(
                                    canvas = smudgeSourceCvs,
                                    stroke = stroke,
                                    width = smudgeSourceBmp.width.toFloat(),
                                    height = smudgeSourceBmp.height.toFloat(),
                                    sourceInkBitmap = smudgeSourceBmp,
                                    paperGrainEnabled = paperGrainEnabled,
                                    paperBaseColorArgb = currentPaperBaseColor
                                )
                            }
                        }
                        segCvs.restoreToCount(segSave)
                        builtSnapshots.add(
                            LiftedSegmentSnapshot(
                                bitmap = segBmp,
                                destRect = RectF(
                                    segBounds.left,
                                    segBounds.top,
                                    segBounds.left + segBmpW.toFloat() / segBakeScale,
                                    segBounds.top + segBmpH.toFloat() / segBakeScale
                                ),
                                isOpticalMultiply = seg.isOpticalMultiply
                            )
                        )
                    }
                } catch (_: OutOfMemoryError) {
                    bakeSucceeded = false
                    for (seg in builtSnapshots) {
                        if (!seg.bitmap.isRecycled) {
                            seg.bitmap.recycle()
                        }
                    }
                    builtSnapshots.clear()
                }

                if (bakeSucceeded) {
                    lassoLiftedSegmentSnapshots.addAll(builtSnapshots)
                    lassoLiftedSnapshotDestRect.set(overallBounds)
                    lassoLiftedSnapshotBakeScale = minBakeScale
                    lassoLiftedSnapshotHasInk = builtSnapshots.isNotEmpty()
                    lassoLiftedSnapshotHasSmudge = hasSmudge
                    lassoLiftedSnapshotIsOpticalMultiply = false
                    lassoLiftedSnapshotUsesDirectSegmentedDraw = false
                    lassoLiftedSnapshotKey = LassoLiftedSnapshotKey(
                        strokesVersion = strokesVersion,
                        selectedLassoIds = selectedLassoIds.toSet(),
                        selectedLassoPolygon = selectedLassoPolygon.toList(),
                        viewWidthPx = viewWInt,
                        viewHeightPx = viewHInt,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor,
                        smudgeDryInkVersion = if (hasSmudge) dryInkContentVersion else 0,
                        hasSelectedLassoPhotos = true
                    )
                    totalLassoSnapshotBakesForTest++
                    return
                }
            }

            // Over segment budget or OOM fallback: reuse pre-filtered strokes/segments and tight bounds.
            lassoLiftedDirectStrokes = liftedStrokes
            lassoLiftedDirectSegments = segments
            lassoLiftedDirectBoundsRect.set(overallBounds)
            lassoLiftedDirectStrokesVersion = strokesVersion
            lassoLiftedDirectSelectedIds = selectedLassoIds.toSet()
            lassoLiftedSnapshotDestRect.set(overallBounds)
            lassoLiftedSnapshotBakeScale = 1f
            lassoLiftedSnapshotHasInk = true
            lassoLiftedSnapshotHasSmudge = hasSmudge
            lassoLiftedSnapshotIsOpticalMultiply = false
            lassoLiftedSnapshotUsesDirectSegmentedDraw = true
            lassoLiftedSnapshotKey = LassoLiftedSnapshotKey(
                strokesVersion = strokesVersion,
                selectedLassoIds = selectedLassoIds.toSet(),
                selectedLassoPolygon = selectedLassoPolygon.toList(),
                viewWidthPx = viewWInt,
                viewHeightPx = viewHInt,
                paperGrainEnabled = paperGrainEnabled,
                paperBaseColorArgb = currentPaperBaseColor,
                smudgeDryInkVersion = if (hasSmudge) dryInkContentVersion else 0,
                hasSelectedLassoPhotos = true
            )
            return
        }

        recycleLassoLiftedSegmentSnapshots()
        clearLassoLiftedDirectDrawCache()

        val rawLeft = overallBounds.left
        val rawTop = overallBounds.top
        val rawW = overallBounds.width().coerceAtLeast(1f)
        val rawH = overallBounds.height().coerceAtLeast(1f)
        val maxSide = maxOf(rawW, rawH)
        val bakeScale = if (maxSide > LASSO_SNAPSHOT_MAX_DIM.toFloat()) {
            LASSO_SNAPSHOT_MAX_DIM.toFloat() / maxSide
        } else {
            1f
        }
        val bmpW = ceil((rawW * bakeScale).toDouble()).toInt().coerceIn(1, LASSO_SNAPSHOT_MAX_DIM)
        val bmpH = ceil((rawH * bakeScale).toDouble()).toInt().coerceIn(1, LASSO_SNAPSHOT_MAX_DIM)

        val existing = lassoLiftedSnapshotBitmap
        val snapshotBmp = if (existing != null && !existing.isRecycled && existing.width == bmpW && existing.height == bmpH) {
            existing
        } else {
            existing?.let { if (!it.isRecycled) it.recycle() }
            val created = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            lassoLiftedSnapshotBitmap = created
            lassoLiftedSnapshotCanvas = Canvas(created)
            created
        }

        val snapshotCvs = lassoLiftedSnapshotCanvas ?: Canvas(snapshotBmp).also { lassoLiftedSnapshotCanvas = it }
        val useUnifiedSegmentedInkLayer = useSegmentedOpticalMultiply && segments.size > 1
        snapshotCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val smudgeSourceBmp = if (hasSmudge) {
            prepareLassoSmudgeSourceBitmap(dryInkBitmap)
        } else {
            releaseLassoSmudgeSourceBitmap()
            null
        }
        val smudgeSourceCvs = if (smudgeSourceBmp != null) lassoSmudgeSourceCanvas else null

        val saveCount = snapshotCvs.save()
        snapshotCvs.scale(bakeScale, bakeScale)
        snapshotCvs.translate(-rawLeft, -rawTop)
        if (useUnifiedSegmentedInkLayer) {
            for (seg in segments) {
                val segSave = if (seg.isOpticalMultiply) {
                    val segPaint = StrokeRenderer.configureWatercolorCompositePaint(
                        paint = lassoSnapshotCompositePaint,
                        alpha = 255,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                    snapshotCvs.saveLayer(null, segPaint)
                } else {
                    -1
                }
                for (k in seg.startIndex until seg.endIndex) {
                    val stroke = liftedStrokes[k]
                    val sourceForStroke = smudgeSourceBmp ?: dryInkBitmap
                    StrokeRenderer.renderStroke(
                        canvas = snapshotCvs,
                        stroke = stroke,
                        width = wF,
                        height = hF,
                        sourceInkBitmap = sourceForStroke,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor,
                        mutateSourceInkInPlace = false
                    )
                    totalLassoSnapshotStrokesRenderedForTest++
                    if (smudgeSourceCvs != null && smudgeSourceBmp != null) {
                        StrokeRenderer.renderStroke(
                            canvas = smudgeSourceCvs,
                            stroke = stroke,
                            width = smudgeSourceBmp.width.toFloat(),
                            height = smudgeSourceBmp.height.toFloat(),
                            sourceInkBitmap = smudgeSourceBmp,
                            paperGrainEnabled = paperGrainEnabled,
                            paperBaseColorArgb = currentPaperBaseColor
                        )
                    }
                }
                if (segSave >= 0) {
                    snapshotCvs.restoreToCount(segSave)
                }
            }
        } else {
            for (stroke in liftedStrokes) {
                val sourceForStroke = smudgeSourceBmp ?: dryInkBitmap
                StrokeRenderer.renderStroke(
                    canvas = snapshotCvs,
                    stroke = stroke,
                    width = wF,
                    height = hF,
                    sourceInkBitmap = sourceForStroke,
                    paperGrainEnabled = paperGrainEnabled,
                    paperBaseColorArgb = currentPaperBaseColor,
                    mutateSourceInkInPlace = false
                )
                totalLassoSnapshotStrokesRenderedForTest++
                if (smudgeSourceCvs != null && smudgeSourceBmp != null) {
                    StrokeRenderer.renderStroke(
                        canvas = smudgeSourceCvs,
                        stroke = stroke,
                        width = smudgeSourceBmp.width.toFloat(),
                        height = smudgeSourceBmp.height.toFloat(),
                        sourceInkBitmap = smudgeSourceBmp,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                }
            }
        }
        snapshotCvs.restoreToCount(saveCount)

        lassoLiftedSnapshotDestRect.set(
            rawLeft,
            rawTop,
            rawLeft + bmpW.toFloat() / bakeScale,
            rawTop + bmpH.toFloat() / bakeScale
        )
        lassoLiftedSnapshotBakeScale = bakeScale
        lassoLiftedSnapshotHasInk = true
        lassoLiftedSnapshotHasSmudge = hasSmudge
        val allNonEraserSegmentsOpticalMultiply = segments.none { !it.isEraser && !it.isOpticalMultiply }
        lassoLiftedSnapshotIsOpticalMultiply = useSegmentedOpticalMultiply && allNonEraserSegmentsOpticalMultiply
        lassoLiftedSnapshotUsesDirectSegmentedDraw = false
        lassoLiftedSnapshotKey = LassoLiftedSnapshotKey(
            strokesVersion = strokesVersion,
            selectedLassoIds = selectedLassoIds.toSet(),
            selectedLassoPolygon = selectedLassoPolygon.toList(),
            viewWidthPx = viewWInt,
            viewHeightPx = viewHInt,
            paperGrainEnabled = paperGrainEnabled,
            paperBaseColorArgb = currentPaperBaseColor,
            smudgeDryInkVersion = if (hasSmudge) dryInkContentVersion else 0,
            hasSelectedLassoPhotos = hasSelectedPhotos
        )
        totalLassoSnapshotBakesForTest++
    }

    private fun drawLiftedLassoCutoutLayer(canvas: Canvas, wF: Float, hF: Float) {
        if (!hasLassoSelection) return
        if (!buildLassoCutoutPath(wF, hF)) return

        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val bounds = if (isDraggingLasso) null else computeSelectedLassoBounds()
        val aspect = (wF / hF.coerceAtLeast(1f)).coerceAtLeast(0.01f)
        val pivotNormX = if (isDraggingLasso) {
            lassoPivotX
        } else {
            bounds?.let { (it.left + it.right) * 0.5f } ?: 0.5f
        }
        val pivotNormY = if (isDraggingLasso) {
            lassoPivotY
        } else {
            bounds?.let { (it.top + it.bottom) * 0.5f } ?: 0.5f
        }
        val pivotPxX = pivotNormX * wF
        val pivotPxY = pivotNormY * hF
        val liftScale = if (isDraggingLasso) LASSO_LIFT_SCALE_DRAGGING else LASSO_LIFT_SCALE_SELECTED
        val baseScale = if (isDraggingLasso) lassoScale else 1f
        val effectiveScale = (baseScale * liftScale).coerceAtLeast(0.1f)
        val dxNorm = if (isDraggingLasso) lassoDragDx else 0f
        val dyNorm = if (isDraggingLasso) lassoDragDy else 0f
        val dxPx = dxNorm * wF
        val dyPx = dyNorm * hF
        val rotRad = if (isDraggingLasso) lassoRotationRad else 0f
        val rotDeg = if (isDraggingLasso) Math.toDegrees(rotRad.toDouble()).toFloat() else 0f

        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)

        // 1 & 2. Soft multi-pass offset drop shadow + tactile lifted paper sheet backing
        // following the exact closed hand-drawn cutout silhouette with subtle elevation scale.
        val cutoutSave = canvas.save()
        canvas.translate(pivotPxX + dxPx, pivotPxY + dyPx)
        canvas.rotate(rotDeg)
        canvas.scale(effectiveScale, effectiveScale)
        canvas.translate(-pivotPxX, -pivotPxY)

        for (layer in 3 downTo 1) {
            val shadowDx = layer * (if (isDraggingLasso) 1.1f else 0.75f) * density
            val shadowDy = layer * (if (isDraggingLasso) 2.2f else 1.5f) * density
            val shadowSpread = (layer * (if (isDraggingLasso) 2.4f else 1.8f) * density / effectiveScale)
                .coerceAtLeast(0.8f)
            val shadowAlpha = ((4 - layer) * (if (isDraggingLasso) 13 else 10)).coerceIn(0, 48)
            lassoPaperShadowPaint.color = Color.argb(shadowAlpha, 26, 20, 14)
            lassoPaperShadowPaint.strokeWidth = shadowSpread
            canvas.save()
            canvas.translate(shadowDx, shadowDy)
            canvas.drawPath(lassoSelectionClipPath, lassoPaperShadowPaint)
            canvas.restore()
        }

        lassoPaperFillPaint.color = currentPaperBaseColor
        canvas.drawPath(lassoSelectionClipPath, lassoPaperFillPaint)

        // 3. Clip to the lifted polygon silhouette; draw lifted collage photos first, then composite
        // the cached tight-bounds ink snapshot directly under the lifted paper transform matrix.
        val clipSave = canvas.save()
        canvas.clipPath(lassoSelectionClipPath)

        if (selectedLassoPhotoIds.isNotEmpty()) {
            val photoSave = canvas.save()
            canvas.translate(pivotPxX, pivotPxY)
            canvas.scale(1f / effectiveScale, 1f / effectiveScale)
            canvas.rotate(-rotDeg)
            canvas.translate(-(pivotPxX + dxPx), -(pivotPxY + dyPx))
            val liftedPhotos = photos.mapNotNull { photo ->
                if (photo.id !in selectedLassoPhotoIds) return@mapNotNull null
                if (isDraggingLasso) {
                    LassoStrokeGeometry.transformPhoto(
                        photo = photo,
                        dxNorm = dxNorm,
                        dyNorm = dyNorm,
                        scaleFactor = baseScale,
                        rotationRad = rotRad,
                        pivotX = pivotNormX,
                        pivotY = pivotNormY,
                        aspectRatio = aspect
                    )
                } else {
                    photo
                }
            }
            if (liftedPhotos.isNotEmpty()) {
                drawPhotosLayer(canvas, wF, hF, liftedPhotos, drawShadow = false)
            }
            canvas.restoreToCount(photoSave)
        }

        if (selectedLassoIds.isNotEmpty()) {
            ensureLassoLiftedSnapshot(wF, hF, currentPaperBaseColor)
            if (lassoLiftedSnapshotUsesDirectSegmentedDraw) {
                val inkSave = canvas.save()
                if (abs(liftScale - 1f) > 1e-4f) {
                    canvas.translate(pivotPxX, pivotPxY)
                    canvas.scale(1f / liftScale, 1f / liftScale)
                    canvas.translate(-pivotPxX, -pivotPxY)
                }
                drawLiftedStrokesSegmentedDirect(canvas, wF, hF, currentPaperBaseColor)
                canvas.restoreToCount(inkSave)
            } else if (lassoLiftedSnapshotHasInk && lassoLiftedSegmentSnapshots.isNotEmpty()) {
                val inkSave = canvas.save()
                if (abs(liftScale - 1f) > 1e-4f) {
                    canvas.translate(pivotPxX, pivotPxY)
                    canvas.scale(1f / liftScale, 1f / liftScale)
                    canvas.translate(-pivotPxX, -pivotPxY)
                }
                for (seg in lassoLiftedSegmentSnapshots) {
                    if (seg.bitmap.isRecycled) continue
                    val drawPaint = if (seg.isOpticalMultiply) {
                        StrokeRenderer.configureWatercolorCompositePaint(
                            paint = lassoSnapshotCompositePaint,
                            alpha = 255,
                            paperBaseColorArgb = currentPaperBaseColor
                        ).apply {
                            isFilterBitmap = true
                        }
                    } else {
                        lassoSnapshotBitmapPaint
                    }
                    canvas.drawBitmap(seg.bitmap, null, seg.destRect, drawPaint)
                }
                canvas.restoreToCount(inkSave)
            } else {
                val snapshotBmp = lassoLiftedSnapshotBitmap
                if (lassoLiftedSnapshotHasInk && snapshotBmp != null && !snapshotBmp.isRecycled) {
                    val inkSave = canvas.save()
                    if (abs(liftScale - 1f) > 1e-4f) {
                        canvas.translate(pivotPxX, pivotPxY)
                        canvas.scale(1f / liftScale, 1f / liftScale)
                        canvas.translate(-pivotPxX, -pivotPxY)
                    }
                    val drawPaint = if (lassoLiftedSnapshotIsOpticalMultiply) {
                        StrokeRenderer.configureWatercolorCompositePaint(
                            paint = lassoSnapshotCompositePaint,
                            alpha = 255,
                            paperBaseColorArgb = currentPaperBaseColor
                        ).apply {
                            isFilterBitmap = true
                        }
                    } else {
                        lassoSnapshotBitmapPaint
                    }
                    canvas.drawBitmap(snapshotBmp, null, lassoLiftedSnapshotDestRect, drawPaint)
                    canvas.restoreToCount(inkSave)
                }
            }
        }
        canvas.restoreToCount(clipSave)

        // 4. Crisp paper cut-edge highlight + delicate terracotta hairline along the exact silhouette
        lassoPaperEdgeHighlightPaint.strokeWidth = (1.6f * density / effectiveScale).coerceIn(0.8f, 3.6f)
        canvas.drawPath(lassoSelectionClipPath, lassoPaperEdgeHighlightPaint)
        lassoPaperEdgeAccentPaint.strokeWidth = (1.1f * density / effectiveScale).coerceIn(0.6f, 2.6f)
        canvas.drawPath(lassoSelectionClipPath, lassoPaperEdgeAccentPaint)

        // 5. Lifted text notes preview (upright typography with 3-end adaptive contrast)
        if (selectedLassoNoteIds.isNotEmpty()) {
            val noteSave = canvas.save()
            canvas.translate(pivotPxX, pivotPxY)
            canvas.scale(1f / effectiveScale, 1f / effectiveScale)
            canvas.rotate(-rotDeg)
            canvas.translate(-(pivotPxX + dxPx), -(pivotPxY + dyPx))
            val liftedNotes = notes.mapNotNull { note ->
                if (note.id !in selectedLassoNoteIds || note.id == editingNoteId) return@mapNotNull null
                if (isDraggingLasso) {
                    LassoStrokeGeometry.transformNote(
                        note = note,
                        dxNorm = dxNorm,
                        dyNorm = dyNorm,
                        scaleFactor = baseScale,
                        rotationRad = rotRad,
                        pivotX = pivotNormX,
                        pivotY = pivotNormY,
                        aspectRatio = aspect,
                        canvasWidth = wF,
                        canvasHeight = hF
                    )
                } else {
                    note
                }
            }
            if (liftedNotes.isNotEmpty()) {
                drawLiftedLassoNotesPreview(
                    canvas = canvas,
                    liftedNotes = liftedNotes,
                    wF = wF,
                    hF = hF,
                    paperBaseColorArgb = currentPaperBaseColor
                )
            }
            canvas.restoreToCount(noteSave)
        }

        canvas.restoreToCount(cutoutSave)
    }

    private fun drawLiftedStrokesSegmentedDirect(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        currentPaperBaseColor: Int
    ) {
        val canReuseCachedDirect = lassoLiftedDirectStrokes.isNotEmpty() &&
            lassoLiftedDirectSegments.isNotEmpty() &&
            lassoLiftedDirectStrokesVersion == strokesVersion &&
            lassoLiftedDirectSelectedIds == selectedLassoIds
        val liftedStrokes = if (canReuseCachedDirect) {
            lassoLiftedDirectStrokes
        } else {
            totalLiftedDirectStrokeScansForTest++
            strokes.filter {
                it.id in selectedLassoIds && it.tool != BrushTool.SPOTLIGHT.name
            }
        }
        if (liftedStrokes.isEmpty()) return
        val hasSmudge = liftedStrokes.any { it.tool == BrushTool.SMUDGE.name }
        val smudgeSourceInk = if (hasSmudge) {
            rebuildDryInkIfNeeded()
            resolveSmudgeSourceBitmapForWetInk().also {
                lastLiftedDirectSmudgeSourceBitmapForTest = it
            }
        } else {
            dryInkBitmap
        }
        val segments = if (canReuseCachedDirect) {
            lassoLiftedDirectSegments
        } else {
            partitionLiftedStrokeSegments(liftedStrokes)
        }
        val saveLayerBounds: RectF? = if (canReuseCachedDirect && !lassoLiftedDirectBoundsRect.isEmpty) {
            lassoLiftedDirectBoundsRect
        } else {
            RectF().takeIf { bounds ->
                computeStrokesTightBoundsRect(
                    liftedStrokes = liftedStrokes,
                    startIndex = 0,
                    endIndex = liftedStrokes.size,
                    includeLassoPolygon = true,
                    wF = wF,
                    hF = hF,
                    outRect = bounds
                )
            }
        }
        lastLiftedDirectSaveLayerBoundsForTest = saveLayerBounds?.let { RectF(it) }
        totalLiftedDirectDrawsForTest++
        val useOpticalMultiply = !PaperRenderer.isDarkColor(currentPaperBaseColor) &&
            segments.any { it.isOpticalMultiply }
        val hasEraserSegment = segments.any { it.isEraser }
        val allNonEraserSegmentsOpticalMultiply = useOpticalMultiply &&
            segments.none { !it.isEraser && !it.isOpticalMultiply }
        val parentInkSave = if (hasEraserSegment) {
            val parentPaint = if (allNonEraserSegmentsOpticalMultiply) {
                StrokeRenderer.configureWatercolorCompositePaint(
                    paint = lassoSnapshotCompositePaint,
                    alpha = 255,
                    paperBaseColorArgb = currentPaperBaseColor
                )
            } else {
                null
            }
            canvas.saveLayer(saveLayerBounds, parentPaint)
        } else {
            -1
        }
        for (seg in segments) {
            val segSave = if (seg.isEraser) {
                -1
            } else if (seg.isOpticalMultiply && useOpticalMultiply) {
                val segPaint = StrokeRenderer.configureWatercolorCompositePaint(
                    paint = lassoSnapshotCompositePaint,
                    alpha = 255,
                    paperBaseColorArgb = currentPaperBaseColor
                )
                canvas.saveLayer(saveLayerBounds, segPaint)
            } else if (!hasEraserSegment) {
                canvas.saveLayer(saveLayerBounds, null)
            } else {
                -1
            }
            for (k in seg.startIndex until seg.endIndex) {
                val stroke = liftedStrokes[k]
                val sourceForStroke = if (stroke.tool == BrushTool.SMUDGE.name) {
                    smudgeSourceInk
                } else {
                    dryInkBitmap
                }
                StrokeRenderer.renderStroke(
                    canvas = canvas,
                    stroke = stroke,
                    width = wF,
                    height = hF,
                    sourceInkBitmap = sourceForStroke,
                    paperGrainEnabled = paperGrainEnabled,
                    paperBaseColorArgb = currentPaperBaseColor,
                    mutateSourceInkInPlace = false
                )
            }
            if (segSave >= 0) {
                canvas.restoreToCount(segSave)
            }
        }
        if (parentInkSave >= 0) {
            canvas.restoreToCount(parentInkSave)
        }
    }

    private fun drawLiftedLassoNotesPreview(
        canvas: Canvas,
        liftedNotes: List<CanvasTextNote>,
        wF: Float,
        hF: Float,
        paperBaseColorArgb: Int
    ) {
        if (liftedNotes.isEmpty() || wF <= 0f || hF <= 0f) return
        val safeViewScale = viewScale.coerceAtLeast(0.01f)
        val topSafeOffsetsPx = computeNoteTopSafeOffsetsPx(hF)
        val rawRenderScale = safeViewScale.coerceIn(1f, 6f)
        val renderScaleQuantized = (rawRenderScale * 100f).roundToInt().coerceIn(100, 600)
        val renderScale = renderScaleQuantized / 100f
        val invRenderScale = 1f / renderScale
        val canvasWidthQuantized = (wF * 2f).roundToInt()
        val scaledCanvasWidth = wF * renderScale

        for (note in liftedNotes) {
            val blockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
            val layoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = NoteBlockStyle.BODY,
                baseFontSizeSp = note.fontSizeSp,
                canvasWidthPx = scaledCanvasWidth,
                anchorNormX = note.x
            )
            val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                ?: NoteFontStyle.HANDWRITING
            val cachedLayout = getOrBuildLoupeNoteLayout(
                note = note,
                blockStyle = blockStyle,
                noteFontStyle = noteFontStyle,
                scaledCanvasWidthPx = scaledCanvasWidth,
                paperBaseColorArgb = paperBaseColorArgb,
                canvasWidthQuantized = canvasWidthQuantized,
                renderScaleQuantized = renderScaleQuantized
            ) ?: continue

            val boxLeft = note.x * wF
            val topSafeOffsetCanvasPx = (topSafeOffsetsPx[note.id] ?: 0f) / safeViewScale
            val boxTop = note.y * hF + topSafeOffsetCanvasPx
            val scale = layoutSpec.scale
            val padX = layoutSpec.padXPx
            val padY = layoutSpec.padYPx
            val cornerRadius = layoutSpec.cornerRadiusPx

            canvas.save()
            canvas.translate(boxLeft, boxTop)
            canvas.scale(invRenderScale, invRenderScale)

            if (Color.alpha(note.backgroundTintArgb.toInt()) > 0) {
                loupeNoteBgPaint.color = note.backgroundTintArgb.toInt()
                loupeNoteBgRect.set(
                    0f,
                    0f,
                    cachedLayout.contentWidth + padX * 2f,
                    cachedLayout.totalHeight + padY * 2f
                )
                canvas.drawRoundRect(loupeNoteBgRect, cornerRadius, cornerRadius, loupeNoteBgPaint)
            }

            canvas.translate(padX, padY)
            when (cachedLayout) {
                is CachedLoupeNoteLayout.Lines -> {
                    val resolvedInkInt = cachedLayout.resolvedInkColorInt
                    loupeNoteUncheckedRingPaint.color = Color.argb(
                        170,
                        Color.red(resolvedInkInt),
                        Color.green(resolvedInkInt),
                        Color.blue(resolvedInkInt)
                    )
                    loupeNoteCheckMarkPaint.strokeWidth = (1.7f * scale).coerceAtLeast(1.3f)
                    loupeNoteBulletDotPaint.color = Color.argb(
                        (Color.alpha(resolvedInkInt) * 0.88f).roundToInt().coerceIn(0, 255),
                        Color.red(resolvedInkInt),
                        Color.green(resolvedInkInt),
                        Color.blue(resolvedInkInt)
                    )

                    var cursorY = 0f
                    for (item in cachedLayout.lines) {
                        val lineMetrics = item.metrics
                        val layout = item.layout
                        if (layout != null) {
                            val firstLineCenterY = cursorY + (if (layout.lineCount > 0) {
                                (layout.getLineTop(0) + layout.getLineBottom(0)) * 0.5f
                            } else {
                                lineMetrics.effectiveFontSizePx * 0.5f
                            })
                            when (item.style) {
                                NoteBlockStyle.CHECKLIST -> {
                                    val circleRadius = lineMetrics.checklistCircleRadiusPx
                                    val cx = circleRadius + 1f * scale
                                    loupeNoteUncheckedRingPaint.strokeWidth = lineMetrics.checklistCircleStrokeWidthPx
                                    if (item.checked) {
                                        canvas.drawCircle(cx, firstLineCenterY, circleRadius, loupeNoteCheckedFillPaint)
                                        val r = circleRadius * 0.52f
                                        canvas.drawLine(
                                            cx - r * 0.85f,
                                            firstLineCenterY + r * 0.05f,
                                            cx - r * 0.15f,
                                            firstLineCenterY + r * 0.72f,
                                            loupeNoteCheckMarkPaint
                                        )
                                        canvas.drawLine(
                                            cx - r * 0.15f,
                                            firstLineCenterY + r * 0.72f,
                                            cx + r * 0.90f,
                                            firstLineCenterY - r * 0.58f,
                                            loupeNoteCheckMarkPaint
                                        )
                                    } else {
                                        canvas.drawCircle(cx, firstLineCenterY, circleRadius, loupeNoteUncheckedRingPaint)
                                    }
                                    canvas.save()
                                    canvas.translate(lineMetrics.checklistLeadingWidthPx, cursorY)
                                    layout.draw(canvas)
                                    canvas.restore()
                                }
                                NoteBlockStyle.BULLET -> {
                                    val dotRadius = lineMetrics.bulletDotRadiusPx
                                    val cx = dotRadius + 2f * scale
                                    canvas.drawCircle(cx, firstLineCenterY, dotRadius, loupeNoteBulletDotPaint)
                                    canvas.save()
                                    canvas.translate(lineMetrics.bulletLeadingWidthPx, cursorY)
                                    layout.draw(canvas)
                                    canvas.restore()
                                }
                                NoteBlockStyle.HEADING, NoteBlockStyle.BODY -> {
                                    canvas.save()
                                    canvas.translate(0f, cursorY)
                                    layout.draw(canvas)
                                    canvas.restore()
                                }
                            }
                        }
                        cursorY += item.heightPx + item.spacingAfterPx
                    }
                }
            }
            canvas.restore()
        }
    }

    private fun prepareLassoSmudgeSourceBitmap(baseDryInk: Bitmap?): Bitmap? {
        val flatBmp = if (flattenedCompositeActive) {
            flattenedCompositeBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        } else {
            null
        }
        val segBmp = if (flattenedCompositeActive && activeSegmentHasContent) {
            activeSegmentBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        } else {
            null
        }
        val refBmp = if (flattenedCompositeActive) {
            flatBmp ?: segBmp ?: baseDryInk?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        } else {
            baseDryInk?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        } ?: return null

        totalLassoSmudgeSourcePreparesForTest++
        val targetW = refBmp.width
        val targetH = refBmp.height
        val existing = lassoSmudgeSourceBitmap
        val bmp = if (existing != null && !existing.isRecycled && existing.width == targetW && existing.height == targetH) {
            existing
        } else {
            existing?.let { if (!it.isRecycled) it.recycle() }
            val created = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            lassoSmudgeSourceBitmap = created
            lassoSmudgeSourceCanvas = Canvas(created)
            created
        }
        val c = lassoSmudgeSourceCanvas ?: Canvas(bmp).also { lassoSmudgeSourceCanvas = it }
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (flattenedCompositeActive) {
            if (flatBmp != null) {
                c.drawBitmap(flatBmp, 0f, 0f, null)
            }
            if (segBmp != null) {
                val segPaint = if (activeSegmentIsOpticalMultiply) {
                    val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
                    StrokeRenderer.configureOpticalMultiplyCompositePaint(
                        paint = dryInkWatercolorCompositePaint,
                        alpha = 255,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                } else {
                    null
                }
                c.drawBitmap(segBmp, 0f, 0f, segPaint)
            }
        } else if (baseDryInk != null && !baseDryInk.isRecycled) {
            c.drawBitmap(baseDryInk, 0f, 0f, null)
        }
        return bmp
    }

    private fun drawSpotlightOverlayLayer(canvas: Canvas, wF: Float, hF: Float) {
        val liveSpotlightHighlightPoints = if (
            isDrawingStroke &&
            activeDrawingTool == BrushTool.SPOTLIGHT &&
            !activeSpotlightEraseMask &&
            activePoints.isNotEmpty()
        ) {
            smartShapePoints ?: activePoints
        } else {
            null
        }
        val liveSpotlightRestorePoints = if (
            hasSpotlightStrokes &&
            isDrawingStroke &&
            activeDrawingTool == BrushTool.SPOTLIGHT &&
            activeSpotlightEraseMask &&
            activePoints.isNotEmpty()
        ) {
            activePoints
        } else {
            null
        }
        if (!hasSpotlightStrokes && liveSpotlightHighlightPoints == null) return
        if (!wF.isFinite() || !hF.isFinite() || wF <= 0f || hF <= 0f) return

        val isLassoDraggingSpotlight = isDraggingLasso &&
            selectedLassoIds.isNotEmpty() &&
            spotlightOverlayStrokes.any {
                it.tool == BrushTool.SPOTLIGHT.name && !it.spotlightEraseMask && it.id in selectedLassoIds
            }

        val isSteadyState = liveSpotlightHighlightPoints == null &&
            liveSpotlightRestorePoints == null &&
            !isLassoDraggingSpotlight

        if (isSteadyState) {
            val maskBmp = rebuildSpotlightMaskIfNeeded(emptySet()) ?: return
            if (maskBmp.isRecycled) return
            spotlightMaskDestRect.set(0f, 0f, wF, hF)
            canvas.drawBitmap(maskBmp, null, spotlightMaskDestRect, spotlightMaskDrawPaint)
            return
        }

        if (isLassoDraggingSpotlight) {
            val excludedIds = HashSet<String>()
            for (stroke in spotlightOverlayStrokes) {
                if (stroke.tool == BrushTool.SPOTLIGHT.name && !stroke.spotlightEraseMask && stroke.id in selectedLassoIds) {
                    excludedIds.add(stroke.id)
                }
            }
            val baseMaskBmp = rebuildSpotlightMaskIfNeeded(excludedIds)
            val saveCount = canvas.saveLayer(0f, 0f, wF, hF, spotlightMaskLayerPaint)
            try {
                if (baseMaskBmp != null && !baseMaskBmp.isRecycled) {
                    spotlightMaskDestRect.set(0f, 0f, wF, hF)
                    canvas.drawBitmap(baseMaskBmp, null, spotlightMaskDestRect, spotlightMaskOpaqueCopyPaint)
                } else {
                    canvas.drawRect(0f, 0f, wF, hF, spotlightMaskFillPaint)
                }
                val pivotPxX = lassoPivotX * wF
                val pivotPxY = lassoPivotY * hF
                val cosR = cos(lassoRotationRad)
                val sinR = sin(lassoRotationRad)
                val dxPx = lassoDragDx * wF
                val dyPx = lassoDragDy * hF
                val safeScale = lassoScale.coerceAtLeast(0.1f)
                for (stroke in spotlightOverlayStrokes) {
                    if (stroke.tool != BrushTool.SPOTLIGHT.name || stroke.spotlightEraseMask || stroke.id !in excludedIds) continue
                    val transformedPoints = stroke.points.map { pt ->
                        val relX = pt.x * wF - pivotPxX
                        val relY = pt.y * hF - pivotPxY
                        val newPx = pivotPxX + dxPx + (relX * cosR - relY * sinR) * safeScale
                        val newPy = pivotPxY + dyPx + (relX * sinR + relY * cosR) * safeScale
                        pt.copy(x = newPx / wF, y = newPy / hF)
                    }
                    StrokeRenderer.punchSpotlightStrokeToMask(
                        canvas = canvas,
                        rawPoints = transformedPoints,
                        baseSize = stroke.baseSize * safeScale,
                        width = wF,
                        height = hF
                    )
                }
            } finally {
                canvas.restoreToCount(saveCount)
            }
            return
        }

        // Incremental live Spotlight highlight or live Spotlight restore-dim over cached committed mask
        val baseMaskBmp = if (hasSpotlightStrokes) rebuildSpotlightMaskIfNeeded(emptySet()) else null
        val saveCount = canvas.saveLayer(0f, 0f, wF, hF, spotlightMaskLayerPaint)
        try {
            if (baseMaskBmp != null && !baseMaskBmp.isRecycled) {
                spotlightMaskDestRect.set(0f, 0f, wF, hF)
                canvas.drawBitmap(baseMaskBmp, null, spotlightMaskDestRect, spotlightMaskOpaqueCopyPaint)
            } else {
                canvas.drawRect(0f, 0f, wF, hF, spotlightMaskFillPaint)
            }
            if (liveSpotlightHighlightPoints != null) {
                StrokeRenderer.punchSpotlightStrokeToMask(
                    canvas = canvas,
                    rawPoints = liveSpotlightHighlightPoints,
                    baseSize = BrushTool.SPOTLIGHT.defaultSize,
                    width = wF,
                    height = hF
                )
            } else if (liveSpotlightRestorePoints != null && hasSpotlightStrokes) {
                StrokeRenderer.restoreSpotlightMaskStrokeToMask(
                    canvas = canvas,
                    rawPoints = liveSpotlightRestorePoints,
                    baseSize = BrushTool.SPOTLIGHT.defaultSize,
                    isSoftEraser = true,
                    width = wF,
                    height = hF
                )
            }
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }

    private fun drawAssistantHudsLayer(canvas: Canvas, wF: Float, hF: Float) {
        if (isDrawingStroke && activePoints.isNotEmpty()) {
            val renderPts = smartShapePoints ?: activePoints
            when (activeDrawingTool) {
                BrushTool.CUT_LASSO -> {
                    val path = Path().apply {
                        moveTo(renderPts[0].x * wF, renderPts[0].y * hF)
                        for (i in 1 until renderPts.size) {
                            lineTo(renderPts[i].x * wF, renderPts[i].y * hF)
                        }
                    }
                    canvas.drawPath(path, lassoOutlinePaint)
                }
                BrushTool.ERASER -> {
                    val last = renderPts.last()
                    val r = liveStrokeSession.getCurrentEraserRadiusPx(wF).coerceAtLeast(4f)
                    canvas.drawCircle(last.x * wF, last.y * hF, r, hoverCursorPaint)
                }
                BrushTool.SPOTLIGHT -> {
                    val last = renderPts.last()
                    val r = (BrushTool.SPOTLIGHT.defaultSize * (wF / 1000f) * 0.5f).coerceAtLeast(6f)
                    canvas.drawCircle(last.x * wF, last.y * hF, r, hoverCursorPaint)
                }
                else -> {
                    if (!smartShapeApplied) {
                        if (liveSnapPreviewAnchors.isNotEmpty()) {
                            val density = resources.displayMetrics.density.coerceAtLeast(1f)
                            val dotRadius = 3.2f * density
                            val haloRadius = 8.4f * density
                            for (anchor in liveSnapPreviewAnchors) {
                                val ax = anchor.x * wF
                                val ay = anchor.y * hF
                                canvas.drawCircle(ax, ay, haloRadius, snapAnchorHaloPaint)
                                canvas.drawCircle(ax, ay, dotRadius, snapAnchorFillPaint)
                            }
                        }
                    } else if (smartShapeSnapAnchors.isNotEmpty()) {
                        val density = resources.displayMetrics.density.coerceAtLeast(1f)
                        val dotRadius = 4.2f * density
                        val haloRadius = 8.8f * density
                        for (anchor in smartShapeSnapAnchors) {
                            val ax = anchor.x * wF
                            val ay = anchor.y * hF
                            canvas.drawCircle(ax, ay, haloRadius, snapAnchorHaloPaint)
                            canvas.drawCircle(ax, ay, dotRadius, snapAnchorFillPaint)
                        }
                    }
                }
            }
        }
    }

    private fun drawCanvasContent(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        includeSpotlightOverlay: Boolean = true,
        includeAssistantHuds: Boolean = true
    ) {
        // Flush any queued high-frequency touch geometry onto wetInkBitmap once per frame before compositing.
        flushPendingWetInkIfNeeded()

        // Layer 1: Cached tactile paper sheet & template (with safe direct-draw fallback)
        drawPaperBackgroundLayer(canvas, wF, hF)

        // Layer 1.5: Collage photos underneath ink (hide lasso-lifted photos so they render inside the lifted cutout)
        val basePhotos = getVisibleBasePhotosForComposite()
        drawPhotosLayer(canvas, wF, hF, basePhotos, includeCropGhost = true)

        val applyLiveSmudgeWorkspace = isDrawingStroke &&
            activeDrawingTool == BrushTool.SMUDGE &&
            liveSmudgeWorkspaceSeeded &&
            wetInkBitmap?.isRecycled == false

        // Layer 2: Cached Dry-Ink offscreen bitmap(s) (with optical watercolor multiply segments,
        // live in-place smudge workspace substitution, & live DST_OUT eraser preview)
        drawDryInkLayers(
            canvas = canvas,
            wF = wF,
            hF = hF,
            baseBitmapPaint = null,
            applyLiveEraser = isDrawingStroke && activeDrawingTool == BrushTool.ERASER && wetInkHasContent,
            applyLiveSmudgeWorkspace = applyLiveSmudgeWorkspace
        )

        // Layer 3: Physical lifted Lasso paper cutout (soft shadow, paper backing, clipped photos + ink, edge highlight)
        drawLiftedLassoCutoutLayer(canvas, wF, hF)

        // Layer 4: Live Wet-Ink current stroke (under Spotlight so wet-to-dry commit has zero brightness jump)
        val isLiveInkStroke = isDrawingStroke &&
            activePoints.isNotEmpty() &&
            activeDrawingTool != BrushTool.CUT_LASSO &&
            activeDrawingTool != BrushTool.ERASER &&
            activeDrawingTool != BrushTool.SPOTLIGHT
        if (isLiveInkStroke) {
            if (applyLiveSmudgeWorkspace) {
                if (!smartShapeApplied && liveSmudgeTargetLayer != LiveSmudgeTargetLayer.ACTIVE_OPTICAL_MULTIPLY_SEGMENT) {
                    liveStrokeSession.drawLiveTailPreview(
                        canvas = canvas,
                        rawPoints = activePoints,
                        viewWidth = wF,
                        viewHeight = hF,
                        sourceInkBitmap = wetInkBitmap,
                        applyCompositeAlpha = true
                    )
                }
            } else {
                val liveSourceInk = if (activeDrawingTool == BrushTool.SMUDGE) {
                    resolveSmudgeSourceBitmapForWetInk()
                } else {
                    dryInkBitmap
                }
                liveStrokeSession.compositeWetInkAndTail(
                    canvas = canvas,
                    wetBitmap = wetInkBitmap,
                    wetHasContent = wetInkHasContent,
                    rawPoints = activePoints,
                    viewWidth = wF,
                    viewHeight = hF,
                    bitmapPaint = wetInkCompositePaint,
                    destRect = bitmapDestRect,
                    includeTailPreview = !smartShapeApplied,
                    sourceInkBitmap = liveSourceInk
                )
            }
            if (activeDrawingTool == BrushTool.FOUNTAIN_PEN && activePoints.size == 1 && !smartShapeApplied) {
                val p0 = activePoints[0]
                val vScale = (wF / 1000f).coerceAtLeast(0.001f)
                val baseRadius = (BrushTool.FOUNTAIN_PEN.defaultSize * vScale * 0.55f).coerceAtLeast(1.1f)
                val dotRadius = (baseRadius * (0.48f + p0.pressure.coerceIn(0.05f, 1.5f) * 0.42f)).coerceAtLeast(1.1f)
                instantDotPreviewPaint.color = activeColorArgb.toInt()
                canvas.drawCircle(p0.x * wF, p0.y * hF, dotRadius, instantDotPreviewPaint)
            }
        }

        // Layer 4.5: Spotlight dimming & cutout overlay above paper, photos, dry ink, and live ink
        // (skipped when deferred to top-level Compose overlay above FloatingTextNotesLayer; zero overhead when absent).
        if (includeSpotlightOverlay) {
            drawSpotlightOverlayLayer(canvas, wF, hF)
        }

        // Layer 5: Live assistant HUDs (lasso selection outline, cut-lasso/fill previews, tool cursors, snap anchors)
        if (includeAssistantHuds) {
            drawAssistantHudsLayer(canvas, wF, hF)
        }
    }

    private fun clearConnectorSnapTargetsCache() {
        cachedConnectorSnapTargets = null
        cachedConnectorSnapTargetsVersion = -1
        cachedConnectorSnapTargetsAspect = Float.NaN
    }

    private fun getOrBuildConnectorSnapTargets(aspect: Float): SmartShapeRecognizer.ConnectorSnapTargets {
        val safeAspect = aspect.coerceAtLeast(0.1f)
        if (strokes.isEmpty() || width <= 0 || height <= 0) {
            val empty = SmartShapeRecognizer.prepareClosedShapeTargets(emptyList(), safeAspect)
            cachedConnectorSnapTargets = empty
            cachedConnectorSnapTargetsVersion = strokesVersion
            cachedConnectorSnapTargetsAspect = safeAspect
            return empty
        }
        val cached = cachedConnectorSnapTargets
        if (cached != null &&
            cachedConnectorSnapTargetsVersion == strokesVersion &&
            cachedConnectorSnapTargetsAspect.isFinite() &&
            abs(cachedConnectorSnapTargetsAspect - safeAspect) <= CONNECTOR_SNAP_ASPECT_EPSILON
        ) {
            return cached
        }
        val built = SmartShapeRecognizer.prepareClosedShapeTargets(strokes, safeAspect)
        cachedConnectorSnapTargets = built
        cachedConnectorSnapTargetsVersion = strokesVersion
        cachedConnectorSnapTargetsAspect = safeAspect
        totalConnectorSnapTargetBuildsForTest++
        return built
    }

    private fun clearLoupeVisibleStrokesCache() {
        cachedLoupeVisibleStrokesKey = null
        cachedLoupeVisibleStrokes = emptyList()
    }

    private fun syncStrokeNormBoundsCacheIfNeeded() {
        if (strokeNormBoundsSyncedVersion == strokesVersion) return
        if (strokes.isEmpty()) {
            strokeNormBoundsCache.clear()
            strokeNormBoundsSyncedVersion = strokesVersion
            return
        }
        activeStrokeIdsScratch.clear()
        for (stroke in strokes) {
            if (stroke.tool == BrushTool.SPOTLIGHT.name || stroke.tool == BrushTool.CUT_LASSO.name) continue
            val pts = stroke.points
            if (pts.isEmpty()) continue
            activeStrokeIdsScratch.add(stroke.id)
            val existing = strokeNormBoundsCache[stroke.id]
            if (existing == null || existing.strokeRef !== stroke) {
                var minX = Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (p in pts) {
                    if (p.x < minX) minX = p.x
                    if (p.y < minY) minY = p.y
                    if (p.x > maxX) maxX = p.x
                    if (p.y > maxY) maxY = p.y
                }
                strokeNormBoundsCache[stroke.id] = StrokeNormBounds(
                    strokeRef = stroke,
                    minX = minX,
                    minY = minY,
                    maxX = maxX,
                    maxY = maxY
                )
                totalStrokeNormBoundsComputesForTest++
            }
        }
        if (strokeNormBoundsCache.size > activeStrokeIdsScratch.size) {
            strokeNormBoundsCache.keys.retainAll(activeStrokeIdsScratch)
        }
        activeStrokeIdsScratch.clear()
        strokeNormBoundsSyncedVersion = strokesVersion
    }

    private fun getOrFilterVisibleLoupeStrokes(
        hiddenLassoIds: Set<String>,
        loupeBounds: CanvasZoomMath.CanvasBounds,
        canvasWidth: Float,
        canvasHeight: Float
    ): List<CanvasStroke> {
        if (strokes.isEmpty() || canvasWidth <= 0f || canvasHeight <= 0f) {
            clearLoupeVisibleStrokesCache()
            return emptyList()
        }
        val normalizedHidden = if (hiddenLassoIds.isEmpty()) emptySet() else hiddenLassoIds
        val key = LoupeVisibleStrokesCacheKey(
            strokesVersion = strokesVersion,
            hiddenLassoIds = normalizedHidden,
            left = loupeBounds.left,
            top = loupeBounds.top,
            right = loupeBounds.right,
            bottom = loupeBounds.bottom,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )
        if (cachedLoupeVisibleStrokesKey == key) {
            return cachedLoupeVisibleStrokes
        }
        syncStrokeNormBoundsCacheIfNeeded()
        val hasHidden = normalizedHidden.isNotEmpty()
        val result = ArrayList<CanvasStroke>()
        for (stroke in strokes) {
            if (hasHidden && stroke.id in normalizedHidden) continue
            if (stroke.tool == BrushTool.SPOTLIGHT.name || stroke.tool == BrushTool.CUT_LASSO.name) continue
            val normBounds = strokeNormBoundsCache[stroke.id] ?: continue
            val pad = computeStrokeBoundsPaddingPx(stroke, canvasWidth)
            val minX = normBounds.minX * canvasWidth - pad
            val minY = normBounds.minY * canvasHeight - pad
            val maxX = normBounds.maxX * canvasWidth + pad
            val maxY = normBounds.maxY * canvasHeight + pad
            if (loupeBounds.intersects(minX, minY, maxX, maxY)) {
                result.add(stroke)
            }
        }
        cachedLoupeVisibleStrokesKey = if (hasHidden) {
            key.copy(hiddenLassoIds = normalizedHidden.toSet())
        } else {
            key
        }
        cachedLoupeVisibleStrokes = result
        totalLoupeVisibleFilterCallsForTest++
        return result
    }

    private fun shouldUseLoupeHdDryInkCache(
        visibleStrokes: List<CanvasStroke>,
        isLiveVectorStroke: Boolean
    ): Boolean {
        if (visibleStrokes.isEmpty()) return false
        if (isLiveVectorStroke) return true
        if (visibleStrokes.size > LOUPE_HD_CACHE_STROKE_THRESHOLD) return true
        var totalPoints = 0
        for (stroke in visibleStrokes) {
            val toolName = stroke.tool
            if (toolName == BrushTool.WATERCOLOR.name ||
                toolName == BrushTool.PENCIL.name ||
                toolName == BrushTool.SMUDGE.name
            ) {
                return true
            }
            totalPoints += stroke.points.size
            if (totalPoints > LOUPE_HD_CACHE_POINT_THRESHOLD) {
                return true
            }
        }
        return false
    }

    private fun clearLoupeHdWetInkCache(recycleBitmap: Boolean) {
        loupeLiveStrokeSession.reset()
        loupeHdWetInkKey = null
        loupeHdWetInkHasContent = false
        loupeHdWetInkLastPointCount = 0
        loupeHdWetInkLastPointsRef = null
        if (recycleBitmap) {
            loupeHdWetInkBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            loupeHdWetInkBitmap = null
            loupeHdWetInkCanvas = null
        } else {
            loupeHdWetInkCanvas?.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }
    }

    internal fun getLoupeHdSegmentedActiveBitmapCountForTest(): Int {
        var count = 0
        if (loupeHdSegmentScratchBitmap?.let { !it.isRecycled } == true) count++
        if (loupeHdCompositeBitmap?.let { !it.isRecycled } == true) count++
        if (loupeHdBackdropBitmap?.let { !it.isRecycled } == true) count++
        return count
    }

    private fun updateLoupeHdSegmentedPeakActiveForTest() {
        val active = getLoupeHdSegmentedActiveBitmapCountForTest()
        if (active > loupeHdSegmentedPeakActiveBitmapsForTest) {
            loupeHdSegmentedPeakActiveBitmapsForTest = active
        }
    }

    private fun recycleLoupeHdSegmentedBitmap(bmp: Bitmap?) {
        if (bmp != null && !bmp.isRecycled) {
            bmp.recycle()
            loupeHdSegmentedRecycledBitmapsForTest++
        }
    }

    private fun ensureLoupeHdSegmentScratchBuffer(bmpDim: Int): Pair<Bitmap, Canvas> {
        val existingBmp = loupeHdSegmentScratchBitmap
        val existingCvs = loupeHdSegmentScratchCanvas
        if (existingBmp != null &&
            existingCvs != null &&
            !existingBmp.isRecycled &&
            existingBmp.width == bmpDim &&
            existingBmp.height == bmpDim
        ) {
            return existingBmp to existingCvs
        }
        recycleLoupeHdSegmentedBitmap(existingBmp)
        val created = Bitmap.createBitmap(bmpDim, bmpDim, Bitmap.Config.ARGB_8888)
        val createdCanvas = Canvas(created)
        loupeHdSegmentScratchBitmap = created
        loupeHdSegmentScratchCanvas = createdCanvas
        loupeHdSegmentedAllocatedBitmapsForTest++
        updateLoupeHdSegmentedPeakActiveForTest()
        return created to createdCanvas
    }

    private fun ensureLoupeHdCompositeBuffer(bmpDim: Int): Pair<Bitmap, Canvas> {
        val existingBmp = loupeHdCompositeBitmap
        val existingCvs = loupeHdCompositeCanvas
        if (existingBmp != null &&
            existingCvs != null &&
            !existingBmp.isRecycled &&
            existingBmp.width == bmpDim &&
            existingBmp.height == bmpDim
        ) {
            return existingBmp to existingCvs
        }
        recycleLoupeHdSegmentedBitmap(existingBmp)
        val created = Bitmap.createBitmap(bmpDim, bmpDim, Bitmap.Config.ARGB_8888)
        val createdCanvas = Canvas(created)
        loupeHdCompositeBitmap = created
        loupeHdCompositeCanvas = createdCanvas
        loupeHdCompositeCacheKey = null
        loupeHdSegmentedAllocatedBitmapsForTest++
        updateLoupeHdSegmentedPeakActiveForTest()
        return created to createdCanvas
    }

    private fun ensureLoupeHdBackdropBuffer(bmpDim: Int): Pair<Bitmap, Canvas> {
        val existingBmp = loupeHdBackdropBitmap
        val existingCvs = loupeHdBackdropCanvas
        if (existingBmp != null &&
            existingCvs != null &&
            !existingBmp.isRecycled &&
            existingBmp.width == bmpDim &&
            existingBmp.height == bmpDim
        ) {
            return existingBmp to existingCvs
        }
        recycleLoupeHdSegmentedBitmap(existingBmp)
        val created = Bitmap.createBitmap(bmpDim, bmpDim, Bitmap.Config.ARGB_8888)
        val createdCanvas = Canvas(created)
        loupeHdBackdropBitmap = created
        loupeHdBackdropCanvas = createdCanvas
        loupeHdSegmentedAllocatedBitmapsForTest++
        updateLoupeHdSegmentedPeakActiveForTest()
        return created to createdCanvas
    }

    private fun clearLoupeHdSegmentedBuffers() {
        recycleLoupeHdSegmentedBitmap(loupeHdSegmentScratchBitmap)
        loupeHdSegmentScratchBitmap = null
        loupeHdSegmentScratchCanvas = null
        recycleLoupeHdSegmentedBitmap(loupeHdCompositeBitmap)
        loupeHdCompositeBitmap = null
        loupeHdCompositeCanvas = null
        loupeHdCompositeCacheKey = null
        recycleLoupeHdSegmentedBitmap(loupeHdBackdropBitmap)
        loupeHdBackdropBitmap = null
        loupeHdBackdropCanvas = null
    }

    private fun invalidateLoupeSmudgeBaseCacheKey() {
        loupeSmudgeBaseCacheKey = null
    }

    private fun clearLoupeSmudgeBaseCache() {
        loupeSmudgeBaseBitmap?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        loupeSmudgeBaseBitmap = null
        loupeSmudgeBaseCanvas = null
        loupeSmudgeBaseCacheKey = null
    }

    private fun clearLoupeHdDryInkCache() {
        loupeHdDryInkBitmap?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        loupeHdDryInkBitmap = null
        loupeHdDryInkCanvas = null
        loupeHdCacheKey = null
        clearLoupeSmudgeBaseCache()
        clearLoupeHdSegmentedBuffers()
        clearLoupeVisibleStrokesCache()
        clearLoupeHdWetInkCache(recycleBitmap = true)
    }

    private fun renderLoupeHdLiveStroke(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        loupeRadius: Float,
        focusCanvasX: Float,
        focusCanvasY: Float,
        effectiveScale: Float
    ) {
        val livePts = smartShapePoints ?: activePoints
        if (livePts.isEmpty()) return
        val sourceInkBitmap = if (activeDrawingTool == BrushTool.SMUDGE) {
            rebuildDryInkIfNeeded()
            resolveSmudgeSourceBitmapForWetInk().also {
                lastLoupeLiveSmudgeSourceBitmapForTest = it
            }
        } else {
            dryInkBitmap
        }
        val rawDim = ceil(loupeRadius * 2f).toInt().coerceAtLeast(1)
        val bmpDim = rawDim.coerceAtMost(LOUPE_HD_CACHE_MAX_DIM)
        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        val currentPaperDarkMode = PaperRenderer.isDarkColor(currentPaperBaseColor)
        val patternId = if (activeDrawingTool == BrushTool.ROLLER) {
            activeRollerPatternId ?: RollerPatternSelection.current.id
        } else {
            null
        }
        val desiredKey = LoupeHdWetInkKey(
            bitmapSize = bmpDim,
            focusCanvasX = focusCanvasX,
            focusCanvasY = focusCanvasY,
            loupeRadius = loupeRadius,
            effectiveScale = effectiveScale,
            canvasWidth = wF,
            canvasHeight = hF,
            tool = activeDrawingTool,
            colorArgb = activeColorArgb,
            isSoftEraser = eraserSoftness == EraserSoftness.SOFT,
            isSmartShape = smartShapeApplied,
            patternId = patternId,
            paperGrainEnabled = paperGrainEnabled,
            paperDarkMode = currentPaperDarkMode
        )

        val existingBmp = loupeHdWetInkBitmap
        val targetBmp = if (existingBmp != null &&
            !existingBmp.isRecycled &&
            existingBmp.width == bmpDim &&
            existingBmp.height == bmpDim
        ) {
            existingBmp
        } else {
            existingBmp?.let { if (!it.isRecycled) it.recycle() }
            val created = Bitmap.createBitmap(bmpDim, bmpDim, Bitmap.Config.ARGB_8888)
            loupeHdWetInkBitmap = created
            loupeHdWetInkCanvas = Canvas(created)
            loupeHdWetInkKey = null
            created
        }
        val wetCanvas = loupeHdWetInkCanvas ?: Canvas(targetBmp).also { loupeHdWetInkCanvas = it }

        val needsFullRebuild = !loupeLiveStrokeSession.isActive ||
            loupeHdWetInkKey != desiredKey ||
            (smartShapeApplied && loupeHdWetInkLastPointsRef !== livePts) ||
            livePts.size < loupeHdWetInkLastPointCount

        val bmpToScreenRatio = bmpDim.toFloat() / (loupeRadius * 2f).coerceAtLeast(1f)
        if (needsFullRebuild) {
            wetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            wetCanvas.save()
            try {
                wetCanvas.translate(bmpDim * 0.5f, bmpDim * 0.5f)
                wetCanvas.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
                wetCanvas.translate(-focusCanvasX, -focusCanvasY)
                loupeLiveStrokeSession.rebuildFull(
                    wetCanvas = wetCanvas,
                    tool = activeDrawingTool,
                    colorArgb = activeColorArgb,
                    baseSize = activeDrawingTool.defaultSize,
                    opacity = 1f,
                    isSmartShape = smartShapeApplied,
                    width = wF,
                    height = hF,
                    points = livePts,
                    sourceInkBitmap = sourceInkBitmap,
                    strokeSeed = activeStrokeId?.hashCode() ?: "wet_live".hashCode(),
                    isSoftEraser = eraserSoftness == EraserSoftness.SOFT,
                    patternId = patternId,
                    paperGrainEnabled = paperGrainEnabled,
                    paperBaseColorArgb = currentPaperBaseColor
                )
            } finally {
                wetCanvas.restore()
            }
            loupeHdWetInkKey = desiredKey
            loupeHdWetInkHasContent = true
            loupeHdWetInkLastPointCount = livePts.size
            loupeHdWetInkLastPointsRef = livePts
            totalLoupeLiveStrokeRebuildsForTest++
        } else if (livePts.size > loupeHdWetInkLastPointCount) {
            wetCanvas.save()
            try {
                wetCanvas.translate(bmpDim * 0.5f, bmpDim * 0.5f)
                wetCanvas.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
                wetCanvas.translate(-focusCanvasX, -focusCanvasY)
                loupeLiveStrokeSession.appendPoints(
                    wetCanvas = wetCanvas,
                    rawPoints = livePts,
                    sourceInkBitmap = sourceInkBitmap,
                    includeTail = smartShapeApplied
                )
            } finally {
                wetCanvas.restore()
            }
            loupeHdWetInkHasContent = true
            loupeHdWetInkLastPointCount = livePts.size
            loupeHdWetInkLastPointsRef = livePts
            totalLoupeLiveStrokeAppendsForTest++
        }

        val halfSpan = loupeRadius / effectiveScale
        loupeHdDestRect.set(
            focusCanvasX - halfSpan,
            focusCanvasY - halfSpan,
            focusCanvasX + halfSpan,
            focusCanvasY + halfSpan
        )
        val includeTail = !smartShapeApplied
        if (activeDrawingTool == BrushTool.ERASER) {
            if (loupeHdWetInkHasContent && !targetBmp.isRecycled) {
                canvas.drawBitmap(targetBmp, null, loupeHdDestRect, eraserDstOutPaint)
            }
            if (includeTail) {
                loupeLiveStrokeSession.drawLiveTailPreview(canvas, livePts, wF, hF, sourceInkBitmap)
            }
        } else if (loupeLiveStrokeSession.usesUnifiedTranslucentComposite()) {
            val layerSaveCount = loupeLiveStrokeSession.saveUnifiedTranslucentLayer(
                canvas = canvas,
                bounds = loupeHdDestRect,
                layerPaint = loupeHdWatercolorLayerPaint,
                paperBaseColorOverride = currentPaperBaseColor
            )
            try {
                if (loupeHdWetInkHasContent && !targetBmp.isRecycled) {
                    loupeHdWetCompositePaint.alpha = 255
                    canvas.drawBitmap(targetBmp, null, loupeHdDestRect, loupeHdWetCompositePaint)
                }
                if (includeTail) {
                    loupeLiveStrokeSession.drawLiveTailPreview(
                        canvas = canvas,
                        rawPoints = livePts,
                        viewWidth = wF,
                        viewHeight = hF,
                        sourceInkBitmap = sourceInkBitmap,
                        applyCompositeAlpha = false
                    )
                }
            } finally {
                canvas.restoreToCount(layerSaveCount)
            }
        } else {
            if (loupeHdWetInkHasContent && !targetBmp.isRecycled) {
                loupeHdWetCompositePaint.alpha = loupeLiveStrokeSession.compositeAlpha
                canvas.drawBitmap(targetBmp, null, loupeHdDestRect, loupeHdWetCompositePaint)
            }
            if (includeTail) {
                loupeLiveStrokeSession.drawLiveTailPreview(
                    canvas = canvas,
                    rawPoints = livePts,
                    viewWidth = wF,
                    viewHeight = hF,
                    sourceInkBitmap = sourceInkBitmap,
                    applyCompositeAlpha = true
                )
            }
            if (activeDrawingTool == BrushTool.FOUNTAIN_PEN && livePts.size == 1 && includeTail) {
                val p0 = livePts[0]
                val vScale = (wF / 1000f).coerceAtLeast(0.001f)
                val baseRadius = (BrushTool.FOUNTAIN_PEN.defaultSize * vScale * 0.55f).coerceAtLeast(1.1f)
                val dotRadius = (baseRadius * (0.48f + p0.pressure.coerceIn(0.05f, 1.5f) * 0.42f)).coerceAtLeast(1.1f)
                instantDotPreviewPaint.color = activeColorArgb.toInt()
                canvas.drawCircle(p0.x * wF, p0.y * hF, dotRadius, instantDotPreviewPaint)
            }
        }
    }

    private fun hasHiddenLassoBeforeStroke(
        targetStrokeId: String,
        hiddenLassoIds: Set<String>
    ): Boolean {
        if (hiddenLassoIds.isEmpty()) return false
        for (s in strokes) {
            if (s.id == targetStrokeId) return false
            if (s.id in hiddenLassoIds) return true
        }
        return false
    }

    private fun hasRenderableStrokesAfter(
        cutoffIndexInclusive: Int,
        hiddenLassoIds: Set<String>
    ): Boolean {
        for (i in (cutoffIndexInclusive + 1) until strokes.size) {
            val s = strokes[i]
            if (hiddenLassoIds.isNotEmpty() && s.id in hiddenLassoIds) continue
            if (s.tool == BrushTool.SPOTLIGHT.name || s.tool == BrushTool.CUT_LASSO.name) continue
            return true
        }
        return false
    }

    private fun getOrBuildLoupeSmudgeBaseBitmap(
        cutoffIndexInclusive: Int,
        cutoffStrokeId: String,
        hiddenLassoIds: Set<String>,
        currentPaperBaseColor: Int,
        compositeWatercolors: Boolean
    ): Bitmap? {
        val dryBmp = dryInkBitmap
        val bmpW = (dryBmp?.takeIf { !it.isRecycled }?.width ?: width).coerceAtLeast(1)
        val bmpH = (dryBmp?.takeIf { !it.isRecycled }?.height ?: height).coerceAtLeast(1)
        val currentPaperDarkMode = PaperRenderer.isDarkColor(currentPaperBaseColor)
        val basePhotos = if (compositeWatercolors) getVisibleBasePhotosForComposite() else emptyList()
        val desiredKey = LoupeSmudgeBaseCacheKey(
            bitmapWidth = bmpW,
            bitmapHeight = bmpH,
            strokesVersion = strokesVersion,
            cutoffStrokeId = cutoffStrokeId,
            cutoffIndex = cutoffIndexInclusive,
            compositeWatercolors = compositeWatercolors,
            hiddenLassoIds = if (hiddenLassoIds.isEmpty()) emptySet() else hiddenLassoIds.toSet(),
            paperGrainEnabled = paperGrainEnabled,
            paperDarkMode = currentPaperDarkMode,
            paperTemplate = if (compositeWatercolors) paperTemplate else PaperTemplate.PURE_WHITE,
            pageBackgroundArgb = if (compositeWatercolors) pageBackgroundArgb else null,
            isSpreadGutter = if (compositeWatercolors) isSpreadGutter else false,
            visibleBasePhotos = if (basePhotos.isEmpty()) emptyList() else basePhotos.toList(),
            photoBitmapCacheVersion = if (compositeWatercolors) photoBitmapCacheVersion else 0
        )
        val existingBmp = loupeSmudgeBaseBitmap
        if (loupeSmudgeBaseCacheKey == desiredKey &&
            existingBmp != null &&
            !existingBmp.isRecycled
        ) {
            return existingBmp
        }

        val targetBmp = if (existingBmp != null &&
            !existingBmp.isRecycled &&
            existingBmp.width == bmpW &&
            existingBmp.height == bmpH
        ) {
            existingBmp
        } else {
            existingBmp?.let { if (!it.isRecycled) it.recycle() }
            val created = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            loupeSmudgeBaseBitmap = created
            loupeSmudgeBaseCanvas = Canvas(created)
            created
        }
        val targetCanvas = loupeSmudgeBaseCanvas ?: Canvas(targetBmp).also { loupeSmudgeBaseCanvas = it }
        val cW = bmpW.toFloat()
        val cH = bmpH.toFloat()

        if (!compositeWatercolors) {
            targetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            val end = cutoffIndexInclusive.coerceAtMost(strokes.lastIndex)
            for (i in 0..end) {
                val stroke = strokes[i]
                if (hiddenLassoIds.isNotEmpty() && stroke.id in hiddenLassoIds) continue
                if (stroke.tool == BrushTool.SPOTLIGHT.name || stroke.tool == BrushTool.CUT_LASSO.name) continue
                StrokeRenderer.renderStroke(
                    canvas = targetCanvas,
                    stroke = stroke,
                    width = cW,
                    height = cH,
                    sourceInkBitmap = targetBmp,
                    paperGrainEnabled = paperGrainEnabled,
                    paperBaseColorArgb = currentPaperBaseColor
                )
            }
        } else {
            drawCleanBackdropOnto(targetCanvas, cW, cH)
            val segBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            try {
                val segCvs = Canvas(segBmp)
                var segIsOpticalMultiply = false
                var segHasContent = false
                var hasCommittedSegments = false

                fun flushSegIntoTarget() {
                    if (!segHasContent || segBmp.isRecycled) return
                    val paint = if (segIsOpticalMultiply) {
                        StrokeRenderer.configureOpticalMultiplyCompositePaint(
                            paint = dryInkWatercolorCompositePaint,
                            alpha = 255,
                            paperBaseColorArgb = currentPaperBaseColor
                        )
                    } else {
                        null
                    }
                    targetCanvas.drawBitmap(segBmp, 0f, 0f, paint)
                    segCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    segHasContent = false
                    hasCommittedSegments = true
                }

                val end = cutoffIndexInclusive.coerceAtMost(strokes.lastIndex)
                for (i in 0..end) {
                    val stroke = strokes[i]
                    if (hiddenLassoIds.isNotEmpty() && stroke.id in hiddenLassoIds) continue
                    val tool = BrushTool.entries.firstOrNull { it.name == stroke.tool } ?: BrushTool.FOUNTAIN_PEN
                    if (tool == BrushTool.SPOTLIGHT || tool == BrushTool.CUT_LASSO) continue

                    if (tool == BrushTool.ERASER) {
                        if (!hasCommittedSegments && segHasContent) {
                            StrokeRenderer.renderStroke(
                                canvas = segCvs,
                                stroke = stroke,
                                width = cW,
                                height = cH,
                                sourceInkBitmap = segBmp,
                                paperGrainEnabled = paperGrainEnabled,
                                paperBaseColorArgb = currentPaperBaseColor
                            )
                        } else {
                            flushSegIntoTarget()
                            if (hasCommittedSegments) {
                                segCvs.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
                                StrokeRenderer.renderStroke(
                                    canvas = segCvs,
                                    stroke = stroke,
                                    width = cW,
                                    height = cH,
                                    sourceInkBitmap = segBmp,
                                    paperGrainEnabled = paperGrainEnabled,
                                    paperBaseColorArgb = currentPaperBaseColor
                                )
                                val cachedPaper = paperBitmap
                                if (basePhotos.isEmpty() &&
                                    cachedPaper != null &&
                                    !cachedPaper.isRecycled &&
                                    !paperDirty &&
                                    cachedPaper.width == segBmp.width &&
                                    cachedPaper.height == segBmp.height
                                ) {
                                    segCvs.drawBitmap(cachedPaper, 0f, 0f, dryInkEraserRestoreSrcOutPaint)
                                } else {
                                    val saveCount = segCvs.saveLayer(0f, 0f, cW, cH, dryInkEraserRestoreSrcOutPaint)
                                    drawCleanBackdropOnto(segCvs, cW, cH)
                                    segCvs.restoreToCount(saveCount)
                                }
                                targetCanvas.drawBitmap(segBmp, 0f, 0f, null)
                                segCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                            }
                        }
                        continue
                    }

                    if (tool == BrushTool.SMUDGE) {
                        when (
                            StrokeRenderer.resolveSegmentedSmudgeTargetMode(
                                hasCommittedSegments = hasCommittedSegments,
                                activeSegmentHasContent = segHasContent,
                                activeSegmentIsOpticalMultiply = segIsOpticalMultiply
                            )
                        ) {
                            StrokeRenderer.SmudgeTargetMode.ACTIVE_OPTICAL_MULTIPLY_SEGMENT -> {
                                StrokeRenderer.renderStroke(
                                    canvas = segCvs,
                                    stroke = stroke,
                                    width = cW,
                                    height = cH,
                                    sourceInkBitmap = segBmp,
                                    paperGrainEnabled = paperGrainEnabled,
                                    paperBaseColorArgb = currentPaperBaseColor
                                )
                                segHasContent = true
                            }
                            StrokeRenderer.SmudgeTargetMode.FLUSH_AND_SMUDGE_FLATTENED_COMPOSITE -> {
                                flushSegIntoTarget()
                                StrokeRenderer.renderStroke(
                                    canvas = targetCanvas,
                                    stroke = stroke,
                                    width = cW,
                                    height = cH,
                                    sourceInkBitmap = targetBmp,
                                    paperGrainEnabled = paperGrainEnabled,
                                    paperBaseColorArgb = currentPaperBaseColor
                                )
                                hasCommittedSegments = true
                            }
                        }
                        continue
                    }

                    val isOpticalMultiply = StrokeRenderer.usesOpticalMultiplyComposite(tool)
                    if (segHasContent && segIsOpticalMultiply != isOpticalMultiply) {
                        flushSegIntoTarget()
                    }
                    segIsOpticalMultiply = isOpticalMultiply
                    StrokeRenderer.renderStroke(
                        canvas = segCvs,
                        stroke = stroke,
                        width = cW,
                        height = cH,
                        sourceInkBitmap = segBmp,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                    segHasContent = true
                }
                flushSegIntoTarget()
            } finally {
                if (!segBmp.isRecycled) segBmp.recycle()
            }
        }

        loupeSmudgeBaseCacheKey = desiredKey
        totalLoupeSmudgeBaseRebuildsForTest++
        return targetBmp
    }

    private fun drawCroppedDryInkBaseForLoupe(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        loupeViewportBounds: CanvasZoomMath.CanvasBounds,
        currentPaperBaseColor: Int,
        compositeWatercolors: Boolean,
        isLiveEraser: Boolean = false,
        loupeRadius: Float = 0f,
        focusCanvasX: Float = 0f,
        focusCanvasY: Float = 0f,
        effectiveScale: Float = 1f,
        cutoffStrokeId: String? = null,
        hiddenLassoIds: Set<String> = emptySet(),
        useLiveSmudgeWorkspace: Boolean = false
    ) {
        rebuildDryInkIfNeeded()
        fun drawCroppedBitmap(bmp: Bitmap, paint: Paint?) {
            if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0 || wF <= 0f || hF <= 0f) return
            val scaleX = bmp.width / wF
            val scaleY = bmp.height / hF
            val srcLeft = kotlin.math.floor(loupeViewportBounds.left * scaleX).toInt().coerceIn(0, bmp.width)
            val srcTop = kotlin.math.floor(loupeViewportBounds.top * scaleY).toInt().coerceIn(0, bmp.height)
            val srcRight = ceil(loupeViewportBounds.right * scaleX).toInt().coerceIn(srcLeft, bmp.width)
            val srcBottom = ceil(loupeViewportBounds.bottom * scaleY).toInt().coerceIn(srcTop, bmp.height)
            if (srcRight <= srcLeft || srcBottom <= srcTop) return
            loupeHdSmudgeSrcRect.set(srcLeft, srcTop, srcRight, srcBottom)
            loupeHdSmudgeDstRect.set(
                srcLeft / scaleX,
                srcTop / scaleY,
                srcRight / scaleX,
                srcBottom / scaleY
            )
            if (isLiveEraser) {
                val saveCount = canvas.saveLayer(loupeHdLayerRect, paint)
                canvas.drawBitmap(bmp, loupeHdSmudgeSrcRect, loupeHdSmudgeDstRect, null)
                renderLoupeHdLiveStroke(
                    canvas = canvas,
                    wF = wF,
                    hF = hF,
                    loupeRadius = loupeRadius,
                    focusCanvasX = focusCanvasX,
                    focusCanvasY = focusCanvasY,
                    effectiveScale = effectiveScale
                )
                canvas.restoreToCount(saveCount)
            } else {
                canvas.drawBitmap(bmp, loupeHdSmudgeSrcRect, loupeHdSmudgeDstRect, paint)
            }
        }

        if (cutoffStrokeId != null) {
            val cutoffIndex = strokes.indexOfLast { it.id == cutoffStrokeId }
            if (cutoffIndex >= 0 && hasRenderableStrokesAfter(cutoffIndex, hiddenLassoIds)) {
                val truncatedBmp = getOrBuildLoupeSmudgeBaseBitmap(
                    cutoffIndexInclusive = cutoffIndex,
                    cutoffStrokeId = cutoffStrokeId,
                    hiddenLassoIds = hiddenLassoIds,
                    currentPaperBaseColor = currentPaperBaseColor,
                    compositeWatercolors = compositeWatercolors
                )
                if (truncatedBmp != null) {
                    drawCroppedBitmap(truncatedBmp, null)
                    return
                }
            }
        }

        if (compositeWatercolors && flattenedCompositeActive) {
            val useWetForFlat = useLiveSmudgeWorkspace &&
                liveSmudgeWorkspaceSeeded &&
                liveSmudgeTargetLayer == LiveSmudgeTargetLayer.FLATTENED_COMPOSITE
            val flatTarget = if (useWetForFlat) wetInkBitmap else flattenedCompositeBitmap
            if (flattenedHasCommittedSegments || useWetForFlat) {
                flatTarget?.let { flatBmp ->
                    drawCroppedBitmap(flatBmp, null)
                }
            }
            val useWetForSeg = useLiveSmudgeWorkspace &&
                liveSmudgeWorkspaceSeeded &&
                liveSmudgeTargetLayer == LiveSmudgeTargetLayer.ACTIVE_OPTICAL_MULTIPLY_SEGMENT
            val segTarget = if (useWetForSeg) wetInkBitmap else activeSegmentBitmap
            if (activeSegmentHasContent || useWetForSeg) {
                segTarget?.let { segBmp ->
                    val paint = if (activeSegmentIsOpticalMultiply) {
                        StrokeRenderer.configureOpticalMultiplyCompositePaint(
                            paint = loupeHdWatercolorLayerPaint,
                            alpha = 255,
                            paperBaseColorArgb = currentPaperBaseColor
                        )
                    } else {
                        null
                    }
                    drawCroppedBitmap(segBmp, paint)
                }
            }
            return
        }
        val dryTarget = if (useLiveSmudgeWorkspace &&
            liveSmudgeWorkspaceSeeded &&
            liveSmudgeTargetLayer == LiveSmudgeTargetLayer.DRY_INK
        ) {
            wetInkBitmap
        } else {
            dryInkBitmap
        }
        dryTarget?.let { bmp ->
            drawCroppedBitmap(bmp, null)
        }
    }

    private fun getVisibleLoupePhotos(
        wF: Float,
        hF: Float,
        loupeViewportBounds: CanvasZoomMath.CanvasBounds
    ): List<CollagePhotoItem> {
        if (photos.isEmpty()) return emptyList()
        return photos.filter { item ->
            if (item.id in selectedLassoPhotoIds) return@filter false
            val geom = CollagePhotoRenderer.computePhotoGeometry(item, wF, hF)
            val maxHalfW = maxOf(abs(geom.outerRect.left), abs(geom.outerRect.right))
            val maxHalfH = maxOf(abs(geom.outerRect.top), abs(geom.outerRect.bottom))
            val boundRadius = hypot(maxHalfW, maxHalfH) + geom.border * 2f
            loupeViewportBounds.intersects(
                geom.cx - boundRadius,
                geom.cy - boundRadius,
                geom.cx + boundRadius,
                geom.cy + boundRadius
            )
        }
    }

    private fun renderLoupeBackdropInto(
        targetCanvas: Canvas,
        bmpDim: Int,
        bmpToScreenRatio: Float,
        focusCanvasX: Float,
        focusCanvasY: Float,
        effectiveScale: Float,
        wF: Float,
        hF: Float,
        visiblePhotos: List<CollagePhotoItem>
    ) {
        targetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        targetCanvas.save()
        targetCanvas.translate(bmpDim * 0.5f, bmpDim * 0.5f)
        targetCanvas.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
        targetCanvas.translate(-focusCanvasX, -focusCanvasY)
        PaperRenderer.drawPaperBackground(
            canvas = targetCanvas,
            width = wF,
            height = hF,
            template = paperTemplate,
            grainEnabled = paperGrainEnabled,
            isSpreadGutter = isSpreadGutter,
            customTintArgb = pageBackgroundArgb
        )
        if (visiblePhotos.isNotEmpty()) {
            drawPhotosLayer(targetCanvas, wF, hF, visiblePhotos)
        }
        targetCanvas.restore()
    }

    private fun renderStrokesIntoLoupeHdComposite(
        strokesToRender: List<CanvasStroke>,
        bmpDim: Int,
        loupeRadius: Float,
        focusCanvasX: Float,
        focusCanvasY: Float,
        effectiveScale: Float,
        wF: Float,
        hF: Float,
        visiblePhotos: List<CollagePhotoItem>,
        currentPaperBaseColor: Int,
        smudgeBaseBounds: CanvasZoomMath.CanvasBounds? = null,
        smudgeCutoffStrokeId: String? = null,
        hiddenLassoIds: Set<String> = emptySet()
    ): Bitmap {
        val bmpToScreenRatio = bmpDim.toFloat() / (loupeRadius * 2f).coerceAtLeast(1f)
        val hasDryEraser = strokesToRender.any { it.tool == BrushTool.ERASER.name }
        val (compositeBmp, compositeCvs) = ensureLoupeHdCompositeBuffer(bmpDim)
        val (scratchBmp, scratchCvs) = ensureLoupeHdSegmentScratchBuffer(bmpDim)

        val backdropBmp = if (hasDryEraser) {
            val (bdBmp, bdCvs) = ensureLoupeHdBackdropBuffer(bmpDim)
            renderLoupeBackdropInto(
                targetCanvas = bdCvs,
                bmpDim = bmpDim,
                bmpToScreenRatio = bmpToScreenRatio,
                focusCanvasX = focusCanvasX,
                focusCanvasY = focusCanvasY,
                effectiveScale = effectiveScale,
                wF = wF,
                hF = hF,
                visiblePhotos = visiblePhotos
            )
            compositeCvs.drawBitmap(bdBmp, 0f, 0f, checkpointRestorePaint)
            bdBmp
        } else {
            renderLoupeBackdropInto(
                targetCanvas = compositeCvs,
                bmpDim = bmpDim,
                bmpToScreenRatio = bmpToScreenRatio,
                focusCanvasX = focusCanvasX,
                focusCanvasY = focusCanvasY,
                effectiveScale = effectiveScale,
                wF = wF,
                hF = hF,
                visiblePhotos = visiblePhotos
            )
            null
        }

        if (smudgeBaseBounds != null) {
            compositeCvs.save()
            compositeCvs.translate(bmpDim * 0.5f, bmpDim * 0.5f)
            compositeCvs.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
            compositeCvs.translate(-focusCanvasX, -focusCanvasY)
            drawCroppedDryInkBaseForLoupe(
                canvas = compositeCvs,
                wF = wF,
                hF = hF,
                loupeViewportBounds = smudgeBaseBounds,
                currentPaperBaseColor = currentPaperBaseColor,
                compositeWatercolors = true,
                isLiveEraser = false,
                cutoffStrokeId = smudgeCutoffStrokeId,
                hiddenLassoIds = hiddenLassoIds
            )
            compositeCvs.restore()
        }

        scratchCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        var currentSegmentIsOpticalMultiply = false
        var segmentHasContent = false
        var hasCompositedAnyInk = smudgeBaseBounds != null

        fun flushScratchSegment() {
            if (!segmentHasContent || scratchBmp.isRecycled) return
            val paint = if (currentSegmentIsOpticalMultiply) {
                StrokeRenderer.configureOpticalMultiplyCompositePaint(
                    paint = loupeHdWatercolorLayerPaint,
                    alpha = 255,
                    paperBaseColorArgb = currentPaperBaseColor
                )
            } else {
                null
            }
            compositeCvs.drawBitmap(scratchBmp, 0f, 0f, paint)
            scratchCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            segmentHasContent = false
            hasCompositedAnyInk = true
        }

        for (stroke in strokesToRender) {
            val tool = BrushTool.entries.firstOrNull { it.name == stroke.tool } ?: BrushTool.FOUNTAIN_PEN
            if (tool == BrushTool.SPOTLIGHT || tool == BrushTool.CUT_LASSO) continue
            if (tool == BrushTool.ERASER) {
                if (!hasCompositedAnyInk && segmentHasContent) {
                    scratchCvs.save()
                    scratchCvs.translate(bmpDim * 0.5f, bmpDim * 0.5f)
                    scratchCvs.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
                    scratchCvs.translate(-focusCanvasX, -focusCanvasY)
                    StrokeRenderer.renderStroke(
                        canvas = scratchCvs,
                        stroke = stroke,
                        width = wF,
                        height = hF,
                        sourceInkBitmap = scratchBmp,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                    scratchCvs.restore()
                } else {
                    flushScratchSegment()
                    if (backdropBmp != null && !backdropBmp.isRecycled && hasCompositedAnyInk) {
                        // Reuse the single scratch buffer as an exact hard/soft eraser restore mask:
                        // 1. Fill opaque (Da = 1), 2. CLEAR with eraser stroke (Da = 1 - e),
                        // 3. SRC_OUT clean backdrop -> (C_bg * e, e), 4. SRC_OVER onto compositeCvs.
                        scratchCvs.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
                        scratchCvs.save()
                        scratchCvs.translate(bmpDim * 0.5f, bmpDim * 0.5f)
                        scratchCvs.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
                        scratchCvs.translate(-focusCanvasX, -focusCanvasY)
                        StrokeRenderer.renderStroke(
                            canvas = scratchCvs,
                            stroke = stroke,
                            width = wF,
                            height = hF,
                            sourceInkBitmap = scratchBmp,
                            paperGrainEnabled = paperGrainEnabled,
                            paperBaseColorArgb = currentPaperBaseColor
                        )
                        scratchCvs.restore()
                        scratchCvs.drawBitmap(backdropBmp, 0f, 0f, dryInkEraserRestoreSrcOutPaint)
                        compositeCvs.drawBitmap(scratchBmp, 0f, 0f, null)
                        scratchCvs.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    }
                }
                continue
            }

            val isOpticalMultiply = StrokeRenderer.usesOpticalMultiplyComposite(tool)
            if (segmentHasContent && currentSegmentIsOpticalMultiply != isOpticalMultiply) {
                flushScratchSegment()
            }
            currentSegmentIsOpticalMultiply = isOpticalMultiply

            scratchCvs.save()
            scratchCvs.translate(bmpDim * 0.5f, bmpDim * 0.5f)
            scratchCvs.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
            scratchCvs.translate(-focusCanvasX, -focusCanvasY)
            StrokeRenderer.renderStroke(
                canvas = scratchCvs,
                stroke = stroke,
                width = wF,
                height = hF,
                sourceInkBitmap = dryInkBitmap,
                paperGrainEnabled = paperGrainEnabled,
                paperBaseColorArgb = currentPaperBaseColor
            )
            scratchCvs.restore()
            segmentHasContent = true
        }

        flushScratchSegment()
        return compositeBmp
    }

    private fun drawLoupeHdCompositeBitmap(
        canvas: Canvas,
        compositeBmp: Bitmap,
        wF: Float,
        hF: Float,
        loupeRadius: Float,
        focusCanvasX: Float,
        focusCanvasY: Float,
        effectiveScale: Float,
        isLiveEraser: Boolean
    ) {
        if (compositeBmp.isRecycled) return
        val halfSpan = loupeRadius / effectiveScale
        loupeHdDestRect.set(
            focusCanvasX - halfSpan,
            focusCanvasY - halfSpan,
            focusCanvasX + halfSpan,
            focusCanvasY + halfSpan
        )
        if (isLiveEraser) {
            // Underlying canvas already has clean vector paper + visible photos:
            // punching compositeBmp inside saveLayer with live DST_OUT eraser restores
            // the clean backdrop seamlessly without mutating the cached composite buffer.
            val segSave = canvas.saveLayer(loupeHdLayerRect, null)
            canvas.drawBitmap(compositeBmp, null, loupeHdDestRect, null)
            renderLoupeHdLiveStroke(
                canvas = canvas,
                wF = wF,
                hF = hF,
                loupeRadius = loupeRadius,
                focusCanvasX = focusCanvasX,
                focusCanvasY = focusCanvasY,
                effectiveScale = effectiveScale
            )
            canvas.restoreToCount(segSave)
        } else {
            canvas.drawBitmap(compositeBmp, null, loupeHdDestRect, null)
        }
    }

    private fun renderLoupeSegmentedWatercolorStrokes(
        canvas: Canvas,
        strokesToRender: List<CanvasStroke>,
        wF: Float,
        hF: Float,
        loupeRadius: Float,
        focusCanvasX: Float,
        focusCanvasY: Float,
        effectiveScale: Float,
        visiblePhotos: List<CollagePhotoItem>,
        currentPaperBaseColor: Int,
        isLiveEraser: Boolean,
        smudgeBaseBounds: CanvasZoomMath.CanvasBounds? = null,
        smudgeCutoffStrokeId: String? = null,
        hiddenLassoIds: Set<String> = emptySet()
    ) {
        if (strokesToRender.isEmpty()) return
        val hasDryEraser = strokesToRender.any { it.tool == BrushTool.ERASER.name }
        if (!hasDryEraser && !isLiveEraser) {
            // Fast path: no eraser after watercolor -> composite each contiguous blend run directly
            // with zero offscreen bitmap allocation.
            var i = 0
            while (i < strokesToRender.size) {
                val isOpticalMultiply = StrokeRenderer.usesOpticalMultiplyComposite(strokesToRender[i].tool)
                var end = i + 1
                while (end < strokesToRender.size &&
                    StrokeRenderer.usesOpticalMultiplyComposite(strokesToRender[end].tool) == isOpticalMultiply
                ) {
                    end++
                }
                if (isOpticalMultiply) {
                    for (k in i until end) {
                        StrokeRenderer.renderStroke(
                            canvas = canvas,
                            stroke = strokesToRender[k],
                            width = wF,
                            height = hF,
                            sourceInkBitmap = dryInkBitmap,
                            paperGrainEnabled = paperGrainEnabled,
                            paperBaseColorArgb = currentPaperBaseColor
                        )
                    }
                } else {
                    val segSave = canvas.saveLayer(loupeHdLayerRect, null)
                    for (k in i until end) {
                        StrokeRenderer.renderStroke(
                            canvas = canvas,
                            stroke = strokesToRender[k],
                            width = wF,
                            height = hF,
                            sourceInkBitmap = dryInkBitmap,
                            paperGrainEnabled = paperGrainEnabled,
                            paperBaseColorArgb = currentPaperBaseColor
                        )
                    }
                    canvas.restoreToCount(segSave)
                }
                i = end
            }
            return
        }

        // Eraser-safe path: reuse the constant-size loupe composite, scratch, and backdrop buffers
        // instead of allocating and recycling per-segment temporary bitmaps every frame.
        val rawDim = ceil(loupeRadius * 2f).toInt().coerceAtLeast(1)
        val bmpDim = rawDim.coerceAtMost(LOUPE_HD_CACHE_MAX_DIM)
        loupeHdCompositeCacheKey = null
        val compositeBmp = renderStrokesIntoLoupeHdComposite(
            strokesToRender = strokesToRender,
            bmpDim = bmpDim,
            loupeRadius = loupeRadius,
            focusCanvasX = focusCanvasX,
            focusCanvasY = focusCanvasY,
            effectiveScale = effectiveScale,
            wF = wF,
            hF = hF,
            visiblePhotos = visiblePhotos,
            currentPaperBaseColor = currentPaperBaseColor,
            smudgeBaseBounds = smudgeBaseBounds,
            smudgeCutoffStrokeId = smudgeCutoffStrokeId,
            hiddenLassoIds = hiddenLassoIds
        )
        drawLoupeHdCompositeBitmap(
            canvas = canvas,
            compositeBmp = compositeBmp,
            wF = wF,
            hF = hF,
            loupeRadius = loupeRadius,
            focusCanvasX = focusCanvasX,
            focusCanvasY = focusCanvasY,
            effectiveScale = effectiveScale,
            isLiveEraser = isLiveEraser
        )
    }

    private fun getOrBuildLoupeHdCompositeBitmap(
        visibleStrokes: List<CanvasStroke>,
        visiblePhotos: List<CollagePhotoItem>,
        hiddenLassoIds: Set<String>,
        focusCanvasX: Float,
        focusCanvasY: Float,
        loupeRadius: Float,
        effectiveScale: Float,
        wF: Float,
        hF: Float,
        currentPaperBaseColor: Int
    ): Bitmap {
        val rawDim = ceil(loupeRadius * 2f).toInt().coerceAtLeast(1)
        val bmpDim = rawDim.coerceAtMost(LOUPE_HD_CACHE_MAX_DIM)
        val currentPaperDarkMode = PaperRenderer.isDarkColor(currentPaperBaseColor)
        val desiredKey = LoupeHdCacheKey(
            bitmapSize = bmpDim,
            focusCanvasX = focusCanvasX,
            focusCanvasY = focusCanvasY,
            loupeRadius = loupeRadius,
            effectiveScale = effectiveScale,
            canvasWidth = wF,
            canvasHeight = hF,
            strokesVersion = strokesVersion,
            hiddenLassoIds = if (hiddenLassoIds.isEmpty()) emptySet() else hiddenLassoIds.toSet(),
            paperGrainEnabled = paperGrainEnabled,
            paperDarkMode = currentPaperDarkMode,
            paperTemplate = paperTemplate,
            pageBackgroundArgb = pageBackgroundArgb,
            isSpreadGutter = isSpreadGutter,
            visiblePhotos = if (visiblePhotos.isEmpty()) emptyList() else visiblePhotos.toList(),
            photoBitmapCacheVersion = photoBitmapCacheVersion
        )
        val existingComposite = loupeHdCompositeBitmap
        if (loupeHdCompositeCacheKey == desiredKey &&
            existingComposite != null &&
            !existingComposite.isRecycled
        ) {
            return existingComposite
        }

        val compositeBmp = renderStrokesIntoLoupeHdComposite(
            strokesToRender = visibleStrokes,
            bmpDim = bmpDim,
            loupeRadius = loupeRadius,
            focusCanvasX = focusCanvasX,
            focusCanvasY = focusCanvasY,
            effectiveScale = effectiveScale,
            wF = wF,
            hF = hF,
            visiblePhotos = visiblePhotos,
            currentPaperBaseColor = currentPaperBaseColor,
            smudgeBaseBounds = null
        )
        loupeHdCompositeCacheKey = desiredKey
        totalLoupeHdCacheRebuildsForTest++
        return compositeBmp
    }

    private fun getOrBuildLoupeHdDryInkBitmap(
        visibleStrokes: List<CanvasStroke>,
        hiddenLassoIds: Set<String>,
        focusCanvasX: Float,
        focusCanvasY: Float,
        loupeRadius: Float,
        effectiveScale: Float,
        wF: Float,
        hF: Float,
        loupeViewportBounds: CanvasZoomMath.CanvasBounds
    ): Bitmap? {
        val rawDim = ceil(loupeRadius * 2f).toInt().coerceAtLeast(1)
        val bmpDim = rawDim.coerceAtMost(LOUPE_HD_CACHE_MAX_DIM)
        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        val currentPaperDarkMode = PaperRenderer.isDarkColor(currentPaperBaseColor)
        val desiredKey = LoupeHdCacheKey(
            bitmapSize = bmpDim,
            focusCanvasX = focusCanvasX,
            focusCanvasY = focusCanvasY,
            loupeRadius = loupeRadius,
            effectiveScale = effectiveScale,
            canvasWidth = wF,
            canvasHeight = hF,
            strokesVersion = strokesVersion,
            hiddenLassoIds = if (hiddenLassoIds.isEmpty()) emptySet() else hiddenLassoIds.toSet(),
            paperGrainEnabled = paperGrainEnabled,
            paperDarkMode = currentPaperDarkMode
        )
        val existingBmp = loupeHdDryInkBitmap
        if (existingBmp != null && !existingBmp.isRecycled && loupeHdCacheKey == desiredKey) {
            return existingBmp
        }

        val targetBmp = if (existingBmp != null &&
            !existingBmp.isRecycled &&
            existingBmp.width == bmpDim &&
            existingBmp.height == bmpDim
        ) {
            existingBmp
        } else {
            existingBmp?.let { if (!it.isRecycled) it.recycle() }
            val created = Bitmap.createBitmap(bmpDim, bmpDim, Bitmap.Config.ARGB_8888)
            loupeHdDryInkBitmap = created
            loupeHdDryInkCanvas = Canvas(created)
            created
        }
        val targetCanvas = loupeHdDryInkCanvas ?: Canvas(targetBmp).also { loupeHdDryInkCanvas = it }
        targetCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val bmpToScreenRatio = bmpDim.toFloat() / (loupeRadius * 2f).coerceAtLeast(1f)
        val lastSmudgeIdx = visibleStrokes.indexOfLast { it.tool == BrushTool.SMUDGE.name }

        targetCanvas.save()
        targetCanvas.translate(bmpDim * 0.5f, bmpDim * 0.5f)
        targetCanvas.scale(effectiveScale * bmpToScreenRatio, effectiveScale * bmpToScreenRatio)
        targetCanvas.translate(-focusCanvasX, -focusCanvasY)

        if (lastSmudgeIdx >= 0) {
            val hiddenBeforeSmudge = hasHiddenLassoBeforeStroke(visibleStrokes[lastSmudgeIdx].id, hiddenLassoIds)
            if (!hiddenBeforeSmudge) {
                lastLoupeHdSmudgeReplayModeForTest = "HYBRID_SMUDGE_BASE"
                drawCroppedDryInkBaseForLoupe(
                    canvas = targetCanvas,
                    wF = wF,
                    hF = hF,
                    loupeViewportBounds = loupeViewportBounds,
                    currentPaperBaseColor = currentPaperBaseColor,
                    compositeWatercolors = false,
                    cutoffStrokeId = visibleStrokes[lastSmudgeIdx].id,
                    hiddenLassoIds = hiddenLassoIds
                )
                for (i in (lastSmudgeIdx + 1) until visibleStrokes.size) {
                    StrokeRenderer.renderStroke(
                        canvas = targetCanvas,
                        stroke = visibleStrokes[i],
                        width = wF,
                        height = hF,
                        sourceInkBitmap = dryInkBitmap,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                }
            } else {
                // Chronological local replay: sample our own time-series bitmap so hidden lasso strokes
                // never ghost and historical smudges never double-sample final dryInkBitmap.
                lastLoupeHdSmudgeReplayModeForTest = "CHRONOLOGICAL_FALLBACK"
                val chronoW = (dryInkBitmap?.width ?: width.coerceAtLeast(1)).coerceAtLeast(1)
                val chronoH = (dryInkBitmap?.height ?: height.coerceAtLeast(1)).coerceAtLeast(1)
                val chronoBmp = Bitmap.createBitmap(chronoW, chronoH, Bitmap.Config.ARGB_8888)
                try {
                    val chronoCanvas = Canvas(chronoBmp)
                    val cW = chronoW.toFloat()
                    val cH = chronoH.toFloat()
                    val lastSmudgeId = visibleStrokes[lastSmudgeIdx].id
                    for (s in strokes) {
                        if (s.id in hiddenLassoIds) {
                            if (s.id == lastSmudgeId) break
                            continue
                        }
                        if (s.tool == BrushTool.SPOTLIGHT.name || s.tool == BrushTool.CUT_LASSO.name) {
                            if (s.id == lastSmudgeId) break
                            continue
                        }
                        StrokeRenderer.renderStroke(
                            canvas = chronoCanvas,
                            stroke = s,
                            width = cW,
                            height = cH,
                            sourceInkBitmap = chronoBmp,
                            paperGrainEnabled = paperGrainEnabled,
                            paperBaseColorArgb = currentPaperBaseColor
                        )
                        if (s.id == lastSmudgeId) break
                    }
                    val scaleX = chronoW / wF.coerceAtLeast(1f)
                    val scaleY = chronoH / hF.coerceAtLeast(1f)
                    val srcLeft = kotlin.math.floor(loupeViewportBounds.left * scaleX).toInt().coerceIn(0, chronoW)
                    val srcTop = kotlin.math.floor(loupeViewportBounds.top * scaleY).toInt().coerceIn(0, chronoH)
                    val srcRight = ceil(loupeViewportBounds.right * scaleX).toInt().coerceIn(srcLeft, chronoW)
                    val srcBottom = ceil(loupeViewportBounds.bottom * scaleY).toInt().coerceIn(srcTop, chronoH)
                    if (srcRight > srcLeft && srcBottom > srcTop) {
                        loupeHdSmudgeSrcRect.set(srcLeft, srcTop, srcRight, srcBottom)
                        loupeHdSmudgeDstRect.set(
                            srcLeft / scaleX,
                            srcTop / scaleY,
                            srcRight / scaleX,
                            srcBottom / scaleY
                        )
                        targetCanvas.drawBitmap(chronoBmp, loupeHdSmudgeSrcRect, loupeHdSmudgeDstRect, null)
                    }
                } finally {
                    if (!chronoBmp.isRecycled) chronoBmp.recycle()
                }
                for (i in (lastSmudgeIdx + 1) until visibleStrokes.size) {
                    StrokeRenderer.renderStroke(
                        canvas = targetCanvas,
                        stroke = visibleStrokes[i],
                        width = wF,
                        height = hF,
                        sourceInkBitmap = dryInkBitmap,
                        paperGrainEnabled = paperGrainEnabled,
                        paperBaseColorArgb = currentPaperBaseColor
                    )
                }
            }
        } else {
            lastLoupeHdSmudgeReplayModeForTest = "PURE_VECTOR"
            for (stroke in visibleStrokes) {
                StrokeRenderer.renderStroke(
                    canvas = targetCanvas,
                    stroke = stroke,
                    width = wF,
                    height = hF,
                    sourceInkBitmap = dryInkBitmap,
                    paperGrainEnabled = paperGrainEnabled,
                    paperBaseColorArgb = currentPaperBaseColor
                )
            }
        }
        targetCanvas.restore()
        loupeHdCacheKey = desiredKey
        totalLoupeHdCacheRebuildsForTest++
        return targetBmp
    }

    private fun drawLoupeHdVectorContent(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        loupeRadius: Float,
        focusCanvasX: Float,
        focusCanvasY: Float,
        effectiveScale: Float,
        loupeViewportBounds: CanvasZoomMath.CanvasBounds,
        isLiveVectorStroke: Boolean
    ) {
        // Layer 1: Native vector paper background & template lines crisp at 4x-8x magnification
        drawPaperBackgroundLayer(canvas, wF, hF, forceVector = true)

        // Layer 1.5: Intersecting collage photos underneath ink
        val visiblePhotos = getVisibleLoupePhotos(wF, hF, loupeViewportBounds)
        if (visiblePhotos.isNotEmpty()) {
            drawPhotosLayer(canvas, wF, hF, visiblePhotos)
        }

        // Layer 2 & Layer 4: Visible dry strokes + live active stroke with optical watercolor multiply parity
        // and hybrid smudge replay (zero double-smudging).
        val hiddenLassoIds = if (isDraggingLasso && selectedLassoIds.isNotEmpty()) {
            selectedLassoIds
        } else {
            emptySet()
        }
        val visibleStrokes = getOrFilterVisibleLoupeStrokes(
            hiddenLassoIds = hiddenLassoIds,
            loupeBounds = loupeViewportBounds,
            canvasWidth = wF,
            canvasHeight = hF
        )
        lastLoupeHdVisibleStrokeCountForTest = visibleStrokes.size
        val currentPaperBaseColor = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        val currentPaperDarkMode = PaperRenderer.isDarkColor(currentPaperBaseColor)
        val lastSmudgeIdx = visibleStrokes.indexOfLast { it.tool == BrushTool.SMUDGE.name }
        val hasLightPaperWatercolor = StrokeRenderer.shouldUseOpticalMultiplySegments(
            strokes = visibleStrokes,
            paperBaseColorArgb = currentPaperBaseColor
        )
        val isLiveEraser = isLiveVectorStroke && activeDrawingTool == BrushTool.ERASER
        val isLiveSmudge = isLiveVectorStroke && activeDrawingTool == BrushTool.SMUDGE
        val useCacheBitmap = shouldUseLoupeHdDryInkCache(visibleStrokes, isLiveVectorStroke)
        lastLoupeHdUsedCacheBitmapForTest = useCacheBitmap

        if (isLiveSmudge) {
            rebuildDryInkIfNeeded()
            prepareLiveSmudgeWorkspaceIfNeeded()
            flushPendingWetInkIfNeeded()
            lastLoupeLiveSmudgeSourceBitmapForTest = resolveSmudgeSourceBitmapForWetInk()
            drawCroppedDryInkBaseForLoupe(
                canvas = canvas,
                wF = wF,
                hF = hF,
                loupeViewportBounds = loupeViewportBounds,
                currentPaperBaseColor = currentPaperBaseColor,
                compositeWatercolors = flattenedCompositeActive,
                hiddenLassoIds = hiddenLassoIds,
                useLiveSmudgeWorkspace = true
            )
            if (!smartShapeApplied && liveSmudgeTargetLayer != LiveSmudgeTargetLayer.ACTIVE_OPTICAL_MULTIPLY_SEGMENT) {
                liveStrokeSession.drawLiveTailPreview(
                    canvas = canvas,
                    rawPoints = activePoints,
                    viewWidth = wF,
                    viewHeight = hF,
                    sourceInkBitmap = wetInkBitmap,
                    applyCompositeAlpha = true
                )
            }
        } else if (visibleStrokes.isNotEmpty() || isLiveVectorStroke) {
            val aaPad = (4f / effectiveScale).coerceAtLeast(1f)
            loupeHdLayerRect.set(
                loupeViewportBounds.left - aaPad,
                loupeViewportBounds.top - aaPad,
                loupeViewportBounds.right + aaPad,
                loupeViewportBounds.bottom + aaPad
            )

            if (visibleStrokes.isNotEmpty()) {
                if (hasLightPaperWatercolor && lastSmudgeIdx < 0) {
                    lastLoupeHdSmudgeReplayModeForTest = "PURE_VECTOR"
                    if (useCacheBitmap) {
                        val compositeBmp = getOrBuildLoupeHdCompositeBitmap(
                            visibleStrokes = visibleStrokes,
                            visiblePhotos = visiblePhotos,
                            hiddenLassoIds = hiddenLassoIds,
                            focusCanvasX = focusCanvasX,
                            focusCanvasY = focusCanvasY,
                            loupeRadius = loupeRadius,
                            effectiveScale = effectiveScale,
                            wF = wF,
                            hF = hF,
                            currentPaperBaseColor = currentPaperBaseColor
                        )
                        drawLoupeHdCompositeBitmap(
                            canvas = canvas,
                            compositeBmp = compositeBmp,
                            wF = wF,
                            hF = hF,
                            loupeRadius = loupeRadius,
                            focusCanvasX = focusCanvasX,
                            focusCanvasY = focusCanvasY,
                            effectiveScale = effectiveScale,
                            isLiveEraser = isLiveEraser
                        )
                    } else {
                        renderLoupeSegmentedWatercolorStrokes(
                            canvas = canvas,
                            strokesToRender = visibleStrokes,
                            wF = wF,
                            hF = hF,
                            loupeRadius = loupeRadius,
                            focusCanvasX = focusCanvasX,
                            focusCanvasY = focusCanvasY,
                            effectiveScale = effectiveScale,
                            visiblePhotos = visiblePhotos,
                            currentPaperBaseColor = currentPaperBaseColor,
                            isLiveEraser = isLiveEraser
                        )
                    }
                } else if (hasLightPaperWatercolor && lastSmudgeIdx >= 0 &&
                    !hasHiddenLassoBeforeStroke(visibleStrokes[lastSmudgeIdx].id, hiddenLassoIds)
                ) {
                    lastLoupeHdSmudgeReplayModeForTest = "HYBRID_SMUDGE_BASE"
                    val lastSmudgeStrokeId = visibleStrokes[lastSmudgeIdx].id
                    val postSmudgeStrokes = if (lastSmudgeIdx + 1 < visibleStrokes.size) {
                        visibleStrokes.subList(lastSmudgeIdx + 1, visibleStrokes.size)
                    } else {
                        emptyList()
                    }
                    val postSmudgeNeedsOffscreen = postSmudgeStrokes.isNotEmpty() &&
                        (isLiveEraser || postSmudgeStrokes.any { it.tool == BrushTool.ERASER.name })
                    if (postSmudgeNeedsOffscreen) {
                        renderLoupeSegmentedWatercolorStrokes(
                            canvas = canvas,
                            strokesToRender = postSmudgeStrokes,
                            wF = wF,
                            hF = hF,
                            loupeRadius = loupeRadius,
                            focusCanvasX = focusCanvasX,
                            focusCanvasY = focusCanvasY,
                            effectiveScale = effectiveScale,
                            visiblePhotos = visiblePhotos,
                            currentPaperBaseColor = currentPaperBaseColor,
                            isLiveEraser = isLiveEraser,
                            smudgeBaseBounds = loupeViewportBounds,
                            smudgeCutoffStrokeId = lastSmudgeStrokeId,
                            hiddenLassoIds = hiddenLassoIds
                        )
                    } else {
                        drawCroppedDryInkBaseForLoupe(
                            canvas = canvas,
                            wF = wF,
                            hF = hF,
                            loupeViewportBounds = loupeViewportBounds,
                            currentPaperBaseColor = currentPaperBaseColor,
                            compositeWatercolors = true,
                            isLiveEraser = isLiveEraser,
                            loupeRadius = loupeRadius,
                            focusCanvasX = focusCanvasX,
                            focusCanvasY = focusCanvasY,
                            effectiveScale = effectiveScale,
                            cutoffStrokeId = lastSmudgeStrokeId,
                            hiddenLassoIds = hiddenLassoIds
                        )
                        if (postSmudgeStrokes.isNotEmpty()) {
                            renderLoupeSegmentedWatercolorStrokes(
                                canvas = canvas,
                                strokesToRender = postSmudgeStrokes,
                                wF = wF,
                                hF = hF,
                                loupeRadius = loupeRadius,
                                focusCanvasX = focusCanvasX,
                                focusCanvasY = focusCanvasY,
                                effectiveScale = effectiveScale,
                                visiblePhotos = visiblePhotos,
                                currentPaperBaseColor = currentPaperBaseColor,
                                isLiveEraser = false
                            )
                        }
                    }
                } else {
                    val inkSaveCount = canvas.saveLayer(loupeHdLayerRect, null)
                    if (useCacheBitmap) {
                        val cachedBmp = getOrBuildLoupeHdDryInkBitmap(
                            visibleStrokes = visibleStrokes,
                            hiddenLassoIds = hiddenLassoIds,
                            focusCanvasX = focusCanvasX,
                            focusCanvasY = focusCanvasY,
                            loupeRadius = loupeRadius,
                            effectiveScale = effectiveScale,
                            wF = wF,
                            hF = hF,
                            loupeViewportBounds = loupeViewportBounds
                        )
                        if (cachedBmp != null && !cachedBmp.isRecycled) {
                            val halfSpan = loupeRadius / effectiveScale
                            loupeHdDestRect.set(
                                focusCanvasX - halfSpan,
                                focusCanvasY - halfSpan,
                                focusCanvasX + halfSpan,
                                focusCanvasY + halfSpan
                            )
                            canvas.drawBitmap(cachedBmp, null, loupeHdDestRect, null)
                        }
                    } else if (lastSmudgeIdx >= 0) {
                        val hiddenBeforeSmudge = hasHiddenLassoBeforeStroke(visibleStrokes[lastSmudgeIdx].id, hiddenLassoIds)
                        if (!hiddenBeforeSmudge) {
                            lastLoupeHdSmudgeReplayModeForTest = "HYBRID_SMUDGE_BASE"
                            drawCroppedDryInkBaseForLoupe(
                                canvas = canvas,
                                wF = wF,
                                hF = hF,
                                loupeViewportBounds = loupeViewportBounds,
                                currentPaperBaseColor = currentPaperBaseColor,
                                compositeWatercolors = false,
                                cutoffStrokeId = visibleStrokes[lastSmudgeIdx].id,
                                hiddenLassoIds = hiddenLassoIds
                            )
                            for (i in (lastSmudgeIdx + 1) until visibleStrokes.size) {
                                StrokeRenderer.renderStroke(
                                    canvas = canvas,
                                    stroke = visibleStrokes[i],
                                    width = wF,
                                    height = hF,
                                    sourceInkBitmap = dryInkBitmap,
                                    paperGrainEnabled = paperGrainEnabled,
                                    paperBaseColorArgb = currentPaperBaseColor
                                )
                            }
                        } else {
                            val cachedBmp = getOrBuildLoupeHdDryInkBitmap(
                                visibleStrokes = visibleStrokes,
                                hiddenLassoIds = hiddenLassoIds,
                                focusCanvasX = focusCanvasX,
                                focusCanvasY = focusCanvasY,
                                loupeRadius = loupeRadius,
                                effectiveScale = effectiveScale,
                                wF = wF,
                                hF = hF,
                                loupeViewportBounds = loupeViewportBounds
                            )
                            if (cachedBmp != null && !cachedBmp.isRecycled) {
                                val halfSpan = loupeRadius / effectiveScale
                                loupeHdDestRect.set(
                                    focusCanvasX - halfSpan,
                                    focusCanvasY - halfSpan,
                                    focusCanvasX + halfSpan,
                                    focusCanvasY + halfSpan
                                )
                                canvas.drawBitmap(cachedBmp, null, loupeHdDestRect, null)
                            }
                        }
                    } else {
                        lastLoupeHdSmudgeReplayModeForTest = "PURE_VECTOR"
                        for (stroke in visibleStrokes) {
                            StrokeRenderer.renderStroke(
                                canvas = canvas,
                                stroke = stroke,
                                width = wF,
                                height = hF,
                                sourceInkBitmap = dryInkBitmap,
                                paperGrainEnabled = paperGrainEnabled,
                                paperBaseColorArgb = currentPaperBaseColor
                            )
                        }
                    }
                    if (isLiveEraser) {
                        renderLoupeHdLiveStroke(
                            canvas = canvas,
                            wF = wF,
                            hF = hF,
                            loupeRadius = loupeRadius,
                            focusCanvasX = focusCanvasX,
                            focusCanvasY = focusCanvasY,
                            effectiveScale = effectiveScale
                        )
                    }
                    canvas.restoreToCount(inkSaveCount)
                }
            }

            // Composite non-eraser live stroke directly onto the canvas (paper + photos + dry ink)
            // so live watercolor & marker execute optical multiply against the underlying page.
            if (isLiveVectorStroke && !isLiveEraser) {
                renderLoupeHdLiveStroke(
                    canvas = canvas,
                    wF = wF,
                    hF = hF,
                    loupeRadius = loupeRadius,
                    focusCanvasX = focusCanvasX,
                    focusCanvasY = focusCanvasY,
                    effectiveScale = effectiveScale
                )
            }
        }

        // Layer 3: Physical lifted Lasso paper cutout (photos + ink in original layer order)
        drawLiftedLassoCutoutLayer(canvas, wF, hF)

        // Layer 4.5: Text notes rendered as native-resolution vectors inside the loupe optical matrix
        // (drawn before page-level Spotlight overlay so unfocused notes are dimmed consistently with canvas/export/eyedropper)
        drawLoupeTextNotesLayer(canvas, wF, hF, loupeViewportBounds, effectiveScale)

        // Layer 4.8: Page-level Spotlight dimming & cutout overlay above paper, photos, ink, and text notes
        drawSpotlightOverlayLayer(canvas, wF, hF)

        // Layer 5: Assistant HUDs
        drawAssistantHudsLayer(canvas, wF, hF)
    }

    private fun resolveLoupeNoteTypeface(style: NoteFontStyle, bold: Boolean = false): Typeface {
        return noteTypefaceCache.getOrPut(style to bold) {
            totalLoupeNoteTypefaceResolvesForTest++
            val base = if (bold) {
                resolveLoupeNoteTypeface(style, bold = false)
            } else {
                val fontRes = when (style) {
                    NoteFontStyle.HANDWRITING -> R.font.caveat
                    NoteFontStyle.SERIF -> R.font.playfair_display
                    NoteFontStyle.SANS -> R.font.plus_jakarta_sans
                    NoteFontStyle.MONO -> R.font.jetbrains_mono
                }
                runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull() ?: Typeface.DEFAULT
            }
            if (bold) Typeface.create(base, Typeface.BOLD) else base
        }
    }

    private fun getOrCreateLoupeNoteTextPaint(
        color: Int,
        textSizePx: Float,
        fontStyle: NoteFontStyle,
        isBold: Boolean,
        isFakeBold: Boolean,
        isStrikeThru: Boolean,
        letterSpacing: Float
    ): TextPaint {
        val key = LoupeNoteTextPaintKey(
            color = color,
            textSizeBits = textSizePx.toRawBits(),
            fontStyle = fontStyle,
            isBold = isBold,
            isFakeBold = isFakeBold,
            isStrikeThru = isStrikeThru,
            letterSpacingBits = letterSpacing.toRawBits()
        )
        loupeNoteTextPaintCache.get(key)?.let { return it }
        val resolvedTypeface = resolveLoupeNoteTypeface(fontStyle, isBold)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.color = color
            this.textSize = textSizePx
            this.typeface = resolvedTypeface
            this.isFakeBoldText = isFakeBold
            if (isStrikeThru) {
                this.flags = this.flags or Paint.STRIKE_THRU_TEXT_FLAG
            }
            if (letterSpacing != 0f) {
                this.letterSpacing = letterSpacing
            }
        }
        loupeNoteTextPaintCache.put(key, paint)
        return paint
    }

    private fun getOrBuildLoupeNoteLayout(
        note: CanvasTextNote,
        blockStyle: NoteBlockStyle,
        noteFontStyle: NoteFontStyle,
        scaledCanvasWidthPx: Float,
        paperBaseColorArgb: Int,
        canvasWidthQuantized: Int,
        renderScaleQuantized: Int
    ): CachedLoupeNoteLayout? {
        val effectiveSurfaceBgArgb = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
            paperBaseColorArgb = paperBaseColorArgb,
            noteBackgroundTintArgb = note.backgroundTintArgb
        )
        val readableInkColorArgb = PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(
            inkColorArgb = note.colorArgb,
            surfaceBgArgb = effectiveSurfaceBgArgb
        )
        val readableInkColorInt = readableInkColorArgb.toInt()
        val key = LoupeNoteLayoutKey(
            noteId = note.id,
            text = note.text,
            blockStyle = blockStyle,
            fontStyle = noteFontStyle,
            fontSizeSpBits = note.fontSizeSp.toRawBits(),
            anchorNormXBits = note.x.toRawBits(),
            colorArgb = note.colorArgb,
            resolvedInkColorArgb = readableInkColorArgb,
            backgroundTintArgb = note.backgroundTintArgb,
            paperBaseColorArgb = paperBaseColorArgb,
            canvasWidthQuantized = canvasWidthQuantized,
            renderScaleQuantized = renderScaleQuantized
        )
        loupeNoteLayoutCache.get(key)?.let { return it }

        val parsedLines = PaperNoteLayoutSpec.parseRenderedLines(
            text = note.text,
            fallbackBlockStyle = blockStyle
        )
        if (parsedLines.isEmpty()) return null

        val checkedTextColorArgb = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
            inkColorArgb = readableInkColorArgb,
            surfaceBgArgb = effectiveSurfaceBgArgb
        )
        val scale = PaperNoteLayoutSpec.computeCanvasScale(scaledCanvasWidthPx)
        val metricsCache = HashMap<NoteBlockStyle, NoteLayoutMetrics>(4)
        fun metricsFor(style: NoteBlockStyle): NoteLayoutMetrics {
            return metricsCache.getOrPut(style) {
                PaperNoteLayoutSpec.compute(
                    blockStyle = style,
                    baseFontSizeSp = note.fontSizeSp,
                    canvasWidthPx = scaledCanvasWidthPx,
                    anchorNormX = note.x
                )
            }
        }

        val blankLineHeightPx = PaperNoteLayoutSpec.computeBlankLineHeightPx(
            baseFontSizeSp = note.fontSizeSp,
            canvasWidthPx = scaledCanvasWidthPx
        )
        val items = parsedLines.mapIndexed { idx, line ->
            val isBlank = PaperNoteLayoutSpec.isBlankLine(line)
            val lineMetrics = metricsFor(line.style)
            val spacingAfter = PaperNoteLayoutSpec.rowSpacingAfterPx(
                style = line.style,
                scale = scale,
                isBlankLine = isBlank,
                isLastLine = idx == parsedLines.lastIndex
            )
            if (isBlank) {
                CachedLoupeLineItem(
                    style = line.style,
                    checked = false,
                    metrics = lineMetrics,
                    layout = null,
                    heightPx = blankLineHeightPx,
                    spacingAfterPx = spacingAfter
                )
            } else {
                val isBold = PaperNoteFormatter.isBold(line.style)
                val isChecked = line.style == NoteBlockStyle.CHECKLIST && line.checked
                val textPaint = getOrCreateLoupeNoteTextPaint(
                    color = if (isChecked) checkedTextColorArgb else readableInkColorInt,
                    textSizePx = lineMetrics.effectiveFontSizePx,
                    fontStyle = noteFontStyle,
                    isBold = isBold,
                    isFakeBold = isBold,
                    isStrikeThru = isChecked,
                    letterSpacing = if (line.style == NoteBlockStyle.HEADING) -0.015f else 0f
                )
                val layout = StaticLayout.Builder
                    .obtain(line.text, 0, line.text.length, textPaint, lineMetrics.maxTextWidthPx)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(
                        lineMetrics.staticLayoutLineSpacingAddPx,
                        lineMetrics.staticLayoutLineSpacingMult
                    )
                    .build()
                CachedLoupeLineItem(
                    style = line.style,
                    checked = isChecked,
                    metrics = lineMetrics,
                    layout = layout,
                    heightPx = layout.height.toFloat(),
                    spacingAfterPx = spacingAfter
                )
            }
        }

        val contentW = items.maxOfOrNull { item ->
            val layout = item.layout ?: return@maxOfOrNull 0f
            val maxLineW = (0 until layout.lineCount)
                .maxOfOrNull { l -> layout.getLineWidth(l) }
                ?: layout.width.toFloat()
            item.metrics.leadingDecorationWidthPx + maxLineW
        } ?: 0f
        val totalH = items.sumOf { (it.heightPx + it.spacingAfterPx).toDouble() }.toFloat()

        val built = CachedLoupeNoteLayout.Lines(items, contentW, totalH, readableInkColorInt)
        loupeNoteLayoutCache.put(key, built)
        totalLoupeNoteLayoutBuildsForTest++
        return built
    }

    private fun drawLoupeTextNotesLayer(
        canvas: Canvas,
        wF: Float,
        hF: Float,
        loupeViewportBounds: CanvasZoomMath.CanvasBounds,
        effectiveScale: Float,
        recordRenderCount: Boolean = true
    ) {
        if (notes.isEmpty() || wF <= 0f || hF <= 0f) {
            if (recordRenderCount) {
                lastLoupeRenderedNoteCountForTest = 0
            }
            return
        }
        val paperBaseColorArgb = PaperRenderer.getPaperBaseColor(paperTemplate, pageBackgroundArgb)
        val safeViewScale = viewScale.coerceAtLeast(0.01f)
        val topSafeOffsetsPx = computeNoteTopSafeOffsetsPx(hF)
        val rawRenderScale = effectiveScale.coerceIn(1f, 6f)
        val renderScaleQuantized = (rawRenderScale * 100f).roundToInt().coerceIn(100, 600)
        val renderScale = renderScaleQuantized / 100f
        val invRenderScale = 1f / renderScale
        val canvasWidthQuantized = (wF * 2f).roundToInt()
        val scaledCanvasWidth = wF * renderScale
        var renderedCount = 0

        for (note in notes) {
            if (note.id == editingNoteId || note.id in selectedLassoNoteIds) continue
            val blockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
            val layoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = NoteBlockStyle.BODY,
                baseFontSizeSp = note.fontSizeSp,
                canvasWidthPx = scaledCanvasWidth,
                anchorNormX = note.x
            )
            val boxLeft = note.x * wF
            val topSafeOffsetCanvasPx = (topSafeOffsetsPx[note.id] ?: 0f) / safeViewScale
            val boxTop = note.y * hF + topSafeOffsetCanvasPx
            val maxBoxWidthCanvasPx = layoutSpec.effectiveMaxBoxWidthPx * invRenderScale
            if (boxLeft > loupeViewportBounds.right ||
                boxLeft + maxBoxWidthCanvasPx < loupeViewportBounds.left ||
                boxTop > loupeViewportBounds.bottom
            ) {
                continue
            }

            val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                ?: NoteFontStyle.HANDWRITING
            val cachedLayout = getOrBuildLoupeNoteLayout(
                note = note,
                blockStyle = blockStyle,
                noteFontStyle = noteFontStyle,
                scaledCanvasWidthPx = scaledCanvasWidth,
                paperBaseColorArgb = paperBaseColorArgb,
                canvasWidthQuantized = canvasWidthQuantized,
                renderScaleQuantized = renderScaleQuantized
            ) ?: continue

            val scale = layoutSpec.scale
            val padX = layoutSpec.padXPx
            val padY = layoutSpec.padYPx
            val cornerRadius = layoutSpec.cornerRadiusPx

            val boxBottomCanvasPx = boxTop + (cachedLayout.totalHeight + padY * 2f) * invRenderScale
            if (boxBottomCanvasPx < loupeViewportBounds.top) {
                continue
            }

            canvas.save()
            canvas.translate(boxLeft, boxTop)
            canvas.scale(invRenderScale, invRenderScale)

            if (Color.alpha(note.backgroundTintArgb.toInt()) > 0) {
                loupeNoteBgPaint.color = note.backgroundTintArgb.toInt()
                loupeNoteBgRect.set(
                    0f,
                    0f,
                    cachedLayout.contentWidth + padX * 2f,
                    cachedLayout.totalHeight + padY * 2f
                )
                canvas.drawRoundRect(loupeNoteBgRect, cornerRadius, cornerRadius, loupeNoteBgPaint)
            }

            canvas.translate(padX, padY)
            when (cachedLayout) {
                is CachedLoupeNoteLayout.Lines -> {
                    val resolvedInkInt = cachedLayout.resolvedInkColorInt
                    loupeNoteUncheckedRingPaint.color = Color.argb(
                        170,
                        Color.red(resolvedInkInt),
                        Color.green(resolvedInkInt),
                        Color.blue(resolvedInkInt)
                    )
                    loupeNoteCheckMarkPaint.strokeWidth = (1.7f * scale).coerceAtLeast(1.3f)
                    loupeNoteBulletDotPaint.color = Color.argb(
                        (Color.alpha(resolvedInkInt) * 0.88f).roundToInt().coerceIn(0, 255),
                        Color.red(resolvedInkInt),
                        Color.green(resolvedInkInt),
                        Color.blue(resolvedInkInt)
                    )

                    var cursorY = 0f
                    for (item in cachedLayout.lines) {
                        val lineMetrics = item.metrics
                        val layout = item.layout
                        if (layout != null) {
                            val firstLineCenterY = cursorY + (if (layout.lineCount > 0) {
                                (layout.getLineTop(0) + layout.getLineBottom(0)) * 0.5f
                            } else {
                                lineMetrics.effectiveFontSizePx * 0.5f
                            })
                            when (item.style) {
                                NoteBlockStyle.CHECKLIST -> {
                                    val circleRadius = lineMetrics.checklistCircleRadiusPx
                                    val cx = circleRadius + 1f * scale
                                    loupeNoteUncheckedRingPaint.strokeWidth = lineMetrics.checklistCircleStrokeWidthPx
                                    if (item.checked) {
                                        canvas.drawCircle(cx, firstLineCenterY, circleRadius, loupeNoteCheckedFillPaint)
                                        val r = circleRadius * 0.52f
                                        canvas.drawLine(
                                            cx - r * 0.85f,
                                            firstLineCenterY + r * 0.05f,
                                            cx - r * 0.15f,
                                            firstLineCenterY + r * 0.72f,
                                            loupeNoteCheckMarkPaint
                                        )
                                        canvas.drawLine(
                                            cx - r * 0.15f,
                                            firstLineCenterY + r * 0.72f,
                                            cx + r * 0.90f,
                                            firstLineCenterY - r * 0.58f,
                                            loupeNoteCheckMarkPaint
                                        )
                                    } else {
                                        canvas.drawCircle(cx, firstLineCenterY, circleRadius, loupeNoteUncheckedRingPaint)
                                    }
                                    canvas.save()
                                    canvas.translate(lineMetrics.checklistLeadingWidthPx, cursorY)
                                    layout.draw(canvas)
                                    canvas.restore()
                                }
                                NoteBlockStyle.BULLET -> {
                                    val dotRadius = lineMetrics.bulletDotRadiusPx
                                    val cx = dotRadius + 2f * scale
                                    canvas.drawCircle(cx, firstLineCenterY, dotRadius, loupeNoteBulletDotPaint)
                                    canvas.save()
                                    canvas.translate(lineMetrics.bulletLeadingWidthPx, cursorY)
                                    layout.draw(canvas)
                                    canvas.restore()
                                }
                                NoteBlockStyle.HEADING, NoteBlockStyle.BODY -> {
                                    canvas.save()
                                    canvas.translate(0f, cursorY)
                                    layout.draw(canvas)
                                    canvas.restore()
                                }
                            }
                        }
                        cursorY += item.heightPx + item.spacingAfterPx
                    }
                }
            }
            renderedCount++
            canvas.restore()
        }
        if (recordRenderCount) {
            lastLoupeRenderedNoteCountForTest = renderedCount
        }
    }

    private fun drawCircularZoomLoupe(canvas: Canvas, wF: Float, hF: Float) {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val loupeRadius = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
        val loupeCx = loupeState.centerXNorm * wF
        val loupeCy = loupeState.centerYNorm * hF

        // Soft layered glass elevation shadow beneath circular lens
        for (i in 3 downTo 1) {
            val spread = i * 4.5f * density
            val yShift = i * 3.0f * density
            zoomLoupeShadowPaint.color = Color.argb((4 - i) * 16, 0, 0, 0)
            canvas.drawCircle(loupeCx, loupeCy + yShift, loupeRadius + spread * 0.5f, zoomLoupeShadowPaint)
        }

        // Clipped circular magnified content with local HD vector redraw at high magnification
        val saveCount = canvas.save()
        zoomLoupeClipPath.reset()
        zoomLoupeClipPath.addCircle(loupeCx, loupeCy, loupeRadius, Path.Direction.CW)
        canvas.clipPath(zoomLoupeClipPath)
        canvas.drawCircle(loupeCx, loupeCy, loupeRadius, zoomLoupeBackdropPaint)

        val safeScale = viewScale.coerceAtLeast(0.01f)
        val focusCanvasX = (loupeCx - offsetX) / safeScale
        val focusCanvasY = (loupeCy - offsetY) / safeScale
        val effectiveScale = safeScale * loupeState.magnification.coerceAtLeast(1.0f)
        val loupeViewportBounds = CanvasZoomMath.computeLoupeCanvasBounds(
            focusCanvasX = focusCanvasX,
            focusCanvasY = focusCanvasY,
            loupeRadiusPx = loupeRadius,
            effectiveScale = effectiveScale
        )
        val isLiveVectorStroke = isDrawingStroke &&
            activePoints.isNotEmpty() &&
            activeDrawingTool != BrushTool.CUT_LASSO &&
            activeDrawingTool != BrushTool.SPOTLIGHT
        val useHdVector = effectiveScale > CanvasZoomMath.LOUPE_HD_VECTOR_MIN_EFFECTIVE_SCALE &&
            (strokes.isNotEmpty() || isLiveVectorStroke)
        lastLoupeRenderUsedHdVectorForTest = useHdVector
        lastLoupeRenderedNoteCountForTest = 0

        canvas.save()
        canvas.translate(loupeCx, loupeCy)
        canvas.scale(effectiveScale, effectiveScale)
        canvas.translate(-focusCanvasX, -focusCanvasY)
        if (useHdVector) {
            drawLoupeHdVectorContent(
                canvas = canvas,
                wF = wF,
                hF = hF,
                loupeRadius = loupeRadius,
                focusCanvasX = focusCanvasX,
                focusCanvasY = focusCanvasY,
                effectiveScale = effectiveScale,
                loupeViewportBounds = loupeViewportBounds,
                isLiveVectorStroke = isLiveVectorStroke
            )
        } else {
            lastLoupeHdVisibleStrokeCountForTest = 0
            lastLoupeHdUsedCacheBitmapForTest = false
            drawCanvasContent(
                canvas = canvas,
                wF = wF,
                hF = hF,
                includeSpotlightOverlay = false,
                includeAssistantHuds = false
            )
            drawLoupeTextNotesLayer(canvas, wF, hF, loupeViewportBounds, effectiveScale)
            drawSpotlightOverlayLayer(canvas, wF, hF)
            drawAssistantHudsLayer(canvas, wF, hF)
        }
        drawStylusHoverCursor(canvas, wF)
        canvas.restore()

        // Synchronized screen-space physical ruler projection inside the circular loupe clip.
        // Never written to dryInkBitmap or exported; zero extra draw calls when ruler is inactive.
        if (isRulerEffective()) {
            val loupeMag = loupeState.magnification.coerceAtLeast(1f)
            drawPhysicalRuler(
                canvas = canvas,
                state = currentLoupeScreenRulerState(loupeCx, loupeCy),
                visualScale = loupeMag
            )
        }
        canvas.restoreToCount(saveCount)

        // Subtle center reticle when idle (disappears while drawing for distraction-free precision)
        if (!isDrawingStroke) {
            val arm = 5f * density
            zoomLoupeReticlePaint.strokeWidth = 1.2f * density
            canvas.drawLine(loupeCx - arm, loupeCy, loupeCx + arm, loupeCy, zoomLoupeReticlePaint)
            canvas.drawLine(loupeCx, loupeCy - arm, loupeCx, loupeCy + arm, zoomLoupeReticlePaint)
        }

        // Glass-like multi-ring bezel (outer subtle dark edge + crisp white glass ring + inner specular)
        zoomLoupeGlassOuterPaint.strokeWidth = 7.5f * density
        zoomLoupeGlassRimPaint.strokeWidth = 4.2f * density
        zoomLoupeGlassInnerSpecPaint.strokeWidth = 1.4f * density
        canvas.drawCircle(loupeCx, loupeCy, loupeRadius, zoomLoupeGlassOuterPaint)
        canvas.drawCircle(loupeCx, loupeCy, loupeRadius, zoomLoupeGlassRimPaint)
        canvas.drawCircle(loupeCx, loupeCy, loupeRadius - 2.6f * density, zoomLoupeGlassInnerSpecPaint)

        // Tactile bezel drag grip arc on the lower-right rim
        zoomLoupeGripPaint.strokeWidth = 3.2f * density
        val gripRadius = loupeRadius + 0.5f * density
        zoomLoupeRect.set(
            loupeCx - gripRadius,
            loupeCy - gripRadius,
            loupeCx + gripRadius,
            loupeCy + gripRadius
        )
        canvas.drawArc(zoomLoupeRect, 28f, 34f, false, zoomLoupeGripPaint)
    }

    private fun updateRulerGeometryForSize(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0 || h <= 0) return
        val wF = w.toFloat()
        val hF = h.toFloat()
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        if (!rulerInitializedForView || rulerState.halfLengthPx <= 0f || rulerState.halfThicknessPx <= 0f) {
            rulerState = CanvasRulerMath.createDefaultState(
                viewWidth = wF,
                viewHeight = hF,
                density = density,
                active = rulerState.active || CanvasRulerSelection.current
            )
            rawRulerAngleDeg = rulerState.angleDeg
            lastRulerSnapTargetDeg = CanvasRulerMath.snapAngle(rulerState.angleDeg).snappedTargetDeg
            rulerInitializedForView = true
        } else {
            val nextCx = if (oldw > 0) (rulerState.centerX / oldw.toFloat() * wF).coerceIn(0f, wF) else wF * 0.5f
            val nextCy = if (oldh > 0) (rulerState.centerY / oldh.toFloat() * hF).coerceIn(0f, hF) else hF * 0.45f
            rulerState = rulerState.copy(
                centerX = nextCx,
                centerY = nextCy,
                halfLengthPx = maxOf(wF, hF) * 0.72f,
                halfThicknessPx = CanvasRulerMath.RULER_HALF_THICKNESS_DP * density
            )
        }
    }

    private fun syncRulerSelectionState(triggerInvalidate: Boolean): Boolean {
        val desiredActive = CanvasRulerSelection.current
        var changed = false
        if (desiredActive && !rulerInitializedForView && width > 0 && height > 0) {
            updateRulerGeometryForSize(width, height, 0, 0)
            changed = true
        }
        if (rulerState.active != desiredActive) {
            rulerState = rulerState.copy(active = desiredActive)
            if (!desiredActive) {
                resetSingleFingerRulerDrag()
                isTwoFingerRulerTransforming = false
                twoFingerRulerStartedInLoupe = false
                isStylusBlockedOnRulerBody = false
                activeStrokeRulerEdge = null
            }
            changed = true
        }
        if ((CanvasRulerSelection.currentPhotoEditMode || isQuickEyedropperActive) &&
            (isSingleFingerRulerDragging || isTwoFingerRulerTransforming || isStylusBlockedOnRulerBody || activeStrokeRulerEdge != null)
        ) {
            resetSingleFingerRulerDrag()
            isTwoFingerRulerTransforming = false
            twoFingerRulerStartedInLoupe = false
            isStylusBlockedOnRulerBody = false
            activeStrokeRulerEdge = null
            changed = true
        }
        if (triggerInvalidate) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                invalidate()
            } else {
                postInvalidate()
            }
        }
        return changed
    }

    internal fun isRulerEffective(): Boolean {
        syncRulerSelectionState(triggerInvalidate = false)
        return rulerState.active &&
            !CanvasRulerSelection.currentPhotoEditMode &&
            !isEyedropperActive &&
            !isQuickEyedropperActive &&
            width > 0 &&
            height > 0 &&
            rulerState.halfLengthPx > 0f &&
            rulerState.halfThicknessPx > 0f
    }

    private fun currentScreenRulerState(): CanvasRulerState {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        return CanvasRulerMath.projectStateToScreen(
            worldState = rulerState,
            viewScale = viewScale,
            offsetX = offsetX,
            offsetY = offsetY,
            density = density,
            viewWidth = width.toFloat(),
            viewHeight = height.toFloat()
        )
    }

    private fun currentLoupeScreenRulerState(loupeCx: Float, loupeCy: Float): CanvasRulerState {
        return CanvasRulerMath.projectScreenStateToLoupe(
            screenState = currentScreenRulerState(),
            loupeCenterX = loupeCx,
            loupeCenterY = loupeCy,
            magnification = loupeState.magnification.coerceAtLeast(1f)
        )
    }

    private fun activeRulerStateForStroke(useLoupeMapping: Boolean): CanvasRulerState {
        if (useLoupeMapping && loupeState.active && width > 0 && height > 0) {
            return currentLoupeScreenRulerState(
                loupeCx = loupeState.centerXNorm * width.toFloat(),
                loupeCy = loupeState.centerYNorm * height.toFloat()
            )
        }
        return currentScreenRulerState()
    }

    private fun drawPhysicalRuler(
        canvas: Canvas,
        state: CanvasRulerState = currentScreenRulerState(),
        visualScale: Float = 1f
    ) {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val safeVisualScale = if (visualScale.isFinite()) visualScale.coerceAtLeast(1f) else 1f
        val strokeVisualScale = safeVisualScale.coerceAtMost(2f)
        val halfLen = state.halfLengthPx
        val halfThick = state.halfThicknessPx
        val cornerRadius = 4f * density * safeVisualScale

        canvas.save()
        canvas.translate(state.centerX, state.centerY)
        canvas.rotate(state.angleDeg)

        // 1. Soft layered elevation shadow beneath the translucent straightedge
        for (i in 3 downTo 1) {
            val spread = i * 2.2f * density * strokeVisualScale
            val yShift = i * 1.6f * density * strokeVisualScale
            rulerShadowPaint.color = Color.argb((4 - i) * 14, 0, 0, 0)
            rulerBodyRect.set(
                -halfLen - spread,
                -halfThick - spread * 0.4f + yShift,
                halfLen + spread,
                halfThick + spread * 0.4f + yShift
            )
            canvas.drawRoundRect(rulerBodyRect, cornerRadius, cornerRadius, rulerShadowPaint)
        }

        // 2. Frosted translucent acrylic body + subtle upper specular band
        rulerBodyRect.set(-halfLen, -halfThick, halfLen, halfThick)
        canvas.drawRoundRect(rulerBodyRect, cornerRadius, cornerRadius, rulerBodyPaint)
        rulerBodyRect.set(-halfLen, -halfThick, halfLen, -halfThick * 0.15f)
        canvas.drawRect(rulerBodyRect, rulerInnerHighlightPaint)

        // 3. Crisp millimeter-style tick marks along both long edges
        val minorStep = 5f * density * safeVisualScale
        val minorLen = 4.5f * density * safeVisualScale
        val mediumLen = 7.5f * density * safeVisualScale
        val majorLen = 11f * density * safeVisualScale
        rulerTickMinorPaint.strokeWidth = 0.85f * density * strokeVisualScale
        rulerTickMajorPaint.strokeWidth = 1.25f * density * strokeVisualScale

        val maxSteps = (halfLen / minorStep).toInt().coerceAtMost(400)
        for (idx in -maxSteps..maxSteps) {
            val tx = idx * minorStep
            val absIdx = abs(idx)
            val tickLen = when {
                absIdx % 10 == 0 -> majorLen
                absIdx % 5 == 0 -> mediumLen
                else -> minorLen
            }
            val paint = if (absIdx % 10 == 0) rulerTickMajorPaint else rulerTickMinorPaint
            // Top edge (NEGATIVE normal)
            canvas.drawLine(tx, -halfThick, tx, -halfThick + tickLen, paint)
            // Bottom edge (POSITIVE normal)
            canvas.drawLine(tx, halfThick, tx, halfThick - tickLen, paint)
        }

        // 4. Hairline border, stylus-blocked feedback rim, & active locked-edge accent glow
        rulerBorderPaint.strokeWidth = 1.1f * density * strokeVisualScale
        rulerBodyRect.set(-halfLen, -halfThick, halfLen, halfThick)
        canvas.drawRoundRect(rulerBodyRect, cornerRadius, cornerRadius, rulerBorderPaint)

        if (isStylusBlockedOnRulerBody) {
            rulerBodyBlockedBorderPaint.strokeWidth = 2.2f * density * strokeVisualScale
            canvas.drawRoundRect(rulerBodyRect, cornerRadius, cornerRadius, rulerBodyBlockedBorderPaint)
        }

        activeStrokeRulerEdge?.let { lockedEdge ->
            val edgeY = lockedEdge.normalSign * halfThick
            rulerLockedEdgePaint.strokeWidth = 2.4f * density * strokeVisualScale
            canvas.drawLine(-halfLen, edgeY, halfLen, edgeY, rulerLockedEdgePaint)
        }

        // 5. Centered upright angle readout badge (e.g. "45°")
        val snapInfo = CanvasRulerMath.snapAngle(state.angleDeg)
        val badgeLabel = CanvasRulerMath.formatAngleLabel(state.angleDeg)
        val badgeScale = safeVisualScale.coerceAtMost(1.5f)
        canvas.save()
        canvas.rotate(-state.angleDeg)
        val badgeHalfW = 24f * density * badgeScale
        val badgeHalfH = 12.5f * density * badgeScale
        rulerBadgeRect.set(-badgeHalfW, -badgeHalfH, badgeHalfW, badgeHalfH)
        if (snapInfo.snapped) {
            rulerBadgeFillPaint.color = Color.argb(232, 36, 36, 41)
            rulerBadgeBorderPaint.color = Color.argb(220, 200, 93, 62)
            rulerBadgeTextPaint.color = Color.WHITE
        } else {
            rulerBadgeFillPaint.color = Color.argb(235, 255, 255, 255)
            rulerBadgeBorderPaint.color = Color.argb(110, 44, 42, 39)
            rulerBadgeTextPaint.color = Color.rgb(36, 35, 32)
        }
        rulerBadgeBorderPaint.strokeWidth = 1.2f * density * badgeScale
        canvas.drawRoundRect(rulerBadgeRect, badgeHalfH, badgeHalfH, rulerBadgeFillPaint)
        canvas.drawRoundRect(rulerBadgeRect, badgeHalfH, badgeHalfH, rulerBadgeBorderPaint)
        rulerBadgeTextPaint.textSize = 11.5f * density * badgeScale
        val textBaseline = -(rulerBadgeTextPaint.descent() + rulerBadgeTextPaint.ascent()) * 0.5f
        canvas.drawText(badgeLabel, 0f, textBaseline, rulerBadgeTextPaint)
        canvas.restore()

        canvas.restore()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(0)
        if (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    val useLoupe = loupeState.active && width > 0 && height > 0 &&
                        hitTestCurrentLoupe(event.x, event.y) == CanvasZoomMath.LoupeHitZone.INSIDE_DRAW
                    val (cx, cy) = screenToCanvasCoords(event.x, event.y, useLoupe)
                    hoverPoint = PointF(cx, cy)
                    invalidate()
                    notifySpotlightOverlayChangedIfNeeded()
                    return true
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    hoverPoint = null
                    invalidate()
                    notifySpotlightOverlayChangedIfNeeded()
                    return true
                }
            }
        }
        return super.onHoverEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return try {
            handleTouchEvent(event)
        } finally {
            notifySpotlightOverlayChangedIfNeeded()
        }
    }

    private fun handleTouchEvent(event: MotionEvent): Boolean {
        // Dedicated Live Canvas Eyedropper sampling mode
        if (isEyedropperActive) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    eyedropperPoint = PointF(event.x, event.y)
                    eyedropperSampledColor = sampleCompositedColorAt(event.x, event.y)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val finalColor = sampleCompositedColorAt(event.x, event.y)
                    eyedropperPoint = null
                    if (isMultiTouchTransforming) {
                        isMultiTouchTransforming = false
                        onViewportTransformingChanged?.invoke(false)
                    }
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onEyedropperColorPicked?.invoke(finalColor.toLong() and 0xFFFFFFFFL)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    eyedropperPoint = null
                    if (isMultiTouchTransforming) {
                        isMultiTouchTransforming = false
                        onViewportTransformingChanged?.invoke(false)
                    }
                    invalidate()
                    return true
                }
                else -> return true
            }
        }

        val action = event.actionMasked
        val pointerCount = event.pointerCount
        if (pointerCount <= 0) return true

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                clearPendingBottomEdgeSwipe()
                springBackAnimator?.cancel()
                springBackAnimator = null
                maxPointersInGesture = 1
                gestureStartTime = event.eventTime
                gestureMoved = false
                isRewinding = false
                notifyRewindActive(active = false, isBack = lastNotifiedRewindBack)
                isMultiTouchTransforming = false
                isTwoFingerLassoTransforming = false
                twoFingerLassoStartedInLoupe = false
                lassoTapCandidate = false
                lassoTapMaxDisplacementPx = 0f
                lassoSecondaryStampCandidate = false
                lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID
                lassoHoldStampTriggeredInGesture = false
                resetSingleFingerRulerDrag()
                isTwoFingerRulerTransforming = false
                twoFingerRulerStartedInLoupe = false
                isStylusBlockedOnRulerBody = false
                activeStrokeRulerEdge = null
                isDraggingLoupe = false
                isPinchingLoupe = false
                isPendingLoupeOrRewind = false
                loupeGestureStartState = null
                loupeGestureAllowsOrbitRewind = false
                hasTriggeredLoupeCloseHaptic = false
                strokeStartedInLoupe = false
                hasTriggeredPinchExitHaptic = false
                hasTriggeredSnapToOneHaptic = false
                isPinchZoomLocked = false
                suppressRemainingPointersUntilUp = false
                gestureStartSpan = 0f
                gestureStartFocusX = 0f
                gestureStartFocusY = 0f
                gestureStartViewScale = viewScale
                gestureStartOffsetX = offsetX
                gestureStartOffsetY = offsetY
                totalGestureAngle = 0f
                cumulativeRewindAngle = 0f
                rewindMode = REWIND_MODE_NONE
                resetRewindOrbitTracking(0f, 0f)
                resetRewindBoundaryState(notify = true)
                activeStrokePointerId = MotionEvent.INVALID_POINTER_ID
                isActiveStrokeStylus = false
                cancelQuickEyedropper(notify = true)
                smartShapeApplied = false
                smartShapePoints = null
                smartShapeBaseResult = null
                smartShapeAdjustBaseDist = 0f
                smartShapeAdjustBaseAngle = 0f
                smartShapeLastLabel = null
                smartShapeSnapAnchors = emptyList()
                liveSnapPreviewAnchors = emptyList()
                onSmartShapeRecognized?.invoke(null)

                val downIndex = event.actionIndex.takeIf { it in 0 until pointerCount } ?: 0
                val downIsStylus = isStylusAtIndex(event, downIndex)
                gestureSawStylus = downIsStylus

                val downX = event.getX(downIndex)
                val downY = event.getY(downIndex)
                if (!trayExpanded && !downIsStylus && isPointInBottomEdgeTrayHotzone(downY)) {
                    pendingBottomEdgeSwipeDownEvent = MotionEvent.obtain(event)
                    pendingBottomEdgeDownPointerId = event.getPointerId(downIndex)
                    pendingBottomEdgeDownX = downX
                    pendingBottomEdgeDownY = downY
                    return true
                }

                if (isPhotoEditMode) {
                    return true
                }

                dispatchSinglePointerDown(event, downIndex, downIsStylus)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                clearPendingBottomEdgeSwipe()
                lassoTapCandidate = false
                cancelPendingQuickEyedropper()
                if (isQuickEyedropperActive) {
                    cancelQuickEyedropper(notify = true)
                    suppressRemainingPointersUntilUp = true
                    invalidate()
                    return true
                }
                val downIndex = event.actionIndex
                val downIsStylus = isStylusAtIndex(event, downIndex)
                val anyStylus = downIsStylus || hasAnyStylusPointer(event)
                if (anyStylus) {
                    gestureSawStylus = true
                }

                // Active stylus stroke always takes precedence over subsequent non-stylus contacts
                if (isDrawingStroke && isActiveStrokeStylus) {
                    cancelPendingQuickEyedropper()
                    notifyDrawingActiveIfPending()
                    return true
                }

                // When palm rejection is enabled and a palm/finger landed first, a subsequent stylus
                // pointer cancels palm-induced pan/transform state and starts a stylus stroke immediately.
                if (palmRejectionEnabled && downIsStylus && downIndex in 0 until pointerCount) {
                    cancelPalmInducedTransformForStylus()
                    startStrokeOrInteractionAtPointer(
                        event = event,
                        pointerIndex = downIndex,
                        isStylus = true,
                        allowLoupeBezelDrag = false
                    )
                    return true
                }

                if (suppressRemainingPointersUntilUp) {
                    return true
                }

                // Multi-touch gestures (pinch zoom, pan, Rewind, two-finger lasso, multi-finger tap)
                // are strictly gated to pure non-stylus pointers with no active stylus stroke.
                if (!allPointersNonStylus(event) || isActiveStrokeStylus) {
                    return true
                }

                maxPointersInGesture = maxOf(maxPointersInGesture, pointerCount)
                val wasDraggingLoupe = isDraggingLoupe
                isDraggingLoupe = false
                val wasLassoStartedInLoupe = strokeStartedInLoupe
                strokeStartedInLoupe = false
                val wasSingleFingerRulerDragging = isSingleFingerRulerDragging
                val wasSingleFingerRulerInLoupe = rulerDragStartedInLoupe
                resetSingleFingerRulerDrag()
                if (isDrawingStroke) {
                    cancelActiveStroke()
                }
                if (pointerCount > 2) {
                    lassoSecondaryStampCandidate = false
                    lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID
                }
                if (pointerCount == 2) {
                    if (activeTool == BrushTool.CUT_LASSO && hasLassoSelection) {
                        isMultiTouchTransforming = false
                        val startedInLoupe = (isDraggingLasso && wasLassoStartedInLoupe) ||
                            (loupeState.active && width > 0 && height > 0 && isTwoFingerGestureHittingCurrentLoupe(event))
                        twoFingerLassoStartedInLoupe = startedInLoupe
                        val primaryIndex = if (isDraggingLasso && activeStrokePointerId != MotionEvent.INVALID_POINTER_ID) {
                            findActiveStrokePointerIndex(event)
                        } else {
                            -1
                        }
                        val secondaryPointerId = if (downIndex in 0 until pointerCount) {
                            event.getPointerId(downIndex)
                        } else {
                            MotionEvent.INVALID_POINTER_ID
                        }
                        val primaryHeldOrMoved = (event.eventTime - gestureStartTime) >= LASSO_HOLD_BEFORE_STAMP_MIN_MS ||
                            gestureMoved ||
                            abs(lassoDragDx) > 0.002f ||
                            abs(lassoDragDy) > 0.002f ||
                            lassoHoldStampTriggeredInGesture
                        val canArmSecondaryStamp = isDraggingLasso &&
                            !downIsStylus &&
                            primaryIndex in 0 until pointerCount &&
                            downIndex in 0 until pointerCount &&
                            secondaryPointerId != MotionEvent.INVALID_POINTER_ID &&
                            secondaryPointerId != activeStrokePointerId &&
                            primaryHeldOrMoved

                        if (!isDraggingLasso) {
                            computeSelectedLassoBounds()?.let { bounds ->
                                lassoPivotX = (bounds.left + bounds.right) * 0.5f
                                lassoPivotY = (bounds.top + bounds.bottom) * 0.5f
                            }
                            lassoDragDx = 0f
                            lassoDragDy = 0f
                            lassoScale = 1f
                            lassoRotationRad = 0f
                            isDraggingLasso = true
                            dryInkDirty = true
                        }
                        prevSpan = getTwoFingerSpan(event)
                        prevFocusX = (event.getX(0) + event.getX(1)) * 0.5f
                        prevFocusY = (event.getY(0) + event.getY(1)) * 0.5f
                        prevAngle = getTwoFingerAngle(event)
                        cumulativeRewindAngle = 0f
                        if (canArmSecondaryStamp) {
                            strokeStartedInLoupe = wasLassoStartedInLoupe
                            isTwoFingerLassoTransforming = false
                            lassoSecondaryStampCandidate = true
                            lassoSecondaryStampPointerId = secondaryPointerId
                            lassoSecondaryStampDownTime = event.eventTime
                            lassoSecondaryStampDownX = event.getX(downIndex)
                            lassoSecondaryStampDownY = event.getY(downIndex)
                            lassoSecondaryStampPrimaryDownX = event.getX(primaryIndex)
                            lassoSecondaryStampPrimaryDownY = event.getY(primaryIndex)
                            lassoSecondaryStampStartSpan = prevSpan
                            lassoSecondaryStampStartAngle = prevAngle
                        } else {
                            lassoSecondaryStampCandidate = false
                            lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID
                            isTwoFingerLassoTransforming = true
                        }
                        invalidate()
                        return true
                    }
                    if (isRulerEffective() && activeTool != BrushTool.CUT_LASSO) {
                        val x0 = event.getX(0)
                        val y0 = event.getY(0)
                        val x1 = event.getX(1)
                        val y1 = event.getY(1)
                        val rulerHitPaddingPx = CanvasRulerMath.TWO_FINGER_HIT_PADDING_DP *
                            resources.displayMetrics.density.coerceAtLeast(1f)
                        val hitsLoupeRuler = !wasSingleFingerRulerDragging &&
                            loupeState.active &&
                            width > 0 &&
                            height > 0 &&
                            isTwoFingerGestureHittingCurrentLoupe(event) &&
                            CanvasRulerMath.isTwoFingerGestureHittingRuler(
                                x0 = x0,
                                y0 = y0,
                                x1 = x1,
                                y1 = y1,
                                state = currentLoupeScreenRulerState(
                                    loupeCx = loupeState.centerXNorm * width.toFloat(),
                                    loupeCy = loupeState.centerYNorm * height.toFloat()
                                ),
                                paddingPx = rulerHitPaddingPx
                            )
                        val startedInLoupe = (wasSingleFingerRulerDragging && wasSingleFingerRulerInLoupe) || hitsLoupeRuler
                        val matchedRuler = startedInLoupe ||
                            wasSingleFingerRulerDragging ||
                            CanvasRulerMath.isTwoFingerGestureHittingRuler(
                                x0 = x0,
                                y0 = y0,
                                x1 = x1,
                                y1 = y1,
                                state = currentScreenRulerState(),
                                paddingPx = rulerHitPaddingPx
                            )
                        if (matchedRuler) {
                            isMultiTouchTransforming = false
                            isPendingLoupeOrRewind = false
                            isPinchingLoupe = false
                            isTwoFingerRulerTransforming = true
                            twoFingerRulerStartedInLoupe = startedInLoupe
                            rawRulerAngleDeg = rulerState.angleDeg
                            lastRulerSnapTargetDeg = CanvasRulerMath.snapAngle(rulerState.angleDeg).snappedTargetDeg
                            prevFocusX = (x0 + x1) * 0.5f
                            prevFocusY = (y0 + y1) * 0.5f
                            prevAngle = getTwoFingerAngle(event)
                            cumulativeRewindAngle = 0f
                            invalidate()
                            return true
                        }
                    }
                    if (loupeState.active &&
                        !isEyedropperActive &&
                        !isQuickEyedropperActive &&
                        width > 0 &&
                        height > 0 &&
                        (wasDraggingLoupe || isTwoFingerGestureHittingCurrentLoupe(event))
                    ) {
                        if (isMultiTouchTransforming) {
                            isMultiTouchTransforming = false
                            onViewportTransformingChanged?.invoke(false)
                        }
                        hasTriggeredLoupeCloseHaptic = CanvasZoomMath.shouldCloseLoupeOnPinchRelease(loupeState.magnification)
                        loupeGestureStartState = loupeState.copy()
                        loupeGestureAllowsOrbitRewind = !wasDraggingLoupe && rewindGestureEnabled
                        isPinchZoomLocked = false
                        prevSpan = getTwoFingerSpan(event)
                        prevFocusX = (event.getX(0) + event.getX(1)) * 0.5f
                        prevFocusY = (event.getY(0) + event.getY(1)) * 0.5f
                        prevAngle = getTwoFingerAngle(event)
                        gestureStartSpan = prevSpan
                        gestureStartFocusX = prevFocusX
                        gestureStartFocusY = prevFocusY
                        gestureStartViewScale = viewScale
                        gestureStartOffsetX = offsetX
                        gestureStartOffsetY = offsetY
                        totalGestureAngle = 0f
                        cumulativeRewindAngle = 0f
                        rewindMode = REWIND_MODE_NONE
                        resetRewindOrbitTracking(prevFocusX, prevFocusY)
                        resetRewindBoundaryState(notify = true)
                        if (wasDraggingLoupe || !rewindGestureEnabled) {
                            isPendingLoupeOrRewind = false
                            isPinchingLoupe = true
                        } else {
                            isPinchingLoupe = false
                            isPendingLoupeOrRewind = true
                        }
                        invalidate()
                        return true
                    }
                    isMultiTouchTransforming = true
                    isRewinding = false
                    isPinchZoomLocked = false
                    pinchCanExitBelowOne = viewScale <= CanvasZoomMath.ZOOM_EXIT_ELIGIBLE_THRESHOLD
                    hasTriggeredSnapToOneHaptic = false
                    onViewportTransformingChanged?.invoke(true)
                    prevSpan = getTwoFingerSpan(event)
                    prevFocusX = (event.getX(0) + event.getX(1)) * 0.5f
                    prevFocusY = (event.getY(0) + event.getY(1)) * 0.5f
                    prevAngle = getTwoFingerAngle(event)
                    gestureStartSpan = prevSpan
                    gestureStartFocusX = prevFocusX
                    gestureStartFocusY = prevFocusY
                    gestureStartViewScale = viewScale
                    gestureStartOffsetX = offsetX
                    gestureStartOffsetY = offsetY
                    totalGestureAngle = 0f
                    cumulativeRewindAngle = 0f
                    rewindMode = REWIND_MODE_NONE
                    resetRewindOrbitTracking(prevFocusX, prevFocusY)
                    resetRewindBoundaryState(notify = true)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val allNonStylus = allPointersNonStylus(event)
                if (!allNonStylus) {
                    gestureSawStylus = true
                }
                if (suppressRemainingPointersUntilUp) {
                    return true
                }
                if (pendingBottomEdgeSwipeDownEvent != null) {
                    val pendingIdx = if (pendingBottomEdgeDownPointerId != MotionEvent.INVALID_POINTER_ID) {
                        event.findPointerIndex(pendingBottomEdgeDownPointerId)
                    } else {
                        0
                    }
                    if (pendingIdx !in 0 until pointerCount) {
                        clearPendingBottomEdgeSwipe()
                        return true
                    }
                    val dx = event.getX(pendingIdx) - pendingBottomEdgeDownX
                    val dy = event.getY(pendingIdx) - pendingBottomEdgeDownY
                    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(1f)
                    if (hypot(dx, dy) <= touchSlop) {
                        return true
                    }
                    if (dy < -touchSlop && abs(dy) > abs(dx) * 1.4f) {
                        clearPendingBottomEdgeSwipe()
                        suppressRemainingPointersUntilUp = true
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onRequestExpandTray?.invoke()
                        return true
                    }
                    if (isPhotoEditMode) {
                        clearPendingBottomEdgeSwipe()
                        suppressRemainingPointersUntilUp = true
                        return true
                    }
                    replayPendingBottomEdgeDown()
                }
                if (isDraggingLoupe && pointerCount == 1 && width > 0 && height > 0) {
                    val wF = width.toFloat()
                    val hF = height.toFloat()
                    val density = resources.displayMetrics.density.coerceAtLeast(1f)
                    val radiusPx = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
                    val targetCxNorm = (event.getX(0) - loupeDragGrabOffsetX) / wF
                    val targetCyNorm = (event.getY(0) - loupeDragGrabOffsetY) / hF
                    val (clampedX, clampedY) = CanvasZoomMath.clampLoupeCenterNorm(
                        cxNorm = targetCxNorm,
                        cyNorm = targetCyNorm,
                        radiusPx = radiusPx,
                        viewWidth = wF,
                        viewHeight = hF
                    )
                    loupeState = loupeState.copy(centerXNorm = clampedX, centerYNorm = clampedY)
                    notifyLoupeGeometryChanged()
                    gestureMoved = true
                    invalidate()
                    return true
                }

                var loupeOrbitAlreadyAdvanced = false
                if (isPendingLoupeOrRewind && pointerCount >= 2 && !isActiveStrokeStylus && allNonStylus && width > 0 && height > 0) {
                    val focusX = (event.getX(0) + event.getX(1)) * 0.5f
                    val focusY = (event.getY(0) + event.getY(1)) * 0.5f
                    val span = getTwoFingerSpan(event)
                    val angle = getTwoFingerAngle(event)

                    var angleDelta = angle - prevAngle
                    while (angleDelta > PI) angleDelta -= (2.0 * PI).toFloat()
                    while (angleDelta < -PI) angleDelta += (2.0 * PI).toFloat()
                    totalGestureAngle += angleDelta
                    advanceRewindOrbitTracking(focusX, focusY)
                    loupeOrbitAlreadyAdvanced = true

                    val safeStartSpan = gestureStartSpan.coerceAtLeast(10f)
                    val spanChangeRatio = abs(span - gestureStartSpan) / safeStartSpan
                    val totalFocusShift = hypot(focusX - gestureStartFocusX, focusY - gestureStartFocusY)
                    val density = resources.displayMetrics.density.coerceAtLeast(1f)
                    val loupePanThresholdPx = LOUPE_ARBITRATION_PAN_THRESHOLD_DP * density

                    if (spanChangeRatio > REWIND_LOCK_OUT_SPAN_RATIO) {
                        isPinchZoomLocked = true
                    }

                    val isLoupePinchOrPan = spanChangeRatio >= LOUPE_ARBITRATION_PINCH_RATIO ||
                        totalFocusShift >= loupePanThresholdPx
                    val canEnterRewind = rewindGestureEnabled &&
                        !isPinchZoomLocked &&
                        spanChangeRatio < REWIND_MAX_ENTER_SPAN_RATIO
                    val twistTriggered = canEnterRewind && abs(totalGestureAngle) >= REWIND_ENTER_ANGLE_RAD
                    val orbitTriggered = canEnterRewind && isRewindOrbitTriggered()

                    if (twistTriggered && !isLoupePinchOrPan) {
                        promoteLoupeGestureToRewind(
                            mode = REWIND_MODE_TWIST,
                            initialDeltaRad = totalGestureAngle,
                            span = span,
                            focusX = focusX,
                            focusY = focusY,
                            angle = angle
                        )
                        return true
                    } else if (orbitTriggered) {
                        val initialOrbitRad = orbitConsistentTurnAngle * orbitDominantSign.toFloat()
                        promoteLoupeGestureToRewind(
                            mode = REWIND_MODE_ORBIT,
                            initialDeltaRad = initialOrbitRad,
                            span = span,
                            focusX = focusX,
                            focusY = focusY,
                            angle = angle
                        )
                        return true
                    } else if (isLoupePinchOrPan) {
                        isPendingLoupeOrRewind = false
                        isPinchingLoupe = true
                        prevSpan = gestureStartSpan
                        prevFocusX = gestureStartFocusX
                        prevFocusY = gestureStartFocusY
                        prevAngle = angle
                        // Fall through immediately into isPinchingLoupe so zero pinch/pan delta is lost
                    } else {
                        prevAngle = angle
                        return true
                    }
                }

                if (isPinchingLoupe && pointerCount >= 2 && !isActiveStrokeStylus && allNonStylus && width > 0 && height > 0) {
                    val focusX = (event.getX(0) + event.getX(1)) * 0.5f
                    val focusY = (event.getY(0) + event.getY(1)) * 0.5f
                    val span = getTwoFingerSpan(event)
                    if (!loupeOrbitAlreadyAdvanced && loupeGestureAllowsOrbitRewind && rewindGestureEnabled && !isPinchZoomLocked) {
                        val angle = getTwoFingerAngle(event)
                        var angleDelta = angle - prevAngle
                        while (angleDelta > PI) angleDelta -= (2.0 * PI).toFloat()
                        while (angleDelta < -PI) angleDelta += (2.0 * PI).toFloat()
                        totalGestureAngle += angleDelta
                        prevAngle = angle
                        advanceRewindOrbitTracking(focusX, focusY)

                        val safeStartSpan = gestureStartSpan.coerceAtLeast(10f)
                        val spanChangeRatio = abs(span - gestureStartSpan) / safeStartSpan
                        if (spanChangeRatio > REWIND_LOCK_OUT_SPAN_RATIO) {
                            isPinchZoomLocked = true
                        } else if (spanChangeRatio < REWIND_MAX_ENTER_SPAN_RATIO) {
                            val twistTriggered = abs(totalGestureAngle) >= REWIND_ENTER_ANGLE_RAD
                            val orbitTriggered = isRewindOrbitTriggered()
                            if (twistTriggered) {
                                promoteLoupeGestureToRewind(
                                    mode = REWIND_MODE_TWIST,
                                    initialDeltaRad = totalGestureAngle,
                                    span = span,
                                    focusX = focusX,
                                    focusY = focusY,
                                    angle = angle
                                )
                                return true
                            } else if (orbitTriggered) {
                                val initialOrbitRad = orbitConsistentTurnAngle * orbitDominantSign.toFloat()
                                promoteLoupeGestureToRewind(
                                    mode = REWIND_MODE_ORBIT,
                                    initialDeltaRad = initialOrbitRad,
                                    span = span,
                                    focusX = focusX,
                                    focusY = focusY,
                                    angle = angle
                                )
                                return true
                            }
                        }
                    }
                    val focusDx = focusX - prevFocusX
                    val focusDy = focusY - prevFocusY
                    val spanDelta = abs(span - prevSpan)
                    if (hypot(focusDx, focusDy) > 6f || spanDelta > 6f) {
                        gestureMoved = true
                    }

                    var nextMag = loupeState.magnification
                    if (prevSpan > 10f && span > 10f) {
                        val scaleFactor = span / prevSpan
                        val step = CanvasZoomMath.computeLoupePinchStep(
                            currentMagnification = nextMag,
                            scaleFactor = scaleFactor,
                            alreadyTriggeredCloseHaptic = hasTriggeredLoupeCloseHaptic
                        )
                        nextMag = step.nextMagnification
                        if (step.enteredCloseThreshold) {
                            hasTriggeredLoupeCloseHaptic = true
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        } else if (step.exitedCloseThreshold) {
                            hasTriggeredLoupeCloseHaptic = false
                        }
                    }

                    val wF = width.toFloat().coerceAtLeast(1f)
                    val hF = height.toFloat().coerceAtLeast(1f)
                    val density = resources.displayMetrics.density.coerceAtLeast(1f)
                    val radiusPx = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
                    val targetCxNorm = loupeState.centerXNorm + focusDx / wF
                    val targetCyNorm = loupeState.centerYNorm + focusDy / hF
                    val (clampedX, clampedY) = CanvasZoomMath.clampLoupeCenterNorm(
                        cxNorm = targetCxNorm,
                        cyNorm = targetCyNorm,
                        radiusPx = radiusPx,
                        viewWidth = wF,
                        viewHeight = hF
                    )

                    val magChanged = abs(nextMag - loupeState.magnification) > 0.001f
                    val posChanged = abs(clampedX - loupeState.centerXNorm) > 0.0001f ||
                        abs(clampedY - loupeState.centerYNorm) > 0.0001f
                    if (magChanged || posChanged) {
                        loupeState = loupeState.copy(
                            centerXNorm = clampedX,
                            centerYNorm = clampedY,
                            magnification = nextMag
                        )
                        if (magChanged) {
                            onLoupeMagnificationChanged?.invoke(
                                CanvasZoomMath.clampLoupeMagnification(nextMag)
                            )
                        }
                        if (posChanged) {
                            notifyLoupeGeometryChanged()
                        }
                    }

                    prevSpan = span
                    prevFocusX = focusX
                    prevFocusY = focusY
                    invalidate()
                    return true
                }

                if (isSingleFingerRulerDragging && pointerCount == 1 && !isActiveStrokeStylus && allNonStylus) {
                    val dragIdx = if (rulerDragPointerId != MotionEvent.INVALID_POINTER_ID) {
                        event.findPointerIndex(rulerDragPointerId)
                    } else {
                        0
                    }
                    if (dragIdx !in 0 until pointerCount) return true
                    val curX = event.getX(dragIdx)
                    val curY = event.getY(dragIdx)
                    val dx = curX - rulerDragLastX
                    val dy = curY - rulerDragLastY
                    if (hypot(dx, dy) > 6f) {
                        gestureMoved = true
                    }
                    val wF = width.toFloat().coerceAtLeast(1f)
                    val hF = height.toFloat().coerceAtLeast(1f)
                    val safeScale = viewScale.coerceAtLeast(CanvasRulerMath.MIN_VIEWPORT_SCALE)
                    val dragEffectiveScale = if (rulerDragStartedInLoupe && loupeState.active) {
                        safeScale * loupeState.magnification.coerceAtLeast(1f)
                    } else {
                        safeScale
                    }
                    val nextCx = (rulerState.centerX + dx / dragEffectiveScale).coerceIn(0f, wF)
                    val nextCy = (rulerState.centerY + dy / dragEffectiveScale).coerceIn(0f, hF)
                    rulerState = rulerState.copy(
                        centerX = nextCx,
                        centerY = nextCy
                    )
                    rulerDragLastX = curX
                    rulerDragLastY = curY
                    invalidate()
                    return true
                }

                if (isTwoFingerRulerTransforming && pointerCount >= 2 && !isActiveStrokeStylus && allNonStylus) {
                    val focusX = (event.getX(0) + event.getX(1)) * 0.5f
                    val focusY = (event.getY(0) + event.getY(1)) * 0.5f
                    val angle = getTwoFingerAngle(event)

                    val focusDx = focusX - prevFocusX
                    val focusDy = focusY - prevFocusY
                    var angleDeltaRad = angle - prevAngle
                    while (angleDeltaRad > PI) angleDeltaRad -= (2.0 * PI).toFloat()
                    while (angleDeltaRad < -PI) angleDeltaRad += (2.0 * PI).toFloat()

                    if (hypot(focusDx, focusDy) > 6f || abs(angleDeltaRad) > 0.03f) {
                        gestureMoved = true
                    }

                    val angleDeltaDeg = Math.toDegrees(angleDeltaRad.toDouble()).toFloat()
                    rawRulerAngleDeg = CanvasRulerMath.normalizeAngleDeg(rawRulerAngleDeg + angleDeltaDeg)
                    val snap = CanvasRulerMath.snapAngle(rawRulerAngleDeg)
                    if (snap.snapped && snap.snappedTargetDeg != lastRulerSnapTargetDeg) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    lastRulerSnapTargetDeg = snap.snappedTargetDeg

                    val wF = width.toFloat().coerceAtLeast(1f)
                    val hF = height.toFloat().coerceAtLeast(1f)
                    val safeScale = viewScale.coerceAtLeast(CanvasRulerMath.MIN_VIEWPORT_SCALE)
                    val effectiveScale = if (twoFingerRulerStartedInLoupe && loupeState.active) {
                        safeScale * loupeState.magnification.coerceAtLeast(1f)
                    } else {
                        safeScale
                    }
                    val nextCx = (rulerState.centerX + focusDx / effectiveScale).coerceIn(0f, wF)
                    val nextCy = (rulerState.centerY + focusDy / effectiveScale).coerceIn(0f, hF)
                    rulerState = rulerState.copy(
                        centerX = nextCx,
                        centerY = nextCy,
                        angleDeg = snap.angleDeg
                    )

                    prevFocusX = focusX
                    prevFocusY = focusY
                    prevAngle = angle
                    invalidate()
                    return true
                }

                if (lassoSecondaryStampCandidate && pointerCount >= 2 && !isActiveStrokeStylus && allNonStylus) {
                    val secondaryIndex = event.findPointerIndex(lassoSecondaryStampPointerId)
                    val primaryIndex = findActiveStrokePointerIndex(event)
                    val slopPx = lassoTapSlopPx()
                    val elapsedMs = event.eventTime - lassoSecondaryStampDownTime
                    val span = getTwoFingerSpan(event)
                    val angle = getTwoFingerAngle(event)
                    var angleDelta = angle - lassoSecondaryStampStartAngle
                    while (angleDelta > PI) angleDelta -= (2.0 * PI).toFloat()
                    while (angleDelta < -PI) angleDelta += (2.0 * PI).toFloat()
                    val secondaryDisp = if (secondaryIndex in 0 until pointerCount) {
                        hypot(
                            event.getX(secondaryIndex) - lassoSecondaryStampDownX,
                            event.getY(secondaryIndex) - lassoSecondaryStampDownY
                        )
                    } else {
                        Float.MAX_VALUE
                    }
                    val primaryDisp = if (primaryIndex in 0 until pointerCount) {
                        hypot(
                            event.getX(primaryIndex) - lassoSecondaryStampPrimaryDownX,
                            event.getY(primaryIndex) - lassoSecondaryStampPrimaryDownY
                        )
                    } else {
                        Float.MAX_VALUE
                    }
                    val spanDelta = abs(span - lassoSecondaryStampStartSpan)
                    val exceededTransformThreshold = secondaryDisp > slopPx ||
                        primaryDisp > slopPx ||
                        spanDelta > slopPx ||
                        abs(angleDelta) > LASSO_SECONDARY_STAMP_ANGLE_SLOP_RAD ||
                        elapsedMs > LASSO_HOLD_STAMP_MAX_DURATION_MS
                    if (!exceededTransformThreshold) {
                        return true
                    }
                    lassoSecondaryStampCandidate = false
                    lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID
                    isTwoFingerLassoTransforming = true
                }

                if (isTwoFingerLassoTransforming && pointerCount >= 2 && !isActiveStrokeStylus && allNonStylus) {
                    val focusX = (event.getX(0) + event.getX(1)) * 0.5f
                    val focusY = (event.getY(0) + event.getY(1)) * 0.5f
                    val span = getTwoFingerSpan(event)
                    val angle = getTwoFingerAngle(event)

                    val focusDx = focusX - prevFocusX
                    val focusDy = focusY - prevFocusY
                    val focusDelta = hypot(focusDx, focusDy)
                    val spanDelta = abs(span - prevSpan)
                    var angleDelta = angle - prevAngle
                    while (angleDelta > PI) angleDelta -= (2.0 * PI).toFloat()
                    while (angleDelta < -PI) angleDelta += (2.0 * PI).toFloat()

                    if (focusDelta > 10f || spanDelta > 12f || abs(angleDelta) > 0.08f) {
                        gestureMoved = true
                    }

                    if (prevSpan > 10f && span > 10f) {
                        val scaleFactor = span / prevSpan
                        lassoScale = (lassoScale * scaleFactor).coerceIn(0.2f, 5.0f)
                    }
                    lassoRotationRad += angleDelta
                    val wF = width.toFloat().coerceAtLeast(1f)
                    val hF = height.toFloat().coerceAtLeast(1f)
                    val safeViewScale = viewScale.coerceAtLeast(0.01f)
                    val effectiveScale = if (twoFingerLassoStartedInLoupe && loupeState.active) {
                        safeViewScale * loupeState.magnification.coerceAtLeast(1f)
                    } else {
                        safeViewScale
                    }
                    lassoDragDx += (focusDx / effectiveScale) / wF
                    lassoDragDy += (focusDy / effectiveScale) / hF

                    prevSpan = span
                    prevFocusX = focusX
                    prevFocusY = focusY
                    prevAngle = angle
                    invalidate()
                    return true
                }

                if (isDraggingLasso && !isTwoFingerLassoTransforming) {
                    val dragIndex = if (activeStrokePointerId != MotionEvent.INVALID_POINTER_ID) {
                        findActiveStrokePointerIndex(event)
                    } else {
                        0
                    }
                    if (dragIndex < 0) return true
                    val dragScreenX = event.getX(dragIndex)
                    val dragScreenY = event.getY(dragIndex)
                    if (lassoTapCandidate) {
                        val disp = hypot(dragScreenX - lassoTapDownScreenX, dragScreenY - lassoTapDownScreenY)
                        if (disp > lassoTapMaxDisplacementPx) lassoTapMaxDisplacementPx = disp
                        if (lassoTapMaxDisplacementPx > lassoTapSlopPx()) {
                            lassoTapCandidate = false
                        }
                    }
                    val normPt = toNormalizedPoint(
                        event,
                        dragIndex,
                        isStylusAtIndex(event, dragIndex),
                        useLoupeMapping = strokeStartedInLoupe
                    )
                    val nextDx = normPt.x - lassoStartNormX
                    val nextDy = normPt.y - lassoStartNormY
                    if (abs(nextDx - lassoDragDx) > 0.002f || abs(nextDy - lassoDragDy) > 0.002f) {
                        gestureMoved = true
                    }
                    lassoDragDx = nextDx
                    lassoDragDy = nextDy
                    invalidate()
                    return true
                }

                if (pointerCount >= 2 && isMultiTouchTransforming && !isActiveStrokeStylus && allNonStylus) {
                    val focusX = (event.getX(0) + event.getX(1)) * 0.5f
                    val focusY = (event.getY(0) + event.getY(1)) * 0.5f
                    val span = getTwoFingerSpan(event)
                    val angle = getTwoFingerAngle(event)

                    val focusDelta = hypot(focusX - prevFocusX, focusY - prevFocusY)
                    val spanDelta = abs(span - prevSpan)
                    var angleDelta = angle - prevAngle
                    while (angleDelta > PI) angleDelta -= (2.0 * PI).toFloat()
                    while (angleDelta < -PI) angleDelta += (2.0 * PI).toFloat()

                    totalGestureAngle += angleDelta
                    val safeStartSpan = gestureStartSpan.coerceAtLeast(10f)
                    val spanChangeRatio = abs(span - gestureStartSpan) / safeStartSpan
                    val totalFocusShift = hypot(focusX - gestureStartFocusX, focusY - gestureStartFocusY)

                    // Pure incremental zero-allocation midpoint orbital curvature & signed sweep tracker
                    val orbitStepDeltaRad = advanceRewindOrbitTracking(focusX, focusY)

                    if (focusDelta > 10f || spanDelta > 12f || abs(angleDelta) > 0.08f ||
                        abs(totalGestureAngle) >= REWIND_ENTER_ANGLE_RAD ||
                        orbitArcLength > 12f
                    ) {
                        gestureMoved = true
                    }

                    var justEnteredRewind = false
                    if (!isRewinding && rewindGestureEnabled && !isPinchZoomLocked) {
                        if (spanChangeRatio > REWIND_LOCK_OUT_SPAN_RATIO) {
                            // Explicit pinch zoom takes priority and locks out Rewind for this gesture
                            isPinchZoomLocked = true
                        } else if (spanChangeRatio < REWIND_MAX_ENTER_SPAN_RATIO) {
                            val twistTriggered = abs(totalGestureAngle) >= REWIND_ENTER_ANGLE_RAD
                            val orbitTriggered = isRewindOrbitTriggered()

                            if (twistTriggered) {
                                enterRewindMode(REWIND_MODE_TWIST, totalGestureAngle)
                                justEnteredRewind = true
                            } else if (orbitTriggered) {
                                val initialOrbitRad = orbitConsistentTurnAngle * orbitDominantSign.toFloat()
                                enterRewindMode(REWIND_MODE_ORBIT, initialOrbitRad)
                                justEnteredRewind = true
                            }
                        }
                    }

                    if (isRewinding && rewindGestureEnabled) {
                        if (!justEnteredRewind) {
                            val activeDeltaRad = if (rewindMode == REWIND_MODE_ORBIT) {
                                orbitStepDeltaRad
                            } else {
                                angleDelta
                            }
                            if (activeDeltaRad != 0f) {
                                processRewindDeltaRad(activeDeltaRad)
                            }
                        }
                    } else if (!isRewinding) {
                        val isPotentialRewindArming = rewindGestureEnabled &&
                            !isPinchZoomLocked &&
                            spanChangeRatio < 0.08f &&
                            (
                                (abs(totalGestureAngle) > 0.03f && totalFocusShift < 20f) ||
                                    (orbitConsistentSegments >= 2 && orbitConsistentTurnAngle > 0.16f)
                                )
                        if (!isPotentialRewindArming && prevSpan > 10f && span > 10f) {
                            val prevScale = viewScale
                            val scaleFactor = span / prevSpan
                            val step = CanvasZoomMath.computePinchZoomStep(
                                currentScale = viewScale,
                                scaleFactor = scaleFactor,
                                canExitBelowOne = pinchCanExitBelowOne,
                                alreadySnappedToOne = hasTriggeredSnapToOneHaptic,
                                alreadyTriggeredExitHaptic = hasTriggeredPinchExitHaptic
                            )
                            pinchCanExitBelowOne = step.canExitBelowOneAfterStep
                            val nextScale = step.nextScale
                            val actualFactor = nextScale / viewScale
                            offsetX = focusX - (focusX - offsetX) * actualFactor + (focusX - prevFocusX)
                            offsetY = focusY - (focusY - offsetY) * actualFactor + (focusY - prevFocusY)
                            viewScale = nextScale
                            clampOffsets()
                            if (step.hitOneSnap) {
                                hasTriggeredSnapToOneHaptic = true
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            } else if (step.resetOneSnap) {
                                hasTriggeredSnapToOneHaptic = false
                            }
                            if (step.enteredExitThreshold) {
                                hasTriggeredPinchExitHaptic = true
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            } else if (step.exitedExitThreshold) {
                                hasTriggeredPinchExitHaptic = false
                            }
                            if (pinchCanExitBelowOne && viewScale < CanvasZoomMath.IDENTITY_SCALE - 0.0005f) {
                                if (!isLivePinchExiting) {
                                    isLivePinchExiting = true
                                    prevPinchExitEventTime = event.eventTime
                                    smoothedPinchExitZoomVelocity = 0f
                                    onPinchExitStart?.invoke()
                                } else {
                                    val dtSec = ((event.eventTime - prevPinchExitEventTime) / 1000f)
                                        .coerceIn(0.004f, 0.05f)
                                    val prevZoom = CanvasZoomMath.mapPinchScaleToCanvasZoomProgress(prevScale)
                                    val nextZoom = CanvasZoomMath.mapPinchScaleToCanvasZoomProgress(viewScale)
                                    val instVel = ((nextZoom - prevZoom) / dtSec).coerceIn(-10f, 10f)
                                    smoothedPinchExitZoomVelocity =
                                        (smoothedPinchExitZoomVelocity * 0.55f + instVel * 0.45f).coerceIn(-8f, 4f)
                                    prevPinchExitEventTime = event.eventTime
                                }
                                onPinchExitUpdate?.invoke(viewScale, offsetX, offsetY)
                            } else if (isLivePinchExiting) {
                                isLivePinchExiting = false
                                prevPinchExitEventTime = 0L
                                smoothedPinchExitZoomVelocity = 0f
                                onPinchExitUpdate?.invoke(CanvasZoomMath.IDENTITY_SCALE, offsetX, offsetY)
                                onPinchExitEnd?.invoke(false, viewScale, 0f)
                            }
                            onViewportChanged?.invoke(viewScale, offsetX, offsetY)
                            invalidate()
                        }
                    }

                    prevSpan = span
                    prevFocusX = focusX
                    prevFocusY = focusY
                    prevAngle = angle
                    return true
                }

                if (isMultiTouchTransforming && pointerCount == 1 && palmRejectionEnabled && !isActiveStrokeStylus && allNonStylus) {
                    offsetX += event.getX(0) - prevFocusX
                    offsetY += event.getY(0) - prevFocusY
                    prevFocusX = event.getX(0)
                    prevFocusY = event.getY(0)
                    clampOffsets()
                    onViewportChanged?.invoke(viewScale, offsetX, offsetY)
                    invalidate()
                    return true
                }

                if (isQuickEyedropperActive) {
                    val idx = event.findPointerIndex(quickEyedropperPointerId)
                        .takeIf { it in 0 until pointerCount } ?: 0
                    val ex = event.getX(idx)
                    val ey = event.getY(idx)
                    eyedropperPoint = PointF(ex, ey)
                    eyedropperSampledColor = sampleCompositedColorAt(ex, ey)
                    invalidate()
                    return true
                }

                if (isDrawingStroke) {
                    val strokeIndex = findActiveStrokePointerIndex(event)
                    if (strokeIndex < 0) return true
                    val strokeIsStylus = isActiveStrokeStylus || isStylusAtIndex(event, strokeIndex)

                    if (smartShapeApplied) {
                        cancelPendingQuickEyedropper()
                        val cur = toNormalizedPoint(event, strokeIndex, strokeIsStylus, strokeStartedInLoupe)
                        lastMovementX = event.getX(strokeIndex)
                        lastMovementY = event.getY(strokeIndex)
                        updateSmartShapeAdjustment(cur)
                        invalidate()
                        return true
                    }

                    val lockedRulerEdge = activeStrokeRulerEdge
                    val screenRulerState = if (lockedRulerEdge != null) {
                        activeRulerStateForStroke(strokeStartedInLoupe)
                    } else {
                        null
                    }
                    val quickSlopPx = if (quickEyedropperPending || photoLongPressPending) quickEyedropperMoveSlopPx() else 0f
                    val histSize = event.historySize

                    val rawCurScreenX = event.getX(strokeIndex)
                    val rawCurScreenY = event.getY(strokeIndex)
                    if (lassoTapCandidate && activeDrawingTool == BrushTool.CUT_LASSO) {
                        val disp = hypot(rawCurScreenX - lassoTapDownScreenX, rawCurScreenY - lassoTapDownScreenY)
                        if (disp > lassoTapMaxDisplacementPx) lassoTapMaxDisplacementPx = disp
                        if (lassoTapMaxDisplacementPx > lassoTapSlopPx()) {
                            lassoTapCandidate = false
                            gestureMoved = true
                        }
                    }
                    val (curScreenX, curScreenY) = if (lockedRulerEdge != null && screenRulerState != null) {
                        CanvasRulerMath.projectPointToEdge(rawCurScreenX, rawCurScreenY, screenRulerState, lockedRulerEdge)
                    } else {
                        rawCurScreenX to rawCurScreenY
                    }

                    // If the loupe auto-followed at the end of the previous batch and the finger is
                    // resting stationary on the rim, skip sampling & re-following so the shifted loupe
                    // center cannot inject a phantom forward line jump.
                    if (strokeStartedInLoupe && hasLoupeLastSampledScreen && loupeMovedSinceLastSample) {
                        var movedBeyondSlop = hypot(
                            curScreenX - loupeLastSampledScreenX,
                            curScreenY - loupeLastSampledScreenY
                        ) > LOUPE_STATIONARY_SLOP_PX
                        if (!movedBeyondSlop && histSize > 0) {
                            for (h in 0 until histSize) {
                                val rawHxScreen = event.getHistoricalX(strokeIndex, h)
                                val rawHyScreen = event.getHistoricalY(strokeIndex, h)
                                val (hxScreen, hyScreen) = if (lockedRulerEdge != null && screenRulerState != null) {
                                    CanvasRulerMath.projectPointToEdge(rawHxScreen, rawHyScreen, screenRulerState, lockedRulerEdge)
                                } else {
                                    rawHxScreen to rawHyScreen
                                }
                                if (hypot(hxScreen - loupeLastSampledScreenX, hyScreen - loupeLastSampledScreenY) > LOUPE_STATIONARY_SLOP_PX) {
                                    movedBeyondSlop = true
                                    break
                                }
                            }
                        }
                        if (!movedBeyondSlop) {
                            return true
                        }
                    }

                    // Map all historical points and the current point against the pre-follow loupe
                    // center anchor BEFORE auto-following, eliminating shiftPx * (1 - 1/mag) / s jumps.
                    for (h in 0 until histSize) {
                        val rawHxScreen = event.getHistoricalX(strokeIndex, h)
                        val rawHyScreen = event.getHistoricalY(strokeIndex, h)
                        if (quickEyedropperPending &&
                            hypot(rawHxScreen - quickEyedropperDownX, rawHyScreen - quickEyedropperDownY) >= quickSlopPx
                        ) {
                            cancelPendingQuickEyedropper()
                            notifyDrawingActiveIfPending()
                        }
                        if (photoLongPressPending &&
                            hypot(rawHxScreen - photoLongPressDownX, rawHyScreen - photoLongPressDownY) >= quickSlopPx
                        ) {
                            cancelPendingPhotoLongPress()
                            notifyDrawingActiveIfPending()
                        }
                        val (hxScreen, hyScreen) = if (lockedRulerEdge != null && screenRulerState != null) {
                            CanvasRulerMath.projectPointToEdge(rawHxScreen, rawHyScreen, screenRulerState, lockedRulerEdge)
                        } else {
                            rawHxScreen to rawHyScreen
                        }
                        val (hCanvasX, hCanvasY) = screenToCanvasCoords(
                            hxScreen,
                            hyScreen,
                            strokeStartedInLoupe,
                            clampToLoupeRadius = (lockedRulerEdge == null)
                        )
                        val hx = hCanvasX / width.toFloat().coerceAtLeast(1f)
                        val hy = hCanvasY / height.toFloat().coerceAtLeast(1f)
                        val hp = calibratePressure(event.getHistoricalPressure(strokeIndex, h), strokeIsStylus)
                        val hTilt = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, strokeIndex, h) * stylusPreset.tiltBoost
                        val hOrient = event.getHistoricalOrientation(strokeIndex, h)
                        activePoints.add(
                            StrokePoint(hx, hy, hp, hTilt, hOrient, event.getHistoricalEventTime(h))
                        )
                    }

                    if (quickEyedropperPending) {
                        if (hypot(rawCurScreenX - quickEyedropperDownX, rawCurScreenY - quickEyedropperDownY) >= quickSlopPx) {
                            cancelPendingQuickEyedropper()
                            notifyDrawingActiveIfPending()
                        } else {
                            quickEyedropperLastX = rawCurScreenX
                            quickEyedropperLastY = rawCurScreenY
                        }
                    }
                    if (photoLongPressPending) {
                        if (hypot(rawCurScreenX - photoLongPressDownX, rawCurScreenY - photoLongPressDownY) >= quickSlopPx) {
                            cancelPendingPhotoLongPress()
                            notifyDrawingActiveIfPending()
                        } else {
                            photoLongPressLastX = rawCurScreenX
                            photoLongPressLastY = rawCurScreenY
                        }
                    }
                    val cur = toNormalizedPointAtScreenCoords(
                        screenX = curScreenX,
                        screenY = curScreenY,
                        event = event,
                        index = strokeIndex,
                        isStylus = strokeIsStylus,
                        useLoupeMapping = strokeStartedInLoupe,
                        clampToLoupeRadius = (lockedRulerEdge == null)
                    )
                    activePoints.add(cur)

                    if (strokeStartedInLoupe) {
                        loupeLastSampledScreenX = curScreenX
                        loupeLastSampledScreenY = curScreenY
                        hasLoupeLastSampledScreen = true
                        loupeMovedSinceLastSample = autoFollowLoupeForTouch(curScreenX, curScreenY)
                    }

                    if (lockedRulerEdge == null && smartShapeEnabled && activeDrawingTool in SMART_SHAPE_CONNECTOR_TOOLS && strokes.isNotEmpty() && width > 0 && height > 0) {
                        val aspect = width.toFloat() / height.toFloat()
                        liveSnapPreviewAnchors = SmartShapeRecognizer.findLiveConnectorSnapAnchors(
                            raw = activePoints,
                            canvasAspectRatio = aspect,
                            existingStrokes = strokes,
                            precomputedTargets = getOrBuildConnectorSnapTargets(aspect)
                        )
                    } else if (liveSnapPreviewAnchors.isNotEmpty()) {
                        liveSnapPreviewAnchors = emptyList()
                    }

                    if (hypot(curScreenX - lastMovementX, curScreenY - lastMovementY) > smartShapeHoldTolerancePx()) {
                        lastMovementX = curScreenX
                        lastMovementY = curScreenY
                        appendWetInkPoints()
                        if (lockedRulerEdge == null && !quickEyedropperPending && !photoLongPressPending) {
                            scheduleSmartShapeCheck()
                        }
                    } else {
                        appendWetInkPoints()
                    }
                    invalidate()
                    return true
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (isStylusBlockedOnRulerBody && isStylusAtIndex(event, event.actionIndex)) {
                    isStylusBlockedOnRulerBody = false
                    invalidate()
                }
                if (suppressRemainingPointersUntilUp) {
                    return true
                }
                if (isDrawingStroke) {
                    val upPointerId = getActionPointerId(event)
                    if (activeStrokePointerId != MotionEvent.INVALID_POINTER_ID && upPointerId == activeStrokePointerId) {
                        notifyDrawingActiveIfPending()
                        commitActiveStroke()
                        cancelActiveStroke()
                        suppressRemainingPointersUntilUp = true
                    }
                    return true
                }
                if (isSingleFingerRulerDragging) {
                    val upPointerId = getActionPointerId(event)
                    if (rulerDragPointerId == MotionEvent.INVALID_POINTER_ID || upPointerId == rulerDragPointerId) {
                        resetSingleFingerRulerDrag()
                        suppressRemainingPointersUntilUp = true
                    }
                    invalidate()
                    return true
                }
                if (isPendingLoupeOrRewind) {
                    if (pointerCount <= 2) {
                        isPendingLoupeOrRewind = false
                        loupeGestureStartState = null
                        loupeGestureAllowsOrbitRewind = false
                        hasTriggeredLoupeCloseHaptic = false
                        if (gestureMoved) {
                            suppressRemainingPointersUntilUp = true
                        }
                    } else {
                        val upIdx = event.actionIndex
                        val p0 = if (upIdx == 0) 1 else 0
                        val p1 = if (upIdx <= 1) 2 else 1
                        prevSpan = hypot(event.getX(p0) - event.getX(p1), event.getY(p0) - event.getY(p1))
                        prevFocusX = (event.getX(p0) + event.getX(p1)) * 0.5f
                        prevFocusY = (event.getY(p0) + event.getY(p1)) * 0.5f
                        prevAngle = atan2(
                            (event.getY(p1) - event.getY(p0)).toDouble(),
                            (event.getX(p1) - event.getX(p0)).toDouble()
                        ).toFloat()
                        gestureStartSpan = prevSpan
                        gestureStartFocusX = prevFocusX
                        gestureStartFocusY = prevFocusY
                        totalGestureAngle = 0f
                        resetRewindOrbitTracking(prevFocusX, prevFocusY)
                    }
                    invalidate()
                    return true
                }
                if (isPinchingLoupe) {
                    if (pointerCount <= 2) {
                        val closed = finishLoupePinch(allowClose = true)
                        if (closed || gestureMoved) {
                            suppressRemainingPointersUntilUp = true
                        }
                    } else {
                        val upIdx = event.actionIndex
                        val p0 = if (upIdx == 0) 1 else 0
                        val p1 = if (upIdx <= 1) 2 else 1
                        prevSpan = hypot(event.getX(p0) - event.getX(p1), event.getY(p0) - event.getY(p1))
                        prevFocusX = (event.getX(p0) + event.getX(p1)) * 0.5f
                        prevFocusY = (event.getY(p0) + event.getY(p1)) * 0.5f
                        prevAngle = atan2(
                            (event.getY(p1) - event.getY(p0)).toDouble(),
                            (event.getX(p1) - event.getX(p0)).toDouble()
                        ).toFloat()
                        gestureStartSpan = prevSpan
                        gestureStartFocusX = prevFocusX
                        gestureStartFocusY = prevFocusY
                        totalGestureAngle = 0f
                        resetRewindOrbitTracking(prevFocusX, prevFocusY)
                    }
                    invalidate()
                    return true
                }
                if (isTwoFingerRulerTransforming) {
                    if (pointerCount <= 2) {
                        isTwoFingerRulerTransforming = false
                        twoFingerRulerStartedInLoupe = false
                        if (gestureMoved) {
                            suppressRemainingPointersUntilUp = true
                        }
                    } else {
                        val upIdx = event.actionIndex
                        val p0 = if (upIdx == 0) 1 else 0
                        val p1 = if (upIdx <= 1) 2 else 1
                        prevFocusX = (event.getX(p0) + event.getX(p1)) * 0.5f
                        prevFocusY = (event.getY(p0) + event.getY(p1)) * 0.5f
                        prevAngle = atan2(
                            (event.getY(p1) - event.getY(p0)).toDouble(),
                            (event.getX(p1) - event.getX(p0)).toDouble()
                        ).toFloat()
                    }
                    invalidate()
                    return true
                }
                if (lassoSecondaryStampCandidate) {
                    val expectedSecondaryId = lassoSecondaryStampPointerId
                    val upPointerId = getActionPointerId(event)
                    val upIndex = event.actionIndex
                    val elapsedMs = event.eventTime - lassoSecondaryStampDownTime
                    val secondaryDisp = if (upIndex in 0 until pointerCount) {
                        hypot(
                            event.getX(upIndex) - lassoSecondaryStampDownX,
                            event.getY(upIndex) - lassoSecondaryStampDownY
                        )
                    } else {
                        Float.MAX_VALUE
                    }
                    lassoSecondaryStampCandidate = false
                    lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID

                    if (pointerCount == 2 &&
                        upPointerId == expectedSecondaryId &&
                        hasLassoSelection &&
                        elapsedMs <= LASSO_HOLD_STAMP_MAX_DURATION_MS &&
                        secondaryDisp <= lassoTapSlopPx()
                    ) {
                        val bounds = computeSelectedLassoBounds()
                        val baseCenterX = if (bounds != null) (bounds.left + bounds.right) * 0.5f else lassoPivotX
                        val baseCenterY = if (bounds != null) (bounds.top + bounds.bottom) * 0.5f else lassoPivotY
                        val stampX = (baseCenterX + lassoDragDx).coerceIn(0f, 1f)
                        val stampY = (baseCenterY + lassoDragDy).coerceIn(0f, 1f)
                        val aspectRatio = if (height > 0) width.toFloat() / height.toFloat() else 1f
                        lassoHoldStampTriggeredInGesture = true
                        gestureMoved = true
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onLassoTapStampRequested?.invoke(
                            stampX,
                            stampY,
                            lassoScale,
                            lassoRotationRad,
                            lassoPivotX,
                            lassoPivotY,
                            aspectRatio
                        )
                        invalidate()
                        return true
                    }

                    if (pointerCount == 2) {
                        val remainingIndex = if (upIndex == 0) 1 else 0
                        val remainingId = event.getPointerId(remainingIndex)
                        if (remainingId != activeStrokePointerId) {
                            activeStrokePointerId = remainingId
                            strokeStartedInLoupe = twoFingerLassoStartedInLoupe
                            val remainingNorm = toNormalizedPoint(
                                event,
                                remainingIndex,
                                isStylusAtIndex(event, remainingIndex),
                                useLoupeMapping = strokeStartedInLoupe
                            )
                            lassoStartNormX = remainingNorm.x - lassoDragDx
                            lassoStartNormY = remainingNorm.y - lassoDragDy
                        }
                    }
                    return true
                }
                if (isTwoFingerLassoTransforming) {
                    if (pointerCount == 2) {
                        val remainingIndex = if (event.actionIndex == 0) 1 else 0
                        activeStrokePointerId = event.getPointerId(remainingIndex)
                        strokeStartedInLoupe = twoFingerLassoStartedInLoupe
                        val remainingNorm = toNormalizedPoint(
                            event,
                            remainingIndex,
                            isStylusAtIndex(event, remainingIndex),
                            useLoupeMapping = strokeStartedInLoupe
                        )
                        lassoStartNormX = remainingNorm.x - lassoDragDx
                        lassoStartNormY = remainingNorm.y - lassoDragDy
                        isTwoFingerLassoTransforming = false
                        twoFingerLassoStartedInLoupe = false
                    } else if (pointerCount > 2) {
                        val upIdx = event.actionIndex
                        val p0 = if (upIdx == 0) 1 else 0
                        val p1 = if (upIdx <= 1) 2 else 1
                        prevSpan = hypot(event.getX(p0) - event.getX(p1), event.getY(p0) - event.getY(p1))
                        prevFocusX = (event.getX(p0) + event.getX(p1)) * 0.5f
                        prevFocusY = (event.getY(p0) + event.getY(p1)) * 0.5f
                        prevAngle = atan2(
                            (event.getY(p1) - event.getY(p0)).toDouble(),
                            (event.getX(p1) - event.getX(p0)).toDouble()
                        ).toFloat()
                    }
                    return true
                }
                if (isRewinding) {
                    isRewinding = false
                    rewindMode = REWIND_MODE_NONE
                    cumulativeRewindAngle = 0f
                    resetRewindBoundaryState(notify = true)
                    notifyRewindActive(active = false, isBack = lastNotifiedRewindBack)
                    onRewindDeltaChanged?.invoke(0)
                    if (isMultiTouchTransforming) {
                        isMultiTouchTransforming = false
                        onViewportTransformingChanged?.invoke(false)
                    }
                    suppressRemainingPointersUntilUp = true
                    return true
                }
                if (isMultiTouchTransforming && pointerCount > 2) {
                    val upIdx = event.actionIndex
                    val p0 = if (upIdx == 0) 1 else 0
                    val p1 = if (upIdx <= 1) 2 else 1
                    prevSpan = hypot(event.getX(p0) - event.getX(p1), event.getY(p0) - event.getY(p1))
                    prevFocusX = (event.getX(p0) + event.getX(p1)) * 0.5f
                    prevFocusY = (event.getY(p0) + event.getY(p1)) * 0.5f
                    prevAngle = atan2(
                        (event.getY(p1) - event.getY(p0)).toDouble(),
                        (event.getX(p1) - event.getX(p0)).toDouble()
                    ).toFloat()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val hadStylusRulerBlock = isStylusBlockedOnRulerBody
                if (hadStylusRulerBlock) {
                    isStylusBlockedOnRulerBody = false
                    invalidate()
                }
                if (pendingBottomEdgeSwipeDownEvent != null) {
                    if (action == MotionEvent.ACTION_UP && !isPhotoEditMode) {
                        replayPendingBottomEdgeDown()
                    } else {
                        clearPendingBottomEdgeSwipe()
                    }
                }
                handler.removeCallbacks(smartShapeRunnable)
                cancelPendingQuickEyedropper()
                if (isQuickEyedropperActive) {
                    val idx = event.findPointerIndex(quickEyedropperPointerId)
                        .takeIf { it in 0 until pointerCount } ?: 0
                    val finalX = event.getX(idx)
                    val finalY = event.getY(idx)
                    val wasUp = action == MotionEvent.ACTION_UP
                    cancelQuickEyedropper(notify = true)
                    if (wasUp) {
                        val finalColor = sampleCompositedColorAt(finalX, finalY)
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onEyedropperColorPicked?.invoke(finalColor.toLong() and 0xFFFFFFFFL)
                    }
                    resetGestureFlags()
                    invalidate()
                    return true
                }
                onRewindDeltaChanged?.invoke(0)
                notifyRewindActive(active = false, isBack = lastNotifiedRewindBack)

                if (suppressRemainingPointersUntilUp) {
                    abortLivePinchExitIfNeeded()
                    cancelActiveStroke()
                    resetGestureFlags()
                    return true
                }

                val gestureDuration = event.eventTime - gestureStartTime
                val canTriggerMultiFingerTap = action == MotionEvent.ACTION_UP &&
                    !gestureSawStylus &&
                    !isActiveStrokeStylus &&
                    allPointersNonStylus(event) &&
                    !gestureMoved &&
                    gestureDuration < 320L
                val isQuickMultiFingerTap = canTriggerMultiFingerTap && maxPointersInGesture >= 2

                if (isSingleFingerRulerDragging) {
                    resetSingleFingerRulerDrag()
                    resetGestureFlags()
                    invalidate()
                    return true
                }

                if (isPendingLoupeOrRewind) {
                    isPendingLoupeOrRewind = false
                    loupeGestureStartState = null
                    loupeGestureAllowsOrbitRewind = false
                    hasTriggeredLoupeCloseHaptic = false
                    if (!isQuickMultiFingerTap) {
                        resetGestureFlags()
                        invalidate()
                        return true
                    }
                }

                if (isPinchingLoupe) {
                    val closed = finishLoupePinch(allowClose = action == MotionEvent.ACTION_UP)
                    if (closed || !isQuickMultiFingerTap) {
                        resetGestureFlags()
                        invalidate()
                        return true
                    }
                }

                if (isTwoFingerRulerTransforming) {
                    isTwoFingerRulerTransforming = false
                    twoFingerRulerStartedInLoupe = false
                    if (!isQuickMultiFingerTap) {
                        resetGestureFlags()
                        invalidate()
                        return true
                    }
                }

                if (isDraggingLasso || isTwoFingerLassoTransforming) {
                    val dx = lassoDragDx
                    val dy = lassoDragDy
                    val scale = lassoScale
                    val rot = lassoRotationRad
                    resetLassoTransformState()
                    dryInkDirty = true
                    invalidate()

                    if (!isQuickMultiFingerTap) {
                        if (action == MotionEvent.ACTION_UP) {
                            val hasTransform = abs(dx) > 0.002f ||
                                abs(dy) > 0.002f ||
                                abs(scale - 1f) > 0.005f ||
                                abs(rot) > 0.005f
                            if (hasTransform) {
                                invalidateLassoLiftedSnapshot(recycleBitmap = false)
                                val aspectRatio = if (height > 0) width.toFloat() / height.toFloat() else 1f
                                onLassoTransformCommitted?.invoke(
                                    selectedLassoIds,
                                    dx,
                                    dy,
                                    scale,
                                    rot,
                                    lassoPivotX,
                                    lassoPivotY,
                                    aspectRatio
                                )
                            }
                        }
                        resetGestureFlags()
                        return true
                    }
                }

                if (canTriggerMultiFingerTap) {
                    if (maxPointersInGesture == 2) {
                        val performed = onUndoRequested?.invoke() ?: false
                        if (performed) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        resetGestureFlags()
                        return true
                    } else if (maxPointersInGesture >= 3) {
                        val performed = onRedoRequested?.invoke() ?: false
                        if (performed) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        resetGestureFlags()
                        return true
                    }
                }

                if (isDraggingLoupe) {
                    isDraggingLoupe = false
                    resetGestureFlags()
                    invalidate()
                    return true
                }

                if (action == MotionEvent.ACTION_UP && CanvasZoomMath.shouldTriggerPinchExitOnRelease(
                        isMultiTouchTransforming = isMultiTouchTransforming,
                        canExitBelowOne = pinchCanExitBelowOne,
                        currentScale = viewScale
                    )
                ) {
                    val finalScale = viewScale
                    val finalVel = smoothedPinchExitZoomVelocity
                    val wasLive = isLivePinchExiting
                    isLivePinchExiting = false
                    prevPinchExitEventTime = 0L
                    smoothedPinchExitZoomVelocity = 0f
                    resetGestureFlags()
                    if (onPinchExitEnd != null) {
                        if (!wasLive) {
                            onPinchExitStart?.invoke()
                            onPinchExitUpdate?.invoke(finalScale, offsetX, offsetY)
                        }
                        onPinchExitEnd?.invoke(true, finalScale, finalVel)
                    } else {
                        onPinchExitRequested?.invoke()
                    }
                    return true
                } else if (action == MotionEvent.ACTION_CANCEL &&
                    (isLivePinchExiting || viewScale < CanvasZoomMath.IDENTITY_SCALE)
                ) {
                    animateViewportBackToIdentity()
                } else if (CanvasZoomMath.shouldSnapBackToIdentityOnRelease(
                        currentScale = viewScale,
                        offsetX = offsetX,
                        offsetY = offsetY,
                        canExitBelowOne = pinchCanExitBelowOne
                    )
                ) {
                    if (isMultiTouchTransforming && !hasTriggeredSnapToOneHaptic &&
                        viewScale in CanvasZoomMath.SNAP_ZONE_LOW..CanvasZoomMath.SNAP_ZONE_HIGH
                    ) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    animateViewportBackToIdentity()
                } else if (isLivePinchExiting || viewScale < CanvasZoomMath.IDENTITY_SCALE) {
                    animateViewportBackToIdentity()
                }

                if (isDrawingStroke && action == MotionEvent.ACTION_UP) {
                    val upPointerId = getActionPointerId(event)
                    if (activeStrokePointerId != MotionEvent.INVALID_POINTER_ID && upPointerId == activeStrokePointerId) {
                        val isOutsideLassoTapDrop = activeDrawingTool == BrushTool.CUT_LASSO &&
                            hasLassoSelection &&
                            lassoTapCandidate &&
                            maxPointersInGesture == 1 &&
                            !gestureMoved &&
                            lassoTapMaxDisplacementPx <= lassoTapSlopPx()
                        if (isOutsideLassoTapDrop) {
                            val hadPhotoSelection = selectedLassoPhotoIds.isNotEmpty()
                            selectedLassoIds = emptySet()
                            selectedLassoPhotoIds = emptySet()
                            selectedLassoNoteIds = emptySet()
                            selectedLassoPolygon = emptyList()
                            resetLassoTransformState()
                            dryInkDirty = true
                            if (hadPhotoSelection) {
                                flattenedCompositeDirty = true
                                invalidateDoubleBufferSnapshotsInCheckpoints()
                                invalidateLoupeSmudgeBaseCacheKey()
                            }
                            onLassoSelectionChanged?.invoke(emptySet())
                            invalidate()
                        } else {
                            notifyDrawingActiveIfPending()
                            commitActiveStroke()
                        }
                    }
                }

                cancelActiveStroke()
                resetGestureFlags()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun isStylusToolType(toolType: Int): Boolean {
        return toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun isStylusAtIndex(event: MotionEvent, index: Int): Boolean {
        return index in 0 until event.pointerCount && isStylusToolType(event.getToolType(index))
    }

    private fun isBarrelEraserForIndex(event: MotionEvent, index: Int): Boolean {
        if (index !in 0 until event.pointerCount) return false
        val toolType = event.getToolType(index)
        return toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (stylusBarrelEraser && (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0)
    }

    private fun hasAnyStylusPointer(event: MotionEvent): Boolean {
        for (i in 0 until event.pointerCount) {
            if (isStylusToolType(event.getToolType(i))) return true
        }
        return false
    }

    private fun allPointersNonStylus(event: MotionEvent): Boolean {
        return !hasAnyStylusPointer(event)
    }

    private fun findActiveStrokePointerIndex(event: MotionEvent): Int {
        if (activeStrokePointerId == MotionEvent.INVALID_POINTER_ID) return -1
        val index = event.findPointerIndex(activeStrokePointerId)
        return if (index in 0 until event.pointerCount) index else -1
    }

    private fun getActionPointerId(event: MotionEvent): Int {
        val index = event.actionIndex
        return if (index in 0 until event.pointerCount) {
            event.getPointerId(index)
        } else {
            MotionEvent.INVALID_POINTER_ID
        }
    }

    private fun cancelPalmInducedTransformForStylus() {
        if (isRewinding) {
            isRewinding = false
            cumulativeRewindAngle = 0f
            notifyRewindActive(active = false, isBack = lastNotifiedRewindBack)
            onRewindDeltaChanged?.invoke(0)
        }
        if (isMultiTouchTransforming) {
            isMultiTouchTransforming = false
            onViewportTransformingChanged?.invoke(false)
        }
        if (viewScale < CanvasZoomMath.IDENTITY_SCALE) {
            resetViewport()
        } else {
            cancelLivePinchExitIfActive()
        }
        if (isDraggingLasso || isTwoFingerLassoTransforming) {
            resetLassoTransformState()
            dryInkDirty = true
        }
        lassoTapCandidate = false
        lassoTapMaxDisplacementPx = 0f
        resetSingleFingerRulerDrag()
        isTwoFingerRulerTransforming = false
        twoFingerRulerStartedInLoupe = false
        isStylusBlockedOnRulerBody = false
        activeStrokeRulerEdge = null
        if (isDrawingStroke) {
            cancelActiveStroke()
        }
        isDraggingLoupe = false
        isPinchingLoupe = false
        isPendingLoupeOrRewind = false
        loupeGestureStartState = null
        loupeGestureAllowsOrbitRewind = false
        hasTriggeredLoupeCloseHaptic = false
        strokeStartedInLoupe = false
        twoFingerLassoStartedInLoupe = false
        isPinchZoomLocked = false
        suppressRemainingPointersUntilUp = false
        hasTriggeredPinchExitHaptic = false
        hasTriggeredSnapToOneHaptic = false
        gestureStartSpan = 0f
        gestureStartFocusX = 0f
        gestureStartFocusY = 0f
        gestureStartViewScale = viewScale
        gestureStartOffsetX = offsetX
        gestureStartOffsetY = offsetY
        totalGestureAngle = 0f
        rewindMode = REWIND_MODE_NONE
        resetRewindOrbitTracking(0f, 0f)
        resetRewindBoundaryState(notify = true)
        maxPointersInGesture = 1
        gestureMoved = true
    }

    internal fun isPointInBottomEdgeTrayHotzone(screenY: Float): Boolean {
        if (height <= 0) return false
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val hotzoneHeightPx = BOTTOM_EDGE_TRAY_HOTZONE_DP * density
        val safeBottomY = (height.toFloat() - bottomEdgeInsetPx).coerceAtLeast(0f)
        val hotzoneTopY = (safeBottomY - hotzoneHeightPx).coerceAtLeast(0f)
        return screenY in hotzoneTopY..height.toFloat()
    }

    private fun clearPendingBottomEdgeSwipe() {
        pendingBottomEdgeSwipeDownEvent?.recycle()
        pendingBottomEdgeSwipeDownEvent = null
        pendingBottomEdgeDownPointerId = MotionEvent.INVALID_POINTER_ID
        pendingBottomEdgeDownX = 0f
        pendingBottomEdgeDownY = 0f
    }

    private fun replayPendingBottomEdgeDown() {
        val savedDown = pendingBottomEdgeSwipeDownEvent ?: return
        pendingBottomEdgeSwipeDownEvent = null
        pendingBottomEdgeDownPointerId = MotionEvent.INVALID_POINTER_ID
        pendingBottomEdgeDownX = 0f
        pendingBottomEdgeDownY = 0f
        try {
            if (isPhotoEditMode) return
            val savedIndex = savedDown.actionIndex.takeIf { it in 0 until savedDown.pointerCount } ?: 0
            val savedIsStylus = isStylusAtIndex(savedDown, savedIndex)
            dispatchSinglePointerDown(savedDown, savedIndex, downIsStylus = savedIsStylus)
        } finally {
            savedDown.recycle()
        }
    }

    private fun dispatchSinglePointerDown(event: MotionEvent, downIndex: Int, downIsStylus: Boolean) {
        if (palmRejectionEnabled && !downIsStylus && activeTool != BrushTool.SMUDGE) {
            val downX = event.getX(downIndex)
            val downY = event.getY(downIndex)
            val loupeHitZone = if (loupeState.active && width > 0 && height > 0) {
                hitTestCurrentLoupe(downX, downY)
            } else {
                CanvasZoomMath.LoupeHitZone.OUTSIDE
            }
            val hitsLoupeBezel = loupeHitZone == CanvasZoomMath.LoupeHitZone.BEZEL_DRAG
            val hitsSelectedLasso = if (!hitsLoupeBezel &&
                activeTool == BrushTool.CUT_LASSO &&
                hasLassoSelection
            ) {
                val useLoupeForHit = loupeHitZone == CanvasZoomMath.LoupeHitZone.INSIDE_DRAW
                val downNorm = toNormalizedPoint(event, downIndex, false, useLoupeForHit)
                isNearSelectedLasso(downNorm.x, downNorm.y)
            } else {
                false
            }
            val hitsRulerBody = !hitsLoupeBezel &&
                !hitsSelectedLasso &&
                isRulerEffective() &&
                activeTool != BrushTool.CUT_LASSO &&
                CanvasRulerMath.isPointInsideRulerBody(
                    downX,
                    downY,
                    activeRulerStateForStroke(loupeHitZone == CanvasZoomMath.LoupeHitZone.INSIDE_DRAW)
                )
            if (!hitsLoupeBezel && !hitsSelectedLasso && !hitsRulerBody) {
                isMultiTouchTransforming = true
                prevFocusX = downX
                prevFocusY = downY
                return
            }
        }

        startStrokeOrInteractionAtPointer(
            event = event,
            pointerIndex = downIndex,
            isStylus = downIsStylus,
            allowLoupeBezelDrag = true
        )
    }

    private fun startStrokeOrInteractionAtPointer(
        event: MotionEvent,
        pointerIndex: Int,
        isStylus: Boolean,
        allowLoupeBezelDrag: Boolean
    ) {
        if (isPhotoEditMode) return
        if (pointerIndex !in 0 until event.pointerCount) return
        val px = event.getX(pointerIndex)
        val py = event.getY(pointerIndex)

        if (loupeState.active && width > 0 && height > 0) {
            when (hitTestCurrentLoupe(px, py)) {
                CanvasZoomMath.LoupeHitZone.BEZEL_DRAG -> {
                    if (allowLoupeBezelDrag) {
                        val loupeCx = loupeState.centerXNorm * width.toFloat()
                        val loupeCy = loupeState.centerYNorm * height.toFloat()
                        isDraggingLoupe = true
                        loupeDragGrabOffsetX = px - loupeCx
                        loupeDragGrabOffsetY = py - loupeCy
                        invalidate()
                        return
                    }
                    strokeStartedInLoupe = false
                }
                CanvasZoomMath.LoupeHitZone.INSIDE_DRAW -> {
                    strokeStartedInLoupe = true
                }
                CanvasZoomMath.LoupeHitZone.OUTSIDE -> {
                    strokeStartedInLoupe = false
                }
            }
        }

        val normPt = toNormalizedPoint(event, pointerIndex, isStylus, strokeStartedInLoupe)

        if (activeTool == BrushTool.CUT_LASSO && hasLassoSelection && isNearSelectedLasso(normPt.x, normPt.y)) {
            isDraggingLasso = true
            isTwoFingerLassoTransforming = false
            twoFingerLassoStartedInLoupe = false
            lassoTapCandidate = event.pointerCount == 1 && maxPointersInGesture == 1
            lassoTapDownScreenX = px
            lassoTapDownScreenY = py
            lassoTapMaxDisplacementPx = 0f
            activeStrokePointerId = event.getPointerId(pointerIndex)
            lassoStartNormX = normPt.x
            lassoStartNormY = normPt.y
            lassoDragDx = 0f
            lassoDragDy = 0f
            lassoScale = 1f
            lassoRotationRad = 0f
            dryInkDirty = true
            invalidate()
            return
        }

        val barrelPressed = isBarrelEraserForIndex(event, pointerIndex)
        activeDrawingTool = if (barrelPressed) BrushTool.ERASER else activeTool
        if (activeDrawingTool == BrushTool.CUT_LASSO && hasLassoSelection) {
            lassoTapCandidate = event.pointerCount == 1 && maxPointersInGesture == 1
            lassoTapDownScreenX = px
            lassoTapDownScreenY = py
            lassoTapMaxDisplacementPx = 0f
        } else {
            lassoTapCandidate = false
            lassoTapMaxDisplacementPx = 0f
        }
        activeRollerPatternId = if (activeDrawingTool == BrushTool.ROLLER) {
            RollerPatternSelection.current.id
        } else {
            null
        }
        activeSpotlightEraseMask = activeDrawingTool == BrushTool.SPOTLIGHT &&
            SpotlightModeSelection.current == SpotlightMode.RESTORE_DIM
        val screenRulerState = if (isRulerEffective()) {
            activeRulerStateForStroke(strokeStartedInLoupe)
        } else {
            null
        }
        if (screenRulerState != null &&
            activeDrawingTool != BrushTool.CUT_LASSO &&
            CanvasRulerMath.isPointInsideRulerBody(px, py, screenRulerState)
        ) {
            cancelPendingQuickEyedropper()
            activeStrokeRulerEdge = null
            if (!isStylus && event.pointerCount == 1) {
                isSingleFingerRulerDragging = true
                rulerDragStartedInLoupe = strokeStartedInLoupe
                rulerDragPointerId = event.getPointerId(pointerIndex)
                rulerDragLastX = px
                rulerDragLastY = py
            } else if (isStylus) {
                isStylusBlockedOnRulerBody = true
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            invalidate()
            return
        }
        val lockedRulerEdge = if (
            screenRulerState != null &&
            activeDrawingTool != BrushTool.CUT_LASSO
        ) {
            val lockThresholdPx = CanvasRulerMath.EDGE_LOCK_THRESHOLD_DP *
                resources.displayMetrics.density.coerceAtLeast(1f)
            CanvasRulerMath.findNearestLockEdge(px, py, screenRulerState, lockThresholdPx)
        } else {
            null
        }
        activeStrokeRulerEdge = lockedRulerEdge
        val (startScreenX, startScreenY) = if (lockedRulerEdge != null && screenRulerState != null) {
            CanvasRulerMath.projectPointToEdge(px, py, screenRulerState, lockedRulerEdge)
        } else {
            px to py
        }
        val startNormPt = if (lockedRulerEdge != null) {
            toNormalizedPointAtScreenCoords(
                screenX = startScreenX,
                screenY = startScreenY,
                event = event,
                index = pointerIndex,
                isStylus = isStylus,
                useLoupeMapping = strokeStartedInLoupe,
                clampToLoupeRadius = false
            )
        } else {
            normPt
        }
        isDrawingStroke = true
        activeStrokePointerId = event.getPointerId(pointerIndex)
        isActiveStrokeStylus = isStylus
        activePoints.clear()
        activePoints.add(startNormPt)
        if (strokeStartedInLoupe) {
            loupeLastSampledScreenX = startScreenX
            loupeLastSampledScreenY = startScreenY
            hasLoupeLastSampledScreen = true
            loupeMovedSinceLastSample = false
        } else {
            resetLoupeStrokeFollowTracking()
        }
        lastMovementX = startScreenX
        lastMovementY = startScreenY
        val rulerHitPaddingPx = CanvasRulerMath.TWO_FINGER_HIT_PADDING_DP *
            resources.displayMetrics.density.coerceAtLeast(1f)
        val hitsPhysicalRuler = screenRulerState != null && (
            lockedRulerEdge != null ||
                CanvasRulerMath.isPointOnRuler(px, py, screenRulerState, rulerHitPaddingPx)
            )
        val isTiltedStylus = isStylus &&
            event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex) > STYLUS_TILT_IMMEDIATE_INK_THRESHOLD
        val hitPhotoForLongPress = if (
            event.pointerCount == 1 &&
            maxPointersInGesture == 1 &&
            !isStylus &&
            !palmRejectionEnabled &&
            !isEyedropperActive &&
            !isQuickEyedropperActive &&
            !isPhotoEditMode &&
            !CanvasRulerSelection.currentPhotoEditMode &&
            activeDrawingTool != BrushTool.CUT_LASSO &&
            !hasLassoSelection &&
            !loupeState.active &&
            !barrelPressed &&
            !hitsPhysicalRuler &&
            photos.isNotEmpty() &&
            width > 0 &&
            height > 0
        ) {
            val (canvasX, canvasY) = screenToCanvasCoords(px, py, useLoupeMapping = false)
            CollagePhotoRenderer.hitTestPhoto(
                photos = photos,
                canvasX = canvasX,
                canvasY = canvasY,
                canvasWidth = width.toFloat(),
                canvasHeight = height.toFloat()
            )
        } else {
            null
        }
        val canArmQuickEyedropper = hitPhotoForLongPress == null &&
            event.pointerCount == 1 &&
            maxPointersInGesture == 1 &&
            (!palmRejectionEnabled || isStylus) &&
            !isEyedropperActive &&
            activeDrawingTool != BrushTool.CUT_LASSO &&
            activeDrawingTool != BrushTool.ERASER &&
            activeDrawingTool != BrushTool.SPOTLIGHT &&
            activeDrawingTool != BrushTool.SMUDGE &&
            !hasLassoSelection &&
            !isPhotoEditMode &&
            !CanvasRulerSelection.currentPhotoEditMode &&
            (!loupeState.active || strokeStartedInLoupe) &&
            !barrelPressed &&
            !isTiltedStylus &&
            !hitsPhysicalRuler
        if (hitPhotoForLongPress != null) {
            cancelPendingQuickEyedropper()
            drawingActiveNotified = false
            photoLongPressDownX = px
            photoLongPressDownY = py
            photoLongPressLastX = px
            photoLongPressLastY = py
            photoLongPressPointerId = activeStrokePointerId
            photoLongPressTargetId = hitPhotoForLongPress.id
            photoLongPressPending = true
            handler.removeCallbacks(photoLongPressRunnable)
            handler.postDelayed(photoLongPressRunnable, PHOTO_LONG_PRESS_MS)
            beginWetInkStroke()
            invalidate()
        } else if (canArmQuickEyedropper) {
            cancelPendingPhotoLongPress()
            drawingActiveNotified = false
            quickEyedropperDownX = px
            quickEyedropperDownY = py
            quickEyedropperLastX = px
            quickEyedropperLastY = py
            quickEyedropperPointerId = activeStrokePointerId
            quickEyedropperPending = true
            handler.removeCallbacks(quickEyedropperRunnable)
            handler.postDelayed(quickEyedropperRunnable, QUICK_EYEDROPPER_LONG_PRESS_MS)
            beginWetInkStroke()
            invalidate()
        } else {
            cancelPendingQuickEyedropper()
            cancelPendingPhotoLongPress()
            drawingActiveNotified = true
            beginWetInkStroke()
            onDrawingActiveChanged?.invoke(true)
            if (lockedRulerEdge == null) {
                scheduleSmartShapeCheck()
            }
            invalidate()
        }
    }

    private fun notifyDrawingActiveIfPending() {
        if (drawingActiveNotified) return
        drawingActiveNotified = true
        onDrawingActiveChanged?.invoke(true)
        if (activeStrokeRulerEdge == null && !quickEyedropperPending && !photoLongPressPending) {
            scheduleSmartShapeCheck()
        }
    }

    private fun notifyRewindActive(active: Boolean, isBack: Boolean) {
        if (active) {
            if (!lastNotifiedRewindActive || lastNotifiedRewindBack != isBack) {
                lastNotifiedRewindActive = true
                lastNotifiedRewindBack = isBack
                onRewindActiveChanged?.invoke(true, isBack)
            }
        } else if (lastNotifiedRewindActive) {
            lastNotifiedRewindActive = false
            onRewindActiveChanged?.invoke(false, isBack)
        }
    }

    private fun notifyRewindBoundary(boundary: RewindBoundaryState) {
        if (lastNotifiedRewindBoundary != boundary) {
            lastNotifiedRewindBoundary = boundary
            onRewindBoundaryChanged?.invoke(boundary)
        }
    }

    private fun resetRewindOrbitTracking(anchorX: Float, anchorY: Float) {
        orbitAnchorX = anchorX
        orbitAnchorY = anchorY
        orbitPrevDirX = 0f
        orbitPrevDirY = 0f
        orbitHasPrevDir = false
        orbitArcLength = 0f
        orbitSignedTurnAngle = 0f
        orbitAbsTurnAngle = 0f
        orbitConsistentTurnAngle = 0f
        orbitConsistentArcLength = 0f
        orbitConsistentSegments = 0
        orbitDominantSign = 0
        orbitStraightRunPx = 0f
    }

    private fun advanceRewindOrbitTracking(focusX: Float, focusY: Float): Float {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val minChordPx = if (isRewinding && rewindMode == REWIND_MODE_ORBIT) {
            maxOf(5f, 2.0f * density)
        } else {
            maxOf(8f, 3.5f * density)
        }
        var orbitStepDeltaRad = 0f
        val segDx = focusX - orbitAnchorX
        val segDy = focusY - orbitAnchorY
        val segLen = hypot(segDx, segDy)
        if (segLen >= minChordPx) {
            val ux = segDx / segLen
            val uy = segDy / segLen
            if (orbitHasPrevDir) {
                val cross = orbitPrevDirX * uy - orbitPrevDirY * ux
                val dot = orbitPrevDirX * ux + orbitPrevDirY * uy
                val rawTurn = atan2(cross.toDouble(), dot.toDouble()).toFloat()
                if (abs(rawTurn) <= REWIND_ORBIT_UTURN_GUARD_RAD) {
                    orbitStepDeltaRad = rawTurn
                    orbitArcLength += segLen
                    orbitSignedTurnAngle += rawTurn
                    orbitAbsTurnAngle += abs(rawTurn)
                    if (abs(rawTurn) >= REWIND_ORBIT_MIN_SEGMENT_TURN_RAD) {
                        val turnSign = if (rawTurn > 0f) 1 else -1
                        if (orbitDominantSign == 0 || orbitDominantSign == turnSign) {
                            orbitDominantSign = turnSign
                            orbitConsistentTurnAngle += abs(rawTurn)
                            orbitConsistentArcLength += segLen
                            orbitConsistentSegments++
                            orbitStraightRunPx = 0f
                        } else {
                            orbitDominantSign = turnSign
                            orbitConsistentTurnAngle = abs(rawTurn)
                            orbitConsistentArcLength = segLen
                            orbitConsistentSegments = 1
                            orbitStraightRunPx = 0f
                        }
                    } else {
                        orbitStraightRunPx += segLen
                        if (orbitStraightRunPx >= REWIND_ORBIT_STRAIGHT_RESET_PX) {
                            orbitDominantSign = 0
                            orbitConsistentTurnAngle = 0f
                            orbitConsistentArcLength = 0f
                            orbitConsistentSegments = 0
                        }
                    }
                } else {
                    // Sharp U-turn reversal: reset tangent without injecting a +/-PI spike
                    orbitDominantSign = 0
                    orbitConsistentTurnAngle = 0f
                    orbitConsistentArcLength = 0f
                    orbitConsistentSegments = 0
                    orbitStraightRunPx = 0f
                }
            }
            orbitPrevDirX = ux
            orbitPrevDirY = uy
            orbitHasPrevDir = true
            orbitAnchorX = focusX
            orbitAnchorY = focusY
        }
        return orbitStepDeltaRad
    }

    private fun isRewindOrbitTriggered(): Boolean {
        val orbitCurvature = if (orbitConsistentArcLength > 0f) {
            orbitConsistentTurnAngle / orbitConsistentArcLength
        } else {
            0f
        }
        val orbitMonotonicity = if (orbitAbsTurnAngle > 0f) {
            abs(orbitSignedTurnAngle) / orbitAbsTurnAngle
        } else {
            0f
        }
        return orbitDominantSign != 0 &&
            orbitConsistentSegments >= REWIND_ORBIT_MIN_SEGMENTS &&
            orbitConsistentTurnAngle >= REWIND_ORBIT_ENTER_ANGLE_RAD &&
            orbitCurvature >= REWIND_ORBIT_MIN_CURVATURE_RAD_PER_PX &&
            (orbitMonotonicity >= REWIND_ORBIT_MIN_MONOTONICITY ||
                orbitConsistentTurnAngle >= REWIND_ORBIT_ENTER_ANGLE_RAD * 1.25f)
    }

    private fun restoreLoupeSnapshotIfNeeded() {
        val snapshot = loupeGestureStartState ?: return
        val magChanged = abs(loupeState.magnification - snapshot.magnification) > 0.001f
        val posChanged = abs(loupeState.centerXNorm - snapshot.centerXNorm) > 0.0001f ||
            abs(loupeState.centerYNorm - snapshot.centerYNorm) > 0.0001f ||
            loupeState.active != snapshot.active
        if (magChanged || posChanged) {
            loupeState = snapshot
            if (magChanged) {
                onLoupeMagnificationChanged?.invoke(
                    CanvasZoomMath.clampLoupeMagnification(snapshot.magnification)
                )
            }
            if (posChanged) {
                notifyLoupeGeometryChanged()
            }
        }
    }

    private fun promoteLoupeGestureToRewind(
        mode: Int,
        initialDeltaRad: Float,
        span: Float,
        focusX: Float,
        focusY: Float,
        angle: Float
    ) {
        restoreLoupeSnapshotIfNeeded()
        loupeGestureStartState = null
        loupeGestureAllowsOrbitRewind = false
        isPendingLoupeOrRewind = false
        isPinchingLoupe = false
        hasTriggeredLoupeCloseHaptic = false
        isMultiTouchTransforming = true
        isPinchZoomLocked = false
        pinchCanExitBelowOne = viewScale <= CanvasZoomMath.ZOOM_EXIT_ELIGIBLE_THRESHOLD
        hasTriggeredSnapToOneHaptic = false
        onViewportTransformingChanged?.invoke(true)
        enterRewindMode(mode, initialDeltaRad)
        prevSpan = span
        prevFocusX = focusX
        prevFocusY = focusY
        prevAngle = angle
        invalidate()
    }

    private fun resetRewindBoundaryState(notify: Boolean) {
        rewindBoundaryState = RewindBoundaryState.NONE
        rewindOvertravelRad = 0f
        rewindDampingOffsetDeg = 0f
        visualRewindDialDeg = rewindBaseDialDeg
        hasTriggeredBoundaryStopHaptic = false
        if (notify) {
            notifyRewindBoundary(RewindBoundaryState.NONE)
        }
    }

    private fun restoreViewportSnapshotIfNeeded() {
        val changed = abs(viewScale - gestureStartViewScale) > 0.0001f ||
            abs(offsetX - gestureStartOffsetX) > 0.01f ||
            abs(offsetY - gestureStartOffsetY) > 0.01f
        if (changed) {
            viewScale = gestureStartViewScale
            offsetX = gestureStartOffsetX
            offsetY = gestureStartOffsetY
            clampOffsets()
            onViewportChanged?.invoke(viewScale, offsetX, offsetY)
            invalidate()
        }
    }

    private fun enterRewindMode(mode: Int, initialDeltaRad: Float) {
        restoreViewportSnapshotIfNeeded()
        abortLivePinchExitIfNeeded()
        isRewinding = true
        rewindMode = mode
        gestureMoved = true
        cumulativeRewindAngle = 0f
        rewindBoundaryState = RewindBoundaryState.NONE
        rewindOvertravelRad = 0f
        rewindDampingOffsetDeg = 0f
        hasTriggeredBoundaryStopHaptic = false
        notifyRewindBoundary(RewindBoundaryState.NONE)
        notifyRewindActive(active = true, isBack = initialDeltaRad < 0f)
        processRewindDeltaRad(initialDeltaRad)
    }

    private fun enterRewindBoundary(boundary: RewindBoundaryState, overtravelDeltaRad: Float) {
        val isFirstImpact = rewindBoundaryState != boundary
        rewindBoundaryState = boundary
        cumulativeRewindAngle = 0f
        if (isFirstImpact) {
            rewindOvertravelRad = overtravelDeltaRad
            if (!hasTriggeredBoundaryStopHaptic) {
                hasTriggeredBoundaryStopHaptic = true
                performHapticFeedback(REWIND_BOUNDARY_STOP_HAPTIC)
            }
        } else {
            rewindOvertravelRad += overtravelDeltaRad
        }
        rewindDampingOffsetDeg = computeBoundaryDampingDeg(rewindOvertravelRad)
        visualRewindDialDeg = rewindBaseDialDeg + rewindDampingOffsetDeg
        notifyRewindBoundary(boundary)
        onRewindAngleChanged?.invoke(visualRewindDialDeg)
    }

    private fun processRewindDeltaRad(deltaRad: Float) {
        if (deltaRad < -REWIND_DIRECTION_EPSILON) {
            notifyRewindActive(active = true, isBack = true)
        } else if (deltaRad > REWIND_DIRECTION_EPSILON) {
            notifyRewindActive(active = true, isBack = false)
        }

        // Handle active boundary stop: damp continued same-direction push, release immediately on reverse
        if (rewindBoundaryState == RewindBoundaryState.AT_EARLIEST) {
            if (deltaRad <= 0f) {
                enterRewindBoundary(RewindBoundaryState.AT_EARLIEST, deltaRad)
                return
            } else if (deltaRad > REWIND_DIRECTION_EPSILON) {
                resetRewindBoundaryState(notify = true)
                cumulativeRewindAngle = 0f
            } else {
                return
            }
        } else if (rewindBoundaryState == RewindBoundaryState.AT_LATEST) {
            if (deltaRad >= 0f) {
                enterRewindBoundary(RewindBoundaryState.AT_LATEST, deltaRad)
                return
            } else if (deltaRad < -REWIND_DIRECTION_EPSILON) {
                resetRewindBoundaryState(notify = true)
                cumulativeRewindAngle = 0f
            } else {
                return
            }
        }

        // Fast-path boundary check against synced canUndo/canRedo state
        if (deltaRad < -REWIND_DIRECTION_EPSILON && !canUndoHistory) {
            enterRewindBoundary(RewindBoundaryState.AT_EARLIEST, deltaRad)
            return
        }
        if (deltaRad > REWIND_DIRECTION_EPSILON && !canRedoHistory) {
            enterRewindBoundary(RewindBoundaryState.AT_LATEST, deltaRad)
            return
        }

        cumulativeRewindAngle += deltaRad
        val deltaDeg = Math.toDegrees(deltaRad.toDouble()).toFloat()
        rewindBaseDialDeg += deltaDeg
        visualRewindDialDeg = rewindBaseDialDeg
        onRewindAngleChanged?.invoke(visualRewindDialDeg)

        while (cumulativeRewindAngle <= -REWIND_STEP_THRESHOLD_RAD) {
            val performed = onUndoRequested?.invoke() ?: false
            if (performed) {
                cumulativeRewindAngle += REWIND_STEP_THRESHOLD_RAD
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onRewindDeltaChanged?.invoke(-1)
            } else {
                enterRewindBoundary(RewindBoundaryState.AT_EARLIEST, cumulativeRewindAngle)
                break
            }
        }
        while (cumulativeRewindAngle >= REWIND_STEP_THRESHOLD_RAD) {
            val performed = onRedoRequested?.invoke() ?: false
            if (performed) {
                cumulativeRewindAngle -= REWIND_STEP_THRESHOLD_RAD
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onRewindDeltaChanged?.invoke(1)
            } else {
                enterRewindBoundary(RewindBoundaryState.AT_LATEST, cumulativeRewindAngle)
                break
            }
        }
    }

    private fun commitActiveStroke() {
        val finalPts = smartShapePoints ?: activePoints.toList()
        if (finalPts.isEmpty()) return
        if (activeDrawingTool == BrushTool.CUT_LASSO) {
            val wF = width.toFloat().coerceAtLeast(1f)
            val hF = height.toFloat().coerceAtLeast(1f)
            val polygonHandler = onLassoPolygonCommitted
            if (polygonHandler != null) {
                val noteTopSafeOffsetsNormY = computeNoteTopSafeOffsetsNormY(hF)
                polygonHandler.invoke(finalPts, wF, hF, noteTopSafeOffsetsNormY)
            } else {
                val clipResult = LassoStrokeGeometry.clipStrokesForLassoPolygon(
                    strokes = strokes,
                    lassoPolygon = finalPts,
                    canvasWidth = wF,
                    canvasHeight = hF
                )
                selectedLassoPolygon = if (clipResult.hitOriginalStrokeIds.isNotEmpty()) {
                    LassoStrokeGeometry.normalizeLassoOutlinePolygon(finalPts)
                } else {
                    emptyList()
                }
                onLassoSelectionChanged?.invoke(clipResult.hitOriginalStrokeIds)
            }
        } else {
            val committedId = activeStrokeId ?: "s_${UUID.randomUUID()}"
            activeStrokeId = null
            val isSpotlightMaskRestore = activeDrawingTool == BrushTool.SPOTLIGHT && activeSpotlightEraseMask
            val committed = CanvasStroke(
                id = committedId,
                tool = activeDrawingTool.name,
                colorArgb = activeColorArgb,
                baseSize = activeDrawingTool.defaultSize,
                opacity = 1f,
                isSoftEraser = if (isSpotlightMaskRestore) true else eraserSoftness == EraserSoftness.SOFT,
                isSmartShape = smartShapeApplied,
                points = finalPts,
                patternId = if (activeDrawingTool == BrushTool.ROLLER) {
                    activeRollerPatternId ?: RollerPatternSelection.current.id
                } else {
                    null
                },
                spotlightEraseMask = isSpotlightMaskRestore
            )
            val smartShapeCallback = onSmartShapeStrokeCompleted
            if (smartShapeApplied && smartShapePoints != null && activePoints.isNotEmpty() && smartShapeCallback != null) {
                val rawStroke = committed.copy(
                    id = "${committedId}_raw",
                    isSmartShape = false,
                    points = activePoints.toList()
                )
                smartShapeCallback.invoke(rawStroke, committed)
            } else {
                onStrokeCompleted?.invoke(committed)
            }
        }
    }

    private fun cancelActiveStroke() {
        handler.removeCallbacks(smartShapeRunnable)
        cancelPendingQuickEyedropper()
        cancelPendingPhotoLongPress()
        strokeStartedInLoupe = false
        resetLoupeStrokeFollowTracking()
        activeStrokeRulerEdge = null
        activeStrokePointerId = MotionEvent.INVALID_POINTER_ID
        isActiveStrokeStylus = false
        activeRollerPatternId = null
        activeSpotlightEraseMask = false
        activeStrokeId = null
        if (isDrawingStroke) {
            val wasDrawingActiveNotified = drawingActiveNotified
            isDrawingStroke = false
            drawingActiveNotified = false
            activePoints.clear()
            smartShapePoints = null
            smartShapeBaseResult = null
            smartShapeAdjustBaseDist = 0f
            smartShapeAdjustBaseAngle = 0f
            smartShapeLastLabel = null
            smartShapeSnapAnchors = emptyList()
            liveSnapPreviewAnchors = emptyList()
            smartShapeApplied = false
            if (wetInkHasContent || liveStrokeSession.isActive) {
                clearWetInkLayer()
                liveStrokeSession.reset()
            }
            if (loupeHdWetInkHasContent || loupeLiveStrokeSession.isActive) {
                clearLoupeHdWetInkCache(recycleBitmap = false)
            }
            if (wasDrawingActiveNotified) {
                onDrawingActiveChanged?.invoke(false)
            }
            invalidate()
            notifySpotlightOverlayChangedIfNeeded()
        }
    }

    private fun resetSingleFingerRulerDrag() {
        isSingleFingerRulerDragging = false
        rulerDragStartedInLoupe = false
        rulerDragPointerId = MotionEvent.INVALID_POINTER_ID
        rulerDragLastX = 0f
        rulerDragLastY = 0f
    }

    private fun resetGestureFlags() {
        if (isMultiTouchTransforming) {
            onViewportTransformingChanged?.invoke(false)
        }
        notifyRewindActive(active = false, isBack = lastNotifiedRewindBack)
        resetRewindBoundaryState(notify = true)
        isMultiTouchTransforming = false
        resetSingleFingerRulerDrag()
        isTwoFingerRulerTransforming = false
        twoFingerRulerStartedInLoupe = false
        isStylusBlockedOnRulerBody = false
        lassoTapCandidate = false
        lassoTapMaxDisplacementPx = 0f
        lassoSecondaryStampCandidate = false
        lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID
        lassoHoldStampTriggeredInGesture = false
        activeStrokeRulerEdge = null
        isRewinding = false
        rewindMode = REWIND_MODE_NONE
        isPinchZoomLocked = false
        suppressRemainingPointersUntilUp = false
        isDraggingLoupe = false
        isPinchingLoupe = false
        isPendingLoupeOrRewind = false
        loupeGestureStartState = null
        loupeGestureAllowsOrbitRewind = false
        hasTriggeredLoupeCloseHaptic = false
        strokeStartedInLoupe = false
        twoFingerLassoStartedInLoupe = false
        resetLoupeStrokeFollowTracking()
        activeStrokePointerId = MotionEvent.INVALID_POINTER_ID
        isActiveStrokeStylus = false
        gestureSawStylus = false
        maxPointersInGesture = 0
        gestureStartSpan = 0f
        gestureStartFocusX = 0f
        gestureStartFocusY = 0f
        gestureStartViewScale = viewScale
        gestureStartOffsetX = offsetX
        gestureStartOffsetY = offsetY
        totalGestureAngle = 0f
        cumulativeRewindAngle = 0f
        resetRewindOrbitTracking(0f, 0f)
        hasTriggeredPinchExitHaptic = false
        hasTriggeredSnapToOneHaptic = false
        pinchCanExitBelowOne = true
        clearPendingBottomEdgeSwipe()
    }

    private fun cancelPendingQuickEyedropper() {
        handler.removeCallbacks(quickEyedropperRunnable)
        quickEyedropperPending = false
    }

    private fun cancelPendingPhotoLongPress() {
        handler.removeCallbacks(photoLongPressRunnable)
        photoLongPressPending = false
        photoLongPressTargetId = null
        photoLongPressPointerId = MotionEvent.INVALID_POINTER_ID
    }

    private fun cancelQuickEyedropper(notify: Boolean) {
        cancelPendingQuickEyedropper()
        val wasActive = isQuickEyedropperActive
        isQuickEyedropperActive = false
        quickEyedropperPointerId = MotionEvent.INVALID_POINTER_ID
        if (wasActive && !isEyedropperActive) {
            eyedropperPoint = null
        }
        if (wasActive && notify) {
            onQuickEyedropperActiveChanged?.invoke(false)
        }
    }

    private fun quickEyedropperMoveSlopPx(): Float {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        return QUICK_EYEDROPPER_MOVE_SLOP_DP * density
    }

    private fun smartShapeHoldTolerancePx(): Float {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        return SMART_SHAPE_HOLD_TOLERANCE_DP * density
    }

    private fun updateSmartShapeAdjustment(cur: StrokePoint) {
        val base = smartShapeBaseResult ?: return
        val aspect = if (height > 0) width.toFloat() / height.toFloat() else 0.75f
        when (base.shapeKind) {
            SmartShapeRecognizer.ShapeKind.LINE, SmartShapeRecognizer.ShapeKind.ARROW -> {
                val startPt = base.startPoint ?: base.points.firstOrNull() ?: return
                val avgPressure = base.points.firstOrNull()?.pressure ?: cur.pressure
                val t0 = base.points.firstOrNull()?.timestamp ?: cur.timestamp
                val allowConnectorSnap = activeDrawingTool in SMART_SHAPE_CONNECTOR_TOOLS
                val adjusted = SmartShapeRecognizer.adjustConnector(
                    kind = base.shapeKind,
                    start = startPt,
                    end = cur,
                    avgPressure = avgPressure,
                    t0 = t0,
                    canvasAspectRatio = aspect,
                    existingStrokes = if (allowConnectorSnap) strokes else emptyList(),
                    preserveStartSnap = allowConnectorSnap && base.snappedStart,
                    precomputedTargets = if (allowConnectorSnap) getOrBuildConnectorSnapTargets(aspect) else null
                ) ?: return
                val hadEndSnap = smartShapeSnapAnchors.size > (if (base.snappedStart) 1 else 0)
                smartShapePoints = adjusted.points
                smartShapeSnapAnchors = adjusted.snappedAnchorPoints
                if (adjusted.snappedEnd && !hadEndSnap) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                if (adjusted.shapeLabel != smartShapeLastLabel) {
                    smartShapeLastLabel = adjusted.shapeLabel
                    onSmartShapeRecognized?.invoke(adjusted.shapeLabel)
                }
                rebuildWetInkLayer(adjusted.points, isSmartShape = true)
                notifySpotlightOverlayChangedIfNeeded()
            }
            SmartShapeRecognizer.ShapeKind.CLOSED_SHAPE -> {
                if (smartShapeAdjustBaseDist < 0.015f) return
                val dx = (cur.x - base.centerX) * aspect
                val dy = cur.y - base.centerY
                val curDist = hypot(dx, dy)
                val curAngle = atan2(dy.toDouble(), dx.toDouble()).toFloat()
                val scale = (curDist / smartShapeAdjustBaseDist).coerceIn(0.25f, 3.5f)
                val deltaAngle = curAngle - smartShapeAdjustBaseAngle
                val transformed = SmartShapeRecognizer.transformClosedShapePoints(
                    basePoints = base.points,
                    centerX = base.centerX,
                    centerY = base.centerY,
                    scale = scale,
                    rotationRad = deltaAngle,
                    canvasAspectRatio = aspect
                )
                smartShapePoints = transformed
                rebuildWetInkLayer(transformed, isSmartShape = true)
                notifySpotlightOverlayChangedIfNeeded()
            }
        }
    }

    private fun scheduleSmartShapeCheck() {
        handler.removeCallbacks(smartShapeRunnable)
        if (isSmartShapeActiveForCurrentStroke()) {
            handler.postDelayed(smartShapeRunnable, 400L)
        }
    }

    private fun hitTestCurrentLoupe(touchX: Float, touchY: Float): CanvasZoomMath.LoupeHitZone {
        val wF = width.toFloat().coerceAtLeast(1f)
        val hF = height.toFloat().coerceAtLeast(1f)
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val radiusPx = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
        val loupeCx = loupeState.centerXNorm * wF
        val loupeCy = loupeState.centerYNorm * hF
        return CanvasZoomMath.hitTestLoupe(touchX, touchY, loupeCx, loupeCy, radiusPx, density)
    }

    private fun isTwoFingerGestureHittingCurrentLoupe(event: MotionEvent): Boolean {
        if (!loupeState.active || event.pointerCount < 2 || width <= 0 || height <= 0) return false
        val wF = width.toFloat().coerceAtLeast(1f)
        val hF = height.toFloat().coerceAtLeast(1f)
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val radiusPx = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
        val loupeCx = loupeState.centerXNorm * wF
        val loupeCy = loupeState.centerYNorm * hF
        return CanvasZoomMath.isTwoFingerGestureHittingLoupe(
            x0 = event.getX(0),
            y0 = event.getY(0),
            x1 = event.getX(1),
            y1 = event.getY(1),
            loupeCx = loupeCx,
            loupeCy = loupeCy,
            loupeRadius = radiusPx,
            density = density
        )
    }

    private fun finishLoupePinch(allowClose: Boolean): Boolean {
        isPinchingLoupe = false
        loupeGestureStartState = null
        loupeGestureAllowsOrbitRewind = false
        val shouldClose = allowClose && CanvasZoomMath.shouldCloseLoupeOnPinchRelease(loupeState.magnification)
        hasTriggeredLoupeCloseHaptic = false
        if (shouldClose) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            loupeState = loupeState.copy(
                active = false,
                magnification = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION
            )
            clearLoupeHdDryInkCache()
            notifyLoupeGeometryChanged()
            onLoupeClosed?.invoke()
            return true
        }
        val clampedMag = CanvasZoomMath.clampLoupeMagnification(loupeState.magnification)
        if (abs(clampedMag - loupeState.magnification) > 0.001f) {
            loupeState = loupeState.copy(magnification = clampedMag)
            onLoupeMagnificationChanged?.invoke(clampedMag)
        }
        return false
    }

    private fun notifyLoupeGeometryChanged() {
        val callback = onLoupeGeometryChanged ?: return
        val radiusPx = if (width > 0 && height > 0) {
            CanvasZoomMath.computeLoupeRadiusPx(
                viewWidth = width.toFloat(),
                viewHeight = height.toFloat(),
                density = resources.displayMetrics.density.coerceAtLeast(1f)
            )
        } else {
            0f
        }
        callback.invoke(
            loupeState.active,
            loupeState.centerXNorm,
            loupeState.centerYNorm,
            radiusPx
        )
    }

    private fun resetLoupeStrokeFollowTracking() {
        loupeLastSampledScreenX = 0f
        loupeLastSampledScreenY = 0f
        hasLoupeLastSampledScreen = false
        loupeMovedSinceLastSample = false
    }

    private fun autoFollowLoupeForTouch(touchX: Float, touchY: Float): Boolean {
        if (!loupeState.active || width <= 0 || height <= 0) return false
        val wF = width.toFloat()
        val hF = height.toFloat()
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val radiusPx = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
        val (nextCxNorm, nextCyNorm) = computeLoupeAutoFollowCenterNorm(
            touchX = touchX,
            touchY = touchY,
            currentCxNorm = loupeState.centerXNorm,
            currentCyNorm = loupeState.centerYNorm,
            radiusPx = radiusPx,
            viewWidth = wF,
            viewHeight = hF
        )
        if (abs(nextCxNorm - loupeState.centerXNorm) > 0.0001f ||
            abs(nextCyNorm - loupeState.centerYNorm) > 0.0001f
        ) {
            loupeState = loupeState.copy(centerXNorm = nextCxNorm, centerYNorm = nextCyNorm)
            notifyLoupeGeometryChanged()
            return true
        }
        return false
    }

    private fun screenToCanvasCoords(
        screenX: Float,
        screenY: Float,
        useLoupeMapping: Boolean,
        clampToLoupeRadius: Boolean = true
    ): Pair<Float, Float> {
        if (useLoupeMapping && loupeState.active && width > 0 && height > 0) {
            val wF = width.toFloat()
            val hF = height.toFloat()
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            val loupeRadius = CanvasZoomMath.computeLoupeRadiusPx(wF, hF, density)
            val loupeCx = loupeState.centerXNorm * wF
            val loupeCy = loupeState.centerYNorm * hF
            val (mappedX, mappedY) = if (clampToLoupeRadius) {
                val dx = screenX - loupeCx
                val dy = screenY - loupeCy
                val dist = hypot(dx, dy)
                if (dist > loupeRadius && dist > 0.001f) {
                    val ratio = loupeRadius / dist
                    (loupeCx + dx * ratio) to (loupeCy + dy * ratio)
                } else {
                    screenX to screenY
                }
            } else {
                screenX to screenY
            }
            return CanvasZoomMath.mapLoupeTouchToCanvas(
                touchX = mappedX,
                touchY = mappedY,
                loupeCx = loupeCx,
                loupeCy = loupeCy,
                viewScale = viewScale,
                offsetX = offsetX,
                offsetY = offsetY,
                magnification = loupeState.magnification
            )
        }
        val safeScale = viewScale.coerceAtLeast(0.01f)
        return ((screenX - offsetX) / safeScale) to ((screenY - offsetY) / safeScale)
    }

    private fun toNormalizedPoint(
        event: MotionEvent,
        index: Int,
        isStylus: Boolean,
        useLoupeMapping: Boolean = false
    ): StrokePoint {
        return toNormalizedPointAtScreenCoords(
            screenX = event.getX(index),
            screenY = event.getY(index),
            event = event,
            index = index,
            isStylus = isStylus,
            useLoupeMapping = useLoupeMapping
        )
    }

    private fun toNormalizedPointAtScreenCoords(
        screenX: Float,
        screenY: Float,
        event: MotionEvent,
        index: Int,
        isStylus: Boolean,
        useLoupeMapping: Boolean = false,
        clampToLoupeRadius: Boolean = true
    ): StrokePoint {
        val (canvasX, canvasY) = screenToCanvasCoords(screenX, screenY, useLoupeMapping, clampToLoupeRadius)
        val x = canvasX / width.toFloat().coerceAtLeast(1f)
        val y = canvasY / height.toFloat().coerceAtLeast(1f)
        val pressure = calibratePressure(event.getPressure(index), isStylus)
        val tilt = event.getAxisValue(MotionEvent.AXIS_TILT, index) * stylusPreset.tiltBoost
        val orient = event.getOrientation(index)
        return StrokePoint(x, y, pressure, tilt, orient, event.eventTime)
    }

    private fun calibratePressure(raw: Float, isStylus: Boolean): Float {
        if (!isStylus) return raw.coerceIn(0.35f, 0.72f)
        val clamped = raw.coerceIn(0.01f, 1.0f)
        val curved = clamped.pow(stylusPreset.gamma)
        return curved.coerceIn(stylusPreset.minPressure, 1.0f)
    }

    private fun lassoTapSlopPx(): Float {
        return maxOf(12f, 10f * resources.displayMetrics.density.coerceAtLeast(1f))
    }

    private fun resetLassoTransformState() {
        isDraggingLasso = false
        isTwoFingerLassoTransforming = false
        twoFingerLassoStartedInLoupe = false
        lassoSecondaryStampCandidate = false
        lassoSecondaryStampPointerId = MotionEvent.INVALID_POINTER_ID
        lassoDragDx = 0f
        lassoDragDy = 0f
        lassoScale = 1f
        lassoRotationRad = 0f
        if (!hasLassoSelection) {
            invalidateLassoLiftedSnapshot(recycleBitmap = true)
            releaseLassoSmudgeSourceBitmap()
        }
    }

    private fun computeNoteTopSafeOffsetsPx(hF: Float): Map<String, Float> {
        if (notes.isEmpty() || hF <= 0f || noteTopSafeBottomPx <= 0f || noteBottomSafeLimitPx <= 0f) {
            return emptyMap()
        }
        return computeCanvasNoteTopSafeOffsetsPx(
            notes = notes,
            containerHeightPx = hF,
            viewScale = viewScale,
            viewOffsetY = offsetY,
            topBarSafeBottomPx = noteTopSafeBottomPx,
            bottomSafeLimitPx = noteBottomSafeLimitPx
        )
    }

    private fun computeNoteTopSafeOffsetsNormY(hF: Float): Map<String, Float> {
        val offsetsPx = computeNoteTopSafeOffsetsPx(hF)
        if (offsetsPx.isEmpty() || hF <= 0f) return emptyMap()
        val safeViewScale = viewScale.coerceAtLeast(0.01f)
        val denom = safeViewScale * hF
        return offsetsPx.mapValues { (_, offsetPx) -> offsetPx / denom }
    }

    internal fun computeSelectedLassoBounds(): RectF? {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        if (selectedLassoPolygon.size >= 3) {
            for (pt in selectedLassoPolygon) {
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    if (pt.x < minX) minX = pt.x
                    if (pt.y < minY) minY = pt.y
                    if (pt.x > maxX) maxX = pt.x
                    if (pt.y > maxY) maxY = pt.y
                }
            }
        }
        for (s in strokes) {
            if (s.id in selectedLassoIds) {
                for (p in s.points) {
                    if (p.x < minX) minX = p.x
                    if (p.y < minY) minY = p.y
                    if (p.x > maxX) maxX = p.x
                    if (p.y > maxY) maxY = p.y
                }
            }
        }
        if (selectedLassoPhotoIds.isNotEmpty()) {
            val wF = width.toFloat().coerceAtLeast(1f)
            val hF = height.toFloat().coerceAtLeast(1f)
            for (photo in photos) {
                if (photo.id !in selectedLassoPhotoIds) continue
                val localPts = if (CollagePhotoRenderer.hasValidFreehandPolygon(photo)) {
                    photo.cropPolygon!!
                } else {
                    listOf(
                        NormalizedPoint(0f, 0f),
                        NormalizedPoint(1f, 0f),
                        NormalizedPoint(1f, 1f),
                        NormalizedPoint(0f, 1f)
                    )
                }
                for (lp in localPts) {
                    val cp = LassoStrokeGeometry.photoLocalToCanvasNorm(lp.x, lp.y, photo, wF, hF)
                    if (cp.x < minX) minX = cp.x
                    if (cp.y < minY) minY = cp.y
                    if (cp.x > maxX) maxX = cp.x
                    if (cp.y > maxY) maxY = cp.y
                }
            }
        }
        if (selectedLassoNoteIds.isNotEmpty()) {
            val wF = width.toFloat().coerceAtLeast(1f)
            val hF = height.toFloat().coerceAtLeast(1f)
            val noteTopSafeOffsetsNormY = computeNoteTopSafeOffsetsNormY(hF)
            for (note in notes) {
                if (note.id !in selectedLassoNoteIds) continue
                val b = LassoStrokeGeometry.estimateNoteNormalizedBounds(
                    note = note,
                    canvasWidth = wF,
                    canvasHeight = hF,
                    topSafeOffsetNormY = noteTopSafeOffsetsNormY[note.id] ?: 0f
                )
                if (b[0] < minX) minX = b[0]
                if (b[1] < minY) minY = b[1]
                if (b[2] > maxX) maxX = b[2]
                if (b[3] > maxY) maxY = b[3]
            }
        }
        if (minX > maxX || minY > maxY) return null
        return RectF(minX, minY, maxX, maxY)
    }

    private fun isNearSelectedLasso(nx: Float, ny: Float): Boolean {
        val bounds = computeSelectedLassoBounds() ?: return false
        lassoPivotX = (bounds.left + bounds.right) * 0.5f
        lassoPivotY = (bounds.top + bounds.bottom) * 0.5f
        if (selectedLassoPolygon.size >= 3 &&
            LassoStrokeGeometry.isPointInsideNormalizedPolygon(nx, ny, selectedLassoPolygon)
        ) {
            return true
        }
        val pad = 0.05f
        return nx in (bounds.left - pad)..(bounds.right + pad) && ny in (bounds.top - pad)..(bounds.bottom + pad)
    }

    private fun clampOffsets() {
        val (clampedX, clampedY) = CanvasZoomMath.clampViewportOffsets(
            scale = viewScale,
            offsetX = offsetX,
            offsetY = offsetY,
            width = width.toFloat(),
            height = height.toFloat()
        )
        offsetX = clampedX
        offsetY = clampedY
    }

    private fun getTwoFingerSpan(event: MotionEvent): Float {
        return hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
    }

    private fun getTwoFingerAngle(event: MotionEvent): Float {
        return atan2(
            (event.getY(1) - event.getY(0)).toDouble(),
            (event.getX(1) - event.getX(0)).toDouble()
        ).toFloat()
    }

    internal companion object {
        internal const val MAX_DRY_INK_BLEND_SEGMENT_BYTES = 32L * 1024L * 1024L
        internal const val LASSO_LIFT_SCALE_SELECTED = 1.022f
        internal const val LASSO_LIFT_SCALE_DRAGGING = 1.038f
        internal const val LASSO_HOLD_STAMP_MAX_DURATION_MS = 260L
        internal const val LASSO_HOLD_BEFORE_STAMP_MIN_MS = 80L
        internal const val LASSO_SECONDARY_STAMP_ANGLE_SLOP_RAD = 0.08f
        internal const val LASSO_SNAPSHOT_MAX_DIM = 2048
        internal const val MAX_CACHED_LIFTED_SEGMENTS = 8
        internal const val CHECKPOINT_INTERVAL = 20
        internal const val MAX_CHECKPOINT_COUNT = 4
        internal const val MAX_CHECKPOINT_BYTES = 32L * 1024L * 1024L
        internal const val MAX_PHOTO_CACHE_COUNT = 16
        internal const val MAX_PHOTO_CACHE_BYTES = 24L * 1024L * 1024L
        internal const val MAX_PHOTO_DECODE_DIMENSION = 2048
        internal const val DEFAULT_PHOTO_DECODE_DIMENSION = 1536
        internal const val REWIND_ENTER_ANGLE_RAD = 0.14f
        internal const val REWIND_MAX_ENTER_SPAN_RATIO = 0.15f
        internal const val REWIND_LOCK_OUT_SPAN_RATIO = 0.18f
        internal const val REWIND_STEP_THRESHOLD_RAD = 0.34f
        internal const val REWIND_ORBIT_ENTER_ANGLE_RAD = 0.42f
        internal const val REWIND_ORBIT_MIN_SEGMENTS = 3
        internal const val REWIND_ORBIT_MIN_MONOTONICITY = 0.78f
        internal const val REWIND_ORBIT_MIN_CURVATURE_RAD_PER_PX = 0.0015f
        internal const val REWIND_BOUNDARY_MAX_DAMPING_DEG = 14f
        internal const val REWIND_BOUNDARY_DAMPING_RAD_SCALE = 0.85f
        internal const val REWIND_BOUNDARY_STOP_HAPTIC = HapticFeedbackConstants.CONTEXT_CLICK
        internal const val SMART_SHAPE_HOLD_TOLERANCE_DP = 8f
        internal const val LOUPE_AUTO_FOLLOW_TRIGGER_RATIO = 0.78f
        internal const val LOUPE_STATIONARY_SLOP_PX = 1.0f
        internal const val LOUPE_ARBITRATION_PINCH_RATIO = 0.08f
        internal const val LOUPE_ARBITRATION_PAN_THRESHOLD_DP = 12f
        internal const val LOUPE_HD_CACHE_STROKE_THRESHOLD = 24
        internal const val LOUPE_HD_CACHE_POINT_THRESHOLD = 160
        internal const val LOUPE_HD_CACHE_MAX_DIM = 1024
        internal const val LOUPE_NOTE_LAYOUT_CACHE_MAX_SIZE = 32
        private const val CONNECTOR_SNAP_ASPECT_EPSILON = 1e-4f
        private const val LOUPE_AUTO_FOLLOW_INNER_DAMPING = 0.35f
        private const val LOUPE_AUTO_FOLLOW_TARGET_EDGE_RATIO = 0.88f
        private const val REWIND_DIRECTION_EPSILON = 0.0005f
        private const val REWIND_MODE_NONE = 0
        private const val REWIND_MODE_TWIST = 1
        private const val REWIND_MODE_ORBIT = 2
        private const val REWIND_ORBIT_UTURN_GUARD_RAD = 2.2f
        private const val REWIND_ORBIT_MIN_SEGMENT_TURN_RAD = 0.012f
        private const val REWIND_ORBIT_STRAIGHT_RESET_PX = 48f

        internal fun computeBoundaryDampingDeg(overtravelRad: Float): Float {
            if (overtravelRad == 0f || !overtravelRad.isFinite()) return 0f
            val sign = if (overtravelRad > 0f) 1f else -1f
            val magnitude = REWIND_BOUNDARY_MAX_DAMPING_DEG *
                (1f - 1f / (1f + abs(overtravelRad) / REWIND_BOUNDARY_DAMPING_RAD_SCALE))
            return sign * magnitude
        }

        internal fun computeStrokeBoundsPaddingPx(stroke: CanvasStroke, canvasWidth: Float): Float {
            val scale = (canvasWidth / 1000f).coerceAtLeast(0.001f)
            val safeBase = if (stroke.baseSize.isFinite() && stroke.baseSize > 0f) stroke.baseSize else 8f
            val toolMultiplier = when (stroke.tool) {
                BrushTool.WATERCOLOR.name -> 2.4f
                BrushTool.ERASER.name -> 2.2f
                BrushTool.PENCIL.name -> 2.2f
                else -> 1.8f
            }
            return maxOf(safeBase * scale * toolMultiplier, 12f * scale)
        }

        internal fun filterVisibleLoupeStrokes(
            allStrokes: List<CanvasStroke>,
            hiddenLassoIds: Set<String>,
            loupeBounds: CanvasZoomMath.CanvasBounds,
            canvasWidth: Float,
            canvasHeight: Float
        ): List<CanvasStroke> {
            if (allStrokes.isEmpty() || canvasWidth <= 0f || canvasHeight <= 0f) return emptyList()
            val hasHidden = hiddenLassoIds.isNotEmpty()
            val result = ArrayList<CanvasStroke>()
            for (stroke in allStrokes) {
                if (hasHidden && stroke.id in hiddenLassoIds) continue
                if (stroke.tool == BrushTool.SPOTLIGHT.name || stroke.tool == BrushTool.CUT_LASSO.name) continue
                val pts = stroke.points
                if (pts.isEmpty()) continue
                var minX = Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (p in pts) {
                    val px = p.x * canvasWidth
                    val py = p.y * canvasHeight
                    if (px < minX) minX = px
                    if (py < minY) minY = py
                    if (px > maxX) maxX = px
                    if (py > maxY) maxY = py
                }
                val pad = computeStrokeBoundsPaddingPx(stroke, canvasWidth)
                if (loupeBounds.intersects(minX - pad, minY - pad, maxX + pad, maxY + pad)) {
                    result.add(stroke)
                }
            }
            return result
        }

        internal data class EyedropperLoupeMetrics(
            val ringRadiusPx: Float,
            val verticalOffsetPx: Float,
            val topMarginPx: Float,
            val ringStrokeWidthPx: Float,
            val rimStrokeWidthPx: Float,
            val rimHalfGapPx: Float,
            val crosshairOuterRadiusPx: Float,
            val crosshairInnerRadiusPx: Float,
            val edgeMarginPx: Float = topMarginPx,
            val outerRadiusPx: Float = ringRadiusPx + rimHalfGapPx + rimStrokeWidthPx * 0.5f
        )

        internal data class EyedropperLoupePlacement(
            val centerX: Float,
            val centerY: Float,
            val outerRadiusPx: Float,
            val flippedBelow: Boolean,
            val shiftedSideways: Boolean
        )

        internal fun computeEyedropperLoupeMetrics(density: Float): EyedropperLoupeMetrics {
            val d = density.coerceAtLeast(1f)
            val ringRadiusPx = 32f * d
            val topMarginPx = 12f * d
            val rimStrokeWidthPx = 2f * d
            val rimHalfGapPx = 6f * d
            return EyedropperLoupeMetrics(
                ringRadiusPx = ringRadiusPx,
                verticalOffsetPx = 56f * d,
                topMarginPx = topMarginPx,
                ringStrokeWidthPx = 11f * d,
                rimStrokeWidthPx = rimStrokeWidthPx,
                rimHalfGapPx = rimHalfGapPx,
                crosshairOuterRadiusPx = 3.5f * d,
                crosshairInnerRadiusPx = 2.5f * d,
                edgeMarginPx = topMarginPx,
                outerRadiusPx = ringRadiusPx + rimHalfGapPx + rimStrokeWidthPx * 0.5f
            )
        }

        internal fun computeEyedropperLoupePlacement(
            touchX: Float,
            touchY: Float,
            viewWidth: Float,
            viewHeight: Float,
            metrics: EyedropperLoupeMetrics,
            topSafeInsetPx: Float = 0f,
            bottomSafeInsetPx: Float = 0f
        ): EyedropperLoupePlacement {
            val outerR = metrics.outerRadiusPx
            val marginX = metrics.edgeMarginPx
            val minX = outerR + marginX
            val maxX = viewWidth - outerR - marginX
            val baseCx = if (minX <= maxX) {
                touchX.coerceIn(minX, maxX)
            } else {
                (viewWidth * 0.5f).coerceAtLeast(outerR)
            }

            val safeTop = topSafeInsetPx.coerceAtLeast(0f)
            val safeBottom = bottomSafeInsetPx.coerceAtLeast(0f)
            val availableBand = (viewHeight - safeTop - safeBottom).coerceAtLeast(0f)
            val effectiveMarginY = if (availableBand >= outerR * 2f + metrics.topMarginPx * 2f) {
                metrics.topMarginPx
            } else {
                ((availableBand - outerR * 2f) * 0.5f).coerceAtLeast(0f)
            }
            val rawMinY = safeTop + outerR + effectiveMarginY
            val rawMaxY = viewHeight - safeBottom - outerR - effectiveMarginY
            val minY: Float
            val maxY: Float
            if (rawMinY <= rawMaxY) {
                minY = rawMinY
                maxY = rawMaxY
            } else {
                // Ultra-compact window fallback: prioritize staying below top banner and inside view bounds
                val fallbackTop = (safeTop + outerR).coerceAtMost((viewHeight - outerR).coerceAtLeast(outerR))
                val fallbackBottom = (viewHeight - safeBottom - outerR).coerceAtLeast(fallbackTop)
                minY = fallbackTop
                maxY = fallbackBottom.coerceAtMost((viewHeight - outerR).coerceAtLeast(fallbackTop))
            }

            val aboveY = touchY - metrics.verticalOffsetPx
            if (aboveY >= minY) {
                return EyedropperLoupePlacement(
                    centerX = baseCx,
                    centerY = aboveY.coerceIn(minY, maxY),
                    outerRadiusPx = outerR,
                    flippedBelow = false,
                    shiftedSideways = false
                )
            }

            val belowY = touchY + metrics.verticalOffsetPx
            if (belowY <= maxY) {
                return EyedropperLoupePlacement(
                    centerX = baseCx,
                    centerY = belowY.coerceIn(minY, maxY),
                    outerRadiusPx = outerR,
                    flippedBelow = true,
                    shiftedSideways = false
                )
            }

            // Compact landscape window: neither above nor below has full clearance without crossing safe bands.
            // Dodge horizontally to the side with more room while strictly remaining inside [minX, maxX] x [minY, maxY].
            val sideOffset = metrics.verticalOffsetPx
            val preferredRight = touchX <= viewWidth * 0.5f
            val rightCandidate = touchX + sideOffset
            val leftCandidate = touchX - sideOffset
            val sideCx = when {
                minX > maxX -> baseCx
                preferredRight && rightCandidate <= maxX -> rightCandidate.coerceIn(minX, maxX)
                !preferredRight && leftCandidate >= minX -> leftCandidate.coerceIn(minX, maxX)
                rightCandidate <= maxX -> rightCandidate.coerceIn(minX, maxX)
                leftCandidate >= minX -> leftCandidate.coerceIn(minX, maxX)
                else -> if (preferredRight) maxX else minX
            }
            return EyedropperLoupePlacement(
                centerX = sideCx,
                centerY = touchY.coerceIn(minY, maxY),
                outerRadiusPx = outerR,
                flippedBelow = false,
                shiftedSideways = true
            )
        }

        internal fun computeLoupeAutoFollowCenterNorm(
            touchX: Float,
            touchY: Float,
            currentCxNorm: Float,
            currentCyNorm: Float,
            radiusPx: Float,
            viewWidth: Float,
            viewHeight: Float
        ): Pair<Float, Float> {
            if (viewWidth <= 0f || viewHeight <= 0f || radiusPx <= 0f) {
                return currentCxNorm to currentCyNorm
            }
            val loupeCx = currentCxNorm * viewWidth
            val loupeCy = currentCyNorm * viewHeight
            val dx = touchX - loupeCx
            val dy = touchY - loupeCy
            val dist = hypot(dx, dy)
            val triggerRadius = radiusPx * LOUPE_AUTO_FOLLOW_TRIGGER_RATIO
            if (dist <= triggerRadius || dist <= 0.001f) {
                return currentCxNorm to currentCyNorm
            }
            val shiftPx = if (dist > radiusPx) {
                (dist - radiusPx * LOUPE_AUTO_FOLLOW_TARGET_EDGE_RATIO).coerceAtLeast(0f)
            } else {
                (dist - triggerRadius) * LOUPE_AUTO_FOLLOW_INNER_DAMPING
            }
            val nextCxNorm = (loupeCx + (dx / dist) * shiftPx) / viewWidth
            val nextCyNorm = (loupeCy + (dy / dist) * shiftPx) / viewHeight
            return CanvasZoomMath.clampLoupeCenterNorm(
                cxNorm = nextCxNorm,
                cyNorm = nextCyNorm,
                radiusPx = radiusPx,
                viewWidth = viewWidth,
                viewHeight = viewHeight
            )
        }
        private const val QUICK_EYEDROPPER_LONG_PRESS_MS = 480L
        private const val PHOTO_LONG_PRESS_MS = 350L
        private const val QUICK_EYEDROPPER_MOVE_SLOP_DP = 8f
        internal const val BOTTOM_EDGE_TRAY_HOTZONE_DP = 48f
        private const val STYLUS_TILT_IMMEDIATE_INK_THRESHOLD = 0.05f
        internal const val EYEDROPPER_PREVIEW_MAGNIFICATION = 3.0f
        private val SMART_SHAPE_TOOLS = setOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER,
            BrushTool.FILL,
            BrushTool.SPOTLIGHT
        )
        private val SMART_SHAPE_CONNECTOR_TOOLS = setOf(
            BrushTool.FOUNTAIN_PEN,
            BrushTool.PENCIL,
            BrushTool.MARKER
        )

        private val proceduralGrainWarmUpScheduled = AtomicBoolean(false)

        private val defaultPhotoDecodeExecutor: ExecutorService by lazy {
            Executors.newFixedThreadPool(2) { runnable ->
                Thread(runnable, "InkPaper-PhotoDecode").apply { isDaemon = true }
            }
        }

        internal fun scheduleProceduralGrainWarmUpIfNeeded(
            executor: ExecutorService = defaultPhotoDecodeExecutor
        ) {
            if (proceduralGrainWarmUpScheduled.compareAndSet(false, true)) {
                try {
                    executor.execute {
                        runCatching { PaperRenderer.warmUp() }
                        runCatching { StrokeRenderer.warmUp() }
                    }
                } catch (_: Throwable) {
                    proceduralGrainWarmUpScheduled.set(false)
                }
            }
        }

        internal fun resetProceduralGrainWarmUpForTest() {
            proceduralGrainWarmUpScheduled.set(false)
        }
    }
}
