package com.example.data.local

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.PaletteCatalog
import com.example.ui.InkPaperViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CustomPalettePersistenceTest {

    private lateinit var context: Context
    private lateinit var prefs: PreferencesRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            prefs = PreferencesRepository(context)
            prefs.clearFavoriteColorsForTest()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            prefs.clearFavoriteColorsForTest()
        }
        Dispatchers.resetMain()
    }

    @Test
    fun legacyFavoriteColorsString_migratesSeamlesslyWithoutLoss() = runBlocking {
        val legacyColors = (1..12).map { 0xFF102000L + it.toLong() }
        val legacyRaw = legacyColors.joinToString(",") { it.toString(16) }

        prefs.writeLegacyFavoriteColorsForTest(legacyRaw)

        val settings = prefs.settingsFlow.first()
        assertEquals(legacyColors, settings.favoriteColors)
        assertEquals(2, settings.customPalettePages.size)
        assertEquals(legacyColors.take(8), settings.customPalettePages[0])
        assertEquals(legacyColors.drop(8), settings.customPalettePages[1])
    }

    @Test
    fun addFavoriteColor_exceeding14Colors_expandsAcrossMultiplePagesWithoutTruncation() = runBlocking {
        // Start from empty custom palette
        prefs.writeLegacyFavoriteColorsForTest("")

        val addedColors = (1..18).map { 0xFFAA0000L + it.toLong() }
        addedColors.forEach { color ->
            prefs.addFavoriteColor(color)
        }

        val settings = prefs.settingsFlow.first()
        assertEquals(18, settings.favoriteColors.size)
        assertEquals(addedColors, settings.favoriteColors)
        assertEquals(3, settings.customPalettePages.size)
        assertEquals(8, settings.customPalettePages[0].size)
        assertEquals(8, settings.customPalettePages[1].size)
        assertEquals(2, settings.customPalettePages[2].size)
    }

    @Test
    fun customPaletteSlotOperations_addReplaceRemoveAndDeletePage() = runBlocking {
        prefs.writeLegacyFavoriteColorsForTest("")

        // Add colors to page 0
        val colorA = 0xFFE63946L
        val colorB = 0xFF457B9DL
        val replacement = 0xFF2A9D8FL
        prefs.addColorToCustomPalettePage(0, colorA)
        prefs.addColorToCustomPalettePage(0, colorB)

        // Replace slot 0 on page 0
        prefs.replaceCustomPaletteColor(pageIndex = 0, slotIndex = 0, argb = replacement)
        var settings = prefs.settingsFlow.first()
        assertEquals(listOf(replacement, colorB), settings.customPalettePages[0])

        // Create second custom page and add a color to it
        val newPageIdx = prefs.createCustomPalettePage()
        assertEquals(1, newPageIdx)
        val page2Color = 0xFFF4A261L
        prefs.addColorToCustomPalettePage(newPageIdx, page2Color)
        settings = prefs.settingsFlow.first()
        assertEquals(2, settings.customPalettePages.size)
        assertEquals(listOf(page2Color), settings.customPalettePages[1])

        // Remove slot 1 on page 0
        prefs.removeCustomPaletteColor(pageIndex = 0, slotIndex = 1)
        settings = prefs.settingsFlow.first()
        assertEquals(listOf(replacement), settings.customPalettePages[0])

        // Delete page 1 -> collapses back to 1 custom page
        val remainingAfterDelete = prefs.deleteCustomPalettePage(1)
        assertEquals(1, remainingAfterDelete)
        settings = prefs.settingsFlow.first()
        assertEquals(1, settings.customPalettePages.size)
        assertEquals(listOf(replacement), settings.customPalettePages[0])

        // Deleting the last remaining custom page clears its colors instead of leaving 0 pages
        val remainingAfterClear = prefs.deleteCustomPalettePage(0)
        assertEquals(1, remainingAfterClear)
        settings = prefs.settingsFlow.first()
        assertEquals(1, settings.customPalettePages.size)
        assertTrue(settings.customPalettePages[0].isEmpty())
        assertTrue(settings.favoriteColors.isEmpty())
    }

    @Test
    fun viewModel_deleteCustomPalettePage_safelyClampsActivePaletteIndexAndUsesUnifiedCopy() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = InkPaperViewModel(app, autoSeed = false)
        val snackbarMessages = mutableListOf<String>()
        val collectJob = launch(Dispatchers.Unconfined) {
            viewModel.snackbarEvent.collect { snackbarMessages.add(it.message) }
        }
        val settingsJob = launch(Dispatchers.Unconfined) {
            viewModel.settings.collect {}
        }

        // Create a second custom page (total pages: 6 curated + 2 custom = 8, lastIndex = 7)
        viewModel.createCustomPalettePage().join()
        withTimeout(2_000) {
            while (viewModel.settings.value.customPalettePages.size < 2) {
                kotlinx.coroutines.delay(10)
            }
        }
        val expectedNewPageIndex = PaletteCatalog.curatedGroups.size + 1
        assertEquals(expectedNewPageIndex, viewModel.toolState.value.activePaletteIndex)

        // Delete the second custom page -> activePaletteIndex must clamp safely to 6 (last valid index)
        viewModel.deleteCustomPalettePage(1).join()
        withTimeout(2_000) {
            while (viewModel.settings.value.customPalettePages.size != 1) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertEquals(PaletteCatalog.curatedGroups.size, viewModel.toolState.value.activePaletteIndex)

        // Selecting an out-of-bounds index must safely clamp
        viewModel.selectPaletteGroup(99)
        assertEquals(PaletteCatalog.curatedGroups.size, viewModel.toolState.value.activePaletteIndex)

        // Verify unified Chinese copy ("自定义色卡")
        assertTrue(snackbarMessages.any { it.contains("自定义色卡") })
        assertFalse(snackbarMessages.any { it.contains("「收藏」") })

        collectJob.cancel()
        settingsJob.cancel()
    }

    @Test
    fun legacyV1CustomPalettePages_migratesLosslesslyToFixed8SlotPages() = runBlocking {
        val page0 = listOf(0xFFE63946L, 0xFF457B9DL, 0xFF2A9D8FL)
        val page1 = listOf(0xFFF4A261L, 0xFFE9C46AL)
        val rawV1 = listOf(page0, page1).joinToString(";") { colors ->
            colors.joinToString(",") { it.toString(16) }
        }

        prefs.writeLegacyV1CustomPalettePagesForTest(rawV1)

        val settings = prefs.settingsFlow.first()
        assertEquals(2, settings.customPaletteSlotPages.size)
        assertEquals(8, settings.customPaletteSlotPages[0].size)
        assertEquals(8, settings.customPaletteSlotPages[1].size)
        assertEquals(listOf(0xFFE63946L, 0xFF457B9DL, 0xFF2A9D8FL, null, null, null, null, null), settings.customPaletteSlotPages[0])
        assertEquals(listOf(0xFFF4A261L, 0xFFE9C46AL, null, null, null, null, null, null), settings.customPaletteSlotPages[1])
        assertEquals(page0, settings.customPalettePages[0])
        assertEquals(page1, settings.customPalettePages[1])
    }

    @Test
    fun assignCustomPaletteSlot_writesExactSlotPreservingEmptySlotsAndSurvivesRestart() = runBlocking {
        prefs.writeLegacyFavoriteColorsForTest("")
        val page1Idx = prefs.createCustomPalettePage()
        assertEquals(1, page1Idx)

        val targetColor = 0xFF3A86FFL
        val writeResult = prefs.assignCustomPaletteSlot(pageIndex = 1, slotIndex = 4, argb = targetColor)
        assertEquals(CustomPaletteWriteResult.SavedToSlot(1, 4, targetColor), writeResult)

        // Simulate app restart with a fresh PreferencesRepository instance backed by the same DataStore
        val restartedPrefs = PreferencesRepository(context)
        val settings = restartedPrefs.settingsFlow.first()
        assertEquals(2, settings.customPaletteSlotPages.size)
        assertEquals(listOf(null, null, null, null, targetColor, null, null, null), settings.customPaletteSlotPages[1])
        assertEquals(listOf(targetColor), settings.customPalettePages[1])

        // Duplicate color on the same page must return DuplicateInPage without mutating slot 2
        val dupResult = restartedPrefs.assignCustomPaletteSlot(pageIndex = 1, slotIndex = 2, argb = targetColor)
        assertEquals(CustomPaletteWriteResult.DuplicateInPage(1, 4, targetColor), dupResult)
        val afterDup = restartedPrefs.settingsFlow.first()
        assertEquals(listOf(null, null, null, null, targetColor, null, null, null), afterDup.customPaletteSlotPages[1])

        // Replacing slot 4 with a new color returns ReplacedSlot
        val replacement = 0xFFFF006EL
        val replaceResult = restartedPrefs.assignCustomPaletteSlot(pageIndex = 1, slotIndex = 4, argb = replacement)
        assertEquals(CustomPaletteWriteResult.ReplacedSlot(1, 4, replacement, targetColor), replaceResult)
        assertEquals(replacement, restartedPrefs.settingsFlow.first().customPaletteSlotPages[1][4])
    }

    @Test
    fun reorderAndRemoveCustomPaletteSlot_swapsSlotsAndPreservesNullPositions() = runBlocking {
        prefs.writeLegacyFavoriteColorsForTest("")
        val red = 0xFFE63946L
        val blue = 0xFF457B9DL
        val green = 0xFF2A9D8FL

        prefs.assignCustomPaletteSlot(0, 0, red)
        prefs.assignCustomPaletteSlot(0, 3, blue)
        prefs.assignCustomPaletteSlot(0, 6, green)

        // Swap slot 0 (red) with slot 3 (blue)
        assertTrue(prefs.reorderCustomPaletteColor(0, 0, 3))
        var slots = prefs.settingsFlow.first().customPaletteSlotPages[0]
        assertEquals(blue, slots[0])
        assertEquals(null, slots[1])
        assertEquals(red, slots[3])
        assertEquals(green, slots[6])

        // Move slot 3 (red) into empty slot 1
        assertTrue(prefs.reorderCustomPaletteColor(0, 3, 1))
        slots = prefs.settingsFlow.first().customPaletteSlotPages[0]
        assertEquals(blue, slots[0])
        assertEquals(red, slots[1])
        assertEquals(null, slots[3])
        assertEquals(green, slots[6])

        // Remove slot 0 (blue) -> slot 0 becomes null without shifting slot 1 (red) or slot 6 (green)
        prefs.removeCustomPaletteColor(0, 0)
        slots = prefs.settingsFlow.first().customPaletteSlotPages[0]
        assertEquals(null, slots[0])
        assertEquals(red, slots[1])
        assertEquals(green, slots[6])
    }
}
