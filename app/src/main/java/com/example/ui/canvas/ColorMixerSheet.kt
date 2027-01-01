package com.example.ui.canvas

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.local.CustomPaletteWriteResult
import com.example.data.local.applyCustomPaletteFavoriteAdd
import com.example.data.local.applyCustomPaletteSlotAssignment
import com.example.data.local.normalizeCustomPaletteSlotPage
import com.example.data.model.PaletteCatalog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val MixerAccentBlue = Color(0xFF2F80ED)
private val MixerSaveGreen = Color(0xFF34C759)
private val MixerDuplicateAmber = Color(0xFFFFB703)
private val MixerErrorRed = Color(0xFFFF5C5C)

private enum class MixerFeedbackTone {
    SUCCESS,
    INFO,
    DUPLICATE,
    ERROR
}

internal val INLINE_MIXER_COMPACT_HEIGHT_THRESHOLD_DP = 460.dp
internal val INLINE_MIXER_DUAL_COLUMN_MIN_WIDTH_DP = 520.dp

internal data class InlineMixerLayoutSpec(
    val isCompactHeight: Boolean,
    val isDualColumn: Boolean,
    val isCompactWidth: Boolean,
    val bowlOuterSize: Dp,
    val bowlInnerSize: Dp,
    val bowlCanvasSize: Dp,
    val centerBeadSize: Dp,
    val sideColumnWidth: Dp,
    val favoriteDropZoneHeight: Dp
)

internal fun computeInlineMixerLayoutSpec(
    maxWidth: Dp,
    maxHeight: Dp,
    showInternalPaletteStrips: Boolean = true
): InlineMixerLayoutSpec {
    val isCompactHeight = maxHeight <= INLINE_MIXER_COMPACT_HEIGHT_THRESHOLD_DP
    val isDualColumn = isCompactHeight && maxWidth >= INLINE_MIXER_DUAL_COLUMN_MIN_WIDTH_DP
    val isCompactWidth = maxWidth <= 370.dp
    val bowlOuterSize: Dp = if (isCompactHeight) {
        if (!showInternalPaletteStrips) {
            when {
                maxHeight <= 350.dp -> 92.dp
                maxHeight <= 400.dp -> 100.dp
                else -> 110.dp
            }
        } else {
            when {
                maxHeight <= 350.dp -> 108.dp
                maxHeight <= 400.dp -> 116.dp
                else -> 124.dp
            }
        }
    } else {
        when {
            isCompactWidth -> 148.dp
            maxWidth <= 420.dp -> 160.dp
            else -> 172.dp
        }
    }
    val bezelInset: Dp = if (isCompactHeight) {
        if (!showInternalPaletteStrips) 14.dp else 18.dp
    } else {
        22.dp
    }
    val canvasInset: Dp = if (isCompactHeight) 4.dp else 6.dp
    val bowlInnerSize: Dp = bowlOuterSize - bezelInset
    val bowlCanvasSize: Dp = bowlInnerSize - canvasInset
    val centerBeadSize: Dp = when {
        isCompactHeight && !showInternalPaletteStrips -> 26.dp
        isCompactHeight -> 30.dp
        isCompactWidth -> 38.dp
        else -> 42.dp
    }
    val sideColumnWidth: Dp = if (isCompactWidth) 74.dp else 84.dp
    val favoriteDropZoneHeight: Dp = when {
        isCompactHeight && !showInternalPaletteStrips -> 72.dp
        isCompactHeight -> 84.dp
        isCompactWidth -> 96.dp
        else -> 104.dp
    }
    return InlineMixerLayoutSpec(
        isCompactHeight = isCompactHeight,
        isDualColumn = isDualColumn,
        isCompactWidth = isCompactWidth,
        bowlOuterSize = bowlOuterSize,
        bowlInnerSize = bowlInnerSize,
        bowlCanvasSize = bowlCanvasSize,
        centerBeadSize = centerBeadSize,
        sideColumnWidth = sideColumnWidth,
        favoriteDropZoneHeight = favoriteDropZoneHeight
    )
}

private enum class DragBeadSource {
    SWATCH_TO_BOWL,
    MIXED_TO_FAVORITE
}

private data class ActiveBeadDrag(
    val argb: Long,
    val source: DragBeadSource,
    val pointerInRoot: Offset
)

// 6-band visible spectral reflectance curves (430nm, 465nm, 505nm, 545nm, 585nm, 635nm)
// for 8 partition-of-unity pigment primaries used by Kubelka-Munk subtractive mixing.
private const val SPECTRAL_BANDS = 6
private val SPEC_WHITE = floatArrayOf(0.98f, 0.98f, 0.98f, 0.98f, 0.98f, 0.98f)
private val SPEC_BLACK = floatArrayOf(0.02f, 0.02f, 0.02f, 0.02f, 0.02f, 0.02f)
private val SPEC_RED = floatArrayOf(0.16f, 0.06f, 0.03f, 0.03f, 0.45f, 0.96f)
private val SPEC_YELLOW = floatArrayOf(0.02f, 0.03f, 0.58f, 0.96f, 0.97f, 0.96f)
private val SPEC_GREEN = floatArrayOf(0.03f, 0.06f, 0.72f, 0.96f, 0.42f, 0.04f)
private val SPEC_CYAN = floatArrayOf(0.72f, 0.95f, 0.96f, 0.78f, 0.06f, 0.02f)
private val SPEC_BLUE = floatArrayOf(0.94f, 0.96f, 0.56f, 0.24f, 0.03f, 0.08f)
private val SPEC_MAGENTA = floatArrayOf(0.86f, 0.78f, 0.04f, 0.03f, 0.35f, 0.95f)

private fun srgbToLinear(c: Float): Float {
    val clamped = c.coerceIn(0f, 1f)
    return if (clamped <= 0.04045f) {
        clamped / 12.92f
    } else {
        ((clamped + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
    }
}

private fun linearToSrgb(c: Float): Float {
    val clamped = c.coerceIn(0f, 1f)
    return if (clamped <= 0.0031308f) {
        clamped * 12.92f
    } else {
        (1.055f * clamped.toDouble().pow(1.0 / 2.4).toFloat() - 0.055f).coerceIn(0f, 1f)
    }
}

private fun linearRgbToSpectrum(r: Float, g: Float, b: Float): FloatArray {
    val w = min(r, min(g, b))
    val maxC = max(r, max(g, b))
    val k = 1f - maxC
    val rPrime = r - w
    val gPrime = g - w
    val bPrime = b - w

    val yellow = min(rPrime, gPrime)
    val cyan = min(gPrime, bPrime)
    val magenta = min(rPrime, bPrime)
    val red = rPrime - yellow - magenta
    val green = gPrime - yellow - cyan
    val blue = bPrime - cyan - magenta

    val out = FloatArray(SPECTRAL_BANDS)
    for (i in 0 until SPECTRAL_BANDS) {
        val refl = w * SPEC_WHITE[i] +
            k * SPEC_BLACK[i] +
            red * SPEC_RED[i] +
            yellow * SPEC_YELLOW[i] +
            green * SPEC_GREEN[i] +
            cyan * SPEC_CYAN[i] +
            blue * SPEC_BLUE[i] +
            magenta * SPEC_MAGENTA[i]
        out[i] = refl.coerceIn(0.005f, 0.995f)
    }
    return out
}

private fun spectrumToLinearRgb(spec: FloatArray): FloatArray {
    val r = 0.16f * spec[0] + 0.28f * spec[4] + 0.56f * spec[5]
    val g = 0.38f * spec[2] + 0.50f * spec[3] + 0.12f * spec[4]
    val b = 0.45f * spec[0] + 0.55f * spec[1]
    return floatArrayOf(r, g, b)
}

private fun reflectanceToKS(reflectance: Float): Float {
    val r = reflectance.coerceIn(0.005f, 0.995f)
    val oneMinusR = 1f - r
    return (oneMinusR * oneMinusR) / (2f * r)
}

private fun ksToReflectance(ks: Float): Float {
    val safeKs = ks.coerceAtLeast(0f)
    return (1f + safeKs - sqrt(safeKs * safeKs + 2f * safeKs)).coerceIn(0.005f, 0.995f)
}

/**
 * Physically-inspired subtractive pigment blend using a 6-band spectral Kubelka-Munk model:
 * - When [colorB] is null or [mixRatio] <= 0f, strictly returns [colorA] (pure current color).
 * - When [mixRatio] >= 1f, strictly returns [colorB].
 * - In between, converts sRGB -> linear RGB -> 6-band pigment reflectance -> K/S absorption/scattering ratio,
 *   linearly blends K/S by [mixRatio], solves back to reflectance -> linear RGB with residual preservation,
 *   and converts back to sRGB so Blue+Yellow yields natural Green, Red+Yellow yields Orange, Red+Blue yields Purple.
 */
internal fun blendPigments(colorA: Color, colorB: Color?, mixRatio: Float): Color {
    if (colorB == null || mixRatio <= 0f) return colorA.copy(alpha = 1f)
    if (mixRatio >= 1f) return colorB.copy(alpha = 1f)
    val t = mixRatio.coerceIn(0f, 1f)

    val linAR = srgbToLinear(colorA.red)
    val linAG = srgbToLinear(colorA.green)
    val linAB = srgbToLinear(colorA.blue)

    val linBR = srgbToLinear(colorB.red)
    val linBG = srgbToLinear(colorB.green)
    val linBB = srgbToLinear(colorB.blue)

    val specA = linearRgbToSpectrum(linAR, linAG, linAB)
    val specB = linearRgbToSpectrum(linBR, linBG, linBB)

    val reconA = spectrumToLinearRgb(specA)
    val reconB = spectrumToLinearRgb(specB)

    val mixedSpec = FloatArray(SPECTRAL_BANDS)
    for (i in 0 until SPECTRAL_BANDS) {
        val ksA = reflectanceToKS(specA[i])
        val ksB = reflectanceToKS(specB[i])
        val ksMix = ksA * (1f - t) + ksB * t
        mixedSpec[i] = ksToReflectance(ksMix)
    }

    val mixedLin = spectrumToLinearRgb(mixedSpec)
    val resR = (linAR - reconA[0]) * (1f - t) + (linBR - reconB[0]) * t
    val resG = (linAG - reconA[1]) * (1f - t) + (linBG - reconB[1]) * t
    val resB = (linAB - reconA[2]) * (1f - t) + (linBB - reconB[2]) * t

    return Color(
        red = linearToSrgb(mixedLin[0] + resR),
        green = linearToSrgb(mixedLin[1] + resG),
        blue = linearToSrgb(mixedLin[2] + resB),
        alpha = 1f
    )
}

private fun colorHslLightness(color: Color): Float {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    return (maxC + minC) * 0.5f
}

internal fun adjustSinglePigmentTone(
    baseColor: Color,
    deltaRadians: Float
): Color {
    if (abs(deltaRadians) < 1e-5f) return baseColor
    val r = baseColor.red.coerceIn(0f, 1f)
    val g = baseColor.green.coerceIn(0f, 1f)
    val b = baseColor.blue.coerceIn(0f, 1f)
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val l = (maxC + minC) * 0.5f
    val s = if (delta < 1e-5f) {
        0f
    } else {
        delta / (1f - abs(2f * l - 1f))
    }
    val h = when {
        delta < 1e-5f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }

    val nextL = (l + deltaRadians * 0.09f).coerceIn(0.06f, 0.94f)
    val satDelta = if (deltaRadians > 0f) deltaRadians * 0.025f else -deltaRadians * 0.015f
    val nextS = if (s < 1e-4f) 0f else (s + satDelta).coerceIn(0.08f, 0.96f)

    val c = (1f - abs(2f * nextL - 1f)) * nextS
    val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
    val m = nextL - c * 0.5f
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f
    )
}

internal const val MAX_MIXER_HISTORY_STEPS = 20

internal data class SubtractiveSwirlAnchors(
    val color00: Color,
    val color25: Color,
    val color50: Color,
    val color75: Color,
    val color100: Color
)

internal fun computeSubtractiveSwirlAnchors(
    colorA: Color,
    colorB: Color?
): SubtractiveSwirlAnchors {
    val safeA = colorA.copy(alpha = 1f)
    if (colorB == null) {
        return SubtractiveSwirlAnchors(
            color00 = safeA,
            color25 = safeA,
            color50 = safeA,
            color75 = safeA,
            color100 = safeA
        )
    }
    val safeB = colorB.copy(alpha = 1f)
    return SubtractiveSwirlAnchors(
        color00 = safeA,
        color25 = blendPigments(safeA, safeB, 0.25f),
        color50 = blendPigments(safeA, safeB, 0.50f),
        color75 = blendPigments(safeA, safeB, 0.75f),
        color100 = safeB
    )
}

private fun lerpRgbColor(start: Color, stop: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = (start.red + (stop.red - start.red) * f).coerceIn(0f, 1f),
        green = (start.green + (stop.green - start.green) * f).coerceIn(0f, 1f),
        blue = (start.blue + (stop.blue - start.blue) * f).coerceIn(0f, 1f),
        alpha = 1f
    )
}

internal fun sampleSubtractiveSwirlColor(anchors: SubtractiveSwirlAnchors, t: Float): Color {
    val tc = t.coerceIn(0f, 1f)
    return when {
        tc <= 0.25f -> lerpRgbColor(anchors.color00, anchors.color25, tc * 4f)
        tc <= 0.50f -> lerpRgbColor(anchors.color25, anchors.color50, (tc - 0.25f) * 4f)
        tc <= 0.75f -> lerpRgbColor(anchors.color50, anchors.color75, (tc - 0.50f) * 4f)
        else -> lerpRgbColor(anchors.color75, anchors.color100, (tc - 0.75f) * 4f)
    }
}

data class MixerBowlSnapshot(
    val colorA: Color,
    val colorB: Color?,
    val mixRatio: Float,
    val activeSlot: Int
)

data class InlineColorMixerSessionSnapshot(
    val sessionInitialColorArgb: Long,
    val targetColorA: Color,
    val targetColorB: Color?,
    val mixRatio: Float,
    val activeSlot: Int,
    val history: List<MixerBowlSnapshot>,
    val lastEmittedArgb: Long,
    val lastConsumedExternalInjectToken: Int = 0,
    val lastConsumedExternalSelectToken: Int = 0
)

internal fun MixerBowlSnapshot.isEquivalentTo(other: MixerBowlSnapshot): Boolean {
    return colorA.toArgb() == other.colorA.toArgb() &&
        colorB?.toArgb() == other.colorB?.toArgb() &&
        abs(mixRatio - other.mixRatio) < 1e-4f &&
        activeSlot == other.activeSlot
}

internal fun MutableList<MixerBowlSnapshot>.pushBoundedSnapshot(
    snapshot: MixerBowlSnapshot,
    maxSteps: Int = MAX_MIXER_HISTORY_STEPS
) {
    if (lastOrNull()?.isEquivalentTo(snapshot) == true) return
    while (size >= maxSteps) {
        removeAt(0)
    }
    add(snapshot)
}

/**
 * Non-modal Physical Color Mixing Bowl embedded inline inside the bottom color drawer:
 * - Starts from pure [initialColorArgb] with mixRatio = 0f (no secondary color contamination).
 * - Prepends [favoriteColors] to the pigment strip (deduplicated with curated palettes).
 * - Supports dragging (or tapping) pigment beads into the bowl for multi-round continuous mixing.
 * - Supports swirling in the outer bowl ring to blend and sync brush color in real time.
 * - Supports dragging the center mixed-color bead to the favorite drop zone without closing.
 */
@Composable
fun InlineColorMixerPanel(
    initialColorArgb: Long,
    favoriteColors: List<Long>,
    onColorChanged: (Long) -> Unit,
    onSaveFavorite: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    paletteSlotColors: List<Long> = favoriteColors.take(8),
    paletteSlotCount: Int = 8,
    onAssignColorToSlot: ((slotIndex: Int, argb: Long) -> Unit)? = null,
    customPaletteSlotPages: List<List<Long?>>? = null,
    selectedCustomPageIndex: Int = 0,
    onSelectCustomPageIndex: ((Int) -> Unit)? = null,
    onSaveFavoriteWithResult: ((pageIndex: Int, argb: Long) -> CustomPaletteWriteResult)? = null,
    onAssignColorToSlotWithResult: ((pageIndex: Int, slotIndex: Int, argb: Long) -> CustomPaletteWriteResult)? = null,
    onBowlBoundsChanged: ((Rect) -> Unit)? = null,
    externalInjectedColor: Pair<Int, Long>? = null,
    externalSelectedColorEvent: Pair<Int, Long>? = null,
    onExternalInjectedColorConsumed: ((Int) -> Unit)? = null,
    onExternalSelectedColorEventConsumed: ((Int) -> Unit)? = null,
    showInternalPaletteStrips: Boolean = true,
    isExternalDragOverBowlState: State<Boolean>? = null,
    externalHoveredSlotIndexState: State<Int?>? = null,
    onCenterBeadDragStart: ((argb: Long, pointerInRoot: Offset) -> Unit)? = null,
    onCenterBeadDragMove: ((pointerInRoot: Offset) -> Unit)? = null,
    onCenterBeadDragEnd: ((argb: Long, pointerInRoot: Offset) -> Boolean)? = null,
    onCenterBeadDragCancel: (() -> Unit)? = null,
    restoredSessionState: InlineColorMixerSessionSnapshot? = null,
    onSessionSnapshotChanged: ((InlineColorMixerSessionSnapshot) -> Unit)? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    // Authoritative logical pigment state (exact, no animation lag)
    val initialSession = remember { restoredSessionState }
    val sessionInitialColorArgb = remember { initialSession?.sessionInitialColorArgb ?: initialColorArgb }
    val sessionInitialColor = remember(sessionInitialColorArgb) { Color(sessionInitialColorArgb) }
    var targetColorA by remember { mutableStateOf(initialSession?.targetColorA ?: Color(initialColorArgb)) }
    var targetColorB by remember { mutableStateOf(initialSession?.targetColorB) }
    var activeSlot by remember { mutableIntStateOf(initialSession?.activeSlot ?: 1) } // 0 = A, 1 = B
    var mixRatio by remember { mutableFloatStateOf(initialSession?.mixRatio ?: 0f) } // 0 = pure A, 1 = pure B
    var swirlAngleDeg by remember { mutableFloatStateOf(0f) }
    var isSwirlDragging by remember { mutableStateOf(false) }
    val mixerHistory = remember {
        mutableStateListOf<MixerBowlSnapshot>().apply {
            if (initialSession != null) {
                addAll(initialSession.history)
            }
        }
    }
    var lastEmittedArgb by remember { mutableStateOf(initialSession?.lastEmittedArgb ?: initialColorArgb) }
    val pendingEmittedArgbs = remember { ArrayDeque<Long>() }
    val currentOnColorChanged by rememberUpdatedState(onColorChanged)
    val currentOnSessionSnapshotChanged by rememberUpdatedState(onSessionSnapshotChanged)
    val currentExternalInjectedColor by rememberUpdatedState(externalInjectedColor)
    val currentExternalSelectedColorEvent by rememberUpdatedState(externalSelectedColorEvent)
    var lastConsumedExternalInjectToken by remember {
        mutableIntStateOf(initialSession?.lastConsumedExternalInjectToken ?: 0)
    }
    var lastConsumedExternalSelectToken by remember {
        mutableIntStateOf(initialSession?.lastConsumedExternalSelectToken ?: 0)
    }
    var savedFeedbackPulse by remember { mutableIntStateOf(0) }
    var savedFeedbackLabel by remember { mutableStateOf(context.getString(R.string.mixer_feedback_saved)) }
    var savedFeedbackTone by remember { mutableStateOf(MixerFeedbackTone.SUCCESS) }
    var showSavedBadge by remember { mutableStateOf(false) }
    var duplicateHighlightSlotIndex by remember { mutableStateOf<Int?>(null) }
    var duplicateHighlightPulse by remember { mutableIntStateOf(0) }
    var needSecondaryHintPulse by remember { mutableIntStateOf(0) }
    var highlightSwatchStrip by remember { mutableStateOf(false) }
    var showSecondaryPromptHint by remember { mutableStateOf(false) }

    val resolvedSlotCount = paletteSlotCount.coerceIn(1, 8)
    val resolvedSlotPages: List<List<Long?>> = remember(
        customPaletteSlotPages,
        paletteSlotColors,
        resolvedSlotCount
    ) {
        if (!customPaletteSlotPages.isNullOrEmpty()) {
            customPaletteSlotPages.map { normalizeCustomPaletteSlotPage(it) }
        } else {
            listOf(List(resolvedSlotCount) { idx -> paletteSlotColors.getOrNull(idx) })
        }
    }
    var currentCustomPageIndex by remember {
        mutableIntStateOf(selectedCustomPageIndex.coerceIn(0, resolvedSlotPages.lastIndex))
    }
    var pendingAutoSelectPageIndex by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectedCustomPageIndex, resolvedSlotPages.size) {
        val pending = pendingAutoSelectPageIndex
        if (pending != null && pending in resolvedSlotPages.indices) {
            pendingAutoSelectPageIndex = null
            currentCustomPageIndex = pending
            if (selectedCustomPageIndex != pending) {
                onSelectCustomPageIndex?.invoke(pending)
            }
        } else if (pending == null) {
            currentCustomPageIndex = selectedCustomPageIndex.coerceIn(0, resolvedSlotPages.lastIndex)
        }
    }
    val safeCustomPageIndex = currentCustomPageIndex.coerceIn(0, resolvedSlotPages.lastIndex)
    val activePageSlots: List<Long?> = resolvedSlotPages[safeCustomPageIndex]

    // Sync base color A when external color changes (e.g., eyedropper or external swatch selection)
    LaunchedEffect(initialColorArgb) {
        val pendingSelect = currentExternalSelectedColorEvent
        val pendingInject = currentExternalInjectedColor
        val hasPendingExternalEvent =
            (pendingSelect != null && pendingSelect.first > lastConsumedExternalSelectToken) ||
                (pendingInject != null && pendingInject.first > lastConsumedExternalInjectToken)
        if (initialColorArgb == lastEmittedArgb) {
            pendingEmittedArgbs.clear()
        } else if (pendingEmittedArgbs.remove(initialColorArgb)) {
            // In-flight self-emitted color arriving asynchronously; ignore to avoid resetting mixRatio
        } else if (isSwirlDragging || hasPendingExternalEvent) {
            // Active swirl drag or pending targeted external color event; ignore to avoid resetting targetColorB/mixRatio/activeSlot
        } else {
            pendingEmittedArgbs.clear()
            lastEmittedArgb = initialColorArgb
            targetColorA = Color(initialColorArgb)
            targetColorB = null
            mixRatio = 0f
            activeSlot = 0
        }
    }

    LaunchedEffect(targetColorB) {
        if (targetColorB != null) {
            highlightSwatchStrip = false
            showSecondaryPromptHint = false
        }
    }

    LaunchedEffect(needSecondaryHintPulse) {
        if (needSecondaryHintPulse > 0) {
            highlightSwatchStrip = true
            delay(1300)
            highlightSwatchStrip = false
        }
    }

    LaunchedEffect(savedFeedbackPulse) {
        if (savedFeedbackPulse > 0) {
            showSavedBadge = true
            delay(1350)
            showSavedBadge = false
        }
    }

    LaunchedEffect(duplicateHighlightPulse) {
        if (duplicateHighlightPulse > 0) {
            delay(1500)
            duplicateHighlightSlotIndex = null
        }
    }

    // Smooth visual colors for porcelain bowl rendering (kept as State to isolate reads to draw phase)
    val displayColorAState = animateColorAsState(
        targetValue = targetColorA,
        animationSpec = tween(durationMillis = 180),
        label = "inlineMixerColorA"
    )
    val displayColorBState = animateColorAsState(
        targetValue = targetColorB ?: targetColorA,
        animationSpec = tween(durationMillis = 180),
        label = "inlineMixerColorB"
    )

    val logicalMixedColorState = remember {
        derivedStateOf { blendPigments(targetColorA, targetColorB, mixRatio) }
    }
    val displayMixedColorState = remember {
        derivedStateOf {
            blendPigments(
                displayColorAState.value,
                if (targetColorB == null) null else displayColorBState.value,
                mixRatio
            )
        }
    }
    val swirlAnchorsState = remember {
        derivedStateOf {
            computeSubtractiveSwirlAnchors(
                colorA = displayColorAState.value,
                colorB = if (targetColorB == null) null else displayColorBState.value
            )
        }
    }
    val mixedArgbState = remember {
        derivedStateOf { logicalMixedColorState.value.toArgb().toLong() and 0xFFFFFFFFL }
    }

    fun commitMixedColor(argb: Long) {
        if (argb != lastEmittedArgb) {
            lastEmittedArgb = argb
            if (pendingEmittedArgbs.size >= 256) {
                pendingEmittedArgbs.removeFirst()
            }
            pendingEmittedArgbs.addLast(argb)
            currentOnColorChanged(argb)
        }
    }

    // Commit both discrete changes and continuous swirl drags in real time so tool tray & nib stay in sync
    LaunchedEffect(Unit) {
        snapshotFlow { mixedArgbState.value }
            .distinctUntilChanged()
            .collect { argb ->
                commitMixedColor(argb)
            }
    }

    fun captureSessionSnapshot(): InlineColorMixerSessionSnapshot = InlineColorMixerSessionSnapshot(
        sessionInitialColorArgb = sessionInitialColorArgb,
        targetColorA = targetColorA,
        targetColorB = targetColorB,
        mixRatio = mixRatio,
        activeSlot = activeSlot,
        history = mixerHistory.toList(),
        lastEmittedArgb = lastEmittedArgb,
        lastConsumedExternalInjectToken = lastConsumedExternalInjectToken,
        lastConsumedExternalSelectToken = lastConsumedExternalSelectToken
    )

    LaunchedEffect(
        targetColorA,
        targetColorB,
        mixRatio,
        activeSlot,
        mixerHistory.size,
        lastEmittedArgb,
        lastConsumedExternalInjectToken,
        lastConsumedExternalSelectToken
    ) {
        currentOnSessionSnapshotChanged?.invoke(captureSessionSnapshot())
    }

    DisposableEffect(Unit) {
        onDispose {
            commitMixedColor(mixedArgbState.value)
            currentOnSessionSnapshotChanged?.invoke(captureSessionSnapshot())
        }
    }

    // Favorite colors at the front of the pigment strip, deduplicated with curated palettes
    val favoriteSet = remember(favoriteColors) { favoriteColors.toSet() }
    val baseChoices = remember(favoriteColors) {
        (favoriteColors + PaletteCatalog.curatedGroups.flatMap { it.colors }).distinct()
    }

    // Root coordinate tracking for drag-and-drop hit-testing
    var panelRootPosition by remember { mutableStateOf(Offset.Zero) }
    var bowlBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    var favoriteDropZoneBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val slotBoundsInRoot = remember { mutableStateMapOf<Int, Rect>() }
    var activeDrag by remember { mutableStateOf<ActiveBeadDrag?>(null) }

    fun findHoveredPaletteSlot(pointerInRoot: Offset): Int? {
        var bestSlot: Int? = null
        var bestDistSq = Float.MAX_VALUE
        for ((slotIdx, rect) in slotBoundsInRoot) {
            if (!rect.isEmpty && rect.inflate(10f).contains(pointerInRoot)) {
                val center = rect.center
                val dx = pointerInRoot.x - center.x
                val dy = pointerInRoot.y - center.y
                val distSq = dx * dx + dy * dy
                if (distSq < bestDistSq) {
                    bestDistSq = distSq
                    bestSlot = slotIdx
                }
            }
        }
        return bestSlot
    }

    val isSwatchDragOverBowl = (activeDrag?.let { drag ->
        drag.source == DragBeadSource.SWATCH_TO_BOWL &&
            !bowlBoundsInRoot.isEmpty &&
            bowlBoundsInRoot.inflate(20f).contains(drag.pointerInRoot)
    } ?: false) || (isExternalDragOverBowlState?.value == true)

    val hoveredPaletteSlotIndex = activeDrag?.let { drag ->
        if (drag.source == DragBeadSource.MIXED_TO_FAVORITE) {
            findHoveredPaletteSlot(drag.pointerInRoot)
        } else {
            null
        }
    }

    val isMixedDragOverFavorite = activeDrag?.let { drag ->
        drag.source == DragBeadSource.MIXED_TO_FAVORITE &&
            hoveredPaletteSlotIndex == null &&
            !favoriteDropZoneBoundsInRoot.isEmpty &&
            favoriteDropZoneBoundsInRoot.inflate(24f).contains(drag.pointerInRoot)
    } ?: false

    val currentBowlBounds by rememberUpdatedState(bowlBoundsInRoot)
    val currentFavoriteBounds by rememberUpdatedState(favoriteDropZoneBoundsInRoot)
    val currentOnSaveFavorite by rememberUpdatedState(onSaveFavorite)
    val currentOnAssignColorToSlot by rememberUpdatedState(onAssignColorToSlot)
    val currentOnSaveFavoriteWithResult by rememberUpdatedState(onSaveFavoriteWithResult)
    val currentOnAssignColorToSlotWithResult by rememberUpdatedState(onAssignColorToSlotWithResult)
    val currentOnSelectCustomPageIndex by rememberUpdatedState(onSelectCustomPageIndex)
    val currentResolvedSlotPages by rememberUpdatedState(resolvedSlotPages)
    val currentSafeCustomPageIndex by rememberUpdatedState(safeCustomPageIndex)

    fun selectCustomPage(nextIndex: Int) {
        val pages = currentResolvedSlotPages
        if (pages.isEmpty()) return
        val clamped = nextIndex.coerceIn(0, pages.lastIndex)
        pendingAutoSelectPageIndex = null
        if (clamped != currentCustomPageIndex) {
            currentCustomPageIndex = clamped
            duplicateHighlightSlotIndex = null
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            currentOnSelectCustomPageIndex?.invoke(clamped)
        }
    }

    fun currentBowlSnapshot(): MixerBowlSnapshot = MixerBowlSnapshot(
        colorA = targetColorA,
        colorB = targetColorB,
        mixRatio = mixRatio,
        activeSlot = activeSlot
    )

    val canUndo = mixerHistory.isNotEmpty()
    val canReset by remember(sessionInitialColor) {
        derivedStateOf {
            targetColorA.toArgb() != sessionInitialColor.toArgb() ||
                targetColorB != null ||
                mixRatio > 1e-4f
        }
    }

    fun undoMixerStep() {
        if (mixerHistory.isEmpty()) return
        val previous = mixerHistory.removeAt(mixerHistory.lastIndex)
        targetColorA = previous.colorA
        targetColorB = previous.colorB
        mixRatio = previous.mixRatio
        activeSlot = previous.activeSlot
        if (savedFeedbackTone == MixerFeedbackTone.INFO) {
            showSavedBadge = false
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun resetMixerBowl() {
        if (!canReset) return
        val before = currentBowlSnapshot()
        val after = MixerBowlSnapshot(
            colorA = sessionInitialColor,
            colorB = null,
            mixRatio = 0f,
            activeSlot = 1
        )
        if (!before.isEquivalentTo(after)) {
            mixerHistory.pushBoundedSnapshot(before)
        }
        targetColorA = sessionInitialColor
        targetColorB = null
        mixRatio = 0f
        activeSlot = 1
        duplicateHighlightSlotIndex = null
        savedFeedbackTone = MixerFeedbackTone.INFO
        savedFeedbackLabel = context.getString(R.string.mixer_feedback_reset_undoable)
        savedFeedbackPulse += 1
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    // Continuous multi-round chaining when dropping a pigment bead into the bowl
    fun dropColorIntoBowl(incomingArgb: Long) {
        val incoming = Color(incomingArgb)
        val currentB = targetColorB
        val before = currentBowlSnapshot()
        val nextA = if (currentB != null && mixRatio > 0f) {
            // Solidify current mixed pigment as new base A, set incoming as B, reset mixRatio to 0f
            blendPigments(targetColorA, currentB, mixRatio)
        } else {
            targetColorA
        }
        val after = MixerBowlSnapshot(
            colorA = nextA,
            colorB = incoming,
            mixRatio = 0f,
            activeSlot = 1
        )
        if (!before.isEquivalentTo(after)) {
            mixerHistory.pushBoundedSnapshot(before)
        }
        targetColorA = nextA
        targetColorB = incoming
        mixRatio = 0f
        activeSlot = 1
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    // Tapping a swatch bead respects activeSlot and also chains cleanly when mixRatio > 0f
    fun tapSwatchColor(incomingArgb: Long) {
        val incoming = Color(incomingArgb)
        if (activeSlot == 0) {
            val before = currentBowlSnapshot()
            val after = MixerBowlSnapshot(
                colorA = incoming,
                colorB = targetColorB,
                mixRatio = 0f,
                activeSlot = 1
            )
            if (!before.isEquivalentTo(after)) {
                mixerHistory.pushBoundedSnapshot(before)
            }
            targetColorA = incoming
            mixRatio = 0f
            activeSlot = 1
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else {
            dropColorIntoBowl(incomingArgb)
        }
    }

    fun applyWriteFeedback(result: CustomPaletteWriteResult) {
        when (result) {
            is CustomPaletteWriteResult.SavedToSlot -> {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                savedFeedbackTone = MixerFeedbackTone.SUCCESS
                val switchedToOtherPage = result.pageIndex != currentSafeCustomPageIndex
                savedFeedbackLabel = if (switchedToOtherPage) {
                    context.getString(R.string.mixer_feedback_saved_page_slot, result.pageIndex + 1, result.slotIndex + 1)
                } else {
                    context.getString(R.string.mixer_feedback_saved_slot, result.slotIndex + 1)
                }
                if (result.pageIndex >= 0 && result.pageIndex != currentCustomPageIndex) {
                    currentCustomPageIndex = result.pageIndex
                    pendingAutoSelectPageIndex = if (result.pageIndex > currentResolvedSlotPages.lastIndex) {
                        result.pageIndex
                    } else {
                        null
                    }
                    currentOnSelectCustomPageIndex?.invoke(result.pageIndex)
                }
                duplicateHighlightSlotIndex = null
                savedFeedbackPulse += 1
            }
            is CustomPaletteWriteResult.ReplacedSlot -> {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                savedFeedbackTone = MixerFeedbackTone.SUCCESS
                savedFeedbackLabel = context.getString(R.string.mixer_feedback_replaced_slot, result.slotIndex + 1)
                duplicateHighlightSlotIndex = null
                savedFeedbackPulse += 1
            }
            is CustomPaletteWriteResult.DuplicateInPage -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                savedFeedbackTone = MixerFeedbackTone.DUPLICATE
                savedFeedbackLabel = context.getString(R.string.mixer_feedback_duplicate_slot, result.existingSlotIndex + 1)
                if (result.pageIndex in currentResolvedSlotPages.indices &&
                    result.pageIndex != currentCustomPageIndex
                ) {
                    currentCustomPageIndex = result.pageIndex
                    currentOnSelectCustomPageIndex?.invoke(result.pageIndex)
                }
                duplicateHighlightSlotIndex = result.existingSlotIndex
                duplicateHighlightPulse += 1
                savedFeedbackPulse += 1
            }
            is CustomPaletteWriteResult.InvalidSlot -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                savedFeedbackTone = MixerFeedbackTone.ERROR
                savedFeedbackLabel = result.reason.ifBlank { context.getString(R.string.mixer_feedback_slot_unavailable) }
                duplicateHighlightSlotIndex = null
                savedFeedbackPulse += 1
            }
        }
    }

    fun triggerSaveFavorite(argbToSave: Long) {
        commitMixedColor(argbToSave)
        val pageIdx = currentSafeCustomPageIndex
        val resultHandler = currentOnSaveFavoriteWithResult
        val result = if (resultHandler != null) {
            resultHandler(pageIdx, argbToSave)
        } else {
            val evaluated = applyCustomPaletteFavoriteAdd(
                pages = currentResolvedSlotPages,
                pageIndex = pageIdx,
                argb = argbToSave
            ).second
            if (evaluated !is CustomPaletteWriteResult.DuplicateInPage) {
                currentOnSaveFavorite(argbToSave)
            }
            evaluated
        }
        applyWriteFeedback(result)
    }

    fun triggerAssignToSlot(slotIndex: Int, argbToSave: Long) {
        commitMixedColor(argbToSave)
        val pageIdx = currentSafeCustomPageIndex
        val resultHandler = currentOnAssignColorToSlotWithResult
        val result = if (resultHandler != null) {
            resultHandler(pageIdx, slotIndex, argbToSave)
        } else {
            val evaluated = applyCustomPaletteSlotAssignment(
                pages = currentResolvedSlotPages,
                pageIndex = pageIdx,
                slotIndex = slotIndex,
                argb = argbToSave
            ).second
            if (evaluated !is CustomPaletteWriteResult.DuplicateInPage &&
                evaluated !is CustomPaletteWriteResult.InvalidSlot
            ) {
                val slotHandler = currentOnAssignColorToSlot
                if (slotHandler != null) {
                    slotHandler(slotIndex, argbToSave)
                } else {
                    currentOnSaveFavorite(argbToSave)
                }
            }
            evaluated
        }
        applyWriteFeedback(result)
    }

    val currentDropIntoBowl by rememberUpdatedState(::dropColorIntoBowl)
    val currentTapSwatch by rememberUpdatedState(::tapSwatchColor)
    val currentTriggerSave by rememberUpdatedState(::triggerSaveFavorite)
    val currentTriggerAssignToSlot by rememberUpdatedState(::triggerAssignToSlot)
    val currentOnBowlBoundsChanged by rememberUpdatedState(onBowlBoundsChanged)
    val currentOnCenterBeadDragStart by rememberUpdatedState(onCenterBeadDragStart)
    val currentOnCenterBeadDragMove by rememberUpdatedState(onCenterBeadDragMove)
    val currentOnCenterBeadDragEnd by rememberUpdatedState(onCenterBeadDragEnd)
    val currentOnCenterBeadDragCancel by rememberUpdatedState(onCenterBeadDragCancel)
    val currentOnExternalInjectedColorConsumed by rememberUpdatedState(onExternalInjectedColorConsumed)
    val currentOnExternalSelectedColorEventConsumed by rememberUpdatedState(onExternalSelectedColorEventConsumed)

    LaunchedEffect(externalInjectedColor) {
        val event = externalInjectedColor ?: return@LaunchedEffect
        if (event.first > 0 && event.first > lastConsumedExternalInjectToken) {
            lastConsumedExternalInjectToken = event.first
            currentDropIntoBowl(event.second)
            commitMixedColor(mixedArgbState.value)
            currentOnExternalInjectedColorConsumed?.invoke(event.first)
        }
    }

    LaunchedEffect(externalSelectedColorEvent) {
        val event = externalSelectedColorEvent ?: return@LaunchedEffect
        if (event.first > 0 && event.first > lastConsumedExternalSelectToken) {
            lastConsumedExternalSelectToken = event.first
            currentTapSwatch(event.second)
            commitMixedColor(mixedArgbState.value)
            currentOnExternalSelectedColorEventConsumed?.invoke(event.first)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth()
            .onGloballyPositioned { panelRootPosition = it.positionInRoot() }
            .testTag("inline_color_mixer_panel")
    ) {
        val configuration = LocalConfiguration.current
        val effectiveMaxHeight = if (constraints.hasBoundedHeight) {
            maxHeight
        } else {
            configuration.screenHeightDp.dp
        }
        val layoutSpec = computeInlineMixerLayoutSpec(
            maxWidth = maxWidth,
            maxHeight = effectiveMaxHeight,
            showInternalPaletteStrips = showInternalPaletteStrips
        )
        val bowlOuterSize = layoutSpec.bowlOuterSize
        val bowlInnerSize = layoutSpec.bowlInnerSize
        val bowlCanvasSize = layoutSpec.bowlCanvasSize
        val centerBeadSize = layoutSpec.centerBeadSize
        val sideColumnWidth = layoutSpec.sideColumnWidth
        val favoriteDropZoneHeight = layoutSpec.favoriteDropZoneHeight

        val activeSlotArgb = if (activeSlot == 0) {
            targetColorA.toArgb().toLong() and 0xFFFFFFFFL
        } else {
            targetColorB?.toArgb()?.toLong()?.and(0xFFFFFFFFL)
        }
        val isDraggingMixedBead = activeDrag?.source == DragBeadSource.MIXED_TO_FAVORITE

        val hintTextColor by animateColorAsState(
            targetValue = if (targetColorB == null && (highlightSwatchStrip || showSecondaryPromptHint)) {
                Color(0xFFFFD166)
            } else {
                Color.White.copy(alpha = 0.62f)
            },
            animationSpec = tween(durationMillis = 180),
            label = "mixerHintColor"
        )
        val effectiveHoveredSlotIndex = externalHoveredSlotIndexState?.value ?: hoveredPaletteSlotIndex
        val hintText = when {
            effectiveHoveredSlotIndex != null -> stringResource(R.string.mixer_hint_drop_to_slot, effectiveHoveredSlotIndex + 1)
            targetColorB == null -> stringResource(R.string.mixer_hint_single_pigment)
            else -> stringResource(R.string.mixer_hint_dual_pigment)
        }

        val bowlScale by animateFloatAsState(
            targetValue = if (isSwatchDragOverBowl) 1.04f else 1.0f,
            animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
            label = "bowlDropScale"
        )
        val dropZoneScale by animateFloatAsState(
            targetValue = if (isMixedDragOverFavorite) 1.07f else 1.0f,
            animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
            label = "favoriteDropZoneScale"
        )
        val stripPulseScale by animateFloatAsState(
            targetValue = if (highlightSwatchStrip && targetColorB == null) 1.02f else 1.0f,
            animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
            label = "swatchStripPulseScale"
        )
        val stripBorderColor by animateColorAsState(
            targetValue = if (highlightSwatchStrip && targetColorB == null) {
                Color(0xFFFFD166).copy(alpha = 0.85f)
            } else {
                Color.Transparent
            },
            animationSpec = tween(durationMillis = 200),
            label = "swatchStripBorderColor"
        )

        @Composable
        fun FeedbackBadge() {
            if (!showSavedBadge) return
            val (badgeColor, textColor, tag) = when (savedFeedbackTone) {
                MixerFeedbackTone.SUCCESS -> Triple(
                    MixerSaveGreen,
                    Color(0xFF9DE0AD),
                    "mixer_saved_feedback_badge"
                )
                MixerFeedbackTone.INFO -> Triple(
                    MixerAccentBlue,
                    Color(0xFFA8CCFF),
                    "mixer_reset_feedback_badge"
                )
                MixerFeedbackTone.DUPLICATE -> Triple(
                    MixerDuplicateAmber,
                    Color(0xFFFFE082),
                    "mixer_duplicate_feedback_badge"
                )
                MixerFeedbackTone.ERROR -> Triple(
                    MixerErrorRed,
                    Color(0xFFFFB3B3),
                    "mixer_error_feedback_badge"
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = badgeColor.copy(alpha = 0.24f),
                border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.72f)),
                modifier = Modifier.testTag(tag)
            ) {
                Text(
                    text = savedFeedbackLabel,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
        }

        @Composable
        fun HeaderRow(singleLineCompact: Boolean) {
            val actionIconSize = if (singleLineCompact) 17.dp else 18.dp
            val isSuccessFeedbackVisible = showSavedBadge && savedFeedbackTone == MixerFeedbackTone.SUCCESS
            val headerActionButtonModifier = if (singleLineCompact) {
                Modifier.layout { measurable, _ ->
                    val hitPx = 48.dp.roundToPx()
                    val layoutHeightPx = 32.dp.roundToPx()
                    val placeable = measurable.measure(Constraints.fixed(hitPx, hitPx))
                    layout(hitPx, layoutHeightPx) {
                        placeable.place(0, (layoutHeightPx - hitPx) / 2)
                    }
                }
            } else {
                Modifier.size(48.dp)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (singleLineCompact) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.action_color_mixer),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1
                        )
                        FeedbackBadge()
                        Text(
                            text = hintText,
                            fontSize = 11.sp,
                            color = hintTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mixer_hint_text")
                        )
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.action_color_mixer),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            FeedbackBadge()
                        }
                        Text(
                            text = hintText,
                            fontSize = 11.sp,
                            color = hintTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("mixer_hint_text")
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    IconButton(
                        onClick = { undoMixerStep() },
                        enabled = canUndo,
                        modifier = headerActionButtonModifier
                            .testTag("mixer_undo_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Undo,
                            contentDescription = stringResource(R.string.cd_mixer_undo),
                            tint = if (canUndo) Color.White.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.28f),
                            modifier = Modifier.size(actionIconSize)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .padding(horizontal = if (singleLineCompact) 4.dp else 5.dp)
                            .width(1.dp)
                            .height(if (singleLineCompact) 14.dp else 16.dp)
                            .background(Color.White.copy(alpha = 0.22f))
                            .testTag("mixer_undo_reset_divider")
                    )
                    IconButton(
                        onClick = { resetMixerBowl() },
                        enabled = canReset,
                        modifier = headerActionButtonModifier
                            .testTag("mixer_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = stringResource(R.string.cd_mixer_reset),
                            tint = if (canReset) Color.White.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.28f),
                            modifier = Modifier.size(actionIconSize)
                        )
                    }
                    IconButton(
                        onClick = { triggerSaveFavorite(mixedArgbState.value) },
                        modifier = headerActionButtonModifier
                            .testTag("mixer_save_favorite_button")
                    ) {
                        Icon(
                            imageVector = if (isSuccessFeedbackVisible) Icons.Rounded.Check else Icons.Rounded.BookmarkAdd,
                            contentDescription = stringResource(R.string.cd_mixer_save_favorite),
                            tint = if (isSuccessFeedbackVisible) MixerSaveGreen else Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(if (singleLineCompact) 17.dp else 19.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClose()
                        },
                        modifier = headerActionButtonModifier
                            .testTag("mixer_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.cd_mixer_collapse),
                            tint = Color.White.copy(alpha = 0.82f),
                            modifier = Modifier.size(if (singleLineCompact) 20.dp else 22.dp)
                        )
                    }
                }
            }
        }

        @Composable
        fun MixingBowlContent() {
            val mixerTitle = stringResource(R.string.action_color_mixer)
            Box(
                modifier = Modifier
                    .size(bowlOuterSize)
                    .onGloballyPositioned { coords ->
                        val rect = coords.boundsInRoot()
                        bowlBoundsInRoot = rect
                        currentOnBowlBoundsChanged?.invoke(rect)
                    }
                    .graphicsLayer {
                        scaleX = bowlScale
                        scaleY = bowlScale
                    }
                    .shadow(12.dp, CircleShape, ambientColor = Color(0x88000000))
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF33333A), Color(0xFF1A1A1E))
                        )
                    )
                    .border(
                        width = if (isSwatchDragOverBowl) 2.2.dp else 1.2.dp,
                        color = if (isSwatchDragOverBowl) MixerAccentBlue else Color.White.copy(alpha = 0.16f),
                        shape = CircleShape
                    )
                    .testTag("color_mixer_bowl")
                    .semantics {
                        val currentHex = String.format("#%06X", mixedArgbState.value and 0xFFFFFFL)
                        val stateDesc = if (targetColorB != null) {
                            context.getString(R.string.mixer_bowl_state_mixed, currentHex, (mixRatio * 100).toInt())
                        } else {
                            context.getString(R.string.mixer_bowl_state_single, currentHex)
                        }
                        contentDescription = context.getString(R.string.cd_mixer_bowl_state, mixerTitle, stateDesc)
                        stateDescription = stateDesc
                    }
                    .pointerInput(targetColorB) {
                        var prevAngle: Float? = null
                        var tickAccum = 0f
                        var hitBoundaryDirection = 0
                        var dragStartSnapshot: MixerBowlSnapshot? = null
                        var dragSnapshotPushed = false
                        fun finishSwirlDrag() {
                            if (dragSnapshotPushed) {
                                val startSnap = dragStartSnapshot
                                if (startSnap != null &&
                                    startSnap.isEquivalentTo(currentBowlSnapshot()) &&
                                    mixerHistory.lastOrNull()?.isEquivalentTo(startSnap) == true
                                ) {
                                    mixerHistory.removeAt(mixerHistory.lastIndex)
                                }
                            }
                            prevAngle = null
                            tickAccum = 0f
                            hitBoundaryDirection = 0
                            dragStartSnapshot = null
                            dragSnapshotPushed = false
                            isSwirlDragging = false
                            commitMixedColor(mixedArgbState.value)
                        }
                        try {
                            detectDragGestures(
                                onDragStart = {
                                    isSwirlDragging = true
                                    prevAngle = null
                                    tickAccum = 0f
                                    hitBoundaryDirection = 0
                                    dragStartSnapshot = currentBowlSnapshot()
                                    dragSnapshotPushed = false
                                },
                                onDragEnd = {
                                    finishSwirlDrag()
                                },
                                onDragCancel = {
                                    finishSwirlDrag()
                                }
                            ) { change, _ ->
                                change.consume()
                                val cx = size.width * 0.5f
                                val cy = size.height * 0.5f
                                val angle = atan2(
                                    (change.position.y - cy).toDouble(),
                                    (change.position.x - cx).toDouble()
                                ).toFloat()
                                val last = prevAngle
                                if (last != null) {
                                    var delta = angle - last
                                    if (delta > PI) delta -= (2.0 * PI).toFloat()
                                    if (delta < -PI) delta += (2.0 * PI).toFloat()
                                    swirlAngleDeg += Math.toDegrees(delta.toDouble()).toFloat()
                                    val absDelta = abs(delta)
                                    if (targetColorB != null) {
                                        val nextRatio = (mixRatio + delta * 0.14f).coerceIn(0f, 1f)
                                        val ratioChanged = abs(nextRatio - mixRatio) > 1e-4f
                                        if (ratioChanged) {
                                            if (!dragSnapshotPushed) {
                                                dragStartSnapshot?.let { mixerHistory.pushBoundedSnapshot(it) }
                                                dragSnapshotPushed = true
                                            }
                                            mixRatio = nextRatio
                                            if (nextRatio >= 1f - 1e-4f) {
                                                if (hitBoundaryDirection != 1) {
                                                    hitBoundaryDirection = 1
                                                    tickAccum = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            } else if (nextRatio <= 1e-4f) {
                                                if (hitBoundaryDirection != -1) {
                                                    hitBoundaryDirection = -1
                                                    tickAccum = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            } else {
                                                hitBoundaryDirection = 0
                                                tickAccum += absDelta
                                                if (tickAccum > 0.55f) {
                                                    tickAccum = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                        } else if (mixRatio >= 1f - 1e-4f && delta > 1e-5f) {
                                            if (hitBoundaryDirection != 1) {
                                                hitBoundaryDirection = 1
                                                tickAccum = 0f
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        } else if (mixRatio <= 1e-4f && delta < -1e-5f) {
                                            if (hitBoundaryDirection != -1) {
                                                hitBoundaryDirection = -1
                                                tickAccum = 0f
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        }
                                    } else {
                                        val nextColor = adjustSinglePigmentTone(targetColorA, delta)
                                        val colorChanged = nextColor.toArgb() != targetColorA.toArgb()
                                        val nextL = colorHslLightness(nextColor)
                                        val atUpperBound = delta > 0f && nextL >= 0.94f - 0.005f
                                        val atLowerBound = delta < 0f && nextL <= 0.06f + 0.005f
                                        if (colorChanged) {
                                            if (!dragSnapshotPushed) {
                                                dragStartSnapshot?.let { mixerHistory.pushBoundedSnapshot(it) }
                                                dragSnapshotPushed = true
                                            }
                                            targetColorA = nextColor
                                        }
                                        when {
                                            atUpperBound -> {
                                                if (hitBoundaryDirection != 1) {
                                                    hitBoundaryDirection = 1
                                                    tickAccum = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            }
                                            atLowerBound -> {
                                                if (hitBoundaryDirection != -1) {
                                                    hitBoundaryDirection = -1
                                                    tickAccum = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            }
                                            colorChanged -> {
                                                hitBoundaryDirection = 0
                                                tickAccum += absDelta
                                                if (tickAccum > 0.55f) {
                                                    tickAccum = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                        }
                                    }
                                }
                                prevAngle = angle
                            }
                        } finally {
                            if (isSwirlDragging) {
                                finishSwirlDrag()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                // Outer radial studio wheel ticks & live mixRatio indicator dot
                Canvas(modifier = Modifier.size(bowlOuterSize - 4.dp)) {
                    val r = size.minDimension * 0.5f
                    val center = Offset(size.width * 0.5f, size.height * 0.5f)
                    for (i in 0 until 24) {
                        val a = (i / 24.0) * 2.0 * PI
                        val isMajor = i % 6 == 0
                        val inner = r - if (isMajor) 8.5f else 5f
                        val outer = r - 2f
                        drawLine(
                            color = Color.White.copy(alpha = if (isMajor) 0.40f else 0.16f),
                            start = Offset(
                                center.x + (cos(a) * inner).toFloat(),
                                center.y + (sin(a) * inner).toFloat()
                            ),
                            end = Offset(
                                center.x + (cos(a) * outer).toFloat(),
                                center.y + (sin(a) * outer).toFloat()
                            ),
                            strokeWidth = if (isMajor) 1.6f else 1.0f,
                            cap = StrokeCap.Round
                        )
                    }
                    if (targetColorB != null) {
                        val indicatorRad = Math.toRadians((mixRatio * 360f - 90f).toDouble())
                        val dotR = r - 5f
                        drawCircle(
                            color = Color.White,
                            radius = 3.2f,
                            center = Offset(
                                center.x + (cos(indicatorRad) * dotR).toFloat(),
                                center.y + (sin(indicatorRad) * dotR).toFloat()
                            )
                        )
                    }
                }

                // Inner beveled porcelain mixing basin
                Box(
                    modifier = Modifier
                        .size(bowlInnerSize)
                        .clip(CircleShape)
                        .background(Color(0xFFF6F1E9))
                        .border(
                            width = 2.5.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(Color.White.copy(alpha = 0.85f), Color(0xFF9EA0AA))
                            ),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val agslShader = remember {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            android.graphics.RuntimeShader(AGSL_PIGMENT_SWIRL_SHADER)
                        } else null
                    }
                    Canvas(modifier = Modifier.size(bowlCanvasSize)) {
                        val r = size.minDimension * 0.5f
                        val center = Offset(size.width * 0.5f, size.height * 0.5f)
                        val currentDisplayMixedColor = displayMixedColorState.value
                        val currentSwirlAngleDeg = swirlAngleDeg
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                            val currentSwirlAnchors = swirlAnchorsState.value
                            agslShader.setFloatUniform("uResolution", size.width, size.height)
                            agslShader.setFloatUniform("uColorA", currentSwirlAnchors.color00.red, currentSwirlAnchors.color00.green, currentSwirlAnchors.color00.blue)
                            agslShader.setFloatUniform("uMix25", currentSwirlAnchors.color25.red, currentSwirlAnchors.color25.green, currentSwirlAnchors.color25.blue)
                            agslShader.setFloatUniform("uMix50", currentSwirlAnchors.color50.red, currentSwirlAnchors.color50.green, currentSwirlAnchors.color50.blue)
                            agslShader.setFloatUniform("uMix75", currentSwirlAnchors.color75.red, currentSwirlAnchors.color75.green, currentSwirlAnchors.color75.blue)
                            agslShader.setFloatUniform("uColorB", currentSwirlAnchors.color100.red, currentSwirlAnchors.color100.green, currentSwirlAnchors.color100.blue)
                            agslShader.setFloatUniform("uMixed", currentDisplayMixedColor.red, currentDisplayMixedColor.green, currentDisplayMixedColor.blue)
                            agslShader.setFloatUniform("uSwirlRad", Math.toRadians(currentSwirlAngleDeg.toDouble()).toFloat())
                            agslShader.setFloatUniform("uMixRatio", if (targetColorB == null) 0f else mixRatio)
                            drawCircle(
                                brush = androidx.compose.ui.graphics.ShaderBrush(agslShader),
                                radius = r,
                                center = center
                            )
                        } else {
                            // Porcelain inner bowl gradient shadow
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(Color(0xFFFAF7F0), Color(0xFFE7DFD3)),
                                    center = center,
                                    radius = r
                                ),
                                radius = r,
                                center = center
                            )

                            if (targetColorB != null) {
                                val currentDisplayColorA = displayColorAState.value
                                val currentDisplayColorB = displayColorBState.value
                                val rad = Math.toRadians(currentSwirlAngleDeg.toDouble())
                                val offsetA = Offset(
                                    center.x + (cos(rad) * r * 0.24f).toFloat(),
                                    center.y + (sin(rad) * r * 0.24f).toFloat()
                                )
                                val offsetB = Offset(
                                    center.x - (cos(rad) * r * 0.24f).toFloat(),
                                    center.y - (sin(rad) * r * 0.24f).toFloat()
                                )

                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(currentDisplayColorA.copy(alpha = 0.85f), currentDisplayColorA.copy(alpha = 0.0f)),
                                        center = offsetA,
                                        radius = r * 0.68f
                                    ),
                                    radius = r * 0.68f,
                                    center = offsetA
                                )
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(currentDisplayColorB.copy(alpha = 0.85f), currentDisplayColorB.copy(alpha = 0.0f)),
                                        center = offsetB,
                                        radius = r * 0.68f
                                    ),
                                    radius = r * 0.68f,
                                    center = offsetB
                                )
                            }

                            // Core blended pigment pool
                            drawCircle(
                                color = currentDisplayMixedColor,
                                radius = if (targetColorB == null) r * 0.72f else r * 0.56f,
                                center = center
                            )
                        }

                        // Subtle swirling glossy highlight arc
                        drawArc(
                            color = Color.White.copy(alpha = 0.42f),
                            startAngle = currentSwirlAngleDeg - 40f,
                            sweepAngle = 85f,
                            useCenter = false,
                            topLeft = Offset(center.x - r * 0.44f, center.y - r * 0.44f),
                            size = Size(r * 0.88f, r * 0.88f),
                            style = Stroke(width = 5.5f, cap = StrokeCap.Round)
                        )
                    }

                    // Center draggable mixed-color bead (isolated from outer ring swirl gesture)
                    val centerBeadDesc = stringResource(R.string.cd_mixer_center_bead)
                    var centerBeadPosInRoot by remember { mutableStateOf(Offset.Zero) }
                    Box(
                        modifier = Modifier
                            .size(centerBeadSize)
                            .onGloballyPositioned { centerBeadPosInRoot = it.positionInRoot() }
                            .shadow(6.dp, CircleShape, ambientColor = Color(0x88000000))
                            .clip(CircleShape)
                            .drawBehind {
                                drawCircle(color = logicalMixedColorState.value)
                            }
                            .border(2.dp, Color.White.copy(alpha = 0.88f), CircleShape)
                            .testTag("mixer_center_bead")
                            .semantics { contentDescription = centerBeadDesc }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val startArgb = mixedArgbState.value
                                        val startPointer = centerBeadPosInRoot + startOffset
                                        activeDrag = ActiveBeadDrag(
                                            argb = startArgb,
                                            source = DragBeadSource.MIXED_TO_FAVORITE,
                                            pointerInRoot = startPointer
                                        )
                                        currentOnCenterBeadDragStart?.invoke(startArgb, startPointer)
                                    },
                                    onDragEnd = {
                                        val drag = activeDrag
                                        if (drag != null && drag.source == DragBeadSource.MIXED_TO_FAVORITE) {
                                            val handledExternally = currentOnCenterBeadDragEnd?.invoke(
                                                drag.argb,
                                                drag.pointerInRoot
                                            ) == true
                                            if (!handledExternally) {
                                                val targetSlot = if (showInternalPaletteStrips) {
                                                    findHoveredPaletteSlot(drag.pointerInRoot)
                                                } else {
                                                    null
                                                }
                                                if (targetSlot != null) {
                                                    currentTriggerAssignToSlot(targetSlot, drag.argb)
                                                } else if (!currentFavoriteBounds.isEmpty &&
                                                    currentFavoriteBounds.inflate(24f).contains(drag.pointerInRoot)
                                                ) {
                                                    currentTriggerSave(drag.argb)
                                                }
                                            }
                                        } else {
                                            currentOnCenterBeadDragCancel?.invoke()
                                        }
                                        activeDrag = null
                                    },
                                    onDragCancel = {
                                        currentOnCenterBeadDragCancel?.invoke()
                                        activeDrag = null
                                    }
                                ) { change, _ ->
                                    change.consume()
                                    val nextPointer = centerBeadPosInRoot + change.position
                                    activeDrag = activeDrag?.copy(
                                        pointerInRoot = nextPointer
                                    )
                                    currentOnCenterBeadDragMove?.invoke(nextPointer)
                                }
                            }
                    ) {
                        // Subtle ceramic gloss dot
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(Color.White.copy(alpha = 0.36f), Color.Transparent),
                                    center = Offset(size.width * 0.34f, size.height * 0.30f),
                                    radius = size.minDimension * 0.45f
                                )
                            )
                        }
                    }
                }
            }
        }

        @Composable
        fun FavoriteDropZone(compactHorizontal: Boolean, modifier: Modifier = Modifier) {
            Surface(
                onClick = { triggerSaveFavorite(mixedArgbState.value) },
                shape = RoundedCornerShape(if (compactHorizontal) 12.dp else 14.dp),
                color = if (isMixedDragOverFavorite) {
                    MixerSaveGreen.copy(alpha = 0.26f)
                } else {
                    Color(0xFF2D2D35)
                },
                border = BorderStroke(
                    width = if (isMixedDragOverFavorite) 1.8.dp else 1.dp,
                    color = if (isMixedDragOverFavorite) MixerSaveGreen else Color.White.copy(alpha = 0.16f)
                ),
                modifier = modifier
                    .then(
                        if (compactHorizontal) {
                            Modifier.height(34.dp)
                        } else {
                            Modifier
                                .width(sideColumnWidth)
                                .height(favoriteDropZoneHeight)
                        }
                    )
                    .onGloballyPositioned { favoriteDropZoneBoundsInRoot = it.boundsInRoot() }
                    .graphicsLayer {
                        scaleX = dropZoneScale
                        scaleY = dropZoneScale
                    }
                    .testTag("mixer_favorite_drop_zone")
            ) {
                if (compactHorizontal) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkAdd,
                            contentDescription = stringResource(R.string.cd_mixer_favorite_slot),
                            tint = if (isMixedDragOverFavorite) MixerSaveGreen else Color.White.copy(alpha = 0.82f),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(
                                if (isMixedDragOverFavorite) R.string.mixer_drop_release_save else R.string.mixer_drop_drag_to_save
                            ),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isMixedDragOverFavorite) Color(0xFF9DE0AD) else Color.White.copy(alpha = 0.78f),
                            maxLines = 1
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkAdd,
                            contentDescription = stringResource(R.string.cd_mixer_favorite_slot),
                            tint = if (isMixedDragOverFavorite) MixerSaveGreen else Color.White.copy(alpha = 0.82f),
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(
                                if (isMixedDragOverFavorite) R.string.mixer_drop_release_save else R.string.mixer_drop_drag_to_save
                            ),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isMixedDragOverFavorite) Color(0xFF9DE0AD) else Color.White.copy(alpha = 0.78f),
                            maxLines = 1
                        )
                        // Mini preview of up to 3 saved favorites
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val previewFavs = favoriteColors.take(3)
                            if (previewFavs.isEmpty()) {
                                repeat(3) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .border(0.8.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                                    )
                                }
                            } else {
                                previewFavs.forEach { favArgb ->
                                    Box(
                                        modifier = Modifier
                                            .size(13.dp)
                                            .clip(CircleShape)
                                            .background(Color(favArgb))
                                            .border(0.8.dp, Color.White.copy(alpha = 0.6f), CircleShape)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        @Composable
        fun SwatchStripRow() {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = stripPulseScale
                        scaleY = stripPulseScale
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (highlightSwatchStrip && targetColorB == null) {
                            Color(0x22FFD166)
                        } else {
                            Color.Transparent
                        }
                    )
                    .border(
                        width = if (highlightSwatchStrip && targetColorB == null) 1.2.dp else 0.dp,
                        color = stripBorderColor,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 2.dp, vertical = 0.dp)
                    .testTag("mixer_swatch_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                baseChoices.forEach { argb ->
                    val swatchColor = Color(argb)
                    val isSlotColor = argb == activeSlotArgb
                    val isFavorite = argb in favoriteSet
                    val swatchHex = String.format("%06X", argb and 0xFFFFFFL)
                    val swatchDesc = if (isFavorite) {
                        stringResource(R.string.cd_mixer_favorite_swatch, swatchHex)
                    } else {
                        stringResource(R.string.cd_mixer_swatch, swatchHex)
                    }
                    val useThisColorLabel = stringResource(R.string.common_use_this_color)
                    var beadPosInRoot by remember { mutableStateOf(Offset.Zero) }

                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { beadPosInRoot = it.positionInRoot() }
                            .minimumInteractiveComponentSize()
                            .size(48.dp)
                            .testTag("mixer_swatch_$swatchHex")
                            .semantics {
                                role = Role.Button
                                contentDescription = swatchDesc
                                onClick(label = useThisColorLabel) {
                                    currentTapSwatch(argb)
                                    true
                                }
                            }
                            .pointerInput(argb) {
                                val touchSlop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var totalDx = 0f
                                    var totalDy = 0f
                                    var draggingBead = false
                                    var handedToScroll = false
                                    var lastPos = down.position

                                    // Phase 1: wait for tap, upward drag (lift to bowl), horizontal scroll, or long-press lift
                                    while (true) {
                                        val event = withTimeoutOrNull(260L) {
                                            awaitPointerEvent()
                                        }
                                        if (event == null) {
                                            // Long-press timeout elapsed while stationary -> lift bead into drag mode
                                            draggingBead = true
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            activeDrag = ActiveBeadDrag(
                                                argb = argb,
                                                source = DragBeadSource.SWATCH_TO_BOWL,
                                                pointerInRoot = beadPosInRoot + lastPos
                                            )
                                            break
                                        }
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                            ?: break
                                        if (!change.pressed) {
                                            // Released cleanly without dragging -> tap selects/chains pigment
                                            if (!change.isConsumed) {
                                                currentTapSwatch(argb)
                                            }
                                            return@awaitEachGesture
                                        }
                                        val delta = change.positionChange()
                                        totalDx += delta.x
                                        totalDy += delta.y
                                        lastPos = change.position

                                        val absX = abs(totalDx)
                                        val absY = abs(totalDy)
                                        if (totalDy < 0f && absY >= touchSlop * 0.5f && absY >= absX * 0.42f) {
                                            // Upward or upward-diagonal drag toward bowl -> claim gesture & lift bead
                                            change.consume()
                                            draggingBead = true
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            activeDrag = ActiveBeadDrag(
                                                argb = argb,
                                                source = DragBeadSource.SWATCH_TO_BOWL,
                                                pointerInRoot = beadPosInRoot + change.position
                                            )
                                            break
                                        } else if (absX >= touchSlop && absY < absX * 0.42f) {
                                            // Primarily horizontal drag -> yield cleanly to horizontalScroll
                                            handedToScroll = true
                                            break
                                        }
                                    }

                                    if (handedToScroll || !draggingBead) return@awaitEachGesture

                                    // Phase 2: track floating pigment bead until release
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                            ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            val releasePoint = beadPosInRoot + change.position
                                            if (!currentBowlBounds.isEmpty &&
                                                currentBowlBounds.inflate(20f).contains(releasePoint)
                                            ) {
                                                currentDropIntoBowl(argb)
                                            }
                                            activeDrag = null
                                            break
                                        }
                                        change.consume()
                                        activeDrag = activeDrag?.copy(
                                            pointerInRoot = beadPosInRoot + change.position
                                        )
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .then(
                                    if (isSlotColor) {
                                        Modifier
                                            .border(2.dp, Color.White, CircleShape)
                                            .padding(3.dp)
                                    } else if (isFavorite) {
                                        Modifier
                                            .border(1.4.dp, Color(0xFFFFD166).copy(alpha = 0.85f), CircleShape)
                                            .padding(2.dp)
                                    } else {
                                        Modifier.padding(1.5.dp)
                                    }
                                )
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(0.9.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                        )
                    }
                }
            }
        }

        @Composable
        fun PaletteSlotStripRow(modifier: Modifier = Modifier) {
            val hasMultiplePages = resolvedSlotPages.size > 1
            val canGoPrev = safeCustomPageIndex > 0
            val canGoNext = safeCustomPageIndex < resolvedSlotPages.lastIndex
            Row(
                modifier = modifier
                    .background(
                        color = if (isDraggingMixedBead) Color(0xFF2E323A) else Color(0xFF26262C),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .border(
                        width = if (isDraggingMixedBead) 1.dp else 0.7.dp,
                        color = if (isDraggingMixedBead) {
                            MixerSaveGreen.copy(alpha = 0.55f)
                        } else {
                            Color.White.copy(alpha = 0.12f)
                        },
                        shape = RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = if (layoutSpec.isCompactWidth) 6.dp else 8.dp, vertical = 4.dp)
                    .testTag("mixer_palette_slot_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (hasMultiplePages) {
                    val prevPageDesc = stringResource(R.string.cd_mixer_prev_palette_page)
                    val nextPageDesc = stringResource(R.string.cd_mixer_next_palette_page)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.testTag("mixer_palette_page_switcher")
                    ) {
                        Box(
                            modifier = Modifier
                                .layout { measurable, _ ->
                                    val hitPx = 48.dp.roundToPx()
                                    val layoutWPx = 24.dp.roundToPx()
                                    val layoutHPx = 26.dp.roundToPx()
                                    val placeable = measurable.measure(Constraints.fixed(hitPx, hitPx))
                                    layout(layoutWPx, layoutHPx) {
                                        placeable.place(
                                            x = (layoutWPx - hitPx) / 2,
                                            y = (layoutHPx - hitPx) / 2
                                        )
                                    }
                                }
                                .clip(CircleShape)
                                .clickable(enabled = canGoPrev, role = Role.Button) {
                                    selectCustomPage(safeCustomPageIndex - 1)
                                }
                                .semantics { contentDescription = prevPageDesc }
                                .testTag("mixer_palette_prev_page_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (canGoPrev) Color(0xFF3A3A44) else Color.Transparent
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronLeft,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = if (canGoPrev) 0.9f else 0.28f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        Text(
                            text = "${safeCustomPageIndex + 1}/${resolvedSlotPages.size}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDraggingMixedBead) Color(0xFF9DE0AD) else Color.White.copy(alpha = 0.84f),
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .widthIn(min = 24.dp)
                                .testTag("mixer_palette_page_indicator")
                        )
                        Box(
                            modifier = Modifier
                                .layout { measurable, _ ->
                                    val hitPx = 48.dp.roundToPx()
                                    val layoutWPx = 24.dp.roundToPx()
                                    val layoutHPx = 26.dp.roundToPx()
                                    val placeable = measurable.measure(Constraints.fixed(hitPx, hitPx))
                                    layout(layoutWPx, layoutHPx) {
                                        placeable.place(
                                            x = (layoutWPx - hitPx) / 2,
                                            y = (layoutHPx - hitPx) / 2
                                        )
                                    }
                                }
                                .clip(CircleShape)
                                .clickable(enabled = canGoNext, role = Role.Button) {
                                    selectCustomPage(safeCustomPageIndex + 1)
                                }
                                .semantics { contentDescription = nextPageDesc }
                                .testTag("mixer_palette_next_page_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (canGoNext) Color(0xFF3A3A44) else Color.Transparent
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = if (canGoNext) 0.9f else 0.28f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = stringResource(
                            if (isDraggingMixedBead) R.string.mixer_palette_drag_to_slot else R.string.mixer_palette_slot_label
                        ),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isDraggingMixedBead) Color(0xFF9DE0AD) else Color.White.copy(alpha = 0.60f),
                        maxLines = 1,
                        modifier = Modifier.testTag("mixer_palette_page_indicator")
                    )
                }
                Spacer(
                    modifier = Modifier.width(
                        when {
                            hasMultiplePages -> 12.dp
                            layoutSpec.isCompactWidth -> 4.dp
                            else -> 6.dp
                        }
                    )
                )
                BoxWithConstraints(modifier = Modifier.weight(1f)) {
                    val slotSize = if (layoutSpec.isCompactWidth || layoutSpec.isCompactHeight) 22.dp else 24.dp
                    val visualSlotOuter = slotSize + 4.dp
                    val slotPitch = maxWidth / resolvedSlotCount
                    val slotHitWidth = minOf(48.dp, slotPitch).coerceAtLeast(visualSlotOuter)
                    val slotHitHeight = maxOf(48.dp, visualSlotOuter)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (slotIdx in 0 until resolvedSlotCount) {
                            val slotColorArgb = activePageSlots.getOrNull(slotIdx)
                            val isHovered = hoveredPaletteSlotIndex == slotIdx
                            val isDuplicateHighlighted = duplicateHighlightSlotIndex == slotIdx
                            val slotScale by animateFloatAsState(
                                targetValue = when {
                                    isHovered -> 1.24f
                                    isDuplicateHighlighted -> 1.22f
                                    else -> 1.0f
                                },
                                animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                label = "paletteSlotDropScale_$slotIdx"
                            )
                            val slotDescription = when {
                                isDuplicateHighlighted -> stringResource(R.string.cd_mixer_palette_slot_duplicate, slotIdx + 1)
                                slotColorArgb != null -> stringResource(R.string.cd_mixer_palette_slot, slotIdx + 1)
                                else -> stringResource(R.string.cd_mixer_palette_slot_empty, slotIdx + 1)
                            }
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .layout { measurable, _ ->
                                            val visualPx = visualSlotOuter.roundToPx().coerceAtLeast(1)
                                            val hitWPx = slotHitWidth.roundToPx().coerceAtLeast(visualPx)
                                            val hitHPx = slotHitHeight.roundToPx().coerceAtLeast(visualPx)
                                            val placeable = measurable.measure(Constraints.fixed(hitWPx, hitHPx))
                                            layout(visualPx, visualPx) {
                                                placeable.place(
                                                    x = (visualPx - hitWPx) / 2,
                                                    y = (visualPx - hitHPx) / 2
                                                )
                                            }
                                        }
                                        .onGloballyPositioned { slotBoundsInRoot[slotIdx] = it.boundsInRoot() }
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) {
                                            if (slotColorArgb != null) {
                                                currentTapSwatch(slotColorArgb)
                                            } else {
                                                currentTriggerAssignToSlot(slotIdx, mixedArgbState.value)
                                            }
                                        }
                                        .testTag("mixer_palette_slot_$slotIdx")
                                        .semantics {
                                            contentDescription = slotDescription
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(visualSlotOuter)
                                            .graphicsLayer {
                                                scaleX = slotScale
                                                scaleY = slotScale
                                            }
                                            .clip(CircleShape)
                                            .then(
                                                when {
                                                    isHovered -> Modifier
                                                        .border(2.dp, MixerSaveGreen, CircleShape)
                                                        .padding(2.dp)
                                                    isDuplicateHighlighted -> Modifier
                                                        .border(2.2.dp, MixerDuplicateAmber, CircleShape)
                                                        .padding(2.dp)
                                                    else -> Modifier.padding(2.dp)
                                                }
                                            )
                                            .clip(CircleShape)
                                            .background(
                                                if (slotColorArgb != null) Color(slotColorArgb) else Color(0xFF34343D)
                                            )
                                            .border(
                                                width = if (isHovered || isDuplicateHighlighted) 1.2.dp else 0.9.dp,
                                                color = when {
                                                    isHovered -> Color.White
                                                    isDuplicateHighlighted -> MixerDuplicateAmber
                                                    slotColorArgb != null -> Color.White.copy(alpha = 0.35f)
                                                    else -> Color.White.copy(alpha = 0.24f)
                                                },
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (slotColorArgb == null) {
                                            Icon(
                                                imageVector = Icons.Rounded.Add,
                                                contentDescription = null,
                                                tint = if (isHovered) MixerSaveGreen else Color.White.copy(alpha = 0.55f),
                                                modifier = Modifier.size(12.dp)
                                            )
                                        } else if (isDuplicateHighlighted) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(MixerDuplicateAmber)
                                                    .testTag("mixer_palette_slot_duplicate_marker_$slotIdx")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val slotALabel = stringResource(R.string.mixer_slot_base_a)
        val slotBLabel = stringResource(
            if (targetColorB == null) R.string.mixer_slot_secondary_pending else R.string.mixer_slot_secondary_b
        )
        if (layoutSpec.isDualColumn) {
            if (!showInternalPaletteStrips) {
                // Streamlined landscape dual-column layout above coexisting HorizontalPager palette strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("inline_color_mixer_dual_column"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MixingBowlContent()
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HeaderRow(singleLineCompact = true)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CompactPigmentSlotChip(
                                label = slotALabel,
                                color = targetColorA,
                                selected = activeSlot == 0,
                                testTag = "mixer_slot_a",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    activeSlot = 0
                                }
                            )
                            CompactPigmentSlotChip(
                                label = slotBLabel,
                                color = targetColorB,
                                selected = activeSlot == 1,
                                testTag = "mixer_slot_b",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    activeSlot = 1
                                }
                            )
                            FavoriteDropZone(compactHorizontal = true)
                        }
                    }
                }
            } else {
                // Landscape compact dual-column layout: left bowl + A/B chips, right header + swatches + slots
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("inline_color_mixer_dual_column"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.width(bowlOuterSize + 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        MixingBowlContent()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CompactPigmentSlotChip(
                                label = slotALabel,
                                color = targetColorA,
                                selected = activeSlot == 0,
                                testTag = "mixer_slot_a",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    activeSlot = 0
                                }
                            )
                            CompactPigmentSlotChip(
                                label = slotBLabel,
                                color = targetColorB,
                                selected = activeSlot == 1,
                                testTag = "mixer_slot_b",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    activeSlot = 1
                                }
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HeaderRow(singleLineCompact = true)
                        SwatchStripRow()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PaletteSlotStripRow(modifier = Modifier.weight(1f))
                            FavoriteDropZone(compactHorizontal = true)
                        }
                    }
                }
            }
        } else if (layoutSpec.isCompactHeight) {
            // Narrow & short split-screen fallback: pinned compact header + locally scrollable shrunk single-column body
            val reservedBottomHeight = if (showInternalPaletteStrips) 108.dp else 172.dp
            val maxSplitPanelHeight = (effectiveMaxHeight - reservedBottomHeight)
                .coerceAtLeast(136.dp)
                .coerceAtMost(effectiveMaxHeight)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSplitPanelHeight)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("inline_color_mixer_compact_scroll_column"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                HeaderRow(singleLineCompact = true)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .testTag("inline_color_mixer_scroll_body"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.width(sideColumnWidth),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            CompactPigmentSlotChip(
                                label = slotALabel,
                                color = targetColorA,
                                selected = activeSlot == 0,
                                testTag = "mixer_slot_a",
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    activeSlot = 0
                                }
                            )
                            CompactPigmentSlotChip(
                                label = slotBLabel,
                                color = targetColorB,
                                selected = activeSlot == 1,
                                testTag = "mixer_slot_b",
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    activeSlot = 1
                                }
                            )
                        }
                        MixingBowlContent()
                        FavoriteDropZone(compactHorizontal = false)
                    }
                    if (showInternalPaletteStrips) {
                        SwatchStripRow()
                        PaletteSlotStripRow(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        } else {
            // Portrait / tall screen vertical layout
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HeaderRow(singleLineCompact = false)

                // 2. Compact Middle Studio Stage: [A/B Pigment Chips] [Mixing Bowl] [Favorite Drop Slot]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left column: Pigment A & Pigment B status chips
                    Column(
                        modifier = Modifier.width(sideColumnWidth),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        CompactPigmentSlotChip(
                            label = slotALabel,
                            color = targetColorA,
                            selected = activeSlot == 0,
                            testTag = "mixer_slot_a",
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activeSlot = 0
                            }
                        )
                        CompactPigmentSlotChip(
                            label = slotBLabel,
                            color = targetColorB,
                            selected = activeSlot == 1,
                            testTag = "mixer_slot_b",
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activeSlot = 1
                            }
                        )
                    }

                    // Center: Tactile Studio Mixing Wheel (148dp–172dp)
                    MixingBowlContent()

                    // Right column: Favorite Color Drop Zone (drag center bead here to save without closing)
                    FavoriteDropZone(compactHorizontal = false)
                }

                if (showInternalPaletteStrips) {
                    // 3. Bottom Scrollable Pigment Bead Strip (favorites first, deduplicated; drag up or tap into bowl)
                    SwatchStripRow()

                    // 4. Compact Bottom Palette Slot Strip: drag center mixed bead directly onto a specific slot
                    PaletteSlotStripRow(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        // Floating dragged pigment bead overlay rendered cleanly above the entire inline panel
        // (suppressed when embedded in PhysicalToolTray, which renders the unified top-level floating bead)
        if (currentOnCenterBeadDragStart == null) {
            activeDrag?.let { drag ->
                val beadDiameterPx = with(density) { 36.dp.toPx() }
                val localOffset = drag.pointerInRoot - panelRootPosition
                Box(
                    modifier = Modifier
                        .zIndex(10f)
                        .offset {
                            IntOffset(
                                x = (localOffset.x - beadDiameterPx * 0.5f).roundToInt(),
                                y = (localOffset.y - beadDiameterPx * 0.5f).roundToInt()
                            )
                        }
                        .size(36.dp)
                        .shadow(10.dp, CircleShape, ambientColor = Color(0xAA000000))
                        .clip(CircleShape)
                        .background(Color(drag.argb))
                        .border(2.2.dp, Color.White, CircleShape)
                        .testTag("mixer_floating_drag_bead")
                )
            }
        }
    }
}

@Composable
private fun CompactPigmentSlotChip(
    label: String,
    color: Color?,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit
) {
    val chipScale by animateFloatAsState(
        targetValue = if (selected) 1.04f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "compactPigmentChipScale"
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) Color(0xFF34343D) else Color(0xFF2B2B31),
        border = BorderStroke(
            width = if (selected) 1.4.dp else 0.9.dp,
            color = if (selected) MixerAccentBlue else Color.White.copy(alpha = 0.14f)
        ),
        modifier = modifier
            .graphicsLayer {
                scaleX = chipScale
                scaleY = chipScale
            }
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (color != null) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(1.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .border(1.1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                )
            }
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal const val AGSL_PIGMENT_SWIRL_SHADER = """
    uniform float2 uResolution;
    uniform float3 uColorA;
    uniform float3 uMix25;
    uniform float3 uMix50;
    uniform float3 uMix75;
    uniform float3 uColorB;
    uniform float3 uMixed;
    uniform float uSwirlRad;
    uniform float uMixRatio;

    float3 sampleSubtractiveRamp(float t) {
        float tc = clamp(t, 0.0, 1.0);
        if (tc <= 0.25) {
            return mix(uColorA, uMix25, tc * 4.0);
        } else if (tc <= 0.50) {
            return mix(uMix25, uMix50, (tc - 0.25) * 4.0);
        } else if (tc <= 0.75) {
            return mix(uMix50, uMix75, (tc - 0.50) * 4.0);
        } else {
            return mix(uMix75, uColorB, (tc - 0.75) * 4.0);
        }
    }

    half4 main(float2 fragCoord) {
        float2 uv = (fragCoord - 0.5 * uResolution) / (0.5 * min(uResolution.x, uResolution.y));
        float dist = length(uv);

        // Porcelain rim base
        float3 porcelain = mix(float3(0.98, 0.968, 0.94), float3(0.905, 0.875, 0.825), clamp(dist, 0.0, 1.0));

        // Spiral fluid vortex distortion driven by user finger swirl angle
        float twist = uSwirlRad + (1.0 - clamp(dist, 0.0, 1.0)) * 3.8;
        float c = cos(twist);
        float s = sin(twist);
        float2 rot = float2(uv.x * c - uv.y * s, uv.x * s + uv.y * c);

        float ribbon = 0.5 + 0.5 * sin(rot.x * 4.5 + sin(rot.y * 3.5) * 1.4);
        float3 swirled = sampleSubtractiveRamp(clamp(mix(ribbon, uMixRatio, 0.45), 0.0, 1.0));

        // Core blended puddle smoothly merges swirling ribbons into exact mixed pigment
        float coreMask = 1.0 - smoothstep(0.28, 0.72, dist);
        float3 pigment = mix(swirled, uMixed, coreMask * 0.78);

        // Soft watercolor edge against porcelain ceramic wall
        float puddleAlpha = 1.0 - smoothstep(0.76, 0.94, dist);
        float3 col = mix(porcelain, pigment, puddleAlpha);

        // Subtle wet specular sheen
        float sheen = smoothstep(0.55, 0.98, dot(normalize(float3(uv, 0.85)), normalize(float3(-0.35, -0.45, 0.82))));
        col += float3(0.11) * sheen * puddleAlpha;

        return half4(half3(col), 1.0);
    }
"""
