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
}
