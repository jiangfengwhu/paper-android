package com.example.data.local

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.EraserSoftness
import com.example.data.model.PaletteCatalog
import com.example.ui.InkPaperViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ToolStatePersistenceTest {

    private lateinit var context: Context
    private lateinit var prefs: PreferencesRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            prefs = PreferencesRepository(context)
            prefs.clearFavoriteColorsForTest()
            prefs.clearToolStateForTest()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            prefs.clearToolStateForTest()
            prefs.clearFavoriteColorsForTest()
        }
        Dispatchers.resetMain()
    }

    @Test
    fun persistedToolState_defaultsWhenUnset() = runBlocking {
        val state = prefs.getPersistedToolState()
        assertEquals(BrushTool.FOUNTAIN_PEN, state.activeTool)
        assertEquals(PaletteCatalog.curatedGroups[0].colors[0], state.activeColorArgb)
        assertEquals(0, state.activePaletteIndex)
        assertEquals(EraserSoftness.SOFT, state.eraserSoftness)
    }

    @Test
    fun persistedToolState_roundTripSavesAndRestoresAllFields() = runBlocking {
        val targetColor = 0xFF2D6A4FL
        val targetPaletteIndex = 3
        prefs.setActiveTool(BrushTool.WATERCOLOR)
        prefs.setActiveColorArgb(targetColor)
        prefs.setActivePaletteIndex(targetPaletteIndex)
        prefs.setEraserSoftness(EraserSoftness.HARD)

        val restored = prefs.getPersistedToolState()
        assertEquals(BrushTool.WATERCOLOR, restored.activeTool)
        assertEquals(targetColor, restored.activeColorArgb)
        assertEquals(targetPaletteIndex, restored.activePaletteIndex)
        assertEquals(EraserSoftness.HARD, restored.eraserSoftness)
    }

    @Test
    fun persistedToolState_invalidEnumsAndOutOfBoundsValuesFallbackSafely() = runBlocking {
        prefs.writeRawToolStateForTest(
            toolName = "NON_EXISTENT_BRUSH",
            colorArgb = -12345L,
            paletteIndex = 999,
            eraserSoftnessName = "ULTRA_SOFT"
        )

        val maxDefaultPaletteIndex = PaletteCatalog.curatedGroups.size // 6 curated + 1 default custom -> maxIndex = 6
        val restoredHigh = prefs.getPersistedToolState()
        assertEquals(BrushTool.FOUNTAIN_PEN, restoredHigh.activeTool)
        assertEquals(DEFAULT_ACTIVE_COLOR_ARGB, restoredHigh.activeColorArgb)
        assertEquals(maxDefaultPaletteIndex, restoredHigh.activePaletteIndex)
        assertEquals(EraserSoftness.SOFT, restoredHigh.eraserSoftness)

        prefs.writeRawToolStateForTest(
            toolName = "",
            colorArgb = 0x00000000L,
            paletteIndex = -5,
            eraserSoftnessName = ""
        )
        val restoredLow = prefs.getPersistedToolState()
        assertEquals(BrushTool.FOUNTAIN_PEN, restoredLow.activeTool)
        assertEquals(DEFAULT_ACTIVE_COLOR_ARGB, restoredLow.activeColorArgb)
        assertEquals(0, restoredLow.activePaletteIndex)
        assertEquals(EraserSoftness.SOFT, restoredLow.eraserSoftness)
    }

    @Test
    fun viewModel_persistsToolStateChangesAndRestoresAcrossInstances() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val firstVm = InkPaperViewModel(app, autoSeed = false, preferencesRepository = prefs)

        val chosenColor = 0xFFC85D3EL
        val chosenPaletteIndex = 4
        firstVm.selectTool(BrushTool.MARKER)
        firstVm.selectColor(chosenColor)
        firstVm.selectPaletteGroup(chosenPaletteIndex)
        firstVm.toggleEraserSoftness()

        withTimeout(2_000) {
            while (true) {
                val persisted = prefs.getPersistedToolState()
                if (
                    persisted.activeTool == BrushTool.MARKER &&
                    persisted.activeColorArgb == chosenColor &&
                    persisted.activePaletteIndex == chosenPaletteIndex &&
                    persisted.eraserSoftness == EraserSoftness.HARD
                ) {
                    break
                }
                delay(10)
            }
        }

        val secondVm = InkPaperViewModel(app, autoSeed = false, preferencesRepository = prefs)
        withTimeout(2_000) {
            while (
                secondVm.toolState.value.activeTool != BrushTool.MARKER ||
                secondVm.toolState.value.activeColorArgb != chosenColor ||
                secondVm.toolState.value.activePaletteIndex != chosenPaletteIndex ||
                secondVm.toolState.value.eraserSoftness != EraserSoftness.HARD
            ) {
                delay(10)
            }
        }

        val restored = secondVm.toolState.value
        assertEquals(BrushTool.MARKER, restored.activeTool)
        assertEquals(chosenColor, restored.activeColorArgb)
        assertEquals(chosenPaletteIndex, restored.activePaletteIndex)
        assertEquals(EraserSoftness.HARD, restored.eraserSoftness)
    }

    @Test
    fun viewModel_selectColorUpdatesImmediatelyDebouncesPersistenceAndFlushesOnCleared() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = InkPaperViewModel(app, autoSeed = false, preferencesRepository = prefs)

        // Rapid burst of color selections + duplicate trailing call
        val burstColors = listOf(
            0xFF112233L,
            0xFF223344L,
            0xFF334455L,
            0xFF445566L,
            0xFF556677L,
            0xFF556677L
        )
        burstColors.forEach { argb ->
            vm.selectColor(argb)
            assertEquals(argb, vm.toolState.value.activeColorArgb)
        }

        val finalBurstColor = burstColors.last()
        withTimeout(2_000) {
            while (prefs.getPersistedToolState().activeColorArgb != finalBurstColor) {
                delay(10)
            }
        }
        assertEquals(finalBurstColor, prefs.getPersistedToolState().activeColorArgb)

        // Selecting a new color and clearing the ViewModel before debounce elapses still flushes it to disk
        val flushedOnClearedColor = 0xFF8899AAL
        vm.selectColor(flushedOnClearedColor)
        assertEquals(flushedOnClearedColor, vm.toolState.value.activeColorArgb)

        val onClearedMethod = InkPaperViewModel::class.java.getDeclaredMethod("onCleared")
        onClearedMethod.isAccessible = true
        onClearedMethod.invoke(vm)

        withTimeout(2_000) {
            while (prefs.getPersistedToolState().activeColorArgb != flushedOnClearedColor) {
                delay(10)
            }
        }
        assertEquals(flushedOnClearedColor, prefs.getPersistedToolState().activeColorArgb)
    }
}
