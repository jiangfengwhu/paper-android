package com.example.data.model

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Unified WYSIWYG layout geometry specification for Paper 3.0 text notes, shared across:
 * 1. Live canvas floating display ([com.example.ui.canvas.FloatingTextNoteItem])
 * 2. In-place canvas editor ([com.example.ui.canvas.InlineCanvasTextNoteEditor])
 * 3. Offscreen PNG/JPG/PDF export & 3D page thumbnail rendering ([com.example.engine.ExportEngine])
 */
data class NoteLayoutMetrics(
    val blockStyle: NoteBlockStyle,
    val scale: Float,
    val effectiveFontSizePx: Float,
    val padXPx: Float,
    val padYPx: Float,
    val cornerRadiusPx: Float,
    val rightMarginPx: Float,
    val defaultWidthRatio: Float,
    val minWrapWidthPx: Int,
    val checklistCircleRadiusPx: Float,
    val checklistCircleDiameterPx: Float,
    val checklistCircleStrokeWidthPx: Float,
    val checklistLeadingWidthPx: Float,
    val checklistPrefixGapPx: Float,
    val checklistRowSpacingPx: Float,
    val bulletDotRadiusPx: Float,
    val bulletDotDiameterPx: Float,
    val bulletLeadingWidthPx: Float,
    val bulletPrefixGapPx: Float,
    val bulletRowSpacingPx: Float,
    val leadingDecorationWidthPx: Float,
    val rowSpacingPx: Float,
    val indicatorTopOffsetPx: Float,
    val composeLineHeightMultiplier: Float,
    val staticLayoutLineSpacingAddPx: Float,
    val staticLayoutLineSpacingMult: Float,
    val maxTextWidthPx: Int,
    val effectiveMaxBoxWidthPx: Float
)

object PaperNoteLayoutSpec {
    const val REFERENCE_CANVAS_WIDTH = 390f
    const val BOX_PAD_X_UNITS = 8f
    const val BOX_PAD_Y_UNITS = 5f
    const val BOX_CORNER_RADIUS_UNITS = 10f
    const val CHECKED_TEXT_COLOR_ARGB = 0xFF8E8A84.toInt()
    const val CHECKED_TEXT_COLOR_DARK_SURFACE_ARGB = 0xFFD6D2CA.toInt()
    const val READABLE_INK_LUMA_DIFF_THRESHOLD = 0.38f
    const val HIGH_CONTRAST_LIGHT_INK_ARGB = 0xFFFFFFFFL
    const val HIGH_CONTRAST_CHARCOAL_INK_ARGB = 0xFF1E1E22L
    private const val DARK_SURFACE_INK_FALLBACK_LUMA_THRESHOLD = 0.55f
    private const val CHECKED_TEXT_COLOR_SOFT_IVORY_ARGB = 0xFFF2EFEA.toInt()
    private const val CHECKED_TEXT_COLOR_SOFT_CHARCOAL_ARGB = 0xFF2B2825.toInt()
    private const val LIGHT_SURFACE_LUMA_THRESHOLD = 0.62f
    private const val MIN_DARK_SURFACE_CHECKED_CONTRAST = 4.5

    const val CHECKLIST_BULLET_WIDTH_RATIO = 0.72f
    const val BODY_HEADING_WIDTH_RATIO = 0.76f

    const val CHECKLIST_BULLET_MIN_WRAP_PX = 80
    const val BODY_HEADING_MIN_WRAP_PX = 100

    const val CHECKLIST_ROW_SPACING_UNITS = 6f
    const val BULLET_ROW_SPACING_UNITS = 5f
    const val HEADING_ROW_SPACING_UNITS = 4f
    const val BODY_ROW_SPACING_UNITS = 2f
    const val BLANK_LINE_ROW_SPACING_UNITS = 2f

    /**
     * Invisible escape prefix prepended only when serializing a [NoteBlockStyle.BODY] line whose
     * literal text starts with a reserved syntax prefix (`# `, `- [ ] `, `• `, etc.) or with this
     * escape marker itself. Prevents style mis-detection and prefix loss on re-parse while keeping
     * normal body lines and historical plain-text notes 100% free of extra characters.
     */
    const val LITERAL_BODY_ESCAPE_PREFIX = "\u200B"

    /**
     * Single source of truth for per-line trailing vertical spacing (in pixels) shared across
     * inline editor, floating canvas note, loupe renderer, and export engine.
     */
    fun rowSpacingAfterPx(
        style: NoteBlockStyle,
        scale: Float,
        isBlankLine: Boolean = false,
        isLastLine: Boolean = false
    ): Float {
        if (isLastLine) return 0f
        val safeScale = if (scale.isFinite() && scale > 0f) scale else 1f
        val units = if (isBlankLine) {
            BLANK_LINE_ROW_SPACING_UNITS
        } else {
            when (style) {
                NoteBlockStyle.CHECKLIST -> CHECKLIST_ROW_SPACING_UNITS
                NoteBlockStyle.BULLET -> BULLET_ROW_SPACING_UNITS
                NoteBlockStyle.HEADING -> HEADING_ROW_SPACING_UNITS
                NoteBlockStyle.BODY -> BODY_ROW_SPACING_UNITS
            }
        }
        return units * safeScale
    }

    /**
     * Unified fixed placeholder height (in pixels) for an empty paragraph-separator line,
     * shared across floating display, inline editor, loupe, and export.
     */
    fun computeBlankLineHeightPx(
        baseFontSizeSp: Float,
        canvasWidthPx: Float
    ): Float {
        val scale = computeCanvasScale(canvasWidthPx)
        val bodyFontSizePx = PaperNoteFormatter.effectiveFontSizeSp(baseFontSizeSp, NoteBlockStyle.BODY) * scale
        return bodyFontSizePx * composeLineHeightMultiplier(NoteBlockStyle.BODY)
    }

    fun isBlankLine(line: ParsedNoteLine): Boolean =
        line.style == NoteBlockStyle.BODY && line.text.isBlank()

    fun isBlankRow(row: NoteEditableListRow): Boolean =
        row.style == NoteBlockStyle.BODY && row.text.isBlank()

    /**
     * Parses persisted note text into per-line [ParsedNoteLine] entries while:
     * 1. Losslessly decoding [LITERAL_BODY_ESCAPE_PREFIX]-escaped body lines back to literal BODY text.
     * 2. Preserving paragraph blank lines (and optionally trimming only leading/trailing invalid blank lines).
     * 3. Maintaining 100% backward compatibility with historical unescaped plain-text notes.
     */
    fun parseMixedLines(
        text: String,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY,
        trimEdgeBlankLines: Boolean = false
    ): List<ParsedNoteLine> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split("\n")
        val parsed = ArrayList<ParsedNoteLine>(lines.size)
        lines.forEachIndexed { idx, rawLine ->
            when {
                rawLine.startsWith(LITERAL_BODY_ESCAPE_PREFIX) -> {
                    parsed.add(
                        ParsedNoteLine(
                            lineIndex = idx,
                            style = NoteBlockStyle.BODY,
                            text = rawLine.removePrefix(LITERAL_BODY_ESCAPE_PREFIX),
                            checked = false
                        )
                    )
                }
                rawLine.isBlank() -> {
                    parsed.add(
                        ParsedNoteLine(
                            lineIndex = idx,
                            style = NoteBlockStyle.BODY,
                            text = "",
                            checked = false
                        )
                    )
                }
                else -> {
                    val explicit = PaperNoteFormatter.detectExplicitLineStyle(rawLine)
                    if (explicit != null) {
                        parsed.add(
                            ParsedNoteLine(
                                lineIndex = idx,
                                style = explicit.first,
                                text = PaperNoteFormatter.stripPrefix(rawLine),
                                checked = explicit.second
                            )
                        )
                    } else {
                        val content = when (fallbackBlockStyle) {
                            NoteBlockStyle.CHECKLIST, NoteBlockStyle.BULLET -> rawLine.trim()
                            NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> rawLine
                        }
                        parsed.add(
                            ParsedNoteLine(
                                lineIndex = idx,
                                style = fallbackBlockStyle,
                                text = content,
                                checked = false
                            )
                        )
                    }
                }
            }
        }
        return if (trimEdgeBlankLines) {
            parsed.dropWhile { isBlankLine(it) }.dropLastWhile { isBlankLine(it) }
        } else {
            parsed
        }
    }

    /**
     * Unified parser for rendered note surfaces (floating note, loupe, and export):
     * preserves all intermediate paragraph blank lines while trimming only leading/trailing blank lines.
     */
    fun parseRenderedLines(
        text: String,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY
    ): List<ParsedNoteLine> = parseMixedLines(
        text = text,
        fallbackBlockStyle = fallbackBlockStyle,
        trimEdgeBlankLines = true
    )

    fun computeCanvasScale(canvasWidthPx: Float): Float {
        val safeWidth = if (canvasWidthPx.isFinite() && canvasWidthPx > 0f) {
            canvasWidthPx
        } else {
            REFERENCE_CANVAS_WIDTH
        }
        return safeWidth / REFERENCE_CANVAS_WIDTH
    }

    fun defaultWidthRatio(blockStyle: NoteBlockStyle): Float = when (blockStyle) {
        NoteBlockStyle.CHECKLIST, NoteBlockStyle.BULLET -> CHECKLIST_BULLET_WIDTH_RATIO
        NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> BODY_HEADING_WIDTH_RATIO
    }

    fun minWrapWidthPx(blockStyle: NoteBlockStyle): Int = when (blockStyle) {
        NoteBlockStyle.CHECKLIST, NoteBlockStyle.BULLET -> CHECKLIST_BULLET_MIN_WRAP_PX
        NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> BODY_HEADING_MIN_WRAP_PX
    }

    fun composeLineHeightMultiplier(blockStyle: NoteBlockStyle): Float = when (blockStyle) {
        NoteBlockStyle.CHECKLIST -> 1.26f
        NoteBlockStyle.BULLET -> 1.28f
        NoteBlockStyle.HEADING -> 1.18f
        NoteBlockStyle.BODY -> 1.32f
    }

    /**
     * Computes the maximum text wrap width in pixels for a note anchored at [boxLeftPx],
     * bounded both by [defaultWidthRatio] of [canvasWidthPx] and the remaining horizontal
     * space to the canvas right edge so right-aligned notes wrap cleanly without clipping.
     */
    fun computeMaxTextWidthPx(
        boxLeftPx: Float,
        canvasWidthPx: Float,
        scale: Float,
        padXPx: Float,
        leadingDecorationWidthPx: Float,
        defaultWidthRatio: Float,
        minWrapWidthPx: Int
    ): Int {
        val safeCanvasWidth = if (canvasWidthPx.isFinite() && canvasWidthPx > 0f) {
            canvasWidthPx
        } else {
            REFERENCE_CANVAS_WIDTH
        }
        val rightMarginPx = BOX_PAD_X_UNITS * scale
        val defaultBoxW = safeCanvasWidth * defaultWidthRatio
        val remainingBoxW = (safeCanvasWidth - boxLeftPx - rightMarginPx).coerceAtLeast(0f)
        val effectiveBoxW = minOf(defaultBoxW, remainingBoxW)
        val availableTextW = (effectiveBoxW - leadingDecorationWidthPx - padXPx * 2f).toInt()
        val hardRightBoundTextW = (safeCanvasWidth - boxLeftPx - leadingDecorationWidthPx - padXPx * 2f - rightMarginPx)
            .toInt()
            .coerceAtLeast(1)
        val safeMinWrapW = minOf(minWrapWidthPx, hardRightBoundTextW).coerceAtLeast(1)
        return availableTextW.coerceAtLeast(safeMinWrapW)
    }

    fun compute(
        blockStyle: NoteBlockStyle,
        baseFontSizeSp: Float,
        canvasWidthPx: Float,
        anchorNormX: Float
    ): NoteLayoutMetrics {
        val safeCanvasWidth = if (canvasWidthPx.isFinite() && canvasWidthPx > 0f) {
            canvasWidthPx
        } else {
            REFERENCE_CANVAS_WIDTH
        }
        val scale = computeCanvasScale(safeCanvasWidth)
        val effectiveFontSizePx = PaperNoteFormatter.effectiveFontSizeSp(baseFontSizeSp, blockStyle) * scale
        val padXPx = BOX_PAD_X_UNITS * scale
        val padYPx = BOX_PAD_Y_UNITS * scale
        val cornerRadiusPx = BOX_CORNER_RADIUS_UNITS * scale
        val rightMarginPx = BOX_PAD_X_UNITS * scale
        val widthRatio = defaultWidthRatio(blockStyle)
        val minWrapPx = minWrapWidthPx(blockStyle)

        val checklistCircleRadiusPx = (effectiveFontSizePx * 0.34f).coerceIn(5f * scale, 11f * scale)
        val checklistCircleDiameterPx = checklistCircleRadiusPx * 2f
        val checklistCircleStrokeWidthPx = (1.6f * scale).coerceAtLeast(1.2f)
        val checklistLeadingWidthPx = checklistCircleRadiusPx * 2.8f
        val checklistPrefixGapPx = (checklistLeadingWidthPx - checklistCircleDiameterPx).coerceAtLeast(2f * scale)
        val checklistRowSpacingPx = CHECKLIST_ROW_SPACING_UNITS * scale

        val bulletDotRadiusPx = (effectiveFontSizePx * 0.16f).coerceIn(2.6f * scale, 5.2f * scale)
        val bulletDotDiameterPx = bulletDotRadiusPx * 2f
        val bulletLeadingWidthPx = (effectiveFontSizePx * 0.85f).coerceIn(14f * scale, 28f * scale)
        val bulletPrefixGapPx = (bulletLeadingWidthPx - bulletDotDiameterPx).coerceAtLeast(2f * scale)
        val bulletRowSpacingPx = BULLET_ROW_SPACING_UNITS * scale

        val leadingDecorationWidthPx = when (blockStyle) {
            NoteBlockStyle.CHECKLIST -> checklistLeadingWidthPx
            NoteBlockStyle.BULLET -> bulletLeadingWidthPx
            NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> 0f
        }
        val rowSpacingPx = when (blockStyle) {
            NoteBlockStyle.CHECKLIST -> checklistRowSpacingPx
            NoteBlockStyle.BULLET -> bulletRowSpacingPx
            NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> 0f
        }

        val lineHeightMult = composeLineHeightMultiplier(blockStyle)
        val firstLineHeightPx = effectiveFontSizePx * lineHeightMult
        val indicatorTopOffsetPx = when (blockStyle) {
            NoteBlockStyle.CHECKLIST -> ((firstLineHeightPx - checklistCircleDiameterPx) * 0.5f).coerceAtLeast(0f)
            NoteBlockStyle.BULLET -> ((firstLineHeightPx - bulletDotDiameterPx) * 0.5f).coerceAtLeast(0f)
            NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> 0f
        }

        val staticLayoutLineSpacingAddPx = when (blockStyle) {
            NoteBlockStyle.CHECKLIST, NoteBlockStyle.BULLET -> 3f * scale
            NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> 4f * scale
        }
        val staticLayoutLineSpacingMult = when (blockStyle) {
            NoteBlockStyle.CHECKLIST -> 1.12f
            NoteBlockStyle.BULLET -> 1.14f
            NoteBlockStyle.HEADING -> 1.08f
            NoteBlockStyle.BODY -> 1.15f
        }

        val boxLeftPx = anchorNormX.coerceIn(0f, 1f) * safeCanvasWidth
        val maxTextWidthPx = computeMaxTextWidthPx(
            boxLeftPx = boxLeftPx,
            canvasWidthPx = safeCanvasWidth,
            scale = scale,
            padXPx = padXPx,
            leadingDecorationWidthPx = leadingDecorationWidthPx,
            defaultWidthRatio = widthRatio,
            minWrapWidthPx = minWrapPx
        )
        val effectiveMaxBoxWidthPx = max(
            1f,
            maxTextWidthPx.toFloat() + leadingDecorationWidthPx + padXPx * 2f
        )

        return NoteLayoutMetrics(
            blockStyle = blockStyle,
            scale = scale,
            effectiveFontSizePx = effectiveFontSizePx,
            padXPx = padXPx,
            padYPx = padYPx,
            cornerRadiusPx = cornerRadiusPx,
            rightMarginPx = rightMarginPx,
            defaultWidthRatio = widthRatio,
            minWrapWidthPx = minWrapPx,
            checklistCircleRadiusPx = checklistCircleRadiusPx,
            checklistCircleDiameterPx = checklistCircleDiameterPx,
            checklistCircleStrokeWidthPx = checklistCircleStrokeWidthPx,
            checklistLeadingWidthPx = checklistLeadingWidthPx,
            checklistPrefixGapPx = checklistPrefixGapPx,
            checklistRowSpacingPx = checklistRowSpacingPx,
            bulletDotRadiusPx = bulletDotRadiusPx,
            bulletDotDiameterPx = bulletDotDiameterPx,
            bulletLeadingWidthPx = bulletLeadingWidthPx,
            bulletPrefixGapPx = bulletPrefixGapPx,
            bulletRowSpacingPx = bulletRowSpacingPx,
            leadingDecorationWidthPx = leadingDecorationWidthPx,
            rowSpacingPx = rowSpacingPx,
            indicatorTopOffsetPx = indicatorTopOffsetPx,
            composeLineHeightMultiplier = lineHeightMult,
            staticLayoutLineSpacingAddPx = staticLayoutLineSpacingAddPx,
            staticLayoutLineSpacingMult = staticLayoutLineSpacingMult,
            maxTextWidthPx = maxTextWidthPx,
            effectiveMaxBoxWidthPx = effectiveMaxBoxWidthPx
        )
    }

    private fun redChannel(argb: Int): Int = (argb ushr 16) and 0xFF
    private fun greenChannel(argb: Int): Int = (argb ushr 8) and 0xFF
    private fun blueChannel(argb: Int): Int = argb and 0xFF

    private fun perceivedLuma(argb: Int): Float {
        return (0.299f * redChannel(argb) +
            0.587f * greenChannel(argb) +
            0.114f * blueChannel(argb)) / 255f
    }

    private fun srgbChannelToLinear(channel: Int): Double {
        val v = channel / 255.0
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(argb: Int): Double {
        return 0.2126 * srgbChannelToLinear(redChannel(argb)) +
            0.7152 * srgbChannelToLinear(greenChannel(argb)) +
            0.0722 * srgbChannelToLinear(blueChannel(argb))
    }

    /**
     * Computes the WCAG 2.1 contrast ratio (1.0..21.0) between two opaque ARGB colors.
     */
    fun computeContrastRatio(foregroundArgb: Int, backgroundArgb: Int): Double {
        val l1 = relativeLuminance(foregroundArgb)
        val l2 = relativeLuminance(backgroundArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Composites a note's optional translucent [noteBackgroundTintArgb] over the opaque
     * [paperBaseColorArgb] to obtain the effective surface color behind note text.
     */
    fun compositeNoteSurfaceColorArgb(
        paperBaseColorArgb: Int,
        noteBackgroundTintArgb: Long
    ): Int {
        val fg = noteBackgroundTintArgb.toInt()
        val fgAlpha = ((fg ushr 24) and 0xFF) / 255f
        val opaqueBg = paperBaseColorArgb or (0xFF shl 24)
        if (fgAlpha <= 0f) return opaqueBg
        if (fgAlpha >= 1f) return fg or (0xFF shl 24)
        val invAlpha = 1f - fgAlpha
        val r = (redChannel(fg) * fgAlpha + redChannel(opaqueBg) * invAlpha).toInt().coerceIn(0, 255)
        val g = (greenChannel(fg) * fgAlpha + greenChannel(opaqueBg) * invAlpha).toInt().coerceIn(0, 255)
        val b = (blueChannel(fg) * fgAlpha + blueChannel(opaqueBg) * invAlpha).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun blendOpaqueColors(firstArgb: Int, secondArgb: Int, firstWeight: Float): Int {
        val w1 = firstWeight.coerceIn(0f, 1f)
        val w2 = 1f - w1
        val r = (redChannel(firstArgb) * w1 + redChannel(secondArgb) * w2).toInt().coerceIn(0, 255)
        val g = (greenChannel(firstArgb) * w1 + greenChannel(secondArgb) * w2).toInt().coerceIn(0, 255)
        val b = (blueChannel(firstArgb) * w1 + blueChannel(secondArgb) * w2).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Resolves a readable render-time ink color for [inkColorArgb] against the effective
     * composited [surfaceBgArgb] without mutating the persisted note ink color:
     * - Preserves [inkColorArgb] when perceived luma contrast meets
     *   [READABLE_INK_LUMA_DIFF_THRESHOLD] (`0.38f`).
     * - Otherwise falls back to [HIGH_CONTRAST_LIGHT_INK_ARGB] on dark surfaces or
     *   [HIGH_CONTRAST_CHARCOAL_INK_ARGB] on light surfaces.
     */
    fun resolveReadableNoteInkColorArgb(
        inkColorArgb: Long,
        surfaceBgArgb: Int
    ): Long {
        val opaqueSurface = surfaceBgArgb or (0xFF shl 24)
        val opaqueInk = inkColorArgb.toInt() or (0xFF shl 24)
        val surfaceLuma = perceivedLuma(opaqueSurface)
        val inkLuma = perceivedLuma(opaqueInk)
        if (kotlin.math.abs(inkLuma - surfaceLuma) >= READABLE_INK_LUMA_DIFF_THRESHOLD) {
            return inkColorArgb
        }
        return if (surfaceLuma < DARK_SURFACE_INK_FALLBACK_LUMA_THRESHOLD) {
            HIGH_CONTRAST_LIGHT_INK_ARGB
        } else {
            HIGH_CONTRAST_CHARCOAL_INK_ARGB
        }
    }

    /**
     * Resolves an accessible checked checklist text color for the given [inkColorArgb]
     * and effective [surfaceBgArgb]:
     * - On light paper/cards, preserves the classic soft warm gray [CHECKED_TEXT_COLOR_ARGB].
     * - On medium-to-dark paper, selects a softened high-contrast light color harmonized with
     *   the readable ink color and guaranteed to stay legible against [surfaceBgArgb].
     */
    fun resolveCheckedNoteTextColorArgb(
        inkColorArgb: Long,
        surfaceBgArgb: Int
    ): Int {
        val opaqueSurface = surfaceBgArgb or (0xFF shl 24)
        if (perceivedLuma(opaqueSurface) >= LIGHT_SURFACE_LUMA_THRESHOLD) {
            return CHECKED_TEXT_COLOR_ARGB
        }

        val opaqueInk = resolveReadableNoteInkColorArgb(inkColorArgb, opaqueSurface).toInt() or (0xFF shl 24)
        if (perceivedLuma(opaqueInk) >= 0.65f) {
            val harmonized = blendOpaqueColors(opaqueInk, opaqueSurface, firstWeight = 0.78f)
            if (computeContrastRatio(harmonized, opaqueSurface) >= MIN_DARK_SURFACE_CHECKED_CONTRAST) {
                return harmonized
            }
        }

        if (computeContrastRatio(CHECKED_TEXT_COLOR_DARK_SURFACE_ARGB, opaqueSurface) >= MIN_DARK_SURFACE_CHECKED_CONTRAST) {
            return CHECKED_TEXT_COLOR_DARK_SURFACE_ARGB
        }

        val ivoryContrast = computeContrastRatio(CHECKED_TEXT_COLOR_SOFT_IVORY_ARGB, opaqueSurface)
        val charcoalContrast = computeContrastRatio(CHECKED_TEXT_COLOR_SOFT_CHARCOAL_ARGB, opaqueSurface)
        return if (ivoryContrast >= charcoalContrast) {
            CHECKED_TEXT_COLOR_SOFT_IVORY_ARGB
        } else {
            CHECKED_TEXT_COLOR_SOFT_CHARCOAL_ARGB
        }
    }

    const val MIN_NOTE_ANCHOR_X = 0.04f
    const val MAX_NOTE_ANCHOR_X = 0.80f
    const val MIN_NOTE_ANCHOR_Y = 0.08f
    const val MAX_NOTE_ANCHOR_Y = 0.84f

    /**
     * Clamps user-selected normalized note landing coordinates within safe canvas bounds
     * so newly placed or repositioned notes stay visible and clear of top/bottom chrome.
     */
    fun clampNoteAnchor(normX: Float, normY: Float): Pair<Float, Float> {
        val safeX = if (normX.isFinite()) normX.coerceIn(MIN_NOTE_ANCHOR_X, MAX_NOTE_ANCHOR_X) else 0.16f
        val safeY = if (normY.isFinite()) normY.coerceIn(MIN_NOTE_ANCHOR_Y, MAX_NOTE_ANCHOR_Y) else 0.24f
        return safeX to safeY
    }

    /**
     * Computes staggered, non-overlapping normalized landing coordinates for a newly created
     * text note on a page that already contains [existingNotes]. Steps diagonally by
     * `(0.05f, 0.06f)` from `(0.16f, 0.24f)` and wraps within safe canvas bounds while
     * avoiding collisions with existing note anchors.
     */
    fun computeNextNotePlacement(existingNotes: List<CanvasTextNote>): Pair<Float, Float> {
        val baseX = 0.16f
        val baseY = 0.24f
        val stepX = 0.05f
        val stepY = 0.06f
        val minX = 0.12f
        val maxX = 0.56f
        val minY = 0.18f
        val maxY = 0.68f
        val spanX = maxX - minX
        val spanY = maxY - minY
        val collisionThreshold = 0.03f

        fun candidateFor(step: Int): Pair<Float, Float> {
            val rawX = baseX + step * stepX
            val rawY = baseY + step * stepY
            val wrappedX = if (rawX <= maxX) {
                rawX
            } else {
                minX + ((rawX - minX) % spanX)
            }
            val wrappedY = if (rawY <= maxY) {
                rawY
            } else {
                minY + ((rawY - minY) % spanY)
            }
            return wrappedX.coerceIn(minX, maxX) to wrappedY.coerceIn(minY, maxY)
        }

        val startStep = existingNotes.size
        for (offset in 0 until 48) {
            val (cx, cy) = candidateFor(startStep + offset)
            val collides = existingNotes.any { note ->
                kotlin.math.abs(note.x - cx) < collisionThreshold &&
                    kotlin.math.abs(note.y - cy) < collisionThreshold
            }
            if (!collides) {
                return cx to cy
            }
        }
        return candidateFor(startStep)
    }
}

/**
 * Structured row representation for syntax-free WYSIWYG per-line editing (heading, body,
 * bullet, and checklist). Raw prefixes (`# `, `• `, `- [ ] `, `- [x] `) are stripped on parse
 * and restored on serialize.
 */
data class NoteEditableListRow(
    val id: Long,
    val text: String,
    val checked: Boolean = false,
    val style: NoteBlockStyle = NoteBlockStyle.BODY
)

data class NoteListEditResult(
    val rows: List<NoteEditableListRow>,
    val blockStyle: NoteBlockStyle,
    val focusedRowIndex: Int? = null,
    val focusedCursorOffset: Int? = null,
    val exitedToPlainText: String? = null
)

data class NoteListDragStepResult(
    val rows: List<NoteEditableListRow>,
    val adjustedDragOffsetY: Float,
    val swapped: Boolean
)

object PaperNoteListEditorModel {
    private val headingPrefixRegex = Regex("^\\s*#(?:\\s+(.*)|\\s+)$")
    private val checkedPrefixRegex = Regex("^\\s*(?:[-*•·●▪◦]\\s*)?\\[[xX✓✔]\\]\\s*(.*)$")
    private val uncheckedPrefixRegex = Regex("^\\s*(?:[-*•·●▪◦]\\s*)?\\[\\s?\\]\\s*(.*)$")
    private val bulletPrefixRegex = Regex("^\\s*(?:[•·●▪◦]|[-*])\\s+(.*)$")

    fun isListStyle(blockStyle: NoteBlockStyle): Boolean =
        blockStyle == NoteBlockStyle.CHECKLIST || blockStyle == NoteBlockStyle.BULLET

    private fun stripRawPrefix(line: String): String {
        return PaperNoteFormatter.stripPrefix(line)
    }

    /**
     * Strips ONLY the structural prefix belonging to [style] itself.
     * Never strips user-typed prefixes from [NoteBlockStyle.BODY] lines.
     */
    internal fun stripOwnStylePrefix(text: String, style: NoteBlockStyle): String {
        return when (style) {
            NoteBlockStyle.BODY -> text
            NoteBlockStyle.HEADING -> headingPrefixRegex.matchEntire(text)?.groupValues?.get(1) ?: text
            NoteBlockStyle.BULLET -> bulletPrefixRegex.matchEntire(text)?.groupValues?.get(1) ?: text
            NoteBlockStyle.CHECKLIST -> {
                checkedPrefixRegex.matchEntire(text)?.groupValues?.get(1)
                    ?: uncheckedPrefixRegex.matchEntire(text)?.groupValues?.get(1)
                    ?: text
            }
        }
    }

    /**
     * Parses persisted [rawText] into per-line [NoteEditableListRow] items with individual
     * [NoteBlockStyle] metadata, preserving legacy card-level [fallbackBlockStyle] when
     * no explicit line prefixes are present. Always returns at least one editable row.
     */
    fun parseEditableMixedRows(
        rawText: String,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY,
        startId: Long = 1L
    ): List<NoteEditableListRow> {
        if (rawText.isEmpty()) {
            return listOf(NoteEditableListRow(id = startId, text = "", checked = false, style = fallbackBlockStyle))
        }
        val parsed = PaperNoteLayoutSpec.parseMixedLines(
            text = rawText,
            fallbackBlockStyle = fallbackBlockStyle,
            trimEdgeBlankLines = false
        )
        if (parsed.isEmpty()) {
            return listOf(NoteEditableListRow(id = startId, text = "", checked = false, style = fallbackBlockStyle))
        }
        var nextId = startId
        return parsed.map { line ->
            NoteEditableListRow(
                id = nextId++,
                text = line.text,
                checked = line.checked,
                style = line.style
            )
        }
    }

    /**
     * Serializes mixed-style [rows] back into line-prefixed text and computes the card-level
     * summary [NoteBlockStyle]. Trims only leading/trailing invalid blank lines while preserving
     * all intermediate paragraph blank lines. Losslessly preserves user-typed syntax prefixes on
     * [NoteBlockStyle.BODY] lines without adding escape markers to normal text.
     */
    fun serializeMixedRows(rows: List<NoteEditableListRow>): Pair<String, NoteBlockStyle> {
        val trimmed = rows.dropWhile { it.text.isBlank() }.dropLastWhile { it.text.isBlank() }
        if (trimmed.isEmpty() || trimmed.all { it.text.isBlank() }) {
            return "" to NoteBlockStyle.BODY
        }
        val serializedLines = trimmed.map { row ->
            if (row.text.isBlank()) {
                ""
            } else {
                when (row.style) {
                    NoteBlockStyle.BODY -> {
                        val needsEscape = row.text.startsWith(PaperNoteLayoutSpec.LITERAL_BODY_ESCAPE_PREFIX) ||
                            PaperNoteFormatter.detectExplicitLineStyle(row.text) != null
                        if (needsEscape) {
                            "${PaperNoteLayoutSpec.LITERAL_BODY_ESCAPE_PREFIX}${row.text}"
                        } else {
                            row.text
                        }
                    }
                    NoteBlockStyle.HEADING -> "# ${stripOwnStylePrefix(row.text, NoteBlockStyle.HEADING)}"
                    NoteBlockStyle.BULLET -> "• ${stripOwnStylePrefix(row.text, NoteBlockStyle.BULLET)}"
                    NoteBlockStyle.CHECKLIST -> {
                        val clean = stripOwnStylePrefix(row.text, NoteBlockStyle.CHECKLIST)
                        if (row.checked) "- [x] $clean" else "- [ ] $clean"
                    }
                }
            }
        }
        val joined = serializedLines.joinToString("\n")
        val summaryStyle = PaperNoteFormatter.resolveNoteSummaryBlockStyle(joined)
        return joined to summaryStyle
    }

    /**
     * Cycles only the line at [lineIndex] while preserving escaped literal BODY prefixes
     * and leaving blank paragraph separator lines untouched.
     */
    fun cycleLineStyleLossless(
        text: String,
        lineIndex: Int,
        forward: Boolean = true,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY
    ): Pair<String, NoteBlockStyle> {
        if (text.isEmpty()) return "" to NoteBlockStyle.BODY
        val rows = parseEditableMixedRows(text, fallbackBlockStyle)
        if (lineIndex !in rows.indices) {
            return text to PaperNoteFormatter.resolveNoteSummaryBlockStyle(text, fallbackBlockStyle)
        }
        if (PaperNoteLayoutSpec.isBlankRow(rows[lineIndex])) {
            return text to PaperNoteFormatter.resolveNoteSummaryBlockStyle(text, fallbackBlockStyle)
        }
        val updated = cycleRowStyle(rows, lineIndex, forward)
        return serializeMixedRows(updated)
    }

    fun setRowStyle(
        rows: List<NoteEditableListRow>,
        rowIndex: Int,
        targetStyle: NoteBlockStyle
    ): List<NoteEditableListRow> {
        if (rowIndex !in rows.indices) return rows
        return rows.mapIndexed { idx, row ->
            if (idx == rowIndex) {
                row.copy(
                    style = targetStyle,
                    checked = if (targetStyle == NoteBlockStyle.CHECKLIST) row.checked else false
                )
            } else {
                row
            }
        }
    }

    fun cycleRowStyle(
        rows: List<NoteEditableListRow>,
        rowIndex: Int,
        forward: Boolean = true
    ): List<NoteEditableListRow> {
        if (rowIndex !in rows.indices) return rows
        val nextStyle = PaperNoteFormatter.cycleBlockStyle(rows[rowIndex].style, forward)
        return setRowStyle(rows, rowIndex, nextStyle)
    }

    /**
     * Applies unified Paper 3.0 horizontal swipe semantics to a single row without wrap-around:
     * - Swipe right (`swipeRight = true`):
     *   - `BODY` -> `HEADING` -> `BULLET` -> `CHECKLIST (unchecked)` -> `CHECKLIST (checked)`
     *   - Already-checked `CHECKLIST` stays checked (never wraps around to `BODY` or strips checkbox).
     * - Swipe left (`swipeRight = false`):
     *   - `CHECKLIST (checked)` -> `CHECKLIST (unchecked)` -> `BULLET` -> `HEADING` -> `BODY`
     *   - `BODY` stays `BODY` (non-wrapping).
     * Blank separator rows and out-of-bounds indices are returned unchanged.
     */
    fun applyRowHorizontalSwipe(
        rows: List<NoteEditableListRow>,
        rowIndex: Int,
        swipeRight: Boolean
    ): List<NoteEditableListRow> {
        if (rowIndex !in rows.indices) return rows
        val target = rows[rowIndex]
        if (PaperNoteLayoutSpec.isBlankRow(target)) return rows

        val (nextStyle, nextChecked) = if (swipeRight) {
            when (target.style) {
                NoteBlockStyle.BODY -> NoteBlockStyle.HEADING to false
                NoteBlockStyle.HEADING -> NoteBlockStyle.BULLET to false
                NoteBlockStyle.BULLET -> NoteBlockStyle.CHECKLIST to false
                NoteBlockStyle.CHECKLIST -> NoteBlockStyle.CHECKLIST to true
            }
        } else {
            when (target.style) {
                NoteBlockStyle.CHECKLIST -> if (target.checked) {
                    NoteBlockStyle.CHECKLIST to false
                } else {
                    NoteBlockStyle.BULLET to false
                }
                NoteBlockStyle.BULLET -> NoteBlockStyle.HEADING to false
                NoteBlockStyle.HEADING -> NoteBlockStyle.BODY to false
                NoteBlockStyle.BODY -> NoteBlockStyle.BODY to false
            }
        }

        if (nextStyle == target.style && nextChecked == target.checked) {
            return rows
        }

        return rows.mapIndexed { idx, row ->
            if (idx == rowIndex) {
                row.copy(style = nextStyle, checked = nextChecked)
            } else {
                row
            }
        }
    }

    /**
     * Applies [applyRowHorizontalSwipe] to a persisted note string at [lineIndex],
     * preserving escaped literal BODY prefixes and intermediate blank separator lines.
     */
    fun applyLineHorizontalSwipeLossless(
        text: String,
        lineIndex: Int,
        swipeRight: Boolean,
        fallbackBlockStyle: NoteBlockStyle = NoteBlockStyle.BODY
    ): Pair<String, NoteBlockStyle> {
        if (text.isEmpty()) return "" to NoteBlockStyle.BODY
        val rows = parseEditableMixedRows(text, fallbackBlockStyle)
        if (lineIndex !in rows.indices) {
            return text to PaperNoteFormatter.resolveNoteSummaryBlockStyle(text, fallbackBlockStyle)
        }
        if (PaperNoteLayoutSpec.isBlankRow(rows[lineIndex])) {
            return text to PaperNoteFormatter.resolveNoteSummaryBlockStyle(text, fallbackBlockStyle)
        }
        val updated = applyRowHorizontalSwipe(rows, lineIndex, swipeRight)
        if (updated === rows) {
            return text to PaperNoteFormatter.resolveNoteSummaryBlockStyle(text, fallbackBlockStyle)
        }
        return serializeMixedRows(updated)
    }

    /**
     * Applies a text edit to [rowIndex] in mixed-style per-line mode, handling Enter-to-continue
     * for list rows, Enter-on-blank list row to downgrade to BODY, Enter-on-HEADING to start
     * a BODY line below, and multi-line paste with explicit prefix parsing.
     */
    fun applyMixedRowTextChange(
        rows: List<NoteEditableListRow>,
        rowIndex: Int,
        newText: String,
        allocateRowId: () -> Long
    ): NoteListEditResult {
        if (rowIndex !in rows.indices) {
            return NoteListEditResult(rows = rows, blockStyle = NoteBlockStyle.BODY)
        }
        val normalizedNewText = newText.replace("\r\n", "\n").replace('\r', '\n')
        val currentRow = rows[rowIndex]
        if (!normalizedNewText.contains('\n')) {
            val updated = rows.toMutableList()
            updated[rowIndex] = currentRow.copy(text = normalizedNewText)
            return NoteListEditResult(
                rows = updated,
                blockStyle = currentRow.style,
                focusedRowIndex = rowIndex
            )
        }

        val isBlankRowEnter = currentRow.text.isBlank() && normalizedNewText.replace("\n", "").isBlank()
        if (isBlankRowEnter && isListStyle(currentRow.style)) {
            val updated = rows.toMutableList()
            updated[rowIndex] = currentRow.copy(text = "", checked = false, style = NoteBlockStyle.BODY)
            return NoteListEditResult(
                rows = updated,
                blockStyle = NoteBlockStyle.BODY,
                focusedRowIndex = rowIndex,
                focusedCursorOffset = 0
            )
        }

        val parts = normalizedNewText.split('\n')
        val updated = rows.toMutableList()
        updated[rowIndex] = currentRow.copy(text = parts.first())

        val continuationStyle = when (currentRow.style) {
            NoteBlockStyle.CHECKLIST -> NoteBlockStyle.CHECKLIST
            NoteBlockStyle.BULLET -> NoteBlockStyle.BULLET
            NoteBlockStyle.HEADING, NoteBlockStyle.BODY -> NoteBlockStyle.BODY
        }
        val insertedRows = parts.drop(1).map { part ->
            val explicit = if (parts.size > 2) PaperNoteFormatter.detectExplicitLineStyle(part) else null
            if (explicit != null) {
                NoteEditableListRow(
                    id = allocateRowId(),
                    text = stripRawPrefix(part),
                    checked = explicit.second,
                    style = explicit.first
                )
            } else {
                NoteEditableListRow(
                    id = allocateRowId(),
                    text = part,
                    checked = false,
                    style = continuationStyle
                )
            }
        }
        updated.addAll(rowIndex + 1, insertedRows)

        val nextFocusIdx = rowIndex + insertedRows.size
        val nextCursorOffset = if (parts.size == 2) 0 else updated[nextFocusIdx].text.length
        return NoteListEditResult(
            rows = updated,
            blockStyle = updated[nextFocusIdx].style,
            focusedRowIndex = nextFocusIdx,
            focusedCursorOffset = nextCursorOffset
        )
    }

    /**
     * Handles Backspace at offset 0 of [rowIndex] in mixed-style per-line mode:
     * - If the row has a non-BODY style (HEADING/BULLET/CHECKLIST), downgrades that row to BODY.
     * - Else if [rowIndex] > 0, merges the current row's text onto the end of the previous row.
     */
    fun handleMixedBackspaceAtRowStart(
        rows: List<NoteEditableListRow>,
        rowIndex: Int
    ): NoteListEditResult {
        if (rowIndex !in rows.indices) {
            return NoteListEditResult(rows = rows, blockStyle = NoteBlockStyle.BODY)
        }
        val currentRow = rows[rowIndex]
        if (currentRow.style != NoteBlockStyle.BODY) {
            val updated = rows.toMutableList()
            updated[rowIndex] = currentRow.copy(style = NoteBlockStyle.BODY, checked = false)
            return NoteListEditResult(
                rows = updated,
                blockStyle = NoteBlockStyle.BODY,
                focusedRowIndex = rowIndex,
                focusedCursorOffset = 0
            )
        }
        if (rowIndex == 0) {
            return NoteListEditResult(
                rows = rows,
                blockStyle = currentRow.style,
                focusedRowIndex = 0,
                focusedCursorOffset = 0
            )
        }
        val prevRow = rows[rowIndex - 1]
        val joinOffset = prevRow.text.length
        val updated = rows.toMutableList()
        updated[rowIndex - 1] = prevRow.copy(text = prevRow.text + currentRow.text)
        updated.removeAt(rowIndex)
        return NoteListEditResult(
            rows = updated,
            blockStyle = prevRow.style,
            focusedRowIndex = rowIndex - 1,
            focusedCursorOffset = joinOffset
        )
    }

    /**
     * Parses persisted [rawText] into syntax-free [NoteEditableListRow] items for editing.
     * Always returns at least one row so the user can start typing immediately.
     */
    fun parseEditableRows(
        rawText: String,
        blockStyle: NoteBlockStyle,
        startId: Long = 1L
    ): List<NoteEditableListRow> {
        if (rawText.isBlank()) {
            return listOf(NoteEditableListRow(id = startId, text = "", checked = false))
        }
        val lines = rawText.split("\n")
        val rows = mutableListOf<NoteEditableListRow>()
        var nextId = startId
        for (rawLine in lines) {
            if (rawLine.isBlank()) continue
            when (blockStyle) {
                NoteBlockStyle.CHECKLIST -> {
                    val checkedMatch = checkedPrefixRegex.matchEntire(rawLine)
                    if (checkedMatch != null) {
                        rows.add(NoteEditableListRow(id = nextId++, text = checkedMatch.groupValues[1], checked = true))
                    } else {
                        val uncheckedMatch = uncheckedPrefixRegex.matchEntire(rawLine)
                        if (uncheckedMatch != null) {
                            rows.add(NoteEditableListRow(id = nextId++, text = uncheckedMatch.groupValues[1], checked = false))
                        } else {
                            rows.add(NoteEditableListRow(id = nextId++, text = stripRawPrefix(rawLine).trim(), checked = false))
                        }
                    }
                }
                NoteBlockStyle.BULLET -> {
                    rows.add(NoteEditableListRow(id = nextId++, text = stripRawPrefix(rawLine).trim(), checked = false))
                }
                NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> {
                    rows.add(NoteEditableListRow(id = nextId++, text = stripRawPrefix(rawLine), checked = false))
                }
            }
        }
        return if (rows.isEmpty()) {
            listOf(NoteEditableListRow(id = startId, text = "", checked = false))
        } else {
            rows
        }
    }

    /**
     * Serializes structured [rows] back into the backward-compatible persisted note format
     * (`- [ ] `, `- [x] `, or `• `). Returns an empty string if all rows are blank.
     */
    fun serializeEditableRows(
        rows: List<NoteEditableListRow>,
        blockStyle: NoteBlockStyle
    ): String {
        val nonBlankRows = rows.filter { it.text.isNotBlank() }
        if (nonBlankRows.isEmpty()) return ""
        return when (blockStyle) {
            NoteBlockStyle.CHECKLIST -> nonBlankRows.joinToString("\n") { row ->
                val clean = stripRawPrefix(row.text)
                if (row.checked) "- [x] $clean" else "- [ ] $clean"
            }
            NoteBlockStyle.BULLET -> nonBlankRows.joinToString("\n") { row ->
                "• ${stripRawPrefix(row.text)}"
            }
            NoteBlockStyle.BODY, NoteBlockStyle.HEADING -> nonBlankRows.joinToString("\n") { row ->
                stripRawPrefix(row.text)
            }
        }
    }

    /**
     * Converts structured [rows] into plain multi-line text when switching out of list mode.
     */
    fun toPlainText(rows: List<NoteEditableListRow>): String {
        val nonEmpty = rows.dropLastWhile { it.text.isEmpty() }
        if (nonEmpty.isEmpty()) return ""
        return nonEmpty.joinToString("\n") { stripRawPrefix(it.text) }
    }

    /**
     * Toggles the checked state of the row at [rowIndex] in edit mode.
     */
    fun toggleRowChecked(
        rows: List<NoteEditableListRow>,
        rowIndex: Int
    ): List<NoteEditableListRow> {
        if (rowIndex !in rows.indices) return rows
        return rows.mapIndexed { idx, row ->
            if (idx == rowIndex) row.copy(checked = !row.checked) else row
        }
    }

    /**
     * Moves the row at [fromIndex] to [toIndex], preserving each row's stable [NoteEditableListRow.id],
     * text content, and [NoteEditableListRow.checked] state.
     * Safely returns [rows] unchanged when the list has <= 1 element, [fromIndex] == [toIndex],
     * or either index is out of bounds.
     */
    fun moveRow(
        rows: List<NoteEditableListRow>,
        fromIndex: Int,
        toIndex: Int
    ): List<NoteEditableListRow> {
        if (rows.size <= 1 || fromIndex == toIndex || fromIndex !in rows.indices || toIndex !in rows.indices) {
            return rows
        }
        val updated = rows.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        return updated
    }

    /**
     * Reorders a persisted checklist or bullet note string from [fromIndex] to [toIndex]
     * using [parseEditableRows], [moveRow], and [serializeEditableRows], preserving backward-compatible
     * persistence format (`- [ ] `, `- [x] `, `• `).
     * Safely returns [rawText] unchanged when [blockStyle] is not a list style, [rawText] is blank,
     * list size <= 1, [fromIndex] == [toIndex], or either index is out of bounds.
     */
    fun reorderPersistedRows(
        rawText: String,
        blockStyle: NoteBlockStyle,
        fromIndex: Int,
        toIndex: Int
    ): String {
        if (!isListStyle(blockStyle) || rawText.isBlank() || fromIndex == toIndex) {
            return rawText
        }
        val rows = parseEditableRows(rawText, blockStyle)
        if (rows.size <= 1 || fromIndex !in rows.indices || toIndex !in rows.indices) {
            return rawText
        }
        val reordered = moveRow(rows, fromIndex, toIndex)
        if (reordered === rows) return rawText
        return serializeEditableRows(reordered, blockStyle)
    }

    /**
     * Moves the non-blank row at [fromIndex] by [nonBlankStepDelta] positions among non-blank rows
     * while keeping all blank paragraph-separator rows anchored at their original indices.
     */
    fun moveRowPreservingBlankPositions(
        rows: List<NoteEditableListRow>,
        fromIndex: Int,
        nonBlankStepDelta: Int
    ): List<NoteEditableListRow> {
        if (rows.size <= 1 || nonBlankStepDelta == 0 || fromIndex !in rows.indices) {
            return rows
        }
        if (PaperNoteLayoutSpec.isBlankRow(rows[fromIndex])) {
            return rows
        }
        val nonBlankIndices = ArrayList<Int>(rows.size)
        val nonBlankRows = ArrayList<NoteEditableListRow>(rows.size)
        rows.forEachIndexed { idx, row ->
            if (!PaperNoteLayoutSpec.isBlankRow(row)) {
                nonBlankIndices.add(idx)
                nonBlankRows.add(row)
            }
        }
        if (nonBlankRows.size <= 1) return rows
        val currentPos = nonBlankIndices.indexOf(fromIndex)
        if (currentPos == -1) return rows
        val targetPos = (currentPos + nonBlankStepDelta).coerceIn(0, nonBlankRows.lastIndex)
        if (targetPos == currentPos) return rows
        val reorderedNonBlanks = moveRow(nonBlankRows, currentPos, targetPos)
        val result = rows.toMutableList()
        nonBlankIndices.forEachIndexed { i, originalIndex ->
            result[originalIndex] = reorderedNonBlanks[i]
        }
        return result
    }

    /**
     * Evaluates whether the row with [draggingRowId] displaced by [dragOffsetY] has crossed the
     * midline of an adjacent row using each row's measured pixel height in [rowHeightsPx] plus
     * per-row spacing from [spacingAfterProvider] (falling back to [rowSpacingPx]). Uses a slight
     * hysteresis factor (0.52f) to prevent boundary flicker on multi-line wrapped rows and adjusts
     * [dragOffsetY] by each crossed row's stride. When [preserveBlankPositions] is true, blank
     * paragraph-separator rows stay anchored at their original indices and only non-blank rows
     * reorder across them.
     */
    fun resolveVerticalDragStep(
        rows: List<NoteEditableListRow>,
        draggingRowId: Long,
        dragOffsetY: Float,
        rowHeightsPx: Map<Long, Int>,
        rowSpacingPx: Float,
        fallbackRowHeightPx: Float,
        spacingAfterProvider: ((Int, NoteEditableListRow) -> Float)? = null,
        preserveBlankPositions: Boolean = false
    ): NoteListDragStepResult {
        if (rows.size <= 1) {
            return NoteListDragStepResult(rows = rows, adjustedDragOffsetY = dragOffsetY, swapped = false)
        }
        var currentRows = rows
        var currentIndex = currentRows.indexOfFirst { it.id == draggingRowId }
        if (currentIndex == -1) {
            return NoteListDragStepResult(rows = rows, adjustedDragOffsetY = dragOffsetY, swapped = false)
        }
        if (preserveBlankPositions && PaperNoteLayoutSpec.isBlankRow(currentRows[currentIndex])) {
            return NoteListDragStepResult(rows = rows, adjustedDragOffsetY = dragOffsetY, swapped = false)
        }
        var remainingOffset = dragOffsetY
        var swapped = false
        val safeSpacing = rowSpacingPx.coerceAtLeast(0f)
        val safeFallbackHeight = fallbackRowHeightPx.coerceAtLeast(1f)
        val hysteresisFactor = 0.52f

        fun spacingAfter(idx: Int, row: NoteEditableListRow): Float {
            return (spacingAfterProvider?.invoke(idx, row) ?: safeSpacing).coerceAtLeast(0f)
        }

        while (remainingOffset > 0f && currentIndex < currentRows.lastIndex) {
            if (preserveBlankPositions) {
                var targetIndex = currentIndex + 1
                while (targetIndex <= currentRows.lastIndex && PaperNoteLayoutSpec.isBlankRow(currentRows[targetIndex])) {
                    targetIndex++
                }
                if (targetIndex > currentRows.lastIndex) break
                var stride = 0f
                for (i in (currentIndex + 1)..targetIndex) {
                    val rowAtI = currentRows[i]
                    val h = (rowHeightsPx[rowAtI.id]?.toFloat() ?: safeFallbackHeight).coerceAtLeast(1f)
                    stride += h + spacingAfter(i - 1, currentRows[i - 1])
                }
                if (remainingOffset >= stride * hysteresisFactor) {
                    currentRows = moveRowPreservingBlankPositions(currentRows, currentIndex, nonBlankStepDelta = 1)
                    currentIndex = targetIndex
                    remainingOffset -= stride
                    swapped = true
                } else {
                    break
                }
            } else {
                val nextRow = currentRows[currentIndex + 1]
                val nextHeight = (rowHeightsPx[nextRow.id]?.toFloat() ?: safeFallbackHeight).coerceAtLeast(1f)
                val stride = nextHeight + spacingAfter(currentIndex, currentRows[currentIndex])
                if (remainingOffset >= stride * hysteresisFactor) {
                    currentRows = moveRow(currentRows, currentIndex, currentIndex + 1)
                    currentIndex += 1
                    remainingOffset -= stride
                    swapped = true
                } else {
                    break
                }
            }
        }

        while (remainingOffset < 0f && currentIndex > 0) {
            if (preserveBlankPositions) {
                var targetIndex = currentIndex - 1
                while (targetIndex >= 0 && PaperNoteLayoutSpec.isBlankRow(currentRows[targetIndex])) {
                    targetIndex--
                }
                if (targetIndex < 0) break
                var stride = 0f
                for (i in targetIndex until currentIndex) {
                    val rowAtI = currentRows[i]
                    val h = (rowHeightsPx[rowAtI.id]?.toFloat() ?: safeFallbackHeight).coerceAtLeast(1f)
                    stride += h + spacingAfter(i, rowAtI)
                }
                if (remainingOffset <= -stride * hysteresisFactor) {
                    currentRows = moveRowPreservingBlankPositions(currentRows, currentIndex, nonBlankStepDelta = -1)
                    currentIndex = targetIndex
                    remainingOffset += stride
                    swapped = true
                } else {
                    break
                }
            } else {
                val prevRow = currentRows[currentIndex - 1]
                val prevHeight = (rowHeightsPx[prevRow.id]?.toFloat() ?: safeFallbackHeight).coerceAtLeast(1f)
                val stride = prevHeight + spacingAfter(currentIndex - 1, prevRow)
                if (remainingOffset <= -stride * hysteresisFactor) {
                    currentRows = moveRow(currentRows, currentIndex, currentIndex - 1)
                    currentIndex -= 1
                    remainingOffset += stride
                    swapped = true
                } else {
                    break
                }
            }
        }

        return NoteListDragStepResult(
            rows = currentRows,
            adjustedDragOffsetY = remainingOffset,
            swapped = swapped
        )
    }

    /**
     * Applies a text edit to [rowIndex], handling Enter-to-continue/split, Enter-on-blank-to-exit,
     * and multi-line paste (stripping any raw list prefixes from pasted lines).
     */
    fun applyRowTextChange(
        rows: List<NoteEditableListRow>,
        rowIndex: Int,
        newText: String,
        blockStyle: NoteBlockStyle,
        allocateRowId: () -> Long
    ): NoteListEditResult {
        if (rowIndex !in rows.indices) {
            return NoteListEditResult(rows = rows, blockStyle = blockStyle)
        }
        val normalizedNewText = newText.replace("\r\n", "\n").replace('\r', '\n')
        if (!normalizedNewText.contains('\n')) {
            val updated = rows.toMutableList()
            updated[rowIndex] = updated[rowIndex].copy(text = normalizedNewText)
            return NoteListEditResult(
                rows = updated,
                blockStyle = blockStyle,
                focusedRowIndex = rowIndex
            )
        }

        val currentRow = rows[rowIndex]
        val isBlankRowEnter = currentRow.text.isBlank() && normalizedNewText.replace("\n", "").isBlank()
        if (isBlankRowEnter) {
            val hasOtherNonBlank = rows.indices.any { idx -> idx != rowIndex && rows[idx].text.isNotBlank() }
            if (rows.size <= 1 || !hasOtherNonBlank) {
                return NoteListEditResult(
                    rows = emptyList(),
                    blockStyle = NoteBlockStyle.BODY,
                    exitedToPlainText = ""
                )
            }
            val updated = rows.toMutableList()
            updated.removeAt(rowIndex)
            val targetIdx = (rowIndex - 1).coerceIn(0, updated.lastIndex)
            return NoteListEditResult(
                rows = updated,
                blockStyle = blockStyle,
                focusedRowIndex = targetIdx,
                focusedCursorOffset = updated[targetIdx].text.length
            )
        }

        val parts = normalizedNewText.split('\n')
        val updated = rows.toMutableList()
        updated[rowIndex] = currentRow.copy(text = parts.first())

        val insertedRows = parts.drop(1).map { part ->
            NoteEditableListRow(
                id = allocateRowId(),
                text = if (parts.size > 2) stripRawPrefix(part) else part,
                checked = false
            )
        }
        updated.addAll(rowIndex + 1, insertedRows)

        val nextFocusIdx = rowIndex + insertedRows.size
        val nextCursorOffset = if (parts.size == 2) 0 else updated[nextFocusIdx].text.length
        return NoteListEditResult(
            rows = updated,
            blockStyle = blockStyle,
            focusedRowIndex = nextFocusIdx,
            focusedCursorOffset = nextCursorOffset
        )
    }

    /**
     * Handles Backspace pressed when the cursor is at index 0 of [rowIndex]:
     * - Single-row list: exits list mode to [NoteBlockStyle.BODY] preserving plain text.
     * - First row of multi-row list when blank: removes row 0 and focuses the next row.
     * - Row index > 0: merges current row into the end of the previous row.
     */
    fun handleBackspaceAtRowStart(
        rows: List<NoteEditableListRow>,
        rowIndex: Int,
        blockStyle: NoteBlockStyle
    ): NoteListEditResult {
        if (rowIndex !in rows.indices) {
            return NoteListEditResult(rows = rows, blockStyle = blockStyle)
        }
        if (rowIndex == 0) {
            if (rows.size <= 1) {
                return NoteListEditResult(
                    rows = emptyList(),
                    blockStyle = NoteBlockStyle.BODY,
                    exitedToPlainText = stripRawPrefix(rows[0].text)
                )
            }
            if (rows[0].text.isEmpty()) {
                val updated = rows.toMutableList().apply { removeAt(0) }
                return NoteListEditResult(
                    rows = updated,
                    blockStyle = blockStyle,
                    focusedRowIndex = 0,
                    focusedCursorOffset = 0
                )
            }
            return NoteListEditResult(
                rows = rows,
                blockStyle = blockStyle,
                focusedRowIndex = 0,
                focusedCursorOffset = 0
            )
        }

        val prevRow = rows[rowIndex - 1]
        val currentRow = rows[rowIndex]
        val joinOffset = prevRow.text.length
        val updated = rows.toMutableList()
        updated[rowIndex - 1] = prevRow.copy(text = prevRow.text + currentRow.text)
        updated.removeAt(rowIndex)
        return NoteListEditResult(
            rows = updated,
            blockStyle = blockStyle,
            focusedRowIndex = rowIndex - 1,
            focusedCursorOffset = joinOffset
        )
    }
}
