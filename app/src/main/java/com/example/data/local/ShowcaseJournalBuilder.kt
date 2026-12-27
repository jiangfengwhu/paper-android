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
 * 构建第 1 本旗舰示范手账《春日手账集》，内含 8 页符合小红书手账/插画/拼贴/旅行/日常审美的
 * 核心功能展示页：
 * 1. 春日序章 · 扉页（水彩晕染 + 手绘边框 + 主图拼贴 + 和纸胶带）
 * 2. 街角咖啡漫游（3 图实拍错落拼贴 + 拍立得/圆角/椭圆边框 + 马克笔高亮与手写批注）
 * 3. 莫兰迪灵感板（情绪板拼贴 + 5 色水彩叠色色卡 + 配色色号标注）
 * 4. 月度自律打卡（细点阵纸张 + 清爽目标清单 + 4 周习惯打卡网格与彩色印章）
 * 5. 食光与碎碎念（法式可颂/抹茶/蛋糕拼贴 + 铅笔素描线条 + 荧光笔圈注）
 * 6. 书影灵感摘录（横线纸质纹理 + 阅读氛围照 + 引文便签卡片 + 手绘五星评分）
 * 7. 笔刷与叠色画室（水彩湿画法、钢笔压感、铅笔侧锋颗粒、马克笔叠色与填色剪影全展示）
 * 8. 未完待续 · 封底（落日湖畔主图 + 水彩霞光 + 手势指南卡片 + 自由创作寄语）
 */
object ShowcaseJournalBuilder {

    const val SHOWCASE_JOURNAL_ID = "journal_seed_showcase"
    const val SHOWCASE_COVER_ID = "showcase_atelier"
    const val SHOWCASE_TITLE = "春日手账集"
    const val SHOWCASE_PAGE_COUNT = 8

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
            defaultTemplate = PaperTemplate.CREAM_JOURNAL.name,
            sortOrder = sortOrder,
            createdAt = now,
            updatedAt = now
        )

        val pageSpecs = listOf(
            Triple("p_showcase_1", "春日序章 · 扉页", PaperTemplate.CREAM_JOURNAL) to
                buildPage1WelcomeCover(assets, now + 1000L),
            Triple("p_showcase_2", "街角咖啡漫游", PaperTemplate.PURE_WHITE) to
                buildPage2CafeTravelCollage(assets, now + 2000L),
            Triple("p_showcase_3", "莫兰迪灵感板", PaperTemplate.CREAM_JOURNAL) to
                buildPage3Moodboard(assets, now + 3000L),
            Triple("p_showcase_4", "月度自律打卡", PaperTemplate.DOT_GRID) to
                buildPage4MonthlyPlanner(assets, now + 4000L),
            Triple("p_showcase_5", "食光与碎碎念", PaperTemplate.PURE_WHITE) to
                buildPage5FoodDiary(assets, now + 5000L),
            Triple("p_showcase_6", "书影灵感摘录", PaperTemplate.RULED_LINES) to
                buildPage6ReadingQuotes(assets, now + 6000L),
            Triple("p_showcase_7", "笔刷与叠色画室", PaperTemplate.PURE_WHITE) to
                buildPage7BrushStudio(assets, now + 7000L),
            Triple("p_showcase_8", "未完待续 · 封底", PaperTemplate.CREAM_JOURNAL) to
                buildPage8ClosingGuide(assets, now + 8000L)
        )

        val pages = pageSpecs.mapIndexed { idx, (meta, content) ->
            val (id, title, template) = meta
            PageEntity(
                id = id,
                journalId = SHOWCASE_JOURNAL_ID,
                pageIndex = idx,
                title = title,
                paperTemplate = template.name,
                paperGrainEnabled = true,
                contentJson = adapter.toJson(content),
                updatedAt = now + (idx + 1) * 100L
            )
        }

        return journal to pages
    }

    // ============================================================================================
    // 第 1 页：春日序章 · 扉页（水彩晕染 + 细钢笔手绘边框 + 樱花主图 + 和纸胶带）
    // ============================================================================================
    private fun buildPage1WelcomeCover(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 柔和三色水彩晕染底纹（蜜桃粉 + 浅天蓝 + 鼠尾草绿）
        strokes += watercolorWash("p1_wash_pink", 0xFFF2B8C2L, 0.14f, 0.16f, 0.56f, 0.22f, 58f, 0.34f, t0)
        strokes += watercolorWash("p1_wash_sky", 0xFFA8CFE5L, 0.50f, 0.14f, 0.88f, 0.20f, 54f, 0.30f, t0 + 80)
        strokes += watercolorWash("p1_wash_sage", 0xFFB8CEBBL, 0.16f, 0.80f, 0.84f, 0.83f, 52f, 0.30f, t0 + 160)

        // 手绘精致双线外框
        strokes += rectFrame("p1_frame_outer", 0.055f, 0.055f, 0.945f, 0.945f, 0xFFB58A7EL, 2.4f, 0.65f, t0 + 240)
        strokes += rectFrame("p1_frame_inner", 0.072f, 0.072f, 0.928f, 0.928f, 0xFFD9B2A8L, 1.4f, 0.55f, t0 + 320)

        // 中央樱花晴空主图（圆角微倾）
        photoOf(
            assets = assets,
            key = ShowcaseAssetManager.KEY_SPRING_BLOSSOM,
            id = "p1_photo_blossom",
            cx = 0.50f,
            cy = 0.50f,
            widthNorm = 0.42f,
            rotationDeg = -1.8f,
            cropShape = "ROUNDED"
        )?.let { photos += it }

        // 左上与右下两条半透明和纸胶带
        strokes += washiTape("p1_tape_tl", 0.27f, 0.30f, 0.36f, 0.25f, 0xFFE6A5A8L, 20f, 0.60f, t0 + 420)
        strokes += washiTape("p1_tape_br", 0.64f, 0.72f, 0.73f, 0.67f, 0xFFA3C3B0L, 20f, 0.60f, t0 + 480)

        // 角落细钢笔花枝与星芒点缀
        strokes += botanicalSprig("p1_sprig_l", 0.13f, 0.56f, 0.12f, -18f, 0xFF6E8B74L, t0 + 540)
        strokes += botanicalSprig("p1_sprig_r", 0.87f, 0.54f, 0.12f, 18f, 0xFF6E8B74L, t0 + 620)
        strokes += sparkleStar("p1_star_1", 0.17f, 0.24f, 0.022f, 0xFFD98892L, t0 + 700)
        strokes += sparkleStar("p1_star_2", 0.83f, 0.27f, 0.018f, 0xFFD99A5BL, t0 + 760)
        strokes += sparkleStar("p1_star_3", 0.81f, 0.75f, 0.020f, 0xFFD98892L, t0 + 820)

        // 顶部主标题与底部手写寄语
        notes += CanvasTextNote(
            id = "p1_title",
            text = "春日手账集",
            x = 0.33f,
            y = 0.10f,
            colorArgb = 0xFF3A2D28L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 24f
        )
        notes += CanvasTextNote(
            id = "p1_subtitle",
            text = "记录光影、灵感与温柔日常",
            x = 0.29f,
            y = 0.185f,
            colorArgb = 0xFF8C6258L,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 13f
        )
        notes += CanvasTextNote(
            id = "p1_tags",
            text = "水彩叠色 · 照片拼贴 · 网格排版 · 自由手写",
            x = 0.16f,
            y = 0.795f,
            colorArgb = 0xFF4D423CL,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 11f
        )
        notes += CanvasTextNote(
            id = "p1_footer",
            text = "卷一 · 2026 春夏",
            x = 0.38f,
            y = 0.865f,
            colorArgb = 0xFF9C7B70L,
            fontStyle = NoteFontStyle.MONO.name,
            fontSizeSp = 10.5f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFFAF5ECL
        )
    }

    // ============================================================================================
    // 第 2 页：街角咖啡漫游（3 图实拍拼贴 + 和纸胶带 + 马克笔高亮 + 探店批注）
    // ============================================================================================
    private fun buildPage2CafeTravelCollage(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 顶部暖拿铁色水彩轻晕与马克笔高亮条
        strokes += watercolorWash("p2_wash_top", 0xFFE6C8A8L, 0.08f, 0.10f, 0.48f, 0.12f, 44f, 0.36f, t0)
        strokes += washiTape("p2_hl_title", 0.08f, 0.145f, 0.38f, 0.145f, 0xFFF2C97DL, 16f, 0.50f, t0 + 60)

        // 3 张实拍咖啡探店照片错落拼贴（拍立得 + 圆角 + 椭圆）
        photoOf(
            assets, ShowcaseAssetManager.KEY_CAFE_LATTE, "p2_photo_latte",
            cx = 0.23f, cy = 0.46f, widthNorm = 0.25f, rotationDeg = -3.0f, cropShape = "RECT"
        )?.let { photos += it }

        photoOf(
            assets, ShowcaseAssetManager.KEY_CAFE_INTERIOR, "p2_photo_interior",
            cx = 0.69f, cy = 0.29f, widthNorm = 0.31f, rotationDeg = 2.4f, cropShape = "ROUNDED"
        )?.let { photos += it }

        photoOf(
            assets, ShowcaseAssetManager.KEY_CAFE_CLINK, "p2_photo_clink",
            cx = 0.72f, cy = 0.73f, widthNorm = 0.28f, rotationDeg = -2.0f, cropShape = "FREEHAND_OVAL"
        )?.let { photos += it }

        // 和纸胶带贴在照片边缘
        strokes += washiTape("p2_tape_1", 0.15f, 0.26f, 0.25f, 0.24f, 0xFFD99B78L, 18f, 0.62f, t0 + 140)
        strokes += washiTape("p2_tape_2", 0.77f, 0.14f, 0.86f, 0.18f, 0xFF9AB4A0L, 18f, 0.62f, t0 + 200)

        // 左下探店笔记手绘细框 + 钢笔小箭头与波浪线
        strokes += rectFrame("p2_note_box", 0.075f, 0.69f, 0.51f, 0.90f, 0xFFC7A892L, 1.8f, 0.72f, t0 + 240)
        strokes += curvedLine("p2_arrow_1", 0.37f, 0.37f, 0.44f, 0.32f, 0.50f, 0.33f, 0xFF7A5642L, 2.8f, t0 + 280)
        strokes += sparkleStar("p2_star", 0.43f, 0.525f, 0.016f, 0xFFC98A55L, t0 + 400)

        // 简洁探店手写文字
        notes += CanvasTextNote(
            id = "p2_title",
            text = "街角咖啡漫游",
            x = 0.08f,
            y = 0.072f,
            colorArgb = 0xFF3B2A20L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 21f
        )
        notes += CanvasTextNote(
            id = "p2_meta",
            text = "周六 · 晴  15:30  窗边柔光",
            x = 0.08f,
            y = 0.162f,
            colorArgb = 0xFF8A6854L,
            fontStyle = NoteFontStyle.MONO.name,
            fontSizeSp = 10.5f
        )
        notes += CanvasTextNote(
            id = "p2_note_1",
            text = "今日点单\n· 耶加雪菲手冲（柑橘香）\n· 燕麦拿铁（绵密奶泡）",
            x = 0.095f,
            y = 0.715f,
            colorArgb = 0xFF47372EL,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 10.5f
        )
        notes += CanvasTextNote(
            id = "p2_note_2",
            text = "推开木门就是烘焙香",
            x = 0.46f,
            y = 0.495f,
            colorArgb = 0xFF6B4F3EL,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 11f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF7F2EAL
        )
    }

    // ============================================================================================
    // 第 3 页：莫兰迪灵感板（Moodboard：双图氛围拼贴 + 5 枚水彩叠色色卡 + 配色标签）
    // ============================================================================================
    private fun buildPage3Moodboard(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 左侧双图法式花卉情绪板
        photoOf(
            assets, ShowcaseAssetManager.KEY_FRENCH_BOUQUET, "p3_photo_bouquet",
            cx = 0.26f, cy = 0.42f, widthNorm = 0.29f, rotationDeg = -2.2f, cropShape = "RECT"
        )?.let { photos += it }

        photoOf(
            assets, ShowcaseAssetManager.KEY_PINK_TULIP, "p3_photo_tulip",
            cx = 0.28f, cy = 0.77f, widthNorm = 0.28f, rotationDeg = 2.4f, cropShape = "ROUNDED"
        )?.let { photos += it }

        // 和纸胶带固定情绪板
        strokes += washiTape("p3_tape_top", 0.21f, 0.21f, 0.32f, 0.21f, 0xFFD9A7A4L, 18f, 0.62f, t0)
        strokes += washiTape("p3_tape_bot", 0.37f, 0.63f, 0.44f, 0.67f, 0xFFA2B5A5L, 16f, 0.60f, t0 + 60)

        // 右侧 5 枚莫兰迪水彩叠色色卡（紧凑居中，确保竖屏也不靠右溢出）
        val swatches = listOf(
            Triple(0xFFE6CCB2L, "奶油杏", "#E6CCB2"),
            Triple(0xFFC98A82L, "干枯玫瑰", "#C98A82"),
            Triple(0xFF8BA38EL, "鼠尾草绿", "#8BA38E"),
            Triple(0xFF7A95A8L, "雾霾海盐", "#7A95A8"),
            Triple(0xFF9C6B4EL, "焦糖拿铁", "#9C6B4E")
        )

        swatches.forEachIndexed { idx, (color, name, hex) ->
            val cy = 0.31f + idx * 0.115f
            strokes += CanvasStroke(
                id = "p3_swatch_wc_$idx",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = color,
                baseSize = 38f,
                opacity = 0.55f,
                points = listOf(
                    StrokePoint(0.51f, cy, 0.75f, timestamp = t0 + 120 + idx * 40),
                    StrokePoint(0.60f, cy, 0.80f, timestamp = t0 + 140 + idx * 40)
                )
            )
            strokes += CanvasStroke(
                id = "p3_swatch_dot_$idx",
                tool = BrushTool.FILL.name,
                colorArgb = color,
                baseSize = 4f,
                opacity = 0.92f,
                points = circlePoints(0.52f, cy, 0.023f, 20, t0 + 400 + idx * 30)
            )
            notes += CanvasTextNote(
                id = "p3_swatch_label_$idx",
                text = "$name $hex",
                x = 0.64f,
                y = cy - 0.020f,
                colorArgb = 0xFF473E3AL,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 9.2f
            )
        }

        // 右侧手绘色卡外框
        strokes += rectFrame("p3_palette_box", 0.47f, 0.21f, 0.94f, 0.84f, 0xFFC5B4A8L, 1.8f, 0.68f, t0 + 620)

        // 标题与情绪关键词（与右侧色卡标题完全分层，绝不重叠）
        notes += CanvasTextNote(
            id = "p3_title",
            text = "莫兰迪灵感板",
            x = 0.08f,
            y = 0.062f,
            colorArgb = 0xFF3E3432L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 21f
        )
        notes += CanvasTextNote(
            id = "p3_sub",
            text = "低饱和 · 柔雾质感 · 法式配色",
            x = 0.08f,
            y = 0.138f,
            colorArgb = 0xFF8B736CL,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 11.5f
        )
        notes += CanvasTextNote(
            id = "p3_palette_hdr",
            text = "本期主色调",
            x = 0.50f,
            y = 0.225f,
            colorArgb = 0xFF6B5A54L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10.5f
        )
        notes += CanvasTextNote(
            id = "p3_tip",
            text = "小技巧：底部吸管取色\n即可复刻同款柔和配色",
            x = 0.48f,
            y = 0.865f,
            colorArgb = 0xFF7D6C65L,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 9.8f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF4EFE7L
        )
    }

    // ============================================================================================
    // 第 4 页：月度自律打卡（细点阵纸张 + 清爽手账清单 + 习惯追踪网格 + 彩色水彩印章）
    // ============================================================================================
    private fun buildPage4MonthlyPlanner(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 顶部柔和鼠尾草马克笔标题底带
        strokes += washiTape("p4_hdr_band", 0.07f, 0.105f, 0.44f, 0.105f, 0xFFB8CEBBL, 24f, 0.55f, t0)

        // 左侧「本月三件小事」卡片框 + 逐行精准对齐的手绘勾选框与文案
        strokes += rectFrame("p4_todo_box", 0.07f, 0.21f, 0.46f, 0.58f, 0xFF7E9982L, 2.2f, 0.82f, t0 + 60)
        val todoItems = listOf(
            Triple(0.32f, "读完两本纸质书", true),
            Triple(0.415f, "每周户外慢跑三次", true),
            Triple(0.51f, "睡前十分钟涂鸦", false)
        )
        todoItems.forEachIndexed { idx, (cy, label, done) ->
            strokes += rectFrame("p4_chk_$idx", 0.095f, cy - 0.015f, 0.125f, cy + 0.015f, 0xFF5F7A65L, 2.0f, 0.88f, t0 + 120 + idx * 30)
            if (done) {
                strokes += CanvasStroke(
                    id = "p4_tick_$idx",
                    tool = BrushTool.FOUNTAIN_PEN.name,
                    colorArgb = 0xFFD96B52L,
                    baseSize = 3.6f,
                    points = listOf(
                        StrokePoint(0.100f, cy, 0.7f, timestamp = t0 + 240 + idx * 30),
                        StrokePoint(0.110f, cy + 0.011f, 0.8f, timestamp = t0 + 250 + idx * 30),
                        StrokePoint(0.128f, cy - 0.014f, 0.65f, timestamp = t0 + 260 + idx * 30)
                    )
                )
            }
            notes += CanvasTextNote(
                id = "p4_todo_item_$idx",
                text = label,
                x = 0.145f,
                y = cy - 0.022f,
                colorArgb = 0xFF3E3B37L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 11f
            )
        }

        // 右侧「习惯打卡表」清爽网格（4 项习惯 x 7 天）
        val gridLeft = 0.51f
        val gridRight = 0.93f
        val gridTop = 0.26f
        val gridBottom = 0.58f
        val rowCount = 4
        val colCount = 7
        val rowH = (gridBottom - gridTop) / rowCount
        val colW = (gridRight - gridLeft) / colCount

        for (r in 0..rowCount) {
            val y = gridTop + r * rowH
            strokes += straightLine("p4_gh_$r", gridLeft, y, gridRight, y, 0xFF839686L, 2.0f, 0.78f, t0 + 320 + r * 15)
        }
        for (c in 0..colCount) {
            val x = gridLeft + c * colW
            strokes += straightLine("p4_gv_$c", x, gridTop, x, gridBottom, 0xFF839686L, 1.8f, 0.72f, t0 + 420 + c * 15)
        }

        // 彩色水彩圆点打卡印章
        val habitColors = listOf(0xFFE08A7EL, 0xFF7CA588L, 0xFF7E9FB8L, 0xFFE3B162L)
        val checkedPattern = listOf(
            listOf(0, 1, 2, 3, 5, 6),
            listOf(0, 2, 3, 4, 5),
            listOf(1, 2, 4, 5, 6),
            listOf(0, 1, 3, 4, 6)
        )
        checkedPattern.forEachIndexed { r, cols ->
            val cy = gridTop + (r + 0.5f) * rowH
            val colArgb = habitColors[r]
            cols.forEach { c ->
                val cx = gridLeft + (c + 0.5f) * colW
                strokes += CanvasStroke(
                    id = "p4_stamp_${r}_$c",
                    tool = BrushTool.WATERCOLOR.name,
                    colorArgb = colArgb,
                    baseSize = 22f,
                    opacity = 0.78f,
                    points = listOf(
                        StrokePoint(cx - 0.004f, cy, 0.75f, timestamp = t0 + 550 + r * 40 + c * 5),
                        StrokePoint(cx + 0.004f, cy, 0.75f, timestamp = t0 + 555 + r * 40 + c * 5)
                    )
                )
            }
        }

        // 左下寄语细框 + 右下角仙人掌治愈照片点缀
        strokes += rectFrame("p4_quote_box", 0.07f, 0.66f, 0.63f, 0.88f, 0xFFCAC0B2L, 1.6f, 0.72f, t0 + 680)
        photoOf(
            assets, ShowcaseAssetManager.KEY_MINI_CACTUS, "p4_photo_cactus",
            cx = 0.81f, cy = 0.78f, widthNorm = 0.18f, rotationDeg = 2.5f, cropShape = "ROUNDED"
        )?.let { photos += it }
        strokes += washiTape("p4_tape_cactus", 0.76f, 0.64f, 0.85f, 0.64f, 0xFFE8B4A8L, 16f, 0.62f, t0 + 720)

        // 文字标注（精简行宽，确保横竖屏都不越界）
        notes += CanvasTextNote(
            id = "p4_title",
            text = "四月自律打卡",
            x = 0.08f,
            y = 0.072f,
            colorArgb = 0xFF2F3B33L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 21f
        )
        notes += CanvasTextNote(
            id = "p4_todo_hdr",
            text = "本月三件小事",
            x = 0.095f,
            y = 0.23f,
            colorArgb = 0xFF476350L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 11.5f
        )
        notes += CanvasTextNote(
            id = "p4_habit_hdr",
            text = "习惯打卡 · 周一至周日",
            x = 0.51f,
            y = 0.205f,
            colorArgb = 0xFF476350L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10.5f
        )
        notes += CanvasTextNote(
            id = "p4_habit_legend",
            text = "早起 · 阅读 · 运动 · 绘画",
            x = 0.51f,
            y = 0.60f,
            colorArgb = 0xFF6B655EL,
            fontStyle = NoteFontStyle.MONO.name,
            fontSizeSp = 9.5f
        )
        notes += CanvasTextNote(
            id = "p4_quote",
            text = "慢慢来，也很了不起\n把大目标拆成每天二十分钟，\n在点阵纸上留下一点一滴的进步。",
            x = 0.095f,
            y = 0.685f,
            colorArgb = 0xFF4F4A44L,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 10.8f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFFAF7F0L
        )
    }

    // ============================================================================================
    // 第 5 页：食光与碎碎念（可颂/抹茶/蛋糕 3 图拼贴 + 铅笔素描框 + 荧光笔圈注）
    // ============================================================================================
    private fun buildPage5FoodDiary(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 暖杏与浅抹茶水彩底衬
        strokes += watercolorWash("p5_wash_1", 0xFFF3CFA5L, 0.10f, 0.12f, 0.52f, 0.14f, 48f, 0.35f, t0)
        strokes += watercolorWash("p5_wash_2", 0xFFC5DBBFL, 0.52f, 0.60f, 0.82f, 0.60f, 34f, 0.42f, t0 + 60)

        // 3 张美食实拍拼贴
        photoOf(
            assets, ShowcaseAssetManager.KEY_CROISSANT, "p5_photo_croissant",
            cx = 0.27f, cy = 0.39f, widthNorm = 0.30f, rotationDeg = -2.6f, cropShape = "RECT"
        )?.let { photos += it }

        photoOf(
            assets, ShowcaseAssetManager.KEY_BERRY_CAKE, "p5_photo_cake",
            cx = 0.74f, cy = 0.36f, widthNorm = 0.24f, rotationDeg = 2.6f, cropShape = "ROUNDED"
        )?.let { photos += it }

        photoOf(
            assets, ShowcaseAssetManager.KEY_MATCHA_LATTE, "p5_photo_matcha",
            cx = 0.70f, cy = 0.78f, widthNorm = 0.28f, rotationDeg = -1.6f, cropShape = "FREEHAND_OVAL"
        )?.let { photos += it }

        // 铅笔素描线条框与星标
        strokes += pencilFrame("p5_pencil_box", 0.075f, 0.61f, 0.48f, 0.895f, 0xFF7D6B5DL, t0 + 140)
        strokes += washiTape("p5_tape_1", 0.22f, 0.22f, 0.33f, 0.21f, 0xFFF2BE7AL, 16f, 0.62f, t0 + 220)
        strokes += washiTape("p5_tape_2", 0.70f, 0.15f, 0.79f, 0.17f, 0xFFE69FA6L, 16f, 0.62f, t0 + 280)

        // 荧光马克笔高亮波浪
        strokes += washiTape("p5_hl_note", 0.10f, 0.672f, 0.33f, 0.672f, 0xFFF7DA7EL, 14f, 0.52f, t0 + 340)
        strokes += sparkleStar("p5_star_1", 0.52f, 0.31f, 0.018f, 0xFFD97254L, t0 + 400)
        strokes += sparkleStar("p5_star_2", 0.51f, 0.77f, 0.015f, 0xFF6B9468L, t0 + 450)

        notes += CanvasTextNote(
            id = "p5_title",
            text = "食光与碎碎念",
            x = 0.08f,
            y = 0.062f,
            colorArgb = 0xFF423127L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 21f
        )
        notes += CanvasTextNote(
            id = "p5_sub",
            text = "治愈系早午餐与下午茶清单",
            x = 0.08f,
            y = 0.138f,
            colorArgb = 0xFF9C7258L,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 11.5f
        )
        notes += CanvasTextNote(
            id = "p5_diary_card",
            text = "今日份碳水快乐\n· 刚出炉的可颂酥脆掉渣\n· 覆盆子奶油微酸不腻\n· 宇治抹茶微苦回甘！",
            x = 0.095f,
            y = 0.642f,
            colorArgb = 0xFF463930L,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 10.2f
        )
        notes += CanvasTextNote(
            id = "p5_tag_matcha",
            text = "下次还要二刷",
            x = 0.57f,
            y = 0.578f,
            colorArgb = 0xFF3E613CL,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10.5f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFFCF7EFL
        )
    }

    // ============================================================================================
    // 第 6 页：书影灵感摘录（横线纸质感 + 阅读氛围照 + 引文便签 + 钢笔波浪线与五星评分）
    // ============================================================================================
    private fun buildPage6ReadingQuotes(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 左侧阅读与拿铁午后氛围照
        photoOf(
            assets, ShowcaseAssetManager.KEY_COZY_READING, "p6_photo_reading",
            cx = 0.27f, cy = 0.42f, widthNorm = 0.33f, rotationDeg = -1.6f, cropShape = "ROUNDED"
        )?.let { photos += it }

        strokes += washiTape("p6_tape", 0.21f, 0.23f, 0.33f, 0.22f, 0xFFB8C7D6L, 18f, 0.62f, t0)

        // 右侧柔和摘录水彩底衬 + 细钢笔引文竖线
        strokes += watercolorWash("p6_wash_q", 0xFFDCE5ECL, 0.52f, 0.27f, 0.88f, 0.29f, 44f, 0.42f, t0 + 60)
        strokes += straightLine("p6_quote_bar", 0.50f, 0.24f, 0.50f, 0.49f, 0xFF5A7791L, 4.2f, 0.85f, t0 + 120)

        // 底部手绘 5 颗金黄色推荐星标
        for (i in 0 until 5) {
            val sx = 0.13f + i * 0.048f
            strokes += sparkleStar("p6_star_$i", sx, 0.72f, 0.017f, 0xFFD99B3EL, t0 + 200 + i * 35)
        }
        // 钢笔装饰波浪下划线 + 右下笔记细框
        strokes += curvedLine("p6_wave", 0.50f, 0.55f, 0.70f, 0.525f, 0.90f, 0.55f, 0xFFB58E76L, 2.5f, t0 + 400)
        strokes += rectFrame("p6_comment_box", 0.49f, 0.59f, 0.93f, 0.88f, 0xFFC8BEB2L, 1.6f, 0.70f, t0 + 460)

        notes += CanvasTextNote(
            id = "p6_title",
            text = "书影灵感摘录",
            x = 0.09f,
            y = 0.072f,
            colorArgb = 0xFF2B3540L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 21f
        )
        notes += CanvasTextNote(
            id = "p6_date",
            text = "NO.06 · 午后慢读",
            x = 0.60f,
            y = 0.095f,
            colorArgb = 0xFF7B8794L,
            fontStyle = NoteFontStyle.MONO.name,
            fontSizeSp = 10f
        )
        notes += CanvasTextNote(
            id = "p6_quote",
            text = "“把平凡的日子，\n 过成值得收藏的\n 一帧帧胶片。”",
            x = 0.525f,
            y = 0.25f,
            colorArgb = 0xFF2D3A47L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 12.5f
        )
        notes += CanvasTextNote(
            id = "p6_comment",
            text = "读后随记：\n慢下来看光线变化，\n哪怕十分钟的留白，\n也能让思绪更清澈。",
            x = 0.515f,
            y = 0.615f,
            colorArgb = 0xFF4A443EL,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 10.8f
        )
        notes += CanvasTextNote(
            id = "p6_rating",
            text = "推荐指数  5.0 / 5.0",
            x = 0.10f,
            y = 0.77f,
            colorArgb = 0xFF7A6652L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10.5f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF8F4EBL
        )
    }

    // ============================================================================================
    // 第 7 页：笔刷与叠色画室（水彩湿画法、钢笔压感、铅笔侧锋、马克笔叠色、填色剪影全展示）
    // ============================================================================================
    private fun buildPage7BrushStudio(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 右上角艺术颜料静物参考图
        photoOf(
            assets, ShowcaseAssetManager.KEY_WATERCOLOR_STUDIO, "p7_photo_studio",
            cx = 0.74f, cy = 0.28f, widthNorm = 0.29f, rotationDeg = 2.0f, cropShape = "ROUNDED"
        )?.let { photos += it }
        strokes += washiTape("p7_tape", 0.69f, 0.12f, 0.79f, 0.13f, 0xFFF0B37EL, 16f, 0.62f, t0)

        // 1. 水彩湿画法叠色区（左上：蜜桃 + 天青 + 丁香紫三层晕染）
        strokes += watercolorWash("p7_wc_1", 0xFFE88D82L, 0.10f, 0.27f, 0.42f, 0.26f, 44f, 0.58f, t0 + 60)
        strokes += watercolorWash("p7_wc_2", 0xFF6EAEC4L, 0.16f, 0.32f, 0.48f, 0.31f, 44f, 0.52f, t0 + 120)
        strokes += watercolorWash("p7_wc_3", 0xFFB08BC4L, 0.12f, 0.37f, 0.44f, 0.36f, 40f, 0.48f, t0 + 180)

        // 2. 钢笔压感笔锋区（左中：速度压感变化波浪线）
        strokes += CanvasStroke(
            id = "p7_pen_calligraphy",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF23394DL,
            baseSize = 7.5f,
            opacity = 0.95f,
            points = (0..28).map { i ->
                val f = i / 28f
                val x = 0.10f + f * 0.38f
                val y = 0.55f + sin(f * PI * 3.0).toFloat() * 0.035f
                val p = 0.25f + 0.70f * kotlin.math.abs(sin(f * PI * 1.5)).toFloat()
                StrokePoint(x, y, pressure = p, timestamp = t0 + 240 + i * 22L)
            }
        )

        // 3. 铅笔纸纹与倾斜侧锋阴影区（左下）
        for (i in 0 until 5) {
            val y = 0.72f + i * 0.022f
            strokes += CanvasStroke(
                id = "p7_pencil_shade_$i",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF4A4744L,
                baseSize = 7.0f,
                opacity = 0.85f,
                points = listOf(
                    StrokePoint(0.10f, y, pressure = 0.72f, tilt = 0.62f, orientation = 0.4f, timestamp = t0 + 400 + i * 20),
                    StrokePoint(0.45f, y - 0.015f, pressure = 0.55f, tilt = 0.65f, orientation = 0.4f, timestamp = t0 + 420 + i * 20)
                )
            )
        }

        // 4. 马克笔斜切叠色 + 一笔画填色剪影（右下）
        strokes += washiTape("p7_marker_1", 0.55f, 0.55f, 0.88f, 0.55f, 0xFFE88A52L, 22f, 0.58f, t0 + 520)
        strokes += washiTape("p7_marker_2", 0.61f, 0.59f, 0.90f, 0.53f, 0xFF4F9C8CL, 22f, 0.52f, t0 + 560)

        // 一笔画填色：远山与落日小景
        strokes += CanvasStroke(
            id = "p7_fill_sun",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFFE37E5CL,
            baseSize = 4f,
            opacity = 0.90f,
            points = circlePoints(0.82f, 0.71f, 0.042f, 24, t0 + 620)
        )
        strokes += CanvasStroke(
            id = "p7_fill_hill",
            tool = BrushTool.FILL.name,
            colorArgb = 0xFF4E7262L,
            baseSize = 4f,
            opacity = 0.88f,
            points = listOf(
                StrokePoint(0.55f, 0.83f, 0.7f, timestamp = t0 + 700),
                StrokePoint(0.65f, 0.73f, 0.7f, timestamp = t0 + 720),
                StrokePoint(0.75f, 0.78f, 0.7f, timestamp = t0 + 740),
                StrokePoint(0.88f, 0.74f, 0.7f, timestamp = t0 + 760),
                StrokePoint(0.92f, 0.83f, 0.7f, timestamp = t0 + 780)
            )
        )

        // 分区中文标签
        notes += CanvasTextNote(
            id = "p7_title",
            text = "笔刷与叠色画室",
            x = 0.08f,
            y = 0.068f,
            colorArgb = 0xFF282624L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 21f
        )
        notes += CanvasTextNote(
            id = "p7_lbl_wc",
            text = "01 水彩湿画法 · 透明叠色晕染",
            x = 0.09f,
            y = 0.18f,
            colorArgb = 0xFF5D534EL,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10f
        )
        notes += CanvasTextNote(
            id = "p7_lbl_pen",
            text = "02 钢笔 · 速度压感与丝滑笔锋",
            x = 0.09f,
            y = 0.455f,
            colorArgb = 0xFF23394DL,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10f
        )
        notes += CanvasTextNote(
            id = "p7_lbl_pencil",
            text = "03 铅笔 · 冷压纸纹与倾斜侧锋",
            x = 0.09f,
            y = 0.645f,
            colorArgb = 0xFF4A4744L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10f
        )
        notes += CanvasTextNote(
            id = "p7_lbl_marker",
            text = "04 马克笔叠色与填色",
            x = 0.55f,
            y = 0.465f,
            colorArgb = 0xFF4E6359L,
            fontStyle = NoteFontStyle.SANS.name,
            fontSizeSp = 10f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFFAF8F3L
        )
    }

    // ============================================================================================
    // 第 8 页：未完待续 · 封底（落日湖畔主图 + 水彩霞光 + 手势引导卡片 + 年度寄语）
    // ============================================================================================
    private fun buildPage8ClosingGuide(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val strokes = mutableListOf<CanvasStroke>()
        val photos = mutableListOf<CollagePhotoItem>()
        val notes = mutableListOf<CanvasTextNote>()

        // 暖橘与暮紫水彩落日霞光
        strokes += watercolorWash("p8_wash_1", 0xFFF2B37EL, 0.12f, 0.13f, 0.88f, 0.17f, 56f, 0.34f, t0)
        strokes += watercolorWash("p8_wash_2", 0xFFC5A8C9L, 0.16f, 0.86f, 0.84f, 0.88f, 46f, 0.28f, t0 + 80)

        // 典雅单线外框 + 底部贴士细框
        strokes += rectFrame("p8_frame", 0.06f, 0.06f, 0.94f, 0.94f, 0xFFC99B7AL, 2.0f, 0.65f, t0 + 160)
        strokes += rectFrame("p8_tips_box", 0.14f, 0.605f, 0.86f, 0.825f, 0xFFD4B59EL, 1.6f, 0.72f, t0 + 200)

        // 橘子海落日湖畔宽幅主图
        photoOf(
            assets, ShowcaseAssetManager.KEY_SUNSET_PIER, "p8_photo_sunset",
            cx = 0.50f, cy = 0.39f, widthNorm = 0.45f, rotationDeg = 0f, cropShape = "ROUNDED"
        )?.let { photos += it }

        strokes += washiTape("p8_tape_l", 0.25f, 0.23f, 0.34f, 0.19f, 0xFFE8A472L, 18f, 0.62f, t0 + 240)
        strokes += washiTape("p8_tape_r", 0.66f, 0.19f, 0.75f, 0.23f, 0xFFA698C2L, 18f, 0.62f, t0 + 300)
        strokes += sparkleStar("p8_star_l", 0.16f, 0.39f, 0.019f, 0xFFD98A52L, t0 + 360)
        strokes += sparkleStar("p8_star_r", 0.84f, 0.39f, 0.019f, 0xFFD98A52L, t0 + 420)

        notes += CanvasTextNote(
            id = "p8_title",
            text = "写给下一章的自己",
            x = 0.29f,
            y = 0.092f,
            colorArgb = 0xFF423127L,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 21f
        )
        notes += CanvasTextNote(
            id = "p8_tips",
            text = "自由创作小贴士\n· 双指轻点撤销 / 三指轻点重做\n· 双指逆时针画圈：呼出时光倒流表盘\n· 画完停顿片刻：智能平滑规整图形",
            x = 0.17f,
            y = 0.625f,
            colorArgb = 0xFF4B3D35L,
            fontStyle = NoteFontStyle.HANDWRITING.name,
            fontSizeSp = 10.5f
        )
        notes += CanvasTextNote(
            id = "p8_sign",
            text = "愿每一页都盛满热爱 · 未完待续",
            x = 0.27f,
            y = 0.865f,
            colorArgb = 0xFF8C624CL,
            fontStyle = NoteFontStyle.SERIF.name,
            fontSizeSp = 11.5f
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF6EFE5L
        )
    }

    // ============================================================================================
    // 绘图与拼贴几何辅助方法
    // ============================================================================================
    private fun photoOf(
        assets: Map<String, ResolvedShowcaseAsset>,
        key: String,
        id: String,
        cx: Float,
        cy: Float,
        widthNorm: Float,
        rotationDeg: Float,
        cropShape: String
    ): CollagePhotoItem? {
        val asset = assets[key] ?: return null
        return CollagePhotoItem(
            id = id,
            filePath = asset.absolutePath,
            centerX = cx,
            centerY = cy,
            widthNorm = widthNorm,
            aspectRatio = asset.spec.aspectRatio,
            rotationDeg = rotationDeg,
            cropShape = cropShape
        )
    }

    private fun watercolorWash(
        id: String,
        colorArgb: Long,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        baseSize: Float,
        opacity: Float,
        t0: Long
    ): CanvasStroke {
        val steps = 14
        val pts = (0..steps).map { i ->
            val f = i.toFloat() / steps
            val x = x0 + (x1 - x0) * f
            val y = y0 + (y1 - y0) * f + sin(f * PI * 2.0).toFloat() * 0.014f
            StrokePoint(x, y, pressure = 0.68f + 0.18f * sin(f * PI).toFloat(), timestamp = t0 + i * 12L)
        }
        return CanvasStroke(
            id = id,
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = colorArgb,
            baseSize = baseSize,
            opacity = opacity,
            points = pts
        )
    }

    private fun washiTape(
        id: String,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        colorArgb: Long,
        baseSize: Float,
        opacity: Float,
        t0: Long
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = BrushTool.MARKER.name,
        colorArgb = colorArgb,
        baseSize = baseSize,
        opacity = opacity,
        points = listOf(
            StrokePoint(x0, y0, pressure = 0.72f, timestamp = t0),
            StrokePoint((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, pressure = 0.75f, timestamp = t0 + 18),
            StrokePoint(x1, y1, pressure = 0.72f, timestamp = t0 + 36)
        )
    )

    private fun straightLine(
        id: String,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        colorArgb: Long,
        baseSize: Float,
        opacity: Float,
        t0: Long
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = BrushTool.FOUNTAIN_PEN.name,
        colorArgb = colorArgb,
        baseSize = baseSize,
        opacity = opacity,
        isSmartShape = true,
        points = listOf(
            StrokePoint(x0, y0, 0.55f, timestamp = t0),
            StrokePoint(x1, y1, 0.55f, timestamp = t0 + 20)
        )
    )

    private fun curvedLine(
        id: String,
        x0: Float,
        y0: Float,
        cx: Float,
        cy: Float,
        x1: Float,
        y1: Float,
        colorArgb: Long,
        baseSize: Float,
        t0: Long
    ): CanvasStroke {
        val steps = 14
        val pts = (0..steps).map { i ->
            val t = i.toFloat() / steps
            val omt = 1f - t
            val x = omt * omt * x0 + 2f * omt * t * cx + t * t * x1
            val y = omt * omt * y0 + 2f * omt * t * cy + t * t * y1
            StrokePoint(x, y, pressure = 0.55f + 0.25f * sin(t * PI).toFloat(), timestamp = t0 + i * 14L)
        }
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = colorArgb,
            baseSize = baseSize,
            opacity = 0.85f,
            points = pts
        )
    }

    private fun rectFrame(
        id: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        colorArgb: Long,
        baseSize: Float,
        opacity: Float,
        t0: Long
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = BrushTool.FOUNTAIN_PEN.name,
        colorArgb = colorArgb,
        baseSize = baseSize,
        opacity = opacity,
        isSmartShape = true,
        points = listOf(
            StrokePoint(left, top, 0.55f, timestamp = t0),
            StrokePoint(right, top, 0.55f, timestamp = t0 + 15),
            StrokePoint(right, bottom, 0.55f, timestamp = t0 + 30),
            StrokePoint(left, bottom, 0.55f, timestamp = t0 + 45),
            StrokePoint(left, top, 0.55f, timestamp = t0 + 60)
        )
    )

    private fun pencilFrame(
        id: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        colorArgb: Long,
        t0: Long
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = BrushTool.PENCIL.name,
        colorArgb = colorArgb,
        baseSize = 5.0f,
        opacity = 0.78f,
        points = listOf(
            StrokePoint(left, top, 0.65f, timestamp = t0),
            StrokePoint(right, top + 0.004f, 0.60f, timestamp = t0 + 20),
            StrokePoint(right - 0.003f, bottom, 0.65f, timestamp = t0 + 40),
            StrokePoint(left + 0.003f, bottom - 0.003f, 0.60f, timestamp = t0 + 60),
            StrokePoint(left, top, 0.65f, timestamp = t0 + 80)
        )
    )

    private fun sparkleStar(
        id: String,
        cx: Float,
        cy: Float,
        r: Float,
        colorArgb: Long,
        t0: Long
    ): CanvasStroke = CanvasStroke(
        id = id,
        tool = BrushTool.FOUNTAIN_PEN.name,
        colorArgb = colorArgb,
        baseSize = 2.8f,
        opacity = 0.88f,
        points = listOf(
            StrokePoint(cx, cy - r, 0.65f, timestamp = t0),
            StrokePoint(cx + r * 0.22f, cy - r * 0.22f, 0.5f, timestamp = t0 + 10),
            StrokePoint(cx + r, cy, 0.65f, timestamp = t0 + 20),
            StrokePoint(cx + r * 0.22f, cy + r * 0.22f, 0.5f, timestamp = t0 + 30),
            StrokePoint(cx, cy + r, 0.65f, timestamp = t0 + 40),
            StrokePoint(cx - r * 0.22f, cy + r * 0.22f, 0.5f, timestamp = t0 + 50),
            StrokePoint(cx - r, cy, 0.65f, timestamp = t0 + 60),
            StrokePoint(cx - r * 0.22f, cy - r * 0.22f, 0.5f, timestamp = t0 + 70),
            StrokePoint(cx, cy - r, 0.65f, timestamp = t0 + 80)
        )
    )

    private fun botanicalSprig(
        id: String,
        baseX: Float,
        baseY: Float,
        len: Float,
        leanDeg: Float,
        colorArgb: Long,
        t0: Long
    ): CanvasStroke {
        val rad = Math.toRadians(leanDeg.toDouble())
        val dx = sin(rad).toFloat() * len
        val dy = -cos(rad).toFloat() * len
        val pts = mutableListOf<StrokePoint>()
        pts += StrokePoint(baseX, baseY, 0.65f, timestamp = t0)
        for (i in 1..4) {
            val f = i / 4.5f
            val sx = baseX + dx * f
            val sy = baseY + dy * f
            val side = if (i % 2 == 0) 1f else -1f
            pts += StrokePoint(sx, sy, 0.55f, timestamp = t0 + i * 20L)
            pts += StrokePoint(sx + side * 0.022f, sy - 0.015f, 0.45f, timestamp = t0 + i * 20L + 8)
            pts += StrokePoint(sx, sy, 0.55f, timestamp = t0 + i * 20L + 16)
        }
        pts += StrokePoint(baseX + dx, baseY + dy, 0.45f, timestamp = t0 + 120)
        return CanvasStroke(
            id = id,
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = colorArgb,
            baseSize = 2.6f,
            opacity = 0.78f,
            points = pts
        )
    }

    private fun circlePoints(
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
                y = cy + sin(angle).toFloat() * r * 0.90f,
                pressure = 0.65f,
                timestamp = t0 + i * 10L
            )
        }
    }
}
