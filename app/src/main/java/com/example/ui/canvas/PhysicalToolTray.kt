package com.example.ui.canvas

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.example.data.local.CUSTOM_PALETTE_SLOTS_PER_PAGE
import com.example.data.model.BrushTool
import com.example.data.model.EraserSoftness
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperTemplate
import com.example.engine.PaperRenderer
import com.example.ui.CanvasToolState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private enum class TrayDrawer {
    NONE, COLOR, PHOTO, TEMPLATE
}

internal data class PaletteDrawerPage(
    val id: String,
    val title: String,
    val colors: List<Long>,
    val isCustom: Boolean,
    val customPageIndex: Int = -1
)

private data class EditingCustomSwatch(
    val customPageIndex: Int,
    val slotIndex: Int,
    val existingArgb: Long,
    val pageTitle: String
)

internal fun buildPaletteDrawerPages(
    favoriteColors: List<Long>,
    customPalettePages: List<List<Long>>?
): List<PaletteDrawerPage> {
    val curated = PaletteCatalog.curatedGroups.map { group ->
        PaletteDrawerPage(
            id = "curated_${group.id}",
            title = group.name,
            colors = group.colors,
            isCustom = false
        )
    }
    val resolvedCustomPages = when {
        customPalettePages != null -> customPalettePages.ifEmpty { listOf(emptyList()) }
        favoriteColors.isEmpty() -> listOf(emptyList())
        else -> favoriteColors.chunked(CUSTOM_PALETTE_SLOTS_PER_PAGE)
    }
    val custom = resolvedCustomPages.mapIndexed { idx, colors ->
        val title = if (resolvedCustomPages.size == 1) "自定义色卡" else "自定义色卡 ${idx + 1}"
        PaletteDrawerPage(
            id = "custom_$idx",
            title = title,
            colors = colors,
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
    onSetTrayExpanded: (Boolean) -> Unit,
    onPickPhoto: () -> Unit,
    hasPhotos: Boolean = false,
    isPhotoEditMode: Boolean = false,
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
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val activeColor = Color(toolState.activeColorArgb)
    var openDrawer by remember { mutableStateOf(TrayDrawer.NONE) }
    var showPaletteGroups by remember { mutableStateOf(false) }
    var showTintSubRow by remember { mutableStateOf(false) }
    var showClearCanvasConfirmDialog by remember { mutableStateOf(false) }
    var editingCustomSwatch by remember { mutableStateOf<EditingCustomSwatch?>(null) }
    var whisperLabel by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val animatedDragOffsetY by animateFloatAsState(
        targetValue = dragOffsetY,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        label = "trayDragOffset"
    )

    LaunchedEffect(toolState.trayExpanded) {
        if (!toolState.trayExpanded) {
            dragOffsetY = 0f
        }
    }

    LaunchedEffect(toolState.activeTool, toolState.eraserSoftness) {
        whisperLabel = if (toolState.activeTool == BrushTool.ERASER) {
            "${toolState.eraserSoftness.label} · 再次点击切换软硬"
        } else {
            "${toolState.activeTool.displayName} · ${toolState.activeTool.shortHint}"
        }
        delay(1200)
        whisperLabel = null
    }

    // Keep color drawer open when inline color mixer is toggled on
    LaunchedEffect(toolState.showColorMixer) {
        if (toolState.showColorMixer) {
            openDrawer = TrayDrawer.COLOR
        }
    }

    // Auto-close drawers when user starts drawing on canvas (keep inline color mixer open for live swatch testing)
    LaunchedEffect(toolState.isDrawingActive) {
        if (toolState.isDrawingActive && openDrawer != TrayDrawer.NONE && !toolState.showColorMixer) {
            openDrawer = TrayDrawer.NONE
        }
    }

    val palettePages = remember(favoriteColors, customPalettePages) {
        buildPaletteDrawerPages(favoriteColors, customPalettePages)
    }
    val safePaletteIndex = toolState.activePaletteIndex.coerceIn(0, palettePages.lastIndex)
    val pagerCoroutineScope = rememberCoroutineScope()
    val palettePagerState = rememberPagerState(
        initialPage = safePaletteIndex,
        pageCount = { palettePages.size }
    )
    val isColorDrawerActive = openDrawer == TrayDrawer.COLOR || toolState.showColorMixer

    // Bidirectional sync: ViewModel/state activePaletteIndex -> HorizontalPager (with bounds safety)
    LaunchedEffect(palettePages.size, toolState.activePaletteIndex, isColorDrawerActive, toolState.showColorMixer) {
        val clamped = toolState.activePaletteIndex.coerceIn(0, palettePages.lastIndex)
        if (clamped != toolState.activePaletteIndex) {
            onSelectPaletteIndex(clamped)
        }
        if (palettePagerState.currentPage != clamped) {
            if (isColorDrawerActive && !toolState.showColorMixer) {
                palettePagerState.animateScrollToPage(clamped)
            } else {
                palettePagerState.scrollToPage(clamped)
            }
        }
    }

    // Bidirectional sync: HorizontalPager user swipe -> activePaletteIndex
    val latestActivePaletteIndex by rememberUpdatedState(toolState.activePaletteIndex)
    val latestOnSelectPaletteIndex by rememberUpdatedState(onSelectPaletteIndex)
    LaunchedEffect(palettePagerState, palettePages.size) {
        snapshotFlow { palettePagerState.settledPage }
            .distinctUntilChanged()
            .collect { settled ->
                val clamped = settled.coerceIn(0, palettePages.lastIndex)
                if (clamped != latestActivePaletteIndex) {
                    latestOnSelectPaletteIndex(clamped)
                }
            }
    }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Collapsed whisper-thin dark pill when tray is tucked away (00:43)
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
            Box(
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xE8242428))
                    .border(0.7.dp, Color(0x40FFFFFF), RoundedCornerShape(20.dp))
                    .clickable { onSetTrayExpanded(true) }
                    .testTag("show_tray_button")
                    .padding(horizontal = 24.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(activeColor)
                            .border(1.dp, Color.White.copy(alpha = 0.8f), CircleShape)
                    )
                    Box(
                        modifier = Modifier
                            .width(34.dp)
                            .height(3.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.45f))
                    )
                }
            }
        }

        // Expanded 1:1 Matte Dark Charcoal Tool Tray + Mutually-Exclusive Slide-Up Drawers
        AnimatedVisibility(
            visible = toolState.trayExpanded,
            enter = fadeIn(tween(160)) + slideInVertically(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
            ) { it },
            exit = fadeOut(tween(140)) + slideOutVertically(
                animationSpec = spring(dampingRatio = 0.92f, stiffness = Spring.StiffnessMedium)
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
                    visible = whisperLabel != null && !toolState.isDrawingActive && openDrawer == TrayDrawer.NONE,
                    enter = fadeIn(),
                    exit = fadeOut()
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
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AnimatedContent(
                            targetState = toolState.showColorMixer,
                            transitionSpec = {
                                (fadeIn(tween(160)) + expandVertically(expandFrom = Alignment.Bottom)) togetherWith
                                    (fadeOut(tween(110)) + shrinkVertically(shrinkTowards = Alignment.Bottom))
                            },
                            label = "colorDrawerInlineMixerTransition"
                        ) { showInlineMixer ->
                            if (showInlineMixer) {
                                InlineColorMixerPanel(
                                    initialColorArgb = toolState.activeColorArgb,
                                    favoriteColors = favoriteColors,
                                    onColorChanged = onSelectColor,
                                    onSaveFavorite = onSaveFavoriteColor,
                                    onClose = { onCloseColorMixer() }
                                )
                            } else {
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
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(if (selected) Color.White else Color(0xFF3A3A40))
                                                        .clickable {
                                                            onSelectPaletteIndex(idx)
                                                            pagerCoroutineScope.launch {
                                                                palettePagerState.animateScrollToPage(idx)
                                                            }
                                                        }
                                                        .testTag("palette_group_pill_$idx")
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
                                            // Create new custom palette page
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(TemplatePlusBlue.copy(alpha = 0.24f))
                                                    .border(0.8.dp, TemplatePlusBlue.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                                    .clickable {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onCreateCustomPalettePage()
                                                    }
                                                    .testTag("palette_add_custom_page_button")
                                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                            ) {
                                                Text(
                                                    text = "+ 新建色卡",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFF9AC5FF)
                                                )
                                            }
                                            // Delete or clear active custom palette page
                                            if (displayedPage.isCustom && (customPagesCount > 1 || displayedPage.colors.isNotEmpty())) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(Color(0x33D9534F))
                                                        .border(0.8.dp, Color(0x99D9534F), RoundedCornerShape(12.dp))
                                                        .clickable {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onDeleteCustomPalettePage(displayedPage.customPageIndex)
                                                        }
                                                        .testTag("palette_delete_custom_page_button")
                                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                                ) {
                                                    Text(
                                                        text = if (customPagesCount > 1) "删除当前页" else "清空当前页",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = Color(0xFFFFA5A2)
                                                    )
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
                                        // Left circular `+` expands Inline Physical Color Mixer Bowl in place
                                        IconButton(
                                            onClick = {
                                                openDrawer = TrayDrawer.COLOR
                                                onOpenColorMixer()
                                            },
                                            modifier = Modifier
                                                .size(36.dp)
                                                .testTag("open_physical_mixer_button")
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF3B3B42))
                                                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Add,
                                                    contentDescription = "打开物理调色碗",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        // Center HorizontalPager: 1:1 snap-to-page palette swiping without inner horizontalScroll conflict
                                        HorizontalPager(
                                            state = palettePagerState,
                                            beyondViewportPageCount = 1,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(42.dp)
                                                .testTag("palette_horizontal_pager")
                                        ) { pageIdx ->
                                            val page = palettePages[pageIdx]
                                            BoxWithConstraints(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(horizontal = 2.dp)
                                                    .testTag("palette_page_$pageIdx"),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                val swatchSize = when {
                                                    maxWidth < 236.dp -> 24.dp
                                                    maxWidth < 276.dp -> 27.dp
                                                    else -> 32.dp
                                                }
                                                if (page.isCustom && page.colors.isEmpty()) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 4.dp)
                                                            .testTag("custom_palette_empty_state"),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = "点击调色或收藏，将专属色彩保存到自定义色卡",
                                                            fontSize = 11.sp,
                                                            color = Color.White.copy(alpha = 0.68f),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Row(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(12.dp))
                                                                .background(Color(0xFF3A3A42))
                                                                .border(0.8.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(12.dp))
                                                                .clickable {
                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                    onAddColorToCustomPalettePage(
                                                                        page.customPageIndex,
                                                                        toolState.activeColorArgb
                                                                    )
                                                                }
                                                                .testTag("custom_palette_add_current_color_button")
                                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(10.dp)
                                                                    .clip(CircleShape)
                                                                    .background(activeColor)
                                                                    .border(0.8.dp, Color.White.copy(alpha = 0.8f), CircleShape)
                                                            )
                                                            Text(
                                                                text = "存入",
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Medium,
                                                                color = Color.White
                                                            )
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
                                                            val lift by animateDpAsState(
                                                                targetValue = if (isSelected) (-2).dp else 0.dp,
                                                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                                                label = "swatchLift"
                                                            )
                                                            val swatchScale by animateFloatAsState(
                                                                targetValue = if (isSelected) 1.10f else 1.0f,
                                                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                                                label = "swatchScale"
                                                            )
                                                            val swatchTag = if (page.isCustom) {
                                                                "custom_palette_swatch_${page.customPageIndex}_$slotIdx"
                                                            } else {
                                                                "palette_swatch_${pageIdx}_$slotIdx"
                                                            }
                                                            Box(
                                                                modifier = Modifier
                                                                    .offset(y = lift)
                                                                    .graphicsLayer {
                                                                        scaleX = swatchScale
                                                                        scaleY = swatchScale
                                                                    }
                                                                    .size(swatchSize)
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
                                                                    .combinedClickable(
                                                                        onClick = {
                                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                            onSelectColor(argb)
                                                                        },
                                                                        onLongClick = if (page.isCustom) {
                                                                            {
                                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                                editingCustomSwatch = EditingCustomSwatch(
                                                                                    customPageIndex = page.customPageIndex,
                                                                                    slotIndex = slotIdx,
                                                                                    existingArgb = argb,
                                                                                    pageTitle = page.title
                                                                                )
                                                                            }
                                                                        } else {
                                                                            null
                                                                        }
                                                                    )
                                                                    .testTag(swatchTag)
                                                                    .semantics {
                                                                        contentDescription = if (page.isCustom) {
                                                                            "选择或长按编辑自定义颜色"
                                                                        } else {
                                                                            "选择颜色"
                                                                        }
                                                                    }
                                                            )
                                                        }

                                                        // Empty quick-add slot on custom palette pages with < 8 colors
                                                        if (page.isCustom && page.colors.size < CUSTOM_PALETTE_SLOTS_PER_PAGE) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(swatchSize)
                                                                    .clip(CircleShape)
                                                                    .background(Color(0xFF33333A))
                                                                    .border(1.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                                                                    .clickable {
                                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                        onAddColorToCustomPalettePage(
                                                                            page.customPageIndex,
                                                                            toolState.activeColorArgb
                                                                        )
                                                                    }
                                                                    .testTag("custom_palette_empty_slot_${page.customPageIndex}"),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Add,
                                                                    contentDescription = "存入当前颜色到自定义色卡",
                                                                    tint = Color.White.copy(alpha = 0.85f),
                                                                    modifier = Modifier.size(15.dp)
                                                                )
                                                            }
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
                                                    .size(34.dp)
                                                    .testTag("canvas_eyedropper_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Colorize,
                                                    contentDescription = "画布吸管取色",
                                                    tint = if (isEyedropperActive) TemplatePlusBlue else Color.White.copy(alpha = 0.85f),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { showPaletteGroups = !showPaletteGroups },
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .testTag("palette_groups_more_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreHoriz,
                                                    contentDescription = "管理色卡与自定义色卡页",
                                                    tint = if (showPaletteGroups) Color.White else Color.White.copy(alpha = 0.78f),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Minimalist page indicator dots + compact current palette micro-badge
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(10.dp, RoundedCornerShape(0.dp), ambientColor = Color(0x55000000))
                            .background(DrawerDarkSurface)
                            .border(0.6.dp, DrawerHairline)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        DarkDrawerActionCard(
                            icon = Icons.Outlined.Image,
                            label = "导入照片",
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
                                label = if (isPhotoEditMode) "完成编辑" else "编辑照片",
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
                            label = "便签文字",
                            testTag = "drawer_add_note",
                            onClick = {
                                openDrawer = TrayDrawer.NONE
                                onAddTextNote()
                            }
                        )
                        DarkDrawerActionCard(
                            icon = Icons.Outlined.IosShare,
                            label = "导出高清",
                            testTag = "drawer_export_canvas",
                            onClick = {
                                openDrawer = TrayDrawer.NONE
                                onOpenExport()
                            }
                        )
                        DarkDrawerActionCard(
                            icon = if (palmRejectionEnabled) Icons.Rounded.Draw else Icons.Rounded.DoNotTouch,
                            label = if (palmRejectionEnabled) "防误触开" else "防误触关",
                            highlighted = palmRejectionEnabled,
                            testTag = "drawer_palm_rejection",
                            onClick = onTogglePalmRejection
                        )
                        DarkDrawerActionCard(
                            icon = Icons.Outlined.AutoStories,
                            label = if (toolState.spreadModeEnabled) "单页视图" else "双页摊开",
                            highlighted = toolState.spreadModeEnabled,
                            testTag = "drawer_spread_toggle",
                            onClick = onToggleSpreadMode
                        )
                        DarkDrawerActionCard(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            label = "上一页",
                            testTag = "drawer_prev_page",
                            onClick = { onFlipPage(-1) }
                        )
                        DarkDrawerActionCard(
                            icon = Icons.AutoMirrored.Rounded.ArrowForward,
                            label = "下一页 ($pageIndexLabel)",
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
                            label = "清空画页",
                            accent = Color(0xFFD9534F),
                            testTag = "drawer_clear_canvas",
                            onClick = {
                                openDrawer = TrayDrawer.NONE
                                showClearCanvasConfirmDialog = true
                            }
                        )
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
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Optional Rainbow Page Tint & Cold-Press Grain Sub-Row toggled by Blue `+` Card
                        AnimatedVisibility(visible = showTintSubRow) {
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
                                        .clickable { onToggleGrain(!grainEnabled) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = if (grainEnabled) "纸纹肌理 · 开" else "纸纹肌理 · 关",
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
                                            .clickable { onSetPageTint(tintArgb) }
                                            .semantics { contentDescription = label }
                                    )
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
                                        contentDescription = "自定义彩页底色与纸纹",
                                        tint = Color.White,
                                        modifier = Modifier.size(21.dp)
                                    )
                                    Text(
                                        text = "底色",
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
                                    onClick = { onApplyTemplate(tmpl, false) }
                                )
                            }
                        }
                    }
                }

                // FLUSH-BOTTOM 1:1 MATTE DARK CHARCOAL RECESSED INSTRUMENT BAR (00:29–00:42)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(20.dp, RoundedCornerShape(0.dp), ambientColor = Color(0x77000000))
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(TrayDarkTop, TrayDarkBottom)
                            )
                        )
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (dragOffsetY > 42f) {
                                        if (toolState.showColorMixer) onCloseColorMixer()
                                        openDrawer = TrayDrawer.NONE
                                        onSetTrayExpanded(false)
                                    }
                                    dragOffsetY = 0f
                                },
                                onDragCancel = { dragOffsetY = 0f },
                                onVerticalDrag = { _, dragAmount ->
                                    dragOffsetY = (dragOffsetY + dragAmount).coerceIn(0f, 110f)
                                }
                            )
                        }
                        .navigationBarsPadding(),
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
                    Row(
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxWidth()
                            .height(86.dp)
                            .padding(start = 6.dp, end = 4.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        // Left scrollable brush zone (fills remaining width on narrow phones, hugs content on wide tablets)
                        Box(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .fillMaxHeight()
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
                                    onClick = {
                                        openDrawer = TrayDrawer.NONE
                                        onSelectTool(BrushTool.SMUDGE)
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

                        // Right pinned utility cluster (Divider + Color Well + Photo + Paper Template)
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                            // Subtle vertical studio divider separating drawing instruments from Color/Photo/Template cluster
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 17.dp, start = 2.dp, end = 2.dp)
                                    .width(1.dp)
                                    .height(36.dp)
                                    .background(Color.White.copy(alpha = 0.12f))
                            )

                            // 9. CIRCULAR BEVELED COLOR WELL (right group — toggles Color Swatch Drawer!)
                            val colorWellScale by animateFloatAsState(
                                targetValue = if (isColorDrawerActive) 1.08f else 1.0f,
                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                label = "colorWellScale"
                            )
                            Box(
                                modifier = Modifier
                                    .padding(bottom = 15.dp)
                                    .minimumInteractiveComponentSize()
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
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (isColorDrawerActive) {
                                            openDrawer = TrayDrawer.NONE
                                            if (toolState.showColorMixer) onCloseColorMixer()
                                        } else {
                                            openDrawer = TrayDrawer.COLOR
                                        }
                                    }
                                    .testTag("color_mixer_button")
                                    .semantics { contentDescription = "展开调色卡与混色碗" }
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
                                    contentDescription = "导入照片与画布工具",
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
                                        openDrawer = if (openDrawer == TrayDrawer.TEMPLATE) TrayDrawer.NONE else TrayDrawer.TEMPLATE
                                    }
                                    .testTag("canvas_template_drawer_button")
                                    .semantics { contentDescription = "展开纸张底纹与彩页抽屉" }
                            ) {
                                MiniTemplatePatternCanvas(template = currentTemplate, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }

                    // Subtle centered hide-tray grip placed above Row so taps always register cleanly
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .width(56.dp)
                            .height(14.dp)
                            .clickable {
                                if (toolState.showColorMixer) onCloseColorMixer()
                                openDrawer = TrayDrawer.NONE
                                onSetTrayExpanded(false)
                            }
                            .testTag("hide_tray_handle"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(30.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.White.copy(alpha = 0.24f))
                        )
                    }
                }
            }
        }
    }

    val customSwatchTarget = editingCustomSwatch
    if (customSwatchTarget != null) {
        AlertDialog(
            onDismissRequest = { editingCustomSwatch = null },
            modifier = Modifier.testTag("custom_swatch_action_dialog"),
            title = { Text("编辑${customSwatchTarget.pageTitle}色球") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(customSwatchTarget.existingArgb))
                            .border(1.dp, Color.Gray.copy(alpha = 0.4f), CircleShape)
                    )
                    Text(
                        text = "可将此槽位覆盖为当前画笔颜色，或从自定义色卡中移除。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            editingCustomSwatch = null
                            onRemoveCustomPaletteColor(
                                customSwatchTarget.customPageIndex,
                                customSwatchTarget.slotIndex
                            )
                        },
                        modifier = Modifier.testTag("custom_swatch_delete_button")
                    ) { Text("移除此颜色", color = MaterialTheme.colorScheme.error) }
                    TextButton(
                        onClick = {
                            editingCustomSwatch = null
                            onReplaceCustomPaletteColor(
                                customSwatchTarget.customPageIndex,
                                customSwatchTarget.slotIndex,
                                toolState.activeColorArgb
                            )
                        },
                        modifier = Modifier.testTag("custom_swatch_replace_button")
                    ) { Text("替换为当前色") }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingCustomSwatch = null },
                    modifier = Modifier.testTag("custom_swatch_cancel_button")
                ) { Text("取消") }
            }
        )
    }

    if (showClearCanvasConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearCanvasConfirmDialog = false },
            modifier = Modifier.testTag("confirm_clear_canvas_dialog"),
            title = { Text("清空当前画页") },
            text = { Text("确定要清空当前画页的所有笔触、照片与文字便签吗？清空后可通过提示条或双指轻点撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearCanvasConfirmDialog = false
                        onClearCanvas()
                    },
                    modifier = Modifier.testTag("confirm_clear_canvas_button")
                ) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearCanvasConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_clear_canvas_button")
                ) { Text("取消") }
            }
        )
    }
}

@Composable
private fun DarkDrawerActionCard(
    icon: ImageVector,
    label: String,
    accent: Color = Color(0xFF3A3A42),
    highlighted: Boolean = false,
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
                contentDescription = label,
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
                    contentDescription = "当前已选模板",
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
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val verticalOffset by animateDpAsState(
        targetValue = if (isSelected) 0.dp else 16.dp,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMediumLow),
        label = "instrumentRise"
    )
    val shadowAlpha by animateFloatAsState(
        targetValue = if (isSelected) 0.44f else 0.16f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = Spring.StiffnessMediumLow),
        label = "instrumentShadowAlpha"
    )
    val shadowShift by animateFloatAsState(
        targetValue = if (isSelected) 5.5f else 2.5f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = Spring.StiffnessMediumLow),
        label = "instrumentShadowShift"
    )

    Box(
        modifier = Modifier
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
        ) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f

            // Soft layered elevation shadow cast onto the dark matte tray
            drawOval(
                color = Color.Black.copy(alpha = shadowAlpha * 0.55f),
                topLeft = Offset(cx - w * 0.30f + shadowShift, h * 0.18f),
                size = Size(w * 0.62f, h * 0.86f)
            )
            drawOval(
                color = Color.Black.copy(alpha = shadowAlpha),
                topLeft = Offset(cx - w * 0.24f + shadowShift * 0.7f, h * 0.22f),
                size = Size(w * 0.52f, h * 0.80f)
            )

            when (tool) {
                BrushTool.FOUNTAIN_PEN -> {
                    val nib = Path().apply {
                        moveTo(cx, 2f)
                        cubicTo(cx + w * 0.10f, h * 0.14f, cx + w * 0.24f, h * 0.28f, cx + w * 0.22f, h * 0.40f)
                        lineTo(cx + w * 0.14f, h * 0.46f)
                        lineTo(cx - w * 0.14f, h * 0.46f)
                        lineTo(cx - w * 0.22f, h * 0.40f)
                        cubicTo(cx - w * 0.24f, h * 0.28f, cx - w * 0.10f, h * 0.14f, cx, 2f)
                        close()
                    }
                    drawPath(
                        nib,
                        Brush.horizontalGradient(
                            0.0f to Color(0xFFB3B6BE),
                            0.38f to Color(0xFFF3F4F7),
                            0.70f to Color(0xFFC5C8D0),
                            1.0f to Color(0xFF838791)
                        )
                    )
                    drawLine(Color(0xFF1F2024), Offset(cx, 3f), Offset(cx, h * 0.25f), strokeWidth = 1.4f)
                    drawCircle(Color(0xFF1F2024), radius = 2.2f, center = Offset(cx, h * 0.26f))
                    drawRect(
                        Brush.horizontalGradient(listOf(Color(0xFF8D909A), Color(0xFFE7E9EF), Color(0xFF6B6E78))),
                        Offset(cx - w * 0.23f, h * 0.45f),
                        Size(w * 0.46f, 4.5f)
                    )
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF2D2E34),
                            0.34f to Color(0xFF5A5C66),
                            0.72f to Color(0xFF33353C),
                            1.0f to Color(0xFF1B1C20)
                        ),
                        topLeft = Offset(cx - w * 0.26f, h * 0.49f),
                        size = Size(w * 0.52f, h * 0.65f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    drawRect(inkColor, Offset(cx - w * 0.26f, h * 0.60f), Size(w * 0.52f, 6f))
                }

                BrushTool.PENCIL -> {
                    val wood = Path().apply {
                        moveTo(cx, 4f)
                        lineTo(cx + w * 0.22f, h * 0.36f)
                        lineTo(cx - w * 0.22f, h * 0.36f)
                        close()
                    }
                    drawPath(
                        wood,
                        Brush.horizontalGradient(listOf(Color(0xFFD5B186), Color(0xFFF3DEC6), Color(0xFFC0966B)))
                    )
                    val lead = Path().apply {
                        moveTo(cx, 4f)
                        lineTo(cx + w * 0.08f, h * 0.16f)
                        lineTo(cx - w * 0.08f, h * 0.16f)
                        close()
                    }
                    drawPath(lead, inkColor)
                    val bodyTop = h * 0.35f
                    drawRect(Color(0xFF7B7772), Offset(cx - w * 0.22f, bodyTop), Size(w * 0.15f, h * 0.75f))
                    drawRect(Color(0xFF97928B), Offset(cx - w * 0.07f, bodyTop), Size(w * 0.14f, h * 0.75f))
                    drawRect(Color(0xFF5D5954), Offset(cx + w * 0.07f, bodyTop), Size(w * 0.15f, h * 0.75f))
                    drawRect(inkColor.copy(alpha = 0.90f), Offset(cx - w * 0.22f, h * 0.72f), Size(w * 0.44f, 5f))
                }

                BrushTool.MARKER -> {
                    val nib = Path().apply {
                        moveTo(cx - w * 0.17f, 12f)
                        lineTo(cx + w * 0.17f, 4f)
                        lineTo(cx + w * 0.18f, h * 0.26f)
                        lineTo(cx - w * 0.18f, h * 0.26f)
                        close()
                    }
                    drawPath(nib, inkColor)
                    drawLine(Color.Black.copy(alpha = 0.22f), Offset(cx - w * 0.17f, 12f), Offset(cx + w * 0.17f, 4f), strokeWidth = 2f)
                    val collar = Path().apply {
                        moveTo(cx - w * 0.20f, h * 0.26f)
                        lineTo(cx + w * 0.20f, h * 0.26f)
                        lineTo(cx + w * 0.28f, h * 0.40f)
                        lineTo(cx - w * 0.28f, h * 0.40f)
                        close()
                    }
                    drawPath(collar, Brush.horizontalGradient(listOf(Color(0xFFC5C2BC), Color(0xFFECEAE5), Color(0xFFAEABA4))))
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFFD5D2CB),
                            0.32f to Color(0xFFFCFBFA),
                            0.72f to Color(0xFFE7E4DC),
                            1.0f to Color(0xFFC2BFB7)
                        ),
                        topLeft = Offset(cx - w * 0.30f, h * 0.39f),
                        size = Size(w * 0.60f, h * 0.72f),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                    drawRect(inkColor, Offset(cx - w * 0.30f, h * 0.52f), Size(w * 0.60f, 10f))
                }

                BrushTool.WATERCOLOR -> {
                    val bristle = Path().apply {
                        moveTo(cx, 1f)
                        cubicTo(cx + w * 0.26f, h * 0.15f, cx + w * 0.24f, h * 0.33f, cx + w * 0.17f, h * 0.41f)
                        lineTo(cx - w * 0.17f, h * 0.41f)
                        cubicTo(cx - w * 0.24f, h * 0.33f, cx - w * 0.26f, h * 0.15f, cx, 1f)
                        close()
                    }
                    drawPath(
                        bristle,
                        Brush.verticalGradient(
                            0.0f to inkColor,
                            0.55f to inkColor.copy(alpha = 0.86f),
                            1.0f to Color(0xFF3E3128)
                        )
                    )
                    drawLine(
                        Color.White.copy(alpha = 0.38f),
                        Offset(cx - w * 0.06f, h * 0.10f),
                        Offset(cx - w * 0.09f, h * 0.28f),
                        strokeWidth = 2f,
                        cap = StrokeCap.Round
                    )
                    drawRect(
                        Brush.horizontalGradient(
                            0.0f to Color(0xFF9C9993),
                            0.35f to Color(0xFFF5F4F0),
                            0.65f to Color(0xFFC9C6C0),
                            1.0f to Color(0xFF7D7A74)
                        ),
                        Offset(cx - w * 0.20f, h * 0.40f),
                        Size(w * 0.40f, h * 0.19f)
                    )
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF4D3B30),
                            0.35f to Color(0xFF7D604E),
                            1.0f to Color(0xFF362820)
                        ),
                        topLeft = Offset(cx - w * 0.22f, h * 0.59f),
                        size = Size(w * 0.44f, h * 0.52f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                }

                BrushTool.FILL -> {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to inkColor.copy(alpha = 0.85f),
                            0.35f to inkColor,
                            1.0f to inkColor.copy(alpha = 0.75f)
                        ),
                        topLeft = Offset(cx - w * 0.28f, 8f),
                        size = Size(w * 0.56f, h * 0.25f),
                        cornerRadius = CornerRadius(8f, 8f)
                    )
                    drawRect(
                        Brush.horizontalGradient(listOf(Color(0xFF908D87), Color(0xFFDEDCD6), Color(0xFF7B7872))),
                        Offset(cx - w * 0.08f, h * 0.33f),
                        Size(w * 0.16f, h * 0.14f)
                    )
                    drawRoundRect(
                        brush = Brush.horizontalGradient(listOf(Color(0xFF3E3E44), Color(0xFF63636D), Color(0xFF2B2B30))),
                        topLeft = Offset(cx - w * 0.24f, h * 0.46f),
                        size = Size(w * 0.48f, h * 0.64f),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                }

                BrushTool.CUT_LASSO -> {
                    // 1:1 Iconic Crisp Pure-White Double-Loop Paper Artist Scissors (00:29–00:42)!
                    val leftBlade = Path().apply {
                        moveTo(cx - w * 0.20f, 5f)
                        lineTo(cx - w * 0.04f, 9f)
                        lineTo(cx + w * 0.13f, h * 0.64f)
                        lineTo(cx + w * 0.01f, h * 0.64f)
                        close()
                    }
                    val rightBlade = Path().apply {
                        moveTo(cx + w * 0.20f, 5f)
                        lineTo(cx + w * 0.04f, 9f)
                        lineTo(cx - w * 0.13f, h * 0.64f)
                        lineTo(cx - w * 0.01f, h * 0.64f)
                        close()
                    }
                    drawPath(leftBlade, Brush.linearGradient(listOf(Color(0xFFFAFAFC), Color(0xFFD0D2DA))))
                    drawPath(rightBlade, Brush.linearGradient(listOf(Color.White, Color(0xFFDCDDE4))))
                    // Metallic pivot screw
                    drawCircle(Color(0xFF8C909C), radius = 3.2f, center = Offset(cx, h * 0.42f))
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
                    val stump = Path().apply {
                        moveTo(cx, 5f)
                        lineTo(cx + w * 0.23f, h * 0.48f)
                        lineTo(cx + w * 0.23f, h * 1.1f)
                        lineTo(cx - w * 0.23f, h * 1.1f)
                        lineTo(cx - w * 0.23f, h * 0.48f)
                        close()
                    }
                    drawPath(
                        stump,
                        Brush.horizontalGradient(
                            0.0f to Color(0xFFD5CFC4),
                            0.38f to Color(0xFFF7F3EB),
                            1.0f to Color(0xFFC2BBAE)
                        )
                    )
                    val tip = Path().apply {
                        moveTo(cx, 5f)
                        lineTo(cx + w * 0.09f, h * 0.20f)
                        lineTo(cx - w * 0.09f, h * 0.20f)
                        close()
                    }
                    drawPath(tip, Color(0x554A443E))
                    drawLine(Color(0xFFBBB2A3), Offset(cx - w * 0.20f, h * 0.56f), Offset(cx + w * 0.20f, h * 0.64f), strokeWidth = 1.5f)
                    drawLine(Color(0xFFBBB2A3), Offset(cx - w * 0.20f, h * 0.72f), Offset(cx + w * 0.20f, h * 0.80f), strokeWidth = 1.5f)
                }

                BrushTool.ERASER -> {
                    // Iconic angled soft eraser on far left of dark charcoal tray
                    val rubber = Path().apply {
                        moveTo(cx - w * 0.26f, 13f)
                        lineTo(cx + w * 0.26f, 6f)
                        lineTo(cx + w * 0.26f, h * 0.45f)
                        lineTo(cx - w * 0.26f, h * 0.45f)
                        close()
                    }
                    drawPath(
                        rubber,
                        Brush.horizontalGradient(
                            0.0f to inkColor.copy(alpha = 0.88f),
                            0.40f to Color(0xFFF6DCD6),
                            1.0f to inkColor
                        )
                    )
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            0.0f to Color(0xFF3E3E44),
                            0.35f to Color(0xFF5D5D66),
                            1.0f to Color(0xFF2C2C32)
                        ),
                        topLeft = Offset(cx - w * 0.29f, h * 0.42f),
                        size = Size(w * 0.58f, h * 0.70f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    drawLine(Color(0x45FFFFFF), Offset(cx - w * 0.20f, h * 0.56f), Offset(cx + w * 0.20f, h * 0.56f), strokeWidth = 1.6f)
                }
            }
        }
    }
}
