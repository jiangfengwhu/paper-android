package com.example.ui.canvas

import android.content.Context
import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.StudioSettings
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperNoteFormatter
import com.example.data.model.PaperTemplate
import com.example.engine.ExportEngine
import com.example.engine.PaperRenderer
import com.example.ui.CanvasToolState
import com.example.ui.theme.InkPaperTheme
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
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
                    onUndo = {},
                    onRedo = {},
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
}
