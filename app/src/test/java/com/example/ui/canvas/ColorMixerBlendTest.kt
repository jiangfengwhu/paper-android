package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.example.data.local.CustomPaletteWriteResult
import com.example.data.local.applyCustomPaletteSlotAssignment
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ColorMixerBlendTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun blendPigments_boundariesStrictlyReturnEndpoints() {
        val blue = Color(0xFF0000FF)
        val yellow = Color(0xFFFFFF00)

        assertEquals(blue, blendPigments(blue, yellow, 0f))
        assertEquals(blue, blendPigments(blue, yellow, -0.5f))
        assertEquals(blue, blendPigments(blue, null, 0.5f))
        assertEquals(yellow, blendPigments(blue, yellow, 1f))
        assertEquals(yellow, blendPigments(blue, yellow, 1.5f))
    }

    @Test
    fun blendPigments_blueAndYellowProduceNaturalGreenNotGray() {
        val blue = Color(0xFF0000FF)
        val yellow = Color(0xFFFFFF00)

        val mixed = blendPigments(blue, yellow, 0.5f)
        assertTrue(
            "Expected Blue + Yellow green channel (${mixed.green}) to be significantly higher than red (${mixed.red})",
            mixed.green - mixed.red > 0.18f
        )
        assertTrue(
            "Expected Blue + Yellow green channel (${mixed.green}) to be significantly higher than blue (${mixed.blue})",
            mixed.green - mixed.blue > 0.18f
        )
        assertTrue(
            "Expected Blue + Yellow mixed green channel (${mixed.green}) to remain vibrant (not dark gray)",
            mixed.green > 0.45f
        )
    }

    @Test
    fun blendPigments_redAndYellowProduceOrange() {
        val red = Color(0xFFFF0000)
        val yellow = Color(0xFFFFFF00)

        val mixed = blendPigments(red, yellow, 0.5f)
        assertTrue("Expected Orange red channel high, got ${mixed.red}", mixed.red > 0.80f)
        assertTrue("Expected Orange green channel in mid-range, got ${mixed.green}", mixed.green in 0.30f..0.75f)
        assertTrue("Expected Orange blue channel very low, got ${mixed.blue}", mixed.blue < 0.15f)
        assertTrue("Expected Orange R > G > B, got $mixed", mixed.red > mixed.green && mixed.green > mixed.blue)
    }

    @Test
    fun blendPigments_redAndBlueProducePurple() {
        val red = Color(0xFFFF0000)
        val blue = Color(0xFF0000FF)

        val mixed = blendPigments(red, blue, 0.5f)
        assertTrue(
            "Expected Purple red channel (${mixed.red}) significantly higher than green (${mixed.green})",
            mixed.red - mixed.green > 0.25f
        )
        assertTrue(
            "Expected Purple blue channel (${mixed.blue}) significantly higher than green (${mixed.green})",
            mixed.blue - mixed.green > 0.25f
        )
    }

    @Test
    fun blendPigments_whiteTintsLighterAndBlackShadesDarkerNaturally() {
        val cobalt = Color(0xFF2B59C3)
        val white = Color(0xFFFFFFFF)
        val black = Color(0xFF000000)

        val tint25 = blendPigments(cobalt, white, 0.25f)
        val tint50 = blendPigments(cobalt, white, 0.50f)
        val tint75 = blendPigments(cobalt, white, 0.75f)
        assertTrue("Expected luminance to increase monotonically when mixing white", cobalt.luminance() < tint25.luminance())
        assertTrue("Expected luminance to increase monotonically when mixing white", tint25.luminance() < tint50.luminance())
        assertTrue("Expected luminance to increase monotonically when mixing white", tint50.luminance() < tint75.luminance())
        assertTrue("Expected luminance to stay below pure white", tint75.luminance() < white.luminance())

        val shade25 = blendPigments(cobalt, black, 0.25f)
        val shade50 = blendPigments(cobalt, black, 0.50f)
        val shade75 = blendPigments(cobalt, black, 0.75f)
        assertTrue("Expected luminance to decrease monotonically when mixing black", cobalt.luminance() > shade25.luminance())
        assertTrue("Expected luminance to decrease monotonically when mixing black", shade25.luminance() > shade50.luminance())
        assertTrue("Expected luminance to decrease monotonically when mixing black", shade50.luminance() > shade75.luminance())
        assertTrue("Expected luminance to stay above pure black", shade75.luminance() > black.luminance())
    }

    @Test
    fun blendPigments_sameColorIsInvariantAndMixingIsSymmetric() {
        val teal = Color(0xFF2A9D8F)
        val coral = Color(0xFFE76F51)

        val same = blendPigments(teal, teal, 0.5f)
        assertEquals(teal.toArgb(), same.toArgb())

        val ab = blendPigments(teal, coral, 0.35f)
        val ba = blendPigments(coral, teal, 0.65f)
        assertTrue("Expected symmetric R", abs(ab.red - ba.red) < 0.01f)
        assertTrue("Expected symmetric G", abs(ab.green - ba.green) < 0.01f)
        assertTrue("Expected symmetric B", abs(ab.blue - ba.blue) < 0.01f)
    }

    @Test
    fun inlineColorMixer_externalColorSyncUpdatesBaseAAndResetsMixRatio() {
        var activeColor by mutableStateOf(0xFF1D3557L)
        val secondColor = 0xFFE9C46AL
        val secondHex = String.format("%06X", secondColor and 0xFFFFFFL)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = activeColor,
                    favoriteColors = listOf(secondColor),
                    onColorChanged = { activeColor = it },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        // Select secondary pigment and swirl to make mixRatio > 0
        composeRule.onNodeWithTag("mixer_swatch_$secondHex").performClick()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 12
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertNotEquals("Expected swirling to change active color", 0xFF1D3557L, activeColor)

        // Simulate external eyedropper pick
        val eyedropperPicked = 0xFF00A896L
        activeColor = eyedropperPicked
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mixer_readout_text").assertDoesNotExist()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
        val bowlState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertTrue(
            "Expected bowl stateDescription to reflect cleared single-color #00A896 state, got $bowlState",
            bowlState.contains("#00A896") && bowlState.contains("单色明暗微调")
        )
    }

    @Test
    fun inlineColorMixer_swirlingWithoutSecondaryPigmentImmediatelyAdjustsToneAndSupportsUndo() {
        val initialColor = 0xFF264653L
        var activeColor by mutableStateOf(initialColor)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = activeColor,
                    favoriteColors = listOf(0xFFE76F51L),
                    onColorChanged = { activeColor = it },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        // Visual hex readout capsule is removed; bowl semantics remain readable
        composeRule.onNodeWithTag("mixer_readout_text").assertDoesNotExist()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
        val initialBowlState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertTrue(initialBowlState.contains("#264653"))

        // Swirl in the bowl with targetColorB == null -> immediately adjusts single pigment tone & records undo
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 12
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()

        assertNotEquals("Expected single-color swirling to adjust color immediately", initialColor, activeColor)
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsEnabled()

        // Undo restores the exact initial single color
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialColor, activeColor)
        composeRule.onNodeWithTag("mixer_undo_button").assertIsNotEnabled()

        // Selecting a secondary pigment seamlessly enters dual-color mixing mode
        composeRule.onNodeWithTag("mixer_swatch_E76F51").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_hint_text")
            .assertTextContains("碗内打圈揉搓", substring = true)
    }

    @Test
    fun inlineColorMixer_dragCenterBeadToSpecificPaletteSlotAssignsTargetSlot() {
        val initialColor = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        var slots by mutableStateOf(listOf(0xFFE63946L, 0xFF457B9DL))
        var assignedSlotIndex: Int? = null
        var assignedArgb: Long? = null
        var liveColor = initialColor
        var closed = false

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = initialColor,
                    favoriteColors = listOf(yellow),
                    onColorChanged = { liveColor = it },
                    onSaveFavorite = {},
                    onClose = { closed = true },
                    paletteSlotColors = slots,
                    paletteSlotCount = 6,
                    onAssignColorToSlot = { idx, argb ->
                        assignedSlotIndex = idx
                        assignedArgb = argb
                        slots = slots.toMutableList().apply {
                            if (idx < size) this[idx] = argb else add(argb)
                        }
                    }
                )
            }
        }

        composeRule.onNodeWithTag("mixer_palette_slot_strip").assertIsDisplayed()

        // Mix blue + yellow
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 12
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        val mixedColor = liveColor
        assertNotEquals(initialColor, mixedColor)

        // Drag center mixed bead directly onto palette slot index 1
        val beadBounds = composeRule.onNodeWithTag("mixer_center_bead").getUnclippedBoundsInRoot()
        val slotBounds = composeRule.onNodeWithTag("mixer_palette_slot_1").getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (slotBounds.left + slotBounds.width / 2 - (beadBounds.left + beadBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (slotBounds.top + slotBounds.height / 2 - (beadBounds.top + beadBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("mixer_center_bead").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals(1, assignedSlotIndex)
        assertEquals(mixedColor, assignedArgb)
        assertEquals(mixedColor, slots[1])
        assertFalse("Dragging center bead to a palette slot must not close the mixer", closed)
    }

    @Test
    fun computeInlineMixerLayoutSpec_adaptsPortraitLandscapeAndSplitScreen() {
        val portrait = computeInlineMixerLayoutSpec(maxWidth = 360.dp, maxHeight = 800.dp)
        assertFalse(portrait.isCompactHeight)
        assertFalse(portrait.isDualColumn)
        assertEquals(148.dp, portrait.bowlOuterSize)

        val landscape360 = computeInlineMixerLayoutSpec(maxWidth = 760.dp, maxHeight = 330.dp)
        assertTrue(landscape360.isCompactHeight)
        assertTrue(landscape360.isDualColumn)
        assertEquals(108.dp, landscape360.bowlOuterSize)

        val landscape412 = computeInlineMixerLayoutSpec(maxWidth = 760.dp, maxHeight = 412.dp)
        assertTrue(landscape412.isCompactHeight)
        assertTrue(landscape412.isDualColumn)
        assertEquals(124.dp, landscape412.bowlOuterSize)

        val splitScreen = computeInlineMixerLayoutSpec(maxWidth = 360.dp, maxHeight = 360.dp)
        assertTrue(splitScreen.isCompactHeight)
        assertFalse(splitScreen.isDualColumn)
        assertTrue(splitScreen.bowlOuterSize in 108.dp..124.dp)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w800dp-h360dp-xxhdpi")
    fun inlineColorMixer_landscapeCompactHeight_usesDualColumnWithoutOverflowAndPreservesDrag() {
        val initialColor = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        var slots by mutableStateOf(listOf(0xFFE63946L, 0xFF457B9DL))
        var assignedSlotIndex: Int? = null
        var assignedArgb: Long? = null
        var liveColor = initialColor
        var closed = false

        composeRule.setContent {
            InkPaperTheme {
                Box(
                    modifier = Modifier.size(width = 800.dp, height = 360.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    InlineColorMixerPanel(
                        initialColorArgb = initialColor,
                        favoriteColors = listOf(yellow),
                        onColorChanged = { liveColor = it },
                        onSaveFavorite = {},
                        onClose = { closed = true },
                        paletteSlotColors = slots,
                        paletteSlotCount = 6,
                        onAssignColorToSlot = { idx, argb ->
                            assignedSlotIndex = idx
                            assignedArgb = argb
                            slots = slots.toMutableList().apply {
                                if (idx < size) this[idx] = argb else add(argb)
                            }
                        }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("inline_color_mixer_dual_column").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_close_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_save_favorite_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_hint_text").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_swatch_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_palette_slot_strip").assertIsDisplayed()

        val panelBounds = composeRule.onNodeWithTag("inline_color_mixer_panel").getUnclippedBoundsInRoot()
        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("mixer_close_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected landscape compact bowl diameter in 108dp..124dp, got ${bowlBounds.width}",
            bowlBounds.width in 106.dp..126.dp
        )
        assertTrue(
            "Expected dual-column mixer panel to stay compact and leave upper canvas visible (top >= 140dp), got top=${panelBounds.top}, height=${panelBounds.height}",
            panelBounds.top >= 140.dp && panelBounds.bottom <= 362.dp
        )
        assertTrue(
            "Expected close button fully inside 360dp landscape viewport, got top=${closeBounds.top}, bottom=${closeBounds.bottom}",
            closeBounds.top >= 0.dp && closeBounds.bottom <= 362.dp
        )

        // Mix blue + yellow, then drag center bead onto palette slot 1 in dual-column layout
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 12
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        val mixedColor = liveColor
        assertNotEquals(initialColor, mixedColor)

        val beadBounds = composeRule.onNodeWithTag("mixer_center_bead").getUnclippedBoundsInRoot()
        val slotBounds = composeRule.onNodeWithTag("mixer_palette_slot_1").getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (slotBounds.left + slotBounds.width / 2 - (beadBounds.left + beadBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (slotBounds.top + slotBounds.height / 2 - (beadBounds.top + beadBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("mixer_center_bead").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals(1, assignedSlotIndex)
        assertEquals(mixedColor, assignedArgb)
        assertFalse(closed)

        composeRule.onNodeWithTag("mixer_close_button").performClick()
        assertTrue("Expected close button to remain clickable in landscape dual-column mode", closed)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h360dp-xxhdpi")
    fun inlineColorMixer_narrowShortSplitScreen_fallsBackToScrollableCompactSingleColumn() {
        var closed = false

        composeRule.setContent {
            InkPaperTheme {
                Box(
                    modifier = Modifier.size(width = 360.dp, height = 360.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    InlineColorMixerPanel(
                        initialColorArgb = 0xFF2A9D8FL,
                        favoriteColors = listOf(0xFFE76F51L),
                        onColorChanged = {},
                        onSaveFavorite = {},
                        onClose = { closed = true }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("inline_color_mixer_compact_scroll_column").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_color_mixer_scroll_body").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_close_button").assertIsDisplayed()

        val panelBounds = composeRule.onNodeWithTag("inline_color_mixer_panel").getUnclippedBoundsInRoot()
        val bowlBounds = composeRule.onNodeWithTag("color_mixer_bowl").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected split-screen bowl diameter shrunk to 108dp..124dp, got ${bowlBounds.width}",
            bowlBounds.width in 106.dp..126.dp
        )
        assertTrue(
            "Expected split-screen panel height bounded below 260dp, got ${panelBounds.height}",
            panelBounds.height <= 260.dp
        )

        composeRule.onNodeWithTag("mixer_close_button").performClick()
        assertTrue(closed)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi")
    fun inlineColorMixer_multiPageSwitcherAssignsExactSlotAndShowsRealDuplicateFeedback() {
        val initialColor = 0xFF3A86FFL
        val existingOnPage1 = 0xFFE63946L
        var slotPages by mutableStateOf<List<List<Long?>>>(
            listOf(
                listOf(existingOnPage1, null, null, null, null, null, null, null),
                List(8) { null }
            )
        )
        var selectedPage by mutableStateOf(0)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = initialColor,
                    favoriteColors = listOf(existingOnPage1),
                    onColorChanged = {},
                    onSaveFavorite = {},
                    onClose = {},
                    customPaletteSlotPages = slotPages,
                    selectedCustomPageIndex = selectedPage,
                    onSelectCustomPageIndex = { selectedPage = it },
                    onSaveFavoriteWithResult = { pageIdx, argb ->
                        val page = slotPages[pageIdx]
                        val dupIdx = page.indexOfFirst { it == argb }
                        if (dupIdx >= 0) {
                            CustomPaletteWriteResult.DuplicateInPage(pageIdx, dupIdx, argb)
                        } else {
                            val emptyIdx = page.indexOfFirst { it == null }.takeIf { it >= 0 } ?: 0
                            val (updated, result) = applyCustomPaletteSlotAssignment(slotPages, pageIdx, emptyIdx, argb)
                            slotPages = updated
                            result
                        }
                    },
                    onAssignColorToSlotWithResult = { pageIdx, slotIdx, argb ->
                        val (updated, result) = applyCustomPaletteSlotAssignment(slotPages, pageIdx, slotIdx, argb)
                        slotPages = updated
                        result
                    }
                )
            }
        }

        // Verify multi-page switcher is visible on 360dp narrow width and all 8 slots remain unsqueezed
        composeRule.onNodeWithTag("mixer_palette_page_switcher").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_palette_page_indicator").assertTextContains("1/2")
        val slot0Bounds = composeRule.onNodeWithTag("mixer_palette_slot_0").getUnclippedBoundsInRoot()
        val slot7Bounds = composeRule.onNodeWithTag("mixer_palette_slot_7").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 8 slots to remain comfortably sized on 360dp narrow width, got slot0=${slot0Bounds.width}, slot7=${slot7Bounds.width}",
            slot0Bounds.width >= 20.dp && slot7Bounds.width >= 20.dp
        )

        // Switch to page 2 and drag center bead directly to empty slot 4
        composeRule.onNodeWithTag("mixer_palette_next_page_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, selectedPage)
        composeRule.onNodeWithTag("mixer_palette_page_indicator").assertTextContains("2/2")

        val beadBounds = composeRule.onNodeWithTag("mixer_center_bead").getUnclippedBoundsInRoot()
        val slot4Bounds = composeRule.onNodeWithTag("mixer_palette_slot_4").getUnclippedBoundsInRoot()
        val dx = with(composeRule.density) {
            (slot4Bounds.left + slot4Bounds.width / 2 - (beadBounds.left + beadBounds.width / 2)).toPx()
        }
        val dy = with(composeRule.density) {
            (slot4Bounds.top + slot4Bounds.height / 2 - (beadBounds.top + beadBounds.height / 2)).toPx()
        }
        composeRule.onNodeWithTag("mixer_center_bead").performTouchInput {
            down(center)
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            moveBy(Offset(dx * 0.5f, dy * 0.5f))
            up()
        }
        composeRule.waitForIdle()

        // Verify exact slot 4 on page 2 was written without filling slots 0..3, and green saved badge appears
        assertEquals(listOf(null, null, null, null, initialColor, null, null, null), slotPages[1])
        composeRule.onNodeWithTag("mixer_saved_feedback_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_duplicate_feedback_badge").assertDoesNotExist()

        // Clicking save again with the same color on page 2 must NOT show green saved badge; must show duplicate feedback and highlight slot 4
        composeRule.onNodeWithTag("mixer_save_favorite_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_saved_feedback_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("mixer_duplicate_feedback_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_palette_slot_duplicate_marker_4", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf(null, null, null, null, initialColor, null, null, null), slotPages[1])
    }

    @Test
    fun subtractiveSwirlAnchors_blueAndYellowStayVibrantGreenWithoutGrayMud() {
        val blue = Color(0xFF0000FF)
        val yellow = Color(0xFFFFFF00)

        val anchors = computeSubtractiveSwirlAnchors(blue, yellow)
        assertEquals(blue.toArgb(), sampleSubtractiveSwirlColor(anchors, 0f).toArgb())
        assertEquals(blendPigments(blue, yellow, 0.25f).toArgb(), sampleSubtractiveSwirlColor(anchors, 0.25f).toArgb())
        assertEquals(blendPigments(blue, yellow, 0.50f).toArgb(), sampleSubtractiveSwirlColor(anchors, 0.50f).toArgb())
        assertEquals(blendPigments(blue, yellow, 0.75f).toArgb(), sampleSubtractiveSwirlColor(anchors, 0.75f).toArgb())
        assertEquals(yellow.toArgb(), sampleSubtractiveSwirlColor(anchors, 1f).toArgb())

        // Sample across the mid-range where naive sRGB mix(blue, yellow, t) turns muddy gray
        for (t in listOf(0.375f, 0.50f, 0.625f)) {
            val sampled = sampleSubtractiveSwirlColor(anchors, t)
            assertTrue(
                "Expected subtractive swirl at t=$t to stay green-dominant over red, got $sampled",
                sampled.green - sampled.red > 0.12f
            )
            assertTrue(
                "Expected subtractive swirl at t=$t to stay green-dominant over blue, got $sampled",
                sampled.green - sampled.blue > 0.12f
            )
            assertTrue(
                "Expected subtractive swirl at t=$t to remain vibrant, got $sampled",
                sampled.green > 0.45f
            )
        }

        // Single-color initial state must stay pure colorA across all t without flicker
        val singleAnchors = computeSubtractiveSwirlAnchors(blue, null)
        for (t in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            assertEquals(blue.toArgb(), sampleSubtractiveSwirlColor(singleAnchors, t).toArgb())
        }

        // Verify AGSL shader binds all 3 intermediate subtractive uniforms and uses 5-anchor ramp
        assertTrue(AGSL_PIGMENT_SWIRL_SHADER.contains("uniform float3 uMix25;"))
        assertTrue(AGSL_PIGMENT_SWIRL_SHADER.contains("uniform float3 uMix50;"))
        assertTrue(AGSL_PIGMENT_SWIRL_SHADER.contains("uniform float3 uMix75;"))
        assertTrue(AGSL_PIGMENT_SWIRL_SHADER.contains("sampleSubtractiveRamp("))
        assertFalse(AGSL_PIGMENT_SWIRL_SHADER.contains("mix(uColorA, uColorB"))
    }

    @Test
    fun mixerHistoryStack_enforcesMaxCapacityAndDeduplicatesEquivalentSnapshots() {
        val stack = mutableListOf<MixerBowlSnapshot>()
        val base = Color(0xFF0000FF)
        val second = Color(0xFFFFFF00)

        for (i in 0 until 25) {
            stack.pushBoundedSnapshot(
                MixerBowlSnapshot(
                    colorA = base,
                    colorB = second,
                    mixRatio = i / 25f,
                    activeSlot = 1
                )
            )
        }
        assertEquals(MAX_MIXER_HISTORY_STEPS, stack.size)
        assertEquals(5 / 25f, stack.first().mixRatio, 1e-4f)
        assertEquals(24 / 25f, stack.last().mixRatio, 1e-4f)

        // Pushing an equivalent snapshot at the top should be a no-op
        stack.pushBoundedSnapshot(
            MixerBowlSnapshot(
                colorA = base,
                colorB = second,
                mixRatio = 24 / 25f + 1e-5f,
                activeSlot = 1
            )
        )
        assertEquals(MAX_MIXER_HISTORY_STEPS, stack.size)
    }

    @Test
    fun inlineColorMixer_dropSwirlUndoAndResetRestoreExactStates() {
        val initialBlue = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val red = 0xFFFF0000L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        val redHex = String.format("%06X", red and 0xFFFFFFL)
        var activeColor by mutableStateOf(initialBlue)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = activeColor,
                    favoriteColors = listOf(yellow, red),
                    onColorChanged = { activeColor = it },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        // Initially both Undo and Reset are disabled
        composeRule.onNodeWithTag("mixer_undo_button").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsDisplayed().assertIsNotEnabled()

        // Swirling without secondary pigment immediately adjusts tone and records an undo snapshot
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 10
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertNotEquals("Expected single-color swirl to adjust tone", initialBlue, activeColor)
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsEnabled()

        // Undoing single-color swirl restores exact initial state
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        composeRule.onNodeWithTag("mixer_undo_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsNotEnabled()

        // Step 1: Select yellow secondary pigment (enables Undo & Reset)
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsEnabled()

        // Tapping the exact same yellow swatch again at mixRatio == 0f must NOT push a duplicate snapshot
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()

        // Step 2: Swirl bowl to blend blue + yellow into green
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 12
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        val greenAfterSwirl = activeColor
        assertNotEquals("Expected swirling blue+yellow to produce a new color", initialBlue, greenAfterSwirl)

        // Step 3: Drop/tap red pigment -> solidifies green as base A, resets mixRatio to 0%
        composeRule.onNodeWithTag("mixer_swatch_$redHex").performClick()
        composeRule.waitForIdle()
        val greenHex = String.format("#%06X", greenAfterSwirl and 0xFFFFFFL)
        fun currentBowlState(): String = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertTrue(currentBowlState().contains("$greenHex · 0%"))

        // Undo 1: Restores pre-red mixed green state (mixRatio > 0%)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(greenAfterSwirl, activeColor)
        assertTrue(currentBowlState().contains(greenHex))

        // Undo 2: Restores pre-swirl state (pure blue at 0%, yellow still loaded as B)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        assertTrue(currentBowlState().contains("#0000FF · 0%"))
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()

        // Undo 3: Restores initial single-color state (no redundant snapshot from repeated yellow tap)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
        composeRule.onNodeWithTag("mixer_undo_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsNotEnabled()

        // Mix again across multiple steps, then verify Reset is undoable and preserves full history
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 12
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        val mixedBeforeRed = activeColor
        assertNotEquals(initialBlue, mixedBeforeRed)

        composeRule.onNodeWithTag("mixer_swatch_$redHex").performClick()
        composeRule.waitForIdle()
        val preResetColor = activeColor
        assertEquals(mixedBeforeRed, preResetColor)

        // Reset restores initialBlue, displays undoable feedback badge, and keeps Undo enabled
        composeRule.onNodeWithTag("mixer_reset_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        assertTrue(currentBowlState().contains("#0000FF"))
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
        composeRule.onNodeWithTag("mixer_reset_feedback_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_reset_feedback_badge").onChild().assertTextContains("已重置，可撤销")
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsNotEnabled()

        // First Undo after Reset restores the exact pre-reset recipe (green base A + red B at 0%)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(preResetColor, activeColor)
        val preResetHex = String.format("#%06X", preResetColor and 0xFFFFFFL)
        assertTrue(currentBowlState().contains("$preResetHex · 0%"))
        composeRule.onNodeWithTag("mixer_reset_button").assertIsEnabled()
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()

        // Second Undo continues unwinding earlier steps (pre-red swirled blue+yellow state)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(mixedBeforeRed, activeColor)
        assertTrue(currentBowlState().contains(preResetHex))

        // Third Undo restores pre-swirl state (pure blue at 0% with yellow loaded as B)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        assertTrue(currentBowlState().contains("#0000FF · 0%"))
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()

        // Fourth Undo restores initial clean state
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        composeRule.onNodeWithTag("mixer_undo_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsNotEnabled()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h360dp-xxhdpi")
    fun inlineColorMixer_compactHeaderRow_placesUndoAndResetLeftOfSaveWithoutOverflow() {
        composeRule.setContent {
            InkPaperTheme {
                Box(
                    modifier = Modifier.size(width = 360.dp, height = 360.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    InlineColorMixerPanel(
                        initialColorArgb = 0xFF2A9D8FL,
                        favoriteColors = listOf(0xFFE76F51L),
                        onColorChanged = {},
                        onSaveFavorite = {},
                        onClose = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("mixer_undo_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_undo_reset_divider").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_save_favorite_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_close_button").assertIsDisplayed()

        val panelBounds = composeRule.onNodeWithTag("inline_color_mixer_panel").getUnclippedBoundsInRoot()
        val undoBounds = composeRule.onNodeWithTag("mixer_undo_button").getUnclippedBoundsInRoot()
        val resetBounds = composeRule.onNodeWithTag("mixer_reset_button").getUnclippedBoundsInRoot()
        val saveBounds = composeRule.onNodeWithTag("mixer_save_favorite_button").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("mixer_close_button").getUnclippedBoundsInRoot()

        for ((name, bounds) in listOf(
            "undo" to undoBounds,
            "reset" to resetBounds,
            "save" to saveBounds,
            "close" to closeBounds
        )) {
            assertTrue("Expected compact $name button width >= 48.dp, got ${bounds.width}", bounds.width >= 47.5.dp)
            assertTrue("Expected compact $name button height >= 48.dp, got ${bounds.height}", bounds.height >= 47.5.dp)
        }

        val undoResetGap = resetBounds.left - undoBounds.right
        val undoResetCenterDist = (resetBounds.left + resetBounds.width / 2) - (undoBounds.left + undoBounds.width / 2)
        assertTrue("Expected clear gap (>= 8.dp) between undo and reset buttons, got $undoResetGap", undoResetGap >= 8.dp)
        assertTrue(
            "Expected center distance between undo and reset >= 56.dp, got $undoResetCenterDist",
            undoResetCenterDist >= 56.dp
        )

        assertTrue("Expected undo button left of reset button", undoBounds.right <= resetBounds.left + 1.dp)
        assertTrue("Expected reset button left of save button", resetBounds.right <= saveBounds.left + 1.dp)
        assertTrue("Expected save button left of close button", saveBounds.right <= closeBounds.left + 1.dp)
        assertTrue(
            "Expected all header action buttons inside panel width, close.right=${closeBounds.right}, panel.right=${panelBounds.right}",
            closeBounds.right <= panelBounds.right + 1.dp
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
    fun inlineColorMixer_portraitHeaderAndPaletteControlsMeet48dpTargetsAndNonOverlappingNarrowSlots() {
        val slotPages = listOf(
            listOf(0xFFE63946L, 0xFF457B9DL, null, null, null, null, null, null),
            List(8) { null }
        )

        composeRule.setContent {
            InkPaperTheme {
                Box(
                    modifier = Modifier.size(width = 411.dp, height = 891.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    InlineColorMixerPanel(
                        initialColorArgb = 0xFF3A86FFL,
                        favoriteColors = listOf(0xFFE63946L),
                        onColorChanged = {},
                        onSaveFavorite = {},
                        onClose = {},
                        customPaletteSlotPages = slotPages,
                        selectedCustomPageIndex = 0
                    )
                }
            }
        }

        // Verify all 4 portrait header buttons meet 48dp x 48dp and undo-reset spacing is clear
        for (tag in listOf(
            "mixer_undo_button",
            "mixer_reset_button",
            "mixer_save_favorite_button",
            "mixer_close_button"
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("Expected $tag width >= 48.dp, got ${bounds.width}", bounds.width >= 47.5.dp)
            assertTrue("Expected $tag height >= 48.dp, got ${bounds.height}", bounds.height >= 47.5.dp)
        }
        val undoBounds = composeRule.onNodeWithTag("mixer_undo_button").getUnclippedBoundsInRoot()
        val resetBounds = composeRule.onNodeWithTag("mixer_reset_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected portrait undo-reset gap >= 10.dp, got ${resetBounds.left - undoBounds.right}",
            resetBounds.left - undoBounds.right >= 10.dp
        )

        // Verify palette prev/next page buttons meet 48dp x 48dp without overlapping each other
        val prevBounds = composeRule.onNodeWithTag("mixer_palette_prev_page_button").getUnclippedBoundsInRoot()
        val nextBounds = composeRule.onNodeWithTag("mixer_palette_next_page_button").getUnclippedBoundsInRoot()
        assertTrue("Expected prev page button width >= 48.dp, got ${prevBounds.width}", prevBounds.width >= 47.5.dp)
        assertTrue("Expected prev page button height >= 48.dp, got ${prevBounds.height}", prevBounds.height >= 47.5.dp)
        assertTrue("Expected next page button width >= 48.dp, got ${nextBounds.width}", nextBounds.width >= 47.5.dp)
        assertTrue("Expected next page button height >= 48.dp, got ${nextBounds.height}", nextBounds.height >= 47.5.dp)
        assertTrue(
            "Expected prev and next page buttons not to overlap, prev.right=${prevBounds.right}, next.left=${nextBounds.left}",
            prevBounds.right <= nextBounds.left + 1.dp
        )

        // Verify 8 slots on phone width have >= 48dp height and width clamped to pitch without overlap
        val slot0Bounds = composeRule.onNodeWithTag("mixer_palette_slot_0").getUnclippedBoundsInRoot()
        val slot1Bounds = composeRule.onNodeWithTag("mixer_palette_slot_1").getUnclippedBoundsInRoot()
        val slotPitch = (slot1Bounds.left + slot1Bounds.width / 2) - (slot0Bounds.left + slot0Bounds.width / 2)
        assertTrue("Expected slot 0 height >= 48.dp, got ${slot0Bounds.height}", slot0Bounds.height >= 47.5.dp)
        assertTrue("Expected slot 1 height >= 48.dp, got ${slot1Bounds.height}", slot1Bounds.height >= 47.5.dp)
        assertTrue(
            "Expected slot 0 width (${slot0Bounds.width}) <= pitch ($slotPitch) + 1.dp to prevent overlap",
            slot0Bounds.width <= slotPitch + 1.dp
        )
        assertTrue(
            "Expected adjacent palette slots not to overlap, slot0.right=${slot0Bounds.right}, slot1.left=${slot1Bounds.left}",
            slot0Bounds.right <= slot1Bounds.left + 1.dp
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w800dp-h360dp-xxhdpi")
    fun inlineColorMixer_widePaletteSlotsAndCompactSwatchesMeet48dpAndA11yButtonOnClickSemantics() {
        val initialBlue = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)

        composeRule.setContent {
            InkPaperTheme {
                Box(
                    modifier = Modifier.size(width = 800.dp, height = 360.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    InlineColorMixerPanel(
                        initialColorArgb = initialBlue,
                        favoriteColors = listOf(yellow),
                        onColorChanged = {},
                        onSaveFavorite = {},
                        onClose = {},
                        paletteSlotColors = listOf(0xFFE63946L, 0xFF457B9DL),
                        paletteSlotCount = 4
                    )
                }
            }
        }

        // On wide layout with 4 slots, each palette slot reaches full 48dp x 48dp touch target
        val slot0Bounds = composeRule.onNodeWithTag("mixer_palette_slot_0").getUnclippedBoundsInRoot()
        assertTrue("Expected wide palette slot 0 width >= 48.dp, got ${slot0Bounds.width}", slot0Bounds.width >= 47.5.dp)
        assertTrue("Expected wide palette slot 0 height >= 48.dp, got ${slot0Bounds.height}", slot0Bounds.height >= 47.5.dp)

        // In compact height mode, source pigment swatches still preserve >= 48dp x 48dp touch target
        val swatchNode = composeRule.onNodeWithTag("mixer_swatch_$yellowHex")
        swatchNode.assertIsDisplayed()
        val swatchBounds = swatchNode.getUnclippedBoundsInRoot()
        assertTrue("Expected compact swatch width >= 48.dp, got ${swatchBounds.width}", swatchBounds.width >= 47.5.dp)
        assertTrue("Expected compact swatch height >= 48.dp, got ${swatchBounds.height}", swatchBounds.height >= 47.5.dp)

        // Verify Role.Button and OnClick semantics action with label "选用此颜色"
        swatchNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val onClickAction = swatchNode.fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertEquals("选用此颜色", onClickAction.label)

        // Executing accessibility OnClick action loads the pigment into the bowl
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗 · 拖入辅色可双色融合")
        swatchNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)
    }

    @Test
    fun inlineColorMixer_swirlDragEmitsLiveOnColorChangedBeforeReleaseAndPreservesTargetB() {
        val initialBlue = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        val emittedColors = mutableListOf<Long>()
        var activeColor by mutableStateOf(initialBlue)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = activeColor,
                    favoriteColors = listOf(yellow),
                    onColorChanged = {
                        emittedColors.add(it)
                        activeColor = it
                    },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        // Load secondary pigment (mixRatio = 0f -> still pure blue, no color change emitted)
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()
        emittedColors.clear()

        // Multi-step clockwise drag WITHOUT releasing: must fire onColorChanged in real time
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 8
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (0.5f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        assertTrue("Expected live onColorChanged callbacks while swirl drag is in progress", emittedColors.isNotEmpty())
        val midDragColor1 = emittedColors.last()
        assertNotEquals("Expected mid-drag color to differ from initial blue", initialBlue, midDragColor1)
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)

        // Continue dragging before finger lift -> receives updated live color and preserves targetColorB
        val emittedCountAfterFirstArc = emittedColors.size
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val steps = 8
            for (i in 1..steps) {
                val angle = (0.5f * PI.toFloat()) + (i.toFloat() / steps) * (0.5f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        assertTrue("Expected additional live onColorChanged callback on continued drag", emittedColors.size > emittedCountAfterFirstArc)
        val midDragColor2 = emittedColors.last()
        assertNotEquals("Expected continued drag to advance mixed color", midDragColor1, midDragColor2)
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)

        // Release finger -> keeps final mixed color synced without resetting targetColorB
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertEquals(midDragColor2, activeColor)
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)

        // Second drag ended via cancel() -> also syncs live mid-drag and preserves targetColorB
        val colorBeforeSecondDrag = activeColor
        emittedColors.clear()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 10
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        assertTrue("Expected live callbacks mid-drag before cancel", emittedColors.isNotEmpty())
        assertNotEquals("Expected color mid-drag before cancel to differ from previous color", colorBeforeSecondDrag, emittedColors.last())

        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            cancel()
        }
        composeRule.waitForIdle()
        assertEquals(emittedColors.last(), activeColor)
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)
    }

    @Test
    fun inlineColorMixer_dualColorClockwiseAdvancesAndCounterClockwiseRewindsToZero() {
        val initialBlue = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        var activeColor by mutableStateOf(initialBlue)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = activeColor,
                    favoriteColors = listOf(yellow),
                    onColorChanged = { activeColor = it },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()

        fun currentBowlState(): String = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]

        // Swirling counter-clockwise from 0% stays clamped at 0% (pure base A)
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 12
            for (i in 1..steps) {
                val angle = -(i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Expected counter-clockwise swirl from 0% to stay at initial blue", initialBlue, activeColor)
        assertTrue("Expected mixRatio to remain at 0%, got ${currentBowlState()}", currentBowlState().contains("· 0%"))

        // Swirl clockwise to advance mixRatio well past 0%
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 16
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (1.5f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        val mixedAfterClockwise = activeColor
        assertNotEquals("Expected clockwise swirl to blend blue and yellow", initialBlue, mixedAfterClockwise)
        assertFalse("Expected mixRatio > 0% after clockwise swirl, got ${currentBowlState()}", currentBowlState().contains("· 0%"))

        // Swirl counter-clockwise to smoothly rewind mixRatio all the way back to 0%
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 24
            for (i in 1..steps) {
                val angle = -(i.toFloat() / steps) * (3f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Expected counter-clockwise rewind to restore pure initial blue", initialBlue, activeColor)
        assertTrue("Expected mixRatio to rewind back to 0%, got ${currentBowlState()}", currentBowlState().contains("· 0%"))
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)
    }

    @Test
    fun inlineColorMixer_dualColorBothBoundsTriggerSingleLongPressAndPreserveSingleUndoSnapshot() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val fakeHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                recordedHaptics.add(hapticFeedbackType)
            }
        }
        val initialBlue = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        var activeColor by mutableStateOf(initialBlue)

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides fakeHaptic) {
                InkPaperTheme {
                    InlineColorMixerPanel(
                        initialColorArgb = activeColor,
                        favoriteColors = listOf(yellow),
                        onColorChanged = { activeColor = it },
                        onSaveFavorite = {},
                        onClose = {}
                    )
                }
            }
        }

        // Load yellow secondary pigment (pushes 1 snapshot: pure blue single-color -> dual-color at 0%)
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()

        fun currentBowlState(): String = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]

        // Single continuous drag: clockwise to 100%, continue pushing at 100%, then reverse counter-clockwise all the way back to 0% and keep pushing
        recordedHaptics.clear()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val cwSteps = 48
            for (i in 1..cwSteps) {
                val angle = (i.toFloat() / cwSteps) * (6f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        assertEquals("Expected mixRatio 100% to equal pure yellow", yellow, activeColor)
        assertEquals(
            "Expected exactly one LongPress haptic upon reaching upper bound 1f",
            1,
            recordedHaptics.count { it == HapticFeedbackType.LongPress }
        )

        val countAtUpperBound = recordedHaptics.size
        // Continue clockwise at 1f -> zero additional haptics
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val steps = 16
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (2f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        assertEquals("Expected no repeated haptics while pushing past 1f", countAtUpperBound, recordedHaptics.size)

        // Reverse counter-clockwise all the way back to 0f within the same drag (even multiple of PI ends continuously at angle 0)
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val ccwSteps = 64
            for (i in 1..ccwSteps) {
                val angle = -(i.toFloat() / ccwSteps) * (8f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        assertEquals("Expected rewinding to 0f to restore pure initial blue", initialBlue, activeColor)
        assertTrue("Expected bowl state at 0%, got ${currentBowlState()}", currentBowlState().contains("· 0%"))
        assertEquals(
            "Expected exactly two LongPress haptics total (once at 1f and once at 0f)",
            2,
            recordedHaptics.count { it == HapticFeedbackType.LongPress }
        )
        assertTrue(
            "Expected TextHandleMove ticks when leaving 1f boundary towards 0f",
            recordedHaptics.count { it == HapticFeedbackType.TextHandleMove } > 0
        )

        val countAtLowerBound = recordedHaptics.size
        // Continue counter-clockwise at 0f -> zero additional haptics, then release
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val steps = 16
            for (i in 1..steps) {
                val angle = -(i.toFloat() / steps) * (2f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Expected no repeated haptics while pushing past 0f", countAtLowerBound, recordedHaptics.size)

        // Because the drag started at 0% and ended back at 0%, finishSwirlDrag should remove the redundant drag snapshot:
        // a single Undo must unwind the yellow selection itself back to single-color mode!
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
        composeRule.onNodeWithTag("mixer_undo_button").assertIsNotEnabled()

        // Now re-select yellow and perform a single drag that goes clockwise then partially counter-clockwise (ending > 0%):
        // must push ONLY ONE snapshot for the entire drag!
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val cwSteps = 16
            for (i in 1..cwSteps) {
                val angle = (i.toFloat() / cwSteps) * (2f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            val ccwSteps = 8
            for (i in 1..ccwSteps) {
                val angle = (2f * PI.toFloat()) - (i.toFloat() / ccwSteps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertNotEquals("Expected partial rewind drag to end at a mixed color", initialBlue, activeColor)

        // First Undo restores pre-drag dual-color 0% state (proving only 1 snapshot was pushed for the drag)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        assertTrue(currentBowlState().contains("#0000FF · 0%"))
        // Second Undo restores initial single-color state
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_undo_button").assertIsNotEnabled()
    }

    @Test
    fun inlineColorMixer_highFrequencyLiveSyncIgnoresStaleAsyncEchoWithoutResettingTargetB() {
        val initialBlue = 0xFF0000FFL
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        val emittedColors = mutableListOf<Long>()
        var hostInitialColor by mutableStateOf(initialBlue)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = hostInitialColor,
                    favoriteColors = listOf(yellow),
                    onColorChanged = { argb ->
                        emittedColors.add(argb)
                        // Deliberately do NOT echo immediately to simulate queued async ViewModel updates
                    },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()
        emittedColors.clear()

        // Emit > 20 distinct live colors across continuous drag increments before releasing
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
        }
        for (segment in 0 until 24) {
            composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
                val radius = minOf(width, height) * 0.42f
                val angle = ((segment + 1).toFloat() / 24f) * (3f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            composeRule.waitForIdle()
        }
        assertTrue(
            "Expected > 16 distinct live color emissions during continuous drag, got ${emittedColors.size}",
            emittedColors.size > 16
        )

        // Deliver the very first stale emitted color asynchronously while still dragging -> must NOT reset targetColorB/mixRatio
        val earliestEmitted = emittedColors.first()
        hostInitialColor = earliestEmitted
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)
        val midState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertFalse("Expected stale async echo mid-drag not to reset mixRatio to 0%, got $midState", midState.contains("· 0%"))

        // Release drag, then deliver another older emitted color from > 16 emissions ago -> pendingEmittedArgbs still protects it
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        hostInitialColor = emittedColors[1]
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)
        val postDragState = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertFalse("Expected stale async echo after drag not to reset mixRatio to 0%, got $postDragState", postDragState.contains("· 0%"))
    }

    @Test
    fun inlineColorMixer_boundaryStopsRepeatedHapticsUntilDirectionReverses() {
        val recordedHaptics = mutableListOf<HapticFeedbackType>()
        val fakeHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                recordedHaptics.add(hapticFeedbackType)
            }
        }
        val nearLightColor = 0xFFE6EDF2L
        val yellow = 0xFFFFFF00L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        var activeColor by mutableStateOf(nearLightColor)

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides fakeHaptic) {
                InkPaperTheme {
                    InlineColorMixerPanel(
                        initialColorArgb = activeColor,
                        favoriteColors = listOf(yellow),
                        onColorChanged = { activeColor = it },
                        onSaveFavorite = {},
                        onClose = {}
                    )
                }
            }
        }

        // Single-color mode: spin clockwise well past upper lightness clamp (0.94f)
        recordedHaptics.clear()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 24
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (4f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        val countAtUpperBound = recordedHaptics.size
        assertTrue("Expected boundary stop haptic to fire once when hitting upper lightness bound", recordedHaptics.contains(HapticFeedbackType.LongPress))

        // Continue spinning in the SAME clockwise direction while clamped -> ZERO additional haptics
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val steps = 24
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (4f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            "Expected no repeated haptic ticks while continuing clockwise at upper lightness bound",
            countAtUpperBound,
            recordedHaptics.size
        )

        // Reverse direction (counter-clockwise) -> leaves boundary and resumes TextHandleMove ticks
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val steps = 16
            for (i in 1..steps) {
                val angle = -(i.toFloat() / steps) * (2f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected haptic ticks to resume after reversing away from lightness boundary",
            recordedHaptics.size > countAtUpperBound
        )

        // Dual-color mode: reach mixRatio == 1f, then continue swirling -> ZERO additional haptics
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()
        recordedHaptics.clear()
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 48
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (6f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
        }
        composeRule.waitForIdle()
        val countAtFullMix = recordedHaptics.size
        assertTrue("Expected boundary stop haptic upon reaching 100% dual-color mix", recordedHaptics.contains(HapticFeedbackType.LongPress))

        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            val steps = 24
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * (4f * PI.toFloat())
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        assertEquals(
            "Expected no repeated haptic ticks after dual-color mixRatio reaches 1f",
            countAtFullMix,
            recordedHaptics.size
        )
    }

    @Test
    fun inlineColorMixer_externalColorChangeClearsTargetColorBAndResetsActiveSlot() {
        val initialBlue = 0xFF1D3557L
        val yellow = 0xFFE9C46AL
        val coral = 0xFFE76F51L
        val yellowHex = String.format("%06X", yellow and 0xFFFFFFL)
        val coralHex = String.format("%06X", coral and 0xFFFFFFL)
        var externalColor by mutableStateOf(initialBlue)

        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = externalColor,
                    favoriteColors = listOf(yellow, coral),
                    onColorChanged = { externalColor = it },
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        // Enter dual-color mode with yellow as secondary pigment
        composeRule.onNodeWithTag("mixer_swatch_$yellowHex").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)

        // Swirl -> self-emitted color updates externalColor, must NOT clear targetColorB
        composeRule.onNodeWithTag("color_mixer_bowl").performTouchInput {
            val radius = minOf(width, height) * 0.42f
            down(Offset(centerX + radius, centerY))
            val steps = 10
            for (i in 1..steps) {
                val angle = (i.toFloat() / steps) * PI.toFloat()
                moveTo(Offset(centerX + cos(angle) * radius, centerY + sin(angle) * radius))
            }
            up()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内打圈揉搓", substring = true)

        // Simulate external color selection (e.g., eyedropper) -> clears targetColorB and resets activeSlot = 0
        val externalPicked = 0xFF00A896L
        externalColor = externalPicked
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
        val bowlStateAfterExternal = composeRule.onNodeWithTag("color_mixer_bowl")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertTrue(
            "Expected single-color state after external pick, got $bowlStateAfterExternal",
            bowlStateAfterExternal.contains("#00A896") && bowlStateAfterExternal.contains("单色明暗微调")
        )

        // Because activeSlot was reset to 0, tapping coral replaces base A cleanly without reviving old yellow B
        composeRule.onNodeWithTag("mixer_swatch_$coralHex").performClick()
        composeRule.waitForIdle()
        assertEquals(coral, externalColor)
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("碗内揉搓调明暗", substring = true)
    }
}
