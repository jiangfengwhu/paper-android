package com.example.ui.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperNoteLayoutSpec
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class NoteImeZoomContrastAndPhotoLayerTest {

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
    fun reconcileListRowTextFieldValue_preservesImeCompositionWhenRowTextUnchanged() {
        val composingValue = TextFieldValue(
            text = "nihao",
            selection = TextRange(5),
            composition = TextRange(0, 5)
        )
        val reconciled = reconcileListRowTextFieldValue(
            cached = composingValue,
            rowText = "nihao"
        )
        assertEquals(
            "IME composition must be preserved across recompositions when row text is unchanged",
            TextRange(0, 5),
            reconciled.composition
        )
        assertEquals(TextRange(5), reconciled.selection)
        assertEquals("nihao", reconciled.text)

        // When external split/merge changes row text, composition resets cleanly and selection clamps
        val externallyChanged = reconcileListRowTextFieldValue(
            cached = composingValue,
            rowText = "ni"
        )
        assertNull("External text change should clear stale IME composition", externallyChanged.composition)
        assertEquals(TextRange(2), externallyChanged.selection)
        assertEquals("ni", externallyChanged.text)

        // Initial null cache places caret at end with null composition
        val initial = reconcileListRowTextFieldValue(cached = null, rowText = "买牛奶")
        assertNull(initial.composition)
        assertEquals(TextRange(3), initial.selection)
        assertEquals("买牛奶", initial.text)
    }

    @Test
    fun inlineListEditor_continuousChineseInputAndLineSplit_savesIntactChecklist() {
        var savedText: String? = null
        var savedStyle: NoteBlockStyle? = null
        val initialNote = CanvasTextNote(
            id = "checklist-ime-1",
            x = 0.12f,
            y = 0.22f,
            text = "- [ ] ",
            blockStyle = NoteBlockStyle.CHECKLIST.name,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 18f
        )

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = initialNote,
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L, 0xFFFFFFFFL),
                    containerWidthPx = 1080f,
                    containerHeightPx = 1920f,
                    viewportState = CanvasViewportState(),
                    paperBaseColorInt = 0xFFFAF8F5.toInt(),
                    onDismiss = {},
                    onSave = { text, _, _, _, _, style ->
                        savedText = text
                        savedStyle = style
                    },
                    onDelete = null
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_0").performTextInput("准备周会材料")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_0").performTextInput("\n")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_1").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_row_input_1").performTextInput("确认设计稿")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()

        assertEquals(NoteBlockStyle.CHECKLIST, savedStyle)
        assertEquals("- [ ] 准备周会材料\n- [ ] 确认设计稿", savedText)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun zoomedFloatingTextNoteItem_expandsBeyondParentWidthWithoutAbnormalWrapping() {
        val longText = "这是一段用于验证画布放大后便签不会受限于屏幕宽度而异常折行的测试文本内容"
        val note = CanvasTextNote(
            id = "zoom-note-1",
            x = 0.05f,
            y = 0.15f,
            text = longText,
            blockStyle = NoteBlockStyle.BODY.name,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 18f
        )
        val containerWidthDp = 390.dp
        val containerHeightDp = 700.dp
        val zoomScale = 2.5f
        var measuredDensity = 1f

        composeRule.setContent {
            InkPaperTheme {
                val density = LocalDensity.current
                measuredDensity = density.density
                val containerWidthPx = with(density) { containerWidthDp.toPx() }
                val containerHeightPx = with(density) { containerHeightDp.toPx() }
                Box(modifier = Modifier.size(containerWidthDp, containerHeightDp)) {
                    FloatingTextNoteItem(
                        note = note,
                        containerWidthPx = containerWidthPx,
                        containerHeightPx = containerHeightPx,
                        viewportState = CanvasViewportState(
                            initialScale = zoomScale,
                            initialOffsetX = 0f,
                            initialOffsetY = 0f
                        ),
                        paperBaseColorInt = 0xFFFAF8F5.toInt(),
                        onEdit = {},
                        onMove = { _, _ -> },
                        onToggleChecklistItem = {},
                        onCycleBlockStyle = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag("floating_text_note_${note.id}").getUnclippedBoundsInRoot()
        val renderedWidthDp = bounds.right - bounds.left
        val expectedSpec = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.BODY,
            baseFontSizeSp = note.fontSizeSp,
            canvasWidthPx = 390f * measuredDensity * zoomScale,
            anchorNormX = note.x
        )
        val expectedMaxWidthDp = (expectedSpec.effectiveMaxBoxWidthPx / measuredDensity).dp

        assertTrue(
            "Zoomed floating note width ($renderedWidthDp) should exceed 1x parent screen width ($containerWidthDp) instead of being hard-clamped",
            renderedWidthDp > containerWidthDp + 40.dp
        )
        assertTrue(
            "Zoomed floating note width ($renderedWidthDp) should remain bounded by PaperNoteLayoutSpec max width ($expectedMaxWidthDp)",
            renderedWidthDp <= expectedMaxWidthDp + 2.dp
        )
    }

    @Test
    fun photoEditOverlay_rendersAboveFloatingNotes_andNewNoteExitsPhotoEditMode() {
        val samplePhoto = CollagePhotoItem(
            id = "photo-layer-1",
            filePath = "/tmp/nonexistent.png",
            centerX = 0.5f,
            centerY = 0.45f,
            widthNorm = 0.4f,
            aspectRatio = 1.2f
        )
        val sampleNote = CanvasTextNote(
            id = "note-layer-1",
            x = 0.35f,
            y = 0.40f,
            text = "覆盖在照片区域的便签文字",
            blockStyle = NoteBlockStyle.BODY.name,
            fontStyle = NoteFontStyle.SANS.name,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 18f
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = PageContent(
                        photos = listOf(samplePhoto),
                        notes = listOf(sampleNote)
                    ),
                    toolState = CanvasToolState(trayExpanded = true),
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
        // Enter photo edit mode
        composeRule.onNodeWithTag("canvas_edit_photos_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floating_text_notes_layer").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_outside_scrim").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_capsule_${samplePhoto.id}").assertIsDisplayed()

        // Verify Z-order in the flattened semantics tree: photo edit overlay appears AFTER floating notes layer
        val orderedTags = mutableListOf<String>()
        fun collectTags(node: SemanticsNode) {
            if (SemanticsProperties.TestTag in node.config) {
                orderedTags.add(node.config[SemanticsProperties.TestTag])
            }
            node.children.forEach(::collectTags)
        }
        collectTags(composeRule.onRoot().fetchSemanticsNode())

        val notesLayerIdx = orderedTags.indexOf("floating_text_notes_layer")
        val photoScrimIdx = orderedTags.indexOf("photo_edit_outside_scrim")
        val photoCapsuleIdx = orderedTags.indexOf("photo_edit_capsule_${samplePhoto.id}")
        assertTrue("floating_text_notes_layer should be present", notesLayerIdx >= 0)
        assertTrue("photo_edit_outside_scrim should be present", photoScrimIdx >= 0)
        assertTrue("photo_edit_capsule should be present", photoCapsuleIdx >= 0)
        assertTrue(
            "Photo edit scrim ($photoScrimIdx) must render above floating notes layer ($notesLayerIdx)",
            photoScrimIdx > notesLayerIdx
        )
        assertTrue(
            "Photo edit floating capsule ($photoCapsuleIdx) must render above floating notes layer ($notesLayerIdx)",
            photoCapsuleIdx > notesLayerIdx
        )

        // Open insert drawer and tap "便签文字" -> must exit photo edit mode and open inline note editor
        composeRule.onNodeWithTag("canvas_add_photo_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("drawer_add_note").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_editor_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_edit_outside_scrim").assertDoesNotExist()
        composeRule.onNodeWithTag("photo_edit_banner").assertDoesNotExist()
    }

    @Test
    fun resolveCheckedNoteTextColorArgb_adaptsContrastForDarkPapersAndPreservesLightPaperWarmGray() {
        val lightCreamPaper = 0xFFFAF8F5.toInt()
        val pureWhitePaper = 0xFFFFFFFF.toInt()
        val deepNavyPaper = 0xFF14213D.toInt()
        val obsidianPaper = 0xFF18181B.toInt()
        val darkCrimsonPaper = 0xFF9E2A2B.toInt()
        val darkForestPaper = 0xFF234235.toInt()

        // Light papers keep classic warm muted gray #8E8A84
        assertEquals(
            PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
            PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(0xFF1F1C19L, lightCreamPaper)
        )
        assertEquals(
            PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
            PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(0xFF1F1C19L, pureWhitePaper)
        )

        // Light tinted sticky note card on dark paper resolves to light surface -> keeps #8E8A84
        val lightStickyOverDark = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
            paperBaseColorArgb = deepNavyPaper,
            noteBackgroundTintArgb = 0xDDFBF3D5L
        )
        assertEquals(
            PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
            PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(0xFF1F1C19L, lightStickyOverDark)
        )

        // Dark papers must NOT use low-contrast #8E8A84 and must meet >= 4.5 WCAG contrast ratio
        val darkSurfaces = listOf(deepNavyPaper, obsidianPaper, darkCrimsonPaper, darkForestPaper)
        for (surface in darkSurfaces) {
            val checkedWithWhiteInk = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                inkColorArgb = 0xFFFFFFFFL,
                surfaceBgArgb = surface
            )
            assertNotEquals(
                "Dark paper 0x${surface.toUInt().toString(16)} must not use hardcoded #8E8A84",
                PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
                checkedWithWhiteInk
            )
            assertNotEquals(
                "Checked item color on dark paper should be visually softer than pure white unchecked text",
                0xFFFFFFFF.toInt(),
                checkedWithWhiteInk
            )
            val contrastWithWhiteInk = PaperNoteLayoutSpec.computeContrastRatio(checkedWithWhiteInk, surface)
            assertTrue(
                "Checked color 0x${checkedWithWhiteInk.toUInt().toString(16)} on 0x${surface.toUInt().toString(16)} should have contrast >= 4.5, was $contrastWithWhiteInk",
                contrastWithWhiteInk >= 4.5
            )

            // Even if note ink color is dark charcoal on a dark surface, checked color still guarantees >= 4.5 contrast
            val checkedWithDarkInk = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                inkColorArgb = 0xFF1F1C19L,
                surfaceBgArgb = surface
            )
            val contrastWithDarkInk = PaperNoteLayoutSpec.computeContrastRatio(checkedWithDarkInk, surface)
            assertTrue(
                "Fallback checked color on dark paper should have contrast >= 4.5, was $contrastWithDarkInk",
                contrastWithDarkInk >= 4.5
            )
        }
    }
}
