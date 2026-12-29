package com.example.ui.canvas

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure, deterministic geometry & gesture arbitration helpers for the iOS Paper-style
 * translucent physical canvas ruler:
 * - Local-frame OBB hit-testing and two-finger gesture arbitration
 * - ±3° magnetic angle snapping at 0° / 45° / 90° / 135° / 180°
 * - Long-edge proximity locking (< 24.dp) and orthogonal point projection
 */
data class CanvasRulerState(
    val active: Boolean = false,
    val centerX: Float = 0f,
    val centerY: Float = 0f,
    val angleDeg: Float = 0f,
    val halfLengthPx: Float = 0f,
    val halfThicknessPx: Float = 0f
)

object CanvasRulerMath {

    const val SNAP_THRESHOLD_DEG = 3.0f
    const val EDGE_LOCK_THRESHOLD_DP = 24f
    const val RULER_HALF_THICKNESS_DP = 26f
    const val MIN_RULER_HALF_THICKNESS_DP = 18f
    const val MAX_RULER_HALF_THICKNESS_DP = 36f
    const val MIN_RULER_HALF_LENGTH_DP = 96f
    const val MAX_RULER_HALF_LENGTH_VIEWPORT_RATIO = 2.5f
    const val MIN_VIEWPORT_SCALE = 0.01f
    const val TWO_FINGER_HIT_PADDING_DP = 28f

    val SNAP_TARGETS_DEG: FloatArray = floatArrayOf(0f, 45f, 90f, 135f, 180f)

    /**
     * Maps a paper/world-space point (canvasX, canvasY) to screen-space coordinates under
     * the active canvas viewport transform (viewScale, offsetX, offsetY).
     */
    fun canvasToScreenPoint(
        canvasX: Float,
        canvasY: Float,
        viewScale: Float,
        offsetX: Float,
        offsetY: Float
    ): Pair<Float, Float> {
        val safeScale = if (viewScale.isFinite()) viewScale.coerceAtLeast(MIN_VIEWPORT_SCALE) else 1f
        val safeOx = if (offsetX.isFinite()) offsetX else 0f
        val safeOy = if (offsetY.isFinite()) offsetY else 0f
        return (canvasX * safeScale + safeOx) to (canvasY * safeScale + safeOy)
    }

    /**
     * Inverse mapping from screen-space coordinates (screenX, screenY) back to paper/world-space
     * coordinates under the active canvas viewport transform (viewScale, offsetX, offsetY).
     */
    fun screenToCanvasPoint(
        screenX: Float,
        screenY: Float,
        viewScale: Float,
        offsetX: Float,
        offsetY: Float
    ): Pair<Float, Float> {
        val safeScale = if (viewScale.isFinite()) viewScale.coerceAtLeast(MIN_VIEWPORT_SCALE) else 1f
        val safeOx = if (offsetX.isFinite()) offsetX else 0f
        val safeOy = if (offsetY.isFinite()) offsetY else 0f
        return ((screenX - safeOx) / safeScale) to ((screenY - safeOy) / safeScale)
    }

    /**
     * Projects a paper/world-anchored [CanvasRulerState] into screen-space coordinates for
     * overlay rendering, hit-testing, and edge snapping. The center anchor tracks the canvas
     * viewport transform deterministically while half-thickness and half-length are clamped
     * in screen density at extreme zoom factors so the ruler stays readable and grabbable.
     */
    fun projectStateToScreen(
        worldState: CanvasRulerState,
        viewScale: Float,
        offsetX: Float,
        offsetY: Float,
        density: Float,
        viewWidth: Float = 0f,
        viewHeight: Float = 0f
    ): CanvasRulerState {
        val safeScale = if (viewScale.isFinite()) viewScale.coerceAtLeast(MIN_VIEWPORT_SCALE) else 1f
        val safeDensity = if (density.isFinite()) density.coerceAtLeast(1f) else 1f
        val (screenCx, screenCy) = canvasToScreenPoint(
            canvasX = worldState.centerX,
            canvasY = worldState.centerY,
            viewScale = safeScale,
            offsetX = offsetX,
            offsetY = offsetY
        )
        if (worldState.halfLengthPx <= 0f || worldState.halfThicknessPx <= 0f) {
            return worldState.copy(centerX = screenCx, centerY = screenCy)
        }
        if (abs(safeScale - 1f) < 1e-4f) {
            return worldState.copy(centerX = screenCx, centerY = screenCy)
        }
        val minHalfThick = minOf(worldState.halfThicknessPx, MIN_RULER_HALF_THICKNESS_DP * safeDensity)
        val maxHalfThick = maxOf(worldState.halfThicknessPx, MAX_RULER_HALF_THICKNESS_DP * safeDensity)
        val screenHalfThick = (worldState.halfThicknessPx * safeScale).coerceIn(minHalfThick, maxHalfThick)

        val minHalfLen = minOf(worldState.halfLengthPx, MIN_RULER_HALF_LENGTH_DP * safeDensity)
        val viewportMaxLen = if (viewWidth > 0f && viewHeight > 0f) {
            maxOf(viewWidth, viewHeight) * MAX_RULER_HALF_LENGTH_VIEWPORT_RATIO
        } else {
            worldState.halfLengthPx * MAX_RULER_HALF_LENGTH_VIEWPORT_RATIO
        }
        val maxHalfLen = maxOf(worldState.halfLengthPx, viewportMaxLen)
        val screenHalfLen = (worldState.halfLengthPx * safeScale).coerceIn(minHalfLen, maxHalfLen)

        return worldState.copy(
            centerX = screenCx,
            centerY = screenCy,
            halfLengthPx = screenHalfLen,
            halfThicknessPx = screenHalfThick
        )
    }

    /**
     * Projects a main-viewport screen-space [CanvasRulerState] into the circular zoom loupe's
     * screen-space coordinate frame centered at ([loupeCenterX], [loupeCenterY]) with optical
     * [magnification]. Half-length and half-thickness scale linearly by [magnification] without
     * re-clamping so both long edges map back to the exact same world coordinates as the main
     * viewport ruler.
     */
    fun projectScreenStateToLoupe(
        screenState: CanvasRulerState,
        loupeCenterX: Float,
        loupeCenterY: Float,
        magnification: Float
    ): CanvasRulerState {
        val safeMag = if (magnification.isFinite()) magnification.coerceAtLeast(1f) else 1f
        val safeLoupeCx = if (loupeCenterX.isFinite()) loupeCenterX else 0f
        val safeLoupeCy = if (loupeCenterY.isFinite()) loupeCenterY else 0f
        val loupeRulerCx = safeLoupeCx + (screenState.centerX - safeLoupeCx) * safeMag
        val loupeRulerCy = safeLoupeCy + (screenState.centerY - safeLoupeCy) * safeMag
        return screenState.copy(
            centerX = loupeRulerCx,
            centerY = loupeRulerCy,
            halfLengthPx = screenState.halfLengthPx * safeMag,
            halfThicknessPx = screenState.halfThicknessPx * safeMag
        )
    }

    enum class RulerEdge(val normalSign: Float) {
        POSITIVE(1f),
        NEGATIVE(-1f)
    }

    data class AngleSnapResult(
        val angleDeg: Float,
        val snapped: Boolean,
        val snappedTargetDeg: Float?
    )

    /**
     * Normalizes any angle in degrees into [0f, 180f), matching the 180° rotational symmetry
     * of a straightedge ruler.
     */
    fun normalizeAngleDeg(angleDeg: Float): Float {
        if (!angleDeg.isFinite()) return 0f
        val mod = ((angleDeg % 180f) + 180f) % 180f
        return if (mod >= 180f || mod == -0f) 0f else mod
    }

    /**
     * Applies ±[thresholdDeg] magnetic snapping to 0°/45°/90°/135°/180°.
     * Because 180° is geometrically identical to 0° for a symmetric straightedge,
     * angles within ±threshold of 180° snap cleanly to 0° so crossing horizontal
     * behaves as a single seamless detent.
     */
    fun snapAngle(
        rawAngleDeg: Float,
        thresholdDeg: Float = SNAP_THRESHOLD_DEG
    ): AngleSnapResult {
        val normalized = normalizeAngleDeg(rawAngleDeg)
        val safeThreshold = thresholdDeg.coerceAtLeast(0f)
        for (target in SNAP_TARGETS_DEG) {
            if (abs(normalized - target) <= safeThreshold) {
                val canonical = if (target >= 180f) 0f else target
                return AngleSnapResult(
                    angleDeg = canonical,
                    snapped = true,
                    snappedTargetDeg = canonical
                )
            }
        }
        return AngleSnapResult(
            angleDeg = normalized,
            snapped = false,
            snappedTargetDeg = null
        )
    }

    /**
     * Formats the ruler angle for the centered readout badge (e.g., "0°", "45°", "90°", "135°").
     */
    fun formatAngleLabel(angleDeg: Float): String {
        val normalized = normalizeAngleDeg(angleDeg)
        val rounded = normalized.roundToInt() % 180
        return "${rounded}°"
    }

    /**
     * Transforms a point (x, y) into the ruler's local (along, across) frame, where
     * `along` runs along the ruler length and `across` runs perpendicular to the long edges.
     */
    fun toLocalCoords(
        x: Float,
        y: Float,
        state: CanvasRulerState
    ): Pair<Float, Float> {
        val rad = state.angleDeg.toDouble() * PI / 180.0
        val ux = cos(rad).toFloat()
        val uy = sin(rad).toFloat()
        val nx = -uy
        val ny = ux
        val dx = x - state.centerX
        val dy = y - state.centerY
        val along = dx * ux + dy * uy
        val across = dx * nx + dy * ny
        return along to across
    }

    /**
     * Returns true if (x, y) lies strictly inside the physical ruler body
     * (`abs(along) <= halfLengthPx` and `abs(across) <= halfThicknessPx`).
     */
    fun isPointInsideRulerBody(
        x: Float,
        y: Float,
        state: CanvasRulerState
    ): Boolean {
        if (!state.active || state.halfLengthPx <= 0f || state.halfThicknessPx <= 0f) return false
        val (along, across) = toLocalCoords(x, y, state)
        return abs(along) <= state.halfLengthPx && abs(across) <= state.halfThicknessPx
    }

    /**
     * Returns true if (x, y) lies inside the ruler's oriented bounding box expanded by [paddingPx].
     */
    fun isPointOnRuler(
        x: Float,
        y: Float,
        state: CanvasRulerState,
        paddingPx: Float = 0f
    ): Boolean {
        if (!state.active || state.halfLengthPx <= 0f || state.halfThicknessPx <= 0f) return false
        val safePad = paddingPx.coerceAtLeast(0f)
        val (along, across) = toLocalCoords(x, y, state)
        return abs(along) <= state.halfLengthPx + safePad &&
            abs(across) <= state.halfThicknessPx + safePad
    }

    /**
     * Arbitrates whether a two-finger touch should be owned by the physical ruler instead of
     * canvas pinch-zoom/pan. Requires either both fingers on/near the ruler body, or at least
     * one finger on/near the ruler together with their midpoint on/near the ruler, preventing
     * wide canvas pinches that merely straddle the ruler from falsely grabbing it.
     */
    fun isTwoFingerGestureHittingRuler(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        state: CanvasRulerState,
        paddingPx: Float
    ): Boolean {
        if (!state.active || state.halfLengthPx <= 0f || state.halfThicknessPx <= 0f) return false
        val hit0 = isPointOnRuler(x0, y0, state, paddingPx)
        val hit1 = isPointOnRuler(x1, y1, state, paddingPx)
        if (hit0 && hit1) return true
        if (hit0 || hit1) {
            val midX = (x0 + x1) * 0.5f
            val midY = (y0 + y1) * 0.5f
            return isPointOnRuler(midX, midY, state, paddingPx)
        }
        return false
    }

    /**
     * Perpendicular distance from (x, y) to the infinite line of the specified ruler long edge.
     */
    fun distanceToLongEdge(
        x: Float,
        y: Float,
        state: CanvasRulerState,
        edge: RulerEdge
    ): Float {
        val (_, across) = toLocalCoords(x, y, state)
        val edgeAcross = edge.normalSign * state.halfThicknessPx
        return abs(across - edgeAcross)
    }

    /**
     * Returns the closest long edge if (x, y) lies in the exterior snap band strictly outside
     * the ruler body (`halfThicknessPx < abs(across) < halfThicknessPx + maxDistancePx`) and
     * within the ruler's longitudinal span + [maxDistancePx]; otherwise null.
     */
    fun findNearestLockEdge(
        x: Float,
        y: Float,
        state: CanvasRulerState,
        maxDistancePx: Float
    ): RulerEdge? {
        if (!state.active || state.halfLengthPx <= 0f || state.halfThicknessPx <= 0f || maxDistancePx <= 0f) {
            return null
        }
        val (along, across) = toLocalCoords(x, y, state)
        if (abs(along) > state.halfLengthPx + maxDistancePx) {
            return null
        }
        if (abs(across) <= state.halfThicknessPx) {
            return null
        }
        val outsideDist = abs(across) - state.halfThicknessPx
        if (outsideDist >= maxDistancePx) {
            return null
        }
        return if (across > 0f) RulerEdge.POSITIVE else RulerEdge.NEGATIVE
    }

    /**
     * Orthogonally projects (x, y) onto the specified ruler long edge segment, clamping the
     * longitudinal coordinate to `[-state.halfLengthPx, state.halfLengthPx]` so strokes never
     * extend past the visible ruler ends.
     */
    fun projectPointToEdge(
        x: Float,
        y: Float,
        state: CanvasRulerState,
        edge: RulerEdge
    ): Pair<Float, Float> {
        val rad = state.angleDeg.toDouble() * PI / 180.0
        val ux = cos(rad).toFloat()
        val uy = sin(rad).toFloat()
        val nx = -uy
        val ny = ux
        val dx = x - state.centerX
        val dy = y - state.centerY
        val rawAlong = dx * ux + dy * uy
        val along = if (state.halfLengthPx > 0f) {
            rawAlong.coerceIn(-state.halfLengthPx, state.halfLengthPx)
        } else {
            rawAlong
        }
        val edgeOffset = edge.normalSign * state.halfThicknessPx
        val projX = state.centerX + along * ux + edgeOffset * nx
        val projY = state.centerY + along * uy + edgeOffset * ny
        return projX to projY
    }

    /**
     * Creates a default centered horizontal ruler sized comfortably for the given canvas viewport.
     */
    fun createDefaultState(
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        active: Boolean = false
    ): CanvasRulerState {
        val safeW = viewWidth.coerceAtLeast(1f)
        val safeH = viewHeight.coerceAtLeast(1f)
        val safeDensity = density.coerceAtLeast(1f)
        return CanvasRulerState(
            active = active,
            centerX = safeW * 0.5f,
            centerY = safeH * 0.45f,
            angleDeg = 0f,
            halfLengthPx = maxOf(safeW, safeH) * 0.72f,
            halfThicknessPx = RULER_HALF_THICKNESS_DP * safeDensity
        )
    }
}
