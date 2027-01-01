package com.example.ui.canvas

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.example.InkPaperApplication
import com.example.R

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ControlPointDuplicate
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.FilterFrames
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.local.GestureHintType
import com.example.data.local.GestureHintsSeen
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.StudioSettings
import com.example.data.model.BrushTool
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteEditableListRow
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperNoteLayoutSpec
import com.example.data.model.PaperNoteListEditorModel
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.example.engine.CollagePhotoRenderer
import com.example.engine.ExportEngine
import com.example.engine.PaperRenderer
import com.example.engine.StrokeRenderer
import com.example.ui.ActivePageMetadata
import com.example.ui.CanvasToolState
import com.example.ui.ExportAction
import com.example.ui.LocalHudRecompositionTracker
import com.example.ui.toActivePageMetadata
import com.example.ui.theme.CaveatFont
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.PlayfairDisplayFont
import com.example.ui.theme.PlusJakartaSansFont
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val GESTURE_HINT_AUTO_DISMISS_MS = 3_500L
internal const val GESTURE_HINT_REWIND_STROKE_THRESHOLD = 2
internal const val GESTURE_HINT_PINCH_EXIT_STROKE_THRESHOLD = 3

@Stable
internal class ContextualGestureHintController {
    var activeHint by mutableStateOf<GestureHintType?>(null)
        private set

    var isInitialized: Boolean = false
        private set

    var seenState: GestureHintsSeen = GestureHintsSeen()
        private set

    private val pendingQueue = ArrayDeque<GestureHintType>()
    private val earlyPerformedHints = mutableSetOf<GestureHintType>()
    private var strokesCompletedInSession: Int = 0
    private var hasEditedInSession: Boolean = false

    internal val queuedHintsSnapshot: List<GestureHintType>
        get() = pendingQueue.toList()

    fun initialize(loaded: GestureHintsSeen) {
        var merged = GestureHintsSeen(
            rewindSeen = loaded.rewindSeen || seenState.rewindSeen || GestureHintType.REWIND in earlyPerformedHints,
            pinchExitSeen = loaded.pinchExitSeen || seenState.pinchExitSeen || GestureHintType.PINCH_EXIT in earlyPerformedHints,
            traySwipeSeen = loaded.traySwipeSeen || seenState.traySwipeSeen || GestureHintType.TRAY_SWIPE in earlyPerformedHints
        )
        seenState = merged
        earlyPerformedHints.clear()
        pendingQueue.removeAll { merged.isSeen(it) }
        if (activeHint != null && merged.isSeen(activeHint!!)) {
            activeHint = null
        }
        isInitialized = true
        if (activeHint == null) {
            promoteNextHint()
        }
    }

    fun onTrayExpandedChanged(expanded: Boolean): Boolean {
        return if (expanded) {
            enqueueIfEligible(GestureHintType.TRAY_SWIPE)
            false
        } else {
            onGesturePerformed(GestureHintType.TRAY_SWIPE)
        }
    }

    fun onStrokeCompleted(rewindGestureEnabled: Boolean) {
        strokesCompletedInSession += 1
        hasEditedInSession = true
        if (strokesCompletedInSession >= GESTURE_HINT_REWIND_STROKE_THRESHOLD) {
            if (rewindGestureEnabled && !isKnownSeen(GestureHintType.REWIND)) {
                enqueueIfEligible(GestureHintType.REWIND)
            } else if (!isKnownSeen(GestureHintType.PINCH_EXIT)) {
                enqueueIfEligible(GestureHintType.PINCH_EXIT)
            }
        }
        if (strokesCompletedInSession >= GESTURE_HINT_PINCH_EXIT_STROKE_THRESHOLD && !isKnownSeen(GestureHintType.PINCH_EXIT)) {
            enqueueIfEligible(GestureHintType.PINCH_EXIT)
        }
    }

    fun onEditCompleted() {
        hasEditedInSession = true
        enqueueIfEligible(GestureHintType.PINCH_EXIT)
    }

    fun onGesturePerformed(hint: GestureHintType): Boolean {
        val wasSeen = isKnownSeen(hint)
        if (!isInitialized) {
            earlyPerformedHints.add(hint)
        }
        seenState = seenState.markSeen(hint)
        pendingQueue.removeAll { it == hint }
        if (activeHint == hint) {
            activeHint = null
            promoteNextHint()
        }
        return !wasSeen
    }

    fun onHintDisplayCompleted(hint: GestureHintType): Boolean {
        val wasSeen = isKnownSeen(hint)
        seenState = seenState.markSeen(hint)
        pendingQueue.removeAll { it == hint }
        if (activeHint == hint) {
            activeHint = null
            promoteNextHint()
        }
        return !wasSeen
    }

    private fun isKnownSeen(hint: GestureHintType): Boolean {
        return seenState.isSeen(hint) || hint in earlyPerformedHints
    }

    private fun enqueueIfEligible(hint: GestureHintType) {
        if (isKnownSeen(hint)) return
        if (activeHint == hint || hint in pendingQueue) return
        if (!isInitialized) {
            pendingQueue.addLast(hint)
            return
        }
        if (activeHint == null) {
            activeHint = hint
        } else {
            pendingQueue.addLast(hint)
        }
    }

    private fun promoteNextHint() {
        while (pendingQueue.isNotEmpty()) {
            val next = pendingQueue.removeFirst()
            if (!isKnownSeen(next)) {
                activeHint = next
                return
            }
        }
    }
}

@Stable
internal class CanvasViewportState(
    initialScale: Float = 1f,
    initialOffsetX: Float = 0f,
    initialOffsetY: Float = 0f
) {
    var scale by mutableFloatStateOf(initialScale)
    var offsetX by mutableFloatStateOf(initialOffsetX)
    var offsetY by mutableFloatStateOf(initialOffsetY)
    var isTransforming by mutableStateOf(false)

    fun update(scale: Float, offsetX: Float, offsetY: Float) {
        this.scale = scale
        this.offsetX = offsetX
        this.offsetY = offsetY
    }

    fun reset() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        isTransforming = false
    }
}

internal const val LOUPE_CUTOUT_RIM_PAD_DP = 2.0f

@Stable
internal class CanvasLoupeOverlayState(
    initialCenterXNorm: Float = 0.5f,
    initialCenterYNorm: Float = 0.42f,
    initialRadiusPx: Float = 0f
) {
    var centerXNorm by mutableFloatStateOf(initialCenterXNorm)
    var centerYNorm by mutableFloatStateOf(initialCenterYNorm)
    var radiusPx by mutableFloatStateOf(initialRadiusPx)

    fun update(centerXNorm: Float, centerYNorm: Float, radiusPx: Float) {
        this.centerXNorm = centerXNorm
        this.centerYNorm = centerYNorm
        this.radiusPx = radiusPx
    }

    fun reset() {
        centerXNorm = 0.5f
        centerYNorm = 0.42f
        radiusPx = 0f
    }
}

@Stable
internal class PhotoEditPreviewState {
    var previewPhoto by mutableStateOf<CollagePhotoItem?>(null)

    fun update(photo: CollagePhotoItem?) {
        previewPhoto = photo
    }

    fun clear() {
        previewPhoto = null
    }

    fun resolve(basePhoto: CollagePhotoItem): CollagePhotoItem {
        val preview = previewPhoto
        return if (preview != null && preview.id == basePhoto.id) preview else basePhoto
    }
}

internal var freehandSelectionShapeBuildCountForTest: Int = 0

internal fun buildPhotoEditSelectionShape(
    item: CollagePhotoItem,
    borderPx: Float,
    cornerRadiusPx: Float,
    density: Density
): Shape = when {
    CollagePhotoRenderer.hasValidFreehandPolygon(item) -> {
        freehandSelectionShapeBuildCountForTest++
        GenericShape { size, _ ->
            val innerW = (size.width - borderPx * 2f).coerceAtLeast(1f)
            val innerH = (size.height - borderPx * 2f).coerceAtLeast(1f)
            val outlinePath = android.graphics.Path()
            if (CollagePhotoRenderer.buildFreehandOutlinePath(
                    item = item,
                    photoW = innerW,
                    photoH = innerH,
                    outsetPx = borderPx,
                    outPath = outlinePath,
                    originX = borderPx,
                    originY = borderPx
                )
            ) {
                addPath(outlinePath.asComposePath())
            }
        }
    }
    item.cropShape == "FREEHAND_OVAL" -> GenericShape { size, _ ->
        addOval(Rect(0f, 0f, size.width, size.height))
    }
    item.cropShape == "ROUNDED" -> RoundedCornerShape(with(density) { cornerRadiusPx.toDp() })
    else -> RoundedCornerShape(with(density) { cornerRadiusPx.toDp() })
}

internal class FloatingNotesLayerClipPathBuffer {
    val resultPath: Path = Path()
    val outerPath: Path = Path()
    val holePath: Path = Path()
}

/**
 * Fills [buffer.resultPath] in-place for [floating_text_notes_layer]:
 * - During pinch-out exit (< 0.995x), clips to the shrinking rounded paper sheet.
 * - When the circular loupe is active and no inline note editor is open, applies a reverse
 *   circular cutout ([PathOperation.Difference]) strictly synchronized with the loupe center
 *   and radius so unmagnified Compose notes never bleed over the loupe glass while the magnified
 *   vector notes render seamlessly inside [DrawingSurfaceView].
 * - Otherwise returns false with [buffer.resultPath] reset so the caller skips path clipping.
 */
internal fun fillFloatingNotesLayerClipPath(
    size: Size,
    viewScale: Float,
    viewOffsetX: Float,
    viewOffsetY: Float,
    density: Float,
    loupeCutoutActive: Boolean,
    loupeCenterXNorm: Float,
    loupeCenterYNorm: Float,
    loupeRadiusPx: Float,
    buffer: FloatingNotesLayerClipPathBuffer
): Boolean {
    buffer.resultPath.reset()
    if (size.width <= 0f || size.height <= 0f) return false
    val safeDensity = density.coerceAtLeast(1f)
    if (viewScale < 0.995f) {
        val pinchProgress = ((1f - viewScale) / 0.38f).coerceIn(0f, 1f)
        val cornerRadiusPx = 18f * safeDensity * pinchProgress * viewScale
        val left = viewOffsetX
        val top = viewOffsetY
        val right = left + size.width * viewScale
        val bottom = top + size.height * viewScale
        buffer.resultPath.addRoundRect(
            RoundRect(
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
            )
        )
        return true
    }
    if (!loupeCutoutActive) return false
    val baseRadius = if (loupeRadiusPx > 0f) {
        loupeRadiusPx
    } else {
        CanvasZoomMath.computeLoupeRadiusPx(size.width, size.height, safeDensity)
    }
    val cutoutRadius = baseRadius + LOUPE_CUTOUT_RIM_PAD_DP * safeDensity
    val cx = loupeCenterXNorm * size.width
    val cy = loupeCenterYNorm * size.height
    buffer.outerPath.reset()
    buffer.outerPath.addRect(Rect(0f, 0f, size.width, size.height))
    buffer.holePath.reset()
    buffer.holePath.addOval(
        Rect(
            left = cx - cutoutRadius,
            top = cy - cutoutRadius,
            right = cx + cutoutRadius,
            bottom = cy + cutoutRadius
        )
    )
    buffer.resultPath.op(buffer.outerPath, buffer.holePath, PathOperation.Difference)
    return true
}

/**
 * Builds the clip [Path] for [floating_text_notes_layer] by delegating to
 * [fillFloatingNotesLayerClipPath] for callers/tests expecting a standalone [Path?].
 */
internal fun buildFloatingNotesLayerClipPath(
    size: Size,
    viewScale: Float,
    viewOffsetX: Float,
    viewOffsetY: Float,
    density: Float,
    loupeCutoutActive: Boolean,
    loupeCenterXNorm: Float,
    loupeCenterYNorm: Float,
    loupeRadiusPx: Float
): Path? {
    val buffer = FloatingNotesLayerClipPathBuffer()
    return if (
        fillFloatingNotesLayerClipPath(
            size = size,
            viewScale = viewScale,
            viewOffsetX = viewOffsetX,
            viewOffsetY = viewOffsetY,
            density = density,
            loupeCutoutActive = loupeCutoutActive,
            loupeCenterXNorm = loupeCenterXNorm,
            loupeCenterYNorm = loupeCenterYNorm,
            loupeRadiusPx = loupeRadiusPx,
            buffer = buffer
        )
    ) {
        buffer.resultPath
    } else {
        null
    }
}

@Composable
fun CanvasScreen(
    page: PageEntity?,
    pageIndexLabel: String,
    content: PageContent,
    toolState: CanvasToolState,
    settings: StudioSettings,
    canUndo: Boolean,
    canRedo: Boolean,
    onBackToPages: () -> Unit,
    onFlipPage: (Int) -> Unit,
    onStrokeCompleted: (com.example.data.model.CanvasStroke) -> Unit,
    onUndo: () -> Boolean,
    onRedo: () -> Boolean,
    onClearCanvas: () -> Unit,
    onSelectTool: (com.example.data.model.BrushTool) -> Unit,
    onToggleEraserSoftness: () -> Unit,
    onSelectColor: (Long) -> Unit,
    onSelectPaletteIndex: (Int) -> Unit,
    onSetTrayExpanded: (Boolean) -> Unit,
    onToggleSpreadMode: () -> Unit,
    onSetDrawingActive: (Boolean) -> Unit,
    onSetColorMixerVisible: (Boolean) -> Unit,
    onSaveFavoriteColor: (Long) -> Unit,
    onSmartShapeBanner: (String?) -> Unit,
    onRewindDelta: (Int) -> Unit,
    onLassoSelectionChanged: (Set<String>) -> Unit,
    onLassoTransformCommitted: (Set<String>, Float, Float, Float, Float, Float, Float, Float) -> Unit,
    onDuplicateLasso: () -> Unit,
    onDeleteLasso: () -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onApplyTemplate: (PaperTemplate, Boolean) -> Unit,
    onToggleGrain: (Boolean) -> Unit,
    onSetPageBackgroundTint: (Long?) -> Unit,
    onAddCollagePhoto: (android.net.Uri) -> Unit,
    onUpdateCollagePhoto: (CollagePhotoItem) -> Unit,
    onDeleteCollagePhoto: (String) -> Unit,
    onSaveTextNote: (String?, String, NoteFontStyle, Long, Float, Long) -> Unit,
    onMoveTextNote: (String, Float, Float) -> Unit,
    onDeleteTextNote: (String) -> Unit,
    onExportImage: (asPng: Boolean, transparentBg: Boolean) -> Unit,
    onAddColorToCustomPalettePage: ((Int, Long) -> Unit)? = null,
    onReplaceCustomPaletteColor: ((Int, Int, Long) -> Unit)? = null,
    onRemoveCustomPaletteColor: ((Int, Int) -> Unit)? = null,
    onCreateCustomPalettePage: (() -> Unit)? = null,
    onDeleteCustomPalettePage: ((Int) -> Unit)? = null,
    onMoveCustomPaletteSlotAcrossPages: ((Int, Int, Int, Int) -> Boolean)? = null,
    onSaveTextNoteWithStyle: ((String?, String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit)? = null,
    onToggleChecklistItem: ((String, Int) -> Unit)? = null,
    onBringCollagePhotoToFront: ((String) -> Unit)? = null,
    onSendCollagePhotoToBack: ((String) -> Unit)? = null,
    onAddCameraPhoto: ((android.net.Uri, () -> Unit) -> Unit)? = null,
    onShowUserMessage: ((String) -> Unit)? = null,
    lassoClipboardCount: Int = 0,
    onCutLassoToClipboard: (() -> Unit)? = null,
    onCopyLassoToClipboard: (() -> Unit)? = null,
    onPasteLassoFromClipboard: (() -> Unit)? = null,
    onLassoPolygonCommitted: ((List<StrokePoint>, Float, Float, Map<String, Float>) -> Unit)? = null,
    onTapStampLassoAt: ((Float, Float, Float, Float, Float, Float, Float) -> Unit)? = null,
    onPinchExitStart: (() -> Unit)? = null,
    onPinchExitUpdate: ((scale: Float, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onPinchExitEnd: ((committed: Boolean, finalScale: Float, releaseZoomVelocity: Float) -> Unit)? = null,
    onCanvasAspectRatioChanged: ((Float) -> Unit)? = null,
    isPageLoading: Boolean = false,
    preferencesRepository: PreferencesRepository? = null,
    autoOpenNewNote: Boolean = false,
    onConsumeAutoOpenNewNote: (() -> Unit)? = null,
    autoEditPhotoId: String? = null,
    onConsumeAutoEditPhotoId: (() -> Unit)? = null,
    onExportImageWithAction: ((asPng: Boolean, transparentBg: Boolean, action: ExportAction) -> Unit)? = null,
    onSmartShapeStrokeCompleted: ((rawStroke: com.example.data.model.CanvasStroke, snappedStroke: com.example.data.model.CanvasStroke) -> Unit)? = null,
    onSaveTextNoteWithAnchor: ((String?, String, NoteFontStyle, Long, Float, Long, NoteBlockStyle, Float?, Float?) -> Unit)? = null,
    onTogglePaperGrain: ((Boolean, Boolean) -> Unit)? = null,
    onSetPageBackgroundTintWithScope: ((Long?, Boolean) -> Unit)? = null
) {
    CanvasScreen(
        pageMetadata = page?.toActivePageMetadata(),
        pageIndexLabel = pageIndexLabel,
        content = content,
        toolState = toolState,
        settings = settings,
        canUndo = canUndo,
        canRedo = canRedo,
        onBackToPages = onBackToPages,
        onFlipPage = onFlipPage,
        onStrokeCompleted = onStrokeCompleted,
        onUndo = onUndo,
        onRedo = onRedo,
        onClearCanvas = onClearCanvas,
        onSelectTool = onSelectTool,
        onToggleEraserSoftness = onToggleEraserSoftness,
        onSelectColor = onSelectColor,
        onSelectPaletteIndex = onSelectPaletteIndex,
        onSetTrayExpanded = onSetTrayExpanded,
        onToggleSpreadMode = onToggleSpreadMode,
        onSetDrawingActive = onSetDrawingActive,
        onSetColorMixerVisible = onSetColorMixerVisible,
        onSaveFavoriteColor = onSaveFavoriteColor,
        onSmartShapeBanner = onSmartShapeBanner,
        onRewindDelta = onRewindDelta,
        onLassoSelectionChanged = onLassoSelectionChanged,
        onLassoTransformCommitted = onLassoTransformCommitted,
        onDuplicateLasso = onDuplicateLasso,
        onDeleteLasso = onDeleteLasso,
        onTogglePalmRejection = onTogglePalmRejection,
        onApplyTemplate = onApplyTemplate,
        onToggleGrain = onToggleGrain,
        onSetPageBackgroundTint = onSetPageBackgroundTint,
        onAddCollagePhoto = onAddCollagePhoto,
        onUpdateCollagePhoto = onUpdateCollagePhoto,
        onDeleteCollagePhoto = onDeleteCollagePhoto,
        onSaveTextNote = onSaveTextNote,
        onMoveTextNote = onMoveTextNote,
        onDeleteTextNote = onDeleteTextNote,
        onExportImage = onExportImage,
        onExportImageWithAction = onExportImageWithAction,
        onAddColorToCustomPalettePage = onAddColorToCustomPalettePage,
        onReplaceCustomPaletteColor = onReplaceCustomPaletteColor,
        onRemoveCustomPaletteColor = onRemoveCustomPaletteColor,
        onCreateCustomPalettePage = onCreateCustomPalettePage,
        onDeleteCustomPalettePage = onDeleteCustomPalettePage,
        onMoveCustomPaletteSlotAcrossPages = onMoveCustomPaletteSlotAcrossPages,
        onSaveTextNoteWithStyle = onSaveTextNoteWithStyle,
        onToggleChecklistItem = onToggleChecklistItem,
        onBringCollagePhotoToFront = onBringCollagePhotoToFront,
        onSendCollagePhotoToBack = onSendCollagePhotoToBack,
        onAddCameraPhoto = onAddCameraPhoto,
        onShowUserMessage = onShowUserMessage,
        lassoClipboardCount = lassoClipboardCount,
        onCutLassoToClipboard = onCutLassoToClipboard,
        onCopyLassoToClipboard = onCopyLassoToClipboard,
        onPasteLassoFromClipboard = onPasteLassoFromClipboard,
        onLassoPolygonCommitted = onLassoPolygonCommitted,
        onTapStampLassoAt = onTapStampLassoAt,
        onPinchExitStart = onPinchExitStart,
        onPinchExitUpdate = onPinchExitUpdate,
        onPinchExitEnd = onPinchExitEnd,
        onCanvasAspectRatioChanged = onCanvasAspectRatioChanged,
        isPageLoading = isPageLoading,
        preferencesRepository = preferencesRepository,
        autoOpenNewNote = autoOpenNewNote,
        onConsumeAutoOpenNewNote = onConsumeAutoOpenNewNote,
        autoEditPhotoId = autoEditPhotoId,
        onConsumeAutoEditPhotoId = onConsumeAutoEditPhotoId,
        onSmartShapeStrokeCompleted = onSmartShapeStrokeCompleted,
        onSaveTextNoteWithAnchor = onSaveTextNoteWithAnchor,
        onTogglePaperGrain = onTogglePaperGrain,
        onSetPageBackgroundTintWithScope = onSetPageBackgroundTintWithScope
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanvasScreen(
    pageMetadata: ActivePageMetadata?,
    pageIndexLabel: String,
    content: PageContent,
    toolState: CanvasToolState,
    settings: StudioSettings,
    canUndo: Boolean,
    canRedo: Boolean,
    onBackToPages: () -> Unit,
    onFlipPage: (Int) -> Unit,
    onStrokeCompleted: (com.example.data.model.CanvasStroke) -> Unit,
    onUndo: () -> Boolean,
    onRedo: () -> Boolean,
    onClearCanvas: () -> Unit,
    onSelectTool: (com.example.data.model.BrushTool) -> Unit,
    onToggleEraserSoftness: () -> Unit,
    onSelectColor: (Long) -> Unit,
    onSelectPaletteIndex: (Int) -> Unit,
    onSetTrayExpanded: (Boolean) -> Unit,
    onToggleSpreadMode: () -> Unit,
    onSetDrawingActive: (Boolean) -> Unit,
    onSetColorMixerVisible: (Boolean) -> Unit,
    onSaveFavoriteColor: (Long) -> Unit,
    onSmartShapeBanner: (String?) -> Unit,
    onRewindDelta: (Int) -> Unit,
    onLassoSelectionChanged: (Set<String>) -> Unit,
    onLassoTransformCommitted: (Set<String>, Float, Float, Float, Float, Float, Float, Float) -> Unit,
    onDuplicateLasso: () -> Unit,
    onDeleteLasso: () -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onApplyTemplate: (PaperTemplate, Boolean) -> Unit,
    onToggleGrain: (Boolean) -> Unit,
    onSetPageBackgroundTint: (Long?) -> Unit,
    onAddCollagePhoto: (android.net.Uri) -> Unit,
    onUpdateCollagePhoto: (CollagePhotoItem) -> Unit,
    onDeleteCollagePhoto: (String) -> Unit,
    onSaveTextNote: (String?, String, NoteFontStyle, Long, Float, Long) -> Unit,
    onMoveTextNote: (String, Float, Float) -> Unit,
    onDeleteTextNote: (String) -> Unit,
    onExportImage: (asPng: Boolean, transparentBg: Boolean) -> Unit,
    onAddColorToCustomPalettePage: ((Int, Long) -> Unit)? = null,
    onReplaceCustomPaletteColor: ((Int, Int, Long) -> Unit)? = null,
    onRemoveCustomPaletteColor: ((Int, Int) -> Unit)? = null,
    onCreateCustomPalettePage: (() -> Unit)? = null,
    onDeleteCustomPalettePage: ((Int) -> Unit)? = null,
    onMoveCustomPaletteSlotAcrossPages: ((Int, Int, Int, Int) -> Boolean)? = null,
    onSaveTextNoteWithStyle: ((String?, String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit)? = null,
    onToggleChecklistItem: ((String, Int) -> Unit)? = null,
    onBringCollagePhotoToFront: ((String) -> Unit)? = null,
    onSendCollagePhotoToBack: ((String) -> Unit)? = null,
    onAddCameraPhoto: ((android.net.Uri, () -> Unit) -> Unit)? = null,
    onShowUserMessage: ((String) -> Unit)? = null,
    lassoClipboardCount: Int = 0,
    onCutLassoToClipboard: (() -> Unit)? = null,
    onCopyLassoToClipboard: (() -> Unit)? = null,
    onPasteLassoFromClipboard: (() -> Unit)? = null,
    onLassoPolygonCommitted: ((List<StrokePoint>, Float, Float, Map<String, Float>) -> Unit)? = null,
    onTapStampLassoAt: ((Float, Float, Float, Float, Float, Float, Float) -> Unit)? = null,
    onPinchExitStart: (() -> Unit)? = null,
    onPinchExitUpdate: ((scale: Float, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onPinchExitEnd: ((committed: Boolean, finalScale: Float, releaseZoomVelocity: Float) -> Unit)? = null,
    onCanvasAspectRatioChanged: ((Float) -> Unit)? = null,
    isPageLoading: Boolean = false,
    preferencesRepository: PreferencesRepository? = null,
    autoOpenNewNote: Boolean = false,
    onConsumeAutoOpenNewNote: (() -> Unit)? = null,
    autoEditPhotoId: String? = null,
    onConsumeAutoEditPhotoId: (() -> Unit)? = null,
    onExportImageWithAction: ((asPng: Boolean, transparentBg: Boolean, action: ExportAction) -> Unit)? = null,
    onSmartShapeStrokeCompleted: ((rawStroke: com.example.data.model.CanvasStroke, snappedStroke: com.example.data.model.CanvasStroke) -> Unit)? = null,
    onSaveTextNoteWithAnchor: ((String?, String, NoteFontStyle, Long, Float, Long, NoteBlockStyle, Float?, Float?) -> Unit)? = null,
    onTogglePaperGrain: ((Boolean, Boolean) -> Unit)? = null,
    onSetPageBackgroundTintWithScope: ((Long?, Boolean) -> Unit)? = null
) {
    val pageId = pageMetadata?.id
    val context = LocalContext.current
    val canvasCoroutineScope = rememberCoroutineScope()
    val activePrefsRepository = remember(context, preferencesRepository) {
        preferencesRepository ?: PreferencesRepository(context)
    }
    val gestureHintController = remember(activePrefsRepository) { ContextualGestureHintController() }
    val latestRewindGestureEnabled by rememberUpdatedState(settings.rewindGestureEnabled)
    val latestOnStrokeCompleted by rememberUpdatedState(onStrokeCompleted)
    val latestOnSmartShapeStrokeCompleted by rememberUpdatedState(onSmartShapeStrokeCompleted)
    val latestOnUndo by rememberUpdatedState(onUndo)
    val latestOnRedo by rememberUpdatedState(onRedo)
    val latestOnPinchExitStart by rememberUpdatedState(onPinchExitStart)
    val latestOnPinchExitUpdate by rememberUpdatedState(onPinchExitUpdate)
    val latestOnPinchExitEnd by rememberUpdatedState(onPinchExitEnd)
    val latestOnCanvasAspectRatioChanged by rememberUpdatedState(onCanvasAspectRatioChanged)
    val template = remember(pageMetadata?.paperTemplate) {
        PaperTemplate.entries.firstOrNull { it.name == pageMetadata?.paperTemplate } ?: PaperTemplate.PURE_WHITE
    }
    val grainEnabled = pageMetadata?.paperGrainEnabled ?: true

    var showExportSheet by remember { mutableStateOf(false) }
    var showPhotoSourceDialog by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<CanvasTextNote?>(null) }
    var showNewNoteDialog by remember { mutableStateOf(false) }
    var pendingNewNoteAnchor by remember(pageId) { mutableStateOf<Pair<Set<String>, Pair<Float, Float>>?>(null) }
    val latestOnMoveTextNote by rememberUpdatedState(onMoveTextNote)
    LaunchedEffect(content.notes, pendingNewNoteAnchor) {
        val pending = pendingNewNoteAnchor ?: return@LaunchedEffect
        val (previousIds, targetAnchor) = pending
        val created = content.notes.lastOrNull { it.id !in previousIds } ?: return@LaunchedEffect
        pendingNewNoteAnchor = null
        val (clampedX, clampedY) = PaperNoteLayoutSpec.clampNoteAnchor(targetAnchor.first, targetAnchor.second)
        if (abs(created.x - clampedX) > 0.001f || abs(created.y - clampedY) > 0.001f) {
            latestOnMoveTextNote(created.id, clampedX, clampedY)
        }
    }
    var isPhotoEditMode by remember { mutableStateOf(false) }
    var isPhotoCropMode by remember { mutableStateOf(false) }
    var selectedPhotoId by remember { mutableStateOf<String?>(null) }
    val photoEditPreviewState = remember(pageId) { PhotoEditPreviewState() }
    var knownPhotoIds by remember(pageId) { mutableStateOf<Set<String>>(emptySet()) }
    var hasSyncedInitialPhotos by remember(pageId) { mutableStateOf(false) }
    var isEyedropperActive by remember { mutableStateOf(false) }
    var isQuickEyedropperActive by remember { mutableStateOf(false) }
    var pendingEyedropperMixerColorEvent by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    val nextEyedropperMixerColorToken = remember { intArrayOf(0) }
    val latestShowColorMixer by rememberUpdatedState(toolState.showColorMixer)
    val latestOnSelectColor by rememberUpdatedState(onSelectColor)
    LaunchedEffect(toolState.showColorMixer) {
        if (!toolState.showColorMixer) {
            pendingEyedropperMixerColorEvent = null
        }
    }
    var isLoupeActive by remember { mutableStateOf(false) }
    var loupeMagnification by remember { mutableFloatStateOf(CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION) }
    var rewindDialAngleDeg by remember { mutableFloatStateOf(0f) }
    var isRewindActive by remember { mutableStateOf(false) }
    var isRewindingBack by remember { mutableStateOf(true) }
    var rewindBoundaryState by remember { mutableStateOf(RewindBoundaryState.NONE) }
    var isLivePinchExiting by remember(pageId) { mutableStateOf(false) }

    val drawingSurfaceViewRef = remember { arrayOfNulls<DrawingSurfaceView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            drawingSurfaceViewRef[0] = null
        }
    }

    fun clearPhotoEditPreview() {
        photoEditPreviewState.clear()
        drawingSurfaceViewRef[0]?.setLivePreviewPhoto(null)
    }

    fun enterPhotoEditMode(targetPhotoId: String? = null) {
        if (content.photos.isEmpty()) return
        if (toolState.hasLassoSelection) {
            onLassoSelectionChanged(emptySet())
        }
        isEyedropperActive = false
        isLoupeActive = false
        isPhotoCropMode = false
        drawingSurfaceViewRef[0]?.setCropGhostPhotoId(null)
        isPhotoEditMode = true
        selectedPhotoId = targetPhotoId ?: selectedPhotoId ?: content.photos.lastOrNull()?.id
    }

    fun enterPhotoCropMode(targetPhotoId: String? = null) {
        val resolvedId = targetPhotoId ?: selectedPhotoId ?: content.photos.lastOrNull()?.id ?: return
        if (content.photos.none { it.id == resolvedId }) return
        if (toolState.hasLassoSelection) {
            onLassoSelectionChanged(emptySet())
        }
        isEyedropperActive = false
        isLoupeActive = false
        isPhotoEditMode = true
        selectedPhotoId = resolvedId
        clearPhotoEditPreview()
        isPhotoCropMode = true
        drawingSurfaceViewRef[0]?.setCropGhostPhotoId(resolvedId)
    }

    fun exitPhotoCropMode() {
        isPhotoCropMode = false
        clearPhotoEditPreview()
        drawingSurfaceViewRef[0]?.setCropGhostPhotoId(null)
    }

    fun exitPhotoEditMode() {
        isPhotoCropMode = false
        isPhotoEditMode = false
        selectedPhotoId = null
        clearPhotoEditPreview()
        drawingSurfaceViewRef[0]?.setCropGhostPhotoId(null)
    }

    fun switchFromPhotoEditToScissors() {
        isEyedropperActive = false
        isLoupeActive = false
        exitPhotoEditMode()
        onSelectTool(BrushTool.CUT_LASSO)
        gestureHintController.onEditCompleted()
    }

    val latestOnPhotoLongPressed by rememberUpdatedState<(String) -> Unit> { targetPhotoId ->
        enterPhotoEditMode(targetPhotoId = targetPhotoId)
    }

    fun markGestureHintPerformed(hint: GestureHintType) {
        if (gestureHintController.onGesturePerformed(hint)) {
            canvasCoroutineScope.launch {
                activePrefsRepository.markGestureHintSeen(hint)
            }
        }
    }

    LaunchedEffect(activePrefsRepository) {
        gestureHintController.initialize(activePrefsRepository.getGestureHintsSeen())
    }

    LaunchedEffect(toolState.trayExpanded, isPageLoading) {
        if (!isPageLoading && toolState.trayExpanded) {
            gestureHintController.onTrayExpandedChanged(expanded = true)
        }
    }

    BackHandler {
        if (isEyedropperActive) {
            isEyedropperActive = false
        } else if (toolState.showColorMixer) {
            onSetColorMixerVisible(false)
        } else if (isLoupeActive) {
            isLoupeActive = false
        } else if (isPhotoCropMode) {
            exitPhotoCropMode()
        } else if (isPhotoEditMode) {
            exitPhotoEditMode()
        } else if (toolState.hasLassoSelection) {
            onLassoSelectionChanged(emptySet())
        } else if (CanvasRulerSelection.current) {
            CanvasRulerSelection.setActive(false)
        } else {
            onBackToPages()
        }
    }

    val viewportState = remember { CanvasViewportState() }
    val loupeOverlayState = remember { CanvasLoupeOverlayState() }
    val spotlightOverlayRenderTick = remember { mutableIntStateOf(0) }
    val spotlightOverlayTickCounter = remember { intArrayOf(0) }
    val hasSpotlightStrokes = remember(content.strokes) {
        StrokeRenderer.hasSpotlightStrokes(content.strokes)
    }
    val shouldComposeTopLevelSpotlightOverlay = content.notes.isNotEmpty() &&
        (hasSpotlightStrokes || toolState.activeTool == BrushTool.SPOTLIGHT)

    LaunchedEffect(pageId) {
        drawingSurfaceViewRef[0]?.resetViewport()
        viewportState.reset()
        pendingEyedropperMixerColorEvent = null
        loupeOverlayState.reset()
        rewindDialAngleDeg = 0f
        isRewindActive = false
        isRewindingBack = true
        rewindBoundaryState = RewindBoundaryState.NONE
        exitPhotoEditMode()
        showPhotoSourceDialog = false
        editingNote = null
        showNewNoteDialog = false
        isEyedropperActive = false
        isLoupeActive = false
        CanvasRulerSelection.setActive(false)
        loupeMagnification = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION
    }

    LaunchedEffect(pageId, autoOpenNewNote, isPageLoading) {
        if (autoOpenNewNote && !isPageLoading) {
            exitPhotoEditMode()
            editingNote = null
            showNewNoteDialog = true
            onConsumeAutoOpenNewNote?.invoke()
        }
    }

    LaunchedEffect(isPhotoEditMode, isPhotoCropMode, selectedPhotoId) {
        if (!isPhotoEditMode) {
            isPhotoCropMode = false
            clearPhotoEditPreview()
            drawingSurfaceViewRef[0]?.setCropGhostPhotoId(null)
        } else {
            val ghostId = if (isPhotoCropMode) selectedPhotoId else null
            drawingSurfaceViewRef[0]?.setCropGhostPhotoId(ghostId)
        }
    }

    LaunchedEffect(
        toolState.selectedLassoStrokeIds,
        toolState.selectedLassoPhotoIds,
        toolState.selectedLassoNoteIds
    ) {
        if (toolState.hasLassoSelection) {
            if (isPhotoEditMode) {
                exitPhotoEditMode()
            }
            if (isEyedropperActive) {
                isEyedropperActive = false
            }
        }
    }

    LaunchedEffect(pageId, isPageLoading, content.photos, autoEditPhotoId) {
        val currentIds = content.photos.map { it.id }.toSet()
        val currentPreview = photoEditPreviewState.previewPhoto
        if (currentPreview != null && currentPreview.id !in currentIds) {
            clearPhotoEditPreview()
        }
        if (isPageLoading) {
            hasSyncedInitialPhotos = false
            knownPhotoIds = emptySet()
            if (isPhotoEditMode) {
                exitPhotoEditMode()
            }
            return@LaunchedEffect
        }
        if (!hasSyncedInitialPhotos) {
            knownPhotoIds = currentIds
            hasSyncedInitialPhotos = true
            val pendingAutoEditId = autoEditPhotoId
            if (pendingAutoEditId != null && pendingAutoEditId in currentIds) {
                enterPhotoEditMode(targetPhotoId = pendingAutoEditId)
                onConsumeAutoEditPhotoId?.invoke()
            } else {
                if (pendingAutoEditId != null) {
                    onConsumeAutoEditPhotoId?.invoke()
                }
                if (content.photos.isEmpty()) {
                    exitPhotoEditMode()
                } else if (selectedPhotoId != null && selectedPhotoId !in currentIds) {
                    selectedPhotoId = content.photos.lastOrNull()?.id
                }
            }
            return@LaunchedEffect
        }
        val newlyAdded = content.photos.filter { it.id !in knownPhotoIds }
        if (newlyAdded.isNotEmpty()) {
            enterPhotoEditMode(targetPhotoId = newlyAdded.last().id)
        } else if (content.photos.isEmpty()) {
            exitPhotoEditMode()
        } else if (selectedPhotoId != null && selectedPhotoId !in currentIds) {
            selectedPhotoId = content.photos.lastOrNull()?.id
        }
        if (currentIds.isNotEmpty()) {
            knownPhotoIds = knownPhotoIds + currentIds
        }
    }

    LaunchedEffect(toolState.smartShapeBanner) {
        if (toolState.smartShapeBanner != null) {
            delay(1500)
            onSmartShapeBanner(null)
        }
    }

    fun notifyUser(message: String) {
        if (onShowUserMessage != null) {
            onShowUserMessage(message)
        } else {
            runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
        }
    }

    val photoCaptureController = com.example.ui.components.rememberSafePhotoCaptureController(
        onGalleryPicked = { _, uri -> onAddCollagePhoto(uri) },
        onCameraCaptured = { _, captureUri, cleanupTempFile ->
            if (onAddCameraPhoto != null) {
                onAddCameraPhoto(captureUri, cleanupTempFile)
            } else {
                // Do not synchronously delete here: onAddCollagePhoto may import asynchronously.
                onAddCollagePhoto(captureUri)
            }
        },
        onShowMessage = { message -> notifyUser(message) }
    )

    fun launchGalleryPicker() {
        photoCaptureController.launchGallery()
    }

    fun launchCameraCapture() {
        photoCaptureController.launchCamera()
    }

    val live3DPinchHandoffActive = isLivePinchExiting && latestOnPinchExitStart != null
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(if (live3DPinchHandoffActive) Color.Transparent else Color(0xFFEBEAE6))
    ) {
        LocalHudRecompositionTracker.current?.invoke("CanvasScreenTopContainer")
        val isWideDevice = maxWidth >= 820.dp
        val showSpreadGutter = toolState.spreadModeEnabled || isWideDevice
        val density = LocalDensity.current
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val containerHeightPx = with(density) { maxHeight.toPx() }
        var measuredEyedropperBannerBottomPx by remember { mutableFloatStateOf(0f) }
        var measuredTopBarBottomPx by remember { mutableFloatStateOf(0f) }
        var measuredPhotoEditBannerBottomPx by remember { mutableFloatStateOf(0f) }
        var measuredToolTrayHeightPx by remember { mutableFloatStateOf(0f) }
        val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val navigationBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
        val systemGestureBottomPx = WindowInsets.systemGestures.getBottom(density).toFloat()
        val bottomEdgeInsetPx = maxOf(navigationBarBottomPx, systemGestureBottomPx)
        val latestOnSetTrayExpanded by rememberUpdatedState(onSetTrayExpanded)
        var isCanvasDrawingActive by remember(pageMetadata?.id) { mutableStateOf(false) }
        val defaultTopBarBottomPx = statusBarTopPx + with(density) { 64.dp.toPx() }
        val noteTopSafeBottomPx = maxOf(defaultTopBarBottomPx, measuredTopBarBottomPx) + with(density) { 8.dp.toPx() }
        val defaultEyedropperTopSafePx = statusBarTopPx + with(density) { 96.dp.toPx() }
        val eyedropperTopSafeInsetPx = maxOf(
            defaultEyedropperTopSafePx,
            if (measuredEyedropperBannerBottomPx > 0f) {
                measuredEyedropperBannerBottomPx + with(density) { 8.dp.toPx() }
            } else {
                0f
            }
        )
        val eyedropperBottomSafeInsetPx = navigationBarBottomPx + with(density) {
            (if (toolState.trayExpanded) 96.dp else 36.dp).toPx()
        }
        val noteBottomSafeLimitPx = (containerHeightPx - eyedropperBottomSafeInsetPx - with(density) { 48.dp.toPx() })
            .coerceAtLeast(noteTopSafeBottomPx)

        // Full-Bleed Physical Paper & Two-Stage Ink Surface
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("drawing_canvas_surface"),
            factory = { ctx ->
                DrawingSurfaceView(ctx).apply {
                    drawingSurfaceViewRef[0] = this
                    this.onStrokeCompleted = { stroke ->
                        gestureHintController.onStrokeCompleted(latestRewindGestureEnabled)
                        latestOnStrokeCompleted(stroke)
                    }
                    this.onSmartShapeStrokeCompleted = { rawStroke, snappedStroke ->
                        gestureHintController.onStrokeCompleted(latestRewindGestureEnabled)
                        val smartShapeHandler = latestOnSmartShapeStrokeCompleted
                        if (smartShapeHandler != null) {
                            smartShapeHandler(rawStroke, snappedStroke)
                        } else {
                            latestOnStrokeCompleted(snappedStroke)
                        }
                    }
                    this.onUndoRequested = { latestOnUndo() }
                    this.onRedoRequested = { latestOnRedo() }
                    this.onPinchExitRequested = {
                        markGestureHintPerformed(GestureHintType.PINCH_EXIT)
                        onBackToPages()
                    }
                    if (latestOnPinchExitStart != null || latestOnPinchExitUpdate != null || latestOnPinchExitEnd != null) {
                        this.onPinchExitStart = {
                            isLivePinchExiting = true
                            latestOnPinchExitStart?.invoke()
                        }
                        this.onPinchExitUpdate = { sc, ox, oy ->
                            latestOnPinchExitUpdate?.invoke(sc, ox, oy)
                        }
                        this.onPinchExitEnd = { committed, finalScale, releaseZoomVelocity ->
                            isLivePinchExiting = false
                            if (committed) {
                                markGestureHintPerformed(GestureHintType.PINCH_EXIT)
                            }
                            latestOnPinchExitEnd?.invoke(committed, finalScale, releaseZoomVelocity)
                        }
                    }
                    this.onDrawingActiveChanged = { active ->
                        isCanvasDrawingActive = active
                        if (active && isPhotoEditMode) exitPhotoEditMode()
                        onSetDrawingActive(active)
                    }
                    this.onSmartShapeRecognized = { label -> onSmartShapeBanner(label) }
                    this.onRewindDeltaChanged = { delta ->
                        if (delta != 0) {
                            markGestureHintPerformed(GestureHintType.REWIND)
                        }
                        onRewindDelta(delta)
                    }
                    this.onRewindAngleChanged = { deg -> rewindDialAngleDeg = deg }
                    this.onRewindActiveChanged = { active, rewindingBack ->
                        isRewindActive = active
                        if (active) {
                            isRewindingBack = rewindingBack
                            markGestureHintPerformed(GestureHintType.REWIND)
                        } else {
                            rewindBoundaryState = RewindBoundaryState.NONE
                        }
                    }
                    this.onRewindBoundaryChanged = { boundary ->
                        rewindBoundaryState = boundary
                    }
                    this.onEyedropperColorPicked = { argb ->
                        isEyedropperActive = false
                        isQuickEyedropperActive = false
                        if (latestShowColorMixer) {
                            val token = ++nextEyedropperMixerColorToken[0]
                            pendingEyedropperMixerColorEvent = token to argb
                        } else {
                            latestOnSelectColor(argb)
                        }
                    }
                    this.onQuickEyedropperActiveChanged = { active ->
                        isQuickEyedropperActive = active
                    }
                    this.onPhotoLongPressed = { photoId ->
                        latestOnPhotoLongPressed(photoId)
                    }
                    this.onLassoSelectionChanged = { ids ->
                        if (ids.isNotEmpty()) {
                            exitPhotoEditMode()
                            isEyedropperActive = false
                        }
                        onLassoSelectionChanged(ids)
                    }
                    this.onLassoPolygonCommitted = onLassoPolygonCommitted?.let { handler ->
                        { polygon, wF, hF, noteTopSafeOffsetsNormY ->
                            exitPhotoEditMode()
                            isEyedropperActive = false
                            handler(polygon, wF, hF, noteTopSafeOffsetsNormY)
                        }
                    }
                    this.onLassoTapStampRequested = onTapStampLassoAt?.let { handler ->
                        { nx, ny, sc, rot, px, py, aspectRatio ->
                            gestureHintController.onEditCompleted()
                            handler(nx, ny, sc, rot, px, py, aspectRatio)
                        }
                    }
                    this.onLassoTransformCommitted = { ids, dx, dy, sc, rot, px, py, aspectRatio ->
                        gestureHintController.onEditCompleted()
                        onLassoTransformCommitted(ids, dx, dy, sc, rot, px, py, aspectRatio)
                    }
                    this.onViewportChanged = { sc, ox, oy ->
                        viewportState.update(sc, ox, oy)
                    }
                    this.onViewportTransformingChanged = { transforming ->
                        viewportState.isTransforming = transforming
                    }
                    this.onLoupeMagnificationChanged = { mag ->
                        loupeMagnification = mag
                    }
                    this.onLoupeClosed = {
                        isLoupeActive = false
                        loupeMagnification = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION
                    }
                    this.onLoupeGeometryChanged = { _, cxNorm, cyNorm, radiusPx ->
                        loupeOverlayState.update(cxNorm, cyNorm, radiusPx)
                    }
                    this.onCanvasAspectRatioChanged = { ratio ->
                        latestOnCanvasAspectRatioChanged?.invoke(ratio)
                    }
                    this.onRequestExpandTray = {
                        latestOnSetTrayExpanded(true)
                    }
                    this.onSpotlightOverlayInvalidated = {
                        val next = spotlightOverlayTickCounter[0] + 1
                        spotlightOverlayTickCounter[0] = next
                        spotlightOverlayRenderTick.intValue = next
                    }
                }
            },
            update = { view ->
                view.deferSpotlightOverlayToTopLayer = shouldComposeTopLevelSpotlightOverlay
                view.updateState(
                    strokes = content.strokes,
                    photos = content.photos,
                    notes = content.notes,
                    editingNoteId = editingNote?.id,
                    noteTopSafeBottomPx = noteTopSafeBottomPx,
                    noteBottomSafeLimitPx = noteBottomSafeLimitPx,
                    template = template,
                    grainEnabled = grainEnabled,
                    spreadGutter = showSpreadGutter,
                    pageBackgroundArgb = content.pageBackgroundArgb,
                    tool = toolState.activeTool,
                    colorArgb = toolState.activeColorArgb,
                    eraserSoftness = toolState.eraserSoftness,
                    palmRejection = settings.palmRejectionEnabled,
                    rewindEnabled = settings.rewindGestureEnabled,
                    smartShape = settings.smartShapeEnabled,
                    barrelEraser = settings.stylusBarrelEraser,
                    preset = settings.stylusPreset,
                    selectedLassoIds = toolState.selectedLassoStrokeIds,
                    selectedLassoPhotoIds = toolState.selectedLassoPhotoIds,
                    selectedLassoNoteIds = toolState.selectedLassoNoteIds,
                    selectedLassoPolygon = toolState.selectedLassoPolygon,
                    eyedropperActive = isEyedropperActive,
                    loupeActive = isLoupeActive,
                    loupeMagnification = loupeMagnification,
                    photoEditMode = isPhotoEditMode,
                    eyedropperTopSafeInsetPx = eyedropperTopSafeInsetPx,
                    eyedropperBottomSafeInsetPx = eyedropperBottomSafeInsetPx,
                    trayExpanded = toolState.trayExpanded,
                    bottomEdgeInsetPx = bottomEdgeInsetPx,
                    canUndo = canUndo,
                    canRedo = canRedo
                )
            }
        )

        // Shield premature touch/drawing input while async page content is loading
        if (isPageLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    }
                    .testTag("canvas_page_loading_shield")
            )
        }

        // Resolve base paper color once so floating notes, top bar chrome, and inline editor share adaptive contrast
        val basePaperInt = PaperRenderer.getPaperBaseColor(template, content.pageBackgroundArgb)

        // Floating Editorial Note Text Layer (rendered below active Photo Edit Overlay so handles/capsules are never occluded)
        if (content.notes.isNotEmpty()) {
            FloatingTextNotesLayer(
                notes = content.notes,
                editingNoteId = editingNote?.id,
                hiddenNoteIds = toolState.selectedLassoNoteIds,
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                noteTopSafeBottomPx = noteTopSafeBottomPx,
                noteBottomSafeLimitPx = noteBottomSafeLimitPx,
                viewportState = viewportState,
                loupeOverlayState = loupeOverlayState,
                basePaperInt = basePaperInt,
                live3DPinchHandoffActive = live3DPinchHandoffActive,
                isEyedropperActive = isEyedropperActive,
                isQuickEyedropperActive = isQuickEyedropperActive,
                isLoupeActive = isLoupeActive,
                activeTool = toolState.activeTool,
                hasLassoSelection = toolState.hasLassoSelection,
                isPhotoEditMode = isPhotoEditMode,
                isRewindActive = isRewindActive,
                isDrawingActive = toolState.isDrawingActive,
                onEditNote = { note ->
                    exitPhotoEditMode()
                    showNewNoteDialog = false
                    editingNote = note
                },
                onMoveNote = onMoveTextNote,
                onToggleChecklistItem = onToggleChecklistItem,
                onSaveTextNote = onSaveTextNote,
                onSaveTextNoteWithStyle = onSaveTextNoteWithStyle
            )
        }

        // Read-only, touch-passthrough Page-Level Spotlight Overlay above FloatingTextNotesLayer
        // so unfocused notes dim 1:1 with paper/photos/ink while InlineCanvasTextNoteEditor and
        // Photo Edit / Crop overlays stay unobstructed above it. Zero composition/bitmap overhead when absent.
        if (shouldComposeTopLevelSpotlightOverlay) {
            TopLevelSpotlightOverlay(
                drawingSurfaceViewProvider = { drawingSurfaceViewRef[0] },
                renderTickProvider = { spotlightOverlayRenderTick.intValue },
                viewportState = viewportState,
                loupeOverlayState = loupeOverlayState,
                live3DPinchHandoffActive = live3DPinchHandoffActive,
                isLoupeActive = isLoupeActive,
                editingNoteId = editingNote?.id
            )
        }

        // Explicit Photo Edit Mode Overlay (rendered above floating notes so handles/capsules stay unobstructed)
        if (isPhotoEditMode && content.photos.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("photo_edit_outside_scrim")
                        .pointerInput(toolState.trayExpanded, bottomEdgeInsetPx) {
                            if (toolState.trayExpanded) return@pointerInput
                            val hotzoneHeightPx = with(density) {
                                DrawingSurfaceView.BOTTOM_EDGE_TRAY_HOTZONE_DP.dp.toPx()
                            }
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial
                                )
                                val safeBottomY = (size.height.toFloat() - bottomEdgeInsetPx).coerceAtLeast(0f)
                                val hotzoneTopY = (safeBottomY - hotzoneHeightPx).coerceAtLeast(0f)
                                if (down.position.y < hotzoneTopY) return@awaitEachGesture
                                val downPos = down.position
                                val touchSlop = viewConfiguration.touchSlop.coerceAtLeast(1f)
                                var triggeredExpand = false
                                while (true) {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) {
                                        if (triggeredExpand) {
                                            change?.consume()
                                        }
                                        break
                                    }
                                    if (triggeredExpand) {
                                        change.consume()
                                        continue
                                    }
                                    val dx = change.position.x - downPos.x
                                    val dy = change.position.y - downPos.y
                                    if (hypot(dx, dy) <= touchSlop) continue
                                    if (dy < -touchSlop && abs(dy) > abs(dx) * 1.4f) {
                                        triggeredExpand = true
                                        change.consume()
                                        latestOnSetTrayExpanded(true)
                                    } else {
                                        break
                                    }
                                }
                            }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (isPhotoCropMode) {
                                    exitPhotoCropMode()
                                } else {
                                    exitPhotoEditMode()
                                }
                            }
                        )
                )

                val selectedPhoto = content.photos.firstOrNull { it.id == selectedPhotoId }
                if (isPhotoCropMode && selectedPhoto != null) {
                    PhotoRectCropOverlay(
                        item = selectedPhoto,
                        containerWidthPx = containerWidthPx,
                        containerHeightPx = containerHeightPx,
                        viewportStateProvider = { viewportState },
                        previewStateProvider = { photoEditPreviewState },
                        onPreviewChange = { preview ->
                            photoEditPreviewState.update(preview)
                            drawingSurfaceViewRef[0]?.setLivePreviewPhoto(preview)
                        },
                        onUpdate = { updated ->
                            clearPhotoEditPreview()
                            onUpdateCollagePhoto(updated)
                        }
                    )
                } else {
                    content.photos.forEach { photo ->
                        PhotoEditSelectionOverlay(
                            item = photo,
                            isSelected = selectedPhotoId == photo.id,
                            containerWidthPx = containerWidthPx,
                            containerHeightPx = containerHeightPx,
                            viewportStateProvider = { viewportState },
                            onSelect = { selectedPhotoId = photo.id },
                            onPreviewChange = { preview ->
                                photoEditPreviewState.update(preview)
                                drawingSurfaceViewRef[0]?.setLivePreviewPhoto(preview)
                            },
                            onUpdate = { updated ->
                                clearPhotoEditPreview()
                                onUpdateCollagePhoto(updated)
                            }
                        )
                    }

                    if (selectedPhoto != null) {
                        val selectedIndex = content.photos.indexOfFirst { it.id == selectedPhoto.id }
                        val showLayerOrderControls = content.photos.size >= 2
                        val canBringToFront = showLayerOrderControls && selectedIndex in 0 until content.photos.lastIndex
                        val canSendToBack = showLayerOrderControls && selectedIndex > 0
                        val photoEditBannerVisible = !(isEyedropperActive || isQuickEyedropperActive) &&
                            isPhotoEditMode && content.photos.isNotEmpty()
                        val fallbackTopOccupiedPx = statusBarTopPx + with(density) {
                            (if (photoEditBannerVisible) 140.dp else 64.dp).toPx()
                        }
                        val measuredTopOccupiedPx = maxOf(
                            measuredTopBarBottomPx,
                            if (photoEditBannerVisible) measuredPhotoEditBannerBottomPx else 0f
                        )
                        val effectiveTopOccupiedPx = if (measuredTopOccupiedPx > 0f) {
                            measuredTopOccupiedPx
                        } else {
                            fallbackTopOccupiedPx
                        }
                        val fallbackBottomOccupiedPx = bottomEdgeInsetPx + with(density) {
                            (if (toolState.trayExpanded) 108.dp else 44.dp).toPx()
                        }
                        val effectiveBottomOccupiedPx = if (measuredToolTrayHeightPx > 0f) {
                            maxOf(bottomEdgeInsetPx, measuredToolTrayHeightPx)
                        } else {
                            fallbackBottomOccupiedPx
                        }
                        PhotoEditFloatingCapsule(
                            item = selectedPhoto,
                            containerWidthPx = containerWidthPx,
                            containerHeightPx = containerHeightPx,
                            viewportStateProvider = { viewportState },
                            previewStateProvider = { photoEditPreviewState },
                            topOccupiedPx = effectiveTopOccupiedPx,
                            bottomOccupiedPx = effectiveBottomOccupiedPx,
                            showLayerOrderControls = showLayerOrderControls,
                            canBringToFront = canBringToFront,
                            canSendToBack = canSendToBack,
                            onBringToFront = {
                                clearPhotoEditPreview()
                                onBringCollagePhotoToFront?.invoke(selectedPhoto.id)
                            },
                            onSendToBack = {
                                clearPhotoEditPreview()
                                onSendCollagePhotoToBack?.invoke(selectedPhoto.id)
                            },
                            onEnterRectCrop = {
                                enterPhotoCropMode(selectedPhoto.id)
                            },
                            onCycleCropShape = {
                                clearPhotoEditPreview()
                                onUpdateCollagePhoto(
                                    CollagePhotoRenderer.cycleCropShape(selectedPhoto)
                                )
                            },
                            onSwitchToScissors = {
                                switchFromPhotoEditToScissors()
                            },
                            onToggleBorderStyle = {
                                clearPhotoEditPreview()
                                onUpdateCollagePhoto(
                                    CollagePhotoRenderer.toggleBorderStyle(selectedPhoto)
                                )
                            },
                            onDelete = {
                                clearPhotoEditPreview()
                                if (selectedPhotoId == selectedPhoto.id) selectedPhotoId = null
                                onDeleteCollagePhoto(selectedPhoto.id)
                            }
                        )
                    }
                }
            }
        }

        // Adapt top bar chrome contrast smoothly for rich rainbow pages (e.g. crimson red, teal, cobalt)
        val paperLuma = (0.299f * android.graphics.Color.red(basePaperInt) +
            0.587f * android.graphics.Color.green(basePaperInt) +
            0.114f * android.graphics.Color.blue(basePaperInt)) / 255f
        val chromeTint = if (paperLuma < 0.62f) Color.White else InkCharcoal
        val chromePillBg = if (paperLuma < 0.62f) {
            Color.Black.copy(alpha = 0.14f)
        } else {
            Color(0xFF1F1C19).copy(alpha = 0.05f)
        }
        val adaptiveBadgeBg = if (paperLuma < 0.62f) {
            Color.Black.copy(alpha = 0.32f)
        } else {
            Color.White.copy(alpha = 0.84f)
        }
        val adaptiveBadgeBorder = if (paperLuma < 0.62f) {
            Color.White.copy(alpha = 0.18f)
        } else {
            InkCharcoal.copy(alpha = 0.12f)
        }

        // 1:1 Ultra-Minimal Canvas Top Bar:
        // Left: `×` Close | Center: Page Nav Pill & adaptive status badges | Right: Loupe + `↶ ↷` Undo/Redo
        CanvasTopBar(
            pageIndexLabel = pageIndexLabel,
            isDrawingActive = toolState.isDrawingActive || live3DPinchHandoffActive,
            isNoteEditing = showNewNoteDialog || editingNote != null,
            viewportState = viewportState,
            hasPhotos = content.photos.isNotEmpty(),
            isPhotoEditMode = isPhotoEditMode,
            isLoupeActive = isLoupeActive,
            loupeMagnification = loupeMagnification,
            lassoClipboardCount = lassoClipboardCount,
            canUndo = canUndo,
            canRedo = canRedo,
            chromeTint = chromeTint,
            chromePillBg = chromePillBg,
            adaptiveBadgeBg = adaptiveBadgeBg,
            adaptiveBadgeBorder = adaptiveBadgeBorder,
            onBackToPages = onBackToPages,
            onFlipPage = onFlipPage,
            onResetZoom = { drawingSurfaceViewRef[0]?.animateViewportBackToIdentity() },
            onEnterPhotoEditMode = { enterPhotoEditMode() },
            onPasteLassoFromClipboard = onPasteLassoFromClipboard?.let { pasteHandler ->
                {
                    isEyedropperActive = false
                    isQuickEyedropperActive = false
                    exitPhotoEditMode()
                    pasteHandler()
                }
            },
            onCycleLoupeMagnification = {
                loupeMagnification = CanvasZoomMath.nextLoupeMagnification(loupeMagnification)
            },
            onCloseLoupe = { isLoupeActive = false },
            onToggleLoupe = {
                if (!isLoupeActive) {
                    isEyedropperActive = false
                    exitPhotoEditMode()
                }
                isLoupeActive = !isLoupeActive
            },
            onUndo = { onUndo() },
            onRedo = { onRedo() },
            modifier = Modifier.onGloballyPositioned { coords ->
                val bottomPx = coords.positionInParent().y + coords.size.height
                if (bottomPx > 0f && abs(measuredTopBarBottomPx - bottomPx) > 0.5f) {
                    measuredTopBarBottomPx = bottomPx
                }
            }
        )

        // Unified Top-Center Floating Mode Arbitration (strictly at most one banner below CanvasTopBar)
        val topBarBannerTopDp = with(density) {
            val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
            val measuredHeightDp = if (measuredTopBarBottomPx > statusBarTopPx) {
                (measuredTopBarBottomPx - statusBarTopPx).toDp()
            } else {
                0.dp
            }
            if (measuredHeightDp > 68.dp) measuredHeightDp else 56.dp
        }
        val showEyedropperBanner = isEyedropperActive || isQuickEyedropperActive
        val showPhotoEditBanner = !showEyedropperBanner && isPhotoEditMode && content.photos.isNotEmpty()
        val showLassoBanner = !showEyedropperBanner && !showPhotoEditBanner && toolState.hasLassoSelection
        val showSmartShapeBanner = !showEyedropperBanner && !showPhotoEditBanner && !showLassoBanner && toolState.smartShapeBanner != null

        // Eyedropper active whisper banner
        AnimatedVisibility(
            visible = showEyedropperBanner,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = topBarBannerTopDp)
                .onGloballyPositioned { coords ->
                    val bottomPx = coords.positionInParent().y + coords.size.height
                    if (bottomPx > 0f) {
                        measuredEyedropperBannerBottomPx = bottomPx
                    }
                }
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkCharcoal.copy(alpha = 0.85f),
                shadowElevation = 4.dp,
                modifier = Modifier.testTag("eyedropper_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (isQuickEyedropperActive) {
                            stringResource(R.string.canvas_eyedropper_quick_hint)
                        } else {
                            stringResource(R.string.canvas_eyedropper_hint)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                    if (isEyedropperActive) {
                        Text(
                            text = stringResource(R.string.common_cancel),
                            style = MaterialTheme.typography.labelLarge,
                            color = Color(0xFFFFB49E),
                            modifier = Modifier.clickable { isEyedropperActive = false }
                        )
                    }
                }
            }
        }

        // Smart Shape Recognition feedback badge
        AnimatedVisibility(
            visible = showSmartShapeBanner,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = topBarBannerTopDp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkCharcoal.copy(alpha = 0.84f),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = stringResource(R.string.canvas_smart_shape_banner, toolState.smartShapeBanner.orEmpty()),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // 1:1 Paper Vintage Circular Rewind Clock Dial (rotates 1:1 with your two fingers!)
        AnimatedVisibility(
            visible = isRewindActive || toolState.rewindIndicatorDelta != 0,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(160)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp)
        ) {
            val dialRewindingBack = when {
                isRewindActive -> isRewindingBack
                toolState.rewindIndicatorDelta < 0 -> true
                toolState.rewindIndicatorDelta > 0 -> false
                else -> isRewindingBack
            }
            PaperRewindClockDial(
                dialAngleDeg = rewindDialAngleDeg,
                isRewindingBack = dialRewindingBack,
                hasStepped = toolState.rewindIndicatorDelta != 0,
                boundaryState = if (isRewindActive) rewindBoundaryState else RewindBoundaryState.NONE
            )
        }

        // Lasso Selection Floating Action Pill (48dp accessible targets: Stamp, Cut, Copy, Delete, Done)
        AnimatedVisibility(
            visible = showLassoBanner,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = topBarBannerTopDp, start = 8.dp, end = 8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = InkCharcoal.copy(alpha = 0.90f),
                shadowElevation = 8.dp,
                modifier = Modifier.testTag("lasso_action_banner")
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    val strokeSelCount = toolState.selectedLassoStrokeIds.size
                    val photoSelCount = toolState.selectedLassoPhotoIds.size
                    val noteSelCount = toolState.selectedLassoNoteIds.size
                    val selectionLabel = when {
                        strokeSelCount > 0 && noteSelCount > 0 && photoSelCount > 0 ->
                            stringResource(
                                R.string.canvas_lasso_selected_mixed_all,
                                strokeSelCount,
                                noteSelCount,
                                photoSelCount
                            )
                        strokeSelCount > 0 && noteSelCount > 0 ->
                            stringResource(
                                R.string.canvas_lasso_selected_mixed_strokes_notes,
                                strokeSelCount,
                                noteSelCount
                            )
                        noteSelCount > 0 && photoSelCount > 0 ->
                            stringResource(
                                R.string.canvas_lasso_selected_mixed_notes_photos,
                                noteSelCount,
                                photoSelCount
                            )
                        strokeSelCount > 0 && photoSelCount > 0 ->
                            stringResource(
                                R.string.canvas_lasso_selected_mixed,
                                strokeSelCount,
                                photoSelCount
                            )
                        noteSelCount > 0 ->
                            stringResource(R.string.canvas_lasso_selected_notes, noteSelCount)
                        photoSelCount > 0 ->
                            stringResource(R.string.canvas_lasso_selected_photos, photoSelCount)
                        else ->
                            stringResource(R.string.canvas_lasso_selected_strokes, strokeSelCount)
                    }
                    Text(
                        text = selectionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp)
                    )
                    IconButton(
                        onClick = onDuplicateLasso,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("lasso_stamp_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ControlPointDuplicate,
                            contentDescription = stringResource(R.string.cd_canvas_lasso_stamp),
                            tint = Color(0xFFFFD6A5),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { onCutLassoToClipboard?.invoke() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("lasso_cut_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCut,
                            contentDescription = stringResource(R.string.cd_canvas_lasso_cut),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { onCopyLassoToClipboard?.invoke() ?: onDuplicateLasso() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("lasso_copy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.cd_canvas_lasso_copy),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    val deleteContentDescription = when {
                        strokeSelCount > 0 && photoSelCount > 0 -> stringResource(R.string.cd_canvas_lasso_delete_mixed)
                        photoSelCount > 0 -> stringResource(R.string.cd_canvas_lasso_delete_photos)
                        else -> stringResource(R.string.cd_canvas_lasso_delete_strokes)
                    }
                    IconButton(
                        onClick = onDeleteLasso,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("lasso_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = deleteContentDescription,
                            tint = Color(0xFFFFA599),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = { onLassoSelectionChanged(emptySet()) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("lasso_done_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = stringResource(R.string.cd_canvas_lasso_done),
                            tint = Color(0xFF9DE0AD),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }

        // Photo Edit Mode Floating Action Bar (always visible inside viewport even when photo fills page)
        val activeEditPhoto = content.photos.firstOrNull { it.id == selectedPhotoId }
            ?: content.photos.lastOrNull()
        AnimatedVisibility(
            visible = showPhotoEditBanner,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 12.dp, end = 12.dp)
                .onGloballyPositioned { coords ->
                    val bottomPx = coords.positionInParent().y + coords.size.height
                    if (bottomPx > 0f && abs(measuredPhotoEditBannerBottomPx - bottomPx) > 0.5f) {
                        measuredPhotoEditBannerBottomPx = bottomPx
                    }
                }
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = InkCharcoal.copy(alpha = 0.92f),
                shadowElevation = 8.dp,
                modifier = Modifier.testTag("photo_edit_banner")
            ) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (isPhotoCropMode) {
                                stringResource(R.string.canvas_photo_crop_hint)
                            } else {
                                stringResource(R.string.canvas_photo_edit_hint)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.92f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF34C759).copy(alpha = 0.24f))
                                .clickable {
                                    if (isPhotoCropMode) {
                                        exitPhotoCropMode()
                                    } else {
                                        exitPhotoEditMode()
                                        gestureHintController.onEditCompleted()
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag(if (isPhotoCropMode) "photo_edit_crop_done_button" else "photo_edit_done_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = if (isPhotoCropMode) {
                                    stringResource(R.string.cd_canvas_photo_crop_done)
                                } else {
                                    stringResource(R.string.cd_canvas_photo_edit_done)
                                },
                                tint = Color(0xFF9DE0AD),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isPhotoCropMode) {
                                    stringResource(R.string.canvas_photo_crop_done)
                                } else {
                                    stringResource(R.string.common_done)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = Color(0xFF9DE0AD)
                            )
                        }
                    }

                    if (activeEditPhoto != null) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isPhotoCropMode) {
                                PhotoEditResetCropActionChip(
                                    item = activeEditPhoto,
                                    previewStateProvider = { photoEditPreviewState },
                                    onClick = {
                                        clearPhotoEditPreview()
                                        selectedPhotoId = activeEditPhoto.id
                                        onUpdateCollagePhoto(
                                            CollagePhotoRenderer.resetRectCrop(
                                                item = activeEditPhoto,
                                                canvasWidth = containerWidthPx,
                                                canvasHeight = containerHeightPx
                                            )
                                        )
                                    }
                                )
                                PhotoEditActionChip(
                                    icon = Icons.Rounded.ContentCut,
                                    label = stringResource(R.string.canvas_photo_scissors_cut),
                                    highlighted = false,
                                    accent = Color.White,
                                    testTag = "photo_edit_scissors_banner_button",
                                    onClick = {
                                        switchFromPhotoEditToScissors()
                                    }
                                )
                            } else {
                                PhotoEditFillPageActionChip(
                                    item = activeEditPhoto,
                                    previewStateProvider = { photoEditPreviewState },
                                    containerWidthPx = containerWidthPx,
                                    containerHeightPx = containerHeightPx,
                                    onClick = {
                                        clearPhotoEditPreview()
                                        selectedPhotoId = activeEditPhoto.id
                                        onUpdateCollagePhoto(
                                            CollagePhotoRenderer.computeFillPageItem(
                                                item = activeEditPhoto,
                                                canvasWidth = containerWidthPx,
                                                canvasHeight = containerHeightPx
                                            )
                                        )
                                    }
                                )
                                PhotoEditActionChip(
                                    icon = Icons.Rounded.FitScreen,
                                    label = stringResource(R.string.canvas_photo_fit_page),
                                    highlighted = false,
                                    accent = Color.White,
                                    testTag = "photo_edit_fit_page_button",
                                    onClick = {
                                        clearPhotoEditPreview()
                                        selectedPhotoId = activeEditPhoto.id
                                        onUpdateCollagePhoto(
                                            CollagePhotoRenderer.computeFitPageItem(
                                                item = activeEditPhoto,
                                                canvasWidth = containerWidthPx,
                                                canvasHeight = containerHeightPx
                                            )
                                        )
                                    }
                                )
                                PhotoEditActionChip(
                                    icon = Icons.AutoMirrored.Rounded.RotateRight,
                                    label = stringResource(R.string.canvas_photo_rotate_90),
                                    highlighted = false,
                                    accent = Color.White,
                                    testTag = "photo_edit_rotate_button",
                                    onClick = {
                                        clearPhotoEditPreview()
                                        selectedPhotoId = activeEditPhoto.id
                                        val nextRot = ((activeEditPhoto.rotationDeg + 90f) % 360f + 360f) % 360f
                                        onUpdateCollagePhoto(activeEditPhoto.copy(rotationDeg = nextRot))
                                    }
                                )
                                PhotoEditActionChip(
                                    icon = Icons.Rounded.Crop,
                                    label = stringResource(R.string.canvas_photo_rect_crop),
                                    highlighted = CollagePhotoRenderer.hasRectCrop(activeEditPhoto),
                                    accent = TerracottaPrimary,
                                    testTag = "photo_edit_rect_crop_banner_button",
                                    onClick = {
                                        enterPhotoCropMode(activeEditPhoto.id)
                                    }
                                )
                                PhotoEditActionChip(
                                    icon = Icons.Rounded.ContentCut,
                                    label = stringResource(R.string.canvas_photo_scissors_cut),
                                    highlighted = false,
                                    accent = Color.White,
                                    testTag = "photo_edit_scissors_banner_button",
                                    onClick = {
                                        switchFromPhotoEditToScissors()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Contextual first-time gesture micro-hint capsule (non-blocking, auto-fades after 3.5s)
        val suppressGestureHint = isPageLoading ||
            toolState.isDrawingActive ||
            isRewindActive ||
            showEyedropperBanner ||
            showPhotoEditBanner ||
            showLassoBanner ||
            showSmartShapeBanner ||
            showPhotoSourceDialog ||
            showNewNoteDialog ||
            editingNote != null

        CanvasGestureHintOverlay(
            controller = gestureHintController,
            suppressed = suppressGestureHint,
            onHintCompleted = { completedHint ->
                if (gestureHintController.onHintDisplayCompleted(completedHint)) {
                    canvasCoroutineScope.launch {
                        activePrefsRepository.markGestureHintSeen(completedHint)
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 20.dp, end = 20.dp)
        )

        // 1:1 Flush-Bottom Matte Dark Charcoal Paper Physical Tool Tray + 3 Slide-Up Drawers
        PhysicalToolTray(
            toolState = toolState,
            favoriteColors = settings.favoriteColors,
            currentTemplate = template,
            grainEnabled = grainEnabled,
            pageBackgroundArgb = content.pageBackgroundArgb,
            pageIndexLabel = pageIndexLabel,
            palmRejectionEnabled = settings.palmRejectionEnabled,
            isEyedropperActive = isEyedropperActive,
            onToggleEyedropper = {
                exitPhotoEditMode()
                val nextEyedropper = !isEyedropperActive
                if (nextEyedropper && toolState.hasLassoSelection) {
                    onLassoSelectionChanged(emptySet())
                }
                isEyedropperActive = nextEyedropper
            },
            eyedropperSelectedColorEvent = pendingEyedropperMixerColorEvent,
            onEyedropperSelectedColorEventConsumed = { consumedToken ->
                if (pendingEyedropperMixerColorEvent?.first == consumedToken) {
                    pendingEyedropperMixerColorEvent = null
                }
            },
            onSelectTool = {
                isEyedropperActive = false
                exitPhotoEditMode()
                onSelectTool(it)
            },
            onToggleEraserSoftness = {
                if (isPhotoEditMode) {
                    exitPhotoEditMode()
                } else {
                    onToggleEraserSoftness()
                }
            },
            onSelectColor = onSelectColor,
            onSelectPaletteIndex = onSelectPaletteIndex,
            onOpenColorMixer = { onSetColorMixerVisible(true) },
            onCloseColorMixer = { onSetColorMixerVisible(false) },
            onSaveFavoriteColor = onSaveFavoriteColor,
            customPalettePages = settings.customPalettePages,
            onAddColorToCustomPalettePage = { customPageIdx, argb ->
                val handler = onAddColorToCustomPalettePage
                if (handler != null) {
                    handler(customPageIdx, argb)
                } else {
                    canvasCoroutineScope.launch {
                        activePrefsRepository.addColorToCustomPalettePage(customPageIdx, argb)
                    }
                }
            },
            onReplaceCustomPaletteColor = { customPageIdx, slotIdx, argb ->
                val handler = onReplaceCustomPaletteColor
                if (handler != null) {
                    handler(customPageIdx, slotIdx, argb)
                } else {
                    canvasCoroutineScope.launch {
                        activePrefsRepository.replaceCustomPaletteColor(customPageIdx, slotIdx, argb)
                    }
                }
            },
            onRemoveCustomPaletteColor = { customPageIdx, slotIdx ->
                val handler = onRemoveCustomPaletteColor
                if (handler != null) {
                    handler(customPageIdx, slotIdx)
                } else {
                    canvasCoroutineScope.launch {
                        activePrefsRepository.removeCustomPaletteColor(customPageIdx, slotIdx)
                    }
                }
            },
            onCreateCustomPalettePage = {
                val handler = onCreateCustomPalettePage
                if (handler != null) {
                    handler()
                } else {
                    canvasCoroutineScope.launch {
                        val newCustomIdx = activePrefsRepository.createCustomPalettePage()
                        onSelectPaletteIndex(PaletteCatalog.curatedGroups.size + newCustomIdx)
                    }
                }
            },
            onDeleteCustomPalettePage = { customPageIdx ->
                val handler = onDeleteCustomPalettePage
                if (handler != null) {
                    handler(customPageIdx)
                } else {
                    canvasCoroutineScope.launch {
                        val remaining = activePrefsRepository.deleteCustomPalettePage(customPageIdx)
                        val maxIndex = PaletteCatalog.curatedGroups.size + maxOf(1, remaining) - 1
                        onSelectPaletteIndex(toolState.activePaletteIndex.coerceIn(0, maxIndex))
                    }
                }
            },
            onMoveCustomPaletteSlotAcrossPages = onMoveCustomPaletteSlotAcrossPages,
            onSetTrayExpanded = { expanded ->
                if (!expanded) {
                    markGestureHintPerformed(GestureHintType.TRAY_SWIPE)
                }
                onSetTrayExpanded(expanded)
            },
            onPickPhoto = {
                showPhotoSourceDialog = true
            },
            hasPhotos = content.photos.isNotEmpty(),
            isPhotoEditMode = isPhotoEditMode,
            isDrawingActive = toolState.isDrawingActive || isCanvasDrawingActive,
            shouldAutoHideForChrome = showNewNoteDialog || editingNote != null || live3DPinchHandoffActive,
            shouldAutoHideForChromeProvider = {
                viewportState.isTransforming || viewportState.scale < 0.98f
            },
            onTogglePhotoEditMode = {
                if (isPhotoEditMode) {
                    exitPhotoEditMode()
                } else if (content.photos.isNotEmpty()) {
                    enterPhotoEditMode()
                }
            },
            onAddTextNote = {
                exitPhotoEditMode()
                showNewNoteDialog = true
            },
            onOpenExport = { showExportSheet = true },
            onTogglePalmRejection = { onTogglePalmRejection(!settings.palmRejectionEnabled) },
            onToggleSpreadMode = onToggleSpreadMode,
            onFlipPage = onFlipPage,
            onClearCanvas = onClearCanvas,
            onApplyTemplate = onApplyTemplate,
            onToggleGrain = onToggleGrain,
            onSetPageTint = onSetPageBackgroundTint,
            onTogglePaperGrain = onTogglePaperGrain,
            onSetPageBackgroundTint = onSetPageBackgroundTintWithScope,
            preferencesRepository = activePrefsRepository,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onGloballyPositioned { coords ->
                    if (!toolState.isDrawingActive && !isCanvasDrawingActive) {
                        val heightPx = coords.size.height.toFloat()
                        if (heightPx > 0f && abs(measuredToolTrayHeightPx - heightPx) > 0.5f) {
                            measuredToolTrayHeightPx = heightPx
                        }
                    }
                }
                .graphicsLayer {
                    val pinchOutProgress = ((1f - viewportState.scale) / 0.28f).coerceIn(0f, 1f)
                    alpha = (1f - pinchOutProgress * 1.15f).coerceIn(0f, 1f)
                    translationY = pinchOutProgress * 48f
                }
        )

        if (showNewNoteDialog || editingNote != null) {
            val current = editingNote
            val colorOptions = remember(
                toolState.activePaletteIndex,
                toolState.activeColorArgb,
                settings.favoriteColors,
                settings.customPalettePages
            ) {
                resolveNoteTextColorOptions(
                    activePaletteIndex = toolState.activePaletteIndex,
                    activeColorArgb = toolState.activeColorArgb,
                    favoriteColors = settings.favoriteColors,
                    customPalettePages = settings.customPalettePages
                )
            }
            val defaultInkColor = remember(toolState.activeColorArgb, basePaperInt) {
                resolveDefaultNoteTextColor(
                    activeColorArgb = toolState.activeColorArgb,
                    paperBaseColorInt = basePaperInt
                )
            }
            val defaultAnchor = remember(content.notes) {
                PaperNoteLayoutSpec.computeNextNotePlacement(content.notes)
            }
            InlineCanvasTextNoteEditor(
                initial = current,
                defaultColorArgb = defaultInkColor,
                colorOptions = colorOptions,
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                viewportState = viewportState,
                paperBaseColorInt = basePaperInt,
                defaultAnchorNormX = defaultAnchor.first,
                defaultAnchorNormY = defaultAnchor.second,
                noteTopSafeBottomPx = noteTopSafeBottomPx,
                onDismiss = {
                    showNewNoteDialog = false
                    editingNote = null
                },
                onSave = { text, fontStyle, color, fontSize, bgTint, blockStyle ->
                    val hasExplicitPrefixes = PaperNoteFormatter.hasExplicitLinePrefix(text)
                    val normalized = if (hasExplicitPrefixes) {
                        text
                    } else {
                        PaperNoteFormatter.convertTextForBlockStyle(text, blockStyle)
                    }
                    val summaryStyle = PaperNoteFormatter.resolveNoteSummaryBlockStyle(normalized, blockStyle)
                    if (current != null || (text.isNotBlank() && normalized.isNotBlank())) {
                        if (onSaveTextNoteWithAnchor != null) {
                            onSaveTextNoteWithAnchor(
                                current?.id,
                                normalized,
                                fontStyle,
                                color,
                                fontSize,
                                bgTint,
                                summaryStyle,
                                null,
                                null
                            )
                        } else if (onSaveTextNoteWithStyle != null) {
                            onSaveTextNoteWithStyle(
                                current?.id,
                                normalized,
                                fontStyle,
                                color,
                                fontSize,
                                bgTint,
                                summaryStyle
                            )
                        } else {
                            onSaveTextNote(current?.id, normalized, fontStyle, color, fontSize, bgTint)
                        }
                        gestureHintController.onEditCompleted()
                    }
                    showNewNoteDialog = false
                    editingNote = null
                },
                onSaveWithAnchor = { text, fontStyle, color, fontSize, bgTint, blockStyle, anchorX, anchorY ->
                    val hasExplicitPrefixes = PaperNoteFormatter.hasExplicitLinePrefix(text)
                    val normalized = if (hasExplicitPrefixes) {
                        text
                    } else {
                        PaperNoteFormatter.convertTextForBlockStyle(text, blockStyle)
                    }
                    val summaryStyle = PaperNoteFormatter.resolveNoteSummaryBlockStyle(normalized, blockStyle)
                    val (clampedX, clampedY) = PaperNoteLayoutSpec.clampNoteAnchor(anchorX, anchorY)
                    if (current != null || (text.isNotBlank() && normalized.isNotBlank())) {
                        if (onSaveTextNoteWithAnchor != null) {
                            onSaveTextNoteWithAnchor(
                                current?.id,
                                normalized,
                                fontStyle,
                                color,
                                fontSize,
                                bgTint,
                                summaryStyle,
                                clampedX,
                                clampedY
                            )
                        } else {
                            if (current == null) {
                                pendingNewNoteAnchor = content.notes.map { it.id }.toSet() to (clampedX to clampedY)
                            }
                            if (onSaveTextNoteWithStyle != null) {
                                onSaveTextNoteWithStyle(
                                    current?.id,
                                    normalized,
                                    fontStyle,
                                    color,
                                    fontSize,
                                    bgTint,
                                    summaryStyle
                                )
                            } else {
                                onSaveTextNote(current?.id, normalized, fontStyle, color, fontSize, bgTint)
                            }
                            if (current != null && (abs(current.x - clampedX) > 0.001f || abs(current.y - clampedY) > 0.001f)) {
                                onMoveTextNote(current.id, clampedX, clampedY)
                            }
                        }
                        gestureHintController.onEditCompleted()
                    }
                    showNewNoteDialog = false
                    editingNote = null
                },
                onDelete = current?.let {
                    {
                        onDeleteTextNote(it.id)
                        editingNote = null
                        showNewNoteDialog = false
                    }
                }
            )
        }
    }

    if (showPhotoSourceDialog) {
        PhotoSourcePickerDialog(
            onDismiss = { showPhotoSourceDialog = false },
            onPickFromGallery = {
                showPhotoSourceDialog = false
                launchGalleryPicker()
            },
            onTakePhoto = {
                showPhotoSourceDialog = false
                launchCameraCapture()
            }
        )
    }

    if (showExportSheet) {
        CanvasExportSheet(
            canvasAspectRatio = content.canvasAspectRatio,
            onDismiss = { showExportSheet = false },
            onExportImage = { asPng, transparentBg ->
                showExportSheet = false
                onExportImage(asPng, transparentBg)
            },
            onExportImageWithAction = { asPng, transparentBg, action ->
                showExportSheet = false
                if (onExportImageWithAction != null) {
                    onExportImageWithAction(asPng, transparentBg, action)
                } else {
                    onExportImage(asPng, transparentBg)
                }
            }
        )
    }
}

@Composable
private fun CanvasGestureHintOverlay(
    controller: ContextualGestureHintController,
    suppressed: Boolean,
    onHintCompleted: (GestureHintType) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeHint = controller.activeHint
    val visibleHint = if (suppressed) null else activeHint
    val latestOnHintCompleted by rememberUpdatedState(onHintCompleted)

    LaunchedEffect(visibleHint) {
        val hint = visibleHint ?: return@LaunchedEffect
        delay(GESTURE_HINT_AUTO_DISMISS_MS)
        latestOnHintCompleted(hint)
    }

    var displayedHint by remember { mutableStateOf<GestureHintType?>(null) }
    if (visibleHint != null) {
        displayedHint = visibleHint
    }

    AnimatedVisibility(
        visible = visibleHint != null,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(280)),
        modifier = modifier
    ) {
        val hintToRender = displayedHint ?: return@AnimatedVisibility
        val message = when (hintToRender) {
            GestureHintType.REWIND -> stringResource(R.string.hint_gesture_rewind)
            GestureHintType.PINCH_EXIT -> stringResource(R.string.hint_gesture_pinch_exit)
            GestureHintType.TRAY_SWIPE -> stringResource(R.string.hint_gesture_tray_swipe)
        }
        val pillShape = RoundedCornerShape(18.dp)
        Box(
            modifier = Modifier
                .shadow(elevation = 4.dp, shape = pillShape, clip = false)
                .background(color = InkCharcoal.copy(alpha = 0.84f), shape = pillShape)
                .border(
                    width = 0.75.dp,
                    color = Color.White.copy(alpha = 0.14f),
                    shape = pillShape
                )
                .padding(horizontal = 14.dp, vertical = 7.dp)
                .testTag("canvas_gesture_hint_pill")
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.96f),
                modifier = Modifier.testTag("canvas_gesture_hint_text")
            )
        }
    }
}

@Composable
internal fun SinglePageExportControls(
    canvasAspectRatio: Float? = null,
    onExportImage: (asPng: Boolean, transparentBackground: Boolean, action: ExportAction) -> Unit,
    pngButtonLabelRes: Int = R.string.canvas_export_png,
    jpgButtonLabelRes: Int = R.string.canvas_export_jpg,
    modifier: Modifier = Modifier
) {
    var transparentBg by remember { mutableStateOf(false) }
    val (exportWidth, exportHeight) = remember(canvasAspectRatio) {
        ExportEngine.computeSinglePageExportSize(canvasAspectRatio)
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.canvas_export_resolution, exportWidth, exportHeight),
            style = MaterialTheme.typography.bodyMedium,
            color = InkMuted,
            modifier = Modifier.testTag("canvas_export_resolution_text")
        )
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(10.dp))
                .toggleable(
                    value = transparentBg,
                    role = Role.Switch,
                    onValueChange = { transparentBg = it }
                )
                .padding(vertical = 4.dp)
                .testTag("canvas_export_transparent_bg_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(stringResource(R.string.canvas_export_transparent_bg_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.canvas_export_transparent_bg_subtitle), style = MaterialTheme.typography.labelMedium, color = InkMuted)
            }
            Switch(checked = transparentBg, onCheckedChange = null)
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = { onExportImage(true, transparentBg, ExportAction.SHARE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("canvas_export_png_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
            ) {
                Text(stringResource(pngButtonLabelRes))
            }
            OutlinedButton(
                onClick = { onExportImage(false, false, ExportAction.SHARE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("canvas_export_jpg_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(stringResource(jpgButtonLabelRes))
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilledTonalButton(
                onClick = { onExportImage(true, transparentBg, ExportAction.SAVE_TO_GALLERY) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("canvas_export_save_gallery_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = InkCharcoal.copy(alpha = 0.08f),
                    contentColor = InkCharcoal
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.canvas_export_save_to_gallery), maxLines = 1)
            }
            FilledTonalButton(
                onClick = { onExportImage(true, transparentBg, ExportAction.COPY_TO_CLIPBOARD) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("canvas_export_copy_image_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = InkCharcoal.copy(alpha = 0.08f),
                    contentColor = InkCharcoal
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.canvas_export_copy_image), maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CanvasExportSheet(
    onDismiss: () -> Unit,
    onExportImage: (asPng: Boolean, transparentBackground: Boolean) -> Unit,
    canvasAspectRatio: Float? = null,
    onExportImageWithAction: ((asPng: Boolean, transparentBackground: Boolean, action: ExportAction) -> Unit)? = null
) {
    fun dispatchExport(asPng: Boolean, transparentBackground: Boolean, action: ExportAction) {
        if (onExportImageWithAction != null) {
            onExportImageWithAction(asPng, transparentBackground, action)
        } else {
            onExportImage(asPng, transparentBackground)
        }
    }
    val exportSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = exportSheetState,
        containerColor = StudioCardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Text(stringResource(R.string.canvas_export_sheet_title), style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
            SinglePageExportControls(
                canvasAspectRatio = canvasAspectRatio,
                onExportImage = ::dispatchExport
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CanvasTopBar(
    pageIndexLabel: String,
    isDrawingActive: Boolean,
    isNoteEditing: Boolean = false,
    viewportState: CanvasViewportState,
    hasPhotos: Boolean,
    isPhotoEditMode: Boolean,
    isLoupeActive: Boolean,
    loupeMagnification: Float,
    lassoClipboardCount: Int = 0,
    canUndo: Boolean,
    canRedo: Boolean,
    chromeTint: Color,
    chromePillBg: Color,
    adaptiveBadgeBg: Color,
    adaptiveBadgeBorder: Color,
    onBackToPages: () -> Unit,
    onFlipPage: (Int) -> Unit,
    onResetZoom: () -> Unit,
    onEnterPhotoEditMode: () -> Unit,
    onPasteLassoFromClipboard: (() -> Unit)? = null,
    onCycleLoupeMagnification: () -> Unit,
    onCloseLoupe: () -> Unit,
    onToggleLoupe: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
    flipClockMs: () -> Long = { SystemClock.uptimeMillis() }
) {
    LocalHudRecompositionTracker.current?.invoke("CanvasTopBar")
    val isPinchedOut by remember(viewportState) {
        derivedStateOf { viewportState.scale < 0.98f }
    }
    val shouldHideChrome = isDrawingActive || isNoteEditing || viewportState.isTransforming || isPinchedOut
    val topBarAlphaState = animateFloatAsState(
        targetValue = if (shouldHideChrome) 0f else 1f,
        animationSpec = tween(durationMillis = if (shouldHideChrome) 140 else 220),
        label = "paperChromeDissolve"
    )
    val isZoomPillVisible by remember(viewportState) {
        derivedStateOf { viewportState.scale > CanvasZoomMath.ZOOM_PILL_VISIBLE_THRESHOLD }
    }
    val showEditPhotosBadge = hasPhotos && !isPhotoEditMode
    val showPasteLassoBadge = lassoClipboardCount > 0 && !isPhotoEditMode && onPasteLassoFromClipboard != null

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .graphicsLayer { alpha = topBarAlphaState.value },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconButton(
            onClick = onBackToPages,
            enabled = !shouldHideChrome,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("canvas_back_button")
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(chromePillBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.action_back_to_pages),
                    tint = chromeTint.copy(alpha = 0.80f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            val estimatedFullWidth = 136.dp +
                (if (isZoomPillVisible) 58.dp else 0.dp) +
                (if (showEditPhotosBadge) 96.dp else 0.dp) +
                (if (showPasteLassoBadge) 74.dp else 0.dp) +
                (if (isLoupeActive) 104.dp else 0.dp)
            val compactBadgeLabels = maxWidth < estimatedFullWidth
            val centerItemSpacing = if (compactBadgeLabels) 4.dp else 6.dp

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(centerItemSpacing, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                CanvasPageNavigationPill(
                    pageIndexLabel = pageIndexLabel,
                    enabled = !shouldHideChrome,
                    chromeTint = chromeTint,
                    adaptiveBadgeBg = adaptiveBadgeBg,
                    adaptiveBadgeBorder = adaptiveBadgeBorder,
                    onFlipPage = onFlipPage,
                    clockMs = flipClockMs
                )

                CanvasZoomResetPill(
                    viewportState = viewportState,
                    enabled = !shouldHideChrome,
                    chromeTint = chromeTint,
                    adaptiveBadgeBg = adaptiveBadgeBg,
                    adaptiveBadgeBorder = adaptiveBadgeBorder,
                    onReset = onResetZoom
                )

                AnimatedVisibility(
                    visible = showEditPhotosBadge,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150))
                ) {
                    val editPhotosLabel = stringResource(R.string.canvas_edit_photos)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics(mergeDescendants = true) {
                                contentDescription = editPhotosLabel
                            }
                            .clickable(
                                enabled = !shouldHideChrome,
                                role = Role.Button,
                                onClickLabel = editPhotosLabel
                            ) {
                                onEnterPhotoEditMode()
                            }
                            .testTag("canvas_edit_photos_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = adaptiveBadgeBg,
                            border = BorderStroke(1.dp, adaptiveBadgeBorder),
                            shadowElevation = 2.dp
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(
                                    horizontal = if (compactBadgeLabels) 9.dp else 10.dp,
                                    vertical = 6.dp
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhotoLibrary,
                                    contentDescription = null,
                                    tint = chromeTint.copy(alpha = 0.86f),
                                    modifier = Modifier.size(14.dp)
                                )
                                if (!compactBadgeLabels) {
                                    Text(
                                        text = editPhotosLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = chromeTint.copy(alpha = 0.90f),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showPasteLassoBadge,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150))
                ) {
                    val pasteStrokesDesc = stringResource(R.string.cd_canvas_paste_lasso_strokes, lassoClipboardCount)
                    val pasteStrokesActionLabel = stringResource(R.string.cd_canvas_paste_strokes_action)
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics(mergeDescendants = true) {
                                contentDescription = pasteStrokesDesc
                            }
                            .clickable(
                                enabled = !shouldHideChrome,
                                role = Role.Button,
                                onClickLabel = pasteStrokesActionLabel
                            ) {
                                onPasteLassoFromClipboard?.invoke()
                            }
                            .testTag("canvas_paste_lasso_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = adaptiveBadgeBg,
                            border = BorderStroke(1.dp, TerracottaPrimary.copy(alpha = 0.35f)),
                            shadowElevation = 2.dp
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(
                                    horizontal = if (compactBadgeLabels) 9.dp else 10.dp,
                                    vertical = 6.dp
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = null,
                                    tint = TerracottaPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                if (!compactBadgeLabels) {
                                    Text(
                                        text = stringResource(R.string.canvas_paste),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = chromeTint.copy(alpha = 0.92f),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = isLoupeActive,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150))
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = adaptiveBadgeBg,
                        border = BorderStroke(1.dp, TerracottaPrimary.copy(alpha = 0.35f)),
                        shadowElevation = 2.dp,
                        modifier = Modifier.testTag("canvas_loupe_controls")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 0.dp, bottom = 0.dp)
                        ) {
                            val magText = CanvasZoomMath.formatLoupeMagnification(loupeMagnification)
                            val magContentDesc = stringResource(R.string.cd_canvas_loupe_magnification, magText)
                            val magActionLabel = stringResource(R.string.cd_canvas_loupe_magnification_action)
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = magContentDesc
                                    }
                                    .clickable(
                                        enabled = !shouldHideChrome,
                                        role = Role.Button,
                                        onClickLabel = magActionLabel
                                    ) {
                                        onCycleLoupeMagnification()
                                    }
                                    .testTag("loupe_magnification_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = magText,
                                    fontFamily = JetBrainsMonoFont,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = TerracottaPrimary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                            val closeLoupeLabel = stringResource(R.string.cd_canvas_loupe_close)
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = closeLoupeLabel
                                    }
                                    .clickable(
                                        enabled = !shouldHideChrome,
                                        role = Role.Button,
                                        onClickLabel = closeLoupeLabel
                                    ) {
                                        onCloseLoupe()
                                    }
                                    .testTag("loupe_close_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = null,
                                        tint = chromeTint.copy(alpha = 0.78f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            IconButton(
                onClick = onToggleLoupe,
                enabled = !shouldHideChrome,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("canvas_loupe_toggle_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (isLoupeActive) TerracottaPrimary.copy(alpha = 0.18f) else chromePillBg
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ZoomIn,
                        contentDescription = if (isLoupeActive) {
                            stringResource(R.string.cd_canvas_loupe_close)
                        } else {
                            stringResource(R.string.cd_canvas_loupe_open)
                        },
                        tint = if (isLoupeActive) TerracottaPrimary else chromeTint.copy(alpha = 0.80f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            IconButton(
                onClick = onUndo,
                enabled = canUndo && !shouldHideChrome,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("canvas_undo_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (canUndo) chromePillBg else Color.Transparent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = stringResource(R.string.action_undo),
                        tint = chromeTint.copy(alpha = if (canUndo) 0.82f else 0.24f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            IconButton(
                onClick = onRedo,
                enabled = canRedo && !shouldHideChrome,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("canvas_redo_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (canRedo) chromePillBg else Color.Transparent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = stringResource(R.string.action_redo),
                        tint = chromeTint.copy(alpha = if (canRedo) 0.82f else 0.24f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

internal const val CANVAS_PAGE_FLIP_THROTTLE_MS = 280L
internal const val CANVAS_NEW_PAGE_THROTTLE_MS = 550L

internal data class CanvasPageNavState(
    val currentPage: Int,
    val totalPages: Int
) {
    val isFirstPage: Boolean get() = currentPage <= 1
    val isLastPage: Boolean get() = currentPage >= totalPages
    val displayLabel: String get() = "$currentPage / $totalPages"
}

internal fun parseCanvasPageNavState(pageIndexLabel: String): CanvasPageNavState {
    val parts = pageIndexLabel.split('/')
    val current = parts.getOrNull(0)?.trim()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val total = parts.getOrNull(1)?.trim()?.toIntOrNull()?.coerceAtLeast(current) ?: current
    return CanvasPageNavState(currentPage = current, totalPages = total)
}

@Composable
internal fun CanvasPageNavigationPill(
    pageIndexLabel: String,
    enabled: Boolean,
    chromeTint: Color,
    adaptiveBadgeBg: Color,
    adaptiveBadgeBorder: Color,
    onFlipPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
    clockMs: () -> Long = { SystemClock.uptimeMillis() }
) {
    val navState = remember(pageIndexLabel) { parseCanvasPageNavState(pageIndexLabel) }
    var lastDispatchedAtMs by remember { mutableLongStateOf(Long.MIN_VALUE / 4) }
    var lastDispatchWasCreate by remember { mutableStateOf(false) }

    fun dispatchFlip(delta: Int, isCreate: Boolean) {
        val nowMs = clockMs()
        val requiredIntervalMs = if (isCreate || lastDispatchWasCreate) {
            CANVAS_NEW_PAGE_THROTTLE_MS
        } else {
            CANVAS_PAGE_FLIP_THROTTLE_MS
        }
        if (nowMs - lastDispatchedAtMs < requiredIntervalMs) {
            return
        }
        lastDispatchedAtMs = nowMs
        lastDispatchWasCreate = isCreate
        onFlipPage(delta)
    }

    val prevEnabled = enabled && !navState.isFirstPage
    val nextEnabled = enabled
    val prevDesc = stringResource(R.string.cd_canvas_page_prev)
    val prevDisabledState = stringResource(R.string.cd_canvas_page_prev_disabled)
    val nextDesc = if (navState.isLastPage) {
        stringResource(R.string.cd_canvas_page_new_blank)
    } else {
        stringResource(R.string.cd_canvas_page_next)
    }
    val indicatorDesc = stringResource(
        R.string.cd_canvas_page_indicator,
        navState.currentPage,
        navState.totalPages
    )
    val pillShape = RoundedCornerShape(18.dp)

    Box(
        modifier = modifier
            .height(48.dp)
            .testTag("canvas_page_nav_pill"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(vertical = 6.dp)
                .shadow(elevation = 2.dp, shape = pillShape, clip = false)
                .background(color = adaptiveBadgeBg, shape = pillShape)
                .border(width = 1.dp, color = adaptiveBadgeBorder, shape = pillShape)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = prevDesc
                        if (navState.isFirstPage) {
                            stateDescription = prevDisabledState
                        }
                    }
                    .clickable(
                        enabled = prevEnabled,
                        role = Role.Button,
                        onClickLabel = prevDesc
                    ) {
                        dispatchFlip(delta = -1, isCreate = false)
                    }
                    .testTag("canvas_page_prev_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ChevronLeft,
                    contentDescription = null,
                    tint = chromeTint.copy(alpha = if (navState.isFirstPage) 0.28f else 0.84f),
                    modifier = Modifier.size(18.dp)
                )
            }

            Text(
                text = navState.displayLabel,
                fontFamily = JetBrainsMonoFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = chromeTint.copy(alpha = 0.90f),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .semantics(mergeDescendants = true) {
                        contentDescription = indicatorDesc
                    }
                    .testTag("canvas_page_index_label")
            )

            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = nextDesc
                    }
                    .clickable(
                        enabled = nextEnabled,
                        role = Role.Button,
                        onClickLabel = nextDesc
                    ) {
                        dispatchFlip(delta = +1, isCreate = navState.isLastPage)
                    }
                    .testTag("canvas_page_next_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (navState.isLastPage) Icons.Rounded.Add else Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = if (navState.isLastPage) TerracottaPrimary else chromeTint.copy(alpha = 0.84f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun CanvasZoomResetPill(
    viewportState: CanvasViewportState,
    enabled: Boolean,
    chromeTint: Color,
    adaptiveBadgeBg: Color,
    adaptiveBadgeBorder: Color,
    onReset: () -> Unit
) {
    val isVisible by remember(viewportState) {
        derivedStateOf { viewportState.scale > CanvasZoomMath.ZOOM_PILL_VISIBLE_THRESHOLD }
    }
    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(150))
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = adaptiveBadgeBg,
            border = BorderStroke(1.dp, adaptiveBadgeBorder),
            shadowElevation = 2.dp,
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .clickable(enabled = enabled) {
                    onReset()
                }
                .testTag("canvas_zoom_reset_pill")
        ) {
            Text(
                text = CanvasZoomMath.formatZoomPercentage(viewportState.scale),
                fontFamily = JetBrainsMonoFont,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                color = chromeTint.copy(alpha = 0.90f),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

/**
 * 1:1 Paper Iconic Translucent Circular Rewind Dial with 24 delicate radial clock ticks
 * and a live rotating indicator needle matching your two-finger rotation angle.
 */
@Composable
internal fun PaperRewindClockDial(
    dialAngleDeg: Float,
    isRewindingBack: Boolean,
    hasStepped: Boolean,
    boundaryState: RewindBoundaryState = RewindBoundaryState.NONE
) {
    val isAtBoundary = boundaryState != RewindBoundaryState.NONE
    val label = when {
        boundaryState == RewindBoundaryState.AT_EARLIEST -> stringResource(R.string.rewind_dial_earliest)
        boundaryState == RewindBoundaryState.AT_LATEST -> stringResource(R.string.rewind_dial_latest)
        !hasStepped -> stringResource(R.string.rewind_dial_title)
        isRewindingBack -> stringResource(R.string.rewind_dial_undo)
        else -> stringResource(R.string.rewind_dial_redo)
    }
    val dialBgColor = if (isAtBoundary) Color(0xE8F3EFE8) else Color(0xE8F8F6F1)
    val dialBorderColor = if (isAtBoundary) TerracottaPrimary.copy(alpha = 0.42f) else Color(0xFFDAD6CC)
    val handColor = if (isAtBoundary) TerracottaPrimary.copy(alpha = 0.58f) else TerracottaPrimary
    val outerRingColor = if (isAtBoundary) TerracottaPrimary.copy(alpha = 0.30f) else InkCharcoal.copy(alpha = 0.14f)
    val tickQuarterAlpha = if (isAtBoundary) 0.38f else 0.55f
    val tickMinorAlpha = if (isAtBoundary) 0.18f else 0.25f
    val labelColor = if (isAtBoundary) TerracottaPrimary.copy(alpha = 0.88f) else InkCharcoal.copy(alpha = 0.72f)

    Box(
        modifier = Modifier
            .size(124.dp)
            .shadow(14.dp, CircleShape, ambientColor = Color(0x33000000))
            .clip(CircleShape)
            .background(dialBgColor)
            .border(if (isAtBoundary) 1.5.dp else 1.dp, dialBorderColor, CircleShape)
            .testTag("paper_rewind_clock_dial"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(116.dp)) {
            val r = size.minDimension * 0.5f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            // Outer fine ring (softly accented when resting against history boundary stop)
            drawCircle(
                color = outerRingColor,
                radius = r - 4f,
                center = center,
                style = Stroke(width = if (isAtBoundary) 2.2f else 1.5f)
            )

            // 24 radial vintage clock ticks
            for (i in 0 until 24) {
                val a = (i / 24.0) * 2.0 * PI
                val isQuarter = i % 6 == 0
                val inner = r - if (isQuarter) 16f else 10f
                val outer = r - 5f
                drawLine(
                    color = InkCharcoal.copy(alpha = if (isQuarter) tickQuarterAlpha else tickMinorAlpha),
                    start = Offset(center.x + (cos(a) * inner).toFloat(), center.y + (sin(a) * inner).toFloat()),
                    end = Offset(center.x + (cos(a) * outer).toFloat(), center.y + (sin(a) * outer).toFloat()),
                    strokeWidth = if (isQuarter) 2.2f else 1.2f,
                    cap = StrokeCap.Round
                )
            }

            // Live rotating Rewind clock hand (reflects elastic damping offset at boundary)
            val rad = Math.toRadians((dialAngleDeg - 90f).toDouble())
            val handEnd = Offset(
                center.x + (cos(rad) * (r - 18f)).toFloat(),
                center.y + (sin(rad) * (r - 18f)).toFloat()
            )
            drawLine(
                color = handColor,
                start = center,
                end = handEnd,
                strokeWidth = 3.2f,
                cap = StrokeCap.Round
            )
            if (isAtBoundary) {
                // Tactile mechanical stop cap at the needle tip
                drawCircle(handColor.copy(alpha = 0.35f), radius = 5.5f, center = handEnd)
            }
            drawCircle(handColor, radius = 4.5f, center = center)
        }

        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = labelColor,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 22.dp)
                .testTag("paper_rewind_clock_dial_label")
        )
    }
}

@Composable
private fun PhotoEditActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean,
    accent: Color,
    testTag: String,
    contentDescriptionText: String = label,
    onClick: () -> Unit
) {
    val bgColor = if (highlighted) {
        accent
    } else if (accent == TerracottaPrimary) {
        TerracottaPrimary.copy(alpha = 0.28f)
    } else {
        Color.White.copy(alpha = 0.12f)
    }
    val contentColor = if (highlighted) Color.White else accent
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = contentDescriptionText
            }
            .clickable(
                role = Role.Button,
                onClickLabel = contentDescriptionText,
                onClick = onClick
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(bgColor)
                .padding(horizontal = 9.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor
            )
        }
    }
}

@Composable
private fun PhotoEditFillPageActionChip(
    item: CollagePhotoItem,
    previewStateProvider: () -> PhotoEditPreviewState,
    containerWidthPx: Float,
    containerHeightPx: Float,
    onClick: () -> Unit
) {
    val isActivePhotoFilled by remember(item, previewStateProvider, containerWidthPx, containerHeightPx) {
        derivedStateOf {
            val activeItem = previewStateProvider().resolve(item)
            CollagePhotoRenderer.isPhotoCoveringPage(
                item = activeItem,
                canvasWidth = containerWidthPx,
                canvasHeight = containerHeightPx
            )
        }
    }
    PhotoEditActionChip(
        icon = Icons.Rounded.Fullscreen,
        label = stringResource(R.string.canvas_photo_fill_page),
        highlighted = isActivePhotoFilled,
        accent = TerracottaPrimary,
        testTag = "photo_edit_fill_page_button",
        onClick = onClick
    )
}

@Composable
private fun PhotoEditResetCropActionChip(
    item: CollagePhotoItem,
    previewStateProvider: () -> PhotoEditPreviewState,
    onClick: () -> Unit
) {
    val isCropped by remember(item, previewStateProvider) {
        derivedStateOf {
            CollagePhotoRenderer.hasRectCrop(previewStateProvider().resolve(item))
        }
    }
    PhotoEditActionChip(
        icon = Icons.Rounded.RestartAlt,
        label = stringResource(R.string.canvas_photo_reset_crop),
        highlighted = isCropped,
        accent = TerracottaPrimary,
        testTag = "photo_edit_reset_crop_button",
        contentDescriptionText = stringResource(R.string.cd_canvas_photo_reset_crop),
        onClick = onClick
    )
}

private fun hasPhotoGeometryChanged(before: CollagePhotoItem, after: CollagePhotoItem): Boolean {
    return abs(before.centerX - after.centerX) > 1e-4f ||
        abs(before.centerY - after.centerY) > 1e-4f ||
        abs(before.widthNorm - after.widthNorm) > 1e-4f ||
        abs(before.rotationDeg - after.rotationDeg) > 1e-3f ||
        abs(before.cropLeft - after.cropLeft) > 1e-4f ||
        abs(before.cropTop - after.cropTop) > 1e-4f ||
        abs(before.cropRight - after.cropRight) > 1e-4f ||
        abs(before.cropBottom - after.cropBottom) > 1e-4f
}

@Composable
private fun PhotoEditSelectionOverlay(
    item: CollagePhotoItem,
    isSelected: Boolean,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportStateProvider: () -> CanvasViewportState,
    onSelect: () -> Unit,
    onPreviewChange: (CollagePhotoItem?) -> Unit,
    onUpdate: (CollagePhotoItem) -> Unit
) {
    LocalHudRecompositionTracker.current?.invoke("PhotoEditSelectionOverlay")
    LocalHudRecompositionTracker.current?.invoke("PhotoEditSelectionOverlay_${item.id}")
    var localCx by remember(item.id, item.centerX) { mutableFloatStateOf(item.centerX) }
    var localCy by remember(item.id, item.centerY) { mutableFloatStateOf(item.centerY) }
    var localWidth by remember(item.id, item.widthNorm) { mutableFloatStateOf(item.widthNorm) }
    var localRot by remember(item.id, item.rotationDeg) { mutableFloatStateOf(item.rotationDeg) }

    val latestItem by rememberUpdatedState(item)
    val latestIsSelected by rememberUpdatedState(isSelected)
    val latestContainerWidthPx by rememberUpdatedState(containerWidthPx)
    val latestContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val latestViewportStateProvider by rememberUpdatedState(viewportStateProvider)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnPreviewChange by rememberUpdatedState(onPreviewChange)
    val latestOnUpdate by rememberUpdatedState(onUpdate)

    val density = LocalDensity.current
    val previewItem = item.copy(
        centerX = localCx,
        centerY = localCy,
        widthNorm = localWidth,
        rotationDeg = localRot
    )
    val baseTransform = CollagePhotoRenderer.computeScreenTransform(
        item = previewItem,
        containerWidth = containerWidthPx,
        containerHeight = containerHeightPx,
        viewScale = 1f,
        viewOffsetX = 0f,
        viewOffsetY = 0f
    )

    val borderPxKey = (baseTransform.borderPx * 10f).roundToInt()
    val cornerRadiusPxKey = (baseTransform.cornerRadiusPx * 10f).roundToInt()
    val shape = remember(
        previewItem.id,
        previewItem.cropShape,
        previewItem.cropPolygon,
        previewItem.preservePolygonInactive,
        borderPxKey,
        cornerRadiusPxKey,
        density
    ) {
        buildPhotoEditSelectionShape(
            item = previewItem,
            borderPx = baseTransform.borderPx,
            cornerRadiusPx = baseTransform.cornerRadiusPx,
            density = density
        )
    }

    val collagePhotoLabel = stringResource(R.string.cd_collage_photo)
    Box(
        modifier = Modifier
            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
            .semantics {
                contentDescription = collagePhotoLabel
            }
            .graphicsLayer {
                val viewport = latestViewportStateProvider()
                val viewScale = viewport.scale
                translationX = baseTransform.leftPx * viewScale + viewport.offsetX +
                    baseTransform.widthPx * baseTransform.pivotFractionX * (viewScale - 1f)
                translationY = baseTransform.topPx * viewScale + viewport.offsetY +
                    baseTransform.heightPx * baseTransform.pivotFractionY * (viewScale - 1f)
                scaleX = viewScale
                scaleY = viewScale
                rotationZ = baseTransform.rotationDeg
                transformOrigin = TransformOrigin(baseTransform.pivotFractionX, baseTransform.pivotFractionY)
            }
            .size(
                width = with(density) { baseTransform.widthPx.toDp() },
                height = with(density) { baseTransform.heightPx.toDp() }
            )
            .clip(shape)
            .background(if (isSelected) TerracottaPrimary.copy(alpha = 0.06f) else Color.Transparent)
            .border(
                width = if (isSelected) 2.5.dp else 1.5.dp,
                color = if (isSelected) TerracottaPrimary else InkCharcoal.copy(alpha = 0.42f),
                shape = shape
            )
            .clickable { latestOnSelect() }
            .pointerInput(item.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val startItem = latestItem
                    var currentCx = startItem.centerX
                    var currentCy = startItem.centerY
                    var currentWidth = startItem.widthNorm
                    var currentRot = startItem.rotationDeg
                    var zoom = 1f
                    var rotation = 0f
                    var pan = Offset.Zero
                    var pastTouchSlop = false
                    var gestureCanceled = false
                    var committed = false
                    val touchSlop = viewConfiguration.touchSlop

                    try {
                        do {
                            val event = awaitPointerEvent()
                            val canceled = event.changes.any { it.isConsumed }
                            if (canceled) {
                                gestureCanceled = true
                                break
                            }

                            val zoomChange = event.calculateZoom()
                            val rotationChange = event.calculateRotation()
                            val panChange = event.calculatePan()
                            val activeViewScale = latestViewportStateProvider().scale.coerceAtLeast(0.1f)

                            if (!pastTouchSlop) {
                                zoom *= zoomChange
                                rotation += rotationChange
                                pan += panChange

                                val centroidSize = event.calculateCentroidSize(useCurrent = false) * activeViewScale
                                val zoomMotion = abs(1f - zoom) * centroidSize
                                val rotationMotion = abs(rotation * PI.toFloat() * centroidSize / 180f)
                                val panMotion = pan.getDistance() * activeViewScale

                                if (zoomMotion > touchSlop ||
                                    rotationMotion > touchSlop ||
                                    panMotion > touchSlop
                                ) {
                                    pastTouchSlop = true
                                    if (!latestIsSelected) {
                                        latestOnSelect()
                                    }
                                }
                            }

                            if (pastTouchSlop) {
                                if (rotationChange != 0f || zoomChange != 1f || panChange != Offset.Zero) {
                                    val rad = Math.toRadians(currentRot.toDouble())
                                    val cosR = cos(rad).toFloat()
                                    val sinR = sin(rad).toFloat()
                                    val screenDx = (panChange.x * cosR - panChange.y * sinR) * activeViewScale
                                    val screenDy = (panChange.x * sinR + panChange.y * cosR) * activeViewScale
                                    val denomW = (latestContainerWidthPx * activeViewScale).coerceAtLeast(1f)
                                    val denomH = (latestContainerHeightPx * activeViewScale).coerceAtLeast(1f)
                                    val effectiveAspect = CollagePhotoRenderer.effectiveAspectRatio(startItem)
                                    val maxWidthNorm = CollagePhotoRenderer.computeMaxWidthNorm(
                                        photoAspectRatio = effectiveAspect,
                                        canvasWidth = latestContainerWidthPx,
                                        canvasHeight = latestContainerHeightPx
                                    )
                                    val minAllowedWidthNorm = minOf(
                                        CollagePhotoRenderer.MIN_PHOTO_WIDTH_NORM,
                                        startItem.widthNorm
                                    ).coerceAtLeast(CollagePhotoRenderer.MIN_CROPPED_WIDTH_NORM)
                                    currentWidth = (currentWidth * zoomChange).coerceIn(
                                        minAllowedWidthNorm,
                                        maxWidthNorm
                                    )
                                    val centerBounds = CollagePhotoRenderer.computeCenterBounds(
                                        widthNorm = currentWidth,
                                        photoAspectRatio = effectiveAspect,
                                        canvasWidth = latestContainerWidthPx,
                                        canvasHeight = latestContainerHeightPx
                                    )
                                    currentCx = (currentCx + screenDx / denomW).coerceIn(centerBounds.left, centerBounds.right)
                                    currentCy = (currentCy + screenDy / denomH).coerceIn(centerBounds.top, centerBounds.bottom)
                                    currentRot += rotationChange

                                    localCx = currentCx
                                    localCy = currentCy
                                    localWidth = currentWidth
                                    localRot = currentRot

                                    latestOnPreviewChange(
                                        startItem.copy(
                                            centerX = currentCx,
                                            centerY = currentCy,
                                            widthNorm = currentWidth,
                                            rotationDeg = currentRot
                                        )
                                    )
                                }
                                event.changes.forEach {
                                    if (it.positionChanged()) {
                                        it.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        if (!gestureCanceled && pastTouchSlop) {
                            val finalItem = startItem.copy(
                                centerX = currentCx,
                                centerY = currentCy,
                                widthNorm = currentWidth,
                                rotationDeg = currentRot
                            )
                            if (hasPhotoGeometryChanged(startItem, finalItem)) {
                                latestOnPreviewChange(null)
                                committed = true
                                latestOnUpdate(finalItem)
                            }
                        }
                    } finally {
                        latestOnPreviewChange(null)
                        if (!committed) {
                            localCx = latestItem.centerX
                            localCy = latestItem.centerY
                            localWidth = latestItem.widthNorm
                            localRot = latestItem.rotationDeg
                        }
                    }
                }
            }
            .testTag("photo_edit_frame_${item.id}")
    )
}

internal data class PhotoCropScreenQuad(
    val topLeft: Offset,
    val topRight: Offset,
    val bottomRight: Offset,
    val bottomLeft: Offset
) {
    val leftMid: Offset get() = Offset((topLeft.x + bottomLeft.x) * 0.5f, (topLeft.y + bottomLeft.y) * 0.5f)
    val topMid: Offset get() = Offset((topLeft.x + topRight.x) * 0.5f, (topLeft.y + topRight.y) * 0.5f)
    val rightMid: Offset get() = Offset((topRight.x + bottomRight.x) * 0.5f, (topRight.y + bottomRight.y) * 0.5f)
    val bottomMid: Offset get() = Offset((bottomLeft.x + bottomRight.x) * 0.5f, (bottomLeft.y + bottomRight.y) * 0.5f)

    fun positionFor(handle: CollagePhotoRenderer.RectCropHandle): Offset = when (handle) {
        CollagePhotoRenderer.RectCropHandle.LEFT -> leftMid
        CollagePhotoRenderer.RectCropHandle.TOP -> topMid
        CollagePhotoRenderer.RectCropHandle.RIGHT -> rightMid
        CollagePhotoRenderer.RectCropHandle.BOTTOM -> bottomMid
        CollagePhotoRenderer.RectCropHandle.TOP_LEFT -> topLeft
        CollagePhotoRenderer.RectCropHandle.TOP_RIGHT -> topRight
        CollagePhotoRenderer.RectCropHandle.BOTTOM_LEFT -> bottomLeft
        CollagePhotoRenderer.RectCropHandle.BOTTOM_RIGHT -> bottomRight
    }
}

private fun isCornerRectCropHandle(handle: CollagePhotoRenderer.RectCropHandle): Boolean =
    handle == CollagePhotoRenderer.RectCropHandle.TOP_LEFT ||
        handle == CollagePhotoRenderer.RectCropHandle.TOP_RIGHT ||
        handle == CollagePhotoRenderer.RectCropHandle.BOTTOM_LEFT ||
        handle == CollagePhotoRenderer.RectCropHandle.BOTTOM_RIGHT

/**
 * Evaluates all 8 crop handles by true screen-space Euclidean distance and selects the nearest
 * handle within [hitRadiusPx]. Never short-circuits on the first corner so small or narrow crop
 * frames remain reliably adjustable from every corner and edge midpoint. When a corner and an
 * edge midpoint are nearly equidistant (within [cornerTieEpsilonPx]), prefers the corner.
 */
internal fun hitTestPhotoRectCropHandle(
    quad: PhotoCropScreenQuad,
    touchPos: Offset,
    hitRadiusPx: Float,
    cornerTieEpsilonPx: Float = 1.5f
): CollagePhotoRenderer.RectCropHandle? {
    if (!touchPos.x.isFinite() || !touchPos.y.isFinite() ||
        !hitRadiusPx.isFinite() || hitRadiusPx <= 0f
    ) {
        return null
    }
    var bestHandle: CollagePhotoRenderer.RectCropHandle? = null
    var bestDist = Float.POSITIVE_INFINITY
    var bestIsCorner = false
    for (candidate in CollagePhotoRenderer.RectCropHandle.entries) {
        val pos = quad.positionFor(candidate)
        val dist = hypot(touchPos.x - pos.x, touchPos.y - pos.y)
        if (!dist.isFinite() || dist > hitRadiusPx) continue
        val candidateIsCorner = isCornerRectCropHandle(candidate)
        val isBetter = when {
            bestHandle == null -> true
            dist < bestDist - cornerTieEpsilonPx -> true
            abs(dist - bestDist) <= cornerTieEpsilonPx -> {
                when {
                    candidateIsCorner && !bestIsCorner -> true
                    !candidateIsCorner && bestIsCorner -> false
                    else -> dist < bestDist
                }
            }
            else -> false
        }
        if (isBetter) {
            bestHandle = candidate
            bestDist = dist
            bestIsCorner = candidateIsCorner
        }
    }
    return bestHandle
}

private fun computePhotoCropScreenQuad(
    item: CollagePhotoItem,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewScale: Float,
    viewOffsetX: Float,
    viewOffsetY: Float
): PhotoCropScreenQuad {
    val geom = CollagePhotoRenderer.computePhotoGeometry(item, containerWidthPx, containerHeightPx)
    val rad = Math.toRadians(item.rotationDeg.toDouble())
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    fun toScreen(lx: Float, ly: Float): Offset {
        val cx = geom.cx + lx * cosR - ly * sinR
        val cy = geom.cy + lx * sinR + ly * cosR
        return Offset(cx * viewScale + viewOffsetX, cy * viewScale + viewOffsetY)
    }
    return PhotoCropScreenQuad(
        topLeft = toScreen(geom.innerRect.left, geom.innerRect.top),
        topRight = toScreen(geom.innerRect.right, geom.innerRect.top),
        bottomRight = toScreen(geom.innerRect.right, geom.innerRect.bottom),
        bottomLeft = toScreen(geom.innerRect.left, geom.innerRect.bottom)
    )
}

@Composable
private fun PhotoRectCropOverlay(
    item: CollagePhotoItem,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportStateProvider: () -> CanvasViewportState,
    previewStateProvider: () -> PhotoEditPreviewState,
    onPreviewChange: (CollagePhotoItem?) -> Unit,
    onUpdate: (CollagePhotoItem) -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val latestItem by rememberUpdatedState(item)
    val latestContainerWidthPx by rememberUpdatedState(containerWidthPx)
    val latestContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val latestViewportStateProvider by rememberUpdatedState(viewportStateProvider)
    val latestPreviewStateProvider by rememberUpdatedState(previewStateProvider)
    val latestOnPreviewChange by rememberUpdatedState(onPreviewChange)
    val latestOnUpdate by rememberUpdatedState(onUpdate)

    val handleHitRadiusPx = with(density) { 28.dp.toPx() }
    val handleSizeDp = 48.dp
    val halfHandlePx = with(density) { (handleSizeDp * 0.5f).toPx() }
    val cornerArmLenPx = with(density) { 18.dp.toPx() }
    val edgeBarHalfLenPx = with(density) { 14.dp.toPx() }
    val handleStrokePx = with(density) { 3.5.dp.toPx() }
    val shadowStrokePx = with(density) { 5.5.dp.toPx() }
    val borderStrokePx = with(density) { 1.8.dp.toPx() }
    val gridStrokePx = with(density) { 0.85.dp.toPx() }

    val activeItem = previewStateProvider().resolve(item)
    val viewport = viewportStateProvider()
    val quad = computePhotoCropScreenQuad(
        item = activeItem,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        viewScale = viewport.scale,
        viewOffsetX = viewport.offsetX,
        viewOffsetY = viewport.offsetY
    )

    val cropOverlayLabel = stringResource(R.string.cd_canvas_photo_crop_handle)
    val topLeftHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_top_left)
    val topHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_top)
    val topRightHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_top_right)
    val rightHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_right)
    val bottomRightHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_bottom_right)
    val bottomHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_bottom)
    val bottomLeftHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_bottom_left)
    val leftHandleLabel = stringResource(R.string.cd_canvas_photo_crop_handle_left)
    val shrinkInwardActionLabel = stringResource(R.string.a11y_canvas_photo_crop_shrink_inward)
    val expandOutwardActionLabel = stringResource(R.string.a11y_canvas_photo_crop_expand_outward)
    val boundaryReachedStateLabel = stringResource(R.string.a11y_canvas_photo_crop_boundary_reached)

    val sanitizedCrop = CollagePhotoRenderer.sanitizeCropRect(activeItem)
    val cropWidthPercent = (sanitizedCrop.width * 100f).roundToInt().coerceIn(1, 100)
    val cropHeightPercent = (sanitizedCrop.height * 100f).roundToInt().coerceIn(1, 100)
    val cropStatePercentLabel = stringResource(
        R.string.a11y_canvas_photo_crop_state_percent,
        cropWidthPercent,
        cropHeightPercent
    )

    var boundaryHitHandle by remember(
        item.id,
        item.cropLeft,
        item.cropTop,
        item.cropRight,
        item.cropBottom
    ) {
        mutableStateOf<CollagePhotoRenderer.RectCropHandle?>(null)
    }

    fun performAccessibilityCropStep(
        handle: CollagePhotoRenderer.RectCropHandle,
        inward: Boolean
    ): Boolean {
        val current = latestPreviewStateProvider().resolve(latestItem)
        val updated = CollagePhotoRenderer.applyRectCropAccessibilityStep(
            item = current,
            handle = handle,
            inward = inward,
            canvasWidth = latestContainerWidthPx,
            canvasHeight = latestContainerHeightPx
        )
        return if (hasPhotoGeometryChanged(current, updated)) {
            boundaryHitHandle = null
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            latestOnUpdate(updated)
            true
        } else {
            boundaryHitHandle = handle
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics {
                contentDescription = cropOverlayLabel
            }
            .pointerInput(item.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startItem = latestPreviewStateProvider().resolve(latestItem)
                    val vp = latestViewportStateProvider()
                    val startQuad = computePhotoCropScreenQuad(
                        item = startItem,
                        containerWidthPx = latestContainerWidthPx,
                        containerHeightPx = latestContainerHeightPx,
                        viewScale = vp.scale,
                        viewOffsetX = vp.offsetX,
                        viewOffsetY = vp.offsetY
                    )
                    val activeHandle = hitTestPhotoRectCropHandle(
                        quad = startQuad,
                        touchPos = down.position,
                        hitRadiusPx = handleHitRadiusPx
                    ) ?: return@awaitEachGesture
                    down.consume()

                    val downPos = down.position
                    var latestPreview = startItem
                    var gestureCanceled = false
                    var committed = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount > 1) {
                                gestureCanceled = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                break
                            }
                            val activeScale = latestViewportStateProvider().scale.coerceAtLeast(0.1f)
                            val screenDx = change.position.x - downPos.x
                            val screenDy = change.position.y - downPos.y
                            val updated = CollagePhotoRenderer.applyRectCropDrag(
                                startItem = startItem,
                                handle = activeHandle,
                                screenDeltaX = screenDx,
                                screenDeltaY = screenDy,
                                canvasWidth = latestContainerWidthPx,
                                canvasHeight = latestContainerHeightPx,
                                viewScale = activeScale
                            )
                            latestPreview = updated
                            latestOnPreviewChange(updated)
                            change.consume()
                        }

                        if (!gestureCanceled && hasPhotoGeometryChanged(startItem, latestPreview)) {
                            latestOnPreviewChange(null)
                            committed = true
                            latestOnUpdate(latestPreview)
                        }
                    } finally {
                        if (!committed) {
                            latestOnPreviewChange(null)
                        }
                    }
                }
            }
            .testTag("photo_rect_crop_overlay_${item.id}")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val borderPath = Path().apply {
                moveTo(quad.topLeft.x, quad.topLeft.y)
                lineTo(quad.topRight.x, quad.topRight.y)
                lineTo(quad.bottomRight.x, quad.bottomRight.y)
                lineTo(quad.bottomLeft.x, quad.bottomLeft.y)
                close()
            }
            drawPath(
                path = borderPath,
                color = Color.Black.copy(alpha = 0.35f),
                style = Stroke(width = borderStrokePx + 1.5f)
            )
            drawPath(
                path = borderPath,
                color = Color.White,
                style = Stroke(width = borderStrokePx)
            )

            // Subtle rule-of-thirds grid inside the rotated crop frame
            fun lerpOffset(a: Offset, b: Offset, t: Float): Offset =
                Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            for (t in listOf(1f / 3f, 2f / 3f)) {
                drawLine(
                    color = Color.White.copy(alpha = 0.38f),
                    start = lerpOffset(quad.topLeft, quad.topRight, t),
                    end = lerpOffset(quad.bottomLeft, quad.bottomRight, t),
                    strokeWidth = gridStrokePx
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.38f),
                    start = lerpOffset(quad.topLeft, quad.bottomLeft, t),
                    end = lerpOffset(quad.topRight, quad.bottomRight, t),
                    strokeWidth = gridStrokePx
                )
            }

            fun unitVec(from: Offset, to: Offset): Offset {
                val dx = to.x - from.x
                val dy = to.y - from.y
                val len = hypot(dx, dy).coerceAtLeast(1e-3f)
                return Offset(dx / len, dy / len)
            }
            val ux = unitVec(quad.topLeft, quad.topRight)
            val uy = unitVec(quad.topLeft, quad.bottomLeft)
            val segW = hypot(quad.topRight.x - quad.topLeft.x, quad.topRight.y - quad.topLeft.y)
            val segH = hypot(quad.bottomLeft.x - quad.topLeft.x, quad.bottomLeft.y - quad.topLeft.y)
            val armX = minOf(cornerArmLenPx, segW * 0.32f)
            val armY = minOf(cornerArmLenPx, segH * 0.32f)
            val edgeBarX = minOf(edgeBarHalfLenPx, segW * 0.22f)
            val edgeBarY = minOf(edgeBarHalfLenPx, segH * 0.22f)

            fun drawHandleSegment(start: Offset, end: Offset) {
                drawLine(
                    color = Color.Black.copy(alpha = 0.42f),
                    start = start,
                    end = end,
                    strokeWidth = shadowStrokePx,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = Color.White,
                    start = start,
                    end = end,
                    strokeWidth = handleStrokePx,
                    cap = StrokeCap.Round
                )
            }

            // 4 L-shaped corner handles
            drawHandleSegment(quad.topLeft, Offset(quad.topLeft.x + ux.x * armX, quad.topLeft.y + ux.y * armX))
            drawHandleSegment(quad.topLeft, Offset(quad.topLeft.x + uy.x * armY, quad.topLeft.y + uy.y * armY))

            drawHandleSegment(quad.topRight, Offset(quad.topRight.x - ux.x * armX, quad.topRight.y - ux.y * armX))
            drawHandleSegment(quad.topRight, Offset(quad.topRight.x + uy.x * armY, quad.topRight.y + uy.y * armY))

            drawHandleSegment(quad.bottomLeft, Offset(quad.bottomLeft.x + ux.x * armX, quad.bottomLeft.y + ux.y * armX))
            drawHandleSegment(quad.bottomLeft, Offset(quad.bottomLeft.x - uy.x * armY, quad.bottomLeft.y - uy.y * armY))

            drawHandleSegment(quad.bottomRight, Offset(quad.bottomRight.x - ux.x * armX, quad.bottomRight.y - ux.y * armX))
            drawHandleSegment(quad.bottomRight, Offset(quad.bottomRight.x - uy.x * armY, quad.bottomRight.y - uy.y * armY))

            // 4 edge midpoint pill handles
            drawHandleSegment(
                Offset(quad.topMid.x - ux.x * edgeBarX, quad.topMid.y - ux.y * edgeBarX),
                Offset(quad.topMid.x + ux.x * edgeBarX, quad.topMid.y + ux.y * edgeBarX)
            )
            drawHandleSegment(
                Offset(quad.bottomMid.x - ux.x * edgeBarX, quad.bottomMid.y - ux.y * edgeBarX),
                Offset(quad.bottomMid.x + ux.x * edgeBarX, quad.bottomMid.y + ux.y * edgeBarX)
            )
            drawHandleSegment(
                Offset(quad.leftMid.x - uy.x * edgeBarY, quad.leftMid.y - uy.y * edgeBarY),
                Offset(quad.leftMid.x + uy.x * edgeBarY, quad.leftMid.y + uy.y * edgeBarY)
            )
            drawHandleSegment(
                Offset(quad.rightMid.x - uy.x * edgeBarY, quad.rightMid.y - uy.y * edgeBarY),
                Offset(quad.rightMid.x + uy.x * edgeBarY, quad.rightMid.y + uy.y * edgeBarY)
            )
        }

        // Semantic 48dp handle anchors aligned to each screen handle position for accessibility & UI testing
        for (handle in CollagePhotoRenderer.RectCropHandle.entries) {
            val pos = quad.positionFor(handle)
            val handleDescription = when (handle) {
                CollagePhotoRenderer.RectCropHandle.TOP_LEFT -> topLeftHandleLabel
                CollagePhotoRenderer.RectCropHandle.TOP -> topHandleLabel
                CollagePhotoRenderer.RectCropHandle.TOP_RIGHT -> topRightHandleLabel
                CollagePhotoRenderer.RectCropHandle.RIGHT -> rightHandleLabel
                CollagePhotoRenderer.RectCropHandle.BOTTOM_RIGHT -> bottomRightHandleLabel
                CollagePhotoRenderer.RectCropHandle.BOTTOM -> bottomHandleLabel
                CollagePhotoRenderer.RectCropHandle.BOTTOM_LEFT -> bottomLeftHandleLabel
                CollagePhotoRenderer.RectCropHandle.LEFT -> leftHandleLabel
            }
            val handleStateDescription = if (boundaryHitHandle == handle) {
                boundaryReachedStateLabel
            } else {
                cropStatePercentLabel
            }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (pos.x - halfHandlePx).roundToInt(),
                            (pos.y - halfHandlePx).roundToInt()
                        )
                    }
                    .size(handleSizeDp)
                    .semantics {
                        contentDescription = handleDescription
                        stateDescription = handleStateDescription
                        customActions = listOf(
                            CustomAccessibilityAction(label = shrinkInwardActionLabel) {
                                performAccessibilityCropStep(handle = handle, inward = true)
                            },
                            CustomAccessibilityAction(label = expandOutwardActionLabel) {
                                performAccessibilityCropStep(handle = handle, inward = false)
                            }
                        )
                    }
                    .testTag("photo_crop_handle_${handle.name.lowercase()}")
            )
        }
    }
}

internal fun createCameraTempPhotoFile(context: Context): File =
    com.example.ui.components.createCameraTempPhotoFile(context)

internal fun createCameraCaptureUri(context: Context, tempFile: File): Uri =
    com.example.ui.components.createCameraCaptureUri(context, tempFile)

internal fun restorePendingCameraCapture(context: Context, filePath: String?): Pair<File, Uri>? =
    com.example.ui.components.restorePendingCameraCapture(context, filePath)

internal fun deleteCameraTempFileQuietly(file: File?) =
    com.example.ui.components.deleteCameraTempFileQuietly(file)

internal fun hasAvailableCameraApp(context: Context): Boolean =
    com.example.ui.components.hasAvailableCameraApp(context)

@Composable
private fun PhotoSourcePickerDialog(
    onDismiss: () -> Unit,
    onPickFromGallery: () -> Unit,
    onTakePhoto: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioCardSurface,
        titleContentColor = InkCharcoal,
        textContentColor = InkCharcoal,
        modifier = Modifier.testTag("photo_source_picker_dialog"),
        title = {
            Text(
                text = stringResource(R.string.canvas_insert_photo_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = InkCharcoal
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onPickFromGallery)
                        .testTag("photo_source_gallery_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = stringResource(R.string.common_select_from_album),
                            tint = InkCharcoal,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.common_select_from_album),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = InkCharcoal
                            )
                            Text(
                                text = stringResource(R.string.canvas_insert_photo_gallery_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = InkMuted
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onTakePhoto)
                        .testTag("photo_source_camera_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoCamera,
                            contentDescription = stringResource(R.string.canvas_insert_photo_camera_title),
                            tint = TerracottaPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.canvas_insert_photo_camera_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = InkCharcoal
                            )
                            Text(
                                text = stringResource(R.string.canvas_insert_photo_camera_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = InkMuted
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("photo_source_cancel_button")
            ) {
                Text(stringResource(R.string.common_cancel), color = InkMuted)
            }
        }
    )
}

internal fun computePhotoEditFloatingCapsulePosition(
    photoCenterXPx: Float,
    photoTopPx: Float,
    photoBottomPx: Float,
    capsuleWidthPx: Float,
    capsuleHeightPx: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    leftSafePx: Float,
    rightSafePx: Float,
    topSafePx: Float,
    bottomSafePx: Float,
    gapPx: Float
): IntOffset {
    val maxX = (containerWidthPx - rightSafePx - capsuleWidthPx).coerceAtLeast(leftSafePx)
    val minX = leftSafePx.coerceAtMost(maxX)
    val clampedX = (photoCenterXPx - capsuleWidthPx * 0.5f).coerceIn(minX, maxX)

    val availableBottomLimit = (containerHeightPx - bottomSafePx - capsuleHeightPx)
    val safeMinY = topSafePx.coerceIn(0f, (containerHeightPx - capsuleHeightPx).coerceAtLeast(0f))
    val safeMaxY = availableBottomLimit.coerceAtLeast(safeMinY)

    val aboveY = photoTopPx - capsuleHeightPx - gapPx
    val belowY = photoBottomPx + gapPx
    val preferredY = when {
        aboveY >= safeMinY -> aboveY
        belowY <= safeMaxY -> belowY
        else -> if (abs(aboveY - safeMinY) <= abs(belowY - safeMaxY)) safeMinY else safeMaxY
    }
    val clampedY = preferredY.coerceIn(safeMinY, safeMaxY)
    return IntOffset(clampedX.roundToInt(), clampedY.roundToInt())
}

/**
 * Decoupled, non-clipped, zero-rotation floating action capsule anchored to the selected photo's
 * rotated screen-space AABB. Flips below the photo when top safe space is insufficient and clamps
 * strictly within the dynamic viewport safe bounds (system bars, cutouts, top bar/banner, and tool tray).
 */
@Composable
private fun PhotoEditFloatingCapsule(
    item: CollagePhotoItem,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportStateProvider: () -> CanvasViewportState,
    previewStateProvider: () -> PhotoEditPreviewState,
    topOccupiedPx: Float = 0f,
    bottomOccupiedPx: Float = 0f,
    showLayerOrderControls: Boolean,
    canBringToFront: Boolean,
    canSendToBack: Boolean,
    onBringToFront: () -> Unit,
    onSendToBack: () -> Unit,
    onEnterRectCrop: () -> Unit,
    onCycleCropShape: () -> Unit,
    onSwitchToScissors: () -> Unit,
    onToggleBorderStyle: () -> Unit,
    onDelete: () -> Unit
) {
    LocalHudRecompositionTracker.current?.invoke("PhotoEditFloatingCapsule")
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fallbackCapsuleW = with(density) { (if (showLayerOrderControls) 336.dp else 240.dp).toPx() }
    val fallbackCapsuleH = with(density) { 48.dp.toPx() }
    var capsuleSize by remember { mutableStateOf(IntSize.Zero) }

    val horizontalMarginPx = with(density) { 12.dp.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }
    val topBreathingPx = with(density) { 8.dp.toPx() }
    val bottomBreathingPx = with(density) { 10.dp.toPx() }

    val systemLeftInsetPx = maxOf(
        WindowInsets.displayCutout.getLeft(density, layoutDirection),
        WindowInsets.navigationBars.getLeft(density, layoutDirection),
        WindowInsets.statusBars.getLeft(density, layoutDirection)
    ).toFloat()
    val systemRightInsetPx = maxOf(
        WindowInsets.displayCutout.getRight(density, layoutDirection),
        WindowInsets.navigationBars.getRight(density, layoutDirection),
        WindowInsets.statusBars.getRight(density, layoutDirection)
    ).toFloat()
    val systemTopInsetPx = maxOf(
        WindowInsets.statusBars.getTop(density),
        WindowInsets.displayCutout.getTop(density)
    ).toFloat()
    val systemBottomInsetPx = maxOf(
        WindowInsets.navigationBars.getBottom(density),
        WindowInsets.displayCutout.getBottom(density)
    ).toFloat()

    val leftSafePx = systemLeftInsetPx + horizontalMarginPx
    val rightSafePx = systemRightInsetPx + horizontalMarginPx
    val topSafePx = maxOf(systemTopInsetPx, topOccupiedPx) + topBreathingPx
    val bottomSafePx = maxOf(systemBottomInsetPx, bottomOccupiedPx) + bottomBreathingPx

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = InkCharcoal.copy(alpha = 0.88f),
        shadowElevation = 6.dp,
        modifier = Modifier
            .offset {
                val viewport = viewportStateProvider()
                val activeItem = previewStateProvider().resolve(item)
                val capsuleW = if (capsuleSize.width > 0) capsuleSize.width.toFloat() else fallbackCapsuleW
                val capsuleH = if (capsuleSize.height > 0) capsuleSize.height.toFloat() else fallbackCapsuleH
                val bounds = CollagePhotoRenderer.computeScreenBounds(
                    item = activeItem,
                    containerWidth = containerWidthPx,
                    containerHeight = containerHeightPx,
                    viewScale = viewport.scale,
                    viewOffsetX = viewport.offsetX,
                    viewOffsetY = viewport.offsetY
                )
                computePhotoEditFloatingCapsulePosition(
                    photoCenterXPx = bounds.centerX,
                    photoTopPx = bounds.topPx,
                    photoBottomPx = bounds.bottomPx,
                    capsuleWidthPx = capsuleW,
                    capsuleHeightPx = capsuleH,
                    containerWidthPx = containerWidthPx,
                    containerHeightPx = containerHeightPx,
                    leftSafePx = leftSafePx,
                    rightSafePx = rightSafePx,
                    topSafePx = topSafePx,
                    bottomSafePx = bottomSafePx,
                    gapPx = gapPx
                )
            }
            .onSizeChanged { capsuleSize = it }
            .testTag("photo_edit_capsule_${item.id}")
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showLayerOrderControls) {
                IconButton(
                    onClick = onBringToFront,
                    enabled = canBringToFront,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("photo_edit_bring_front_${item.id}")
                ) {
                    Icon(
                        Icons.Rounded.FlipToFront,
                        contentDescription = stringResource(R.string.cd_canvas_photo_bring_front),
                        tint = if (canBringToFront) Color.White else Color.White.copy(alpha = 0.34f),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onSendToBack,
                    enabled = canSendToBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("photo_edit_send_back_${item.id}")
                ) {
                    Icon(
                        Icons.Rounded.FlipToBack,
                        contentDescription = stringResource(R.string.cd_canvas_photo_send_back),
                        tint = if (canSendToBack) Color.White else Color.White.copy(alpha = 0.34f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = onEnterRectCrop,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("photo_edit_rect_crop_${item.id}")
            ) {
                Icon(
                    Icons.Rounded.Crop,
                    contentDescription = stringResource(R.string.cd_canvas_photo_rect_crop),
                    tint = if (CollagePhotoRenderer.hasRectCrop(item)) TerracottaPrimary else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onCycleCropShape,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("photo_edit_crop_${item.id}")
            ) {
                Icon(
                    Icons.Rounded.RoundedCorner,
                    contentDescription = stringResource(R.string.cd_canvas_photo_cycle_crop),
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onSwitchToScissors,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("photo_edit_scissors_${item.id}")
            ) {
                Icon(
                    Icons.Rounded.ContentCut,
                    contentDescription = stringResource(R.string.cd_canvas_photo_scissors_cut),
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            PhotoEditBorderToggleButton(
                item = item,
                previewStateProvider = previewStateProvider,
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                onToggleBorderStyle = onToggleBorderStyle
            )
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("photo_edit_delete_${item.id}")
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.cd_canvas_photo_delete),
                    tint = Color(0xFFFFA599),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun PhotoEditBorderToggleButton(
    item: CollagePhotoItem,
    previewStateProvider: () -> PhotoEditPreviewState,
    containerWidthPx: Float,
    containerHeightPx: Float,
    onToggleBorderStyle: () -> Unit
) {
    val isCoveringPage by remember(item, previewStateProvider, containerWidthPx, containerHeightPx) {
        derivedStateOf {
            CollagePhotoRenderer.isPhotoCoveringPage(
                item = previewStateProvider().resolve(item),
                canvasWidth = containerWidthPx,
                canvasHeight = containerHeightPx
            )
        }
    }
    val hasEffectivePolaroidBorder by remember(item, previewStateProvider, containerWidthPx, containerHeightPx) {
        derivedStateOf {
            CollagePhotoRenderer.hasPolaroidBorder(
                item = previewStateProvider().resolve(item),
                canvasWidth = containerWidthPx,
                canvasHeight = containerHeightPx
            )
        }
    }
    IconButton(
        onClick = onToggleBorderStyle,
        enabled = !isCoveringPage,
        modifier = Modifier.testTag("photo_edit_border_${item.id}")
    ) {
        Icon(
            Icons.Rounded.FilterFrames,
            contentDescription = if (hasEffectivePolaroidBorder) {
                stringResource(R.string.cd_canvas_photo_border_off)
            } else {
                stringResource(R.string.cd_canvas_photo_border_on)
            },
            tint = when {
                isCoveringPage -> Color.White.copy(alpha = 0.34f)
                hasEffectivePolaroidBorder -> TerracottaPrimary
                else -> Color.White
            },
            modifier = Modifier.size(18.dp)
        )
    }
}

internal const val HIGH_CONTRAST_CHARCOAL_INK = 0xFF1E1E22L
private const val HIGH_CONTRAST_DARK_INK = 0xFF1F1C19L
internal const val HIGH_CONTRAST_LIGHT_INK = 0xFFFFFFFFL
internal const val HIGH_CONTRAST_IVORY_INK = 0xFFFAF6F0L

internal fun formatNoteTextColorDescription(argb: Long): String {
    val context = InkPaperApplication.requireAppContext()
    val hex = String.format("#%06X", (argb and 0xFFFFFFL).toInt())
    val labelRes = when (argb) {
        HIGH_CONTRAST_LIGHT_INK -> R.string.canvas_note_color_pure_white
        HIGH_CONTRAST_IVORY_INK -> R.string.canvas_note_color_ivory
        HIGH_CONTRAST_CHARCOAL_INK -> R.string.canvas_note_color_charcoal
        HIGH_CONTRAST_DARK_INK -> R.string.canvas_note_color_obsidian
        else -> R.string.canvas_note_color_default
    }
    return context.getString(R.string.cd_canvas_note_color_with_hex, context.getString(labelRes), hex)
}

internal fun resolveNoteTextColorOptions(
    activePaletteIndex: Int,
    activeColorArgb: Long,
    favoriteColors: List<Long>,
    customPalettePages: List<List<Long>> = emptyList()
): List<Long> {
    val result = LinkedHashSet<Long>()
    // High-contrast dark & light base inks so text stays legible on both light and dark rainbow pages
    result.add(HIGH_CONTRAST_CHARCOAL_INK)
    result.add(HIGH_CONTRAST_LIGHT_INK)
    result.add(HIGH_CONTRAST_IVORY_INK)
    result.add(HIGH_CONTRAST_DARK_INK)
    result.add(activeColorArgb)

    val curatedCount = PaletteCatalog.curatedGroups.size
    if (activePaletteIndex in 0 until curatedCount) {
        result.addAll(PaletteCatalog.curatedGroups[activePaletteIndex].colors)
    } else {
        val customIdx = activePaletteIndex - curatedCount
        customPalettePages.getOrNull(customIdx)?.let { result.addAll(it) }
    }

    result.addAll(favoriteColors)
    customPalettePages.forEach { page -> result.addAll(page) }
    return result.toList()
}

internal fun resolveHighContrastNoteInkColor(paperBaseColorInt: Int): Long {
    return if (PaperRenderer.isDarkColor(paperBaseColorInt)) {
        HIGH_CONTRAST_LIGHT_INK
    } else {
        HIGH_CONTRAST_CHARCOAL_INK
    }
}

internal fun resolveDefaultNoteTextColor(
    activeColorArgb: Long,
    paperBaseColorInt: Int
): Long = PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(
    inkColorArgb = activeColorArgb,
    surfaceBgArgb = paperBaseColorInt
)

internal fun shouldTriggerInlineRowStyleSwipe(
    totalDx: Float,
    totalDy: Float,
    elapsedMs: Long,
    swipeThresholdPx: Float,
    wasConsumedByChild: Boolean,
    hasActiveSelection: Boolean,
    hasActiveComposition: Boolean,
    isRowDragActive: Boolean
): Boolean {
    if (wasConsumedByChild || hasActiveSelection || hasActiveComposition || isRowDragActive) {
        return false
    }
    return abs(totalDx) >= swipeThresholdPx &&
        abs(totalDx) > abs(totalDy) * 1.5f &&
        elapsedMs <= 500L
}

private fun resolveNoteFontFamily(fontStyle: NoteFontStyle) = when (fontStyle) {
    NoteFontStyle.HANDWRITING -> CaveatFont
    NoteFontStyle.SERIF -> PlayfairDisplayFont
    NoteFontStyle.SANS -> PlusJakartaSansFont
    NoteFontStyle.MONO -> JetBrainsMonoFont
}

private enum class InlineNoteTraySection {
    NONE,
    FONT,
    SIZE,
    COLOR,
    BACKGROUND
}

internal fun computeDampedRowSwipePreviewDx(
    rawDxPx: Float,
    maxPreviewPx: Float
): Float {
    if (!rawDxPx.isFinite() || rawDxPx == 0f) return 0f
    val limit = maxPreviewPx.coerceAtLeast(1f)
    val sign = if (rawDxPx >= 0f) 1f else -1f
    val mag = abs(rawDxPx)
    return sign * (limit * (1f - exp(-mag / (limit * 1.35f))))
}

internal fun computeCanvasTapNormalizedAnchor(
    tapXPx: Float,
    tapYPx: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewScale: Float,
    viewOffsetX: Float,
    viewOffsetY: Float
): Pair<Float, Float> {
    val safeScale = viewScale.coerceAtLeast(0.1f)
    val safeWidth = containerWidthPx.coerceAtLeast(1f)
    val safeHeight = containerHeightPx.coerceAtLeast(1f)
    val rawNormX = (tapXPx - viewOffsetX) / (safeWidth * safeScale)
    val rawNormY = (tapYPx - viewOffsetY) / (safeHeight * safeScale)
    return PaperNoteLayoutSpec.clampNoteAnchor(rawNormX, rawNormY)
}

private enum class FloatingNoteGestureMode {
    UNDECIDED,
    ROW_HORIZONTAL_SWIPE,
    CARD_FREE_DRAG,
    CANCELLED_SWIPE
}

internal fun computeDraggedNoteNormalizedPosition(
    startNx: Float,
    startNy: Float,
    dragDxPx: Float,
    dragDyPx: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewScale: Float
): Pair<Float, Float> {
    val safeScale = viewScale.coerceAtLeast(0.1f)
    val safeWidth = containerWidthPx.coerceAtLeast(1f)
    val safeHeight = containerHeightPx.coerceAtLeast(1f)
    val nextNx = (startNx + dragDxPx / (safeWidth * safeScale)).coerceIn(0.02f, 0.85f)
    val nextNy = (startNy + dragDyPx / (safeHeight * safeScale)).coerceIn(0.02f, 0.90f)
    return nextNx to nextNy
}

internal fun computeFloatingNoteClampedScale(viewScale: Float): Float {
    return viewScale.coerceIn(CanvasZoomMath.MIN_PINCH_EXIT_SCALE, CanvasZoomMath.MAX_ZOOM_SCALE)
}

private class NoteTopSafeOffsetCache {
    val offsets: MutableMap<String, Float> = HashMap()
    var lastSortedNotes: List<CanvasTextNote>? = null
    var lastContainerHeightPx: Float = Float.NaN
    var lastViewScale: Float = Float.NaN
    var lastViewOffsetY: Float = Float.NaN
    var lastTopSafeBottomPx: Float = Float.NaN
    var lastBottomSafeLimitPx: Float = Float.NaN

    fun resolveOffsetPx(
        noteId: String,
        sortedNotes: List<CanvasTextNote>,
        containerHeightPx: Float,
        viewScale: Float,
        viewOffsetY: Float,
        topBarSafeBottomPx: Float,
        bottomSafeLimitPx: Float
    ): Float {
        if (lastSortedNotes !== sortedNotes ||
            lastContainerHeightPx != containerHeightPx ||
            lastViewScale != viewScale ||
            lastViewOffsetY != viewOffsetY ||
            lastTopSafeBottomPx != topBarSafeBottomPx ||
            lastBottomSafeLimitPx != bottomSafeLimitPx
        ) {
            computeCanvasNoteTopSafeOffsetsPxInto(
                sortedNotes = sortedNotes,
                containerHeightPx = containerHeightPx,
                viewScale = viewScale,
                viewOffsetY = viewOffsetY,
                topBarSafeBottomPx = topBarSafeBottomPx,
                bottomSafeLimitPx = bottomSafeLimitPx,
                outOffsets = offsets
            )
            lastSortedNotes = sortedNotes
            lastContainerHeightPx = containerHeightPx
            lastViewScale = viewScale
            lastViewOffsetY = viewOffsetY
            lastTopSafeBottomPx = topBarSafeBottomPx
            lastBottomSafeLimitPx = bottomSafeLimitPx
        }
        return offsets[noteId] ?: 0f
    }
}

@Composable
internal fun TopLevelSpotlightOverlay(
    drawingSurfaceViewProvider: () -> DrawingSurfaceView?,
    renderTickProvider: () -> Int,
    viewportState: CanvasViewportState,
    loupeOverlayState: CanvasLoupeOverlayState,
    live3DPinchHandoffActive: Boolean,
    isLoupeActive: Boolean,
    editingNoteId: String?
) {
    val overlayDensity = LocalDensity.current
    val clipPathBuffer = remember { FloatingNotesLayerClipPathBuffer() }
    val loupeCutoutActive = isLoupeActive && editingNoteId == null
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer {
                alpha = if (live3DPinchHandoffActive) {
                    ((viewportState.scale - 0.96f) / 0.04f).coerceIn(0f, 1f)
                } else {
                    1f
                }
            }
            .testTag("top_level_spotlight_overlay")
    ) {
        // Subscribe strictly in the Draw phase so live spotlight/lasso/eraser/HUD/hover invalidations
        // redraw this overlay without triggering any Compose recomposition.
        renderTickProvider()
        val surfaceView = drawingSurfaceViewProvider() ?: return@Canvas
        if (!surfaceView.hasActiveSpotlightOverlay()) return@Canvas

        val drawOverlay: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
            drawIntoCanvas { composeCanvas ->
                val nativeCanvas = composeCanvas.nativeCanvas
                nativeCanvas.save()
                nativeCanvas.translate(viewportState.offsetX, viewportState.offsetY)
                nativeCanvas.scale(viewportState.scale, viewportState.scale)
                // Renders spotlight dimming -> assistant HUDs -> stylus hover cursor in page Z-order.
                surfaceView.drawSpotlightOverlayToExternalCanvas(nativeCanvas, size.width, size.height)
                nativeCanvas.restore()
            }
        }

        val hasClipPath = fillFloatingNotesLayerClipPath(
            size = size,
            viewScale = viewportState.scale,
            viewOffsetX = viewportState.offsetX,
            viewOffsetY = viewportState.offsetY,
            density = overlayDensity.density,
            loupeCutoutActive = loupeCutoutActive,
            loupeCenterXNorm = loupeOverlayState.centerXNorm,
            loupeCenterYNorm = loupeOverlayState.centerYNorm,
            loupeRadiusPx = loupeOverlayState.radiusPx,
            buffer = clipPathBuffer
        )
        if (hasClipPath) {
            clipPath(clipPathBuffer.resultPath) {
                drawOverlay()
            }
        } else {
            drawOverlay()
        }
    }
}

@Composable
internal fun FloatingTextNotesLayer(
    notes: List<CanvasTextNote>,
    editingNoteId: String?,
    hiddenNoteIds: Set<String> = emptySet(),
    containerWidthPx: Float,
    containerHeightPx: Float,
    noteTopSafeBottomPx: Float,
    noteBottomSafeLimitPx: Float,
    viewportState: CanvasViewportState,
    loupeOverlayState: CanvasLoupeOverlayState,
    basePaperInt: Int,
    live3DPinchHandoffActive: Boolean,
    isEyedropperActive: Boolean,
    isQuickEyedropperActive: Boolean,
    isLoupeActive: Boolean,
    activeTool: BrushTool,
    hasLassoSelection: Boolean,
    isPhotoEditMode: Boolean,
    isRewindActive: Boolean,
    isDrawingActive: Boolean,
    onEditNote: (CanvasTextNote) -> Unit,
    onMoveNote: (String, Float, Float) -> Unit,
    onToggleChecklistItem: ((String, Int) -> Unit)?,
    onSaveTextNote: (String?, String, NoteFontStyle, Long, Float, Long) -> Unit,
    onSaveTextNoteWithStyle: ((String?, String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit)?
) {
    LocalHudRecompositionTracker.current?.invoke("FloatingTextNotesLayer")
    val noteLayerDensity = LocalDensity.current
    val sortedNotes = remember(notes) { notes.sortedBy { it.y } }
    val latestSortedNotes by rememberUpdatedState(sortedNotes)
    val latestContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val latestTopSafeBottomPx by rememberUpdatedState(noteTopSafeBottomPx)
    val latestBottomSafeLimitPx by rememberUpdatedState(noteBottomSafeLimitPx)
    val topSafeOffsetCache = remember { NoteTopSafeOffsetCache() }
    val clipPathBuffer = remember { FloatingNotesLayerClipPathBuffer() }
    val allowFloatingNoteInteraction = shouldAllowFloatingNoteInteraction(
        isEyedropperActive = isEyedropperActive,
        isQuickEyedropperActive = isQuickEyedropperActive,
        isLoupeActive = isLoupeActive,
        activeTool = activeTool,
        hasLassoSelection = hasLassoSelection,
        isPhotoEditMode = isPhotoEditMode,
        isRewindActive = isRewindActive,
        isViewportTransforming = viewportState.isTransforming,
        isDrawingActive = isDrawingActive
    )
    val loupeCutoutActive = isLoupeActive && editingNoteId == null
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer {
                alpha = if (live3DPinchHandoffActive) {
                    ((viewportState.scale - 0.96f) / 0.04f).coerceIn(0f, 1f)
                } else {
                    1f
                }
            }
            .drawWithContent {
                val hasClipPath = fillFloatingNotesLayerClipPath(
                    size = size,
                    viewScale = viewportState.scale,
                    viewOffsetX = viewportState.offsetX,
                    viewOffsetY = viewportState.offsetY,
                    density = noteLayerDensity.density,
                    loupeCutoutActive = loupeCutoutActive,
                    loupeCenterXNorm = loupeOverlayState.centerXNorm,
                    loupeCenterYNorm = loupeOverlayState.centerYNorm,
                    loupeRadiusPx = loupeOverlayState.radiusPx,
                    buffer = clipPathBuffer
                )
                if (hasClipPath) {
                    clipPath(clipPathBuffer.resultPath) {
                        this@drawWithContent.drawContent()
                    }
                } else {
                    drawContent()
                }
            }
            .testTag("floating_text_notes_layer")
    ) {
        notes.forEach { note ->
            if (editingNoteId != note.id && note.id !in hiddenNoteIds) {
                FloatingTextNoteItem(
                    note = note,
                    containerWidthPx = containerWidthPx,
                    containerHeightPx = containerHeightPx,
                    viewportState = viewportState,
                    paperBaseColorInt = basePaperInt,
                    topSafeOffsetPxProvider = {
                        topSafeOffsetCache.resolveOffsetPx(
                            noteId = note.id,
                            sortedNotes = latestSortedNotes,
                            containerHeightPx = latestContainerHeightPx,
                            viewScale = viewportState.scale,
                            viewOffsetY = viewportState.offsetY,
                            topBarSafeBottomPx = latestTopSafeBottomPx,
                            bottomSafeLimitPx = latestBottomSafeLimitPx
                        )
                    },
                    viewportStateProvider = { viewportState },
                    interactive = allowFloatingNoteInteraction,
                    onEdit = { onEditNote(note) },
                    onMove = { nx, ny -> onMoveNote(note.id, nx, ny) },
                    onToggleChecklistItem = { lineIdx -> onToggleChecklistItem?.invoke(note.id, lineIdx) },
                    onCycleBlockStyle = { forward ->
                        val fallbackStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
                        val (updatedText, summaryStyle) = PaperNoteListEditorModel.cycleLineStyleLossless(
                            text = note.text,
                            lineIndex = 0,
                            forward = forward,
                            fallbackBlockStyle = fallbackStyle
                        )
                        val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                            ?: NoteFontStyle.HANDWRITING
                        if (onSaveTextNoteWithStyle != null) {
                            onSaveTextNoteWithStyle(
                                note.id,
                                updatedText,
                                noteFontStyle,
                                note.colorArgb,
                                note.fontSizeSp,
                                note.backgroundTintArgb,
                                summaryStyle
                            )
                        } else {
                            onSaveTextNote(
                                note.id,
                                updatedText,
                                noteFontStyle,
                                note.colorArgb,
                                note.fontSizeSp,
                                note.backgroundTintArgb
                            )
                        }
                    },
                    onCycleLineStyle = { lineIndex, forward ->
                        val fallbackStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
                        val (updatedText, summaryStyle) = PaperNoteListEditorModel.applyLineHorizontalSwipeLossless(
                            text = note.text,
                            lineIndex = lineIndex,
                            swipeRight = forward,
                            fallbackBlockStyle = fallbackStyle
                        )
                        if (updatedText != note.text || summaryStyle != fallbackStyle) {
                            val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                                ?: NoteFontStyle.HANDWRITING
                            if (onSaveTextNoteWithStyle != null) {
                                onSaveTextNoteWithStyle(
                                    note.id,
                                    updatedText,
                                    noteFontStyle,
                                    note.colorArgb,
                                    note.fontSizeSp,
                                    note.backgroundTintArgb,
                                    summaryStyle
                                )
                            } else {
                                onSaveTextNote(
                                    note.id,
                                    updatedText,
                                    noteFontStyle,
                                    note.colorArgb,
                                    note.fontSizeSp,
                                    note.backgroundTintArgb
                                )
                            }
                        }
                    },
                    onReorderListText = { reorderedText ->
                        val fallbackStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
                        val summaryStyle = PaperNoteFormatter.resolveNoteSummaryBlockStyle(reorderedText, fallbackStyle)
                        val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                            ?: NoteFontStyle.HANDWRITING
                        if (onSaveTextNoteWithStyle != null) {
                            onSaveTextNoteWithStyle(
                                note.id,
                                reorderedText,
                                noteFontStyle,
                                note.colorArgb,
                                note.fontSizeSp,
                                note.backgroundTintArgb,
                                summaryStyle
                            )
                        } else {
                            onSaveTextNote(
                                note.id,
                                reorderedText,
                                noteFontStyle,
                                note.colorArgb,
                                note.fontSizeSp,
                                note.backgroundTintArgb
                            )
                        }
                    }
                )
            }
        }
    }
}

/**
 * Computes per-note vertical display offsets (in px) so top-of-page notes cleanly clear the floating
 * CanvasTopBar (`×` + `编辑照片` pills) in normal 100% display mode while preserving relative spacing
 * within stacked top header groups (e.g., tag + title + subtitle) and leaving bottom notes and
 * zoomed/panned/exported coordinates completely untouched.
 */
internal fun computeCanvasNoteTopSafeOffsetsPxInto(
    sortedNotes: List<CanvasTextNote>,
    containerHeightPx: Float,
    viewScale: Float,
    viewOffsetY: Float,
    topBarSafeBottomPx: Float,
    bottomSafeLimitPx: Float,
    outOffsets: MutableMap<String, Float>
): Map<String, Float> {
    outOffsets.clear()
    if (sortedNotes.isEmpty() || containerHeightPx <= 0f || topBarSafeBottomPx <= 0f) {
        return outOffsets
    }
    val scaleFactor = (1f - abs(viewScale - 1f) / 0.08f).coerceIn(0f, 1f)
    val panFactor = (1f - abs(viewOffsetY) / 40f).coerceIn(0f, 1f)
    val displayModeFactor = scaleFactor * panFactor
    if (displayModeFactor <= 0.001f) {
        return outOffsets
    }

    val firstRawY = sortedNotes.first().y * containerHeightPx * viewScale + viewOffsetY
    if (firstRawY >= topBarSafeBottomPx) {
        return outOffsets
    }

    val clusterMaxGapPx = containerHeightPx * 0.25f
    var activeClusterShiftPx = 0f
    var prevRawY = Float.NEGATIVE_INFINITY

    for (note in sortedNotes) {
        val rawY = note.y * containerHeightPx * viewScale + viewOffsetY
        val neededShiftPx = when {
            rawY < topBarSafeBottomPx -> maxOf(topBarSafeBottomPx - rawY, activeClusterShiftPx)
            activeClusterShiftPx > 0f && (rawY - prevRawY) <= clusterMaxGapPx -> activeClusterShiftPx
            else -> 0f
        }
        val clampedShiftPx = if (neededShiftPx > 0f) {
            val maxAllowedShift = (bottomSafeLimitPx - rawY).coerceAtLeast(0f)
            minOf(neededShiftPx, maxAllowedShift) * displayModeFactor
        } else {
            0f
        }
        if (clampedShiftPx > 0.5f) {
            outOffsets[note.id] = clampedShiftPx
            activeClusterShiftPx = neededShiftPx
        } else {
            activeClusterShiftPx = 0f
        }
        prevRawY = rawY
    }
    return outOffsets
}

internal fun computeCanvasNoteTopSafeOffsetsPx(
    notes: List<CanvasTextNote>,
    containerHeightPx: Float,
    viewScale: Float,
    viewOffsetY: Float,
    topBarSafeBottomPx: Float,
    bottomSafeLimitPx: Float
): Map<String, Float> {
    if (notes.isEmpty() || containerHeightPx <= 0f || topBarSafeBottomPx <= 0f) {
        return emptyMap()
    }
    val result = HashMap<String, Float>(notes.size)
    computeCanvasNoteTopSafeOffsetsPxInto(
        sortedNotes = notes.sortedBy { it.y },
        containerHeightPx = containerHeightPx,
        viewScale = viewScale,
        viewOffsetY = viewOffsetY,
        topBarSafeBottomPx = topBarSafeBottomPx,
        bottomSafeLimitPx = bottomSafeLimitPx,
        outOffsets = result
    )
    return result
}

internal fun isCompactLandscapeNoteEditing(
    maxWidthDp: Dp,
    maxHeightDp: Dp,
    containerWidthPx: Float,
    containerHeightPx: Float
): Boolean {
    val isLandscapeContainer = containerWidthPx > 0f && containerHeightPx > 0f && containerWidthPx > containerHeightPx
    return maxHeightDp < 480.dp || (isLandscapeContainer && maxHeightDp < 540.dp) || (maxWidthDp > maxHeightDp && maxHeightDp < 540.dp)
}

internal data class NoteReorderSurfaceStyle(
    val surfaceColor: Color,
    val borderColor: Color,
    val activeHandleTint: Color,
    val isDarkSurface: Boolean
)

private fun computeArgbLuma(argb: Long): Float {
    val r = ((argb ushr 16) and 0xFFL).toInt()
    val g = ((argb ushr 8) and 0xFFL).toInt()
    val b = (argb and 0xFFL).toInt()
    return (0.299f * r + 0.587f * g + 0.114f * b) / 255f
}

internal fun resolveInlineNoteFocusSurfaceColor(
    bgTintArgb: Long,
    inkColorArgb: Long,
    isCompactFocused: Boolean
): Color {
    if (!isCompactFocused) {
        return Color(bgTintArgb)
    }
    val bgAlpha = ((bgTintArgb ushr 24) and 0xFFL).toInt()
    if (bgAlpha >= 0xB0) {
        return Color(bgTintArgb).copy(alpha = 0.96f)
    }
    val inkLuma = computeArgbLuma(inkColorArgb)
    return if (inkLuma >= 0.58f) {
        Color(0xF21E2026)
    } else {
        Color(0xF7FAF8F5)
    }
}

internal fun resolveNoteReorderSurfaceStyle(
    bgTintArgb: Long,
    inkColorArgb: Long
): NoteReorderSurfaceStyle {
    val bgAlpha = ((bgTintArgb ushr 24) and 0xFFL).toInt()
    val inkLuma = computeArgbLuma(inkColorArgb)
    val darkBorder = Color(0x80F09A7E)
    val darkActiveHandle = Color(0xFFF09A7E)
    val lightBorder = TerracottaPrimary.copy(alpha = 0.35f)
    val lightActiveHandle = TerracottaPrimary
    if (bgAlpha >= 0xB0) {
        val isDarkSurface = computeArgbLuma(bgTintArgb) < 0.45f || inkLuma >= 0.58f
        return NoteReorderSurfaceStyle(
            surfaceColor = Color(bgTintArgb).copy(alpha = 0.96f),
            borderColor = if (isDarkSurface) darkBorder else lightBorder,
            activeHandleTint = if (isDarkSurface) darkActiveHandle else lightActiveHandle,
            isDarkSurface = isDarkSurface
        )
    }
    return if (inkLuma >= 0.58f) {
        NoteReorderSurfaceStyle(
            surfaceColor = Color(0xF21E2026),
            borderColor = darkBorder,
            activeHandleTint = darkActiveHandle,
            isDarkSurface = true
        )
    } else {
        NoteReorderSurfaceStyle(
            surfaceColor = StudioCardSurface.copy(alpha = 0.94f),
            borderColor = lightBorder,
            activeHandleTint = lightActiveHandle,
            isDarkSurface = false
        )
    }
}

internal enum class NoteRowDragDirection {
    UP,
    NONE,
    DOWN
}

internal fun resolveNoteRowDragDirection(dragOffsetY: Float): NoteRowDragDirection = when {
    dragOffsetY < -4f -> NoteRowDragDirection.UP
    dragOffsetY > 4f -> NoteRowDragDirection.DOWN
    else -> NoteRowDragDirection.NONE
}

internal data class NoteNonBlankRowBounds(
    val firstNonBlankIndex: Int,
    val lastNonBlankIndex: Int
) {
    fun hasNonBlankAbove(rowIndex: Int): Boolean =
        firstNonBlankIndex in 0 until rowIndex

    fun hasNonBlankBelow(rowIndex: Int): Boolean =
        lastNonBlankIndex > rowIndex
}

internal fun computeNoteNonBlankRowBounds(rows: List<NoteEditableListRow>): NoteNonBlankRowBounds {
    var first = -1
    var last = -1
    for (idx in rows.indices) {
        if (!PaperNoteLayoutSpec.isBlankRow(rows[idx])) {
            if (first == -1) first = idx
            last = idx
        }
    }
    return NoteNonBlankRowBounds(
        firstNonBlankIndex = first,
        lastNonBlankIndex = last
    )
}

@Composable
private fun NoteRowDragInsertionIndicatorSlot(
    isRowDragging: Boolean,
    canShow: Boolean,
    expectedDirection: NoteRowDragDirection,
    dragDirectionProvider: () -> NoteRowDragDirection,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    testTag: String
) {
    if (!isRowDragging || !canShow) return
    if (dragDirectionProvider() == expectedDirection) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topPadding, bottom = bottomPadding)
                .height(2.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(TerracottaPrimary)
                .testTag(testTag)
        )
    }
}

internal fun buildNoteRowReorderActions(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    moveUpLabel: String,
    moveDownLabel: String,
    onMoveUp: () -> Boolean,
    onMoveDown: () -> Boolean
): List<CustomAccessibilityAction> {
    if (!canMoveUp && !canMoveDown) return emptyList()
    val actions = ArrayList<CustomAccessibilityAction>(2)
    if (canMoveUp) {
        actions.add(CustomAccessibilityAction(moveUpLabel, onMoveUp))
    }
    if (canMoveDown) {
        actions.add(CustomAccessibilityAction(moveDownLabel, onMoveDown))
    }
    return actions
}

internal fun shouldAllowFloatingNoteInteraction(
    isEyedropperActive: Boolean,
    isQuickEyedropperActive: Boolean,
    isLoupeActive: Boolean,
    activeTool: BrushTool,
    hasLassoSelection: Boolean,
    isPhotoEditMode: Boolean,
    isRewindActive: Boolean,
    isViewportTransforming: Boolean,
    isDrawingActive: Boolean
): Boolean = !(
    isEyedropperActive ||
        isQuickEyedropperActive ||
        isLoupeActive ||
        activeTool == BrushTool.CUT_LASSO ||
        hasLassoSelection ||
        isPhotoEditMode ||
        isRewindActive ||
        isViewportTransforming ||
        isDrawingActive
    )

internal fun resolveFloatingNoteLineIndexAtY(
    touchYPx: Float,
    boxPadYPx: Float,
    rowSpacingPx: Float,
    rows: List<NoteEditableListRow>,
    rowHeightsPx: Map<Long, Int>,
    lineIndexById: Map<Long, Int>,
    fallbackRowHeightPx: Float,
    spacingAfterProvider: ((Int, NoteEditableListRow) -> Float)? = null
): Int {
    if (rows.isEmpty()) return 0
    var cursorY = boxPadYPx
    rows.forEachIndexed { idx, row ->
        val h = rowHeightsPx[row.id]?.takeIf { it > 0 }?.toFloat() ?: fallbackRowHeightPx
        val spacing = (spacingAfterProvider?.invoke(idx, row) ?: rowSpacingPx).coerceAtLeast(0f)
        val rowBottom = cursorY + h + spacing * 0.5f
        if (touchYPx <= rowBottom || idx == rows.lastIndex) {
            return lineIndexById[row.id] ?: idx
        }
        cursorY += h + spacing
    }
    return lineIndexById[rows.last().id] ?: rows.lastIndex
}

@Composable
internal fun FloatingTextNoteItem(
    note: CanvasTextNote,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportState: CanvasViewportState,
    paperBaseColorInt: Int = 0xFFFAF8F5.toInt(),
    topSafeOffsetPx: Float = 0f,
    interactive: Boolean = true,
    onEdit: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onToggleChecklistItem: (Int) -> Unit,
    onCycleBlockStyle: (Boolean) -> Unit = {},
    onCycleLineStyle: ((Int, Boolean) -> Unit)? = null,
    onReorderListText: ((String) -> Unit)? = null,
    viewportStateProvider: () -> CanvasViewportState = { viewportState },
    topSafeOffsetPxProvider: () -> Float = { topSafeOffsetPx }
) {
    LocalHudRecompositionTracker.current?.invoke("FloatingTextNoteItem")
    var nx by remember(note.id) { mutableFloatStateOf(note.x) }
    var ny by remember(note.id) { mutableFloatStateOf(note.y) }
    LaunchedEffect(note.id, note.x, note.y) {
        nx = note.x
        ny = note.y
    }
    var dragPreviewDx by remember(note.id) { mutableFloatStateOf(0f) }
    var dragPreviewDy by remember(note.id) { mutableFloatStateOf(0f) }
    var swipingRowId by remember(note.id) { mutableStateOf<Long?>(null) }
    var swipingRowPreviewDx by remember(note.id) { mutableFloatStateOf(0f) }
    var draggingRowId by remember(note.id) { mutableStateOf<Long?>(null) }
    var rowDragOffsetY by remember(note.id) { mutableFloatStateOf(0f) }
    val rowDragDirectionState = remember(note.id) {
        derivedStateOf { resolveNoteRowDragDirection(rowDragOffsetY) }
    }
    var draggingRows by remember(note.id) { mutableStateOf<List<NoteEditableListRow>?>(null) }
    val rowHeightsPx = remember(note.id) { mutableStateMapOf<Long, Int>() }

    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 32.dp.toPx() }
    val currentViewportStateProvider by rememberUpdatedState(viewportStateProvider)
    val currentTopSafeOffsetPxProvider by rememberUpdatedState(topSafeOffsetPxProvider)
    val currentContainerWidthPx by rememberUpdatedState(containerWidthPx)
    val currentContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val currentOnEdit by rememberUpdatedState(onEdit)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnCycleBlockStyle by rememberUpdatedState(onCycleBlockStyle)
    val currentOnCycleLineStyle by rememberUpdatedState(onCycleLineStyle)
    val currentOnReorderListText by rememberUpdatedState(onReorderListText)
    val currentNoteText by rememberUpdatedState(note.text)

    val fontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
        ?: NoteFontStyle.HANDWRITING
    val blockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
    val fontFamily = resolveNoteFontFamily(fontStyle)
    val parsedLines = remember(note.text, blockStyle) {
        PaperNoteLayoutSpec.parseRenderedLines(note.text, blockStyle)
    }
    val baseRows = remember(parsedLines) {
        parsedLines.mapIndexed { idx, line ->
            NoteEditableListRow(
                id = idx.toLong() + 1L,
                text = line.text,
                checked = line.checked,
                style = line.style
            )
        }
    }
    val lineIndexById = remember(parsedLines) {
        parsedLines.mapIndexed { idx, line -> (idx.toLong() + 1L) to line.lineIndex }.toMap()
    }
    val currentBaseRows by rememberUpdatedState(baseRows)
    val currentLineIndexById by rememberUpdatedState(lineIndexById)

    LaunchedEffect(interactive, note.id, note.text, blockStyle) {
        draggingRowId = null
        rowDragOffsetY = 0f
        draggingRows = null
        swipingRowId = null
        swipingRowPreviewDx = 0f
        if (!interactive) {
            dragPreviewDx = 0f
            dragPreviewDy = 0f
        }
    }

    val referenceWidthPx = if (containerWidthPx > 0f) {
        containerWidthPx
    } else {
        PaperNoteLayoutSpec.REFERENCE_CANVAS_WIDTH * density.density
    }
    val baseLayoutSpec = PaperNoteLayoutSpec.compute(
        blockStyle = blockStyle,
        baseFontSizeSp = note.fontSizeSp,
        canvasWidthPx = referenceWidthPx,
        anchorNormX = nx
    )
    val boxCornerRadius = with(density) { baseLayoutSpec.cornerRadiusPx.toDp() }
    val boxPadX = with(density) { baseLayoutSpec.padXPx.toDp() }
    val boxPadY = with(density) { baseLayoutSpec.padYPx.toDp() }
    val maxBoxWidthDp = with(density) { baseLayoutSpec.effectiveMaxBoxWidthPx.toDp() }
    val rowSpacingPx = baseLayoutSpec.checklistRowSpacingPx.coerceAtLeast(baseLayoutSpec.bulletRowSpacingPx)
    val blankLineHeightPx = PaperNoteLayoutSpec.computeBlankLineHeightPx(
        baseFontSizeSp = note.fontSizeSp,
        canvasWidthPx = referenceWidthPx
    )
    val blankLineHeightDp = with(density) { blankLineHeightPx.toDp() }
    val fallbackRowHeightPx = (baseLayoutSpec.effectiveFontSizePx * baseLayoutSpec.composeLineHeightMultiplier)
        .coerceAtLeast(24f)
    val bgTint = Color(note.backgroundTintArgb)
    val effectiveSurfaceBgArgb = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
        paperBaseColorArgb = paperBaseColorInt,
        noteBackgroundTintArgb = note.backgroundTintArgb
    )
    val readableInkColorArgb = PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(
        inkColorArgb = note.colorArgb,
        surfaceBgArgb = effectiveSurfaceBgArgb
    )
    val inkColor = Color(readableInkColorArgb)
    val reorderSurfaceStyle = resolveNoteReorderSurfaceStyle(
        bgTintArgb = note.backgroundTintArgb,
        inkColorArgb = readableInkColorArgb
    )
    val checkedInkColor = Color(
        PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
            inkColorArgb = readableInkColorArgb,
            surfaceBgArgb = effectiveSurfaceBgArgb
        )
    )

    val pointerModifier = if (interactive) {
        Modifier.pointerInput(note.id) {
            val maxRowSwipePreviewPx = swipeThresholdPx * 1.25f
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val downPos = down.position
                val downTime = down.uptimeMillis
                var lastPos = downPos
                var lastTime = downTime
                var gestureMode = FloatingNoteGestureMode.UNDECIDED
                var targetSwipeLineIdx: Int? = null
                var wasConsumedByChild = false
                val touchSlop = viewConfiguration.touchSlop

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) {
                            wasConsumedByChild = true
                            break
                        }
                        if (!change.pressed) {
                            lastPos = change.position
                            lastTime = change.uptimeMillis
                            break
                        }
                        lastPos = change.position
                        lastTime = change.uptimeMillis
                        val dx = lastPos.x - downPos.x
                        val dy = lastPos.y - downPos.y
                        val elapsed = (lastTime - downTime).coerceAtLeast(0L)

                        if (gestureMode == FloatingNoteGestureMode.UNDECIDED && hypot(dx, dy) > touchSlop) {
                            if (abs(dx) > abs(dy) * 1.5f && elapsed <= 500L) {
                                gestureMode = FloatingNoteGestureMode.ROW_HORIZONTAL_SWIPE
                                val activeClampedScale = computeFloatingNoteClampedScale(
                                    currentViewportStateProvider().scale
                                )
                                val resolvedLineIdx = resolveFloatingNoteLineIndexAtY(
                                    touchYPx = downPos.y / activeClampedScale,
                                    boxPadYPx = baseLayoutSpec.padYPx,
                                    rowSpacingPx = rowSpacingPx,
                                    rows = currentBaseRows,
                                    rowHeightsPx = rowHeightsPx,
                                    lineIndexById = currentLineIndexById,
                                    fallbackRowHeightPx = fallbackRowHeightPx,
                                    spacingAfterProvider = { idx, r ->
                                        PaperNoteLayoutSpec.rowSpacingAfterPx(
                                            style = r.style,
                                            scale = baseLayoutSpec.scale,
                                            isBlankLine = PaperNoteLayoutSpec.isBlankRow(r),
                                            isLastLine = idx == currentBaseRows.lastIndex
                                        )
                                    }
                                )
                                targetSwipeLineIdx = resolvedLineIdx
                                val hitRow = currentBaseRows.firstOrNull { r ->
                                    (currentLineIndexById[r.id] ?: -1) == resolvedLineIdx
                                }
                                swipingRowId = if (hitRow != null && !PaperNoteLayoutSpec.isBlankRow(hitRow)) {
                                    hitRow.id
                                } else {
                                    null
                                }
                            } else {
                                gestureMode = FloatingNoteGestureMode.CARD_FREE_DRAG
                            }
                        }

                        when (gestureMode) {
                            FloatingNoteGestureMode.ROW_HORIZONTAL_SWIPE -> {
                                val deviatedVertically = abs(dy) > touchSlop && abs(dx) <= abs(dy) * 1.2f
                                if (elapsed > 500L || deviatedVertically) {
                                    gestureMode = FloatingNoteGestureMode.CANCELLED_SWIPE
                                    swipingRowId = null
                                    swipingRowPreviewDx = 0f
                                    change.consume()
                                } else {
                                    change.consume()
                                    val activeClampedScale = computeFloatingNoteClampedScale(
                                        currentViewportStateProvider().scale
                                    ).coerceAtLeast(0.1f)
                                    swipingRowPreviewDx = computeDampedRowSwipePreviewDx(
                                        rawDxPx = dx / activeClampedScale,
                                        maxPreviewPx = maxRowSwipePreviewPx
                                    )
                                }
                            }
                            FloatingNoteGestureMode.CARD_FREE_DRAG -> {
                                change.consume()
                                dragPreviewDx = dx
                                dragPreviewDy = dy
                            }
                            FloatingNoteGestureMode.CANCELLED_SWIPE -> {
                                change.consume()
                            }
                            FloatingNoteGestureMode.UNDECIDED -> Unit
                        }
                    }

                    val totalDx = lastPos.x - downPos.x
                    val totalDy = lastPos.y - downPos.y
                    val elapsed = (lastTime - downTime).coerceAtLeast(0L)
                    dragPreviewDx = 0f
                    dragPreviewDy = 0f
                    swipingRowId = null
                    swipingRowPreviewDx = 0f

                    if (wasConsumedByChild) return@awaitEachGesture

                    when (gestureMode) {
                        FloatingNoteGestureMode.UNDECIDED -> {
                            currentOnEdit()
                        }
                        FloatingNoteGestureMode.CANCELLED_SWIPE -> Unit
                        FloatingNoteGestureMode.ROW_HORIZONTAL_SWIPE -> {
                            val isHorizontalSwipe = abs(totalDx) >= swipeThresholdPx &&
                                abs(totalDx) > abs(totalDy) * 1.5f &&
                                elapsed <= 500L
                            if (isHorizontalSwipe) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val cycleLine = currentOnCycleLineStyle
                                if (cycleLine != null) {
                                    val activeViewportScale = currentViewportStateProvider().scale
                                    val activeClampedScale = computeFloatingNoteClampedScale(activeViewportScale)
                                    val targetLineIdx = targetSwipeLineIdx ?: resolveFloatingNoteLineIndexAtY(
                                        touchYPx = downPos.y / activeClampedScale,
                                        boxPadYPx = baseLayoutSpec.padYPx,
                                        rowSpacingPx = rowSpacingPx,
                                        rows = currentBaseRows,
                                        rowHeightsPx = rowHeightsPx,
                                        lineIndexById = currentLineIndexById,
                                        fallbackRowHeightPx = fallbackRowHeightPx,
                                        spacingAfterProvider = { idx, r ->
                                            PaperNoteLayoutSpec.rowSpacingAfterPx(
                                                style = r.style,
                                                scale = baseLayoutSpec.scale,
                                                isBlankLine = PaperNoteLayoutSpec.isBlankRow(r),
                                                isLastLine = idx == currentBaseRows.lastIndex
                                            )
                                        }
                                    )
                                    cycleLine(targetLineIdx, totalDx > 0f)
                                } else {
                                    currentOnCycleBlockStyle(totalDx > 0f)
                                }
                            }
                        }
                        FloatingNoteGestureMode.CARD_FREE_DRAG -> {
                            val activeViewportScale = currentViewportStateProvider().scale
                            val (nextNx, nextNy) = computeDraggedNoteNormalizedPosition(
                                startNx = nx,
                                startNy = ny,
                                dragDxPx = totalDx,
                                dragDyPx = totalDy,
                                containerWidthPx = currentContainerWidthPx,
                                containerHeightPx = currentContainerHeightPx,
                                viewScale = activeViewportScale
                            )
                            nx = nextNx
                            ny = nextNy
                            currentOnMove(nx, ny)
                        }
                    }
                } finally {
                    dragPreviewDx = 0f
                    dragPreviewDy = 0f
                    swipingRowId = null
                    swipingRowPreviewDx = 0f
                }
            }
        }
    } else {
        Modifier
    }

    val displayedRows = draggingRows ?: baseRows
    val displayedRowBounds = remember(displayedRows) {
        computeNoteNonBlankRowBounds(displayedRows)
    }
    val nonBlankRowCount = baseRows.count { !PaperNoteLayoutSpec.isBlankRow(it) }
    val canReorder = interactive && nonBlankRowCount > 1 && onReorderListText != null
    val moveUpActionLabel = if (canReorder) stringResource(R.string.cd_canvas_note_move_up) else ""
    val moveDownActionLabel = if (canReorder) stringResource(R.string.cd_canvas_note_move_down) else ""
    val liftShadowPx = with(density) { 8.dp.toPx() }

    Box(
        modifier = Modifier
            .offset {
                val viewport = currentViewportStateProvider()
                val xPx = (nx * containerWidthPx * viewport.scale + viewport.offsetX).roundToInt()
                val yPx = (
                    ny * containerHeightPx * viewport.scale +
                        viewport.offsetY +
                        currentTopSafeOffsetPxProvider()
                    ).roundToInt()
                IntOffset(xPx, yPx)
            }
            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
            .then(pointerModifier)
            .graphicsLayer {
                translationX = if (interactive) dragPreviewDx else 0f
                translationY = if (interactive) dragPreviewDy else 0f
            }
            .testTag("floating_text_note_${note.id}")
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val clampedScale = computeFloatingNoteClampedScale(currentViewportStateProvider().scale)
                val scaledWidth = (placeable.width * clampedScale).roundToInt().coerceAtLeast(1)
                val scaledHeight = (placeable.height * clampedScale).roundToInt().coerceAtLeast(1)
                layout(scaledWidth, scaledHeight) {
                    placeable.placeWithLayer(0, 0) {
                        scaleX = clampedScale
                        scaleY = clampedScale
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = maxBoxWidthDp)
                .background(bgTint, RoundedCornerShape(boxCornerRadius))
                .padding(horizontal = boxPadX, vertical = boxPadY)
        ) {
        Column {
            displayedRows.forEachIndexed { rowIndex, row ->
                key(row.id) {
                    val lineIndex = lineIndexById[row.id] ?: rowIndex
                    val isBlankRow = PaperNoteLayoutSpec.isBlankRow(row)
                    val rowSpacingAfterPx = PaperNoteLayoutSpec.rowSpacingAfterPx(
                        style = row.style,
                        scale = baseLayoutSpec.scale,
                        isBlankLine = isBlankRow,
                        isLastLine = rowIndex == displayedRows.lastIndex
                    )
                    val rowSpacingAfterDp = with(density) { rowSpacingAfterPx.toDp() }
                    if (isBlankRow) {
                        Box(
                            modifier = Modifier
                                .height(blankLineHeightDp)
                                .onSizeChanged { rowHeightsPx[row.id] = it.height }
                                .testTag("blank_row_${note.id}_$lineIndex")
                        )
                    } else {
                    val lineLayoutSpec = PaperNoteLayoutSpec.compute(
                        blockStyle = row.style,
                        baseFontSizeSp = note.fontSizeSp,
                        canvasWidthPx = referenceWidthPx,
                        anchorNormX = nx
                    )
                    val lineFontSize = with(density) { lineLayoutSpec.effectiveFontSizePx.toSp() }
                    val lineMaxTextWidthDp = with(density) { lineLayoutSpec.maxTextWidthPx.toDp() }
                    LocalHudRecompositionTracker.current?.let { it("FloatingTextNoteRow_${row.id}") }
                    val isRowDragging = draggingRowId == row.id
                    val isRowSwiping = swipingRowId == row.id && !isRowDragging
                    val rowTag = when (row.style) {
                        NoteBlockStyle.CHECKLIST -> "checklist_row_${note.id}_$lineIndex"
                        NoteBlockStyle.BULLET -> "bullet_row_${note.id}_$lineIndex"
                        NoteBlockStyle.HEADING -> "heading_row_${note.id}_$lineIndex"
                        NoteBlockStyle.BODY -> "body_row_${note.id}_$lineIndex"
                    }
                    val rowReorderModifier = if (canReorder) {
                        Modifier.pointerInput(note.id, row.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val downPos = down.position
                                val touchSlop = viewConfiguration.touchSlop
                                val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis

                                var cancelledBeforeLongPress = false
                                var initialDragDeltaY = 0f
                                withTimeoutOrNull(longPressTimeoutMs) {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || change.isConsumed || !change.pressed) {
                                            cancelledBeforeLongPress = true
                                            break
                                        }
                                        if (change.uptimeMillis - down.uptimeMillis >= longPressTimeoutMs) {
                                            initialDragDeltaY = change.positionChange().y
                                            change.consume()
                                            break
                                        }
                                        val dx = change.position.x - downPos.x
                                        val dy = change.position.y - downPos.y
                                        if (hypot(dx, dy) > touchSlop) {
                                            cancelledBeforeLongPress = true
                                            break
                                        }
                                    }
                                }
                                if (cancelledBeforeLongPress) return@awaitEachGesture

                                val snapshotRows = currentBaseRows
                                if (snapshotRows.count { !PaperNoteLayoutSpec.isBlankRow(it) } <= 1) return@awaitEachGesture
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                draggingRowId = row.id
                                rowDragOffsetY = initialDragDeltaY
                                draggingRows = snapshotRows
                                if (initialDragDeltaY != 0f) {
                                    val step = PaperNoteListEditorModel.resolveVerticalDragStep(
                                        rows = snapshotRows,
                                        draggingRowId = row.id,
                                        dragOffsetY = initialDragDeltaY,
                                        rowHeightsPx = rowHeightsPx,
                                        rowSpacingPx = rowSpacingPx,
                                        fallbackRowHeightPx = fallbackRowHeightPx,
                                        spacingAfterProvider = { idx, r ->
                                            PaperNoteLayoutSpec.rowSpacingAfterPx(
                                                style = r.style,
                                                scale = baseLayoutSpec.scale,
                                                isBlankLine = PaperNoteLayoutSpec.isBlankRow(r),
                                                isLastLine = idx == snapshotRows.lastIndex
                                            )
                                        },
                                        preserveBlankPositions = true
                                    )
                                    if (step.swapped) {
                                        draggingRows = step.rows
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    rowDragOffsetY = step.adjustedDragOffsetY
                                }
                                var releasedNormally = false
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        val dy = change.positionChange().y
                                        change.consume()
                                        if (!change.pressed) {
                                            releasedNormally = true
                                            break
                                        }
                                        if (dy != 0f) {
                                            val activeRows = draggingRows ?: snapshotRows
                                            val step = PaperNoteListEditorModel.resolveVerticalDragStep(
                                                rows = activeRows,
                                                draggingRowId = row.id,
                                                dragOffsetY = rowDragOffsetY + dy,
                                                rowHeightsPx = rowHeightsPx,
                                                rowSpacingPx = rowSpacingPx,
                                                fallbackRowHeightPx = fallbackRowHeightPx,
                                                spacingAfterProvider = { idx, r ->
                                                    PaperNoteLayoutSpec.rowSpacingAfterPx(
                                                        style = r.style,
                                                        scale = baseLayoutSpec.scale,
                                                        isBlankLine = PaperNoteLayoutSpec.isBlankRow(r),
                                                        isLastLine = idx == activeRows.lastIndex
                                                    )
                                                },
                                                preserveBlankPositions = true
                                            )
                                            if (step.swapped) {
                                                draggingRows = step.rows
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            rowDragOffsetY = step.adjustedDragOffsetY
                                        }
                                    }
                                } finally {
                                    val finalRows = draggingRows
                                    draggingRowId = null
                                    rowDragOffsetY = 0f
                                    draggingRows = null
                                    if (releasedNormally && finalRows != null) {
                                        val reorderedText = PaperNoteListEditorModel.serializeMixedRows(finalRows).first
                                        if (reorderedText.isNotBlank() && reorderedText != currentNoteText) {
                                            currentOnReorderListText?.invoke(reorderedText)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                    val rowA11yModifier = if (canReorder) {
                        val hasNonBlankAbove = displayedRowBounds.hasNonBlankAbove(rowIndex)
                        val hasNonBlankBelow = displayedRowBounds.hasNonBlankBelow(rowIndex)
                        val reorderActions = buildNoteRowReorderActions(
                            canMoveUp = hasNonBlankAbove,
                            canMoveDown = hasNonBlankBelow,
                            moveUpLabel = moveUpActionLabel,
                            moveDownLabel = moveDownActionLabel,
                            onMoveUp = {
                                val snapshotRows = currentBaseRows
                                val currentIdx = snapshotRows.indexOfFirst { it.id == row.id }
                                if (currentIdx > 0) {
                                    val reorderedRows = PaperNoteListEditorModel.moveRowPreservingBlankPositions(
                                        rows = snapshotRows,
                                        fromIndex = currentIdx,
                                        nonBlankStepDelta = -1
                                    )
                                    val reorderedText = PaperNoteListEditorModel.serializeMixedRows(reorderedRows).first
                                    if (reorderedText.isNotBlank() && reorderedText != currentNoteText) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentOnReorderListText?.invoke(reorderedText)
                                        true
                                    } else {
                                        false
                                    }
                                } else {
                                    false
                                }
                            },
                            onMoveDown = {
                                val snapshotRows = currentBaseRows
                                val currentIdx = snapshotRows.indexOfFirst { it.id == row.id }
                                if (currentIdx in 0 until snapshotRows.lastIndex) {
                                    val reorderedRows = PaperNoteListEditorModel.moveRowPreservingBlankPositions(
                                        rows = snapshotRows,
                                        fromIndex = currentIdx,
                                        nonBlankStepDelta = 1
                                    )
                                    val reorderedText = PaperNoteListEditorModel.serializeMixedRows(reorderedRows).first
                                    if (reorderedText.isNotBlank() && reorderedText != currentNoteText) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentOnReorderListText?.invoke(reorderedText)
                                        true
                                    } else {
                                        false
                                    }
                                } else {
                                    false
                                }
                            }
                        )
                        if (reorderActions.isNotEmpty()) {
                            Modifier.semantics { customActions = reorderActions }
                        } else {
                            Modifier
                        }
                    } else {
                        Modifier
                    }
                    Column(
                        modifier = Modifier
                            .zIndex(if (isRowDragging) 1f else 0f)
                            .onSizeChanged { rowHeightsPx[row.id] = it.height }
                            .then(rowReorderModifier)
                            .then(rowA11yModifier)
                            .graphicsLayer {
                                if (isRowDragging) {
                                    translationY = rowDragOffsetY
                                    scaleX = 1.02f
                                    scaleY = 1.02f
                                    shadowElevation = liftShadowPx
                                    shape = RoundedCornerShape(8.dp)
                                    clip = false
                                } else if (isRowSwiping && interactive) {
                                    translationX = swipingRowPreviewDx
                                }
                            }
                            .then(
                                if (isRowDragging) {
                                    Modifier
                                        .background(reorderSurfaceStyle.surfaceColor, RoundedCornerShape(8.dp))
                                        .border(1.dp, reorderSurfaceStyle.borderColor, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                } else {
                                    Modifier
                                }
                            )
                            .testTag(rowTag)
                    ) {
                        NoteRowDragInsertionIndicatorSlot(
                            isRowDragging = isRowDragging,
                            canShow = rowIndex > 0,
                            expectedDirection = NoteRowDragDirection.UP,
                            dragDirectionProvider = { rowDragDirectionState.value },
                            bottomPadding = 3.dp,
                            testTag = "floating_note_drag_insertion_indicator"
                        )
                        when (row.style) {
                            NoteBlockStyle.CHECKLIST -> {
                                val circleDiameterPx = lineLayoutSpec.checklistCircleDiameterPx
                                val circleSize = with(density) { circleDiameterPx.toDp() }
                                val circleStrokeWidth = with(density) { lineLayoutSpec.checklistCircleStrokeWidthPx.toDp() }
                                val circleTopOffset = with(density) { lineLayoutSpec.indicatorTopOffsetPx.toDp() }
                                val prefixGapDp = with(density) { lineLayoutSpec.checklistPrefixGapPx.toDp() }
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(prefixGapDp)
                                ) {
                                    if (interactive) {
                                        val checklistDescription = if (row.checked) {
                                            if (row.text.isNotBlank()) {
                                                stringResource(R.string.cd_canvas_checklist_checked_with_text, row.text)
                                            } else {
                                                stringResource(R.string.cd_canvas_checklist_checked)
                                            }
                                        } else {
                                            if (row.text.isNotBlank()) {
                                                stringResource(R.string.cd_canvas_checklist_unchecked_with_text, row.text)
                                            } else {
                                                stringResource(R.string.cd_canvas_checklist_unchecked)
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .padding(top = circleTopOffset)
                                                .layout { measurable, _ ->
                                                    val visualPx = circleDiameterPx.roundToInt().coerceAtLeast(1)
                                                    val hitPx = maxOf(visualPx, 48.dp.roundToPx())
                                                    val placeable = measurable.measure(Constraints.fixed(hitPx, hitPx))
                                                    layout(visualPx, visualPx) {
                                                        placeable.place(
                                                            x = (visualPx - hitPx) / 2,
                                                            y = (visualPx - hitPx) / 2
                                                        )
                                                    }
                                                }
                                                .clip(CircleShape)
                                                .toggleable(
                                                    value = row.checked,
                                                    role = Role.Checkbox,
                                                    onValueChange = { onToggleChecklistItem(lineIndex) }
                                                )
                                                .semantics {
                                                    toggleableState = ToggleableState(row.checked)
                                                    contentDescription = checklistDescription
                                                }
                                                .testTag("checklist_toggle_${note.id}_$lineIndex"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(circleSize)
                                                    .clip(CircleShape)
                                                    .background(if (row.checked) TerracottaPrimary else Color.Transparent)
                                                    .border(
                                                        width = if (row.checked) 0.dp else circleStrokeWidth,
                                                        color = if (row.checked) Color.Transparent else inkColor.copy(alpha = 0.65f),
                                                        shape = CircleShape
                                                    )
                                                    .testTag("checklist_visual_circle_${note.id}_$lineIndex"),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (row.checked) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(circleSize * 0.66f)
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = circleTopOffset)
                                                .size(circleSize)
                                                .clip(CircleShape)
                                                .background(if (row.checked) TerracottaPrimary else Color.Transparent)
                                                .border(
                                                    width = if (row.checked) 0.dp else circleStrokeWidth,
                                                    color = if (row.checked) Color.Transparent else inkColor.copy(alpha = 0.65f),
                                                    shape = CircleShape
                                                )
                                                .testTag("checklist_visual_circle_${note.id}_$lineIndex"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (row.checked) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(circleSize * 0.66f)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = row.text,
                                        color = if (row.checked) checkedInkColor else inkColor,
                                        fontFamily = fontFamily,
                                        fontSize = lineFontSize,
                                        lineHeight = lineFontSize * lineLayoutSpec.composeLineHeightMultiplier,
                                        textDecoration = if (row.checked) TextDecoration.LineThrough else TextDecoration.None,
                                        modifier = Modifier
                                            .widthIn(max = lineMaxTextWidthDp)
                                            .testTag("checklist_item_text_${note.id}_$lineIndex")
                                    )
                                }
                            }
                            NoteBlockStyle.BULLET -> {
                                val dotSize = with(density) { lineLayoutSpec.bulletDotDiameterPx.toDp() }
                                val dotTopPadding = with(density) { lineLayoutSpec.indicatorTopOffsetPx.toDp() }
                                val prefixGapDp = with(density) { lineLayoutSpec.bulletPrefixGapPx.toDp() }
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(prefixGapDp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = dotTopPadding)
                                            .size(dotSize)
                                            .clip(CircleShape)
                                            .background(inkColor.copy(alpha = 0.88f))
                                    )
                                    Text(
                                        text = row.text,
                                        color = inkColor,
                                        fontFamily = fontFamily,
                                        fontSize = lineFontSize,
                                        lineHeight = lineFontSize * lineLayoutSpec.composeLineHeightMultiplier,
                                        modifier = Modifier
                                            .widthIn(max = lineMaxTextWidthDp)
                                            .testTag("bullet_item_text_${note.id}_$lineIndex")
                                    )
                                }
                            }
                            NoteBlockStyle.HEADING -> {
                                Text(
                                    text = row.text,
                                    color = inkColor,
                                    fontFamily = fontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = lineFontSize,
                                    letterSpacing = (-0.3).sp,
                                    lineHeight = lineFontSize * lineLayoutSpec.composeLineHeightMultiplier,
                                    modifier = Modifier
                                        .widthIn(max = lineMaxTextWidthDp)
                                        .testTag("heading_item_text_${note.id}_$lineIndex")
                                )
                            }
                            NoteBlockStyle.BODY -> {
                                Text(
                                    text = row.text,
                                    color = inkColor,
                                    fontFamily = fontFamily,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = lineFontSize,
                                    lineHeight = lineFontSize * lineLayoutSpec.composeLineHeightMultiplier,
                                    modifier = Modifier
                                        .widthIn(max = lineMaxTextWidthDp)
                                        .testTag("body_item_text_${note.id}_$lineIndex")
                                )
                            }
                        }
                        NoteRowDragInsertionIndicatorSlot(
                            isRowDragging = isRowDragging,
                            canShow = rowIndex < displayedRows.lastIndex,
                            expectedDirection = NoteRowDragDirection.DOWN,
                            dragDirectionProvider = { rowDragDirectionState.value },
                            topPadding = 3.dp,
                            testTag = "floating_note_drag_insertion_indicator"
                        )
                    }
                    }
                    if (rowSpacingAfterPx > 0f) {
                        Spacer(modifier = Modifier.height(rowSpacingAfterDp))
                    }
                }
            }
        }
        }
    }
}

internal data class InlineNoteEditorAnchor(
    val xPx: Int,
    val yPx: Int
)

internal fun computeInlineNoteEditorAnchor(
    anchorNormX: Float,
    anchorNormY: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    availableWidthPx: Float,
    availableHeightPx: Float,
    viewScale: Float,
    viewOffsetX: Float,
    viewOffsetY: Float,
    minXPx: Float,
    minYPx: Float,
    minEditorWidthReservePx: Float,
    toolbarReservePx: Float,
    minEditorHeightReservePx: Float
): InlineNoteEditorAnchor {
    val canvasWidthPx = if (containerWidthPx > 0f) containerWidthPx else availableWidthPx
    val canvasHeightPx = if (containerHeightPx > 0f) containerHeightPx else availableHeightPx
    val rawXPx = anchorNormX * canvasWidthPx * viewScale + viewOffsetX
    val rawYPx = anchorNormY * canvasHeightPx * viewScale + viewOffsetY
    val maxX = (availableWidthPx - minEditorWidthReservePx).coerceAtLeast(minXPx)
    val maxY = (availableHeightPx - toolbarReservePx - minEditorHeightReservePx).coerceAtLeast(minYPx)
    return InlineNoteEditorAnchor(
        xPx = rawXPx.coerceIn(minXPx, maxX).roundToInt(),
        yPx = rawYPx.coerceIn(minYPx, maxY).roundToInt()
    )
}

internal fun resolveInlineNoteEditorMinYPx(
    isCompactFocused: Boolean,
    statusBarTopPx: Float,
    noteTopSafeBottomPx: Float,
    compactTopPaddingPx: Float,
    defaultTopBarHeightPx: Float,
    defaultMinTopPx: Float
): Float {
    return if (isCompactFocused) {
        statusBarTopPx + compactTopPaddingPx
    } else if (noteTopSafeBottomPx > 0f) {
        noteTopSafeBottomPx
    } else {
        maxOf(statusBarTopPx + defaultTopBarHeightPx, defaultMinTopPx)
    }
}

internal fun shouldUpdateMeasuredHeightPx(
    currentPx: Float,
    measuredPx: Float,
    thresholdPx: Float = 1f
): Boolean {
    return measuredPx > 0f && abs(currentPx - measuredPx) >= thresholdPx
}

internal fun computeInlineNoteEditorMaxBlockHeightPx(
    availableHeightPx: Float,
    clampedYPx: Int,
    toolbarReservePx: Float,
    handleRowReservePx: Float,
    bottomClearancePx: Float,
    minBlockHeightPx: Float
): Float {
    return (availableHeightPx - clampedYPx - toolbarReservePx - handleRowReservePx - bottomClearancePx)
        .coerceAtLeast(minBlockHeightPx)
}

internal fun reconcileListRowTextFieldValue(
    cached: TextFieldValue?,
    rowText: String
): TextFieldValue {
    if (cached != null && cached.text == rowText) {
        return cached
    }
    val fallbackSelection = if (cached != null) {
        TextRange(
            cached.selection.start.coerceIn(0, rowText.length),
            cached.selection.end.coerceIn(0, rowText.length)
        )
    } else {
        TextRange(rowText.length)
    }
    return TextFieldValue(
        text = rowText,
        selection = fallbackSelection,
        composition = null
    )
}

@Composable
internal fun InlineCanvasTextNoteEditor(
    initial: CanvasTextNote?,
    defaultColorArgb: Long,
    colorOptions: List<Long>,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportState: CanvasViewportState,
    paperBaseColorInt: Int = 0xFFFAF8F5.toInt(),
    defaultAnchorNormX: Float = 0.16f,
    defaultAnchorNormY: Float = 0.24f,
    noteTopSafeBottomPx: Float = 0f,
    onDismiss: () -> Unit,
    onSave: (String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit,
    onDelete: (() -> Unit)?,
    onSaveWithAnchor: ((String, NoteFontStyle, Long, Float, Long, NoteBlockStyle, Float, Float) -> Unit)? = null
) {
    LocalHudRecompositionTracker.current?.invoke("InlineCanvasTextNoteEditor")
    val initialBlockStyle = remember(initial?.id) {
        PaperNoteFormatter.resolveBlockStyle(initial?.blockStyle)
    }
    var editableRows by remember(initial?.id) {
        mutableStateOf(
            PaperNoteListEditorModel.parseEditableMixedRows(
                rawText = initial?.text ?: "",
                fallbackBlockStyle = initialBlockStyle,
                startId = 1L
            )
        )
    }
    var nextRowId by remember(initial?.id) {
        mutableLongStateOf((editableRows.maxOfOrNull { it.id } ?: 0L) + 1L)
    }
    var focusedRowId by remember(initial?.id) {
        mutableStateOf(editableRows.firstOrNull()?.id)
    }
    var rowFieldValues by remember(initial?.id) { mutableStateOf<Map<Long, TextFieldValue>>(emptyMap()) }
    val rowFocusRequesters = remember(initial?.id) { mutableMapOf<Long, FocusRequester>() }
    var pendingFocusRowId by remember(initial?.id) { mutableStateOf<Long?>(null) }
    var draggingRowId by remember(initial?.id) { mutableStateOf<Long?>(null) }
    var rowDragOffsetY by remember(initial?.id) { mutableFloatStateOf(0f) }
    var swipingRowId by remember(initial?.id) { mutableStateOf<Long?>(null) }
    var swipingRowPreviewDx by remember(initial?.id) { mutableFloatStateOf(0f) }
    var anchorNormX by remember(initial?.id) { mutableFloatStateOf(initial?.x ?: defaultAnchorNormX) }
    var anchorNormY by remember(initial?.id) { mutableFloatStateOf(initial?.y ?: defaultAnchorNormY) }
    var isPickingAnchorOnCanvas by remember(initial?.id) { mutableStateOf(false) }
    val rowDragDirectionState = remember(initial?.id) {
        derivedStateOf { resolveNoteRowDragDirection(rowDragOffsetY) }
    }
    var preDragRows by remember(initial?.id) { mutableStateOf<List<NoteEditableListRow>?>(null) }
    val rowHeightsPx = remember(initial?.id) { mutableStateMapOf<Long, Int>() }

    LaunchedEffect(editableRows.size) {
        if (editableRows.size <= 1) {
            draggingRowId = null
            rowDragOffsetY = 0f
            preDragRows = null
        }
    }

    var fontStyle by remember(initial?.id) {
        mutableStateOf(
            NoteFontStyle.entries.firstOrNull { it.name == initial?.fontStyle } ?: NoteFontStyle.HANDWRITING
        )
    }
    var colorArgb by remember(initial?.id) { mutableStateOf(initial?.colorArgb ?: defaultColorArgb) }
    var fontSize by remember(initial?.id) { mutableFloatStateOf(initial?.fontSizeSp ?: 22f) }
    var bgTintArgb by remember(initial?.id) { mutableStateOf(initial?.backgroundTintArgb ?: 0x00000000L) }
    var activeTraySection by remember(initial?.id) { mutableStateOf(InlineNoteTraySection.NONE) }

    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val swipeThresholdPx = with(density) { 44.dp.toPx() }
    val rowSwipeThresholdPx = with(density) { 32.dp.toPx() }
    val currentEditableRows by rememberUpdatedState(editableRows)
    val currentRowFieldValues by rememberUpdatedState(rowFieldValues)
    val currentDraggingRowId by rememberUpdatedState(draggingRowId)

    val activeRowIndex = editableRows.indexOfFirst { it.id == focusedRowId }
        .takeIf { it >= 0 }
        ?: editableRows.lastIndex.coerceAtLeast(0)
    val activeRowStyle = editableRows.getOrNull(activeRowIndex)?.style ?: NoteBlockStyle.BODY
    val currentActiveRowStyle by rememberUpdatedState(activeRowStyle)

    val bgTransparentLabel = stringResource(R.string.canvas_note_bg_transparent)
    val bgYellowLabel = stringResource(R.string.canvas_note_bg_yellow)
    val bgGreenLabel = stringResource(R.string.canvas_note_bg_green)
    val bgPinkLabel = stringResource(R.string.canvas_note_bg_pink)
    val bgOptions = remember(bgTransparentLabel, bgYellowLabel, bgGreenLabel, bgPinkLabel) {
        listOf(
            0x00000000L to bgTransparentLabel,
            0xDDFBF3D5L to bgYellowLabel,
            0xDDE8F0E6L to bgGreenLabel,
            0xDDF7E4E0L to bgPinkLabel
        )
    }

    fun allocateRowId(): Long {
        val allocated = nextRowId
        nextRowId += 1L
        return allocated
    }

    fun commitAndExit() {
        val (finalText, summaryStyle) = PaperNoteListEditorModel.serializeMixedRows(editableRows)
        if (initial == null && (finalText.isBlank() || editableRows.all { it.text.isBlank() })) {
            onDismiss()
        } else if (onSaveWithAnchor != null) {
            val (clampedX, clampedY) = PaperNoteLayoutSpec.clampNoteAnchor(anchorNormX, anchorNormY)
            onSaveWithAnchor(finalText, fontStyle, colorArgb, fontSize, bgTintArgb, summaryStyle, clampedX, clampedY)
        } else {
            onSave(finalText, fontStyle, colorArgb, fontSize, bgTintArgb, summaryStyle)
        }
    }

    fun applyActiveRowStyle(nextStyle: NoteBlockStyle, withHaptic: Boolean = false) {
        val targetIdx = editableRows.indexOfFirst { it.id == focusedRowId }
            .takeIf { it >= 0 }
            ?: editableRows.lastIndex.coerceAtLeast(0)
        val currentRow = editableRows.getOrNull(targetIdx) ?: return
        if (currentRow.style != nextStyle) {
            editableRows = PaperNoteListEditorModel.setRowStyle(editableRows, targetIdx, nextStyle)
            if (withHaptic) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    fun applyMixedEditResult(result: com.example.data.model.NoteListEditResult) {
        val previousRowCount = editableRows.size
        editableRows = result.rows
        val validIds = result.rows.mapTo(HashSet(result.rows.size)) { it.id }
        var nextFieldValues = if (rowFieldValues.keys.any { it !in validIds }) {
            rowFieldValues.filterKeys { it in validIds }
        } else {
            rowFieldValues
        }
        val targetIdx = result.focusedRowIndex
        if (targetIdx != null && targetIdx in result.rows.indices) {
            val targetRow = result.rows[targetIdx]
            focusedRowId = targetRow.id
            result.focusedCursorOffset?.let { offset ->
                val clamped = offset.coerceIn(0, targetRow.text.length)
                nextFieldValues = nextFieldValues + (
                    targetRow.id to TextFieldValue(
                        text = targetRow.text,
                        selection = TextRange(clamped),
                        composition = null
                    )
                )
            }
            if (result.focusedCursorOffset != null || result.rows.size != previousRowCount) {
                pendingFocusRowId = targetRow.id
            }
        }
        rowFieldValues = nextFieldValues
    }

    BackHandler(enabled = true) {
        commitAndExit()
    }

    LaunchedEffect(initial?.id) {
        val firstId = editableRows.firstOrNull()?.id
        focusedRowId = firstId
        pendingFocusRowId = firstId
        if (initial == null) {
            kotlinx.coroutines.yield()
            keyboardController?.show()
        }
    }

    LaunchedEffect(pendingFocusRowId, editableRows.size) {
        val targetId = pendingFocusRowId ?: return@LaunchedEffect
        kotlinx.coroutines.yield()
        rowFocusRequesters[targetId]?.let { requester ->
            runCatching { requester.requestFocus() }
        }
        pendingFocusRowId = null
    }

    val viewScale = viewportState.scale
    val viewOffsetX = viewportState.offsetX
    val viewOffsetY = viewportState.offsetY
    val clampedScale = computeFloatingNoteClampedScale(viewScale)
    val referenceWidthPx = if (containerWidthPx > 0f) {
        containerWidthPx
    } else {
        PaperNoteLayoutSpec.REFERENCE_CANVAS_WIDTH * density.density
    }
    val scaledCanvasWidthPx = referenceWidthPx * clampedScale
    val currentAnchorNormX by rememberUpdatedState(anchorNormX)
    val currentAnchorNormY by rememberUpdatedState(anchorNormY)
    val currentIsPickingAnchorOnCanvas by rememberUpdatedState(isPickingAnchorOnCanvas)
    val layoutSpec = PaperNoteLayoutSpec.compute(
        blockStyle = activeRowStyle,
        baseFontSizeSp = fontSize,
        canvasWidthPx = scaledCanvasWidthPx,
        anchorNormX = anchorNormX
    )
    val boxCornerRadius = with(density) { layoutSpec.cornerRadiusPx.toDp() }
    val boxPadX = with(density) { layoutSpec.padXPx.toDp() }
    val boxPadY = with(density) { layoutSpec.padYPx.toDp() }
    val unifiedMaxBoxWidthDp = with(density) { layoutSpec.effectiveMaxBoxWidthPx.toDp() }
    val fontFamily = resolveNoteFontFamily(fontStyle)
    val effectiveSurfaceBgArgb = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
        paperBaseColorArgb = paperBaseColorInt,
        noteBackgroundTintArgb = bgTintArgb
    )
    val readableInkColorArgb = PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(
        inkColorArgb = colorArgb,
        surfaceBgArgb = effectiveSurfaceBgArgb
    )
    val inkColor = Color(readableInkColorArgb)
    val checkedInkColor = Color(
        PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
            inkColorArgb = readableInkColorArgb,
            surfaceBgArgb = effectiveSurfaceBgArgb
        )
    )

    val placeholderText = when (activeRowStyle) {
        NoteBlockStyle.HEADING -> stringResource(R.string.canvas_note_placeholder_heading)
        NoteBlockStyle.BULLET -> stringResource(R.string.canvas_note_placeholder_bullet_inline)
        NoteBlockStyle.CHECKLIST -> stringResource(R.string.canvas_note_placeholder_checklist_inline)
        NoteBlockStyle.BODY -> stringResource(R.string.canvas_note_placeholder_body_inline)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .testTag("inline_note_editor_overlay")
    ) {
        val availableWidthPx = with(density) { maxWidth.toPx() }.let { if (it > 0f) it else containerWidthPx }
        val availableHeightPx = with(density) { maxHeight.toPx() }.let { if (it > 0f) it else containerHeightPx }
        val isCompactFocused = isCompactLandscapeNoteEditing(
            maxWidthDp = maxWidth,
            maxHeightDp = maxHeight,
            containerWidthPx = containerWidthPx,
            containerHeightPx = containerHeightPx
        )
        val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val navigationBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
        var measuredHandleRowHeightPx by remember(initial?.id) { mutableFloatStateOf(0f) }
        var measuredBottomBarHeightPx by remember(initial?.id) { mutableFloatStateOf(0f) }
        val editorColumnSpacing = 4.dp
        val editorColumnSpacingPx = with(density) { editorColumnSpacing.toPx() }
        val bottomClearancePx = with(density) { 12.dp.toPx() }
        val minEditorBoxHeightPx = with(density) { 48.dp.toPx() }
        val fallbackHandleRowHeightPx = with(density) { 48.dp.toPx() }
        val effectiveHandleRowHeightPx = if (measuredHandleRowHeightPx > 0f) {
            measuredHandleRowHeightPx
        } else {
            fallbackHandleRowHeightPx
        }
        val handleRowReservePx = effectiveHandleRowHeightPx + editorColumnSpacingPx
        val fallbackToolbarReservePx = navigationBarBottomPx + with(density) {
            (if (activeTraySection != InlineNoteTraySection.NONE) 128.dp else 68.dp).toPx()
        }
        val toolbarReservePx = if (measuredBottomBarHeightPx > 0f) {
            measuredBottomBarHeightPx
        } else {
            fallbackToolbarReservePx
        }
        val minX = with(density) { 16.dp.toPx() }
        val minY = resolveInlineNoteEditorMinYPx(
            isCompactFocused = isCompactFocused,
            statusBarTopPx = statusBarTopPx,
            noteTopSafeBottomPx = noteTopSafeBottomPx,
            compactTopPaddingPx = with(density) { 10.dp.toPx() },
            defaultTopBarHeightPx = with(density) { 64.dp.toPx() },
            defaultMinTopPx = with(density) { 76.dp.toPx() }
        )
        val anchor = computeInlineNoteEditorAnchor(
            anchorNormX = anchorNormX,
            anchorNormY = anchorNormY,
            containerWidthPx = containerWidthPx,
            containerHeightPx = containerHeightPx,
            availableWidthPx = availableWidthPx,
            availableHeightPx = availableHeightPx,
            viewScale = viewScale,
            viewOffsetX = viewOffsetX,
            viewOffsetY = viewOffsetY,
            minXPx = minX,
            minYPx = minY,
            minEditorWidthReservePx = with(density) { 160.dp.toPx() },
            toolbarReservePx = toolbarReservePx,
            minEditorHeightReservePx = handleRowReservePx + minEditorBoxHeightPx + bottomClearancePx
        )
        val clampedXPx = anchor.xPx
        val clampedYPx = anchor.yPx
        val maxViewportEditorWidthDp = with(density) {
            ((availableWidthPx - clampedXPx - minX).coerceAtLeast(180f * density.density)).toDp()
        }
        val maxEditorWidthDp = minOf(maxViewportEditorWidthDp, unifiedMaxBoxWidthDp).coerceAtLeast(120.dp)
        val minEditorWidthDp = minOf(140.dp, maxEditorWidthDp)
        val maxEditorHeightDp = with(density) {
            computeInlineNoteEditorMaxBlockHeightPx(
                availableHeightPx = availableHeightPx,
                clampedYPx = clampedYPx,
                toolbarReservePx = toolbarReservePx,
                handleRowReservePx = handleRowReservePx,
                bottomClearancePx = bottomClearancePx,
                minBlockHeightPx = minEditorBoxHeightPx
            ).toDp()
        }
        val editorSurfaceColor = resolveInlineNoteFocusSurfaceColor(
            bgTintArgb = bgTintArgb,
            inkColorArgb = readableInkColorArgb,
            isCompactFocused = isCompactFocused
        )

        // Backdrop: subtle dim scrim in compact/landscape IME mode to prevent overlapping text with underlying notes & chrome; tap anywhere outside to auto-save & exit (or place anchor when anchor-pick mode is active)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isCompactFocused) {
                        Modifier.background(Color(0xAD14161A))
                    } else {
                        Modifier
                    }
                )
                .then(
                    if (isPickingAnchorOnCanvas) {
                        Modifier.pointerInput(initial?.id, availableWidthPx, availableHeightPx, viewScale, viewOffsetX, viewOffsetY) {
                            detectTapGestures { tapOffset ->
                                val canvasW = if (containerWidthPx > 0f) containerWidthPx else availableWidthPx
                                val canvasH = if (containerHeightPx > 0f) containerHeightPx else availableHeightPx
                                val (nextX, nextY) = computeCanvasTapNormalizedAnchor(
                                    tapXPx = tapOffset.x,
                                    tapYPx = tapOffset.y,
                                    containerWidthPx = canvasW,
                                    containerHeightPx = canvasH,
                                    viewScale = viewScale,
                                    viewOffsetX = viewOffsetX,
                                    viewOffsetY = viewOffsetY
                                )
                                anchorNormX = nextX
                                anchorNormY = nextY
                                isPickingAnchorOnCanvas = false
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    } else {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { commitAndExit() }
                        )
                    }
                )
                .testTag("inline_note_backdrop")
        )

        // Editor column: dedicated top style swipe handle + anchor drag handle + conflict-free per-line text input container
        Column(
            modifier = Modifier
                .offset { IntOffset(clampedXPx, clampedYPx) }
                .widthIn(min = minEditorWidthDp, max = maxEditorWidthDp)
                .testTag("inline_note_editor_column"),
            verticalArrangement = Arrangement.spacedBy(editorColumnSpacing)
        ) {
            // Dedicated top bar: style swipe pill + anchor drag/tap-to-place handle
            val styleSwipeDesc = stringResource(R.string.cd_canvas_note_style_swipe, activeRowStyle.label)
            val prevStyleActionLabel = stringResource(R.string.cd_canvas_note_style_prev)
            val nextStyleActionLabel = stringResource(R.string.cd_canvas_note_style_next)
            val anchorHandleDesc = stringResource(R.string.cd_canvas_note_anchor_handle)
            val anchorHandleStateDesc = if (isPickingAnchorOnCanvas) {
                stringResource(R.string.cd_canvas_note_anchor_state_picking)
            } else {
                stringResource(R.string.cd_canvas_note_anchor_state_idle)
            }
            val anchorHandleActionLabel = if (isPickingAnchorOnCanvas) {
                stringResource(R.string.cd_canvas_note_anchor_action_exit)
            } else {
                stringResource(R.string.cd_canvas_note_anchor_action_enter)
            }
            var anchorHandleCoords by remember(initial?.id) { mutableStateOf<LayoutCoordinates?>(null) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .onGloballyPositioned { coords ->
                        val heightPx = coords.size.height.toFloat()
                        if (shouldUpdateMeasuredHeightPx(measuredHandleRowHeightPx, heightPx)) {
                            measuredHandleRowHeightPx = heightPx
                        }
                    }
                    .testTag("inline_note_handle_row")
            ) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .sizeIn(minWidth = 120.dp, minHeight = 48.dp)
                        .pointerInput(initial?.id) {
                            var horizontalAccumulator = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { horizontalAccumulator = 0f },
                                onDragCancel = { horizontalAccumulator = 0f },
                                onDragEnd = {
                                    if (abs(horizontalAccumulator) >= swipeThresholdPx) {
                                        val nextStyle = PaperNoteFormatter.cycleBlockStyle(
                                            current = currentActiveRowStyle,
                                            forward = horizontalAccumulator > 0f
                                        )
                                        applyActiveRowStyle(nextStyle, withHaptic = true)
                                    }
                                    horizontalAccumulator = 0f
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    horizontalAccumulator += dragAmount
                                }
                            )
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = styleSwipeDesc
                            customActions = listOf(
                                CustomAccessibilityAction(label = prevStyleActionLabel) {
                                    val prevStyle = PaperNoteFormatter.cycleBlockStyle(
                                        current = currentActiveRowStyle,
                                        forward = false
                                    )
                                    applyActiveRowStyle(prevStyle, withHaptic = true)
                                    true
                                },
                                CustomAccessibilityAction(label = nextStyleActionLabel) {
                                    val nextStyle = PaperNoteFormatter.cycleBlockStyle(
                                        current = currentActiveRowStyle,
                                        forward = true
                                    )
                                    applyActiveRowStyle(nextStyle, withHaptic = true)
                                    true
                                }
                            )
                        }
                        .clickable(
                            role = Role.Button,
                            onClickLabel = nextStyleActionLabel
                        ) {
                            val nextStyle = PaperNoteFormatter.cycleBlockStyle(
                                current = currentActiveRowStyle,
                                forward = true
                            )
                            applyActiveRowStyle(nextStyle, withHaptic = true)
                        }
                        .testTag("inline_note_style_swipe_handle"),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = StudioCardSurface.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, inkColor.copy(alpha = 0.16f)),
                        modifier = Modifier.widthIn(min = 120.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(inkColor.copy(alpha = 0.28f))
                            )
                            Text(
                                text = "‹ ${activeRowStyle.label} ›",
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .onGloballyPositioned { anchorHandleCoords = it }
                        .pointerInput(initial?.id, containerWidthPx, containerHeightPx, availableWidthPx, availableHeightPx, viewScale) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val downRoot = anchorHandleCoords?.localToRoot(down.position) ?: down.position
                                val startNormX = currentAnchorNormX
                                val startNormY = currentAnchorNormY
                                val touchSlop = viewConfiguration.touchSlop
                                val canvasW = (if (containerWidthPx > 0f) containerWidthPx else availableWidthPx).coerceAtLeast(1f)
                                val canvasH = (if (containerHeightPx > 0f) containerHeightPx else availableHeightPx).coerceAtLeast(1f)
                                val safeScale = viewScale.coerceAtLeast(0.1f)
                                var dragged = false

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        if (dragged) {
                                            change.consume()
                                        }
                                        break
                                    }
                                    val currentRoot = anchorHandleCoords?.localToRoot(change.position) ?: change.position
                                    val dx = currentRoot.x - downRoot.x
                                    val dy = currentRoot.y - downRoot.y
                                    if (!dragged && hypot(dx, dy) > touchSlop) {
                                        dragged = true
                                        isPickingAnchorOnCanvas = false
                                    }
                                    if (dragged) {
                                        change.consume()
                                        val (clampedX, clampedY) = PaperNoteLayoutSpec.clampNoteAnchor(
                                            normX = startNormX + dx / (canvasW * safeScale),
                                            normY = startNormY + dy / (canvasH * safeScale)
                                        )
                                        anchorNormX = clampedX
                                        anchorNormY = clampedY
                                    }
                                }
                            }
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = anchorHandleDesc
                            stateDescription = anchorHandleStateDesc
                        }
                        .clickable(
                            role = Role.Button,
                            onClickLabel = anchorHandleActionLabel
                        ) {
                            isPickingAnchorOnCanvas = !currentIsPickingAnchorOnCanvas
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        .testTag("inline_note_anchor_drag_handle"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isPickingAnchorOnCanvas) {
                            TerracottaPrimary.copy(alpha = 0.18f)
                        } else {
                            StudioCardSurface.copy(alpha = 0.92f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isPickingAnchorOnCanvas) TerracottaPrimary else inkColor.copy(alpha = 0.16f)
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = null,
                            tint = if (isPickingAnchorOnCanvas) TerracottaPrimary else InkMuted,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .size(16.dp)
                        )
                    }
                }
            }

            // Frameless in-place per-line editor positioned right on the canvas with unified layout spec & focused card surface in compact/landscape IME mode
            Box(
                modifier = Modifier
                    .widthIn(min = minEditorWidthDp, max = maxEditorWidthDp)
                    .heightIn(max = maxEditorHeightDp)
                    .then(
                        if (isCompactFocused) {
                            Modifier.shadow(8.dp, RoundedCornerShape(boxCornerRadius))
                        } else {
                            Modifier
                        }
                    )
                    .background(editorSurfaceColor, RoundedCornerShape(boxCornerRadius))
                    .border(
                        width = 1.dp,
                        color = inkColor.copy(alpha = if (isCompactFocused) 0.30f else 0.22f),
                        shape = RoundedCornerShape(boxCornerRadius)
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = boxPadX, vertical = boxPadY)
                    .testTag("inline_note_editor_block")
            ) {
                val nonBlankEditableCount = editableRows.count { !PaperNoteLayoutSpec.isBlankRow(it) }
                val canReorder = nonBlankEditableCount > 1
                val editableRowBounds = remember(editableRows) {
                    computeNoteNonBlankRowBounds(editableRows)
                }
                val moveUpActionLabel = if (canReorder) stringResource(R.string.cd_canvas_note_move_up) else ""
                val moveDownActionLabel = if (canReorder) stringResource(R.string.cd_canvas_note_move_down) else ""
                val dragReorderDesc = if (canReorder) stringResource(R.string.cd_canvas_note_drag_reorder) else ""
                val rowSpacingPx = layoutSpec.checklistRowSpacingPx.coerceAtLeast(layoutSpec.bulletRowSpacingPx)
                val dragHandleReserveDp = if (canReorder) 28.dp else 0.dp
                val fallbackRowHeightPx = (layoutSpec.effectiveFontSizePx * layoutSpec.composeLineHeightMultiplier)
                    .coerceAtLeast(24f)
                val liftShadowPx = with(density) { 8.dp.toPx() }
                val reorderSurfaceStyle = resolveNoteReorderSurfaceStyle(
                    bgTintArgb = bgTintArgb,
                    inkColorArgb = readableInkColorArgb
                )
                val isSinglePlainRow = editableRows.size == 1 && !PaperNoteListEditorModel.isListStyle(editableRows.first().style)

                Column {
                    editableRows.forEachIndexed { rowIndex, row ->
                        key(row.id) {
                            val isBlankRow = PaperNoteLayoutSpec.isBlankRow(row)
                            val rowSpacingAfterPx = PaperNoteLayoutSpec.rowSpacingAfterPx(
                                style = row.style,
                                scale = layoutSpec.scale,
                                isBlankLine = isBlankRow,
                                isLastLine = rowIndex == editableRows.lastIndex
                            )
                            val rowSpacingAfterDp = with(density) { rowSpacingAfterPx.toDp() }
                            val rowFocusRequester = remember(row.id) {
                                rowFocusRequesters.getOrPut(row.id) { FocusRequester() }
                            }
                            val fieldValue = reconcileListRowTextFieldValue(
                                cached = rowFieldValues[row.id],
                                rowText = row.text
                            )
                            val rowLayoutSpec = PaperNoteLayoutSpec.compute(
                                blockStyle = row.style,
                                baseFontSizeSp = fontSize,
                                canvasWidthPx = scaledCanvasWidthPx,
                                anchorNormX = anchorNormX
                            )
                            val rowEffectiveFontSize = with(density) { rowLayoutSpec.effectiveFontSizePx.toSp() }
                            val rowMaxTextWidthDp = with(density) { rowLayoutSpec.maxTextWidthPx.toDp() }
                            val rowPitchPx = rowLayoutSpec.effectiveFontSizePx * rowLayoutSpec.composeLineHeightMultiplier + rowSpacingAfterPx
                            val isChecklistRow = row.style == NoteBlockStyle.CHECKLIST
                            val isBulletRow = row.style == NoteBlockStyle.BULLET
                            val isHeadingRow = row.style == NoteBlockStyle.HEADING
                            val prefixGapDp = with(density) {
                                when (row.style) {
                                    NoteBlockStyle.CHECKLIST -> rowLayoutSpec.checklistPrefixGapPx.toDp()
                                    NoteBlockStyle.BULLET -> rowLayoutSpec.bulletPrefixGapPx.toDp()
                                    else -> 0.dp
                                }
                            }
                            val indicatorTopOffsetDp = with(density) { rowLayoutSpec.indicatorTopOffsetPx.toDp() }
                            val circleDiameterPx = rowLayoutSpec.checklistCircleDiameterPx
                            val circleSizeDp = with(density) { circleDiameterPx.toDp() }
                            val circleStrokeWidthDp = with(density) { rowLayoutSpec.checklistCircleStrokeWidthPx.toDp() }
                            val dotSizeDp = with(density) { rowLayoutSpec.bulletDotDiameterPx.toDp() }
                            val rowFieldMaxWidthDp = maxOf(
                                60.dp,
                                minOf(
                                    rowMaxTextWidthDp - dragHandleReserveDp,
                                    maxEditorWidthDp - boxPadX * 2 - with(density) { rowLayoutSpec.leadingDecorationWidthPx.toDp() } - dragHandleReserveDp
                                )
                            )
                            LocalHudRecompositionTracker.current?.let { it("InlineNoteEditorRow_${row.id}") }
                            val isRowDragging = draggingRowId == row.id
                            val isRowSwiping = swipingRowId == row.id && !isRowDragging
                            val inputTestTag = if (isSinglePlainRow) {
                                "inline_note_text_input"
                            } else {
                                "inline_note_row_input_$rowIndex"
                            }

                            Column(
                                modifier = Modifier
                                    .zIndex(if (isRowDragging) 1f else 0f)
                                    .onSizeChanged { rowHeightsPx[row.id] = it.height }
                                    .pointerInput(row.id) {
                                        val maxInlineRowSwipePreviewPx = rowSwipeThresholdPx * 1.25f
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            if (currentDraggingRowId != null) return@awaitEachGesture
                                            val initialTfv = currentRowFieldValues[row.id]
                                            if (initialTfv != null && (!initialTfv.selection.collapsed || initialTfv.composition != null)) {
                                                return@awaitEachGesture
                                            }
                                            val downPos = down.position
                                            val downTime = down.uptimeMillis
                                            val touchSlop = viewConfiguration.touchSlop
                                            val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
                                            var lastPos = downPos
                                            var lastTime = downTime
                                            var movedPastSlop = false
                                            var horizontalLocked = false
                                            var swipeAborted = false
                                            var wasConsumedByChild = false
                                            var exceededLongPressBeforeMove = false

                                            try {
                                                while (true) {
                                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                    if (change.isConsumed) {
                                                        wasConsumedByChild = true
                                                        break
                                                    }
                                                    if (!change.pressed) {
                                                        lastPos = change.position
                                                        lastTime = change.uptimeMillis
                                                        break
                                                    }
                                                    lastPos = change.position
                                                    lastTime = change.uptimeMillis
                                                    val dx = lastPos.x - downPos.x
                                                    val dy = lastPos.y - downPos.y
                                                    if (!movedPastSlop) {
                                                        if (lastTime - downTime >= longPressTimeoutMs) {
                                                            exceededLongPressBeforeMove = true
                                                            break
                                                        }
                                                        if (hypot(dx, dy) > touchSlop) {
                                                            movedPastSlop = true
                                                            if (abs(dx) > abs(dy) * 1.5f) {
                                                                horizontalLocked = true
                                                                swipingRowId = row.id
                                                            } else {
                                                                break
                                                            }
                                                        }
                                                    }
                                                    if (horizontalLocked) {
                                                        val deviatedVertically = abs(dy) > touchSlop && abs(dx) <= abs(dy) * 1.2f
                                                        if (lastTime - downTime > 500L || deviatedVertically) {
                                                            swipeAborted = true
                                                            if (swipingRowId == row.id) {
                                                                swipingRowId = null
                                                                swipingRowPreviewDx = 0f
                                                            }
                                                            break
                                                        }
                                                        change.consume()
                                                        swipingRowPreviewDx = computeDampedRowSwipePreviewDx(
                                                            rawDxPx = dx,
                                                            maxPreviewPx = maxInlineRowSwipePreviewPx
                                                        )
                                                    }
                                                }

                                                if (swipingRowId == row.id) {
                                                    swipingRowId = null
                                                    swipingRowPreviewDx = 0f
                                                }

                                                val latestTfv = currentRowFieldValues[row.id]
                                                val totalDx = lastPos.x - downPos.x
                                                val totalDy = lastPos.y - downPos.y
                                                val elapsed = (lastTime - downTime).coerceAtLeast(0L)
                                                if (!swipeAborted && shouldTriggerInlineRowStyleSwipe(
                                                        totalDx = totalDx,
                                                        totalDy = totalDy,
                                                        elapsedMs = elapsed,
                                                        swipeThresholdPx = rowSwipeThresholdPx,
                                                        wasConsumedByChild = wasConsumedByChild || exceededLongPressBeforeMove,
                                                        hasActiveSelection = latestTfv != null && !latestTfv.selection.collapsed,
                                                        hasActiveComposition = latestTfv?.composition != null,
                                                        isRowDragActive = currentDraggingRowId != null
                                                    )
                                                ) {
                                                    val rowsSnapshot = currentEditableRows
                                                    val targetIdx = rowsSnapshot.indexOfFirst { it.id == row.id }
                                                    if (targetIdx in rowsSnapshot.indices) {
                                                        val updatedRows = PaperNoteListEditorModel.applyRowHorizontalSwipe(
                                                            rows = rowsSnapshot,
                                                            rowIndex = targetIdx,
                                                            swipeRight = totalDx > 0f
                                                        )
                                                        if (updatedRows !== rowsSnapshot) {
                                                            editableRows = updatedRows
                                                            focusedRowId = row.id
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        }
                                                    }
                                                }
                                            } finally {
                                                if (swipingRowId == row.id) {
                                                    swipingRowId = null
                                                    swipingRowPreviewDx = 0f
                                                }
                                            }
                                        }
                                    }
                                    .graphicsLayer {
                                        if (isRowDragging) {
                                            translationY = rowDragOffsetY
                                            scaleX = 1.02f
                                            scaleY = 1.02f
                                            shadowElevation = liftShadowPx
                                            shape = RoundedCornerShape(8.dp)
                                            clip = false
                                        } else if (isRowSwiping) {
                                            translationX = swipingRowPreviewDx
                                        }
                                    }
                                    .then(
                                        if (isRowDragging) {
                                            Modifier
                                                .background(reorderSurfaceStyle.surfaceColor, RoundedCornerShape(8.dp))
                                                .border(1.dp, reorderSurfaceStyle.borderColor, RoundedCornerShape(8.dp))
                                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .testTag("inline_note_row_container_$rowIndex")
                            ) {
                                NoteRowDragInsertionIndicatorSlot(
                                    isRowDragging = isRowDragging,
                                    canShow = rowIndex > 0,
                                    expectedDirection = NoteRowDragDirection.UP,
                                    dragDirectionProvider = { rowDragDirectionState.value },
                                    bottomPadding = 3.dp,
                                    testTag = "inline_note_drag_insertion_indicator"
                                )
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(prefixGapDp)
                                ) {
                                    if (isChecklistRow) {
                                        val rowDesc = if (row.checked) {
                                            if (row.text.isNotBlank()) {
                                                stringResource(R.string.cd_canvas_checklist_checked_with_text, row.text)
                                            } else {
                                                stringResource(R.string.cd_canvas_checklist_checked)
                                            }
                                        } else {
                                            if (row.text.isNotBlank()) {
                                                stringResource(R.string.cd_canvas_checklist_unchecked_with_text, row.text)
                                            } else {
                                                stringResource(R.string.cd_canvas_checklist_unchecked)
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .padding(top = indicatorTopOffsetDp)
                                                .layout { measurable, _ ->
                                                    val visualPx = circleDiameterPx.roundToInt().coerceAtLeast(1)
                                                    val maxNonOverlappingH = if (editableRows.size > 1) {
                                                        rowPitchPx.roundToInt().coerceAtLeast(visualPx)
                                                    } else {
                                                        48.dp.roundToPx()
                                                    }
                                                    val hitWPx = maxOf(visualPx, 48.dp.roundToPx())
                                                    val hitHPx = minOf(48.dp.roundToPx(), maxNonOverlappingH).coerceAtLeast(visualPx)
                                                    val placeable = measurable.measure(Constraints.fixed(hitWPx, hitHPx))
                                                    layout(visualPx, visualPx) {
                                                        placeable.place(
                                                            x = (visualPx - hitWPx) / 2,
                                                            y = (visualPx - hitHPx) / 2
                                                        )
                                                    }
                                                }
                                                .clip(CircleShape)
                                                .toggleable(
                                                    value = row.checked,
                                                    role = Role.Checkbox,
                                                    onValueChange = {
                                                        editableRows = PaperNoteListEditorModel.toggleRowChecked(
                                                            editableRows,
                                                            rowIndex
                                                        )
                                                    }
                                                )
                                                .semantics {
                                                    toggleableState = ToggleableState(row.checked)
                                                    contentDescription = rowDesc
                                                }
                                                .testTag("inline_editor_checklist_toggle_$rowIndex"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(circleSizeDp)
                                                    .clip(CircleShape)
                                                    .background(if (row.checked) TerracottaPrimary else Color.Transparent)
                                                    .border(
                                                        width = if (row.checked) 0.dp else circleStrokeWidthDp,
                                                        color = if (row.checked) Color.Transparent else inkColor.copy(alpha = 0.65f),
                                                        shape = CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (row.checked) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(circleSizeDp * 0.66f)
                                                    )
                                                }
                                            }
                                        }
                                    } else if (isBulletRow) {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = indicatorTopOffsetDp)
                                                .size(dotSizeDp)
                                                .clip(CircleShape)
                                                .background(inkColor.copy(alpha = 0.88f))
                                        )
                                    }

                                    BasicTextField(
                                        value = fieldValue,
                                        onValueChange = { nextTfv ->
                                            if (nextTfv.composition != null) {
                                                rowFieldValues = rowFieldValues + (row.id to nextTfv)
                                                if (nextTfv.text != row.text) {
                                                    editableRows = editableRows.toMutableList().also { list ->
                                                        if (rowIndex in list.indices) {
                                                            list[rowIndex] = list[rowIndex].copy(text = nextTfv.text)
                                                        }
                                                    }
                                                }
                                                return@BasicTextField
                                            }
                                            val containsLineBreak = nextTfv.text.contains('\n') || nextTfv.text.contains('\r')
                                            if (!containsLineBreak) {
                                                rowFieldValues = rowFieldValues + (row.id to nextTfv)
                                            }
                                            if (nextTfv.text != row.text) {
                                                val result = PaperNoteListEditorModel.applyMixedRowTextChange(
                                                    rows = editableRows,
                                                    rowIndex = rowIndex,
                                                    newText = nextTfv.text,
                                                    allocateRowId = ::allocateRowId
                                                )
                                                applyMixedEditResult(result)
                                            }
                                        },
                                        textStyle = TextStyle(
                                            color = if (isChecklistRow && row.checked) checkedInkColor else inkColor,
                                            fontFamily = fontFamily,
                                            fontWeight = if (isHeadingRow) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = rowEffectiveFontSize,
                                            letterSpacing = if (isHeadingRow) (-0.3).sp else 0.sp,
                                            lineHeight = rowEffectiveFontSize * rowLayoutSpec.composeLineHeightMultiplier,
                                            textDecoration = if (isChecklistRow && row.checked) {
                                                TextDecoration.LineThrough
                                            } else {
                                                TextDecoration.None
                                            }
                                        ),
                                        cursorBrush = SolidColor(TerracottaPrimary),
                                        decorationBox = { innerTextField ->
                                            Box {
                                                if (row.text.isEmpty() && rowIndex == 0 && editableRows.size == 1) {
                                                    Text(
                                                        text = placeholderText,
                                                        color = inkColor.copy(alpha = 0.42f),
                                                        fontFamily = fontFamily,
                                                        fontWeight = if (isHeadingRow) FontWeight.Bold else FontWeight.Normal,
                                                        fontSize = rowEffectiveFontSize,
                                                        lineHeight = rowEffectiveFontSize * rowLayoutSpec.composeLineHeightMultiplier
                                                    )
                                                }
                                                innerTextField()
                                            }
                                        },
                                        modifier = Modifier
                                            .then(if (isSinglePlainRow) Modifier.fillMaxWidth() else Modifier)
                                            .widthIn(min = 60.dp, max = rowFieldMaxWidthDp)
                                            .focusRequester(rowFocusRequester)
                                            .onFocusChanged { focusState ->
                                                if (focusState.isFocused) {
                                                    focusedRowId = row.id
                                                }
                                            }
                                            .onPreviewKeyEvent { keyEvent ->
                                                if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Backspace) {
                                                    val currentTfv = reconcileListRowTextFieldValue(
                                                        cached = rowFieldValues[row.id],
                                                        rowText = row.text
                                                    )
                                                    val currentSel = currentTfv.selection
                                                    if (currentTfv.composition == null && currentSel.collapsed && currentSel.start == 0) {
                                                        val result = PaperNoteListEditorModel.handleMixedBackspaceAtRowStart(
                                                            rows = editableRows,
                                                            rowIndex = rowIndex
                                                        )
                                                        if (result.rows != editableRows || result.focusedRowIndex != rowIndex) {
                                                            applyMixedEditResult(result)
                                                            return@onPreviewKeyEvent true
                                                        }
                                                    }
                                                }
                                                false
                                            }
                                            .testTag(inputTestTag)
                                    )

                                    if (canReorder && !isBlankRow) {
                                        val hasNonBlankAbove = editableRowBounds.hasNonBlankAbove(rowIndex)
                                        val hasNonBlankBelow = editableRowBounds.hasNonBlankBelow(rowIndex)
                                        val handleReorderActions = buildNoteRowReorderActions(
                                            canMoveUp = hasNonBlankAbove,
                                            canMoveDown = hasNonBlankBelow,
                                            moveUpLabel = moveUpActionLabel,
                                            moveDownLabel = moveDownActionLabel,
                                            onMoveUp = {
                                                val currentIdx = editableRows.indexOfFirst { it.id == row.id }
                                                if (currentIdx > 0) {
                                                    editableRows = PaperNoteListEditorModel.moveRowPreservingBlankPositions(
                                                        rows = editableRows,
                                                        fromIndex = currentIdx,
                                                        nonBlankStepDelta = -1
                                                    )
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    true
                                                } else {
                                                    false
                                                }
                                            },
                                            onMoveDown = {
                                                val currentIdx = editableRows.indexOfFirst { it.id == row.id }
                                                if (currentIdx in 0 until editableRows.lastIndex) {
                                                    editableRows = PaperNoteListEditorModel.moveRowPreservingBlankPositions(
                                                        rows = editableRows,
                                                        fromIndex = currentIdx,
                                                        nonBlankStepDelta = 1
                                                    )
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                        )
                                        Box(
                                            modifier = Modifier
                                                .layout { measurable, _ ->
                                                    val visualPx = 24.dp.roundToPx().coerceAtLeast(1)
                                                    val maxNonOverlappingH = if (editableRows.size > 1) {
                                                        val currentRowPitchPx = (rowHeightsPx[row.id]?.takeIf { it > 0 }?.toFloat() ?: fallbackRowHeightPx) + rowSpacingAfterPx
                                                        val prevRowPitchPx = if (rowIndex > 0) {
                                                            val prevRow = editableRows[rowIndex - 1]
                                                            val prevSpacingPx = PaperNoteLayoutSpec.rowSpacingAfterPx(
                                                                style = prevRow.style,
                                                                scale = layoutSpec.scale,
                                                                isBlankLine = PaperNoteLayoutSpec.isBlankRow(prevRow),
                                                                isLastLine = false
                                                            )
                                                            (rowHeightsPx[prevRow.id]?.takeIf { it > 0 }?.toFloat() ?: fallbackRowHeightPx) + prevSpacingPx
                                                        } else {
                                                            currentRowPitchPx
                                                        }
                                                        minOf(rowPitchPx, currentRowPitchPx, prevRowPitchPx)
                                                            .roundToInt()
                                                            .coerceAtLeast(visualPx)
                                                    } else {
                                                        48.dp.roundToPx()
                                                    }
                                                    val hitWPx = maxOf(visualPx, 48.dp.roundToPx())
                                                    val hitHPx = minOf(48.dp.roundToPx(), maxNonOverlappingH).coerceAtLeast(visualPx)
                                                    val placeable = measurable.measure(Constraints.fixed(hitWPx, hitHPx))
                                                    layout(visualPx, visualPx) {
                                                        placeable.place(
                                                            x = (visualPx - hitWPx) / 2,
                                                            y = (visualPx - hitHPx) / 2
                                                        )
                                                    }
                                                }
                                                .pointerInput(row.id) {
                                                    detectVerticalDragGestures(
                                                        onDragStart = {
                                                            if (editableRows.count { !PaperNoteLayoutSpec.isBlankRow(it) } <= 1) return@detectVerticalDragGestures
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            preDragRows = editableRows
                                                            draggingRowId = row.id
                                                            rowDragOffsetY = 0f
                                                        },
                                                        onDragCancel = {
                                                            preDragRows?.let { editableRows = it }
                                                            draggingRowId = null
                                                            rowDragOffsetY = 0f
                                                            preDragRows = null
                                                        },
                                                        onDragEnd = {
                                                            draggingRowId = null
                                                            rowDragOffsetY = 0f
                                                            preDragRows = null
                                                        },
                                                        onVerticalDrag = { change, dragAmount ->
                                                            if (draggingRowId != row.id) return@detectVerticalDragGestures
                                                            change.consume()
                                                            val step = PaperNoteListEditorModel.resolveVerticalDragStep(
                                                                rows = editableRows,
                                                                draggingRowId = row.id,
                                                                dragOffsetY = rowDragOffsetY + dragAmount,
                                                                rowHeightsPx = rowHeightsPx,
                                                                rowSpacingPx = rowSpacingPx,
                                                                fallbackRowHeightPx = fallbackRowHeightPx,
                                                                spacingAfterProvider = { idx, r ->
                                                                    PaperNoteLayoutSpec.rowSpacingAfterPx(
                                                                        style = r.style,
                                                                        scale = layoutSpec.scale,
                                                                        isBlankLine = PaperNoteLayoutSpec.isBlankRow(r),
                                                                        isLastLine = idx == editableRows.lastIndex
                                                                    )
                                                                },
                                                                preserveBlankPositions = true
                                                            )
                                                            if (step.swapped) {
                                                                editableRows = step.rows
                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            }
                                                            rowDragOffsetY = step.adjustedDragOffsetY
                                                        }
                                                    )
                                                }
                                                .semantics {
                                                    contentDescription = dragReorderDesc
                                                    if (handleReorderActions.isNotEmpty()) {
                                                        customActions = handleReorderActions
                                                    }
                                                }
                                                .testTag("inline_note_row_drag_handle_$rowIndex"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DragIndicator,
                                                contentDescription = null,
                                                tint = if (isRowDragging) reorderSurfaceStyle.activeHandleTint else inkColor.copy(alpha = 0.38f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                NoteRowDragInsertionIndicatorSlot(
                                    isRowDragging = isRowDragging,
                                    canShow = rowIndex < editableRows.lastIndex,
                                    expectedDirection = NoteRowDragDirection.DOWN,
                                    dragDirectionProvider = { rowDragDirectionState.value },
                                    topPadding = 3.dp,
                                    testTag = "inline_note_drag_insertion_indicator"
                                )
                            }
                            if (rowSpacingAfterPx > 0f) {
                                Spacer(modifier = Modifier.height(rowSpacingAfterDp))
                            }
                        }
                    }
                }
            }
        }

        // Compact single-row keyboard-docked formatting bar (+ optional single-row sub-tray)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    val heightPx = coords.size.height.toFloat()
                    if (shouldUpdateMeasuredHeightPx(measuredBottomBarHeightPx, heightPx)) {
                        measuredBottomBarHeightPx = heightPx
                    }
                }
                .testTag("inline_note_bottom_bar_container")
                .navigationBarsPadding()
        ) {
            AnimatedVisibility(
                visible = activeTraySection != InlineNoteTraySection.NONE,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(90))
            ) {
                Surface(
                    color = StudioCardSurface.copy(alpha = 0.97f),
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    shadowElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    when (activeTraySection) {
                        InlineNoteTraySection.FONT -> {
                            HorizontalFadeScrollRow(
                                fadeColor = StudioCardSurface.copy(alpha = 0.97f),
                                horizontalSpacing = 6.dp,
                                startPadding = 12.dp,
                                endPadding = 24.dp,
                                verticalPadding = 8.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                NoteFontStyle.entries.forEach { option ->
                                    val selected = option == fontStyle
                                    Surface(
                                        onClick = { fontStyle = option },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) InkCharcoal else Color.White,
                                        border = BorderStroke(1.dp, if (selected) InkCharcoal else StudioTrayBorder),
                                        modifier = Modifier.testTag("inline_note_font_${option.name}")
                                    ) {
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) Color.White else InkCharcoal,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }

                        InlineNoteTraySection.SIZE -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (activeRowStyle == NoteBlockStyle.HEADING) {
                                        stringResource(
                                            R.string.canvas_note_heading_size_short,
                                            PaperNoteFormatter.effectiveFontSizeSp(fontSize, activeRowStyle).toInt()
                                        )
                                    } else {
                                        stringResource(R.string.canvas_note_font_size, fontSize.toInt())
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = InkMuted
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Slider(
                                    value = fontSize,
                                    onValueChange = { fontSize = it },
                                    valueRange = 14f..36f,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("inline_note_size_slider")
                                )
                            }
                        }

                        InlineNoteTraySection.COLOR -> {
                            HorizontalFadeScrollRow(
                                fadeColor = StudioCardSurface.copy(alpha = 0.97f),
                                horizontalSpacing = 8.dp,
                                startPadding = 12.dp,
                                endPadding = 24.dp,
                                verticalPadding = 8.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                colorOptions.forEach { argb ->
                                    val isColorSelected = argb == colorArgb
                                    Box(
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Color(argb))
                                            .border(
                                                width = if (isColorSelected) 2.5.dp else 1.dp,
                                                color = if (isColorSelected) TerracottaPrimary else StudioTrayBorder,
                                                shape = CircleShape
                                            )
                                            .clickable { colorArgb = argb }
                                            .semantics {
                                                selected = isColorSelected
                                                contentDescription = formatNoteTextColorDescription(argb)
                                            }
                                            .testTag("inline_note_color_${argb.toString(16)}")
                                    )
                                }
                            }
                        }

                        InlineNoteTraySection.BACKGROUND -> {
                            HorizontalFadeScrollRow(
                                fadeColor = StudioCardSurface.copy(alpha = 0.97f),
                                horizontalSpacing = 6.dp,
                                startPadding = 12.dp,
                                endPadding = 24.dp,
                                verticalPadding = 8.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                bgOptions.forEach { (tint, label) ->
                                    val selected = tint == bgTintArgb
                                    Surface(
                                        onClick = { bgTintArgb = tint },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (tint == 0x00000000L) Color.White else Color(tint),
                                        border = BorderStroke(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) TerracottaPrimary else StudioTrayBorder
                                        ),
                                        modifier = Modifier.testTag("inline_note_bg_${tint.toString(16)}")
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = InkCharcoal,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }

                        InlineNoteTraySection.NONE -> Unit
                    }
                }
            }

            Surface(
                color = StudioCardSurface.copy(alpha = 0.98f),
                border = BorderStroke(1.dp, StudioTrayBorder),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("inline_note_toolbar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HorizontalFadeScrollRow(
                        fadeColor = StudioCardSurface.copy(alpha = 0.98f),
                        horizontalSpacing = 4.dp,
                        startPadding = 2.dp,
                        endPadding = 20.dp,
                        verticalPadding = 0.dp,
                        fadeWidth = 22.dp,
                        startFadeTestTag = "inline_note_toolbar_scroll_fade_start",
                        endFadeTestTag = "inline_note_toolbar_scroll_fade_end",
                        modifier = Modifier.weight(1f)
                    ) {
                        // 4-state block style chips (applies to the active focused line)
                        NoteBlockStyle.entries.forEach { option ->
                            val selected = option == activeRowStyle
                            Surface(
                                onClick = { applyActiveRowStyle(option, withHaptic = true) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) TerracottaPrimary else Color.White,
                                border = BorderStroke(1.dp, if (selected) TerracottaPrimary else StudioTrayBorder),
                                modifier = Modifier.testTag("inline_note_style_${option.name}")
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) Color.White else InkCharcoal,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                                )
                            }
                        }

                        // Text color swatch toggle (kept next to block styles so it stays visible on narrow screens)
                        val colorOpen = activeTraySection == InlineNoteTraySection.COLOR
                        Surface(
                            onClick = {
                                activeTraySection = if (colorOpen) InlineNoteTraySection.NONE else InlineNoteTraySection.COLOR
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (colorOpen) InkCharcoal.copy(alpha = 0.08f) else Color.White,
                            border = BorderStroke(1.dp, if (colorOpen) TerracottaPrimary else StudioTrayBorder),
                            modifier = Modifier.testTag("inline_note_color_toggle")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(Color(colorArgb))
                                        .border(1.dp, StudioTrayBorder, CircleShape)
                                )
                            }
                        }

                        // Font selector toggle
                        val fontOpen = activeTraySection == InlineNoteTraySection.FONT
                        Surface(
                            onClick = {
                                activeTraySection = if (fontOpen) InlineNoteTraySection.NONE else InlineNoteTraySection.FONT
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (fontOpen) InkCharcoal else Color.White,
                            border = BorderStroke(1.dp, if (fontOpen) InkCharcoal else StudioTrayBorder),
                            modifier = Modifier.testTag("inline_note_font_toggle")
                        ) {
                            Text(
                                text = fontStyle.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (fontOpen) Color.White else InkCharcoal,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                            )
                        }

                        // Font size toggle
                        val sizeOpen = activeTraySection == InlineNoteTraySection.SIZE
                        Surface(
                            onClick = {
                                activeTraySection = if (sizeOpen) InlineNoteTraySection.NONE else InlineNoteTraySection.SIZE
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (sizeOpen) InkCharcoal else Color.White,
                            border = BorderStroke(1.dp, if (sizeOpen) InkCharcoal else StudioTrayBorder),
                            modifier = Modifier.testTag("inline_note_size_toggle")
                        ) {
                            Text(
                                text = "${PaperNoteFormatter.effectiveFontSizeSp(fontSize, activeRowStyle).toInt()}sp",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (sizeOpen) Color.White else InkCharcoal,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                            )
                        }

                        // Background tint toggle
                        val bgOpen = activeTraySection == InlineNoteTraySection.BACKGROUND
                        Surface(
                            onClick = {
                                activeTraySection = if (bgOpen) InlineNoteTraySection.NONE else InlineNoteTraySection.BACKGROUND
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (bgTintArgb == 0x00000000L) Color.White else Color(bgTintArgb),
                            border = BorderStroke(1.dp, if (bgOpen) TerracottaPrimary else StudioTrayBorder),
                            modifier = Modifier.testTag("inline_note_bg_toggle")
                        ) {
                            Text(
                                text = stringResource(R.string.canvas_bg_color_short),
                                style = MaterialTheme.typography.labelMedium,
                                color = InkCharcoal,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Pinned delete button (existing notes only)
                    if (onDelete != null) {
                        Surface(
                            onClick = onDelete,
                            shape = RoundedCornerShape(8.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("inline_note_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.cd_canvas_note_delete),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .padding(horizontal = 7.dp, vertical = 5.dp)
                                    .size(18.dp)
                            )
                        }
                    }

                    // Pinned done button
                    Surface(
                        onClick = { commitAndExit() },
                        shape = RoundedCornerShape(8.dp),
                        color = InkCharcoal,
                        modifier = Modifier.testTag("inline_note_done_button")
                    ) {
                        Text(
                            text = stringResource(R.string.common_done),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HorizontalFadeScrollRow(
    fadeColor: Color,
    horizontalSpacing: Dp,
    startPadding: Dp,
    endPadding: Dp,
    verticalPadding: Dp,
    modifier: Modifier = Modifier,
    fadeWidth: Dp = 18.dp,
    startFadeTestTag: String? = null,
    endFadeTestTag: String? = null,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    val scrollState = rememberScrollState()
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(
                    start = startPadding,
                    end = endPadding,
                    top = verticalPadding,
                    bottom = verticalPadding
                ),
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
        if (scrollState.canScrollBackward) {
            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(fadeWidth)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(fadeColor, Color.Transparent)
                            )
                        )
                        .then(if (startFadeTestTag != null) Modifier.testTag(startFadeTestTag) else Modifier)
                )
            }
        }
        if (scrollState.canScrollForward) {
            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = Alignment.CenterEnd
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(fadeWidth)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, fadeColor)
                            )
                        )
                        .then(if (endFadeTestTag != null) Modifier.testTag(endFadeTestTag) else Modifier)
                )
            }
        }
    }
}

@Composable
internal fun TextNoteEditorDialog(
    initial: CanvasTextNote?,
    defaultColorArgb: Long,
    onDismiss: () -> Unit,
    onSave: (String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit,
    onDelete: (() -> Unit)?,
    colorOptions: List<Long> = resolveNoteTextColorOptions(
        activePaletteIndex = 0,
        activeColorArgb = defaultColorArgb,
        favoriteColors = emptyList()
    )
) {
    var text by remember(initial?.id) { mutableStateOf(initial?.text ?: "") }
    var blockStyle by remember(initial?.id) {
        mutableStateOf(PaperNoteFormatter.resolveBlockStyle(initial?.blockStyle))
    }
    var style by remember(initial?.id) {
        mutableStateOf(
            NoteFontStyle.entries.firstOrNull { it.name == initial?.fontStyle } ?: NoteFontStyle.HANDWRITING
        )
    }
    var colorArgb by remember(initial?.id) { mutableStateOf(initial?.colorArgb ?: defaultColorArgb) }
    var fontSize by remember(initial?.id) { mutableFloatStateOf(initial?.fontSizeSp ?: 22f) }
    var bgTintArgb by remember(initial?.id) { mutableStateOf(initial?.backgroundTintArgb ?: 0x00000000L) }

    val maxBodyHeight = (LocalConfiguration.current.screenHeightDp * 0.46f).dp.coerceAtLeast(120.dp)

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .widthIn(max = 520.dp)
            .navigationBarsPadding()
            .imePadding()
            .testTag("text_note_editor_dialog"),
        containerColor = StudioCardSurface,
        title = {
            Text(
                if (initial == null) {
                    stringResource(R.string.action_add_text)
                } else {
                    stringResource(R.string.canvas_note_edit_title)
                },
                style = MaterialTheme.typography.headlineMedium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxBodyHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TextNoteEditorFields(
                    text = text,
                    onTextChange = { text = it },
                    blockStyle = blockStyle,
                    onBlockStyleChange = { nextOption ->
                        if (blockStyle != nextOption) {
                            text = PaperNoteFormatter.convertTextForBlockStyle(text, nextOption)
                            blockStyle = nextOption
                        }
                    },
                    style = style,
                    onStyleChange = { style = it },
                    colorArgb = colorArgb,
                    onColorChange = { colorArgb = it },
                    fontSize = fontSize,
                    onFontSizeChange = { fontSize = it },
                    bgTintArgb = bgTintArgb,
                    onBgTintChange = { bgTintArgb = it },
                    colorOptions = colorOptions
                )
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("note_delete_button")
                    ) {
                        Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("note_cancel_button")
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text, style, colorArgb, fontSize, bgTintArgb, blockStyle) },
                colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal),
                modifier = Modifier.testTag("note_save_button")
            ) {
                Text(stringResource(R.string.common_save))
            }
        }
    )
}

@Composable
internal fun TextNoteEditorBody(
    initial: CanvasTextNote?,
    defaultColorArgb: Long,
    onDismiss: () -> Unit,
    onSave: (String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit,
    onDelete: (() -> Unit)?,
    showInlineActions: Boolean = true,
    colorOptions: List<Long> = resolveNoteTextColorOptions(
        activePaletteIndex = 0,
        activeColorArgb = defaultColorArgb,
        favoriteColors = emptyList()
    )
) {
    var text by remember { mutableStateOf(initial?.text ?: "") }
    var blockStyle by remember {
        mutableStateOf(PaperNoteFormatter.resolveBlockStyle(initial?.blockStyle))
    }
    var style by remember {
        mutableStateOf(
            NoteFontStyle.entries.firstOrNull { it.name == initial?.fontStyle } ?: NoteFontStyle.HANDWRITING
        )
    }
    var colorArgb by remember { mutableStateOf(initial?.colorArgb ?: defaultColorArgb) }
    var fontSize by remember { mutableFloatStateOf(initial?.fontSizeSp ?: 22f) }
    var bgTintArgb by remember { mutableStateOf(initial?.backgroundTintArgb ?: 0x00000000L) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextNoteEditorFields(
            text = text,
            onTextChange = { text = it },
            blockStyle = blockStyle,
            onBlockStyleChange = { option ->
                if (blockStyle != option) {
                    text = PaperNoteFormatter.convertTextForBlockStyle(text, option)
                    blockStyle = option
                }
            },
            style = style,
            onStyleChange = { style = it },
            colorArgb = colorArgb,
            onColorChange = { colorArgb = it },
            fontSize = fontSize,
            onFontSizeChange = { fontSize = it },
            bgTintArgb = bgTintArgb,
            onBgTintChange = { bgTintArgb = it },
            colorOptions = colorOptions
        )

        if (showInlineActions) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onDelete != null) {
                    TextButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("note_delete_button")
                    ) {
                        Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("note_cancel_button")
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = { onSave(text, style, colorArgb, fontSize, bgTintArgb, blockStyle) },
                    colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal),
                    modifier = Modifier.testTag("note_save_button")
                ) {
                    Text(stringResource(R.string.common_save))
                }
            }
        }
    }
}

@Composable
private fun TextNoteEditorFields(
    text: String,
    onTextChange: (String) -> Unit,
    blockStyle: NoteBlockStyle,
    onBlockStyleChange: (NoteBlockStyle) -> Unit,
    style: NoteFontStyle,
    onStyleChange: (NoteFontStyle) -> Unit,
    colorArgb: Long,
    onColorChange: (Long) -> Unit,
    fontSize: Float,
    onFontSizeChange: (Float) -> Unit,
    bgTintArgb: Long,
    onBgTintChange: (Long) -> Unit,
    colorOptions: List<Long>
) {
    val bgOptions = listOf(
        0x00000000L to stringResource(R.string.canvas_note_bg_transparent),
        0xDDFBF3D5L to stringResource(R.string.canvas_note_bg_yellow_full),
        0xDDE8F0E6L to stringResource(R.string.canvas_note_bg_green_full),
        0xDDF7E4E0L to stringResource(R.string.canvas_note_bg_pink_full)
    )

    val placeholderText = when (blockStyle) {
        NoteBlockStyle.HEADING -> stringResource(R.string.canvas_note_placeholder_heading)
        NoteBlockStyle.BULLET -> stringResource(R.string.canvas_note_placeholder_bullet_dialog)
        NoteBlockStyle.CHECKLIST -> stringResource(R.string.canvas_note_placeholder_checklist_dialog)
        NoteBlockStyle.BODY -> stringResource(R.string.canvas_note_placeholder_body_dialog)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        NoteBlockStyle.entries.forEach { option ->
            val selected = option == blockStyle
            Surface(
                onClick = { onBlockStyleChange(option) },
                shape = RoundedCornerShape(10.dp),
                color = if (selected) TerracottaPrimary else Color.White,
                border = BorderStroke(1.dp, if (selected) TerracottaPrimary else StudioTrayBorder),
                modifier = Modifier
                    .weight(1f)
                    .testTag("note_block_style_${option.name}")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(vertical = 7.dp)
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) Color.White else InkCharcoal
                    )
                }
            }
        }
    }

    OutlinedTextField(
        value = text,
        onValueChange = onTextChange,
        placeholder = { Text(placeholderText) },
        minLines = if (blockStyle == NoteBlockStyle.CHECKLIST || blockStyle == NoteBlockStyle.BULLET) 3 else 2,
        maxLines = 6,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("note_text_input")
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        NoteFontStyle.entries.forEach { option ->
            val selected = option == style
            Surface(
                onClick = { onStyleChange(option) },
                shape = RoundedCornerShape(10.dp),
                color = if (selected) InkCharcoal else Color.White,
                border = BorderStroke(1.dp, if (selected) InkCharcoal else StudioTrayBorder)
            ) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) Color.White else InkCharcoal,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (blockStyle == NoteBlockStyle.HEADING) {
                stringResource(
                    R.string.canvas_note_heading_size_full,
                    PaperNoteFormatter.effectiveFontSizeSp(fontSize, blockStyle).toInt()
                )
            } else {
                stringResource(R.string.canvas_note_font_size, fontSize.toInt())
            },
            style = MaterialTheme.typography.labelMedium,
            color = InkMuted
        )
        Spacer(modifier = Modifier.width(8.dp))
        Slider(
            value = fontSize,
            onValueChange = onFontSizeChange,
            valueRange = 14f..36f,
            modifier = Modifier.weight(1f)
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        colorOptions.forEach { argb ->
            val isColorSelected = argb == colorArgb
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        width = if (isColorSelected) 2.5.dp else 1.dp,
                        color = if (isColorSelected) TerracottaPrimary else StudioTrayBorder,
                        shape = CircleShape
                    )
                    .clickable { onColorChange(argb) }
                    .semantics {
                        selected = isColorSelected
                        contentDescription = formatNoteTextColorDescription(argb)
                    }
                    .testTag("note_editor_color_${argb.toString(16)}")
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        bgOptions.forEach { (tint, label) ->
            val selected = tint == bgTintArgb
            Surface(
                onClick = { onBgTintChange(tint) },
                shape = RoundedCornerShape(10.dp),
                color = if (tint == 0x00000000L) Color.White else Color(tint),
                border = BorderStroke(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) TerracottaPrimary else StudioTrayBorder
                )
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = InkCharcoal,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }
    }
}
