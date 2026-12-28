package com.example.data.model

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperNoteFormatterTest {

    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    @Test
    fun parseBulletItems_parsesVariousBulletAndChecklistPrefixesAndSkipsBlankLines() {
        val raw = """
            • 第一条灵感
            - 第二条草图

            * 第三条构图
            - [x] 已完成待办转为要点
            普通文本行
        """.trimIndent()

        val items = PaperNoteFormatter.parseBulletItems(raw)
        assertEquals(5, items.size)
        assertEquals(BulletLineItem(0, "第一条灵感"), items[0])
        assertEquals(BulletLineItem(1, "第二条草图"), items[1])
        assertEquals(BulletLineItem(3, "第三条构图"), items[2])
        assertEquals(BulletLineItem(4, "已完成待办转为要点"), items[3])
        assertEquals(BulletLineItem(5, "普通文本行"), items[4])
    }

    @Test
    fun parseBulletItems_returnsEmptyListForBlankText() {
        assertTrue(PaperNoteFormatter.parseBulletItems("").isEmpty())
        assertTrue(PaperNoteFormatter.parseBulletItems("   \n\t\n ").isEmpty())
    }

    @Test
    fun cycleBlockStyle_cyclesAllFourStatesForwardAndBackward() {
        assertEquals(NoteBlockStyle.HEADING, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.BODY, forward = true))
        assertEquals(NoteBlockStyle.BULLET, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.HEADING, forward = true))
        assertEquals(NoteBlockStyle.CHECKLIST, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.BULLET, forward = true))
        assertEquals(NoteBlockStyle.BODY, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.CHECKLIST, forward = true))

        assertEquals(NoteBlockStyle.CHECKLIST, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.BODY, forward = false))
        assertEquals(NoteBlockStyle.BULLET, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.CHECKLIST, forward = false))
        assertEquals(NoteBlockStyle.HEADING, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.BULLET, forward = false))
        assertEquals(NoteBlockStyle.BODY, PaperNoteFormatter.cycleBlockStyle(NoteBlockStyle.HEADING, forward = false))
    }

    @Test
    fun convertTextForBlockStyle_losslessRoundTripAcrossAllFourStyles() {
        val original = "构思封面配色\n\n绘制主视觉草图\n整理导出清单"

        val asHeading = PaperNoteFormatter.convertTextForBlockStyle(original, NoteBlockStyle.HEADING)
        assertEquals(original, asHeading)

        val asBullet = PaperNoteFormatter.convertTextForBlockStyle(asHeading, NoteBlockStyle.BULLET)
        assertEquals("• 构思封面配色\n\n• 绘制主视觉草图\n• 整理导出清单", asBullet)

        val asChecklist = PaperNoteFormatter.convertTextForBlockStyle(asBullet, NoteBlockStyle.CHECKLIST)
        assertEquals("- [ ] 构思封面配色\n\n- [ ] 绘制主视觉草图\n- [ ] 整理导出清单", asChecklist)

        // Converting checklist back to checklist preserves checked state
        val toggled = PaperNoteFormatter.toggleChecklistItem(asChecklist, 2)
        val keptChecklist = PaperNoteFormatter.convertTextForBlockStyle(toggled, NoteBlockStyle.CHECKLIST)
        assertEquals(toggled, keptChecklist)

        // Converting checked checklist to bullet strips checkbox cleanly
        val checklistToBullet = PaperNoteFormatter.convertTextForBlockStyle(toggled, NoteBlockStyle.BULLET)
        assertEquals("• 构思封面配色\n\n• 绘制主视觉草图\n• 整理导出清单", checklistToBullet)

        // Converting bullet back to body restores original text losslessly
        val backToBody = PaperNoteFormatter.convertTextForBlockStyle(checklistToBullet, NoteBlockStyle.BODY)
        assertEquals(original, backToBody)
    }

    @Test
    fun effectiveFontSizeAndBold_matchBlockStyleSemantics() {
        assertTrue(PaperNoteFormatter.isBold(NoteBlockStyle.HEADING))
        assertFalse(PaperNoteFormatter.isBold(NoteBlockStyle.BODY))
        assertFalse(PaperNoteFormatter.isBold(NoteBlockStyle.BULLET))
        assertFalse(PaperNoteFormatter.isBold(NoteBlockStyle.CHECKLIST))

        assertEquals(22f, PaperNoteFormatter.effectiveFontSizeSp(22f, NoteBlockStyle.BODY), 0.01f)
        assertEquals(22f, PaperNoteFormatter.effectiveFontSizeSp(22f, NoteBlockStyle.BULLET), 0.01f)
        assertEquals(22f, PaperNoteFormatter.effectiveFontSizeSp(22f, NoteBlockStyle.CHECKLIST), 0.01f)
        assertTrue(
            PaperNoteFormatter.effectiveFontSizeSp(22f, NoteBlockStyle.HEADING) >
                PaperNoteFormatter.effectiveFontSizeSp(22f, NoteBlockStyle.BULLET)
        )
    }

    @Test
    fun resolveBlockStyleAndJson_areBackwardCompatibleAndRoundTripBullet() {
        assertEquals(NoteBlockStyle.BODY, PaperNoteFormatter.resolveBlockStyle(null))
        assertEquals(NoteBlockStyle.BODY, PaperNoteFormatter.resolveBlockStyle(""))
        assertEquals(NoteBlockStyle.BODY, PaperNoteFormatter.resolveBlockStyle("LEGACY_UNKNOWN_STYLE"))
        assertEquals(NoteBlockStyle.BULLET, PaperNoteFormatter.resolveBlockStyle("BULLET"))

        val adapter = moshi.adapter(PageContent::class.java)
        val legacyJson = """
            {
              "strokes": [],
              "photos": [],
              "notes": [
                {
                  "id": "legacy_1",
                  "text": "无 blockStyle 字段的旧便签",
                  "x": 0.15,
                  "y": 0.25,
                  "colorArgb": 4280228889,
                  "fontStyle": "HANDWRITING",
                  "fontSizeSp": 20.0,
                  "backgroundTintArgb": 0
                }
              ]
            }
        """.trimIndent()
        val parsedLegacy = adapter.fromJson(legacyJson)
        assertNotNull(parsedLegacy)
        assertEquals(NoteBlockStyle.BODY.name, parsedLegacy!!.notes.first().blockStyle)

        val bulletContent = PageContent(
            notes = listOf(
                CanvasTextNote(
                    id = "bullet_1",
                    text = "• 晨间速写\n• 水彩叠色",
                    x = 0.18f,
                    y = 0.30f,
                    blockStyle = NoteBlockStyle.BULLET.name
                )
            )
        )
        val roundTripped = adapter.fromJson(adapter.toJson(bulletContent))
        assertEquals(bulletContent, roundTripped)
        assertEquals(NoteBlockStyle.BULLET, PaperNoteFormatter.resolveBlockStyle(roundTripped!!.notes.first().blockStyle))
    }

    @Test
    fun paperNoteLayoutSpec_unifiesWidthRatiosMetricsAndProportionalScaling() {
        val baseWidth = 780f
        val zoomedWidth = 1560f

        val checklistBase = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.CHECKLIST,
            baseFontSizeSp = 20f,
            canvasWidthPx = baseWidth,
            anchorNormX = 0.10f
        )
        val bulletBase = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.BULLET,
            baseFontSizeSp = 20f,
            canvasWidthPx = baseWidth,
            anchorNormX = 0.10f
        )
        val bodyBase = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.BODY,
            baseFontSizeSp = 20f,
            canvasWidthPx = baseWidth,
            anchorNormX = 0.10f
        )
        val headingBase = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.HEADING,
            baseFontSizeSp = 20f,
            canvasWidthPx = baseWidth,
            anchorNormX = 0.10f
        )

        // Width ratios: 72% for checklist & bullet, 76% for body & heading
        assertEquals(0.72f, checklistBase.defaultWidthRatio, 0.0001f)
        assertEquals(0.72f, bulletBase.defaultWidthRatio, 0.0001f)
        assertEquals(0.76f, bodyBase.defaultWidthRatio, 0.0001f)
        assertEquals(0.76f, headingBase.defaultWidthRatio, 0.0001f)
        assertTrue(bodyBase.effectiveMaxBoxWidthPx > checklistBase.effectiveMaxBoxWidthPx)
        assertEquals(
            checklistBase.checklistLeadingWidthPx,
            checklistBase.checklistCircleDiameterPx + checklistBase.checklistPrefixGapPx,
            0.01f
        )
        assertEquals(
            bulletBase.bulletLeadingWidthPx,
            bulletBase.bulletDotDiameterPx + bulletBase.bulletPrefixGapPx,
            0.01f
        )

        // Scaling 2x scales all visual metrics proportionally
        val checklistZoomed = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.CHECKLIST,
            baseFontSizeSp = 20f,
            canvasWidthPx = zoomedWidth,
            anchorNormX = 0.10f
        )
        assertEquals(checklistBase.scale * 2f, checklistZoomed.scale, 0.001f)
        assertEquals(checklistBase.checklistCircleDiameterPx * 2f, checklistZoomed.checklistCircleDiameterPx, 0.05f)
        assertEquals(checklistBase.checklistPrefixGapPx * 2f, checklistZoomed.checklistPrefixGapPx, 0.05f)
        assertEquals(checklistBase.checklistRowSpacingPx * 2f, checklistZoomed.checklistRowSpacingPx, 0.05f)
        assertEquals(checklistBase.effectiveMaxBoxWidthPx * 2f, checklistZoomed.effectiveMaxBoxWidthPx, 2f)

        // Right-anchored note clamps max box width within canvas right margin
        val rightNote = PaperNoteLayoutSpec.compute(
            blockStyle = NoteBlockStyle.CHECKLIST,
            baseFontSizeSp = 20f,
            canvasWidthPx = baseWidth,
            anchorNormX = 0.68f
        )
        val boxLeft = 0.68f * baseWidth
        assertTrue(
            "Right-anchored box should stay within canvas width",
            boxLeft + rightNote.effectiveMaxBoxWidthPx <= baseWidth + 1f
        )
    }

    @Test
    fun paperNoteListEditorModel_handlesSyntaxFreeRoundTripEnterSplitBackspaceExitAndToggle() {
        val rawChecklist = "- [ ] 整理灵感草图\n- [x] 确认配色方案"
        val parsed = PaperNoteListEditorModel.parseEditableRows(rawChecklist, NoteBlockStyle.CHECKLIST)
        assertEquals(2, parsed.size)
        assertEquals("整理灵感草图", parsed[0].text)
        assertFalse(parsed[0].checked)
        assertEquals("确认配色方案", parsed[1].text)
        assertTrue(parsed[1].checked)
        assertFalse(parsed[0].text.contains("- ["))
        assertEquals(rawChecklist, PaperNoteListEditorModel.serializeEditableRows(parsed, NoteBlockStyle.CHECKLIST))

        // Toggle row 0 in edit mode
        val toggled = PaperNoteListEditorModel.toggleRowChecked(parsed, 0)
        assertTrue(toggled[0].checked)
        assertEquals("- [x] 整理灵感草图\n- [x] 确认配色方案", PaperNoteListEditorModel.serializeEditableRows(toggled, NoteBlockStyle.CHECKLIST))

        // Enter in middle of row 0 splits into two rows and preserves checked state on first half
        var nextId = 100L
        val splitResult = PaperNoteListEditorModel.applyRowTextChange(
            rows = parsed,
            rowIndex = 0,
            newText = "整理灵感\n草图",
            blockStyle = NoteBlockStyle.CHECKLIST,
            allocateRowId = { nextId++ }
        )
        assertEquals(NoteBlockStyle.CHECKLIST, splitResult.blockStyle)
        assertEquals(3, splitResult.rows.size)
        assertEquals("整理灵感", splitResult.rows[0].text)
        assertEquals("草图", splitResult.rows[1].text)
        assertFalse(splitResult.rows[1].checked)
        assertEquals(1, splitResult.focusedRowIndex)
        assertEquals(0, splitResult.focusedCursorOffset)

        // Enter on trailing blank row removes blank row and focuses previous row end
        val withBlank = splitResult.rows + NoteEditableListRow(id = nextId++, text = "", checked = false)
        val blankEnterMulti = PaperNoteListEditorModel.applyRowTextChange(
            rows = withBlank,
            rowIndex = withBlank.lastIndex,
            newText = "\n",
            blockStyle = NoteBlockStyle.CHECKLIST,
            allocateRowId = { nextId++ }
        )
        assertEquals(3, blankEnterMulti.rows.size)
        assertEquals(2, blankEnterMulti.focusedRowIndex)

        // Enter on sole blank row exits list mode to BODY
        val soleBlank = PaperNoteListEditorModel.parseEditableRows("", NoteBlockStyle.CHECKLIST)
        val exitByEnter = PaperNoteListEditorModel.applyRowTextChange(
            rows = soleBlank,
            rowIndex = 0,
            newText = "\n",
            blockStyle = NoteBlockStyle.CHECKLIST,
            allocateRowId = { nextId++ }
        )
        assertEquals(NoteBlockStyle.BODY, exitByEnter.blockStyle)
        assertEquals("", exitByEnter.exitedToPlainText)

        // Backspace at start of row 1 merges into row 0
        val merged = PaperNoteListEditorModel.handleBackspaceAtRowStart(
            rows = splitResult.rows,
            rowIndex = 1,
            blockStyle = NoteBlockStyle.CHECKLIST
        )
        assertEquals(2, merged.rows.size)
        assertEquals("整理灵感草图", merged.rows[0].text)
        assertEquals(0, merged.focusedRowIndex)
        assertEquals(4, merged.focusedCursorOffset)

        // Backspace at start of sole row exits list mode to BODY preserving plain text
        val singleBullet = PaperNoteListEditorModel.parseEditableRows("• 保留纯文本", NoteBlockStyle.BULLET)
        assertEquals("保留纯文本", singleBullet[0].text)
        val exitByBackspace = PaperNoteListEditorModel.handleBackspaceAtRowStart(
            rows = singleBullet,
            rowIndex = 0,
            blockStyle = NoteBlockStyle.BULLET
        )
        assertEquals(NoteBlockStyle.BODY, exitByBackspace.blockStyle)
        assertEquals("保留纯文本", exitByBackspace.exitedToPlainText)
    }
}
