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
 * Builds the flagship built-in Showcase Journal ("Paper 灵感画册") featuring 7 editorial-grade
 * spreads inspired by Paper by FiftyThree / WeTransfer.
 *
 * Every page combines real CC0 / Public Domain photography & museum artwork with editable
 * watercolor, fountain pen, graphite pencil, marker, fill, and smudge strokes plus curated
 * typography so that the journal shines in:
 * - 3D Bookshelf (Almond Blossom cover, first & focused by default)
 * - 3D Grid & Concertina Accordion flip (landscape 960x720)
 * - Full-screen Drawing Canvas & PDF Export (portrait & landscape)
 */
object ShowcaseJournalBuilder {

    const val SHOWCASE_JOURNAL_ID = "journal_seed_showcase"
    const val SHOWCASE_COVER_ID = "showcase_atelier"
    const val SHOWCASE_TITLE = "Paper 灵感画册"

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
            PageSpec(
                id = "p_showcase_1",
                title = "序 · 纸间旅行",
                template = PaperTemplate.CREAM_JOURNAL,
                content = buildWelcomeEditorialSpread(assets, now + 1000L)
            ),
            PageSpec(
                id = "p_showcase_2",
                title = "山海光影 · 旅行拼贴",
                template = PaperTemplate.PURE_WHITE,
                content = buildTravelCollageSpread(assets, now + 2000L)
            ),
            PageSpec(
                id = "p_showcase_3",
                title = "植物标本 · 博物手账",
                template = PaperTemplate.DOT_GRID,
                content = buildBotanicalStudySpread(assets, now + 3000L)
            ),
            PageSpec(
                id = "p_showcase_4",
                title = "城市建筑 · 速写构图",
                template = PaperTemplate.SQUARE_GRID,
                content = buildArchitectureSketchSpread(assets, now + 4000L)
            ),
            PageSpec(
                id = "p_showcase_5",
                title = "静物色彩 · 水彩实验",
                template = PaperTemplate.PURE_WHITE,
                content = buildWatercolorPaletteSpread(assets, now + 5000L)
            ),
            PageSpec(
                id = "p_showcase_6",
                title = "暮色剧场 · 视觉分镜",
                template = PaperTemplate.STORYBOARD,
                content = buildFilmStoryboardSpread(assets, now + 6000L)
            ),
            PageSpec(
                id = "p_showcase_7",
                title = "灵感留白 · 执笔启程",
                template = PaperTemplate.CREAM_JOURNAL,
                content = buildInteractiveAtelierSpread(assets, now + 7000L)
            )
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

    private data class PageSpec(
        val id: String,
        val title: String,
        val template: PaperTemplate,
        val content: PageContent
    )

    private fun photoIfPresent(
        assets: Map<String, ResolvedShowcaseAsset>,
        key: String,
        id: String,
        cx: Float,
        cy: Float,
        widthNorm: Float,
        rotationDeg: Float,
        cropShape: String
    ): CollagePhotoItem? {
        val resolved = assets[key] ?: return null
        return CollagePhotoItem(
            id = id,
            filePath = resolved.absolutePath,
            centerX = cx,
            centerY = cy,
            widthNorm = widthNorm,
            aspectRatio = resolved.spec.aspectRatio,
            rotationDeg = rotationDeg,
            cropShape = cropShape
        )
    }

    /**
     * Page 1: Editorial Welcome Spread — Warm Venetian Terracotta & Monet Water Lilies collage
     * accented with watercolor washes and calligraphic ink flourishes.
     */
    private fun buildWelcomeEditorialSpread(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val photos = listOfNotNull(
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_VENICE,
                id = "sc_p1_venice",
                cx = 0.31f, cy = 0.52f, widthNorm = 0.40f,
                rotationDeg = -2.8f, cropShape = "RECT"
            ),
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_WATER_LILIES,
                id = "sc_p1_lilies",
                cx = 0.72f, cy = 0.54f, widthNorm = 0.30f,
                rotationDeg = 3.2f, cropShape = "ROUNDED"
            )
        )

        val strokes = listOf(
            // Soft warm apricot watercolor wash behind headline
            CanvasStroke(
                id = "sc_p1_wash_1",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFE6B688L,
                baseSize = 68f,
                opacity = 0.42f,
                points = wavePoints(0.08f, 0.52f, 0.13f, 0.015f, 18, t0)
            ),
            // Sage-teal watercolor accent linking the two prints
            CanvasStroke(
                id = "sc_p1_wash_2",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF6B9E9BL,
                baseSize = 54f,
                opacity = 0.38f,
                points = wavePoints(0.46f, 0.88f, 0.79f, 0.018f, 18, t0 + 200)
            ),
            // Crisp terracotta marker swatch ribbon
            CanvasStroke(
                id = "sc_p1_marker",
                tool = BrushTool.MARKER.name,
                colorArgb = 0xFFC45136L,
                baseSize = 18f,
                opacity = 0.70f,
                points = linePoints(0.09f, 0.23f, 0.28f, 0.23f, 10, t0 + 400)
            ),
            // Smooth calligraphic fountain-pen flourish on upper right
            CanvasStroke(
                id = "sc_p1_flourish",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF2B2520L,
                baseSize = 4.2f,
                opacity = 0.82f,
                points = wavePoints(0.58f, 0.88f, 0.20f, 0.014f, 22, t0 + 500)
            )
        )

        val notes = listOf(
            CanvasTextNote(
                id = "sc_p1_title",
                text = "Paper · 灵感画册",
                x = 0.09f,
                y = 0.06f,
                colorArgb = 0xFF1F1C19L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 25f
            ),
            CanvasTextNote(
                id = "sc_p1_kicker",
                text = "CURATED EDITION  ·  NO. 01",
                x = 0.09f,
                y = 0.165f,
                colorArgb = 0xFF6B6258L,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "sc_p1_caption",
                text = "把旅途光影、水彩笔触与日常灵感，妥帖收藏于纸页之间。",
                x = 0.09f,
                y = 0.855f,
                colorArgb = 0xFF3E3832L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 15f
            )
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF7F1E5L
        )
    }

    /**
     * Page 2: Travel Collage Spread — Alpine Ridge & Venetian Facade with color palette swatches
     * and hand-drawn journey route line.
     */
    private fun buildTravelCollageSpread(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val photos = listOfNotNull(
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_MOUNTAINS,
                id = "sc_p2_mountains",
                cx = 0.34f, cy = 0.48f, widthNorm = 0.44f,
                rotationDeg = -2.2f, cropShape = "RECT"
            ),
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_VENICE,
                id = "sc_p2_venice_oval",
                cx = 0.76f, cy = 0.62f, widthNorm = 0.30f,
                rotationDeg = 4.0f, cropShape = "FREEHAND_OVAL"
            )
        )

        val paletteColors = listOf(0xFF4D6B4AL, 0xFF8CA6B8L, 0xFFB8452CL, 0xFFE3B266L)
        val strokes = mutableListOf<CanvasStroke>()

        // Sampled travel color swatches painted with translucent Marker
        paletteColors.forEachIndexed { idx, argb ->
            val y = 0.25f + idx * 0.046f
            strokes += CanvasStroke(
                id = "sc_p2_swatch_$idx",
                tool = BrushTool.MARKER.name,
                colorArgb = argb,
                baseSize = 20f,
                opacity = 0.80f,
                points = linePoints(0.64f, y, 0.85f, y, 10, t0 + idx * 60)
            )
        }

        // Smooth hand-drawn journey curve connecting the alpine valley to Venice
        strokes += CanvasStroke(
            id = "sc_p2_route",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF9E3B33L,
            baseSize = 4.0f,
            opacity = 0.86f,
            points = quadraticCurvePoints(
                0.28f, 0.71f,
                0.43f, 0.79f,
                0.57f, 0.70f,
                steps = 20,
                t0 = t0 + 300
            )
        )
        // Soft sky watercolor wash along top edge
        strokes += CanvasStroke(
            id = "sc_p2_sky",
            tool = BrushTool.WATERCOLOR.name,
            colorArgb = 0xFF9AB8C9L,
            baseSize = 62f,
            opacity = 0.32f,
            points = wavePoints(0.58f, 0.90f, 0.14f, 0.014f, 16, t0 + 500)
        )

        val notes = listOf(
            CanvasTextNote(
                id = "sc_p2_title",
                text = "山海光影 · Field Notes",
                x = 0.08f,
                y = 0.06f,
                colorArgb = 0xFF1E2226L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 24f
            ),
            CanvasTextNote(
                id = "sc_p2_coords",
                text = "47.42° N · ALPS  →  45.44° N · VENICE",
                x = 0.08f,
                y = 0.145f,
                colorArgb = 0xFF6B7278L,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10f
            ),
            CanvasTextNote(
                id = "sc_p2_palette_label",
                text = "今日色卡 Palette",
                x = 0.64f,
                y = 0.17f,
                colorArgb = 0xFF3A3530L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 15f
            ),
            CanvasTextNote(
                id = "sc_p2_journal",
                text = "午后云层掠过绿谷，傍晚抵达赤陶墙与深绿百叶窗的街角。",
                x = 0.08f,
                y = 0.855f,
                colorArgb = 0xFF3E3832L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 15f
            )
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFFAF5ECL
        )
    }

    /**
     * Page 3: Botanical Specimen Study — Ernst Haeckel's Filicinae plate paired with graphite
     * pencil sketching, sage watercolor wash, and specimen annotations on Dot Grid paper.
     */
    private fun buildBotanicalStudySpread(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val photos = listOfNotNull(
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_BOTANICAL_FERN,
                id = "sc_p3_fern",
                cx = 0.29f, cy = 0.53f, widthNorm = 0.30f,
                rotationDeg = -1.5f, cropShape = "RECT"
            )
        )

        val strokes = listOf(
            // Soft botanical sage watercolor backdrop behind right study zone
            CanvasStroke(
                id = "sc_p3_wash_sage",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF7D9E7FL,
                baseSize = 72f,
                opacity = 0.34f,
                points = wavePoints(0.55f, 0.88f, 0.43f, 0.030f, 20, t0)
            ),
            CanvasStroke(
                id = "sc_p3_wash_moss",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFB8C496L,
                baseSize = 56f,
                opacity = 0.36f,
                points = wavePoints(0.58f, 0.86f, 0.56f, 0.022f, 18, t0 + 180)
            ),
            // Graceful curved botanical main stem in graphite pencil
            CanvasStroke(
                id = "sc_p3_stem",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF2B4031L,
                baseSize = 4.8f,
                opacity = 0.88f,
                points = quadraticCurvePoints(0.70f, 0.71f, 0.69f, 0.49f, 0.75f, 0.28f, steps = 22, t0 = t0 + 360)
            ),
            // Organic curved frond leaflets radiating left & right
            CanvasStroke(
                id = "sc_p3_frond_l1",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF3E5945L,
                baseSize = 4.2f,
                opacity = 0.78f,
                points = quadraticCurvePoints(0.70f, 0.59f, 0.63f, 0.53f, 0.56f, 0.54f, steps = 14, t0 = t0 + 500)
            ),
            CanvasStroke(
                id = "sc_p3_frond_r1",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF3E5945L,
                baseSize = 4.2f,
                opacity = 0.78f,
                points = quadraticCurvePoints(0.70f, 0.56f, 0.79f, 0.50f, 0.86f, 0.51f, steps = 14, t0 = t0 + 580)
            ),
            CanvasStroke(
                id = "sc_p3_frond_l2",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF3E5945L,
                baseSize = 3.8f,
                opacity = 0.76f,
                points = quadraticCurvePoints(0.70f, 0.47f, 0.63f, 0.41f, 0.58f, 0.42f, steps = 14, t0 = t0 + 660)
            ),
            CanvasStroke(
                id = "sc_p3_frond_r2",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF3E5945L,
                baseSize = 3.8f,
                opacity = 0.76f,
                points = quadraticCurvePoints(0.71f, 0.44f, 0.79f, 0.38f, 0.85f, 0.39f, steps = 14, t0 = t0 + 740)
            ),
            CanvasStroke(
                id = "sc_p3_frond_l3",
                tool = BrushTool.PENCIL.name,
                colorArgb = 0xFF3E5945L,
                baseSize = 3.4f,
                opacity = 0.74f,
                points = quadraticCurvePoints(0.72f, 0.36f, 0.67f, 0.31f, 0.63f, 0.32f, steps = 12, t0 = t0 + 820)
            ),
            // Crisp fountain-pen callout pointer from botanical plate to sketch
            CanvasStroke(
                id = "sc_p3_pointer",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF5D7A58L,
                baseSize = 3.0f,
                opacity = 0.85f,
                points = linePoints(0.46f, 0.48f, 0.54f, 0.46f, 10, t0 + 900)
            )
        )

        val notes = listOf(
            CanvasTextNote(
                id = "sc_p3_title",
                text = "植物标本 · Filicinae",
                x = 0.08f,
                y = 0.06f,
                colorArgb = 0xFF243328L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 24f
            ),
            CanvasTextNote(
                id = "sc_p3_meta",
                text = "SPECIMEN 92 · HAECKEL (1904)",
                x = 0.52f,
                y = 0.155f,
                colorArgb = 0xFF5D7062L,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 9.5f
            ),
            CanvasTextNote(
                id = "sc_p3_obs",
                text = "羽状叶脉呈放射对称，\n铅笔侧锋与浅苔绿水彩叠画。",
                x = 0.52f,
                y = 0.77f,
                colorArgb = 0xFF2F3E33L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 14.5f
            )
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF9F5ECL
        )
    }

    /**
     * Page 4: Architecture Sketch Study — Amalfi Dome photograph on Square Grid paper paired
     * with precision smart-shape fountain-pen elevation diagram and terracotta marker accents.
     */
    private fun buildArchitectureSketchSpread(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val photos = listOfNotNull(
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_AMALFI,
                id = "sc_p4_amalfi",
                cx = 0.30f, cy = 0.50f, widthNorm = 0.42f,
                rotationDeg = 0f, cropShape = "RECT"
            )
        )

        val strokes = mutableListOf<CanvasStroke>()

        // Baseline & elevation structural lines (multi-point solid smart-shape ink lines)
        strokes += CanvasStroke(
            id = "sc_p4_ground",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF25282CL,
            baseSize = 3.8f,
            isSmartShape = true,
            points = linePoints(0.56f, 0.70f, 0.91f, 0.70f, 16, t0)
        )
        strokes += CanvasStroke(
            id = "sc_p4_wall_l",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF25282CL,
            baseSize = 3.5f,
            isSmartShape = true,
            points = linePoints(0.64f, 0.70f, 0.64f, 0.48f, 12, t0 + 100)
        )
        strokes += CanvasStroke(
            id = "sc_p4_wall_r",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF25282CL,
            baseSize = 3.5f,
            isSmartShape = true,
            points = linePoints(0.84f, 0.70f, 0.84f, 0.48f, 12, t0 + 200)
        )
        strokes += CanvasStroke(
            id = "sc_p4_cornice",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF25282CL,
            baseSize = 3.5f,
            isSmartShape = true,
            points = linePoints(0.61f, 0.48f, 0.87f, 0.48f, 14, t0 + 300)
        )
        // Semicircular cupola dome arc
        strokes += CanvasStroke(
            id = "sc_p4_dome_arc",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF25282CL,
            baseSize = 3.8f,
            isSmartShape = true,
            points = arcPoints(0.74f, 0.48f, 0.10f, 0.15f, PI, 2.0 * PI, 28, t0 + 400)
        )
        // Cupola lantern spire
        strokes += CanvasStroke(
            id = "sc_p4_spire",
            tool = BrushTool.FOUNTAIN_PEN.name,
            colorArgb = 0xFF25282CL,
            baseSize = 3.2f,
            isSmartShape = true,
            points = linePoints(0.74f, 0.33f, 0.74f, 0.25f, 8, t0 + 620)
        )
        // Warm terracotta architectural marker highlight inside dome
        strokes += CanvasStroke(
            id = "sc_p4_dome_accent",
            tool = BrushTool.MARKER.name,
            colorArgb = 0xFFD06A42L,
            baseSize = 24f,
            opacity = 0.55f,
            points = linePoints(0.68f, 0.43f, 0.80f, 0.43f, 8, t0 + 700)
        )
        // Graphite shadow hatching under cornice
        strokes += CanvasStroke(
            id = "sc_p4_hatch",
            tool = BrushTool.PENCIL.name,
            colorArgb = 0xFF4B5560L,
            baseSize = 7.0f,
            opacity = 0.60f,
            points = linePoints(0.65f, 0.52f, 0.83f, 0.52f, 10, t0 + 780, tilt = 0.65f)
        )

        val notes = listOf(
            CanvasTextNote(
                id = "sc_p4_title",
                text = "Arch Study · 穹顶比例",
                x = 0.08f,
                y = 0.06f,
                colorArgb = 0xFF1A1E24L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 24f
            ),
            CanvasTextNote(
                id = "sc_p4_scale",
                text = "ELEVATION 1:100 · AMALFI",
                x = 0.56f,
                y = 0.16f,
                colorArgb = 0xFF5A626AL,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 9.5f
            ),
            CanvasTextNote(
                id = "sc_p4_note",
                text = "画完直线或圆弧停顿 0.4 秒，即可触发智能图形规整。",
                x = 0.08f,
                y = 0.855f,
                colorArgb = 0xFF3E444AL,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 15f
            )
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF7F5EFL
        )
    }

    /**
     * Page 5: Still Life & Watercolor Mixing Lab — Van Gogh's Sunflowers paired with luminous
     * wet-on-wet watercolor blooms, organic Fill shapes, and Smudge blending.
     */
    private fun buildWatercolorPaletteSpread(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val photos = listOfNotNull(
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_SUNFLOWERS,
                id = "sc_p5_sunflowers",
                cx = 0.29f, cy = 0.53f, widthNorm = 0.29f,
                rotationDeg = 1.6f, cropShape = "ROUNDED"
            )
        )

        val strokes = listOf(
            // Overlapping wet-on-wet watercolor pigment blooms
            CanvasStroke(
                id = "sc_p5_wc_gold",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFF2BE38L,
                baseSize = 78f,
                opacity = 0.72f,
                points = wavePoints(0.52f, 0.86f, 0.36f, 0.025f, 20, t0)
            ),
            CanvasStroke(
                id = "sc_p5_wc_ochre",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFD97828L,
                baseSize = 68f,
                opacity = 0.65f,
                points = wavePoints(0.55f, 0.88f, 0.48f, 0.030f, 20, t0 + 180)
            ),
            CanvasStroke(
                id = "sc_p5_wc_olive",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF5D7A48L,
                baseSize = 60f,
                opacity = 0.58f,
                points = wavePoints(0.54f, 0.84f, 0.60f, 0.022f, 18, t0 + 360)
            ),
            // Soft smudge blending stroke across gold & ochre boundary
            CanvasStroke(
                id = "sc_p5_smudge",
                tool = BrushTool.SMUDGE.name,
                colorArgb = 0xFFE8A430L,
                baseSize = 36f,
                opacity = 0.85f,
                points = listOf(
                    StrokePoint(0.58f, 0.41f, 0.7f, timestamp = t0 + 520),
                    StrokePoint(0.70f, 0.44f, 0.7f, timestamp = t0 + 560),
                    StrokePoint(0.82f, 0.42f, 0.7f, timestamp = t0 + 600)
                )
            ),
            // Organic Fill pigment drop accents
            CanvasStroke(
                id = "sc_p5_fill_dot1",
                tool = BrushTool.FILL.name,
                colorArgb = 0xFFE5A932L,
                baseSize = 4f,
                opacity = 0.88f,
                points = circlePoints(0.57f, 0.71f, 0.030f, 22, t0 + 660)
            ),
            CanvasStroke(
                id = "sc_p5_fill_dot2",
                tool = BrushTool.FILL.name,
                colorArgb = 0xFFC45C28L,
                baseSize = 4f,
                opacity = 0.88f,
                points = circlePoints(0.67f, 0.71f, 0.030f, 22, t0 + 720)
            ),
            CanvasStroke(
                id = "sc_p5_fill_dot3",
                tool = BrushTool.FILL.name,
                colorArgb = 0xFF4F6B42L,
                baseSize = 4f,
                opacity = 0.88f,
                points = circlePoints(0.77f, 0.71f, 0.030f, 22, t0 + 780)
            )
        )

        val notes = listOf(
            CanvasTextNote(
                id = "sc_p5_title",
                text = "Color Study · 暖黄水彩",
                x = 0.08f,
                y = 0.06f,
                colorArgb = 0xFF2B2216L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 24f
            ),
            CanvasTextNote(
                id = "sc_p5_recipe",
                text = "YELLOW  +  OCHRE  +  OLIVE",
                x = 0.52f,
                y = 0.16f,
                colorArgb = 0xFF7D6544L,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 9.5f
            ),
            CanvasTextNote(
                id = "sc_p5_tip",
                text = "湿画法水彩叠加产生边缘沉淀，\n轻扫涂抹棒即可自然晕开。",
                x = 0.50f,
                y = 0.79f,
                colorArgb = 0xFF463928L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 13.5f
            )
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFFCFAF4L
        )
    }

    /**
     * Page 6: Film & Storyboard Spread — Twilight Golden Gate & Burnt-Orange Sunset arranged
     * across Storyboard frames with amber marker highlights and camera direction arrows.
     */
    private fun buildFilmStoryboardSpread(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val photos = listOfNotNull(
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_SUNSET,
                id = "sc_p6_sunset",
                cx = 0.29f, cy = 0.34f, widthNorm = 0.38f,
                rotationDeg = 0f, cropShape = "RECT"
            ),
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_GOLDEN_GATE,
                id = "sc_p6_bridge",
                cx = 0.72f, cy = 0.62f, widthNorm = 0.38f,
                rotationDeg = 0f, cropShape = "RECT"
            )
        )

        val strokes = listOf(
            // Warm amber marker highlight bar
            CanvasStroke(
                id = "sc_p6_amber",
                tool = BrushTool.MARKER.name,
                colorArgb = 0xFFE58C3AL,
                baseSize = 22f,
                opacity = 0.52f,
                points = linePoints(0.54f, 0.25f, 0.85f, 0.25f, 10, t0)
            ),
            // Camera pan transition curve between Frame 1 and Frame 2
            CanvasStroke(
                id = "sc_p6_pan_arrow",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFFC45136L,
                baseSize = 4.2f,
                opacity = 0.90f,
                points = quadraticCurvePoints(0.49f, 0.41f, 0.56f, 0.48f, 0.51f, 0.56f, steps = 16, t0 = t0 + 120)
            ),
            // Subtle slate twilight watercolor accent
            CanvasStroke(
                id = "sc_p6_twilight",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF475C7AL,
                baseSize = 54f,
                opacity = 0.34f,
                points = wavePoints(0.10f, 0.44f, 0.72f, 0.016f, 16, t0 + 280)
            )
        )

        val notes = listOf(
            CanvasTextNote(
                id = "sc_p6_title",
                text = "Storyboard · 暮色分镜",
                x = 0.08f,
                y = 0.05f,
                colorArgb = 0xFF1F2228L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 23f
            ),
            CanvasTextNote(
                id = "sc_p6_scene1",
                text = "SCENE 01 · GOLDEN HOUR\n广角逆光剪影，镜头缓慢右移",
                x = 0.54f,
                y = 0.22f,
                colorArgb = 0xFF2E2A26L,
                fontStyle = NoteFontStyle.MONO.name,
                fontSizeSp = 10.5f
            ),
            CanvasTextNote(
                id = "sc_p6_scene2",
                text = "SCENE 02 · BLUE HOUR\n长曝光车灯划过海湾大桥，\n暖金倒影渐亮。",
                x = 0.09f,
                y = 0.65f,
                colorArgb = 0xFF2E3440L,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 14f
            )
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF5F2EBL
        )
    }

    /**
     * Page 7: Open Atelier Spread — Serene Monet Water Lilies oval medallion with generous
     * warm blank space inviting the user to draw immediately, plus concise Paper gesture tips.
     */
    private fun buildInteractiveAtelierSpread(
        assets: Map<String, ResolvedShowcaseAsset>,
        t0: Long
    ): PageContent {
        val photos = listOfNotNull(
            photoIfPresent(
                assets, ShowcaseAssetManager.KEY_WATER_LILIES,
                id = "sc_p7_medallion",
                cx = 0.76f, cy = 0.38f, widthNorm = 0.28f,
                rotationDeg = 0f, cropShape = "FREEHAND_OVAL"
            )
        )

        val strokes = listOf(
            // Soft lavender-blue & peach watercolor horizon ribbon
            CanvasStroke(
                id = "sc_p7_wash_1",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFF7B9EB8L,
                baseSize = 62f,
                opacity = 0.36f,
                points = wavePoints(0.09f, 0.52f, 0.36f, 0.022f, 18, t0)
            ),
            CanvasStroke(
                id = "sc_p7_wash_2",
                tool = BrushTool.WATERCOLOR.name,
                colorArgb = 0xFFE8B498L,
                baseSize = 54f,
                opacity = 0.38f,
                points = wavePoints(0.14f, 0.56f, 0.44f, 0.018f, 18, t0 + 180)
            ),
            // Delicate fountain-pen circle sketch around open studio area
            CanvasStroke(
                id = "sc_p7_ring",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF3E5C76L,
                baseSize = 3.8f,
                isSmartShape = true,
                points = circlePoints(0.24f, 0.40f, 0.068f, 36, t0 + 360)
            )
        )

        val notes = listOf(
            CanvasTextNote(
                id = "sc_p7_title",
                text = "Your Turn · 执笔启程",
                x = 0.09f,
                y = 0.08f,
                colorArgb = 0xFF1F1C19L,
                fontStyle = NoteFontStyle.SERIF.name,
                fontSizeSp = 26f
            ),
            CanvasTextNote(
                id = "sc_p7_tips",
                text = "• 双指轻点撤销 / 三指轻点重做\n• 双指画圈呼出 24 刻度时光倒流表盘\n• 点击照片可自由缩放、旋转或切换裁剪",
                x = 0.09f,
                y = 0.65f,
                colorArgb = 0xFF4A443EL,
                fontStyle = NoteFontStyle.HANDWRITING.name,
                fontSizeSp = 15f
            )
        )

        return PageContent(
            strokes = strokes,
            photos = photos,
            notes = notes,
            pageBackgroundArgb = 0xFFF8F3E8L
        )
    }

    private fun linePoints(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        steps: Int,
        t0: Long,
        pressure: Float = 0.65f,
        tilt: Float = 0f
    ): List<StrokePoint> {
        return (0..steps).map { i ->
            val t = i.toFloat() / steps.coerceAtLeast(1)
            StrokePoint(
                x = x0 + (x1 - x0) * t,
                y = y0 + (y1 - y0) * t,
                pressure = pressure,
                tilt = tilt,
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
        return (0..steps).map { i ->
            val t = i.toFloat() / steps.coerceAtLeast(1)
            val u = 1f - t
            val x = u * u * x0 + 2f * u * t * cx + t * t * x1
            val y = u * u * y0 + 2f * u * t * cy + t * t * y1
            val p = 0.52f + 0.26f * sin(t * PI).toFloat()
            StrokePoint(x = x, y = y, pressure = p, timestamp = t0 + i * 12L)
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
        return (0 until count).map { i ->
            val t = i.toFloat() / (count - 1).coerceAtLeast(1)
            val x = xStart + (xEnd - xStart) * t
            val y = yBase + sin(t * PI * 2.0).toFloat() * amplitude
            StrokePoint(x, y, 0.58f + 0.22f * sin(t * PI).toFloat(), 0f, 0f, t0 + i * 16L)
        }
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
                y = cy + sin(angle).toFloat() * r * 0.85f,
                pressure = 0.62f,
                timestamp = t0 + i * 12L
            )
        }
    }

    private fun arcPoints(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        startRad: Double,
        endRad: Double,
        steps: Int,
        t0: Long
    ): List<StrokePoint> {
        return (0..steps).map { i ->
            val t = i.toDouble() / steps
            val angle = startRad + (endRad - startRad) * t
            StrokePoint(
                x = cx + cos(angle).toFloat() * rx,
                y = cy + sin(angle).toFloat() * ry,
                pressure = 0.65f,
                timestamp = t0 + i * 10L
            )
        }
    }
}
