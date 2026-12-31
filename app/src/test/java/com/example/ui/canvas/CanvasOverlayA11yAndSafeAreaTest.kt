package com.example.ui.canvas

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.PageContent
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasOverlayA11yAndSafeAreaTest {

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

    private fun makePhoto(
        id: String,
        centerX: Float = 0.5f,
        centerY: Float = 0.5f,
        widthNorm: Float = 0.40f
    ) = CollagePhotoItem(
        id = id,
        filePath = "/tmp/nonexistent_$id.png",
        centerX = centerX,
        centerY = centerY,
        widthNorm = widthNorm,
        aspectRatio = 1.0f,
        rotationDeg = 0f,
        cropShape = "RECT"
    )

    // -------------------------------------------------------------------------
    // 1. 便签样式把手：点击切换、左右滑动、48dp 热区与无障碍自定义动作
    // -------------------------------------------------------------------------

    @Test
    fun inlineNoteStyleHandle_supportsTapSwipeAndCustomAccessibilityActionsWith48dpTarget() {
        var savedText: String? = null
        var savedStyle: NoteBlockStyle? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = CanvasTextNote(
                        id = "note_a11y_style",
                        text = "手帐标题测试",
                        x = 0.14f,
                        y = 0.25f,
                        blockStyle = NoteBlockStyle.BODY.name
                    ),
                    defaultColorArgb = 0xFF1F2329L,
                    colorOptions = listOf(0xFF1F2329L),
                    containerWidthPx = 1080f,
                    containerHeightPx = 1920f,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { text, _, _, _, _, blockStyle ->
                        savedText = text
                        savedStyle = blockStyle
                    },
                    onDelete = null
                )
            }
        }

        val handle = composeRule.onNodeWithTag("inline_note_style_swipe_handle")
        handle.assertIsDisplayed()

        // 1. 48dp minimum touch target & Button role
        val bounds = handle.getUnclippedBoundsInRoot()
        assertTrue("Expected handle width >= 48.dp, got ${bounds.right - bounds.left}", (bounds.right - bounds.left) >= 47.5.dp)
        assertTrue("Expected handle height >= 48.dp, got ${bounds.bottom - bounds.top}", (bounds.bottom - bounds.top) >= 47.5.dp)
        handle.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

        // 2. Tap cycles forward: BODY -> HEADING -> BULLET
        handle.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.HEADING, savedStyle)
        assertTrue("Text content must be preserved after style tap", savedText?.contains("手帐标题测试") == true)

        handle.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.BULLET, savedStyle)

        // 3. Horizontal left swipe cycles backward: BULLET -> HEADING
        handle.performTouchInput {
            swipeLeft(startX = centerX + 60f, endX = centerX - 160f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.HEADING, savedStyle)

        // 4. Horizontal right swipe cycles forward: HEADING -> BULLET
        handle.performTouchInput {
            swipeRight(startX = centerX - 60f, endX = centerX + 160f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.BULLET, savedStyle)

        // 5. Accessibility CustomActions (previous & next) cycle style properly
        val customActions = handle.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val prevAction = customActions.firstOrNull { it.label.contains("上一项") }
        val nextAction = customActions.firstOrNull { it.label.contains("下一项") }
        assertNotNull("Expected previous style custom accessibility action", prevAction)
        assertNotNull("Expected next style custom accessibility action", nextAction)

        // Trigger next action: BULLET -> CHECKLIST
        composeRule.runOnIdle { assertTrue(nextAction!!.action()) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.CHECKLIST, savedStyle)

        // Trigger previous action: CHECKLIST -> BULLET
        composeRule.runOnIdle { assertTrue(prevAction!!.action()) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.BULLET, savedStyle)
    }

    // -------------------------------------------------------------------------
    // 2. 照片编辑浮动胶囊动态安全区定位：纯几何边界 + 竖屏/横屏/展开收起工具托盘 UI 测试
    // -------------------------------------------------------------------------

    @Test
    fun computePhotoEditFloatingCapsulePosition_respectsCutoutsHighNavBarAndExpandedTray() {
        // Landscape screen with left/right display cutouts, status bar + top banner, and expanded tool tray
        val containerW = 2400f
        val containerH = 1080f
        val capsuleW = 600f
        val capsuleH = 144f
        val leftSafe = 120f
        val rightSafe = 136f
        val topSafe = 320f
        val bottomSafe = 360f
        val gap = 30f

        // Photo near top-left corner -> flips below photo and clamps X >= leftSafe
        val topLeftPos = computePhotoEditFloatingCapsulePosition(
            photoCenterXPx = 60f,
            photoTopPx = 100f,
            photoBottomPx = 380f,
            capsuleWidthPx = capsuleW,
            capsuleHeightPx = capsuleH,
            containerWidthPx = containerW,
            containerHeightPx = containerH,
            leftSafePx = leftSafe,
            rightSafePx = rightSafe,
            topSafePx = topSafe,
            bottomSafePx = bottomSafe,
            gapPx = gap
        )
        assertTrue("Expected x >= leftSafe ($leftSafe), got ${topLeftPos.x}", topLeftPos.x >= leftSafe.toInt())
        assertTrue("Expected y >= topSafe ($topSafe), got ${topLeftPos.y}", topLeftPos.y >= topSafe.toInt())
        assertTrue(
            "Expected bottom <= containerH - bottomSafe (${containerH - bottomSafe}), got ${topLeftPos.y + capsuleH}",
            topLeftPos.y + capsuleH <= containerH - bottomSafe + 1f
        )

        // Photo near bottom-right corner -> placed above photo and clamps X <= containerW - rightSafe - capsuleW
        val bottomRightPos = computePhotoEditFloatingCapsulePosition(
            photoCenterXPx = 2360f,
            photoTopPx = 760f,
            photoBottomPx = 1020f,
            capsuleWidthPx = capsuleW,
            capsuleHeightPx = capsuleH,
            containerWidthPx = containerW,
            containerHeightPx = containerH,
            leftSafePx = leftSafe,
            rightSafePx = rightSafe,
            topSafePx = topSafe,
            bottomSafePx = bottomSafe,
            gapPx = gap
        )
        assertTrue(
            "Expected right <= containerW - rightSafe (${containerW - rightSafe}), got ${bottomRightPos.x + capsuleW}",
            bottomRightPos.x + capsuleW <= containerW - rightSafe + 1f
        )
        assertTrue("Expected y >= topSafe ($topSafe), got ${bottomRightPos.y}", bottomRightPos.y >= topSafe.toInt())
        assertTrue(
            "Expected bottom <= containerH - bottomSafe (${containerH - bottomSafe}), got ${bottomRightPos.y + capsuleH}",
            bottomRightPos.y + capsuleH <= containerH - bottomSafe + 1f
        )
    }

    @Test
    fun photoEditFloatingCapsule_staysWithinDynamicSafeAreaForTopAndBottomPhotosAcrossTrayStates() {
        val topPhoto = makePhoto(id = "ph_top_edge", centerX = 0.5f, centerY = 0.08f, widthNorm = 0.35f)
        val bottomPhoto = makePhoto(id = "ph_bottom_edge", centerX = 0.5f, centerY = 0.92f, widthNorm = 0.35f)
        var content by mutableStateOf(PageContent(photos = listOf(topPhoto)))
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { false },
                    onRedo = { false },
                    onClearCanvas = {},
                    onSelectTool = {},
                    onToggleEraserSoftness = {},
                    onSelectColor = {},
                    onSelectPaletteIndex = {},
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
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

        // Enter photo edit mode
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // 1. Top-edge photo with expanded tray -> capsule must sit below photo_edit_banner and above physical_tool_tray_bar
        val bannerBounds = composeRule.onNodeWithTag("photo_edit_banner").getUnclippedBoundsInRoot()
        val expandedTrayBounds = composeRule.onNodeWithTag("physical_tool_tray_bar").getUnclippedBoundsInRoot()
        val topCapsuleBounds = composeRule.onNodeWithTag("photo_edit_capsule_ph_top_edge").getUnclippedBoundsInRoot()
        assertTrue(
            "Top-edge photo capsule top (${topCapsuleBounds.top}) must not overlap photo_edit_banner bottom (${bannerBounds.bottom})",
            topCapsuleBounds.top >= bannerBounds.bottom
        )
        assertTrue(
            "Top-edge photo capsule bottom (${topCapsuleBounds.bottom}) must stay above expanded tray (${expandedTrayBounds.top})",
            topCapsuleBounds.bottom <= expandedTrayBounds.top
        )

        // 2. Bottom-edge photo with expanded tray -> capsule must stay above expanded tray_bar
        content = PageContent(photos = listOf(bottomPhoto))
        composeRule.waitForIdle()
        val bottomExpandedCapsule = composeRule.onNodeWithTag("photo_edit_capsule_ph_bottom_edge").getUnclippedBoundsInRoot()
        assertTrue(
            "Bottom-edge photo capsule bottom (${bottomExpandedCapsule.bottom}) must not overlap expanded tray top (${expandedTrayBounds.top})",
            bottomExpandedCapsule.bottom <= expandedTrayBounds.top
        )
        assertTrue(
            "Bottom-edge photo capsule top (${bottomExpandedCapsule.top}) must stay below banner bottom (${bannerBounds.bottom})",
            bottomExpandedCapsule.top >= bannerBounds.bottom
        )

        // 3. Collapse tray -> capsule dynamically gains lower safe bound and stays clear of collapsed pill
        toolState = toolState.copy(trayExpanded = false)
        composeRule.waitForIdle()
        val collapsedTrayBounds = composeRule.onNodeWithTag("show_tray_button").getUnclippedBoundsInRoot()
        val bottomCollapsedCapsule = composeRule.onNodeWithTag("photo_edit_capsule_ph_bottom_edge").getUnclippedBoundsInRoot()
        assertTrue(
            "Bottom-edge photo capsule bottom (${bottomCollapsedCapsule.bottom}) must not overlap collapsed tray (${collapsedTrayBounds.top})",
            bottomCollapsedCapsule.bottom <= collapsedTrayBounds.top
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun photoEditFloatingCapsule_inLandscapeWithExpandedTray_avoidsBannerAndTrayOverlap() {
        val bottomPhoto = makePhoto(id = "ph_land_bottom", centerX = 0.5f, centerY = 0.90f, widthNorm = 0.25f)
        val content = PageContent(photos = listOf(bottomPhoto))
        val toolState = CanvasToolState(trayExpanded = true)

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { false },
                    onRedo = { false },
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

        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("photo_edit_banner").getUnclippedBoundsInRoot()
        val trayBounds = composeRule.onNodeWithTag("physical_tool_tray_bar").getUnclippedBoundsInRoot()
        val capsuleBounds = composeRule.onNodeWithTag("photo_edit_capsule_ph_land_bottom").getUnclippedBoundsInRoot()

        assertTrue(
            "Landscape capsule top (${capsuleBounds.top}) must not overlap photo_edit_banner (${bannerBounds.bottom})",
            capsuleBounds.top >= bannerBounds.bottom
        )
        assertTrue(
            "Landscape capsule bottom (${capsuleBounds.bottom}) must not overlap expanded tray (${trayBounds.top})",
            capsuleBounds.bottom <= trayBounds.top
        )
    }

    // -------------------------------------------------------------------------
    // 3. 统一 48dp 最小触控热区与无障碍按钮语义
    // -------------------------------------------------------------------------

    @Test
    fun canvasOverlayButtons_meet48dpTouchTargetAndHaveMergedButtonSemantics() {
        val photo = makePhoto(id = "ph_a11y_targets")
        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = PageContent(photos = listOf(photo)),
                    toolState = CanvasToolState(trayExpanded = false),
                    settings = StudioSettings(),
                    canUndo = false,
                    canRedo = false,
                    onBackToPages = {},
                    onFlipPage = {},
                    onStrokeCompleted = {},
                    onUndo = { false },
                    onRedo = { false },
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

        // 1. canvas_edit_photos_button: >= 48dp, Role.Button, merged contentDescription
        val editPhotosBtn = composeRule.onNodeWithTag("canvas_edit_photos_button")
        editPhotosBtn.assertIsDisplayed()
        val editPhotosBounds = editPhotosBtn.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected canvas_edit_photos_button width >= 48.dp, got ${editPhotosBounds.right - editPhotosBounds.left}",
            (editPhotosBounds.right - editPhotosBounds.left) >= 47.5.dp
        )
        assertTrue(
            "Expected canvas_edit_photos_button height >= 48.dp, got ${editPhotosBounds.bottom - editPhotosBounds.top}",
            (editPhotosBounds.bottom - editPhotosBounds.top) >= 47.5.dp
        )
        editPhotosBtn.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        editPhotosBtn.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("编辑照片")))

        // 2. Open loupe -> verify loupe_magnification_button >= 48dp, Role.Button, text & cycling
        composeRule.onNodeWithTag("canvas_loupe_toggle_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val magBtn = composeRule.onNodeWithTag("loupe_magnification_button")
        magBtn.assertIsDisplayed()
        magBtn.assertTextEquals("2.5×")
        val magBounds = magBtn.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected loupe_magnification_button width >= 48.dp, got ${magBounds.right - magBounds.left}",
            (magBounds.right - magBounds.left) >= 47.5.dp
        )
        assertTrue(
            "Expected loupe_magnification_button height >= 48.dp, got ${magBounds.bottom - magBounds.top}",
            (magBounds.bottom - magBounds.top) >= 47.5.dp
        )
        magBtn.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val magCd = magBtn.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].firstOrNull().orEmpty()
        assertTrue("Expected loupe magnification description to include 2.5×, got '$magCd'", magCd.contains("2.5×"))
        magBtn.performClick()
        composeRule.waitForIdle()
        magBtn.assertTextEquals("3×")

        // Close loupe and enter photo edit mode -> verify PhotoEditActionChip instances >= 48dp & Role.Button
        composeRule.onNodeWithTag("loupe_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_edit_photos_button").performClick()
        composeRule.waitForIdle()

        val chipSpecs = listOf(
            "photo_edit_fill_page_button" to "铺满页面",
            "photo_edit_fit_page_button" to "适应页面",
            "photo_edit_rotate_button" to "旋转 90°"
        )
        for ((tag, expectedLabel) in chipSpecs) {
            val chip = composeRule.onNodeWithTag(tag)
            chip.assertIsDisplayed()
            val chipBounds = chip.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag width >= 48.dp, got ${chipBounds.right - chipBounds.left}",
                (chipBounds.right - chipBounds.left) >= 47.5.dp
            )
            assertTrue(
                "Expected $tag height >= 48.dp, got ${chipBounds.bottom - chipBounds.top}",
                (chipBounds.bottom - chipBounds.top) >= 47.5.dp
            )
            chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val cdList = chip.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
            assertEquals("Expected single merged contentDescription for $tag", listOf(expectedLabel), cdList)
            assertFalse(
                "Icon must not duplicate contentDescription inside $tag",
                cdList.size > 1
            )
        }
    }

    // -------------------------------------------------------------------------
    // 4. 内联便签实测顶底安全区对齐、动态高度扣除与落点手柄无障碍语义
    // -------------------------------------------------------------------------

    @Test
    fun inlineNoteSafeAreaHelpers_reuseTopSafeAreaGuardJitterAndDeductMeasuredHeights() {
        // 1. Non-compact mode reuses browsing-mode measured noteTopSafeBottomPx
        assertEquals(
            248f,
            resolveInlineNoteEditorMinYPx(
                isCompactFocused = false,
                statusBarTopPx = 80f,
                noteTopSafeBottomPx = 248f,
                compactTopPaddingPx = 30f,
                defaultTopBarHeightPx = 192f,
                defaultMinTopPx = 228f
            ),
            0.01f
        )

        // 2. Compact landscape IME mode keeps compact top padding untouched
        assertEquals(
            110f,
            resolveInlineNoteEditorMinYPx(
                isCompactFocused = true,
                statusBarTopPx = 80f,
                noteTopSafeBottomPx = 248f,
                compactTopPaddingPx = 30f,
                defaultTopBarHeightPx = 192f,
                defaultMinTopPx = 228f
            ),
            0.01f
        )

        // 3. Fallback when noteTopSafeBottomPx is not provided (0f)
        assertEquals(
            272f,
            resolveInlineNoteEditorMinYPx(
                isCompactFocused = false,
                statusBarTopPx = 80f,
                noteTopSafeBottomPx = 0f,
                compactTopPaddingPx = 30f,
                defaultTopBarHeightPx = 192f,
                defaultMinTopPx = 228f
            ),
            0.01f
        )

        // 4. Jitter threshold guard prevents floating-point recomposition loops
        assertFalse(shouldUpdateMeasuredHeightPx(currentPx = 180f, measuredPx = 0f))
        assertFalse(shouldUpdateMeasuredHeightPx(currentPx = 180f, measuredPx = 180.4f))
        assertFalse(shouldUpdateMeasuredHeightPx(currentPx = 180f, measuredPx = 179.5f))
        assertTrue(shouldUpdateMeasuredHeightPx(currentPx = 180f, measuredPx = 181f))
        assertTrue(shouldUpdateMeasuredHeightPx(currentPx = 0f, measuredPx = 144f))

        // 5. Measured handle row + bottom formatting bar (with nav bar) deducted accurately
        val maxBlockPx = computeInlineNoteEditorMaxBlockHeightPx(
            availableHeightPx = 2200f,
            clampedYPx = 260,
            toolbarReservePx = 420f,
            handleRowReservePx = 184f,
            bottomClearancePx = 36f,
            minBlockHeightPx = 144f
        )
        assertEquals(1300f, maxBlockPx, 0.01f)
    }

    @Test
    fun topNoteEnteringEditMode_alignsVerticallyWithin1pxUnderLargeFontScale() {
        val topNote = CanvasTextNote(
            id = "note_top_safe_align",
            text = "顶部标题便签",
            x = 0.14f,
            y = 0.01f,
            blockStyle = NoteBlockStyle.HEADING.name
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.6f)
            ) {
                InkPaperTheme {
                    CanvasScreen(
                        page = null,
                        pageIndexLabel = "1 / 1",
                        content = PageContent(notes = listOf(topNote)),
                        toolState = CanvasToolState(trayExpanded = false),
                        settings = StudioSettings(),
                        canUndo = false,
                        canRedo = false,
                        onBackToPages = {},
                        onFlipPage = {},
                        onStrokeCompleted = {},
                        onUndo = { false },
                        onRedo = { false },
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
        }
        composeRule.waitForIdle()

        val browsingNoteNode = composeRule.onNodeWithTag("floating_text_note_${topNote.id}")
        browsingNoteNode.assertIsDisplayed()
        val browsingTopDp = browsingNoteNode.getUnclippedBoundsInRoot().top

        // Enter inline edit mode by tapping the browsing note
        browsingNoteNode.performClick()
        composeRule.waitForIdle()

        val editorColumnNode = composeRule.onNodeWithTag("inline_note_editor_column")
        editorColumnNode.assertIsDisplayed()
        val editingTopDp = editorColumnNode.getUnclippedBoundsInRoot().top
        val densityPx = composeRule.density.density
        val deltaPx = abs((editingTopDp - browsingTopDp).value * densityPx)

        assertTrue(
            "Expected top note vertical delta <= 1px between browsing ($browsingTopDp) and editing ($editingTopDp), got ${deltaPx}px",
            deltaPx <= 1.0f
        )
    }

    @Test
    fun inlineNoteEditor_largeFontAndExpandedSubTrays_neverOverlapBottomFormattingBar() {
        val longText = (1..28).joinToString("\n") { "第 $it 行长便签内容用于验证底部安全区不遮挡" }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.6f)
            ) {
                InkPaperTheme {
                    InlineCanvasTextNoteEditor(
                        initial = CanvasTextNote(
                            id = "note_long_bottom_safe",
                            text = longText,
                            x = 0.12f,
                            y = 0.18f,
                            blockStyle = NoteBlockStyle.BODY.name
                        ),
                        defaultColorArgb = 0xFF1F2329L,
                        colorOptions = listOf(0xFF1F2329L, 0xFFD45D44L, 0xFF3A7D44L),
                        containerWidthPx = 1233f,
                        containerHeightPx = 2673f,
                        viewportState = CanvasViewportState(),
                        noteTopSafeBottomPx = 264f,
                        onDismiss = {},
                        onSave = { _, _, _, _, _, _ -> },
                        onDelete = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        fun assertEditorClearsBottomBar(stage: String) {
            val handleRowBounds = composeRule.onNodeWithTag("inline_note_handle_row").getUnclippedBoundsInRoot()
            val editorBlockBounds = composeRule.onNodeWithTag("inline_note_editor_block").getUnclippedBoundsInRoot()
            val bottomBarBounds = composeRule.onNodeWithTag("inline_note_bottom_bar_container").getUnclippedBoundsInRoot()

            assertTrue(
                "[$stage] Handle row height (${handleRowBounds.bottom - handleRowBounds.top}) must be >= 48.dp",
                (handleRowBounds.bottom - handleRowBounds.top) >= 47.5.dp
            )
            assertTrue(
                "[$stage] Editor block top (${editorBlockBounds.top}) must sit below handle row bottom (${handleRowBounds.bottom})",
                editorBlockBounds.top >= handleRowBounds.bottom
            )
            assertTrue(
                "[$stage] Editor block bottom (${editorBlockBounds.bottom}) must stay strictly above bottom formatting bar top (${bottomBarBounds.top})",
                editorBlockBounds.bottom <= bottomBarBounds.top
            )
        }

        // 1. Sub-tray collapsed
        assertEditorClearsBottomBar("collapsed")

        // 2. Expand FONT sub-tray (contains font-scaled labelMedium chips)
        composeRule.onNodeWithTag("inline_note_font_toggle").performClick()
        composeRule.waitForIdle()
        assertEditorClearsBottomBar("font_tray_expanded")

        // 3. Expand SIZE sub-tray
        composeRule.onNodeWithTag("inline_note_size_toggle").performClick()
        composeRule.waitForIdle()
        assertEditorClearsBottomBar("size_tray_expanded")

        // 4. Expand COLOR sub-tray
        composeRule.onNodeWithTag("inline_note_color_toggle").performClick()
        composeRule.waitForIdle()
        assertEditorClearsBottomBar("color_tray_expanded")

        // 5. Collapse back to NONE
        composeRule.onNodeWithTag("inline_note_color_toggle").performClick()
        composeRule.waitForIdle()
        assertEditorClearsBottomBar("collapsed_again")
    }

    @Test
    fun inlineNoteAnchorDragHandle_hasFullAccessibilitySemanticsAndPreservesTapAndDrag() {
        var savedAnchorX: Float? = null
        var savedAnchorY: Float? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = CanvasTextNote(
                        id = "note_anchor_a11y",
                        text = "落点手柄无障碍测试",
                        x = 0.20f,
                        y = 0.24f,
                        blockStyle = NoteBlockStyle.BODY.name
                    ),
                    defaultColorArgb = 0xFF1F2329L,
                    colorOptions = listOf(0xFF1F2329L),
                    containerWidthPx = 1080f,
                    containerHeightPx = 1920f,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _ -> },
                    onDelete = null,
                    onSaveWithAnchor = { _, _, _, _, _, _, x, y ->
                        savedAnchorX = x
                        savedAnchorY = y
                    }
                )
            }
        }
        composeRule.waitForIdle()

        val anchorHandle = composeRule.onNodeWithTag("inline_note_anchor_drag_handle")
        anchorHandle.assertIsDisplayed()

        // 1. 48dp touch target, Button role, non-empty contentDescription, initial idle stateDescription
        val bounds = anchorHandle.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected anchor handle width >= 48.dp, got ${bounds.right - bounds.left}",
            (bounds.right - bounds.left) >= 47.5.dp
        )
        assertTrue(
            "Expected anchor handle height >= 48.dp, got ${bounds.bottom - bounds.top}",
            (bounds.bottom - bounds.top) >= 47.5.dp
        )
        anchorHandle.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        anchorHandle.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("调整便签落点")))
        anchorHandle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "画布选点模式未开启"))
        assertTrue(
            "Expected semantic OnClick action on inline_note_anchor_drag_handle",
            SemanticsActions.OnClick in anchorHandle.fetchSemanticsNode().config
        )

        // 2. Semantic click enters canvas anchor-pick mode and updates stateDescription
        anchorHandle.performClick()
        composeRule.waitForIdle()
        anchorHandle.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "画布选点模式已开启，轻点画布放置便签"
            )
        )

        // 3. Tapping backdrop while in pick mode places anchor and exits pick mode
        composeRule.onNodeWithTag("inline_note_backdrop").performTouchInput {
            click(Offset(width * 0.30f, height * 0.38f))
        }
        composeRule.waitForIdle()
        anchorHandle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "画布选点模式未开启"))

        // 4. Dragging handle repositions anchor without accidentally toggling pick mode on
        anchorHandle.performTouchInput {
            down(center)
            advanceEventTime(20L)
            moveBy(Offset(120f, 160f))
            advanceEventTime(20L)
            up()
        }
        composeRule.waitForIdle()
        anchorHandle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "画布选点模式未开启"))

        // 5. Direct TalkBack/semantic OnClick action toggles on and off cleanly
        val onClickAction = anchorHandle.fetchSemanticsNode().config[SemanticsActions.OnClick]
        composeRule.runOnIdle { assertTrue(onClickAction.action?.invoke() == true) }
        composeRule.waitForIdle()
        anchorHandle.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "画布选点模式已开启，轻点画布放置便签"
            )
        )
        anchorHandle.performClick()
        composeRule.waitForIdle()
        anchorHandle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "画布选点模式未开启"))

        // 6. Save and confirm anchor moved from initial (0.20, 0.24)
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertNotNull(savedAnchorX)
        assertNotNull(savedAnchorY)
        assertTrue("Expected repositioned anchorX > 0.30f, got $savedAnchorX", savedAnchorX!! > 0.30f)
        assertTrue("Expected repositioned anchorY > 0.35f, got $savedAnchorY", savedAnchorY!! > 0.35f)
    }
}
