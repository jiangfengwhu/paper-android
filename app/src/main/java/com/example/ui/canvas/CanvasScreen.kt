package com.example.ui.canvas

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ControlPointDuplicate
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import com.example.ui.ActivePageMetadata
import com.example.ui.CanvasToolState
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

/**
 * Builds the clip [Path] for [floating_text_notes_layer]:
 * - During pinch-out exit (< 0.995x), clips to the shrinking rounded paper sheet.
 * - When the circular loupe is active and no inline note editor is open, applies a reverse
 *   circular cutout ([PathOperation.Difference]) strictly synchronized with the loupe center
 *   and radius so unmagnified Compose notes never bleed over the loupe glass while the magnified
 *   vector notes render seamlessly inside [DrawingSurfaceView].
 * - Otherwise returns null so the caller uses [RectangleShape] with zero extra path overhead.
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
    if (size.width <= 0f || size.height <= 0f) return null
    val safeDensity = density.coerceAtLeast(1f)
    if (viewScale < 0.995f) {
        val pinchProgress = ((1f - viewScale) / 0.38f).coerceIn(0f, 1f)
        val cornerRadiusPx = 18f * safeDensity * pinchProgress * viewScale
        val left = viewOffsetX
        val top = viewOffsetY
        val right = left + size.width * viewScale
        val bottom = top + size.height * viewScale
        return Path().apply {
            addRoundRect(
                RoundRect(
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                )
            )
        }
    }
    if (!loupeCutoutActive) return null
    val baseRadius = if (loupeRadiusPx > 0f) {
        loupeRadiusPx
    } else {
        CanvasZoomMath.computeLoupeRadiusPx(size.width, size.height, safeDensity)
    }
    val cutoutRadius = baseRadius + LOUPE_CUTOUT_RIM_PAD_DP * safeDensity
    val cx = loupeCenterXNorm * size.width
    val cy = loupeCenterYNorm * size.height
    val outerPath = Path().apply {
        addRect(Rect(0f, 0f, size.width, size.height))
    }
    val holePath = Path().apply {
        addOval(
            Rect(
                left = cx - cutoutRadius,
                top = cy - cutoutRadius,
                right = cx + cutoutRadius,
                bottom = cy + cutoutRadius
            )
        )
    }
    return Path().apply {
        op(outerPath, holePath, PathOperation.Difference)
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
    onCopyLassoToClipboard: (() -> Unit)? = null,
    onPasteLassoFromClipboard: (() -> Unit)? = null,
    onLassoPolygonCommitted: ((List<StrokePoint>, Float, Float) -> Unit)? = null,
    onTapStampLassoAt: ((Float, Float) -> Unit)? = null,
    onPinchExitStart: (() -> Unit)? = null,
    onPinchExitUpdate: ((scale: Float, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onPinchExitEnd: ((committed: Boolean, finalScale: Float, releaseZoomVelocity: Float) -> Unit)? = null,
    onCanvasAspectRatioChanged: ((Float) -> Unit)? = null,
    isPageLoading: Boolean = false,
    preferencesRepository: PreferencesRepository? = null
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
        onCopyLassoToClipboard = onCopyLassoToClipboard,
        onPasteLassoFromClipboard = onPasteLassoFromClipboard,
        onLassoPolygonCommitted = onLassoPolygonCommitted,
        onTapStampLassoAt = onTapStampLassoAt,
        onPinchExitStart = onPinchExitStart,
        onPinchExitUpdate = onPinchExitUpdate,
        onPinchExitEnd = onPinchExitEnd,
        onCanvasAspectRatioChanged = onCanvasAspectRatioChanged,
        isPageLoading = isPageLoading,
        preferencesRepository = preferencesRepository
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
    onCopyLassoToClipboard: (() -> Unit)? = null,
    onPasteLassoFromClipboard: (() -> Unit)? = null,
    onLassoPolygonCommitted: ((List<StrokePoint>, Float, Float) -> Unit)? = null,
    onTapStampLassoAt: ((Float, Float) -> Unit)? = null,
    onPinchExitStart: (() -> Unit)? = null,
    onPinchExitUpdate: ((scale: Float, offsetX: Float, offsetY: Float) -> Unit)? = null,
    onPinchExitEnd: ((committed: Boolean, finalScale: Float, releaseZoomVelocity: Float) -> Unit)? = null,
    onCanvasAspectRatioChanged: ((Float) -> Unit)? = null,
    isPageLoading: Boolean = false,
    preferencesRepository: PreferencesRepository? = null
) {
    val pageId = pageMetadata?.id
    val context = LocalContext.current
    val canvasCoroutineScope = rememberCoroutineScope()
    val fallbackPrefsRepository = remember(context) { PreferencesRepository(context) }
    val activePrefsRepository = preferencesRepository ?: fallbackPrefsRepository
    val gestureHintController = remember(activePrefsRepository) { ContextualGestureHintController() }
    val latestRewindGestureEnabled by rememberUpdatedState(settings.rewindGestureEnabled)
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
    var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var editingNote by remember { mutableStateOf<CanvasTextNote?>(null) }
    var showNewNoteDialog by remember { mutableStateOf(false) }
    var isPhotoEditMode by remember { mutableStateOf(false) }
    var selectedPhotoId by remember { mutableStateOf<String?>(null) }
    var previewPhotoOverride by remember(pageId) { mutableStateOf<CollagePhotoItem?>(null) }
    var knownPhotoIds by remember(pageId) { mutableStateOf<Set<String>>(emptySet()) }
    var hasSyncedInitialPhotos by remember(pageId) { mutableStateOf(false) }
    var isEyedropperActive by remember { mutableStateOf(false) }
    var isQuickEyedropperActive by remember { mutableStateOf(false) }
    var isLoupeActive by remember { mutableStateOf(false) }
    var loupeMagnification by remember { mutableFloatStateOf(CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION) }
    var rewindDialAngleDeg by remember { mutableFloatStateOf(0f) }
    var isRewindActive by remember { mutableStateOf(false) }
    var isRewindingBack by remember { mutableStateOf(true) }
    var rewindBoundaryState by remember { mutableStateOf(RewindBoundaryState.NONE) }
    var isLivePinchExiting by remember(pageId) { mutableStateOf(false) }

    fun enterPhotoEditMode(targetPhotoId: String? = null) {
        if (content.photos.isEmpty()) return
        if (toolState.hasLassoSelection) {
            onLassoSelectionChanged(emptySet())
        }
        isEyedropperActive = false
        isLoupeActive = false
        isPhotoEditMode = true
        selectedPhotoId = targetPhotoId ?: selectedPhotoId ?: content.photos.lastOrNull()?.id
    }

    fun exitPhotoEditMode() {
        isPhotoEditMode = false
        selectedPhotoId = null
        previewPhotoOverride = null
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
        if (toolState.showColorMixer) {
            onSetColorMixerVisible(false)
        } else if (isEyedropperActive) {
            isEyedropperActive = false
        } else if (isLoupeActive) {
            isLoupeActive = false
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

    val drawingSurfaceViewRef = remember { arrayOfNulls<DrawingSurfaceView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            drawingSurfaceViewRef[0] = null
        }
    }

    LaunchedEffect(pageId) {
        drawingSurfaceViewRef[0]?.resetViewport()
        viewportState.reset()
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

    LaunchedEffect(isPhotoEditMode) {
        if (!isPhotoEditMode) {
            previewPhotoOverride = null
        }
    }

    LaunchedEffect(toolState.selectedLassoStrokeIds, toolState.selectedLassoPhotoIds) {
        if (toolState.hasLassoSelection) {
            if (isPhotoEditMode) {
                exitPhotoEditMode()
            }
            if (isEyedropperActive) {
                isEyedropperActive = false
            }
        }
    }

    LaunchedEffect(pageId, isPageLoading, content.photos) {
        val currentIds = content.photos.map { it.id }.toSet()
        if (previewPhotoOverride != null && previewPhotoOverride?.id !in currentIds) {
            previewPhotoOverride = null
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
            if (content.photos.isEmpty()) {
                exitPhotoEditMode()
            } else if (selectedPhotoId != null && selectedPhotoId !in currentIds) {
                selectedPhotoId = content.photos.lastOrNull()?.id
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

    val displayPhotos = remember(content.photos, previewPhotoOverride) {
        val preview = previewPhotoOverride
        if (preview == null) {
            content.photos
        } else {
            content.photos.map { if (it.id == preview.id) preview else it }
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

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAddCollagePhoto(uri)
    }

    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val path = pendingCameraFilePath
        pendingCameraFilePath = null
        val restored = if (success) restorePendingCameraCapture(context, path) else null
        if (restored != null) {
            val (capturedFile, captureUri) = restored
            if (onAddCameraPhoto != null) {
                onAddCameraPhoto(captureUri) { deleteCameraTempFileQuietly(capturedFile) }
            } else {
                // Do not synchronously delete here: onAddCollagePhoto may import asynchronously.
                onAddCollagePhoto(captureUri)
            }
        } else {
            deleteCameraTempFileQuietly(path?.let { File(it) })
            notifyUser("已取消拍照")
        }
    }

    fun launchGalleryPicker() {
        runCatching {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }.onFailure {
            notifyUser("无法打开系统相册，请重试")
        }
    }

    fun launchCameraCapture() {
        if (!hasAvailableCameraApp(context)) {
            notifyUser("当前设备无可用相机应用")
            return
        }
        val createdFile = runCatching { createCameraTempPhotoFile(context) }.getOrNull()
        if (createdFile == null) {
            notifyUser("无法创建拍照临时文件，请检查存储空间")
            return
        }
        val captureUri = runCatching { createCameraCaptureUri(context, createdFile) }.getOrNull()
        if (captureUri == null) {
            deleteCameraTempFileQuietly(createdFile)
            notifyUser("无法初始化相机文件访问权限")
            return
        }
        pendingCameraFilePath = createdFile.absolutePath
        runCatching {
            cameraCaptureLauncher.launch(captureUri)
        }.onFailure { error ->
            pendingCameraFilePath = null
            deleteCameraTempFileQuietly(createdFile)
            val message = when (error) {
                is ActivityNotFoundException -> "当前设备无可用相机应用"
                is SecurityException -> "未获得相机权限，无法拍照"
                else -> "无法启动相机，请重试"
            }
            notifyUser(message)
        }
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
        val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
        val navigationBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
        val systemGestureBottomPx = WindowInsets.systemGestures.getBottom(density).toFloat()
        val bottomEdgeInsetPx = maxOf(navigationBarBottomPx, systemGestureBottomPx)
        val latestOnSetTrayExpanded by rememberUpdatedState(onSetTrayExpanded)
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
                        onStrokeCompleted(stroke)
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
                        onSelectColor(argb)
                    }
                    this.onQuickEyedropperActiveChanged = { active ->
                        isQuickEyedropperActive = active
                    }
                    this.onLassoSelectionChanged = { ids ->
                        if (ids.isNotEmpty()) {
                            exitPhotoEditMode()
                            isEyedropperActive = false
                        }
                        onLassoSelectionChanged(ids)
                    }
                    this.onLassoPolygonCommitted = onLassoPolygonCommitted?.let { handler ->
                        { polygon, wF, hF ->
                            exitPhotoEditMode()
                            isEyedropperActive = false
                            handler(polygon, wF, hF)
                        }
                    }
                    this.onLassoTapStampRequested = onTapStampLassoAt?.let { handler ->
                        { nx, ny ->
                            gestureHintController.onEditCompleted()
                            handler(nx, ny)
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
                }
            },
            update = { view ->
                view.updateState(
                    strokes = content.strokes,
                    photos = displayPhotos,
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
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { exitPhotoEditMode() }
                        )
                )

                content.photos.forEach { photo ->
                    PhotoEditSelectionOverlay(
                        item = photo,
                        isSelected = selectedPhotoId == photo.id,
                        containerWidthPx = containerWidthPx,
                        containerHeightPx = containerHeightPx,
                        viewportState = viewportState,
                        onSelect = { selectedPhotoId = photo.id },
                        onPreviewChange = { preview -> previewPhotoOverride = preview },
                        onUpdate = { updated ->
                            previewPhotoOverride = null
                            onUpdateCollagePhoto(updated)
                        }
                    )
                }

                val selectedDisplayPhoto = displayPhotos.firstOrNull { it.id == selectedPhotoId }
                if (selectedDisplayPhoto != null) {
                    val selectedIndex = displayPhotos.indexOfFirst { it.id == selectedDisplayPhoto.id }
                    val showLayerOrderControls = displayPhotos.size >= 2
                    val canBringToFront = showLayerOrderControls && selectedIndex in 0 until displayPhotos.lastIndex
                    val canSendToBack = showLayerOrderControls && selectedIndex > 0
                    PhotoEditFloatingCapsule(
                        item = selectedDisplayPhoto,
                        containerWidthPx = containerWidthPx,
                        containerHeightPx = containerHeightPx,
                        viewportState = viewportState,
                        showLayerOrderControls = showLayerOrderControls,
                        canBringToFront = canBringToFront,
                        canSendToBack = canSendToBack,
                        onBringToFront = {
                            previewPhotoOverride = null
                            onBringCollagePhotoToFront?.invoke(selectedDisplayPhoto.id)
                        },
                        onSendToBack = {
                            previewPhotoOverride = null
                            onSendCollagePhotoToBack?.invoke(selectedDisplayPhoto.id)
                        },
                        onCycleCropShape = {
                            val nextShape = when (selectedDisplayPhoto.cropShape) {
                                "RECT" -> "ROUNDED"
                                "ROUNDED" -> "FREEHAND_OVAL"
                                else -> "RECT"
                            }
                            previewPhotoOverride = null
                            onUpdateCollagePhoto(
                                selectedDisplayPhoto.copy(
                                    cropShape = nextShape,
                                    cropPolygon = null
                                )
                            )
                        },
                        onDelete = {
                            previewPhotoOverride = null
                            if (selectedPhotoId == selectedDisplayPhoto.id) selectedPhotoId = null
                            onDeleteCollagePhoto(selectedDisplayPhoto.id)
                        }
                    )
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
        // Left: `×` Close | Center: adaptive Zoom Reset Pill & Loupe Controls | Right: Loupe + `↶ ↷` Undo/Redo
        CanvasTopBar(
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

        // Unified Top-Center Floating Mode Arbitration (strictly at most one banner at top = 56.dp)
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
                .padding(top = 56.dp)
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
                            "快捷吸管取色中 · 拖动取色，松手应用"
                        } else {
                            "吸管取色中 · 在画布任意位置滑动取色"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                    if (isEyedropperActive) {
                        Text(
                            text = "取消",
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
                .padding(top = 56.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkCharcoal.copy(alpha = 0.84f),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = "智能规整 · ${toolState.smartShapeBanner.orEmpty()}",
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
            modifier = Modifier.align(Alignment.Center)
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

        // Lasso Selection Floating Action Pill (48dp accessible targets: Stamp, Copy, Delete, Done)
        AnimatedVisibility(
            visible = showLassoBanner,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = InkCharcoal.copy(alpha = 0.90f),
                shadowElevation = 8.dp,
                modifier = Modifier.testTag("lasso_action_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val strokeSelCount = toolState.selectedLassoStrokeIds.size
                    val photoSelCount = toolState.selectedLassoPhotoIds.size
                    val selectionLabel = when {
                        strokeSelCount > 0 && photoSelCount > 0 ->
                            "已圈选 $strokeSelCount 笔 · $photoSelCount 图"
                        photoSelCount > 0 ->
                            "已剪裁 $photoSelCount 张照片"
                        else ->
                            "已圈选 $strokeSelCount 笔"
                    }
                    Text(
                        text = selectionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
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
                            contentDescription = "盖章复制",
                            tint = Color(0xFFFFD6A5),
                            modifier = Modifier.size(19.dp)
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
                            contentDescription = "复制到剪贴板",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    val deleteContentDescription = when {
                        strokeSelCount > 0 && photoSelCount > 0 -> "删除所选内容"
                        photoSelCount > 0 -> "删除所选照片"
                        else -> "删除所选笔迹"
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
                            contentDescription = "完成选区",
                            tint = Color(0xFF9DE0AD),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }

        // Photo Edit Mode Floating Action Bar (always visible inside viewport even when photo fills page)
        val activeEditPhoto = displayPhotos.firstOrNull { it.id == selectedPhotoId }
            ?: displayPhotos.lastOrNull()
        val isActivePhotoFilled = activeEditPhoto != null &&
            CollagePhotoRenderer.isPhotoCoveringPage(
                item = activeEditPhoto,
                canvasWidth = containerWidthPx,
                canvasHeight = containerHeightPx
            )
        AnimatedVisibility(
            visible = showPhotoEditBanner,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 12.dp, end = 12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = InkCharcoal.copy(alpha = 0.92f),
                shadowElevation = 8.dp,
                modifier = Modifier.testTag("photo_edit_banner")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "照片编辑 · 拖动/双指缩放旋转",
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
                                    exitPhotoEditMode()
                                    gestureHintController.onEditCompleted()
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("photo_edit_done_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "完成照片编辑",
                                tint = Color(0xFF9DE0AD),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "完成",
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
                            PhotoEditActionChip(
                                icon = Icons.Rounded.Fullscreen,
                                label = "铺满页面",
                                highlighted = isActivePhotoFilled,
                                accent = TerracottaPrimary,
                                testTag = "photo_edit_fill_page_button",
                                onClick = {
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
                                label = "适应页面",
                                highlighted = false,
                                accent = Color.White,
                                testTag = "photo_edit_fit_page_button",
                                onClick = {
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
                                label = "旋转 90°",
                                highlighted = false,
                                accent = Color.White,
                                testTag = "photo_edit_rotate_button",
                                onClick = {
                                    selectedPhotoId = activeEditPhoto.id
                                    val nextRot = ((activeEditPhoto.rotationDeg + 90f) % 360f + 360f) % 360f
                                    onUpdateCollagePhoto(activeEditPhoto.copy(rotationDeg = nextRot))
                                }
                            )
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
                        fallbackPrefsRepository.addColorToCustomPalettePage(customPageIdx, argb)
                    }
                }
            },
            onReplaceCustomPaletteColor = { customPageIdx, slotIdx, argb ->
                val handler = onReplaceCustomPaletteColor
                if (handler != null) {
                    handler(customPageIdx, slotIdx, argb)
                } else {
                    canvasCoroutineScope.launch {
                        fallbackPrefsRepository.replaceCustomPaletteColor(customPageIdx, slotIdx, argb)
                    }
                }
            },
            onRemoveCustomPaletteColor = { customPageIdx, slotIdx ->
                val handler = onRemoveCustomPaletteColor
                if (handler != null) {
                    handler(customPageIdx, slotIdx)
                } else {
                    canvasCoroutineScope.launch {
                        fallbackPrefsRepository.removeCustomPaletteColor(customPageIdx, slotIdx)
                    }
                }
            },
            onCreateCustomPalettePage = {
                val handler = onCreateCustomPalettePage
                if (handler != null) {
                    handler()
                } else {
                    canvasCoroutineScope.launch {
                        val newCustomIdx = fallbackPrefsRepository.createCustomPalettePage()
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
                        val remaining = fallbackPrefsRepository.deleteCustomPalettePage(customPageIdx)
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
            modifier = Modifier
                .align(Alignment.BottomCenter)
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
            InlineCanvasTextNoteEditor(
                initial = current,
                defaultColorArgb = defaultInkColor,
                colorOptions = colorOptions,
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                viewportState = viewportState,
                paperBaseColorInt = basePaperInt,
                onDismiss = {
                    showNewNoteDialog = false
                    editingNote = null
                },
                onSave = { text, fontStyle, color, fontSize, bgTint, blockStyle ->
                    val normalized = PaperNoteFormatter.convertTextForBlockStyle(text, blockStyle)
                    if (current != null || normalized.isNotBlank()) {
                        if (onSaveTextNoteWithStyle != null) {
                            onSaveTextNoteWithStyle(
                                current?.id,
                                normalized,
                                fontStyle,
                                color,
                                fontSize,
                                bgTint,
                                blockStyle
                            )
                        } else {
                            onSaveTextNote(current?.id, normalized, fontStyle, color, fontSize, bgTint)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CanvasExportSheet(
    onDismiss: () -> Unit,
    onExportImage: (asPng: Boolean, transparentBackground: Boolean) -> Unit,
    canvasAspectRatio: Float? = null
) {
    var transparentBg by remember { mutableStateOf(false) }
    val (exportWidth, exportHeight) = remember(canvasAspectRatio) {
        ExportEngine.computeSinglePageExportSize(canvasAspectRatio)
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
            Text("导出当前高清画页", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
            Text(
                text = "$exportWidth × $exportHeight 高清分辨率输出",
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
                    Text("透明背景（仅 PNG）", style = MaterialTheme.typography.titleSmall)
                    Text("关闭则保留真实纸张底纹与肌理", style = MaterialTheme.typography.labelMedium, color = InkMuted)
                }
                Switch(checked = transparentBg, onCheckedChange = null)
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { onExportImage(true, transparentBg) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("canvas_export_png_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                ) {
                    Text("导出高清 PNG")
                }
                OutlinedButton(
                    onClick = { onExportImage(false, false) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("canvas_export_jpg_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("导出高清 JPG")
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun CanvasTopBar(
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
    onResetZoom: () -> Unit,
    onEnterPhotoEditMode: () -> Unit,
    onPasteLassoFromClipboard: (() -> Unit)? = null,
    onCycleLoupeMagnification: () -> Unit,
    onCloseLoupe: () -> Unit,
    onToggleLoupe: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPinchedOut by remember(viewportState) {
        derivedStateOf { viewportState.scale < 0.98f }
    }
    val shouldHideChrome = isDrawingActive || isNoteEditing || viewportState.isTransforming || isPinchedOut
    val topBarAlphaState = animateFloatAsState(
        targetValue = if (shouldHideChrome) 0f else 1f,
        animationSpec = tween(durationMillis = if (shouldHideChrome) 140 else 220),
        label = "paperChromeDissolve"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .graphicsLayer { alpha = topBarAlphaState.value },
        verticalAlignment = Alignment.CenterVertically,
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

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CanvasZoomResetPill(
                    viewportState = viewportState,
                    enabled = !shouldHideChrome,
                    chromeTint = chromeTint,
                    adaptiveBadgeBg = adaptiveBadgeBg,
                    adaptiveBadgeBorder = adaptiveBadgeBorder,
                    onReset = onResetZoom
                )

                AnimatedVisibility(
                    visible = hasPhotos && !isPhotoEditMode,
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
                            .clickable(enabled = !shouldHideChrome) {
                                onEnterPhotoEditMode()
                            }
                            .testTag("canvas_edit_photos_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = stringResource(R.string.cd_collage_photo),
                                tint = chromeTint.copy(alpha = 0.86f),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "编辑照片",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = chromeTint.copy(alpha = 0.90f)
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = lassoClipboardCount > 0 && !isPhotoEditMode && onPasteLassoFromClipboard != null,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150))
                ) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics(mergeDescendants = true) {
                                contentDescription = "粘贴剪贴板中的 ${lassoClipboardCount} 笔迹"
                            }
                            .clickable(
                                enabled = !shouldHideChrome,
                                role = Role.Button,
                                onClickLabel = "粘贴笔迹"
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
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = null,
                                    tint = TerracottaPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "粘贴",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = chromeTint.copy(alpha = 0.92f)
                                )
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
                            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 0.dp, bottom = 0.dp)
                        ) {
                            Text(
                                text = CanvasZoomMath.formatLoupeMagnification(loupeMagnification),
                                fontFamily = JetBrainsMonoFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = TerracottaPrimary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !shouldHideChrome) {
                                        onCycleLoupeMagnification()
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                    .testTag("loupe_magnification_button")
                            )
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .clickable(
                                        enabled = !shouldHideChrome,
                                        role = Role.Button,
                                        onClickLabel = "关闭放大镜"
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
                                        contentDescription = "关闭放大镜",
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
                        contentDescription = if (isLoupeActive) "关闭放大镜" else "开启放大镜",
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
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

private fun hasPhotoGeometryChanged(before: CollagePhotoItem, after: CollagePhotoItem): Boolean {
    return abs(before.centerX - after.centerX) > 1e-4f ||
        abs(before.centerY - after.centerY) > 1e-4f ||
        abs(before.widthNorm - after.widthNorm) > 1e-4f ||
        abs(before.rotationDeg - after.rotationDeg) > 1e-3f
}

@Composable
private fun PhotoEditSelectionOverlay(
    item: CollagePhotoItem,
    isSelected: Boolean,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportState: CanvasViewportState,
    onSelect: () -> Unit,
    onPreviewChange: (CollagePhotoItem?) -> Unit,
    onUpdate: (CollagePhotoItem) -> Unit
) {
    val viewScale = viewportState.scale
    val viewOffsetX = viewportState.offsetX
    val viewOffsetY = viewportState.offsetY
    var localCx by remember(item.id, item.centerX) { mutableFloatStateOf(item.centerX) }
    var localCy by remember(item.id, item.centerY) { mutableFloatStateOf(item.centerY) }
    var localWidth by remember(item.id, item.widthNorm) { mutableFloatStateOf(item.widthNorm) }
    var localRot by remember(item.id, item.rotationDeg) { mutableFloatStateOf(item.rotationDeg) }

    val latestItem by rememberUpdatedState(item)
    val latestIsSelected by rememberUpdatedState(isSelected)
    val latestContainerWidthPx by rememberUpdatedState(containerWidthPx)
    val latestContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val latestViewScale by rememberUpdatedState(viewScale)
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
    val transform = CollagePhotoRenderer.computeScreenTransform(
        item = previewItem,
        containerWidth = containerWidthPx,
        containerHeight = containerHeightPx,
        viewScale = viewScale,
        viewOffsetX = viewOffsetX,
        viewOffsetY = viewOffsetY
    )

    val shape = when {
        CollagePhotoRenderer.hasValidFreehandPolygon(item) -> GenericShape { size, _ ->
            val poly = item.cropPolygon.orEmpty()
            val borderPx = transform.borderPx
            val innerW = (size.width - borderPx * 2f).coerceAtLeast(1f)
            val innerH = (size.height - borderPx * 3f).coerceAtLeast(1f)
            var started = false
            for (pt in poly) {
                if (!pt.x.isFinite() || !pt.y.isFinite()) continue
                val px = borderPx + pt.x.coerceIn(0f, 1f) * innerW
                val py = borderPx + pt.y.coerceIn(0f, 1f) * innerH
                if (!started) {
                    moveTo(px, py)
                    started = true
                } else {
                    lineTo(px, py)
                }
            }
            if (started) close()
        }
        item.cropShape == "FREEHAND_OVAL" -> GenericShape { size, _ ->
            addOval(Rect(0f, 0f, size.width, size.height))
        }
        item.cropShape == "ROUNDED" -> RoundedCornerShape(with(density) { transform.cornerRadiusPx.toDp() })
        else -> RoundedCornerShape(with(density) { transform.cornerRadiusPx.toDp() })
    }

    Box(
        modifier = Modifier
            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
            .graphicsLayer {
                translationX = transform.leftPx
                translationY = transform.topPx
                rotationZ = transform.rotationDeg
                transformOrigin = TransformOrigin(transform.pivotFractionX, transform.pivotFractionY)
            }
            .size(
                width = with(density) { transform.widthPx.toDp() },
                height = with(density) { transform.heightPx.toDp() }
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

                            if (!pastTouchSlop) {
                                zoom *= zoomChange
                                rotation += rotationChange
                                pan += panChange

                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                val zoomMotion = abs(1f - zoom) * centroidSize
                                val rotationMotion = abs(rotation * PI.toFloat() * centroidSize / 180f)
                                val panMotion = pan.getDistance()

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
                                    val screenDx = panChange.x * cosR - panChange.y * sinR
                                    val screenDy = panChange.x * sinR + panChange.y * cosR
                                    val denomW = (latestContainerWidthPx * latestViewScale).coerceAtLeast(1f)
                                    val denomH = (latestContainerHeightPx * latestViewScale).coerceAtLeast(1f)
                                    val maxWidthNorm = CollagePhotoRenderer.computeMaxWidthNorm(
                                        photoAspectRatio = startItem.aspectRatio,
                                        canvasWidth = latestContainerWidthPx,
                                        canvasHeight = latestContainerHeightPx
                                    )
                                    currentWidth = (currentWidth * zoomChange).coerceIn(
                                        CollagePhotoRenderer.MIN_PHOTO_WIDTH_NORM,
                                        maxWidthNorm
                                    )
                                    val centerBounds = CollagePhotoRenderer.computeCenterBounds(
                                        widthNorm = currentWidth,
                                        photoAspectRatio = startItem.aspectRatio,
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

internal fun createCameraTempPhotoFile(context: Context): File {
    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
    return File(dir, "capture_${System.currentTimeMillis()}_${UUID.randomUUID()}.jpg")
}

internal fun createCameraCaptureUri(context: Context, tempFile: File): Uri {
    return FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        tempFile
    )
}

internal fun restorePendingCameraCapture(context: Context, filePath: String?): Pair<File, Uri>? {
    if (filePath.isNullOrBlank()) return null
    val file = File(filePath)
    if (!file.exists() || !file.isFile || file.length() <= 0L) return null
    val uri = runCatching { createCameraCaptureUri(context, file) }.getOrNull() ?: return null
    return file to uri
}

internal fun deleteCameraTempFileQuietly(file: File?) {
    if (file == null) return
    runCatching {
        if (file.exists()) {
            file.delete()
        }
    }
}

internal fun hasAvailableCameraApp(context: Context): Boolean {
    return runCatching {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        intent.resolveActivity(context.packageManager) != null
    }.getOrDefault(false)
}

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
                text = "插入照片",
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
                            contentDescription = "从相册选择",
                            tint = InkCharcoal,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "从相册选择",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = InkCharcoal
                            )
                            Text(
                                text = "从系统相册挑选图片",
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
                            contentDescription = "拍照插入",
                            tint = TerracottaPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "拍照插入",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = InkCharcoal
                            )
                            Text(
                                text = "调用系统相机即时拍摄",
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
                Text("取消", color = InkMuted)
            }
        }
    )
}

/**
 * Decoupled, non-clipped, zero-rotation floating action capsule anchored to the selected photo's
 * rotated screen-space AABB. Flips below the photo when top safe space is insufficient and clamps
 * strictly within the viewport safe bounds.
 */
@Composable
private fun PhotoEditFloatingCapsule(
    item: CollagePhotoItem,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportState: CanvasViewportState,
    showLayerOrderControls: Boolean,
    canBringToFront: Boolean,
    canSendToBack: Boolean,
    onBringToFront: () -> Unit,
    onSendToBack: () -> Unit,
    onCycleCropShape: () -> Unit,
    onDelete: () -> Unit
) {
    val viewScale = viewportState.scale
    val viewOffsetX = viewportState.offsetX
    val viewOffsetY = viewportState.offsetY
    val density = LocalDensity.current
    val fallbackCapsuleW = with(density) { (if (showLayerOrderControls) 192.dp else 96.dp).toPx() }
    val fallbackCapsuleH = with(density) { 48.dp.toPx() }
    var capsuleSize by remember { mutableStateOf(IntSize.Zero) }

    val capsuleW = if (capsuleSize.width > 0) capsuleSize.width.toFloat() else fallbackCapsuleW
    val capsuleH = if (capsuleSize.height > 0) capsuleSize.height.toFloat() else fallbackCapsuleH

    val bounds = CollagePhotoRenderer.computeScreenBounds(
        item = item,
        containerWidth = containerWidthPx,
        containerHeight = containerHeightPx,
        viewScale = viewScale,
        viewOffsetX = viewOffsetX,
        viewOffsetY = viewOffsetY
    )

    val horizontalMarginPx = with(density) { 12.dp.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }
    val topSafePx = with(density) { 148.dp.toPx() }
    val bottomSafeMarginPx = with(density) { 88.dp.toPx() }

    val maxX = (containerWidthPx - horizontalMarginPx - capsuleW).coerceAtLeast(horizontalMarginPx)
    val clampedX = (bounds.centerX - capsuleW * 0.5f).coerceIn(horizontalMarginPx, maxX)

    val maxY = (containerHeightPx - bottomSafeMarginPx - capsuleH).coerceAtLeast(topSafePx)
    val minY = topSafePx.coerceAtMost(maxY)
    val aboveY = bounds.topPx - capsuleH - gapPx
    val belowY = bounds.bottomPx + gapPx
    val preferredY = if (aboveY >= minY) aboveY else belowY
    val clampedY = preferredY.coerceIn(minY, maxY)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = InkCharcoal.copy(alpha = 0.88f),
        shadowElevation = 6.dp,
        modifier = Modifier
            .offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
            .onSizeChanged { capsuleSize = it }
            .testTag("photo_edit_capsule_${item.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showLayerOrderControls) {
                IconButton(
                    onClick = onBringToFront,
                    enabled = canBringToFront,
                    modifier = Modifier.testTag("photo_edit_bring_front_${item.id}")
                ) {
                    Icon(
                        Icons.Rounded.FlipToFront,
                        contentDescription = "置顶照片",
                        tint = if (canBringToFront) Color.White else Color.White.copy(alpha = 0.34f),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onSendToBack,
                    enabled = canSendToBack,
                    modifier = Modifier.testTag("photo_edit_send_back_${item.id}")
                ) {
                    Icon(
                        Icons.Rounded.FlipToBack,
                        contentDescription = "置底照片",
                        tint = if (canSendToBack) Color.White else Color.White.copy(alpha = 0.34f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = onCycleCropShape,
                modifier = Modifier.testTag("photo_edit_crop_${item.id}")
            ) {
                Icon(
                    Icons.Rounded.Crop,
                    contentDescription = "切换裁剪轮廓",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("photo_edit_delete_${item.id}")
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "删除照片",
                    tint = Color(0xFFFFA599),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

internal const val HIGH_CONTRAST_CHARCOAL_INK = 0xFF1E1E22L
private const val HIGH_CONTRAST_DARK_INK = 0xFF1F1C19L
internal const val HIGH_CONTRAST_LIGHT_INK = 0xFFFFFFFFL
internal const val HIGH_CONTRAST_IVORY_INK = 0xFFFAF6F0L

internal fun formatNoteTextColorDescription(argb: Long): String {
    val hex = String.format("#%06X", (argb and 0xFFFFFFL).toInt())
    val label = when (argb) {
        HIGH_CONTRAST_LIGHT_INK -> "纯白"
        HIGH_CONTRAST_IVORY_INK -> "象牙白"
        HIGH_CONTRAST_CHARCOAL_INK -> "深炭墨"
        HIGH_CONTRAST_DARK_INK -> "曜石墨"
        else -> "便签字色"
    }
    return "$label $hex"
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
): Long {
    val inkInt = activeColorArgb.toInt()
    val inkLuma = (0.299f * android.graphics.Color.red(inkInt) +
        0.587f * android.graphics.Color.green(inkInt) +
        0.114f * android.graphics.Color.blue(inkInt)) / 255f
    val paperLuma = (0.299f * android.graphics.Color.red(paperBaseColorInt) +
        0.587f * android.graphics.Color.green(paperBaseColorInt) +
        0.114f * android.graphics.Color.blue(paperBaseColorInt)) / 255f
    return if (abs(inkLuma - paperLuma) >= 0.38f) {
        activeColorArgb
    } else {
        resolveHighContrastNoteInkColor(paperBaseColorInt)
    }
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

@Composable
internal fun FloatingTextNotesLayer(
    notes: List<CanvasTextNote>,
    editingNoteId: String?,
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
    val latestNotes by rememberUpdatedState(notes)
    val latestContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val latestTopSafeBottomPx by rememberUpdatedState(noteTopSafeBottomPx)
    val latestBottomSafeLimitPx by rememberUpdatedState(noteBottomSafeLimitPx)
    val noteTopSafeOffsetsPx by remember(viewportState) {
        derivedStateOf {
            computeCanvasNoteTopSafeOffsetsPx(
                notes = latestNotes,
                containerHeightPx = latestContainerHeightPx,
                viewScale = viewportState.scale,
                viewOffsetY = viewportState.offsetY,
                topBarSafeBottomPx = latestTopSafeBottomPx,
                bottomSafeLimitPx = latestBottomSafeLimitPx
            )
        }
    }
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
            .graphicsLayer {
                alpha = if (live3DPinchHandoffActive) {
                    ((viewportState.scale - 0.96f) / 0.04f).coerceIn(0f, 1f)
                } else {
                    1f
                }
                val clipPath = buildFloatingNotesLayerClipPath(
                    size = size,
                    viewScale = viewportState.scale,
                    viewOffsetX = viewportState.offsetX,
                    viewOffsetY = viewportState.offsetY,
                    density = noteLayerDensity.density,
                    loupeCutoutActive = loupeCutoutActive,
                    loupeCenterXNorm = loupeOverlayState.centerXNorm,
                    loupeCenterYNorm = loupeOverlayState.centerYNorm,
                    loupeRadiusPx = loupeOverlayState.radiusPx
                )
                clip = true
                shape = if (clipPath != null) {
                    GenericShape { _, _ -> addPath(clipPath) }
                } else {
                    RectangleShape
                }
            }
            .testTag("floating_text_notes_layer")
    ) {
        notes.forEach { note ->
            if (editingNoteId != note.id) {
                FloatingTextNoteItem(
                    note = note,
                    containerWidthPx = containerWidthPx,
                    containerHeightPx = containerHeightPx,
                    viewportState = viewportState,
                    paperBaseColorInt = basePaperInt,
                    topSafeOffsetPx = noteTopSafeOffsetsPx[note.id] ?: 0f,
                    interactive = allowFloatingNoteInteraction,
                    onEdit = { onEditNote(note) },
                    onMove = { nx, ny -> onMoveNote(note.id, nx, ny) },
                    onToggleChecklistItem = { lineIdx -> onToggleChecklistItem?.invoke(note.id, lineIdx) },
                    onCycleBlockStyle = { forward ->
                        val currentStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
                        val nextStyle = PaperNoteFormatter.cycleBlockStyle(currentStyle, forward)
                        val converted = PaperNoteFormatter.convertTextForBlockStyle(note.text, nextStyle)
                        val noteFontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
                            ?: NoteFontStyle.HANDWRITING
                        if (onSaveTextNoteWithStyle != null) {
                            onSaveTextNoteWithStyle(
                                note.id,
                                converted,
                                noteFontStyle,
                                note.colorArgb,
                                note.fontSizeSp,
                                note.backgroundTintArgb,
                                nextStyle
                            )
                        } else {
                            onSaveTextNote(
                                note.id,
                                converted,
                                noteFontStyle,
                                note.colorArgb,
                                note.fontSizeSp,
                                note.backgroundTintArgb
                            )
                        }
                    },
                    onReorderListText = { reorderedText ->
                        val currentStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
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
                                currentStyle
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
    val scaleFactor = (1f - abs(viewScale - 1f) / 0.08f).coerceIn(0f, 1f)
    val panFactor = (1f - abs(viewOffsetY) / 40f).coerceIn(0f, 1f)
    val displayModeFactor = scaleFactor * panFactor
    if (displayModeFactor <= 0.001f) {
        return emptyMap()
    }

    val sorted = notes.sortedBy { it.y }
    val firstRawY = sorted.first().y * containerHeightPx * viewScale + viewOffsetY
    if (firstRawY >= topBarSafeBottomPx) {
        return emptyMap()
    }

    val clusterMaxGapPx = containerHeightPx * 0.25f
    val result = HashMap<String, Float>(notes.size)
    var activeClusterShiftPx = 0f
    var prevRawY = Float.NEGATIVE_INFINITY

    for (note in sorted) {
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
            result[note.id] = clampedShiftPx
            activeClusterShiftPx = neededShiftPx
        } else {
            activeClusterShiftPx = 0f
        }
        prevRawY = rawY
    }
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

private fun buildNoteRowReorderActions(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Boolean,
    onMoveDown: () -> Boolean
): List<CustomAccessibilityAction> {
    val actions = mutableListOf<CustomAccessibilityAction>()
    if (canMoveUp) {
        actions.add(CustomAccessibilityAction("上移一项", onMoveUp))
    }
    if (canMoveDown) {
        actions.add(CustomAccessibilityAction("下移一项", onMoveDown))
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
    onCycleBlockStyle: (Boolean) -> Unit,
    onReorderListText: ((String) -> Unit)? = null
) {
    val viewScale = viewportState.scale
    val viewOffsetX = viewportState.offsetX
    val viewOffsetY = viewportState.offsetY
    var nx by remember(note.id) { mutableFloatStateOf(note.x) }
    var ny by remember(note.id) { mutableFloatStateOf(note.y) }
    LaunchedEffect(note.id, note.x, note.y) {
        nx = note.x
        ny = note.y
    }
    var dragPreviewDx by remember(note.id) { mutableFloatStateOf(0f) }
    var dragPreviewDy by remember(note.id) { mutableFloatStateOf(0f) }
    var draggingRowId by remember(note.id) { mutableStateOf<Long?>(null) }
    var rowDragOffsetY by remember(note.id) { mutableFloatStateOf(0f) }
    var draggingRows by remember(note.id) { mutableStateOf<List<NoteEditableListRow>?>(null) }
    val rowHeightsPx = remember(note.id) { mutableStateMapOf<Long, Int>() }

    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 32.dp.toPx() }
    val currentViewScale by rememberUpdatedState(viewScale)
    val currentContainerWidthPx by rememberUpdatedState(containerWidthPx)
    val currentContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val currentOnEdit by rememberUpdatedState(onEdit)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnCycleBlockStyle by rememberUpdatedState(onCycleBlockStyle)
    val currentOnReorderListText by rememberUpdatedState(onReorderListText)
    val currentNoteText by rememberUpdatedState(note.text)

    val fontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
        ?: NoteFontStyle.HANDWRITING
    val blockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
    val fontFamily = resolveNoteFontFamily(fontStyle)

    LaunchedEffect(interactive, note.id, note.text, blockStyle) {
        draggingRowId = null
        rowDragOffsetY = 0f
        draggingRows = null
        if (!interactive) {
            dragPreviewDx = 0f
            dragPreviewDy = 0f
        }
    }

    val clampedScale = computeFloatingNoteClampedScale(viewScale)
    val referenceWidthPx = if (containerWidthPx > 0f) {
        containerWidthPx
    } else {
        PaperNoteLayoutSpec.REFERENCE_CANVAS_WIDTH * density.density
    }
    val scaledCanvasWidthPx = referenceWidthPx * clampedScale
    val layoutSpec = PaperNoteLayoutSpec.compute(
        blockStyle = blockStyle,
        baseFontSizeSp = note.fontSizeSp,
        canvasWidthPx = scaledCanvasWidthPx,
        anchorNormX = nx
    )
    val effectiveSizePx = layoutSpec.effectiveFontSizePx
    val effectiveFontSize = with(density) { effectiveSizePx.toSp() }
    val boxCornerRadius = with(density) { layoutSpec.cornerRadiusPx.toDp() }
    val boxPadX = with(density) { layoutSpec.padXPx.toDp() }
    val boxPadY = with(density) { layoutSpec.padYPx.toDp() }
    val maxBoxWidthDp = with(density) { layoutSpec.effectiveMaxBoxWidthPx.toDp() }
    val maxTextWidthDp = with(density) { layoutSpec.maxTextWidthPx.toDp() }
    val xPx = (nx * containerWidthPx * viewScale + viewOffsetX).roundToInt()
    val yPx = (ny * containerHeightPx * viewScale + viewOffsetY + topSafeOffsetPx).roundToInt()
    val bgTint = Color(note.backgroundTintArgb)
    val inkColor = Color(note.colorArgb)
    val reorderSurfaceStyle = resolveNoteReorderSurfaceStyle(
        bgTintArgb = note.backgroundTintArgb,
        inkColorArgb = note.colorArgb
    )
    val effectiveSurfaceBgArgb = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
        paperBaseColorArgb = paperBaseColorInt,
        noteBackgroundTintArgb = note.backgroundTintArgb
    )
    val checkedInkColor = Color(
        PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
            inkColorArgb = note.colorArgb,
            surfaceBgArgb = effectiveSurfaceBgArgb
        )
    )

    val pointerModifier = if (interactive) {
        Modifier.pointerInput(note.id) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val downPos = down.position
                val downTime = down.uptimeMillis
                var lastPos = downPos
                var lastTime = downTime
                var isDragging = false
                var wasConsumedByChild = false
                val touchSlop = viewConfiguration.touchSlop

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
                    if (!isDragging && hypot(dx, dy) > touchSlop) {
                        isDragging = true
                    }
                    if (isDragging) {
                        change.consume()
                        dragPreviewDx = dx
                        dragPreviewDy = dy
                    }
                }

                val totalDx = lastPos.x - downPos.x
                val totalDy = lastPos.y - downPos.y
                val elapsed = (lastTime - downTime).coerceAtLeast(0L)
                dragPreviewDx = 0f
                dragPreviewDy = 0f

                if (wasConsumedByChild) return@awaitEachGesture

                if (!isDragging) {
                    currentOnEdit()
                } else {
                    val isHorizontalSwipe = abs(totalDx) >= swipeThresholdPx &&
                        abs(totalDx) > abs(totalDy) * 1.5f &&
                        elapsed <= 500L
                    if (isHorizontalSwipe) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnCycleBlockStyle(totalDx > 0f)
                    } else {
                        val (nextNx, nextNy) = computeDraggedNoteNormalizedPosition(
                            startNx = nx,
                            startNy = ny,
                            dragDxPx = totalDx,
                            dragDyPx = totalDy,
                            containerWidthPx = currentContainerWidthPx,
                            containerHeightPx = currentContainerHeightPx,
                            viewScale = currentViewScale
                        )
                        nx = nextNx
                        ny = nextNy
                        currentOnMove(nx, ny)
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(xPx, yPx) }
            .wrapContentSize(align = Alignment.TopStart, unbounded = true)
            .widthIn(max = maxBoxWidthDp)
            .then(pointerModifier)
            .graphicsLayer {
                translationX = if (interactive) dragPreviewDx else 0f
                translationY = if (interactive) dragPreviewDy else 0f
            }
            .background(bgTint, RoundedCornerShape(boxCornerRadius))
            .padding(horizontal = boxPadX, vertical = boxPadY)
            .testTag("floating_text_note_${note.id}")
    ) {
        if (blockStyle == NoteBlockStyle.CHECKLIST) {
            val checklistItems = remember(note.text) { PaperNoteFormatter.parseChecklistItems(note.text) }
            val baseRows = remember(checklistItems) {
                checklistItems.mapIndexed { idx, item ->
                    NoteEditableListRow(
                        id = idx.toLong() + 1L,
                        text = item.text,
                        checked = item.checked
                    )
                }
            }
            val lineIndexById = remember(checklistItems) {
                checklistItems.mapIndexed { idx, item -> (idx.toLong() + 1L) to item.lineIndex }.toMap()
            }
            val currentBaseRows by rememberUpdatedState(baseRows)
            val displayedRows = draggingRows ?: baseRows
            val canReorder = interactive && baseRows.size > 1 && onReorderListText != null
            val fallbackRowHeightPx = (effectiveSizePx * layoutSpec.composeLineHeightMultiplier).coerceAtLeast(24f)
            val circleDiameterPx = layoutSpec.checklistCircleDiameterPx
            val circleSize = with(density) { circleDiameterPx.toDp() }
            val circleStrokeWidth = with(density) { layoutSpec.checklistCircleStrokeWidthPx.toDp() }
            val circleTopOffset = with(density) { layoutSpec.indicatorTopOffsetPx.toDp() }
            val prefixGapDp = with(density) { layoutSpec.checklistPrefixGapPx.toDp() }
            val rowSpacingDp = with(density) { layoutSpec.checklistRowSpacingPx.toDp() }
            val liftShadowPx = with(density) { 8.dp.toPx() }
            Column(verticalArrangement = Arrangement.spacedBy(rowSpacingDp)) {
                displayedRows.forEachIndexed { rowIndex, row ->
                    key(row.id) {
                        val lineIndex = lineIndexById[row.id] ?: rowIndex
                        val isRowDragging = draggingRowId == row.id
                        val showTopIndicator = isRowDragging && rowDragOffsetY < -4f && rowIndex > 0
                        val showBottomIndicator = isRowDragging && rowDragOffsetY > 4f && rowIndex < displayedRows.lastIndex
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
                                    if (snapshotRows.size <= 1) return@awaitEachGesture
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
                                            rowSpacingPx = layoutSpec.checklistRowSpacingPx,
                                            fallbackRowHeightPx = fallbackRowHeightPx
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
                                                    rowSpacingPx = layoutSpec.checklistRowSpacingPx,
                                                    fallbackRowHeightPx = fallbackRowHeightPx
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
                                            val reorderedText = PaperNoteListEditorModel.serializeEditableRows(
                                                finalRows,
                                                NoteBlockStyle.CHECKLIST
                                            )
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
                            val reorderActions = buildNoteRowReorderActions(
                                canMoveUp = rowIndex > 0,
                                canMoveDown = rowIndex < displayedRows.lastIndex,
                                onMoveUp = {
                                    val snapshotRows = currentBaseRows
                                    val currentIdx = snapshotRows.indexOfFirst { it.id == row.id }
                                    if (currentIdx > 0) {
                                        val reorderedRows = PaperNoteListEditorModel.moveRow(
                                            snapshotRows,
                                            currentIdx,
                                            currentIdx - 1
                                        )
                                        val reorderedText = PaperNoteListEditorModel.serializeEditableRows(
                                            reorderedRows,
                                            NoteBlockStyle.CHECKLIST
                                        )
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
                                        val reorderedRows = PaperNoteListEditorModel.moveRow(
                                            snapshotRows,
                                            currentIdx,
                                            currentIdx + 1
                                        )
                                        val reorderedText = PaperNoteListEditorModel.serializeEditableRows(
                                            reorderedRows,
                                            NoteBlockStyle.CHECKLIST
                                        )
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
                                .testTag("checklist_row_${note.id}_$lineIndex")
                        ) {
                            if (showTopIndicator) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 3.dp)
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(TerracottaPrimary)
                                        .testTag("floating_note_drag_insertion_indicator")
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(prefixGapDp)
                            ) {
                                if (interactive) {
                                    val checklistDescription = if (row.checked) {
                                        if (row.text.isNotBlank()) "已完成：${row.text}" else "已完成"
                                    } else {
                                        if (row.text.isNotBlank()) "未完成：${row.text}" else "未完成"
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
                                    fontSize = effectiveFontSize,
                                    lineHeight = effectiveFontSize * layoutSpec.composeLineHeightMultiplier,
                                    textDecoration = if (row.checked) TextDecoration.LineThrough else TextDecoration.None,
                                    modifier = Modifier
                                        .widthIn(max = maxTextWidthDp)
                                        .testTag("checklist_item_text_${note.id}_$lineIndex")
                                )
                            }
                            if (showBottomIndicator) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 3.dp)
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(TerracottaPrimary)
                                        .testTag("floating_note_drag_insertion_indicator")
                                )
                            }
                        }
                    }
                }
            }
        } else if (blockStyle == NoteBlockStyle.BULLET) {
            val bulletItems = remember(note.text) { PaperNoteFormatter.parseBulletItems(note.text) }
            val baseRows = remember(bulletItems) {
                bulletItems.mapIndexed { idx, item ->
                    NoteEditableListRow(
                        id = idx.toLong() + 1L,
                        text = item.text,
                        checked = false
                    )
                }
            }
            val lineIndexById = remember(bulletItems) {
                bulletItems.mapIndexed { idx, item -> (idx.toLong() + 1L) to item.lineIndex }.toMap()
            }
            val currentBaseRows by rememberUpdatedState(baseRows)
            val displayedRows = draggingRows ?: baseRows
            val canReorder = interactive && baseRows.size > 1 && onReorderListText != null
            val fallbackRowHeightPx = (effectiveSizePx * layoutSpec.composeLineHeightMultiplier).coerceAtLeast(24f)
            val dotSize = with(density) { layoutSpec.bulletDotDiameterPx.toDp() }
            val dotTopPadding = with(density) { layoutSpec.indicatorTopOffsetPx.toDp() }
            val prefixGapDp = with(density) { layoutSpec.bulletPrefixGapPx.toDp() }
            val rowSpacingDp = with(density) { layoutSpec.bulletRowSpacingPx.toDp() }
            val liftShadowPx = with(density) { 8.dp.toPx() }
            Column(verticalArrangement = Arrangement.spacedBy(rowSpacingDp)) {
                displayedRows.forEachIndexed { rowIndex, row ->
                    key(row.id) {
                        val lineIndex = lineIndexById[row.id] ?: rowIndex
                        val isRowDragging = draggingRowId == row.id
                        val showTopIndicator = isRowDragging && rowDragOffsetY < -4f && rowIndex > 0
                        val showBottomIndicator = isRowDragging && rowDragOffsetY > 4f && rowIndex < displayedRows.lastIndex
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
                                    if (snapshotRows.size <= 1) return@awaitEachGesture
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
                                            rowSpacingPx = layoutSpec.bulletRowSpacingPx,
                                            fallbackRowHeightPx = fallbackRowHeightPx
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
                                                    rowSpacingPx = layoutSpec.bulletRowSpacingPx,
                                                    fallbackRowHeightPx = fallbackRowHeightPx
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
                                            val reorderedText = PaperNoteListEditorModel.serializeEditableRows(
                                                finalRows,
                                                NoteBlockStyle.BULLET
                                            )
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
                            val reorderActions = buildNoteRowReorderActions(
                                canMoveUp = rowIndex > 0,
                                canMoveDown = rowIndex < displayedRows.lastIndex,
                                onMoveUp = {
                                    val snapshotRows = currentBaseRows
                                    val currentIdx = snapshotRows.indexOfFirst { it.id == row.id }
                                    if (currentIdx > 0) {
                                        val reorderedRows = PaperNoteListEditorModel.moveRow(
                                            snapshotRows,
                                            currentIdx,
                                            currentIdx - 1
                                        )
                                        val reorderedText = PaperNoteListEditorModel.serializeEditableRows(
                                            reorderedRows,
                                            NoteBlockStyle.BULLET
                                        )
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
                                        val reorderedRows = PaperNoteListEditorModel.moveRow(
                                            snapshotRows,
                                            currentIdx,
                                            currentIdx + 1
                                        )
                                        val reorderedText = PaperNoteListEditorModel.serializeEditableRows(
                                            reorderedRows,
                                            NoteBlockStyle.BULLET
                                        )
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
                                .testTag("bullet_row_${note.id}_$lineIndex")
                        ) {
                            if (showTopIndicator) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 3.dp)
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(TerracottaPrimary)
                                        .testTag("floating_note_drag_insertion_indicator")
                                )
                            }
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
                                    fontSize = effectiveFontSize,
                                    lineHeight = effectiveFontSize * layoutSpec.composeLineHeightMultiplier,
                                    modifier = Modifier
                                        .widthIn(max = maxTextWidthDp)
                                        .testTag("bullet_item_text_${note.id}_$lineIndex")
                                )
                            }
                            if (showBottomIndicator) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 3.dp)
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(TerracottaPrimary)
                                        .testTag("floating_note_drag_insertion_indicator")
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Text(
                text = note.text,
                color = inkColor,
                fontFamily = fontFamily,
                fontWeight = if (PaperNoteFormatter.isBold(blockStyle)) FontWeight.Bold else FontWeight.Normal,
                fontSize = effectiveFontSize,
                letterSpacing = if (blockStyle == NoteBlockStyle.HEADING) (-0.3).sp else 0.sp,
                lineHeight = effectiveFontSize * layoutSpec.composeLineHeightMultiplier,
                modifier = Modifier.widthIn(max = maxTextWidthDp)
            )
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
    onDismiss: () -> Unit,
    onSave: (String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit,
    onDelete: (() -> Unit)?
) {
    val initialBlockStyle = remember(initial?.id) {
        PaperNoteFormatter.resolveBlockStyle(initial?.blockStyle)
    }
    var blockStyle by remember(initial?.id) { mutableStateOf(initialBlockStyle) }
    var text by remember(initial?.id) { mutableStateOf(initial?.text ?: "") }
    var editableRows by remember(initial?.id) {
        mutableStateOf(
            if (PaperNoteListEditorModel.isListStyle(initialBlockStyle)) {
                PaperNoteListEditorModel.parseEditableRows(initial?.text ?: "", initialBlockStyle)
            } else {
                emptyList()
            }
        )
    }
    var nextRowId by remember(initial?.id) {
        mutableLongStateOf((editableRows.maxOfOrNull { it.id } ?: 0L) + 1L)
    }
    var rowFieldValues by remember(initial?.id) { mutableStateOf<Map<Long, TextFieldValue>>(emptyMap()) }
    val rowFocusRequesters = remember(initial?.id) { mutableMapOf<Long, FocusRequester>() }
    var pendingFocusRowId by remember(initial?.id) { mutableStateOf<Long?>(null) }
    var pendingPlainFocus by remember(initial?.id) { mutableStateOf(false) }
    var draggingRowId by remember(initial?.id) { mutableStateOf<Long?>(null) }
    var rowDragOffsetY by remember(initial?.id) { mutableFloatStateOf(0f) }
    var preDragRows by remember(initial?.id) { mutableStateOf<List<NoteEditableListRow>?>(null) }
    val rowHeightsPx = remember(initial?.id) { mutableStateMapOf<Long, Int>() }

    LaunchedEffect(blockStyle, editableRows.size) {
        if (!PaperNoteListEditorModel.isListStyle(blockStyle) || editableRows.size <= 1) {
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

    val focusRequester = remember { FocusRequester() }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 44.dp.toPx() }
    val currentBlockStyle by rememberUpdatedState(blockStyle)

    val bgOptions = remember {
        listOf(
            0x00000000L to "透明",
            0xDDFBF3D5L to "鹅黄",
            0xDDE8F0E6L to "豆绿",
            0xDDF7E4E0L to "樱粉"
        )
    }

    fun allocateRowId(): Long {
        val allocated = nextRowId
        nextRowId += 1L
        return allocated
    }

    fun currentSerializedText(): String {
        return if (PaperNoteListEditorModel.isListStyle(blockStyle)) {
            PaperNoteListEditorModel.serializeEditableRows(editableRows, blockStyle)
        } else {
            text
        }
    }

    fun commitAndExit() {
        val finalText = currentSerializedText()
        if (initial == null && finalText.isBlank()) {
            onDismiss()
        } else {
            onSave(finalText, fontStyle, colorArgb, fontSize, bgTintArgb, blockStyle)
        }
    }

    fun applyBlockStyle(nextStyle: NoteBlockStyle, withHaptic: Boolean = false) {
        if (blockStyle != nextStyle) {
            val wasList = PaperNoteListEditorModel.isListStyle(blockStyle)
            val willBeList = PaperNoteListEditorModel.isListStyle(nextStyle)
            when {
                !wasList && willBeList -> {
                    val parsed = PaperNoteListEditorModel.parseEditableRows(
                        rawText = text,
                        blockStyle = nextStyle,
                        startId = allocateRowId()
                    )
                    nextRowId = maxOf(nextRowId, (parsed.maxOfOrNull { it.id } ?: 0L) + 1L)
                    editableRows = parsed
                    pendingFocusRowId = parsed.lastOrNull()?.id
                }
                wasList && willBeList -> {
                    if (nextStyle == NoteBlockStyle.BULLET) {
                        editableRows = editableRows.map { it.copy(checked = false) }
                    }
                }
                wasList && !willBeList -> {
                    text = PaperNoteListEditorModel.toPlainText(editableRows)
                    pendingPlainFocus = true
                }
                else -> {
                    text = PaperNoteFormatter.convertTextForBlockStyle(text, nextStyle)
                }
            }
            blockStyle = nextStyle
            if (withHaptic) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    fun applyListEditResult(result: com.example.data.model.NoteListEditResult) {
        if (result.exitedToPlainText != null) {
            text = result.exitedToPlainText
            blockStyle = result.blockStyle
            editableRows = emptyList()
            rowFieldValues = emptyMap()
            pendingPlainFocus = true
        } else {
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
    }

    BackHandler(enabled = true) {
        commitAndExit()
    }

    LaunchedEffect(initial?.id) {
        if (PaperNoteListEditorModel.isListStyle(blockStyle)) {
            pendingFocusRowId = editableRows.firstOrNull()?.id
        } else {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(pendingFocusRowId, editableRows.size, blockStyle) {
        val targetId = pendingFocusRowId ?: return@LaunchedEffect
        if (PaperNoteListEditorModel.isListStyle(blockStyle)) {
            kotlinx.coroutines.yield()
            rowFocusRequesters[targetId]?.let { requester ->
                runCatching { requester.requestFocus() }
            }
        }
        pendingFocusRowId = null
    }

    LaunchedEffect(pendingPlainFocus, blockStyle) {
        if (pendingPlainFocus && !PaperNoteListEditorModel.isListStyle(blockStyle)) {
            kotlinx.coroutines.yield()
            runCatching { focusRequester.requestFocus() }
            pendingPlainFocus = false
        }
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
    val anchorNormX = initial?.x ?: 0.16f
    val anchorNormY = initial?.y ?: 0.28f
    val layoutSpec = PaperNoteLayoutSpec.compute(
        blockStyle = blockStyle,
        baseFontSizeSp = fontSize,
        canvasWidthPx = scaledCanvasWidthPx,
        anchorNormX = anchorNormX
    )
    val effectiveSizePx = layoutSpec.effectiveFontSizePx
    val effectiveFontSize = with(density) { effectiveSizePx.toSp() }
    val boxCornerRadius = with(density) { layoutSpec.cornerRadiusPx.toDp() }
    val boxPadX = with(density) { layoutSpec.padXPx.toDp() }
    val boxPadY = with(density) { layoutSpec.padYPx.toDp() }
    val unifiedMaxBoxWidthDp = with(density) { layoutSpec.effectiveMaxBoxWidthPx.toDp() }
    val maxTextWidthDp = with(density) { layoutSpec.maxTextWidthPx.toDp() }
    val fontFamily = resolveNoteFontFamily(fontStyle)
    val inkColor = Color(colorArgb)
    val effectiveSurfaceBgArgb = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
        paperBaseColorArgb = paperBaseColorInt,
        noteBackgroundTintArgb = bgTintArgb
    )
    val checkedInkColor = Color(
        PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
            inkColorArgb = colorArgb,
            surfaceBgArgb = effectiveSurfaceBgArgb
        )
    )

    val placeholderText = when (blockStyle) {
        NoteBlockStyle.HEADING -> "输入醒目手帐标题…"
        NoteBlockStyle.BULLET -> "输入要点，回车自动续行…"
        NoteBlockStyle.CHECKLIST -> "输入待办，回车自动续行…"
        NoteBlockStyle.BODY -> "轻触直接书写…"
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
        val toolbarReserveDp = if (activeTraySection != InlineNoteTraySection.NONE) 116.dp else 64.dp
        val toolbarReservePx = with(density) { toolbarReserveDp.toPx() }
        val minX = with(density) { 16.dp.toPx() }
        val minY = if (isCompactFocused) {
            statusBarTopPx + with(density) { 10.dp.toPx() }
        } else {
            maxOf(statusBarTopPx + with(density) { 64.dp.toPx() }, with(density) { 76.dp.toPx() })
        }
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
            minEditorHeightReservePx = with(density) { 64.dp.toPx() }
        )
        val clampedXPx = anchor.xPx
        val clampedYPx = anchor.yPx
        val maxViewportEditorWidthDp = with(density) {
            ((availableWidthPx - clampedXPx - minX).coerceAtLeast(180f * density.density)).toDp()
        }
        val maxEditorWidthDp = minOf(maxViewportEditorWidthDp, unifiedMaxBoxWidthDp).coerceAtLeast(120.dp)
        val minEditorWidthDp = minOf(140.dp, maxEditorWidthDp)
        val maxEditorHeightDp = (maxHeight - with(density) { clampedYPx.toDp() } - toolbarReserveDp - 12.dp)
            .coerceAtLeast(48.dp)
        val editorSurfaceColor = resolveInlineNoteFocusSurfaceColor(
            bgTintArgb = bgTintArgb,
            inkColorArgb = colorArgb,
            isCompactFocused = isCompactFocused
        )

        // Backdrop: subtle dim scrim in compact/landscape IME mode to prevent overlapping text with underlying notes & chrome; tap anywhere outside to auto-save & exit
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
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { commitAndExit() }
                )
                .testTag("inline_note_backdrop")
        )

        // Editor column: dedicated top style swipe handle + conflict-free text input container
        Column(
            modifier = Modifier
                .offset { IntOffset(clampedXPx, clampedYPx) }
                .widthIn(min = minEditorWidthDp, max = maxEditorWidthDp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Dedicated top style handle: horizontal swipe cycles block style without conflicting with text cursor/selection
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = StudioCardSurface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, inkColor.copy(alpha = 0.16f)),
                modifier = Modifier
                    .widthIn(min = 120.dp)
                    .pointerInput(initial?.id) {
                        var horizontalAccumulator = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { horizontalAccumulator = 0f },
                            onDragCancel = { horizontalAccumulator = 0f },
                            onDragEnd = {
                                if (abs(horizontalAccumulator) >= swipeThresholdPx) {
                                    val nextStyle = PaperNoteFormatter.cycleBlockStyle(
                                        current = currentBlockStyle,
                                        forward = horizontalAccumulator > 0f
                                    )
                                    applyBlockStyle(nextStyle, withHaptic = true)
                                }
                                horizontalAccumulator = 0f
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                horizontalAccumulator += dragAmount
                            }
                        )
                    }
                    .semantics {
                        contentDescription = "左右滑动切换便签样式：当前${blockStyle.label}"
                    }
                    .testTag("inline_note_style_swipe_handle")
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
                        text = "‹ ${blockStyle.label} ›",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted
                    )
                }
            }

            // Frameless in-place editor positioned right on the canvas with unified layout spec & focused card surface in compact/landscape IME mode
            Box(
                modifier = Modifier
                    .widthIn(min = minEditorWidthDp, max = maxEditorWidthDp)
                    .heightIn(max = (maxEditorHeightDp - 28.dp).coerceAtLeast(48.dp))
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
                if (PaperNoteListEditorModel.isListStyle(blockStyle)) {
                    val isChecklist = blockStyle == NoteBlockStyle.CHECKLIST
                    val canReorder = editableRows.size > 1
                    val rowSpacingDp = with(density) { layoutSpec.rowSpacingPx.toDp() }
                    val prefixGapDp = with(density) {
                        if (isChecklist) layoutSpec.checklistPrefixGapPx.toDp() else layoutSpec.bulletPrefixGapPx.toDp()
                    }
                    val indicatorTopOffsetDp = with(density) { layoutSpec.indicatorTopOffsetPx.toDp() }
                    val circleDiameterPx = layoutSpec.checklistCircleDiameterPx
                    val circleSizeDp = with(density) { circleDiameterPx.toDp() }
                    val circleStrokeWidthDp = with(density) { layoutSpec.checklistCircleStrokeWidthPx.toDp() }
                    val dotSizeDp = with(density) { layoutSpec.bulletDotDiameterPx.toDp() }
                    val dragHandleReserveDp = if (canReorder) 28.dp else 0.dp
                    val fallbackRowHeightPx = (effectiveSizePx * layoutSpec.composeLineHeightMultiplier).coerceAtLeast(24f)
                    val liftShadowPx = with(density) { 8.dp.toPx() }
                    val reorderSurfaceStyle = resolveNoteReorderSurfaceStyle(
                        bgTintArgb = bgTintArgb,
                        inkColorArgb = colorArgb
                    )
                    val rowPitchPx = (effectiveSizePx * layoutSpec.composeLineHeightMultiplier + layoutSpec.rowSpacingPx)
                    val rowFieldMaxWidthDp = maxOf(
                        60.dp,
                        minOf(
                            maxTextWidthDp - dragHandleReserveDp,
                            maxEditorWidthDp - boxPadX * 2 - with(density) { layoutSpec.leadingDecorationWidthPx.toDp() } - dragHandleReserveDp
                        )
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(rowSpacingDp)) {
                        editableRows.forEachIndexed { rowIndex, row ->
                            key(row.id) {
                                val rowFocusRequester = remember(row.id) {
                                    rowFocusRequesters.getOrPut(row.id) { FocusRequester() }
                                }
                                val fieldValue = reconcileListRowTextFieldValue(
                                    cached = rowFieldValues[row.id],
                                    rowText = row.text
                                )
                                val isRowDragging = draggingRowId == row.id
                                val showTopIndicator = isRowDragging && rowDragOffsetY < -4f && rowIndex > 0
                                val showBottomIndicator = isRowDragging && rowDragOffsetY > 4f && rowIndex < editableRows.lastIndex

                                Column(
                                    modifier = Modifier
                                        .zIndex(if (isRowDragging) 1f else 0f)
                                        .onSizeChanged { rowHeightsPx[row.id] = it.height }
                                        .graphicsLayer {
                                            if (isRowDragging) {
                                                translationY = rowDragOffsetY
                                                scaleX = 1.02f
                                                scaleY = 1.02f
                                                shadowElevation = liftShadowPx
                                                shape = RoundedCornerShape(8.dp)
                                                clip = false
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
                                    if (showTopIndicator) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 3.dp)
                                                .height(2.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(TerracottaPrimary)
                                                .testTag("inline_note_drag_insertion_indicator")
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(prefixGapDp)
                                    ) {
                                        if (isChecklist) {
                                            val rowDesc = if (row.checked) {
                                                if (row.text.isNotBlank()) "已完成：${row.text}" else "已完成"
                                            } else {
                                                if (row.text.isNotBlank()) "未完成：${row.text}" else "未完成"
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
                                        } else {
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
                                                val containsLineBreak = nextTfv.text.contains('\n') || nextTfv.text.contains('\r')
                                                if (!containsLineBreak) {
                                                    rowFieldValues = rowFieldValues + (row.id to nextTfv)
                                                }
                                                if (nextTfv.text != row.text) {
                                                    val result = PaperNoteListEditorModel.applyRowTextChange(
                                                        rows = editableRows,
                                                        rowIndex = rowIndex,
                                                        newText = nextTfv.text,
                                                        blockStyle = blockStyle,
                                                        allocateRowId = ::allocateRowId
                                                    )
                                                    applyListEditResult(result)
                                                }
                                            },
                                            textStyle = TextStyle(
                                                color = if (isChecklist && row.checked) checkedInkColor else inkColor,
                                                fontFamily = fontFamily,
                                                fontWeight = FontWeight.Normal,
                                                fontSize = effectiveFontSize,
                                                lineHeight = effectiveFontSize * layoutSpec.composeLineHeightMultiplier,
                                                textDecoration = if (isChecklist && row.checked) {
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
                                                            fontSize = effectiveFontSize,
                                                            lineHeight = effectiveFontSize * layoutSpec.composeLineHeightMultiplier
                                                        )
                                                    }
                                                    innerTextField()
                                                }
                                            },
                                            modifier = Modifier
                                                .widthIn(min = 60.dp, max = rowFieldMaxWidthDp)
                                                .focusRequester(rowFocusRequester)
                                                .onPreviewKeyEvent { keyEvent ->
                                                    if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Backspace) {
                                                        val currentTfv = reconcileListRowTextFieldValue(
                                                            cached = rowFieldValues[row.id],
                                                            rowText = row.text
                                                        )
                                                        val currentSel = currentTfv.selection
                                                        if (currentTfv.composition == null && currentSel.collapsed && currentSel.start == 0) {
                                                            val result = PaperNoteListEditorModel.handleBackspaceAtRowStart(
                                                                rows = editableRows,
                                                                rowIndex = rowIndex,
                                                                blockStyle = blockStyle
                                                            )
                                                            applyListEditResult(result)
                                                            return@onPreviewKeyEvent true
                                                        }
                                                    }
                                                    false
                                                }
                                                .testTag("inline_note_row_input_$rowIndex")
                                        )

                                        if (canReorder) {
                                            val handleReorderActions = buildNoteRowReorderActions(
                                                canMoveUp = rowIndex > 0,
                                                canMoveDown = rowIndex < editableRows.lastIndex,
                                                onMoveUp = {
                                                    val currentIdx = editableRows.indexOfFirst { it.id == row.id }
                                                    if (currentIdx > 0) {
                                                        editableRows = PaperNoteListEditorModel.moveRow(
                                                            editableRows,
                                                            currentIdx,
                                                            currentIdx - 1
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
                                                        editableRows = PaperNoteListEditorModel.moveRow(
                                                            editableRows,
                                                            currentIdx,
                                                            currentIdx + 1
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
                                                            val currentRowPitchPx = (rowHeightsPx[row.id]?.takeIf { it > 0 }?.toFloat() ?: fallbackRowHeightPx) + layoutSpec.rowSpacingPx
                                                            val prevRowPitchPx = if (rowIndex > 0) {
                                                                val prevRowId = editableRows[rowIndex - 1].id
                                                                (rowHeightsPx[prevRowId]?.takeIf { it > 0 }?.toFloat() ?: fallbackRowHeightPx) + layoutSpec.rowSpacingPx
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
                                                                if (editableRows.size <= 1) return@detectVerticalDragGestures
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
                                                                    rowSpacingPx = layoutSpec.rowSpacingPx,
                                                                    fallbackRowHeightPx = fallbackRowHeightPx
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
                                                        contentDescription = "拖拽重排条目"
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
                                    if (showBottomIndicator) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 3.dp)
                                                .height(2.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(TerracottaPrimary)
                                                .testTag("inline_note_drag_insertion_indicator")
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it },
                        textStyle = TextStyle(
                            color = inkColor,
                            fontFamily = fontFamily,
                            fontWeight = if (PaperNoteFormatter.isBold(blockStyle)) FontWeight.Bold else FontWeight.Normal,
                            fontSize = effectiveFontSize,
                            letterSpacing = if (blockStyle == NoteBlockStyle.HEADING) (-0.3).sp else 0.sp,
                            lineHeight = effectiveFontSize * layoutSpec.composeLineHeightMultiplier
                        ),
                        cursorBrush = SolidColor(TerracottaPrimary),
                        decorationBox = { innerTextField ->
                            Box {
                                if (text.isEmpty()) {
                                    Text(
                                        text = placeholderText,
                                        color = inkColor.copy(alpha = 0.42f),
                                        fontFamily = fontFamily,
                                        fontWeight = if (PaperNoteFormatter.isBold(blockStyle)) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = effectiveFontSize,
                                        lineHeight = effectiveFontSize * layoutSpec.composeLineHeightMultiplier
                                    )
                                }
                                innerTextField()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = maxTextWidthDp)
                            .focusRequester(focusRequester)
                            .testTag("inline_note_text_input")
                    )
                }
            }
        }

        // Compact single-row keyboard-docked formatting bar (+ optional single-row sub-tray)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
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
                                    text = if (blockStyle == NoteBlockStyle.HEADING) {
                                        "标题 ${PaperNoteFormatter.effectiveFontSizeSp(fontSize, blockStyle).toInt()}sp"
                                    } else {
                                        "字号 ${fontSize.toInt()}sp"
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
                        // 4-state block style chips
                        NoteBlockStyle.entries.forEach { option ->
                            val selected = option == blockStyle
                            Surface(
                                onClick = { applyBlockStyle(option, withHaptic = true) },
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
                                text = "${PaperNoteFormatter.effectiveFontSizeSp(fontSize, blockStyle).toInt()}sp",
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
                                text = "底色",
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
                                contentDescription = "删除便签",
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
                            text = "完成",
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
                if (initial == null) stringResource(R.string.action_add_text) else "编辑便签文字",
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
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("note_cancel_button")
                ) {
                    Text("取消")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text, style, colorArgb, fontSize, bgTintArgb, blockStyle) },
                colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal),
                modifier = Modifier.testTag("note_save_button")
            ) {
                Text("保存")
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
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("note_cancel_button")
                ) {
                    Text("取消")
                }
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = { onSave(text, style, colorArgb, fontSize, bgTintArgb, blockStyle) },
                    colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal),
                    modifier = Modifier.testTag("note_save_button")
                ) {
                    Text("保存")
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
        0x00000000L to "透明",
        0xDDFBF3D5L to "鹅黄便签",
        0xDDE8F0E6L to "豆绿便签",
        0xDDF7E4E0L to "樱粉便签"
    )

    val placeholderText = when (blockStyle) {
        NoteBlockStyle.HEADING -> "输入醒目手帐标题…"
        NoteBlockStyle.BULLET -> "每行输入一条项目符号要点…"
        NoteBlockStyle.CHECKLIST -> "每行输入一项待办（支持 - [ ] / - [x]），保存后可在画布点击勾选…"
        NoteBlockStyle.BODY -> "写下一句手帐灵感或标注…"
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
                "标题字号 ${PaperNoteFormatter.effectiveFontSizeSp(fontSize, blockStyle).toInt()}sp"
            } else {
                "字号 ${fontSize.toInt()}sp"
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
