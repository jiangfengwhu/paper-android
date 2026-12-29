package com.example.engine

import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Recognizes hand-drawn lines, circles, ellipses, squares, rectangles, triangles, and arrows
 * when the user pauses for 0.4s at the end of a stroke, snapping them into crisp yet
 * organic hand-rendered point sets so the active brush texture is preserved.
 *
 * Also supports Paper Diagram Connector Snapping: when a recognized line or arrow starts or ends
 * within the snap radius of an existing closed shape's 4 cardinal anchors (top/bottom/left/right)
 * or outer contour, endpoints automatically align to the target shape.
 */
object SmartShapeRecognizer {

    const val DEFAULT_CONNECTOR_SNAP_RADIUS = 0.065f
    private const val MIN_STROKE_POINTS = 6
    private const val MIN_PATH_LENGTH = 0.045f
    private const val MIN_BOX_DIAGONAL = 0.035f
    private const val MIN_CONNECTOR_SPAN = 0.025f
    private const val AXIS_ALIGN_SNAP_RAD = 0.14f // ~8 degrees
    private const val ASPECT_MISMATCH_TOLERANCE = 1e-4f

    enum class ShapeKind {
        LINE,
        ARROW,
        CLOSED_SHAPE
    }

    data class RecognitionResult(
        val shapeLabel: String,
        val points: List<StrokePoint>,
        val snappedStart: Boolean = false,
        val snappedEnd: Boolean = false,
        val snappedAnchorPoints: List<StrokePoint> = emptyList(),
        val shapeKind: ShapeKind = ShapeKind.CLOSED_SHAPE,
        val startPoint: StrokePoint? = null,
        val endPoint: StrokePoint? = null,
        val centerX: Float = 0.5f,
        val centerY: Float = 0.5f
    ) {
        val hasConnectorSnap: Boolean
            get() = snappedStart || snappedEnd
    }

    private data class PhysPoint(val x: Float, val y: Float)

    private data class ObbFit(
        val angleRad: Float,
        val centerU: Float,
        val centerV: Float,
        val width: Float,
        val height: Float,
        val meanError: Float,
        val perimeter: Float,
        val cornersPhys: List<PhysPoint>
    )

    private data class TriangleFit(
        val verticesPhys: List<PhysPoint>,
        val meanError: Float,
        val perimeter: Float,
        val area: Float
    )

    internal data class ClosedShapeTarget(
        val anchors: List<Pair<Float, Float>>,
        val contourPoints: List<StrokePoint>,
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float
    )

    class ConnectorSnapTargets internal constructor(
        internal val aspect: Float,
        internal val targets: List<ClosedShapeTarget>
    ) {
        val isEmpty: Boolean
            get() = targets.isEmpty()

        val targetCount: Int
            get() = targets.size
    }

    private data class SnapMatch(
        val x: Float,
        val y: Float,
        val dist: Float
    )

    /**
     * Precomputes closed-shape connector snap targets for [existingStrokes] at [canvasAspectRatio]
     * so live preview, recognition, and post-snap adjustment can reuse them without rescanning
     * every stroke point on every touch event.
     */
    fun prepareClosedShapeTargets(
        existingStrokes: List<CanvasStroke>,
        canvasAspectRatio: Float = 0.75f
    ): ConnectorSnapTargets {
        val aspect = canvasAspectRatio.coerceAtLeast(0.1f)
        return ConnectorSnapTargets(
            aspect = aspect,
            targets = extractClosedShapeTargets(existingStrokes, aspect)
        )
    }

    private fun resolveClosedShapeTargets(
        existingStrokes: List<CanvasStroke>,
        aspect: Float,
        precomputedTargets: ConnectorSnapTargets?
    ): List<ClosedShapeTarget> {
        if (precomputedTargets != null &&
            abs(precomputedTargets.aspect - aspect) <= ASPECT_MISMATCH_TOLERANCE
        ) {
            return precomputedTargets.targets
        }
        return extractClosedShapeTargets(existingStrokes, aspect)
    }

    fun recognize(
        raw: List<StrokePoint>,
        canvasAspectRatio: Float = 0.75f,
        existingStrokes: List<CanvasStroke> = emptyList(),
        snapRadius: Float = DEFAULT_CONNECTOR_SNAP_RADIUS,
        closedShapesOnly: Boolean = false,
        precomputedTargets: ConnectorSnapTargets? = null
    ): RecognitionResult? {
        if (raw.size < MIN_STROKE_POINTS) return null
        val aspect = canvasAspectRatio.coerceAtLeast(0.1f)
        val first = raw.first()
        val last = raw.last()
        val t0 = first.timestamp
        val avgPressure = raw.map { it.pressure }.average().toFloat().coerceIn(0.35f, 0.85f)

        var pathLen = 0f
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

        for (i in raw.indices) {
            val p = raw[i]
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
            if (i > 0) {
                pathLen += physicalDist(raw[i - 1].x, raw[i - 1].y, p.x, p.y, aspect)
            }
        }
        if (pathLen < MIN_PATH_LENGTH) return null

        val directDist = physicalDist(first.x, first.y, last.x, last.y, aspect)
        val boxW = maxX - minX
        val boxH = maxY - minY
        val physicalBoxW = boxW * aspect
        val physicalBoxH = boxH
        val boxDiag = hypot(physicalBoxW, physicalBoxH).coerceAtLeast(0.001f)
        if (boxDiag < MIN_BOX_DIAGONAL) return null

        // 1. Straight Line detection: path length is very close to direct endpoint distance
        if (!closedShapesOnly && directDist >= MIN_PATH_LENGTH && directDist / pathLen > 0.92f) {
            return buildConnectorLineResult(
                start = first,
                end = last,
                avgPressure = avgPressure,
                t0 = t0,
                aspect = aspect,
                existingStrokes = existingStrokes,
                snapRadius = snapRadius,
                precomputedTargets = precomputedTargets
            )
        }

        // 2. Closed Shape detection (Circle / Ellipse / Square / Rectangle / Diamond / Triangle)
        val isClosed = directDist < max(boxDiag * 0.28f, 0.07f)
        if (isClosed && physicalBoxW > 0.03f && physicalBoxH > 0.03f) {
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val rx = boxW * 0.5f
            val ry = boxH * 0.5f
            val physicalRx = rx * aspect
            val physicalRy = ry

            // Reject chaotic multi-pass scribbles whose path length vastly exceeds perimeter
            val rectPerimeter = 2f * (physicalBoxW + physicalBoxH)
            if (pathLen > rectPerimeter * 1.65f) return null

            val physPts = raw.map { PhysPoint(it.x * aspect, it.y) }
            val hull = computeConvexHull(physPts)

            // Evaluate Ellipse / Circle fit
            val ellipseErrors = raw.map { p ->
                val nx = (p.x - cx) / rx.coerceAtLeast(0.001f)
                val ny = (p.y - cy) / ry.coerceAtLeast(0.001f)
                abs(hypot(nx, ny) - 1f)
            }
            val meanEllipseErr = ellipseErrors.average().toFloat()
            val h = ((physicalRx - physicalRy) * (physicalRx - physicalRy)) /
                ((physicalRx + physicalRy) * (physicalRx + physicalRy)).coerceAtLeast(0.0001f)
            val approxEllipsePerimeter = (PI * (physicalRx + physicalRy) * (1.0 + (3.0 * h) / (10.0 + sqrt(4.0 - 3.0 * h)))).toFloat()
            val ellipseLenRatio = pathLen / approxEllipsePerimeter.coerceAtLeast(0.001f)

            // Evaluate Oriented Bounding Box (axis-aligned & rotated rectangles / squares / diamonds)
            val obbFit = fitOrientedRectangle(physPts, hull)
            val meanObbErr = obbFit?.meanError ?: Float.MAX_VALUE
            val obbLenRatio = if (obbFit != null) pathLen / obbFit.perimeter.coerceAtLeast(0.001f) else 0f
            val obbValid = obbFit != null && meanObbErr < 0.16f && obbLenRatio in 0.72f..1.45f

            // Evaluate Arbitrary-Orientation Triangle (via convex hull max-area inscribed triangle)
            val triFit = fitArbitraryTriangle(physPts, hull, physicalBoxW, physicalBoxH, boxDiag)
            val meanTriErr = triFit?.meanError ?: Float.MAX_VALUE
            val triLenRatio = if (triFit != null) pathLen / triFit.perimeter.coerceAtLeast(0.001f) else 0f
            val triValid = triFit != null && meanTriErr < 0.17f && triLenRatio in 0.72f..1.45f

            val bestPolyErr = min(meanObbErr, meanTriErr)
            if (meanEllipseErr < 0.19f &&
                meanEllipseErr <= bestPolyErr + 0.04f &&
                ellipseLenRatio in 0.72f..1.45f
            ) {
                val isCircle = abs(physicalRx - physicalRy) / max(physicalRx, physicalRy).coerceAtLeast(0.001f) < 0.22f
                val physicalRadius = (physicalRx + physicalRy) * 0.5f
                val finalRx = if (isCircle) physicalRadius / aspect else rx
                val finalRy = if (isCircle) physicalRadius else ry
                val pts = (0..52).map { i ->
                    val a = (i.toFloat() / 52f) * (2.0 * PI)
                    StrokePoint(
                        x = cx + cos(a).toFloat() * finalRx,
                        y = cy + sin(a).toFloat() * finalRy,
                        pressure = avgPressure,
                        timestamp = t0 + i * 10L
                    )
                }
                return RecognitionResult(
                    shapeLabel = if (isCircle) "正圆" else "椭圆",
                    points = pts,
                    shapeKind = ShapeKind.CLOSED_SHAPE,
                    centerX = cx,
                    centerY = cy
                )
            }

            if (triValid && (!obbValid || meanTriErr + 0.015f < meanObbErr)) {
                val verts = triFit.verticesPhys.mapIndexed { idx, vp ->
                    StrokePoint(vp.x / aspect, vp.y, avgPressure, timestamp = t0 + idx * 150L)
                }
                val closedVerts = verts + verts.first().copy(timestamp = t0 + 450L)
                val triCx = verts.map { it.x }.average().toFloat()
                val triCy = verts.map { it.y }.average().toFloat()
                return RecognitionResult(
                    shapeLabel = "三角形",
                    points = buildPolyline(closedVerts, avgPressure, t0),
                    shapeKind = ShapeKind.CLOSED_SHAPE,
                    centerX = triCx,
                    centerY = triCy
                )
            }

            if (obbValid) {
                val fit = obbFit
                val isSquare = abs(fit.width - fit.height) / max(fit.width, fit.height).coerceAtLeast(0.001f) < 0.18f
                val isAxisAligned = abs(fit.angleRad) < 1e-4f
                val cornersPhys = if (isSquare) {
                    val side = (fit.width + fit.height) * 0.5f
                    buildObbCornersPhys(fit.angleRad, fit.centerU, fit.centerV, side * 0.5f, side * 0.5f)
                } else {
                    fit.cornersPhys
                }
                val cornersNorm = cornersPhys.mapIndexed { idx, cp ->
                    StrokePoint(cp.x / aspect, cp.y, avgPressure, timestamp = t0 + idx * 100L)
                }
                val closedCorners = cornersNorm + cornersNorm.first().copy(timestamp = t0 + 400L)
                val obbCx = cornersNorm.map { it.x }.average().toFloat()
                val obbCy = cornersNorm.map { it.y }.average().toFloat()
                val isDiamond = !isAxisAligned && isSquare && abs(abs(fit.angleRad) - (PI / 4.0).toFloat()) < 0.22f
                val label = when {
                    isDiamond -> "菱形"
                    isSquare -> "正方形"
                    else -> "矩形"
                }
                return RecognitionResult(
                    shapeLabel = label,
                    points = buildPolyline(closedCorners, avgPressure, t0),
                    shapeKind = ShapeKind.CLOSED_SHAPE,
                    centerX = obbCx,
                    centerY = obbCy
                )
            }

            return null
        }

        if (closedShapesOnly) return null

        // 3. Open Arrow detection: locate arrow tip by sharp fold-back turning angle along straight shaft
        val arrowTipIdx = findArrowTipIndex(raw, pathLen, aspect)
        if (arrowTipIdx != null) {
            return buildConnectorArrowResult(
                start = first,
                tip = raw[arrowTipIdx],
                avgPressure = avgPressure,
                t0 = t0,
                aspect = aspect,
                existingStrokes = existingStrokes,
                snapRadius = snapRadius,
                precomputedTargets = precomputedTargets
            )
        }

        return null
    }

    /**
     * Fast live preview lookup for candidate connector snap anchors while the user is still
     * drawing an open line/arrow near existing closed shapes (before the 400ms snap hold).
     */
    fun findLiveConnectorSnapAnchors(
        raw: List<StrokePoint>,
        canvasAspectRatio: Float = 0.75f,
        existingStrokes: List<CanvasStroke> = emptyList(),
        snapRadius: Float = DEFAULT_CONNECTOR_SNAP_RADIUS,
        precomputedTargets: ConnectorSnapTargets? = null
    ): List<StrokePoint> {
        if (raw.size < 2 || snapRadius <= 0f) return emptyList()
        val aspect = canvasAspectRatio.coerceAtLeast(0.1f)
        val validPrecomputed = precomputedTargets != null &&
            abs(precomputedTargets.aspect - aspect) <= ASPECT_MISMATCH_TOLERANCE
        if (validPrecomputed) {
            if (precomputedTargets!!.isEmpty) return emptyList()
        } else if (existingStrokes.isEmpty()) {
            return emptyList()
        }
        val first = raw.first()
        val last = raw.last()

        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in raw) {
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
        val boxDiag = hypot((maxX - minX) * aspect, maxY - minY)
        val directDist = physicalDist(first.x, first.y, last.x, last.y, aspect)
        // Skip closed loops so drawing a circle/rect doesn't flash connector anchors
        if (raw.size >= 8 && boxDiag > 0.04f && directDist < max(boxDiag * 0.28f, 0.06f)) {
            return emptyList()
        }

        val targets = if (validPrecomputed) {
            precomputedTargets!!.targets
        } else {
            extractClosedShapeTargets(existingStrokes, aspect)
        }
        if (targets.isEmpty()) return emptyList()

        val anchors = mutableListOf<StrokePoint>()
        val startSnap = findSnapMatch(first.x, first.y, targets, aspect, snapRadius)
        if (startSnap != null) {
            anchors.add(first.copy(x = startSnap.x, y = startSnap.y))
        }
        if (directDist >= MIN_CONNECTOR_SPAN) {
            val endSnap = findSnapMatch(last.x, last.y, targets, aspect, snapRadius)
            if (endSnap != null) {
                val endPt = last.copy(x = endSnap.x, y = endSnap.y)
                if (anchors.none { physicalDist(it.x, it.y, endPt.x, endPt.y, aspect) < 0.01f }) {
                    anchors.add(endPt)
                }
            }
        }
        return anchors
    }

    /**
     * Recomputes a snapped line or arrow during post-snap hold-to-adjust mode as the user
     * drags the endpoint/tip, dynamically snapping the moving endpoint to nearby shape anchors.
     */
    fun adjustConnector(
        kind: ShapeKind,
        start: StrokePoint,
        end: StrokePoint,
        avgPressure: Float,
        t0: Long,
        canvasAspectRatio: Float = 0.75f,
        existingStrokes: List<CanvasStroke> = emptyList(),
        snapRadius: Float = DEFAULT_CONNECTOR_SNAP_RADIUS,
        preserveStartSnap: Boolean = false,
        precomputedTargets: ConnectorSnapTargets? = null
    ): RecognitionResult? {
        if (kind != ShapeKind.LINE && kind != ShapeKind.ARROW) return null
        val aspect = canvasAspectRatio.coerceAtLeast(0.1f)
        if (physicalDist(start.x, start.y, end.x, end.y, aspect) < MIN_CONNECTOR_SPAN) return null
        return when (kind) {
            ShapeKind.LINE -> buildConnectorLineResult(
                start = start,
                end = end,
                avgPressure = avgPressure,
                t0 = t0,
                aspect = aspect,
                existingStrokes = existingStrokes,
                snapRadius = snapRadius,
                lockStartAsSnapped = preserveStartSnap,
                precomputedTargets = precomputedTargets
            )
            ShapeKind.ARROW -> buildConnectorArrowResult(
                start = start,
                tip = end,
                avgPressure = avgPressure,
                t0 = t0,
                aspect = aspect,
                existingStrokes = existingStrokes,
                snapRadius = snapRadius,
                lockStartAsSnapped = preserveStartSnap,
                precomputedTargets = precomputedTargets
            )
            ShapeKind.CLOSED_SHAPE -> null
        }
    }

    /**
     * Scales and rotates a closed shape's normalized points around ([centerX], [centerY]) in
     * physical canvas coordinates so aspect ratio is preserved with zero skew.
     */
    fun transformClosedShapePoints(
        basePoints: List<StrokePoint>,
        centerX: Float,
        centerY: Float,
        scale: Float,
        rotationRad: Float,
        canvasAspectRatio: Float = 0.75f
    ): List<StrokePoint> {
        if (basePoints.isEmpty()) return emptyList()
        val aspect = canvasAspectRatio.coerceAtLeast(0.1f)
        val safeScale = scale.coerceIn(0.25f, 3.5f)
        val cosR = cos(rotationRad.toDouble()).toFloat()
        val sinR = sin(rotationRad.toDouble()).toFloat()
        return basePoints.map { p ->
            val dx = (p.x - centerX) * aspect * safeScale
            val dy = (p.y - centerY) * safeScale
            val rx = dx * cosR - dy * sinR
            val ry = dx * sinR + dy * cosR
            p.copy(
                x = centerX + rx / aspect,
                y = centerY + ry
            )
        }
    }

    private fun computeConvexHull(points: List<PhysPoint>): List<PhysPoint> {
        if (points.size <= 3) return points
        val sorted = points.sortedWith(compareBy<PhysPoint> { it.x }.thenBy { it.y })
        val lower = ArrayList<PhysPoint>(sorted.size)
        for (p in sorted) {
            while (lower.size >= 2 && cross2D(lower[lower.size - 2], lower[lower.size - 1], p) <= 0f) {
                lower.removeAt(lower.size - 1)
            }
            lower.add(p)
        }
        val upper = ArrayList<PhysPoint>(sorted.size)
        for (i in sorted.indices.reversed()) {
            val p = sorted[i]
            while (upper.size >= 2 && cross2D(upper[upper.size - 2], upper[upper.size - 1], p) <= 0f) {
                upper.removeAt(upper.size - 1)
            }
            upper.add(p)
        }
        if (lower.isNotEmpty()) lower.removeAt(lower.size - 1)
        if (upper.isNotEmpty()) upper.removeAt(upper.size - 1)
        lower.addAll(upper)
        return lower
    }

    private fun cross2D(o: PhysPoint, a: PhysPoint, b: PhysPoint): Float {
        return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    }

    private fun fitOrientedRectangle(
        physPts: List<PhysPoint>,
        hull: List<PhysPoint>
    ): ObbFit? {
        if (hull.size < 3) return null

        val candidateAngles = ArrayList<Float>(hull.size + 2)
        candidateAngles.add(0f)

        // Add PCA principal axis angle
        val meanX = physPts.map { it.x }.average().toFloat()
        val meanY = physPts.map { it.y }.average().toFloat()
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in physPts) {
            val dx = (p.x - meanX).toDouble()
            val dy = (p.y - meanY).toDouble()
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        if (abs(sxy) > 1e-8 || abs(sxx - syy) > 1e-8) {
            val pcaAngle = (0.5 * atan2(2.0 * sxy, sxx - syy)).toFloat()
            candidateAngles.add(normalizeQuarterTurnAngle(pcaAngle))
        }

        // Add each convex hull edge orientation
        for (i in hull.indices) {
            val a = hull[i]
            val b = hull[(i + 1) % hull.size]
            val dx = b.x - a.x
            val dy = b.y - a.y
            if (hypot(dx, dy) > 1e-4f) {
                candidateAngles.add(normalizeQuarterTurnAngle(atan2(dy.toDouble(), dx.toDouble()).toFloat()))
            }
        }

        var bestFit: ObbFit? = null
        for (rawAngle in candidateAngles) {
            val angle = if (abs(rawAngle) < AXIS_ALIGN_SNAP_RAD) 0f else rawAngle
            val fit = evaluateObbAtAngle(physPts, angle) ?: continue
            if (bestFit == null ||
                fit.meanError < bestFit.meanError - 0.002f ||
                (abs(fit.meanError - bestFit.meanError) <= 0.002f && fit.width * fit.height < bestFit.width * bestFit.height)
            ) {
                bestFit = fit
            }
        }
        return bestFit
    }

    private fun normalizeQuarterTurnAngle(angleRad: Float): Float {
        val halfPi = (PI * 0.5).toFloat()
        var a = angleRad % halfPi
        if (a > halfPi * 0.5f) a -= halfPi
        if (a < -halfPi * 0.5f) a += halfPi
        return a
    }

    private fun evaluateObbAtAngle(physPts: List<PhysPoint>, angleRad: Float): ObbFit? {
        val cosA = cos(angleRad.toDouble()).toFloat()
        val sinA = sin(angleRad.toDouble()).toFloat()
        var minU = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for (p in physPts) {
            val u = p.x * cosA + p.y * sinA
            val v = -p.x * sinA + p.y * cosA
            if (u < minU) minU = u
            if (u > maxU) maxU = u
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }
        val w = maxU - minU
        val h = maxV - minV
        val minDim = min(w, h)
        if (minDim < 0.02f) return null

        var errSum = 0.0
        for (p in physPts) {
            val u = p.x * cosA + p.y * sinA
            val v = -p.x * sinA + p.y * cosA
            val dEdge = min(min(u - minU, maxU - u), min(v - minV, maxV - v)).coerceAtLeast(0f)
            errSum += (dEdge / minDim)
        }
        val meanErr = (errSum / physPts.size).toFloat()
        val centerU = (minU + maxU) * 0.5f
        val centerV = (minV + maxV) * 0.5f
        val corners = buildObbCornersPhys(angleRad, centerU, centerV, w * 0.5f, h * 0.5f)
        return ObbFit(
            angleRad = angleRad,
            centerU = centerU,
            centerV = centerV,
            width = w,
            height = h,
            meanError = meanErr,
            perimeter = 2f * (w + h),
            cornersPhys = corners
        )
    }

    private fun buildObbCornersPhys(
        angleRad: Float,
        centerU: Float,
        centerV: Float,
        halfW: Float,
        halfH: Float
    ): List<PhysPoint> {
        val cosA = cos(angleRad.toDouble()).toFloat()
        val sinA = sin(angleRad.toDouble()).toFloat()
        fun uvToPhys(u: Float, v: Float): PhysPoint {
            return PhysPoint(
                x = u * cosA - v * sinA,
                y = u * sinA + v * cosA
            )
        }
        return listOf(
            uvToPhys(centerU - halfW, centerV - halfH),
            uvToPhys(centerU + halfW, centerV - halfH),
            uvToPhys(centerU + halfW, centerV + halfH),
            uvToPhys(centerU - halfW, centerV + halfH)
        )
    }

    private fun fitArbitraryTriangle(
        physPts: List<PhysPoint>,
        hull: List<PhysPoint>,
        physicalBoxW: Float,
        physicalBoxH: Float,
        boxDiag: Float
    ): TriangleFit? {
        if (hull.size < 3) return null
        // Downsample hull if unusually dense to guarantee fast O(m^3) max-area triangle search
        val sampledHull = if (hull.size <= 36) {
            hull
        } else {
            val step = hull.size.toFloat() / 36f
            (0 until 36).map { idx -> hull[(idx * step).toInt().coerceIn(0, hull.lastIndex)] }
        }
        val m = sampledHull.size
        var bestArea = -1f
        var bestI = 0
        var bestJ = 1
        var bestK = 2
        for (i in 0 until m - 2) {
            val a = sampledHull[i]
            for (j in i + 1 until m - 1) {
                val b = sampledHull[j]
                for (k in j + 1 until m) {
                    val c = sampledHull[k]
                    val area = abs(cross2D(a, b, c)) * 0.5f
                    if (area > bestArea) {
                        bestArea = area
                        bestI = i
                        bestJ = j
                        bestK = k
                    }
                }
            }
        }
        val boxArea = (physicalBoxW * physicalBoxH).coerceAtLeast(1e-5f)
        if (bestArea < boxArea * 0.14f) return null

        val v0 = sampledHull[bestI]
        val v1 = sampledHull[bestJ]
        val v2 = sampledHull[bestK]
        val e01 = hypot(v1.x - v0.x, v1.y - v0.y)
        val e12 = hypot(v2.x - v1.x, v2.y - v1.y)
        val e20 = hypot(v0.x - v2.x, v0.y - v2.y)
        val minEdge = min(e01, min(e12, e20))
        if (minEdge < boxDiag * 0.22f) return null

        val triEdges = listOf(v0 to v1, v1 to v2, v2 to v0)
        val perimeter = e01 + e12 + e20
        val normScale = min(physicalBoxW, physicalBoxH).coerceAtLeast(0.001f)
        var errSum = 0.0
        for (p in physPts) {
            val d = triEdges.minOf { (a, b) -> pointToSegmentDistPhys(p.x, p.y, a.x, a.y, b.x, b.y) }
            errSum += (d / normScale)
        }
        val meanErr = (errSum / physPts.size).toFloat()
        return TriangleFit(
            verticesPhys = listOf(v0, v1, v2),
            meanError = meanErr,
            perimeter = perimeter,
            area = bestArea
        )
    }

    /**
     * Detects an open arrow's tip index using sharp fold-back turning angle rather than a hardcoded
     * index ratio, supporting both short-hook and full-chevron arrows drawn at any speed.
     */
    private fun findArrowTipIndex(
        raw: List<StrokePoint>,
        totalPathLen: Float,
        aspect: Float
    ): Int? {
        if (raw.size < MIN_STROKE_POINTS) return null
        val first = raw.first()
        val cumLen = FloatArray(raw.size)
        for (i in 1 until raw.size) {
            cumLen[i] = cumLen[i - 1] + physicalDist(raw[i - 1].x, raw[i - 1].y, raw[i].x, raw[i].y, aspect)
        }

        val minShaftArc = max(MIN_PATH_LENGTH, totalPathLen * 0.35f)
        val maxShaftArc = totalPathLen * 0.94f
        var bestIdx: Int? = null
        var bestReach = -1f

        for (i in 2 until raw.size - 1) {
            val shaftLen = cumLen[i]
            if (shaftLen < minShaftArc || shaftLen > maxShaftArc) continue
            val hookLen = (totalPathLen - shaftLen).coerceAtLeast(0f)
            if (hookLen <= 0.012f || hookLen >= shaftLen * 1.15f) continue

            val tip = raw[i]
            val shaftDirect = physicalDist(first.x, first.y, tip.x, tip.y, aspect)
            if (shaftDirect < MIN_PATH_LENGTH || shaftDirect / shaftLen <= 0.87f) continue

            // Look ahead past micro-jitter to find outgoing hook direction
            var nextIdx = i + 1
            while (nextIdx < raw.lastIndex &&
                physicalDist(tip.x, tip.y, raw[nextIdx].x, raw[nextIdx].y, aspect) < 0.012f
            ) {
                nextIdx++
            }
            val nextPt = raw[nextIdx]
            val inX = (tip.x - first.x) * aspect
            val inY = tip.y - first.y
            val outX = (nextPt.x - tip.x) * aspect
            val outY = nextPt.y - tip.y
            val inLen = hypot(inX, inY)
            val outLen = hypot(outX, outY)
            if (inLen < 1e-4f || outLen < 0.008f) continue

            // Hook must fold back toward the shaft (turning angle > ~99 deg, cos < -0.15)
            val cosTurn = (inX * outX + inY * outY) / (inLen * outLen)
            if (cosTurn < -0.15f && shaftDirect > bestReach + 0.004f) {
                bestReach = shaftDirect
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun buildConnectorLineResult(
        start: StrokePoint,
        end: StrokePoint,
        avgPressure: Float,
        t0: Long,
        aspect: Float,
        existingStrokes: List<CanvasStroke>,
        snapRadius: Float,
        lockStartAsSnapped: Boolean = false,
        precomputedTargets: ConnectorSnapTargets? = null
    ): RecognitionResult {
        val targets = resolveClosedShapeTargets(existingStrokes, aspect, precomputedTargets)
        val startSnap = if (lockStartAsSnapped) null else findSnapMatch(start.x, start.y, targets, aspect, snapRadius)
        val endSnap = findSnapMatch(end.x, end.y, targets, aspect, snapRadius)

        var finalStart = start
        var finalEnd = end
        var snappedStart = lockStartAsSnapped
        var snappedEnd = false
        val anchors = mutableListOf<StrokePoint>()
        if (lockStartAsSnapped) {
            anchors.add(finalStart)
        }

        val candidateStartX = startSnap?.x ?: start.x
        val candidateStartY = startSnap?.y ?: start.y
        val candidateEndX = endSnap?.x ?: end.x
        val candidateEndY = endSnap?.y ?: end.y

        if (physicalDist(candidateStartX, candidateStartY, candidateEndX, candidateEndY, aspect) >= MIN_CONNECTOR_SPAN) {
            if (startSnap != null) {
                finalStart = start.copy(x = startSnap.x, y = startSnap.y)
                snappedStart = true
                anchors.add(finalStart)
            }
            if (endSnap != null) {
                finalEnd = end.copy(x = endSnap.x, y = endSnap.y)
                snappedEnd = true
                anchors.add(finalEnd)
            }
        } else if (startSnap != null && physicalDist(startSnap.x, startSnap.y, end.x, end.y, aspect) >= MIN_CONNECTOR_SPAN) {
            finalStart = start.copy(x = startSnap.x, y = startSnap.y)
            snappedStart = true
            anchors.add(finalStart)
        }

        val label = if (snappedStart || snappedEnd) "连接线" else "直线"
        return RecognitionResult(
            shapeLabel = label,
            points = interpolateSegment(finalStart, finalEnd, 28, avgPressure, t0),
            snappedStart = snappedStart,
            snappedEnd = snappedEnd,
            snappedAnchorPoints = anchors,
            shapeKind = ShapeKind.LINE,
            startPoint = finalStart,
            endPoint = finalEnd,
            centerX = (finalStart.x + finalEnd.x) * 0.5f,
            centerY = (finalStart.y + finalEnd.y) * 0.5f
        )
    }

    private fun buildConnectorArrowResult(
        start: StrokePoint,
        tip: StrokePoint,
        avgPressure: Float,
        t0: Long,
        aspect: Float,
        existingStrokes: List<CanvasStroke>,
        snapRadius: Float,
        lockStartAsSnapped: Boolean = false,
        precomputedTargets: ConnectorSnapTargets? = null
    ): RecognitionResult {
        val targets = resolveClosedShapeTargets(existingStrokes, aspect, precomputedTargets)
        val startSnap = if (lockStartAsSnapped) null else findSnapMatch(start.x, start.y, targets, aspect, snapRadius)
        val endSnap = findSnapMatch(tip.x, tip.y, targets, aspect, snapRadius)

        var finalStart = start
        var finalTip = tip
        var snappedStart = lockStartAsSnapped
        var snappedEnd = false
        val anchors = mutableListOf<StrokePoint>()
        if (lockStartAsSnapped) {
            anchors.add(finalStart)
        }

        val candidateStartX = startSnap?.x ?: start.x
        val candidateStartY = startSnap?.y ?: start.y
        val candidateTipX = endSnap?.x ?: tip.x
        val candidateTipY = endSnap?.y ?: tip.y

        if (physicalDist(candidateStartX, candidateStartY, candidateTipX, candidateTipY, aspect) >= MIN_CONNECTOR_SPAN) {
            if (startSnap != null) {
                finalStart = start.copy(x = startSnap.x, y = startSnap.y)
                snappedStart = true
                anchors.add(finalStart)
            }
            if (endSnap != null) {
                finalTip = tip.copy(x = endSnap.x, y = endSnap.y)
                snappedEnd = true
                anchors.add(finalTip)
            }
        } else if (endSnap != null && physicalDist(start.x, start.y, endSnap.x, endSnap.y, aspect) >= MIN_CONNECTOR_SPAN) {
            finalTip = tip.copy(x = endSnap.x, y = endSnap.y)
            snappedEnd = true
            anchors.add(finalTip)
        }

        val shaftDirect = physicalDist(finalStart.x, finalStart.y, finalTip.x, finalTip.y, aspect)
        val angle = atan2((finalTip.y - finalStart.y).toDouble(), ((finalTip.x - finalStart.x) * aspect).toDouble())
        val headLen = (shaftDirect * 0.20f).coerceIn(0.025f, 0.065f)
        val headDepth = (headLen * cos(0.52)).toFloat()
        // Non-retracing closed delta arrowhead:
        // shaft stops at headBase, then traces headBase -> wing1 -> finalTip -> wing2 -> headBase
        // so zero segments ever retrace or double-darken translucent marker ink.
        val headBase = StrokePoint(
            x = finalTip.x - (cos(angle) * headDepth / aspect).toFloat(),
            y = finalTip.y - (sin(angle) * headDepth).toFloat(),
            pressure = avgPressure,
            timestamp = t0 + 180
        )
        val wing1 = StrokePoint(
            x = finalTip.x - (cos(angle - 0.52) * headLen / aspect).toFloat(),
            y = finalTip.y - (sin(angle - 0.52) * headLen).toFloat(),
            pressure = avgPressure,
            timestamp = t0 + 220
        )
        val wing2 = StrokePoint(
            x = finalTip.x - (cos(angle + 0.52) * headLen / aspect).toFloat(),
            y = finalTip.y - (sin(angle + 0.52) * headLen).toFloat(),
            pressure = avgPressure,
            timestamp = t0 + 300
        )
        val pts = buildPolyline(
            listOf(finalStart, headBase, wing1, finalTip, wing2, headBase.copy(timestamp = t0 + 360)),
            avgPressure,
            t0
        )
        val label = if (snappedStart || snappedEnd) "连接箭头" else "箭头"
        return RecognitionResult(
            shapeLabel = label,
            points = pts,
            snappedStart = snappedStart,
            snappedEnd = snappedEnd,
            snappedAnchorPoints = anchors,
            shapeKind = ShapeKind.ARROW,
            startPoint = finalStart,
            endPoint = finalTip,
            centerX = (finalStart.x + finalTip.x) * 0.5f,
            centerY = (finalStart.y + finalTip.y) * 0.5f
        )
    }

    private fun extractClosedShapeTargets(
        existingStrokes: List<CanvasStroke>,
        aspect: Float
    ): List<ClosedShapeTarget> {
        if (existingStrokes.isEmpty()) return emptyList()
        val nonShapeTools = setOf(
            BrushTool.ERASER.name,
            BrushTool.CUT_LASSO.name,
            BrushTool.SMUDGE.name,
            BrushTool.SPOTLIGHT.name
        )
        val targets = mutableListOf<ClosedShapeTarget>()
        for (stroke in existingStrokes) {
            if (stroke.tool in nonShapeTools) continue
            val pts = stroke.points
            if (pts.size < 8) continue
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (p in pts) {
                if (p.x < minX) minX = p.x
                if (p.x > maxX) maxX = p.x
                if (p.y < minY) minY = p.y
                if (p.y > maxY) maxY = p.y
            }
            val physW = (maxX - minX) * aspect
            val physH = maxY - minY
            if (physW < 0.03f || physH < 0.03f) continue
            val diag = hypot(physW, physH)
            val endDist = physicalDist(pts.first().x, pts.first().y, pts.last().x, pts.last().y, aspect)
            if (endDist > max(diag * 0.25f, 0.06f)) continue

            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val rawCardinals = listOf(
                cx to minY,
                cx to maxY,
                minX to cy,
                maxX to cy
            )
            // Project each cardinal candidate onto the actual contour so circles, rects, and triangles
            // all yield exact on-boundary 4-way anchor points.
            val anchors = rawCardinals.map { (ax, ay) ->
                val proj = closestPointOnContour(ax, ay, pts, aspect)
                if (proj != null && proj.dist <= diag * 0.35f) {
                    proj.x to proj.y
                } else {
                    ax to ay
                }
            }
            targets.add(
                ClosedShapeTarget(
                    anchors = anchors,
                    contourPoints = pts,
                    minX = minX,
                    maxX = maxX,
                    minY = minY,
                    maxY = maxY
                )
            )
        }
        return targets
    }

    private fun findSnapMatch(
        px: Float,
        py: Float,
        targets: List<ClosedShapeTarget>,
        aspect: Float,
        snapRadius: Float
    ): SnapMatch? {
        if (targets.isEmpty() || snapRadius <= 0f) return null
        val marginX = snapRadius / aspect
        val marginY = snapRadius

        var bestAnchor: SnapMatch? = null
        var bestContour: SnapMatch? = null
        val contourSnapRadius = snapRadius * 0.78f

        for (target in targets) {
            if (px < target.minX - marginX || px > target.maxX + marginX ||
                py < target.minY - marginY || py > target.maxY + marginY
            ) {
                continue
            }
            for ((ax, ay) in target.anchors) {
                val d = physicalDist(px, py, ax, ay, aspect)
                if (d <= snapRadius && (bestAnchor == null || d < bestAnchor.dist)) {
                    bestAnchor = SnapMatch(ax, ay, d)
                }
            }
            val contour = closestPointOnContour(px, py, target.contourPoints, aspect)
            if (contour != null && contour.dist <= contourSnapRadius &&
                (bestContour == null || contour.dist < bestContour.dist)
            ) {
                bestContour = contour
            }
        }
        return bestAnchor ?: bestContour
    }

    private fun closestPointOnContour(
        px: Float,
        py: Float,
        pts: List<StrokePoint>,
        aspect: Float
    ): SnapMatch? {
        if (pts.size < 2) return null
        var bestX = pts[0].x
        var bestY = pts[0].y
        var bestDist = Float.MAX_VALUE
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            val ax = a.x * aspect
            val ay = a.y
            val bx = b.x * aspect
            val by = b.y
            val vx = bx - ax
            val vy = by - ay
            val lenSq = vx * vx + vy * vy
            val t = if (lenSq < 1e-9f) {
                0f
            } else {
                (((px * aspect - ax) * vx + (py - ay) * vy) / lenSq).coerceIn(0f, 1f)
            }
            val cx = a.x + (b.x - a.x) * t
            val cy = a.y + (b.y - a.y) * t
            val d = physicalDist(px, py, cx, cy, aspect)
            if (d < bestDist) {
                bestDist = d
                bestX = cx
                bestY = cy
            }
        }
        return SnapMatch(bestX, bestY, bestDist)
    }

    private fun pointToSegmentDistPhys(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float
    ): Float {
        val vx = bx - ax
        val vy = by - ay
        val lenSq = vx * vx + vy * vy
        val t = if (lenSq < 1e-9f) 0f else (((px - ax) * vx + (py - ay) * vy) / lenSq).coerceIn(0f, 1f)
        val cx = ax + vx * t
        val cy = ay + vy * t
        return hypot(px - cx, py - cy)
    }

    private fun physicalDist(x1: Float, y1: Float, x2: Float, y2: Float, aspect: Float): Float {
        return hypot((x2 - x1) * aspect, y2 - y1)
    }

    private fun interpolateSegment(
        a: StrokePoint,
        b: StrokePoint,
        steps: Int,
        pressure: Float,
        t0: Long
    ): List<StrokePoint> {
        return (0..steps).map { i ->
            val t = i.toFloat() / steps
            StrokePoint(
                x = a.x + (b.x - a.x) * t,
                y = a.y + (b.y - a.y) * t,
                pressure = pressure,
                timestamp = t0 + i * 10L
            )
        }
    }

    private fun buildPolyline(
        vertices: List<StrokePoint>,
        pressure: Float,
        t0: Long
    ): List<StrokePoint> {
        val result = mutableListOf<StrokePoint>()
        var time = t0
        for (i in 0 until vertices.size - 1) {
            val seg = interpolateSegment(vertices[i], vertices[i + 1], 14, pressure, time)
            if (i > 0) result.addAll(seg.drop(1)) else result.addAll(seg)
            time += 140L
        }
        return result
    }
}
