package com.example.ui.canvas

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure, deterministic math and geometry helpers for:
 * 1. Two-stage pinch-to-zoom with a 100% magnetic snap boundary and pinch-to-exit isolation.
 * 2. Continuous viewport offset clamping across the 1.0x zoom boundary (zero jump).
 * 3. Circular Zoom Loupe hit-testing, coordinate mapping, and bounds clamping.
 */
object CanvasZoomMath {

    const val IDENTITY_SCALE = 1.0f
    const val MIN_PINCH_EXIT_SCALE = 0.55f
    const val MAX_ZOOM_SCALE = 4.0f
    const val PINCH_EXIT_THRESHOLD = 0.72f
    const val PINCH_EXIT_HYSTERESIS = 0.76f

    /**
     * Gestures starting at or below this scale are eligible to pinch below 1.0x to exit the canvas.
     * Gestures starting above this scale are locked to a 1.0x floor for that gesture.
     */
    const val ZOOM_EXIT_ELIGIBLE_THRESHOLD = 1.02f

    /**
     * If a gesture that started at 1.0x zooms in beyond this scale during the same gesture,
     * it transitions into zoom-in mode and locks the 1.0x floor so shrinking back won't exit.
     */
    const val ZOOM_LOCK_EXIT_SCALE = 1.25f

    /**
     * Zoom reset pill visibility threshold in CanvasScreen top bar.
     */
    const val ZOOM_PILL_VISIBLE_THRESHOLD = 1.02f

    /**
     * Magnetic snap zone around 100% (1.0x).
     */
    const val SNAP_ZONE_LOW = 0.92f
    const val SNAP_ZONE_HIGH = 1.08f
    const val SNAP_CAPTURE_HIGH = 1.02f

    /**
     * Overscroll pan allowance when zoomed in (ramps smoothly from 0 at 1.0x to full at 1.25x).
     */
    const val OVERSCROLL_RATIO = 0.15f
    const val OVERSCROLL_RAMP_SPAN = 0.25f

    val LOUPE_MAGNIFICATION_STEPS: List<Float> = listOf(2.0f, 2.5f, 3.0f, 4.0f)
    const val DEFAULT_LOUPE_MAGNIFICATION = 2.5f
    const val MIN_LOUPE_MAGNIFICATION = 1.5f
    const val MAX_LOUPE_MAGNIFICATION = 5.0f
    const val LOUPE_PINCH_CLOSE_THRESHOLD = 1.15f
    const val LOUPE_PINCH_CLOSE_HYSTERESIS = 1.22f
    const val MIN_LOUPE_PINCH_MAGNIFICATION = 0.90f
    const val LOUPE_TWO_FINGER_HIT_TOLERANCE_DP = 36f
    const val LOUPE_HD_VECTOR_MIN_EFFECTIVE_SCALE = 1.5f

    data class CanvasBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        fun intersects(otherLeft: Float, otherTop: Float, otherRight: Float, otherBottom: Float): Boolean {
            return otherRight >= left && otherLeft <= right && otherBottom >= top && otherTop <= bottom
        }
    }

    data class PinchZoomStepResult(
        val nextScale: Float,
        val hitOneSnap: Boolean,
        val resetOneSnap: Boolean,
        val enteredExitThreshold: Boolean,
        val exitedExitThreshold: Boolean,
        val canExitBelowOneAfterStep: Boolean
    )

    data class LoupePinchStepResult(
        val nextMagnification: Float,
        val enteredCloseThreshold: Boolean,
        val exitedCloseThreshold: Boolean
    )

    data class LoupeState(
        val active: Boolean = false,
        val centerXNorm: Float = 0.5f,
        val centerYNorm: Float = 0.42f,
        val magnification: Float = DEFAULT_LOUPE_MAGNIFICATION
    )

    enum class LoupeHitZone {
        INSIDE_DRAW,
        BEZEL_DRAG,
        OUTSIDE
    }

    /**
     * Computes the next viewport scale for a single two-finger pinch delta, enforcing:
     * - Two-stage isolation: gestures starting above 1.02x (or having zoomed past 1.25x) cannot drop below 1.0x.
     * - Magnetic damping in (1.0x, 1.08x] when pinching inward toward 100%, snapping crisply to 1.0x.
     * - Pinch-to-exit haptic detent when starting near 1.0x and pinching below 0.72x.
     */
    fun computePinchZoomStep(
        currentScale: Float,
        scaleFactor: Float,
        canExitBelowOne: Boolean,
        alreadySnappedToOne: Boolean,
        alreadyTriggeredExitHaptic: Boolean
    ): PinchZoomStepResult {
        val rawCandidate = currentScale * scaleFactor
        val effectiveCanExit = canExitBelowOne && rawCandidate < ZOOM_LOCK_EXIT_SCALE
        val minAllowedScale = if (effectiveCanExit) MIN_PINCH_EXIT_SCALE else IDENTITY_SCALE

        var nextScale = rawCandidate.coerceIn(minAllowedScale, MAX_ZOOM_SCALE)
        var hitOneSnap = false
        var resetOneSnap = false

        if (!effectiveCanExit) {
            if (scaleFactor < 1.0f) {
                if (rawCandidate <= SNAP_CAPTURE_HIGH) {
                    nextScale = IDENTITY_SCALE
                } else if (rawCandidate <= SNAP_ZONE_HIGH) {
                    // Gentle magnetic pull toward 1.0f as user approaches 100% from above
                    val t = ((rawCandidate - SNAP_CAPTURE_HIGH) / (SNAP_ZONE_HIGH - SNAP_CAPTURE_HIGH))
                        .coerceIn(0f, 1f)
                    val damped = IDENTITY_SCALE + (rawCandidate - IDENTITY_SCALE) * (0.45f + 0.55f * t)
                    nextScale = damped.coerceAtLeast(IDENTITY_SCALE)
                }
            }
            if (nextScale <= IDENTITY_SCALE + 0.0005f) {
                nextScale = IDENTITY_SCALE
                if (!alreadySnappedToOne) {
                    hitOneSnap = true
                }
            } else if (nextScale > 1.04f && alreadySnappedToOne) {
                resetOneSnap = true
            }
        }

        val enteredExit = effectiveCanExit && nextScale < PINCH_EXIT_THRESHOLD && !alreadyTriggeredExitHaptic
        val exitedExit = (!effectiveCanExit || nextScale > PINCH_EXIT_HYSTERESIS) && alreadyTriggeredExitHaptic

        return PinchZoomStepResult(
            nextScale = nextScale,
            hitOneSnap = hitOneSnap,
            resetOneSnap = resetOneSnap,
            enteredExitThreshold = enteredExit,
            exitedExitThreshold = exitedExit,
            canExitBelowOneAfterStep = effectiveCanExit
        )
    }

    /**
     * Returns true if releasing fingers should trigger pinch-to-exit back to the Pages overview.
     */
    fun shouldTriggerPinchExitOnRelease(
        isMultiTouchTransforming: Boolean,
        canExitBelowOne: Boolean,
        currentScale: Float
    ): Boolean {
        return isMultiTouchTransforming && canExitBelowOne && currentScale < PINCH_EXIT_THRESHOLD
    }

    /**
     * Maps a live 2D pinch-out viewport scale in [MIN_PINCH_EXIT_SCALE..IDENTITY_SCALE]
     * continuously onto the 3D `canvasZoomSpring` progress in [0f..1f]:
     * - `scale >= IDENTITY_SCALE (1.0f)` -> `1.0f` (1:1 pixel-aligned full-screen canvas)
     * - `scale <= MIN_PINCH_EXIT_SCALE (0.55f)` -> `0.0f` (settled in Fan Spread / Grid)
     */
    fun mapPinchScaleToCanvasZoomProgress(scale: Float): Float {
        if (!scale.isFinite()) return 1f
        val span = (IDENTITY_SCALE - MIN_PINCH_EXIT_SCALE).coerceAtLeast(0.01f)
        return ((scale - MIN_PINCH_EXIT_SCALE) / span).coerceIn(0f, 1f)
    }

    /**
     * Returns true if releasing fingers should smoothly animate back to exact 1.0x centered.
     */
    fun shouldSnapBackToIdentityOnRelease(
        currentScale: Float,
        offsetX: Float,
        offsetY: Float,
        canExitBelowOne: Boolean
    ): Boolean {
        if (canExitBelowOne && currentScale < PINCH_EXIT_THRESHOLD) return false
        val isAtExactIdentity = abs(currentScale - IDENTITY_SCALE) < 0.0005f &&
            abs(offsetX) < 0.5f &&
            abs(offsetY) < 0.5f
        if (isAtExactIdentity) return false
        return currentScale < IDENTITY_SCALE ||
            (currentScale in SNAP_ZONE_LOW..SNAP_ZONE_HIGH) ||
            (abs(currentScale - IDENTITY_SCALE) < 0.005f && (abs(offsetX) >= 0.5f || abs(offsetY) >= 0.5f))
    }

    /**
     * Continuously clamps viewport pan offsets across the 1.0x boundary so there is
     * zero sudden jump when crossing between scale > 1.0f and scale <= 1.0f.
     */
    fun clampViewportOffsets(
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        width: Float,
        height: Float
    ): Pair<Float, Float> {
        if (width <= 0f || height <= 0f) return 0f to 0f
        if (scale <= IDENTITY_SCALE) {
            return (width * (1f - scale) * 0.5f) to (height * (1f - scale) * 0.5f)
        }
        val overscrollFactor = ((scale - IDENTITY_SCALE) / OVERSCROLL_RAMP_SPAN).coerceIn(0f, 1f)
        val marginX = width * OVERSCROLL_RATIO * overscrollFactor
        val marginY = height * OVERSCROLL_RATIO * overscrollFactor
        val minX = width * (1f - scale) - marginX
        val minY = height * (1f - scale) - marginY
        return offsetX.coerceIn(minX, marginX) to offsetY.coerceIn(minY, marginY)
    }

    /**
     * Formats zoom scale for the minimal top-bar reset pill (e.g., 1.8f -> "180%").
     */
    fun formatZoomPercentage(scale: Float): String {
        return "${(scale * 100f).roundToInt()}%"
    }

    /**
     * Cycles circular loupe magnification through curated Paper steps: 2.0x -> 2.5x -> 3.0x -> 4.0x -> 2.0x.
     * Supports arbitrary continuous pinch values by advancing to the next curated step above [current].
     */
    fun nextLoupeMagnification(current: Float): Float {
        return LOUPE_MAGNIFICATION_STEPS.firstOrNull { it > current + 0.05f }
            ?: LOUPE_MAGNIFICATION_STEPS.first()
    }

    /**
     * Clamps a loupe magnification value into the supported continuous optical range [1.5x..5.0x].
     */
    fun clampLoupeMagnification(magnification: Float): Float {
        return magnification.coerceIn(MIN_LOUPE_MAGNIFICATION, MAX_LOUPE_MAGNIFICATION)
    }

    /**
     * Computes the next continuous loupe magnification for a single two-finger pinch delta.
     * Allows pinching inward below [MIN_LOUPE_MAGNIFICATION] down to [MIN_LOUPE_PINCH_MAGNIFICATION]
     * so the user can smoothly cross [LOUPE_PINCH_CLOSE_THRESHOLD] with a haptic detent to dismiss.
     */
    fun computeLoupePinchStep(
        currentMagnification: Float,
        scaleFactor: Float,
        alreadyTriggeredCloseHaptic: Boolean
    ): LoupePinchStepResult {
        val safeFactor = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
        val nextMag = (currentMagnification * safeFactor).coerceIn(
            MIN_LOUPE_PINCH_MAGNIFICATION,
            MAX_LOUPE_MAGNIFICATION
        )
        val enteredClose = nextMag < LOUPE_PINCH_CLOSE_THRESHOLD && !alreadyTriggeredCloseHaptic
        val exitedClose = nextMag > LOUPE_PINCH_CLOSE_HYSTERESIS && alreadyTriggeredCloseHaptic
        return LoupePinchStepResult(
            nextMagnification = nextMag,
            enteredCloseThreshold = enteredClose,
            exitedCloseThreshold = exitedClose
        )
    }

    /**
     * Returns true if releasing a two-finger loupe pinch should dismiss the circular loupe.
     */
    fun shouldCloseLoupeOnPinchRelease(magnification: Float): Boolean {
        return magnification < LOUPE_PINCH_CLOSE_THRESHOLD
    }

    /**
     * Returns true if a two-finger gesture should target the active circular loupe rather than the
     * full-page viewport: either pointer OR their midpoint lies inside the loupe lens plus an outer
     * ergonomic tolerance band ([LOUPE_TWO_FINGER_HIT_TOLERANCE_DP]).
     */
    fun isTwoFingerGestureHittingLoupe(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        loupeCx: Float,
        loupeCy: Float,
        loupeRadius: Float,
        density: Float
    ): Boolean {
        val safeDensity = density.coerceAtLeast(1f)
        val hitRadius = loupeRadius.coerceAtLeast(0f) + LOUPE_TWO_FINGER_HIT_TOLERANCE_DP * safeDensity
        val midX = (x0 + x1) * 0.5f
        val midY = (y0 + y1) * 0.5f
        return hypot(midX - loupeCx, midY - loupeCy) <= hitRadius ||
            hypot(x0 - loupeCx, y0 - loupeCy) <= hitRadius ||
            hypot(x1 - loupeCx, y1 - loupeCy) <= hitRadius
    }

    /**
     * Formats loupe magnification label (e.g., 2.5f -> "2.5×", 3.0f -> "3×").
     */
    fun formatLoupeMagnification(magnification: Float): String {
        val rounded = (magnification * 10f).roundToInt() / 10f
        return if (abs(rounded - rounded.roundToInt()) < 0.01f) {
            "${rounded.roundToInt()}×"
        } else {
            "${rounded}×"
        }
    }

    /**
     * Computes circular loupe radius in pixels, proportional to the shorter canvas edge
     * with comfortable dp clamping for both phones and tablets.
     */
    fun computeLoupeRadiusPx(viewWidth: Float, viewHeight: Float, density: Float): Float {
        val minDim = minOf(viewWidth, viewHeight).coerceAtLeast(1f)
        val safeDensity = density.coerceAtLeast(1f)
        val minR = minOf(92f * safeDensity, minDim * 0.42f)
        val maxR = minOf(168f * safeDensity, minDim * 0.44f)
        return (minDim * 0.34f).coerceIn(minR, maxR)
    }

    /**
     * Hit-tests a screen touch against the circular loupe's interior draw area vs. bezel drag ring.
     */
    fun hitTestLoupe(
        touchX: Float,
        touchY: Float,
        loupeCx: Float,
        loupeCy: Float,
        loupeRadius: Float,
        density: Float
    ): LoupeHitZone {
        val safeDensity = density.coerceAtLeast(1f)
        val innerBand = (14f * safeDensity).coerceAtMost(loupeRadius * 0.25f)
        val outerBand = 22f * safeDensity
        val dist = hypot(touchX - loupeCx, touchY - loupeCy)
        return when {
            dist < (loupeRadius - innerBand) -> LoupeHitZone.INSIDE_DRAW
            dist <= (loupeRadius + outerBand) -> LoupeHitZone.BEZEL_DRAG
            else -> LoupeHitZone.OUTSIDE
        }
    }

    /**
     * Maps a screen-space touch point inside the circular loupe to exact canvas-space coordinates.
     * The loupe center (loupeCx, loupeCy) magnifies the underlying canvas point directly beneath it
     * by `magnification` on top of the current viewport `viewScale`.
     */
    fun mapLoupeTouchToCanvas(
        touchX: Float,
        touchY: Float,
        loupeCx: Float,
        loupeCy: Float,
        viewScale: Float,
        offsetX: Float,
        offsetY: Float,
        magnification: Float
    ): Pair<Float, Float> {
        val safeScale = viewScale.coerceAtLeast(0.01f)
        val safeMag = magnification.coerceAtLeast(1f)
        val focusCanvasX = (loupeCx - offsetX) / safeScale
        val focusCanvasY = (loupeCy - offsetY) / safeScale
        val effectiveScale = safeScale * safeMag
        val canvasX = focusCanvasX + (touchX - loupeCx) / effectiveScale
        val canvasY = focusCanvasY + (touchY - loupeCy) / effectiveScale
        return canvasX to canvasY
    }

    /**
     * Clamps the normalized loupe center so the circular lens stays comfortably accessible
     * inside the canvas and clear of the bottom tool tray.
     */
    fun clampLoupeCenterNorm(
        cxNorm: Float,
        cyNorm: Float,
        radiusPx: Float,
        viewWidth: Float,
        viewHeight: Float
    ): Pair<Float, Float> {
        if (viewWidth <= 0f || viewHeight <= 0f) return 0.5f to 0.42f
        val minXNorm = (radiusPx * 0.45f / viewWidth).coerceIn(0.10f, 0.35f)
        val maxXNorm = (1f - minXNorm).coerceAtLeast(minXNorm)
        val minYNorm = (radiusPx * 0.50f / viewHeight).coerceIn(0.12f, 0.35f)
        val maxYNorm = (1f - (radiusPx * 0.65f / viewHeight)).coerceIn(minYNorm, 0.80f)
        return cxNorm.coerceIn(minXNorm, maxXNorm) to cyNorm.coerceIn(minYNorm, maxYNorm)
    }

    /**
     * Computes the canvas-space axis-aligned bounding box visible inside the circular loupe,
     * centered at ([focusCanvasX], [focusCanvasY]) with radius `loupeRadiusPx / effectiveScale`
     * plus an optional [extraMarginPx] expansion for stroke widths.
     */
    fun computeLoupeCanvasBounds(
        focusCanvasX: Float,
        focusCanvasY: Float,
        loupeRadiusPx: Float,
        effectiveScale: Float,
        extraMarginPx: Float = 0f
    ): CanvasBounds {
        val safeEffectiveScale = effectiveScale.coerceAtLeast(0.01f)
        val halfSpan = loupeRadiusPx.coerceAtLeast(0f) / safeEffectiveScale + extraMarginPx.coerceAtLeast(0f)
        return CanvasBounds(
            left = focusCanvasX - halfSpan,
            top = focusCanvasY - halfSpan,
            right = focusCanvasX + halfSpan,
            bottom = focusCanvasY + halfSpan
        )
    }
}
