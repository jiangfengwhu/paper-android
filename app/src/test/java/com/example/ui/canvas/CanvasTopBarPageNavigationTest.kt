package com.example.ui.canvas

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.PageContent
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkCharcoal
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CanvasTopBarPageNavigationTest {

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

    private fun samplePhoto(id: String = "photo_nav") = CollagePhotoItem(
        id = id,
        filePath = "/tmp/nonexistent_$id.png",
        centerX = 0.5f,
        centerY = 0.5f,
        widthNorm = 0.4f,
        aspectRatio = 1f,
        rotationDeg = 0f,
        cropShape = "RECT"
    )

    private fun DpRect.overlaps(other: DpRect): Boolean {
        val horizontalOverlap = left < other.right - 0.5.dp && right > other.left + 0.5.dp
        val verticalOverlap = top < other.bottom - 0.5.dp && bottom > other.top + 0.5.dp
        return horizontalOverlap && verticalOverlap
    }

    private fun renderCanvasScreen(
        pageIndexLabelProvider: () -> String,
        contentProvider: () -> PageContent = { PageContent() },
        toolStateProvider: () -> CanvasToolState = { CanvasToolState(trayExpanded = false) },
        lassoClipboardCountProvider: () -> Int = { 0 },
        onPasteLassoFromClipboard: (() -> Unit)? = null,
        onFlipPage: (Int) -> Unit = {}
    ) {
        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = pageIndexLabelProvider(),
                    content = contentProvider(),
                    toolState = toolStateProvider(),
                    settings = StudioSettings(),
                    canUndo = true,
                    canRedo = true,
                    lassoClipboardCount = lassoClipboardCountProvider(),
                    onBackToPages = {},
                    onFlipPage = onFlipPage,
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
                    onPasteLassoFromClipboard = onPasteLassoFromClipboard,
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

    @Test
    fun parseCanvasPageNavState_handlesStandardCompactAndFallbackLabels() {
        val middle = parseCanvasPageNavState("3 / 5")
        assertEquals(3, middle.currentPage)
        assertEquals(5, middle.totalPages)
        assertFalse(middle.isFirstPage)
        assertFalse(middle.isLastPage)
        assertEquals("3 / 5", middle.displayLabel)

        val compactFirst = parseCanvasPageNavState("1/4")
        assertEquals(1, compactFirst.currentPage)
        assertEquals(4, compactFirst.totalPages)
        assertTrue(compactFirst.isFirstPage)
        assertFalse(compactFirst.isLastPage)
        assertEquals("1 / 4", compactFirst.displayLabel)

        val last = parseCanvasPageNavState("5 / 5")
        assertFalse(last.isFirstPage)
        assertTrue(last.isLastPage)

        val fallback = parseCanvasPageNavState("")
        assertEquals(1, fallback.currentPage)
        assertEquals(1, fallback.totalPages)
        assertTrue(fallback.isFirstPage)
        assertTrue(fallback.isLastPage)
    }

    @Test
    fun firstPage_disablesPrevButtonWithAccessibleStateDescription_andAllowsNextPage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val flips = mutableListOf<Int>()
        renderCanvasScreen(
            pageIndexLabelProvider = { "1 / 4" },
            onFlipPage = { flips += it }
        )

        composeRule.onNodeWithTag("canvas_page_nav_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_page_index_label")
            .assertIsDisplayed()
            .assertTextEquals("1 / 4")
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf(context.getString(R.string.cd_canvas_page_indicator, 1, 4))
                )
            )

        val prevButton = composeRule.onNodeWithTag("canvas_page_prev_button")
        prevButton.assertIsDisplayed()
        prevButton.assertIsNotEnabled()
        prevButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        prevButton.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(context.getString(R.string.cd_canvas_page_prev))
            )
        )
        prevButton.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                context.getString(R.string.cd_canvas_page_prev_disabled)
            )
        )
        prevButton.performClick()
        assertTrue("Disabled prev button on page 1 must not dispatch flip", flips.isEmpty())

        val nextButton = composeRule.onNodeWithTag("canvas_page_next_button")
        nextButton.assertIsDisplayed()
        nextButton.assertIsEnabled()
        nextButton.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ContentDescription,
                listOf(context.getString(R.string.cd_canvas_page_next))
            )
        )
        nextButton.performClick()
        assertEquals(listOf(1), flips)
    }

    @Test
    fun middlePage_displaysPageIndexAndFlipsBackwardAndForwardWith48dpTargets() {
        val flips = mutableListOf<Int>()
        renderCanvasScreen(
            pageIndexLabelProvider = { "3 / 5" },
            onFlipPage = { flips += it }
        )

        composeRule.onNodeWithTag("canvas_page_index_label")
            .assertIsDisplayed()
            .assertTextEquals("3 / 5")

        val prevButton = composeRule.onNodeWithTag("canvas_page_prev_button")
        val nextButton = composeRule.onNodeWithTag("canvas_page_next_button")
        prevButton.assertIsDisplayed().assertIsEnabled()
        nextButton.assertIsDisplayed().assertIsEnabled()

        for (tag in listOf("canvas_page_prev_button", "canvas_page_next_button")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("Expected $tag width >= 48.dp, got ${bounds.right - bounds.left}", (bounds.right - bounds.left) >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got ${bounds.bottom - bounds.top}", (bounds.bottom - bounds.top) >= 47.5.dp)
        }

        prevButton.performClick()
        assertEquals(listOf(-1), flips)

        ShadowSystemClock.advanceBy(Duration.ofMillis(CANVAS_PAGE_FLIP_THROTTLE_MS + 50L))
        nextButton.performClick()
        assertEquals(listOf(-1, 1), flips)
    }

    @Test
    fun lastPageAndSinglePage_switchesNextButtonToNewBlankPageSemanticsAndCallsFlipForward() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val newBlankDesc = context.getString(R.string.cd_canvas_page_new_blank)
        var pageLabel by mutableStateOf("5 / 5")
        val flips = mutableListOf<Int>()
        renderCanvasScreen(
            pageIndexLabelProvider = { pageLabel },
            onFlipPage = { delta ->
                flips += delta
                if (delta > 0 && pageLabel == "5 / 5") {
                    pageLabel = "6 / 6"
                }
            }
        )

        composeRule.onNodeWithTag("canvas_page_index_label").assertTextEquals("5 / 5")
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsEnabled()
        val nextButton = composeRule.onNodeWithTag("canvas_page_next_button")
        nextButton.assertIsDisplayed().assertIsEnabled()
        nextButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(newBlankDesc)))

        nextButton.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1), flips)
        composeRule.onNodeWithTag("canvas_page_index_label").assertTextEquals("6 / 6")
        nextButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(newBlankDesc)))

        // Single-page notebook: prev disabled, next shows new blank page
        pageLabel = "1 / 1"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsNotEnabled()
        nextButton.assertIsEnabled()
        nextButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(newBlankDesc)))
    }

    @Test
    fun rapidDoubleTapOnLastPage_throttlesDuplicatePageCreationUntilIntervalElapses() {
        var nowMs = 1_000L
        val flips = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                CanvasPageNavigationPill(
                    pageIndexLabel = "5 / 5",
                    enabled = true,
                    chromeTint = InkCharcoal,
                    adaptiveBadgeBg = Color.White.copy(alpha = 0.84f),
                    adaptiveBadgeBorder = InkCharcoal.copy(alpha = 0.12f),
                    onFlipPage = { flips += it },
                    clockMs = { nowMs }
                )
            }
        }

        val nextButton = composeRule.onNodeWithTag("canvas_page_next_button")
        nextButton.performClick()
        assertEquals(listOf(1), flips)

        // Rapid second & third clicks within throttle window must be ignored
        nowMs += 80L
        nextButton.performClick()
        nowMs += 200L
        nextButton.performClick()
        assertEquals("Rapid taps on last-page '+' must not create multiple blank pages", listOf(1), flips)

        // Once throttle interval elapses, clicking again succeeds
        nowMs += CANVAS_NEW_PAGE_THROTTLE_MS
        nextButton.performClick()
        assertEquals(listOf(1, 1), flips)
    }

    @Test
    fun drawingActiveNoteEditingAndViewportZoomTransform_disablePageNavigationControls() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = false, isDrawingActive = false))
        val flips = mutableListOf<Int>()
        val content = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "note_hide_test",
                    text = "测试便签",
                    x = 0.25f,
                    y = 0.35f,
                    blockStyle = NoteBlockStyle.BODY.name
                )
            )
        )

        renderCanvasScreen(
            pageIndexLabelProvider = { "2 / 4" },
            contentProvider = { content },
            toolStateProvider = { toolState },
            onFlipPage = { flips += it }
        )

        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsEnabled()

        // 1. Drawing active disables page navigation buttons
        toolState = toolState.copy(isDrawingActive = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").performClick()
        assertTrue("Drawing active must block page flips", flips.isEmpty())

        // Lifting pen restores controls
        toolState = toolState.copy(isDrawingActive = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsEnabled()

        // 2. Opening text note editor disables page navigation buttons
        composeRule.onNodeWithTag("floating_text_note_note_hide_test").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsNotEnabled()

        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsEnabled()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w640dp-h360dp-xxhdpi")
    fun compactLandscapeWithMultipleStatusBadges_keepsAllTopBarControlsNonOverlappingAndReachable() {
        val flips = mutableListOf<Int>()
        renderCanvasScreen(
            pageIndexLabelProvider = { "3 / 5" },
            contentProvider = { PageContent(photos = listOf(samplePhoto())) },
            lassoClipboardCountProvider = { 2 },
            onPasteLassoFromClipboard = {},
            onFlipPage = { flips += it }
        )

        val tags = listOf(
            "canvas_back_button",
            "canvas_page_prev_button",
            "canvas_page_next_button",
            "canvas_edit_photos_button",
            "canvas_paste_lasso_button",
            "canvas_loupe_toggle_button",
            "canvas_undo_button",
            "canvas_redo_button"
        )
        val boundsByTag = tags.associateWith { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }

        for ((tag, bounds) in boundsByTag) {
            assertTrue("Expected $tag width >= 48.dp, got ${bounds.right - bounds.left}", (bounds.right - bounds.left) >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got ${bounds.bottom - bounds.top}", (bounds.bottom - bounds.top) >= 47.5.dp)
            assertTrue("Expected $tag left >= 0.dp, got ${bounds.left}", bounds.left >= -0.5.dp)
            assertTrue("Expected $tag right <= 640.dp, got ${bounds.right}", bounds.right <= 640.5.dp)
        }

        val entries = boundsByTag.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (tagA, rectA) = entries[i]
                val (tagB, rectB) = entries[j]
                assertFalse(
                    "Top bar controls $tagA ($rectA) and $tagB ($rectB) must not overlap in compact landscape",
                    rectA.overlaps(rectB)
                )
            }
        }

        composeRule.onNodeWithTag("canvas_page_next_button").performClick()
        assertEquals(listOf(1), flips)
    }

    @Test
    fun standardPortraitWithPhotosAndPaste_keepsPageNavAndBadgesNonOverlappingWith48dpTargets() {
        renderCanvasScreen(
            pageIndexLabelProvider = { "2 / 6" },
            contentProvider = { PageContent(photos = listOf(samplePhoto())) },
            lassoClipboardCountProvider = { 1 },
            onPasteLassoFromClipboard = {}
        )

        val tags = listOf(
            "canvas_back_button",
            "canvas_page_prev_button",
            "canvas_page_next_button",
            "canvas_edit_photos_button",
            "canvas_paste_lasso_button",
            "canvas_loupe_toggle_button",
            "canvas_undo_button",
            "canvas_redo_button"
        )
        val boundsByTag = tags.associateWith { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }

        for ((tag, bounds) in boundsByTag) {
            assertTrue("Expected $tag width >= 48.dp, got ${bounds.right - bounds.left}", (bounds.right - bounds.left) >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got ${bounds.bottom - bounds.top}", (bounds.bottom - bounds.top) >= 47.5.dp)
            assertTrue("Expected $tag right <= 411.dp, got ${bounds.right}", bounds.right <= 411.5.dp)
        }

        val entries = boundsByTag.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (tagA, rectA) = entries[i]
                val (tagB, rectB) = entries[j]
                assertFalse(
                    "Top bar controls $tagA ($rectA) and $tagB ($rectB) must not overlap in standard portrait",
                    rectA.overlaps(rectB)
                )
            }
        }
    }

    @Test
    fun canvasTopBar_viewportTransformingAndPinchedOut_disablePageNavigationAndRestore() {
        val viewportState = CanvasViewportState()
        val flips = mutableListOf<Int>()

        composeRule.setContent {
            InkPaperTheme {
                CanvasTopBar(
                    pageIndexLabel = "2 / 5",
                    isDrawingActive = false,
                    isNoteEditing = false,
                    viewportState = viewportState,
                    hasPhotos = true,
                    isPhotoEditMode = false,
                    isLoupeActive = false,
                    loupeMagnification = 2.5f,
                    lassoClipboardCount = 1,
                    canUndo = true,
                    canRedo = true,
                    chromeTint = InkCharcoal,
                    chromePillBg = Color(0xFF1F1C19).copy(alpha = 0.05f),
                    adaptiveBadgeBg = Color.White.copy(alpha = 0.84f),
                    adaptiveBadgeBorder = InkCharcoal.copy(alpha = 0.12f),
                    onBackToPages = {},
                    onFlipPage = { flips += it },
                    onResetZoom = {},
                    onEnterPhotoEditMode = {},
                    onPasteLassoFromClipboard = {},
                    onCycleLoupeMagnification = {},
                    onCloseLoupe = {},
                    onToggleLoupe = {},
                    onUndo = {},
                    onRedo = {}
                )
            }
        }

        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsEnabled()

        // Active pinch/zoom gesture disables top bar page navigation
        viewportState.scale = 1.75f
        viewportState.isTransforming = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_zoom_reset_pill").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").performClick()
        assertTrue("Viewport transform must block page flips", flips.isEmpty())

        // Ending zoom gesture restores interactive controls
        viewportState.isTransforming = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_zoom_reset_pill").assertIsEnabled()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").performClick()
        assertEquals(listOf(1), flips)

        // Pinched-out (< 0.98f) hides and disables page navigation
        viewportState.scale = 0.90f
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_page_prev_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("canvas_page_next_button").assertIsNotEnabled()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w640dp-h360dp-xxhdpi")
    fun compactLandscapeWithZoomResetPhotosPasteAndPageNav_keepsAllBadgesNonOverlapping() {
        val viewportState = CanvasViewportState().apply {
            scale = 1.8f
        }

        composeRule.setContent {
            InkPaperTheme {
                CanvasTopBar(
                    pageIndexLabel = "4 / 5",
                    isDrawingActive = false,
                    isNoteEditing = false,
                    viewportState = viewportState,
                    hasPhotos = true,
                    isPhotoEditMode = false,
                    isLoupeActive = false,
                    loupeMagnification = 2.5f,
                    lassoClipboardCount = 2,
                    canUndo = true,
                    canRedo = true,
                    chromeTint = InkCharcoal,
                    chromePillBg = Color(0xFF1F1C19).copy(alpha = 0.05f),
                    adaptiveBadgeBg = Color.White.copy(alpha = 0.84f),
                    adaptiveBadgeBorder = InkCharcoal.copy(alpha = 0.12f),
                    onBackToPages = {},
                    onFlipPage = {},
                    onResetZoom = {},
                    onEnterPhotoEditMode = {},
                    onPasteLassoFromClipboard = {},
                    onCycleLoupeMagnification = {},
                    onCloseLoupe = {},
                    onToggleLoupe = {},
                    onUndo = {},
                    onRedo = {}
                )
            }
        }

        val tags = listOf(
            "canvas_back_button",
            "canvas_page_prev_button",
            "canvas_page_next_button",
            "canvas_zoom_reset_pill",
            "canvas_edit_photos_button",
            "canvas_paste_lasso_button",
            "canvas_loupe_toggle_button",
            "canvas_undo_button",
            "canvas_redo_button"
        )
        val boundsByTag = tags.associateWith { tag ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        }

        for ((tag, bounds) in boundsByTag) {
            assertTrue("Expected $tag left >= 0.dp, got ${bounds.left}", bounds.left >= -0.5.dp)
            assertTrue("Expected $tag right <= 640.dp, got ${bounds.right}", bounds.right <= 640.5.dp)
        }

        val entries = boundsByTag.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (tagA, rectA) = entries[i]
                val (tagB, rectB) = entries[j]
                assertFalse(
                    "Top bar controls $tagA ($rectA) and $tagB ($rectB) must not overlap in zoomed compact landscape",
                    rectA.overlaps(rectB)
                )
            }
        }
    }

    @Test
    fun chineseAndEnglishLocales_resolveAllPageNavigationAccessibilityStrings() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()

        val zhConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.SIMPLIFIED_CHINESE)
        }
        val zhContext = baseContext.createConfigurationContext(zhConfig)
        assertEquals("上一页", zhContext.getString(R.string.cd_canvas_page_prev))
        assertEquals("已是第 1 页，无法向前翻页", zhContext.getString(R.string.cd_canvas_page_prev_disabled))
        assertEquals("下一页", zhContext.getString(R.string.cd_canvas_page_next))
        assertEquals("新建空白页", zhContext.getString(R.string.cd_canvas_page_new_blank))
        assertEquals("当前第 3 页，共 5 页", zhContext.getString(R.string.cd_canvas_page_indicator, 3, 5))

        val enConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.ENGLISH)
        }
        val enContext = baseContext.createConfigurationContext(enConfig)
        assertEquals("Previous page", enContext.getString(R.string.cd_canvas_page_prev))
        assertEquals("First page, previous page unavailable", enContext.getString(R.string.cd_canvas_page_prev_disabled))
        assertEquals("Next page", enContext.getString(R.string.cd_canvas_page_next))
        assertEquals("New blank page", enContext.getString(R.string.cd_canvas_page_new_blank))
        assertEquals("Page 3 of 5", enContext.getString(R.string.cd_canvas_page_indicator, 3, 5))
    }
}
