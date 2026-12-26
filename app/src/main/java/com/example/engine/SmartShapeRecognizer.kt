package com.example.engine

import com.example.data.model.StrokePoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Recognizes hand-drawn lines, circles, ellipses, rectangles, triangles, and arrows
 * when the user pauses for 0.4s at the end of a stroke, snapping them into crisp yet
 * organic hand-rendered point sets so the active brush texture is preserved.
 */
object SmartShapeRecognizer {

    data class RecognitionResult(
        val shapeLabel: String,
        val points: List<StrokePoint>
    )

    fun recognize(raw: List<StrokePoint>, canvasAspectRatio: Float = 0.75f): RecognitionResult? {
        if (raw.size < 6) return null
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
                pathLen += hypot((p.x - raw[i - 1].x) * canvasAspectRatio, p.y - raw[i - 1].y)
            }
        }
        if (pathLen < 0.04f) return null

        val directDist = hypot((last.x - first.x) * canvasAspectRatio, last.y - first.y)
        val boxW = maxX - minX
        val boxH = maxY - minY
        val boxDiag = hypot(boxW * canvasAspectRatio, boxH).coerceAtLeast(0.001f)

        // 1. Straight Line detection: path length is very close to direct endpoint distance
        if (directDist / pathLen > 0.91f) {
            return RecognitionResult(
                shapeLabel = "直线",
                points = interpolateSegment(first, last, 28, avgPressure, t0)
            )
        }

        // 2. Closed Shape detection (Circle / Ellipse / Rectangle / Triangle)
        val isClosed = directDist < max(boxDiag * 0.28f, 0.07f)
        if (isClosed && boxW > 0.03f && boxH > 0.03f) {
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val rx = boxW * 0.5f
            val ry = boxH * 0.5f

            // Compute normalized elliptical radius deviation
            val ellipseErrors = raw.map { p ->
                val nx = (p.x - cx) / rx.coerceAtLeast(0.001f)
                val ny = (p.y - cy) / ry.coerceAtLeast(0.001f)
                abs(hypot(nx, ny) - 1f)
            }
            val meanEllipseErr = ellipseErrors.average().toFloat()

            // Check bounding box perimeter error for rectangle
            val rectErrors = raw.map { p ->
                val dLeft = abs(p.x - minX) / boxW.coerceAtLeast(0.001f)
                val dRight = abs(p.x - maxX) / boxW.coerceAtLeast(0.001f)
                val dTop = abs(p.y - minY) / boxH.coerceAtLeast(0.001f)
                val dBottom = abs(p.y - maxY) / boxH.coerceAtLeast(0.001f)
                min(min(dLeft, dRight), min(dTop, dBottom))
            }
            val meanRectErr = rectErrors.average().toFloat()

            if (meanEllipseErr < 0.19f && meanEllipseErr <= meanRectErr + 0.04f) {
                val physicalRx = rx * canvasAspectRatio
                val isCircle = abs(physicalRx - ry) / max(physicalRx, ry).coerceAtLeast(0.001f) < 0.22f
                val finalRx = if (isCircle) ((physicalRx + ry) * 0.5f) / canvasAspectRatio else rx
                val finalRy = if (isCircle) (physicalRx + ry) * 0.5f else ry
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

            if (meanRectErr < 0.16f) {
                val corners = listOf(
                    StrokePoint(minX, minY, avgPressure, timestamp = t0),
                    StrokePoint(maxX, minY, avgPressure, timestamp = t0 + 100),
                    StrokePoint(maxX, maxY, avgPressure, timestamp = t0 + 200),
                    StrokePoint(minX, maxY, avgPressure, timestamp = t0 + 300),
                    StrokePoint(minX, minY, avgPressure, timestamp = t0 + 400)
                )
                return RecognitionResult("矩形", buildPolyline(corners, avgPressure, t0))
            }

            // Fallback closed polygon: Triangle
            val topPt = raw.minBy { it.y }
            val bl = StrokePoint(minX, maxY, avgPressure, timestamp = t0 + 150)
            val br = StrokePoint(maxX, maxY, avgPressure, timestamp = t0 + 300)
            val apex = StrokePoint(topPt.x.coerceIn(minX + boxW * 0.2f, maxX - boxW * 0.2f), minY, avgPressure, timestamp = t0)
            return RecognitionResult("三角形", buildPolyline(listOf(apex, br, bl, apex), avgPressure, t0))
        }

        // 3. Open Arrow detection: mostly straight shaft with a flick/hook near the end
        val splitIdx = (raw.size * 0.72f).toInt().coerceIn(2, raw.size - 2)
        val shaftEnd = raw[splitIdx]
        var shaftLen = 0f
        for (i in 1..splitIdx) {
            shaftLen += hypot((raw[i].x - raw[i - 1].x) * canvasAspectRatio, raw[i].y - raw[i - 1].y)
        }
        val shaftDirect = hypot((shaftEnd.x - first.x) * canvasAspectRatio, shaftEnd.y - first.y)
        if (shaftLen > 0.04f && shaftDirect / shaftLen > 0.86f) {
            val tip = shaftEnd
            val angle = atan2((tip.y - first.y).toDouble(), ((tip.x - first.x) * canvasAspectRatio).toDouble())
            val headLen = (shaftDirect * 0.20f).coerceIn(0.025f, 0.065f)
            val wing1 = StrokePoint(
                x = tip.x - (cos(angle - 0.52) * headLen / canvasAspectRatio).toFloat(),
                y = tip.y - (sin(angle - 0.52) * headLen).toFloat(),
                pressure = avgPressure,
                timestamp = t0 + 220
            )
            val wing2 = StrokePoint(
                x = tip.x - (cos(angle + 0.52) * headLen / canvasAspectRatio).toFloat(),
                y = tip.y - (sin(angle + 0.52) * headLen).toFloat(),
                pressure = avgPressure,
                timestamp = t0 + 280
            )
            val pts = buildPolyline(listOf(first, tip, wing1, tip, wing2), avgPressure, t0)
            return RecognitionResult("箭头", pts)
        }

        return null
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
