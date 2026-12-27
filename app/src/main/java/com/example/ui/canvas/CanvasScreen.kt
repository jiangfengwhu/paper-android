package com.example.ui.canvas

import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Fullscreen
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.local.PageEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperTemplate
import com.example.engine.CollagePhotoRenderer
import com.example.engine.PaperRenderer
import com.example.ui.CanvasToolState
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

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

@OptIn(ExperimentalMaterial3Api::class)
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
    onUndo: () -> Unit,
    onRedo: () -> Unit,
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
    onSaveTextNoteWithStyle: ((String?, String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit)? = null,
    onToggleChecklistItem: ((String, Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val canvasCoroutineScope = rememberCoroutineScope()
    val fallbackPrefsRepository = remember(context) { PreferencesRepository(context) }
    val template = remember(page?.paperTemplate) {
        PaperTemplate.entries.firstOrNull { it.name == page?.paperTemplate } ?: PaperTemplate.PURE_WHITE
    }
    val grainEnabled = page?.paperGrainEnabled ?: true

    var showTemplateSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<CanvasTextNote?>(null) }
    var showNewNoteDialog by remember { mutableStateOf(false) }
    var isPhotoEditMode by remember { mutableStateOf(false) }
    var selectedPhotoId by remember { mutableStateOf<String?>(null) }
    var previewPhotoOverride by remember(page?.id) { mutableStateOf<CollagePhotoItem?>(null) }
    var knownPhotoIds by remember(page?.id) { mutableStateOf(content.photos.map { it.id }.toSet()) }
    var isEyedropperActive by remember { mutableStateOf(false) }
    var isLoupeActive by remember { mutableStateOf(false) }
    var loupeMagnification by remember { mutableFloatStateOf(CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION) }
    var rewindDialAngleDeg by remember { mutableFloatStateOf(0f) }
    var isRewindActive by remember { mutableStateOf(false) }
    var isRewindingBack by remember { mutableStateOf(true) }

    fun enterPhotoEditMode(targetPhotoId: String? = null) {
        if (content.photos.isEmpty()) return
        if (toolState.selectedLassoStrokeIds.isNotEmpty()) {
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

    BackHandler {
        if (toolState.showColorMixer) {
            onSetColorMixerVisible(false)
        } else if (isLoupeActive) {
            isLoupeActive = false
        } else if (isPhotoEditMode) {
            exitPhotoEditMode()
        } else {
            onBackToPages()
        }
    }

    val viewportState = remember { CanvasViewportState() }

    val drawingSurfaceViewRef = remember { arrayOfNulls<DrawingSurfaceView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            drawingSurfaceViewRef[0] = null
        }
    }

    LaunchedEffect(page?.id) {
        drawingSurfaceViewRef[0]?.resetViewport()
        viewportState.reset()
        rewindDialAngleDeg = 0f
        isRewindActive = false
        isRewindingBack = true
        exitPhotoEditMode()
        editingNote = null
        showNewNoteDialog = false
        isEyedropperActive = false
        isLoupeActive = false
        loupeMagnification = CanvasZoomMath.DEFAULT_LOUPE_MAGNIFICATION
    }

    LaunchedEffect(isPhotoEditMode) {
        if (!isPhotoEditMode) {
            previewPhotoOverride = null
        }
    }

    LaunchedEffect(toolState.selectedLassoStrokeIds) {
        if (toolState.selectedLassoStrokeIds.isNotEmpty()) {
            if (isPhotoEditMode) {
                exitPhotoEditMode()
            }
            if (isEyedropperActive) {
                isEyedropperActive = false
            }
        }
    }

    LaunchedEffect(page?.id, content.photos) {
        val currentIds = content.photos.map { it.id }.toSet()
        if (previewPhotoOverride != null && previewPhotoOverride?.id !in currentIds) {
            previewPhotoOverride = null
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

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAddCollagePhoto(uri)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFEBEAE6))
    ) {
        val isWideDevice = maxWidth >= 820.dp
        val showSpreadGutter = toolState.spreadModeEnabled || isWideDevice
        val containerWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val containerHeightPx = with(LocalDensity.current) { maxHeight.toPx() }

        // Full-Bleed Physical Paper & Two-Stage Ink Surface
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("drawing_canvas_surface"),
            factory = { ctx ->
                DrawingSurfaceView(ctx).apply {
                    drawingSurfaceViewRef[0] = this
                    this.onStrokeCompleted = { stroke -> onStrokeCompleted(stroke) }
                    this.onUndoRequested = { onUndo() }
                    this.onRedoRequested = { onRedo() }
                    this.onPinchExitRequested = { onBackToPages() }
                    this.onDrawingActiveChanged = { active ->
                        if (active) selectedPhotoId = null
                        onSetDrawingActive(active)
                    }
                    this.onSmartShapeRecognized = { label -> onSmartShapeBanner(label) }
                    this.onRewindDeltaChanged = { delta -> onRewindDelta(delta) }
                    this.onRewindAngleChanged = { deg -> rewindDialAngleDeg = deg }
                    this.onRewindActiveChanged = { active, rewindingBack ->
                        isRewindActive = active
                        if (active) {
                            isRewindingBack = rewindingBack
                        }
                    }
                    this.onEyedropperColorPicked = { argb ->
                        isEyedropperActive = false
                        onSelectColor(argb)
                    }
                    this.onLassoSelectionChanged = { ids ->
                        if (ids.isNotEmpty()) {
                            exitPhotoEditMode()
                            isEyedropperActive = false
                        }
                        onLassoSelectionChanged(ids)
                    }
                    this.onLassoTransformCommitted = { ids, dx, dy, sc, rot, px, py, aspectRatio ->
                        onLassoTransformCommitted(ids, dx, dy, sc, rot, px, py, aspectRatio)
                    }
                    this.onViewportChanged = { sc, ox, oy ->
                        viewportState.update(sc, ox, oy)
                    }
                    this.onViewportTransformingChanged = { transforming ->
                        viewportState.isTransforming = transforming
                    }
                }
            },
            update = { view ->
                view.updateState(
                    strokes = content.strokes,
                    photos = displayPhotos,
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
                    eyedropperActive = isEyedropperActive,
                    loupeActive = isLoupeActive,
                    loupeMagnification = loupeMagnification
                )
            }
        )

        // Explicit Photo Edit Mode Overlay (only active when editing photos; normal mode lets DrawingSurfaceView handle all touches)
        if (isPhotoEditMode && content.photos.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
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
                    PhotoEditFloatingCapsule(
                        item = selectedDisplayPhoto,
                        containerWidthPx = containerWidthPx,
                        containerHeightPx = containerHeightPx,
                        viewportState = viewportState,
                        onCycleCropShape = {
                            val nextShape = when (selectedDisplayPhoto.cropShape) {
                                "RECT" -> "ROUNDED"
                                "ROUNDED" -> "FREEHAND_OVAL"
                                else -> "RECT"
                            }
                            previewPhotoOverride = null
                            onUpdateCollagePhoto(selectedDisplayPhoto.copy(cropShape = nextShape))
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

        // Floating Editorial Note Text Layer
        content.notes.forEach { note ->
            FloatingTextNoteItem(
                note = note,
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                viewportState = viewportState,
                onEdit = { editingNote = note },
                onMove = { nx, ny -> onMoveTextNote(note.id, nx, ny) },
                onToggleChecklistItem = { lineIdx -> onToggleChecklistItem?.invoke(note.id, lineIdx) }
            )
        }

        // Adapt top bar chrome contrast smoothly for rich rainbow pages (e.g. crimson red, teal, cobalt)
        val basePaperInt = PaperRenderer.getPaperBaseColor(template, content.pageBackgroundArgb)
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
            isDrawingActive = toolState.isDrawingActive,
            viewportState = viewportState,
            hasPhotos = content.photos.isNotEmpty(),
            isPhotoEditMode = isPhotoEditMode,
            isLoupeActive = isLoupeActive,
            loupeMagnification = loupeMagnification,
            canUndo = canUndo,
            canRedo = canRedo,
            chromeTint = chromeTint,
            chromePillBg = chromePillBg,
            adaptiveBadgeBg = adaptiveBadgeBg,
            adaptiveBadgeBorder = adaptiveBadgeBorder,
            onBackToPages = onBackToPages,
            onResetZoom = { drawingSurfaceViewRef[0]?.animateViewportBackToIdentity() },
            onEnterPhotoEditMode = { enterPhotoEditMode() },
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
            onUndo = onUndo,
            onRedo = onRedo
        )

        // Unified Top-Center Floating Mode Arbitration (strictly at most one banner at top = 56.dp)
        val showEyedropperBanner = isEyedropperActive
        val showPhotoEditBanner = !showEyedropperBanner && isPhotoEditMode && content.photos.isNotEmpty()
        val showLassoBanner = !showEyedropperBanner && !showPhotoEditBanner && toolState.selectedLassoStrokeIds.isNotEmpty()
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
                        text = "吸管取色中 · 在画布任意位置滑动取色",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFFFFB49E),
                        modifier = Modifier.clickable { isEyedropperActive = false }
                    )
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
                hasStepped = toolState.rewindIndicatorDelta != 0
            )
        }

        // Lasso Selection Floating Action Pill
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
                shape = RoundedCornerShape(20.dp),
                color = InkCharcoal.copy(alpha = 0.90f),
                shadowElevation = 8.dp,
                modifier = Modifier.testTag("lasso_action_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "已圈选 ${toolState.selectedLassoStrokeIds.size} 笔",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(start = 6.dp, end = 4.dp)
                    )
                    IconButton(onClick = onDuplicateLasso) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDeleteLasso) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", tint = Color(0xFFFFA599), modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { onLassoSelectionChanged(emptySet()) }) {
                        Icon(Icons.Rounded.Check, contentDescription = "完成", tint = Color(0xFF9DE0AD), modifier = Modifier.size(18.dp))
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
                            PhotoEditActionChip(
                                icon = Icons.Rounded.Crop,
                                label = "轮廓",
                                highlighted = false,
                                accent = Color.White,
                                testTag = "photo_edit_crop_banner_button",
                                onClick = {
                                    selectedPhotoId = activeEditPhoto.id
                                    val nextShape = when (activeEditPhoto.cropShape) {
                                        "RECT" -> "ROUNDED"
                                        "ROUNDED" -> "FREEHAND_OVAL"
                                        else -> "RECT"
                                    }
                                    onUpdateCollagePhoto(activeEditPhoto.copy(cropShape = nextShape))
                                }
                            )
                            PhotoEditActionChip(
                                icon = Icons.Rounded.DeleteOutline,
                                label = "删除",
                                highlighted = false,
                                accent = Color(0xFFFFA599),
                                testTag = "photo_edit_delete_banner_button",
                                onClick = {
                                    if (selectedPhotoId == activeEditPhoto.id) selectedPhotoId = null
                                    onDeleteCollagePhoto(activeEditPhoto.id)
                                }
                            )
                        }
                    }
                }
            }
        }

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
                isLoupeActive = false
                val nextEyedropper = !isEyedropperActive
                if (nextEyedropper && toolState.selectedLassoStrokeIds.isNotEmpty()) {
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
            onSetTrayExpanded = onSetTrayExpanded,
            onPickPhoto = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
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
            onAddTextNote = { showNewNoteDialog = true },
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
    }

    if (showTemplateSheet) {
        var applyWholeJournal by remember { mutableStateOf(false) }
        ModalBottomSheet(
            onDismissRequest = { showTemplateSheet = false },
            containerColor = StudioCardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text("纸张底色、模板与纸纹质感", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
                Spacer(modifier = Modifier.height(10.dp))

                Text("手帐彩页底色", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PageTintCatalog.swatches.forEach { (tintArgb, label) ->
                        val selected = content.pageBackgroundArgb == tintArgb
                        val previewColor = tintArgb?.let { Color(it) } ?: Color(PaperRenderer.getPaperBaseColor(template))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(previewColor)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) TerracottaPrimary else StudioTrayBorder,
                                        shape = CircleShape
                                    )
                                    .clickable { onSetPageBackgroundTint(tintArgb) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = label,
                                        tint = if (tintArgb in listOf(0xFFC9262FL, 0xFF28A994L, 0xFFA282D8L, 0xFF4783C9L)) Color.White else InkCharcoal,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("冷压纸纹肌理", style = MaterialTheme.typography.titleMedium)
                        Text("模拟真实棉浆纸张的细腻凹凸感", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                    }
                    Switch(checked = grainEnabled, onCheckedChange = onToggleGrain)
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("应用到整本笔记本", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                    Switch(checked = applyWholeJournal, onCheckedChange = { applyWholeJournal = it })
                }

                Spacer(modifier = Modifier.height(12.dp))

                PaperTemplate.entries.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { tmpl ->
                            val isSelected = tmpl == template
                            Surface(
                                onClick = {
                                    onApplyTemplate(tmpl, applyWholeJournal)
                                    showTemplateSheet = false
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                                border = BorderStroke(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) TerracottaPrimary else StudioTrayBorder
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(tmpl.label, style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(tmpl.description, style = MaterialTheme.typography.labelMedium, color = InkMuted)
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showExportSheet) {
        var transparentBg by remember { mutableStateOf(false) }
        ModalBottomSheet(
            onDismissRequest = { showExportSheet = false },
            containerColor = StudioCardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text("导出当前高清画页", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
                Text("1536 × 2048 高清分辨率输出", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("透明背景（仅 PNG）", style = MaterialTheme.typography.titleSmall)
                        Text("关闭则保留真实纸张底纹与肌理", style = MaterialTheme.typography.labelMedium, color = InkMuted)
                    }
                    Switch(checked = transparentBg, onCheckedChange = { transparentBg = it })
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            showExportSheet = false
                            onExportImage(true, transparentBg)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                    ) {
                        Text("导出高清 PNG")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportSheet = false
                            onExportImage(false, false)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("导出高清 JPG")
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showNewNoteDialog || editingNote != null) {
        val current = editingNote
        TextNoteEditorDialog(
            initial = current,
            defaultColorArgb = toolState.activeColorArgb,
            onDismiss = {
                showNewNoteDialog = false
                editingNote = null
            },
            onSave = { text, fontStyle, color, fontSize, bgTint, blockStyle ->
                val normalized = PaperNoteFormatter.convertTextForBlockStyle(text, blockStyle)
                if (onSaveTextNoteWithStyle != null) {
                    onSaveTextNoteWithStyle(current?.id, normalized, fontStyle, color, fontSize, bgTint, blockStyle)
                } else {
                    onSaveTextNote(current?.id, normalized, fontStyle, color, fontSize, bgTint)
                }
                showNewNoteDialog = false
                editingNote = null
            },
            onDelete = current?.let {
                {
                    onDeleteTextNote(it.id)
                    editingNote = null
                }
            }
        )
    }
}

@Composable
private fun CanvasTopBar(
    isDrawingActive: Boolean,
    viewportState: CanvasViewportState,
    hasPhotos: Boolean,
    isPhotoEditMode: Boolean,
    isLoupeActive: Boolean,
    loupeMagnification: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    chromeTint: Color,
    chromePillBg: Color,
    adaptiveBadgeBg: Color,
    adaptiveBadgeBorder: Color,
    onBackToPages: () -> Unit,
    onResetZoom: () -> Unit,
    onEnterPhotoEditMode: () -> Unit,
    onCycleLoupeMagnification: () -> Unit,
    onCloseLoupe: () -> Unit,
    onToggleLoupe: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit
) {
    val isPinchedOut by remember(viewportState) {
        derivedStateOf { viewportState.scale < 0.98f }
    }
    val shouldHideChrome = isDrawingActive || viewportState.isTransforming || isPinchedOut
    val topBarAlphaState = animateFloatAsState(
        targetValue = if (shouldHideChrome) 0f else 1f,
        animationSpec = tween(durationMillis = if (shouldHideChrome) 140 else 220),
        label = "paperChromeDissolve"
    )

    Row(
        modifier = Modifier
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
                .size(40.dp)
                .clip(CircleShape)
                .background(chromePillBg)
                .testTag("canvas_back_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.action_back_to_pages),
                tint = chromeTint.copy(alpha = 0.80f),
                modifier = Modifier.size(20.dp)
            )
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
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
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
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = !shouldHideChrome) {
                                        onCloseLoupe()
                                    }
                                    .testTag("loupe_close_button"),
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

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = onToggleLoupe,
                enabled = !shouldHideChrome,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (isLoupeActive) TerracottaPrimary.copy(alpha = 0.18f) else chromePillBg
                    )
                    .testTag("canvas_loupe_toggle_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.ZoomIn,
                    contentDescription = if (isLoupeActive) "关闭放大镜" else "开启放大镜",
                    tint = if (isLoupeActive) TerracottaPrimary else chromeTint.copy(alpha = 0.80f),
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onUndo,
                enabled = canUndo && !shouldHideChrome,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (canUndo) chromePillBg else Color.Transparent)
                    .testTag("canvas_undo_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = stringResource(R.string.action_undo),
                    tint = chromeTint.copy(alpha = if (canUndo) 0.82f else 0.24f),
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = onRedo,
                enabled = canRedo && !shouldHideChrome,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (canRedo) chromePillBg else Color.Transparent)
                    .testTag("canvas_redo_button")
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
private fun PaperRewindClockDial(
    dialAngleDeg: Float,
    isRewindingBack: Boolean,
    hasStepped: Boolean
) {
    val label = when {
        !hasStepped -> stringResource(R.string.rewind_dial_title)
        isRewindingBack -> stringResource(R.string.rewind_dial_undo)
        else -> stringResource(R.string.rewind_dial_redo)
    }
    Box(
        modifier = Modifier
            .size(124.dp)
            .shadow(14.dp, CircleShape, ambientColor = Color(0x33000000))
            .clip(CircleShape)
            .background(Color(0xE8F8F6F1))
            .border(1.dp, Color(0xFFDAD6CC), CircleShape)
            .testTag("paper_rewind_clock_dial"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(116.dp)) {
            val r = size.minDimension * 0.5f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            // Outer fine ring
            drawCircle(
                color = InkCharcoal.copy(alpha = 0.14f),
                radius = r - 4f,
                center = center,
                style = Stroke(width = 1.5f)
            )

            // 24 radial vintage clock ticks
            for (i in 0 until 24) {
                val a = (i / 24.0) * 2.0 * PI
                val isQuarter = i % 6 == 0
                val inner = r - if (isQuarter) 16f else 10f
                val outer = r - 5f
                drawLine(
                    color = InkCharcoal.copy(alpha = if (isQuarter) 0.55f else 0.25f),
                    start = Offset(center.x + (cos(a) * inner).toFloat(), center.y + (sin(a) * inner).toFloat()),
                    end = Offset(center.x + (cos(a) * outer).toFloat(), center.y + (sin(a) * outer).toFloat()),
                    strokeWidth = if (isQuarter) 2.2f else 1.2f,
                    cap = StrokeCap.Round
                )
            }

            // Live rotating Rewind clock hand
            val rad = Math.toRadians((dialAngleDeg - 90f).toDouble())
            drawLine(
                color = TerracottaPrimary,
                start = center,
                end = Offset(
                    center.x + (cos(rad) * (r - 18f)).toFloat(),
                    center.y + (sin(rad) * (r - 18f)).toFloat()
                ),
                strokeWidth = 3.2f,
                cap = StrokeCap.Round
            )
            drawCircle(TerracottaPrimary, radius = 4.5f, center = center)
        }

        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = InkCharcoal.copy(alpha = 0.72f),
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

    val shape = when (item.cropShape) {
        "FREEHAND_OVAL" -> GenericShape { size, _ ->
            addOval(Rect(0f, 0f, size.width, size.height))
        }
        "ROUNDED" -> RoundedCornerShape(with(density) { transform.cornerRadiusPx.toDp() })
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
    onCycleCropShape: () -> Unit,
    onDelete: () -> Unit
) {
    val viewScale = viewportState.scale
    val viewOffsetX = viewportState.offsetX
    val viewOffsetY = viewportState.offsetY
    val density = LocalDensity.current
    val fallbackCapsuleW = with(density) { 96.dp.toPx() }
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

@Composable
private fun FloatingTextNoteItem(
    note: CanvasTextNote,
    containerWidthPx: Float,
    containerHeightPx: Float,
    viewportState: CanvasViewportState,
    onEdit: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onToggleChecklistItem: (Int) -> Unit
) {
    val viewScale = viewportState.scale
    val viewOffsetX = viewportState.offsetX
    val viewOffsetY = viewportState.offsetY
    var nx by remember(note.id, note.x) { mutableFloatStateOf(note.x) }
    var ny by remember(note.id, note.y) { mutableFloatStateOf(note.y) }

    val fontStyle = NoteFontStyle.entries.firstOrNull { it.name == note.fontStyle }
        ?: NoteFontStyle.HANDWRITING
    val blockStyle = PaperNoteFormatter.resolveBlockStyle(note.blockStyle)
    val fontFamily = when (fontStyle) {
        NoteFontStyle.HANDWRITING -> CaveatFont
        NoteFontStyle.SERIF -> PlayfairDisplayFont
        NoteFontStyle.SANS -> PlusJakartaSansFont
        NoteFontStyle.MONO -> JetBrainsMonoFont
    }

    val clampedScale = viewScale.coerceIn(0.75f, 1.8f)
    val effectiveSizeSp = PaperNoteFormatter.effectiveFontSizeSp(note.fontSizeSp, blockStyle) * clampedScale
    val xPx = (nx * containerWidthPx * viewScale + viewOffsetX).roundToInt()
    val yPx = (ny * containerHeightPx * viewScale + viewOffsetY).roundToInt()
    val bgTint = Color(note.backgroundTintArgb)
    val inkColor = Color(note.colorArgb)

    Box(
        modifier = Modifier
            .offset { IntOffset(xPx, yPx) }
            .clip(RoundedCornerShape(10.dp))
            .background(bgTint)
            .clickable { onEdit() }
            .pointerInput(note.id) {
                detectDragGestures(
                    onDragEnd = { onMove(nx, ny) }
                ) { change, dragAmount ->
                    change.consume()
                    nx = (nx + dragAmount.x / (containerWidthPx * viewScale)).coerceIn(0.02f, 0.85f)
                    ny = (ny + dragAmount.y / (containerHeightPx * viewScale)).coerceIn(0.02f, 0.90f)
                }
            }
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .testTag("floating_text_note_${note.id}")
    ) {
        if (blockStyle == NoteBlockStyle.CHECKLIST) {
            val checklistItems = remember(note.text) { PaperNoteFormatter.parseChecklistItems(note.text) }
            Column(verticalArrangement = Arrangement.spacedBy((5f * clampedScale).dp)) {
                checklistItems.forEach { item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy((8f * clampedScale).dp)
                    ) {
                        val circleSize = (18f * clampedScale).coerceIn(14f, 28f).dp
                        Box(
                            modifier = Modifier
                                .size((24f * clampedScale).coerceIn(20f, 34f).dp)
                                .clip(CircleShape)
                                .clickable { onToggleChecklistItem(item.lineIndex) }
                                .testTag("checklist_toggle_${note.id}_${item.lineIndex}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(circleSize)
                                    .clip(CircleShape)
                                    .background(if (item.checked) TerracottaPrimary else Color.Transparent)
                                    .border(
                                        width = if (item.checked) 0.dp else 1.6.dp,
                                        color = if (item.checked) Color.Transparent else inkColor.copy(alpha = 0.65f),
                                        shape = CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (item.checked) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已完成",
                                        tint = Color.White,
                                        modifier = Modifier.size((12f * clampedScale).coerceIn(10f, 18f).dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = item.text,
                            color = if (item.checked) Color(0xFF8E8A84) else inkColor,
                            fontFamily = fontFamily,
                            fontSize = effectiveSizeSp.sp,
                            lineHeight = (effectiveSizeSp * 1.26f).sp,
                            textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
                            modifier = Modifier.testTag("checklist_item_text_${note.id}_${item.lineIndex}")
                        )
                    }
                }
            }
        } else {
            Text(
                text = note.text,
                color = inkColor,
                fontFamily = fontFamily,
                fontWeight = if (PaperNoteFormatter.isBold(blockStyle)) FontWeight.Bold else FontWeight.Normal,
                fontSize = effectiveSizeSp.sp,
                letterSpacing = if (blockStyle == NoteBlockStyle.HEADING) (-0.3).sp else 0.sp,
                lineHeight = (effectiveSizeSp * if (blockStyle == NoteBlockStyle.HEADING) 1.18f else 1.32f).sp
            )
        }
    }
}

@Composable
internal fun TextNoteEditorDialog(
    initial: CanvasTextNote?,
    defaultColorArgb: Long,
    onDismiss: () -> Unit,
    onSave: (String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit,
    onDelete: (() -> Unit)?
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioCardSurface,
        title = { Text(if (initial == null) stringResource(R.string.action_add_text) else "编辑便签文字", style = MaterialTheme.typography.headlineMedium) },
        text = {
            TextNoteEditorBody(
                initial = initial,
                defaultColorArgb = defaultColorArgb,
                onDismiss = onDismiss,
                onSave = onSave,
                onDelete = onDelete,
                showInlineActions = true
            )
        },
        confirmButton = {},
        dismissButton = {}
    )
}

@Composable
internal fun TextNoteEditorBody(
    initial: CanvasTextNote?,
    defaultColorArgb: Long,
    onDismiss: () -> Unit,
    onSave: (String, NoteFontStyle, Long, Float, Long, NoteBlockStyle) -> Unit,
    onDelete: (() -> Unit)?,
    showInlineActions: Boolean = true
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

    val bgOptions = listOf(
        0x00000000L to "透明",
        0xDDFBF3D5L to "鹅黄便签",
        0xDDE8F0E6L to "豆绿便签",
        0xDDF7E4E0L to "樱粉便签"
    )

    val placeholderText = when (blockStyle) {
        NoteBlockStyle.HEADING -> "输入醒目手帐标题…"
        NoteBlockStyle.CHECKLIST -> "每行输入一项待办（支持 - [ ] / - [x]），保存后可在画布点击勾选…"
        NoteBlockStyle.BODY -> "写下一句手帐灵感或标注…"
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            NoteBlockStyle.entries.forEach { option ->
                val selected = option == blockStyle
                Surface(
                    onClick = {
                        if (blockStyle != option) {
                            text = PaperNoteFormatter.convertTextForBlockStyle(text, option)
                            blockStyle = option
                        }
                    },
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
            onValueChange = { text = it },
            placeholder = { Text(placeholderText) },
            minLines = if (blockStyle == NoteBlockStyle.CHECKLIST) 3 else 2,
            maxLines = 6,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("note_text_input")
        )

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            NoteFontStyle.entries.forEach { option ->
                val selected = option == style
                Surface(
                    onClick = { style = option },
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
                onValueChange = { fontSize = it },
                valueRange = 14f..36f,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PaletteCatalog.curatedGroups[0].colors.forEach { argb ->
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (argb == colorArgb) 2.5.dp else 1.dp,
                            color = if (argb == colorArgb) TerracottaPrimary else Color.White,
                            shape = CircleShape
                        )
                        .clickable { colorArgb = argb }
                )
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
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

        if (showInlineActions) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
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
