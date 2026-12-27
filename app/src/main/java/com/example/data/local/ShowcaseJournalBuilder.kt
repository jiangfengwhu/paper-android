package com.example.data.local

import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.squareup.moshi.Moshi
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Builds the flagship built-in Showcase Journal ("2025") with 14 promotional-grade spreads
 * faithfully recreating the iconic annual scrapbook from the reference video:
 * - Page 1: "hello 2025" Red Apple & Scarf Puppy opening spread
 * - Pages 2–13: January–December rainbow-edged monthly calendar collage spreads with
 *   distinctive left-wing motifs, crisp 7-column calendar grids, curated CC0/Public Domain
 *   photography & original studio-illustrated stickers, and hand-drawn accents
 * - Page 14: "bye 2025 bye~" Red Apple & Scarf Puppy closing spread
 */
object ShowcaseJournalBuilder {

    const val SHOWCASE_JOURNAL_ID = "journal_seed_showcase"
    const val SHOWCASE_COVER_ID = "showcase_atelier"
    const val SHOWCASE_TITLE = "2025"
    const val SHOWCASE_PAGE_COUNT = 14

    fun build(
        moshi: Moshi,
        assets: Map<String, ResolvedShowcaseAsset>,
        sortOrder: Int = 0,
        now: Long = System.currentTimeMillis()
    ): Pair<JournalEntity, List<PageEntity>> {
        val adapter = moshi.adapter(PageContent::class.java)

        val journal = JournalEntity(
            id = SHOWCASE_JOURNAL_ID,
            title = SHOWCASE_TITLE,
            coverType = "BUILTIN",
            coverValue = SHOWCASE_COVER_ID,
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = sortOrder,
            createdAt = now,
            updatedAt = now
        )

        val monthThemes = listOf(
            MonthSpec(
                id = "p_showcase_2",
                monthName = "January",
                bgArgb = 0xFFFAF7F0L,
                yearColorArgb = 0xFFD24D78L,
                gridColorArgb = 0xFFD45276L,
                headerTextArgb = 0xFF2B2825L,
                weekdayColorArgb = 0xFFD24D78L,
                accentColorArgb = 0xFFD1242CL,
                darkBg = false,
                motif = LeftMotif.CNY_BANNER,
                miniCal = "一 二 三 四 五 六 天\n      1  2  3  4  5\n 6  7  8  9 10 11 12\n13 14 15 16 17 18 19\n20 21 22 23 24 25 26\n27 28 29 30 31",
                stickers = listOf(
                    StickerSlot(2, 0, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", -2.5f),
                    StickerSlot(4, 0, ShowcaseAssetManager.KEY_STICKER_COFFEE, "FREEHAND_OVAL", 3.0f),
                    StickerSlot(6, 0, ShowcaseAssetManager.KEY_MOUNTAINS, "RECT", -1.5f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_STICKER_CAKE, "ROUNDED", 2.0f),
                    StickerSlot(2, 1, ShowcaseAssetManager.KEY_VENICE, "RECT", -3.0f),
                    StickerSlot(5, 1, ShowcaseAssetManager.KEY_STICKER_PERSIMMON, "FREEHAND_OVAL", 2.2f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -2.0f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_STICKER_HOTPOT, "FREEHAND_OVAL", 2.5f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_SUNFLOWERS, "RECT", -1.8f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", 2.4f),
                    StickerSlot(3, 3, ShowcaseAssetManager.KEY_SUNSET, "ROUNDED", -2.0f),
                    StickerSlot(5, 4, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "RECT", 3.2f),
                    StickerSlot(2, 4, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "ROUNDED", -2.2f)
                ),
                moodTag = "元旦快乐",
                moodCell = 3 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_3",
                monthName = "February",
                bgArgb = 0xFFC9242EL,
                yearColorArgb = 0xFFFAF6EEL,
                gridColorArgb = 0xDDFDF7ECL,
                headerTextArgb = 0xFFFAF6EEL,
                weekdayColorArgb = 0xFFFAF6EEL,
                accentColorArgb = 0xFFF7D560L,
                darkBg = true,
                motif = LeftMotif.PINE_WINDOW,
                miniCal = "一 二 三 四 五 六 天\n               1  2\n 3  4  5  6  7  8  9\n10 11 12 13 14 15 16\n17 18 19 20 21 22 23\n24 25 26 27 28",
                stickers = listOf(
                    StickerSlot(3, 0, ShowcaseAssetManager.KEY_STICKER_HOTPOT, "FREEHAND_OVAL", -2.0f),
                    StickerSlot(5, 0, ShowcaseAssetManager.KEY_AMALFI, "ROUNDED", 2.5f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_STICKER_CAKE, "ROUNDED", -3.0f),
                    StickerSlot(2, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "FREEHAND_OVAL", 1.8f),
                    StickerSlot(6, 1, ShowcaseAssetManager.KEY_STICKER_PERSIMMON, "ROUNDED", -2.4f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_MOUNTAINS, "RECT", 2.2f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", -2.2f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_SUNSET, "RECT", 2.0f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "ROUNDED", -1.6f),
                    StickerSlot(2, 3, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", -1.5f),
                    StickerSlot(5, 3, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", 3.0f),
                    StickerSlot(3, 4, ShowcaseAssetManager.KEY_VENICE, "ROUNDED", -2.5f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "FREEHAND_OVAL", 2.0f)
                ),
                moodTag = "春日来信",
                moodCell = 2 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_4",
                monthName = "March",
                bgArgb = 0xFFF6F1E5L,
                yearColorArgb = 0xFF3FA8B4L,
                gridColorArgb = 0xFF42AEB8L,
                headerTextArgb = 0xFF2B2825L,
                weekdayColorArgb = 0xFF3FA8B4L,
                accentColorArgb = 0xFFD95B38L,
                darkBg = false,
                motif = LeftMotif.PALETTE_DOTS,
                miniCal = "一 二 三 四 五 六 天\n               1  2\n 3  4  5  6  7  8  9\n10 11 12 13 14 15 16\n17 18 19 20 21 22 23\n24 25 26 27 28 29 30\n31",
                stickers = listOf(
                    StickerSlot(2, 0, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -1.5f),
                    StickerSlot(5, 0, ShowcaseAssetManager.KEY_STICKER_SUCCULENT, "FREEHAND_OVAL", 2.8f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_MOUNTAINS, "RECT", -2.5f),
                    StickerSlot(3, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "ROUNDED", 2.0f),
                    StickerSlot(6, 1, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", -2.0f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", 3.0f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_WATER_LILIES, "ROUNDED", -2.2f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_STICKER_PUPPY, "FREEHAND_OVAL", 2.4f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_SUNFLOWERS, "RECT", -1.8f),
                    StickerSlot(3, 3, ShowcaseAssetManager.KEY_VENICE, "ROUNDED", -2.2f),
                    StickerSlot(5, 3, ShowcaseAssetManager.KEY_STICKER_CAKE, "FREEHAND_OVAL", 1.8f),
                    StickerSlot(2, 4, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "ROUNDED", 2.6f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_AMALFI, "RECT", -2.0f)
                ),
                moodTag = "Good Day",
                moodCell = 3 to 0,
                template = PaperTemplate.CREAM_JOURNAL
            ),
            MonthSpec(
                id = "p_showcase_5",
                monthName = "April",
                bgArgb = 0xFF23B097L,
                yearColorArgb = 0xFFFFFFFFL,
                gridColorArgb = 0xDDFFFFFFL,
                headerTextArgb = 0xFFFFFFFFL,
                weekdayColorArgb = 0xFFFAF6EEL,
                accentColorArgb = 0xFFF8D65AL,
                darkBg = true,
                motif = LeftMotif.LILAC_FLOWER,
                miniCal = "一 二 三 四 五 六 天\n   1  2  3  4  5  6\n 7  8  9 10 11 12 13\n14 15 16 17 18 19 20\n21 22 23 24 25 26 27\n28 29 30",
                stickers = listOf(
                    StickerSlot(3, 0, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", 2.2f),
                    StickerSlot(6, 0, ShowcaseAssetManager.KEY_WATER_LILIES, "FREEHAND_OVAL", -2.5f),
                    StickerSlot(1, 1, ShowcaseAssetManager.KEY_MOUNTAINS, "ROUNDED", 1.5f),
                    StickerSlot(4, 1, ShowcaseAssetManager.KEY_STICKER_SUCCULENT, "ROUNDED", -3.0f),
                    StickerSlot(0, 2, ShowcaseAssetManager.KEY_STICKER_CAKE, "FREEHAND_OVAL", 2.5f),
                    StickerSlot(2, 2, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", -1.8f),
                    StickerSlot(5, 2, ShowcaseAssetManager.KEY_AMALFI, "RECT", -2.0f),
                    StickerSlot(1, 3, ShowcaseAssetManager.KEY_STICKER_COFFEE, "ROUNDED", 2.8f),
                    StickerSlot(3, 3, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -2.2f),
                    StickerSlot(6, 3, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", -1.8f),
                    StickerSlot(0, 4, ShowcaseAssetManager.KEY_SUNFLOWERS, "FREEHAND_OVAL", 2.2f),
                    StickerSlot(4, 4, ShowcaseAssetManager.KEY_VENICE, "RECT", -2.4f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "ROUNDED", 1.6f)
                ),
                moodTag = "青草微风",
                moodCell = 2 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_6",
                monthName = "May",
                bgArgb = 0xFFF7EFE2L,
                yearColorArgb = 0xFFE35C54L,
                gridColorArgb = 0xFFE4675EL,
                headerTextArgb = 0xFF2B2825L,
                weekdayColorArgb = 0xFFE35C54L,
                accentColorArgb = 0xFF4CA892L,
                darkBg = false,
                motif = LeftMotif.WASHI_STRIPS,
                miniCal = "一 二 三 四 五 六 天\n         1  2  3  4\n 5  6  7  8  9 10 11\n12 13 14 15 16 17 18\n19 20 21 22 23 24 25\n26 27 28 29 30 31",
                stickers = listOf(
                    StickerSlot(2, 0, ShowcaseAssetManager.KEY_SUNFLOWERS, "ROUNDED", -2.2f),
                    StickerSlot(5, 0, ShowcaseAssetManager.KEY_STICKER_CAKE, "FREEHAND_OVAL", 2.8f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_VENICE, "RECT", -1.8f),
                    StickerSlot(3, 1, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", 3.0f),
                    StickerSlot(6, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "ROUNDED", -2.5f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", 2.0f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_WATER_LILIES, "ROUNDED", -2.0f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_STICKER_WATERMELON, "FREEHAND_OVAL", 2.2f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", -2.4f),
                    StickerSlot(2, 3, ShowcaseAssetManager.KEY_GOLDEN_GATE, "RECT", 1.8f),
                    StickerSlot(5, 3, ShowcaseAssetManager.KEY_STICKER_SUCCULENT, "FREEHAND_OVAL", 2.5f),
                    StickerSlot(3, 4, ShowcaseAssetManager.KEY_AMALFI, "ROUNDED", -2.0f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", 2.4f)
                ),
                moodTag = "初夏漫游",
                moodCell = 3 to 0,
                template = PaperTemplate.DOT_GRID
            ),
            MonthSpec(
                id = "p_showcase_7",
                monthName = "June",
                bgArgb = 0xFF8463B8L,
                yearColorArgb = 0xFFFFFFFFL,
                gridColorArgb = 0xDDFFFFFFL,
                headerTextArgb = 0xFFFFFFFFL,
                weekdayColorArgb = 0xFFFAF6EEL,
                accentColorArgb = 0xFFD2E864L,
                darkBg = true,
                motif = LeftMotif.BALLOONS,
                miniCal = "一 二 三 四 五 六 天\n                  1\n 2  3  4  5  6  7  8\n 9 10 11 12 13 14 15\n16 17 18 19 20 21 22\n23 24 25 26 27 28 29\n30",
                stickers = listOf(
                    StickerSlot(4, 0, ShowcaseAssetManager.KEY_STICKER_WATERMELON, "ROUNDED", -2.5f),
                    StickerSlot(6, 0, ShowcaseAssetManager.KEY_WATER_LILIES, "FREEHAND_OVAL", 2.2f),
                    StickerSlot(1, 1, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -1.8f),
                    StickerSlot(3, 1, ShowcaseAssetManager.KEY_GOLDEN_GATE, "RECT", 2.8f),
                    StickerSlot(5, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "FREEHAND_OVAL", -2.0f),
                    StickerSlot(0, 2, ShowcaseAssetManager.KEY_STICKER_CAKE, "FREEHAND_OVAL", 2.0f),
                    StickerSlot(2, 2, ShowcaseAssetManager.KEY_MOUNTAINS, "RECT", -2.2f),
                    StickerSlot(5, 2, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", -2.4f),
                    StickerSlot(1, 3, ShowcaseAssetManager.KEY_AMALFI, "ROUNDED", -2.0f),
                    StickerSlot(4, 3, ShowcaseAssetManager.KEY_STICKER_SUCCULENT, "ROUNDED", 2.6f),
                    StickerSlot(6, 3, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "RECT", 3.2f),
                    StickerSlot(2, 4, ShowcaseAssetManager.KEY_SUNSET, "ROUNDED", -1.8f),
                    StickerSlot(5, 4, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", 2.4f)
                ),
                moodTag = "紫藤花季",
                moodCell = 2 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_8",
                monthName = "July",
                bgArgb = 0xFFF6D9C6L,
                yearColorArgb = 0xFF7B57A8L,
                gridColorArgb = 0xFF8360B0L,
                headerTextArgb = 0xFF2F2633L,
                weekdayColorArgb = 0xFF7B57A8L,
                accentColorArgb = 0xFFE8564AL,
                darkBg = false,
                motif = LeftMotif.RAINBOW_BAR,
                miniCal = "一 二 三 四 五 六 天\n   1  2  3  4  5  6\n 7  8  9 10 11 12 13\n14 15 16 17 18 19 20\n21 22 23 24 25 26 27\n28 29 30 31",
                stickers = listOf(
                    StickerSlot(2, 0, ShowcaseAssetManager.KEY_STICKER_WATERMELON, "FREEHAND_OVAL", 2.5f),
                    StickerSlot(5, 0, ShowcaseAssetManager.KEY_SUNFLOWERS, "ROUNDED", -2.0f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_AMALFI, "RECT", 2.2f),
                    StickerSlot(3, 1, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", -2.8f),
                    StickerSlot(6, 1, ShowcaseAssetManager.KEY_SUNSET, "ROUNDED", 1.8f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_STICKER_COFFEE, "FREEHAND_OVAL", -2.2f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_WATER_LILIES, "RECT", 2.6f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_STICKER_CAKE, "ROUNDED", -2.0f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", 2.0f),
                    StickerSlot(2, 3, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -2.4f),
                    StickerSlot(5, 3, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", -1.5f),
                    StickerSlot(3, 4, ShowcaseAssetManager.KEY_GOLDEN_GATE, "RECT", 2.2f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "ROUNDED", -2.6f)
                ),
                moodTag = "HAPPY",
                moodCell = 6 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_9",
                monthName = "August",
                bgArgb = 0xFF246DC2L,
                yearColorArgb = 0xFFFAF3D6L,
                gridColorArgb = 0xDDFFFFFFL,
                headerTextArgb = 0xFFFFFFFFL,
                weekdayColorArgb = 0xFFFAF3D6L,
                accentColorArgb = 0xFFF7C948L,
                darkBg = true,
                motif = LeftMotif.RETRO_DIALOG,
                miniCal = "一 二 三 四 五 六 天\n            1  2  3\n 4  5  6  7  8  9 10\n11 12 13 14 15 16 17\n18 19 20 21 22 23 24\n25 26 27 28 29 30 31",
                stickers = listOf(
                    StickerSlot(4, 0, ShowcaseAssetManager.KEY_GOLDEN_GATE, "ROUNDED", -2.0f),
                    StickerSlot(6, 0, ShowcaseAssetManager.KEY_STICKER_WATERMELON, "FREEHAND_OVAL", 2.6f),
                    StickerSlot(1, 1, ShowcaseAssetManager.KEY_AMALFI, "RECT", -2.4f),
                    StickerSlot(3, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "ROUNDED", 2.0f),
                    StickerSlot(5, 1, ShowcaseAssetManager.KEY_SUNFLOWERS, "ROUNDED", -1.8f),
                    StickerSlot(0, 2, ShowcaseAssetManager.KEY_SUNSET, "RECT", 2.5f),
                    StickerSlot(2, 2, ShowcaseAssetManager.KEY_STICKER_CAKE, "FREEHAND_OVAL", -2.0f),
                    StickerSlot(5, 2, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -2.2f),
                    StickerSlot(1, 3, ShowcaseAssetManager.KEY_STICKER_MATCHA, "FREEHAND_OVAL", -1.8f),
                    StickerSlot(4, 3, ShowcaseAssetManager.KEY_VENICE, "RECT", 2.4f),
                    StickerSlot(6, 3, ShowcaseAssetManager.KEY_MOUNTAINS, "ROUNDED", 2.8f),
                    StickerSlot(2, 4, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", -2.2f),
                    StickerSlot(5, 4, ShowcaseAssetManager.KEY_STICKER_SUCCULENT, "FREEHAND_OVAL", 2.0f)
                ),
                moodTag = "盛夏晴空",
                moodCell = 2 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_10",
                monthName = "September",
                bgArgb = 0xFFFAF0BDL,
                yearColorArgb = 0xFF2E6AB8L,
                gridColorArgb = 0xFF3470C0L,
                headerTextArgb = 0xFF243044L,
                weekdayColorArgb = 0xFF2E6AB8L,
                accentColorArgb = 0xFFD63B32L,
                darkBg = false,
                motif = LeftMotif.GOOD_VIBES,
                miniCal = "一 二 三 四 五 六 天\n 1  2  3  4  5  6  7\n 8  9 10 11 12 13 14\n15 16 17 18 19 20 21\n22 23 24 25 26 27 28\n29 30",
                stickers = listOf(
                    StickerSlot(2, 0, ShowcaseAssetManager.KEY_STICKER_PERSIMMON, "ROUNDED", -2.2f),
                    StickerSlot(5, 0, ShowcaseAssetManager.KEY_VENICE, "RECT", 2.4f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "FREEHAND_OVAL", -1.8f),
                    StickerSlot(3, 1, ShowcaseAssetManager.KEY_MOUNTAINS, "ROUNDED", 2.6f),
                    StickerSlot(6, 1, ShowcaseAssetManager.KEY_STICKER_CAKE, "ROUNDED", -2.0f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_SUNFLOWERS, "RECT", 2.2f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_STICKER_SUCCULENT, "FREEHAND_OVAL", -2.5f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", 2.0f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_STICKER_HOTPOT, "FREEHAND_OVAL", -2.2f),
                    StickerSlot(2, 3, ShowcaseAssetManager.KEY_WATER_LILIES, "ROUNDED", 1.8f),
                    StickerSlot(5, 3, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "ROUNDED", 2.0f),
                    StickerSlot(3, 4, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", -2.4f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_SUNSET, "RECT", 2.2f)
                ),
                moodTag = "金秋拾光",
                moodCell = 3 to 0,
                template = PaperTemplate.SQUARE_GRID
            ),
            MonthSpec(
                id = "p_showcase_11",
                monthName = "October",
                bgArgb = 0xFFCEE5F5L,
                yearColorArgb = 0xFF285EA8L,
                gridColorArgb = 0xFF346BB5L,
                headerTextArgb = 0xFF1F2E42L,
                weekdayColorArgb = 0xFF285EA8L,
                accentColorArgb = 0xFF8B6EC2L,
                darkBg = false,
                motif = LeftMotif.CLOUD_FLOWER,
                miniCal = "一 二 三 四 五 六 天\n      1  2  3  4  5\n 6  7  8  9 10 11 12\n13 14 15 16 17 18 19\n20 21 22 23 24 25 26\n27 28 29 30 31",
                stickers = listOf(
                    StickerSlot(4, 0, ShowcaseAssetManager.KEY_MOUNTAINS, "ROUNDED", -2.0f),
                    StickerSlot(6, 0, ShowcaseAssetManager.KEY_STICKER_PERSIMMON, "FREEHAND_OVAL", 2.5f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", -2.2f),
                    StickerSlot(2, 1, ShowcaseAssetManager.KEY_STICKER_HOTPOT, "ROUNDED", 2.4f),
                    StickerSlot(5, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "ROUNDED", -1.8f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_GOLDEN_GATE, "RECT", 2.0f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -2.6f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_SUNFLOWERS, "ROUNDED", 2.2f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_STICKER_MATCHA, "FREEHAND_OVAL", -2.0f),
                    StickerSlot(3, 3, ShowcaseAssetManager.KEY_AMALFI, "RECT", 2.4f),
                    StickerSlot(6, 3, ShowcaseAssetManager.KEY_STICKER_CAKE, "FREEHAND_OVAL", 2.2f),
                    StickerSlot(2, 4, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "ROUNDED", -2.2f),
                    StickerSlot(5, 4, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", 1.8f)
                ),
                moodTag = "秋风微凉",
                moodCell = 2 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_12",
                monthName = "November",
                bgArgb = 0xFFF59722L,
                yearColorArgb = 0xFFFFFFFFL,
                gridColorArgb = 0xDDFFFFFFL,
                headerTextArgb = 0xFFFFFFFFL,
                weekdayColorArgb = 0xFFFAF6EEL,
                accentColorArgb = 0xFF2E6AB8L,
                darkBg = true,
                motif = LeftMotif.HAPPY_BANNER,
                miniCal = "一 二 三 四 五 六 天\n               1  2\n 3  4  5  6  7  8  9\n10 11 12 13 14 15 16\n17 18 19 20 21 22 23\n24 25 26 27 28 29 30",
                stickers = listOf(
                    StickerSlot(3, 0, ShowcaseAssetManager.KEY_STICKER_PERSIMMON, "FREEHAND_OVAL", -2.2f),
                    StickerSlot(6, 0, ShowcaseAssetManager.KEY_SUNSET, "ROUNDED", 2.4f),
                    StickerSlot(1, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "ROUNDED", -2.5f),
                    StickerSlot(4, 1, ShowcaseAssetManager.KEY_SUNFLOWERS, "RECT", 2.0f),
                    StickerSlot(6, 1, ShowcaseAssetManager.KEY_STICKER_MATCHA, "ROUNDED", -2.0f),
                    StickerSlot(0, 2, ShowcaseAssetManager.KEY_STICKER_HOTPOT, "FREEHAND_OVAL", -1.8f),
                    StickerSlot(3, 2, ShowcaseAssetManager.KEY_VENICE, "ROUNDED", 2.6f),
                    StickerSlot(5, 2, ShowcaseAssetManager.KEY_BOTANICAL_FERN, "RECT", -2.2f),
                    StickerSlot(2, 3, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", 2.2f),
                    StickerSlot(5, 3, ShowcaseAssetManager.KEY_STICKER_CAKE, "ROUNDED", -2.0f),
                    StickerSlot(0, 4, ShowcaseAssetManager.KEY_MOUNTAINS, "RECT", 2.4f),
                    StickerSlot(4, 4, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -1.8f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "FREEHAND_OVAL", 2.6f)
                ),
                moodTag = "DAILY\nSMILE",
                moodCell = 2 to 0,
                template = PaperTemplate.PURE_WHITE
            ),
            MonthSpec(
                id = "p_showcase_13",
                monthName = "December",
                bgArgb = 0xFFF5B9A6L,
                yearColorArgb = 0xFF285EA8L,
                gridColorArgb = 0xFF346BB5L,
                headerTextArgb = 0xFF2B2422L,
                weekdayColorArgb = 0xFF285EA8L,
                accentColorArgb = 0xFFD93B38L,
                darkBg = false,
                motif = LeftMotif.CASSETTE_ROSE,
                miniCal = "一 二 三 四 五 六 天\n 1  2  3  4  5  6  7\n 8  9 10 11 12 13 14\n15 16 17 18 19 20 21\n22 23 24 25 26 27 28\n29 30 31",
                stickers = listOf(
                    StickerSlot(2, 0, ShowcaseAssetManager.KEY_STICKER_CASSETTE, "ROUNDED", -2.0f),
                    StickerSlot(5, 0, ShowcaseAssetManager.KEY_STICKER_HOTPOT, "FREEHAND_OVAL", 2.5f),
                    StickerSlot(0, 1, ShowcaseAssetManager.KEY_STICKER_COFFEE, "ROUNDED", -2.2f),
                    StickerSlot(3, 1, ShowcaseAssetManager.KEY_GOLDEN_GATE, "RECT", 2.2f),
                    StickerSlot(6, 1, ShowcaseAssetManager.KEY_STICKER_CAKE, "ROUNDED", -2.5f),
                    StickerSlot(1, 2, ShowcaseAssetManager.KEY_STICKER_PERSIMMON, "FREEHAND_OVAL", 1.8f),
                    StickerSlot(4, 2, ShowcaseAssetManager.KEY_SUNSET, "RECT", -2.0f),
                    StickerSlot(6, 2, ShowcaseAssetManager.KEY_STICKER_SUCCULENT, "ROUNDED", 2.4f),
                    StickerSlot(0, 3, ShowcaseAssetManager.KEY_VENICE, "RECT", -1.8f),
                    StickerSlot(2, 3, ShowcaseAssetManager.KEY_STICKER_PUPPY, "ROUNDED", 2.6f),
                    StickerSlot(5, 3, ShowcaseAssetManager.KEY_STICKER_MATCHA, "FREEHAND_OVAL", -2.2f),
                    StickerSlot(3, 4, ShowcaseAssetManager.KEY_MOUNTAINS, "ROUNDED", 2.0f),
                    StickerSlot(6, 4, ShowcaseAssetManager.KEY_STICKER_RETRO_TV, "ROUNDED", -2.4f)
                ),
                moodTag = "岁末温暖",
                moodCell = 3 to 0,
                template = PaperTemplate.CREAM_JOURNAL
            )
        )

        val pageSpecs = mutableListOf<PageSpec>()
        pageSpecs += PageSpec(
            id = "p_showcase_1",
            title = "hello 2025",
            template = PaperTemplate.PURE_WHITE,
            content = buildAppleBookendSpread(isClosing = false, t0 = now + 1000L)
        )
        monthThemes.forEachIndexed { idx, spec ->
            pageSpecs += PageSpec(
                id = spec.id,
                title = spec.monthName,
                template = spec.template,
                content = buildMonthlyCalendarSpread(spec, assets, now + (idx + 2) * 1000L)
            )
        }
        pageSpecs += PageSpec(
            id = "p_showcase_14",
            title = "bye 2025",
            template = PaperTemplate.PURE_WHITE,
            content = buildAppleBookendSpread(isClosing = true, t0 = now + 14000L)
        )

        val pages = pageSpecs.mapIndexed { idx, spec ->
            PageEntity(
                id = spec.id,
                journalId = SHOWCASE_JOURNAL_ID,
                pageIndex = idx,
                title = spec.title,
                paperTemplate = spec.template.name,
                paperGrainEnabled = true,
                contentJson = adapter.toJson(spec.content),
                updatedAt = now + idx * 100L
            )
        }

        return journal to pages
    }

    private enum class LeftMotif {
        CNY_BANNER,
        PINE_WINDOW,
        PALETTE_DOTS,
        LILAC_FLOWER,
        WASHI_STRIPS,
        BALLOONS,
        RAINBOW_BAR,
        RETRO_DIALOG,
        GOOD_VIBES,
        CLOUD_FLOWER,
        HAPPY_BANNER,
        CASSETTE_ROSE
    }

    private data class StickerSlot(
        val col: Int,
        val row: Int,
        val assetKey: String,
        val cropShape: String,
        val rotationDeg: Float
    )

    private data class MonthSpec(
        val id: String,
        val monthName: String,
        val bgArgb: Long,
        val yearColorArgb: Long,
        val gridColorArgb: Long,
        val headerTextArgb: Long,
        val weekdayColorArgb: Long,
        val accentColorArgb: Long,
        val darkBg: Boolean,
        val motif: LeftMotif,
        val miniCal: String,
        val stickers: List<StickerSlot>,
        val moodTag: String,
        val moodCell: Pair<Int, Int>,
        val template: PaperTemplate
    )

    private data class PageSpec(
        val id: String,
        val title: String,
        val template: PaperTemplate,
        val content: PageContent
    )

    /**
     * Page 1 ("hello 2025") and Page 14 ("bye 2025 bye~"):
     * Smooth Bezier crimson apple full-bleed silhouette, blush dimple highlight, dry-brush chalk
     * speckles, hand-painted curved espresso wooden stem, and adorable caramel scarf puppy.
     */
    private fun buildAppleBookendSpread(isClosing: Boolean, t0: Long): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val tag = if (isClosing) "bye" else "hello"

        // 1. Smooth Bezier-sampled full-bleed crimson red apple silhouette across lower 56%
        // Subdivide straight bleed edges so StrokeRenderer spline-smoothing fills 100% into both bottom corners!
        val appleTop = mutableListOf<StrokePoint>()
        val leftCurve = cubicBezierPoints(
            -0.02f, 0.56f,
            0.16f, 0.445f,
            0.35f, 0.450f,
            0.495f, 0.505f,
            steps = 22,
            t0 = t0
        )
        val rightCurve = cubicBezierPoints(
            0.495f, 0.505f,
            0.64f, 0.445f,
            0.84f, 0.445f,
            1.02f, 0.555f,
            steps = 22,
            t0 = t0 + 240
        )
        appleTop.addAll(leftCurve)
        appleTop.addAll(rightCurve.drop(1))
        appleTop.addAll(linePoints(1.02f, 0.555f, 1.02f, 1.05f, 8, t0 + 480).drop(1))
        appleTop.addAll(linePoints(1.02f, 1.05f, -0.02f, 1.05f, 10, t0 + 560).drop(1))
        appleTop.addAll(linePoints(-0.02f, 1.05f, -0.02f, 0.56f, 8, t0 + 660).drop(1))

        strokes += CanvasStroke(
            id = "sc_${tag}_apple_body",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFD1222AL,
            baseSize = 4f,
            opacity = 1.0f,
            points = appleTop
        )

        // 2. Velvety deep-crimson watercolor dimple shadow
        strokes += CanvasStroke(
            id = "sc_${tag}_dimple_shadow",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF9E151DL,
            baseSize = 52f,
            opacity = 0.38f,
            points = quadraticCurvePoints(0.32f, 0.505f, 0.495f, 0.555f, 0.67f, 0.505f, 18, t0 + 560)
        )

        // 3. Soft pale blush rim highlight curve beneath the dimple (video signature!)
        strokes += CanvasStroke(
            id = "sc_${tag}_blush_arc",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFF6D2CEL,
            baseSize = 5.2f,
            opacity = 0.72f,
            isSmartShape = true,
            points = quadraticCurvePoints(0.24f, 0.508f, 0.495f, 0.592f, 0.75f, 0.508f, 24, t0 + 620)
        )

        // 4. Painterly dry-brush chalk speckles on lower-left apple cheek
        val speckleCoords = listOf(
            Pair(0.11f, 0.78f), Pair(0.15f, 0.84f), Pair(0.19f, 0.74f), Pair(0.22f, 0.89f),
            Pair(0.26f, 0.81f), Pair(0.29f, 0.92f), Pair(0.32f, 0.71f), Pair(0.35f, 0.86f),
            Pair(0.38f, 0.76f), Pair(0.41f, 0.91f), Pair(0.17f, 0.93f), Pair(0.24f, 0.67f),
            Pair(0.31f, 0.62f), Pair(0.37f, 0.66f), Pair(0.44f, 0.82f)
        )
        speckleCoords.forEachIndexed { idx, (sx, sy) ->
            strokes += CanvasStroke(
                id = "sc_${tag}_speckle_$idx",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFFFAF2EAL,
                baseSize = if (idx % 3 == 0) 6.5f else 4.2f,
                opacity = 0.55f,
                points = listOf(
                    StrokePoint(sx, sy, 0.7f, timestamp = t0 + 700 + idx * 10),
                    StrokePoint(sx + 0.004f, sy + 0.005f, 0.5f, timestamp = t0 + 705 + idx * 10)
                )
            )
        }

        // 5. Hand-painted curved espresso wooden apple stem
        val stemPts = listOf(
            StrokePoint(0.490f, 0.552f, 0.85f, timestamp = t0 + 900),
            StrokePoint(0.478f, 0.472f, 0.85f, timestamp = t0 + 910),
            StrokePoint(0.464f, 0.392f, 0.85f, timestamp = t0 + 920),
            StrokePoint(0.470f, 0.372f, 0.85f, timestamp = t0 + 930),
            StrokePoint(0.492f, 0.372f, 0.85f, timestamp = t0 + 940),
            StrokePoint(0.502f, 0.455f, 0.85f, timestamp = t0 + 950),
            StrokePoint(0.512f, 0.548f, 0.85f, timestamp = t0 + 960)
        )
        strokes += CanvasStroke(
            id = "sc_${tag}_stem",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFF5A3D26L,
            baseSize = 4f,
            opacity = 1.0f,
            points = stemPts
        )

        // 6. Adorable caramel puppy with red-white striped scarf trotting on right apple ridge
        val px = 0.725f
        val py = 0.448f
        // Little legs
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_leg1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFB38256L,
            baseSize = 9.5f,
            isSmartShape = true,
            points = linePoints(px - 0.018f, py + 0.012f, px - 0.024f, py + 0.044f, 6, t0 + 1000)
        )
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_leg2",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFB38256L,
            baseSize = 9.5f,
            isSmartShape = true,
            points = linePoints(px + 0.026f, py + 0.012f, px + 0.032f, py + 0.044f, 6, t0 + 1020)
        )
        // Wagging tail
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_tail",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFC59567L,
            baseSize = 11f,
            isSmartShape = true,
            points = quadraticCurvePoints(px + 0.042f, py + 0.002f, px + 0.068f, py - 0.008f, px + 0.080f, py - 0.026f, 10, t0 + 1040)
        )
        // Cozy puppy body oval
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_body",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFCFA072L,
            baseSize = 4f,
            points = ellipsePoints(px + 0.008f, py + 0.004f, 0.042f, 0.025f, 20, t0 + 1060)
        )
        // Puppy head
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_head",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFD5A779L,
            baseSize = 4f,
            points = ellipsePoints(px - 0.026f, py - 0.026f, 0.028f, 0.026f, 20, t0 + 1100)
        )
        // Puppy snout
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_snout",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFD9AE83L,
            baseSize = 4f,
            points = ellipsePoints(px - 0.048f, py - 0.022f, 0.015f, 0.012f, 14, t0 + 1140)
        )
        // Floppy ear
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_ear",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFA9764CL,
            baseSize = 4f,
            points = ellipsePoints(px - 0.012f, py - 0.016f, 0.012f, 0.021f, 16, t0 + 1180)
        )
        // Red scarf + white stripes
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_scarf",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFD1242CL,
            baseSize = 11f,
            isSmartShape = true,
            points = linePoints(px - 0.036f, py - 0.002f, px + 0.036f, py - 0.006f, 10, t0 + 1220)
        )
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_scarf_stripe1",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFFAF5ECL,
            baseSize = 5.5f,
            isSmartShape = true,
            points = linePoints(px - 0.016f, py - 0.007f, px - 0.016f, py + 0.003f, 4, t0 + 1250)
        )
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_scarf_stripe2",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFFFAF5ECL,
            baseSize = 5.5f,
            isSmartShape = true,
            points = linePoints(px + 0.008f, py - 0.009f, px + 0.008f, py + 0.001f, 4, t0 + 1270)
        )
        // Cute espresso eye & nose
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_eye",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF2E1E14L,
            baseSize = 6.0f,
            isSmartShape = true,
            points = listOf(StrokePoint(px - 0.035f, py - 0.030f, 0.9f, timestamp = t0 + 1300))
        )
        strokes += CanvasStroke(
            id = "sc_${tag}_pup_nose",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF2E1E14L,
            baseSize = 7.0f,
            isSmartShape = true,
            points = listOf(StrokePoint(px - 0.060f, py - 0.024f, 0.9f, timestamp = t0 + 1320))
        )

        // 7. Editorial embossed typography (warm tan drop-shadow + crimson foreground)
        val notes = if (!isClosing) {
            listOf(
                CanvasTextNote(
                    id = "sc_hello_shadow",
                    text = "hello",
                    x = 0.064f,
                    y = 0.068f,
                    colorArgb = 0xFFC5A680L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 38f
                ),
                CanvasTextNote(
                    id = "sc_hello_main",
                    text = "hello",
                    x = 0.060f,
                    y = 0.062f,
                    colorArgb = 0xFFCE222AL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 38f
                ),
                CanvasTextNote(
                    id = "sc_2025_shadow",
                    text = "2025",
                    x = 0.214f,
                    y = 0.228f,
                    colorArgb = 0xFFC5A680L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 44f
                ),
                CanvasTextNote(
                    id = "sc_2025_main",
                    text = "2025",
                    x = 0.210f,
                    y = 0.222f,
                    colorArgb = 0xFFCE222AL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 44f
                ),
                CanvasTextNote(
                    id = "sc_hello_sig",
                    text = "paper's life",
                    x = 0.79f,
                    y = 0.875f,
                    colorArgb = 0xFFFAF5ECL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 13f
                )
            )
        } else {
            listOf(
                CanvasTextNote(
                    id = "sc_bye_l_shadow",
                    text = "bye",
                    x = 0.094f,
                    y = 0.218f,
                    colorArgb = 0xFFC5A680L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 36f
                ),
                CanvasTextNote(
                    id = "sc_bye_l_main",
                    text = "bye",
                    x = 0.090f,
                    y = 0.212f,
                    colorArgb = 0xFFCE222AL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 36f
                ),
                CanvasTextNote(
                    id = "sc_bye_2025_shadow",
                    text = "2025",
                    x = 0.374f,
                    y = 0.118f,
                    colorArgb = 0xFFC5A680L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 44f
                ),
                CanvasTextNote(
                    id = "sc_bye_2025_main",
                    text = "2025",
                    x = 0.370f,
                    y = 0.112f,
                    colorArgb = 0xFFCE222AL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 44f
                ),
                CanvasTextNote(
                    id = "sc_bye_r_shadow",
                    text = "bye~",
                    x = 0.704f,
                    y = 0.218f,
                    colorArgb = 0xFFC5A680L,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 36f
                ),
                CanvasTextNote(
                    id = "sc_bye_r_main",
                    text = "bye~",
                    x = 0.700f,
                    y = 0.212f,
                    colorArgb = 0xFFCE222AL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 36f
                ),
                CanvasTextNote(
                    id = "sc_bye_sig",
                    text = "paper's life",
                    x = 0.79f,
                    y = 0.875f,
                    colorArgb = 0xFFFAF5ECL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 13f
                )
            )
        }

        return PageContent(
            strokes = strokes,
            photos = emptyList(),
            notes = notes,
            pageBackgroundArgb = 0xFFF4EFE4L
        )
    }

    /**
     * Pages 2–13 (January through December):
     * Faithfully recreates the video's iconic rainbow-edged monthly calendar scrapbook spreads:
     * - Vibrant full-bleed page tint (creates rainbow fan edges in 3D Concertina view!)
     * - Top-left "2025" wing badge + unique monthly decorative motif on left margin
     * - Mini monthly calendar block on upper-left + crisp 7-column calendar grid
     * - Curated mix of original studio stickers & CC0/PD photos framed cleanly inside calendar cells
     */
    private fun buildMonthlyCalendarSpread(
        spec: MonthSpec,
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val notes = mutableListOf<CanvasTextNote>()

        // Grid geometry (7 columns x 5 rows, row 0 starts at col 2 leaving cols 0-1 for mini-calendar)
        val gridLeft = 0.16f
        val gridRight = 0.955f
        val gridTop = 0.195f
        val gridBottom = 0.935f
        val colCount = 7
        val rowCount = 5
        val colW = (gridRight - gridLeft) / colCount
        val rowH = (gridBottom - gridTop) / rowCount

        // Horizontal grid lines
        for (r in 0..rowCount) {
            val y = gridTop + r * rowH
            val xStart = if (r == 0) gridLeft + colW * 2 else gridLeft
            strokes += CanvasStroke(
                id = "sc_${spec.monthName}_gh_$r",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = spec.gridColorArgb,
                baseSize = 2.0f,
                opacity = 0.85f,
                isSmartShape = true,
                points = linePoints(xStart, y, gridRight, y, 16, t0 + r * 20L)
            )
        }
        // Vertical grid lines
        for (c in 0..colCount) {
            val x = gridLeft + c * colW
            val yStart = if (c < 2) gridTop + rowH else gridTop
            strokes += CanvasStroke(
                id = "sc_${spec.monthName}_gv_$c",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = spec.gridColorArgb,
                baseSize = 2.0f,
                opacity = 0.85f,
                isSmartShape = true,
                points = linePoints(x, yStart, x, gridBottom, 16, t0 + 160L + c * 20L)
            )
        }

        // Left-wing signature motif (visible in both full spread AND 3D Accordion fan edge!)
        addLeftWingMotif(spec, strokes, notes, t0 + 400L)

        // Subtle celebratory watercolor wash inside the dedicated empty mood cell
        val (moodCol, moodRow) = spec.moodCell
        val moodCenterX = gridLeft + (moodCol + 0.5f) * colW
        val moodCenterY = gridTop + (moodRow + 0.5f) * rowH
        strokes += CanvasStroke(
            id = "sc_${spec.monthName}_wash",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = spec.accentColorArgb,
            baseSize = 34f,
            opacity = 0.28f,
            points = wavePoints(moodCenterX - 0.032f, moodCenterX + 0.032f, moodCenterY + 0.01f, 0.008f, 10, t0 + 750L)
        )

        // Curated collage photos & illustrated stickers neatly placed inside calendar cells (rows 0..4)
        val photos = spec.stickers.mapIndexedNotNull { idx, slot ->
            val resolved = assets[slot.assetKey] ?: return@mapIndexedNotNull null
            val cx = gridLeft + (slot.col + 0.5f) * colW
            val cy = gridTop + (slot.row + 0.5f) * rowH
            val widthNorm = if (resolved.spec.aspectRatio >= 1.2f) 0.096f else 0.088f
            CollagePhotoItem(
                id = "sc_${spec.monthName}_st_$idx",
                filePath = resolved.absolutePath,
                centerX = cx,
                centerY = cy,
                widthNorm = widthNorm,
                aspectRatio = resolved.spec.aspectRatio,
                rotationDeg = slot.rotationDeg,
                cropShape = slot.cropShape
            )
        }

        // Top-left "2025" wing badge (peeks out cleanly in 3D Accordion fan!)
        notes += CanvasTextNote(
            id = "sc_${spec.monthName}_year",
            text = "2025",
            x = 0.018f,
            y = 0.030f,
            colorArgb = spec.yearColorArgb,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 19f
        )

        // Month title & mini calendar block inside top-left 2x1 bay (safely above gridTop = 0.195)
        notes += CanvasTextNote(
            id = "sc_${spec.monthName}_title",
            text = spec.monthName,
            x = 0.168f,
            y = 0.056f,
            colorArgb = spec.headerTextArgb,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 12f
        )
        notes += CanvasTextNote(
            id = "sc_${spec.monthName}_minical",
            text = spec.miniCal,
            x = 0.168f,
            y = 0.098f,
            colorArgb = if (spec.darkBg) 0xCCFAF6EEL else 0xAA4A443EL,
            fontStyle = NoteFontStyle.MONO.name,
            fontSizeSp = 5.3f
        )

        // Weekday column headers over columns 2..6 (WED THU FRI SAT SUN, exact video layout!)
        val weekdays = listOf("WED", "THU", "FRI", "SAT", "SUN")
        weekdays.forEachIndexed { wIdx, dayLabel ->
            val colIdx = wIdx + 2
            val x = gridLeft + colIdx * colW + colW * 0.24f
            notes += CanvasTextNote(
                id = "sc_${spec.monthName}_wd_$dayLabel",
                text = dayLabel,
                x = x,
                y = 0.145f,
                colorArgb = spec.weekdayColorArgb,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 10f
            )
        }

        // Handwritten mood annotation inside the guaranteed-empty moodCell (zero sticker overlap!)
        notes += CanvasTextNote(
            id = "sc_${spec.monthName}_mood",
            text = spec.moodTag,
            x = gridLeft + moodCol * colW + colW * 0.12f,
            y = gridTop + moodRow * rowH + rowH * 0.34f,
            colorArgb = if (spec.darkBg) 0xFFFAF6EEL else spec.accentColorArgb,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 11.5f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = spec.bgArgb
        )
    }

    private fun addLeftWingMotif(
        spec: MonthSpec,
        strokes: MutableList<CanvasStroke>,
        notes: MutableList<CanvasTextNote>,
        t0: Long
    ) {
        val m = spec.monthName
        when (spec.motif) {
            LeftMotif.CNY_BANNER -> {
                // Red vertical Chinese New Year couplet banner "万事如意" + golden firework rays
                strokes += CanvasStroke(
                    id = "sc_${m}_cny_box",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFD1242CL,
                    baseSize = 4f,
                    points = rectPoints(0.032f, 0.44f, 0.118f, 0.88f, t0)
                )
                // Firework starburst above banner
                for (i in 0 until 8) {
                    val angle = i * (PI / 4.0)
                    val cx = 0.075f
                    val cy = 0.36f
                    strokes += CanvasStroke(
                        id = "sc_${m}_fw_$i",
                        tool = BrushTool.FOUNTAIN_PEN.name,
                        colorArgb = if (i % 2 == 0) 0xFFE5A932L else 0xFFD94A38L,
                        baseSize = 2.6f,
                        isSmartShape = true,
                        points = linePoints(
                            cx + cos(angle).toFloat() * 0.012f,
                            cy + sin(angle).toFloat() * 0.016f,
                            cx + cos(angle).toFloat() * 0.036f,
                            cy + sin(angle).toFloat() * 0.048f,
                            6,
                            t0 + 40 + i * 10
                        )
                    )
                }
                notes += CanvasTextNote(
                    id = "sc_${m}_cny_text",
                    text = "万\n事\n如\n意",
                    x = 0.052f,
                    y = 0.465f,
                    colorArgb = 0xFF1F1916L,
                    fontStyle = NoteFontStyle.SERIF.name,
                    fontSizeSp = 19f
                )
            }
            LeftMotif.PINE_WINDOW -> {
                // Cream sunlit window frame + green layered pine tree on crimson spread
                strokes += CanvasStroke(
                    id = "sc_${m}_win_bg",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFF3EBDAL,
                    baseSize = 4f,
                    points = rectPoints(0.028f, 0.19f, 0.128f, 0.36f, t0)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_win_sun",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFE65C32L,
                    baseSize = 4f,
                    points = circlePoints(0.058f, 0.245f, 0.014f, 14, t0 + 30)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_pine_trunk",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFF6A482CL,
                    baseSize = 4f,
                    points = rectPoints(0.066f, 0.85f, 0.084f, 0.90f, t0 + 55)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_pine",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFF8CB84CL,
                    baseSize = 4f,
                    points = polygonPoints(
                        listOf(
                            0.075f to 0.55f,
                            0.132f to 0.86f,
                            0.018f to 0.86f
                        ),
                        stepsPerEdge = 8,
                        t0 = t0 + 60
                    )
                )
            }
            LeftMotif.PALETTE_DOTS -> {
                // 6 colorful palette circles in 2x3 grid on lower-left margin (March video signature!)
                val dotColors = listOf(
                    0xFFD05232L, 0xFF2B6F52L,
                    0xFFE4D098L, 0xFF565E8CL,
                    0xFF233868L, 0xFF8C1E22L
                )
                dotColors.forEachIndexed { i, argb ->
                    val col = i % 2
                    val row = i / 2
                    strokes += CanvasStroke(
                        id = "sc_${m}_dot_$i",
                        tool = BrushTool.FILL.name,
                        colorArgb = argb,
                        baseSize = 4f,
                        points = circlePoints(0.044f + col * 0.056f, 0.70f + row * 0.075f, 0.018f, 16, t0 + i * 20)
                    )
                }
            }
            LeftMotif.LILAC_FLOWER -> {
                // Periwinkle 5-petal blossom + sage stem on turquoise spread
                val cx = 0.074f
                val cy = 0.58f
                for (i in 0 until 5) {
                    val a = i * (2.0 * PI / 5.0)
                    strokes += CanvasStroke(
                        id = "sc_${m}_petal_$i",
                        tool = BrushTool.FILL.name,
                        colorArgb = 0xFF7B7AD8L,
                        baseSize = 4f,
                        points = circlePoints(
                            cx + cos(a).toFloat() * 0.022f,
                            cy + sin(a).toFloat() * 0.028f,
                            0.018f,
                            14,
                            t0 + i * 15
                        )
                    )
                }
                strokes += CanvasStroke(
                    id = "sc_${m}_center",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFF8D65AL,
                    baseSize = 4f,
                    points = circlePoints(cx, cy, 0.013f, 14, t0 + 90)
                )
            }
            LeftMotif.WASHI_STRIPS -> {
                // 3 pastel horizontal washi tape strips on lower-left margin
                val strips = listOf(
                    0.72f to 0xFFC8D8CCL,
                    0.78f to 0xFFE8CCD2L,
                    0.84f to 0xFFD0CEE6L
                )
                strips.forEachIndexed { i, (y, argb) ->
                    strokes += CanvasStroke(
                        id = "sc_${m}_washi_$i",
                        tool = BrushTool.MARKER.name,
                        colorArgb = argb,
                        baseSize = 24f,
                        opacity = 0.85f,
                        points = linePoints(0.022f, y, 0.132f, y, 8, t0 + i * 20)
                    )
                }
            }
            LeftMotif.BALLOONS -> {
                // Lime-yellow & blush-pink balloons with curling strings (June video signature!)
                strokes += CanvasStroke(
                    id = "sc_${m}_bal1",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFD6E868L,
                    baseSize = 4f,
                    points = ellipsePoints(0.052f, 0.72f, 0.028f, 0.044f, 18, t0)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_bal2",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFF4A8B8L,
                    baseSize = 4f,
                    points = ellipsePoints(0.098f, 0.69f, 0.028f, 0.044f, 18, t0 + 30)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_str1",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF42A8E8L,
                    baseSize = 2.6f,
                    points = quadraticCurvePoints(0.052f, 0.765f, 0.040f, 0.81f, 0.056f, 0.86f, 10, t0 + 60)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_str2",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF42A8E8L,
                    baseSize = 2.6f,
                    points = quadraticCurvePoints(0.098f, 0.735f, 0.110f, 0.78f, 0.092f, 0.84f, 10, t0 + 80)
                )
            }
            LeftMotif.RAINBOW_BAR -> {
                // Vertical 4-block summer color bar on lower-left margin (July video signature!)
                val blocks = listOf(0xFFF3AA36L, 0xFFF37D66L, 0xFFE86688L, 0xFF34A89AL)
                blocks.forEachIndexed { i, argb ->
                    val y0 = 0.58f + i * 0.068f
                    strokes += CanvasStroke(
                        id = "sc_${m}_rb_$i",
                        tool = BrushTool.FILL.name,
                        colorArgb = argb,
                        baseSize = 4f,
                        points = rectPoints(0.036f, y0, 0.098f, y0 + 0.068f, t0 + i * 15)
                    )
                }
            }
            LeftMotif.RETRO_DIALOG -> {
                // Cream retro dialog card on Cobalt Blue spread (August video signature!)
                strokes += CanvasStroke(
                    id = "sc_${m}_dlg_box",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFFAF1D8L,
                    baseSize = 4f,
                    points = rectPoints(0.020f, 0.56f, 0.142f, 0.72f, t0)
                )
                notes += CanvasTextNote(
                    id = "sc_${m}_dlg_txt",
                    text = "DO YOU?\n  OKAY",
                    x = 0.028f,
                    y = 0.595f,
                    colorArgb = 0xFF3B2E24L,
                    fontStyle = NoteFontStyle.MONO.name,
                    fontSizeSp = 8.2f
                )
            }
            LeftMotif.GOOD_VIBES -> {
                // Blue "good vibes" ribbon + crimson note card (September video signature!)
                strokes += CanvasStroke(
                    id = "sc_${m}_gv_pill",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFF3C78C8L,
                    baseSize = 4f,
                    points = ellipsePoints(0.074f, 0.44f, 0.048f, 0.026f, 18, t0)
                )
                notes += CanvasTextNote(
                    id = "sc_${m}_gv_txt",
                    text = "good vibes",
                    x = 0.034f,
                    y = 0.425f,
                    colorArgb = 0xFFFFFFFFL,
                    fontStyle = NoteFontStyle.HANDWRITING.name,
                    fontSizeSp = 9.5f
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_mood_card",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFD93B32L,
                    baseSize = 4f,
                    points = rectPoints(0.026f, 0.54f, 0.132f, 0.67f, t0 + 30)
                )
                notes += CanvasTextNote(
                    id = "sc_${m}_mood_txt",
                    text = "in the\nmood",
                    x = 0.038f,
                    y = 0.562f,
                    colorArgb = 0xFFFAF5ECL,
                    fontStyle = NoteFontStyle.HANDWRITING.name,
                    fontSizeSp = 11f
                )
            }
            LeftMotif.CLOUD_FLOWER -> {
                // Lilac flower blob & sage leaf stem (October video signature!)
                strokes += CanvasStroke(
                    id = "sc_${m}_cf_blob",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFF9680C6L,
                    baseSize = 4f,
                    points = ellipsePoints(0.078f, 0.62f, 0.040f, 0.056f, 20, t0)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_cf_stem",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF6B8064L,
                    baseSize = 5.0f,
                    points = quadraticCurvePoints(0.068f, 0.72f, 0.072f, 0.79f, 0.094f, 0.85f, 12, t0 + 30)
                )
            }
            LeftMotif.HAPPY_BANNER -> {
                // Golden-yellow vertical HAPPY banner on Persimmon Orange spread (November video signature!)
                strokes += CanvasStroke(
                    id = "sc_${m}_happy_box",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFF8C042L,
                    baseSize = 4f,
                    points = rectPoints(0.034f, 0.52f, 0.116f, 0.89f, t0)
                )
                notes += CanvasTextNote(
                    id = "sc_${m}_happy_txt",
                    text = "H\nA\nP\nP\nY",
                    x = 0.058f,
                    y = 0.545f,
                    colorArgb = 0xFFFFFFFFL,
                    fontStyle = NoteFontStyle.SANS.name,
                    fontSizeSp = 15f
                )
            }
            LeftMotif.CASSETTE_ROSE -> {
                // Retro coral cassette icon + red rose sprig (December video signature!)
                strokes += CanvasStroke(
                    id = "sc_${m}_cas_box",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFE65A54L,
                    baseSize = 4f,
                    points = rectPoints(0.026f, 0.59f, 0.128f, 0.68f, t0)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_cas_win",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFFAF3E8L,
                    baseSize = 4f,
                    points = rectPoints(0.038f, 0.61f, 0.116f, 0.65f, t0 + 20)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_rose_stem",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFF427A48L,
                    baseSize = 3.5f,
                    points = linePoints(0.074f, 0.77f, 0.068f, 0.88f, 8, t0 + 40)
                )
                strokes += CanvasStroke(
                    id = "sc_${m}_rose_bud",
                    tool = BrushTool.FILL.name,
                    colorArgb = 0xFFD1262EL,
                    baseSize = 4f,
                    points = circlePoints(0.074f, 0.76f, 0.016f, 14, t0 + 60)
                )
            }
        }
    }

    private fun rectPoints(x0: Float, y0: Float, x1: Float, y1: Float, t0: Long): List<StrokePoint> =
        polygonPoints(
            listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1),
            stepsPerEdge = 8,
            t0 = t0
        )

    private fun polygonPoints(
        vertices: List<Pair<Float, Float>>,
        stepsPerEdge: Int = 8,
        t0: Long
    ): List<StrokePoint> {
        if (vertices.size < 3) return emptyList()
        val out = mutableListOf<StrokePoint>()
        var time = t0
        val count = stepsPerEdge.coerceAtLeast(2)
        for (edgeIdx in vertices.indices) {
            val (x0, y0) = vertices[edgeIdx]
            val (x1, y1) = vertices[(edgeIdx + 1) % vertices.size]
            for (s in 0 until count) {
                val t = s.toFloat() / count
                out += StrokePoint(
                    x = x0 + (x1 - x0) * t,
                    y = y0 + (y1 - y0) * t,
                    pressure = 0.75f,
                    timestamp = time
                )
                time += 4L
            }
        }
        val (fx, fy) = vertices.first()
        out += StrokePoint(fx, fy, 0.75f, timestamp = time)
        return out
    }

    private fun linePoints(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        steps: Int,
        t0: Long
    ): List<StrokePoint> {
        val count = steps.coerceAtLeast(2)
        return (0 until count).map { i ->
            val t = i.toFloat() / (count - 1)
            StrokePoint(
                x = x0 + (x1 - x0) * t,
                y = y0 + (y1 - y0) * t,
                pressure = 0.62f,
                timestamp = t0 + i * 10L
            )
        }
    }

    private fun quadraticCurvePoints(
        x0: Float,
        y0: Float,
        cx: Float,
        cy: Float,
        x1: Float,
        y1: Float,
        steps: Int,
        t0: Long
    ): List<StrokePoint> {
        val count = steps.coerceAtLeast(4)
        return (0 until count).map { i ->
            val t = i.toFloat() / (count - 1)
            val u = 1f - t
            val x = u * u * x0 + 2f * u * t * cx + t * t * x1
            val y = u * u * y0 + 2f * u * t * cy + t * t * y1
            StrokePoint(x = x, y = y, pressure = 0.65f, timestamp = t0 + i * 12L)
        }
    }

    private fun cubicBezierPoints(
        x0: Float,
        y0: Float,
        cx1: Float,
        cy1: Float,
        cx2: Float,
        cy2: Float,
        x1: Float,
        y1: Float,
        steps: Int,
        t0: Long
    ): List<StrokePoint> {
        val count = steps.coerceAtLeast(6)
        return (0 until count).map { i ->
            val t = i.toFloat() / (count - 1)
            val u = 1f - t
            val x = u * u * u * x0 + 3f * u * u * t * cx1 + 3f * u * t * t * cx2 + t * t * t * x1
            val y = u * u * u * y0 + 3f * u * u * t * cy1 + 3f * u * t * t * cy2 + t * t * t * y1
            StrokePoint(x = x, y = y, pressure = 0.75f, timestamp = t0 + i * 10L)
        }
    }

    private fun wavePoints(
        xStart: Float,
        xEnd: Float,
        yBase: Float,
        amplitude: Float,
        count: Int,
        t0: Long
    ): List<StrokePoint> {
        val n = count.coerceAtLeast(4)
        return (0 until n).map { i ->
            val t = i.toFloat() / (n - 1)
            val x = xStart + (xEnd - xStart) * t
            val y = yBase + sin(t * PI * 2.0).toFloat() * amplitude
            StrokePoint(x = x, y = y, pressure = 0.62f, timestamp = t0 + i * 14L)
        }
    }

    private fun circlePoints(
        cx: Float,
        cy: Float,
        r: Float,
        steps: Int,
        t0: Long
    ): List<StrokePoint> = ellipsePoints(cx, cy, r, r * 1.25f, steps, t0)

    private fun ellipsePoints(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        steps: Int,
        t0: Long
    ): List<StrokePoint> {
        return (0..steps).map { i ->
            val angle = (i.toFloat() / steps) * (2.0 * PI)
            StrokePoint(
                x = cx + cos(angle).toFloat() * rx,
                y = cy + sin(angle).toFloat() * ry,
                pressure = 0.65f,
                timestamp = t0 + i * 10L
            )
        }
    }
}
