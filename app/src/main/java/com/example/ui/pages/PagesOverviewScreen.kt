package com.example.ui.pages

import androidx.compose.ui.res.stringResource
import com.example.R

import android.graphics.Bitmap
import android.net.Uri
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PageSearchResult
import com.example.data.local.StudioSettings
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PageTintCatalog
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import com.example.engine.PaperRenderer
import com.example.ui.BatchDeletePagesConfirmDialog
import com.example.ui.space.FrostedTopCircle
import com.example.ui.space.GlobalSearchDialog
import com.example.ui.space.StudioSettingsSheet
import com.example.ui.space.WhiteActionCircleButton
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.PaperPagesBackdropBot
import com.example.ui.theme.PaperPagesBackdropMid
import com.example.ui.theme.PaperPagesBackdropTop
import com.example.ui.theme.PlusJakartaSansFont
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Tier 2: 1:1 Video-Faithful Deep Twilight Navy Pages Overview:
 * - Default Mode: Full-Bleed Edge-to-Edge Grid Mode (00:04–00:11, 00:25–00:27)
 *   - Pure rounded landscape cards (aspectRatio 1.33f, 10dp radius) scrolling behind floating top & bottom chrome
 *   - Distinct Grid Bottom 4 Pure-White Circular Buttons: [◌ Multi-select] [🖼 Photo Page] [T Note Page] [+ Blank Page]
 * - Toggle Mode (top-left pill): Connected 3D Chinese Concertina Reading Mode (00:13–00:16)
 *   - Distinct Reading Bottom 4 Pure-White Circular Buttons: [•••] [↑] [❐] [+]
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PagesOverviewScreen(
    journal: JournalEntity?,
    pages: List<PageEntity>,
    allJournals: List<JournalEntity>,
    settings: StudioSettings,
    searchResults: List<PageSearchResult> = emptyList(),
    onSearchQueryChanged: (String) -> Unit = {},
    openProgress: Float = 1f,
    transparentBackground: Boolean = false,
    parsePageContent: (String) -> PageContent,
    onBackToSpace: () -> Unit,
    onOpenJournal: (String) -> Unit,
    onOpenPage: (String) -> Unit,
    onOpenPageDirect: (journalId: String, pageId: String) -> Unit,
    onCreatePageAfter: (insertAfterIndex: Int?, onCreated: (PageEntity) -> Unit) -> Unit,
    onCreatePageWithPhoto: (Uri) -> Unit,
    onCreatePageWithNote: (String, NoteFontStyle) -> Unit,
    onDuplicatePage: (PageEntity) -> Unit,
    onDuplicatePages: (List<PageEntity>) -> Unit,
    onDeletePage: (PageEntity) -> Unit,
    onDeletePages: (List<PageEntity>) -> Unit,
    onReorderPage: (String, Int) -> Unit,
    onMovePageToJournal: (PageEntity, JournalEntity) -> Unit,
    onMovePagesToJournal: (List<PageEntity>, JournalEntity) -> Unit,
    onApplyTemplate: (pageId: String, PaperTemplate, wholeJournal: Boolean) -> Unit,
    onToggleGrain: (pageId: String, Boolean) -> Unit,
    onSetPageTint: (pageId: String, Long?) -> Unit,
    onExportPageImage: (PageEntity, asPng: Boolean, transparentBg: Boolean) -> Unit,
    onExportPdf: (JournalEntity, twoPageSpread: Boolean) -> Unit,
    onTogglePalmRejection: (Boolean) -> Unit,
    onToggleRewind: (Boolean) -> Unit,
    onToggleSmartShape: (Boolean) -> Unit,
    onToggleBarrelEraser: (Boolean) -> Unit,
    onSelectStylusPreset: (StylusPreset) -> Unit,
    onTriggerBackupExport: () -> Unit,
    onTriggerBackupImport: () -> Unit,
    onUploadWebDav: (String, String, String) -> Unit,
    onDownloadWebDav: (String, String, String) -> Unit,
    onTestWebDav: (String, String, String) -> Unit = { _, _, _ -> }
) {
    // Confirmed 1:1 default: opens into Full-Bleed Grid Mode first, 1-tap switches to Concertina Reading Mode
    var isGridMode by remember(journal?.id) { mutableStateOf(true) }
    var isMultiSelectMode by remember(journal?.id) { mutableStateOf(false) }
    var selectedPageIds by remember(journal?.id) { mutableStateOf<Set<String>>(emptySet()) }
    var pendingBatchDeletePages by remember(journal?.id) { mutableStateOf<List<PageEntity>>(emptyList()) }

    BackHandler(enabled = openProgress > 0.5f) {
        if (isMultiSelectMode) {
            isMultiSelectMode = false
            selectedPageIds = emptySet()
        } else {
            onBackToSpace()
        }
    }

    var movingPages by remember { mutableStateOf<List<PageEntity>>(emptyList()) }
    var styleEditingPageId by remember { mutableStateOf<String?>(null) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showPageMenu by remember { mutableStateOf(false) }
    var showQuickNoteDialog by remember { mutableStateOf(false) }

    val gridPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onCreatePageWithPhoto(uri)
        }
    }

    val scope = rememberCoroutineScope()
    val view = LocalView.current

    val fanPos = remember(journal?.id) { Animatable(0f) }
    var lastHapticIndex by remember(journal?.id) { mutableIntStateOf(0) }

    LaunchedEffect(pages.size) {
        if (pages.isNotEmpty()) {
            val maxIdx = (pages.size - 1).toFloat()
            if (fanPos.value > maxIdx) {
                fanPos.snapTo(maxIdx)
            }
        }
    }

    val roundedIndex = fanPos.value.roundToInt().coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    LaunchedEffect(roundedIndex) {
        if (roundedIndex != lastHapticIndex) {
            lastHapticIndex = roundedIndex
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    val focusedPage = pages.getOrNull(roundedIndex)
    val selectedPagesList = remember(pages, selectedPageIds) {
        pages.filter { it.id in selectedPageIds }
    }
    val bitmapCache = remember(journal?.id) { mutableStateMapOf<String, Bitmap>() }
    val chromeAlpha = ((openProgress - 0.32f) / 0.68f).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (transparentBackground) Modifier
                else Modifier.background(
                    Brush.verticalGradient(
                        colors = listOf(PaperPagesBackdropTop, PaperPagesBackdropMid, PaperPagesBackdropBot)
                    )
                )
            )
    ) {
        // LAYER 1: Full-Bleed Content Stage (Grid scrolls seamlessly behind floating header & bottom dock!)
        if (isGridMode) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = chromeAlpha }
            ) {
                val columns = when {
                    maxWidth >= 900.dp -> 4
                    maxWidth >= 600.dp -> 3
                    else -> 2
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 154.dp,
                        bottom = 112.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .testTag("pages_grid")
                ) {
                    itemsIndexed(pages, key = { _, page -> page.id }) { _, page ->
                        val isSelected = page.id in selectedPageIds
                        FullBleedGridPageCard(
                            page = page,
                            isMultiSelectMode = isMultiSelectMode,
                            isSelected = isSelected,
                            parsePageContent = parsePageContent,
                            bitmapCache = bitmapCache,
                            onClick = {
                                if (isMultiSelectMode) {
                                    selectedPageIds = if (isSelected) {
                                        selectedPageIds - page.id
                                    } else {
                                        selectedPageIds + page.id
                                    }
                                } else {
                                    onOpenPage(page.id)
                                }
                            },
                            onLongClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                isMultiSelectMode = true
                                selectedPageIds = selectedPageIds + page.id
                            }
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(132.dp))
                ConcertinaBookStage(
                    pages = pages,
                    fanPos = fanPos,
                    openProgress = openProgress,
                    parsePageContent = parsePageContent,
                    bitmapCache = bitmapCache,
                    onOpenPage = onOpenPage,
                    onCreateFirstPage = { onCreatePageAfter(null) { } },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(82.dp))
            }
        }

        // LAYER 2: Subtle Edge Scrims in Grid Mode so floating white Title & Bottom Buttons stay ultra-crisp over scrolling cards
        if (isGridMode) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xF03B425B),
                            0.62f to Color(0xCC363C53),
                            1.0f to Color.Transparent
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.55f to Color(0xB82D3347),
                            1.0f to Color(0xEE2B3145)
                        )
                    )
            )
        }

        // LAYER 3: Floating Top Chrome + Centered Title & Page Count
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .graphicsLayer { alpha = chromeAlpha },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 1100.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { if (openProgress > 0.5f) onBackToSpace() },
                        modifier = Modifier.testTag("pages_back_to_space_button")
                    ) {
                        FrostedTopCircle(
                            icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                            contentDescription = "返回书架"
                        )
                    }
                    IconButton(
                        onClick = {
                            isMultiSelectMode = false
                            selectedPageIds = emptySet()
                            isGridMode = !isGridMode
                        },
                        modifier = Modifier.testTag("pages_toggle_spread_button")
                    ) {
                        FrostedTopCircle(
                            icon = if (isGridMode) Icons.Outlined.AutoStories else Icons.Outlined.GridView,
                            contentDescription = if (isGridMode) "切换 3D 经折装视图" else "切换网格概览视图",
                            active = !isGridMode
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { showSearchDialog = true },
                        modifier = Modifier.testTag("pages_search_button")
                    ) {
                        FrostedTopCircle(
                            icon = Icons.Rounded.Search,
                            contentDescription = "搜索笔记本与画页"
                        )
                    }
                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.testTag("pages_settings_button")
                    ) {
                        FrostedTopCircle(
                            icon = Icons.Rounded.Menu,
                            contentDescription = "手写笔与备份设置"
                        )
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp, start = 24.dp, end = 24.dp)
            ) {
                Text(
                    text = journal?.title ?: "笔记本",
                    fontFamily = PlusJakartaSansFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    letterSpacing = 0.3.sp,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoStories,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (isMultiSelectMode) "已选 ${selectedPageIds.size} / ${pages.size} 页" else "${pages.size} 页",
                        fontFamily = PlusJakartaSansFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.80f)
                    )
                }
            }
        }

        // LAYER 4: Floating Bottom Action Dock (1:1 distinct between Grid Mode & Concertina Reading Mode!)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp, top = 6.dp)
                .graphicsLayer { alpha = chromeAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Contextual batch action pill when Grid Multi-Select is active
            AnimatedVisibility(
                visible = isGridMode && isMultiSelectMode,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xEC222531),
                    border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.16f)),
                    shadowElevation = 10.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (selectedPagesList.size == 1) {
                            IconButton(onClick = { styleEditingPageId = selectedPagesList.first().id }) {
                                Icon(Icons.Outlined.Palette, contentDescription = "纸张底色与底纹", tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                        }
                        IconButton(
                            enabled = selectedPagesList.isNotEmpty(),
                            onClick = {
                                onDuplicatePages(selectedPagesList)
                                isMultiSelectMode = false
                                selectedPageIds = emptySet()
                            }
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = "复制所选画页",
                                tint = Color.White.copy(alpha = if (selectedPagesList.isNotEmpty()) 0.94f else 0.35f),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        if (allJournals.size > 1) {
                            IconButton(
                                enabled = selectedPagesList.isNotEmpty(),
                                onClick = { movingPages = selectedPagesList }
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.DriveFileMove,
                                    contentDescription = "移动到其他笔记本",
                                    tint = Color.White.copy(alpha = if (selectedPagesList.isNotEmpty()) 0.94f else 0.35f),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        IconButton(
                            enabled = selectedPagesList.isNotEmpty(),
                            onClick = {
                                if (selectedPagesList.size >= 2) {
                                    pendingBatchDeletePages = selectedPagesList
                                } else {
                                    onDeletePages(selectedPagesList)
                                    isMultiSelectMode = false
                                    selectedPageIds = emptySet()
                                }
                            },
                            modifier = Modifier.testTag("pages_batch_delete_button")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "删除所选画页",
                                tint = if (selectedPagesList.isNotEmpty()) Color(0xFFFF8C82) else Color.White.copy(alpha = 0.35f),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                isMultiSelectMode = false
                                selectedPageIds = emptySet()
                            }
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "退出多选", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }

            if (isGridMode) {
                // 1:1 Video Grid Mode Bottom 4 Pure-White Circular Buttons (00:04 / 00:16 / 00:26):
                // [◌ Multi-select]  [🖼 Import Photo Page]  [T New Text Note Page]  [+ New Blank Page]
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WhiteActionCircleButton(
                        icon = if (isMultiSelectMode) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = if (isMultiSelectMode) "完成多选整理" else "多选整理画页",
                        testTag = "grid_multiselect_button",
                        onClick = {
                            isMultiSelectMode = !isMultiSelectMode
                            if (!isMultiSelectMode) selectedPageIds = emptySet()
                        }
                    )

                    WhiteActionCircleButton(
                        icon = Icons.Outlined.Image,
                        contentDescription = "导入照片新建画页",
                        testTag = "grid_import_photo_button",
                        onClick = {
                            gridPhotoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )

                    WhiteActionCircleButton(
                        icon = Icons.Outlined.TextFields,
                        contentDescription = "新建文字便签页",
                        testTag = "grid_new_note_button",
                        onClick = { showQuickNoteDialog = true }
                    )

                    WhiteActionCircleButton(
                        icon = Icons.Rounded.Add,
                        contentDescription = "新建空白画页",
                        testTag = "pages_new_page_fab",
                        onClick = {
                            onCreatePageAfter(null) { }
                        }
                    )
                }
            } else {
                // 1:1 Video Concertina Reading Mode Bottom 4 Pure-White Circular Buttons (00:13):
                // [•••]  [↑]  [❐]  [+]
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        WhiteActionCircleButton(
                            icon = Icons.Rounded.MoreHoriz,
                            contentDescription = "当前画页更多操作",
                            testTag = "pages_more_button",
                            onClick = { if (focusedPage != null) showPageMenu = true }
                        )
                        if (focusedPage != null) {
                            PageActionDropdown(
                                expanded = showPageMenu,
                                index = roundedIndex,
                                totalCount = pages.size,
                                canMoveToOtherJournal = allJournals.size > 1,
                                onDismiss = { showPageMenu = false },
                                onEditPaper = { styleEditingPageId = focusedPage.id },
                                onDuplicate = { onDuplicatePage(focusedPage) },
                                onMoveOrder = { delta ->
                                    val target = (roundedIndex + delta).coerceIn(0, pages.lastIndex)
                                    onReorderPage(focusedPage.id, delta)
                                    scope.launch { fanPos.animateTo(target.toFloat()) }
                                },
                                onRequestCrossJournalMove = { movingPages = listOf(focusedPage) },
                                onDelete = { onDeletePage(focusedPage) }
                            )
                        }
                    }

                    WhiteActionCircleButton(
                        icon = Icons.Outlined.IosShare,
                        contentDescription = "导出画页或整本 PDF",
                        testTag = "pages_export_pdf_button",
                        onClick = { showExportSheet = true }
                    )

                    WhiteActionCircleButton(
                        icon = Icons.Outlined.ContentCopy,
                        contentDescription = "复制当前画页",
                        testTag = "pages_duplicate_button",
                        onClick = {
                            if (focusedPage != null) {
                                val nextIdx = (roundedIndex + 1).toFloat()
                                onDuplicatePage(focusedPage)
                                scope.launch {
                                    fanPos.animateTo(
                                        nextIdx,
                                        spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                    )
                                }
                            }
                        }
                    )

                    WhiteActionCircleButton(
                        icon = Icons.Rounded.Add,
                        contentDescription = "新建画页",
                        testTag = "pages_new_page_fab",
                        onClick = {
                            val insertIdx = if (pages.isEmpty()) null else roundedIndex
                            val targetIdx = if (pages.isEmpty()) 0f else (roundedIndex + 1).toFloat()
                            onCreatePageAfter(insertIdx) {
                                scope.launch {
                                    fanPos.animateTo(
                                        targetIdx,
                                        spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                    )
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    if (pendingBatchDeletePages.isNotEmpty()) {
        BatchDeletePagesConfirmDialog(
            count = pendingBatchDeletePages.size,
            onConfirm = {
                val pagesToDelete = pendingBatchDeletePages
                pendingBatchDeletePages = emptyList()
                onDeletePages(pagesToDelete)
                isMultiSelectMode = false
                selectedPageIds = emptySet()
            },
            onDismiss = { pendingBatchDeletePages = emptyList() }
        )
    }

    if (showQuickNoteDialog) {
        var noteText by remember { mutableStateOf("") }
        var noteStyle by remember { mutableStateOf(NoteFontStyle.HANDWRITING) }
        AlertDialog(
            onDismissRequest = { showQuickNoteDialog = false },
            containerColor = StudioCardSurface,
            title = { Text("新建文字便签画页", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        placeholder = { Text("写下想法、标题或手帐随笔…") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grid_quick_note_input")
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        NoteFontStyle.entries.forEach { option ->
                            val selected = option == noteStyle
                            Surface(
                                onClick = { noteStyle = option },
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
                }
            },
            confirmButton = {
                Button(
                    enabled = noteText.isNotBlank(),
                    onClick = {
                        val contentText = noteText.trim()
                        showQuickNoteDialog = false
                        onCreatePageWithNote(contentText, noteStyle)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal),
                    modifier = Modifier.testTag("grid_quick_note_confirm")
                ) {
                    Text("创建并打开")
                }
            },
            dismissButton = {
                TextButton(onClick = { showQuickNoteDialog = false }) { Text("取消") }
            }
        )
    }

    if (showSearchDialog) {
        GlobalSearchDialog(
            journals = allJournals,
            searchResults = searchResults,
            onSearchQueryChanged = onSearchQueryChanged,
            onDismiss = { showSearchDialog = false },
            onSelectJournal = { jId ->
                showSearchDialog = false
                if (jId != journal?.id) onOpenJournal(jId)
            },
            onSelectPage = { jId, pId ->
                showSearchDialog = false
                onOpenPageDirect(jId, pId)
            }
        )
    }

    if (showSettingsSheet) {
        StudioSettingsSheet(
            settings = settings,
            onDismiss = { showSettingsSheet = false },
            onTogglePalmRejection = onTogglePalmRejection,
            onToggleRewind = onToggleRewind,
            onToggleSmartShape = onToggleSmartShape,
            onToggleBarrelEraser = onToggleBarrelEraser,
            onSelectStylusPreset = onSelectStylusPreset,
            onTriggerBackupExport = onTriggerBackupExport,
            onTriggerBackupImport = onTriggerBackupImport,
            onUploadWebDav = onUploadWebDav,
            onDownloadWebDav = onDownloadWebDav,
            onTestWebDav = onTestWebDav
        )
    }

    val styleEditingPage = styleEditingPageId?.let { id -> pages.firstOrNull { it.id == id } }
    LaunchedEffect(styleEditingPageId, styleEditingPage) {
        if (styleEditingPageId != null && styleEditingPage == null) {
            styleEditingPageId = null
        }
    }

    styleEditingPage?.let { targetPage ->
        val content = remember(targetPage.id, targetPage.contentJson) {
            parsePageContent(targetPage.contentJson)
        }
        val currentTemplate = PaperTemplate.entries.firstOrNull { it.name == targetPage.paperTemplate }
            ?: PaperTemplate.PURE_WHITE
        var applyWholeJournal by remember(targetPage.id) { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { styleEditingPageId = null },
            containerColor = StudioCardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("彩页底色与纸张底纹", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)

                Text("手帐彩页底色（经折装彩边）", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PageTintCatalog.swatches.forEach { (tintArgb, label) ->
                        val selected = content.pageBackgroundArgb == tintArgb
                        val previewColor = tintArgb?.let { Color(it) } ?: Color(PaperRenderer.getPaperBaseColor(currentTemplate))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(previewColor)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) TerracottaPrimary else StudioTrayBorder,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        onSetPageTint(targetPage.id, tintArgb)
                                        styleEditingPageId = null
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = label,
                                        tint = if (tintArgb in listOf(0xFFC9262FL, 0xFF28A994L, 0xFFA282D8L, 0xFF4783C9L)) Color.White else InkCharcoal,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("冷压纸纹肌理", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                    Switch(
                        checked = targetPage.paperGrainEnabled,
                        onCheckedChange = { onToggleGrain(targetPage.id, it) },
                        modifier = Modifier.testTag("paper_style_grain_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("底纹应用到整本", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                    Switch(
                        checked = applyWholeJournal,
                        onCheckedChange = { applyWholeJournal = it },
                        modifier = Modifier.testTag("paper_style_whole_journal_switch")
                    )
                }

                PaperTemplate.entries.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { tmpl ->
                            val selected = tmpl == currentTemplate
                            Surface(
                                onClick = {
                                    onApplyTemplate(targetPage.id, tmpl, applyWholeJournal)
                                    styleEditingPageId = null
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                                border = BorderStroke(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) TerracottaPrimary else StudioTrayBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("paper_style_template_${tmpl.name}")
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(tmpl.label, style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                                    Text(tmpl.description, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (movingPages.isNotEmpty()) {
        val currentJournalId = movingPages.first().journalId
        val destinations = allJournals.filter { it.id != currentJournalId }
        AlertDialog(
            onDismissRequest = { movingPages = emptyList() },
            containerColor = StudioCardSurface,
            title = { Text("跨本移动画页（${movingPages.size} 页）", style = MaterialTheme.typography.headlineMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("选择目标笔记本：", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                    destinations.forEach { dest ->
                        Surface(
                            onClick = {
                                if (movingPages.size == 1) {
                                    onMovePageToJournal(movingPages.first(), dest)
                                } else {
                                    onMovePagesToJournal(movingPages, dest)
                                }
                                movingPages = emptyList()
                                isMultiSelectMode = false
                                selectedPageIds = emptySet()
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, StudioTrayBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = dest.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = InkCharcoal,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { movingPages = emptyList() }) { Text("取消") }
            }
        )
    }

    if (showExportSheet && journal != null) {
        ModalBottomSheet(
            onDismissRequest = { showExportSheet = false },
            containerColor = StudioCardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("导出与分享", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
                Text("《${journal.title}》 · 共 ${pages.size} 页", style = MaterialTheme.typography.bodyMedium, color = InkMuted)

                if (focusedPage != null) {
                    Text("当前页高清图片（${focusedPage.title}）", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                showExportSheet = false
                                onExportPageImage(focusedPage, true, false)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("导出 PNG")
                        }
                        OutlinedButton(
                            onClick = {
                                showExportSheet = false
                                onExportPageImage(focusedPage, false, false)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("导出 JPG")
                        }
                    }
                }

                Text("整本高清 PDF", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            showExportSheet = false
                            onExportPdf(journal, false)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                    ) {
                        Text("单页排版 PDF")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportSheet = false
                            onExportPdf(journal, true)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("双页装订 PDF")
                    }
                }
            }
        }
    }
}

/**
 * 1:1 Pure Clean Landscape Grid Card (00:04–00:11, 00:25–00:27):
 * - Zero text label underneath, zero floating menu clutter on corners
 * - Crisp 10dp rounded corners, soft deep shadow, clean multi-select check badge only when multi-select is active
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FullBleedGridPageCard(
    page: PageEntity,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    parsePageContent: (String) -> PageContent,
    bitmapCache: MutableMap<String, Bitmap>,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val (baseColor, bmp) = rememberSpreadBitmap(
        page = page,
        parsePageContent = parsePageContent,
        highRes = false,
        bitmapCache = bitmapCache
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.33f)
            .shadow(10.dp, RoundedCornerShape(10.dp), ambientColor = Color(0x55000000), spotColor = Color(0x66000000))
            .clip(RoundedCornerShape(10.dp))
            .background(baseColor)
            .then(
                if (isSelected) {
                    Modifier.border(2.5.dp, Color(0xFF34C759), RoundedCornerShape(10.dp))
                } else Modifier
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("page_card_${page.id}")
    ) {
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "${stringResource(R.string.cd_page_preview)}：${page.title}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isMultiSelectMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) Color(0xFF34C759) else Color(0x661C202E))
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "已选中",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun PageActionDropdown(
    expanded: Boolean,
    index: Int,
    totalCount: Int,
    canMoveToOtherJournal: Boolean,
    onDismiss: () -> Unit,
    onEditPaper: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveOrder: (Int) -> Unit,
    onRequestCrossJournalMove: () -> Unit,
    onDelete: () -> Unit,
    onSetAsJournalCover: (() -> Unit)? = null
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("彩页底色与纸张底纹") },
            leadingIcon = { Icon(Icons.Outlined.Palette, null) },
            onClick = {
                onDismiss()
                onEditPaper()
            }
        )
        if (onSetAsJournalCover != null) {
            DropdownMenuItem(
                text = { Text("设为笔记本封面") },
                leadingIcon = { Icon(Icons.Outlined.Image, null) },
                onClick = {
                    onDismiss()
                    onSetAsJournalCover()
                },
                modifier = Modifier.testTag("page_menu_set_as_cover")
            )
        }
        DropdownMenuItem(
            text = { Text("复制此页") },
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
            onClick = {
                onDismiss()
                onDuplicate()
            }
        )
        if (index > 0) {
            DropdownMenuItem(
                text = { Text("向前移动一页") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null) },
                onClick = {
                    onDismiss()
                    onMoveOrder(-1)
                }
            )
        }
        if (index < totalCount - 1) {
            DropdownMenuItem(
                text = { Text("向后移动一页") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                onClick = {
                    onDismiss()
                    onMoveOrder(1)
                }
            )
        }
        if (canMoveToOtherJournal) {
            DropdownMenuItem(
                text = { Text("移动到其他笔记本") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, null) },
                onClick = {
                    onDismiss()
                    onRequestCrossJournalMove()
                }
            )
        }
        DropdownMenuItem(
            text = { Text("删除此页", color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
            },
            onClick = {
                onDismiss()
                onDelete()
            }
        )
    }
}
