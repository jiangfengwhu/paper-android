package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteBlockStyle
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperNoteLayoutSpec
import com.example.data.model.PaperTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportEngineCheckedNoteContrastTest {

    private fun countMatchingTextPixels(
        bitmap: Bitmap,
        targetArgb: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        channelTolerance: Int = 3
    ): Int {
        val targetR = Color.red(targetArgb)
        val targetG = Color.green(targetArgb)
        val targetB = Color.blue(targetArgb)
        val xStart = left.coerceIn(0, bitmap.width - 1)
        val xEnd = right.coerceIn(0, bitmap.width - 1)
        val yStart = top.coerceIn(0, bitmap.height - 1)
        val yEnd = bottom.coerceIn(0, bitmap.height - 1)
        var count = 0
        for (y in yStart..yEnd) {
            for (x in xStart..xEnd) {
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) > 180 &&
                    abs(Color.red(px) - targetR) <= channelTolerance &&
                    abs(Color.green(px) - targetG) <= channelTolerance &&
                    abs(Color.blue(px) - targetB) <= channelTolerance
                ) {
                    count++
                }
            }
        }
        return count
    }

    @Test
    fun renderPageToBitmapWithReport_darkPaperCheckedChecklistUsesHighContrastAdaptiveColor() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val darkPapers = listOf(
            0xFF18181BL, // Obsidian
            0xFF14213DL, // Deep Navy
            0xFF234235L  // Dark Forest
        )
        val inkColors = listOf(
            0xFFFFFFFFL, // White ink on dark paper
            0xFF1F1C19L  // Dark charcoal ink on dark paper (fallback high-contrast path)
        )

        for (darkPaperArgb in darkPapers) {
            for (inkArgb in inkColors) {
                val note = CanvasTextNote(
                    id = "nt_dark_checked",
                    text = "- [x] MMMMWWWW已完成清单项",
                    x = 0.12f,
                    y = 0.20f,
                    colorArgb = inkArgb,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 28f,
                    backgroundTintArgb = 0x00000000L,
                    blockStyle = NoteBlockStyle.CHECKLIST.name
                )
                val content = PageContent(
                    notes = listOf(note),
                    pageBackgroundArgb = darkPaperArgb
                )

                val rendered = ExportEngine.renderPageToBitmapWithReport(
                    context = context,
                    content = content,
                    template = PaperTemplate.PURE_WHITE,
                    grainEnabled = false,
                    transparentBackground = false,
                    width = 780,
                    height = 1040
                )
                val bmp = rendered.bitmap
                try {
                    val paperBase = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE, darkPaperArgb)
                    val expectedSurface = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
                        paperBaseColorArgb = paperBase,
                        noteBackgroundTintArgb = note.backgroundTintArgb
                    )
                    val expectedCheckedColor = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                        inkColorArgb = note.colorArgb,
                        surfaceBgArgb = expectedSurface
                    )

                    assertNotEquals(
                        "Dark paper 0x${darkPaperArgb.toString(16)} should not use hardcoded #8E8A84",
                        PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
                        expectedCheckedColor
                    )
                    val contrast = PaperNoteLayoutSpec.computeContrastRatio(expectedCheckedColor, expectedSurface)
                    assertTrue(
                        "Expected checked color contrast >= 4.5 on dark paper 0x${darkPaperArgb.toString(16)}, got $contrast",
                        contrast >= 4.5
                    )

                    // Text starts after the checklist circle; sample the text region
                    val metrics = ExportEngine.computeNoteBoxMetrics(note, 780f, 1040f)
                    val layoutSpec = PaperNoteLayoutSpec.compute(
                        blockStyle = NoteBlockStyle.CHECKLIST,
                        baseFontSizeSp = note.fontSizeSp,
                        canvasWidthPx = 780f,
                        anchorNormX = note.x
                    )
                    val textLeft = (metrics.contentLeft + layoutSpec.checklistLeadingWidthPx).toInt()
                    val textTop = metrics.contentTop.toInt()
                    val textRight = 740
                    val textBottom = (textTop + 160).coerceAtMost(bmp.height - 1)

                    val expectedMatches = countMatchingTextPixels(
                        bitmap = bmp,
                        targetArgb = expectedCheckedColor,
                        left = textLeft,
                        top = textTop,
                        right = textRight,
                        bottom = textBottom
                    )
                    val legacyGrayMatches = countMatchingTextPixels(
                        bitmap = bmp,
                        targetArgb = PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
                        left = textLeft,
                        top = textTop,
                        right = textRight,
                        bottom = textBottom
                    )

                    assertTrue(
                        "Expected rendered checked text pixels matching 0x${expectedCheckedColor.toUInt().toString(16)} " +
                            "on dark paper 0x${darkPaperArgb.toString(16)} (ink=0x${inkArgb.toString(16)}), found $expectedMatches",
                        expectedMatches > 20
                    )
                    assertTrue(
                        "Expected adaptive checked text pixels ($expectedMatches) to dominate over legacy warm gray ($legacyGrayMatches) " +
                            "on dark paper 0x${darkPaperArgb.toString(16)}",
                        expectedMatches > legacyGrayMatches * 3
                    )
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    @Test
    fun renderPageToBitmapWithReport_lightPaperCheckedChecklistPreservesClassicWarmGray() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lightTemplates = listOf(PaperTemplate.PURE_WHITE, PaperTemplate.CREAM_JOURNAL)

        for (template in lightTemplates) {
            val note = CanvasTextNote(
                id = "nt_light_checked",
                text = "- [x] MMMMWWWW已完成清单项",
                x = 0.12f,
                y = 0.20f,
                colorArgb = 0xFF1F1C19L,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 28f,
                backgroundTintArgb = 0x00000000L,
                blockStyle = NoteBlockStyle.CHECKLIST.name
            )
            val content = PageContent(notes = listOf(note))

            val rendered = ExportEngine.renderPageToBitmapWithReport(
                context = context,
                content = content,
                template = template,
                grainEnabled = false,
                transparentBackground = false,
                width = 780,
                height = 1040
            )
            val bmp = rendered.bitmap
            try {
                val paperBase = PaperRenderer.getPaperBaseColor(template, null)
                val expectedCheckedColor = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                    inkColorArgb = note.colorArgb,
                    surfaceBgArgb = paperBase
                )
                assertEquals(PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB, expectedCheckedColor)

                val metrics = ExportEngine.computeNoteBoxMetrics(note, 780f, 1040f)
                val layoutSpec = PaperNoteLayoutSpec.compute(
                    blockStyle = NoteBlockStyle.CHECKLIST,
                    baseFontSizeSp = note.fontSizeSp,
                    canvasWidthPx = 780f,
                    anchorNormX = note.x
                )
                val textLeft = (metrics.contentLeft + layoutSpec.checklistLeadingWidthPx).toInt()
                val textTop = metrics.contentTop.toInt()
                val matches = countMatchingTextPixels(
                    bitmap = bmp,
                    targetArgb = PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
                    left = textLeft,
                    top = textTop,
                    right = 740,
                    bottom = textTop + 160
                )
                assertTrue(
                    "Expected light paper ${template.name} to preserve classic warm gray #8E8A84, found $matches pixels",
                    matches > 20
                )
            } finally {
                bmp.recycle()
            }
        }
    }

    @Test
    fun renderPageToBitmapWithReport_lightStickyCardOverDarkPaperCompositesSurfaceToWarmGray() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val deepNavyPaper = 0xFF14213DL
        val lightStickyTint = 0xDDFBF3D5L
        val note = CanvasTextNote(
            id = "nt_sticky_over_dark",
            text = "- [x] MMMMWWWW便签卡片已勾选",
            x = 0.12f,
            y = 0.20f,
            colorArgb = 0xFF1F1C19L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 28f,
            backgroundTintArgb = lightStickyTint,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val content = PageContent(
            notes = listOf(note),
            pageBackgroundArgb = deepNavyPaper
        )

        val rendered = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = content,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 780,
            height = 1040
        )
        val bmp = rendered.bitmap
        try {
            val expectedSurface = PaperNoteLayoutSpec.compositeNoteSurfaceColorArgb(
                paperBaseColorArgb = deepNavyPaper.toInt(),
                noteBackgroundTintArgb = lightStickyTint
            )
            val expectedCheckedColor = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                inkColorArgb = note.colorArgb,
                surfaceBgArgb = expectedSurface
            )
            assertEquals(PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB, expectedCheckedColor)

            val metrics = ExportEngine.computeNoteBoxMetrics(note, 780f, 1040f)
            val layoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = NoteBlockStyle.CHECKLIST,
                baseFontSizeSp = note.fontSizeSp,
                canvasWidthPx = 780f,
                anchorNormX = note.x
            )
            val textLeft = (metrics.contentLeft + layoutSpec.checklistLeadingWidthPx).toInt()
            val textTop = metrics.contentTop.toInt()
            val matches = countMatchingTextPixels(
                bitmap = bmp,
                targetArgb = PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
                left = textLeft,
                top = textTop,
                right = 740,
                bottom = textTop + 160
            )
            assertTrue(
                "Expected light sticky card over dark paper to keep warm gray #8E8A84, found $matches pixels",
                matches > 20
            )
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun renderPageToBitmapWithReport_transparentBackgroundPreservesActualPaperContrastAndRespectsDarkCardTint() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Light paper + transparent background + no card tint -> classic warm gray (#8E8A84)
        val lightPaperNote = CanvasTextNote(
            id = "nt_transparent_light_paper",
            text = "- [x] MMMMWWWW浅色纸透明导出清单",
            x = 0.12f,
            y = 0.20f,
            colorArgb = 0xFF1F1C19L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 28f,
            backgroundTintArgb = 0x00000000L,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val lightTransparentBmp = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = PageContent(notes = listOf(lightPaperNote)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = 780,
            height = 1040
        ).bitmap
        try {
            val metrics = ExportEngine.computeNoteBoxMetrics(lightPaperNote, 780f, 1040f)
            val layoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = NoteBlockStyle.CHECKLIST,
                baseFontSizeSp = lightPaperNote.fontSizeSp,
                canvasWidthPx = 780f,
                anchorNormX = lightPaperNote.x
            )
            val textLeft = (metrics.contentLeft + layoutSpec.checklistLeadingWidthPx).toInt()
            val textTop = metrics.contentTop.toInt()
            val warmGrayMatches = countMatchingTextPixels(
                bitmap = lightTransparentBmp,
                targetArgb = PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
                left = textLeft,
                top = textTop,
                right = 740,
                bottom = textTop + 160
            )
            assertTrue(
                "Light paper transparent export without dark card should keep warm gray #8E8A84, found $warmGrayMatches pixels",
                warmGrayMatches > 20
            )
        } finally {
            lightTransparentBmp.recycle()
        }

        // 2. Dark paper + transparent background + light ink note -> matches non-transparent high-contrast adaptive checked color
        val darkPaperArgb = 0xFF18181BL
        val darkPaperNote = CanvasTextNote(
            id = "nt_transparent_dark_paper",
            text = "- [x] MMMMWWWW深色纸透明导出清单",
            x = 0.12f,
            y = 0.20f,
            colorArgb = 0xFFFFFFFFL,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 28f,
            backgroundTintArgb = 0x00000000L,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val darkPaperContent = PageContent(notes = listOf(darkPaperNote), pageBackgroundArgb = darkPaperArgb)
        val darkTransparentBmp = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = darkPaperContent,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = 780,
            height = 1040
        ).bitmap
        val darkOpaqueBmp = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = darkPaperContent,
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 780,
            height = 1040
        ).bitmap
        try {
            val paperBase = PaperRenderer.getPaperBaseColor(PaperTemplate.PURE_WHITE, darkPaperArgb)
            val expectedCheckedColor = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                inkColorArgb = darkPaperNote.colorArgb,
                surfaceBgArgb = paperBase
            )
            assertNotEquals(PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB, expectedCheckedColor)
            val contrast = PaperNoteLayoutSpec.computeContrastRatio(expectedCheckedColor, paperBase)
            assertTrue("Expected checked contrast >= 4.5 on dark paper, got $contrast", contrast >= 4.5)

            val metrics = ExportEngine.computeNoteBoxMetrics(darkPaperNote, 780f, 1040f)
            val layoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = NoteBlockStyle.CHECKLIST,
                baseFontSizeSp = darkPaperNote.fontSizeSp,
                canvasWidthPx = 780f,
                anchorNormX = darkPaperNote.x
            )
            val textLeft = (metrics.contentLeft + layoutSpec.checklistLeadingWidthPx).toInt()
            val textTop = metrics.contentTop.toInt()
            val transparentAdaptiveMatches = countMatchingTextPixels(
                bitmap = darkTransparentBmp,
                targetArgb = expectedCheckedColor,
                left = textLeft,
                top = textTop,
                right = 740,
                bottom = textTop + 160
            )
            val opaqueAdaptiveMatches = countMatchingTextPixels(
                bitmap = darkOpaqueBmp,
                targetArgb = expectedCheckedColor,
                left = textLeft,
                top = textTop,
                right = 740,
                bottom = textTop + 160
            )
            val transparentWarmGrayMatches = countMatchingTextPixels(
                bitmap = darkTransparentBmp,
                targetArgb = PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB,
                left = textLeft,
                top = textTop,
                right = 740,
                bottom = textTop + 160
            )
            assertTrue(
                "Dark paper transparent export must match non-transparent adaptive checked color (found $transparentAdaptiveMatches vs opaque $opaqueAdaptiveMatches)",
                transparentAdaptiveMatches > 20 && opaqueAdaptiveMatches > 20
            )
            assertTrue(
                "Dark paper transparent export must not fall back to light-paper warm gray (adaptive=$transparentAdaptiveMatches, gray=$transparentWarmGrayMatches)",
                transparentAdaptiveMatches > transparentWarmGrayMatches * 3
            )
            assertEquals("Uncovered background pixel on dark paper transparent export must remain alpha == 0", 0, Color.alpha(darkTransparentBmp.getPixel(10, 10)))
        } finally {
            darkTransparentBmp.recycle()
            darkOpaqueBmp.recycle()
        }

        // 3. Transparent background + dark opaque card tint -> high-contrast adaptive checked color
        val darkCardTint = 0xFF18181BL
        val darkCardNote = CanvasTextNote(
            id = "nt_transparent_dark_card",
            text = "- [x] MMMMWWWW深色卡片透明导出",
            x = 0.12f,
            y = 0.20f,
            colorArgb = 0xFFFFFFFFL,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 28f,
            backgroundTintArgb = darkCardTint,
            blockStyle = NoteBlockStyle.CHECKLIST.name
        )
        val darkCardBmp = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = PageContent(notes = listOf(darkCardNote)),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = true,
            width = 780,
            height = 1040
        ).bitmap
        try {
            val expectedCheckedColor = PaperNoteLayoutSpec.resolveCheckedNoteTextColorArgb(
                inkColorArgb = darkCardNote.colorArgb,
                surfaceBgArgb = darkCardTint.toInt()
            )
            assertFalse(expectedCheckedColor == PaperNoteLayoutSpec.CHECKED_TEXT_COLOR_ARGB)
            val metrics = ExportEngine.computeNoteBoxMetrics(darkCardNote, 780f, 1040f)
            val layoutSpec = PaperNoteLayoutSpec.compute(
                blockStyle = NoteBlockStyle.CHECKLIST,
                baseFontSizeSp = darkCardNote.fontSizeSp,
                canvasWidthPx = 780f,
                anchorNormX = darkCardNote.x
            )
            val textLeft = (metrics.contentLeft + layoutSpec.checklistLeadingWidthPx).toInt()
            val textTop = metrics.contentTop.toInt()
            val adaptiveMatches = countMatchingTextPixels(
                bitmap = darkCardBmp,
                targetArgb = expectedCheckedColor,
                left = textLeft,
                top = textTop,
                right = 740,
                bottom = textTop + 160
            )
            assertTrue(
                "Transparent export with dark card tint should render high-contrast checked color 0x${expectedCheckedColor.toUInt().toString(16)}, found $adaptiveMatches pixels",
                adaptiveMatches > 20
            )
        } finally {
            darkCardBmp.recycle()
        }
    }

    @Test
    fun renderPageToBitmapWithReport_darkPaperAdaptsBodyHeadingBulletAndUncheckedChecklistWithoutMutatingColor() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val obsidianPaper = 0xFF18181BL
        val charcoalInk = 0xFF1F1C19L
        val note = CanvasTextNote(
            id = "nt_dark_all_styles",
            text = "# MMMM标题\nMMMM正文\n• MMMM要点\n- [ ] MMMM未勾选",
            x = 0.10f,
            y = 0.16f,
            colorArgb = charcoalInk,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 26f,
            backgroundTintArgb = 0x00000000L,
            blockStyle = NoteBlockStyle.BODY.name
        )

        val darkBmp = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = PageContent(notes = listOf(note), pageBackgroundArgb = obsidianPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 780,
            height = 1040
        ).bitmap
        try {
            val whiteMatches = countMatchingTextPixels(
                bitmap = darkBmp,
                targetArgb = PaperNoteLayoutSpec.HIGH_CONTRAST_LIGHT_INK_ARGB.toInt(),
                left = 60,
                top = 140,
                right = 720,
                bottom = 600
            )
            assertTrue(
                "Dark paper export should render dark-ink note with high-contrast white ink, found $whiteMatches pixels",
                whiteMatches > 100
            )
            assertEquals("Persisted note.colorArgb must remain untouched", charcoalInk, note.colorArgb)
        } finally {
            darkBmp.recycle()
        }

        // Switching back to light paper restores original charcoal ink pixels
        val lightBmp = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = PageContent(notes = listOf(note), pageBackgroundArgb = null),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 780,
            height = 1040
        ).bitmap
        try {
            val charcoalMatches = countMatchingTextPixels(
                bitmap = lightBmp,
                targetArgb = charcoalInk.toInt(),
                left = 60,
                top = 140,
                right = 720,
                bottom = 600
            )
            assertTrue(
                "Switching back to light paper must restore original charcoal ink, found $charcoalMatches pixels",
                charcoalMatches > 100
            )
        } finally {
            lightBmp.recycle()
        }

        // Light sticky card over dark paper must NOT invert dark charcoal ink
        val stickyNote = note.copy(id = "nt_dark_sticky_keep_ink", backgroundTintArgb = 0xDDFBF3D5L)
        val stickyBmp = ExportEngine.renderPageToBitmapWithReport(
            context = context,
            content = PageContent(notes = listOf(stickyNote), pageBackgroundArgb = obsidianPaper),
            template = PaperTemplate.PURE_WHITE,
            grainEnabled = false,
            transparentBackground = false,
            width = 780,
            height = 1040
        ).bitmap
        try {
            val charcoalOnSticky = countMatchingTextPixels(
                bitmap = stickyBmp,
                targetArgb = charcoalInk.toInt(),
                left = 60,
                top = 140,
                right = 720,
                bottom = 600
            )
            assertTrue(
                "Light sticky card on dark paper must keep original charcoal ink, found $charcoalOnSticky pixels",
                charcoalOnSticky > 100
            )
        } finally {
            stickyBmp.recycle()
        }
    }
}
