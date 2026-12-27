package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.CanvasTextNote
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.squareup.moshi.Moshi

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
 * 1. 《2026 年度总结》（默认聚焦旗舰本，内含 8 页一页一图全出血杂志感年度总结页）
 * 2. 《法式插画集》（法式玫瑰与油画感视觉美学）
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
     * 直接指向第 1 本旗舰示范手账《2026 年度总结》。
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
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_french_1",
                    title = "法式插画集",
                    subtitle = "干枯玫瑰、亚麻纹理与柔和光影",
                    lightText = true,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_FRENCH_BOUQUET]
                )
            ),
            updatedAt = now - 40_000L
        )
        pages += PageEntity(
            id = "p_french_2",
            journalId = "journal_seed_2024",
            pageIndex = 1,
            title = "粉雾郁金香",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_french_2",
                    title = "花房随记",
                    subtitle = "把温柔的色彩留在春末午后",
                    lightText = false,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_PINK_TULIP]
                )
            ),
            updatedAt = now - 39_000L
        )

        // 第 3 本：《城市漫游记》
        pages += PageEntity(
            id = "p_city_1",
            journalId = LEGACY_2025_JOURNAL_ID,
            pageIndex = 0,
            title = "海岸日落随记",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_city_1",
                    title = "城市漫游记",
                    subtitle = "穿过彩色的海边阶梯，收集每一程风与光",
                    lightText = false,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_COASTAL_TOWN]
                )
            ),
            updatedAt = now - 30_000L
        )
        pages += PageEntity(
            id = "p_city_2",
            journalId = LEGACY_2025_JOURNAL_ID,
            pageIndex = 1,
            title = "街角咖啡地图",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_city_2",
                    title = "街角漫步笔记",
                    subtitle = "在陌生的城市里，找一扇能看见树影的窗",
                    lightText = true,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_CAFE_INTERIOR]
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
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_botanical_1",
                    title = "森野植物志",
                    subtitle = "记录冷杉、蕨类与雨后清新的草木香",
                    lightText = true,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_FOREST_LEAVES]
                )
            ),
            updatedAt = now - 20_000L
        )
        pages += PageEntity(
            id = "p_botanical_2",
            journalId = "journal_seed_2023",
            pageIndex = 1,
            title = "窗台绿植观察",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_botanical_2",
                    title = "窗台治愈时刻",
                    subtitle = "浇水、晒太阳，看新芽一点点舒展",
                    lightText = false,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_MINI_CACTUS]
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
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_film_1",
                    title = "胶片日常录",
                    subtitle = "用温柔的颗粒感留住手冲咖啡与窗边光斑",
                    lightText = true,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_2026_WINTER]
                        ?: showcaseAssets[ShowcaseAssetManager.KEY_FILM_POUROVER]
                )
            ),
            updatedAt = now - 10_000L
        )
        pages += PageEntity(
            id = "p_film_2",
            journalId = "journal_seed_2022",
            pageIndex = 1,
            title = "慢生活碎片",
            paperTemplate = PaperTemplate.PURE_WHITE.name,
            paperGrainEnabled = false,
            contentJson = adapter.toJson(
                buildEditorialStarterPage(
                    idPrefix = "p_film_2",
                    title = "午后慢读",
                    subtitle = "一页纸书，一杯热拿铁，留白半小时",
                    lightText = false,
                    asset = showcaseAssets[ShowcaseAssetManager.KEY_COZY_READING]
                )
            ),
            updatedAt = now - 9_000L
        )

        return journals to pages
    }

    private fun buildEditorialStarterPage(
        idPrefix: String,
        title: String,
        subtitle: String,
        lightText: Boolean,
        asset: ResolvedShowcaseAsset?
    ): PageContent {
        val photos = if (asset != null) {
            listOf(ShowcaseJournalBuilder.buildFullBleedPhoto(asset, "${idPrefix}_photo"))
        } else {
            emptyList()
        }
        val titleColor = if (lightText) 0xFFFFFDF8L else 0xFF23201EL
        val subColor = if (lightText) 0xFFEAE3DAL else 0xFF534C46L
        val notes = listOf(
            CanvasTextNote(
                id = "${idPrefix}_title",
                text = title,
                x = 0.08f,
                y = 0.09f,
                colorArgb = titleColor,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 24f
            ),
            CanvasTextNote(
                id = "${idPrefix}_sub",
                text = subtitle,
                x = 0.08f,
                y = 0.20f,
                colorArgb = subColor,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 12f
            )
        )
        return PageContent(
            photos = photos,
            notes = notes
        )
    }
}
