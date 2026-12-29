package com.example.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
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
}
