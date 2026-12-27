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

    data class RecognitionResult(
        val shapeLabel: String,
        val points: List<StrokePoint>,
        val snappedStart: Boolean = false,
        val snappedEnd: Boolean = false,
        val snappedAnchorPoints: List<StrokePoint> = emptyList()
    ) {
        val hasConnectorSnap: Boolean
            get() = snappedStart || snappedEnd
    }

    private data class ClosedShapeTarget(
        val anchors: List<Pair<Float, Float>>,
        val contourPoints: List<StrokePoint>,
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float
    )

    private data class SnapMatch(
        val x: Float,
        val y: Float,
        val dist: Float
    )

    fun recognize(
        raw: List<StrokePoint>,
        canvasAspectRatio: Float = 0.75f,
        existingStrokes: List<CanvasStroke> = emptyList(),
        snapRadius: Float = DEFAULT_CONNECTOR_SNAP_RADIUS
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
        if (directDist >= MIN_PATH_LENGTH && directDist / pathLen > 0.92f) {
            return buildConnectorLineResult(
                start = first,
                end = last,
                avgPressure = avgPressure,
                t0 = t0,
                aspect = aspect,
                existingStrokes = existingStrokes,
                snapRadius = snapRadius
            )
        }

        // 2. Closed Shape detection (Circle / Ellipse / Square / Rectangle / Triangle)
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

            // Compute normalized elliptical radius deviation
            val ellipseErrors = raw.map { p ->
                val nx = (p.x - cx) / rx.coerceAtLeast(0.001f)
                val ny = (p.y - cy) / ry.coerceAtLeast(0.001f)
                abs(hypot(nx, ny) - 1f)
            }
            val meanEllipseErr = ellipseErrors.average().toFloat()

            // Check bounding box perimeter error for rectangle / square in physical coordinates
            val rectErrors = raw.map { p ->
                val dLeft = abs(p.x - minX) * aspect
                val dRight = abs(maxX - p.x) * aspect
                val dTop = abs(p.y - minY)
                val dBottom = abs(maxY - p.y)
                min(min(dLeft, dRight), min(dTop, dBottom)) / min(physicalBoxW, physicalBoxH).coerceAtLeast(0.001f)
            }
            val meanRectErr = rectErrors.average().toFloat()

            // Ramanujan ellipse perimeter approximation to guard against partial arcs / scribbles
            val h = ((physicalRx - physicalRy) * (physicalRx - physicalRy)) /
                ((physicalRx + physicalRy) * (physicalRx + physicalRy)).coerceAtLeast(0.0001f)
            val approxEllipsePerimeter = (PI * (physicalRx + physicalRy) * (1.0 + (3.0 * h) / (10.0 + sqrt(4.0 - 3.0 * h)))).toFloat()
            val ellipseLenRatio = pathLen / approxEllipsePerimeter.coerceAtLeast(0.001f)

            if (meanEllipseErr < 0.19f &&
                meanEllipseErr <= meanRectErr + 0.04f &&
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
                return RecognitionResult(if (isCircle) "正圆" else "椭圆", pts)
            }

            val rectLenRatio = pathLen / rectPerimeter.coerceAtLeast(0.001f)
            if (meanRectErr < 0.16f && rectLenRatio in 0.72f..1.45f) {
                val isSquare = abs(physicalBoxW - physicalBoxH) / max(physicalBoxW, physicalBoxH).coerceAtLeast(0.001f) < 0.18f
                val left: Float
                val right: Float
                val top: Float
                val bottom: Float
                if (isSquare) {
                    val side = (physicalBoxW + physicalBoxH) * 0.5f
                    val halfW = (side * 0.5f) / aspect
                    val halfH = side * 0.5f
                    left = cx - halfW
                    right = cx + halfW
                    top = cy - halfH
                    bottom = cy + halfH
                } else {
                    left = minX
                    right = maxX
                    top = minY
                    bottom = maxY
                }
                val corners = listOf(
                    StrokePoint(left, top, avgPressure, timestamp = t0),
                    StrokePoint(right, top, avgPressure, timestamp = t0 + 100),
                    StrokePoint(right, bottom, avgPressure, timestamp = t0 + 200),
                    StrokePoint(left, bottom, avgPressure, timestamp = t0 + 300),
                    StrokePoint(left, top, avgPressure, timestamp = t0 + 400)
                )
                return RecognitionResult(
                    shapeLabel = if (isSquare) "正方形" else "矩形",
                    points = buildPolyline(corners, avgPressure, t0)
                )
            }

            // Validated closed polygon: Triangle (must actually fit 3 edges, not a random scribble)
            val topPt = raw.minBy { it.y }
            val apex = StrokePoint(
                x = topPt.x.coerceIn(minX + boxW * 0.18f, maxX - boxW * 0.18f),
                y = minY,
                pressure = avgPressure,
                timestamp = t0
            )
            val br = StrokePoint(maxX, maxY, avgPressure, timestamp = t0 + 150)
            val bl = StrokePoint(minX, maxY, avgPressure, timestamp = t0 + 300)
            val triEdges = listOf(apex to br, br to bl, bl to apex)
            val triPerimeter = triEdges.sumOf { (a, b) -> physicalDist(a.x, a.y, b.x, b.y, aspect).toDouble() }.toFloat()
            val triLenRatio = pathLen / triPerimeter.coerceAtLeast(0.001f)
            val meanTriErr = raw.map { p ->
                triEdges.minOf { (a, b) -> pointToSegmentPhysicalDist(p.x, p.y, a.x, a.y, b.x, b.y, aspect) } /
                    min(physicalBoxW, physicalBoxH).coerceAtLeast(0.001f)
            }.average().toFloat()
            if (meanTriErr < 0.18f && triLenRatio in 0.72f..1.45f) {
                return RecognitionResult("三角形", buildPolyline(listOf(apex, br, bl, apex), avgPressure, t0))
            }
            return null
        }

        // 3. Open Arrow detection: mostly straight shaft with a purposeful flick/hook near the end
        val splitIdx = (raw.size * 0.72f).toInt().coerceIn(2, raw.size - 2)
        val shaftEnd = raw[splitIdx]
        var shaftLen = 0f
        for (i in 1..splitIdx) {
            shaftLen += physicalDist(raw[i - 1].x, raw[i - 1].y, raw[i].x, raw[i].y, aspect)
        }
        val shaftDirect = physicalDist(first.x, first.y, shaftEnd.x, shaftEnd.y, aspect)
        val hookLen = (pathLen - shaftLen).coerceAtLeast(0f)
        if (shaftLen > MIN_PATH_LENGTH &&
            shaftDirect / shaftLen > 0.87f &&
            hookLen > 0.012f &&
            hookLen < shaftLen * 0.95f
        ) {
            return buildConnectorArrowResult(
                start = first,
                tip = shaftEnd,
                avgPressure = avgPressure,
                t0 = t0,
                aspect = aspect,
                existingStrokes = existingStrokes,
                snapRadius = snapRadius
            )
        }

        return null
    }

    private fun buildConnectorLineResult(
        start: StrokePoint,
        end: StrokePoint,
        avgPressure: Float,
        t0: Long,
        aspect: Float,
        existingStrokes: List<CanvasStroke>,
        snapRadius: Float
    ): RecognitionResult {
        val targets = extractClosedShapeTargets(existingStrokes, aspect)
        val startSnap = findSnapMatch(start.x, start.y, targets, aspect, snapRadius)
        val endSnap = findSnapMatch(end.x, end.y, targets, aspect, snapRadius)

        var finalStart = start
        var finalEnd = end
        var snappedStart = false
        var snappedEnd = false
        val anchors = mutableListOf<StrokePoint>()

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
            snappedAnchorPoints = anchors
        )
    }

    private fun buildConnectorArrowResult(
        start: StrokePoint,
        tip: StrokePoint,
        avgPressure: Float,
        t0: Long,
        aspect: Float,
        existingStrokes: List<CanvasStroke>,
        snapRadius: Float
    ): RecognitionResult {
        val targets = extractClosedShapeTargets(existingStrokes, aspect)
        val startSnap = findSnapMatch(start.x, start.y, targets, aspect, snapRadius)
        val endSnap = findSnapMatch(tip.x, tip.y, targets, aspect, snapRadius)

        var finalStart = start
        var finalTip = tip
        var snappedStart = false
        var snappedEnd = false
        val anchors = mutableListOf<StrokePoint>()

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
            timestamp = t0 + 280
        )
        val pts = buildPolyline(listOf(finalStart, finalTip, wing1, finalTip, wing2), avgPressure, t0)
        val label = if (snappedStart || snappedEnd) "连接箭头" else "箭头"
        return RecognitionResult(
            shapeLabel = label,
            points = pts,
            snappedStart = snappedStart,
            snappedEnd = snappedEnd,
            snappedAnchorPoints = anchors
        )
    }

    private fun extractClosedShapeTargets(
        existingStrokes: List<CanvasStroke>,
        aspect: Float
    ): List<ClosedShapeTarget> {
        if (existingStrokes.isEmpty()) return emptyList()
        val nonShapeTools = setOf(BrushTool.ERASER.name, BrushTool.CUT_LASSO.name, BrushTool.SMUDGE.name)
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

    private fun pointToSegmentPhysicalDist(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        aspect: Float
    ): Float {
        val pax = ax * aspect
        val pbx = bx * aspect
        val ppx = px * aspect
        val vx = pbx - pax
        val vy = by - ay
        val lenSq = vx * vx + vy * vy
        val t = if (lenSq < 1e-9f) 0f else (((ppx - pax) * vx + (py - ay) * vy) / lenSq).coerceIn(0f, 1f)
        val cx = pax + vx * t
        val cy = ay + vy * t
        return hypot(ppx - cx, py - cy)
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
