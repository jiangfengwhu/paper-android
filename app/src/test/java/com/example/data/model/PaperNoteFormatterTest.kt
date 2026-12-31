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

    @Test
    fun paperNoteListEditorModel_moveRow_handlesForwardBackwardBoundsNoOpAndPreservesState() {
        val initial = listOf(
            NoteEditableListRow(id = 10L, text = "第一项", checked = false),
            NoteEditableListRow(id = 20L, text = "第二项", checked = true),
            NoteEditableListRow(id = 30L, text = "第三项", checked = false),
            NoteEditableListRow(id = 40L, text = "第四项", checked = true)
        )

        // Move forward (0 -> 2)
        val movedForward = PaperNoteListEditorModel.moveRow(initial, fromIndex = 0, toIndex = 2)
        assertEquals(listOf(20L, 30L, 10L, 40L), movedForward.map { it.id })
        assertEquals(listOf("第二项", "第三项", "第一项", "第四项"), movedForward.map { it.text })
        assertEquals(listOf(true, false, false, true), movedForward.map { it.checked })

        // Move backward (3 -> 0)
        val movedBackward = PaperNoteListEditorModel.moveRow(initial, fromIndex = 3, toIndex = 0)
        assertEquals(listOf(40L, 10L, 20L, 30L), movedBackward.map { it.id })
        assertEquals(listOf(true, false, true, false), movedBackward.map { it.checked })

        // Boundary move (0 -> lastIndex and lastIndex -> 0)
        val toEnd = PaperNoteListEditorModel.moveRow(initial, fromIndex = 0, toIndex = 3)
        assertEquals(listOf(20L, 30L, 40L, 10L), toEnd.map { it.id })
        val backToStart = PaperNoteListEditorModel.moveRow(toEnd, fromIndex = 3, toIndex = 0)
        assertEquals(initial, backToStart)

        // Same index no-op
        assertEquals(initial, PaperNoteListEditorModel.moveRow(initial, fromIndex = 1, toIndex = 1))

        // Out-of-bounds no-op
        assertEquals(initial, PaperNoteListEditorModel.moveRow(initial, fromIndex = -1, toIndex = 2))
        assertEquals(initial, PaperNoteListEditorModel.moveRow(initial, fromIndex = 0, toIndex = 4))
        assertEquals(initial, PaperNoteListEditorModel.moveRow(initial, fromIndex = 10, toIndex = -2))

        // Single-row and empty-list no-op
        val single = listOf(NoteEditableListRow(id = 1L, text = "唯一项", checked = true))
        assertEquals(single, PaperNoteListEditorModel.moveRow(single, fromIndex = 0, toIndex = 0))
        assertEquals(single, PaperNoteListEditorModel.moveRow(single, fromIndex = 0, toIndex = 1))
        assertEquals(emptyList<NoteEditableListRow>(), PaperNoteListEditorModel.moveRow(emptyList(), fromIndex = 0, toIndex = 0))
    }

    @Test
    fun paperNoteListEditorModel_reorderPersistedRows_preservesCheckedStateAndRoundTripFormat() {
        val rawChecklist = "- [ ] 准备水彩颜料\n- [x] 绘制构图线稿\n- [ ] 上色并导出"
        val reorderedChecklist = PaperNoteListEditorModel.reorderPersistedRows(
            rawText = rawChecklist,
            blockStyle = NoteBlockStyle.CHECKLIST,
            fromIndex = 2,
            toIndex = 0
        )
        assertEquals(
            "- [ ] 上色并导出\n- [ ] 准备水彩颜料\n- [x] 绘制构图线稿",
            reorderedChecklist
        )

        // Round-trip back to original order preserves exact serialized format and checked flags
        val restoredChecklist = PaperNoteListEditorModel.reorderPersistedRows(
            rawText = reorderedChecklist,
            blockStyle = NoteBlockStyle.CHECKLIST,
            fromIndex = 0,
            toIndex = 2
        )
        assertEquals(rawChecklist, restoredChecklist)

        // Bullet list reorder round-trip
        val rawBullet = "• 灵感收集\n• 色彩搭配\n• 版式定稿"
        val reorderedBullet = PaperNoteListEditorModel.reorderPersistedRows(
            rawText = rawBullet,
            blockStyle = NoteBlockStyle.BULLET,
            fromIndex = 0,
            toIndex = 2
        )
        assertEquals("• 色彩搭配\n• 版式定稿\n• 灵感收集", reorderedBullet)

        // No-op cases: non-list styles, blank text, single row, same index, out of bounds
        val plainBody = "第一段\n第二段"
        assertEquals(plainBody, PaperNoteListEditorModel.reorderPersistedRows(plainBody, NoteBlockStyle.BODY, 0, 1))
        assertEquals(plainBody, PaperNoteListEditorModel.reorderPersistedRows(plainBody, NoteBlockStyle.HEADING, 0, 1))
        assertEquals("", PaperNoteListEditorModel.reorderPersistedRows("", NoteBlockStyle.CHECKLIST, 0, 1))
        assertEquals("- [x] 单条待办", PaperNoteListEditorModel.reorderPersistedRows("- [x] 单条待办", NoteBlockStyle.CHECKLIST, 0, 1))
        assertEquals(rawChecklist, PaperNoteListEditorModel.reorderPersistedRows(rawChecklist, NoteBlockStyle.CHECKLIST, 1, 1))
        assertEquals(rawChecklist, PaperNoteListEditorModel.reorderPersistedRows(rawChecklist, NoteBlockStyle.CHECKLIST, -1, 2))
        assertEquals(rawChecklist, PaperNoteListEditorModel.reorderPersistedRows(rawChecklist, NoteBlockStyle.CHECKLIST, 0, 5))
    }

    @Test
    fun paperNoteListEditorModel_resolveVerticalDragStep_handlesVariableRowHeightsAndHysteresis() {
        val rows = listOf(
            NoteEditableListRow(id = 1L, text = "短行", checked = false),
            NoteEditableListRow(id = 2L, text = "这是一段会自动折成多行的长文本条目", checked = true),
            NoteEditableListRow(id = 3L, text = "尾行", checked = false)
        )
        val rowHeights = mapOf(1L to 40, 2L to 120, 3L to 40)
        val spacing = 10f

        // Below tall neighbor's midline threshold (0.52 * (120 + 10) = 67.6px) -> no swap
        val beforeMidline = PaperNoteListEditorModel.resolveVerticalDragStep(
            rows = rows,
            draggingRowId = 1L,
            dragOffsetY = 60f,
            rowHeightsPx = rowHeights,
            rowSpacingPx = spacing,
            fallbackRowHeightPx = 40f
        )
        assertFalse(beforeMidline.swapped)
        assertEquals(listOf(1L, 2L, 3L), beforeMidline.rows.map { it.id })
        assertEquals(60f, beforeMidline.adjustedDragOffsetY, 0.01f)

        // Crossing tall neighbor's midline (70f >= 67.6f) -> swaps past row 2 and adjusts offset by -130f
        val crossedTallRow = PaperNoteListEditorModel.resolveVerticalDragStep(
            rows = rows,
            draggingRowId = 1L,
            dragOffsetY = 70f,
            rowHeightsPx = rowHeights,
            rowSpacingPx = spacing,
            fallbackRowHeightPx = 40f
        )
        assertTrue(crossedTallRow.swapped)
        assertEquals(listOf(2L, 1L, 3L), crossedTallRow.rows.map { it.id })
        assertEquals(-60f, crossedTallRow.adjustedDragOffsetY, 0.01f)

        // Immediately re-evaluating at adjusted offset (-60f > -67.6f) must NOT ping-pong back
        val hysteresisCheck = PaperNoteListEditorModel.resolveVerticalDragStep(
            rows = crossedTallRow.rows,
            draggingRowId = 1L,
            dragOffsetY = crossedTallRow.adjustedDragOffsetY,
            rowHeightsPx = rowHeights,
            rowSpacingPx = spacing,
            fallbackRowHeightPx = 40f
        )
        assertFalse(hysteresisCheck.swapped)
        assertEquals(listOf(2L, 1L, 3L), hysteresisCheck.rows.map { it.id })

        // Dragging row 3 upward across row 2 and row 1 in one large gesture
        val multiRowJump = PaperNoteListEditorModel.resolveVerticalDragStep(
            rows = rows,
            draggingRowId = 3L,
            dragOffsetY = -170f,
            rowHeightsPx = rowHeights,
            rowSpacingPx = spacing,
            fallbackRowHeightPx = 40f
        )
        assertTrue(multiRowJump.swapped)
        assertEquals(listOf(3L, 1L, 2L), multiRowJump.rows.map { it.id })
        assertEquals(10f, multiRowJump.adjustedDragOffsetY, 0.01f)
    }

    @Test
    fun paperNoteLayoutSpec_rowSpacingAfterPx_andBlankLineHeight_unifyPerStyleSpacing() {
        val scale = 2.0f
        assertEquals(12f, PaperNoteLayoutSpec.rowSpacingAfterPx(NoteBlockStyle.CHECKLIST, scale), 0.001f)
        assertEquals(10f, PaperNoteLayoutSpec.rowSpacingAfterPx(NoteBlockStyle.BULLET, scale), 0.001f)
        assertEquals(8f, PaperNoteLayoutSpec.rowSpacingAfterPx(NoteBlockStyle.HEADING, scale), 0.001f)
        assertEquals(4f, PaperNoteLayoutSpec.rowSpacingAfterPx(NoteBlockStyle.BODY, scale), 0.001f)
        assertEquals(4f, PaperNoteLayoutSpec.rowSpacingAfterPx(NoteBlockStyle.BODY, scale, isBlankLine = true), 0.001f)
        assertEquals(0f, PaperNoteLayoutSpec.rowSpacingAfterPx(NoteBlockStyle.CHECKLIST, scale, isLastLine = true), 0.001f)
        assertEquals(0f, PaperNoteLayoutSpec.rowSpacingAfterPx(NoteBlockStyle.BODY, scale, isBlankLine = true, isLastLine = true), 0.001f)

        val blankH1x = PaperNoteLayoutSpec.computeBlankLineHeightPx(baseFontSizeSp = 20f, canvasWidthPx = 390f)
        val blankH2x = PaperNoteLayoutSpec.computeBlankLineHeightPx(baseFontSizeSp = 20f, canvasWidthPx = 780f)
        assertEquals(20f * PaperNoteLayoutSpec.composeLineHeightMultiplier(NoteBlockStyle.BODY), blankH1x, 0.01f)
        assertEquals(blankH1x * 2f, blankH2x, 0.01f)
    }

    @Test
    fun paperNoteLayoutSpec_parseRenderedLines_trimsEdgeBlankLinesAndPreservesIntermediateConsecutiveBlanks() {
        val raw = "\n  \n# 第一段标题\n\n正文段落一\n\n\n- [ ] 待办事项\n   \n"
        val rendered = PaperNoteLayoutSpec.parseRenderedLines(raw, NoteBlockStyle.BODY)
        assertEquals(6, rendered.size)

        assertEquals(2, rendered[0].lineIndex)
        assertEquals(NoteBlockStyle.HEADING, rendered[0].style)
        assertEquals("第一段标题", rendered[0].text)

        assertEquals(3, rendered[1].lineIndex)
        assertTrue(PaperNoteLayoutSpec.isBlankLine(rendered[1]))

        assertEquals(4, rendered[2].lineIndex)
        assertEquals(NoteBlockStyle.BODY, rendered[2].style)
        assertEquals("正文段落一", rendered[2].text)

        assertEquals(5, rendered[3].lineIndex)
        assertTrue(PaperNoteLayoutSpec.isBlankLine(rendered[3]))
        assertEquals(6, rendered[4].lineIndex)
        assertTrue(PaperNoteLayoutSpec.isBlankLine(rendered[4]))

        assertEquals(7, rendered[5].lineIndex)
        assertEquals(NoteBlockStyle.CHECKLIST, rendered[5].style)
        assertEquals("待办事项", rendered[5].text)
        assertFalse(rendered[5].checked)

        // All blank input returns empty list
        assertTrue(PaperNoteLayoutSpec.parseRenderedLines("\n  \n\t\n").isEmpty())
    }

    @Test
    fun paperNoteListEditorModel_serializeAndParse_losslesslyPreservesBodyPrefixesAndBackwardCompat() {
        val rows = listOf(
            NoteEditableListRow(id = 1L, text = "普通正文不加转义符", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 2L, text = "# 标题样例", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 3L, text = "- [ ] 样例", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 4L, text = "• 样例", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 5L, text = "- [x] 已完成样例", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 6L, text = "", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 7L, text = "真正标题", style = NoteBlockStyle.HEADING),
            NoteEditableListRow(id = 8L, text = "真正待办", checked = true, style = NoteBlockStyle.CHECKLIST),
            NoteEditableListRow(id = 9L, text = "真正要点", style = NoteBlockStyle.BULLET)
        )

        val (serialized, summaryStyle) = PaperNoteListEditorModel.serializeMixedRows(rows)
        assertEquals(NoteBlockStyle.BODY, summaryStyle)

        val serializedLines = serialized.split("\n")
        // Normal body text must have ZERO escape prefix
        assertEquals("普通正文不加转义符", serializedLines[0])
        assertFalse(serializedLines[0].startsWith(PaperNoteLayoutSpec.LITERAL_BODY_ESCAPE_PREFIX))
        // Literal syntax-prefixed body lines are escaped so they won't be misparsed as styled lines
        assertTrue(serializedLines[1].startsWith(PaperNoteLayoutSpec.LITERAL_BODY_ESCAPE_PREFIX))
        assertTrue(serializedLines[2].startsWith(PaperNoteLayoutSpec.LITERAL_BODY_ESCAPE_PREFIX))
        assertTrue(serializedLines[3].startsWith(PaperNoteLayoutSpec.LITERAL_BODY_ESCAPE_PREFIX))
        assertTrue(serializedLines[4].startsWith(PaperNoteLayoutSpec.LITERAL_BODY_ESCAPE_PREFIX))
        // Intermediate blank line preserved
        assertEquals("", serializedLines[5])
        // Real styled lines keep standard prefixes
        assertEquals("# 真正标题", serializedLines[6])
        assertEquals("- [x] 真正待办", serializedLines[7])
        assertEquals("• 真正要点", serializedLines[8])

        // Re-parsing for editor and for rendering both restore exact literal text & styles
        val reopenedEditor = PaperNoteListEditorModel.parseEditableMixedRows(serialized, summaryStyle)
        assertEquals(rows.size, reopenedEditor.size)
        for (i in rows.indices) {
            assertEquals("Row $i text mismatch", rows[i].text, reopenedEditor[i].text)
            assertEquals("Row $i style mismatch", rows[i].style, reopenedEditor[i].style)
            assertEquals("Row $i checked mismatch", rows[i].checked, reopenedEditor[i].checked)
        }

        val rendered = PaperNoteLayoutSpec.parseRenderedLines(serialized, summaryStyle)
        assertEquals(rows.size, rendered.size)
        assertEquals("# 标题样例", rendered[1].text)
        assertEquals(NoteBlockStyle.BODY, rendered[1].style)
        assertEquals("- [ ] 样例", rendered[2].text)
        assertEquals(NoteBlockStyle.BODY, rendered[2].style)
        assertEquals("• 样例", rendered[3].text)
        assertEquals(NoteBlockStyle.BODY, rendered[3].style)

        // Historical plain-text note backward compatibility (no escape markers)
        val legacyRaw = "# 历史标题\n• 历史要点\n- [ ] 历史待办\n- [x] 历史已完成\n历史普通正文"
        val legacyParsed = PaperNoteLayoutSpec.parseRenderedLines(legacyRaw, NoteBlockStyle.BODY)
        assertEquals(5, legacyParsed.size)
        assertEquals(NoteBlockStyle.HEADING, legacyParsed[0].style)
        assertEquals("历史标题", legacyParsed[0].text)
        assertEquals(NoteBlockStyle.BULLET, legacyParsed[1].style)
        assertEquals("历史要点", legacyParsed[1].text)
        assertEquals(NoteBlockStyle.CHECKLIST, legacyParsed[2].style)
        assertFalse(legacyParsed[2].checked)
        assertEquals(NoteBlockStyle.CHECKLIST, legacyParsed[3].style)
        assertTrue(legacyParsed[3].checked)
        assertEquals(NoteBlockStyle.BODY, legacyParsed[4].style)
        assertEquals("历史普通正文", legacyParsed[4].text)

        // Legacy note with card-level fallback HEADING and no line prefixes
        val legacyCardHeading = PaperNoteLayoutSpec.parseRenderedLines("旧卡片标题一\n\n旧卡片标题二", NoteBlockStyle.HEADING)
        assertEquals(3, legacyCardHeading.size)
        assertEquals(NoteBlockStyle.HEADING, legacyCardHeading[0].style)
        assertTrue(PaperNoteLayoutSpec.isBlankLine(legacyCardHeading[1]))
        assertEquals(NoteBlockStyle.HEADING, legacyCardHeading[2].style)
    }

    @Test
    fun paperNoteListEditorModel_dragAndMove_preservesSingleAndConsecutiveBlankLinePositions() {
        val rows = listOf(
            NoteEditableListRow(id = 1L, text = "任务甲", style = NoteBlockStyle.CHECKLIST),
            NoteEditableListRow(id = 2L, text = "", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 3L, text = "", style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 4L, text = "任务乙", checked = true, style = NoteBlockStyle.CHECKLIST),
            NoteEditableListRow(id = 5L, text = "任务丙", style = NoteBlockStyle.CHECKLIST)
        )

        // Move row 0 down across consecutive blank lines -> blanks remain at indices 1 and 2
        val movedDown = PaperNoteListEditorModel.moveRowPreservingBlankPositions(rows, fromIndex = 0, nonBlankStepDelta = 1)
        assertEquals(listOf(4L, 2L, 3L, 1L, 5L), movedDown.map { it.id })
        assertTrue(PaperNoteLayoutSpec.isBlankRow(movedDown[1]))
        assertTrue(PaperNoteLayoutSpec.isBlankRow(movedDown[2]))

        // Attempting to move a blank row is a no-op
        assertEquals(rows, PaperNoteListEditorModel.moveRowPreservingBlankPositions(rows, fromIndex = 1, nonBlankStepDelta = 1))

        // Vertical drag step across consecutive blank lines preserves blank positions
        val rowHeights = mapOf(1L to 40, 2L to 30, 3L to 30, 4L to 40, 5L to 40)
        val dragStep = PaperNoteListEditorModel.resolveVerticalDragStep(
            rows = rows,
            draggingRowId = 1L,
            dragOffsetY = 90f,
            rowHeightsPx = rowHeights,
            rowSpacingPx = 6f,
            fallbackRowHeightPx = 40f,
            preserveBlankPositions = true
        )
        assertTrue(dragStep.swapped)
        assertEquals(listOf(4L, 2L, 3L, 1L, 5L), dragStep.rows.map { it.id })
        val serialized = PaperNoteListEditorModel.serializeMixedRows(dragStep.rows).first
        assertEquals("- [x] 任务乙\n\n\n- [ ] 任务甲\n- [ ] 任务丙", serialized)
    }

    @Test
    fun resolveReadableNoteInkColorArgb_handlesDarkLightPaperCardTintsColoredInksAndLosslessRevert() {
        val creamPaper = 0xFFFAF8F5.toInt()
        val pureWhitePaper = 0xFFFFFFFF.toInt()
        val obsidianPaper = 0xFF18181B.toInt()
        val deepNavyPaper = 0xFF14213D.toInt()
        val darkForestPaper = 0xFF234235.toInt()

        val charcoalInk = 0xFF1F1C19L
        val whiteInk = 0xFFFFFFFFL
        val coralInk = 0xFFC85D3EL
        val deepBlueInk = 0xFF1E3A5FL
        val lightStickyTint = 0xDDFBF3D5L

        // 1. Dark ink on light paper -> preserved as-is
        assertEquals(charcoalInk, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(charcoalInk, creamPaper))
        assertEquals(charcoalInk, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(charcoalInk, pureWhitePaper))

        // 2. Dark ink on dark papers -> falls back to high-contrast white ink
        assertEquals(PaperNoteLayoutSpec.HIGH_CONTRAST_LIGHT_INK_ARGB, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(charcoalInk, obsidianPaper))
        assertEquals(PaperNoteLayoutSpec.HIGH_CONTRAST_LIGHT_INK_ARGB, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(charcoalInk, deepNavyPaper))
        assertEquals(PaperNoteLayoutSpec.HIGH_CONTRAST_LIGHT_INK_ARGB, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(charcoalInk, darkForestPaper))

        // 3. White ink on light paper -> falls back to high-contrast charcoal ink; preserved on dark paper
        assertEquals(PaperNoteLayoutSpec.HIGH_CONTRAST_CHARCOAL_INK_ARGB, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(whiteInk, creamPaper))
        assertEquals(whiteInk, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(whiteInk, obsidianPaper))

        // 4. Translucent light sticky card over dark paper -> composited surface is light, so dark ink is NOT inverted
        val stickySurfaceOverDark = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(deepNavyPaper, lightStickyTint)
        assertEquals(charcoalInk, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(charcoalInk, stickySurfaceOverDark))

        // 5. Colored ink boundary: vivid coral stays intact on both white & obsidian; dark navy ink adapts on obsidian
        assertEquals(coralInk, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(coralInk, pureWhitePaper))
        assertEquals(coralInk, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(coralInk, obsidianPaper))
        assertEquals(PaperNoteLayoutSpec.HIGH_CONTRAST_LIGHT_INK_ARGB, PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(deepBlueInk, obsidianPaper))

        // 6. Lossless reversion: switching dark -> light restores original ink without mutating note.colorArgb
        val note = CanvasTextNote(id = "n_revert", text = "保持原色", x = 0.2f, y = 0.2f, colorArgb = charcoalInk)
        val onDark = PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(
            note.colorArgb,
            PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(obsidianPaper, note.backgroundTintArgb)
        )
        val backOnLight = PaperNoteLayoutSpec.resolveReadableNoteInkColorArgb(
            note.colorArgb,
            PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(creamPaper, note.backgroundTintArgb)
        )
        assertEquals(PaperNoteLayoutSpec.HIGH_CONTRAST_LIGHT_INK_ARGB, onDark)
        assertEquals(charcoalInk, backOnLight)
        assertEquals(charcoalInk, note.colorArgb)
    }

    @Test
    fun applyRowHorizontalSwipe_checksChecklistWithoutWrapAndDowngradesOnLeftSwipe() {
        val initial = listOf(
            NoteEditableListRow(id = 1L, text = "标题或正文", checked = false, style = NoteBlockStyle.BODY),
            NoteEditableListRow(id = 2L, text = "待办事项", checked = false, style = NoteBlockStyle.CHECKLIST),
            NoteEditableListRow(id = 3L, text = "", checked = false, style = NoteBlockStyle.BODY)
        )

        // Checklist unchecked -> swipe right -> checked (stays CHECKLIST)
        val checkedOnce = PaperNoteListEditorModel.applyRowHorizontalSwipe(initial, rowIndex = 1, swipeRight = true)
        assertEquals(NoteBlockStyle.CHECKLIST, checkedOnce[1].style)
        assertTrue(checkedOnce[1].checked)
        assertEquals(initial[0], checkedOnce[0])

        // Checklist already checked -> swipe right again -> stays checked, never wraps to BODY
        val checkedTwice = PaperNoteListEditorModel.applyRowHorizontalSwipe(checkedOnce, rowIndex = 1, swipeRight = true)
        assertTrue("Second right swipe on checked checklist should be a no-op", checkedTwice === checkedOnce)
        assertEquals(NoteBlockStyle.CHECKLIST, checkedTwice[1].style)
        assertTrue(checkedTwice[1].checked)

        // Checklist checked -> swipe left -> unchecked (stays CHECKLIST)
        val unchecked = PaperNoteListEditorModel.applyRowHorizontalSwipe(checkedTwice, rowIndex = 1, swipeRight = false)
        assertEquals(NoteBlockStyle.CHECKLIST, unchecked[1].style)
        assertFalse(unchecked[1].checked)

        // Checklist unchecked -> swipe left -> downgrades to BULLET
        val toBullet = PaperNoteListEditorModel.applyRowHorizontalSwipe(unchecked, rowIndex = 1, swipeRight = false)
        assertEquals(NoteBlockStyle.BULLET, toBullet[1].style)
        assertFalse(toBullet[1].checked)

        // Non-checklist non-wrapping hierarchy: BODY -> HEADING -> BULLET -> CHECKLIST (unchecked) -> CHECKLIST (checked)
        val bodyToHeading = PaperNoteListEditorModel.applyRowHorizontalSwipe(initial, rowIndex = 0, swipeRight = true)
        assertEquals(NoteBlockStyle.HEADING, bodyToHeading[0].style)
        val headingToBullet = PaperNoteListEditorModel.applyRowHorizontalSwipe(bodyToHeading, rowIndex = 0, swipeRight = true)
        assertEquals(NoteBlockStyle.BULLET, headingToBullet[0].style)
        val bulletToChecklist = PaperNoteListEditorModel.applyRowHorizontalSwipe(headingToBullet, rowIndex = 0, swipeRight = true)
        assertEquals(NoteBlockStyle.CHECKLIST, bulletToChecklist[0].style)
        assertFalse(bulletToChecklist[0].checked)

        // Swipe left at BODY is non-wrapping (stays BODY, no-op)
        val bodyLeft = PaperNoteListEditorModel.applyRowHorizontalSwipe(initial, rowIndex = 0, swipeRight = false)
        assertTrue("Left swipe on BODY should not wrap around to CHECKLIST", bodyLeft === initial)

        // Blank separator row is untouched
        val blankRight = PaperNoteListEditorModel.applyRowHorizontalSwipe(initial, rowIndex = 2, swipeRight = true)
        assertTrue(blankRight === initial)
    }

    @Test
    fun applyLineHorizontalSwipeLossless_preservesSiblingLinesAndBlankLines() {
        val mixed = "# 标题\n\n- [ ] 完成横滑修复\n普通正文"

        val (checkedText, checkedSummary) = PaperNoteListEditorModel.applyLineHorizontalSwipeLossless(
            text = mixed,
            lineIndex = 2,
            swipeRight = true
        )
        assertEquals("# 标题\n\n- [x] 完成横滑修复\n普通正文", checkedText)
        assertEquals(NoteBlockStyle.BODY, checkedSummary)

        // Second swipe right keeps checked without deleting checkbox
        val (stillChecked, _) = PaperNoteListEditorModel.applyLineHorizontalSwipeLossless(
            text = checkedText,
            lineIndex = 2,
            swipeRight = true
        )
        assertEquals(checkedText, stillChecked)

        // Swipe left unchecks, second swipe left downgrades to BULLET
        val (uncheckedText, _) = PaperNoteListEditorModel.applyLineHorizontalSwipeLossless(
            text = stillChecked,
            lineIndex = 2,
            swipeRight = false
        )
        assertEquals(mixed, uncheckedText)

        val (bulletText, _) = PaperNoteListEditorModel.applyLineHorizontalSwipeLossless(
            text = uncheckedText,
            lineIndex = 2,
            swipeRight = false
        )
        assertEquals("# 标题\n\n• 完成横滑修复\n普通正文", bulletText)
    }

    @Test
    fun clampNoteAnchor_enforcesSafeCanvasBoundsAndHandlesNonFiniteInputs() {
        val (minX, minY) = PaperNoteLayoutSpec.clampNoteAnchor(-0.5f, -0.2f)
        assertEquals(PaperNoteLayoutSpec.MIN_NOTE_ANCHOR_X, minX, 0.0001f)
        assertEquals(PaperNoteLayoutSpec.MIN_NOTE_ANCHOR_Y, minY, 0.0001f)

        val (maxX, maxY) = PaperNoteLayoutSpec.clampNoteAnchor(1.5f, 1.2f)
        assertEquals(PaperNoteLayoutSpec.MAX_NOTE_ANCHOR_X, maxX, 0.0001f)
        assertEquals(PaperNoteLayoutSpec.MAX_NOTE_ANCHOR_Y, maxY, 0.0001f)

        val (midX, midY) = PaperNoteLayoutSpec.clampNoteAnchor(0.42f, 0.58f)
        assertEquals(0.42f, midX, 0.0001f)
        assertEquals(0.58f, midY, 0.0001f)

        val (nanX, nanY) = PaperNoteLayoutSpec.clampNoteAnchor(Float.NaN, Float.POSITIVE_INFINITY)
        assertEquals(0.16f, nanX, 0.0001f)
        assertEquals(0.24f, nanY, 0.0001f)
    }
}
