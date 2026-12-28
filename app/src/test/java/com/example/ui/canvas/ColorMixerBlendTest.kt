package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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

        composeRule.onNodeWithTag("mixer_readout_text").assertTextContains("#00A896 · 0%")
    }

    @Test
    fun inlineColorMixer_swirlingWithoutSecondaryPigmentShowsPromptHint() {
        composeRule.setContent {
            InkPaperTheme {
                InlineColorMixerPanel(
                    initialColorArgb = 0xFF264653L,
                    favoriteColors = listOf(0xFFE76F51L),
                    onColorChanged = {},
                    onSaveFavorite = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("拖入或点选辅色开始揉搓")

        // Swirl in the bowl with targetColorB == null -> triggers prompt hint & swatch strip pulse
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

        composeRule.onNodeWithTag("mixer_hint_text")
            .assertTextContains("请先点选或拖入第二种颜料", substring = true)

        // Selecting a secondary pigment clears the prompt hint and enters mixing mode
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

        // Swirling without secondary pigment must NOT create redundant snapshots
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
        composeRule.onNodeWithTag("mixer_readout_text").assertTextContains("$greenHex · 0%")

        // Undo 1: Restores pre-red mixed green state (mixRatio > 0%)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(greenAfterSwirl, activeColor)
        composeRule.onNodeWithTag("mixer_readout_text").assertTextContains(greenHex, substring = true)

        // Undo 2: Restores pre-swirl state (pure blue at 0%, yellow still loaded as B)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        composeRule.onNodeWithTag("mixer_readout_text").assertTextContains("#0000FF · 0%")
        composeRule.onNodeWithTag("mixer_undo_button").assertIsEnabled()

        // Undo 3: Restores initial single-color state (no redundant snapshot from repeated yellow tap)
        composeRule.onNodeWithTag("mixer_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("拖入或点选辅色开始揉搓")
        composeRule.onNodeWithTag("mixer_undo_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("mixer_reset_button").assertIsNotEnabled()

        // Mix again across multiple steps, then verify Reset restores initialBlue and clears history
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
        composeRule.onNodeWithTag("mixer_swatch_$redHex").performClick()
        composeRule.waitForIdle()
        assertNotEquals(initialBlue, activeColor)

        composeRule.onNodeWithTag("mixer_reset_button").performClick()
        composeRule.waitForIdle()
        assertEquals(initialBlue, activeColor)
        composeRule.onNodeWithTag("mixer_readout_text").assertTextContains("#0000FF · 0%")
        composeRule.onNodeWithTag("mixer_hint_text").assertTextContains("拖入或点选辅色开始揉搓")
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
        composeRule.onNodeWithTag("mixer_save_favorite_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mixer_close_button").assertIsDisplayed()

        val panelBounds = composeRule.onNodeWithTag("inline_color_mixer_panel").getUnclippedBoundsInRoot()
        val undoBounds = composeRule.onNodeWithTag("mixer_undo_button").getUnclippedBoundsInRoot()
        val resetBounds = composeRule.onNodeWithTag("mixer_reset_button").getUnclippedBoundsInRoot()
        val saveBounds = composeRule.onNodeWithTag("mixer_save_favorite_button").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("mixer_close_button").getUnclippedBoundsInRoot()

        assertTrue("Expected undo button left of reset button", undoBounds.right <= resetBounds.left + 1.dp)
        assertTrue("Expected reset button left of save button", resetBounds.right <= saveBounds.left + 1.dp)
        assertTrue("Expected save button left of close button", saveBounds.right <= closeBounds.left + 1.dp)
        assertTrue(
            "Expected all header action buttons inside panel width, close.right=${closeBounds.right}, panel.right=${panelBounds.right}",
            closeBounds.right <= panelBounds.right + 1.dp
        )
    }
}
