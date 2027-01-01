package com.example.data.model

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.example.R
import com.squareup.moshi.JsonClass

/**
 * Core expressive drawing tools modeled after Paper by FiftyThree / WeTransfer.
 */
enum class BrushTool(
    val displayName: String,
    val shortHint: String,
    val defaultSize: Float
) {
    FOUNTAIN_PEN("钢笔", "速度压感笔锋 · 丝滑防抖", 5.5f),
    PENCIL("铅笔", "纸纹颗粒 · 倾斜侧锋阴影", 6.0f),
    MARKER("马克笔", "扁平斜切 · 半透明叠色", 22.0f),
    WATERCOLOR("水彩笔", "湿画法晕染 · 边缘色素沉淀", 34.0f),
    FILL("填色", "一笔画轮廓 · 自动填充色块", 4.0f),
    CUT_LASSO("套索剪刀", "圈选局部 · 自由移动缩放复制", 3.0f),
    ERASER("橡皮擦", "压感控粗细 · 洁净不伤纸纹", 26.0f),
    SMUDGE("涂抹棒", "轻揉过渡 · 柔和边缘混色", 28.0f),
    ROLLER("纹理滚轮", "无缝质感纹理 · 一笔滚涂底纹", 32.0f),
    SPOTLIGHT("聚光标注", "压暗背景 · 局部聚焦高亮标注", 36.0f)
}

enum class EraserSoftness(val label: String) {
    SOFT("柔边橡皮"),
    HARD("硬边橡皮")
}

enum class SpotlightMode(val id: String) {
    HIGHLIGHT("highlight"),
    RESTORE_DIM("restore_dim");

    companion object {
        val DEFAULT: SpotlightMode = HIGHLIGHT
    }
}

enum class PaperTemplate(val label: String, val description: String) {
    PURE_WHITE("纯白素描纸", "经典冷压水彩素描白纸"),
    CREAM_JOURNAL("米黄手帐纸", "温润护眼手帐道林纸"),
    DOT_GRID("细点阵", "5mm 柔和点阵排版辅助"),
    SQUARE_GRID("方格", "建筑草图精密网格"),
    RULED_LINES("横线", "极简横线随笔书写"),
    STORYBOARD("电影分镜框", "16:9 双行分镜创作模板"),
    ISOMETRIC("等距网格", "30° 等距三角与轴测绘图网格"),
    PLANNER("日程规划", "极简日期栏、待办与时间轴分栏");

    companion object {
        fun fromNameOrDefault(
            raw: String?,
            default: PaperTemplate = PURE_WHITE
        ): PaperTemplate {
            if (raw.isNullOrBlank()) return default
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: default
        }
    }
}

enum class StylusPreset(
    val label: String,
    val gamma: Float,
    val minPressure: Float,
    val tiltBoost: Float
) {
    STANDARD("标准压感", 1.0f, 0.12f, 1.0f),
    SAMSUNG_SPEN("三星 S-Pen", 0.85f, 0.08f, 1.15f),
    XIAOMI_STYLUS("小米灵感触控笔", 1.1f, 0.14f, 1.05f),
    HUAWEI_MPENCIL("华为 M-Pencil", 0.92f, 0.10f, 1.1f),
    OPPO_ONEPLUS_VIVO("OPPO / 一加 / vivo / 联想", 1.05f, 0.12f, 1.0f)
}

enum class NoteFontStyle(val label: String) {
    HANDWRITING("手写体"),
    SERIF("典雅衬线"),
    SANS("极简无衬线"),
    MONO("等宽手打")
}

enum class NoteBlockStyle(val label: String) {
    BODY("正文"),
    HEADING("标题"),
    BULLET("项目符号"),
    CHECKLIST("清单")
}

data class ChecklistLineItem(
    val lineIndex: Int,
    val text: String,
    val checked: Boolean
)

data class BulletLineItem(
    val lineIndex: Int,
    val text: String
)

data class ParsedNoteLine(
    val lineIndex: Int,
    val style: NoteBlockStyle,
    val text: String,
    val checked: Boolean = false
)

/**
 * Shared Paper 3.0 text note formatting & checklist helper guaranteeing 1:1 WYSIWYG parity
 * across 2D Canvas, 3D book offscreen textures, and ExportEngine PNG/JPG/PDF rendering.
 */
object PaperNoteFormatter {
    private val headingPrefixRegex = Regex("^\\s*#(?:\\s+(.*)|\\s+)$")
    private val checkedPrefixRegex = Regex("^\\s*(?:[-*•·●▪◦]\\s*)?\\[[xX✓✔]\\]\\s*(.*)$")
    private val uncheckedPrefixRegex = Regex("^\\s*(?:[-*•·●▪◦]\\s*)?\\[\\s?\\]\\s*(.*)$")
    private val bulletPrefixRegex = Regex("^\\s*(?:[•·●▪◦]|[-*])\\s+(.*)$")

    fun resolveBlockStyle(raw: String?): NoteBlockStyle {
        return NoteBlockStyle.entries.firstOrNull { it.name == raw } ?: NoteBlockStyle.BODY
    }

    fun cycleBlockStyle(current: NoteBlockStyle, forward: Boolean = true): NoteBlockStyle {
        val styles = NoteBlockStyle.entries
        val idx = styles.indexOf(current).coerceAtLeast(0)
        val delta = if (forward) 1 else -1
        val nextIdx = (idx + delta + styles.size) % styles.size
        return styles[nextIdx]
    }

    fun effectiveFontSizeSp(baseFontSizeSp: Float, blockStyle: NoteBlockStyle): Float {
        return when (blockStyle) {
            NoteBlockStyle.HEADING -> (baseFontSizeSp * 1.38f).coerceIn(26f, 48f)
            NoteBlockStyle.BODY, NoteBlockStyle.BULLET, NoteBlockStyle.CHECKLIST -> baseFontSizeSp.coerceIn(12f, 40f)
        }
    }

    fun isBold(blockStyle: NoteBlockStyle): Boolean = blockStyle == NoteBlockStyle.HEADING

    private fun stripLinePrefix(line: String): String {
        checkedPrefixRegex.matchEntire(line)?.let { return it.groupValues[1] }
        uncheckedPrefixRegex.matchEntire(line)?.let { return it.groupValues[1] }
        headingPrefixRegex.matchEntire(line)?.let { return it.groupValues[1] }
        bulletPrefixRegex.matchEntire(line)?.let { return it.groupValues[1] }
        return line
    }

    fun stripPrefix(line: String): String = stripLinePrefix(line)

    /**
     * Detects whether a single raw line carries an explicit per-line style prefix
     * (`# `, `• `, `- [ ] `, `- [x] `). Returns null for unprefixed plain text lines.
     */
    fun detectExplicitLineStyle(rawLine: String): Pair<NoteBlockStyle, Boolean>? {
        if (checkedPrefixRegex.matches(rawLine)) return NoteBlockStyle.CHECKLIST to true
        if (uncheckedPrefixRegex.matches(rawLine)) return NoteBlockStyle.CHECKLIST to false
        if (headingPrefixRegex.matches(rawLine)) return NoteBlockStyle.HEADING to false
        if (bulletPrefixRegex.matches(rawLine)) return NoteBlockStyle.BULLET to false
        return null
    }

    fun hasExplicitLinePrefix(text: String): Boolean {
        if (text.isEmpty()) return false
        return text.split("\n").any { detectExplicitLineStyle(it) != null }
    }

    fun formatLineWithStyle(
        content: String,
        style: NoteBlockStyle,
        checked: Boolean = false
    ): String {
        val clean = stripLinePrefix(content)
        return when (style) {
            NoteBlockStyle.HEADING -> "# $clean"
            NoteBlockStyle.BULLET -> "• $clean"
            NoteBlockStyle.CHECKLIST -> if (checked) "- [x] $clean" else "- [ ] $clean"
            NoteBlockStyle.BODY -> clean
        }
    }

    /**
     * Parses a note's text into per-line structured items (`# ` heading, `• ` bullet,
     * `- [ ] ` / `- [x] ` checklist, or plain body).
     * For backward compatibility with legacy notes that relied solely on card-level [fallbackBlockStyle]
     * without line prefixes, unprefixed non-blank lines inherit [fallbackBlockStyle] when it is not BODY.
     */
    fun parseLines(
        text: String,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY,
        skipBlankLines: Boolean = true
    ): List<ParsedNoteLine> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split("\n")
        val parsed = mutableListOf<ParsedNoteLine>()
        lines.forEachIndexed { idx, rawLine ->
            val explicit = detectExplicitLineStyle(rawLine)
            if (explicit != null) {
                val (style, checked) = explicit
                val content = stripLinePrefix(rawLine)
                if (skipBlankLines && content.isBlank() && rawLine.isBlank()) return@forEachIndexed
                parsed.add(
                    ParsedNoteLine(
                        lineIndex = idx,
                        style = style,
                        text = content,
                        checked = checked
                    )
                )
            } else {
                if (skipBlankLines && rawLine.isBlank()) return@forEachIndexed
                val effectiveStyle = if (rawLine.isBlank()) {
                    NoteBlockStyle.BODY
                } else {
                    fallbackBlockStyle
                }
                val content = when (effectiveStyle) {
                    NoteBlockStyle.CHECKLIST, NoteBlockStyle.BULLET -> rawLine.trim()
                    NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> rawLine
                }
                parsed.add(
                    ParsedNoteLine(
                        lineIndex = idx,
                        style = effectiveStyle,
                        text = content,
                        checked = false
                    )
                )
            }
        }
        return parsed
    }

    /**
     * Cycles only the line at [lineIndex] to the next/previous [NoteBlockStyle], leaving all other
     * lines untouched. If the note was stored in legacy card-level [fallbackBlockStyle] without
     * explicit prefixes, sibling non-blank lines are materialized with their explicit prefixes so
     * their visual styling is preserved when the note becomes mixed.
     */
    fun cycleLineBlockStyle(
        text: String,
        lineIndex: Int,
        forward: Boolean = true,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY
    ): String {
        val lines = text.split("\n").toMutableList()
        if (lineIndex !in lines.indices) return text

        if (fallbackBlockStyle != NoteBlockStyle.BODY) {
            for (i in lines.indices) {
                if (i == lineIndex) continue
                val raw = lines[i]
                if (raw.isNotBlank() && detectExplicitLineStyle(raw) == null) {
                    lines[i] = formatLineWithStyle(raw, fallbackBlockStyle, checked = false)
                }
            }
        }

        val targetRaw = lines[lineIndex]
        val explicit = detectExplicitLineStyle(targetRaw)
        val currentStyle = explicit?.first
            ?: if (targetRaw.isBlank()) NoteBlockStyle.BODY else fallbackBlockStyle
        val nextStyle = cycleBlockStyle(currentStyle, forward)
        val cleanContent = stripLinePrefix(targetRaw)
        lines[lineIndex] = formatLineWithStyle(cleanContent, nextStyle, checked = false)
        return lines.joinToString("\n")
    }

    /**
     * Resolves the card-level summary [NoteBlockStyle] for persistence compatibility:
     * returns the shared style when all non-blank lines have the same style, or [NoteBlockStyle.BODY]
     * when the note contains mixed per-line styles.
     */
    fun resolveNoteSummaryBlockStyle(
        text: String,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY
    ): NoteBlockStyle {
        val parsed = parseLines(text, fallbackBlockStyle, skipBlankLines = true)
        if (parsed.isEmpty()) return fallbackBlockStyle
        val firstStyle = parsed.first().style
        return if (parsed.all { it.style == firstStyle }) firstStyle else NoteBlockStyle.BODY
    }

    fun parseChecklistItems(text: String): List<ChecklistLineItem> {
        if (text.isBlank()) return emptyList()
        val lines = text.split("\n")
        val items = mutableListOf<ChecklistLineItem>()
        lines.forEachIndexed { idx, rawLine ->
            if (rawLine.isBlank()) return@forEachIndexed
            val checkedMatch = checkedPrefixRegex.matchEntire(rawLine)
            if (checkedMatch != null) {
                items.add(ChecklistLineItem(idx, checkedMatch.groupValues[1], checked = true))
                return@forEachIndexed
            }
            val uncheckedMatch = uncheckedPrefixRegex.matchEntire(rawLine)
            if (uncheckedMatch != null) {
                items.add(ChecklistLineItem(idx, uncheckedMatch.groupValues[1], checked = false))
                return@forEachIndexed
            }
            val bulletMatch = bulletPrefixRegex.matchEntire(rawLine)
            if (bulletMatch != null) {
                items.add(ChecklistLineItem(idx, bulletMatch.groupValues[1].trim(), checked = false))
                return@forEachIndexed
            }
            items.add(ChecklistLineItem(idx, rawLine.trim(), checked = false))
        }
        return items
    }

    fun parseBulletItems(text: String): List<BulletLineItem> {
        if (text.isBlank()) return emptyList()
        val lines = text.split("\n")
        val items = mutableListOf<BulletLineItem>()
        lines.forEachIndexed { idx, rawLine ->
            if (rawLine.isBlank()) return@forEachIndexed
            val cleaned = stripLinePrefix(rawLine).trim()
            items.add(BulletLineItem(idx, cleaned))
        }
        return items
    }

    fun toggleChecklistItem(text: String, targetLineIndex: Int): String {
        val lines = text.split("\n").toMutableList()
        if (targetLineIndex !in lines.indices) return text
        val line = lines[targetLineIndex]
        val checkedMatch = checkedPrefixRegex.matchEntire(line)
        if (checkedMatch != null) {
            lines[targetLineIndex] = "- [ ] ${checkedMatch.groupValues[1]}"
            return lines.joinToString("\n")
        }
        val uncheckedMatch = uncheckedPrefixRegex.matchEntire(line)
        if (uncheckedMatch != null) {
            lines[targetLineIndex] = "- [x] ${uncheckedMatch.groupValues[1]}"
            return lines.joinToString("\n")
        }
        lines[targetLineIndex] = "- [x] ${stripLinePrefix(line).trim()}"
        return lines.joinToString("\n")
    }

    fun convertTextForBlockStyle(text: String, targetStyle: NoteBlockStyle): String {
        if (text.isBlank()) return text
        val lines = text.split("\n")
        return when (targetStyle) {
            NoteBlockStyle.CHECKLIST -> lines.joinToString("\n") { line ->
                if (line.isBlank()) {
                    line
                } else if (checkedPrefixRegex.matches(line) || uncheckedPrefixRegex.matches(line)) {
                    line
                } else {
                    "- [ ] ${stripLinePrefix(line).trim()}"
                }
            }
            NoteBlockStyle.BULLET -> lines.joinToString("\n") { line ->
                if (line.isBlank()) {
                    line
                } else {
                    "• ${stripLinePrefix(line).trim()}"
                }
            }
            NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> lines.joinToString("\n") { line ->
                stripLinePrefix(line)
            }
        }
    }
}

@JsonClass(generateAdapter = true)
data class StrokePoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 0.5f,
    val tilt: Float = 0f,
    val orientation: Float = 0f,
    val timestamp: Long = 0L
)

@JsonClass(generateAdapter = true)
data class CanvasStroke(
    val id: String,
    val tool: String,
    val colorArgb: Long,
    val baseSize: Float,
    val opacity: Float = 1f,
    val isSoftEraser: Boolean = true,
    val isSmartShape: Boolean = false,
    val points: List<StrokePoint>,
    val patternId: String? = null,
    val spotlightEraseMask: Boolean = false
)

@JsonClass(generateAdapter = true)
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

@JsonClass(generateAdapter = true)
data class CollagePhotoItem(
    val id: String,
    val filePath: String,
    val centerX: Float,
    val centerY: Float,
    val widthNorm: Float = 0.38f,
    val aspectRatio: Float = 1.0f,
    val rotationDeg: Float = 0f,
    val cropShape: String = "RECT",
    val cropPolygon: List<NormalizedPoint>? = null,
    val borderStyle: String = "NONE",
    val preservePolygonInactive: Boolean = false,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val cutoutHoles: List<List<NormalizedPoint>> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CanvasTextNote(
    val id: String,
    val text: String,
    val x: Float,
    val y: Float,
    val colorArgb: Long = 0xFF1F1C19L,
    val fontStyle: String = NoteFontStyle.HANDWRITING.name,
    val fontSizeSp: Float = 22f,
    val backgroundTintArgb: Long = 0x00000000L,
    val blockStyle: String = NoteBlockStyle.BODY.name
)

/**
 * Shared validation and fallback rules for recorded drawing canvas aspect ratios (width / height).
 * Ensures legacy pages without a recorded ratio and any invalid/out-of-range values safely
 * fall back to the classic 3:4 (0.75) portrait proportion.
 */
object CanvasAspectRatioSpec {
    const val DEFAULT_ASPECT_RATIO: Float = 0.75f
    const val MIN_ASPECT_RATIO: Float = 0.35f
    const val MAX_ASPECT_RATIO: Float = 2.8f

    fun isValid(ratio: Float?): Boolean =
        ratio != null && ratio.isFinite() && ratio in MIN_ASPECT_RATIO..MAX_ASPECT_RATIO

    fun sanitizeOrNull(ratio: Float?): Float? =
        if (isValid(ratio)) ratio else null

    fun resolveOrDefault(ratio: Float?): Float =
        sanitizeOrNull(ratio) ?: DEFAULT_ASPECT_RATIO

    fun computeFromSize(width: Int, height: Int): Float? {
        if (width <= 0 || height <= 0) return null
        return sanitizeOrNull(width.toFloat() / height.toFloat())
    }
}

@JsonClass(generateAdapter = true)
data class PageContent(
    val strokes: List<CanvasStroke> = emptyList(),
    val photos: List<CollagePhotoItem> = emptyList(),
    val notes: List<CanvasTextNote> = emptyList(),
    val pageBackgroundArgb: Long? = null, // Optional custom rainbow page background tint
    val canvasAspectRatio: Float? = null // Optional recorded drawing canvas width/height ratio
) {
    val hasVisualContent: Boolean
        get() = strokes.isNotEmpty() || photos.isNotEmpty() || notes.isNotEmpty()
}

/**
 * Curated rainbow page tint presets matching the video's colorful spread deck.
 */
object PageTintCatalog {
    val swatches: List<Pair<Long?, String>> = listOf(
        null to "默认纸色",
        0xFFFAF5EAL to "暖米白",
        0xFFC9262FL to "苹果红",
        0xFF28A994L to "松石绿",
        0xFFA282D8L to "藕荷紫",
        0xFFFCE6D4L to "蜜桃粉",
        0xFF4783C9L to "海盐蓝",
        0xFFFDF5CBL to "奶油黄",
        0xFFF38C20L to "落日橘",
        0xFFF4B19EL to "珊瑚杏"
    )
}

enum class CoverArtType {
    VIDEO_2025_APPLE,
    VIDEO_2024_MEADOW,
    VIDEO_2023_DIARY,
    VIDEO_2022_TIGER,
    VIDEO_2021_MINIMAL,
    DRAWABLE,
    SOLID_CLOTH,
    LINEN_STRIPE,
    BOTANICAL_MINIMAL,
    ARCH_MINIMAL;

    val isProceduralCloth: Boolean
        get() = this == SOLID_CLOTH ||
            this == LINEN_STRIPE ||
            this == BOTANICAL_MINIMAL ||
            this == ARCH_MINIMAL

    val supportsCoverTitleToggle: Boolean
        get() = isProceduralCloth ||
            this == VIDEO_2023_DIARY ||
            this == VIDEO_2022_TIGER
}

data class BuiltInCover(
    val id: String,
    val title: String,
    val type: CoverArtType,
    val primaryColor: Color,
    val secondaryColor: Color,
    val accentColor: Color,
    val spineColor: Color,
    val lightText: Boolean,
    @DrawableRes val drawableRes: Int? = null
) {
    val isProceduralCloth: Boolean
        get() = type.isProceduralCloth

    val supportsCoverTitleToggle: Boolean
        get() = type.supportsCoverTitleToggle
}

/**
 * Curated bookbinding cloth spine color swatches for manual override in Cover Studio.
 */
object CoverSpineColorCatalog {
    val curatedSpineColorsArgb: List<Long> = listOf(
        0xFF232220L, // Charcoal cloth
        0xFF2B4338L, // Deep forest cloth
        0xFF2E4057L, // Navy indigo cloth
        0xFF6B2D2CL, // Burgundy cloth
        0xFF5C4033L, // Espresso brown cloth
        0xFF8C6239L, // Warm camel cloth
        0xFF6C6A64L  // Linen slate cloth
    )
}

object CoverCatalog {
    val builtInCovers: List<BuiltInCover> = listOf(
        BuiltInCover(
            id = "showcase_atelier",
            title = "2026 暮光山谷",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFFDDE3EA),
            secondaryColor = Color(0xFFE8BDA8),
            accentColor = Color(0xFF4F6B7E),
            spineColor = Color(0xFF4F6B7E),
            lightText = false,
            drawableRes = R.drawable.img_cover_showcase_atelier
        ),
        BuiltInCover(
            id = "cover_french_atelier",
            title = "法式玫瑰花束",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFF3A3033),
            secondaryColor = Color(0xFFD8A49B),
            accentColor = Color(0xFFF3E4DB),
            spineColor = Color(0xFF8C5A58),
            lightText = true,
            drawableRes = R.drawable.img_cover_french_atelier
        ),
        BuiltInCover(
            id = "cover_city_wander",
            title = "南欧海岸漫游",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFF3B5F7A),
            secondaryColor = Color(0xFFD99A73),
            accentColor = Color(0xFFF5EBDC),
            spineColor = Color(0xFF3B5F7A),
            lightText = true,
            drawableRes = R.drawable.img_cover_city_wander
        ),
        BuiltInCover(
            id = "cover_botanical_herbarium",
            title = "森野冷杉绿植",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFF21382D),
            secondaryColor = Color(0xFF476B58),
            accentColor = Color(0xFFE3ECE5),
            spineColor = Color(0xFF2F4D3E),
            lightText = true,
            drawableRes = R.drawable.img_cover_botanical_herbarium
        ),
        BuiltInCover(
            id = "cover_film_daily",
            title = "胶片手冲时光",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFF3B2D25),
            secondaryColor = Color(0xFF8F6B54),
            accentColor = Color(0xFFF3E8DC),
            spineColor = Color(0xFF5E4639),
            lightText = true,
            drawableRes = R.drawable.img_cover_film_daily
        ),
        BuiltInCover(
            id = "art_botanical",
            title = "粉雾陶盆仙人掌",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFFF4E2E4),
            secondaryColor = Color(0xFFD89682),
            accentColor = Color(0xFF3E6860),
            spineColor = Color(0xFFD89682),
            lightText = false,
            drawableRes = R.drawable.img_cover_botanical_1798276204246
        ),
        BuiltInCover(
            id = "art_ocean",
            title = "海盐晨光海岸",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFFDDE8EC),
            secondaryColor = Color(0xFF5A8FA3),
            accentColor = Color(0xFFE6C8A8),
            spineColor = Color(0xFF5A8FA3),
            lightText = false,
            drawableRes = R.drawable.img_cover_ocean_1798276206441
        ),
        BuiltInCover(
            id = "art_terracotta",
            title = "摩洛哥赤陶拱门",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFFD6B999),
            secondaryColor = Color(0xFFB37C56),
            accentColor = Color(0xFF536C85),
            spineColor = Color(0xFFB37C56),
            lightText = false,
            drawableRes = R.drawable.img_cover_terracotta_1798276204472
        ),
        BuiltInCover(
            id = "art_twilight",
            title = "橘子海落日湖畔",
            type = CoverArtType.DRAWABLE,
            primaryColor = Color(0xFFD97C3E),
            secondaryColor = Color(0xFF454E6B),
            accentColor = Color(0xFFF9E4C4),
            spineColor = Color(0xFFC96D3B),
            lightText = true,
            drawableRes = R.drawable.img_cover_twilight_1798276208064
        ),
        BuiltInCover(
            id = "cloth_espresso",
            title = "意式浓咖皮纹",
            type = CoverArtType.SOLID_CLOTH,
            primaryColor = Color(0xFF2B241F),
            secondaryColor = Color(0xFF3D332C),
            accentColor = Color(0xFFD2A85A),
            spineColor = Color(0xFFEAE5DC),
            lightText = true
        ),
        BuiltInCover(
            id = "cloth_sage",
            title = "苔藓亚麻布",
            type = CoverArtType.LINEN_STRIPE,
            primaryColor = Color(0xFF627968),
            secondaryColor = Color(0xFF536959),
            accentColor = Color(0xFFE9EFE8),
            spineColor = Color(0xFFEDEAE3),
            lightText = true
        ),
        BuiltInCover(
            id = "cloth_terracotta",
            title = "京都柿红布面",
            type = CoverArtType.SOLID_CLOTH,
            primaryColor = Color(0xFFB8543B),
            secondaryColor = Color(0xFF9F442E),
            accentColor = Color(0xFFF9E5D8),
            spineColor = Color(0xFFF2EAE2),
            lightText = true
        ),
        BuiltInCover(
            id = "cloth_indigo",
            title = "京都蓝染精装",
            type = CoverArtType.LINEN_STRIPE,
            primaryColor = Color(0xFF273B54),
            secondaryColor = Color(0xFF1F3045),
            accentColor = Color(0xFFD4B26A),
            spineColor = Color(0xFFEBE9E4),
            lightText = true
        ),
        BuiltInCover(
            id = "cloth_oat",
            title = "燕麦绵纸烫金",
            type = CoverArtType.ARCH_MINIMAL,
            primaryColor = Color(0xFFE8DFD1),
            secondaryColor = Color(0xFFD7C8B3),
            accentColor = Color(0xFF9E7B42),
            spineColor = Color(0xFFF3EFE8),
            lightText = false
        ),
        BuiltInCover(
            id = "cloth_rose",
            title = "干枯玫瑰绢布",
            type = CoverArtType.BOTANICAL_MINIMAL,
            primaryColor = Color(0xFFC59693),
            secondaryColor = Color(0xFFB3827F),
            accentColor = Color(0xFFFCF3F2),
            spineColor = Color(0xFFF4EFEA),
            lightText = true
        ),
        BuiltInCover(
            id = "cloth_ochre",
            title = "暖姜黄手账本",
            type = CoverArtType.ARCH_MINIMAL,
            primaryColor = Color(0xFFD39C49),
            secondaryColor = Color(0xFFBC8534),
            accentColor = Color(0xFF2B2219),
            spineColor = Color(0xFFF4EFE4),
            lightText = false
        ),
        BuiltInCover(
            id = "cloth_slate",
            title = "雾霾灰蓝石纹",
            type = CoverArtType.BOTANICAL_MINIMAL,
            primaryColor = Color(0xFF6B7D8C),
            secondaryColor = Color(0xFF586A79),
            accentColor = Color(0xFFF0F4F7),
            spineColor = Color(0xFFEDEBE6),
            lightText = true
        )
    )

    fun findById(id: String): BuiltInCover =
        builtInCovers.firstOrNull { it.id == id } ?: builtInCovers.first()
}

data class ColorPaletteGroup(
    val id: String,
    val name: String,
    val colors: List<Long>
)

object PaletteCatalog {
    val curatedGroups: List<ColorPaletteGroup> = listOf(
        ColorPaletteGroup(
            id = "morandi",
            name = "莫兰迪柔雾",
            colors = listOf(
                0xFF2C2A29L,
                0xFF8C7A6BL,
                0xFFC49A8EL,
                0xFFD9B99BL,
                0xFF97A99BL,
                0xFF7E96A8L,
                0xFF9B8FA6L,
                0xFFF2ECE4L
            )
        ),
        ColorPaletteGroup(
            id = "japanese",
            name = "日系手帐",
            colors = listOf(
                0xFF1E2226L,
                0xFFD45D44L,
                0xFFE6A74FL,
                0xFF688E6CL,
                0xFF426A8CL,
                0xFFE399A2L,
                0xFF946E53L,
                0xFFF5E6C8L
            )
        ),
        ColorPaletteGroup(
            id = "film",
            name = "复古胶片",
            colors = listOf(
                0xFF1F2421L,
                0xFF9E3B33L,
                0xFFC98A3EL,
                0xFF4E6B5EL,
                0xFF39506BL,
                0xFF7B5E68L,
                0xFFD8B894L,
                0xFFEFE6D5L
            )
        ),
        ColorPaletteGroup(
            id = "ukiyoe",
            name = "浮世绘水彩",
            colors = listOf(
                0xFF1B2B40L,
                0xFF3A6B8CL,
                0xFF72A4A6L,
                0xFFC94A38L,
                0xFFE3A656L,
                0xFF5D7A58L,
                0xFFD7A896L,
                0xFFF4EAD8L
            )
        ),
        ColorPaletteGroup(
            id = "bauhaus",
            name = "极简建筑",
            colors = listOf(
                0xFF171717L,
                0xFF5A5A5AL,
                0xFFD63E2FL,
                0xFFE8B429L,
                0xFF2257A0L,
                0xFF2D7D5FL,
                0xFFD97236L,
                0xFFFFFFFFL
            )
        ),
        ColorPaletteGroup(
            id = "botanical",
            name = "森林植物",
            colors = listOf(
                0xFF263329L,
                0xFF4C6B4FL,
                0xFF839E74L,
                0xFFB9C49BL,
                0xFF825B41L,
                0xFFC77D58L,
                0xFFD9B36CL,
                0xFFF1EBDDL
            )
        )
    )
}
