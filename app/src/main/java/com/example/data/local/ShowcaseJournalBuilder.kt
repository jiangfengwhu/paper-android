package com.example.data.local

import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.NoteFontStyle
import com.example.data.model.PageContent
import com.example.data.model.PaperTemplate
import com.example.engine.CollagePhotoRenderer
import com.squareup.moshi.Moshi

/**
 * 构建第 1 本旗舰示范手账《2026 年度总结》，采用极简高级杂志风格（一页一张全出血铺满摄影大片 + 精炼文字）：
 * 1. 序章 · 2026 年度总结（暮光山谷氛围大片 + 年度题记）
 * 2. 春 · 出发与生长（春日樱花晴空 + 春日注脚）
 * 3. 夏 · 山海与远行（南欧海岸风物 + 夏日注脚）
 * 4. 秋 · 沉淀与丰收（秋日暖光落叶 + 秋日注脚）
 * 5. 冬 · 温暖与相聚（冬日手冲微光 + 冬日注脚）
 * 6. 热爱 · 日常里的光（覆盆子奶油甜点 + 日常仪式感注脚）
 * 7. 突破 · 2026 关键词（森野冷杉绿意 + 年度关键词）
 * 8. 序曲 · 奔赴 2027（橘子海落日栈桥 + 致 2027 收尾寄语）
 */
object ShowcaseJournalBuilder {

    const val SHOWCASE_JOURNAL_ID = "journal_seed_showcase"
    const val SHOWCASE_COVER_ID = "showcase_atelier"
    const val SHOWCASE_TITLE = "2026 年度总结"
    const val SHOWCASE_PAGE_COUNT = 8

    private const val PREVIEW_LANDSCAPE_W = 960f
    private const val PREVIEW_LANDSCAPE_H = 720f
    private const val PREVIEW_PORTRAIT_W = 720f
    private const val PREVIEW_PORTRAIT_H = 960f
    private const val FULL_BLEED_SAFETY_SCALE = 1.006f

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

        val pageSpecs = listOf(
            Triple("p_showcase_1", "序章 · 2026 年度总结", PaperTemplate.PURE_WHITE) to
                buildPage1Prologue(assets),
            Triple("p_showcase_2", "春 · 出发与生长", PaperTemplate.PURE_WHITE) to
                buildPage2Spring(assets),
            Triple("p_showcase_3", "夏 · 山海与远行", PaperTemplate.PURE_WHITE) to
                buildPage3Summer(assets),
            Triple("p_showcase_4", "秋 · 沉淀与丰收", PaperTemplate.PURE_WHITE) to
                buildPage4Autumn(assets),
            Triple("p_showcase_5", "冬 · 温暖与相聚", PaperTemplate.PURE_WHITE) to
                buildPage5Winter(assets),
            Triple("p_showcase_6", "热爱 · 日常里的光", PaperTemplate.PURE_WHITE) to
                buildPage6DailyLight(assets),
            Triple("p_showcase_7", "突破 · 2026 关键词", PaperTemplate.PURE_WHITE) to
                buildPage7Keywords(assets),
            Triple("p_showcase_8", "序曲 · 奔赴 2027", PaperTemplate.PURE_WHITE) to
                buildPage8To2027(assets)
        )

        val pages = pageSpecs.mapIndexed { idx, (meta, content) ->
            val (id, title, template) = meta
            PageEntity(
                id = id,
                journalId = SHOWCASE_JOURNAL_ID,
                pageIndex = idx,
                title = title,
                paperTemplate = template.name,
                paperGrainEnabled = false,
                contentJson = adapter.toJson(content),
                noteSearchText = PageNoteTextExtractor.buildSearchText(content.notes),
                updatedAt = now + (idx + 1) * 100L
            )
        }

        return journal to pages
    }

    /**
     * 构建一张在横屏（960×720）与竖屏（720×960）下均 100% Center-Crop 全出血铺满页面的照片元素：
     * 零白边、零拍立得边框、零纸底露出。
     */
    internal fun buildFullBleedPhoto(
        asset: ResolvedShowcaseAsset,
        id: String
    ): CollagePhotoItem {
        val aspectRatio = asset.spec.aspectRatio
        val widthNorm = maxOf(
            CollagePhotoRenderer.computeFillPageWidthNorm(aspectRatio, PREVIEW_LANDSCAPE_W, PREVIEW_LANDSCAPE_H),
            CollagePhotoRenderer.computeFillPageWidthNorm(aspectRatio, PREVIEW_PORTRAIT_W, PREVIEW_PORTRAIT_H)
        ) * FULL_BLEED_SAFETY_SCALE
        return CollagePhotoItem(
            id = id,
            filePath = asset.absolutePath,
            centerX = 0.5f,
            centerY = 0.5f,
            widthNorm = widthNorm,
            aspectRatio = aspectRatio,
            rotationDeg = 0f,
            cropShape = "RECT"
        )
    }

    private fun fullBleedPhotoList(
        assets: Map<String, ResolvedShowcaseAsset>,
        key: String,
        id: String
    ): List<CollagePhotoItem> {
        val asset = assets[key] ?: return emptyList()
        return listOf(buildFullBleedPhoto(asset, id))
    }

    // ============================================================================================
    // 第 1 页：序章 · 2026 年度总结（暮光山谷浅色天空留白区，深青墨色极简杂志排版）
    // ============================================================================================
    private fun buildPage1Prologue(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_2026_PROLOGUE, "p1_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p1_tag",
                text = "01 / 08 · 年度拾光",
                x = 0.08f,
                y = 0.08f,
                colorArgb = 0xFF475C6EL,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "p1_title",
                text = "2026 年度总结",
                x = 0.08f,
                y = 0.135f,
                colorArgb = 0xFF1C2C3BL,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 28f
            ),
            CanvasTextNote(
                id = "p1_subtitle",
                text = "致热烈而温柔的一年 · 2026",
                x = 0.08f,
                y = 0.26f,
                colorArgb = 0xFF394D5EL,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 12.5f
            )
        )
        return PageContent(photos = photos, notes = notes)
    }

    // ============================================================================================
    // 第 2 页：春 · 出发与生长（春日樱花晴空，柔和磨砂浅米底衬提升浅花景上的可读性）
    // ============================================================================================
    private fun buildPage2Spring(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_2026_SPRING, "p2_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p2_card",
                text = "02 / 08 · 初春\n春 · 出发与生长\n风起花开，万物向新",
                x = 0.08f,
                y = 0.085f,
                colorArgb = 0xFF2D2025L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 16.5f,
                backgroundTintArgb = 0xC8FFF9F7L
            )
        )
        return PageContent(photos = photos, notes = notes)
    }

    // ============================================================================================
    // 第 3 页：夏 · 山海与远行（海盐晨光海岸，柔和晴空区深海蓝极简排版）
    // ============================================================================================
    private fun buildPage3Summer(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_2026_SUMMER, "p3_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p3_tag",
                text = "03 / 08 · 盛夏",
                x = 0.08f,
                y = 0.075f,
                colorArgb = 0xFF2F5368L,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "p3_title",
                text = "夏 · 山海与远行",
                x = 0.08f,
                y = 0.13f,
                colorArgb = 0xFF153142L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 25f
            ),
            CanvasTextNote(
                id = "p3_subtitle",
                text = "穿过海岸的风，把盛夏装进行囊",
                x = 0.08f,
                y = 0.245f,
                colorArgb = 0xFF284A5EL,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 12f
            )
        )
        return PageContent(photos = photos, notes = notes)
    }

    // ============================================================================================
    // 第 4 页：秋 · 沉淀与丰收（秋日暖光枫叶，柔和深棕磨砂底衬确保横竖屏高对比清晰）
    // ============================================================================================
    private fun buildPage4Autumn(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_2026_AUTUMN, "p4_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p4_card",
                text = "04 / 08 · 深秋\n秋 · 沉淀与丰收\n慢下来阅读，听见时间落地",
                x = 0.08f,
                y = 0.08f,
                colorArgb = 0xFFFFFBF4L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 16.5f,
                backgroundTintArgb = 0x82301A0DL
            )
        )
        return PageContent(photos = photos, notes = notes)
    }

    // ============================================================================================
    // 第 5 页：冬 · 温暖与相聚（冬日手冲微光，底部深咖暗部区暖白排版）
    // ============================================================================================
    private fun buildPage5Winter(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_2026_WINTER, "p5_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p5_tag",
                text = "05 / 08 · 暖冬",
                x = 0.08f,
                y = 0.66f,
                colorArgb = 0xFFE0C8AFL,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "p5_title",
                text = "冬 · 温暖与相聚",
                x = 0.08f,
                y = 0.715f,
                colorArgb = 0xFFFFFDF8L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 25f
            ),
            CanvasTextNote(
                id = "p5_subtitle",
                text = "寒夜里的一杯手冲，与久违的拥抱",
                x = 0.08f,
                y = 0.83f,
                colorArgb = 0xFFF0E3D4L,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 12f
            )
        )
        return PageContent(photos = photos, notes = notes)
    }

    // ============================================================================================
    // 第 6 页：热爱 · 日常里的光（覆盆子奶油甜点，深石板暗调顶部优雅白字）
    // ============================================================================================
    private fun buildPage6DailyLight(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_BERRY_CAKE, "p6_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p6_tag",
                text = "06 / 08 · 热爱",
                x = 0.08f,
                y = 0.055f,
                colorArgb = 0xFFEBC6CAL,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "p6_title",
                text = "热爱 · 日常里的光",
                x = 0.08f,
                y = 0.105f,
                colorArgb = 0xFFFFFDF9L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 23f
            ),
            CanvasTextNote(
                id = "p6_subtitle",
                text = "把微小的日常，过成发光的仪式",
                x = 0.08f,
                y = 0.205f,
                colorArgb = 0xFFF3E4E6L,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 11.5f
            )
        )
        return PageContent(photos = photos, notes = notes)
    }

    // ============================================================================================
    // 第 7 页：突破 · 2026 关键词（森野冷杉深绿大片，杂志感香槟金 + 象牙白关键词）
    // ============================================================================================
    private fun buildPage7Keywords(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_FOREST_LEAVES, "p7_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p7_tag",
                text = "07 / 08 · 突破",
                x = 0.08f,
                y = 0.09f,
                colorArgb = 0xFFBBD2C2L,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "p7_title",
                text = "突破 · 2026 关键词",
                x = 0.08f,
                y = 0.145f,
                colorArgb = 0xFFFAF9F5L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 25f
            ),
            CanvasTextNote(
                id = "p7_keywords",
                text = "松弛 · 专注 · 远行 · 勇敢",
                x = 0.08f,
                y = 0.44f,
                colorArgb = 0xFFEDD9B4L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 21f
            ),
            CanvasTextNote(
                id = "p7_subtitle",
                text = "允许一切发生，也依然热爱生活",
                x = 0.08f,
                y = 0.80f,
                colorArgb = 0xFFE0ECE3L,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 12.5f
            )
        )
        return PageContent(photos = photos, notes = notes)
    }

    // ============================================================================================
    // 第 8 页：序曲 · 奔赴 2027（橘子海落日栈桥，暮蓝湖面底部暖白收尾寄语）
    // ============================================================================================
    private fun buildPage8To2027(assets: Map<String, ResolvedShowcaseAsset>): PageContent {
        val photos = fullBleedPhotoList(assets, ShowcaseAssetManager.KEY_2026_TO_2027, "p8_full_photo")
        val notes = listOf(
            CanvasTextNote(
                id = "p8_tag",
                text = "08 / 08 · 序曲",
                x = 0.08f,
                y = 0.68f,
                colorArgb = 0xFFF3C89AL,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "p8_title",
                text = "序曲 · 奔赴 2027",
                x = 0.08f,
                y = 0.735f,
                colorArgb = 0xFFFFFDF8L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 25f
            ),
            CanvasTextNote(
                id = "p8_subtitle",
                text = "凡是过往，皆为序章 · 下一程山海见",
                x = 0.08f,
                y = 0.85f,
                colorArgb = 0xFFEAE1D7L,
                fontStyle = NoteFontStyle.SANS.name,
                fontSizeSp = 12f
            )
        )
        return PageContent(photos = photos, notes = notes)
    }
}
