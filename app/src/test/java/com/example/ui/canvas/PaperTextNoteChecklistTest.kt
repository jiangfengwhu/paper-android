package com.example.ui.canvas

import android.app.Application
import android.content.Context
import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaletteCatalog
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine.PaperRenderer
import com.example.ui.CanvasToolState
import com.example.ui.InkPaperViewModel
import com.example.ui.theme.InkPaperTheme
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class PaperTextNoteChecklistTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    @Test
    fun pageContentJson_isBackwardCompatibleWithoutBlockStyleAndRoundTripsNewStyles() {
        val adapter = moshi.adapter(PageContent::class.java)

        // Legacy JSON from earlier versions without `blockStyle` field
        val legacyJson = """
            {
              "strokes": [],
              "photos": [],
              "notes": [
                {
                  "id": "nt_legacy",
                  "text": "旧版手帐便签",
                  "x": 0.2,
                  "y": 0.3,
                  "colorArgb": 4280228889,
                  "fontStyle": "HANDWRITING",
                  "fontSizeSp": 22.0,
                  "backgroundTintArgb": 0
                }
              ]
            }
        """.trimIndent()

        val parsedLegacy = adapter.fromJson(legacyJson)
        assertNotNull(parsedLegacy)
        assertEquals(1, parsedLegacy!!.notes.size)
        val legacyNote = parsedLegacy.notes.first()
        assertEquals("旧版手帐便签", legacyNote.text)
        assertEquals(NoteBlockStyle.BODY.name, legacyNote.blockStyle)
        assertEquals(NoteBlockStyle.BODY, PaperNoteFormatter.resolveBlockStyle(legacyNote.blockStyle))

        // Round-trip new HEADING and CHECKLIST notes
        val modernContent = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "nt_heading",
                    text = "今日设计冲刺",
                    x = 0.12f,
                    y = 0.10f,
                    fontStyle = NoteFontStyle.SERIF.name,
                    blockStyle = NoteBlockStyle.HEADING.name
                ),
                CanvasTextNote(
                    id = "nt_checklist",
                    text = "- [ ] 完成流程图连线\n- [x] 导出高清 PDF",
                    x = 0.12f,
                    y = 0.28f,
                    fontStyle = NoteFontStyle.SANS.name,
                    blockStyle = NoteBlockStyle.CHECKLIST.name
                )
            )
        )
        val serialized = adapter.toJson(modernContent)
        val roundTripped = adapter.fromJson(serialized)
        assertNotNull(roundTripped)
        assertEquals(modernContent, roundTripped)
    }

    @Test
    fun paperNoteFormatter_convertsStylesAndTogglesChecklistLines() {
        val plain = "准备画材\n绘制流程图\n分享作品"
        val asChecklist = PaperNoteFormatter.convertTextForBlockStyle(plain, NoteBlockStyle.CHECKLIST)
        assertEquals("- [ ] 准备画材\n- [ ] 绘制流程图\n- [ ] 分享作品", asChecklist)

        val toggledFirst = PaperNoteFormatter.toggleChecklistItem(asChecklist, 0)
        val items = PaperNoteFormatter.parseChecklistItems(toggledFirst)
        assertEquals(3, items.size)
        assertTrue(items[0].checked)
        assertEquals("准备画材", items[0].text)
        assertFalse(items[1].checked)
        assertFalse(items[2].checked)

        val untoggledFirst = PaperNoteFormatter.toggleChecklistItem(toggledFirst, 0)
        assertFalse(PaperNoteFormatter.parseChecklistItems(untoggledFirst)[0].checked)

        val backToHeading = PaperNoteFormatter.convertTextForBlockStyle(toggledFirst, NoteBlockStyle.HEADING)
        assertEquals("准备画材\n绘制流程图\n分享作品", backToHeading)
        assertTrue(
            "Heading font size should be noticeably larger than body font size",
            PaperNoteFormatter.effectiveFontSizeSp(22f, NoteBlockStyle.HEADING) >
                PaperNoteFormatter.effectiveFontSizeSp(22f, NoteBlockStyle.BODY)
        )
    }

    @Test
    fun canvasScreen_switchesTextNoteStylesAndTogglesChecklistItemInPlace() {
        var content by mutableStateOf(
            PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "todo_1",
                        text = "- [ ] 整理灵感草图\n- [x] 确认配色方案",
                        x = 0.12f,
                        y = 0.22f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    )
                )
            )
        )
        var savedBlockStyle: NoteBlockStyle? = null
        var savedText: String? = null
        var toggledCount = 0

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = CanvasToolState(),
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
                    onExportImage = { _, _ -> },
                    onSaveTextNoteWithStyle = { id, text, style, color, sizeSp, bg, blockStyle ->
                        savedBlockStyle = blockStyle
                        savedText = text
                        val newNote = CanvasTextNote(
                            id = id ?: "nt_new",
                            text = text,
                            x = 0.16f,
                            y = 0.45f,
                            colorArgb = color,
                            fontStyle = style.name,
                            fontSizeSp = sizeSp,
                            backgroundTintArgb = bg,
                            blockStyle = blockStyle.name
                        )
                        content = content.copy(notes = content.notes + newNote)
                    },
                    onToggleChecklistItem = { noteId, lineIndex ->
                        toggledCount++
                        content = content.copy(
                            notes = content.notes.map { n ->
                                if (n.id == noteId) {
                                    n.copy(text = PaperNoteFormatter.toggleChecklistItem(n.text, lineIndex))
                                } else {
                                    n
                                }
                            }
                        )
                    }
                )
            }
        }

        // 1. Checklist item is rendered and tapping its circle toggles checked state directly on canvas
        composeRule.onNodeWithTag("floating_text_note_todo_1").assertIsDisplayed()
        composeRule.onNodeWithTag("checklist_item_text_todo_1_0", useUnmergedTree = true).assertTextContains("整理灵感草图")
        composeRule.onNodeWithTag("checklist_toggle_todo_1_0", useUnmergedTree = true).performClick()
        assertEquals(1, toggledCount)
        assertTrue(PaperNoteFormatter.parseChecklistItems(content.notes.first().text)[0].checked)

        // Tapping again unchecks the item cleanly
        composeRule.onNodeWithTag("checklist_toggle_todo_1_0", useUnmergedTree = true).performClick()
        assertEquals(2, toggledCount)
        assertFalse(PaperNoteFormatter.parseChecklistItems(content.notes.first().text)[0].checked)
    }

    @Test
    fun textNoteEditorDialog_switchesBetweenBodyHeadingAndChecklistAndSaves() {
        var savedBlockStyle: NoteBlockStyle? = null
        var savedText: String? = null

        composeRule.setContent {
            InkPaperTheme {
                TextNoteEditorBody(
                    initial = null,
                    defaultColorArgb = 0xFF1F1C19L,
                    onDismiss = {},
                    onSave = { text, _, _, _, _, blockStyle ->
                        savedText = PaperNoteFormatter.convertTextForBlockStyle(text, blockStyle)
                        savedBlockStyle = blockStyle
                    },
                    onDelete = null
                )
            }
        }

        composeRule.onNodeWithTag("note_block_style_BODY").assertIsDisplayed()
        composeRule.onNodeWithTag("note_block_style_HEADING").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("note_text_input").performTextReplacement("周报重点\n回顾设计")
        composeRule.onNodeWithTag("note_block_style_CHECKLIST").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("note_save_button").performClick()

        assertEquals(NoteBlockStyle.CHECKLIST, savedBlockStyle)
        assertEquals("- [ ] 周报重点\n- [ ] 回顾设计", savedText)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun exportEngine_rendersHeadingBodyAndChecklistConsistentlyWithoutCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val content = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "n_head",
                    text = "Paper 3.0 标题排版",
                    x = 0.08f,
                    y = 0.08f,
                    colorArgb = 0xFF1F1C19L,
                    fontStyle = NoteFontStyle.SERIF.name,
                    fontSizeSp = 24f,
                    blockStyle = NoteBlockStyle.HEADING.name
                ),
                CanvasTextNote(
                    id = "n_body",
                    text = "极简正文随笔记录",
                    x = 0.08f,
                    y = 0.24f,
                    colorArgb = 0xFF1F1C19L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 20f,
                    blockStyle = NoteBlockStyle.BODY.name
                ),
                CanvasTextNote(
                    id = "n_list",
                    text = "- [ ] 未完成待办项\n- [x] 已完成待办项",
                    x = 0.08f,
                    y = 0.38f,
                    colorArgb = 0xFF1F1C19L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 20f,
                    backgroundTintArgb = 0xDDFBF3D5L,
                    blockStyle = NoteBlockStyle.CHECKLIST.name
                )
            )
        )

        val bmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 600,
            height = 800
        )
        assertEquals(600, bmp.width)
        assertEquals(800, bmp.height)

        val paperBase = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        var nonPaperPixels = 0
        for (y in 0 until bmp.height step 4) {
            for (x in 0 until bmp.width step 4) {
                val pixel = bmp.getPixel(x, y)
                if (pixel != paperBase && Color.alpha(pixel) > 0) {
                    nonPaperPixels++
                }
            }
        }
        assertTrue("Expected offscreen/export bitmap to contain rendered note & checklist pixels", nonPaperPixels > 50)
        bmp.recycle()

        val exportResult = runBlocking {
            ExportEngine.exportSinglePageImage(
                context = context,
                fileName = "checklist_wysiwyg_test",
                content = content,
                template = PaperTemplate.PURE_WHITE,
                grainEnabled = false,
                asPng = true,
                transparentBackground = false
            )
        }
        assertTrue("PNG export should succeed", exportResult.isSuccess)
        val outFile = exportResult.getOrThrow()
        assertTrue("Exported PNG file should exist and be non-empty", outFile.exists() && outFile.length() > 0L)
        outFile.delete()
    }

    @Test
    fun noteTextColorResolution_usesActivePaletteFavoritesAndAdaptiveContrast() {
        val customFav = 0xFF123456L
        val customPageColor = 0xFFABCDEF0L and 0xFFFFFFFFL
        val activeJapanesePalette = PaletteCatalog.curatedGroups[1].colors
        val options = resolveNoteTextColorOptions(
            activePaletteIndex = 1,
            activeColorArgb = activeJapanesePalette[1],
            favoriteColors = listOf(customFav),
            customPalettePages = listOf(listOf(customPageColor))
        )
        assertTrue("High-contrast dark ink must be available", options.contains(0xFF1F1C19L))
        assertTrue("High-contrast white ink must be available", options.contains(0xFFFFFFFFL))
        assertTrue("Active palette colors must be included", options.containsAll(activeJapanesePalette))
        assertTrue("Favorite colors must be included", options.contains(customFav))
        assertTrue("Custom palette page colors must be included", options.contains(customPageColor))
        assertEquals("Color options should be deduplicated", options.size, options.distinct().size)

        // Adaptive contrast on dark crimson page vs light paper
        val darkCrimsonPaper = 0xFFC9262FL.toInt()
        val darkInk = 0xFF1F1C19L
        val whitePaper = 0xFFFAF5EAL.toInt()
        val coralInk = 0xFFD45D44L
        assertEquals(
            "Sufficiently contrasting active brush color should be used directly on light paper",
            coralInk,
            resolveDefaultNoteTextColor(coralInk, whitePaper)
        )
        assertEquals(
            "Low-contrast dark ink on dark rainbow page should adapt to white",
            0xFFFFFFFFL,
            resolveDefaultNoteTextColor(darkInk, darkCrimsonPaper)
        )
    }

    @Test
    fun canvasScreen_inlineEditorEditsInPlaceWithBulletStyleAndFullPaletteAndAutoSavesOnBackdropTap() {
        val customFavColor = 0xFF3A7D44L
        var content by mutableStateOf(
            PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "note_inline",
                        text = "第一条想法\n第二条想法",
                        x = 0.14f,
                        y = 0.24f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.BODY.name
                    )
                )
            )
        )
        var savedStyle: NoteBlockStyle? = null
        var savedColor: Long? = null

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = CanvasToolState(
                        activePaletteIndex = 1,
                        activeColorArgb = PaletteCatalog.curatedGroups[1].colors[1]
                    ),
                    settings = StudioSettings(favoriteColors = listOf(customFavColor)),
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
                    onExportImage = { _, _ -> },
                    onSaveTextNoteWithStyle = { id, text, style, color, sizeSp, bg, blockStyle ->
                        savedStyle = blockStyle
                        savedColor = color
                        content = content.copy(
                            notes = content.notes.map { n ->
                                if (n.id == id) {
                                    n.copy(
                                        text = text,
                                        fontStyle = style.name,
                                        colorArgb = color,
                                        fontSizeSp = sizeSp,
                                        backgroundTintArgb = bg,
                                        blockStyle = blockStyle.name
                                    )
                                } else n
                            }
                        )
                    }
                )
            }
        }

        // Tap note to activate frameless inline editor directly on canvas
        composeRule.onNodeWithTag("floating_text_note_note_inline").performClick()
        composeRule.onNodeWithTag("inline_note_editor_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_toolbar").assertIsDisplayed()

        // Switch to BULLET style and pick user favorite color from full palette bar
        composeRule.onNodeWithTag("inline_note_style_BULLET").performClick()
        composeRule.onNodeWithTag("inline_note_color_toggle").performClick()
        composeRule.onNodeWithTag("inline_note_color_${customFavColor.toString(16)}").performScrollTo().performClick()

        // Tap blank canvas backdrop to auto-save & exit
        composeRule.onNodeWithTag("inline_note_backdrop").performClick()
        composeRule.waitForIdle()

        // Per-line style switching applies BULLET to the focused first line while leaving the second line intact
        assertEquals(customFavColor, savedColor)
        assertEquals("• 第一条想法\n第二条想法", content.notes.first().text)
        composeRule.onNodeWithTag("bullet_item_text_note_inline_0", useUnmergedTree = true).assertTextContains("第一条想法")
        composeRule.onNodeWithTag("body_item_text_note_inline_1", useUnmergedTree = true).assertTextContains("第二条想法")
    }

    @Test
    fun canvasScreen_horizontalSwipeOnFloatingNote_cyclesBlockStyle() {
        var content by mutableStateOf(
            PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "note_swipe",
                        text = "滑切样式测试",
                        x = 0.14f,
                        y = 0.24f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.BODY.name
                    )
                )
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = CanvasToolState(),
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
                    onExportImage = { _, _ -> },
                    onSaveTextNoteWithStyle = { id, text, style, color, sizeSp, bg, blockStyle ->
                        content = content.copy(
                            notes = content.notes.map { n ->
                                if (n.id == id) {
                                    n.copy(
                                        text = text,
                                        fontStyle = style.name,
                                        colorArgb = color,
                                        fontSizeSp = sizeSp,
                                        backgroundTintArgb = bg,
                                        blockStyle = blockStyle.name
                                    )
                                } else n
                            }
                        )
                    }
                )
            }
        }

        // Swipe right: BODY -> HEADING -> BULLET -> CHECKLIST
        composeRule.onNodeWithTag("floating_text_note_note_swipe").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 240f)
        }
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.HEADING.name, content.notes.first().blockStyle)

        composeRule.onNodeWithTag("floating_text_note_note_swipe").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 240f)
        }
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.BULLET.name, content.notes.first().blockStyle)
        assertEquals("• 滑切样式测试", content.notes.first().text)

        composeRule.onNodeWithTag("floating_text_note_note_swipe").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 240f)
        }
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.CHECKLIST.name, content.notes.first().blockStyle)
        assertEquals("- [ ] 滑切样式测试", content.notes.first().text)

        // Swipe left: CHECKLIST -> BULLET
        composeRule.onNodeWithTag("floating_text_note_note_swipe").performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 240f)
        }
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.BULLET.name, content.notes.first().blockStyle)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun exportEngine_rendersBulletListConsistentlyWithoutCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val content = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "n_bullet",
                    text = "• 极简圆点列表第一项\n• 支持底色与导出一致",
                    x = 0.08f,
                    y = 0.16f,
                    colorArgb = 0xFF1F1C19L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 20f,
                    backgroundTintArgb = 0xDDE8F0E6L,
                    blockStyle = NoteBlockStyle.BULLET.name
                )
            )
        )

        val bmp = ExportEngine.renderPageToBitmap(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 600,
            height = 800
        )
        val paperBase = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE)
        var nonPaperPixels = 0
        for (y in 0 until bmp.height step 4) {
            for (x in 0 until bmp.width step 4) {
                val pixel = bmp.getPixel(x, y)
                if (pixel != paperBase && Color.alpha(pixel) > 0) {
                    nonPaperPixels++
                }
            }
        }
        assertTrue("Expected exported bitmap to contain rendered bullet note pixels", nonPaperPixels > 40)
        bmp.recycle()
    }

    @Test
    fun floatingChecklistNote_decouplesVisualCircleSizeFrom48dpTouchTargetAndPreservesSemantics() {
        var toggledLine: Int? = null
        var content by mutableStateOf(
            PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "todo_compact",
                        text = "- [ ] 第一条紧凑待办\n- [x] 第二条紧凑待办",
                        x = 0.10f,
                        y = 0.20f,
                        fontStyle = NoteFontStyle.SANS.name,
                        fontSizeSp = 18f,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    )
                )
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = CanvasToolState(),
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
                    onExportImage = { _, _ -> },
                    onToggleChecklistItem = { noteId, lineIndex ->
                        toggledLine = lineIndex
                        content = content.copy(
                            notes = content.notes.map { n ->
                                if (n.id == noteId) {
                                    n.copy(text = PaperNoteFormatter.toggleChecklistItem(n.text, lineIndex))
                                } else n
                            }
                        )
                    }
                )
            }
        }

        val toggle0 = composeRule.onNodeWithTag("checklist_toggle_todo_compact_0", useUnmergedTree = true)
        val visual0 = composeRule.onNodeWithTag("checklist_visual_circle_todo_compact_0", useUnmergedTree = true)
        val text0 = composeRule.onNodeWithTag("checklist_item_text_todo_compact_0", useUnmergedTree = true)
        val text1 = composeRule.onNodeWithTag("checklist_item_text_todo_compact_1", useUnmergedTree = true)

        // Expanded touch target stays >= 48dp for accessibility
        val hitBounds = toggle0.getUnclippedBoundsInRoot()
        assertTrue("Expected touch target >= 48dp, got ${hitBounds.right - hitBounds.left}", (hitBounds.right - hitBounds.left) >= 47.5.dp)
        assertTrue("Expected touch target >= 48dp, got ${hitBounds.bottom - hitBounds.top}", (hitBounds.bottom - hitBounds.top) >= 47.5.dp)

        // Visual circle stays compact (< 26dp at 18sp) and does NOT inflate row pitch to 48dp
        val visualBounds = visual0.getUnclippedBoundsInRoot()
        assertTrue("Expected compact visual circle < 26dp, got ${visualBounds.right - visualBounds.left}", (visualBounds.right - visualBounds.left) < 26.dp)
        val row0Bounds = text0.getUnclippedBoundsInRoot()
        val row1Bounds = text1.getUnclippedBoundsInRoot()
        val rowPitch = row1Bounds.top - row0Bounds.top
        assertTrue("Expected compact row pitch < 44dp (not inflated by 48dp), got $rowPitch", rowPitch < 44.dp)

        // Semantics and click toggle remain intact
        toggle0.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        toggle0.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        toggle0.performClick()
        composeRule.waitForIdle()
        assertEquals(0, toggledLine)
        toggle0.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun inlineCanvasTextNoteEditor_editsChecklistLineByLineWithoutRawSyntaxAndSupportsEnterToggleAndBackspace() {
        var savedText: String? = null
        var savedStyle: NoteBlockStyle? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = CanvasTextNote(
                        id = "wysiwyg_check",
                        text = "- [ ] 准备画纸\n- [x] 调试水彩",
                        x = 0.12f,
                        y = 0.18f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    ),
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L),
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

        // Row inputs must show pure text without exposing `- [ ] ` or `- [x] `
        val row0 = composeRule.onNodeWithTag("inline_note_row_input_0")
        val row1 = composeRule.onNodeWithTag("inline_note_row_input_1")
        row0.assertIsDisplayed().assertTextContains("准备画纸")
        row1.assertIsDisplayed().assertTextContains("调试水彩")
        assertFalse(
            "Checklist row 0 should not expose raw markdown prefix",
            row0.fetchSemanticsNode().config.getOrElse(SemanticsProperties.EditableText) {
                androidx.compose.ui.text.AnnotatedString("")
            }.text.contains("- [")
        )

        // Toggle row 0 checkbox directly in edit mode
        composeRule.onNodeWithTag("inline_editor_checklist_toggle_0", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        // Press Enter on row 1 to auto-continue next checklist item
        row1.performTextReplacement("调试水彩\n导出高清图")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_row_input_2").assertIsDisplayed().assertTextContains("导出高清图")

        // Save serializes back into backward-compatible `- [x] ` / `- [ ] ` format
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.CHECKLIST, savedStyle)
        assertEquals("- [x] 准备画纸\n- [x] 调试水彩\n- [ ] 导出高清图", savedText)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun inlineCanvasTextNoteEditor_backspaceOnSoleBlankChecklistRowExitsToBody() {
        var savedStyle: NoteBlockStyle? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = CanvasTextNote(
                        id = "blank_check_exit",
                        text = "",
                        x = 0.12f,
                        y = 0.18f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    ),
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L),
                    containerWidthPx = 1080f,
                    containerHeightPx = 1920f,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { _, _, _, _, _, blockStyle ->
                        savedStyle = blockStyle
                    },
                    onDelete = null
                )
            }
        }

        val row0 = composeRule.onNodeWithTag("inline_note_row_input_0")
        row0.assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        row0.performKeyInput { pressKey(Key.Backspace) }
        composeRule.waitForIdle()

        // Exited checklist mode back to plain BODY input
        composeRule.onNodeWithTag("inline_note_text_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_note_text_input").performTextInput("普通正文")
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NoteBlockStyle.BODY, savedStyle)
    }

    @Test
    fun inlineCanvasTextNoteEditor_horizontalDragInTextDoesNotSwitchStyle_topHandleSwitchesStyle() {
        var savedStyle: NoteBlockStyle? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = CanvasTextNote(
                        id = "gesture_isolation",
                        text = "在这里横向拖动光标不应触发样式切换",
                        x = 0.12f,
                        y = 0.18f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.BODY.name
                    ),
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L),
                    containerWidthPx = 1080f,
                    containerHeightPx = 1920f,
                    viewportState = CanvasViewportState(),
                    onDismiss = {},
                    onSave = { _, _, _, _, _, blockStyle ->
                        savedStyle = blockStyle
                    },
                    onDelete = null
                )
            }
        }

        // Slow horizontal drag (> 500ms) inside the text editor must NOT switch blockStyle
        composeRule.onNodeWithTag("inline_note_text_input").performTouchInput {
            swipeRight(startX = left + 10f, endX = right - 10f, durationMillis = 650L)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Slow horizontal drag inside text field must not switch block style", NoteBlockStyle.BODY, savedStyle)

        // Fast horizontal swipe inside the text row DOES cycle blockStyle (BODY -> HEADING)
        composeRule.onNodeWithTag("inline_note_text_input").performTouchInput {
            swipeRight(startX = left + 10f, endX = right - 10f, durationMillis = 120L)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Fast horizontal swipe inside text row should cycle style to HEADING", NoteBlockStyle.HEADING, savedStyle)

        // Swiping horizontally on the dedicated top style handle continues to cycle blockStyle (HEADING -> BULLET)
        composeRule.onNodeWithTag("inline_note_style_swipe_handle").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 200f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Horizontal swipe on dedicated top handle should cycle style to BULLET", NoteBlockStyle.BULLET, savedStyle)
    }

    @Test
    fun canvasScreen_checklistSwipeRightChecksWithoutDeletingCheckboxAndLeftUnchecksThenDowngrades() {
        var content by mutableStateOf(
            PageContent(
                notes = listOf(
                    CanvasTextNote(
                        id = "todo_swipe",
                        text = "- [ ] 准备颜料",
                        x = 0.14f,
                        y = 0.22f,
                        fontStyle = NoteFontStyle.SANS.name,
                        blockStyle = NoteBlockStyle.CHECKLIST.name
                    )
                )
            )
        )

        composeRule.setContent {
            InkPaperTheme {
                CanvasScreen(
                    page = null,
                    pageIndexLabel = "1 / 1",
                    content = content,
                    toolState = CanvasToolState(),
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
                    onExportImage = { _, _ -> },
                    onSaveTextNoteWithStyle = { id, text, style, color, sizeSp, bg, blockStyle ->
                        content = content.copy(
                            notes = content.notes.map { n ->
                                if (n.id == id) {
                                    n.copy(
                                        text = text,
                                        fontStyle = style.name,
                                        colorArgb = color,
                                        fontSizeSp = sizeSp,
                                        backgroundTintArgb = bg,
                                        blockStyle = blockStyle.name
                                    )
                                } else n
                            }
                        )
                    }
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Swipe right on unchecked checklist -> marks checked (keeps CHECKLIST)
        composeRule.onNodeWithTag("floating_text_note_todo_swipe").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 240f)
        }
        composeRule.waitForIdle()
        assertEquals("- [x] 准备颜料", content.notes.first().text)
        assertEquals(NoteBlockStyle.CHECKLIST.name, content.notes.first().blockStyle)

        // 2. Swipe right again on checked checklist -> stays checked, does NOT wrap to BODY
        composeRule.onNodeWithTag("floating_text_note_todo_swipe").performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 240f)
        }
        composeRule.waitForIdle()
        assertEquals("- [x] 准备颜料", content.notes.first().text)
        assertEquals(NoteBlockStyle.CHECKLIST.name, content.notes.first().blockStyle)

        // 3. Swipe left on checked checklist -> unchecks (keeps CHECKLIST)
        composeRule.onNodeWithTag("floating_text_note_todo_swipe").performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 240f)
        }
        composeRule.waitForIdle()
        assertEquals("- [ ] 准备颜料", content.notes.first().text)
        assertEquals(NoteBlockStyle.CHECKLIST.name, content.notes.first().blockStyle)

        // 4. Swipe left again on unchecked checklist -> downgrades to BULLET
        composeRule.onNodeWithTag("floating_text_note_todo_swipe").performTouchInput {
            swipeLeft(startX = centerX, endX = centerX - 240f)
        }
        composeRule.waitForIdle()
        assertEquals("• 准备颜料", content.notes.first().text)
        assertEquals(NoteBlockStyle.BULLET.name, content.notes.first().blockStyle)
    }

    @Test
    fun inlineEditorAndViewModel_persistCustomNewNoteAnchorWithinSafeBounds() {
        var capturedAnchorX: Float? = null
        var capturedAnchorY: Float? = null
        var capturedText: String? = null

        composeRule.setContent {
            InkPaperTheme {
                InlineCanvasTextNoteEditor(
                    initial = null,
                    defaultColorArgb = 0xFF1F1C19L,
                    colorOptions = listOf(0xFF1F1C19L),
                    containerWidthPx = 1000f,
                    containerHeightPx = 1600f,
                    viewportState = CanvasViewportState(),
                    defaultAnchorNormX = 0.16f,
                    defaultAnchorNormY = 0.24f,
                    onDismiss = {},
                    onSave = { _, _, _, _, _, _ -> },
                    onDelete = null,
                    onSaveWithAnchor = { text, _, _, _, _, _, anchorX, anchorY ->
                        capturedText = text
                        capturedAnchorX = anchorX
                        capturedAnchorY = anchorY
                    }
                )
            }
        }
        composeRule.waitForIdle()

        // Drag the top anchor handle to reposition the new note
        composeRule.onNodeWithTag("inline_note_anchor_drag_handle").performTouchInput {
            down(center)
            advanceEventTime(20L)
            moveBy(Offset(320f, 400f))
            advanceEventTime(20L)
            up()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inline_note_text_input").performTextInput("自定义落点便签")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inline_note_done_button").performClick()
        composeRule.waitForIdle()

        assertEquals("自定义落点便签", capturedText)
        assertNotNull(capturedAnchorX)
        assertNotNull(capturedAnchorY)
        assertTrue(
            "Expected dragged anchorX > 0.30f, got $capturedAnchorX",
            capturedAnchorX!! > 0.30f
        )
        assertTrue(
            "Expected dragged anchorY > 0.35f, got $capturedAnchorY",
            capturedAnchorY!! > 0.35f
        )

        // Verify InkPaperViewModel.addOrUpdateTextNote persists custom anchor (and clamps out-of-bounds)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = InkPaperViewModel(app, autoSeed = false, parseDispatcher = Dispatchers.Unconfined).apply {
            lastLocationSaver = { _, _ -> }
        }
        runBlocking {
            val journal = vm.repository.createJournal("锚点测试本", "BUILTIN", "cloth_espresso", PaperTemplate.PURE_WHITE)
            val page = vm.repository.getPagesOnce(journal.id).first()
            vm.openPageCanvas(journal.id, page.id)
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                if (!vm.isPageLoading.value) {
                    vm.addOrUpdateTextNote(
                        existingId = null,
                        text = "自定义坐标便签",
                        fontStyle = NoteFontStyle.SANS,
                        colorArgb = 0xFF1F1C19L,
                        fontSizeSp = 22f,
                        backgroundTintArgb = 0x00000000L,
                        blockStyle = NoteBlockStyle.BODY,
                        anchorX = 0.62f,
                        anchorY = 0.54f
                    )
                    if (vm.livePageContent.value.notes.isNotEmpty()) break
                }
                Thread.sleep(10)
            }
        }
        val customNote = vm.livePageContent.value.notes.last()
        assertEquals(0.62f, customNote.x, 0.001f)
        assertEquals(0.54f, customNote.y, 0.001f)

        // Out-of-bounds coordinates are clamped safely
        vm.addOrUpdateTextNote(
            existingId = null,
            text = "边界钳制便签",
            fontStyle = NoteFontStyle.SANS,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 22f,
            backgroundTintArgb = 0x00000000L,
            blockStyle = NoteBlockStyle.BODY,
            anchorX = 0.99f,
            anchorY = 0.01f
        )
        val clampedNote = vm.livePageContent.value.notes.last()
        assertEquals(com.example.data.model.PaperNoteLayoutSpec.MAX_NOTE_ANCHOR_X, clampedNote.x, 0.001f)
        assertEquals(com.example.data.model.PaperNoteLayoutSpec.MIN_NOTE_ANCHOR_Y, clampedNote.y, 0.001f)

        // Omitted coordinates fall back to computeNextNotePlacement
        val beforeFallbackNotes = vm.livePageContent.value.notes
        val expectedFallback = com.example.data.model.PaperNoteLayoutSpec.computeNextNotePlacement(beforeFallbackNotes)
        vm.addOrUpdateTextNote(
            existingId = null,
            text = "默认落点便签",
            fontStyle = NoteFontStyle.SANS,
            colorArgb = 0xFF1F1C19L,
            fontSizeSp = 22f,
            backgroundTintArgb = 0x00000000L,
            blockStyle = NoteBlockStyle.BODY
        )
        val fallbackNote = vm.livePageContent.value.notes.last()
        assertEquals(expectedFallback.first, fallbackNote.x, 0.001f)
        assertEquals(expectedFallback.second, fallbackNote.y, 0.001f)
    }
}
