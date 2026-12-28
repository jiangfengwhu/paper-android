package com.example.ui.space

import androidx.compose.ui.res.stringResource
import com.example.R

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import coil.compose.AsyncImage
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.PageSearchResult
import com.example.data.local.SeedContentFactory
import com.example.data.local.StudioSettings
import com.example.data.model.CoverCatalog
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StylusPreset
import com.example.engine.ExportEngine
import com.example.engine3d.CoverBitmapFactory
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkMuted
import com.example.ui.theme.PaperDockIconCharcoal
import com.example.ui.theme.PaperHudGlassActiveFill
import com.example.ui.theme.PaperHudGlassBorder
import com.example.ui.theme.PaperHudGlassFill
import com.example.ui.theme.PaperShelfBackdropBot
import com.example.ui.theme.PaperShelfBackdropMid
import com.example.ui.theme.PaperShelfBackdropTop
import com.example.ui.theme.PlusJakartaSansFont
import com.example.ui.theme.StudioCardSurface
import com.example.ui.theme.StudioTrayBorder
import com.example.ui.theme.TerracottaPrimary
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue
import kotlin.math.sign

/**
 * Tier 1: 1:1 Video-Faithful Paper Bookshelf (Space).
 * - Velvety slate-lavender gradient backdrop (#7D7B8F -> #717084 -> #67667B)
 * - Top-left vertical books icon + "Paper Studio", top-right 3 translucent frosted circles (Trash, Search, Menu)
 * - Focused notebook white Title + Open-Book Page Count cleanly floating ABOVE the carousel
 * - Elevated 3D horizontal carousel showing adjacent books left/right with wide cloth spines & focus badge
 * - Bottom centered 4 pure-white circular action buttons: [•••] [↑] [❐] [+]
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceScreen(
    journals: List<JournalEntity>,
    trashedJournals: List<JournalEntity>,
    journalPageCounts: Map<String, Int>,
    settings: StudioSettings,
    searchResults: List<PageSearchResult> = emptyList(),
    onSearchQueryChanged: (String) -> Unit = {},
    openProgress: Float = 0f,
    openingJournalId: String? = null,
    transparentBackground: Boolean = false,
    onOpenJournal: (String) -> Unit,
    onOpenPageDirect: (journalId: String, pageId: String) -> Unit,
    onCreateJournal: (title: String, coverType: String, coverValue: String, template: PaperTemplate) -> Unit,
    onUpdateJournal: (JournalEntity, String, String, String) -> Unit,
    onDuplicateJournal: (JournalEntity) -> Unit,
    onExportJournalPdf: (JournalEntity, twoPageSpread: Boolean) -> Unit,
    onMoveJournalOrder: (String, Int) -> Unit,
    onTrashJournal: (JournalEntity) -> Unit,
    onRestoreJournal: (JournalEntity) -> Unit,
    onPermanentDeleteJournal: (JournalEntity) -> Unit,
    onImportCustomCover: (Uri, (String) -> Unit) -> Unit,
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
    var showCreateSheet by remember { mutableStateOf(false) }
    var editingJournal by remember { mutableStateOf<JournalEntity?>(null) }
    var confirmingTrashJournal by remember { mutableStateOf<JournalEntity?>(null) }
    var exportingJournal by remember { mutableStateOf<JournalEntity?>(null) }
    var showTrashSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showJournalMenu by remember { mutableStateOf(false) }

    // 1:1 Video Baseline-Aligned Bookshelf Focus State:
    // Books open upright and aligned along the same bottom baseline, with the focused center
    // notebook rising taller (1.12x) and revealing its title, page count, and 4 white action circles.
    var isShelfEngaged by remember { mutableStateOf(true) }

    val pagerState = rememberPagerState(pageCount = { journals.size.coerceAtLeast(1) })
    val scope = rememberCoroutineScope()

    // Land directly on the iconic featured 2025 Red Apple notebook slot (or center book) on initial load
    var didInitialFocus by remember { mutableStateOf(false) }
    LaunchedEffect(journals) {
        if (!didInitialFocus && journals.isNotEmpty()) {
            val idx2025 = journals.indexOfFirst { it.id == SeedContentFactory.FEATURED_2025_JOURNAL_ID }
            if (idx2025 >= 0) {
                pagerState.scrollToPage(idx2025)
            }
            didInitialFocus = true
        }
    }

    LaunchedEffect(pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress && !isShelfEngaged) {
            isShelfEngaged = true
        }
    }

    LaunchedEffect(openingJournalId, openProgress > 0.02f) {
        if (openingJournalId != null) {
            isShelfEngaged = true
        }
        if (openingJournalId != null || openProgress > 0.02f) {
            showJournalMenu = false
        }
    }

    val engagedAnim by animateFloatAsState(
        targetValue = if (isShelfEngaged) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "shelfFocusLift"
    )

    val chromeFadeOut = (1f - openProgress * 2.2f).coerceIn(0f, 1f)
    val focusedJournal = journals.getOrNull(pagerState.currentPage.coerceIn(0, (journals.size - 1).coerceAtLeast(0)))
    val focusedPageCount = focusedJournal?.let { journalPageCounts[it.id] ?: 0 } ?: 0

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (transparentBackground) Modifier
                else Modifier.background(
                    Brush.verticalGradient(
                        colors = listOf(PaperShelfBackdropTop, PaperShelfBackdropMid, PaperShelfBackdropBot)
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1:1 Video Top Chrome: Top-left vertical books icon + "Paper Studio", Top-right 3 dark frosted circles
            Row(
                modifier = Modifier
                    .widthIn(max = 1100.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .graphicsLayer { alpha = chromeFadeOut },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(start = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.LibraryBooks,
                        contentDescription = stringResource(R.string.space_subtitle),
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(19.dp)
                    )
                    Text(
                        text = stringResource(R.string.app_name),
                        fontFamily = PlusJakartaSansFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp,
                        letterSpacing = 0.2.sp,
                        color = Color.White.copy(alpha = 0.92f)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Circle 1: 30-day Recycle Bin (with count badge when non-empty)
                    IconButton(
                        onClick = { showTrashSheet = true },
                        modifier = Modifier.testTag("space_trash_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (trashedJournals.isNotEmpty()) {
                                    Badge(containerColor = TerracottaPrimary) {
                                        Text("${trashedJournals.size}")
                                    }
                                }
                            }
                        ) {
                            FrostedTopCircle(
                                icon = Icons.Outlined.DeleteSweep,
                                contentDescription = stringResource(R.string.action_recycle_bin)
                            )
                        }
                    }

                    // Circle 2: Real Global Search
                    IconButton(
                        onClick = { showSearchDialog = true },
                        modifier = Modifier.testTag("space_search_button")
                    ) {
                        FrostedTopCircle(
                            icon = Icons.Rounded.Search,
                            contentDescription = "搜索笔记本与画页"
                        )
                    }

                    // Circle 3: Hamburger Menu (Stylus, Gestures, .inkpaper Backup & WebDAV)
                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.testTag("space_settings_button")
                    ) {
                        FrostedTopCircle(
                            icon = Icons.Rounded.Menu,
                            contentDescription = stringResource(R.string.action_settings_backup)
                        )
                    }
                }
            }

            // 1:1 Video Focused Journal Header ABOVE the carousel
            Spacer(modifier = Modifier.height(6.dp))
            AnimatedContent(
                targetState = focusedJournal?.let { it.title to focusedPageCount },
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "focusedJournalHeader",
                modifier = Modifier.graphicsLayer {
                    alpha = engagedAnim * chromeFadeOut
                    translationY = (1f - engagedAnim) * -14f
                }
            ) { info ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Text(
                        text = info?.first ?: "我的书架",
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
                            text = "${info?.second ?: 0} 页",
                            fontFamily = PlusJakartaSansFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.80f)
                        )
                    }
                }
            }

            // Centerpiece 1:1 Baseline-Aligned Bookshelf Row
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val isWide = maxWidth >= 640.dp
                val bookWidth = if (isWide) {
                    (maxWidth * 0.25f).coerceIn(192.dp, 250.dp)
                } else {
                    (maxWidth * 0.54f).coerceIn(184.dp, 240.dp)
                }
                val horizontalPad = ((maxWidth - bookWidth) / 2f).coerceAtLeast(24.dp)

                if (journals.isNotEmpty()) {
                    HorizontalPager(
                        state = pagerState,
                        contentPadding = PaddingValues(horizontal = horizontalPad),
                        pageSpacing = if (isWide) 28.dp else 22.dp,
                        beyondViewportPageCount = 2,
                        userScrollEnabled = openProgress < 0.02f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bookshelf_pager")
                    ) { pageIdx ->
                        val journal = journals[pageIdx]
                        val pageOffset = ((pagerState.currentPage - pageIdx) + pagerState.currentPageOffsetFraction)
                        val absOffset = pageOffset.absoluteValue.coerceIn(0f, 1.5f)
                        val focusAmount = (1f - absOffset).coerceIn(0f, 1f)

                        // Exact 1:1 Baseline-Aligned Scaling:
                        // All books share the same bottom shelf line (TransformOrigin(0.5f, 1f));
                        // focused center book scales to 1.12x (rising taller at the top edge),
                        // while adjacent books rest compact at 0.89x along the exact same baseline!
                        val liftProgress = (engagedAnim * focusAmount).coerceIn(0f, 1f)
                        val scale = lerp(0.89f, 1.12f, liftProgress)

                        val isOpeningTarget = openingJournalId != null && journal.id == openingJournalId
                        val exitSlideX = if (!isOpeningTarget && openProgress > 0.001f) {
                            val dir = if (pageOffset >= 0f) -1f else 1f
                            dir * openProgress * 460f
                        } else 0f
                        val finalAlpha = when {
                            isOpeningTarget && openProgress > 0.005f -> 0f
                            !isOpeningTarget && openProgress > 0.001f -> (1f - openProgress * 2.1f).coerceIn(0f, 1f)
                            else -> lerp(0.93f, 1.0f, liftProgress)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 28.dp, bottom = 10.dp)
                                .graphicsLayer {
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1.0f)
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = exitSlideX
                                    alpha = finalAlpha
                                },
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            JournalCoverCard(
                                title = journal.title,
                                coverType = journal.coverType,
                                coverValue = journal.coverValue,
                                showFocusedBadge = liftProgress > 0.72f && openProgress < 0.02f,
                                modifier = Modifier
                                    .width(bookWidth)
                                    .clickable(enabled = openProgress < 0.02f) {
                                        if (pageIdx == pagerState.currentPage) {
                                            onOpenJournal(journal.id)
                                        } else {
                                            scope.launch { pagerState.animateScrollToPage(pageIdx) }
                                        }
                                    }
                                    .testTag("journal_cover_${journal.id}")
                            )
                        }
                    }
                }
            }

            // 1:1 Video Bottom Centered 4 Pure-White Circular Action Buttons (rise & fade in when book stands up!)
            Row(
                modifier = Modifier
                    .padding(bottom = 18.dp, top = 6.dp)
                    .graphicsLayer {
                        alpha = engagedAnim * chromeFadeOut
                        translationY = (1f - engagedAnim) * 48f
                    },
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Button 1: [•••] Focused journal options
                Box {
                    WhiteActionCircleButton(
                        icon = Icons.Rounded.MoreHoriz,
                        contentDescription = "笔记本更多操作",
                        testTag = "journal_edit_cover_button",
                        onClick = { if (focusedJournal != null) showJournalMenu = true }
                    )
                    if (focusedJournal != null) {
                        DropdownMenu(
                            expanded = showJournalMenu,
                            onDismissRequest = { showJournalMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("定制封面与重命名") },
                                leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                onClick = {
                                    showJournalMenu = false
                                    editingJournal = focusedJournal
                                }
                            )
                            if (pagerState.currentPage > 0) {
                                DropdownMenuItem(
                                    text = { Text("向左移动排序") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null) },
                                    onClick = {
                                        showJournalMenu = false
                                        val target = (pagerState.currentPage - 1).coerceAtLeast(0)
                                        onMoveJournalOrder(focusedJournal.id, -1)
                                        scope.launch { pagerState.animateScrollToPage(target) }
                                    }
                                )
                            }
                            if (pagerState.currentPage < journals.lastIndex) {
                                DropdownMenuItem(
                                    text = { Text("向右移动排序") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
                                    onClick = {
                                        showJournalMenu = false
                                        val target = (pagerState.currentPage + 1).coerceAtMost(journals.lastIndex)
                                        onMoveJournalOrder(focusedJournal.id, 1)
                                        scope.launch { pagerState.animateScrollToPage(target) }
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("移入回收站（保留 30 天）", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
                                },
                                onClick = {
                                    showJournalMenu = false
                                    confirmingTrashJournal = focusedJournal
                                }
                            )
                        }
                    }
                }

                // Button 2: [↑] Export Focused Journal PDF
                WhiteActionCircleButton(
                    icon = Icons.Outlined.IosShare,
                    contentDescription = stringResource(R.string.action_export_pdf),
                    testTag = "space_export_journal_button",
                    onClick = { if (focusedJournal != null) exportingJournal = focusedJournal }
                )

                // Button 3: [❐] Duplicate Focused Journal
                WhiteActionCircleButton(
                    icon = Icons.Outlined.ContentCopy,
                    contentDescription = "复制当前笔记本",
                    testTag = "space_duplicate_journal_button",
                    onClick = { if (focusedJournal != null) onDuplicateJournal(focusedJournal) }
                )

                // Button 4: [+] Create New Journal
                WhiteActionCircleButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.action_new_journal),
                    testTag = "space_new_journal_button",
                    onClick = { showCreateSheet = true }
                )
            }
        }
    }

    // Global Search Modal (searches across all journals and pages by title or note text)
    if (showSearchDialog) {
        GlobalSearchDialog(
            journals = journals,
            searchResults = searchResults,
            onSearchQueryChanged = onSearchQueryChanged,
            onDismiss = { showSearchDialog = false },
            onSelectJournal = { jId ->
                showSearchDialog = false
                onOpenJournal(jId)
            },
            onSelectPage = { jId, pId ->
                showSearchDialog = false
                onOpenPageDirect(jId, pId)
            }
        )
    }

    // Export Journal PDF Sheet
    exportingJournal?.let { target ->
        val count = journalPageCounts[target.id] ?: 0
        val exportPdfSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { exportingJournal = null },
            sheetState = exportPdfSheetState,
            containerColor = StudioCardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("导出整本高清 PDF", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
                Text("《${target.title}》 · 共 $count 页", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            exportingJournal = null
                            onExportJournalPdf(target, false)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                    ) {
                        Text("单页排版 PDF")
                    }
                    OutlinedButton(
                        onClick = {
                            exportingJournal = null
                            onExportJournalPdf(target, true)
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

    // Create / Edit Journal & Cover Studio Modal
    if (showCreateSheet || editingJournal != null) {
        val target = editingJournal
        JournalCoverStudioSheet(
            initialTitle = target?.title ?: "",
            initialCoverType = target?.coverType ?: "BUILTIN",
            initialCoverValue = target?.coverValue ?: CoverCatalog.builtInCovers.first().id,
            initialTemplate = target?.let { j ->
                PaperTemplate.entries.firstOrNull { it.name == j.defaultTemplate }
            } ?: PaperTemplate.CREAM_JOURNAL,
            isEditing = target != null,
            onDismiss = {
                showCreateSheet = false
                editingJournal = null
            },
            onImportCustomCover = onImportCustomCover,
            onConfirm = { title, coverType, coverValue, template ->
                if (target == null) {
                    onCreateJournal(title, coverType, coverValue, template)
                } else {
                    onUpdateJournal(target, title, coverType, coverValue)
                }
                showCreateSheet = false
                editingJournal = null
            }
        )
    }

    confirmingTrashJournal?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmingTrashJournal = null },
            containerColor = StudioCardSurface,
            title = { Text("移入回收站？", style = MaterialTheme.typography.headlineMedium) },
            text = {
                Text("《${target.title}》将被移入回收站并保留 30 天，期间可随时无损恢复，不会丢失任何画稿。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onTrashJournal(target)
                        confirmingTrashJournal = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("移入回收站")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingTrashJournal = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showTrashSheet) {
        val trashSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTrashSheet = false },
            sheetState = trashSheetState,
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
                Text("回收站（保留 30 天）", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)
                Text("误删的笔记本会安全留存于此，点击即可恢复原位", style = MaterialTheme.typography.bodyMedium, color = InkMuted)
                Spacer(modifier = Modifier.height(14.dp))

                if (trashedJournals.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Rounded.RestoreFromTrash,
                                contentDescription = null,
                                tint = InkMuted.copy(alpha = 0.45f),
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("回收站很干净，暂无已删笔记本", color = InkMuted)
                        }
                    }
                } else {
                    trashedJournals.forEach { trashed ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, StudioTrayBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(trashed.title, style = MaterialTheme.typography.titleMedium, color = InkCharcoal)
                                    Text("将在 30 天后自动清理", style = MaterialTheme.typography.labelMedium, color = InkMuted)
                                }
                                Row {
                                    TextButton(onClick = { onRestoreJournal(trashed) }) {
                                        Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("恢复")
                                    }
                                    TextButton(onClick = { onPermanentDeleteJournal(trashed) }) {
                                        Text("彻底删除", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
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
}

@Composable
internal fun FrostedTopCircle(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (active) PaperHudGlassActiveFill else PaperHudGlassFill)
            .border(
                width = 0.85.dp,
                color = if (active) Color.White.copy(alpha = 0.62f) else PaperHudGlassBorder,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = 0.95f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
internal fun DockCircleButton(
    contentDescription: String,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (enabled && isPressed) 0.91f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "dockButtonPressScale"
    )
    val effectiveElevation = when {
        !enabled -> 2.dp
        isPressed -> 5.dp
        else -> 10.dp
    }

    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = Color.White,
            shadowElevation = effectiveElevation,
            modifier = Modifier
                .size(46.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                    alpha = if (enabled) 1f else 0.42f
                }
                .shadow(
                    elevation = if (!enabled) 2.dp else if (isPressed) 4.dp else 10.dp,
                    shape = CircleShape,
                    ambientColor = Color(0x38101428),
                    spotColor = Color(0x52101428)
                )
        ) {
            Box(contentAlignment = Alignment.Center) {
                content()
            }
        }
    }
}

@Composable
internal fun WhiteActionCircleButton(
    icon: ImageVector,
    contentDescription: String,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    DockCircleButton(
        contentDescription = contentDescription,
        testTag = testTag,
        enabled = enabled,
        onClick = onClick
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = PaperDockIconCharcoal.copy(alpha = if (enabled) 1f else 0.55f),
            modifier = Modifier.size(21.dp)
        )
    }
}

internal fun buildHighlightedQueryText(
    source: String,
    query: String,
    highlightColor: Color = TerracottaPrimary
): AnnotatedString {
    val trimmed = query.trim()
    if (trimmed.isEmpty() || source.isEmpty()) return AnnotatedString(source)
    return buildAnnotatedString {
        var cursor = 0
        while (cursor < source.length) {
            val matchIndex = source.indexOf(trimmed, startIndex = cursor, ignoreCase = true)
            if (matchIndex < 0) {
                append(source.substring(cursor))
                break
            }
            if (matchIndex > cursor) {
                append(source.substring(cursor, matchIndex))
            }
            withStyle(
                SpanStyle(
                    color = highlightColor,
                    fontWeight = FontWeight.SemiBold,
                    background = highlightColor.copy(alpha = 0.14f)
                )
            ) {
                append(source.substring(matchIndex, matchIndex + trimmed.length))
            }
            cursor = matchIndex + trimmed.length
        }
    }
}

private const val GLOBAL_SEARCH_PAGE_BATCH_SIZE = 12

@Composable
internal fun GlobalSearchDialog(
    journals: List<JournalEntity>,
    searchResults: List<PageSearchResult>,
    onSearchQueryChanged: (String) -> Unit,
    onDismiss: () -> Unit,
    onSelectJournal: (String) -> Unit,
    onSelectPage: (journalId: String, pageId: String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val trimmed = query.trim()
    val journalById = remember(journals) { journals.associateBy { it.id } }
    var visiblePageCount by remember(trimmed) { mutableStateOf(GLOBAL_SEARCH_PAGE_BATCH_SIZE) }
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.48f).dp.coerceAtLeast(180.dp)

    LaunchedEffect(trimmed) {
        onSearchQueryChanged(trimmed)
    }

    DisposableEffect(Unit) {
        onDispose {
            onSearchQueryChanged("")
        }
    }

    val matchingJournals = remember(journals, trimmed) {
        if (trimmed.isEmpty()) journals
        else journals.filter { it.title.contains(trimmed, ignoreCase = true) }
    }
    val matchingPages = remember(searchResults, trimmed) {
        if (trimmed.isEmpty()) emptyList() else searchResults
    }
    val displayedPages = remember(matchingPages, visiblePageCount) {
        matchingPages.take(visiblePageCount)
    }
    val remainingPages = (matchingPages.size - displayedPages.size).coerceAtLeast(0)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioCardSurface,
        title = { Text("搜索笔记本与画页", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("输入笔记本名、画页标题或便签关键词…") },
                    singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { query = "" },
                                modifier = Modifier.testTag("global_search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "清空搜索关键词",
                                    tint = InkMuted
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("global_search_input")
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxListHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (matchingJournals.isNotEmpty()) {
                        Text(
                            text = if (trimmed.isEmpty()) {
                                "全部笔记本（${matchingJournals.size}）"
                            } else {
                                "笔记本（共 ${matchingJournals.size} 本）"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = InkMuted
                        )
                        matchingJournals.forEach { j ->
                            Surface(
                                onClick = { onSelectJournal(j.id) },
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, StudioTrayBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.LibraryBooks, null, tint = InkCharcoal, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = if (trimmed.isEmpty()) AnnotatedString(j.title) else buildHighlightedQueryText(j.title, trimmed),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = InkCharcoal
                                    )
                                }
                            }
                        }
                    }

                    if (matchingPages.isNotEmpty()) {
                        Text(
                            text = "匹配画页（共 ${matchingPages.size} 条）",
                            style = MaterialTheme.typography.labelLarge,
                            color = InkMuted,
                            modifier = Modifier.testTag("global_search_pages_header")
                        )
                        displayedPages.forEach { p ->
                            val parentTitle = journalById[p.journalId]?.title ?: "手帐"
                            Surface(
                                onClick = { onSelectPage(p.journalId, p.id) },
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, StudioTrayBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("global_search_page_item_${p.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = buildHighlightedQueryText(p.title, trimmed),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = InkCharcoal
                                    )
                                    Text(
                                        text = "$parentTitle · 第 ${p.pageIndex + 1} 页",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = InkMuted
                                    )
                                    if (!p.matchedNoteSnippet.isNullOrBlank()) {
                                        Text(
                                            text = buildHighlightedQueryText(p.matchedNoteSnippet, trimmed),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = InkCharcoal.copy(alpha = 0.86f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("global_search_snippet_${p.id}")
                                        )
                                    }
                                }
                            }
                        }
                        if (remainingPages > 0) {
                            OutlinedButton(
                                onClick = { visiblePageCount += GLOBAL_SEARCH_PAGE_BATCH_SIZE },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("global_search_show_more_button")
                            ) {
                                Text("展开更多（剩余 $remainingPages 条）")
                            }
                        }
                    }

                    if (matchingJournals.isEmpty() && matchingPages.isEmpty()) {
                        Text(
                            text = if (trimmed.isEmpty()) "暂无可搜索的笔记本" else "未找到与「$trimmed」匹配的内容",
                            color = InkMuted
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

private val coverStudioPageContentAdapter by lazy {
    Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
        .adapter(PageContent::class.java)
}

private const val PAGE_PICKER_THUMBNAIL_CACHE_SIZE = 24
private const val PAGE_PICKER_THUMBNAIL_WIDTH = 160
private const val PAGE_PICKER_THUMBNAIL_HEIGHT = 220

private val coverStudioPageThumbnailCache = LruCache<String, Bitmap>(PAGE_PICKER_THUMBNAIL_CACHE_SIZE)

private fun pagePickerThumbnailCacheKey(page: PageEntity): String = "${page.id}_${page.updatedAt}"

private fun paperFallbackBackgroundColor(templateName: String): Color {
    return when (PaperTemplate.fromNameOrDefault(templateName)) {
        PaperTemplate.CREAM_JOURNAL -> Color(0xFFFAF5EA)
        else -> Color(0xFFFCFBFA)
    }
}

private suspend fun defaultRenderCoverStudioPageThumbnail(
    context: Context,
    page: PageEntity
): Bitmap? {
    val cacheKey = pagePickerThumbnailCacheKey(page)
    coverStudioPageThumbnailCache.get(cacheKey)?.let { cached ->
        if (!cached.isRecycled) return cached
    }
    return withContext(Dispatchers.Default) {
        runCatching {
            val content = runCatching {
                coverStudioPageContentAdapter.fromJson(page.contentJson)
            }.getOrNull() ?: PageContent()
            val template = PaperTemplate.fromNameOrDefault(page.paperTemplate)
            val rendered = ExportEngine.renderPageToBitmap(
                context = context,
                content = content,
                template = template,
                grainEnabled = page.paperGrainEnabled,
                transparentBackground = false,
                width = PAGE_PICKER_THUMBNAIL_WIDTH,
                height = PAGE_PICKER_THUMBNAIL_HEIGHT
            )
            coverStudioPageThumbnailCache.put(cacheKey, rendered)
            rendered
        }.getOrNull()
    }
}

private enum class PageThumbnailLoadState {
    LOADING,
    READY,
    FAILED
}

@Composable
private fun CoverStudioPagePickerCard(
    page: PageEntity,
    isSelectingAsCover: Boolean,
    onClick: () -> Unit,
    pageThumbnailRenderer: suspend (Context, PageEntity) -> Bitmap?
) {
    val context = LocalContext.current
    val cacheKey = remember(page.id, page.updatedAt) { pagePickerThumbnailCacheKey(page) }
    var thumbnailBitmap by remember(cacheKey) { mutableStateOf<Bitmap?>(null) }
    var loadState by remember(cacheKey) { mutableStateOf(PageThumbnailLoadState.LOADING) }

    LaunchedEffect(cacheKey, pageThumbnailRenderer) {
        loadState = PageThumbnailLoadState.LOADING
        val bmp = try {
            pageThumbnailRenderer(context, page)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        if (bmp != null && !bmp.isRecycled) {
            thumbnailBitmap = bmp
            loadState = PageThumbnailLoadState.READY
        } else {
            thumbnailBitmap = null
            loadState = PageThumbnailLoadState.FAILED
        }
    }

    val paperBg = remember(page.paperTemplate) { paperFallbackBackgroundColor(page.paperTemplate) }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = paperBg,
        border = BorderStroke(1.dp, StudioTrayBorder),
        modifier = Modifier
            .width(80.dp)
            .height(104.dp)
            .testTag("cover_studio_page_item_${page.id}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val readyBmp = thumbnailBitmap
            when {
                loadState == PageThumbnailLoadState.READY && readyBmp != null && !readyBmp.isRecycled -> {
                    Image(
                        bitmap = readyBmp.asImageBitmap(),
                        contentDescription = page.title.ifBlank { "第 ${page.pageIndex + 1} 页" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("cover_studio_page_thumb_${page.id}")
                    )
                }
                loadState == PageThumbnailLoadState.LOADING -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(paperBg)
                            .testTag("cover_studio_page_loading_${page.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = TerracottaPrimary.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(paperBg)
                            .padding(horizontal = 6.dp, vertical = 8.dp)
                            .testTag("cover_studio_page_fallback_${page.id}"),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = page.title.ifBlank { "画页 ${page.pageIndex + 1}" },
                            style = MaterialTheme.typography.labelSmall,
                            color = InkCharcoal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Compact bottom page number badge
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.46f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "第 ${page.pageIndex + 1} 页",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isSelectingAsCover) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = TerracottaPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(14.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JournalCoverStudioSheet(
    initialTitle: String,
    initialCoverType: String,
    initialCoverValue: String,
    initialTemplate: PaperTemplate,
    isEditing: Boolean,
    onDismiss: () -> Unit,
    onImportCustomCover: (Uri, (String) -> Unit) -> Unit,
    onConfirm: (String, String, String, PaperTemplate) -> Unit,
    journalPages: List<PageEntity> = emptyList(),
    onSelectPageAsCover: ((PageEntity, (String?) -> Unit) -> Unit)? = null,
    pageThumbnailRenderer: suspend (Context, PageEntity) -> Bitmap? = { ctx, page ->
        defaultRenderCoverStudioPageThumbnail(ctx, page)
    },
    coverPreviewRenderer: suspend (Context, JournalEntity) -> Bitmap = { ctx, journal ->
        withContext(Dispatchers.IO) {
            CoverBitmapFactory.renderJournalCover(
                context = ctx,
                journal = journal,
                width = 256,
                height = 350
            )
        }
    }
) {
    val context = LocalContext.current
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var coverType by remember(initialCoverType) { mutableStateOf(initialCoverType) }
    var coverValue by remember(initialCoverValue) { mutableStateOf(initialCoverValue) }
    var template by remember(initialTemplate) { mutableStateOf(initialTemplate) }
    var renderingPageCoverId by remember { mutableStateOf<String?>(null) }
    var selectionRequestId by remember { mutableStateOf(0L) }
    var resolvedSpineColor by remember {
        mutableStateOf(Color(CoverBitmapFactory.FALLBACK_CUSTOM_SPINE_COLOR))
    }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var lastRenderedCoverKey by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(coverType, coverValue) {
        val spineArgb = withContext(Dispatchers.IO) {
            CoverBitmapFactory.resolveSpineColorForCover(coverType, coverValue)
        }
        resolvedSpineColor = Color(spineArgb)
    }

    // Render WYSIWYG 3D-consistent cover preview bitmap asynchronously with title-input debounce.
    // Do NOT synchronously recycle bitmaps already bound to Compose state (previewBitmap):
    // RenderThread draws ImageBitmap asynchronously, and Android 8+ NativeAllocationRegistry
    // safely reclaims pixel memory via GC once RenderThread releases its reference.
    LaunchedEffect(coverType, coverValue, title) {
        val currentCoverKey = coverType to coverValue
        if (lastRenderedCoverKey == currentCoverKey && previewBitmap != null) {
            delay(120L)
        }
        val previewJournal = JournalEntity(
            id = "cover_studio_preview",
            title = title.ifBlank { "未命名手帐" },
            coverType = coverType,
            coverValue = coverValue,
            defaultTemplate = template.name,
            sortOrder = 0,
            createdAt = 0L,
            updatedAt = 0L
        )
        val rendered = coverPreviewRenderer(context, previewJournal)
        if (isActive) {
            lastRenderedCoverKey = currentCoverKey
            previewBitmap = rendered
        } else if (!rendered.isRecycled) {
            rendered.recycle()
        }
    }

    val coverPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val requestId = ++selectionRequestId
            onImportCustomCover(uri) { savedPath ->
                if (requestId == selectionRequestId && savedPath.isNotBlank()) {
                    coverType = "CUSTOM_PHOTO"
                    coverValue = savedPath
                }
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioCardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = if (isEditing) "定制封面与名称" else "新建物理笔记本",
                style = MaterialTheme.typography.headlineMedium,
                color = InkCharcoal
            )
            Spacer(modifier = Modifier.height(12.dp))

            // Live 2D Cover Preview Card (synced with 3D cover + coordinated cloth spine)
            val isCustomCover = coverType == "CUSTOM_PHOTO"
            val builtInCover = remember(coverValue) { CoverCatalog.findById(coverValue) }
            val customCoverFile = remember(coverType, coverValue) {
                if (coverType == "CUSTOM_PHOTO" && coverValue.isNotBlank()) {
                    File(coverValue).takeIf { it.exists() && it.length() > 0L }
                } else {
                    null
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(
                        topStart = 4.dp,
                        bottomStart = 4.dp,
                        topEnd = 12.dp,
                        bottomEnd = 12.dp
                    ),
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, StudioTrayBorder),
                    modifier = Modifier
                        .width(104.dp)
                        .height(142.dp)
                        .testTag("cover_studio_preview_card")
                ) {
                    val activePreviewBmp = previewBitmap
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (isCustomCover) Color(0xFF3E3B39) else builtInCover.primaryColor
                            )
                    ) {
                        if (activePreviewBmp != null && !activePreviewBmp.isRecycled) {
                            Image(
                                bitmap = activePreviewBmp.asImageBitmap(),
                                contentDescription = if (isCustomCover) "自定义封面预览" else builtInCover.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("cover_studio_preview_bitmap")
                            )
                            // Preserve spine semantics overlay aligned with CoverBitmapFactory spine width (~9.5%)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .width(10.dp)
                                    .fillMaxHeight()
                                    .testTag("cover_studio_preview_spine")
                            )
                        } else {
                            // Lightweight instant placeholder before first async render completes
                            Row(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .width(10.dp)
                                        .fillMaxHeight()
                                        .background(resolvedSpineColor)
                                        .testTag("cover_studio_preview_spine")
                                )
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight()
                                        .background(Color.Black.copy(alpha = 0.22f))
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(
                                            if (isCustomCover) Color(0xFF3E3B39) else builtInCover.primaryColor
                                        )
                                ) {
                                    when {
                                        isCustomCover && customCoverFile != null -> {
                                            AsyncImage(
                                                model = customCoverFile,
                                                contentDescription = "自定义封面预览",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                        !isCustomCover && builtInCover.drawableRes != null -> {
                                            AsyncImage(
                                                model = builtInCover.drawableRes,
                                                contentDescription = builtInCover.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title.ifBlank { "未命名手帐" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = InkCharcoal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isCustomCover) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = TerracottaPrimary.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, TerracottaPrimary.copy(alpha = 0.5f)),
                            modifier = Modifier.testTag("cover_studio_custom_selected_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = TerracottaPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "已选自定义封面",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TerracottaPrimary
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "内置封面：${builtInCover.title}",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkMuted
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(resolvedSpineColor)
                                .border(0.75.dp, StudioTrayBorder, CircleShape)
                        )
                        Text(
                            text = "书脊自动配色 · ${template.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = InkMuted
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("笔记本名称") },
                placeholder = { Text("例如：2026 / 京都手帐 / 灵感随笔") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("journal_title_input")
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Default Paper Template Selector (all 6 templates)
            Text("默认纸张模板", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PaperTemplate.entries.forEach { tmpl ->
                    val selected = template == tmpl
                    Surface(
                        onClick = { template = tmpl },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) TerracottaPrimary else StudioTrayBorder
                        ),
                        modifier = Modifier.testTag("cover_studio_template_${tmpl.name}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tmpl.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) TerracottaPrimary else InkCharcoal
                            )
                            Text(
                                text = tmpl.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = InkMuted
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("精选内置封面", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                TextButton(
                    onClick = {
                        coverPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.testTag("cover_studio_pick_album_button")
                ) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("从相册自定义")
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
            ) {
                items(CoverCatalog.builtInCovers, key = { it.id }) { cover ->
                    val selected = coverType == "BUILTIN" && coverValue == cover.id
                    Box(
                        modifier = Modifier
                            .height(86.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(cover.primaryColor)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) TerracottaPrimary else StudioTrayBorder,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                selectionRequestId++
                                coverType = "BUILTIN"
                                coverValue = cover.id
                            }
                            .testTag("cover_studio_builtin_${cover.id}")
                    ) {
                        if (cover.drawableRes != null) {
                            AsyncImage(
                                model = cover.drawableRes,
                                contentDescription = cover.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            var clothThumb by remember(cover.id) { mutableStateOf<Bitmap?>(null) }
                            LaunchedEffect(cover.id) {
                                clothThumb = withContext(Dispatchers.Default) {
                                    CoverBitmapFactory.renderBuiltInCoverThumbnail(
                                        context = context,
                                        builtIn = cover,
                                        width = 144,
                                        height = 196,
                                        includeTitle = false
                                    )
                                }
                            }
                            val readyClothThumb = clothThumb
                            if (readyClothThumb != null && !readyClothThumb.isRecycled) {
                                Image(
                                    bitmap = readyClothThumb.asImageBitmap(),
                                    contentDescription = cover.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("cover_studio_builtin_cloth_thumb_${cover.id}")
                                )
                            } else {
                                // Instant fallback strip while procedural cloth thumbnail renders
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(8.dp)
                                        .background(cover.spineColor)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.45f))
                                .padding(vertical = 3.dp, horizontal = 4.dp)
                        ) {
                            Text(
                                text = cover.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Pick any existing page of this journal as cover when editing
            if (isEditing && journalPages.isNotEmpty() && onSelectPageAsCover != null) {
                Spacer(modifier = Modifier.height(14.dp))
                Text("从画页选择", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cover_studio_page_picker_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    lazyItems(
                        items = journalPages,
                        key = { "${it.id}_${it.updatedAt}" }
                    ) { page ->
                        val isRendering = renderingPageCoverId == page.id
                        CoverStudioPagePickerCard(
                            page = page,
                            isSelectingAsCover = isRendering,
                            onClick = {
                                if (renderingPageCoverId == null) {
                                    val requestId = ++selectionRequestId
                                    renderingPageCoverId = page.id
                                    onSelectPageAsCover(page) { savedPath ->
                                        if (renderingPageCoverId == page.id) {
                                            renderingPageCoverId = null
                                        }
                                        if (requestId == selectionRequestId && !savedPath.isNullOrBlank()) {
                                            coverType = "CUSTOM_PHOTO"
                                            coverValue = savedPath
                                        }
                                    }
                                }
                            },
                            pageThumbnailRenderer = pageThumbnailRenderer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = {
                    onConfirm(title.ifBlank { "未命名手帐" }, coverType, coverValue, template)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("journal_confirm_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
            ) {
                Text(if (isEditing) "保存修改" else "创建并翻开", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private enum class StudioSettingsTab(val label: String, val testTag: String) {
    STYLUS("手写笔与手势", "settings_tab_stylus"),
    BACKUP("备份与同步", "settings_tab_backup")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioSettingsSheet(
    settings: StudioSettings,
    onDismiss: () -> Unit,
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
    var selectedTab by remember { mutableStateOf(StudioSettingsTab.STYLUS) }
    var webDavExpanded by remember { mutableStateOf(settings.webDavUrl.isNotBlank()) }
    var webDavUrl by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var webDavUser by remember(settings.webDavUser) { mutableStateOf(settings.webDavUser) }
    var webDavPass by remember(settings.webDavPass) { mutableStateOf(settings.webDavPass) }
    var webDavPassVisible by remember { mutableStateOf(false) }

    val lastSyncLabel = remember(settings.lastWebDavSyncAt) {
        if (settings.lastWebDavSyncAt > 0L) {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            "上次同步：${fmt.format(java.util.Date(settings.lastWebDavSyncAt))}"
        } else {
            "上次同步：尚未同步"
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioCardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("工作室设置", style = MaterialTheme.typography.headlineMedium, color = InkCharcoal)

            // Two-segment switcher: Stylus & Gestures (default) vs Backup & Sync
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.White,
                border = BorderStroke(1.dp, StudioTrayBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StudioSettingsTab.entries.forEach { tab ->
                        val active = selectedTab == tab
                        Surface(
                            onClick = { selectedTab = tab },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) InkCharcoal else Color.Transparent,
                            modifier = Modifier
                                .weight(1f)
                                .testTag(tab.testTag)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) Color.White else InkMuted
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    StudioSettingsTab.STYLUS -> {
                        SettingSwitchRow(
                            title = "手写笔${stringResource(R.string.action_palm_rejection)}",
                            subtitle = "开启后手写笔专注绘制，手指负责缩放平移与涂抹",
                            checked = settings.palmRejectionEnabled,
                            onCheckedChange = onTogglePalmRejection
                        )
                        SettingSwitchRow(
                            title = stringResource(R.string.setting_rewind_gesture),
                            subtitle = "双指逆时针旋转连续撤回，顺时针连续恢复",
                            checked = settings.rewindGestureEnabled,
                            onCheckedChange = onToggleRewind
                        )
                        SettingSwitchRow(
                            title = "智能图形规整（停顿 0.4s）",
                            subtitle = "画完直线、圆、矩形或箭头后停顿自动平滑校正",
                            checked = settings.smartShapeEnabled,
                            onCheckedChange = onToggleSmartShape
                        )
                        SettingSwitchRow(
                            title = "手写笔侧键临时切橡皮擦",
                            subtitle = "按住 S-Pen / M-Pencil 侧键即刻擦除",
                            checked = settings.stylusBarrelEraser,
                            onCheckedChange = onToggleBarrelEraser
                        )

                        Text("主流安卓手写笔压感曲线调校", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            StylusPreset.entries.forEach { preset ->
                                val selected = preset == settings.stylusPreset
                                Surface(
                                    onClick = { onSelectStylusPreset(preset) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) TerracottaPrimary.copy(alpha = 0.12f) else Color.White,
                                    border = BorderStroke(
                                        width = if (selected) 1.8.dp else 1.dp,
                                        color = if (selected) TerracottaPrimary else StudioTrayBorder
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = InkCharcoal,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }

                    StudioSettingsTab.BACKUP -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, StudioTrayBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("本地 .inkpaper 整库备份", style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
                                Text(
                                    text = "将所有笔记本、画页与拼贴照片打包为单个本地文件，随时离线迁移或恢复。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkMuted
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = onTriggerBackupExport,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = InkCharcoal)
                                    ) {
                                        Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("导出备份包")
                                    }
                                    OutlinedButton(
                                        onClick = onTriggerBackupImport,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("导入恢复")
                                    }
                                }
                            }
                        }

                        // Collapsible WebDAV Private Cloud Sync card
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, StudioTrayBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { webDavExpanded = !webDavExpanded }
                                        .padding(14.dp)
                                        .testTag("settings_webdav_toggle"),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "WebDAV 私有云同步（坚果云 / NAS）",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = InkCharcoal
                                        )
                                        Text(
                                            text = lastSyncLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkMuted
                                        )
                                    }
                                    Icon(
                                        imageVector = if (webDavExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = if (webDavExpanded) "收起 WebDAV 配置" else "展开 WebDAV 配置",
                                        tint = InkMuted
                                    )
                                }

                                AnimatedVisibility(visible = webDavExpanded) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = webDavUrl,
                                            onValueChange = { webDavUrl = it },
                                            label = { Text("WebDAV 目录地址") },
                                            placeholder = { Text("https://dav.jianguoyun.com/dav/InkPaper/") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("settings_webdav_url_input")
                                        )
                                        Text(
                                            text = "公网网盘（如坚果云）请使用 https://；局域网 NAS（如 192.168.x.x、10.x.x.x、.local）支持 http://。请先在远端创建目标目录。",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = InkMuted,
                                            modifier = Modifier.testTag("settings_webdav_url_hint")
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(
                                                value = webDavUser,
                                                onValueChange = { webDavUser = it },
                                                label = { Text("账号") },
                                                singleLine = true,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("settings_webdav_user_input")
                                            )
                                            OutlinedTextField(
                                                value = webDavPass,
                                                onValueChange = { webDavPass = it },
                                                label = { Text("应用密码") },
                                                singleLine = true,
                                                visualTransformation = if (webDavPassVisible) {
                                                    VisualTransformation.None
                                                } else {
                                                    PasswordVisualTransformation()
                                                },
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Password
                                                ),
                                                trailingIcon = {
                                                    IconButton(
                                                        onClick = { webDavPassVisible = !webDavPassVisible },
                                                        modifier = Modifier.testTag("settings_webdav_password_visibility_toggle")
                                                    ) {
                                                        Icon(
                                                            imageVector = if (webDavPassVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                                            contentDescription = if (webDavPassVisible) "隐藏密码" else "显示密码"
                                                        )
                                                    }
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("settings_webdav_password_input")
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onTestWebDav(webDavUrl, webDavUser, webDavPass) },
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Text("测试连接并加密保存凭据")
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { onUploadWebDav(webDavUrl, webDavUser, webDavPass) },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("上传同步")
                                            }
                                            OutlinedButton(
                                                onClick = { onDownloadWebDav(webDavUrl, webDavUser, webDavPass) },
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("拉取恢复")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = InkCharcoal)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = InkMuted)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
