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
import com.example.data.model.CollagePhotoItem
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
 * 首次启动默认书架种子数据工厂：共 5 本高颜值小红书美学示范手账本：
 * 1. 《春日手账集》（默认聚焦旗舰本，内含 8 页饱满的核心功能展示页）
 * 2. 《法式插画集》（法式玫瑰与油画感拼贴美学）
 * 3. 《城市漫游记》（南欧海岸光影与旅行随记）
 * 4. 《森野植物志》（冷杉绿植与自然标本美学）
 * 5. 《胶片日常录》（复古手冲咖啡与日常碎片）
 */
object SeedContentFactory {

    const val SHOWCASE_JOURNAL_ID = ShowcaseJournalBuilder.SHOWCASE_JOURNAL_ID
    const val LEGACY_2025_JOURNAL_ID = "journal_seed_2025"
    const val SEED_JOURNAL_COUNT = 5

    /**
     * 供 3D 书架首次聚焦定位使用（`Unified3DSceneController` 与 `SpaceScreen`），
     * 直接指向第 1 本旗舰示范手账《春日手账集》。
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
                id = "journal_seed_2024",
                title = "法式插画集",
                coverType = "BUILTIN",
                coverValue = "cover_french_atelier",
                defaultTemplate = PaperTemplate.CREAM_JOURNAL.name,
                sortOrder = 1,
                createdAt = now - 40_000L,
                updatedAt = now - 40_000L
            ),
            JournalEntity(
                id = LEGACY_2025_JOURNAL_ID,
                title = "城市漫游记",
                coverType = "BUILTIN",
                coverValue = "cover_city_wander",
                defaultTemplate = PaperTemplate.PURE_WHITE.name,
                sortOrder = 2,
                createdAt = now - 30_000L,
                updatedAt = now - 30_000L
            ),
            JournalEntity(
                id = "journal_seed_2023",
                title = "森野植物志",
                coverType = "BUILTIN",
                coverValue = "cover_botanical_herbarium",
                defaultTemplate = PaperTemplate.DOT_GRID.name,
                sortOrder = 3,
                createdAt = now - 20_000L,
                updatedAt = now - 20_000L
            ),
            JournalEntity(
                id = "journal_seed_2022",
                title = "胶片日常录",
                coverType = "BUILTIN",
                coverValue = "cover_film_daily",
                defaultTemplate = PaperTemplate.RULED_LINES.name,
                sortOrder = 4,
                createdAt = now - 10_000L,
                updatedAt = now - 10_000L
            )
        )

        val pages = mutableListOf<PageEntity>()
        pages += showcasePages

        // 第 2 本：《法式插画集》
        pages += PageEntity(
            id = "p_french_1",
            journalId = "journal_seed_2024",
            pageIndex = 0,
            title = "玫瑰与油画灵感",
            paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    title = "法式插画集",
                    subtitle = "干枯玫瑰、亚麻纹理与柔和光影的灵感收藏",
                    bgTint = 0xFFF7F0E9L,
                    accent = 0xFF9E6B63L,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_FRENCH_BOUQUET],
                    t0 = now + 100L
                )
            ),
            updatedAt = now - 40_000L
        )
        pages += PageEntity(
            id = "p_french_2",
            journalId = "journal_seed_2024",
            pageIndex = 1,
            title = "手势与笔刷试验场",
            paperTemplate = PaperTemplate.DOT_GRID.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(buildInteractiveGestureGuidePage(now + 200L)),
            updatedAt = now - 39_000L
        )

        // 第 3 本：《城市漫游记》
        pages += PageEntity(
            id = "p_city_1",
            journalId = LEGACY_2025_JOURNAL_ID,
            pageIndex = 0,
            title = "海岸日落随记",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    title = "城市漫游记",
                    subtitle = "穿过彩色的海边阶梯，收集每一程风与光",
                    bgTint = 0xFFF4F6F8L,
                    accent = 0xFF3B5F7AL,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_COASTAL_TOWN],
                    t0 = now + 300L
                )
            ),
            updatedAt = now - 30_000L
        )
        pages += PageEntity(
            id = "p_city_2",
            journalId = LEGACY_2025_JOURNAL_ID,
            pageIndex = 1,
            title = "街角咖啡地图",
            paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    title = "街角漫步笔记",
                    subtitle = "在陌生的城市里，找一扇能看见树影的窗",
                    bgTint = 0xFFF8F3EBL,
                    accent = 0xFFC27B58L,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_CAFE_INTERIOR],
                    t0 = now + 400L
                )
            ),
            updatedAt = now - 29_000L
        )

        // 第 4 本：《森野植物志》
        pages += PageEntity(
            id = "p_botanical_1",
            journalId = "journal_seed_2023",
            pageIndex = 0,
            title = "森野叶片标本",
            paperTemplate = PaperTemplate.DOT_GRID.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    title = "森野植物志",
                    subtitle = "记录冷杉、蕨类与四季雨后清新的草木香",
                    bgTint = 0xFFF3F6F1L,
                    accent = 0xFF476B58L,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_FOREST_LEAVES],
                    t0 = now + 500L
                )
            ),
            updatedAt = now - 20_000L
        )
        pages += PageEntity(
            id = "p_botanical_2",
            journalId = "journal_seed_2023",
            pageIndex = 1,
            title = "窗台绿植观察",
            paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    title = "窗台治愈时刻",
                    subtitle = "每周浇水、晒太阳，看新芽一点点舒展",
                    bgTint = 0xFFFAF5EEL,
                    accent = 0xFF6B8A72L,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_MINI_CACTUS],
                    t0 = now + 600L
                )
            ),
            updatedAt = now - 19_000L
        )

        // 第 5 本：《胶片日常录》
        pages += PageEntity(
            id = "p_film_1",
            journalId = "journal_seed_2022",
            pageIndex = 0,
            title = "午后手冲时光",
            paperTemplate = PaperTemplate.RULED_LINES.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    title = "胶片日常录",
                    subtitle = "用温柔的颗粒感留住手冲咖啡与窗边光斑",
                    bgTint = 0xFFF7F2EAL,
                    accent = 0xFF6E5140L,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_FILM_POUROVER],
                    t0 = now + 700L
                )
            ),
            updatedAt = now - 10_000L
        )
        pages += PageEntity(
            id = "p_film_2",
            journalId = "journal_seed_2022",
            pageIndex = 1,
            title = "慢生活碎片",
            paperTemplate = PaperTemplate.CREAM_JOURNAL.name,
            paperGrainEnabled = true,
            contentJson = adapter.toJson(buildInteractiveGestureGuidePage(now + 800L)),
            updatedAt = now - 9_000L
        )

        return journals to pages
    }

    private fun buildEditorialStarterPage(
        title: String,
        subtitle: String,
        bgTint: Long,
        accent: Long,
        asset: ResolvedShowcaseAsset?,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf(
            CanvasStroke(
                id = "starter_wash_$t0",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = accent,
                baseSize = 54f,
                opacity = 0.28f,
                points = buildWavePoints(0.10f, 0.90f, 0.16f, 0.018f, 18, t0)
            ),
            CanvasStroke(
                id = "starter_line_$t0",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = accent,
                baseSize = 2.4f,
                opacity = 0.72f,
                isSmartShape = true,
                points = listOf(
                    StrokePoint(0.10f, 0.80f, 0.55f, timestamp = t0 + 100),
                    StrokePoint(0.90f, 0.80f, 0.55f, timestamp = t0 + 120)
                )
            )
        )
        val photos = if (asset != null) {
            listOf(
                CollagePhotoItem(
                    id = "starter_photo_$t0",
                    filePath = asset.absolutePath,
                    centerX = 0.50f,
                    centerY = 0.49f,
                    widthNorm = if (asset.spec.aspectRatio < 0.95f) 0.30f else 0.42f,
                    aspectRatio = asset.spec.aspectRatio,
                    rotationDeg = -1.5f,
                    cropShape = "ROUNDED"
                )
            )
        } else {
            emptyList()
        }
        val notes = listOf(
            CanvasTextNote(
                id = "starter_title_$t0",
                text = title,
                x = 0.10f,
                y = 0.08f,
                colorArgb = 0xFF2B2623L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 22f
            ),
            CanvasTextNote(
                id = "starter_sub_$t0",
                text = subtitle,
                x = 0.10f,
                y = 0.83f,
                colorArgb = 0xFF5A514AL,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 12.5f
            )
        )
        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = bgTint
        )
    }

    private fun buildInteractiveGestureGuidePage(t0: Long): PageContent {
        val strokes = listOf(
            CanvasStroke(
                id = "guide_circle_$t0",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF3E5C76L,
                baseSize = 5.0f,
                isSmartShape = true,
                points = buildCirclePoints(0.28f, 0.36f, 0.09f, 36, t0)
            ),
            CanvasStroke(
                id = "guide_swatch_1_$t0",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFE399A2L,
                baseSize = 42f,
                opacity = 0.62f,
                points = listOf(
                    StrokePoint(0.18f, 0.56f, 0.7f, timestamp = t0 + 400),
                    StrokePoint(0.46f, 0.56f, 0.7f, timestamp = t0 + 450)
                )
            ),
            CanvasStroke(
                id = "guide_swatch_2_$t0",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF72A4A6L,
                baseSize = 42f,
                opacity = 0.62f,
                points = listOf(
                    StrokePoint(0.36f, 0.58f, 0.7f, timestamp = t0 + 460),
                    StrokePoint(0.68f, 0.58f, 0.7f, timestamp = t0 + 510)
                )
            )
        )
        val notes = listOf(
            CanvasTextNote(
                id = "guide_heading_$t0",
                text = "手势与笔刷试验场",
                x = 0.12f,
                y = 0.09f,
                colorArgb = 0xFF1F1C19L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 22f
            ),
            CanvasTextNote(
                id = "guide_tips_$t0",
                text = "· 双指轻点撤销 / 三指轻点重做\n· 双指画圈：24 刻度时光倒流表盘\n· 画完图形停顿片刻：智能平滑规整\n· 底部色碟：调色盘 · 调色碗 · 画布吸管",
                x = 0.12f,
                y = 0.66f,
                colorArgb = 0xFF4A443EL,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 13f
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
