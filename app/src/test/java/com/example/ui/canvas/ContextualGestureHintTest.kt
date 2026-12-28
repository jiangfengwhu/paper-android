package com.example.ui.canvas

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.local.GestureHintType
import com.example.data.local.GestureHintsSeen
import com.example.data.local.PreferencesRepository
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasStroke
import com.example.data.model.PageContent
import com.example.data.model.StrokePoint
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ContextualGestureHintTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var prefs: PreferencesRepository

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            prefs = PreferencesRepository(context)
            prefs.clearGestureHintsSeenForTest()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            prefs.clearGestureHintsSeenForTest()
        }
    }

    private fun findDrawingSurfaceView(root: View): DrawingSurfaceView? {
        if (root is DrawingSurfaceView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findDrawingSurfaceView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun sampleStroke(id: String): CanvasStroke = CanvasStroke(
        id = id,
        tool = "FOUNTAIN_PEN",
        colorArgb = 0xFF1A1918L,
        baseSize = 4f,
        points = listOf(StrokePoint(0.2f, 0.2f, 0.6f), StrokePoint(0.5f, 0.5f, 0.6f))
    )

    // --- State machine unit tests ---

    @Test
    fun controller_twoStrokesTriggersRewindHint_andDoesNotRepeatAfterCompletion() {
        val controller = ContextualGestureHintController()
        controller.initialize(GestureHintsSeen(traySwipeSeen = true))

        controller.onStrokeCompleted(rewindGestureEnabled = true)
        assertNull("Single stroke must not trigger rewind hint yet", controller.activeHint)

        controller.onStrokeCompleted(rewindGestureEnabled = true)
        assertEquals(GestureHintType.REWIND, controller.activeHint)

        assertTrue(controller.onHintDisplayCompleted(GestureHintType.REWIND))
        assertNull(controller.activeHint)
        assertTrue(controller.seenState.rewindSeen)

        // Subsequent strokes must not re-trigger REWIND; 3rd stroke triggers PINCH_EXIT once
        controller.onStrokeCompleted(rewindGestureEnabled = true)
        assertEquals(GestureHintType.PINCH_EXIT, controller.activeHint)
        assertTrue(controller.onHintDisplayCompleted(GestureHintType.PINCH_EXIT))
        assertNull(controller.activeHint)

        // Further strokes trigger nothing once all seen
        controller.onStrokeCompleted(rewindGestureEnabled = true)
        assertNull(controller.activeHint)
    }

    @Test
    fun controller_mutualExclusionQueuesHintsAndSkipsPerformedGestures() {
        val controller = ContextualGestureHintController()
        controller.initialize(GestureHintsSeen())

        // 1. Expand tray -> shows TRAY_SWIPE immediately
        controller.onTrayExpandedChanged(expanded = true)
        assertEquals(GestureHintType.TRAY_SWIPE, controller.activeHint)

        // 2. Draw 2 strokes while TRAY_SWIPE is still visible -> REWIND is queued, not stacked
        controller.onStrokeCompleted(rewindGestureEnabled = true)
        controller.onStrokeCompleted(rewindGestureEnabled = true)
        assertEquals(GestureHintType.TRAY_SWIPE, controller.activeHint)
        assertEquals(listOf(GestureHintType.REWIND), controller.queuedHintsSnapshot)

        // 3. Edit completed while TRAY_SWIPE is visible -> PINCH_EXIT queued behind REWIND
        controller.onEditCompleted()
        assertEquals(listOf(GestureHintType.REWIND, GestureHintType.PINCH_EXIT), controller.queuedHintsSnapshot)

        // 4. User performs REWIND gesture before its hint even appears -> removed from queue & marked seen
        assertTrue(controller.onGesturePerformed(GestureHintType.REWIND))
        assertTrue(controller.seenState.rewindSeen)
        assertEquals(GestureHintType.TRAY_SWIPE, controller.activeHint)
        assertEquals(listOf(GestureHintType.PINCH_EXIT), controller.queuedHintsSnapshot)

        // 5. User collapses tray -> TRAY_SWIPE dismisses immediately & promotes PINCH_EXIT
        assertTrue(controller.onTrayExpandedChanged(expanded = false))
        assertTrue(controller.seenState.traySwipeSeen)
        assertEquals(GestureHintType.PINCH_EXIT, controller.activeHint)
        assertTrue(controller.queuedHintsSnapshot.isEmpty())

        // 6. User performs pinch-exit -> dismisses PINCH_EXIT & marks seen; no hints remain
        assertTrue(controller.onGesturePerformed(GestureHintType.PINCH_EXIT))
        assertFalse(controller.onGesturePerformed(GestureHintType.PINCH_EXIT))
        assertNull(controller.activeHint)
        assertTrue(controller.seenState.allSeen)
    }

    @Test
    fun controller_defersDisplayUntilInitializedAndFiltersAlreadySeenHints() {
        val controller = ContextualGestureHintController()

        // Events arrive before async DataStore read finishes
        controller.onTrayExpandedChanged(expanded = true)
        controller.onStrokeCompleted(rewindGestureEnabled = true)
        controller.onStrokeCompleted(rewindGestureEnabled = true)
        assertNull("No hint should display prior to DataStore initialization", controller.activeHint)

        // DataStore reports traySwipe and rewind already seen
        controller.initialize(GestureHintsSeen(rewindSeen = true, traySwipeSeen = true))
        assertNull("Already-seen hints must be skipped after initialization", controller.activeHint)
        assertTrue(controller.queuedHintsSnapshot.isEmpty())
    }

    @Test
    fun controller_skipsRewindHintWhenRewindSettingDisabledAndShowsPinchExitInstead() {
        val controller = ContextualGestureHintController()
        controller.initialize(GestureHintsSeen(traySwipeSeen = true))

        controller.onStrokeCompleted(rewindGestureEnabled = false)
        assertNull(controller.activeHint)

        controller.onStrokeCompleted(rewindGestureEnabled = false)
        assertEquals(GestureHintType.PINCH_EXIT, controller.activeHint)
    }

    // --- Compose UI integration tests ---

    @Test
    fun canvasScreen_showsTraySwipeHintOnceAutoDismissesAfter3500msAndPersists() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))
        val expectedTrayCopy = context.getString(R.string.hint_gesture_tray_swipe)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/4",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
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
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onToggleSpreadMode = {},
                    onSetDrawingActive = { toolState = toolState.copy(isDrawingActive = it) },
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
                    onExportImage = { _, _ -> },
                    preferencesRepository = prefs
                )
            }
        }

        // Let DataStore initialization & initial enter animation settle
        repeat(10) {
            composeRule.mainClock.advanceTimeBy(50L)
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_gesture_hint_text").assertTextEquals(expectedTrayCopy)

        // Advance past 3.5s auto-dismiss + fade-out duration
        composeRule.mainClock.advanceTimeBy(GESTURE_HINT_AUTO_DISMISS_MS + 400L)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertDoesNotExist()

        runBlocking {
            withTimeout(2_000) {
                while (!prefs.isGestureHintSeen(GestureHintType.TRAY_SWIPE)) {
                    delay(10)
                }
            }
            assertTrue(prefs.isGestureHintSeen(GestureHintType.TRAY_SWIPE))
        }
    }

    @Test
    fun canvasScreen_twoStrokesTriggersRewindHint_andRewindGestureImmediatelyDismissesAndPersists() {
        runBlocking {
            prefs.markGestureHintSeen(GestureHintType.TRAY_SWIPE)
        }
        val expectedRewindCopy = context.getString(R.string.hint_gesture_rewind)
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/4",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(rewindGestureEnabled = true),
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
                    onSetTrayExpanded = { toolState = toolState.copy(trayExpanded = it) },
                    onToggleSpreadMode = {},
                    onSetDrawingActive = { toolState = toolState.copy(isDrawingActive = it) },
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
                    onExportImage = { _, _ -> },
                    preferencesRepository = prefs
                )
            }
        }

        composeRule.waitForIdle()
        val surfaceView = findDrawingSurfaceView(composeRule.activity.window.decorView)
        assertNotNull(surfaceView)
        surfaceView!!

        // TRAY_SWIPE was already seen, so no hint is displayed initially
        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertDoesNotExist()

        // Complete 2 strokes -> Rewind micro-hint appears
        composeRule.runOnIdle {
            surfaceView.onStrokeCompleted?.invoke(sampleStroke("s1"))
            surfaceView.onStrokeCompleted?.invoke(sampleStroke("s2"))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_gesture_hint_text").assertTextEquals(expectedRewindCopy)

        // Performing two-finger rewind marks hint seen and dismisses it immediately
        composeRule.runOnIdle {
            surfaceView.onRewindActiveChanged?.invoke(true, true)
            surfaceView.onRewindActiveChanged?.invoke(false, true)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertDoesNotExist()
        runBlocking {
            withTimeout(2_000) {
                while (!prefs.isGestureHintSeen(GestureHintType.REWIND)) {
                    delay(10)
                }
            }
            assertTrue(prefs.isGestureHintSeen(GestureHintType.REWIND))
        }
    }

    @Test
    fun canvasScreen_pinchExitGestureMarksSeenAndNeverRepeats() {
        runBlocking {
            prefs.markGestureHintSeen(GestureHintType.TRAY_SWIPE)
            prefs.markGestureHintSeen(GestureHintType.REWIND)
        }
        var backCalled = false
        val expectedPinchCopy = context.getString(R.string.hint_gesture_pinch_exit)

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/4",
                    content = PageContent(),
                    toolState = CanvasToolState(trayExpanded = true),
                    settings = StudioSettings(),
                    canUndo = true,
                    canRedo = false,
                    onBackToPages = { backCalled = true },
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
                    onExportImage = { _, _ -> },
                    preferencesRepository = prefs
                )
            }
        }

        composeRule.waitForIdle()
        val surfaceView = findDrawingSurfaceView(composeRule.activity.window.decorView)!!

        // Since REWIND is already seen, 2 strokes trigger PINCH_EXIT hint
        composeRule.runOnIdle {
            surfaceView.onStrokeCompleted?.invoke(sampleStroke("s1"))
            surfaceView.onStrokeCompleted?.invoke(sampleStroke("s2"))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("canvas_gesture_hint_text").assertTextEquals(expectedPinchCopy)

        // Performing pinch-exit triggers onBackToPages and persists hint_pinch_exit_seen
        composeRule.runOnIdle {
            surfaceView.onPinchExitRequested?.invoke()
        }
        composeRule.waitForIdle()

        assertTrue(backCalled)
        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertDoesNotExist()
        runBlocking {
            withTimeout(2_000) {
                while (!prefs.isGestureHintSeen(GestureHintType.PINCH_EXIT)) {
                    delay(10)
                }
            }
            assertTrue(prefs.isGestureHintSeen(GestureHintType.PINCH_EXIT))
        }
    }

    @Test
    fun canvasScreen_collapsingTrayMarksTrayHintSeenImmediately() {
        var toolState by mutableStateOf(CanvasToolState(trayExpanded = true))

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1/4",
                    content = PageContent(),
                    toolState = toolState,
                    settings = StudioSettings(),
                    canUndo = false,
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
                    onExportImage = { _, _ -> },
                    preferencesRepository = prefs
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertIsDisplayed()

        // Collapse tray via downward swipe -> immediately marks tray hint seen and hides pill
        composeRule.onNodeWithTag("physical_tool_tray_bar").performTouchInput {
            val start = Offset(centerX, top + 6.dp.toPx())
            swipeDown(
                startY = start.y,
                endY = start.y + 84.dp.toPx(),
                durationMillis = 180
            )
        }
        composeRule.waitForIdle()

        assertFalse(toolState.trayExpanded)
        composeRule.onNodeWithTag("canvas_gesture_hint_pill").assertDoesNotExist()
        runBlocking {
            withTimeout(2_000) {
                while (!prefs.isGestureHintSeen(GestureHintType.TRAY_SWIPE)) {
                    delay(10)
                }
            }
            assertTrue(prefs.isGestureHintSeen(GestureHintType.TRAY_SWIPE))
        }
    }
}
