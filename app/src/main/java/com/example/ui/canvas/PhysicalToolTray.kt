package com.example.ui.canvas

import androidx.compose.ui.res.stringResource
import com.example.InkPaperApplication
import com.example.R

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotTouch
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import com.example.data.local.CUSTOM_PALETTE_SLOTS_PER_PAGE
import com.example.data.local.CustomPaletteWriteResult
import com.example.data.local.PreferencesRepository
import com.example.data.local.applyCustomPaletteFavoriteAdd
import com.example.data.local.applyCustomPaletteSlotAssignment
import com.example.data.local.applyCustomPaletteSlotSwap
import com.example.data.local.defaultCustomPalettePages
import com.example.data.local.defaultCustomPaletteSlotPages
import com.example.data.local.normalizeCustomPaletteSlotPage
import com.example.data.model.BrushTool
import com.example.data.model.EraserSoftness
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.SpotlightMode
import com.example.engine.PaperRenderer
import com.example.engine.RollerPattern
import com.example.ui.CanvasToolState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Lightweight internal instrumentation hook used by Robolectric recomposition regression tests
 * to observe recompositions and hit-test invocations in [PhysicalToolTray] without affecting
 * production performance (a single null check when no tracker is provided).
 */
internal val LocalTrayRecompositionTracker = staticCompositionLocalOf<((String) -> Unit)?> { null }

private enum class TrayDrawer {
    NONE, COLOR, PHOTO, TEMPLATE
}

internal data class PaletteDrawerPage(
    val id: String,
    val title: String,
    val colors: List<Long>,
    val slots: List<Long?> = colors,
    val isCustom: Boolean,
    val customPageIndex: Int = -1
)

private data class PendingCustomPaletteDeleteConfirmation(
    val customPageIndex: Int,
    val pageTitle: String,
    val isClearOnly: Boolean
)

internal val SWATCH_DRAG_DELETE_VERTICAL_THRESHOLD_DP = 44.dp
internal val SWATCH_DRAG_EDGE_PAGING_ZONE_DP = 28.dp
internal const val SWATCH_DRAG_EDGE_PAGING_DELAY_MS = 350L
internal val COLLAPSED_TRAY_HANDLE_PILL_WIDTH_DP = 44.dp
internal val COLLAPSED_TRAY_HANDLE_PILL_HEIGHT_DP = 4.dp
internal val COLLAPSED_TRAY_HANDLE_TOUCH_WIDTH_DP = 80.dp
internal val COLLAPSED_TRAY_HANDLE_TOUCH_HEIGHT_DP = 48.dp
internal val COLLAPSED_TRAY_HANDLE_BOTTOM_PADDING_DP = 8.dp
internal val COLLAPSED_TRAY_HANDLE_DRAG_EXPAND_THRESHOLD_DP = 12.dp
internal const val COLLAPSED_TRAY_HANDLE_IDLE_ALPHA = 0.88f
internal const val COLLAPSED_TRAY_HANDLE_DRAWING_ALPHA = 0.14f
internal const val TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS = 380L

internal fun shouldAutoHideMainTray(
    isDrawingActive: Boolean,
    showColorMixer: Boolean,
    shouldAutoHideForChrome: Boolean = false
): Boolean {
    if (showColorMixer) return false
    return isDrawingActive || shouldAutoHideForChrome
}

internal fun resolveCollapsedTrayHandleTargetAlpha(isDrawingActive: Boolean): Float {
    return if (isDrawingActive) {
        COLLAPSED_TRAY_HANDLE_DRAWING_ALPHA
    } else {
        COLLAPSED_TRAY_HANDLE_IDLE_ALPHA
    }
}

internal fun isSwatchDragInDeleteZone(
    pointerY: Float,
    stripBoundsInRoot: Rect,
    verticalThresholdPx: Float
): Boolean {
    if (stripBoundsInRoot.isEmpty) return false
    return pointerY < stripBoundsInRoot.top - verticalThresholdPx ||
        pointerY > stripBoundsInRoot.bottom + verticalThresholdPx
}

internal fun computeSwatchDragEdgePagingDirection(
    pointerX: Float,
    stripBoundsInRoot: Rect,
    edgeZonePx: Float
): Int {
    if (stripBoundsInRoot.isEmpty || edgeZonePx <= 0f) return 0
    val clampedEdgePx = edgeZonePx.coerceAtMost(stripBoundsInRoot.width * 0.45f)
    return when {
        pointerX >= stripBoundsInRoot.left && pointerX <= stripBoundsInRoot.left + clampedEdgePx -> -1
        pointerX <= stripBoundsInRoot.right && pointerX >= stripBoundsInRoot.right - clampedEdgePx -> 1
        else -> 0
    }
}

internal fun resolveEffectiveMixerBowlBounds(
    externalMixerBowlBoundsInRoot: Rect,
    inlineMixerBowlBoundsInRoot: Rect,
    showColorMixer: Boolean,
    isColorDrawerActive: Boolean
): Rect = when {
    !externalMixerBowlBoundsInRoot.isEmpty -> externalMixerBowlBoundsInRoot
    showColorMixer && isColorDrawerActive -> inlineMixerBowlBoundsInRoot
    else -> Rect.Zero
}

internal fun applyCustomPaletteSlotMoveAcrossPages(
    pages: List<List<Long?>>,
    fromPageIndex: Int,
    fromSlotIndex: Int,
    toPageIndex: Int,
    toSlotIndex: Int
): Pair<List<List<Long?>>, Boolean> {
    if (fromPageIndex !in pages.indices || toPageIndex !in pages.indices) return pages to false
    if (fromSlotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE ||
        toSlotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE
    ) return pages to false
    if (fromPageIndex == toPageIndex) {
        return applyCustomPaletteSlotSwap(pages, fromPageIndex, fromSlotIndex, toSlotIndex)
    }
    val mutablePages = pages.map { normalizeCustomPaletteSlotPage(it).toMutableList() }.toMutableList()
    val sourceColor = mutablePages[fromPageIndex][fromSlotIndex] ?: return pages to false
    val targetColor = mutablePages[toPageIndex][toSlotIndex]
    val duplicateInTarget = mutablePages[toPageIndex].withIndex().any { (idx, existing) ->
        idx != toSlotIndex && existing == sourceColor
    }
    val duplicateInSource = targetColor != null && mutablePages[fromPageIndex].withIndex().any { (idx, existing) ->
        idx != fromSlotIndex && existing == targetColor
    }
    if (duplicateInTarget || duplicateInSource) return pages to false
    mutablePages[toPageIndex][toSlotIndex] = sourceColor
    mutablePages[fromPageIndex][fromSlotIndex] = targetColor
    return mutablePages.map { it.toList() } to true
}

private enum class TraySwatchDragSource {
    CUSTOM_SWATCH_REORDER,
    PRESET_SWATCH_DRAG,
    COLOR_WELL_TO_SLOT,
    MIXER_CENTER_BEAD_TO_SLOT
}

private data class ActiveTraySwatchDragSession(
    val sessionId: Long,
    val source: TraySwatchDragSource,
    val argb: Long,
    val sourcePageIndex: Int,
    val sourceSlotIndex: Int
)

private enum class SwatchPressOutcome {
    TAP,
    YIELDED_TO_PAGER,
    CANCELLED
}

internal fun buildPaletteDrawerPages(
    favoriteColors: List<Long>,
    customPalettePages: List<List<Long>>?,
    customPaletteSlotPages: List<List<Long?>>? = null
): List<PaletteDrawerPage> {
    val curated = PaletteCatalog.curatedGroups.map { group ->
        PaletteDrawerPage(
            id = "curated_${group.id}",
            title = group.name,
            colors = group.colors,
            slots = group.colors,
            isCustom = false
        )
    }
    val resolvedCustomSlotPages: List<List<Long?>> = when {
        customPaletteSlotPages != null -> customPaletteSlotPages
            .ifEmpty { listOf(List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null }) }
            .map { normalizeCustomPaletteSlotPage(it) }
        customPalettePages != null -> defaultCustomPaletteSlotPages(customPalettePages)
        favoriteColors.isEmpty() -> listOf(List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null })
        else -> defaultCustomPaletteSlotPages(favoriteColors.chunked(CUSTOM_PALETTE_SLOTS_PER_PAGE))
    }
    val appContext = InkPaperApplication.requireAppContext()
    val custom = resolvedCustomSlotPages.mapIndexed { idx, slotPage ->
        val title = if (resolvedCustomSlotPages.size == 1) {
            appContext.getString(R.string.tray_custom_palette_title)
        } else {
            appContext.getString(R.string.tray_custom_palette_title_numbered, idx + 1)
        }
        PaletteDrawerPage(
            id = "custom_$idx",
            title = title,
            colors = slotPage.filterNotNull(),
            slots = slotPage,
            isCustom = true,
            customPageIndex = idx
        )
    }
    return curated + custom
}

private val TrayDarkTop = Color(0xFF26262B)
private val TrayDarkBottom = Color(0xFF19191D)
private val TrayEdgeFadeColor = Color(0xFF202024)
private val DrawerDarkSurface = Color(0xF8242429)
private val DrawerHairline = Color(0xFF3E3E46)
private val TemplateActiveGreen = Color(0xFF34C759)
private val TemplatePlusBlue = Color(0xFF2F80ED)

internal val TRAY_EXPAND_DRAG_THRESHOLD_DP = 24.dp
internal val TRAY_EXPAND_DRAG_MAX_OFFSET_DP = 48.dp
internal val TRAY_COLLAPSE_DRAG_THRESHOLD_DP = 44.dp
internal val TRAY_COLLAPSE_DRAG_MAX_OFFSET_DP = 96.dp
internal val TRAY_BOTTOM_BREATHING_PADDING_DP = 10.dp

internal fun clampCollapsedDragOffset(offsetY: Float, maxUpwardPx: Float): Float {
    val safeMax = maxUpwardPx.coerceAtLeast(0f)
    return offsetY.coerceIn(-safeMax, 0f)
}

internal fun shouldExpandTrayOnUpwardDrag(dragOffsetY: Float, thresholdPx: Float): Boolean {
    return -dragOffsetY > thresholdPx
}

internal fun clampExpandedDragOffset(offsetY: Float, maxDownwardPx: Float): Float {
    val safeMax = maxDownwardPx.coerceAtLeast(0f)
    return offsetY.coerceIn(0f, safeMax)
}

internal fun shouldCollapseTrayOnDownwardDrag(dragOffsetY: Float, thresholdPx: Float): Boolean {
    return dragOffsetY > thresholdPx
}

/**
 * 1:1 Matte Dark Charcoal Paper Physical Tool Tray + 3 Mutually-Exclusive Slide-Up Drawers (00:29–00:43):
 * - Flush-bottom charcoal bar (#28282C -> #1D1D20) with hairline top rim; swipe down to hide completely (00:43)
 * - Exact left-to-right lineup:
 *   Eraser, Fountain Pen, Pencil, Marker, Watercolor, Fill, Iconic White Double-Loop Scissors (✂), Smudge,
 *   Circular Color Well, Photo Thumbnail Card, Paper Template Card
 * - 3 Slide-Up Dark Drawers directly above the tray:
 *   1. Color Swatch Bar (+ Mixer, circular dots with white active ring, Eyedropper, ••• Palette groups)
 *   2. Photo & Canvas Studio Strip (Photo Picker, Text Note, Export, Palm Rejection, Spread, Page Flip, Clear)
 *   3. Paper Template Strip (Blue + for rainbow page tints & grain, plus 6 visual paper cards with #34C759 green check badge)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhysicalToolTray(
    toolState: CanvasToolState,
    favoriteColors: List<Long>,
    currentTemplate: PaperTemplate,
    grainEnabled: Boolean,
    pageBackgroundArgb: Long?,
    pageIndexLabel: String,
    palmRejectionEnabled: Boolean,
    isEyedropperActive: Boolean,
    onToggleEyedropper: () -> Unit,
    onSelectTool: (BrushTool) -> Unit,
    onToggleEraserSoftness: () -> Unit,
    onSelectColor: (Long) -> Unit,
    onSelectPaletteIndex: (Int) -> Unit,
    onOpenColorMixer: () -> Unit,
    onCloseColorMixer: () -> Unit = {},
    onSaveFavoriteColor: (Long) -> Unit = {},
    customPalettePages: List<List<Long>>? = null,
    onAddColorToCustomPalettePage: (Int, Long) -> Unit = { _, argb -> onSaveFavoriteColor(argb) },
    onReplaceCustomPaletteColor: (Int, Int, Long) -> Unit = { _, _, _ -> },
    onRemoveCustomPaletteColor: (Int, Int) -> Unit = { _, _ -> },
    onCreateCustomPalettePage: () -> Unit = {},
    onDeleteCustomPalettePage: (Int) -> Unit = {},
    customPaletteSlotPages: List<List<Long?>>? = null,
    onAssignCustomPaletteSlot: ((Int, Int, Long) -> CustomPaletteWriteResult)? = null,
    onReorderCustomPaletteSlot: ((Int, Int, Int) -> Boolean)? = null,
    onMoveCustomPaletteSlotAcrossPages: ((fromPage: Int, fromSlot: Int, toPage: Int, toSlot: Int) -> Boolean)? = null,
    mixerBowlBoundsInRoot: Rect = Rect.Zero,
    onDropColorIntoMixer: ((Long) -> Unit)? = null,
    onSetTrayExpanded: (Boolean) -> Unit,
    onPickPhoto: () -> Unit,
    hasPhotos: Boolean = false,
    isPhotoEditMode: Boolean = false,
    isDrawingActive: Boolean = toolState.isDrawingActive,
    shouldAutoHideForChrome: Boolean = false,
    shouldAutoHideForChromeProvider: (() -> Boolean)? = null,
    onTogglePhotoEditMode: () -> Unit = {},
    onAddTextNote: () -> Unit,
    onOpenExport: () -> Unit,
    onTogglePalmRejection: () -> Unit,
    onToggleSpreadMode: () -> Unit,
    onFlipPage: (Int) -> Unit,
    onClearCanvas: () -> Unit,
    onApplyTemplate: (PaperTemplate, Boolean) -> Unit,
    onToggleGrain: (Boolean) -> Unit,
    onSetPageTint: (Long?) -> Unit,
    onTogglePaperGrain: ((Boolean, Boolean) -> Unit)? = null,
    onSetPageBackgroundTint: ((Long?, Boolean) -> Unit)? = null,
    preferencesRepository: PreferencesRepository? = null,
    eyedropperSelectedColorEvent: Pair<Int, Long>? = null,
    onEyedropperSelectedColorEventConsumed: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val recompositionTracker = LocalTrayRecompositionTracker.current
    recompositionTracker?.invoke("PhysicalToolTray")
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val prefsRepository = remember(context, preferencesRepository) {
        preferencesRepository ?: PreferencesRepository(context)
    }
    val persistedCustomSlotPages by remember(prefsRepository) {
        prefsRepository.customPaletteSlotPagesFlow
    }.collectAsState(initial = null)
    val isBackedByPrefsRepo = remember(customPaletteSlotPages, customPalettePages, persistedCustomSlotPages) {
        customPaletteSlotPages == null &&
            customPalettePages != null &&
            persistedCustomSlotPages != null &&
            persistedCustomSlotPages!!.map { it.filterNotNull() } == customPalettePages
    }
    val resolvedCustomSlotPages: List<List<Long?>> = remember(
        customPaletteSlotPages,
        customPalettePages,
        persistedCustomSlotPages,
        isBackedByPrefsRepo,
        favoriteColors
    ) {
        when {
            customPaletteSlotPages != null -> customPaletteSlotPages
                .ifEmpty { listOf(List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null }) }
                .map { normalizeCustomPaletteSlotPage(it) }
            isBackedByPrefsRepo -> persistedCustomSlotPages!!
            customPalettePages != null -> defaultCustomPaletteSlotPages(customPalettePages)
            else -> defaultCustomPaletteSlotPages(defaultCustomPalettePages(favoriteColors))
        }
    }
    val collapseThresholdPx = with(density) { TRAY_COLLAPSE_DRAG_THRESHOLD_DP.toPx() }
    val collapseMaxOffsetPx = with(density) { TRAY_COLLAPSE_DRAG_MAX_OFFSET_DP.toPx() }
    val swatchDeleteThresholdPx = with(density) { SWATCH_DRAG_DELETE_VERTICAL_THRESHOLD_DP.toPx() }
    val swatchEdgePagingZonePx = with(density) { SWATCH_DRAG_EDGE_PAGING_ZONE_DP.toPx() }
    val activeColor = Color(toolState.activeColorArgb)
    val activeRollerPattern by RollerPatternSelection.activePattern.collectAsState()
    val activeSpotlightMode by SpotlightModeSelection.activeMode.collectAsState()
    val isRulerActive by CanvasRulerSelection.isActive.collectAsState()
    LaunchedEffect(isPhotoEditMode) {
        CanvasRulerSelection.setPhotoEditMode(isPhotoEditMode)
    }
    DisposableEffect(Unit) {
        onDispose {
            CanvasRulerSelection.setPhotoEditMode(false)
            CanvasRulerSelection.setActive(false)
        }
    }
    var openDrawer by remember { mutableStateOf(TrayDrawer.NONE) }
    var showPaletteGroups by remember { mutableStateOf(false) }
    var showTintSubRow by remember { mutableStateOf(false) }
    var showCustomTintSliders by remember { mutableStateOf(false) }
    val initialHsl = remember(pageBackgroundArgb) {
        val seed = pageBackgroundArgb ?: PaperRenderer.getPaperBaseColor(currentTemplate).toLong().and(0xFFFFFFFFL)
        PaperRenderer.argbToHsl(seed)
    }
    var customTintHue by remember { mutableFloatStateOf(initialHsl[0]) }
    var customTintSat by remember { mutableFloatStateOf(initialHsl[1].coerceIn(0.28f, 0.82f)) }
    var customTintLight by remember { mutableFloatStateOf(initialHsl[2].coerceIn(0.18f, 0.94f)) }
    var showClearCanvasConfirmDialog by remember { mutableStateOf(false) }
    var pendingCustomPaletteDelete by remember {
        mutableStateOf<PendingCustomPaletteDeleteConfirmation?>(null)
    }
    var whisperLabel by remember { mutableStateOf<String?>(null) }
    var drawerFeedbackLabel by remember { mutableStateOf<String?>(null) }
    var drawerFeedbackIsWarning by remember { mutableStateOf(false) }
    var drawerFeedbackPulse by remember { mutableIntStateOf(0) }
    var drawerDuplicateHighlight by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var trayRootPosInRoot by remember { mutableStateOf(Offset.Zero) }
    var paletteStripBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    var inlineMixerBowlBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    var pendingExternalMixerInject by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var pendingExternalMixerSelect by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    val preservedInlineMixerSessionRef = remember { arrayOfNulls<InlineColorMixerSessionSnapshot>(1) }
    var lastForwardedEyedropperToken by remember { mutableIntStateOf(0) }
    val nextExternalMixerEventTokens = remember { intArrayOf(0, 0) } // [0]=inject, [1]=select
    val customSlotBoundsInRoot = remember { mutableStateMapOf<Pair<Int, Int>, Rect>() }
    val nextTrayDragSessionId = remember { longArrayOf(0L) }
    var activeTrayDragSession by remember { mutableStateOf<ActiveTraySwatchDragSession?>(null) }
    var activeMixerBeadDragSessionId by remember { mutableStateOf<Long?>(null) }
    var trayDragPointerInRoot by remember { mutableStateOf(Offset.Zero) }
    var paperApplyToWholeJournal by remember { mutableStateOf(false) }

    fun startTraySwatchDrag(
        source: TraySwatchDragSource,
        argb: Long,
        sourcePageIndex: Int,
        sourceSlotIndex: Int,
        pointerInRoot: Offset
    ): Long {
        val sessionId = ++nextTrayDragSessionId[0]
        trayDragPointerInRoot = pointerInRoot
        activeTrayDragSession = ActiveTraySwatchDragSession(
            sessionId = sessionId,
            source = source,
            argb = argb,
            sourcePageIndex = sourcePageIndex,
            sourceSlotIndex = sourceSlotIndex
        )
        return sessionId
    }

    fun updateTraySwatchDragPointer(sessionId: Long, pointerInRoot: Offset): Boolean {
        val current = activeTrayDragSession ?: return false
        if (current.sessionId != sessionId) return false
        trayDragPointerInRoot = pointerInRoot
        return true
    }

    fun clearTraySwatchDrag(sessionId: Long) {
        if (activeTrayDragSession?.sessionId == sessionId) {
            activeTrayDragSession = null
        }
    }

    LaunchedEffect(drawerFeedbackPulse) {
        if (drawerFeedbackPulse > 0) {
            delay(1450)
            drawerFeedbackLabel = null
            drawerDuplicateHighlight = null
        }
    }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val animatedDragOffsetY by animateFloatAsState(
        targetValue = dragOffsetY,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        label = "trayDragOffset"
    )

    val latestShowColorMixer by rememberUpdatedState(toolState.showColorMixer)
    val latestIsEyedropperActive by rememberUpdatedState(isEyedropperActive)
    val latestOnToggleEyedropper by rememberUpdatedState(onToggleEyedropper)
    val latestOnSelectColor by rememberUpdatedState(onSelectColor)
    val latestOnCloseColorMixer by rememberUpdatedState(onCloseColorMixer)
    val latestOnSetTrayExpanded by rememberUpdatedState(onSetTrayExpanded)
    val latestOnEyedropperSelectedColorEventConsumed by rememberUpdatedState(onEyedropperSelectedColorEventConsumed)

    val collapseTray: () -> Unit = {
        activeTrayDragSession = null
        if (latestShowColorMixer) latestOnCloseColorMixer()
        openDrawer = TrayDrawer.NONE
        paperApplyToWholeJournal = false
        latestOnSetTrayExpanded(false)
    }

    LaunchedEffect(openDrawer) {
        if (openDrawer != TrayDrawer.TEMPLATE) {
            paperApplyToWholeJournal = false
        }
    }

    LaunchedEffect(toolState.trayExpanded) {
        if (!toolState.trayExpanded) {
            dragOffsetY = 0f
        }
    }

    LaunchedEffect(toolState.activeTool, toolState.eraserSoftness, activeRollerPattern, activeSpotlightMode) {
        whisperLabel = when (toolState.activeTool) {
            BrushTool.ERASER -> context.getString(R.string.tray_eraser_whisper, toolState.eraserSoftness.label)
            BrushTool.ROLLER -> "${BrushTool.ROLLER.displayName} · ${activeRollerPattern.displayName}"
            BrushTool.SPOTLIGHT -> if (activeSpotlightMode == SpotlightMode.RESTORE_DIM) {
                context.getString(R.string.tray_spotlight_whisper_restore_dim)
            } else {
                context.getString(R.string.tray_spotlight_whisper_highlight)
            }
            else -> "${toolState.activeTool.displayName} · ${toolState.activeTool.shortHint}"
        }
        delay(1200)
        whisperLabel = null
    }

    // Keep color drawer open when inline color mixer is toggled on; clear stale transient events & snapshot when closed
    LaunchedEffect(toolState.showColorMixer) {
        if (toolState.showColorMixer) {
            openDrawer = TrayDrawer.COLOR
        } else {
            pendingExternalMixerInject = null
            pendingExternalMixerSelect = null
            preservedInlineMixerSessionRef[0] = null
        }
    }

    // Route eyedropper color pick events into the active mixer slot (when mixer is open) or global brush color
    LaunchedEffect(eyedropperSelectedColorEvent, toolState.showColorMixer) {
        val event = eyedropperSelectedColorEvent ?: return@LaunchedEffect
        if (event.first > 0 && event.first > lastForwardedEyedropperToken) {
            lastForwardedEyedropperToken = event.first
            if (toolState.showColorMixer) {
                val token = ++nextExternalMixerEventTokens[1]
                pendingExternalMixerSelect = token to event.second
            } else {
                latestOnSelectColor(event.second)
            }
            latestOnEyedropperSelectedColorEventConsumed?.invoke(event.first)
        }
    }

    val effectiveDrawingActive = isDrawingActive || toolState.isDrawingActive
    val latestShouldAutoHideForChrome by rememberUpdatedState(shouldAutoHideForChrome)
    val latestShouldAutoHideForChromeProvider by rememberUpdatedState(shouldAutoHideForChromeProvider)
    val resolvedChromeAutoHide by remember {
        derivedStateOf {
            latestShouldAutoHideForChrome || (latestShouldAutoHideForChromeProvider?.invoke() == true)
        }
    }
    var isDrawingAutoHideHoldActive by remember { mutableStateOf(false) }
    LaunchedEffect(effectiveDrawingActive, toolState.trayExpanded, toolState.showColorMixer) {
        if (!toolState.trayExpanded || toolState.showColorMixer) {
            isDrawingAutoHideHoldActive = false
        } else if (effectiveDrawingActive) {
            isDrawingAutoHideHoldActive = true
        } else if (isDrawingAutoHideHoldActive) {
            delay(TRAY_DRAWING_AUTO_HIDE_RESTORE_DELAY_MS)
            isDrawingAutoHideHoldActive = false
        }
    }
    val rawShouldAutoHideTray = shouldAutoHideMainTray(
        isDrawingActive = effectiveDrawingActive || isDrawingAutoHideHoldActive,
        showColorMixer = toolState.showColorMixer,
        shouldAutoHideForChrome = resolvedChromeAutoHide
    )
    val effectiveTrayAutoHidden = toolState.trayExpanded && rawShouldAutoHideTray
    val isMainTrayVisible = toolState.trayExpanded && !effectiveTrayAutoHidden
    val isColorDrawerActive = !isEyedropperActive && (openDrawer == TrayDrawer.COLOR || toolState.showColorMixer)
    val canShowTraySwatchDrag = isMainTrayVisible && !rawShouldAutoHideTray && isColorDrawerActive

    // Auto-close drawers and clear active swatch drag when tray auto-hides for drawing or chrome-hide (keep inline color mixer open for live swatch testing)
    LaunchedEffect(rawShouldAutoHideTray) {
        if (rawShouldAutoHideTray) {
            activeTrayDragSession = null
            activeMixerBeadDragSessionId = null
            if (openDrawer != TrayDrawer.NONE) {
                openDrawer = TrayDrawer.NONE
            }
        }
    }

    // Clear active swatch drag whenever the tray hides or the color drawer closes
    LaunchedEffect(rawShouldAutoHideTray, isMainTrayVisible, isColorDrawerActive) {
        if (rawShouldAutoHideTray || !isMainTrayVisible || !isColorDrawerActive) {
            activeTrayDragSession = null
            activeMixerBeadDragSessionId = null
        }
    }

    val palettePages = remember(favoriteColors, customPalettePages, resolvedCustomSlotPages) {
        buildPaletteDrawerPages(
            favoriteColors = favoriteColors,
            customPalettePages = customPalettePages,
            customPaletteSlotPages = resolvedCustomSlotPages
        )
    }
    val safePaletteIndex = toolState.activePaletteIndex.coerceIn(0, palettePages.lastIndex)
    val pagerCoroutineScope = rememberCoroutineScope()
    val palettePagerState = rememberPagerState(
        initialPage = safePaletteIndex,
        pageCount = { palettePages.size }
    )
    val latestIsColorDrawerActive by rememberUpdatedState(isColorDrawerActive)

    LaunchedEffect(toolState.showColorMixer, isColorDrawerActive) {
        if (!toolState.showColorMixer || !isColorDrawerActive) {
            inlineMixerBowlBoundsInRoot = Rect.Zero
        }
    }

    val latestResolvedCustomSlotPages by rememberUpdatedState(resolvedCustomSlotPages)
    val latestIsBackedByPrefsRepo by rememberUpdatedState(isBackedByPrefsRepo)
    val latestOnAssignCustomPaletteSlot by rememberUpdatedState(onAssignCustomPaletteSlot)
    val latestOnReorderCustomPaletteSlot by rememberUpdatedState(onReorderCustomPaletteSlot)
    val latestOnMoveCustomPaletteSlotAcrossPages by rememberUpdatedState(onMoveCustomPaletteSlotAcrossPages)
    val latestOnAddColorToCustomPalettePage by rememberUpdatedState(onAddColorToCustomPalettePage)
    val latestOnReplaceCustomPaletteColor by rememberUpdatedState(onReplaceCustomPaletteColor)
    val latestOnRemoveCustomPaletteColor by rememberUpdatedState(onRemoveCustomPaletteColor)
    val latestActiveColorArgb by rememberUpdatedState(toolState.activeColorArgb)
    val latestPalettePages by rememberUpdatedState(palettePages)
    val latestCustomPalettePagesProp by rememberUpdatedState(customPalettePages)
    val latestPaletteStripBounds by rememberUpdatedState(paletteStripBoundsInRoot)
    val latestEffectiveMixerBowlBounds by rememberUpdatedState(
        resolveEffectiveMixerBowlBounds(
            externalMixerBowlBoundsInRoot = mixerBowlBoundsInRoot,
            inlineMixerBowlBoundsInRoot = inlineMixerBowlBoundsInRoot,
            showColorMixer = toolState.showColorMixer,
            isColorDrawerActive = isColorDrawerActive
        )
    )
    val latestOnDropColorIntoMixer by rememberUpdatedState(onDropColorIntoMixer)
    val latestOnOpenColorMixer by rememberUpdatedState(onOpenColorMixer)

    fun showDrawerFeedback(label: String, isWarning: Boolean = false, duplicateSlot: Pair<Int, Int>? = null) {
        drawerFeedbackLabel = label
        drawerFeedbackIsWarning = isWarning
        drawerDuplicateHighlight = duplicateSlot
        drawerFeedbackPulse += 1
    }

    fun assignSlotAndReport(customPageIdx: Int, slotIdx: Int, argb: Long): CustomPaletteWriteResult {
        val explicitHandler = latestOnAssignCustomPaletteSlot
        if (explicitHandler != null) {
            return explicitHandler(customPageIdx, slotIdx, argb)
        }
        val (_, evaluated) = applyCustomPaletteSlotAssignment(
            pages = latestResolvedCustomSlotPages,
            pageIndex = customPageIdx,
            slotIndex = slotIdx,
            argb = argb
        )
        if (latestIsBackedByPrefsRepo) {
            if (evaluated is CustomPaletteWriteResult.SavedToSlot ||
                evaluated is CustomPaletteWriteResult.ReplacedSlot
            ) {
                pagerCoroutineScope.launch {
                    prefsRepository.assignCustomPaletteSlot(customPageIdx, slotIdx, argb)
                }
            }
            return evaluated
        }
        when (evaluated) {
            is CustomPaletteWriteResult.ReplacedSlot -> {
                latestOnReplaceCustomPaletteColor(customPageIdx, slotIdx, argb)
            }
            is CustomPaletteWriteResult.SavedToSlot -> {
                val legacyPageSize = latestCustomPalettePagesProp?.getOrNull(customPageIdx)?.size ?: 0
                if (latestCustomPalettePagesProp != null && slotIdx < legacyPageSize) {
                    latestOnReplaceCustomPaletteColor(customPageIdx, slotIdx, argb)
                } else {
                    latestOnAddColorToCustomPalettePage(customPageIdx, argb)
                }
            }
            else -> Unit
        }
        return evaluated
    }

    fun addFavoriteAndReport(customPageIdx: Int, argb: Long): CustomPaletteWriteResult {
        val (_, evaluated) = applyCustomPaletteFavoriteAdd(
            pages = latestResolvedCustomSlotPages,
            pageIndex = customPageIdx,
            argb = argb
        )
        if (evaluated is CustomPaletteWriteResult.SavedToSlot) {
            val explicitHandler = latestOnAssignCustomPaletteSlot
            if (explicitHandler != null && evaluated.pageIndex == customPageIdx) {
                return explicitHandler(evaluated.pageIndex, evaluated.slotIndex, argb)
            }
            if (latestIsBackedByPrefsRepo) {
                pagerCoroutineScope.launch {
                    prefsRepository.addColorToCustomPalettePage(customPageIdx, argb)
                }
            } else {
                latestOnAddColorToCustomPalettePage(customPageIdx, argb)
            }
        }
        return evaluated
    }

    fun reorderSlotAndReport(customPageIdx: Int, fromSlotIdx: Int, toSlotIdx: Int): Boolean {
        val explicitHandler = latestOnReorderCustomPaletteSlot
        if (explicitHandler != null) {
            return explicitHandler(customPageIdx, fromSlotIdx, toSlotIdx)
        }
        val (_, swapped) = applyCustomPaletteSlotSwap(
            pages = latestResolvedCustomSlotPages,
            pageIndex = customPageIdx,
            fromSlotIndex = fromSlotIdx,
            toSlotIndex = toSlotIdx
        )
        if (swapped && latestIsBackedByPrefsRepo) {
            pagerCoroutineScope.launch {
                prefsRepository.reorderCustomPaletteColor(customPageIdx, fromSlotIdx, toSlotIdx)
            }
        }
        return swapped
    }

    fun moveSlotAcrossPagesAndReport(
        fromPageIdx: Int,
        fromSlotIdx: Int,
        toPageIdx: Int,
        toSlotIdx: Int
    ): Boolean {
        if (fromPageIdx == toPageIdx) {
            return reorderSlotAndReport(fromPageIdx, fromSlotIdx, toSlotIdx)
        }
        val explicitHandler = latestOnMoveCustomPaletteSlotAcrossPages
        if (explicitHandler != null) {
            return explicitHandler(fromPageIdx, fromSlotIdx, toPageIdx, toSlotIdx)
        }
        val currentPages = latestResolvedCustomSlotPages
        val sourceColor = currentPages.getOrNull(fromPageIdx)?.getOrNull(fromSlotIdx) ?: return false
        val targetColor = currentPages.getOrNull(toPageIdx)?.getOrNull(toSlotIdx)
        val (_, moved) = applyCustomPaletteSlotMoveAcrossPages(
            pages = currentPages,
            fromPageIndex = fromPageIdx,
            fromSlotIndex = fromSlotIdx,
            toPageIndex = toPageIdx,
            toSlotIndex = toSlotIdx
        )
        if (!moved) return false
        if (latestIsBackedByPrefsRepo) {
            pagerCoroutineScope.launch {
                if (targetColor == null) {
                    val assignRes = prefsRepository.assignCustomPaletteSlot(toPageIdx, toSlotIdx, sourceColor)
                    if (assignRes is CustomPaletteWriteResult.SavedToSlot ||
                        assignRes is CustomPaletteWriteResult.ReplacedSlot
                    ) {
                        prefsRepository.removeCustomPaletteColor(fromPageIdx, fromSlotIdx)
                    }
                } else {
                    prefsRepository.removeCustomPaletteColor(fromPageIdx, fromSlotIdx)
                    val assignTarget = prefsRepository.assignCustomPaletteSlot(toPageIdx, toSlotIdx, sourceColor)
                    if (assignTarget is CustomPaletteWriteResult.SavedToSlot ||
                        assignTarget is CustomPaletteWriteResult.ReplacedSlot
                    ) {
                        val assignSource = prefsRepository.assignCustomPaletteSlot(fromPageIdx, fromSlotIdx, targetColor)
                        if (assignSource !is CustomPaletteWriteResult.SavedToSlot &&
                            assignSource !is CustomPaletteWriteResult.ReplacedSlot
                        ) {
                            prefsRepository.assignCustomPaletteSlot(toPageIdx, toSlotIdx, targetColor)
                            prefsRepository.assignCustomPaletteSlot(fromPageIdx, fromSlotIdx, sourceColor)
                        }
                    } else {
                        prefsRepository.assignCustomPaletteSlot(fromPageIdx, fromSlotIdx, sourceColor)
                    }
                }
            }
        } else {
            if (targetColor == null) {
                latestOnRemoveCustomPaletteColor(fromPageIdx, fromSlotIdx)
                assignSlotAndReport(toPageIdx, toSlotIdx, sourceColor)
            } else {
                latestOnRemoveCustomPaletteColor(fromPageIdx, fromSlotIdx)
                assignSlotAndReport(toPageIdx, toSlotIdx, sourceColor)
                assignSlotAndReport(fromPageIdx, fromSlotIdx, targetColor)
            }
        }
        return true
    }

    fun injectColorIntoMixerBowl(argb: Long) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val externalHandler = latestOnDropColorIntoMixer
        if (externalHandler != null) {
            externalHandler(argb)
        } else {
            val token = ++nextExternalMixerEventTokens[0]
            pendingExternalMixerInject = token to argb
            if (!latestShowColorMixer) {
                latestOnOpenColorMixer()
            }
        }
        showDrawerFeedback(context.getString(R.string.tray_feedback_injected_mixer), isWarning = false)
    }

    fun tryDropIntoMixerBowl(releasePoint: Offset, argb: Long): Boolean {
        val bounds = latestEffectiveMixerBowlBounds
        if (bounds.isEmpty || !bounds.inflate(20f).contains(releasePoint)) return false
        injectColorIntoMixerBowl(argb)
        return true
    }

    fun reportWriteResultInDrawer(result: CustomPaletteWriteResult) {
        when (result) {
            is CustomPaletteWriteResult.SavedToSlot -> {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                showDrawerFeedback(
                    context.getString(R.string.mixer_feedback_saved_slot, result.slotIndex + 1),
                    isWarning = false
                )
            }
            is CustomPaletteWriteResult.ReplacedSlot -> {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                showDrawerFeedback(
                    context.getString(R.string.mixer_feedback_replaced_slot, result.slotIndex + 1),
                    isWarning = false
                )
            }
            is CustomPaletteWriteResult.DuplicateInPage -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showDrawerFeedback(
                    label = context.getString(R.string.mixer_feedback_duplicate_slot, result.existingSlotIndex + 1),
                    isWarning = true,
                    duplicateSlot = result.pageIndex to result.existingSlotIndex
                )
            }
            is CustomPaletteWriteResult.InvalidSlot -> {
                showDrawerFeedback(
                    result.reason.ifBlank { context.getString(R.string.mixer_feedback_slot_unavailable) },
                    isWarning = true
                )
            }
        }
    }

    fun findHoveredCustomSlot(pointerInRoot: Offset, customPageIndex: Int): Int? {
        recompositionTracker?.invoke("findHoveredCustomSlot_$customPageIndex")
        var bestSlot: Int? = null
        var bestDistSq = Float.MAX_VALUE
        for (slotIdx in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE) {
            val rect = customSlotBoundsInRoot[customPageIndex to slotIdx] ?: continue
            if (!rect.isEmpty && rect.inflate(10f).contains(pointerInRoot)) {
                val center = rect.center
                val dx = pointerInRoot.x - center.x
                val dy = pointerInRoot.y - center.y
                val distSq = dx * dx + dy * dy
                if (distSq < bestDistSq) {
                    bestDistSq = distSq
                    bestSlot = slotIdx
                }
            }
        }
        return bestSlot
    }

    val latestCanShowTraySwatchDrag by rememberUpdatedState(canShowTraySwatchDrag)
    val latestSwatchDeleteThresholdPx by rememberUpdatedState(swatchDeleteThresholdPx)
    val latestSwatchEdgePagingZonePx by rememberUpdatedState(swatchEdgePagingZonePx)

    val visibleTrayDragSession = activeTrayDragSession?.takeIf { canShowTraySwatchDrag }

    val isDragOverMixerBowlState = remember {
        derivedStateOf {
            val drag = activeTrayDragSession?.takeIf { latestCanShowTraySwatchDrag }
                ?: return@derivedStateOf false
            if (drag.source == TraySwatchDragSource.MIXER_CENTER_BEAD_TO_SLOT) {
                return@derivedStateOf false
            }
            val bounds = latestEffectiveMixerBowlBounds
            !bounds.isEmpty && bounds.inflate(20f).contains(trayDragPointerInRoot)
        }
    }

    val isDragInDeleteZoneState = remember {
        derivedStateOf {
            val drag = activeTrayDragSession?.takeIf { latestCanShowTraySwatchDrag }
                ?: return@derivedStateOf false
            drag.source == TraySwatchDragSource.CUSTOM_SWATCH_REORDER &&
                !isDragOverMixerBowlState.value &&
                isSwatchDragInDeleteZone(
                    pointerY = trayDragPointerInRoot.y,
                    stripBoundsInRoot = paletteStripBoundsInRoot,
                    verticalThresholdPx = latestSwatchDeleteThresholdPx
                )
        }
    }

    val edgePagingDirectionState = remember {
        derivedStateOf {
            val drag = activeTrayDragSession?.takeIf { latestCanShowTraySwatchDrag }
                ?: return@derivedStateOf 0
            if (isDragInDeleteZoneState.value || isDragOverMixerBowlState.value) {
                0
            } else if (drag.source == TraySwatchDragSource.MIXER_CENTER_BEAD_TO_SLOT &&
                !paletteStripBoundsInRoot.isEmpty &&
                trayDragPointerInRoot.y < paletteStripBoundsInRoot.top - 24f
            ) {
                // Only edge-page when the center bead has been dragged down into the bottom palette strip
                0
            } else {
                computeSwatchDragEdgePagingDirection(
                    pointerX = trayDragPointerInRoot.x,
                    stripBoundsInRoot = paletteStripBoundsInRoot,
                    edgeZonePx = latestSwatchEdgePagingZonePx
                )
            }
        }
    }

    val hoveredCustomSlotState = remember {
        derivedStateOf<Pair<Int, Int>?> {
            val drag = activeTrayDragSession?.takeIf { latestCanShowTraySwatchDrag }
                ?: return@derivedStateOf null
            if (isDragInDeleteZoneState.value || isDragOverMixerBowlState.value) {
                return@derivedStateOf null
            }
            if (drag.source != TraySwatchDragSource.COLOR_WELL_TO_SLOT &&
                drag.source != TraySwatchDragSource.PRESET_SWATCH_DRAG &&
                drag.source != TraySwatchDragSource.CUSTOM_SWATCH_REORDER &&
                drag.source != TraySwatchDragSource.MIXER_CENTER_BEAD_TO_SLOT
            ) {
                return@derivedStateOf null
            }
            val pages = latestPalettePages
            if (pages.isEmpty()) return@derivedStateOf null
            val currentPageIdx = palettePagerState.currentPage.coerceIn(0, pages.lastIndex)
            val activePage = pages.getOrNull(currentPageIdx) ?: return@derivedStateOf null
            if (!activePage.isCustom) return@derivedStateOf null
            val slotIdx = findHoveredCustomSlot(trayDragPointerInRoot, activePage.customPageIndex)
            slotIdx?.let { activePage.customPageIndex to it }
        }
    }

    val hoveredCustomSlotIndexForMixerState = remember {
        derivedStateOf<Int?> {
            val drag = activeTrayDragSession?.takeIf { latestCanShowTraySwatchDrag }
                ?: return@derivedStateOf null
            if (drag.source != TraySwatchDragSource.MIXER_CENTER_BEAD_TO_SLOT) {
                return@derivedStateOf null
            }
            hoveredCustomSlotState.value?.second
        }
    }

    fun selectPaletteSwatchColor(argb: Long) {
        if (latestShowColorMixer) {
            val token = ++nextExternalMixerEventTokens[1]
            pendingExternalMixerSelect = token to argb
        } else {
            latestOnSelectColor(argb)
        }
    }

    // Bidirectional sync: ViewModel/state activePaletteIndex -> HorizontalPager (with bounds safety)
    var programmaticTargetPage by remember { mutableStateOf<Int?>(null) }
    var programmaticSyncToken by remember { mutableIntStateOf(0) }
    LaunchedEffect(palettePages.size, toolState.activePaletteIndex, isColorDrawerActive, toolState.showColorMixer) {
        val clamped = toolState.activePaletteIndex.coerceIn(0, palettePages.lastIndex)
        if (clamped != toolState.activePaletteIndex) {
            onSelectPaletteIndex(clamped)
        }
        if (palettePagerState.currentPage != clamped || palettePagerState.settledPage != clamped) {
            val token = ++programmaticSyncToken
            programmaticTargetPage = clamped
            try {
                if (isColorDrawerActive) {
                    palettePagerState.animateScrollToPage(clamped)
                } else {
                    palettePagerState.scrollToPage(clamped)
                }
            } finally {
                if (programmaticSyncToken == token) {
                    programmaticTargetPage = null
                }
            }
        }
    }

    // Bidirectional sync: HorizontalPager user swipe -> activePaletteIndex
    val latestActivePaletteIndex by rememberUpdatedState(toolState.activePaletteIndex)
    val latestOnSelectPaletteIndex by rememberUpdatedState(onSelectPaletteIndex)
    val latestPaletteLastIndex by rememberUpdatedState(palettePages.lastIndex)

    // Edge-hover auto-paging during swatch drag (~350ms per page within inner 28dp strip edges)
    LaunchedEffect(activeTrayDragSession?.sessionId, canShowTraySwatchDrag) {
        val dragSessionId = activeTrayDragSession?.sessionId ?: return@LaunchedEffect
        if (!canShowTraySwatchDrag) return@LaunchedEffect
        snapshotFlow { edgePagingDirectionState.value }
            .distinctUntilChanged()
            .collectLatest { direction ->
                if (direction == 0) return@collectLatest
                while (latestCanShowTraySwatchDrag &&
                    activeTrayDragSession?.sessionId == dragSessionId &&
                    edgePagingDirectionState.value == direction
                ) {
                    delay(SWATCH_DRAG_EDGE_PAGING_DELAY_MS)
                    if (!latestCanShowTraySwatchDrag ||
                        activeTrayDragSession?.sessionId != dragSessionId ||
                        edgePagingDirectionState.value != direction
                    ) break
                    val current = palettePagerState.currentPage
                    val target = (current + direction).coerceIn(0, latestPaletteLastIndex.coerceAtLeast(0))
                    if (target != current) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestOnSelectPaletteIndex(target)
                        palettePagerState.animateScrollToPage(target)
                    } else {
                        break
                    }
                }
            }
    }
    LaunchedEffect(palettePagerState) {
        snapshotFlow { palettePagerState.settledPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { settled ->
                val maxIndex = latestPaletteLastIndex.coerceAtLeast(0)
                val clamped = settled.coerceIn(0, maxIndex)
                val pendingTarget = programmaticTargetPage
                if (pendingTarget != null && clamped != pendingTarget) {
                    return@collect
                }
                if (clamped != latestActivePaletteIndex) {
                    latestOnSelectPaletteIndex(clamped)
                }
            }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { trayRootPosInRoot = it.positionInRoot() },
        contentAlignment = Alignment.BottomCenter
    ) {
        // Collapsed low-distraction translucent pill handle when tray is tucked away
        AnimatedVisibility(
            visible = !toolState.trayExpanded,
            enter = fadeIn(tween(180)) + slideInVertically(
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)
            ) { it },
            exit = fadeOut(tween(120)) + slideOutVertically(
                animationSpec = spring(dampingRatio = 0.90f, stiffness = Spring.StiffnessMedium)
            ) { it },
            modifier = Modifier.navigationBarsPadding()
        ) {
            val showTrayDesc = stringResource(R.string.action_show_tray)
            val handleAlpha by animateFloatAsState(
                targetValue = resolveCollapsedTrayHandleTargetAlpha(effectiveDrawingActive),
                animationSpec = tween(durationMillis = if (effectiveDrawingActive) 120 else 240),
                label = "collapsedTrayHandleAlpha"
            )
            val paperBaseInt = pageBackgroundArgb?.toInt() ?: PaperRenderer.getPaperBaseColor(currentTemplate)
            val paperLuma = (0.299f * android.graphics.Color.red(paperBaseInt) +
                0.587f * android.graphics.Color.green(paperBaseInt) +
                0.114f * android.graphics.Color.blue(paperBaseInt)) / 255f
            val handleFillColor = if (paperLuma < 0.62f) {
                Color.White.copy(alpha = 0.34f)
            } else {
                Color(0xFF1F1C19).copy(alpha = 0.28f)
            }
            val handleBorderColor = if (paperLuma < 0.62f) {
                Color.Black.copy(alpha = 0.28f)
            } else {
                Color.White.copy(alpha = 0.34f)
            }
            Box(
                modifier = Modifier
                    .width(COLLAPSED_TRAY_HANDLE_TOUCH_WIDTH_DP)
                    .height(COLLAPSED_TRAY_HANDLE_TOUCH_HEIGHT_DP)
                    .pointerInput(haptic) {
                        val touchSlop = viewConfiguration.touchSlop.coerceAtLeast(1f)
                        val dragExpandThresholdPx = maxOf(
                            COLLAPSED_TRAY_HANDLE_DRAG_EXPAND_THRESHOLD_DP.toPx(),
                            touchSlop
                        )
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val supportedPointer = down.type == PointerType.Touch ||
                                down.type == PointerType.Stylus ||
                                down.type == PointerType.Eraser ||
                                down.type == PointerType.Mouse
                            if (!supportedPointer) {
                                return@awaitEachGesture
                            }
                            down.consume()
                            val downPos = down.position
                            var triggeredExpand = false
                            var movedBeyondTouchSlop = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    val isNormalUp = change.changedToUp()
                                    change.consume()
                                    if (!triggeredExpand && !movedBeyondTouchSlop && isNormalUp) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        latestOnSetTrayExpanded(true)
                                    }
                                    break
                                }
                                change.consume()
                                if (triggeredExpand) {
                                    continue
                                }
                                val dx = change.position.x - downPos.x
                                val dy = change.position.y - downPos.y
                                if (hypot(dx, dy) > touchSlop) {
                                    movedBeyondTouchSlop = true
                                }
                                if (dy <= -dragExpandThresholdPx && abs(dy) > abs(dx) * 1.2f) {
                                    triggeredExpand = true
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    latestOnSetTrayExpanded(true)
                                }
                            }
                        }
                    }
                    .semantics {
                        contentDescription = showTrayDesc
                        role = Role.Button
                        onClick(label = showTrayDesc) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            latestOnSetTrayExpanded(true)
                            true
                        }
                    }
                    .testTag("show_tray_button"),
                contentAlignment = Alignment.BottomCenter
            ) {
                Box(
                    modifier = Modifier
                        .padding(bottom = COLLAPSED_TRAY_HANDLE_BOTTOM_PADDING_DP)
                        .width(COLLAPSED_TRAY_HANDLE_PILL_WIDTH_DP)
                        .height(COLLAPSED_TRAY_HANDLE_PILL_HEIGHT_DP)
                        .alpha(handleAlpha)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(handleFillColor)
                        .border(
                            width = 0.5.dp,
                            color = handleBorderColor,
                            shape = RoundedCornerShape(percent = 50)
                        )
                        .testTag("collapsed_tray_handle_pill")
                )
            }
        }

        // Expanded 1:1 Matte Dark Charcoal Tool Tray + Mutually-Exclusive Slide-Up Drawers
        AnimatedVisibility(
            visible = isMainTrayVisible,
            enter = fadeIn(tween(160)) + slideInVertically(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
            ) { it },
            exit = fadeOut(tween(140)) + slideOutVertically(
                animationSpec = tween(160)
            ) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, animatedDragOffsetY.roundToInt()) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Brief dark whisper pill when switching tools (only when drawers are closed)
                AnimatedVisibility(
                    visible = whisperLabel != null && !effectiveDrawingActive && openDrawer == TrayDrawer.NONE,
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(120))
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xDC1F1F23),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Text(
                            text = whisperLabel.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }

                // DRAWER 1: 1:1 Color Swatch Bar & Inline Physical Color Mixer (00:31–00:37)
                AnimatedVisibility(
                    visible = isColorDrawerActive,
                    enter = fadeIn(tween(150)) + expandVertically(
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                        expandFrom = Alignment.Bottom
                    ),
                    exit = fadeOut(tween(110)) + shrinkVertically(
                        animationSpec = tween(130),
                        shrinkTowards = Alignment.Bottom
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(10.dp, RoundedCornerShape(0.dp), ambientColor = Color(0x55000000))
                            .background(DrawerDarkSurface)
                            .border(0.6.dp, DrawerHairline)
                            .drawerBodyCollapseGesture(
                                collapseThresholdPx = collapseThresholdPx,
                                collapseMaxOffsetPx = collapseMaxOffsetPx,
                                isSwatchDragActive = { activeTrayDragSession != null },
                                getDragOffsetY = { dragOffsetY },
                                onDragOffsetChange = { dragOffsetY = it },
                                onCollapseTray = collapseTray
                            )
                            .testTag("color_drawer_body")
                            .padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DrawerTopDragHandle(
                            collapseThresholdPx = collapseThresholdPx,
                            collapseMaxOffsetPx = collapseMaxOffsetPx,
                            getDragOffsetY = { dragOffsetY },
                            onDragOffsetChange = { dragOffsetY = it },
                            onCollapseTray = collapseTray
                        )
                        // Upper expandable streamlined Inline Physical Color Mixer (coexists above paginated palette)
                        AnimatedVisibility(
                            visible = toolState.showColorMixer,
                            enter = fadeIn(tween(160)) + expandVertically(
                                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                                expandFrom = Alignment.Bottom
                            ),
                            exit = fadeOut(tween(110)) + shrinkVertically(
                                animationSpec = tween(130),
                                shrinkTowards = Alignment.Bottom
                            )
                        ) {
                            DisposableEffect(Unit) {
                                onDispose {
                                    inlineMixerBowlBoundsInRoot = Rect.Zero
                                    if (!latestShowColorMixer) {
                                        pendingExternalMixerInject = null
                                        pendingExternalMixerSelect = null
                                    }
                                    activeMixerBeadDragSessionId?.let {
                                        clearTraySwatchDrag(it)
                                        activeMixerBeadDragSessionId = null
                                    }
                                }
                            }
                            val activeCustomPage = palettePages.getOrNull(safePaletteIndex)?.takeIf { it.isCustom }
                                ?: palettePages.firstOrNull { it.isCustom }
                            val customPageIndex = activeCustomPage?.customPageIndex ?: 0
                            val customSlotColors = activeCustomPage?.colors
                                ?: favoriteColors.take(CUSTOM_PALETTE_SLOTS_PER_PAGE)
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                InlineColorMixerPanel(
                                    initialColorArgb = toolState.activeColorArgb,
                                    favoriteColors = favoriteColors,
                                    onColorChanged = onSelectColor,
                                    onSaveFavorite = onSaveFavoriteColor,
                                    onClose = { onCloseColorMixer() },
                                    paletteSlotColors = customSlotColors,
                                    paletteSlotCount = CUSTOM_PALETTE_SLOTS_PER_PAGE,
                                    customPaletteSlotPages = resolvedCustomSlotPages,
                                    selectedCustomPageIndex = customPageIndex,
                                    onSelectCustomPageIndex = { nextCustomPageIdx ->
                                        val paletteIdx = PaletteCatalog.curatedGroups.size + nextCustomPageIdx
                                        onSelectPaletteIndex(paletteIdx)
                                    },
                                    onSaveFavoriteWithResult = { targetCustomIdx, argb ->
                                        val result = addFavoriteAndReport(targetCustomIdx, argb)
                                        if (result is CustomPaletteWriteResult.SavedToSlot ||
                                            result is CustomPaletteWriteResult.ReplacedSlot
                                        ) {
                                            onSelectColor(argb)
                                        }
                                        result
                                    },
                                    onAssignColorToSlotWithResult = { targetCustomIdx, slotIndex, argb ->
                                        val result = assignSlotAndReport(targetCustomIdx, slotIndex, argb)
                                        if (result is CustomPaletteWriteResult.SavedToSlot ||
                                            result is CustomPaletteWriteResult.ReplacedSlot
                                        ) {
                                            onSelectColor(argb)
                                        }
                                        result
                                    },
                                    onBowlBoundsChanged = { bounds ->
                                        inlineMixerBowlBoundsInRoot = if (latestShowColorMixer && latestIsColorDrawerActive) {
                                            bounds
                                        } else {
                                            Rect.Zero
                                        }
                                    },
                                    externalInjectedColor = pendingExternalMixerInject,
                                    externalSelectedColorEvent = pendingExternalMixerSelect,
                                    onExternalInjectedColorConsumed = { consumedToken ->
                                        if (pendingExternalMixerInject?.first == consumedToken) {
                                            pendingExternalMixerInject = null
                                        }
                                    },
                                    onExternalSelectedColorEventConsumed = { consumedToken ->
                                        if (pendingExternalMixerSelect?.first == consumedToken) {
                                            pendingExternalMixerSelect = null
                                        }
                                    },
                                    restoredSessionState = preservedInlineMixerSessionRef[0],
                                    onSessionSnapshotChanged = { snapshot ->
                                        if (latestShowColorMixer) {
                                            preservedInlineMixerSessionRef[0] = snapshot
                                        }
                                    },
                                    showInternalPaletteStrips = false,
                                    isExternalDragOverBowlState = isDragOverMixerBowlState,
                                    externalHoveredSlotIndexState = hoveredCustomSlotIndexForMixerState,
                                    onCenterBeadDragStart = { argb, startPointerInRoot ->
                                        val sessionId = startTraySwatchDrag(
                                            source = TraySwatchDragSource.MIXER_CENTER_BEAD_TO_SLOT,
                                            argb = argb,
                                            sourcePageIndex = -1,
                                            sourceSlotIndex = -1,
                                            pointerInRoot = startPointerInRoot
                                        )
                                        activeMixerBeadDragSessionId = sessionId
                                    },
                                    onCenterBeadDragMove = { pointerInRoot ->
                                        val sessionId = activeMixerBeadDragSessionId
                                        if (sessionId != null) {
                                            updateTraySwatchDragPointer(sessionId, pointerInRoot)
                                        }
                                    },
                                    onCenterBeadDragEnd = { argb, releasePoint ->
                                        val sessionId = activeMixerBeadDragSessionId
                                        activeMixerBeadDragSessionId = null
                                        val isActiveSession = sessionId != null &&
                                            activeTrayDragSession?.sessionId == sessionId
                                        if (sessionId != null) {
                                            clearTraySwatchDrag(sessionId)
                                        }
                                        if (!isActiveSession) {
                                            false
                                        } else {
                                            val pages = latestPalettePages
                                            val activePage = pages.getOrNull(
                                                palettePagerState.currentPage.coerceIn(0, pages.lastIndex)
                                            )
                                            if (activePage != null && activePage.isCustom) {
                                                val targetSlot = findHoveredCustomSlot(
                                                    releasePoint,
                                                    activePage.customPageIndex
                                                )
                                                if (targetSlot != null) {
                                                    val res = assignSlotAndReport(
                                                        activePage.customPageIndex,
                                                        targetSlot,
                                                        argb
                                                    )
                                                    reportWriteResultInDrawer(res)
                                                    if (res is CustomPaletteWriteResult.SavedToSlot ||
                                                        res is CustomPaletteWriteResult.ReplacedSlot
                                                    ) {
                                                        onSelectColor(argb)
                                                    }
                                                    true
                                                } else {
                                                    false
                                                }
                                            } else {
                                                false
                                            }
                                        }
                                    },
                                    onCenterBeadDragCancel = {
                                        val sessionId = activeMixerBeadDragSessionId
                                        activeMixerBeadDragSessionId = null
                                        if (sessionId != null) {
                                            clearTraySwatchDrag(sessionId)
                                        }
                                    }
                                )
                                Box(
                                    modifier = Modifier
                                        .widthIn(max = 760.dp)
                                        .fillMaxWidth()
                                        .height(0.8.dp)
                                        .background(Color.White.copy(alpha = 0.12f))
                                )
                            }
                        }

                        // Lower permanent paginated HorizontalPager palette bar (always visible inside color drawer)
                        val displayedPageIndex = palettePagerState.currentPage.coerceIn(0, palettePages.lastIndex)
                        val displayedPage = palettePages[displayedPageIndex]
                        val customPagesCount = palettePages.count { it.isCustom }

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                                    // Auxiliary quick-jump & custom palette page management row revealed by right ••• button
                                    AnimatedVisibility(visible = showPaletteGroups) {
                                        Row(
                                            modifier = Modifier
                                                .widthIn(max = 760.dp)
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            palettePages.forEachIndexed { idx, page ->
                                                val selected = displayedPageIndex == idx
                                                Box(
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .clickable {
                                                            onSelectPaletteIndex(idx)
                                                            pagerCoroutineScope.launch {
                                                                palettePagerState.animateScrollToPage(idx)
                                                            }
                                                        }
                                                        .testTag("palette_group_pill_$idx"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(12.dp))
                                                            .background(if (selected) Color.White else Color(0xFF3A3A40))
                                                            .padding(horizontal = 11.dp, vertical = 5.dp)
                                                    ) {
                                                        Text(
                                                            text = page.title,
                                                            fontSize = 11.sp,
                                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                            color = if (selected) Color(0xFF1D1D20) else Color.White.copy(alpha = 0.85f)
                                                        )
                                                    }
                                                }
                                            }
                                            // Create new custom palette page
                                            Box(
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onCreateCustomPalettePage()
                                                    }
                                                    .testTag("palette_add_custom_page_button"),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(TemplatePlusBlue.copy(alpha = 0.24f))
                                                        .border(0.8.dp, TemplatePlusBlue.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.tray_palette_new_page),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = Color(0xFF9AC5FF)
                                                    )
                                                }
                                            }
                                            // Delete or clear active custom palette page
                                            if (displayedPage.isCustom && (customPagesCount > 1 || displayedPage.colors.isNotEmpty())) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .clickable {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            pendingCustomPaletteDelete = PendingCustomPaletteDeleteConfirmation(
                                                                customPageIndex = displayedPage.customPageIndex,
                                                                pageTitle = displayedPage.title,
                                                                isClearOnly = customPagesCount <= 1
                                                            )
                                                        }
                                                        .testTag("palette_delete_custom_page_button"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(12.dp))
                                                            .background(Color(0x33D9534F))
                                                            .border(0.8.dp, Color(0x99D9534F), RoundedCornerShape(12.dp))
                                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                                    ) {
                                                        Text(
                                                            text = if (customPagesCount > 1) {
                                                                stringResource(R.string.tray_palette_delete_page)
                                                            } else {
                                                                stringResource(R.string.tray_palette_clear_page)
                                                            },
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = Color(0xFFFFA5A2)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // 1:1 Paper Color Strip: [+]  <HorizontalPager of 8 swatches>  [Eyedropper] [•••]
                                    Row(
                                        modifier = Modifier
                                            .widthIn(max = 760.dp)
                                            .fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        // Left circular `+` toggles Inline Physical Color Mixer Bowl above the palette bar
                                        IconButton(
                                            onClick = {
                                                openDrawer = TrayDrawer.COLOR
                                                if (toolState.showColorMixer) {
                                                    onCloseColorMixer()
                                                } else {
                                                    onOpenColorMixer()
                                                }
                                            },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("open_physical_mixer_button")
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (toolState.showColorMixer) {
                                                            TemplatePlusBlue.copy(alpha = 0.28f)
                                                        } else {
                                                            Color(0xFF3B3B42)
                                                        }
                                                    )
                                                    .border(
                                                        width = if (toolState.showColorMixer) 1.4.dp else 1.dp,
                                                        color = if (toolState.showColorMixer) {
                                                            TemplatePlusBlue
                                                        } else {
                                                            Color.White.copy(alpha = 0.16f)
                                                        },
                                                        shape = CircleShape
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Add,
                                                    contentDescription = stringResource(R.string.action_color_mixer),
                                                    tint = if (toolState.showColorMixer) Color(0xFF9AC5FF) else Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        // Center HorizontalPager: 1:1 snap-to-page palette swiping without inner horizontalScroll conflict
                                        HorizontalPager(
                                            state = palettePagerState,
                                            beyondViewportPageCount = if (activeTrayDragSession != null) palettePages.size.coerceAtLeast(1) else 1,
                                            userScrollEnabled = activeTrayDragSession == null,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(42.dp)
                                                .onGloballyPositioned { paletteStripBoundsInRoot = it.boundsInRoot() }
                                                .testTag("palette_horizontal_pager")
                                        ) { pageIdx ->
                                            val page = palettePages[pageIdx]
                                            val hoveredCustomSlotIdx by remember(page.isCustom, page.customPageIndex) {
                                                derivedStateOf {
                                                    if (!page.isCustom) {
                                                        null
                                                    } else {
                                                        val hovered = hoveredCustomSlotState.value
                                                        if (hovered != null && hovered.first == page.customPageIndex) {
                                                            hovered.second
                                                        } else {
                                                            null
                                                        }
                                                    }
                                                }
                                            }
                                            BoxWithConstraints(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(horizontal = 2.dp)
                                                    .testTag("palette_page_$pageIdx"),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                recompositionTracker?.invoke("PalettePage_$pageIdx")
                                                val swatchSize = when {
                                                    maxWidth < 210.dp -> 22.dp
                                                    maxWidth < 236.dp -> 24.dp
                                                    maxWidth < 276.dp -> 27.dp
                                                    else -> 32.dp
                                                }
                                                if (page.isCustom) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceEvenly
                                                    ) {
                                                        for (slotIdx in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE) {
                                                            val argb = page.slots.getOrNull(slotIdx)
                                                            val isHoveredTarget = hoveredCustomSlotIdx == slotIdx
                                                            val isDragSource = activeTrayDragSession?.let { drag ->
                                                                drag.source == TraySwatchDragSource.CUSTOM_SWATCH_REORDER &&
                                                                    drag.sourcePageIndex == page.customPageIndex &&
                                                                    drag.sourceSlotIndex == slotIdx
                                                            } ?: false
                                                            val isDuplicateHighlighted = drawerDuplicateHighlight == (page.customPageIndex to slotIdx)

                                                            if (argb != null) {
                                                                val isSelected = argb == toolState.activeColorArgb
                                                                val lift by animateDpAsState(
                                                                    targetValue = if (isSelected && !isDragSource) (-2).dp else 0.dp,
                                                                    animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                                                    label = "customSwatchLift_$slotIdx"
                                                                )
                                                                val swatchScale by animateFloatAsState(
                                                                    targetValue = when {
                                                                        isDragSource -> 0.78f
                                                                        isHoveredTarget -> 1.24f
                                                                        isDuplicateHighlighted -> 1.20f
                                                                        isSelected -> 1.10f
                                                                        else -> 1.0f
                                                                    },
                                                                    animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                                                    label = "customSwatchScale_$slotIdx"
                                                                )
                                                                var swatchRootPos by remember { mutableStateOf(Offset.Zero) }
                                                                val swatchTag = "custom_palette_swatch_${page.customPageIndex}_$slotIdx"
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(swatchSize)
                                                                        .onGloballyPositioned { coords ->
                                                                            swatchRootPos = coords.positionInRoot()
                                                                            customSlotBoundsInRoot[page.customPageIndex to slotIdx] = coords.boundsInRoot()
                                                                        }
                                                                        .pointerInput(page.customPageIndex, slotIdx, argb) {
                                                                            val touchSlop = viewConfiguration.touchSlop
                                                                            val longPressMs = viewConfiguration.longPressTimeoutMillis.coerceIn(260L, 450L)
                                                                            awaitEachGesture {
                                                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                                                var lastPos = down.position

                                                                                // Phase 1: wait for long press without consuming horizontal swipes (yields cleanly to HorizontalPager)
                                                                                val outcome = withTimeoutOrNull(longPressMs) {
                                                                                    while (true) {
                                                                                        val event = awaitPointerEvent()
                                                                                        val change = event.changes.firstOrNull { it.id == down.id }
                                                                                            ?: event.changes.firstOrNull()
                                                                                            ?: return@withTimeoutOrNull SwatchPressOutcome.CANCELLED
                                                                                        if (!change.pressed) {
                                                                                            return@withTimeoutOrNull if (!change.isConsumed) {
                                                                                                SwatchPressOutcome.TAP
                                                                                            } else {
                                                                                                SwatchPressOutcome.CANCELLED
                                                                                            }
                                                                                        }
                                                                                        if (change.uptimeMillis - down.uptimeMillis >= longPressMs) {
                                                                                            change.consume()
                                                                                            lastPos = change.position
                                                                                            return@withTimeoutOrNull null
                                                                                        }
                                                                                        if (change.isConsumed) {
                                                                                            return@withTimeoutOrNull SwatchPressOutcome.CANCELLED
                                                                                        }
                                                                                        if ((change.position - down.position).getDistance() > touchSlop) {
                                                                                            return@withTimeoutOrNull SwatchPressOutcome.YIELDED_TO_PAGER
                                                                                        }
                                                                                        lastPos = change.position
                                                                                    }
                                                                                }

                                                                                if (outcome == SwatchPressOutcome.TAP) {
                                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                                    selectPaletteSwatchColor(argb)
                                                                                    return@awaitEachGesture
                                                                                }
                                                                                if (outcome != null) {
                                                                                    // Yielded to HorizontalPager or cancelled
                                                                                    return@awaitEachGesture
                                                                                }

                                                                                // Phase 2: Long-press elapsed -> claim pointer on Initial pass for physical reorder / drag-out delete
                                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                                val dragSessionId = startTraySwatchDrag(
                                                                                    source = TraySwatchDragSource.CUSTOM_SWATCH_REORDER,
                                                                                    argb = argb,
                                                                                    sourcePageIndex = page.customPageIndex,
                                                                                    sourceSlotIndex = slotIdx,
                                                                                    pointerInRoot = swatchRootPos + lastPos
                                                                                )

                                                                                try {
                                                                                    while (true) {
                                                                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                                                                        val change = event.changes.firstOrNull { it.id == down.id }
                                                                                            ?: event.changes.firstOrNull()
                                                                                            ?: break
                                                                                        val releasePoint = swatchRootPos + change.position
                                                                                        if (!change.pressed) {
                                                                                            if (!change.isConsumed && activeTrayDragSession?.sessionId == dragSessionId) {
                                                                                                change.consume()
                                                                                                if (!tryDropIntoMixerBowl(releasePoint, argb)) {
                                                                                                    val inDelete = isSwatchDragInDeleteZone(
                                                                                                        pointerY = releasePoint.y,
                                                                                                        stripBoundsInRoot = latestPaletteStripBounds,
                                                                                                        verticalThresholdPx = swatchDeleteThresholdPx
                                                                                                    )
                                                                                                    if (inDelete) {
                                                                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                                                        latestOnRemoveCustomPaletteColor(page.customPageIndex, slotIdx)
                                                                                                        showDrawerFeedback(
                                                                                                            context.getString(R.string.tray_feedback_removed_slot_swatch, slotIdx + 1),
                                                                                                            isWarning = false
                                                                                                        )
                                                                                                    } else {
                                                                                                        val pages = latestPalettePages
                                                                                                        val activePage = pages.getOrNull(
                                                                                                            palettePagerState.currentPage.coerceIn(0, pages.lastIndex)
                                                                                                        )
                                                                                                        if (activePage != null && activePage.isCustom) {
                                                                                                            val targetPageIdx = activePage.customPageIndex
                                                                                                            val targetSlot = findHoveredCustomSlot(releasePoint, targetPageIdx)
                                                                                                            if (targetSlot != null &&
                                                                                                                (targetPageIdx != page.customPageIndex || targetSlot != slotIdx)
                                                                                                            ) {
                                                                                                                val moved = moveSlotAcrossPagesAndReport(
                                                                                                                    fromPageIdx = page.customPageIndex,
                                                                                                                    fromSlotIdx = slotIdx,
                                                                                                                    toPageIdx = targetPageIdx,
                                                                                                                    toSlotIdx = targetSlot
                                                                                                                )
                                                                                                                if (moved) {
                                                                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                                                                    val feedback = if (targetPageIdx == page.customPageIndex) {
                                                                                                                        context.getString(R.string.tray_feedback_moved_to_slot, targetSlot + 1)
                                                                                                                    } else {
                                                                                                                        context.getString(
                                                                                                                            R.string.tray_feedback_moved_to_page_slot,
                                                                                                                            targetPageIdx + 1,
                                                                                                                            targetSlot + 1
                                                                                                                        )
                                                                                                                    }
                                                                                                                    showDrawerFeedback(feedback, isWarning = false)
                                                                                                                }
                                                                                                            }
                                                                                                        }
                                                                                                    }
                                                                                                }
                                                                                            }
                                                                                            break
                                                                                        }
                                                                                        if (!updateTraySwatchDragPointer(dragSessionId, releasePoint)) {
                                                                                            break
                                                                                        }
                                                                                        change.consume()
                                                                                    }
                                                                                } finally {
                                                                                    clearTraySwatchDrag(dragSessionId)
                                                                                }
                                                                            }
                                                                        }
                                                                        .offset(y = lift)
                                                                        .graphicsLayer {
                                                                            scaleX = swatchScale
                                                                            scaleY = swatchScale
                                                                            alpha = if (isDragSource) 0.35f else 1f
                                                                        }
                                                                        .clip(CircleShape)
                                                                        .then(
                                                                            when {
                                                                                isHoveredTarget -> Modifier
                                                                                    .border(2.dp, TemplateActiveGreen, CircleShape)
                                                                                    .padding(2.dp)
                                                                                isDuplicateHighlighted -> Modifier
                                                                                    .border(2.dp, Color(0xFFFFB703), CircleShape)
                                                                                    .padding(2.dp)
                                                                                isSelected -> Modifier
                                                                                    .border(2.dp, Color.White, CircleShape)
                                                                                    .padding(3.dp)
                                                                                else -> Modifier.padding(1.5.dp)
                                                                            }
                                                                        )
                                                                        .clip(CircleShape)
                                                                        .background(Color(argb))
                                                                        .border(
                                                                            width = 0.9.dp,
                                                                            color = Color.White.copy(alpha = if (isSelected) 0.28f else 0.18f),
                                                                            shape = CircleShape
                                                                        )
                                                                        .testTag(swatchTag)
                                                                        .semantics {
                                                                            selected = isSelected
                                                                            contentDescription = formatPaletteSwatchContentDescription(
                                                                                groupTitle = page.title,
                                                                                slotIndex = slotIdx,
                                                                                argb = argb,
                                                                                isCustom = true
                                                                            )
                                                                            onClick(label = context.getString(R.string.common_use_this_color)) {
                                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                                selectPaletteSwatchColor(argb)
                                                                                true
                                                                            }
                                                                            val a11yActions = mutableListOf<CustomAccessibilityAction>()
                                                                            if (toolState.showColorMixer) {
                                                                                a11yActions.add(
                                                                                    CustomAccessibilityAction(context.getString(R.string.cd_tray_inject_into_mixer)) {
                                                                                        injectColorIntoMixerBowl(argb)
                                                                                        true
                                                                                    }
                                                                                )
                                                                            }
                                                                            a11yActions.add(
                                                                                CustomAccessibilityAction(context.getString(R.string.cd_tray_replace_with_current_color)) {
                                                                                    val res = assignSlotAndReport(
                                                                                        page.customPageIndex,
                                                                                        slotIdx,
                                                                                        latestActiveColorArgb
                                                                                    )
                                                                                    reportWriteResultInDrawer(res)
                                                                                    true
                                                                                }
                                                                            )
                                                                            a11yActions.add(
                                                                                CustomAccessibilityAction(context.getString(R.string.cd_tray_remove_from_custom_palette)) {
                                                                                    latestOnRemoveCustomPaletteColor(page.customPageIndex, slotIdx)
                                                                                    showDrawerFeedback(
                                                                                        context.getString(R.string.tray_feedback_removed_slot_swatch, slotIdx + 1),
                                                                                        isWarning = false
                                                                                    )
                                                                                    true
                                                                                }
                                                                            )
                                                                            if (slotIdx > 0) {
                                                                                a11yActions.add(
                                                                                    CustomAccessibilityAction(context.getString(R.string.cd_tray_move_prev)) {
                                                                                        reorderSlotAndReport(page.customPageIndex, slotIdx, slotIdx - 1)
                                                                                    }
                                                                                )
                                                                            }
                                                                            if (slotIdx < CUSTOM_PALETTE_SLOTS_PER_PAGE - 1) {
                                                                                a11yActions.add(
                                                                                    CustomAccessibilityAction(context.getString(R.string.cd_tray_move_next)) {
                                                                                        reorderSlotAndReport(page.customPageIndex, slotIdx, slotIdx + 1)
                                                                                    }
                                                                                )
                                                                            }
                                                                            if (page.customPageIndex > 0) {
                                                                                a11yActions.add(
                                                                                    CustomAccessibilityAction(context.getString(R.string.cd_tray_move_prev_page)) {
                                                                                        val moved = moveSlotAcrossPagesAndReport(
                                                                                            fromPageIdx = page.customPageIndex,
                                                                                            fromSlotIdx = slotIdx,
                                                                                            toPageIdx = page.customPageIndex - 1,
                                                                                            toSlotIdx = slotIdx
                                                                                        )
                                                                                        if (moved) {
                                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                                            showDrawerFeedback(
                                                                                                context.getString(R.string.tray_feedback_moved_prev_page_slot, slotIdx + 1),
                                                                                                isWarning = false
                                                                                            )
                                                                                        }
                                                                                        moved
                                                                                    }
                                                                                )
                                                                            }
                                                                            if (page.customPageIndex < customPagesCount - 1) {
                                                                                a11yActions.add(
                                                                                    CustomAccessibilityAction(context.getString(R.string.cd_tray_move_next_page)) {
                                                                                        val moved = moveSlotAcrossPagesAndReport(
                                                                                            fromPageIdx = page.customPageIndex,
                                                                                            fromSlotIdx = slotIdx,
                                                                                            toPageIdx = page.customPageIndex + 1,
                                                                                            toSlotIdx = slotIdx
                                                                                        )
                                                                                        if (moved) {
                                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                                            showDrawerFeedback(
                                                                                                context.getString(R.string.tray_feedback_moved_next_page_slot, slotIdx + 1),
                                                                                                isWarning = false
                                                                                            )
                                                                                        }
                                                                                        moved
                                                                                    }
                                                                                )
                                                                            }
                                                                            customActions = a11yActions
                                                                        }
                                                                )
                                                            } else {
                                                                val emptyScale by animateFloatAsState(
                                                                    targetValue = if (isHoveredTarget) 1.24f else 1.0f,
                                                                    animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                                                    label = "customEmptySlotScale_$slotIdx"
                                                                )
                                                                Box(
                                                                    modifier = Modifier
                                                                        .onGloballyPositioned { coords ->
                                                                            customSlotBoundsInRoot[page.customPageIndex to slotIdx] = coords.boundsInRoot()
                                                                        }
                                                                        .graphicsLayer {
                                                                            scaleX = emptyScale
                                                                            scaleY = emptyScale
                                                                        }
                                                                        .size(swatchSize)
                                                                        .clip(CircleShape)
                                                                        .background(
                                                                            if (isHoveredTarget) TemplateActiveGreen.copy(alpha = 0.28f) else Color(0xFF33333A)
                                                                        )
                                                                        .border(
                                                                            width = if (isHoveredTarget) 2.dp else 1.dp,
                                                                            color = if (isHoveredTarget) TemplateActiveGreen else Color.White.copy(alpha = 0.28f),
                                                                            shape = CircleShape
                                                                        )
                                                                        .clickable {
                                                                            val res = assignSlotAndReport(
                                                                                page.customPageIndex,
                                                                                slotIdx,
                                                                                toolState.activeColorArgb
                                                                            )
                                                                            reportWriteResultInDrawer(res)
                                                                        }
                                                                        .testTag("custom_palette_empty_slot_${page.customPageIndex}_$slotIdx")
                                                                        .semantics {
                                                                            contentDescription = context.getString(
                                                                                R.string.cd_tray_save_color_to_slot,
                                                                                page.title,
                                                                                slotIdx + 1
                                                                            )
                                                                        },
                                                                    contentAlignment = Alignment.Center
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Rounded.Add,
                                                                        contentDescription = null,
                                                                        tint = if (isHoveredTarget) TemplateActiveGreen else Color.White.copy(alpha = 0.72f),
                                                                        modifier = Modifier.size(14.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceEvenly
                                                    ) {
                                                        page.colors.forEachIndexed { slotIdx, argb ->
                                                            val isSelected = argb == toolState.activeColorArgb
                                                            val isDragSource = activeTrayDragSession?.let { drag ->
                                                                drag.source == TraySwatchDragSource.PRESET_SWATCH_DRAG &&
                                                                    drag.sourcePageIndex == pageIdx &&
                                                                    drag.sourceSlotIndex == slotIdx
                                                            } ?: false
                                                            val lift by animateDpAsState(
                                                                targetValue = if (isSelected && !isDragSource) (-2).dp else 0.dp,
                                                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                                                label = "swatchLift"
                                                            )
                                                            val swatchScale by animateFloatAsState(
                                                                targetValue = when {
                                                                    isDragSource -> 0.78f
                                                                    isSelected -> 1.10f
                                                                    else -> 1.0f
                                                                },
                                                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                                                label = "swatchScale"
                                                            )
                                                            var presetSwatchRootPos by remember { mutableStateOf(Offset.Zero) }
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(swatchSize)
                                                                    .onGloballyPositioned { coords ->
                                                                        presetSwatchRootPos = coords.positionInRoot()
                                                                    }
                                                                    .pointerInput(pageIdx, slotIdx, argb) {
                                                                        val touchSlop = viewConfiguration.touchSlop
                                                                        val longPressMs = viewConfiguration.longPressTimeoutMillis.coerceIn(260L, 450L)
                                                                        awaitEachGesture {
                                                                            val down = awaitFirstDown(requireUnconsumed = false)
                                                                            var lastPos = down.position

                                                                            val outcome = withTimeoutOrNull(longPressMs) {
                                                                                while (true) {
                                                                                    val event = awaitPointerEvent()
                                                                                    val change = event.changes.firstOrNull { it.id == down.id }
                                                                                        ?: event.changes.firstOrNull()
                                                                                        ?: return@withTimeoutOrNull SwatchPressOutcome.CANCELLED
                                                                                    if (!change.pressed) {
                                                                                        return@withTimeoutOrNull if (!change.isConsumed) {
                                                                                            SwatchPressOutcome.TAP
                                                                                        } else {
                                                                                            SwatchPressOutcome.CANCELLED
                                                                                        }
                                                                                    }
                                                                                    if (change.uptimeMillis - down.uptimeMillis >= longPressMs) {
                                                                                        change.consume()
                                                                                        lastPos = change.position
                                                                                        return@withTimeoutOrNull null
                                                                                    }
                                                                                    if (change.isConsumed) {
                                                                                        return@withTimeoutOrNull SwatchPressOutcome.CANCELLED
                                                                                    }
                                                                                    if ((change.position - down.position).getDistance() > touchSlop) {
                                                                                        return@withTimeoutOrNull SwatchPressOutcome.YIELDED_TO_PAGER
                                                                                    }
                                                                                    lastPos = change.position
                                                                                }
                                                                            }

                                                                            if (outcome == SwatchPressOutcome.TAP) {
                                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                                selectPaletteSwatchColor(argb)
                                                                                return@awaitEachGesture
                                                                            }
                                                                            if (outcome != null) {
                                                                                return@awaitEachGesture
                                                                            }

                                                                            // Long-press elapsed: claim pointer on Initial pass for cross-page / mixer drag
                                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                            val dragSessionId = startTraySwatchDrag(
                                                                                source = TraySwatchDragSource.PRESET_SWATCH_DRAG,
                                                                                argb = argb,
                                                                                sourcePageIndex = pageIdx,
                                                                                sourceSlotIndex = slotIdx,
                                                                                pointerInRoot = presetSwatchRootPos + lastPos
                                                                            )

                                                                            try {
                                                                                while (true) {
                                                                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                                                                    val change = event.changes.firstOrNull { it.id == down.id }
                                                                                        ?: event.changes.firstOrNull()
                                                                                        ?: break
                                                                                    val releasePoint = presetSwatchRootPos + change.position
                                                                                    if (!change.pressed) {
                                                                                        if (!change.isConsumed && activeTrayDragSession?.sessionId == dragSessionId) {
                                                                                            change.consume()
                                                                                            if (!tryDropIntoMixerBowl(releasePoint, argb)) {
                                                                                                val pages = latestPalettePages
                                                                                                val activePage = pages.getOrNull(
                                                                                                    palettePagerState.currentPage.coerceIn(0, pages.lastIndex)
                                                                                                )
                                                                                                if (activePage != null && activePage.isCustom) {
                                                                                                    val targetSlot = findHoveredCustomSlot(
                                                                                                        releasePoint,
                                                                                                        activePage.customPageIndex
                                                                                                    )
                                                                                                    if (targetSlot != null) {
                                                                                                        val res = assignSlotAndReport(
                                                                                                            activePage.customPageIndex,
                                                                                                            targetSlot,
                                                                                                            argb
                                                                                                        )
                                                                                                        reportWriteResultInDrawer(res)
                                                                                                    }
                                                                                                }
                                                                                            }
                                                                                        }
                                                                                        break
                                                                                    }
                                                                                    if (!updateTraySwatchDragPointer(dragSessionId, releasePoint)) {
                                                                                        break
                                                                                    }
                                                                                    change.consume()
                                                                                }
                                                                            } finally {
                                                                                clearTraySwatchDrag(dragSessionId)
                                                                            }
                                                                        }
                                                                    }
                                                                    .offset(y = lift)
                                                                    .graphicsLayer {
                                                                        scaleX = swatchScale
                                                                        scaleY = swatchScale
                                                                        alpha = if (isDragSource) 0.35f else 1f
                                                                    }
                                                                    .clip(CircleShape)
                                                                    .then(
                                                                        if (isSelected) {
                                                                            Modifier
                                                                                .border(2.dp, Color.White, CircleShape)
                                                                                .padding(3.dp)
                                                                        } else {
                                                                            Modifier.padding(1.5.dp)
                                                                        }
                                                                    )
                                                                    .clip(CircleShape)
                                                                    .background(Color(argb))
                                                                    .border(
                                                                        width = 0.9.dp,
                                                                        color = Color.White.copy(alpha = if (isSelected) 0.28f else 0.18f),
                                                                        shape = CircleShape
                                                                    )
                                                                    .testTag("palette_swatch_${pageIdx}_$slotIdx")
                                                                    .semantics {
                                                                        selected = isSelected
                                                                        contentDescription = formatPaletteSwatchContentDescription(
                                                                            groupTitle = page.title,
                                                                            slotIndex = slotIdx,
                                                                            argb = argb,
                                                                            isCustom = false
                                                                        )
                                                                        onClick(label = context.getString(R.string.common_use_this_color)) {
                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                            selectPaletteSwatchColor(argb)
                                                                            true
                                                                        }
                                                                        if (toolState.showColorMixer) {
                                                                            customActions = listOf(
                                                                                CustomAccessibilityAction(context.getString(R.string.cd_tray_inject_into_mixer)) {
                                                                                    injectColorIntoMixerBowl(argb)
                                                                                    true
                                                                                }
                                                                            )
                                                                        }
                                                                    }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        // Right Eyedropper + `•••` Palette Set Switcher
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = {
                                                    openDrawer = TrayDrawer.NONE
                                                    onToggleEyedropper()
                                                },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                                    .testTag("canvas_eyedropper_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Colorize,
                                                    contentDescription = stringResource(R.string.cd_tray_eyedropper),
                                                    tint = if (isEyedropperActive) TemplatePlusBlue else Color.White.copy(alpha = 0.85f),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { showPaletteGroups = !showPaletteGroups },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                                    .testTag("palette_groups_more_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreHoriz,
                                                    contentDescription = stringResource(R.string.cd_tray_manage_palettes),
                                                    tint = if (showPaletteGroups) Color.White else Color.White.copy(alpha = 0.78f),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Minimalist page indicator dots + compact current palette micro-badge + inline status feedback
                                    Row(
                                        modifier = Modifier
                                            .widthIn(max = 760.dp)
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp)
                                            .testTag("palette_page_indicator_row"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = displayedPage.title,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White.copy(alpha = 0.66f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .padding(end = 8.dp)
                                                .testTag("palette_active_name_badge")
                                        )
                                        val feedbackText = drawerFeedbackLabel
                                        if (feedbackText != null) {
                                            val badgeAccent = if (drawerFeedbackIsWarning) Color(0xFFFFB703) else TemplateActiveGreen
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = badgeAccent.copy(alpha = 0.22f),
                                                border = androidx.compose.foundation.BorderStroke(0.8.dp, badgeAccent.copy(alpha = 0.72f)),
                                                modifier = Modifier
                                                    .padding(end = 8.dp)
                                                    .semantics { liveRegion = LiveRegionMode.Polite }
                                                    .testTag(
                                                        if (drawerFeedbackIsWarning) {
                                                            "palette_drawer_duplicate_feedback"
                                                        } else {
                                                            "palette_drawer_saved_feedback"
                                                        }
                                                    )
                                            ) {
                                                Text(
                                                    text = feedbackText,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (drawerFeedbackIsWarning) Color(0xFFFFE082) else Color(0xFF9DE0AD),
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.testTag("palette_page_dots")
                                        ) {
                                            palettePages.forEachIndexed { idx, page ->
                                                val isActivePage = idx == displayedPageIndex
                                                val dotWidth by animateDpAsState(
                                                    targetValue = if (isActivePage) 12.dp else 5.dp,
                                                    animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
                                                    label = "paletteDotWidth"
                                                )
                                                val dotColor = when {
                                                    isActivePage && page.isCustom -> Color(0xFF7CB4FF)
                                                    isActivePage -> Color.White
                                                    page.isCustom -> Color(0xFF7CB4FF).copy(alpha = 0.42f)
                                                    else -> Color.White.copy(alpha = 0.30f)
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onSelectPaletteIndex(idx)
                                                            pagerCoroutineScope.launch {
                                                                palettePagerState.animateScrollToPage(idx)
                                                            }
                                                        }
                                                        .testTag("palette_page_dot_$idx")
                                                        .padding(vertical = 3.dp, horizontal = 1.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .width(dotWidth)
                                                            .height(5.dp)
                                                            .clip(CircleShape)
                                                            .background(dotColor)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                    }
                }

                // DRAWER 2: 1:1 Photo & Studio Actions Dark Strip (00:39)
                AnimatedVisibility(
                    visible = openDrawer == TrayDrawer.PHOTO,
                    enter = fadeIn(tween(150)) + expandVertically(
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                        expandFrom = Alignment.Bottom
                    ),
                    exit = fadeOut(tween(110)) + shrinkVertically(
                        animationSpec = tween(130),
                        shrinkTowards = Alignment.Bottom
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(10.dp, RoundedCornerShape(0.dp), ambientColor = Color(0x55000000))
                            .background(DrawerDarkSurface)
                            .border(0.6.dp, DrawerHairline)
                            .drawerBodyCollapseGesture(
                                collapseThresholdPx = collapseThresholdPx,
                                collapseMaxOffsetPx = collapseMaxOffsetPx,
                                isSwatchDragActive = { activeTrayDragSession != null },
                                getDragOffsetY = { dragOffsetY },
                                onDragOffsetChange = { dragOffsetY = it },
                                onCollapseTray = collapseTray
                            )
                            .testTag("photo_drawer_body")
                            .padding(top = 2.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        DrawerTopDragHandle(
                            collapseThresholdPx = collapseThresholdPx,
                            collapseMaxOffsetPx = collapseMaxOffsetPx,
                            getDragOffsetY = { dragOffsetY },
                            onDragOffsetChange = { dragOffsetY = it },
                            onCollapseTray = collapseTray
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                        DarkDrawerActionCard(
                            icon = Icons.Outlined.Image,
                            label = stringResource(R.string.tray_action_import_photo),
                            accent = TemplatePlusBlue,
                            testTag = "drawer_pick_photo",
                            onClick = {
                                openDrawer = TrayDrawer.NONE
                                onPickPhoto()
                            }
                        )
                        if (hasPhotos || isPhotoEditMode) {
                            DarkDrawerActionCard(
                                icon = Icons.Rounded.Crop,
                                label = if (isPhotoEditMode) {
                                    stringResource(R.string.tray_action_finish_edit)
                                } else {
                                    stringResource(R.string.canvas_edit_photos)
                                },
                                highlighted = isPhotoEditMode,
                                accent = if (isPhotoEditMode) TemplateActiveGreen else Color(0xFF3A3A42),
                                testTag = "drawer_toggle_photo_edit",
                                onClick = {
                                    openDrawer = TrayDrawer.NONE
                                    onTogglePhotoEditMode()
                                }
                            )
                        }
                        DarkDrawerActionCard(
                            icon = Icons.Outlined.TextFields,
                            label = stringResource(R.string.tray_action_text_note),
                            testTag = "drawer_add_note",
                            onClick = {
                                openDrawer = TrayDrawer.NONE
                                onAddTextNote()
                            }
                        )
                        DarkDrawerActionCard(
                            icon = Icons.Outlined.IosShare,
                            label = stringResource(R.string.action_export_image),
                            testTag = "drawer_export_canvas",
                            onClick = {
                                openDrawer = TrayDrawer.NONE
                                onOpenExport()
                            }
                        )
                        DarkDrawerActionCard(
                            icon = if (palmRejectionEnabled) Icons.Rounded.Draw else Icons.Rounded.DoNotTouch,
                            label = if (palmRejectionEnabled) {
                                stringResource(R.string.tray_action_palm_on)
                            } else {
                                stringResource(R.string.tray_action_palm_off)
                            },
                            highlighted = palmRejectionEnabled,
                            testTag = "drawer_palm_rejection",
                            onClick = onTogglePalmRejection
                        )
                        DarkDrawerActionCard(
                            icon = Icons.Outlined.AutoStories,
                            label = if (toolState.spreadModeEnabled) {
                                stringResource(R.string.tray_action_single_page)
                            } else {
                                stringResource(R.string.action_spread_toggle)
                            },
                            highlighted = toolState.spreadModeEnabled,
                            testTag = "drawer_spread_toggle",
                            onClick = onToggleSpreadMode
                        )
                        DarkDrawerActionCard(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            label = stringResource(R.string.tray_action_prev_page),
                            testTag = "drawer_prev_page",
                            onClick = { onFlipPage(-1) }
                        )
                        DarkDrawerActionCard(
                            icon = Icons.AutoMirrored.Rounded.ArrowForward,
                            label = stringResource(R.string.tray_action_next_page_with_index, pageIndexLabel),
                            testTag = "drawer_next_page",
                            onClick = { onFlipPage(1) }
                        )
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 2.dp)
                                .width(1.dp)
                                .height(28.dp)
                                .background(Color.White.copy(alpha = 0.22f))
                                .testTag("drawer_clear_canvas_divider")
                        )
                        DarkDrawerActionCard(
                            icon = Icons.Rounded.DeleteOutline,
                            label = stringResource(R.string.tray_action_clear_page),
                            accent = Color(0xFFD9534F),
                            testTag = "drawer_clear_canvas",
                            onClick = {
                                openDrawer = TrayDrawer.NONE
                                showClearCanvasConfirmDialog = true
                            }
                        )
                        }
                    }
                }

                // DRAWER 3: 1:1 Paper Template Visual Strip with Green Checkmark Badge (00:40–00:42)
                AnimatedVisibility(
                    visible = openDrawer == TrayDrawer.TEMPLATE,
                    enter = fadeIn(tween(150)) + expandVertically(
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                        expandFrom = Alignment.Bottom
                    ),
                    exit = fadeOut(tween(110)) + shrinkVertically(
                        animationSpec = tween(130),
                        shrinkTowards = Alignment.Bottom
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(10.dp, RoundedCornerShape(0.dp), ambientColor = Color(0x55000000))
                            .background(DrawerDarkSurface)
                            .border(0.6.dp, DrawerHairline)
                            .drawerBodyCollapseGesture(
                                collapseThresholdPx = collapseThresholdPx,
                                collapseMaxOffsetPx = collapseMaxOffsetPx,
                                isSwatchDragActive = { activeTrayDragSession != null },
                                getDragOffsetY = { dragOffsetY },
                                onDragOffsetChange = { dragOffsetY = it },
                                onCollapseTray = collapseTray
                            )
                            .testTag("template_drawer_body")
                            .padding(top = 2.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DrawerTopDragHandle(
                            collapseThresholdPx = collapseThresholdPx,
                            collapseMaxOffsetPx = collapseMaxOffsetPx,
                            getDragOffsetY = { dragOffsetY },
                            onDragOffsetChange = { dragOffsetY = it },
                            onCollapseTray = collapseTray
                        )
                        val dispatchToggleGrain: (Boolean) -> Unit = { enabled ->
                            if (onTogglePaperGrain != null) {
                                onTogglePaperGrain(enabled, paperApplyToWholeJournal)
                            } else {
                                onToggleGrain(enabled)
                            }
                        }
                        val dispatchSetPageTint: (Long?) -> Unit = { tintArgb ->
                            if (onSetPageBackgroundTint != null) {
                                onSetPageBackgroundTint(tintArgb, paperApplyToWholeJournal)
                            } else {
                                onSetPageTint(tintArgb)
                            }
                        }
                        // Compact dual-state scope toggle capsule: Current Page vs Whole Journal & New Pages
                        val currentPageScopeLabel = stringResource(R.string.tray_paper_scope_current_page)
                        val wholeJournalScopeLabel = stringResource(R.string.tray_paper_scope_whole_journal)
                        val currentPageScopeCd = stringResource(R.string.cd_tray_paper_scope_current_page)
                        val wholeJournalScopeCd = stringResource(R.string.cd_tray_paper_scope_whole_journal)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xFF2D2D34))
                                    .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                                    .padding(horizontal = 3.dp)
                                    .testTag("template_scope_toggle"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            paperApplyToWholeJournal = false
                                        }
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Tab
                                            selected = !paperApplyToWholeJournal
                                            contentDescription = currentPageScopeCd
                                        }
                                        .testTag("template_scope_current_page"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (!paperApplyToWholeJournal) {
                                                    TemplateActiveGreen.copy(alpha = 0.28f)
                                                } else {
                                                    Color.Transparent
                                                }
                                            )
                                            .border(
                                                width = if (!paperApplyToWholeJournal) 1.dp else 0.dp,
                                                color = if (!paperApplyToWholeJournal) TemplateActiveGreen else Color.Transparent,
                                                shape = RoundedCornerShape(14.dp)
                                            )
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = currentPageScopeLabel,
                                            fontSize = 11.sp,
                                            fontWeight = if (!paperApplyToWholeJournal) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (!paperApplyToWholeJournal) Color.White else Color.White.copy(alpha = 0.70f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            paperApplyToWholeJournal = true
                                        }
                                        .semantics(mergeDescendants = true) {
                                            role = Role.Tab
                                            selected = paperApplyToWholeJournal
                                            contentDescription = wholeJournalScopeCd
                                        }
                                        .testTag("template_scope_whole_journal"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (paperApplyToWholeJournal) {
                                                    TemplateActiveGreen.copy(alpha = 0.28f)
                                                } else {
                                                    Color.Transparent
                                                }
                                            )
                                            .border(
                                                width = if (paperApplyToWholeJournal) 1.dp else 0.dp,
                                                color = if (paperApplyToWholeJournal) TemplateActiveGreen else Color.Transparent,
                                                shape = RoundedCornerShape(14.dp)
                                            )
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = wholeJournalScopeLabel,
                                            fontSize = 11.sp,
                                            fontWeight = if (paperApplyToWholeJournal) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (paperApplyToWholeJournal) Color.White else Color.White.copy(alpha = 0.70f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        // Optional Rainbow Page Tint & Cold-Press Grain Sub-Row toggled by Blue `+` Card
                        AnimatedVisibility(visible = showTintSubRow) {
                            val isCustomNonPresetTint = pageBackgroundArgb != null &&
                                PageTintCatalog.swatches.none { it.first == pageBackgroundArgb }
                            val previewCustomArgb = PaperRenderer.hslToOpaqueArgb(
                                customTintHue,
                                customTintSat,
                                customTintLight
                            )
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    // Grain pill toggle
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (grainEnabled) TemplateActiveGreen.copy(alpha = 0.22f) else Color(0xFF3A3A40))
                                            .border(
                                                1.dp,
                                                if (grainEnabled) TemplateActiveGreen else Color.White.copy(alpha = 0.16f),
                                                RoundedCornerShape(14.dp)
                                            )
                                            .clickable { dispatchToggleGrain(!grainEnabled) }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                            .testTag("template_grain_toggle")
                                    ) {
                                        Text(
                                            text = if (grainEnabled) {
                                                stringResource(R.string.tray_grain_on)
                                            } else {
                                                stringResource(R.string.tray_grain_off)
                                            },
                                            fontSize = 11.sp,
                                            color = Color.White
                                        )
                                    }

                                    // One-tap: use active brush color as custom page background tint
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0xFF3A3A40))
                                            .border(
                                                1.dp,
                                                if (pageBackgroundArgb == toolState.activeColorArgb) TemplateActiveGreen else Color.White.copy(alpha = 0.16f),
                                                RoundedCornerShape(14.dp)
                                            )
                                            .clickable { dispatchSetPageTint(toolState.activeColorArgb) }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                            .testTag("template_tint_use_brush"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(activeColor)
                                                .border(0.8.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                                        )
                                        Text(
                                            text = stringResource(R.string.tray_tint_use_brush),
                                            fontSize = 11.sp,
                                            color = Color.White
                                        )
                                    }

                                    // Custom arbitrary ARGB page tint toggle pill
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (showCustomTintSliders || isCustomNonPresetTint) {
                                                    TemplateActiveGreen.copy(alpha = 0.22f)
                                                } else {
                                                    Color(0xFF3A3A40)
                                                }
                                            )
                                            .border(
                                                1.dp,
                                                if (showCustomTintSliders || isCustomNonPresetTint) TemplateActiveGreen else Color.White.copy(alpha = 0.16f),
                                                RoundedCornerShape(14.dp)
                                            )
                                            .clickable {
                                                if (!showCustomTintSliders) {
                                                    val seed = pageBackgroundArgb ?: toolState.activeColorArgb
                                                    val hsl = PaperRenderer.argbToHsl(seed)
                                                    customTintHue = hsl[0]
                                                    customTintSat = hsl[1].coerceIn(0.25f, 0.85f)
                                                    customTintLight = hsl[2].coerceIn(0.14f, 0.96f)
                                                }
                                                showCustomTintSliders = !showCustomTintSliders
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                            .testTag("template_custom_tint_toggle"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (isCustomNonPresetTint) {
                                                        Color(pageBackgroundArgb)
                                                    } else {
                                                        Color(previewCustomArgb)
                                                    }
                                                )
                                                .border(0.8.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                                        )
                                        Text(
                                            text = stringResource(R.string.common_custom_bg_color),
                                            fontSize = 11.sp,
                                            color = Color.White
                                        )
                                    }

                                    PageTintCatalog.swatches.forEach { (tintArgb, label) ->
                                        val selected = pageBackgroundArgb == tintArgb
                                        val dotColor = tintArgb?.let { Color(it) } ?: Color(PaperRenderer.getPaperBaseColor(currentTemplate))
                                        Box(
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                                .border(
                                                    width = if (selected) 2.5.dp else 1.dp,
                                                    color = if (selected) TemplateActiveGreen else Color.White.copy(alpha = 0.35f),
                                                    shape = CircleShape
                                                )
                                                .clickable { dispatchSetPageTint(tintArgb) }
                                                .semantics { contentDescription = label }
                                        )
                                    }
                                }

                                AnimatedVisibility(visible = showCustomTintSliders) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color(0xFF2D2D34))
                                            .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(20.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(previewCustomArgb))
                                                        .border(1.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                                                )
                                                Text(
                                                    text = stringResource(
                                                        R.string.tray_custom_paper_color_hex,
                                                        (previewCustomArgb and 0xFFFFFFL).toString(16).uppercase().padStart(6, '0')
                                                    ),
                                                    fontSize = 11.sp,
                                                    color = Color.White.copy(alpha = 0.88f)
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(TemplateActiveGreen)
                                                    .clickable { dispatchSetPageTint(previewCustomArgb) }
                                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                                    .testTag("template_custom_tint_apply")
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.common_apply_bg_color),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(stringResource(R.string.common_hue), fontSize = 10.sp, color = Color.White.copy(alpha = 0.72f))
                                            Slider(
                                                value = customTintHue,
                                                onValueChange = { customTintHue = it },
                                                onValueChangeFinished = {
                                                    dispatchSetPageTint(
                                                        PaperRenderer.hslToOpaqueArgb(
                                                            customTintHue,
                                                            customTintSat,
                                                            customTintLight
                                                        )
                                                    )
                                                },
                                                valueRange = 0f..360f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color(previewCustomArgb),
                                                    activeTrackColor = Color(previewCustomArgb),
                                                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(28.dp)
                                                    .testTag("template_custom_tint_hue_slider")
                                            )
                                            Text(stringResource(R.string.common_lightness), fontSize = 10.sp, color = Color.White.copy(alpha = 0.72f))
                                            Slider(
                                                value = customTintLight,
                                                onValueChange = { customTintLight = it },
                                                onValueChangeFinished = {
                                                    dispatchSetPageTint(
                                                        PaperRenderer.hslToOpaqueArgb(
                                                            customTintHue,
                                                            customTintSat,
                                                            customTintLight
                                                        )
                                                    )
                                                },
                                                valueRange = 0.12f..0.98f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = Color.White,
                                                    activeTrackColor = Color.White.copy(alpha = 0.85f),
                                                    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(28.dp)
                                                    .testTag("template_custom_tint_lightness_slider")
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Exact Video Visual Paper Template Cards Row: [Blue +] [Blank] [Grid] [Dot] [Lined] [Cream] [Storyboard]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Leftmost Blue `+` Card (toggles rainbow page tint & paper grain options)
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .width(58.dp)
                                    .height(56.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color(0xFF3A8CF5), Color(0xFF256FD6))
                                        )
                                    )
                                    .border(
                                        width = if (showTintSubRow) 1.5.dp else 0.8.dp,
                                        color = if (showTintSubRow) Color.White else Color.White.copy(alpha = 0.24f),
                                        shape = RoundedCornerShape(9.dp)
                                    )
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showTintSubRow = !showTintSubRow
                                    }
                                    .testTag("template_tint_plus_card"),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = stringResource(R.string.cd_tray_custom_page_tint),
                                        tint = Color.White,
                                        modifier = Modifier.size(21.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.canvas_bg_color_short),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White
                                    )
                                }
                                if (pageBackgroundArgb != null) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(pageBackgroundArgb))
                                            .border(1.dp, Color.White, CircleShape)
                                    )
                                }
                            }

                            PaperTemplate.entries.forEach { tmpl ->
                                val isActive = tmpl == currentTemplate
                                PaperTemplateVisualCard(
                                    template = tmpl,
                                    isActive = isActive,
                                    onClick = { onApplyTemplate(tmpl, paperApplyToWholeJournal) }
                                )
                            }
                        }
                    }
                }

                // ROLLER PATTERN QUICK-SWITCH BAR (visible when Roller is active & no drawer is open)
                AnimatedVisibility(
                    visible = toolState.activeTool == BrushTool.ROLLER &&
                        openDrawer == TrayDrawer.NONE &&
                        !toolState.showColorMixer &&
                        !toolState.isDrawingActive,
                    enter = fadeIn(tween(140)) + expandVertically(
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                        expandFrom = Alignment.Bottom
                    ),
                    exit = fadeOut(tween(110)) + shrinkVertically(
                        animationSpec = tween(120),
                        shrinkTowards = Alignment.Bottom
                    )
                ) {
                    RollerPatternQuickBar(
                        activePattern = activeRollerPattern,
                        activeColor = activeColor,
                        onSelectPattern = { pattern ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            RollerPatternSelection.select(pattern)
                        }
                    )
                }

                // SPOTLIGHT SUB-MODE QUICK-SWITCH BAR (visible when Spotlight is active & no drawer is open)
                AnimatedVisibility(
                    visible = toolState.activeTool == BrushTool.SPOTLIGHT &&
                        openDrawer == TrayDrawer.NONE &&
                        !toolState.showColorMixer &&
                        !toolState.isDrawingActive,
                    enter = fadeIn(tween(140)) + expandVertically(
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
                        expandFrom = Alignment.Bottom
                    ),
                    exit = fadeOut(tween(110)) + shrinkVertically(
                        animationSpec = tween(120),
                        shrinkTowards = Alignment.Bottom
                    )
                ) {
                    SpotlightModeQuickBar(
                        activeMode = activeSpotlightMode,
                        onSelectMode = { mode ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            SpotlightModeSelection.select(mode)
                        }
                    )
                }

                // FLUSH-BOTTOM 1:1 MATTE DARK CHARCOAL RECESSED INSTRUMENT BAR (00:29–00:42)
                val hideTrayDesc = stringResource(R.string.action_hide_tray)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(20.dp, RoundedCornerShape(0.dp), ambientColor = Color(0x77000000))
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(TrayDarkTop, TrayDarkBottom)
                            )
                        )
                        .pointerInput(collapseThresholdPx, collapseMaxOffsetPx) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (shouldCollapseTrayOnDownwardDrag(dragOffsetY, collapseThresholdPx)) {
                                        collapseTray()
                                    }
                                    dragOffsetY = 0f
                                },
                                onDragCancel = { dragOffsetY = 0f },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    dragOffsetY = clampExpandedDragOffset(
                                        dragOffsetY + dragAmount,
                                        collapseMaxOffsetPx
                                    )
                                }
                            )
                        }
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction(label = hideTrayDesc) {
                                    collapseTray()
                                    true
                                }
                            )
                        }
                        .testTag("physical_tool_tray_bar")
                        .navigationBarsPadding()
                        .padding(bottom = TRAY_BOTTOM_BREATHING_PADDING_DP),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    // Subtle matte top rim highlight + recessed inner well shadow
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(0.8.dp)
                            .background(Color.White.copy(alpha = 0.13f))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 0.8.dp)
                            .fillMaxWidth()
                            .height(7.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent)
                                )
                            )
                    )

                    val toolScrollState = rememberScrollState()
                    var brushViewportWidthPx by remember { mutableIntStateOf(0) }
                    val toolItemBounds = remember { mutableStateMapOf<BrushTool, Pair<Float, Float>>() }
                    val activeToolBounds = toolItemBounds[toolState.activeTool]

                    LaunchedEffect(
                        toolState.activeTool,
                        brushViewportWidthPx,
                        toolScrollState.maxValue,
                        activeToolBounds
                    ) {
                        if (toolScrollState.maxValue <= 0 || brushViewportWidthPx <= 0) return@LaunchedEffect
                        val (itemLeftPx, itemWidthPx) = activeToolBounds ?: return@LaunchedEffect
                        val targetScrollPx = computeCenteredToolScrollTargetPx(
                            itemLeftPx = itemLeftPx,
                            itemWidthPx = itemWidthPx,
                            viewportWidthPx = brushViewportWidthPx,
                            maxScrollPx = toolScrollState.maxValue
                        )
                        if (toolScrollState.value != targetScrollPx) {
                            toolScrollState.animateScrollTo(targetScrollPx)
                        }
                    }

                    fun trackToolBounds(tool: BrushTool): Modifier = Modifier.onGloballyPositioned { coords ->
                        val nextBounds = coords.positionInParent().x to coords.size.width.toFloat()
                        if (toolItemBounds[tool] != nextBounds) {
                            toolItemBounds[tool] = nextBounds
                        }
                    }

                    Row(
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxWidth()
                            .height(86.dp)
                            .padding(start = 2.dp, end = 2.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        // Left scrollable brush zone (fills remaining width on narrow phones, hugs content on wide tablets)
                        Box(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .fillMaxHeight()
                                .clipToBounds()
                                .onSizeChanged { size ->
                                    if (brushViewportWidthPx != size.width) {
                                        brushViewportWidthPx = size.width
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .horizontalScroll(toolScrollState)
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
                            ) {
                                // 1. ERASER (far left, matching video 00:29–00:42)
                                PaperInstrumentItem(
                                    tool = BrushTool.ERASER,
                                    isSelected = toolState.activeTool == BrushTool.ERASER,
                                    inkColor = if (toolState.eraserSoftness == EraserSoftness.SOFT) Color(0xFFE7B6AE) else Color(0xFFD68D84),
                                    testTag = "tool_eraser_smudge",
                                    modifier = trackToolBounds(BrushTool.ERASER),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        if (toolState.activeTool == BrushTool.ERASER) {
                                            onToggleEraserSoftness()
                                        } else {
                                            onSelectTool(BrushTool.ERASER)
                                        }
                                    }
                                )

                                // 2. FOUNTAIN PEN
                                PaperInstrumentItem(
                                    tool = BrushTool.FOUNTAIN_PEN,
                                    isSelected = toolState.activeTool == BrushTool.FOUNTAIN_PEN,
                                    inkColor = activeColor,
                                    testTag = "tool_fountain_pen",
                                    modifier = trackToolBounds(BrushTool.FOUNTAIN_PEN),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.FOUNTAIN_PEN)
                                    }
                                )

                                // 3. PENCIL
                                PaperInstrumentItem(
                                    tool = BrushTool.PENCIL,
                                    isSelected = toolState.activeTool == BrushTool.PENCIL,
                                    inkColor = activeColor,
                                    testTag = "tool_pencil",
                                    modifier = trackToolBounds(BrushTool.PENCIL),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.PENCIL)
                                    }
                                )

                                // 4. MARKER
                                PaperInstrumentItem(
                                    tool = BrushTool.MARKER,
                                    isSelected = toolState.activeTool == BrushTool.MARKER,
                                    inkColor = activeColor,
                                    testTag = "tool_marker",
                                    modifier = trackToolBounds(BrushTool.MARKER),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.MARKER)
                                    }
                                )

                                // 5. WATERCOLOR BRUSH
                                PaperInstrumentItem(
                                    tool = BrushTool.WATERCOLOR,
                                    isSelected = toolState.activeTool == BrushTool.WATERCOLOR,
                                    inkColor = activeColor,
                                    testTag = "tool_watercolor",
                                    modifier = trackToolBounds(BrushTool.WATERCOLOR),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.WATERCOLOR)
                                    }
                                )

                                // 6. FILL ROLLER
                                PaperInstrumentItem(
                                    tool = BrushTool.FILL,
                                    isSelected = toolState.activeTool == BrushTool.FILL,
                                    inkColor = activeColor,
                                    testTag = "tool_fill_cut",
                                    modifier = trackToolBounds(BrushTool.FILL),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.FILL)
                                    }
                                )

                                // 7. ICONIC BRIGHT WHITE DOUBLE-LOOP SCISSORS (✂) — centerpiece landmark of video 00:29–00:42!
                                PaperInstrumentItem(
                                    tool = BrushTool.CUT_LASSO,
                                    isSelected = toolState.activeTool == BrushTool.CUT_LASSO,
                                    inkColor = activeColor,
                                    testTag = "tool_cut_scissors",
                                    modifier = trackToolBounds(BrushTool.CUT_LASSO),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.CUT_LASSO)
                                    }
                                )

                                // 8. SMUDGE BLENDING STUMP
                                PaperInstrumentItem(
                                    tool = BrushTool.SMUDGE,
                                    isSelected = toolState.activeTool == BrushTool.SMUDGE,
                                    inkColor = activeColor,
                                    testTag = "tool_smudge",
                                    modifier = trackToolBounds(BrushTool.SMUDGE),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.SMUDGE)
                                    }
                                )

                                // 9. TEXTURE ROLLER
                                PaperInstrumentItem(
                                    tool = BrushTool.ROLLER,
                                    isSelected = toolState.activeTool == BrushTool.ROLLER,
                                    inkColor = activeColor,
                                    testTag = "tool_roller",
                                    modifier = trackToolBounds(BrushTool.ROLLER),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.ROLLER)
                                    }
                                )

                                // 10. SPOTLIGHT ANNOTATION PEN
                                PaperInstrumentItem(
                                    tool = BrushTool.SPOTLIGHT,
                                    isSelected = toolState.activeTool == BrushTool.SPOTLIGHT,
                                    inkColor = activeColor,
                                    testTag = "tool_spotlight",
                                    modifier = trackToolBounds(BrushTool.SPOTLIGHT),
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.SPOTLIGHT)
                                    }
                                )
                            }

                            // Dynamic edge fade hints — only rendered when the brush strip actually overflows
                            if (toolScrollState.canScrollBackward) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterStart)
                                        .fillMaxHeight()
                                        .width(16.dp)
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(TrayEdgeFadeColor, Color.Transparent)
                                            )
                                        )
                                        .testTag("tool_tray_scroll_fade_start")
                                )
                            }
                            if (toolScrollState.canScrollForward) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .fillMaxHeight()
                                        .width(16.dp)
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(Color.Transparent, TrayEdgeFadeColor)
                                            )
                                        )
                                        .testTag("tool_tray_scroll_fade_end")
                                )
                            }
                        }

                        // Right pinned utility cluster (Divider + Ruler + Color Well + Photo + Paper Template)
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                            // Subtle vertical studio divider separating drawing instruments from Ruler/Color/Photo/Template cluster
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 17.dp, start = 1.dp, end = 1.dp)
                                    .width(1.dp)
                                    .height(36.dp)
                                    .background(Color.White.copy(alpha = 0.12f))
                            )

                            // 8.5 PHYSICAL RULER QUICK TOGGLE BUTTON (pinned in main toolbar right next to divider)
                            val rulerBtnScale by animateFloatAsState(
                                targetValue = if (isRulerActive) 1.07f else 1.0f,
                                animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                                label = "rulerBtnScale"
                            )
                            val rulerActionLabel = stringResource(R.string.action_ruler)
                            val rulerContentDesc = stringResource(
                                if (isRulerActive) R.string.cd_ruler_hide else R.string.cd_ruler_show
                            )
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 18.dp)
                                    .minimumInteractiveComponentSize()
                                    .graphicsLayer {
                                        scaleX = rulerBtnScale
                                        scaleY = rulerBtnScale
                                    }
                                    .width(36.dp)
                                    .height(32.dp)
                                    .shadow(if (isRulerActive) 6.dp else 2.dp, RoundedCornerShape(7.dp))
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        if (isRulerActive) {
                                            Brush.verticalGradient(listOf(Color(0xFF3A8CF5), Color(0xFF256FD6)))
                                        } else {
                                            Brush.verticalGradient(listOf(Color(0xFF45454F), Color(0xFF32323A)))
                                        }
                                    )
                                    .border(
                                        width = if (isRulerActive) 1.5.dp else 1.dp,
                                        color = if (isRulerActive) Color.White else Color.White.copy(alpha = 0.24f),
                                        shape = RoundedCornerShape(7.dp)
                                    )
                                    .clickable(onClickLabel = rulerActionLabel) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        CanvasRulerSelection.toggle()
                                        openDrawer = TrayDrawer.NONE
                                    }
                                    .testTag("canvas_ruler_toggle_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Straighten,
                                    contentDescription = rulerContentDesc,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            // 9. CIRCULAR BEVELED COLOR WELL (right group — tap toggles Color Swatch Drawer, drag drops color directly into custom palette slot!)
                            val colorWellScale by animateFloatAsState(
                                targetValue = when {
                                    activeTrayDragSession?.source == TraySwatchDragSource.COLOR_WELL_TO_SLOT -> 1.12f
                                    isColorDrawerActive -> 1.08f
                                    else -> 1.0f
                                },
                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                label = "colorWellScale"
                            )
                            var colorWellRootPos by remember { mutableStateOf(Offset.Zero) }
                            val toggleColorDrawer: () -> Unit = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (latestIsEyedropperActive) {
                                    latestOnToggleEyedropper()
                                    openDrawer = TrayDrawer.COLOR
                                } else if (openDrawer == TrayDrawer.COLOR || latestShowColorMixer) {
                                    openDrawer = TrayDrawer.NONE
                                    if (latestShowColorMixer) latestOnCloseColorMixer()
                                } else {
                                    openDrawer = TrayDrawer.COLOR
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 15.dp)
                                    .minimumInteractiveComponentSize()
                                    .onGloballyPositioned { colorWellRootPos = it.positionInRoot() }
                                    .graphicsLayer {
                                        scaleX = colorWellScale
                                        scaleY = colorWellScale
                                    }
                                    .size(40.dp)
                                    .shadow(if (isColorDrawerActive) 8.dp else 4.dp, CircleShape)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0xFF4B4B54), Color(0xFF1A1A1E))
                                        )
                                    )
                                    .padding(2.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0xFFFFFFFF), Color(0xFFD5D7DE))
                                        )
                                    )
                                    .padding(2.5.dp)
                                    .clip(CircleShape)
                                    .background(activeColor)
                                    .then(
                                        if (isColorDrawerActive) {
                                            Modifier.border(2.dp, TemplatePlusBlue, CircleShape)
                                        } else Modifier
                                    )
                                    .pointerInput(Unit) {
                                        val touchSlop = viewConfiguration.touchSlop
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            var totalDx = 0f
                                            var totalDy = 0f
                                            var draggingFromWell = false
                                            var dragSessionId: Long? = null

                                            try {
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    val change = event.changes.firstOrNull { it.id == down.id }
                                                        ?: event.changes.firstOrNull()
                                                        ?: break
                                                    if (!change.pressed) {
                                                        if (!draggingFromWell && !change.isConsumed) {
                                                            toggleColorDrawer()
                                                        } else if (draggingFromWell) {
                                                            val sessionId = dragSessionId
                                                            val currentDrag = activeTrayDragSession
                                                            if (!change.isConsumed && sessionId != null && currentDrag?.sessionId == sessionId) {
                                                                change.consume()
                                                                val releasePoint = colorWellRootPos + change.position
                                                                val dragArgb = currentDrag.argb
                                                                if (!tryDropIntoMixerBowl(releasePoint, dragArgb)) {
                                                                    val pages = latestPalettePages
                                                                    val currentPageIdx = palettePagerState.currentPage.coerceIn(0, pages.lastIndex)
                                                                    val currentCustomPage = pages.getOrNull(currentPageIdx)?.takeIf { it.isCustom }
                                                                        ?: pages.firstOrNull { it.isCustom }
                                                                    if (currentCustomPage != null) {
                                                                        val targetSlot = findHoveredCustomSlot(releasePoint, currentCustomPage.customPageIndex)
                                                                        if (targetSlot != null) {
                                                                            val res = assignSlotAndReport(
                                                                                currentCustomPage.customPageIndex,
                                                                                targetSlot,
                                                                                dragArgb
                                                                            )
                                                                            reportWriteResultInDrawer(res)
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        break
                                                    }

                                                    val delta = change.positionChange()
                                                    totalDx += delta.x
                                                    totalDy += delta.y
                                                    val dist = (change.position - down.position).getDistance()

                                                    if (!draggingFromWell && dist > touchSlop) {
                                                        // Yield pure downward drag to tray collapse regardless of drawer state; claim upward/sideways drag
                                                        if (totalDy > touchSlop * 0.8f && abs(totalDy) > abs(totalDx) * 1.4f) {
                                                            return@awaitEachGesture
                                                        }
                                                        change.consume()
                                                        draggingFromWell = true
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        openDrawer = TrayDrawer.COLOR
                                                        val pages = latestPalettePages
                                                        val currentPageIdx = palettePagerState.currentPage.coerceIn(0, pages.lastIndex)
                                                        if (pages.getOrNull(currentPageIdx)?.isCustom != true) {
                                                            val firstCustomPageIdx = pages.indexOfFirst { it.isCustom }
                                                            if (firstCustomPageIdx >= 0) {
                                                                latestOnSelectPaletteIndex(firstCustomPageIdx)
                                                                pagerCoroutineScope.launch {
                                                                    palettePagerState.scrollToPage(firstCustomPageIdx)
                                                                }
                                                            }
                                                        }
                                                        dragSessionId = startTraySwatchDrag(
                                                            source = TraySwatchDragSource.COLOR_WELL_TO_SLOT,
                                                            argb = latestActiveColorArgb,
                                                            sourcePageIndex = -1,
                                                            sourceSlotIndex = -1,
                                                            pointerInRoot = colorWellRootPos + change.position
                                                        )
                                                    } else if (draggingFromWell) {
                                                        val sessionId = dragSessionId
                                                        if (sessionId == null || !updateTraySwatchDragPointer(sessionId, colorWellRootPos + change.position)) {
                                                            break
                                                        }
                                                        change.consume()
                                                    }
                                                }
                                            } finally {
                                                dragSessionId?.let(::clearTraySwatchDrag)
                                            }
                                        }
                                    }
                                    .testTag("color_mixer_button")
                                    .semantics {
                                        contentDescription = context.getString(R.string.cd_tray_color_well)
                                        onClick(label = context.getString(R.string.cd_tray_toggle_palette)) {
                                            toggleColorDrawer()
                                            true
                                        }
                                    }
                            ) {
                                // Subtle ceramic gloss sheen inside the color well
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            colors = listOf(Color.White.copy(alpha = 0.30f), Color.Transparent),
                                            center = Offset(size.width * 0.32f, size.height * 0.28f),
                                            radius = size.minDimension * 0.55f
                                        )
                                    )
                                }
                            }

                            // 10. PHOTO THUMBNAIL CARD BUTTON (toggles Photo & Canvas Studio Drawer!)
                            val photoBtnScale by animateFloatAsState(
                                targetValue = if (openDrawer == TrayDrawer.PHOTO) 1.07f else 1.0f,
                                animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                                label = "photoBtnScale"
                            )
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 18.dp)
                                    .minimumInteractiveComponentSize()
                                    .graphicsLayer {
                                        scaleX = photoBtnScale
                                        scaleY = photoBtnScale
                                    }
                                    .width(38.dp)
                                    .height(32.dp)
                                    .shadow(if (openDrawer == TrayDrawer.PHOTO) 6.dp else 2.dp, RoundedCornerShape(7.dp))
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        if (isPhotoEditMode) {
                                            Brush.verticalGradient(listOf(Color(0xFF34C759), Color(0xFF249A43)))
                                        } else if (openDrawer == TrayDrawer.PHOTO) {
                                            Brush.verticalGradient(listOf(Color(0xFF3A8CF5), Color(0xFF256FD6)))
                                        } else {
                                            Brush.verticalGradient(listOf(Color(0xFF45454F), Color(0xFF32323A)))
                                        }
                                    )
                                    .border(
                                        width = if (openDrawer == TrayDrawer.PHOTO || isPhotoEditMode) 1.5.dp else 1.dp,
                                        color = if (openDrawer == TrayDrawer.PHOTO || isPhotoEditMode) Color.White else Color.White.copy(alpha = 0.24f),
                                        shape = RoundedCornerShape(7.dp)
                                    )
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (toolState.showColorMixer) onCloseColorMixer()
                                        openDrawer = if (openDrawer == TrayDrawer.PHOTO) TrayDrawer.NONE else TrayDrawer.PHOTO
                                    }
                                    .testTag("canvas_add_photo_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Image,
                                    contentDescription = stringResource(R.string.action_add_photo),
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            // 11. PAPER TEMPLATE CARD BUTTON (toggles Paper Template Visual Drawer!)
                            val templateBtnScale by animateFloatAsState(
                                targetValue = if (openDrawer == TrayDrawer.TEMPLATE) 1.07f else 1.0f,
                                animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                                label = "templateBtnScale"
                            )
                            val paperTemplateDesc = stringResource(R.string.action_paper_template)
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 18.dp)
                                    .minimumInteractiveComponentSize()
                                    .graphicsLayer {
                                        scaleX = templateBtnScale
                                        scaleY = templateBtnScale
                                    }
                                    .width(36.dp)
                                    .height(32.dp)
                                    .shadow(if (openDrawer == TrayDrawer.TEMPLATE) 6.dp else 2.dp, RoundedCornerShape(7.dp))
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(PaperRenderer.getPaperBaseColor(currentTemplate, pageBackgroundArgb)))
                                    .border(
                                        width = if (openDrawer == TrayDrawer.TEMPLATE) 2.dp else 1.dp,
                                        color = if (openDrawer == TrayDrawer.TEMPLATE) TemplateActiveGreen else Color.White.copy(alpha = 0.48f),
                                        shape = RoundedCornerShape(7.dp)
                                    )
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (toolState.showColorMixer) onCloseColorMixer()
                                        paperApplyToWholeJournal = false
                                        openDrawer = if (openDrawer == TrayDrawer.TEMPLATE) TrayDrawer.NONE else TrayDrawer.TEMPLATE
                                    }
                                    .testTag("canvas_template_drawer_button")
                                    .semantics { contentDescription = paperTemplateDesc }
                            ) {
                                MiniTemplatePatternCanvas(template = currentTemplate, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }

        // Non-shifting floating delete-zone indicator during custom swatch drag
        if (visibleTrayDragSession?.source == TraySwatchDragSource.CUSTOM_SWATCH_REORDER) {
            TrayDragDeleteBanner(
                isDragInDeleteZoneState = isDragInDeleteZoneState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(19f)
            )
        }

        // Floating dragged swatch bead overlay above the tray during custom swatch reorder/delete or color-well drag
        visibleTrayDragSession?.let { drag ->
            TrayFloatingDragSwatch(
                argb = drag.argb,
                pointerInRootProvider = { trayDragPointerInRoot },
                trayRootPosInRootProvider = { trayRootPosInRoot },
                isDragInDeleteZoneState = isDragInDeleteZoneState,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .zIndex(20f)
            )
        }
    }

    if (showClearCanvasConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearCanvasConfirmDialog = false },
            modifier = Modifier.testTag("confirm_clear_canvas_dialog"),
            title = { Text(stringResource(R.string.tray_clear_canvas_title)) },
            text = { Text(stringResource(R.string.tray_clear_canvas_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearCanvasConfirmDialog = false
                        onClearCanvas()
                    },
                    modifier = Modifier.testTag("confirm_clear_canvas_button")
                ) { Text(stringResource(R.string.tray_clear_canvas_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearCanvasConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_clear_canvas_button")
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    pendingCustomPaletteDelete?.let { pendingDelete ->
        val dialogTitle = if (pendingDelete.isClearOnly) {
            stringResource(R.string.tray_clear_custom_palette_title)
        } else {
            stringResource(R.string.tray_delete_custom_palette_title)
        }
        val dialogMessage = if (pendingDelete.isClearOnly) {
            stringResource(R.string.tray_clear_custom_palette_message, pendingDelete.pageTitle)
        } else {
            stringResource(R.string.tray_delete_custom_palette_message, pendingDelete.pageTitle)
        }
        val confirmLabel = if (pendingDelete.isClearOnly) {
            stringResource(R.string.tray_clear_custom_palette_confirm)
        } else {
            stringResource(R.string.tray_delete_custom_palette_confirm)
        }
        AlertDialog(
            onDismissRequest = { pendingCustomPaletteDelete = null },
            modifier = Modifier.testTag("confirm_delete_custom_palette_dialog"),
            title = { Text(dialogTitle) },
            text = { Text(dialogMessage) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingCustomPaletteDelete = null
                        onDeleteCustomPalettePage(pendingDelete.customPageIndex)
                    },
                    modifier = Modifier.testTag("confirm_delete_custom_palette_button")
                ) { Text(confirmLabel, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingCustomPaletteDelete = null },
                    modifier = Modifier.testTag("cancel_delete_custom_palette_button")
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun Modifier.drawerBodyCollapseGesture(
    collapseThresholdPx: Float,
    collapseMaxOffsetPx: Float,
    isSwatchDragActive: () -> Boolean,
    getDragOffsetY: () -> Float,
    onDragOffsetChange: (Float) -> Unit,
    onCollapseTray: () -> Unit
): Modifier {
    val latestIsSwatchDragActive by rememberUpdatedState(isSwatchDragActive)
    val latestGetDragOffsetY by rememberUpdatedState(getDragOffsetY)
    val latestOnDragOffsetChange by rememberUpdatedState(onDragOffsetChange)
    val latestOnCollapseTray by rememberUpdatedState(onCollapseTray)
    return this.pointerInput(collapseThresholdPx, collapseMaxOffsetPx) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var totalDx = 0f
            var totalDy = 0f
            var draggingToCollapse = false

            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                    ?: event.changes.firstOrNull()
                    ?: break

                if (!change.pressed) {
                    if (draggingToCollapse) {
                        change.consume()
                        if (shouldCollapseTrayOnDownwardDrag(latestGetDragOffsetY(), collapseThresholdPx)) {
                            latestOnCollapseTray()
                        }
                        latestOnDragOffsetChange(0f)
                    }
                    break
                }

                if (latestIsSwatchDragActive() || change.isConsumed) {
                    if (draggingToCollapse) {
                        latestOnDragOffsetChange(0f)
                    }
                    break
                }

                val delta = change.positionChange()
                totalDx += delta.x
                totalDy += delta.y

                if (!draggingToCollapse) {
                    if (abs(totalDx) > touchSlop && abs(totalDx) >= abs(totalDy)) {
                        break
                    }
                    if (totalDy > touchSlop && abs(totalDy) > abs(totalDx) * 1.4f) {
                        draggingToCollapse = true
                        change.consume()
                        latestOnDragOffsetChange(
                            clampExpandedDragOffset(
                                latestGetDragOffsetY() + delta.y,
                                collapseMaxOffsetPx
                            )
                        )
                    }
                } else {
                    change.consume()
                    latestOnDragOffsetChange(
                        clampExpandedDragOffset(
                            latestGetDragOffsetY() + delta.y,
                            collapseMaxOffsetPx
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerTopDragHandle(
    collapseThresholdPx: Float,
    collapseMaxOffsetPx: Float,
    getDragOffsetY: () -> Float,
    onDragOffsetChange: (Float) -> Unit,
    onCollapseTray: () -> Unit
) {
    val latestGetDragOffsetY by rememberUpdatedState(getDragOffsetY)
    val latestOnDragOffsetChange by rememberUpdatedState(onDragOffsetChange)
    val latestOnCollapseTray by rememberUpdatedState(onCollapseTray)
    val hideTrayDesc = stringResource(R.string.action_hide_tray)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(18.dp)
            .pointerInput(collapseThresholdPx, collapseMaxOffsetPx) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (shouldCollapseTrayOnDownwardDrag(latestGetDragOffsetY(), collapseThresholdPx)) {
                            latestOnCollapseTray()
                        }
                        latestOnDragOffsetChange(0f)
                    },
                    onDragCancel = { latestOnDragOffsetChange(0f) },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        latestOnDragOffsetChange(
                            clampExpandedDragOffset(
                                latestGetDragOffsetY() + dragAmount,
                                collapseMaxOffsetPx
                            )
                        )
                    }
                )
            }
            .semantics { contentDescription = hideTrayDesc }
            .testTag("drawer_top_drag_handle"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(34.dp)
                .height(3.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.28f))
        )
    }
}

@Composable
private fun DarkDrawerActionCard(
    icon: ImageVector,
    label: String,
    accent: Color = Color(0xFF3A3A42),
    highlighted: Boolean = false,
    contentDescription: String = label,
    testTag: String,
    onClick: () -> Unit
) {
    val bgBrush = when {
        highlighted -> Brush.verticalGradient(listOf(TemplatePlusBlue.copy(alpha = 0.34f), TemplatePlusBlue.copy(alpha = 0.20f)))
        accent != Color(0xFF3A3A42) -> Brush.verticalGradient(listOf(accent.copy(alpha = 0.32f), accent.copy(alpha = 0.18f)))
        else -> Brush.verticalGradient(listOf(Color(0xFF393942), Color(0xFF2D2D34)))
    }
    val border = when {
        highlighted -> TemplatePlusBlue
        accent != Color(0xFF3A3A42) -> accent.copy(alpha = 0.72f)
        else -> Color.White.copy(alpha = 0.14f)
    }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .widthIn(min = 70.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bgBrush)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (highlighted) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(TemplateActiveGreen)
            )
        }
    }
}

/**
 * 1:1 Paper Template Visual Mini-Preview Card with iconic bright green checkmark circle badge (#34C759)
 * matching video 00:40–00:42!
 */
@Composable
private fun PaperTemplateVisualCard(
    template: PaperTemplate,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val paperBg = Color(PaperRenderer.getPaperBaseColor(template))
    val cardScale by animateFloatAsState(
        targetValue = if (isActive) 1.04f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "templateCardScale"
    )
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .width(78.dp)
            .height(56.dp)
            .shadow(if (isActive) 6.dp else 2.dp, RoundedCornerShape(9.dp))
            .clip(RoundedCornerShape(9.dp))
            .background(paperBg)
            .border(
                width = if (isActive) 2.dp else 1.dp,
                color = if (isActive) TemplateActiveGreen else Color.White.copy(alpha = 0.22f),
                shape = RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .testTag("template_card_${template.name}")
    ) {
        MiniTemplatePatternCanvas(template = template, modifier = Modifier.fillMaxSize())

        // Crisp subtle label pill along bottom edge
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xA61A1A1E))
                .padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = template.label,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Iconic bright green circle checkmark badge on active template (00:40–00:42)
        if (isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(TemplateActiveGreen)
                    .border(1.2.dp, Color.White.copy(alpha = 0.90f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = stringResource(R.string.cd_tray_selected_template),
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

@Composable
private fun MiniTemplatePatternCanvas(
    template: PaperTemplate,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val ink = Color(0x45626878)
        when (template) {
            PaperTemplate.PURE_WHITE -> Unit
            PaperTemplate.CREAM_JOURNAL -> {
                drawLine(Color(0x28A98E6B), Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), strokeWidth = 1.2f)
            }
            PaperTemplate.DOT_GRID -> {
                val step = 10f
                var y = step
                while (y < h) {
                    var x = step
                    while (x < w) {
                        drawCircle(ink, radius = 1.1f, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
            PaperTemplate.SQUARE_GRID -> {
                val step = 11f
                var x = step
                while (x < w) {
                    drawLine(ink, Offset(x, 0f), Offset(x, h), strokeWidth = 0.8f)
                    x += step
                }
                var y = step
                while (y < h) {
                    drawLine(ink, Offset(0f, y), Offset(w, y), strokeWidth = 0.8f)
                    y += step
                }
            }
            PaperTemplate.RULED_LINES -> {
                val step = 10f
                var y = step
                while (y < h) {
                    drawLine(ink, Offset(0f, y), Offset(w, y), strokeWidth = 0.9f)
                    y += step
                }
            }
            PaperTemplate.STORYBOARD -> {
                val pad = 6f
                val fw = (w - pad * 3f) / 2f
                val fh = (h - pad * 3f) / 2f
                for (r in 0..1) {
                    for (c in 0..1) {
                        drawRect(
                            color = ink,
                            topLeft = Offset(pad + c * (fw + pad), pad + r * (fh + pad)),
                            size = Size(fw, fh),
                            style = Stroke(width = 1.1f)
                        )
                    }
                }
            }
            PaperTemplate.ISOMETRIC -> {
                val step = 12f
                val dx = step * 0.866f
                val diagY = w * 0.577f
                var x = dx
                while (x < w) {
                    drawLine(ink, Offset(x, 0f), Offset(x, h), strokeWidth = 0.7f)
                    x += dx
                }
                var y = -diagY
                while (y < h + diagY) {
                    drawLine(ink, Offset(0f, y), Offset(w, y + diagY), strokeWidth = 0.7f)
                    drawLine(ink, Offset(0f, y + diagY), Offset(w, y), strokeWidth = 0.7f)
                    y += step
                }
            }
            PaperTemplate.PLANNER -> {
                val pad = 6f
                val headerY = h * 0.22f
                val splitX = w * 0.38f
                drawLine(Color(0x66C85D3E), Offset(pad, headerY), Offset(w - pad, headerY), strokeWidth = 1.2f)
                drawLine(ink, Offset(splitX, headerY + 3f), Offset(splitX, h - 12f), strokeWidth = 0.9f)
                var ly = headerY + 8f
                while (ly < h - 12f) {
                    drawRect(ink, topLeft = Offset(pad, ly - 3f), size = Size(3.5f, 3.5f), style = Stroke(0.7f))
                    drawLine(ink, Offset(pad + 6f, ly), Offset(splitX - 3f, ly), strokeWidth = 0.7f)
                    drawLine(ink, Offset(splitX + 3f, ly), Offset(w - pad, ly), strokeWidth = 0.7f)
                    ly += 7f
                }
            }
        }
    }
}

internal fun computeCenteredToolScrollTargetPx(
    itemLeftPx: Float,
    itemWidthPx: Float,
    viewportWidthPx: Int,
    maxScrollPx: Int
): Int {
    if (maxScrollPx <= 0 || viewportWidthPx <= 0) return 0
    val itemCenterPx = itemLeftPx + itemWidthPx * 0.5f
    val rawTarget = (itemCenterPx - viewportWidthPx * 0.5f).roundToInt()
    return rawTarget.coerceIn(0, maxScrollPx)
}

@Composable
private fun TrayDragDeleteBanner(
    isDragInDeleteZoneState: State<Boolean>,
    modifier: Modifier = Modifier
) {
    LocalTrayRecompositionTracker.current?.invoke("TrayDragDeleteBanner")
    val isDragInDeleteZone = isDragInDeleteZoneState.value
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isDragInDeleteZone) Color(0xE8D9534F) else Color(0xDC26262C),
        border = androidx.compose.foundation.BorderStroke(
            width = if (isDragInDeleteZone) 1.4.dp else 0.8.dp,
            color = if (isDragInDeleteZone) Color(0xFFFFB4B2) else Color.White.copy(alpha = 0.24f)
        ),
        modifier = modifier
            .offset(y = (-34).dp)
            .testTag("swatch_drag_delete_zone")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = stringResource(R.string.tray_drag_release_remove_swatch),
                tint = Color.White,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = if (isDragInDeleteZone) {
                    stringResource(R.string.tray_drag_release_remove_swatch)
                } else {
                    stringResource(R.string.tray_drag_leave_strip_remove)
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White
            )
        }
    }
}

@Composable
private fun TrayFloatingDragSwatch(
    argb: Long,
    pointerInRootProvider: () -> Offset,
    trayRootPosInRootProvider: () -> Offset,
    isDragInDeleteZoneState: State<Boolean>,
    modifier: Modifier = Modifier
) {
    LocalTrayRecompositionTracker.current?.invoke("TrayFloatingDragSwatch")
    val density = LocalDensity.current
    val beadDiameterPx = remember(density) { with(density) { 36.dp.toPx() } }
    val isDragInDeleteZone = isDragInDeleteZoneState.value
    Box(
        modifier = modifier
            .offset {
                val localOffset = pointerInRootProvider() - trayRootPosInRootProvider()
                IntOffset(
                    x = (localOffset.x - beadDiameterPx * 0.5f).roundToInt(),
                    y = (localOffset.y - beadDiameterPx * 0.5f).roundToInt()
                )
            }
            .size(36.dp)
            .shadow(10.dp, CircleShape, ambientColor = Color(0xAA000000))
            .clip(CircleShape)
            .background(Color(argb))
            .border(
                width = 2.4.dp,
                color = if (isDragInDeleteZone) Color(0xFFFF6B6B) else Color.White,
                shape = CircleShape
            )
            .testTag("tray_floating_drag_swatch"),
        contentAlignment = Alignment.Center
    ) {
        if (isDragInDeleteZone) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * 1:1 Photorealistic 3D-shaded physical instrument emerging from the dark charcoal tray edge,
 * rising smoothly by 14dp with spring physics when selected (matching video 00:29–00:42!).
 */
@Composable
private fun PaperInstrumentItem(
    tool: BrushTool,
    isSelected: Boolean,
    inkColor: Color,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    LocalTrayRecompositionTracker.current?.invoke("PaperInstrumentItem")
    val haptic = LocalHapticFeedback.current
    val verticalOffset by animateDpAsState(
        targetValue = if (isSelected) (-1).dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = Spring.StiffnessMediumLow),
        label = "instrumentRise"
    )
    val itemScale by animateFloatAsState(
        targetValue = if (isSelected) 1.04f else 1.0f,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = Spring.StiffnessMediumLow),
        label = "instrumentScale"
    )
    val shadowAlpha by animateFloatAsState(
        targetValue = if (isSelected) 0.52f else 0.18f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = Spring.StiffnessMediumLow),
        label = "instrumentShadowAlpha"
    )
    val shadowShift by animateFloatAsState(
        targetValue = if (isSelected) 6.5f else 2.5f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = Spring.StiffnessMediumLow),
        label = "instrumentShadowShift"
    )

    // Pre-computed luminance-aware ink highlight/shade for live dipped nibs & bands
    val inkLight = Color(
        red = (inkColor.red + (1f - inkColor.red) * 0.34f).coerceIn(0f, 1f),
        green = (inkColor.green + (1f - inkColor.green) * 0.34f).coerceIn(0f, 1f),
        blue = (inkColor.blue + (1f - inkColor.blue) * 0.34f).coerceIn(0f, 1f),
        alpha = 1f
    )
    val inkDeep = Color(
        red = (inkColor.red * 0.62f).coerceIn(0f, 1f),
        green = (inkColor.green * 0.62f).coerceIn(0f, 1f),
        blue = (inkColor.blue * 0.62f).coerceIn(0f, 1f),
        alpha = 1f
    )

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .width(42.dp)
            .height(82.dp)
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .testTag(testTag)
            .semantics { contentDescription = tool.displayName },
        contentAlignment = Alignment.BottomCenter
    ) {
        Canvas(
            modifier = Modifier
                .width(38.dp)
                .height(72.dp)
                .offset(y = verticalOffset)
                .graphicsLayer {
                    scaleX = itemScale
                    scaleY = itemScale
                }
        ) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f

            // Multi-layered soft ambient & directional contact shadow cast onto the matte charcoal tray
            drawOval(
                color = Color.Black.copy(alpha = shadowAlpha * 0.35f),
                topLeft = Offset(cx - w * 0.34f + shadowShift * 1.15f, h * 0.16f),
                size = Size(w * 0.70f, h * 0.90f)
            )
            drawOval(
                color = Color.Black.copy(alpha = shadowAlpha * 0.65f),
                topLeft = Offset(cx - w * 0.27f + shadowShift * 0.85f, h * 0.20f),
                size = Size(w * 0.58f, h * 0.84f)
            )
            drawOval(
                color = Color.Black.copy(alpha = shadowAlpha),
                topLeft = Offset(cx - w * 0.21f + shadowShift * 0.45f, h * 0.25f),
                size = Size(w * 0.46f, h * 0.76f)
            )

            when (tool) {
                BrushTool.FOUNTAIN_PEN -> {
                    // Sculpted iridium steel nib with cylindrical specular reflection
                    val nib = Path().apply {
                        moveTo(cx, 1.5f)
                        cubicTo(cx + w * 0.10f, h * 0.13f, cx + w * 0.25f, h * 0.27f, cx + w * 0.22f, h * 0.40f)
                        lineTo(cx + w * 0.14f, h * 0.46f)
                        lineTo(cx - w * 0.14f, h * 0.46f)
                        lineTo(cx - w * 0.22f, h * 0.40f)
                        cubicTo(cx - w * 0.25f, h * 0.27f, cx - w * 0.10f, h * 0.13f, cx, 1.5f)
                        close()
                    }
                    drawPath(
                        nib,
                        Brush.horizontalGradient(
                            0.0f to Color(0xFF9EA2AC),
                            0.28f to Color(0xFFE7E9F0),
                            0.46f to Color(0xFFFFFFFF),
                            0.72f to Color(0xFFB8BCC6),
                            1.0f to Color(0xFF727680)
                        )
                    )
                    // Subtle engraved shoulder lines on nib wings
                    drawLine(Color(0x5542454E), Offset(cx - w * 0.14f, h * 0.34f), Offset(cx - w * 0.06f, h * 0.20f), strokeWidth = 1f)
                    drawLine(Color(0x5542454E), Offset(cx + w * 0.14f, h * 0.34f), Offset(cx + w * 0.06f, h * 0.20f), strokeWidth = 1f)
                    // Real-time dipped wet ink glistening at the very tip of the nib
                    val inkTip = Path().apply {
                        moveTo(cx, 1.5f)
                        cubicTo(cx + w * 0.06f, h * 0.08f, cx + w * 0.10f, h * 0.14f, cx + w * 0.09f, h * 0.17f)
                        lineTo(cx - w * 0.09f, h * 0.17f)
                        cubicTo(cx - w * 0.10f, h * 0.14f, cx - w * 0.06f, h * 0.08f, cx, 1.5f)
                        close()
                    }
                    drawPath(
                        inkTip,
                        Brush.verticalGradient(
                            0.0f to inkLight,
                            0.45f to inkColor,
                            1.0f to inkDeep
                        )
                    )
                    // Ink slit & breather hole
                    drawLine(Color(0xFF1A1B1F), Offset(cx, 3f), Offset(cx, h * 0.26f), strokeWidth = 1.3f)
                    drawCircle(inkDeep, radius = 2.5f, center = Offset(cx, h * 0.27f))
                    drawCircle(Color(0xFF1A1B1F), radius = 1.7f, center = Offset(cx, h * 0.27f))
                    // Brushed metallic double-bevel collar ring
                    drawRect(
                        Brush.horizontalGradient(
                            0.0f to Color(0xFF7A7E88),
                            0.32f to Color(0xFFF4F6FA),
                            0.65f to Color(0xFFAEB2BC),
                            1.0f to Color(0xFF5A5D66)
                        ),
                        Offset(cx - w * 0.24f, h * 0.445f),
                        Size(w * 0.48f, 5.5f)
                    )
                    drawLine(Color(0x66000000), Offset(cx - w * 0.24f, h * 0.445f + 5.5f), Offset(cx + w * 0.24f, h * 0.445f + 5.5f), strokeWidth = 1f)
                    // Cylindrical satin-lacquer barrel
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF26272D),
                            0.26f to Color(0xFF565964),
                            0.42f to Color(0xFF6A6D7A),
                            0.74f to Color(0xFF2F3138),
                            1.0f to Color(0xFF17181C)
                        ),
                        topLeft = Offset(cx - w * 0.26f, h * 0.50f),
                        size = Size(w * 0.52f, h * 0.64f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    // Curved cylindrical live ink-color band with metallic trim hairlines
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.0f to inkDeep,
                            0.34f to inkLight,
                            0.68f to inkColor,
                            1.0f to inkDeep
                        ),
                        topLeft = Offset(cx - w * 0.26f, h * 0.60f),
                        size = Size(w * 0.52f, 7f)
                    )
                    drawLine(Color(0x88E5E7EE), Offset(cx - w * 0.26f, h * 0.60f), Offset(cx + w * 0.26f, h * 0.60f), strokeWidth = 1f)
                    drawLine(Color(0x88E5E7EE), Offset(cx - w * 0.26f, h * 0.60f + 7f), Offset(cx + w * 0.26f, h * 0.60f + 7f), strokeWidth = 1f)
                }

                BrushTool.PENCIL -> {
                    // Turned warm cedar wood cone with cylindrical light falloff
                    val wood = Path().apply {
                        moveTo(cx, 3.5f)
                        lineTo(cx + w * 0.23f, h * 0.37f)
                        lineTo(cx - w * 0.23f, h * 0.37f)
                        close()
                    }
                    drawPath(
                        wood,
                        Brush.horizontalGradient(
                            0.0f to Color(0xFFC59B6D),
                            0.32f to Color(0xFFF7E5CE),
                            0.68f to Color(0xFFDAB488),
                            1.0f to Color(0xFFA77D52)
                        )
                    )
                    // Sharp live-colored graphite lead tip with specular micro-glint
                    val lead = Path().apply {
                        moveTo(cx, 3.5f)
                        lineTo(cx + w * 0.088f, h * 0.165f)
                        lineTo(cx - w * 0.088f, h * 0.165f)
                        close()
                    }
                    drawPath(
                        lead,
                        Brush.horizontalGradient(
                            0.0f to inkDeep,
                            0.36f to inkLight,
                            0.72f to inkColor,
                            1.0f to inkDeep
                        )
                    )
                    drawLine(
                        Color.White.copy(alpha = 0.45f),
                        Offset(cx - w * 0.018f, 6.5f),
                        Offset(cx - w * 0.042f, h * 0.145f),
                        strokeWidth = 1.1f,
                        cap = StrokeCap.Round
                    )
                    // 3-facet hexagonal lacquered barrel with scalloped wood junction & crisp facet ridges
                    val bodyTop = h * 0.36f
                    drawRect(Color(0xFF7D7872), Offset(cx - w * 0.23f, bodyTop), Size(w * 0.15f, h * 0.74f))
                    drawRect(Color(0xFFA29C94), Offset(cx - w * 0.08f, bodyTop - 1.5f), Size(w * 0.16f, h * 0.755f))
                    drawRect(Color(0xFF595550), Offset(cx + w * 0.08f, bodyTop), Size(w * 0.15f, h * 0.74f))
                    // Subtle vertical specular bevel highlights between hexagonal facets
                    drawLine(Color(0x55FFFFFF), Offset(cx - w * 0.08f, bodyTop), Offset(cx - w * 0.08f, h * 1.05f), strokeWidth = 1f)
                    drawLine(Color(0x38000000), Offset(cx + w * 0.08f, bodyTop), Offset(cx + w * 0.08f, h * 1.05f), strokeWidth = 1f)
                    // Cylindrical live ink band + gold foil stamp line
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.0f to inkDeep,
                            0.36f to inkLight,
                            0.72f to inkColor,
                            1.0f to inkDeep
                        ),
                        topLeft = Offset(cx - w * 0.23f, h * 0.70f),
                        size = Size(w * 0.46f, 6.5f)
                    )
                    drawLine(Color(0x99E5C98B), Offset(cx - w * 0.23f, h * 0.70f), Offset(cx + w * 0.23f, h * 0.70f), strokeWidth = 1f)
                }

                BrushTool.MARKER -> {
                    // Architectural 35° angled chisel felt nib saturated with live inkColor
                    val nib = Path().apply {
                        moveTo(cx - w * 0.17f, 12f)
                        lineTo(cx + w * 0.17f, 3.5f)
                        lineTo(cx + w * 0.18f, h * 0.26f)
                        lineTo(cx - w * 0.18f, h * 0.26f)
                        close()
                    }
                    drawPath(
                        nib,
                        Brush.horizontalGradient(
                            0.0f to inkDeep,
                            0.34f to inkLight,
                            0.70f to inkColor,
                            1.0f to inkDeep
                        )
                    )
                    // Crisp top bevel edge highlight along chisel slope
                    drawLine(inkLight.copy(alpha = 0.85f), Offset(cx - w * 0.16f, 12f), Offset(cx + w * 0.16f, 4f), strokeWidth = 1.6f)
                    drawLine(Color.Black.copy(alpha = 0.22f), Offset(cx - w * 0.17f, 13.5f), Offset(cx + w * 0.17f, 5.5f), strokeWidth = 1.2f)
                    // Stepped satin collar
                    val collar = Path().apply {
                        moveTo(cx - w * 0.20f, h * 0.26f)
                        lineTo(cx + w * 0.20f, h * 0.26f)
                        lineTo(cx + w * 0.29f, h * 0.40f)
                        lineTo(cx - w * 0.29f, h * 0.40f)
                        close()
                    }
                    drawPath(
                        collar,
                        Brush.horizontalGradient(
                            0.0f to Color(0xFFB5B2AC),
                            0.34f to Color(0xFFF6F5F1),
                            0.70f to Color(0xFFD6D3CC),
                            1.0f to Color(0xFF98958F)
                        )
                    )
                    drawLine(Color(0x40000000), Offset(cx - w * 0.29f, h * 0.40f), Offset(cx + w * 0.29f, h * 0.40f), strokeWidth = 1.2f)
                    // Cylindrical glossy warm-white studio marker barrel
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFFC8C5BE),
                            0.28f to Color(0xFFFFFFFF),
                            0.55f to Color(0xFFF0EDE7),
                            0.82f to Color(0xFFD2CFC8),
                            1.0f to Color(0xFFB0ADA6)
                        ),
                        topLeft = Offset(cx - w * 0.30f, h * 0.40f),
                        size = Size(w * 0.60f, h * 0.72f),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                    // Cylindrical live ink wrap band with glossy highlight
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.0f to inkDeep,
                            0.30f to inkLight,
                            0.65f to inkColor,
                            1.0f to inkDeep
                        ),
                        topLeft = Offset(cx - w * 0.30f, h * 0.51f),
                        size = Size(w * 0.60f, 11f)
                    )
                    drawLine(Color(0x55FFFFFF), Offset(cx - w * 0.14f, h * 0.43f), Offset(cx - w * 0.14f, h * 1.02f), strokeWidth = 1.6f)
                }

                BrushTool.WATERCOLOR -> {
                    // Sculpted kolinsky sable teardrop tuft richly dipped in live inkColor
                    val bristle = Path().apply {
                        moveTo(cx, 1f)
                        cubicTo(cx + w * 0.27f, h * 0.15f, cx + w * 0.24f, h * 0.33f, cx + w * 0.18f, h * 0.41f)
                        lineTo(cx - w * 0.18f, h * 0.41f)
                        cubicTo(cx - w * 0.24f, h * 0.33f, cx - w * 0.27f, h * 0.15f, cx, 1f)
                        close()
                    }
                    drawPath(
                        bristle,
                        Brush.verticalGradient(
                            0.0f to inkLight,
                            0.36f to inkColor,
                            0.74f to inkDeep,
                            1.0f to Color(0xFF3A2C23)
                        )
                    )
                    // Wet glistening specular highlight & delicate bristle strands
                    drawLine(
                        Color.White.copy(alpha = 0.46f),
                        Offset(cx - w * 0.055f, h * 0.09f),
                        Offset(cx - w * 0.095f, h * 0.27f),
                        strokeWidth = 2.0f,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        Color.Black.copy(alpha = 0.22f),
                        Offset(cx + w * 0.05f, h * 0.16f),
                        Offset(cx + w * 0.08f, h * 0.36f),
                        strokeWidth = 1.1f,
                        cap = StrokeCap.Round
                    )
                    // Brushed silver ferrule with embossed double crimp grooves
                    drawRect(
                        Brush.horizontalGradient(
                            0.0f to Color(0xFF8C8983),
                            0.30f to Color(0xFFFAF9F6),
                            0.62f to Color(0xFFC2BFB9),
                            1.0f to Color(0xFF6B6862)
                        ),
                        Offset(cx - w * 0.20f, h * 0.40f),
                        Size(w * 0.40f, h * 0.19f)
                    )
                    drawLine(Color(0x55000000), Offset(cx - w * 0.20f, h * 0.46f), Offset(cx + w * 0.20f, h * 0.46f), strokeWidth = 1.2f)
                    drawLine(Color(0x55000000), Offset(cx - w * 0.20f, h * 0.53f), Offset(cx + w * 0.20f, h * 0.53f), strokeWidth = 1.2f)
                    // Lacquered walnut handle with cylindrical highlight & ink accent ring
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF423127),
                            0.30f to Color(0xFF896854),
                            0.64f to Color(0xFF5C4436),
                            1.0f to Color(0xFF2D211A)
                        ),
                        topLeft = Offset(cx - w * 0.22f, h * 0.59f),
                        size = Size(w * 0.44f, h * 0.53f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    drawRect(inkColor.copy(alpha = 0.92f), Offset(cx - w * 0.22f, h * 0.67f), Size(w * 0.44f, 4.5f))
                }

                BrushTool.FILL -> {
                    // Plush paint-soaked roller cylinder dipped in live inkColor with curved top-to-bottom shading
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            0.0f to inkLight,
                            0.38f to inkColor,
                            0.85f to inkDeep,
                            1.0f to inkDeep
                        ),
                        topLeft = Offset(cx - w * 0.29f, 7f),
                        size = Size(w * 0.58f, h * 0.26f),
                        cornerRadius = CornerRadius(8f, 8f)
                    )
                    // Wet glossy specular sheen across roller nap
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.26f),
                        topLeft = Offset(cx - w * 0.23f, 10.5f),
                        size = Size(w * 0.46f, 4f),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                    // Metallic axle neck & bracket collar
                    drawRect(
                        Brush.horizontalGradient(listOf(Color(0xFF7D7A74), Color(0xFFECEAE4), Color(0xFF66635E))),
                        Offset(cx - w * 0.085f, h * 0.33f),
                        Size(w * 0.17f, h * 0.14f)
                    )
                    drawRect(
                        Brush.horizontalGradient(listOf(Color(0xFF8E909A), Color(0xFFE7E9F0), Color(0xFF656872))),
                        Offset(cx - w * 0.24f, h * 0.45f),
                        Size(w * 0.48f, 4f)
                    )
                    // Ergonomic matte dark-graphite contoured handle
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF33333A),
                            0.32f to Color(0xFF676773),
                            0.72f to Color(0xFF3A3A42),
                            1.0f to Color(0xFF222227)
                        ),
                        topLeft = Offset(cx - w * 0.24f, h * 0.49f),
                        size = Size(w * 0.48f, h * 0.63f),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                }

                BrushTool.CUT_LASSO -> {
                    // 1:1 Iconic Crisp Pure-White Double-Loop Paper Artist Scissors with metallic blade bevels
                    val leftBlade = Path().apply {
                        moveTo(cx - w * 0.20f, 4.5f)
                        lineTo(cx - w * 0.04f, 8.5f)
                        lineTo(cx + w * 0.13f, h * 0.64f)
                        lineTo(cx + w * 0.01f, h * 0.64f)
                        close()
                    }
                    val rightBlade = Path().apply {
                        moveTo(cx + w * 0.20f, 4.5f)
                        lineTo(cx + w * 0.04f, 8.5f)
                        lineTo(cx - w * 0.13f, h * 0.64f)
                        lineTo(cx - w * 0.01f, h * 0.64f)
                        close()
                    }
                    drawPath(leftBlade, Brush.linearGradient(listOf(Color(0xFFFDFDFF), Color(0xFFC4C7D2))))
                    drawPath(rightBlade, Brush.linearGradient(listOf(Color.White, Color(0xFFD5D7E0))))
                    // Metallic pivot screw with bright specular center
                    drawCircle(Color(0xFF6B6F7B), radius = 3.8f, center = Offset(cx, h * 0.42f))
                    drawCircle(Color(0xFFE9EBF2), radius = 1.9f, center = Offset(cx - 0.6f, h * 0.42f - 0.6f))
                    // Subtle inner shadow behind loops for crisp 3D lift
                    drawOval(
                        color = Color.Black.copy(alpha = 0.28f),
                        topLeft = Offset(cx - w * 0.41f, h * 0.64f),
                        size = Size(w * 0.40f, h * 0.34f),
                        style = Stroke(width = 5.5f)
                    )
                    drawOval(
                        color = Color.Black.copy(alpha = 0.28f),
                        topLeft = Offset(cx + w * 0.03f, h * 0.64f),
                        size = Size(w * 0.40f, h * 0.34f),
                        style = Stroke(width = 5.5f)
                    )
                    // Bright crisp pure-white double finger loops standing out cleanly on dark charcoal!
                    drawOval(
                        color = Color.White,
                        topLeft = Offset(cx - w * 0.42f, h * 0.62f),
                        size = Size(w * 0.40f, h * 0.34f),
                        style = Stroke(width = 5.5f)
                    )
                    drawOval(
                        color = Color.White,
                        topLeft = Offset(cx + w * 0.02f, h * 0.62f),
                        size = Size(w * 0.40f, h * 0.34f),
                        style = Stroke(width = 5.5f)
                    )
                }

                BrushTool.SMUDGE -> {
                    // Tightly rolled parchment paper blending stump (tortillon)
                    val stump = Path().apply {
                        moveTo(cx, 4.5f)
                        lineTo(cx + w * 0.23f, h * 0.48f)
                        lineTo(cx + w * 0.23f, h * 1.1f)
                        lineTo(cx - w * 0.23f, h * 1.1f)
                        lineTo(cx - w * 0.23f, h * 0.48f)
                        close()
                    }
                    drawPath(
                        stump,
                        Brush.horizontalGradient(
                            0.0f to Color(0xFFCEC7BA),
                            0.34f to Color(0xFFFAF6EE),
                            0.68f to Color(0xFFE3DDD1),
                            1.0f to Color(0xFFB7AFA0)
                        )
                    )
                    // Softly pigment-smudged tip tinted subtly by current inkColor
                    val tip = Path().apply {
                        moveTo(cx, 4.5f)
                        lineTo(cx + w * 0.10f, h * 0.22f)
                        lineTo(cx - w * 0.10f, h * 0.22f)
                        close()
                    }
                    drawPath(
                        tip,
                        Brush.verticalGradient(
                            0.0f to inkColor.copy(alpha = 0.58f),
                            0.65f to Color(0x554A443E),
                            1.0f to Color.Transparent
                        )
                    )
                    // Spiral rolled-paper wrap seams
                    drawLine(Color(0xFFACA394), Offset(cx - w * 0.21f, h * 0.54f), Offset(cx + w * 0.21f, h * 0.62f), strokeWidth = 1.4f)
                    drawLine(Color(0x55FFFFFF), Offset(cx - w * 0.21f, h * 0.56f), Offset(cx + w * 0.21f, h * 0.64f), strokeWidth = 0.9f)
                    drawLine(Color(0xFFACA394), Offset(cx - w * 0.21f, h * 0.72f), Offset(cx + w * 0.21f, h * 0.80f), strokeWidth = 1.4f)
                    drawLine(Color(0x55FFFFFF), Offset(cx - w * 0.21f, h * 0.74f), Offset(cx + w * 0.21f, h * 0.82f), strokeWidth = 0.9f)
                }

                BrushTool.ERASER -> {
                    // Iconic beveled art-gum eraser block with crisp top cut-plane highlight
                    val rubber = Path().apply {
                        moveTo(cx - w * 0.26f, 13f)
                        lineTo(cx + w * 0.26f, 5.5f)
                        lineTo(cx + w * 0.26f, h * 0.45f)
                        lineTo(cx - w * 0.26f, h * 0.45f)
                        close()
                    }
                    drawPath(
                        rubber,
                        Brush.horizontalGradient(
                            0.0f to inkColor.copy(alpha = 0.86f),
                            0.36f to Color(0xFFFAE5E0),
                            0.70f to inkColor,
                            1.0f to inkDeep.copy(alpha = 0.92f)
                        )
                    )
                    // Crisp beveled edge catch-light along angled eraser top
                    drawLine(Color(0xAAFFFFFF), Offset(cx - w * 0.25f, 13f), Offset(cx + w * 0.25f, 5.8f), strokeWidth = 1.5f)
                    // Brushed aluminum ferrule strip separating rubber & sleeve
                    drawRect(
                        Brush.horizontalGradient(listOf(Color(0xFF8B8E98), Color(0xFFECEEF4), Color(0xFF686B74))),
                        Offset(cx - w * 0.285f, h * 0.415f),
                        Size(w * 0.57f, 4.5f)
                    )
                    // Matte dark-graphite ribbed sleeve
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF34343B),
                            0.32f to Color(0xFF62626E),
                            0.72f to Color(0xFF383840),
                            1.0f to Color(0xFF232329)
                        ),
                        topLeft = Offset(cx - w * 0.29f, h * 0.46f),
                        size = Size(w * 0.58f, h * 0.66f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    drawLine(Color(0x45FFFFFF), Offset(cx - w * 0.20f, h * 0.57f), Offset(cx + w * 0.20f, h * 0.57f), strokeWidth = 1.5f)
                    drawLine(Color(0x28FFFFFF), Offset(cx - w * 0.20f, h * 0.65f), Offset(cx + w * 0.20f, h * 0.65f), strokeWidth = 1.2f)
                }

                BrushTool.ROLLER -> {
                    // Iconic textured pattern roller drum dipped in live inkColor with embossed pattern & side endcaps
                    val drumLeft = cx - w * 0.34f
                    val drumTop = 6f
                    val drumW = w * 0.68f
                    val drumH = h * 0.25f
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            0.0f to inkLight,
                            0.36f to inkColor,
                            0.82f to inkDeep,
                            1.0f to inkDeep
                        ),
                        topLeft = Offset(drumLeft, drumTop),
                        size = Size(drumW, drumH),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                    // Embossed diagonal pattern ribs on roller cylinder surface
                    for (idx in 0..4) {
                        val sx = drumLeft + drumW * (0.14f + idx * 0.17f)
                        drawLine(
                            color = Color.White.copy(alpha = 0.36f),
                            start = Offset(sx, drumTop + 2.5f),
                            end = Offset(sx - 4.5f, drumTop + drumH - 2.5f),
                            strokeWidth = 1.6f,
                            cap = StrokeCap.Round
                        )
                    }
                    // Metallic drum endcaps & glossy top highlight
                    drawRoundRect(
                        color = Color(0xFF9EA2AC),
                        topLeft = Offset(drumLeft - 1.5f, drumTop + 2f),
                        size = Size(3.5f, drumH - 4f),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                    drawRoundRect(
                        color = Color(0xFF70747E),
                        topLeft = Offset(drumLeft + drumW - 2f, drumTop + 2f),
                        size = Size(3.5f, drumH - 4f),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.24f),
                        topLeft = Offset(drumLeft + 4f, drumTop + 2.5f),
                        size = Size(drumW - 8f, 3.2f),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                    // Bent brushed-steel wire yoke frame connecting roller to collar
                    val yoke = Path().apply {
                        moveTo(drumLeft + drumW - 1f, drumTop + drumH * 0.5f)
                        lineTo(drumLeft + drumW + 3f, drumTop + drumH * 0.5f)
                        lineTo(drumLeft + drumW + 3f, h * 0.37f)
                        lineTo(cx, h * 0.39f)
                        lineTo(cx, h * 0.47f)
                    }
                    drawPath(
                        path = yoke,
                        color = Color(0xFFD2D5DE),
                        style = Stroke(width = 2.6f, cap = StrokeCap.Round)
                    )
                    // Brushed aluminum collar ring
                    drawRect(
                        Brush.horizontalGradient(listOf(Color(0xFF7F838D), Color(0xFFF0F2F7), Color(0xFF636770))),
                        Offset(cx - w * 0.22f, h * 0.46f),
                        Size(w * 0.44f, 5f)
                    )
                    // Matte charcoal ergonomic roller handle with live ink band
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF2B2C33),
                            0.32f to Color(0xFF5D5F6B),
                            0.72f to Color(0xFF34363E),
                            1.0f to Color(0xFF1C1D22)
                        ),
                        topLeft = Offset(cx - w * 0.24f, h * 0.51f),
                        size = Size(w * 0.48f, h * 0.60f),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.0f to inkDeep,
                            0.35f to inkLight,
                            0.70f to inkColor,
                            1.0f to inkDeep
                        ),
                        topLeft = Offset(cx - w * 0.24f, h * 0.62f),
                        size = Size(w * 0.48f, 6.5f)
                    )
                }

                BrushTool.SPOTLIGHT -> {
                    // Luminous studio spotlight lens dome with warm golden glow
                    val glowColor = Color(0xFFFFE58F)
                    val lensCore = Color(0xFFFFFBE6)
                    val goldRim = Color(0xFFD9A94E)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.0f to glowColor.copy(alpha = 0.52f),
                            0.65f to glowColor.copy(alpha = 0.16f),
                            1.0f to Color.Transparent,
                            center = Offset(cx, h * 0.16f),
                            radius = w * 0.40f
                        ),
                        radius = w * 0.40f,
                        center = Offset(cx, h * 0.16f)
                    )
                    val lensDome = Path().apply {
                        moveTo(cx - w * 0.22f, h * 0.27f)
                        cubicTo(cx - w * 0.22f, h * 0.05f, cx + w * 0.22f, h * 0.05f, cx + w * 0.22f, h * 0.27f)
                        close()
                    }
                    drawPath(
                        lensDome,
                        Brush.verticalGradient(
                            0.0f to lensCore,
                            0.55f to Color(0xFFFFE28A),
                            1.0f to Color(0xFFE0B24F)
                        )
                    )
                    // Specular glass highlight arc on dome
                    drawLine(
                        Color.White.copy(alpha = 0.85f),
                        Offset(cx - w * 0.10f, h * 0.11f),
                        Offset(cx - w * 0.14f, h * 0.22f),
                        strokeWidth = 2.0f,
                        cap = StrokeCap.Round
                    )
                    // Precision anodized gold & titanium bezel collar
                    drawRect(
                        Brush.horizontalGradient(
                            0.0f to Color(0xFF916E2E),
                            0.30f to Color(0xFFF6DC96),
                            0.65f to goldRim,
                            1.0f to Color(0xFF6E511E)
                        ),
                        Offset(cx - w * 0.26f, h * 0.265f),
                        Size(w * 0.52f, h * 0.11f)
                    )
                    // Tapered brushed titanium housing shoulder
                    val shoulder = Path().apply {
                        moveTo(cx - w * 0.26f, h * 0.375f)
                        lineTo(cx + w * 0.26f, h * 0.375f)
                        lineTo(cx + w * 0.29f, h * 0.49f)
                        lineTo(cx - w * 0.29f, h * 0.49f)
                        close()
                    }
                    drawPath(
                        shoulder,
                        Brush.horizontalGradient(
                            0.0f to Color(0xFF454852),
                            0.32f to Color(0xFF9EA3B0),
                            0.68f to Color(0xFF5D616D),
                            1.0f to Color(0xFF2B2D34)
                        )
                    )
                    // Sleek matte graphite-black cylindrical torch barrel with warm amber indicator ring
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF212228),
                            0.30f to Color(0xFF525560),
                            0.68f to Color(0xFF2C2E36),
                            1.0f to Color(0xFF15161B)
                        ),
                        topLeft = Offset(cx - w * 0.29f, h * 0.49f),
                        size = Size(w * 0.58f, h * 0.62f),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFFB38632),
                            0.35f to Color(0xFFFFE58F),
                            0.70f to Color(0xFFE5B84B),
                            1.0f to Color(0xFF8C6622)
                        ),
                        topLeft = Offset(cx - w * 0.29f, h * 0.60f),
                        size = Size(w * 0.58f, 6f)
                    )
                }
            }
        }
    }
}

@Composable
private fun RollerPatternQuickBar(
    activePattern: RollerPattern,
    activeColor: Color,
    onSelectPattern: (RollerPattern) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = DrawerDarkSurface,
        modifier = Modifier
            .padding(bottom = 8.dp, start = 12.dp, end = 12.dp)
            .shadow(8.dp, RoundedCornerShape(18.dp), ambientColor = Color(0x55000000))
            .border(0.7.dp, DrawerHairline, RoundedCornerShape(18.dp))
            .testTag("roller_pattern_bar")
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RollerPattern.entries.forEach { pattern ->
                val isSelected = pattern == activePattern
                val patternDesc = stringResource(R.string.cd_tray_roller_pattern, pattern.displayName)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (isSelected) Color(0xFF3E3E46) else Color(0xFF2A2A30))
                        .border(
                            width = if (isSelected) 1.4.dp else 0.7.dp,
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(13.dp)
                        )
                        .clickable { onSelectPattern(pattern) }
                        .semantics { contentDescription = patternDesc }
                        .testTag("roller_pattern_${pattern.id}")
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Canvas(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFAF6EE))
                            .border(0.6.dp, Color.Black.copy(alpha = 0.18f), CircleShape)
                    ) {
                        val s = size.width
                        when (pattern) {
                            RollerPattern.DIAGONAL_STRIPE -> {
                                for (i in -1..3) {
                                    val x = i * (s * 0.34f)
                                    drawLine(
                                        color = activeColor,
                                        start = Offset(x, s),
                                        end = Offset(x + s, 0f),
                                        strokeWidth = 2.2f
                                    )
                                }
                            }
                            RollerPattern.POLKA_DOTS -> {
                                val r = s * 0.13f
                                drawCircle(activeColor, r, Offset(s * 0.28f, s * 0.28f))
                                drawCircle(activeColor, r, Offset(s * 0.72f, s * 0.28f))
                                drawCircle(activeColor, r, Offset(s * 0.50f, s * 0.55f))
                                drawCircle(activeColor, r, Offset(s * 0.28f, s * 0.78f))
                                drawCircle(activeColor, r, Offset(s * 0.72f, s * 0.78f))
                            }
                            RollerPattern.HALFTONE_GRID -> {
                                val step = s * 0.28f
                                for (row in 0..2) {
                                    for (col in 0..2) {
                                        val cx = s * 0.22f + col * step
                                        val cy = s * 0.22f + row * step
                                        val r = if ((row + col) % 2 == 0) s * 0.10f else s * 0.06f
                                        drawCircle(activeColor.copy(alpha = 0.88f), r, Offset(cx, cy))
                                    }
                                }
                            }
                            RollerPattern.PAPER_GRAIN -> {
                                val pts = arrayOf(
                                    0.22f to 0.26f, 0.52f to 0.20f, 0.78f to 0.32f,
                                    0.34f to 0.50f, 0.64f to 0.48f, 0.24f to 0.72f,
                                    0.50f to 0.76f, 0.76f to 0.68f, 0.44f to 0.34f
                                )
                                for ((px, py) in pts) {
                                    drawCircle(activeColor.copy(alpha = 0.72f), s * 0.065f, Offset(s * px, s * py))
                                }
                            }
                        }
                    }
                    Text(
                        text = pattern.displayName,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.82f)
                    )
                }
            }
        }
    }
}

@Composable
private fun SpotlightModeQuickBar(
    activeMode: SpotlightMode,
    onSelectMode: (SpotlightMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = DrawerDarkSurface,
        modifier = Modifier
            .padding(bottom = 8.dp, start = 12.dp, end = 12.dp)
            .shadow(8.dp, RoundedCornerShape(22.dp), ambientColor = Color(0x55000000))
            .border(0.7.dp, DrawerHairline, RoundedCornerShape(22.dp))
            .testTag("spotlight_mode_bar")
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SpotlightMode.entries.forEach { mode ->
                val isSelected = mode == activeMode
                val label = when (mode) {
                    SpotlightMode.HIGHLIGHT -> stringResource(R.string.spotlight_mode_highlight)
                    SpotlightMode.RESTORE_DIM -> stringResource(R.string.spotlight_mode_restore_dim)
                }
                val modeDesc = when (mode) {
                    SpotlightMode.HIGHLIGHT -> stringResource(R.string.cd_spotlight_mode_highlight)
                    SpotlightMode.RESTORE_DIM -> stringResource(R.string.cd_spotlight_mode_restore_dim)
                }
                Row(
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isSelected) Color(0xFF3E3E46) else Color(0xFF2A2A30))
                        .border(
                            width = if (isSelected) 1.4.dp else 0.7.dp,
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(16.dp)
                        )
                        .clickable { onSelectMode(mode) }
                        .semantics {
                            contentDescription = modeDesc
                            selected = isSelected
                            role = Role.Tab
                        }
                        .testTag("spotlight_mode_${mode.id}")
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Canvas(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                    ) {
                        val r = size.minDimension * 0.5f
                        val c = Offset(size.width * 0.5f, size.height * 0.5f)
                        when (mode) {
                            SpotlightMode.HIGHLIGHT -> {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(Color(0xFFFFF5CC), Color(0xFFFFD166), Color(0xFF3C3C42)),
                                        center = c,
                                        radius = r
                                    ),
                                    radius = r,
                                    center = c
                                )
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.85f),
                                    radius = r * 0.42f,
                                    center = c
                                )
                            }
                            SpotlightMode.RESTORE_DIM -> {
                                drawCircle(
                                    color = Color(0xFF1A1A1F),
                                    radius = r,
                                    center = c
                                )
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.72f),
                                    radius = r * 0.72f,
                                    center = c,
                                    style = Stroke(width = 1.6f)
                                )
                                drawLine(
                                    color = Color.White.copy(alpha = 0.78f),
                                    start = Offset(c.x - r * 0.45f, c.y + r * 0.45f),
                                    end = Offset(c.x + r * 0.45f, c.y - r * 0.45f),
                                    strokeWidth = 1.8f,
                                    cap = StrokeCap.Round
                                )
                            }
                        }
                    }
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.82f)
                    )
                }
            }
        }
    }
}

internal fun formatPaletteSwatchContentDescription(
    groupTitle: String,
    slotIndex: Int,
    argb: Long,
    isCustom: Boolean
): String {
    val context = InkPaperApplication.requireAppContext()
    val hex = String.format("#%06X", (argb and 0xFFFFFFL).toInt())
    val base = context.getString(R.string.cd_tray_palette_swatch, groupTitle, slotIndex + 1, hex)
    return if (isCustom) context.getString(R.string.cd_tray_palette_swatch_custom, base) else base
}
