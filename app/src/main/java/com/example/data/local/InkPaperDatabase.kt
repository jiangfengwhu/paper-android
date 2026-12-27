package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.data.model.StrokePoint
import com.squareup.moshi.Moshi
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Database(
    entities = [JournalEntity::class, PageEntity::class],
    version = 2,
    exportSchema = false
)
abstract class InkPaperDatabase : RoomDatabase() {
    abstract fun dao(): InkPaperDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pages_journalId_pageIndex` ON `pages` (`journalId`, `pageIndex`)"
                )
                db.execSQL(
                    "DROP INDEX IF EXISTS `index_pages_journalId`"
                )
            }
        }

        @Volatile
        private var INSTANCE: InkPaperDatabase? = null

        fun getInstance(context: Context): InkPaperDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    InkPaperDatabase::class.java,
                    "inkpaper_studio.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

/**
 * Seeds the 1:1 video showcase bookshelf:
 * - 2021 (minimal editorial notebook)
 * - hello 2022 (white tiger matte charcoal notebook)
 * - 日志 (2023 Diary sage linen notebook, 5 pages)
 * - 2024 (meadow cottage & lion notebook)
 * - 2025 (featured Red Apple annual scrapbook with 11 rainbow-edged monthly spreads:
 *         "hello 2025", Jan–Sep + Nov colorful calendar/doodle spreads, and "bye 2025 bye~")
 */
object SeedContentFactory {

    const val SHOWCASE_JOURNAL_ID = ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID
    const val LEGACY_2025_JOURNAL_ID = "journal_seed_2025"

    /**
     * Kept for backward compatibility with 3D shelf initial focus (`Unified3DSceneController`
     * & `SpaceScreen`), pointing directly to the flagship Showcase Journal so first launch
     * focuses "Paper 灵感画册" without modifying `engine3d/`.
     */
    const val FEATURED_2025_JOURNAL_ID = SHOWCASE_JOURNAL_ID

    fun createShowcaseJournalOnly(
        moshi: Moshi,
        showcaseAssets: Map<String, ResolvedShowcaseAsset>,
        sortOrder: Int = 0
    ): Pair<JournalEntity, List<PageEntity>> {
        return ShowcaseJournalBuilder.build(
            moshi = moshi,
            assets = showcaseAssets,
            sortOrder = sortOrder
        )
    }

    fun createVideoShowcaseSeed(
        moshi: Moshi,
        showcaseAssets: Map<String, ResolvedShowcaseAsset> = emptyMap()
    ): Pair<List<JournalEntity>, List<PageEntity>> {
        val now = System.currentTimeMillis()
        val adapter = moshi.adapter(PageContent::class.java)

        val (showcaseJournal, showcasePages) = ShowcaseJournalBuilder.build(
            moshi = moshi,
            assets = showcaseAssets,
            sortOrder = 0,
            now = now
        )

        val journals = listOf(
            showcaseJournal,
            JournalEntity(
                id = "journal_seed_2021",
                title = "2021",
                coverType = "BUILTIN",
                coverValue = "video_2021_minimal",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = 1,
                createdAt = now - 50000,
                updatedAt = now - 50000
            ),
            JournalEntity(
                id = "journal_seed_2022",
                title = "hello 2022",
                coverType = "BUILTIN",
                coverValue = "video_2022_tiger",
                defaultTemplate = PaperTemplate.CREAM_JOURNAL.name,
                sortOrder = 2,
                createdAt = now - 40000,
                updatedAt = now - 40000
            ),
            JournalEntity(
                id = "journal_seed_2023",
                title = "日志",
                coverType = "BUILTIN",
                coverValue = "video_2023_diary",
                defaultTemplate = PaperTemplate.DOT_GRID.name,
                sortOrder = 3,
                createdAt = now - 30000,
                updatedAt = now - 30000
            ),
            JournalEntity(
                id = "journal_seed_2024",
                title = "2024",
                coverType = "BUILTIN",
                coverValue = "video_2024_meadow",
                defaultTemplate = PaperTemplate.CREAM_JOURNAL.name,
                sortOrder = 4,
                createdAt = now - 20000,
                updatedAt = now - 20000
            ),
            JournalEntity(
                id = LEGACY_2025_JOURNAL_ID,
                title = "灵感画册",
                coverType = "BUILTIN",
                coverValue = "video_2025_apple",
                defaultTemplate = PaperTemplate.CREAM_JOURNAL.name,
                sortOrder = 5,
                createdAt = now - 10000,
                updatedAt = now
            )
        )

        val pages = mutableListOf<PageEntity>()
        pages += showcasePages

        // 2021 starter page
        pages += PageEntity(
            id = "p_2021_1",
            journalId = "journal_seed_2021",
            pageIndex = 0,
            title = "2021 笔记",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(buildOnboardingArtworkPage(now)),
            updatedAt = now - 50000
        )

        // 2022 starter pages
        pages += PageEntity(
            id = "p_2022_1",
            journalId = "journal_seed_2022",
            pageIndex = 0,
            title = "hello 2022",
            paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(buildInteractiveGestureGuidePage(now)),
            updatedAt = now - 40000
        )

        // 2023 日志 (5 pages matching video 00:01 "日志 · 5 页")
        val diary2023Themes = listOf(
            Triple("春风笔记", 0xFFF7F2E6L, 0xFF6B8A72L),
            Triple("夏日速写", 0xFFEAF3EEL, 0xFF3E6F64L),
            Triple("秋日拾叶", 0xFFF9EFE2L, 0xFFC86D44L),
            Triple("冬日茶叙", 0xFFEEF1F6L, 0xFF476382L),
            Triple("年度回顾", 0xFFF6EEF2L, 0xFF8C6378L)
        )
        diary2023Themes.forEachIndexed { idx, (label, bgTint, accent) ->
            pages += PageEntity(
                id = "p_2023_${idx + 1}",
                journalId = "journal_seed_2023",
                pageIndex = idx,
                title = label,
                paperTemplate = if (idx % 2 == 0) PaperTemplate.DOT_GRID.name else PaperTemplate.CREAM_JOURNAL.name,
                paperGrainEnabled = true,
                contentJson = adapter.toJson(buildMiniJournalSpread(label, bgTint, accent, now + idx * 500)),
                updatedAt = now - 30000 + idx * 100
            )
        }

        // 2024 starter pages
        pages += PageEntity(
            id = "p_2024_1",
            journalId = "journal_seed_2024",
            pageIndex = 0,
            title = "2024 森林手帐",
            paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(buildOnboardingArtworkPage(now + 100)),
            updatedAt = now - 20000
        )
        pages += PageEntity(
            id = "p_2024_2",
            journalId = "journal_seed_2024",
            pageIndex = 1,
            title = "灵魂手势 · 自由试画",
            paperTemplate = PaperTemplate.DOT_GRID.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(buildInteractiveGestureGuidePage(now + 200)),
            updatedAt = now - 19000
        )

        // 2025 Featured Annual Scrapbook — 11 Rainbow-Edged Spreads faithfully recreating video 00:03–00:25!
        val spreads2025 = listOf(
            "hello 2025" to buildAppleSpreadPage("hello\n2025", "xixi's life", now + 1000),
            "January" to buildMonthlyCollageSpread("January", "万事如意", 0xFFFAF5EAL, 0xFFC9262FL, 0xFF28A994L, false, now + 2000),
            "February" to buildMonthlyCollageSpread("February", "春日来信", 0xFFC9262FL, 0xFFFDF5CBL, 0xFF6B8A72L, true, now + 3000),
            "March" to buildMonthlyCollageSpread("March", "花开正好", 0xFFFAF6ECL, 0xFF4783C9L, 0xFFE6A74FL, false, now + 4000),
            "April" to buildMonthlyCollageSpread("April", "青草微风", 0xFF28A994L, 0xFFFAF5EAL, 0xFFF38C20L, true, now + 5000),
            "May" to buildMonthlyCollageSpread("May", "初夏漫游", 0xFFFBF7EEL, 0xFFE38B7FL, 0xFF4783C9L, false, now + 6000),
            "June" to buildMonthlyCollageSpread("June", "紫藤花季", 0xFFA282D8L, 0xFFFDF5CBL, 0xFF28A994L, true, now + 7000),
            "July" to buildMonthlyCollageSpread("July", "海风蝉鸣", 0xFFFCE6D4L, 0xFFC9262FL, 0xFF4783C9L, false, now + 8000),
            "August" to buildMonthlyCollageSpread("August", "盛夏晴空", 0xFF3E7BC4L, 0xFFFDF5CBL, 0xFFF38C20L, true, now + 9000),
            "September" to buildMonthlyCollageSpread("September", "金秋拾光", 0xFFFDF5CBL, 0xFFC85D3EL, 0xFF5E7A67L, false, now + 10000),
            "November" to buildMonthlyCollageSpread("November", "HAPPY 暖秋", 0xFFF38C20L, 0xFFFAF5EAL, 0xFF3E7BC4L, true, now + 11000),
            "bye 2025" to buildAppleSpreadPage("bye   2025   bye~", "xixi's life", now + 12000)
        )

        spreads2025.forEachIndexed { idx, (title, content) ->
            pages += PageEntity(
                id = "p_2025_${idx + 1}",
                journalId = LEGACY_2025_JOURNAL_ID,
                pageIndex = idx,
                title = title,
                paperTemplate = PaperTemplate.PURE_WHITE.name,
                paperGrainEnabled = true,
                contentJson = adapter.toJson(content),
                updatedAt = now + idx * 100
            )
        }

        return journals to pages
    }

    /**
     * Recreates the iconic video "hello 2025" & "bye 2025 bye~" Red Apple double spread!
     */
    private fun buildAppleSpreadPage(headline: String, signature: String, t0: Long): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        // Large curved crimson red apple silhouette across lower 65% of spread
        val applePts = mutableListOf<StrokePoint>()
        applePts += StrokePoint(0.0f, 0.56f, 0.8f, timestamp = t0)
        applePts += StrokePoint(0.18f, 0.43f, 0.8f, timestamp = t0 + 20)
        applePts += StrokePoint(0.36f, 0.41f, 0.8f, timestamp = t0 + 40)
        applePts += StrokePoint(0.49f, 0.49f, 0.8f, timestamp = t0 + 60)
        applePts += StrokePoint(0.64f, 0.40f, 0.8f, timestamp = t0 + 80)
        applePts += StrokePoint(0.84f, 0.42f, 0.8f, timestamp = t0 + 100)
        applePts += StrokePoint(1.0f, 0.55f, 0.8f, timestamp = t0 + 120)
        applePts += StrokePoint(1.0f, 1.0f, 0.8f, timestamp = t0 + 140)
        applePts += StrokePoint(0.0f, 1.0f, 0.8f, timestamp = t0 + 160)

        strokes += CanvasStroke(
            id = "apple_body_$t0",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFC8242DL,
            baseSize = 4f,
            opacity = 1f,
            points = applePts
        )
        // Textured lighter crimson watercolor brush highlight across apple shoulder
        strokes += CanvasStroke(
            id = "apple_sheen_$t0",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFFE35C52L,
            baseSize = 55f,
            opacity = 0.35f,
            points = buildWavePoints(0.10f, 0.42f, 0.54f, 0.02f, 16, t0 + 200)
        )
        // Hand-painted wooden apple stem rising cleanly from the central dip
        strokes += CanvasStroke(
            id = "apple_stem_$t0",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF6B472CL,
            baseSize = 22f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.49f, 0.52f, 0.9f, timestamp = t0 + 300),
                StrokePoint(0.495f, 0.41f, 0.85f, timestamp = t0 + 340),
                StrokePoint(0.505f, 0.31f, 0.78f, timestamp = t0 + 380)
            )
        )
        // Little brown pup walking playfully on the right apple ridge
        strokes += CanvasStroke(
            id = "apple_pup_$t0",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFB88860L,
            baseSize = 4f,
            opacity = 1f,
            points = listOf(
                StrokePoint(0.68f, 0.39f, 0.7f, timestamp = t0 + 420),
                StrokePoint(0.76f, 0.38f, 0.7f, timestamp = t0 + 440),
                StrokePoint(0.79f, 0.35f, 0.7f, timestamp = t0 + 460),
                StrokePoint(0.81f, 0.39f, 0.7f, timestamp = t0 + 480),
                StrokePoint(0.79f, 0.43f, 0.7f, timestamp = t0 + 500),
                StrokePoint(0.68f, 0.42f, 0.7f, timestamp = t0 + 520)
            )
        )

        val notes = listOf(
            CanvasTextNote(
                id = "apple_title_$t0",
                text = headline,
                x = 0.10f,
                y = 0.14f,
                colorArgb = 0xFFC8242DL,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 32f
            ),
            CanvasTextNote(
                id = "apple_sig_$t0",
                text = signature,
                x = 0.74f,
                y = 0.84f,
                colorArgb = 0xFFF7EFE6L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 18f
            )
        )

        return PageContent(
            strokes = strokes,
            notes = notes,
            pageBackgroundArgb = 0xFFF4EFE5L
        )
    }

    /**
     * Recreates the vibrant video Monthly Calendar Scrapbook spreads (Jan–Nov),
     * complete with colorful theme paper tint, crisp calendar grid, playful watercolor memory stickers,
     * and handwritten monthly headers.
     */
    private fun buildMonthlyCollageSpread(
        monthName: String,
        subtitle: String,
        bgTint: Long,
        accentA: Long,
        accentB: Long,
        darkBg: Boolean,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val inkColor = if (darkBg) 0xFFFAF6EEL else 0xFF2B2825L
        val gridColor = if (darkBg) 0xAAFFFFFFL else 0x557B7268L

        // Clean monthly calendar grid boxes across the spread (matching video 00:05–00:22)
        val cols = listOf(0.10f, 0.24f, 0.38f, 0.52f, 0.66f, 0.80f, 0.93f)
        val rows = listOf(0.18f, 0.36f, 0.54f, 0.72f, 0.89f)
        rows.forEachIndexed { rIdx, y ->
            strokes += CanvasStroke(
                id = "cal_h_${monthName}_$rIdx",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = gridColor,
                baseSize = 2.0f,
                opacity = 0.75f,
                isSmartShape = true,
                points = listOf(
                    StrokePoint(cols.first(), y, 0.5f, timestamp = t0 + rIdx * 10),
                    StrokePoint(cols.last(), y, 0.5f, timestamp = t0 + rIdx * 10 + 5)
                )
            )
        }
        cols.forEachIndexed { cIdx, x ->
            strokes += CanvasStroke(
                id = "cal_v_${monthName}_$cIdx",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = gridColor,
                baseSize = 2.0f,
                opacity = 0.75f,
                isSmartShape = true,
                points = listOf(
                    StrokePoint(x, rows.first(), 0.5f, timestamp = t0 + 80 + cIdx * 10),
                    StrokePoint(x, rows.last(), 0.5f, timestamp = t0 + 80 + cIdx * 10 + 5)
                )
            )
        }

        // Playful hand-painted memory sticker swatches inside calendar cells
        val stickerCells = listOf(
            Triple(0.31f, 0.27f, accentA),
            Triple(0.59f, 0.27f, accentB),
            Triple(0.73f, 0.45f, accentA),
            Triple(0.45f, 0.63f, accentB),
            Triple(0.86f, 0.63f, accentA),
            Triple(0.31f, 0.80f, accentB),
            Triple(0.59f, 0.80f, accentA)
        )
        stickerCells.forEachIndexed { idx, (cx, cy, color) ->
            strokes += CanvasStroke(
                id = "sticker_${monthName}_$idx",
                tool = if (idx % 2 == 0) BrushTool.WATERCOLOR.name else BrushTool.FILL.name,
                colorArgb = color,
                baseSize = if (idx % 2 == 0) 44f else 4f,
                opacity = if (idx % 2 == 0) 0.72f else 0.88f,
                points = buildCirclePoints(cx, cy, 0.048f, 20, t0 + 200 + idx * 30)
            )
        }

        // Left decorative marker banner ribbon
        strokes += CanvasStroke(
            id = "banner_${monthName}",
            tool = BrushTool.MARKER.name,
            colorArgb = accentA,
            baseSize = 26f,
            opacity = 0.65f,
            points = listOf(
                StrokePoint(0.14f, 0.48f, 0.6f, timestamp = t0 + 600),
                StrokePoint(0.14f, 0.76f, 0.6f, timestamp = t0 + 640)
            )
        )

        val notes = listOf(
            CanvasTextNote(
                id = "hdr_${monthName}",
                text = "2025  $monthName",
                x = 0.10f,
                y = 0.06f,
                colorArgb = if (darkBg) 0xFFFFFFFFL else accentA,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 22f
            ),
            CanvasTextNote(
                id = "days_${monthName}",
                text = "MON    TUE    WED    THU    FRI    SAT    SUN",
                x = 0.26f,
                y = 0.125f,
                colorArgb = inkColor,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 11f
            ),
            CanvasTextNote(
                id = "sub_${monthName}",
                text = subtitle,
                x = 0.11f,
                y = 0.49f,
                colorArgb = inkColor,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 22f
            )
        )

        return PageContent(
            strokes = strokes,
            notes = notes,
            pageBackgroundArgb = bgTint
        )
    }

    private fun buildMiniJournalSpread(title: String, bgTint: Long, accent: Long, t0: Long): PageContent {
        val strokes = listOf(
            CanvasStroke(
                id = "mini_wash_$t0",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = accent,
                baseSize = 58f,
                opacity = 0.5f,
                points = buildWavePoints(0.16f, 0.84f, 0.46f, 0.04f, 20, t0)
            ),
            CanvasStroke(
                id = "mini_sun_$t0",
                tool = BrushTool.FILL.name,
                colorArgb = accent,
                baseSize = 4f,
                opacity = 0.78f,
                points = buildCirclePoints(0.72f, 0.30f, 0.075f, 28, t0 + 100)
            )
        )
        val notes = listOf(
            CanvasTextNote(
                id = "mini_title_$t0",
                text = title,
                x = 0.14f,
                y = 0.12f,
                colorArgb = 0xFF2B2825L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 26f
            )
        )
        return PageContent(strokes = strokes, notes = notes, pageBackgroundArgb = bgTint)
    }

    private fun buildOnboardingArtworkPage(t0: Long): PageContent {
        val strokes = listOf(
            CanvasStroke(
                id = "seed_sky_wash_$t0",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFE6B67EL,
                baseSize = 72f,
                opacity = 0.55f,
                points = buildWavePoints(0.14f, 0.86f, 0.25f, 0.025f, 24, t0)
            ),
            CanvasStroke(
                id = "seed_sun_fill_$t0",
                tool = BrushTool.FILL.name,
                colorArgb = 0xFFD46446L,
                baseSize = 4f,
                opacity = 0.88f,
                points = buildCirclePoints(0.68f, 0.26f, 0.085f, 36, t0 + 200)
            ),
            CanvasStroke(
                id = "seed_hill_fill_$t0",
                tool = BrushTool.FILL.name,
                colorArgb = 0xFF4F6B59L,
                baseSize = 4f,
                opacity = 0.85f,
                points = listOf(
                    StrokePoint(0.08f, 0.62f, 0.6f, timestamp = t0 + 600),
                    StrokePoint(0.28f, 0.52f, 0.6f, timestamp = t0 + 620),
                    StrokePoint(0.52f, 0.56f, 0.6f, timestamp = t0 + 640),
                    StrokePoint(0.76f, 0.50f, 0.6f, timestamp = t0 + 660),
                    StrokePoint(0.92f, 0.58f, 0.6f, timestamp = t0 + 680),
                    StrokePoint(0.92f, 0.66f, 0.6f, timestamp = t0 + 700),
                    StrokePoint(0.08f, 0.66f, 0.6f, timestamp = t0 + 720)
                )
            )
        )
        val notes = listOf(
            CanvasTextNote(
                id = "seed_note_title_$t0",
                text = "Paper · 灵感随笔",
                x = 0.14f,
                y = 0.10f,
                colorArgb = 0xFF1F1C19L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 26f
            ),
            CanvasTextNote(
                id = "seed_note_body_$t0",
                text = "单击画页即可落笔创作，双指逆时针旋转呼出时光倒流表盘。",
                x = 0.14f,
                y = 0.78f,
                colorArgb = 0xFF4A443EL,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 19f
            )
        )
        return PageContent(strokes = strokes, notes = notes, pageBackgroundArgb = 0xFFF7F2E7L)
    }

    private fun buildInteractiveGestureGuidePage(t0: Long): PageContent {
        val strokes = listOf(
            CanvasStroke(
                id = "guide_circle_$t0",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF3E5C76L,
                baseSize = 5.0f,
                isSmartShape = true,
                points = buildCirclePoints(0.28f, 0.34f, 0.095f, 40, t0)
            ),
            CanvasStroke(
                id = "guide_swatch_1_$t0",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFE399A2L,
                baseSize = 42f,
                opacity = 0.65f,
                points = listOf(
                    StrokePoint(0.18f, 0.58f, 0.7f, timestamp = t0 + 400),
                    StrokePoint(0.45f, 0.58f, 0.7f, timestamp = t0 + 450)
                )
            ),
            CanvasStroke(
                id = "guide_swatch_2_$t0",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF72A4A6L,
                baseSize = 42f,
                opacity = 0.65f,
                points = listOf(
                    StrokePoint(0.36f, 0.60f, 0.7f, timestamp = t0 + 460),
                    StrokePoint(0.66f, 0.60f, 0.7f, timestamp = t0 + 510)
                )
            )
        )
        val notes = listOf(
            CanvasTextNote(
                id = "guide_heading_$t0",
                text = "手势与笔刷试验场",
                x = 0.14f,
                y = 0.10f,
                colorArgb = 0xFF1F1C19L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 24f
            ),
            CanvasTextNote(
                id = "guide_tips_$t0",
                text = "• 双指轻点撤销 / 三指轻点重做\n• 双指画圈：24 刻度时光倒流表盘\n• 画完图形停顿 0.4 秒：智能平滑规整\n• 底部色碟：调色盘 · 物理调色碗 · 画布吸管",
                x = 0.14f,
                y = 0.68f,
                colorArgb = 0xFF4A443EL,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 19f
            )
        )
        return PageContent(strokes = strokes, notes = notes, pageBackgroundArgb = 0xFFFAF6EEL)
    }

    private fun buildWavePoints(
        xStart: Float,
        xEnd: Float,
        yBase: Float,
        amplitude: Float,
        count: Int,
        t0: Long
    ): List<StrokePoint> {
        return (0 until count).map { i ->
            val t = i.toFloat() / (count - 1).coerceAtLeast(1)
            val x = xStart + (xEnd - xStart) * t
            val y = yBase + sin(t * PI * 2.2).toFloat() * amplitude
            StrokePoint(x, y, 0.55f + 0.25f * sin(t * PI).toFloat(), 0f, 0f, t0 + i * 16L)
        }
    }

    private fun buildCirclePoints(
        cx: Float,
        cy: Float,
        r: Float,
        steps: Int,
        t0: Long
    ): List<StrokePoint> {
        return (0..steps).map { i ->
            val angle = (i.toFloat() / steps) * (2.0 * PI)
            StrokePoint(
                x = cx + cos(angle).toFloat() * r,
                y = cy + sin(angle).toFloat() * r * 0.82f,
                pressure = 0.6f,
                timestamp = t0 + i * 12L
            )
        }
    }
}
