package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.local.JournalEntity
import com.example.data.local.PageEntity
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.engine3d.SceneMode
import com.example.ui.CanvasToolState
import com.example.ui.PagesHudOverlay
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-420dpi")
class Android15LayoutPolishTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun computeCanvasNoteTopSafeOffsetsPx_shiftsTopShowcaseClusterBelowTopBarAndPreservesSpacing() {
        val notes = listOf(
            CanvasTextNote(id = "p3_tag", text = "03 / 08 · 盛夏", x = 0.08f, y = 0.075f),
            CanvasTextNote(id = "p3_title", text = "夏 · 山海与远行", x = 0.08f, y = 0.130f),
            CanvasTextNote(id = "p3_subtitle", text = "穿过海岸的风，把盛夏装进行囊", x = 0.08f, y = 0.245f),
            CanvasTextNote(id = "p3_footer", text = "底部批注", x = 0.08f, y = 0.78f)
        )
        val containerHeightPx = 2400f
        val topBarSafeBottomPx = 315f
        val bottomSafeLimitPx = 2000f

        val offsets = computeCanvasNoteTopSafeOffsetsPx(
            notes = notes,
            containerHeightPx = containerHeightPx,
            viewScale = 1f,
            viewOffsetY = 0f,
            topBarSafeBottomPx = topBarSafeBottomPx,
            bottomSafeLimitPx = bottomSafeLimitPx
        )

        val expectedShift = topBarSafeBottomPx - 0.075f * containerHeightPx // 315 - 180 = 135
        assertEquals(expectedShift, offsets["p3_tag"] ?: 0f, 0.5f)
        assertEquals(expectedShift, offsets["p3_title"] ?: 0f, 0.5f)
        assertEquals(expectedShift, offsets["p3_subtitle"] ?: 0f, 0.5f)
        assertEquals("Bottom note outside top header cluster should not be shifted", 0f, offsets["p3_footer"] ?: 0f, 0.01f)

        // Zoomed or panned viewport must return zero safe offset so canvas zoom/pan & WYSIWYG are untouched
        val zoomedOffsets = computeCanvasNoteTopSafeOffsetsPx(
            notes = notes,
            containerHeightPx = containerHeightPx,
            viewScale = 1.5f,
            viewOffsetY = 0f,
            topBarSafeBottomPx = topBarSafeBottomPx,
            bottomSafeLimitPx = bottomSafeLimitPx
        )
        assertTrue("Zoomed viewport should not apply top safe offset", zoomedOffsets.isEmpty())
    }

    @Test
    fun canvasScreen_topShowcaseNoteClearsTopBarPills_andEditingNoteHidesTopBar() {
        val summerNotes = listOf(
            CanvasTextNote(
                id = "p3_tag",
                text = "03 / 08 · 盛夏",
                x = 0.08f,
                y = 0.075f,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "p3_title",
                text = "夏 · 山海与远行",
                x = 0.08f,
                y = 0.130f,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 25f
            )
        )
        val photo = CollagePhotoItem(
            id = "p3_full_photo",
            filePath = "/tmp/nonexistent.jpg",
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = 1f,
            aspectRatio = 0.6f
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "3 / 8",
                    content = PageContent(photos = listOf(photo), notes = summerNotes),
                    toolState = CanvasToolState(trayExpanded = true),
                    settings = StudioSettings(),
                    canUndo = true,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { true },
                    onRedo = { true },
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = {},
                    onToggleSpreadMode = {},
                    onSetDrawingActive = {},
                    onSetColorMixerVisible = {},
                    onSaveFavoriteColor = {},
                    onSmartShapeBanner = {},
                    onRewindDelta = {},
                    onLassoSelectionChanged = {},
                    onLassoTransformCommitted = { _, _, _, _, _, _, _, _ -> },
                    onDuplicateLasso = {},
                    onDeleteLasso = {},
                    onTogglePalmRejection = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageBackgroundTint = {},
                    onAddCollagePhoto = {},
                    onUpdateCollagePhoto = {},
                    onDeleteCollagePhoto = {},
                    onSaveTextNote = { _, _, _, _, _, _ -> },
                    onMoveTextNote = { _, _, _ -> },
                    onDeleteTextNote = {},
                    onExportImage = { _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        val backBounds = composeRule.onNodeWithTag("canvas_back_button").getUnclippedBoundsInRoot()
        val editPhotosBounds = composeRule.onNodeWithTag("canvas_edit_photos_button").getUnclippedBoundsInRoot()
        val tagNoteBounds = composeRule.onNodeWithTag("floating_text_note_p3_tag").getUnclippedBoundsInRoot()
        val titleNoteBounds = composeRule.onNodeWithTag("floating_text_note_p3_title").getUnclippedBoundsInRoot()

        val topBarBottom = maxOf(backBounds.bottom, editPhotosBounds.bottom)
        assertTrue(
            "Top showcase note (${tagNoteBounds.top}) must sit below CanvasTopBar ($topBarBottom)",
            tagNoteBounds.top >= topBarBottom
        )
        assertTrue(
            "Title note (${titleNoteBounds.top}) must remain below tag note (${tagNoteBounds.bottom}) without collision",
            titleNoteBounds.top >= tagNoteBounds.bottom
        )

        // Tapping the note opens inline editor and disables/hides CanvasTopBar controls to prevent overlapping chrome
        composeRule.onNodeWithTag("floating_text_note_p3_tag").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_back_button").assertIsNotEnabled()
    }

    @Test
    fun resolveInlineNoteFocusSurfaceColor_providesHighContrastOpaqueCardInCompactLandscapeMode() {
        assertTrue(
            isCompactLandscapeNoteEditing(
                maxWidthDp = 914.dp,
                maxHeightDp = 220.dp,
                containerWidthPx = 2400f,
                containerHeightPx = 1080f
            )
        )
        assertFalse(
            isCompactLandscapeNoteEditing(
                maxWidthDp = 411.dp,
                maxHeightDp = 620.dp,
                containerWidthPx = 1080f,
                containerHeightPx = 2400f
            )
        )

        // Portrait non-compact keeps transparent background untouched
        assertEquals(
            Color(0x00000000L),
            resolveInlineNoteFocusSurfaceColor(
                bgTintArgb = 0x00000000L,
                inkColorArgb = 0xFF1F1C19L,
                isCompactFocused = false
            )
        )

        // Compact landscape with dark ink -> opaque warm light surface
        val darkInkSurface = resolveInlineNoteFocusSurfaceColor(
            bgTintArgb = 0x00000000L,
            inkColorArgb = 0xFF1F1C19L,
            isCompactFocused = true
        )
        assertTrue("Expected opaque light focus surface for dark ink", darkInkSurface.alpha >= 0.9f && darkInkSurface.red > 0.8f)

        // Compact landscape with light ink -> opaque dark charcoal surface
        val lightInkSurface = resolveInlineNoteFocusSurfaceColor(
            bgTintArgb = 0x00000000L,
            inkColorArgb = 0xFFFFFDF8L,
            isCompactFocused = true
        )
        assertTrue("Expected opaque dark focus surface for light ink", lightInkSurface.alpha >= 0.9f && lightInkSurface.red < 0.25f)
        assertNotEquals(darkInkSurface, lightInkSurface)
    }

    @Test
    fun portraitInlineNoteToolbar_displaysEndScrollFadeWhenChipsOverflow() {
        composeRule.setContent {
            InkPaperTheme {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(520.dp)
                ) {
                    InlineCanvasTextNoteEditor(
                        initial = CanvasTextNote(
                            id = "portrait_fade_note",
                            text = "测试格式栏渐隐",
                            x = 0.12f,
                            y = 0.24f,
                            fontStyle = NoteFontStyle.SANS.name,
                            blockStyle = NoteBlockStyle.BODY.name
                        ),
                        defaultColorArgb = 0xFF1F1C19L,
                        colorOptions = listOf(0xFF1F1C19L, 0xFFD45D44L),
                        containerWidthPx = 1080f,
                        containerHeightPx = 2400f,
                        viewportState = CanvasViewportState(),
                        onDismiss = {},
                        onSave = { _, _, _, _, _, _ -> },
                        onDelete = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_toolbar").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_toolbar_scroll_fade_end").assertIsDisplayed()
    }

    @Test
    fun pagesHudOverlay_portraitAccordionGivesFullCenterWidthToTitleAndKeeps48dpTouchTargets() {
        val journal = JournalEntity(
            id = "j-showcase",
            title = "2026 年度总结",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        val pages = (0 until 8).map { idx ->
            PageEntity(
                id = "p-$idx",
                journalId = journal.id,
                pageIndex = idx,
                title = "第 ${idx + 1} 页",
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                updatedAt = 2000L + idx
            )
        }

        composeRule.setContent {
            InkPaperTheme {
                PagesHudOverlay(
                    hud = SceneHudSnapshot(
                        mode = SceneMode.FAN_SPREAD,
                        focusedJournalIndex = 0,
                        focusedJournalId = journal.id,
                        currentPageIndex = 2,
                        openProgress = 1f,
                        gridFanBlend = 0f,
                        canvasZoomProgress = 0f,
                        isMultiSelectMode = false
                    ),
                    journal = journal,
                    pages = pages,
                    allJournals = listOf(journal),
                    settings = StudioSettings(),
                    parsePageContent = { PageContent() },
                    onBackToShelf = {},
                    onToggleGridAndFan = {},
                    onSetMultiSelect = {},
                    onScrollToFanPage = {},
                    onOpenJournal = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreatePageAfter = { _, _ -> },
                    onCreatePageWithPhoto = {},
                    onCreatePageWithNote = { _, _ -> },
                    onDuplicatePage = {},
                    onDuplicatePages = {},
                    onDeletePage = {},
                    onDeletePages = {},
                    onReorderPage = { _, _ -> },
                    onMovePageToJournal = { _, _ -> },
                    onMovePagesToJournal = { _, _ -> },
                    onApplyTemplate = { _, _, _ -> },
                    onToggleGrain = { _, _ -> },
                    onSetPageTint = { _, _ -> },
                    onExportPageImage = { _, _, _ -> },
                    onExportPdf = { _, _ -> },
                    onReportSafeAreaRatios = { _, _ -> },
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("2026 年度总结").assertIsDisplayed()
        composeRule.onNodeWithText("第 3 / 8 页").assertIsDisplayed()

        val backBtn = composeRule.onNodeWithTag("pages_back_to_space_button").getUnclippedBoundsInRoot()
        val toggleBtn = composeRule.onNodeWithTag("pages_toggle_spread_button").getUnclippedBoundsInRoot()
        val searchBtn = composeRule.onNodeWithTag("pages_search_button").getUnclippedBoundsInRoot()
        val settingsBtn = composeRule.onNodeWithTag("pages_settings_button").getUnclippedBoundsInRoot()

        // All 4 top bar buttons maintain >= 48dp accessible touch targets
        listOf(backBtn, toggleBtn, searchBtn, settingsBtn).forEach { bounds ->
            assertTrue("Expected button width >= 48dp, got ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("Expected button height >= 48dp, got ${bounds.height}", bounds.height >= 48.dp)
        }

        // Available center slot between left & right clusters must easily exceed 180dp on 411dp portrait phone
        val availableCenterWidth = searchBtn.left - toggleBtn.right
        assertTrue(
            "Portrait accordion center title slot ($availableCenterWidth) should be >= 180dp so '2026 年度总结' does not truncate early",
            availableCenterWidth >= 180.dp
        )
    }

    @Test
    fun physicalToolTray_reservesBottomBreathingClearanceBelowInstruments() {
        composeRule.setContent {
            InkPaperTheme {
                PhysicalToolTray(
                    toolState = CanvasToolState(trayExpanded = true),
                    favoriteColors = emptyList(),
                    currentTemplate = PaperTemplate.PURE_WHITE,
                    grainEnabled = true,
                    pageBackgroundArgb = null,
                    pageIndexLabel = "1/4",
                    palmRejectionEnabled = false,
                    isEyedropperActive = false,
                    onToggleEyedropper = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onOpenColorMixer = {},
                    onSetTrayExpanded = {},
                    onPickPhoto = {},
                    onAddTextNote = {},
                    onOpenExport = {},
                    onTogglePalmRejection = {},
                    onToggleSpreadMode = {},
                    onFlipPage = {},
                    onClearCanvas = {},
                    onApplyTemplate = { _, _ -> },
                    onToggleGrain = {},
                    onSetPageTint = {}
                )
            }
        }

        composeRule.waitForIdle()
        val trayBounds = composeRule.onNodeWithTag("physical_tool_tray_bar").getUnclippedBoundsInRoot()
        val pencilBounds = composeRule.onNodeWithTag("tool_pencil").getUnclippedBoundsInRoot()

        val bottomClearance = trayBounds.bottom - pencilBounds.bottom
        assertTrue(
            "Expected bottom breathing clearance >= $TRAY_BOTTOM_BREATHING_PADDING_DP below pencil item, got $bottomClearance",
            bottomClearance >= TRAY_BOTTOM_BREATHING_PADDING_DP - 1.dp
        )
    }
}
